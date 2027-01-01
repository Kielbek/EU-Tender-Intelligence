package eu.tenderintel.ingestion.khmdhs;

import static org.assertj.core.api.Assertions.assertThat;

import eu.tenderintel.ingestion.ChangeKind;
import eu.tenderintel.ingestion.NormalizedNotice;
import eu.tenderintel.ingestion.NormalizedNotice.FormType;
import java.io.InputStream;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Real records of the ΚΗΜΔΗΣ open data API (December 2026). */
class KhmdhsParserTest {

    static final JsonMapper JSON = JsonMapper.builder().build();

    static JsonNode record(String file, String ref) throws Exception {
        try (InputStream in = KhmdhsParserTest.class.getResourceAsStream("/khmdhs/" + file + ".json")) {
            for (JsonNode r : JSON.readTree(in).get("content")) {
                if (ref.equals(r.get("referenceNumber").asString())) {
                    return r;
                }
            }
        }
        throw new IllegalArgumentException(ref);
    }

    @Test
    void openCallBelowThreshold() throws Exception {
        JsonNode r = record("notice-2026-12-15", "26PROC020453892");
        assertThat(KhmdhsParser.national(r)).isTrue();
        NormalizedNotice n = KhmdhsParser.notice(r, "GR-KHMDHS:26PROC020453892");
        assertThat(n.externalId()).isEqualTo("26PROC020453892-2"); // second version of the record
        assertThat(n.formType()).isEqualTo(FormType.COMPETITION);
        assertThat(n.changeKind()).isEqualTo(ChangeKind.COMPETITION);
        assertThat(n.procedureType()).isEqualTo("open");
        assertThat(n.contractType()).isEqualTo("SERVICES");
        assertThat(n.buyer().name()).isEqualTo("ΠΕΡΙΒΑΛΛΟΝΤΙΚΟΣ ΣΥΝΔΕΣΜΟΣ ΔΗΜΩΝ ΑΘΗΝΑΣ ΠΕΙΡΑΙΑ");
        assertThat(n.buyer().nationalId()).isEqualTo("099077483");
        assertThat(n.countryCode()).isEqualTo("GR");
        assertThat(n.nutsCode()).isEqualTo("EL307");
        assertThat(n.city()).isEqualTo("ΚΕΡΑΤΣΙΝΙ");
        assertThat(n.estimatedValue()).isEqualByComparingTo("88020"); // without VAT
        assertThat(n.cpvCodes()).containsExactly("90513300", "90512000", "98371120");
        // 12/01/2027 10:00 Athens (UTC+2)
        assertThat(n.deadlines()).containsExactly(Instant.parse("2027-01-12T08:00:00Z"));
        assertThat(n.deadlineTz()).isEqualTo("+02:00");
        assertThat(n.referenceNumber()).isEqualTo("26PROC020453892");
        assertThat(n.publicationDate()).isEqualTo(LocalDate.of(2026, 12, 15));
        assertThat(n.externalUrl()).startsWith("https://diavgeia.gov.gr/");
        assertThat(n.titleLang()).isEqualTo("el");
    }

    @Test
    void directAwardInvitationKeepsItsOwnType() throws Exception {
        NormalizedNotice n = KhmdhsParser.notice(record("notice-2026-12-15", "26PROC020453904"), "k");
        assertThat(n.procedureType()).isEqualTo("gr-direct");
        assertThat(n.noticeType()).isEqualTo("Πρόσκληση");
        assertThat(n.contractType()).isEqualTo("SUPPLIES");
        assertThat(n.externalUrl())
                .isEqualTo("https://cerpp.eprocurement.gov.gr/khmdhs-opendata/notice/attachment/26PROC020453904");
    }

    @Test
    void aboveThresholdIsSkipped() throws Exception {
        assertThat(KhmdhsParser.national(record("notice-2026-12-15", "26PROC020453582"))).isFalse();
    }

    @Test
    void amendmentAndCancellation() throws Exception {
        JsonNode amendment = record("notice-2026-12-15", "26PROC020444753");
        assertThat(KhmdhsParser.amends(amendment)).isEqualTo("26PROC020375180");
        NormalizedNotice n = KhmdhsParser.notice(amendment, "GR-KHMDHS:26PROC020375180");
        assertThat(n.changeKind()).isEqualTo(ChangeKind.CHANGE);
        assertThat(n.procedureType()).isEqualTo("neg-wo-call");

        JsonNode cancelled = record("notice-2026-12-15", "26PROC020446538");
        NormalizedNotice c = KhmdhsParser.cancellation(cancelled, "GR-KHMDHS:26PROC020446538");
        assertThat(c.changeKind()).isEqualTo(ChangeKind.CANCELLATION);
        assertThat(c.externalId()).isEqualTo("26PROC020446538-cancel");
        assertThat(c.changeReason()).isEqualTo("Ματαίωση: Εκ παραδρομής ανάρτηση.");
        assertThat(c.orderKey()).isGreaterThan(KhmdhsParser.notice(cancelled, "k").orderKey());
        assertThat(c.documentsUrl()).isEqualTo("https://diavgeia.gov.gr/luminapi/api/decisions/92ΩΜΩ99-ΨΗΔ/document");
    }

    @Test
    void awardWithOneWinner() throws Exception {
        JsonNode r = record("auction-2026-12-15", "26AWRD020453154");
        assertThat(KhmdhsParser.noticeOf(r)).isEqualTo("26PROC019635153");
        NormalizedNotice n = KhmdhsParser.award(r, "GR-KHMDHS:26PROC019635153");
        assertThat(n.formType()).isEqualTo(FormType.RESULT);
        assertThat(n.winners()).hasSize(1);
        assertThat(n.winners().getFirst().name()).isEqualTo("Ν. ΠΑΥΛΟΥ ΜΟΝΟΠΡΟΣΩΠΗ ΙΔΙΩΤΙΚΗ ΚΕΦΑΛΑΙΟΥΧΙΚΗ ΕΤΑΙΡΙΑ");
        assertThat(n.winners().getFirst().nationalId()).isEqualTo("801403163");
        assertThat(n.winners().getFirst().countryCode()).isEqualTo("GR");
        assertThat(n.winners().getFirst().value()).isEqualByComparingTo("40270");
        assertThat(n.awardDate()).isEqualTo(LocalDate.of(2026, 12, 11));
        assertThat(n.noticeType()).isEqualTo("Ανάθεση");
    }

    @Test
    void bareReferenceAsTitleIsReplacedByTheFirstItem() throws Exception {
        tools.jackson.databind.node.ObjectNode r = (tools.jackson.databind.node.ObjectNode)
                record("notice-2026-12-15", "26PROC020453892").deepCopy();
        r.put("title", "26REQ020568993");
        NormalizedNotice n = KhmdhsParser.notice(r, "k");
        assertThat(n.title()).doesNotStartWith("26REQ");
        assertThat(n.title()).isEqualTo(r.get("objectDetails").get(0).get("shortDescription").asString().strip());
    }

    @Test
    void helpers() {
        assertThat(KhmdhsParser.instant("2026-12-16")).isEqualTo(Instant.parse("2026-12-15T22:00:00Z"));
        assertThat(KhmdhsParser.instant("2026-07-01T10:00:00")).isEqualTo(Instant.parse("2026-07-01T07:00:00Z"));
        assertThat(KhmdhsParser.vat("12345")).isNull();
        assertThat(KhmdhsParser.vat("099077483")).isEqualTo("099077483");
    }
}
