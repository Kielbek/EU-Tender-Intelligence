package eu.tenderintel.ingestion.boamp;

import eu.tenderintel.common.id.Ids;
import eu.tenderintel.common.id.Tokens;
import eu.tenderintel.config.AppProperties;
import eu.tenderintel.ingestion.ChangeKind;
import eu.tenderintel.ingestion.IngestionJobs;
import eu.tenderintel.ingestion.NormalizedNotice;
import eu.tenderintel.ingestion.TenderUpsertService;
import eu.tenderintel.ingestion.TenderUpsertService.Outcome;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * Imports BOAMP notices (France, below the EU thresholds) day by day. Within a day notices come in number order, so a
 * correction or result published the same day as its contract notice is applied after it. One bad notice never stops
 * the run (counted, sampled into the job's errors).
 */
@Service
public class BoampIngestionService {

    public static final String SOURCE_CODE = "FR_BOAMP";
    static final int MAX_ERROR_SAMPLES = 20;
    private static final Logger log = LoggerFactory.getLogger(BoampIngestionService.class);

    private final BoampClient client;
    private final TenderUpsertService upserts;
    private final IngestionJobs jobs;
    private final JdbcTemplate jdbc;
    private final AppProperties.Boamp props;

    BoampIngestionService(BoampClient client, TenderUpsertService upserts, IngestionJobs jobs, JdbcTemplate jdbc,
            AppProperties props) {
        this.client = client;
        this.upserts = upserts;
        this.jobs = jobs;
        this.jdbc = jdbc;
        this.props = props.boamp();
    }

    public record Counters(int fetched, int created, int updated, int skipped, int failed, List<String> errors) {
    }

    public Counters ingest(LocalDate from, LocalDate to, UUID jobId) {
        UUID sourceId = jdbc.queryForObject("select id from data_sources where code = ?", UUID.class, SOURCE_CODE);
        int fetched = 0;
        int created = 0;
        int updated = 0;
        int skipped = 0;
        int failed = 0;
        List<String> errors = new ArrayList<>();
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            int offset = 0;
            while (true) {
                BoampClient.Page page = client.page(day, offset);
                for (JsonNode record : page.records()) {
                    fetched++;
                    String id = BoampNoticeParser.text(record, "idweb");
                    try {
                        storeRaw(sourceId, id, record);
                        NormalizedNotice n = BoampNoticeParser.parse(record);
                        if ((n.changeKind() == ChangeKind.CHANGE || n.changeKind() == ChangeKind.CANCELLATION)
                                && !procedureKnown(n.procedureKey())) {
                            // Correction of a contract notice published before our window: nothing to update (the
                            // raw notice is kept for a later backfill).
                            skipped++;
                            continue;
                        }
                        Outcome outcome = upserts.upsert(n, sourceId);
                        switch (outcome) {
                            case CREATED -> created++;
                            case UPDATED, HISTORY_ONLY -> updated++;
                            case SKIPPED -> skipped++;
                        }
                    } catch (RuntimeException e) {
                        failed++;
                        if (errors.size() < MAX_ERROR_SAMPLES) {
                            errors.add(id + ": " + e.getClass().getSimpleName() + ": " + e.getMessage());
                        }
                        log.warn("BOAMP notice {} failed", id, e);
                    }
                }
                offset += page.records().size();
                jobs.progress(jobId, fetched, created, updated, skipped, failed, day + "@" + offset);
                if (page.records().isEmpty() || offset >= page.total()) {
                    break;
                }
                pause();
            }
        }
        return new Counters(fetched, created, updated, skipped, failed, errors);
    }

    private boolean procedureKnown(String procedureKey) {
        Integer n = jdbc.queryForObject("select count(*) from tenders where procedure_key = ?", Integer.class,
                procedureKey);
        return n != null && n > 0;
    }

    private void storeRaw(UUID sourceId, String externalId, JsonNode record) {
        String payload = record.toString();
        jdbc.update("""
                insert into raw_notices (id, data_source_id, external_id, payload_hash, payload)
                values (?, ?, ?, ?, ?::jsonb)
                on conflict (data_source_id, external_id, payload_hash) do nothing
                """, Ids.newId(), sourceId, externalId, Tokens.sha256(payload), payload);
    }

    private void pause() {
        try {
            Thread.sleep(props.pauseBetweenPages().toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
