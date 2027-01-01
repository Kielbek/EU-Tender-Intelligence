package eu.tenderintel.ingestion.iub;

import eu.tenderintel.common.id.Ids;
import eu.tenderintel.common.id.Tokens;
import eu.tenderintel.config.AppProperties;
import eu.tenderintel.ingestion.IngestionJobs;
import eu.tenderintel.ingestion.NormalizedNotice;
import eu.tenderintel.ingestion.TenderUpsertService;
import eu.tenderintel.ingestion.TenderUpsertService.Outcome;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * Imports national Latvian notices (below the EU thresholds) from the IUB open data, one publication day at a time.
 * Notices under EU directives and contract execution reports in the same files are skipped. Within a day, notices are
 * applied in the order of their re-publication chains ("clonedFrom"), since the file is not in publication order.
 */
@Service
public class IubIngestionService {

    public static final String SOURCE_CODE = "LV_IUB";
    static final int MAX_ERROR_SAMPLES = 20;
    private static final Logger log = LoggerFactory.getLogger(IubIngestionService.class);

    private final IubClient client;
    private final TenderUpsertService upserts;
    private final IngestionJobs jobs;
    private final JdbcTemplate jdbc;
    private final AppProperties.Iub props;

    IubIngestionService(IubClient client, TenderUpsertService upserts, IngestionJobs jobs, JdbcTemplate jdbc,
            AppProperties props) {
        this.client = client;
        this.upserts = upserts;
        this.jobs = jobs;
        this.jdbc = jdbc;
        this.props = props.iub();
    }

    public record Counters(int fetched, int created, int updated, int skipped, int failed, int euNotices,
            List<String> errors) {
    }

    record Item(JsonNode node, int depth, String rootId) {
    }

    public Counters ingest(LocalDate from, LocalDate to, UUID jobId) {
        UUID sourceId = jdbc.queryForObject("select id from data_sources where code = ?", UUID.class, SOURCE_CODE);
        int fetched = 0;
        int created = 0;
        int updated = 0;
        int skipped = 0;
        int failed = 0;
        int other = 0;
        List<String> errors = new ArrayList<>();
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            List<JsonNode> notices = client.notices(day);
            String fileUrl = client.fileUrl(day);
            for (Item item : ordered(notices)) {
                fetched++;
                JsonNode node = item.node();
                String id = IubNoticeParser.text(node, "identifier");
                try {
                    if (!IubNoticeParser.national(node)) {
                        other++;
                        skipped++;
                        continue;
                    }
                    NormalizedNotice n = IubNoticeParser.parse(node, day, item.depth(), item.rootId(), fileUrl);
                    storeRaw(sourceId, n.externalId(), n.rawJson());
                    Outcome outcome = upserts.upsert(n, sourceId);
                    switch (outcome) {
                        case CREATED -> created++;
                        case UPDATED, HISTORY_ONLY -> updated++;
                        case SKIPPED -> skipped++;
                    }
                } catch (RuntimeException e) {
                    failed++;
                    if (errors.size() < MAX_ERROR_SAMPLES) {
                        errors.add(day + "/" + id + ": " + e.getClass().getSimpleName() + ": " + e.getMessage());
                    }
                    log.warn("IUB notice {} of {} failed", id, day, e);
                }
            }
            jobs.progress(jobId, fetched, created, updated, skipped, failed, day.toString());
            pause();
        }
        return new Counters(fetched, created, updated, skipped, failed, other, errors);
    }

    /**
     * The notices of a day with their depth in the re-publication chain (following "clonedFrom" within the day and
     * across days: an earlier day's original has depth 0 there, so the copy here only needs to come later), sorted by
     * depth so that an original is applied before its copies.
     */
    static List<Item> ordered(List<JsonNode> notices) {
        Map<String, JsonNode> byId = new HashMap<>();
        for (JsonNode n : notices) {
            String id = IubNoticeParser.text(n, "identifier");
            if (id != null) {
                byId.put(id, n);
            }
        }
        List<Item> out = new ArrayList<>(notices.size());
        for (JsonNode n : notices) {
            int depth = 0;
            String root = IubNoticeParser.text(n, "identifier");
            JsonNode cur = n;
            while (depth < 50) {
                String parent = IubNoticeParser.text(IubNoticeParser.obj(cur, "clonedFrom"), "identifier");
                if (parent == null) {
                    break;
                }
                depth++;
                root = parent;
                cur = byId.get(parent);
                if (cur == null) {
                    break;
                }
            }
            out.add(new Item(n, depth, root));
        }
        out.sort(Comparator.comparingInt(Item::depth));
        return out;
    }

    private void storeRaw(UUID sourceId, String externalId, String payload) {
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
