package eu.tenderintel.ingestion.rhr;

import eu.tenderintel.common.id.Ids;
import eu.tenderintel.common.id.Tokens;
import eu.tenderintel.ingestion.IngestionJobs;
import eu.tenderintel.ingestion.NormalizedNotice;
import eu.tenderintel.ingestion.TenderUpsertService;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * Imports the notices of the Estonian Public Procurement Register published in a window of days. The register
 * publishes one file a month for calls and one for awards; each month the window touches is read once and all its
 * notices are applied in publication order (notices already imported are skipped cheaply). A procedure that TED already brought in is left to TED (its
 * notices are counted, not applied), so EU notices are not stored twice.
 */
@Service
public class RhrIngestionService {

    public static final String SOURCE_CODE = "EE_RHR";
    static final int MAX_ERROR_SAMPLES = 20;
    private static final Logger log = LoggerFactory.getLogger(RhrIngestionService.class);

    private final RhrClient client;
    private final TenderUpsertService upserts;
    private final IngestionJobs jobs;
    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    RhrIngestionService(RhrClient client, TenderUpsertService upserts, IngestionJobs jobs, JdbcTemplate jdbc,
            JsonMapper json) {
        this.client = client;
        this.upserts = upserts;
        this.jobs = jobs;
        this.jdbc = jdbc;
        this.json = json;
    }

    public record Counters(int fetched, int created, int updated, int skipped, int failed, int onTed,
            List<String> errors) {
    }

    private record Parsed(NormalizedNotice notice, String xml) {
    }

    public Counters ingest(LocalDate from, LocalDate to, UUID jobId) {
        UUID sourceId = jdbc.queryForObject("select id from data_sources where code = ?", UUID.class, SOURCE_CODE);
        int fetched = 0;
        int created = 0;
        int updated = 0;
        int skipped = 0;
        int failed = 0;
        int onTed = 0;
        List<String> errors = new ArrayList<>();
        for (YearMonth month = YearMonth.from(from); !month.isAfter(YearMonth.from(to)); month = month.plusMonths(1)) {
            List<Parsed> parsed = new ArrayList<>();
            for (RhrClient.Kind kind : RhrClient.Kind.values()) {
                Path file = client.download(kind, month);
                if (file == null) {
                    log.info("RHR {} {}: no file yet", kind, month);
                    continue;
                }
                List<String> fileErrors = new ArrayList<>();
                int[] read = {0};
                YearMonth m = month;
                String fileUrl = client.url(kind, month);
                try {
                    RhrClient.notices(file, (root, xml) -> {
                        read[0]++;
                        try {
                            // the whole month: a month's file also holds notices issued just before it
                            parsed.add(new Parsed(RhrNoticeParser.parse(root, fileUrl), xml));
                        } catch (RuntimeException e) {
                            fileErrors.add(kind + " " + m + ": " + e.getClass().getSimpleName() + ": "
                                    + e.getMessage());
                        }
                    });
                } finally {
                    RhrClient.delete(file);
                }
                failed += fileErrors.size();
                fileErrors.stream().limit(Math.max(0, MAX_ERROR_SAMPLES - errors.size())).forEach(errors::add);
                log.info("RHR {} {}: {} notices read, {} unreadable", kind, month, read[0], fileErrors.size());
            }
            // calls before changes and awards of the same procedure, whatever the order of the files
            parsed.sort(Comparator.comparingLong(p -> p.notice().orderKey()));
            for (Parsed p : parsed) {
                NormalizedNotice n = p.notice();
                fetched++;
                try {
                    if (fromTed(n.procedureKey())) {
                        onTed++;
                        skipped++;
                        continue;
                    }
                    storeRaw(sourceId, n.externalId(), p.xml());
                    switch (upserts.upsert(n, sourceId)) {
                        case CREATED -> created++;
                        case UPDATED, HISTORY_ONLY -> updated++;
                        case SKIPPED -> skipped++;
                    }
                } catch (RuntimeException e) {
                    failed++;
                    if (errors.size() < MAX_ERROR_SAMPLES) {
                        errors.add(n.externalId() + ": " + e.getClass().getSimpleName() + ": " + e.getMessage());
                    }
                    log.warn("RHR notice {} failed", n.externalId(), e);
                }
            }
            jobs.progress(jobId, fetched, created, updated, skipped, failed, month.toString());
        }
        return new Counters(fetched, created, updated, skipped, failed, onTed, errors);
    }

    private boolean fromTed(String procedureKey) {
        Boolean ted = jdbc.queryForObject("""
                select exists (select 1 from tenders t
                    join tender_sources s on s.tender_id = t.id
                    join data_sources d on d.id = s.data_source_id
                    where t.procedure_key = ? and d.code = 'TED')
                """, Boolean.class, procedureKey);
        return Boolean.TRUE.equals(ted);
    }

    private void storeRaw(UUID sourceId, String externalId, String xml) {
        String payload = json.writeValueAsString(java.util.Map.of("xml", xml.replaceAll(">\\s+<", "><").strip()));
        jdbc.update("""
                insert into raw_notices (id, data_source_id, external_id, payload_hash, payload)
                values (?, ?, ?, ?, ?::jsonb)
                on conflict (data_source_id, external_id, payload_hash) do nothing
                """, Ids.newId(), sourceId, externalId, Tokens.sha256(payload), payload);
    }
}
