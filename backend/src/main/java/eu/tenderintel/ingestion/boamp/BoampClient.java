package eu.tenderintel.ingestion.boamp;

import eu.tenderintel.config.AppProperties;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Client of the official BOAMP API (DILA, Licence Ouverte 2.0): the OpenDataSoft "records" endpoint of dataset
 * {@code boamp}, anonymous. Notices of one publication day and the imported families, ordered by notice number, paged
 * with offset (the platform allows at most {@value #MAX_OFFSET} records per query – one day is a few hundred).
 * Retries 429/5xx with backoff.
 */
@Component
public class BoampClient {

    static final int MAX_ATTEMPTS = 5;
    static final int MAX_PAGE = 100;
    static final int MAX_OFFSET = 10_000;
    private static final Logger log = LoggerFactory.getLogger(BoampClient.class);

    private final RestClient http;
    private final JsonMapper json;
    private final AppProperties.Boamp props;

    BoampClient(RestClient.Builder builder, JsonMapper json, AppProperties props) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(10));
        factory.setReadTimeout(Duration.ofSeconds(120));
        this.http = builder.requestFactory(factory).defaultHeader("User-Agent", "EU-Tender-Intelligence/1.0").build();
        this.json = json;
        this.props = props.boamp();
    }

    public record Page(long total, List<JsonNode> records) {
    }

    public Page page(LocalDate day, int offset) {
        if (offset + MAX_PAGE > MAX_OFFSET) {
            throw new IllegalStateException("BOAMP: more than " + MAX_OFFSET + " notices on " + day);
        }
        String families = BoampNoticeParser.FAMILIES.stream().map(f -> "'" + f + "'")
                .collect(Collectors.joining(","));
        String url = UriComponentsBuilder.fromUriString(props.recordsUrl())
                .queryParam("where", "dateparution=date'" + day + "' and famille in (" + families + ")")
                .queryParam("order_by", "idweb")
                .queryParam("limit", MAX_PAGE)
                .queryParam("offset", offset)
                .encode().build().toUriString();
        RuntimeException last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                String body = http.get().uri(java.net.URI.create(url)).retrieve().body(String.class);
                JsonNode root = json.readTree(body == null ? "{}" : body);
                JsonNode results = root.get("results");
                if (results == null || !results.isArray()) {
                    throw new IllegalStateException("Unexpected BOAMP response (no results)");
                }
                List<JsonNode> out = new ArrayList<>(results.size());
                results.forEach(out::add);
                return new Page(root.path("total_count").asLong(out.size()), out);
            } catch (HttpStatusCodeException e) {
                int code = e.getStatusCode().value();
                if (code != 429 && code < 500) {
                    throw new IllegalStateException("BOAMP API rejected the request (" + code + "): "
                            + truncate(e.getResponseBodyAsString()));
                }
                last = new IllegalStateException("BOAMP API returned " + code);
            } catch (ResourceAccessException e) {
                last = new IllegalStateException("BOAMP API unreachable: " + e.getMessage());
            }
            if (attempt < MAX_ATTEMPTS) {
                Duration backoff = Duration.ofSeconds(2L << (attempt - 1));
                log.warn("BOAMP request failed (attempt {}/{}), retrying in {}", attempt, MAX_ATTEMPTS, backoff);
                try {
                    Thread.sleep(backoff.toMillis());
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted");
                }
            }
        }
        throw last;
    }

    private static String truncate(String s) {
        return s == null ? "" : s.substring(0, Math.min(s.length(), 300));
    }
}
