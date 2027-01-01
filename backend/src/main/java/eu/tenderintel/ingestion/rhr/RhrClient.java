package eu.tenderintel.ingestion.rhr;

import eu.tenderintel.config.AppProperties;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.YearMonth;
import java.util.function.BiConsumer;
import javax.xml.XMLConstants;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMResult;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stax.StAXSource;
import javax.xml.transform.stream.StreamResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/**
 * Client of the open data of the Estonian Public Procurement Register (riigihanked.riik.ee, CC BY-SA 3.0 EE):
 * {@code GET {opendataUrl}/notice/YYYY/month/M/xml} (calls for tenders and their changes) and
 * {@code …/notice_award/YYYY/month/M/xml} (award notices and contract modifications), anonymous, one eForms XML file
 * per month (about 30 MB). A month that has no file yet answers 412 or 404. The file goes to a temp file and is read
 * notice by notice (StAX), without DTDs or external entities.
 */
@Component
public class RhrClient {

    public enum Kind {
        NOTICE("notice"), AWARD("notice_award");

        final String path;

        Kind(String path) {
            this.path = path;
        }
    }

    static final int MAX_ATTEMPTS = 4;
    static final long MAX_FILE_BYTES = 400L * 1024 * 1024;
    private static final Logger log = LoggerFactory.getLogger(RhrClient.class);

    private final RestClient http;
    private final AppProperties.Rhr props;

    RhrClient(RestClient.Builder builder, AppProperties props) {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(Duration.ofSeconds(10));
        f.setReadTimeout(Duration.ofSeconds(300));
        this.http = builder.requestFactory(f).defaultHeader("User-Agent", "EU-Tender-Intelligence/1.0").build();
        this.props = props.rhr();
    }

    public String url(Kind kind, YearMonth month) {
        return props.opendataUrl().replaceAll("/+$", "") + "/" + kind.path + "/" + month.getYear() + "/month/"
                + month.getMonthValue() + "/xml";
    }

    /** Downloads the file of a month to a temp file (caller deletes it); {@code null} when there is none yet. */
    public Path download(Kind kind, YearMonth month) {
        String url = url(kind, month);
        RuntimeException last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            Path tmp = null;
            try {
                tmp = Files.createTempFile("rhr-" + kind.path + "-" + month + "-", ".xml");
                Path target = tmp;
                Boolean found = http.get().uri(url).exchange((req, res) -> {
                    int status = res.getStatusCode().value();
                    if (status == 404 || status == 412) {
                        return false; // "SINGLE__OPEN_DATA_XML_NOT_FOUND": not generated yet
                    }
                    if (res.getStatusCode().isError()) {
                        throw new HttpStatusCodeException(res.getStatusCode(), res.getStatusText()) {
                        };
                    }
                    try (InputStream in = res.getBody(); var out = Files.newOutputStream(target)) {
                        byte[] buf = new byte[1 << 16];
                        long total = 0;
                        for (int n; (n = in.read(buf)) > 0; ) {
                            total += n;
                            if (total > MAX_FILE_BYTES) {
                                throw new IllegalStateException("RHR file " + url + " exceeds " + MAX_FILE_BYTES);
                            }
                            out.write(buf, 0, n);
                        }
                    }
                    return true;
                });
                if (!Boolean.TRUE.equals(found)) {
                    delete(tmp);
                    return null;
                }
                return tmp;
            } catch (HttpStatusCodeException e) {
                delete(tmp);
                int status = e.getStatusCode().value();
                if (status != 429 && status < 500) {
                    throw new IllegalStateException("RHR " + url + ": HTTP " + status, e);
                }
                last = e;
            } catch (ResourceAccessException e) {
                delete(tmp);
                last = e;
            } catch (IOException e) {
                delete(tmp);
                last = new UncheckedIOException(e);
            }
            log.info("RHR {} attempt {} failed: {}", url, attempt, last.getMessage());
            sleep(Duration.ofSeconds(10L * attempt));
        }
        throw last;
    }

    /** Calls {@code each} with every notice of the file: its root element and its XML. */
    public static void notices(Path file, BiConsumer<Element, String> each) {
        XMLInputFactory f = XMLInputFactory.newFactory();
        f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        f.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, true);
        try (InputStream in = Files.newInputStream(file)) {
            XMLStreamReader r = f.createXMLStreamReader(in);
            TransformerFactory tf = TransformerFactory.newInstance();
            tf.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            tf.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
            Transformer toDom = tf.newTransformer();
            Transformer toText = tf.newTransformer();
            toText.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
            int depth = 0;
            int ev = r.getEventType();
            while (true) {
                if (ev == XMLStreamConstants.START_ELEMENT && depth == 1) {
                    // a notice under <OPEN-DATA>; the transform consumes it and leaves the reader on the event
                    // after its end tag
                    DOMResult dom = new DOMResult();
                    toDom.transform(new StAXSource(r), dom);
                    Element root = ((Document) dom.getNode()).getDocumentElement();
                    clean(root);
                    StringWriter xml = new StringWriter();
                    toText.transform(new DOMSource(root), new StreamResult(xml));
                    each.accept(root, xml.toString());
                    ev = r.getEventType();
                    if (ev == XMLStreamConstants.END_ELEMENT && depth == 1 && r.getLocalName().equals(root.getLocalName())) {
                        ev = r.hasNext() ? r.next() : XMLStreamConstants.END_DOCUMENT; // still on the notice end tag
                    }
                    continue;
                }
                if (ev == XMLStreamConstants.START_ELEMENT) {
                    depth++;
                } else if (ev == XMLStreamConstants.END_ELEMENT) {
                    depth--;
                }
                if (!r.hasNext()) {
                    break;
                }
                ev = r.next();
            }
            r.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (XMLStreamException | TransformerException e) {
            throw new IllegalStateException("RHR file " + file.getFileName() + " is not readable XML: "
                    + e.getMessage(), e);
        }
    }

    private static final java.util.regex.Pattern CONTROL =
            java.util.regex.Pattern.compile("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]");

    /**
     * Removes control characters (NUL and the like, seen in the register's files as character references) from text
     * and attributes: they are not allowed in XML 1.0 output nor in PostgreSQL text.
     */
    static void clean(org.w3c.dom.Node node) {
        for (org.w3c.dom.Node c = node.getFirstChild(); c != null; c = c.getNextSibling()) {
            if (c.getNodeType() == org.w3c.dom.Node.TEXT_NODE || c.getNodeType() == org.w3c.dom.Node.CDATA_SECTION_NODE) {
                String v = c.getNodeValue();
                if (v != null && CONTROL.matcher(v).find()) {
                    c.setNodeValue(CONTROL.matcher(v).replaceAll(""));
                }
            } else if (c.getNodeType() == org.w3c.dom.Node.ELEMENT_NODE) {
                org.w3c.dom.NamedNodeMap attrs = c.getAttributes();
                for (int i = 0; i < attrs.getLength(); i++) {
                    String v = attrs.item(i).getNodeValue();
                    if (v != null && CONTROL.matcher(v).find()) {
                        attrs.item(i).setNodeValue(CONTROL.matcher(v).replaceAll(""));
                    }
                }
                clean(c);
            }
        }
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
