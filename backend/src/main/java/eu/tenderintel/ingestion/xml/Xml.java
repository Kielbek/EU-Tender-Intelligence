package eu.tenderintel.ingestion.xml;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Safe parsing and namespace-agnostic DOM access (local names only) for the UBL-based national sources. Sources use
 * different prefixes, and some a default namespace, for the same eForms/CODICE elements.
 */
public final class Xml {

    private Xml() {
    }

    /** Namespace-aware, no DTDs, no external entities or XInclude: the XML comes from outside. */
    public static DocumentBuilderFactory secureFactory() {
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

    public static String localName(Node n) {
        String name = n.getLocalName() != null ? n.getLocalName() : n.getNodeName();
        int i = name.indexOf(':');
        return i >= 0 ? name.substring(i + 1) : name;
    }

    public static Element child(Element parent, String name) {
        if (parent == null) {
            return null;
        }
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && localName(e).equals(name)) {
                return e;
            }
        }
        return null;
    }

    public static List<Element> children(Element parent, String name) {
        List<Element> out = new ArrayList<>();
        if (parent == null) {
            return out;
        }
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && localName(e).equals(name)) {
                out.add(e);
            }
        }
        return out;
    }

    public static Element path(Element start, String... names) {
        Element e = start;
        for (String n : names) {
            e = child(e, n);
            if (e == null) {
                return null;
            }
        }
        return e;
    }

    public static List<Element> descendants(Element root, String name) {
        List<Element> out = new ArrayList<>();
        if (root == null) {
            return out;
        }
        collect(root, name, out);
        return out;
    }

    private static void collect(Element e, String name, List<Element> out) {
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element c) {
                if (localName(c).equals(name)) {
                    out.add(c);
                }
                collect(c, name, out);
            }
        }
    }

    public static String text(Element e) {
        if (e == null) {
            return null;
        }
        String s = e.getTextContent().strip();
        return s.isEmpty() ? null : s;
    }


    public static BigDecimal amount(Element e) {
        String s = text(e);
        if (s == null) {
            return null;
        }
        try {
            BigDecimal d = new BigDecimal(s);
            return d.signum() > 0 ? d : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    public static Integer integer(String s) {
        try {
            return s == null ? null : Integer.valueOf(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static LocalDate date(String s) {
        if (s == null || s.length() < 10) {
            return null;
        }
        try {
            return LocalDate.parse(s.substring(0, 10));
        } catch (DateTimeException e) {
            return null;
        }
    }
}
