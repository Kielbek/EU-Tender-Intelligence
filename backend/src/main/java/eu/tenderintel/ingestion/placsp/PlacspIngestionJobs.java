package eu.tenderintel.ingestion.placsp;

import eu.tenderintel.common.error.ApiException;
import eu.tenderintel.config.AppProperties;
import eu.tenderintel.ingestion.IngestionJobs;
import eu.tenderintel.ingestion.TenderStatusMaintenance;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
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
 * Scheduling of PLACSP imports. The feeds are a change log, so a run continues from the newest change applied by the
 * last successful run (its window end); the first run reaches back {@code initialBackfillDays}. Hourly; admin runs
 * and retries continue from the same point. One active job per source (enforced by the database).
 */
@Service
public class PlacspIngestionJobs {

    private static final Logger log = LoggerFactory.getLogger(PlacspIngestionJobs.class);
    private static final int ERROR_THRESHOLD = 3;

    private final PlacspIngestionService ingestion;
    private final IngestionJobs jobs;
    private final TenderStatusMaintenance maintenance;
    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final Executor executor;
    private final AppProperties.Placsp props;
    private final Clock clock;

    PlacspIngestionJobs(PlacspIngestionService ingestion, IngestionJobs jobs, TenderStatusMaintenance maintenance,
            JdbcTemplate jdbc, JsonMapper json, @Qualifier("applicationTaskExecutor") Executor executor,
            AppProperties props, Clock clock) {
        this.ingestion = ingestion;
        this.jobs = jobs;
        this.maintenance = maintenance;
        this.jdbc = jdbc;
        this.json = json;
        this.executor = executor;
        this.props = props.placsp();
        this.clock = clock;
    }

    /** Starts a run from the last applied change (or the initial backfill point). */
    public UUID start(String triggeredBy, IngestionJobs.Type type) {
        Instant since = lastApplied();
        if (since == null) {
            since = Instant.now(clock).minus(Duration.ofDays(Math.max(1, props.initialBackfillDays())));
        }
        UUID jobId = jobs.create(PlacspIngestionService.SOURCE_CODE, type, triggeredBy);
        Instant from = since;
        executor.execute(() -> run(jobId, from));
        return jobId;
    }

    @Scheduled(cron = "${app.placsp.cron:0 45 * * * *}", zone = "Europe/Madrid")
    public void scheduledIncremental() {
        if (!props.scheduleEnabled()) {
            return;
        }
        try {
            start("schedule", IngestionJobs.Type.INCREMENTAL);
        } catch (ApiException e) {
            log.info("Skipping scheduled PLACSP run: {}", e.getMessage());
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
                """, Integer.class, PlacspIngestionService.SOURCE_CODE);
        if (done != null && done == 0) {
            try {
                start("startup", IngestionJobs.Type.BACKFILL);
            } catch (ApiException e) {
                log.info("Initial PLACSP backfill not started: {}", e.getMessage());
            }
        }
    }

    Instant lastApplied() {
        return jdbc.query("""
                select max(j.window_to) from ingestion_jobs j join data_sources d on d.id = j.data_source_id
                where d.code = ? and j.status in ('SUCCEEDED', 'PARTIAL')
                """, rs -> rs.next() && rs.getTimestamp(1) != null ? rs.getTimestamp(1).toInstant() : null,
                PlacspIngestionService.SOURCE_CODE);
    }

    void run(UUID jobId, Instant since) {
        jobs.markRunning(jobId);
        try {
            PlacspIngestionService.Counters c = ingestion.ingest(since, jobId);
            jobs.markWindow(jobId, since, c.newest());
            jobs.markFinished(jobId, c.fetched(), c.created(), c.updated(), c.skipped(), c.failed(),
                    json.writeValueAsString(c.errors()));
            maintenance.closeExpired();
            log.info("PLACSP ingestion since {}: fetched {}, created {}, updated {}, skipped {} ({} above EU "
                    + "thresholds, from TED), failed {}", since, c.fetched(), c.created(), c.updated(), c.skipped(),
                    c.aboveThreshold(), c.failed());
        } catch (RuntimeException e) {
            log.error("PLACSP ingestion since {} failed", since, e);
            jobs.markFailed(jobId, e.getClass().getSimpleName() + ": " + e.getMessage());
            if (jobs.consecutiveFailures(PlacspIngestionService.SOURCE_CODE) >= ERROR_THRESHOLD) {
                jobs.markSourceStatus(PlacspIngestionService.SOURCE_CODE, "ERROR");
            }
        }
    }
}
