package eu.tenderintel.ingestion.iub;

import eu.tenderintel.config.AppProperties;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Client of the open data of the Iepirkumu uzraudzības birojs (open.iub.gov.lv, CC0, anonymous): one JSON file per
 * publication day, {@code /data/notice/YYYY/MM/DD-MM-YYYY.json}, an array of eForms notices (1–3 MB).
 */
@Component
public class IubClient {

    static final int MAX_ATTEMPTS = 4;
    static final int MAX_BYTES = 100 * 1024 * 1024;
    private static final Logger log = LoggerFactory.getLogger(IubClient.class);

    private final RestClient http;
    private final JsonMapper json;
    private final AppProperties.Iub props;

    IubClient(RestClient.Builder builder, JsonMapper json, AppProperties props) {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(Duration.ofSeconds(10));
        f.setReadTimeout(Duration.ofSeconds(120));
        this.http = builder.requestFactory(f).defaultHeader("User-Agent", "EU-Tender-Intelligence/1.0").build();
        this.json = json;
        this.props = props.iub();
    }

    /** URL of the file of one publication day. */
    public String fileUrl(LocalDate day) {
        String base = props.noticesUrl().replaceAll("/+$", "");
        return String.format("%s/%04d/%02d/%02d-%02d-%04d.json", base, day.getYear(), day.getMonthValue(),
                day.getDayOfMonth(), day.getMonthValue(), day.getYear());
    }

    /** The notices of one day; empty when the day has no file (404). */
    public List<JsonNode> notices(LocalDate day) {
        String url = fileUrl(day);
        RuntimeException last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                byte[] body = http.get().uri(url).exchange((req, res) -> {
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
                            throw new IllegalStateException("IUB file of " + day + " exceeds " + MAX_BYTES + " bytes");
                        }
                        return b;
                    }
                });
                if (body == null) {
                    return List.of();
                }
                JsonNode root = json.readTree(body);
                if (!root.isArray()) {
                    throw new IllegalStateException("IUB file of " + day + " is not a JSON array");
                }
                List<JsonNode> out = new ArrayList<>(root.size());
                root.forEach(out::add);
                return out;
            } catch (HttpStatusCodeException e) {
                int status = e.getStatusCode().value();
                if (status != 429 && status < 500) {
                    throw new IllegalStateException("IUB file of " + day + ": HTTP " + status, e);
                }
                last = e;
            } catch (ResourceAccessException e) {
                last = e;
            }
            log.info("IUB file {} attempt {} failed: {}", day, attempt, last.getMessage());
            sleep(Duration.ofSeconds(5L * attempt));
        }
        throw last;
    }

    private static void sleep(Duration d) {
        try {
            Thread.sleep(d.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
