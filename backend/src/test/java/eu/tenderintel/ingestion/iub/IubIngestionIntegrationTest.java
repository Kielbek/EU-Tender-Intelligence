package eu.tenderintel.ingestion.iub;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import eu.tenderintel.IntegrationTest;
import eu.tenderintel.ingestion.IngestionJobs;
import java.io.InputStream;
import java.net.InetSocketAddress;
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

/** Three days of real IUB notices against a stub of open.iub.gov.lv; the other days have no file (404). */
@IntegrationTest
class IubIngestionIntegrationTest {

    static final List<String> REQUESTS = new CopyOnWriteArrayList<>();
    static HttpServer server;

    @DynamicPropertySource
    static void stub(DynamicPropertyRegistry registry) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/data/notice/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            REQUESTS.add(path);
            String file = path.substring(path.lastIndexOf('/') + 1);
            try (InputStream in = IubIngestionIntegrationTest.class.getResourceAsStream("/iub/" + file)) {
                if (in == null) {
                    exchange.sendResponseHeaders(404, -1);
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
        registry.add("app.iub.notices-url",
                () -> "http://127.0.0.1:" + server.getAddress().getPort() + "/data/notice");
    }

    @Autowired
    IubIngestionService ingestion;
    @Autowired
    IngestionJobs jobs;
    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        REQUESTS.clear();
        jdbc.update("delete from tenders where procedure_key like 'LV-IUB:%'");
    }

    private IubIngestionService.Counters run(LocalDate from, LocalDate to) {
        UUID job = jobs.create(IubIngestionService.SOURCE_CODE, IngestionJobs.Type.BACKFILL, "test");
        IubIngestionService.Counters c = ingestion.ingest(from, to, job);
        jobs.markWindow(job, from.atStartOfDay(IubNoticeParser.RIGA).toInstant(),
                to.plusDays(1).atStartOfDay(IubNoticeParser.RIGA).toInstant());
        jobs.markFinished(job, c.fetched(), c.created(), c.updated(), c.skipped(), c.failed(), "[]");
        return c;
    }

    @Test
    void importsNationalNoticesAndFollowsTheProcedure() {
        IubIngestionService.Counters c = run(LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 14));
        assertThat(c.failed()).as(String.join("; ", c.errors())).isZero();
        assertThat(REQUESTS).hasSize(13).first().isEqualTo("/data/notice/2026/12/02-12-2026.json");
        assertThat(c.fetched()).isEqualTo(12);
        assertThat(c.euNotices()).isEqualTo(2); // one under an EU directive, one execution report
        assertThat(c.created()).isEqualTo(7);
        assertThat(c.updated()).isEqualTo(3); // the copy on 8 Dec, the copy within 8 Dec, the result on 14 Dec

        // competition (2 Dec) → changed copy (8 Dec) → closed without a winner (14 Dec): one tender
        assertThat(jdbc.queryForObject("""
                select count(*) from tenders where procedure_key like 'LV-IUB:cd6fa82d-%'
                """, Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                select status from tenders where procedure_key like 'LV-IUB:cd6fa82d-%'
                """, String.class)).isEqualTo("CLOSED");
        assertThat(jdbc.queryForObject("""
                select count(*) from tender_versions v join tenders t on t.id = v.tender_id
                where t.procedure_key like 'LV-IUB:cd6fa82d-%'
                """, Integer.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("""
                select r.awarded_value from tender_results r join tenders t on t.id = r.tender_id
                where t.procedure_key like 'LV-IUB:64617dc2-%'
                """, java.math.BigDecimal.class)).isEqualByComparingTo("626118.19");
        assertThat(jdbc.queryForObject("select count(*) from tenders where procedure_key like 'LV-IUB:%' "
                + "and country_code = 'LV'", Integer.class)).isEqualTo(7);

        // Re-reading the same days changes nothing.
        IubIngestionService.Counters again = run(LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 14));
        assertThat(again.created()).isZero();
        assertThat(again.failed()).isZero();
        assertThat(jdbc.queryForObject("select status from data_sources where code = 'LV_IUB'", String.class))
                .isEqualTo("ACTIVE");
    }
}
