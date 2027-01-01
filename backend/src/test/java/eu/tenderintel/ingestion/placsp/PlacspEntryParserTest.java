package eu.tenderintel.ingestion.placsp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import eu.tenderintel.ingestion.ChangeKind;
import eu.tenderintel.ingestion.NormalizedNotice;
import eu.tenderintel.ingestion.NormalizedNotice.FormType;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Real entries of the PLACSP profile feed (22–31 Dec 2026). */
class PlacspEntryParserTest {

    static final Map<String, PlacspFeedClient.Entry> BY_FOLDER_STATE = new HashMap<>();

    @BeforeAll
    static void load() throws Exception {
        Path tmp = Files.createTempFile("placsp-test", ".atom");
        try (var in = PlacspEntryParserTest.class.getResourceAsStream("/placsp/feed.atom")) {
            Files.copy(in, tmp, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        PlacspFeedClient client = new PlacspFeedClient(org.springframework.web.client.RestClient.builder());
        for (PlacspFeedClient.Entry e : client.entries(new PlacspFeedClient.FeedFile(tmp, null, null))) {
            NormalizedNotice n = PlacspEntryParser.parse(e.element());
            BY_FOLDER_STATE.put(n.procedureKey().replaceAll(".*/", "") + ":" + n.noticeType(), e);
        }
        Files.delete(tmp);
    }

    static NormalizedNotice notice(String key) {
        return PlacspEntryParser.parse(BY_FOLDER_STATE.get(key).element());
    }

    @Test
    void openTenderWithLots() {
        NormalizedNotice n = notice("21241424:pub");
        assertThat(n.procedureKey()).isEqualTo("ES-PLACSP:licitacionesPerfilContratante/21241424");
        assertThat(n.formType()).isEqualTo(FormType.COMPETITION);
        assertThat(n.countryCode()).isEqualTo("ES");
        assertThat(n.nutsCode()).isEqualTo("ES705");
        assertThat(n.contractType()).isEqualTo("WORKS");
        assertThat(n.procedureType()).isEqualTo("es-simplified");
        assertThat(n.estimatedValue()).isEqualByComparingTo(new BigDecimal("1060224"));
        assertThat(n.currency()).isEqualTo("EUR");
        assertThat(n.referenceNumber()).isEqualTo("4006/2026");
        assertThat(n.buyer().nationalId()).isEqualTo("P3500800B");
        assertThat(n.lots()).hasSize(3);
        assertThat(n.description()).startsWith("Lotes:\n1. ");
        assertThat(n.deadlines()).hasSize(1);
        assertThat(n.deadlines().getFirst().atZone(PlacspEntryParser.MADRID).toLocalDate())
                .isEqualTo(java.time.LocalDate.of(2027, 1, 21));
        assertThat(n.externalUrl()).startsWith("https://contrataciondelestado.es/wps/poc?uri=deeplink:detalle_licitacion");
        assertThat(n.titleLang()).isEqualTo("es");
    }

    @Test
    void awardWithWinnerAndNetAmount() {
        NormalizedNotice n = notice("20957039:adj");
        assertThat(n.formType()).isEqualTo(FormType.RESULT);
        assertThat(n.winners()).hasSize(1);
        assertThat(n.winners().getFirst().name()).isEqualTo("Alpasa Obra Civil, S.L.");
        assertThat(n.winners().getFirst().value()).isEqualByComparingTo(new BigDecimal("111060.67"));
        assertThat(n.winners().getFirst().currency()).isEqualTo("EUR");
        assertThat(n.nutsCode()).isEqualTo("ES617");
    }

    @Test
    void aboveThresholdFoldersComeFromTed() {
        assertThat(PlacspEntryParser.aboveThreshold(BY_FOLDER_STATE.get("20586305:adj").element())).isTrue();
        assertThat(PlacspEntryParser.aboveThreshold(BY_FOLDER_STATE.get("20957039:adj").element())).isFalse();
    }

    @Test
    void statesMapToFormsAndChangeKinds() {
        assertThat(notice("21211654:pre").formType()).isEqualTo(FormType.PLANNING);
        assertThat(notice("21211654:pre").procedureType()).isEqualTo("neg-wo-call");
        assertThat(notice("21211833:anul").changeKind()).isEqualTo(ChangeKind.CANCELLATION);
        NormalizedNotice ev = notice("21098272:ev");
        assertThat(ev.formType()).isEqualTo(FormType.COMPETITION);
        assertThat(ev.contractType()).isEqualTo("SERVICES");
        // Concession of services (code 22): no goods/services/works equivalent
        assertThat(notice("21087858:ev").contractType()).isNull();
        // Successive entries of one folder are versions of one procedure, in publication order.
        assertThat(notice("21087858:ev").procedureKey()).isEqualTo(notice("21087858:pub").procedureKey());
        assertThat(notice("21087858:ev").orderKey()).isGreaterThan(notice("21087858:pub").orderKey());
        assertThat(notice("21087858:ev").externalId()).isNotEqualTo(notice("21087858:pub").externalId());
    }

    @Test
    void deadlineIsSpanishTime() {
        // EndDate 2027-01-21 with EndTime in Madrid; 14:00 local in winter = 13:00 UTC
        var period = eu.tenderintel.ingestion.xml.Xml.secureFactory();
        assertThat(period).isNotNull();
        Instant d = PlacspEntryParser.deadline(element(
                "<p><EndDate>2027-01-21</EndDate><EndTime>14:00:00</EndTime></p>"));
        assertThat(d).isEqualTo(Instant.parse("2027-01-21T13:00:00Z"));
        assertThat(PlacspEntryParser.deadline(element("<p><EndDate>2027-07-01</EndDate></p>")))
                .isEqualTo(Instant.parse("2027-07-01T21:59:59Z"));
    }

    @Test
    void codeLists() {
        assertThat(List.of("1", "2", "3", "4", "5", "9", "13", "14", "7").stream()
                .map(PlacspEntryParser::procedureType).toList())
                .containsExactly("open", "restricted", "neg-wo-call", "neg-w-call", "comp-dial", "es-simplified",
                        "neg-w-call", "es-simplified", null);
        assertThat(PlacspEntryParser.contractType("1")).isEqualTo("SUPPLIES");
        assertThat(PlacspEntryParser.contractType("31")).isNull();
    }

    @Test
    void externalEntitiesAreRefused() {
        String xxe = "<?xml version=\"1.0\"?><!DOCTYPE e [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><e>&x;</e>";
        assertThatThrownBy(() -> eu.tenderintel.ingestion.xml.Xml.secureFactory().newDocumentBuilder()
                .parse(new org.xml.sax.InputSource(new java.io.StringReader(xxe))))
                .isInstanceOf(org.xml.sax.SAXException.class);
    }

    private static org.w3c.dom.Element element(String xml) {
        try {
            return eu.tenderintel.ingestion.xml.Xml.secureFactory().newDocumentBuilder()
                    .parse(new org.xml.sax.InputSource(new java.io.StringReader(xml))).getDocumentElement();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
