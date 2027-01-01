package eu.tenderintel.ingestion.khmdhs;

import eu.tenderintel.common.id.Ids;
import eu.tenderintel.common.id.Tokens;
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
 * Imports Greek calls for tenders below the EU thresholds from ΚΗΜΔΗΣ, one day at a time: the calls entered that
 * day, the calls cancelled that day, then the award decisions entered that day. An award is imported only when its
 * call is known (awards without a call, mostly small direct awards, are counted and skipped). Reference numbers are
 * mapped to procedure keys in {@code khmdhs_procedures}, so amendments and awards join the first call.
 */
@Service
public class KhmdhsIngestionService {

    public static final String SOURCE_CODE = "GR_KHMDHS";
    static final int MAX_ERROR_SAMPLES = 20;
    private static final Logger log = LoggerFactory.getLogger(KhmdhsIngestionService.class);

    private final KhmdhsClient client;
    private final TenderUpsertService upserts;
    private final IngestionJobs jobs;
    private final JdbcTemplate jdbc;

    KhmdhsIngestionService(KhmdhsClient client, TenderUpsertService upserts, IngestionJobs jobs, JdbcTemplate jdbc) {
        this.client = client;
        this.upserts = upserts;
        this.jobs = jobs;
        this.jdbc = jdbc;
    }

    public record Counters(int fetched, int created, int updated, int skipped, int failed, int aboveThreshold,
            int awardsWithoutCall, List<String> errors) {
    }

    private final class Run {
        final UUID sourceId;
        int fetched;
        int created;
        int updated;
        int skipped;
        int failed;
        int above;
        int withoutCall;
        final List<String> errors = new ArrayList<>();

        Run(UUID sourceId) {
            this.sourceId = sourceId;
        }

        void apply(NormalizedNotice n, JsonNode raw) {
            storeRaw(sourceId, n.externalId(), raw.toString());
            switch (upserts.upsert(n, sourceId)) {
                case CREATED -> created++;
                case UPDATED, HISTORY_ONLY -> updated++;
                case SKIPPED -> skipped++;
            }
        }

        void fail(String what, JsonNode r, RuntimeException e) {
            failed++;
            String ref = KhmdhsParser.reference(r);
            if (errors.size() < MAX_ERROR_SAMPLES) {
                errors.add(what + " " + ref + ": " + e.getClass().getSimpleName() + ": " + e.getMessage());
            }
            log.warn("ΚΗΜΔΗΣ {} {} failed", what, ref, e);
        }
    }

    public Counters ingest(LocalDate from, LocalDate to, UUID jobId) {
        Run run = new Run(jdbc.queryForObject("select id from data_sources where code = ?", UUID.class, SOURCE_CODE));
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            for (JsonNode r : client.notices(day)) {
                run.fetched++;
                if (!KhmdhsParser.national(r)) {
                    run.above++;
                    run.skipped++;
                    continue;
                }
                try {
                    String key = keyOfCall(r);
                    run.apply(KhmdhsParser.notice(r, key), r);
                    if (r.path("cancelled").asBoolean(false)) {
                        run.apply(KhmdhsParser.cancellation(r, key), r);
                    }
                } catch (RuntimeException e) {
                    run.fail("notice", r, e);
                }
            }
            for (JsonNode r : client.cancelled(day)) {
                run.fetched++;
                if (!KhmdhsParser.national(r)) {
                    run.above++;
                    run.skipped++;
                    continue;
                }
                try {
                    run.apply(KhmdhsParser.cancellation(r, keyOfCall(r)), r);
                } catch (RuntimeException e) {
                    run.fail("cancellation", r, e);
                }
            }
            for (JsonNode r : client.awards(day)) {
                run.fetched++;
                if (!KhmdhsParser.national(r)) {
                    run.above++;
                    run.skipped++;
                    continue;
                }
                try {
                    String call = KhmdhsParser.noticeOf(r);
                    String key = call == null ? null : known(call);
                    if (key == null || r.path("cancelled").asBoolean(false)) {
                        run.withoutCall += key == null ? 1 : 0;
                        run.skipped++;
                        continue;
                    }
                    remember(KhmdhsParser.reference(r), key);
                    run.apply(KhmdhsParser.award(r, key), r);
                } catch (RuntimeException e) {
                    run.fail("award", r, e);
                }
            }
            jobs.progress(jobId, run.fetched, run.created, run.updated, run.skipped, run.failed, day.toString());
        }
        return new Counters(run.fetched, run.created, run.updated, run.skipped, run.failed, run.above,
                run.withoutCall, run.errors);
    }

    /** The procedure of a call: that of the call it amends, if any, else its own reference number. */
    String keyOfCall(JsonNode r) {
        String ref = KhmdhsParser.reference(r);
        if (ref == null) {
            throw new IllegalArgumentException("record without reference number");
        }
        String key = known(ref);
        if (key == null) {
            String amended = KhmdhsParser.amends(r);
            if (amended != null) {
                key = known(amended);
                if (key == null) {
                    // the amended call is older than our window: it joins this procedure if it arrives later
                    key = KhmdhsParser.KEY_PREFIX + amended;
                    remember(amended, key);
                }
            } else {
                key = KhmdhsParser.KEY_PREFIX + ref;
            }
            remember(ref, key);
        }
        return key;
    }

    private String known(String ref) {
        List<String> keys = jdbc.queryForList(
                "select procedure_key from khmdhs_procedures where reference_number = ?", String.class, ref);
        return keys.isEmpty() ? null : keys.getFirst();
    }

    private void remember(String ref, String key) {
        if (ref != null) {
            jdbc.update("""
                    insert into khmdhs_procedures (reference_number, procedure_key) values (?, ?)
                    on conflict (reference_number) do nothing
                    """, ref, key);
        }
    }

    private void storeRaw(UUID sourceId, String externalId, String payload) {
        jdbc.update("""
                insert into raw_notices (id, data_source_id, external_id, payload_hash, payload)
                values (?, ?, ?, ?, ?::jsonb)
                on conflict (data_source_id, external_id, payload_hash) do nothing
                """, Ids.newId(), sourceId, externalId, Tokens.sha256(payload), payload);
    }
}
