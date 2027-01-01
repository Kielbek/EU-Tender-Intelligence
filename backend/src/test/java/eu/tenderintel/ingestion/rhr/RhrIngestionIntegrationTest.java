package eu.tenderintel.ingestion.rhr;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import eu.tenderintel.IntegrationTest;
import eu.tenderintel.ingestion.IngestionJobs;
import eu.tenderintel.ingestion.NormalizedNotice;
import eu.tenderintel.ingestion.TenderUpsertService;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Real notices of the Estonian register (December 2026) against a stub of its open data: calls, changes and awards
 * of four national procedures, a duplicated notice, and one procedure that TED already brought in. The January file
 * does not exist yet (412, as the register answers).
 */
@IntegrationTest
class RhrIngestionIntegrationTest {

    static final List<String> REQUESTS = new CopyOnWriteArrayList<>();
    static HttpServer server;

    @DynamicPropertySource
    static void stub(DynamicPropertyRegistry registry) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath(); // /notice/2026/month/12/xml
            REQUESTS.add(path);
            String[] p = path.split("/");
            String file = "/rhr/" + p[1] + "-" + p[2] + "-" + String.format("%02d", Integer.parseInt(p[4])) + ".xml";
            try (InputStream in = RhrIngestionIntegrationTest.class.getResourceAsStream(file)) {
                if (in == null) {
                    byte[] body = "[{\"message\":\"SINGLE__OPEN_DATA_XML_NOT_FOUND\"}]".getBytes();
                    exchange.sendResponseHeaders(412, body.length);
                    exchange.getResponseBody().write(body);
                } else {
                    byte[] bytes = in.readAllBytes();
                    exchange.sendResponseHeaders(200, bytes.length);
                    exchange.getResponseBody().write(bytes);
                }
            }
            exchange.close();
        });
        server.start();
        registry.add("app.rhr.opendata-url", () -> "http://127.0.0.1:" + server.getAddress().getPort());
    }

    @Autowired
    RhrIngestionService ingestion;
    @Autowired
    TenderUpsertService upserts;
    @Autowired
    IngestionJobs jobs;
    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void clean() throws Exception {
        REQUESTS.clear();
        jdbc.update("""
                delete from tenders where procedure_key in ('eforms:15c69066-d94f-46b5-86df-1cd1c60967d1',
                    'eforms:03dbb27d-7575-495e-983f-c2764d78cab1', 'eforms:9e93f660-87e2-46dd-b4d3-04e99c658d8c',
                    'eforms:0409673f-ab1f-4b64-b770-f5a7909312ce', 'eforms:5093afaa-1dcc-42f8-9154-0c7503c2aa80')
                """);
        // the "Microsofti litsentsid" procedure, as if imported from TED before
        List<NormalizedNotice> calls = new ArrayList<>();
        RhrClient.notices(Path.of(getClass().getResource("/rhr/notice-2026-12.xml").toURI()),
                (root, xml) -> calls.add(RhrNoticeParser.parse(root, "https://example.invalid/file.xml")));
        NormalizedNotice ted = calls.stream().filter(n -> n.externalId().startsWith("164abb99")).findFirst()
                .orElseThrow();
        UUID tedSource = jdbc.queryForObject("select id from data_sources where code = 'TED'", UUID.class);
        upserts.upsert(ted, tedSource);
    }

    private RhrIngestionService.Counters run(LocalDate from, LocalDate to) {
        UUID job = jobs.create(RhrIngestionService.SOURCE_CODE, IngestionJobs.Type.BACKFILL, "test");
        RhrIngestionService.Counters c = ingestion.ingest(from, to, job);
        jobs.markWindow(job, from.atStartOfDay(RhrNoticeParser.TALLINN).toInstant(),
                to.plusDays(1).atStartOfDay(RhrNoticeParser.TALLINN).toInstant());
        jobs.markFinished(job, c.fetched(), c.created(), c.updated(), c.skipped(), c.failed(), "[]");
        return c;
    }

    private String status(String folder) {
        return jdbc.queryForObject("select status from tenders where procedure_key = ?", String.class,
                "eforms:" + folder);
    }

    @Test
    void importsNationalProceduresAndLeavesTedOnesToTed() {
        RhrIngestionService.Counters c = run(LocalDate.of(2026, 12, 20), LocalDate.of(2027, 1, 5));
        assertThat(c.failed()).as(String.join("; ", c.errors())).isZero();
        assertThat(REQUESTS).containsExactly("/notice/2026/month/12/xml", "/notice_award/2026/month/12/xml",
                "/notice/2027/month/1/xml", "/notice_award/2027/month/1/xml");
        assertThat(c.fetched()).isEqualTo(14);
        assertThat(c.onTed()).isEqualTo(2);
        assertThat(c.created()).isEqualTo(4);
        assertThat(c.updated()).isEqualTo(7);
        assertThat(c.skipped()).isEqualTo(3); // 2 of the TED procedure, 1 duplicate notice

        assertThat(status("15c69066-d94f-46b5-86df-1cd1c60967d1")).isEqualTo("AWARDED");
        assertThat(status("9e93f660-87e2-46dd-b4d3-04e99c658d8c")).isEqualTo("AWARDED");
        assertThat(status("03dbb27d-7575-495e-983f-c2764d78cab1")).isEqualTo("CLOSED"); // no winner
        assertThat(jdbc.queryForObject("""
                select count(*) from tender_versions v join tenders t on t.id = v.tender_id
                where t.procedure_key = 'eforms:15c69066-d94f-46b5-86df-1cd1c60967d1'
                """, Integer.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("""
                select r.awarded_value from tender_results r join tenders t on t.id = r.tender_id
                where t.procedure_key = 'eforms:15c69066-d94f-46b5-86df-1cd1c60967d1'
                """, java.math.BigDecimal.class)).isEqualByComparingTo("16812");
        assertThat(jdbc.queryForObject("""
                select procedure_type from tenders where procedure_key = 'eforms:03dbb27d-7575-495e-983f-c2764d78cab1'
                """, String.class)).isEqualTo("ee-grant");
        // the TED procedure got nothing from the register
        assertThat(jdbc.queryForObject("""
                select count(*) from tender_sources s join tenders t on t.id = s.tender_id
                join data_sources d on d.id = s.data_source_id
                where t.procedure_key = 'eforms:5093afaa-1dcc-42f8-9154-0c7503c2aa80' and d.code = 'EE_RHR'
                """, Integer.class)).isZero();

        RhrIngestionService.Counters again = run(LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 31));
        assertThat(again.created()).isZero();
        assertThat(again.updated()).isZero();
        assertThat(again.failed()).isZero();
        assertThat(jdbc.queryForObject("select status from data_sources where code = 'EE_RHR'", String.class))
                .isEqualTo("ACTIVE");
    }
}
