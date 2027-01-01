package eu.tenderintel.ingestion.bkms;

import eu.tenderintel.common.error.ApiException;
import eu.tenderintel.config.AppProperties;
import eu.tenderintel.ingestion.IngestionJobs;
import eu.tenderintel.ingestion.TenderStatusMaintenance;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * Scheduling of Bekanntmachungsservice imports. Exports exist only for past days, so the window always ends
 * yesterday (German time); twice a day the days since the last successful window are re-read (imported notices are
 * skipped cheaply). Initial backfill on first start; admin-triggered windows and retries. One active job per source
 * (enforced by the database).
 */
@Service
public class BkmsIngestionJobs {

    private static final Logger log = LoggerFactory.getLogger(BkmsIngestionJobs.class);
    private static final int ERROR_THRESHOLD = 3;

    private final BkmsIngestionService ingestion;
    private final IngestionJobs jobs;
    private final TenderStatusMaintenance maintenance;
    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final Executor executor;
    private final AppProperties.Bkms props;
    private final Clock clock;

    BkmsIngestionJobs(BkmsIngestionService ingestion, IngestionJobs jobs, TenderStatusMaintenance maintenance,
            JdbcTemplate jdbc, JsonMapper json, @Qualifier("applicationTaskExecutor") Executor executor,
            AppProperties props, Clock clock) {
        this.ingestion = ingestion;
        this.jobs = jobs;
        this.maintenance = maintenance;
        this.jdbc = jdbc;
        this.json = json;
        this.executor = executor;
        this.props = props.bkms();
        this.clock = clock;
    }

    public UUID startWindow(LocalDate from, LocalDate to, String triggeredBy) {
        LocalDate today = today();
        if (from.isAfter(to) || to.isAfter(today)) {
            throw ApiException.badRequest("invalid_window", "Expected from <= to <= yesterday (exports exist for past days only)");
        }
        if (ChronoUnit.DAYS.between(from, to) + 1 > props.maxBackfillDays()) {
            throw ApiException.badRequest("window_too_large",
                    "At most " + props.maxBackfillDays() + " days per job; split longer backfills");
        }
        UUID jobId = jobs.create(BkmsIngestionService.SOURCE_CODE, IngestionJobs.Type.BACKFILL, triggeredBy);
        executor.execute(() -> run(jobId, from, to));
        return jobId;
    }

    public UUID retry(UUID previousJobId) {
        LocalDate[] w = jobs.retryWindow(previousJobId, BkmsNoticeParser.BERLIN);
        UUID jobId = jobs.create(BkmsIngestionService.SOURCE_CODE, IngestionJobs.Type.BACKFILL,
                "retry:" + previousJobId);
        executor.execute(() -> run(jobId, w[0], w[1]));
        return jobId;
    }

    @Scheduled(cron = "${app.bkms.cron:0 35 3,9 * * *}", zone = "Europe/Berlin")
    public void scheduledIncremental() {
        if (!props.scheduleEnabled()) {
            return;
        }
        LocalDate today = today();
        LocalDate lastEnd = jdbc.query("""
                select max(j.window_to) from ingestion_jobs j join data_sources d on d.id = j.data_source_id
                where d.code = ? and j.status in ('SUCCEEDED', 'PARTIAL')
                """, rs -> rs.next() && rs.getTimestamp(1) != null
                ? rs.getTimestamp(1).toInstant().atZone(BkmsNoticeParser.BERLIN).toLocalDate() : null,
                BkmsIngestionService.SOURCE_CODE);
        LocalDate from = lastEnd == null ? today.minusDays(Math.max(0, props.initialBackfillDays() - 1)) : lastEnd;
        if (ChronoUnit.DAYS.between(from, today) + 1 > props.maxBackfillDays()) {
            from = today.minusDays(props.maxBackfillDays() - 1L);
        }
        try {
            UUID jobId = jobs.create(BkmsIngestionService.SOURCE_CODE, IngestionJobs.Type.INCREMENTAL, "schedule");
            LocalDate windowFrom = from;
            executor.execute(() -> run(jobId, windowFrom, today));
        } catch (ApiException e) {
            log.info("Skipping scheduled Bekanntmachungsservice run: {}", e.getMessage());
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    void initialBackfill() {
        if (!props.scheduleEnabled() || props.initialBackfillDays() <= 0) {
            return;
        }
        Integer done = jdbc.queryForObject("""
                select count(*) from ingestion_jobs j join data_sources d on d.id = j.data_source_id
                where d.code = ? and j.status in ('SUCCEEDED', 'PARTIAL', 'RUNNING', 'QUEUED')
                """, Integer.class, BkmsIngestionService.SOURCE_CODE);
        if (done != null && done == 0) {
            LocalDate today = today();
            try {
                startWindow(today.minusDays(props.initialBackfillDays() - 1L), today, "startup");
            } catch (ApiException e) {
                log.info("Initial Bekanntmachungsservice backfill not started: {}", e.getMessage());
            }
        }
    }

    void run(UUID jobId, LocalDate from, LocalDate to) {
        jobs.markRunning(jobId);
        jobs.markWindow(jobId, from.atStartOfDay(BkmsNoticeParser.BERLIN).toInstant(),
                to.plusDays(1).atStartOfDay(BkmsNoticeParser.BERLIN).toInstant().minusSeconds(1));
        try {
            BkmsIngestionService.Counters c = ingestion.ingest(from, to, jobId);
            jobs.markFinished(jobId, c.fetched(), c.created(), c.updated(), c.skipped(), c.failed(),
                    json.writeValueAsString(c.errors()));
            maintenance.closeExpired();
            log.info("Bekanntmachungsservice ingestion {}..{}: fetched {}, created {}, updated {}, skipped {} ({} under EU "
                    + "directives, from TED), failed {}", from, to, c.fetched(), c.created(), c.updated(), c.skipped(),
                    c.euNotices(), c.failed());
        } catch (RuntimeException e) {
            log.error("Bekanntmachungsservice ingestion {}..{} failed", from, to, e);
            jobs.markFailed(jobId, e.getClass().getSimpleName() + ": " + e.getMessage());
            if (jobs.consecutiveFailures(BkmsIngestionService.SOURCE_CODE) >= ERROR_THRESHOLD) {
                jobs.markSourceStatus(BkmsIngestionService.SOURCE_CODE, "ERROR");
            }
        }
    }

    /** The last day with an export: yesterday in Germany. */
    private LocalDate today() {
        return LocalDate.now(clock.withZone(BkmsNoticeParser.BERLIN)).minusDays(1);
    }
}
