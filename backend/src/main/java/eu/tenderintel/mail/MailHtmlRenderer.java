package eu.tenderintel.mail;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.web.util.HtmlUtils;

/**
 * Builds the HTML part of an e-mail from its plain-text body, so both parts always say the same thing. Layout rules:
 * blank lines separate paragraphs; a line that is only a link, right after a line ending with ":", becomes a button
 * labelled with that line; lines starting with "• " become item cards (digest); everything after the "--" signature
 * line is the footer. All text is HTML-escaped; only http(s) links are made clickable. No remote images (they are
 * blocked by most mail clients and would leak when the message is opened).
 */
final class MailHtmlRenderer {

    private static final Pattern URL = Pattern.compile("https?://[^\\s<>\"]+");
    private static final String SIGNATURE = "\n\n--\n";
    private static final String ACCENT = "#2457d6";
    private static final String NAVY = "#0a1530";
    private static final String INK = "#0f1e3d";
    private static final String MUTED = "#66768e";
    private static final String BORDER = "#e5e9f0";
    private static final String FONT = "-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif";

    private MailHtmlRenderer() {
    }

    static String render(String subject, String text, String lang) {
        String body = text == null ? "" : text.replace("\r\n", "\n");
        String footer = "";
        int sig = body.lastIndexOf(SIGNATURE);
        if (sig >= 0) {
            footer = body.substring(sig + SIGNATURE.length());
            body = body.substring(0, sig);
        }
        StringBuilder content = new StringBuilder();
        for (String block : body.split("\n\\s*\n")) {
            if (!block.isBlank()) {
                renderBlock(block.strip(), content);
            }
        }
        StringBuilder foot = new StringBuilder();
        for (String line : footer.split("\n")) {
            if (!line.isBlank()) {
                foot.append("<p style=\"margin:0 0 6px\">").append(inline(line.strip(), MUTED)).append("</p>");
            }
        }
        String safeLang = eu.tenderintel.identity.SupportedLocales.resolve(lang);
        return """
                <!doctype html>
                <html lang="%s"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
                <meta name="color-scheme" content="light"><title>%s</title></head>
                <body style="margin:0;padding:0;background:#f4f6fa">
                <table role="presentation" width="100%%" cellpadding="0" cellspacing="0" style="background:#f4f6fa">
                <tr><td align="center" style="padding:28px 12px">
                <table role="presentation" width="100%%" cellpadding="0" cellspacing="0" style="max-width:600px">
                <tr><td style="background:%s;border-radius:12px 12px 0 0;padding:18px 28px">
                <table role="presentation" cellpadding="0" cellspacing="0"><tr>
                <td style="width:30px;height:30px;background:%s;border-radius:8px;color:#fff;font:800 14px %s;text-align:center;letter-spacing:-0.5px">Ti</td>
                <td style="padding-left:12px;color:#fff;font:600 15px %s;letter-spacing:-0.2px">Tender Intelligence</td>
                </tr></table></td></tr>
                <tr><td style="background:#ffffff;border:1px solid %s;border-top:0;border-radius:0 0 12px 12px;padding:28px;font:15px/1.6 %s;color:%s">
                %s</td></tr>
                <tr><td style="padding:18px 28px 0;font:12px/1.5 %s;color:%s">%s</td></tr>
                </table></td></tr></table></body></html>
                """.formatted(safeLang, esc(subject), NAVY, ACCENT, FONT, FONT, BORDER, FONT, INK, content, FONT,
                MUTED, foot);
    }

