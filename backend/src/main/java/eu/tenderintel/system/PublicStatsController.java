package eu.tenderintel.system;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Live coverage figures for the public landing page: counted from the database on request, never typed in by hand.
 */
@RestController
@Tag(name = "System", description = "Status i informacje publiczne")
class PublicStatsController {

    private final JdbcTemplate jdbc;

    PublicStatsController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** {@code sources}: codes of notice sources that are active and implemented (TED and national portals). */
    public record PublicStats(long openTenders, long countries, List<String> sources, Instant lastImportAt) {
    }

    @GetMapping("/api/v1/system/coverage")
    @Operation(summary = "Liczba otwartych przetargów, krajów i aktywnych źródeł (do strony publicznej)")
    ResponseEntity<PublicStats> coverage() {
        PublicStats stats = jdbc.queryForObject("""
                select (select count(*) from tenders where status = 'OPEN'),
                       (select count(distinct country_code) from tenders where status = 'OPEN'),
                       (select max(last_success_at) from data_sources
                        where adapter_type not in ('NOT_IMPLEMENTED', 'ECB_EUROFXREF', 'CPV_SPARQL'))
                """, (rs, i) -> new PublicStats(rs.getLong(1), rs.getLong(2), sources(),
                toInstant(rs.getObject(3, OffsetDateTime.class))));
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(5, TimeUnit.MINUTES).cachePublic()).body(stats);
    }

    private List<String> sources() {
        return jdbc.queryForList("""
                select code from data_sources
                where status = 'ACTIVE' and adapter_type not in ('NOT_IMPLEMENTED', 'ECB_EUROFXREF', 'CPV_SPARQL')
                order by (code = 'TED') desc, code
                """, String.class);
    }

    private static Instant toInstant(OffsetDateTime t) {
        return t == null ? null : t.toInstant();
    }
}
