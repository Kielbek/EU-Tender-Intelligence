package eu.tenderintel.ingestion.bkms;

import eu.tenderintel.config.AppProperties;
import eu.tenderintel.ingestion.xml.Xml;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.xml.parsers.DocumentBuilderFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;
import org.w3c.dom.Element;

/**
 * Client of the OpenData API of the Bekanntmachungsservice (oeffentlichevergabe.de, Beschaffungsamt des BMI, CC0):
 * {@code GET /api/notice-exports?pubDay=…&format=eforms.zip}, anonymous, one ZIP of eForms XML files per publication
 * day (a few MB). Only past days can be exported. The ZIP goes to a temp file; entries are size-checked before they are
 * read (no zip bombs) and parsed without DTDs or external entities.
 */
@Component
public class BkmsClient {

    static final int MAX_ATTEMPTS = 4;
    static final long MAX_ZIP_BYTES = 500L * 1024 * 1024;
    static final long MAX_ENTRY_BYTES = 20L * 1024 * 1024;
    static final int MAX_ENTRIES = 50_000;
    private static final Logger log = LoggerFactory.getLogger(BkmsClient.class);

    private final RestClient http;
    private final AppProperties.Bkms props;
    private final DocumentBuilderFactory factory = Xml.secureFactory();

    BkmsClient(RestClient.Builder builder, AppProperties props) {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(Duration.ofSeconds(10));
        f.setReadTimeout(Duration.ofSeconds(180));
        this.http = builder.requestFactory(f).defaultHeader("User-Agent", "EU-Tender-Intelligence/1.0").build();
        this.props = props.bkms();
    }

    /** One notice of the export: the file name (notice id and version) and its root element. */
    public record Notice(String file, String xml, Element root) {
    }

    /** Downloads the export of one day to a temp file (caller deletes it). */
    public Path download(LocalDate day) {
        URI uri = UriComponentsBuilder.fromUriString(props.exportsUrl())
                .queryParam("pubDay", day.toString())
                .queryParam("format", "eforms.zip")
                .build().toUri();
        RuntimeException last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            Path tmp = null;
            try {
                tmp = Files.createTempFile("bkms-" + day + "-", ".zip");
                Path target = tmp;
                http.get().uri(uri).exchange((req, res) -> {
                    if (res.getStatusCode().isError()) {
                        throw new HttpStatusCodeException(res.getStatusCode(), res.getStatusText()) {
                        };
                    }
                    try (InputStream in = res.getBody()) {
                        Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
                    }
                    return null;
                });
                if (Files.size(tmp) > MAX_ZIP_BYTES) {
                    throw new IllegalStateException("Bekanntmachungsservice export of " + day + " is too large");
                }
                return tmp;
            } catch (HttpStatusCodeException e) {
                delete(tmp);
                int status = e.getStatusCode().value();
                if (status != 429 && status < 500) {
                    throw new IllegalStateException("Bekanntmachungsservice export of " + day + ": HTTP " + status, e);
                }
                last = e;
            } catch (ResourceAccessException e) {
                delete(tmp);
                last = e;
            } catch (IOException e) {
                delete(tmp);
                last = new UncheckedIOException(e);
            }
            log.info("Bekanntmachungsservice export {} attempt {} failed: {}", day, attempt, last.getMessage());
            sleep(Duration.ofSeconds(5L * attempt));
        }
        throw last;
    }

    /** The XML notices of a downloaded export, in file-name order (id, then version). */
    public List<Notice> notices(Path zip) {
        List<Notice> out = new ArrayList<>();
        try (ZipFile z = new ZipFile(zip.toFile())) {
            List<ZipEntry> entries = new ArrayList<>();
            Enumeration<? extends ZipEntry> e = z.entries();
            while (e.hasMoreElements()) {
                ZipEntry entry = e.nextElement();
                if (entry.isDirectory() || !entry.getName().endsWith(".xml")) {
                    continue;
                }
                if (entries.size() >= MAX_ENTRIES) {
                    throw new IllegalStateException("Too many files in export " + zip.getFileName());
                }
                entries.add(entry);
            }
            entries.sort((a, b) -> a.getName().compareTo(b.getName()));
            for (ZipEntry entry : entries) {
                byte[] bytes;
                try (InputStream in = z.getInputStream(entry)) {
                    // the declared size can lie: read at most the limit + 1 and check
                    bytes = in.readNBytes((int) MAX_ENTRY_BYTES + 1);
                }
                if (bytes.length > MAX_ENTRY_BYTES) {
                    throw new IllegalStateException("Notice " + entry.getName() + " exceeds " + MAX_ENTRY_BYTES);
                }
                String name = entry.getName().substring(entry.getName().lastIndexOf('/') + 1);
                try {
                    Element root = factory.newDocumentBuilder()
                            .parse(new java.io.ByteArrayInputStream(bytes)).getDocumentElement();
                    out.add(new Notice(name, new String(bytes, java.nio.charset.StandardCharsets.UTF_8), root));
                } catch (Exception ex) {
                    out.add(new Notice(name, null, null)); // counted as failed by the caller
                    log.warn("Unparseable notice {}: {}", name, ex.getMessage());
                }
            }
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        return out;
    }

    public static void delete(Path p) {
        if (p != null) {
            try {
                Files.deleteIfExists(p);
            } catch (IOException e) {
                log.warn("Could not delete {}", p, e);
            }
        }
    }

    private static void sleep(Duration d) {
        try {
            Thread.sleep(d.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
