package eu.tenderintel.ingestion.bkms;

import eu.tenderintel.common.id.Ids;
import eu.tenderintel.common.id.Tokens;
import eu.tenderintel.config.AppProperties;
import eu.tenderintel.ingestion.ChangeKind;
import eu.tenderintel.ingestion.IngestionJobs;
import eu.tenderintel.ingestion.NormalizedNotice;
import eu.tenderintel.ingestion.TenderUpsertService;
import eu.tenderintel.ingestion.TenderUpsertService.Outcome;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * Imports national German notices (below the EU thresholds) from the Bekanntmachungsservice, one publication day at a
 * time. Notices under an EU directive are in the same export but are skipped: the service forwards them to TED and
 * they are imported from there. Versions of a notice ({@code …-1}, {@code …-2}) are applied in order.
 */
@Service
public class BkmsIngestionService {

    public static final String SOURCE_CODE = "DE_OEFFENTLICHEVERGABE";
    static final int MAX_ERROR_SAMPLES = 20;
    private static final Logger log = LoggerFactory.getLogger(BkmsIngestionService.class);

    private final BkmsClient client;
    private final TenderUpsertService upserts;
    private final IngestionJobs jobs;
    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final AppProperties.Bkms props;

    BkmsIngestionService(BkmsClient client, TenderUpsertService upserts, IngestionJobs jobs, JdbcTemplate jdbc,
            JsonMapper json, AppProperties props) {
        this.client = client;
        this.upserts = upserts;
        this.jobs = jobs;
        this.jdbc = jdbc;
        this.json = json;
        this.props = props.bkms();
    }

    public record Counters(int fetched, int created, int updated, int skipped, int failed, int euNotices,
            List<String> errors) {
    }

    public Counters ingest(LocalDate from, LocalDate to, UUID jobId) {
        UUID sourceId = jdbc.queryForObject("select id from data_sources where code = ?", UUID.class, SOURCE_CODE);
        int fetched = 0;
        int created = 0;
        int updated = 0;
        int skipped = 0;
        int failed = 0;
        int eu = 0;
        List<String> errors = new ArrayList<>();
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            Path zip = client.download(day);
            try {
                for (BkmsClient.Notice notice : client.notices(zip)) {
                    fetched++;
                    try {
                        if (notice.root() == null) {
                            throw new IllegalArgumentException("not well-formed XML");
                        }
                        if (!BkmsNoticeParser.national(notice.root())) {
                            eu++;
                            skipped++;
                            continue;
                        }
                        NormalizedNotice n = BkmsNoticeParser.parse(notice.root(), day);
                        storeRaw(sourceId, n.externalId(), notice.xml());
                        if (n.changeKind() == ChangeKind.CHANGE && !procedureKnown(n.procedureKey())) {
                            // change of a notice published before our window; kept raw for a later backfill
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
                            errors.add(notice.file() + ": " + e.getClass().getSimpleName() + ": " + e.getMessage());
                        }
                        log.warn("Bekanntmachungsservice notice {} failed", notice.file(), e);
                    }
                }
            } finally {
                BkmsClient.delete(zip);
            }
            jobs.progress(jobId, fetched, created, updated, skipped, failed, day.toString());
            pause();
        }
        return new Counters(fetched, created, updated, skipped, failed, eu, errors);
    }

    private boolean procedureKnown(String procedureKey) {
        Integer n = jdbc.queryForObject("select count(*) from tenders where procedure_key = ?", Integer.class,
                procedureKey);
        return n != null && n > 0;
    }

    private void storeRaw(UUID sourceId, String externalId, String xml) {
        String payload = json.writeValueAsString(java.util.Map.of("xml", xml.replaceAll(">\\s+<", "><").strip()));
        jdbc.update("""
                insert into raw_notices (id, data_source_id, external_id, payload_hash, payload)
                values (?, ?, ?, ?, ?::jsonb)
                on conflict (data_source_id, external_id, payload_hash) do nothing
                """, Ids.newId(), sourceId, externalId, Tokens.sha256(payload), payload);
    }

    private void pause() {
        try {
            Thread.sleep(props.pauseBetweenDays().toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
