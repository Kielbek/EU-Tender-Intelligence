package eu.tenderintel.ingestion.khmdhs;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import eu.tenderintel.IntegrationTest;
import eu.tenderintel.ingestion.IngestionJobs;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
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
 * Real ΚΗΜΔΗΣ records against a stub of the API: calls entered on 14 Dec (the originals), amendments, a cancelled
 * call, a direct-award invitation and an above-threshold notice on 15 Dec, cancellations of 15 Dec and awards of
 * 15 Dec (two of known calls, one direct award without a call). The first request of each search is answered 429.
 */
@IntegrationTest
class KhmdhsIngestionIntegrationTest {

    static final List<String> REQUESTS = new CopyOnWriteArrayList<>();
    static final Pattern CRITERIA = Pattern.compile("\"(dateFrom|cancelDateFrom)\":\"([0-9-]+)\"");
    static HttpServer server;

    @DynamicPropertySource
    static void stub(DynamicPropertyRegistry registry) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String resource = exchange.getRequestURI().getPath().substring(1);
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Matcher m = CRITERIA.matcher(body);
            String file = !m.find() ? null
                    : ("cancelDateFrom".equals(m.group(1)) ? "cancelled" : resource) + "-" + m.group(2);
            String request = resource + " " + body + " " + exchange.getRequestURI().getQuery();
            boolean first = !REQUESTS.contains(request);
            REQUESTS.add(request);
            if (first && "notice-2026-12-15".equals(file)) {
                exchange.sendResponseHeaders(429, -1); // the API's rate limit
                exchange.close();
                return;
            }
            try (InputStream in = file == null ? null
                    : KhmdhsIngestionIntegrationTest.class.getResourceAsStream("/khmdhs/" + file + ".json")) {
                if (in == null) {
                    exchange.sendResponseHeaders(404, -1); // "no data"
                } else {
                    byte[] bytes = in.readAllBytes();
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, bytes.length);
                    exchange.getResponseBody().write(bytes);
                }
            }
            exchange.close();
        });
        server.start();
        registry.add("app.khmdhs.api-url", () -> "http://127.0.0.1:" + server.getAddress().getPort());
    }

    @Autowired
    KhmdhsIngestionService ingestion;
    @Autowired
    IngestionJobs jobs;
    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        REQUESTS.clear();
        jdbc.update("delete from tenders where procedure_key like 'GR-KHMDHS:%'");
        jdbc.update("delete from khmdhs_procedures");
    }

    private KhmdhsIngestionService.Counters run(LocalDate from, LocalDate to) {
        UUID job = jobs.create(KhmdhsIngestionService.SOURCE_CODE, IngestionJobs.Type.BACKFILL, "test");
        KhmdhsIngestionService.Counters c = ingestion.ingest(from, to, job);
        jobs.markWindow(job, from.atStartOfDay(KhmdhsParser.ATHENS).toInstant(),
                to.plusDays(1).atStartOfDay(KhmdhsParser.ATHENS).toInstant());
        jobs.markFinished(job, c.fetched(), c.created(), c.updated(), c.skipped(), c.failed(), "[]");
        return c;
    }

    private String status(String key) {
        return jdbc.queryForObject("select status from tenders where procedure_key = ?", String.class, key);
    }

    @Test
    void importsCallsAmendmentsCancellationsAndAwards() {
        KhmdhsIngestionService.Counters c = run(LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 15));
        assertThat(c.failed()).as(String.join("; ", c.errors())).isZero();
        assertThat(c.fetched()).isEqualTo(4 + 6 + 2 + 3);
        assertThat(c.aboveThreshold()).isEqualTo(1);
        assertThat(c.awardsWithoutCall()).isEqualTo(1);
        // 4 originals, then the invitation, the cancelled call and the open call; 26PROC020439475 is known only
        // from its cancellation
        assertThat(c.created()).isEqualTo(8);
        // 2 amendments, the same-day cancellation, 2 awards
        assertThat(c.updated()).isEqualTo(5);

        assertThat(jdbc.queryForObject("select count(*) from tenders where procedure_key like 'GR-KHMDHS:%'",
                Integer.class)).isEqualTo(8);
        assertThat(status("GR-KHMDHS:26PROC020446538")).isEqualTo("CANCELLED");
        assertThat(status("GR-KHMDHS:26PROC020439475")).isEqualTo("CANCELLED");
        assertThat(status("GR-KHMDHS:26PROC019635153")).isEqualTo("AWARDED");
        assertThat(jdbc.queryForObject("""
                select count(*) from tender_versions v join tenders t on t.id = v.tender_id
                where t.procedure_key = 'GR-KHMDHS:26PROC020375180'
                """, Integer.class)).isEqualTo(2); // the call and its amendment
        assertThat(jdbc.queryForObject("""
                select r.awarded_value from tender_results r join tenders t on t.id = r.tender_id
                where t.procedure_key = 'GR-KHMDHS:26PROC020162465'
                """, java.math.BigDecimal.class)).isEqualByComparingTo("3814.3");

        KhmdhsIngestionService.Counters again = run(LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 15));
        assertThat(again.created()).isZero();
        assertThat(again.failed()).isZero();
        assertThat(jdbc.queryForObject("select status from data_sources where code = 'GR_KHMDHS'", String.class))
                .isEqualTo("ACTIVE");
    }
}
