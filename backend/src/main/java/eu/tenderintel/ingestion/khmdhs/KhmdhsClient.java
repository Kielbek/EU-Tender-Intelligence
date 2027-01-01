package eu.tenderintel.ingestion.khmdhs;

import eu.tenderintel.config.AppProperties;
import java.io.InputStream;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Client of the ΚΗΜΔΗΣ open data API (cerpp.eprocurement.gov.gr/khmdhs-opendata, anonymous): paged searches
 * {@code POST /notice} and {@code POST /auction} (50 records a page) by the day a record was entered, and
 * {@code POST /notice} by the day a call was cancelled. 404 means "no data". The API allows few requests a minute,
 * so requests are spaced ({@code pauseBetweenRequests}) and a 429 waits longer before the next attempt.
 */
@Component
public class KhmdhsClient {

    static final int MAX_ATTEMPTS = 6;
    static final int MAX_PAGES = 400;
    static final int MAX_BYTES = 20 * 1024 * 1024;
    private static final Logger log = LoggerFactory.getLogger(KhmdhsClient.class);

    private final RestClient http;
    private final JsonMapper json;
    private final AppProperties.Khmdhs props;

    KhmdhsClient(RestClient.Builder builder, JsonMapper json, AppProperties props) {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(Duration.ofSeconds(10));
        f.setReadTimeout(Duration.ofSeconds(120));
        this.http = builder.requestFactory(f).defaultHeader("User-Agent", "EU-Tender-Intelligence/1.0").build();
        this.json = json;
        this.props = props.khmdhs();
    }

    /** Calls for tenders entered on that day. */
    public List<JsonNode> notices(LocalDate day) {
        return all("notice", Map.of("dateFrom", day.toString(), "dateTo", day.toString()));
    }

    /** Calls cancelled on that day (whenever they were published). */
    public List<JsonNode> cancelled(LocalDate day) {
        return all("notice", Map.of("cancelDateFrom", day.toString(), "cancelDateTo", day.toString()));
    }

    /** Award decisions entered on that day. */
    public List<JsonNode> awards(LocalDate day) {
        return all("auction", Map.of("dateFrom", day.toString(), "dateTo", day.toString()));
    }

    private List<JsonNode> all(String resource, Map<String, String> criteria) {
        List<JsonNode> out = new ArrayList<>();
        for (int page = 0; page < MAX_PAGES; page++) {
            JsonNode body = page(resource, new LinkedHashMap<>(criteria), page);
            if (body == null) {
                return out;
            }
            JsonNode content = body.get("content");
            if (content != null && content.isArray()) {
                content.forEach(out::add);
            }
            JsonNode last = body.get("last");
            if (content == null || content.isEmpty() || last == null || last.asBoolean(true)) {
                return out;
            }
        }
        throw new IllegalStateException("ΚΗΜΔΗΣ " + resource + " " + criteria + ": more than " + MAX_PAGES + " pages");
    }

    private JsonNode page(String resource, Map<String, String> criteria, int page) {
        String url = props.apiUrl().replaceAll("/+$", "") + "/" + resource + "?page=" + page;
        RuntimeException last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            sleep(props.pauseBetweenRequests());
            try {
                byte[] bytes = http.post().uri(url).contentType(MediaType.APPLICATION_JSON).body(criteria)
                        .exchange((req, res) -> {
                            if (res.getStatusCode().value() == 404) {
                                return null;
                            }
                            if (res.getStatusCode().isError()) {
                                throw new HttpStatusCodeException(res.getStatusCode(), res.getStatusText()) {
                                };
                            }
                            try (InputStream in = res.getBody()) {
                                byte[] b = in.readNBytes(MAX_BYTES + 1);
                                if (b.length > MAX_BYTES) {
                                    throw new IllegalStateException("ΚΗΜΔΗΣ page exceeds " + MAX_BYTES + " bytes");
                                }
                                return b;
                            }
                        });
                return bytes == null ? null : json.readTree(bytes);
            } catch (HttpStatusCodeException e) {
                int status = e.getStatusCode().value();
                if (status != 429 && status < 500) {
                    throw new IllegalStateException("ΚΗΜΔΗΣ " + resource + " page " + page + ": HTTP " + status, e);
                }
                last = e;
                log.info("ΚΗΜΔΗΣ {} page {} attempt {}: HTTP {}", resource, page, attempt, status);
                // rate limit: wait for the window to pass; server error: a short pause
                sleep(status == 429 ? props.rateLimitWait().multipliedBy(attempt) : Duration.ofSeconds(5L * attempt));
            } catch (ResourceAccessException e) {
                last = e;
                log.info("ΚΗΜΔΗΣ {} page {} attempt {} failed: {}", resource, page, attempt, e.getMessage());
                sleep(Duration.ofSeconds(5L * attempt));
            }
        }
        throw last;
    }

    private static void sleep(Duration d) {
        if (d.isZero() || d.isNegative()) {
            return;
        }
        try {
            Thread.sleep(d.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
