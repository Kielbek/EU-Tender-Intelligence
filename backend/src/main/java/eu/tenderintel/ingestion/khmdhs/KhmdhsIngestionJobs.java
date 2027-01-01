package eu.tenderintel.ingestion.khmdhs;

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
 * Scheduling of ΚΗΜΔΗΣ imports. Records are still being entered on the current day, so the window ends
 * yesterday (Greek time); twice a day the days since the last successful window are re-read (imported notices are
 * skipped cheaply). Initial backfill on first start; admin-triggered windows and retries. One active job per source
 * (enforced by the database).
 */
@Service
public class KhmdhsIngestionJobs {

    private static final Logger log = LoggerFactory.getLogger(KhmdhsIngestionJobs.class);
    private static final int ERROR_THRESHOLD = 3;

    private final KhmdhsIngestionService ingestion;
    private final IngestionJobs jobs;
    private final TenderStatusMaintenance maintenance;
    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final Executor executor;
    private final AppProperties.Khmdhs props;
    private final Clock clock;

    KhmdhsIngestionJobs(KhmdhsIngestionService ingestion, IngestionJobs jobs, TenderStatusMaintenance maintenance,
            JdbcTemplate jdbc, JsonMapper json, @Qualifier("applicationTaskExecutor") Executor executor,
            AppProperties props, Clock clock) {
        this.ingestion = ingestion;
        this.jobs = jobs;
        this.maintenance = maintenance;
        this.jdbc = jdbc;
        this.json = json;
        this.executor = executor;
        this.props = props.khmdhs();
        this.clock = clock;
    }

    public UUID startWindow(LocalDate from, LocalDate to, String triggeredBy) {
        LocalDate today = today();
        if (from.isAfter(to) || to.isAfter(today)) {
            throw ApiException.badRequest("invalid_window", "Expected from <= to <= yesterday (the current day is still being published)");
        }
        if (ChronoUnit.DAYS.between(from, to) + 1 > props.maxBackfillDays()) {
            throw ApiException.badRequest("window_too_large",
                    "At most " + props.maxBackfillDays() + " days per job; split longer backfills");
        }
        UUID jobId = jobs.create(KhmdhsIngestionService.SOURCE_CODE, IngestionJobs.Type.BACKFILL, triggeredBy);
        executor.execute(() -> run(jobId, from, to));
        return jobId;
    }

    public UUID retry(UUID previousJobId) {
        LocalDate[] w = jobs.retryWindow(previousJobId, KhmdhsParser.ATHENS);
        UUID jobId = jobs.create(KhmdhsIngestionService.SOURCE_CODE, IngestionJobs.Type.BACKFILL,
                "retry:" + previousJobId);
        executor.execute(() -> run(jobId, w[0], w[1]));
        return jobId;
    }

    @Scheduled(cron = "${app.khmdhs.cron:0 20 5,13 * * *}", zone = "Europe/Athens")
    public void scheduledIncremental() {
        if (!props.scheduleEnabled()) {
            return;
        }
        LocalDate today = today();
        LocalDate lastEnd = jdbc.query("""
                select max(j.window_to) from ingestion_jobs j join data_sources d on d.id = j.data_source_id
                where d.code = ? and j.status in ('SUCCEEDED', 'PARTIAL')
                """, rs -> rs.next() && rs.getTimestamp(1) != null
                ? rs.getTimestamp(1).toInstant().atZone(KhmdhsParser.ATHENS).toLocalDate() : null,
                KhmdhsIngestionService.SOURCE_CODE);
        LocalDate from = lastEnd == null ? today.minusDays(Math.max(0, props.initialBackfillDays() - 1)) : lastEnd;
        if (ChronoUnit.DAYS.between(from, today) + 1 > props.maxBackfillDays()) {
            from = today.minusDays(props.maxBackfillDays() - 1L);
        }
        try {
            UUID jobId = jobs.create(KhmdhsIngestionService.SOURCE_CODE, IngestionJobs.Type.INCREMENTAL, "schedule");
            LocalDate windowFrom = from;
            executor.execute(() -> run(jobId, windowFrom, today));
        } catch (ApiException e) {
            log.info("Skipping scheduled ΚΗΜΔΗΣ run: {}", e.getMessage());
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
                """, Integer.class, KhmdhsIngestionService.SOURCE_CODE);
        if (done != null && done == 0) {
            LocalDate today = today();
            try {
                startWindow(today.minusDays(props.initialBackfillDays() - 1L), today, "startup");
            } catch (ApiException e) {
                log.info("Initial ΚΗΜΔΗΣ backfill not started: {}", e.getMessage());
            }
        }
    }

    void run(UUID jobId, LocalDate from, LocalDate to) {
        jobs.markRunning(jobId);
        jobs.markWindow(jobId, from.atStartOfDay(KhmdhsParser.ATHENS).toInstant(),
                to.plusDays(1).atStartOfDay(KhmdhsParser.ATHENS).toInstant().minusSeconds(1));
        try {
            KhmdhsIngestionService.Counters c = ingestion.ingest(from, to, jobId);
            jobs.markFinished(jobId, c.fetched(), c.created(), c.updated(), c.skipped(), c.failed(),
                    json.writeValueAsString(c.errors()));
            maintenance.closeExpired();
            log.info("ΚΗΜΔΗΣ ingestion {}..{}: fetched {}, created {}, updated {}, skipped {} ({} above the EU "
                    + "thresholds, {} awards without a known call), failed {}", from, to, c.fetched(), c.created(),
                    c.updated(), c.skipped(), c.aboveThreshold(), c.awardsWithoutCall(), c.failed());
        } catch (RuntimeException e) {
            log.error("ΚΗΜΔΗΣ ingestion {}..{} failed", from, to, e);
            jobs.markFailed(jobId, e.getClass().getSimpleName() + ": " + e.getMessage());
            if (jobs.consecutiveFailures(KhmdhsIngestionService.SOURCE_CODE) >= ERROR_THRESHOLD) {
                jobs.markSourceStatus(KhmdhsIngestionService.SOURCE_CODE, "ERROR");
            }
        }
    }

    /** The last complete day: yesterday in Greece. */
    private LocalDate today() {
        return LocalDate.now(clock.withZone(KhmdhsParser.ATHENS)).minusDays(1);
    }
}
