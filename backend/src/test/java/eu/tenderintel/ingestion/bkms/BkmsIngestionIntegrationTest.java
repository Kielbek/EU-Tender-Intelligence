package eu.tenderintel.ingestion.bkms;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import eu.tenderintel.IntegrationTest;
import eu.tenderintel.ingestion.IngestionJobs;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Two export days of real notices against a stub of the OpenData API. */
@IntegrationTest
class BkmsIngestionIntegrationTest {

    static final List<String> REQUESTS = new CopyOnWriteArrayList<>();
    static HttpServer server;

    @DynamicPropertySource
    static void stub(DynamicPropertyRegistry registry) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/notice-exports", exchange -> {
            String query = exchange.getRequestURI().getQuery();
            REQUESTS.add(query);
            String day = query.replaceAll(".*pubDay=([0-9-]+).*", "$1");
            try (InputStream in = BkmsIngestionIntegrationTest.class.getResourceAsStream("/bkms/" + day + ".zip")) {
                if (in == null || !query.contains("format=eforms.zip")) {
                    byte[] msg = "no such day".getBytes();
                    exchange.sendResponseHeaders(400, msg.length);
                    exchange.getResponseBody().write(msg);
                } else {
                    byte[] bytes = in.readAllBytes();
                    exchange.getResponseHeaders().add("Content-Type", "application/zip");
                    exchange.sendResponseHeaders(200, bytes.length);
                    exchange.getResponseBody().write(bytes);
                }
            }
            exchange.close();
        });
        server.start();
        registry.add("app.bkms.exports-url",
                () -> "http://127.0.0.1:" + server.getAddress().getPort() + "/api/notice-exports");
    }

    @Autowired
    BkmsIngestionService ingestion;
    @Autowired
    IngestionJobs jobs;
    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        REQUESTS.clear();
        jdbc.update("delete from tenders where procedure_key like 'DE-BKMS:%'");
    }

    private BkmsIngestionService.Counters run(LocalDate from, LocalDate to) {
        UUID job = jobs.create(BkmsIngestionService.SOURCE_CODE, IngestionJobs.Type.BACKFILL, "test");
        BkmsIngestionService.Counters c = ingestion.ingest(from, to, job);
        jobs.markWindow(job, from.atStartOfDay(BkmsNoticeParser.BERLIN).toInstant(),
                to.plusDays(1).atStartOfDay(BkmsNoticeParser.BERLIN).toInstant());
        jobs.markFinished(job, c.fetched(), c.created(), c.updated(), c.skipped(), c.failed(), "[]");
        return c;
    }

    @Test
    void importsNationalNoticesAndAppliesChanges() {
        BkmsIngestionService.Counters c = run(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2));
        assertThat(c.failed()).as(String.join("; ", c.errors())).isZero();
        assertThat(REQUESTS).containsExactly("pubDay=2026-12-01&format=eforms.zip",
                "pubDay=2026-12-02&format=eforms.zip");
        assertThat(c.fetched()).isEqualTo(9);
        assertThat(c.euNotices()).isEqualTo(1);
        assertThat(c.created()).isEqualTo(6);
        assertThat(c.updated()).isEqualTo(2); // the change notice and the second version of 26097998

        assertThat(jdbc.queryForObject("""
                select submission_deadline from tenders
                where procedure_key = 'DE-BKMS:0b0ae877-e08e-4326-8e70-b449667b2078'
                """, java.sql.Timestamp.class).toInstant()).isEqualTo(Instant.parse("2027-01-08T11:00:00Z"));
        assertThat(jdbc.queryForObject("""
                select r.awarded_value from tender_results r join tenders t on t.id = r.tender_id
                where t.procedure_key = 'DE-BKMS:04d2f6ed-322a-43b5-9201-3c190c9462c1'
                """, java.math.BigDecimal.class)).isEqualByComparingTo("46244.04");
        assertThat(jdbc.queryForObject("select count(*) from tenders where procedure_key like 'DE-BKMS:%' "
                + "and country_code = 'DE'", Integer.class)).isEqualTo(6);

        // Re-reading the same days changes nothing.
        BkmsIngestionService.Counters again = run(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2));
        assertThat(again.created()).isZero();
        assertThat(again.failed()).isZero();
        assertThat(jdbc.queryForObject("select status from data_sources where code = 'DE_OEFFENTLICHEVERGABE'",
                String.class)).isEqualTo("ACTIVE");
    }
}
