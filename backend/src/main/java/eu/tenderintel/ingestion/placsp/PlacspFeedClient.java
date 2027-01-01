package eu.tenderintel.ingestion.placsp;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

/**
 * Reads the PLACSP ATOM syndication files. A feed is a chain: the head file holds the newest changes and links
 * ({@code rel="next"}) to the file with the previous ones, at most 500 entries and ~15 MB each. Files are downloaded to
 * a temporary file (not kept in memory), split into entries and each entry parsed on its own, with DTDs and external
 * entities disabled (the XML comes from outside). Retries 429/5xx with backoff.
 */
@Component
public class PlacspFeedClient {

    static final int MAX_ATTEMPTS = 5;
    private static final Logger log = LoggerFactory.getLogger(PlacspFeedClient.class);
    private static final Pattern FEED_START = Pattern.compile("<feed\\b[^>]*>", Pattern.DOTALL);
    private static final Pattern NEXT = Pattern.compile("<link\\s+href=\"([^\"]+)\"\\s+rel=\"next\"\\s*/>");
    private static final Pattern ENTRY = Pattern.compile("<entry>.*?</entry>", Pattern.DOTALL);
    private static final Pattern UPDATED = Pattern.compile("<updated>([^<]+)</updated>");
    private static final Pattern XMLNS = Pattern.compile("\\sxmlns(:[A-Za-z0-9_-]+)?=\"[^\"]*\"");

    private final RestClient http;
    private final DocumentBuilderFactory factory;

    PlacspFeedClient(RestClient.Builder builder) {
        SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
        rf.setConnectTimeout(Duration.ofSeconds(15));
        rf.setReadTimeout(Duration.ofSeconds(180));
        this.http = builder.requestFactory(rf).defaultHeader("User-Agent", "EU-Tender-Intelligence/1.0").build();
        this.factory = secureFactory();
    }

    /** One downloaded file: where it is on disk, the link to the older file, the oldest change it contains. */
    public record FeedFile(Path path, String next, String oldestUpdated) {
    }

    /** One entry, as XML (namespaces of the feed declared on it) and parsed. */
    public record Entry(String xml, Element element) {
    }

    public FeedFile download(String url) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            Path tmp = null;
            try {
                tmp = Files.createTempFile("placsp-", ".atom");
                Path target = tmp;
                http.get().uri(URI.create(url)).exchange((req, res) -> {
                    if (res.getStatusCode().isError()) {
                        throw new HttpStatusCodeException(res.getStatusCode(), res.getStatusText()) {
                        };
                    }
                    try (InputStream in = res.getBody()) {
                        Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
                    }
                    return null;
                });
                String s = Files.readString(tmp, StandardCharsets.UTF_8);
                Matcher next = NEXT.matcher(s);
                String oldest = null;
                Matcher u = UPDATED.matcher(s);
                while (u.find()) {
                    oldest = u.group(1); // entries are newest first; the last <updated> is the oldest change
                }
                return new FeedFile(tmp, next.find() ? next.group(1).replace("&amp;", "&") : null, oldest);
            } catch (HttpStatusCodeException e) {
                delete(tmp);
                int code = e.getStatusCode().value();
                if (code != 429 && code < 500) {
                    throw new IllegalStateException("PLACSP feed rejected the request (" + code + ") for " + url);
                }
                last = new IllegalStateException("PLACSP feed returned " + code);
            } catch (ResourceAccessException | IOException e) {
                delete(tmp);
                last = new IllegalStateException("PLACSP feed unreachable: " + e.getMessage());
            }
            if (attempt < MAX_ATTEMPTS) {
                Duration backoff = Duration.ofSeconds(2L << (attempt - 1));
                log.warn("PLACSP download failed (attempt {}/{}), retrying in {}", attempt, MAX_ATTEMPTS, backoff);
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

    /** Entries of a downloaded file, oldest first. Deleted-entry tombstones are not entries and are ignored. */
    public List<Entry> entries(FeedFile file) throws IOException {
        String s = Files.readString(file.path(), StandardCharsets.UTF_8);
        Matcher start = FEED_START.matcher(s);
        StringBuilder ns = new StringBuilder();
        if (start.find()) {
            Matcher x = XMLNS.matcher(start.group());
            while (x.find()) {
                ns.append(x.group());
            }
        }
        List<Entry> out = new ArrayList<>();
        Matcher m = ENTRY.matcher(s);
        while (m.find()) {
            String xml = "<entry" + ns + m.group().substring("<entry".length());
            out.add(new Entry(compact(xml), parse(xml)));
        }
        java.util.Collections.reverse(out);
        return out;
    }

    public static void delete(Path p) {
        if (p != null) {
            try {
                Files.deleteIfExists(p);
            } catch (IOException ignored) {
                // temp file, cleaned up by the OS otherwise
            }
        }
    }

    private Element parse(String xml) {
        try {
            DocumentBuilder b = factory.newDocumentBuilder();
            return b.parse(new InputSource(new StringReader(xml))).getDocumentElement();
        } catch (ParserConfigurationException | SAXException | IOException e) {
            throw new IllegalArgumentException("Malformed PLACSP entry: " + e.getMessage(), e);
        }
    }

    /** Whitespace between tags removed: about a third smaller in storage. */
    static String compact(String xml) {
        return xml.replaceAll(">\\s+<", "><").strip();
    }

    static DocumentBuilderFactory secureFactory() {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        try {
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        } catch (ParserConfigurationException e) {
            throw new IllegalStateException(e);
        }
        f.setXIncludeAware(false);
        f.setExpandEntityReferences(false);
        return f;
    }
}
