package eu.tenderintel.ingestion.placsp;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import eu.tenderintel.IntegrationTest;
import eu.tenderintel.ingestion.IngestionJobs;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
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

/**
 * PLACSP import end to end against a stub serving the real test entries as a two-file chain: the head file holds the
 * changes from 30 Dec on and links ({@code rel="next"}) to the file with the older ones.
 */
@IntegrationTest
class PlacspIngestionIntegrationTest {

    static final List<String> REQUESTS = new CopyOnWriteArrayList<>();
    static final Instant CUT = Instant.parse("2026-12-30T00:00:00Z");
    static String head;
    static String older;
    static HttpServer server;

    @DynamicPropertySource
    static void stub(DynamicPropertyRegistry registry) throws Exception {
        String feed;
        try (InputStream in = PlacspIngestionIntegrationTest.class.getResourceAsStream("/placsp/feed.atom")) {
            feed = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        String start = feed.substring(0, feed.indexOf("<title>"));
        List<String> newer = new ArrayList<>();
        List<String> old = new ArrayList<>();
        Matcher m = Pattern.compile("<entry>.*?</entry>", Pattern.DOTALL).matcher(feed);
        Pattern upd = Pattern.compile("<updated>([^<]+)</updated>");
        while (m.find()) {
            Matcher u = upd.matcher(m.group());
            u.find();
            (OffsetDateTime.parse(u.group(1)).toInstant().isBefore(CUT) ? old : newer).add(m.group());
        }
        head = start + "<link href=\"" + base + "/older.atom\" rel=\"next\"/>\n" + String.join("\n", newer) + "</feed>";
        older = start + String.join("\n", old) + "</feed>";
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            REQUESTS.add(path);
            String body = path.endsWith("older.atom") ? older : head;
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/atom+xml");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        registry.add("app.placsp.feed-urls", () -> base + "/head.atom");
    }

    @Autowired
    PlacspIngestionService ingestion;
    @Autowired
    IngestionJobs jobs;
    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        REQUESTS.clear();
        jdbc.update("delete from tenders where procedure_key like 'ES-PLACSP:%'");
    }

    private PlacspIngestionService.Counters run(Instant since) {
        UUID job = jobs.create(PlacspIngestionService.SOURCE_CODE, IngestionJobs.Type.BACKFILL, "test");
        PlacspIngestionService.Counters c = ingestion.ingest(since, job);
        jobs.markWindow(job, since, c.newest());
        jobs.markFinished(job, c.fetched(), c.created(), c.updated(), c.skipped(), c.failed(), "[]");
        return c;
    }

    @Test
    void followsTheChainAppliesVersionsInOrderAndSkipsTedFolders() {
        PlacspIngestionService.Counters c = run(Instant.parse("2026-12-20T00:00:00Z"));
        assertThat(c.failed()).as(String.join("; ", c.errors())).isZero();
        assertThat(REQUESTS).containsExactly("/head.atom", "/older.atom");
        assertThat(c.fetched()).isEqualTo(8);
        assertThat(c.aboveThreshold()).isEqualTo(1);
        assertThat(c.created()).isEqualTo(5); // PUB of 21087858, PRE, EV, PUB with lots, ADJ
        assertThat(c.updated()).isEqualTo(1); // EV of 21087858 on top of its PUB
        assertThat(c.skipped()).isEqualTo(2); // above threshold + cancellation of a folder we never had
        assertThat(c.newest()).isEqualTo(OffsetDateTime.parse("2026-12-31T19:53:49.819+01:00").toInstant());

        Map<String, Object> t = jdbc.queryForMap("""
                select id, current_version_no, nuts_code, country_code from tenders
                where procedure_key = 'ES-PLACSP:licitacionesPerfilContratante/21087858'
                """);
        assertThat(t.get("current_version_no")).isEqualTo(2);
        assertThat(t.get("nuts_code")).isEqualTo("ES422");
        assertThat(jdbc.queryForObject("select count(*) from tenders where procedure_key = "
                + "'ES-PLACSP:licitacionesPerfilContratante/20586305'", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select status from tenders where procedure_key = "
                + "'ES-PLACSP:licitacionesPerfilContratante/20957039'", String.class)).isEqualTo("AWARDED");
        assertThat(jdbc.queryForObject("""
                select r.awarded_value from tender_results r join tenders t on t.id = r.tender_id
                where t.procedure_key = 'ES-PLACSP:licitacionesPerfilContratante/20957039'
                """, java.math.BigDecimal.class)).isEqualByComparingTo("111060.67");
        assertThat(jdbc.queryForObject("select count(*) from tender_lots l join tenders t on t.id = l.tender_id "
                + "where t.procedure_key = 'ES-PLACSP:licitacionesPerfilContratante/21241424'", Integer.class))
                .isEqualTo(3);
        // One raw entry per folder (the newest).
        assertThat(jdbc.queryForObject("""
                select count(*) from raw_notices r join data_sources d on d.id = r.data_source_id
                where d.code = 'ES_PLACSP' and r.external_id = 'ES-PLACSP:licitacionesPerfilContratante/21087858'
                """, Integer.class)).isEqualTo(1);

        // Next run from the newest change: the head file reaches back far enough, nothing new.
        REQUESTS.clear();
        PlacspIngestionService.Counters again = run(c.newest());
        assertThat(REQUESTS).containsExactly("/head.atom");
        assertThat(again.fetched()).isZero();
        assertThat(jdbc.queryForObject("select status from data_sources where code = 'ES_PLACSP'", String.class))
                .isEqualTo("ACTIVE");
    }
}
