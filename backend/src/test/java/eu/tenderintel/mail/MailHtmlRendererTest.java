package eu.tenderintel.mail;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MailHtmlRendererTest {

    @Test
    void labelLineFollowedByLinkBecomesButtonAndFooterIsSeparated() {
        String html = MailHtmlRenderer.render("Reset your password",
                "We received a request.\n\nSet a new password:\nhttps://app.example/reset?t=abc&x=1\n\nValid 1 hour."
                        + "\n\n--\nEU Tender Intelligence\nAutomated message.", "en");
        assertThat(html).contains("<html lang=\"en\">");
        assertThat(html).contains("href=\"https://app.example/reset?t=abc&amp;x=1\"");
        assertThat(html).contains(">Set a new password</a>");
        assertThat(html).doesNotContain("Set a new password:");
        assertThat(html).contains("Automated message.");
        assertThat(html).doesNotContain("<img");
    }

    @Test
    void escapesUserControlledTextAndLinksOnlyHttp() {
        String html = MailHtmlRenderer.render("<b>x</b>",
                "Jan <script>alert(1)</script> invited you to \"Acme & Co\".\njavascript:alert(1) see https://ok.example/a.",
                "pl");
        assertThat(html).doesNotContain("<script>").contains("&lt;script&gt;");
        assertThat(html).contains("Acme &amp; Co");
        assertThat(html).doesNotContain("href=\"javascript");
        // Trailing sentence punctuation is not part of the link.
        assertThat(html).contains("href=\"https://ok.example/a\"");
        assertThat(html).contains("<title>&lt;b&gt;x&lt;/b&gt;</title>");
    }

    @Test
    void digestItemsBecomeCardsWithLinkedHeadlines() {
        String html = MailHtmlRenderer.render("Digest",
                "Hello Ewa,\n\nNew matches\n\n• School construction – PL\n  Deadline 12 Jan\n  https://app.example/tenders/1\n"
                        + "\n• Road repair – DE\n  https://app.example/tenders/2", "xx");
        assertThat(html).contains("<html lang=\"en\">");
        assertThat(html).contains("href=\"https://app.example/tenders/1\"")
                .contains(">School construction – PL</a>")
                .contains("Deadline 12 Jan")
                .contains(">Road repair – DE</a>");
    }
}
