package eu.tenderintel.ingestion.placsp;

import eu.tenderintel.common.id.Ids;
import eu.tenderintel.common.id.Tokens;
import eu.tenderintel.config.AppProperties;
import eu.tenderintel.ingestion.ChangeKind;
import eu.tenderintel.ingestion.IngestionJobs;
import eu.tenderintel.ingestion.NormalizedNotice;
import eu.tenderintel.ingestion.TenderUpsertService;
import eu.tenderintel.ingestion.TenderUpsertService.Outcome;
import java.io.IOException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Imports the changes published in the PLACSP feeds since {@code since}: for each feed, follows the chain from the
 * newest file back to the first file reaching {@code since}, then applies the entries oldest first, so versions are
 * created in order. Entries above the EU thresholds are skipped (TED). One bad entry never stops the run.
 */
@Service
public class PlacspIngestionService {

    public static final String SOURCE_CODE = "ES_PLACSP";
    static final int MAX_ERROR_SAMPLES = 20;
    private static final Logger log = LoggerFactory.getLogger(PlacspIngestionService.class);

    private final PlacspFeedClient client;
    private final TenderUpsertService upserts;
    private final IngestionJobs jobs;
    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final AppProperties.Placsp props;

    PlacspIngestionService(PlacspFeedClient client, TenderUpsertService upserts, IngestionJobs jobs,
            JdbcTemplate jdbc, JsonMapper json, AppProperties props) {
        this.client = client;
        this.upserts = upserts;
        this.jobs = jobs;
        this.jdbc = jdbc;
        this.json = json;
        this.props = props.placsp();
    }

    /** {@code newest} = time of the newest change applied (the next run starts there). */
    public record Counters(int fetched, int created, int updated, int skipped, int failed, int aboveThreshold,
            Instant newest, List<String> errors) {
    }

    public Counters ingest(Instant since, UUID jobId) {
        UUID sourceId = jdbc.queryForObject("select id from data_sources where code = ?", UUID.class, SOURCE_CODE);
        int fetched = 0;
        int created = 0;
        int updated = 0;
        int skipped = 0;
        int failed = 0;
        int above = 0;
        Instant newest = since;
        List<String> errors = new ArrayList<>();
        for (String feed : props.feedUrls()) {
            List<PlacspFeedClient.FeedFile> files = new ArrayList<>();
            try {
                String url = feed;
                while (url != null && files.size() < props.maxFilesPerRun()) {
                    PlacspFeedClient.FeedFile f = client.download(url);
                    files.add(f);
                    if (f.oldestUpdated() == null || !OffsetDateTime.parse(f.oldestUpdated()).toInstant()
                            .isAfter(since)) {
                        break; // this file reaches back to the last run
                    }
                    url = f.next();
                    pause();
                }
                if (files.size() >= props.maxFilesPerRun()) {
                    log.warn("PLACSP {}: stopped after {} files; older changes are not imported in this run", feed,
                            files.size());
                }
                // Oldest file first, entries oldest first.
                for (int i = files.size() - 1; i >= 0; i--) {
                    for (PlacspFeedClient.Entry e : client.entries(files.get(i))) {
                        String updatedText = PlacspEntryParser.text(PlacspEntryParser.child(e.element(), "updated"));
                        Instant at = updatedText == null ? null : OffsetDateTime.parse(updatedText).toInstant();
                        if (at == null || !at.isAfter(since)) {
                            continue;
                        }
                        fetched++;
                        if (at.isAfter(newest)) {
                            newest = at;
                        }
                        if (PlacspEntryParser.aboveThreshold(e.element())) {
                            above++;
                            skipped++;
                            continue;
                        }
                        String id = PlacspEntryParser.text(PlacspEntryParser.child(e.element(), "id"));
                        try {
                            NormalizedNotice n = PlacspEntryParser.parse(e.element());
                            storeRaw(sourceId, n.procedureKey(), updatedText, e.xml());
                            if (n.changeKind() == ChangeKind.CANCELLATION && !procedureKnown(n.procedureKey())) {
                                skipped++; // cancellation of a procedure we never had
                                continue;
                            }
                            Outcome outcome = upserts.upsert(n, sourceId);
                            switch (outcome) {
                                case CREATED -> created++;
                                case UPDATED, HISTORY_ONLY -> updated++;
                                case SKIPPED -> skipped++;
                            }
                        } catch (RuntimeException ex) {
                            failed++;
                            if (errors.size() < MAX_ERROR_SAMPLES) {
                                errors.add(id + ": " + ex.getClass().getSimpleName() + ": " + ex.getMessage());
                            }
                            log.warn("PLACSP entry {} failed", id, ex);
                        }
                    }
                    jobs.progress(jobId, fetched, created, updated, skipped, failed, feed + "#" + i);
                }
            } catch (IOException e) {
                throw new IllegalStateException("PLACSP feed file unreadable: " + e.getMessage(), e);
            } finally {
                files.forEach(f -> PlacspFeedClient.delete(f.path()));
            }
        }
        return new Counters(fetched, created, updated, skipped, failed, above, newest, errors);
    }

    private boolean procedureKnown(String procedureKey) {
        Integer n = jdbc.queryForObject("select count(*) from tenders where procedure_key = ?", Integer.class,
                procedureKey);
        return n != null && n > 0;
    }

    /** Only the newest state of a folder is kept (every entry is the full folder; older ones are in the versions). */
    private void storeRaw(UUID sourceId, String procedureKey, String updated, String xml) {
        ObjectNode payload = json.createObjectNode();
        payload.put("updated", updated);
        payload.put("xml", xml);
        String body = payload.toString();
        jdbc.update("delete from raw_notices where data_source_id = ? and external_id = ?", sourceId, procedureKey);
        jdbc.update("""
                insert into raw_notices (id, data_source_id, external_id, payload_hash, payload)
                values (?, ?, ?, ?, ?::jsonb)
                on conflict (data_source_id, external_id, payload_hash) do nothing
                """, Ids.newId(), sourceId, procedureKey, Tokens.sha256(body), body);
    }

    private void pause() {
        try {
            Thread.sleep(props.pauseBetweenFiles().toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
