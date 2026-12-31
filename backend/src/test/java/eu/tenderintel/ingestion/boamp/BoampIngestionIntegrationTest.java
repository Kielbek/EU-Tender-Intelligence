package eu.tenderintel.ingestion.boamp;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import eu.tenderintel.IntegrationTest;
import eu.tenderintel.ingestion.IngestionJobs;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * BOAMP import end to end against a stub of the OpenDataSoft records endpoint: filtered by publication day and
 * family, ordered by notice number, offset paging with {@code total_count}.
 */
@IntegrationTest
class BoampIngestionIntegrationTest {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final List<JsonNode> RECORDS = new CopyOnWriteArrayList<>();
    static final List<String> REQUESTS = new CopyOnWriteArrayList<>();
    static final Pattern DAY = Pattern.compile("dateparution=date'(\\d{4}-\\d{2}-\\d{2})'");
    static JsonNode samples;
    static HttpServer server;

    @DynamicPropertySource
    static void stub(DynamicPropertyRegistry registry) throws Exception {
        try (InputStream in = BoampIngestionIntegrationTest.class.getResourceAsStream("/boamp/records.json")) {
            samples = JSON.readTree(in);
        }
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/records", exchange -> {
            Map<String, String> q = new HashMap<>();
            for (String kv : exchange.getRequestURI().getRawQuery().split("&")) {
                String[] p = kv.split("=", 2);
                q.put(p[0], URLDecoder.decode(p[1], StandardCharsets.UTF_8));
            }
            REQUESTS.add(q.get("where"));
            Matcher m = DAY.matcher(q.get("where"));
            String day = m.find() ? m.group(1) : "";
            List<JsonNode> all = RECORDS.stream()
                    .filter(r -> r.get("dateparution").asString().equals(day))
                    .filter(r -> q.get("where").contains("'" + r.get("famille").asString() + "'"))
                    .sorted((a, b) -> a.get("idweb").asString().compareTo(b.get("idweb").asString()))
                    .toList();
            int offset = Integer.parseInt(q.get("offset"));
            int limit = Integer.parseInt(q.get("limit"));
            ObjectNode body = JSON.createObjectNode();
            body.put("total_count", all.size());
            body.set("results", JSON.valueToTree(all.subList(Math.min(offset, all.size()),
                    Math.min(offset + limit, all.size()))));
            byte[] bytes = JSON.writeValueAsString(body).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        registry.add("app.boamp.records-url", () -> "http://127.0.0.1:" + server.getAddress().getPort() + "/records");
    }

    @Autowired
    BoampIngestionService ingestion;
    @Autowired
    IngestionJobs jobs;
    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        RECORDS.clear();
        REQUESTS.clear();
        jdbc.update("delete from tenders where procedure_key like 'FR-BOAMP:%'");
    }

    private BoampIngestionService.Counters run(LocalDate from, LocalDate to) {
        UUID job = jobs.create(BoampIngestionService.SOURCE_CODE, IngestionJobs.Type.BACKFILL, "test");
        BoampIngestionService.Counters c = ingestion.ingest(from, to, job);
        jobs.markFinished(job, c.fetched(), c.created(), c.updated(), c.skipped(), c.failed(), "[]");
        return c;
    }

    @Test
    void importsCorrectionsResultsAndIsIdempotent() {
        for (String name : List.of("contractNotice", "correction", "award", "mapaNotice", "dspNotice",
                "orphanCorrection")) {
            RECORDS.add(samples.get(name));
        }
        LocalDate from = LocalDate.of(2026, 12, 29);
        LocalDate to = LocalDate.of(2026, 12, 30);
        BoampIngestionService.Counters c = run(from, to);
        assertThat(c.failed()).as(String.join("; ", c.errors())).isZero();
        assertThat(c.fetched()).isEqualTo(6);
        assertThat(c.created()).isEqualTo(4); // contract, award (older procedure), MAPA, DSP
        assertThat(c.updated()).isEqualTo(1); // the correction
        assertThat(c.skipped()).isEqualTo(1); // correction of a notice published before the window
        assertThat(REQUESTS).allMatch(w -> w.contains("famille in ('FNS','MAPA','DSP')"));

        Map<String, Object> t = jdbc.queryForMap("""
                select id, status, submission_deadline, country_code, nuts_code, procedure_type, contract_type,
                       current_version_no
                from tenders where procedure_key = 'FR-BOAMP:26-125479'
                """);
        assertThat(t.get("country_code")).isEqualTo("FR");
        assertThat(t.get("nuts_code")).isEqualTo("FRL04");
        assertThat(t.get("procedure_type")).isEqualTo("fr-adapted");
        assertThat(t.get("contract_type")).isEqualTo("SUPPLIES");
        assertThat(t.get("current_version_no")).isEqualTo(2);
        assertThat(((java.sql.Timestamp) t.get("submission_deadline")).toInstant())
                .isEqualTo(Instant.parse("2027-02-05T11:00:00Z"));

        assertThat(jdbc.queryForObject("select status from tenders where procedure_key = 'FR-BOAMP:26-89686'",
                String.class)).isEqualTo("AWARDED");
        assertThat(jdbc.queryForList("""
                select o.name from tender_results r join economic_operators o on o.id = r.winner_id
                join tenders t on t.id = r.tender_id where t.procedure_key = 'FR-BOAMP:26-89686' order by o.name
                """, String.class)).containsExactly("ACO AMENAGEMENT", "EBGI");

        BoampIngestionService.Counters again = run(from, to);
        assertThat(again.created()).isZero();
        assertThat(again.failed()).isZero();
        assertThat(jdbc.queryForObject("select status from data_sources where code = 'FR_BOAMP'", String.class))
                .isEqualTo("ACTIVE");
    }

    @Test
    void cancellationOfKnownProcedure() {
        ObjectNode notice = (ObjectNode) samples.get("contractNotice").deepCopy();
        notice.put("idweb", "26-118973");
        notice.put("dateparution", "2026-12-22");
        RECORDS.add(notice);
        RECORDS.add(samples.get("cancellation"));
        BoampIngestionService.Counters c = run(LocalDate.of(2026, 12, 22), LocalDate.of(2026, 12, 22));
        assertThat(c.failed()).as(String.join("; ", c.errors())).isZero();
        assertThat(jdbc.queryForObject("select status from tenders where procedure_key = 'FR-BOAMP:26-118973'",
                String.class)).isEqualTo("CANCELLED");
    }
}