    private static void renderBlock(String block, StringBuilder out) {
        List<String> lines = List.of(block.split("\n"));
        if (lines.getFirst().startsWith("• ")) {
            renderItems(lines, out);
            return;
        }
        List<String> paragraph = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i).strip();
            boolean nextIsLink = i + 1 < lines.size() && isBareUrl(lines.get(i + 1).strip());
            if (nextIsLink && line.endsWith(":") && line.length() > 1) {
                flush(paragraph, out);
                button(line.substring(0, line.length() - 1).strip(), lines.get(i + 1).strip(), out);
                i++;
            } else if (isBareUrl(line)) {
                flush(paragraph, out);
                button(null, line, out);
            } else if (line.startsWith("• ")) {
                flush(paragraph, out);
                renderItems(lines.subList(i, lines.size()), out);
                return;
            } else {
                paragraph.add(line);
            }
        }
        flush(paragraph, out);
    }

    /** Digest items: "• headline", then indented detail lines and the item's link. */
    private static void renderItems(List<String> lines, StringBuilder out) {
        String headline = null;
        String link = null;
        List<String> details = new ArrayList<>();
        for (String raw : lines) {
            String line = raw.strip();
            if (line.startsWith("• ")) {
                item(headline, link, details, out);
                headline = line.substring(2);
                link = null;
                details = new ArrayList<>();
            } else if (isBareUrl(line) && link == null) {
                link = line;
            } else if (!line.isEmpty()) {
                details.add(line);
            }
        }
        item(headline, link, details, out);
    }

    private static void item(String headline, String link, List<String> details, StringBuilder out) {
        if (headline == null) {
            return;
        }
        out.append("<div style=\"margin:0 0 10px;padding:12px 14px;border:1px solid ").append(BORDER)
                .append(";border-radius:8px\"><p style=\"margin:0;font-weight:600\">");
        if (link != null) {
            out.append("<a href=\"").append(esc(link)).append("\" style=\"color:").append(INK)
                    .append(";text-decoration:none\">").append(esc(headline)).append("</a>");
        } else {
            out.append(esc(headline));
        }
        out.append("</p>");
        for (String d : details) {
            out.append("<p style=\"margin:4px 0 0;font-size:13px;color:").append(MUTED).append("\">")
                    .append(inline(d, ACCENT)).append("</p>");
        }
        out.append("</div>");
    }

    private static void flush(List<String> paragraph, StringBuilder out) {
        if (paragraph.isEmpty()) {
            return;
        }
        out.append("<p style=\"margin:0 0 16px\">");
        for (int i = 0; i < paragraph.size(); i++) {
            if (i > 0) {
                out.append("<br>");
            }
            out.append(inline(paragraph.get(i), ACCENT));
        }
        out.append("</p>");
        paragraph.clear();
    }

    private static void button(String label, String url, StringBuilder out) {
        out.append("<table role=\"presentation\" cellpadding=\"0\" cellspacing=\"0\" style=\"margin:4px 0 20px\"><tr>")
                .append("<td style=\"background:").append(ACCENT).append(";border-radius:8px\">")
                .append("<a href=\"").append(esc(url)).append("\" style=\"display:inline-block;padding:11px 20px;")
                .append("color:#ffffff;font-weight:600;text-decoration:none\">")
                .append(esc(label == null ? shortUrl(url) : label)).append("</a></td></tr></table>");
        if (label != null) {
            // The full address stays visible for clients that strip buttons and for people who check links.
            out.append("<p style=\"margin:-12px 0 20px;font-size:12px;color:").append(MUTED)
                    .append(";word-break:break-all\">").append(esc(url)).append("</p>");
        }
    }

    /** Escapes text and turns http(s) links into anchors. */
    private static String inline(String text, String linkColor) {
        StringBuilder b = new StringBuilder();
        Matcher m = URL.matcher(text);
        int last = 0;
        while (m.find()) {
            String url = trimPunctuation(m.group());
            int end = m.start() + url.length();
            b.append(esc(text.substring(last, m.start())));
            b.append("<a href=\"").append(esc(url)).append("\" style=\"color:").append(linkColor)
                    .append(";word-break:break-all\">").append(esc(url)).append("</a>");
            last = end;
        }
        b.append(esc(text.substring(last)));
        return b.toString();
    }

    private static boolean isBareUrl(String line) {
        return URL.matcher(line).matches();
    }

    private static String trimPunctuation(String url) {
        String u = url;
        while (!u.isEmpty() && ".,;:!?)”’\"".indexOf(u.charAt(u.length() - 1)) >= 0) {
            u = u.substring(0, u.length() - 1);
        }
        return u;
    }

    private static String shortUrl(String url) {
        String s = url.replaceFirst("^https?://", "");
        return s.length() > 48 ? s.substring(0, 47) + "…" : s;
    }

    private static String esc(String s) {
        return HtmlUtils.htmlEscape(s, "UTF-8");
    }
}
