package eu.tenderintel.ingestion.boamp;

import static org.assertj.core.api.Assertions.assertThat;

import eu.tenderintel.ingestion.ChangeKind;
import eu.tenderintel.ingestion.NormalizedNotice;
import eu.tenderintel.ingestion.NormalizedNotice.FormType;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Real BOAMP API records (Dec 2026); the correction's link and day were adjusted to point at the contract notice. */
class BoampNoticeParserTest {

    static JsonNode records;

    @BeforeAll
    static void load() throws Exception {
        try (InputStream in = BoampNoticeParserTest.class.getResourceAsStream("/boamp/records.json")) {
            records = JsonMapper.builder().build().readTree(in);
        }
    }

    @Test
    void contractNotice() {
        NormalizedNotice n = BoampNoticeParser.parse(records.get("contractNotice"));
        assertThat(n.externalId()).isEqualTo("26-125479");
        assertThat(n.procedureKey()).isEqualTo("FR-BOAMP:26-125479");
        assertThat(n.formType()).isEqualTo(FormType.COMPETITION);
        assertThat(n.changeKind()).isEqualTo(ChangeKind.COMPETITION);
        assertThat(n.countryCode()).isEqualTo("FR");
        assertThat(n.nutsCode()).isEqualTo("FRL04"); // department 13 (Bouches-du-Rhône)
        assertThat(n.contractType()).isEqualTo("SUPPLIES");
        assertThat(n.procedureType()).isEqualTo("fr-adapted"); // procedureAdapteeO although type_procedure = OUVERT
        assertThat(n.buyer().name()).isEqualTo("Caisse des Ecoles de Marseille (13)");
        assertThat(n.buyer().nationalId()).isEqualTo("26130235000036");
        assertThat(n.estimatedValue()).isNull(); // the notice gives a range ("fourchette") without amounts
        assertThat(n.currency()).isNull();
        assertThat(n.mainCpv()).matches("\\d{8}");
        assertThat(n.documentsUrl()).isEqualTo("https://www.marches-securises.fr");
        // 12:00 French time (the API appends +00:00 without converting)
        assertThat(n.deadlines()).containsExactly(Instant.parse("2027-01-19T11:00:00Z"));
        assertThat(n.deadlineTz()).isEqualTo("+01:00"); // French winter time
        assertThat(n.publicationDate()).isEqualTo(LocalDate.of(2026, 12, 29));
        assertThat(n.externalUrl()).startsWith("https://www.boamp.fr/");
    }

    @Test
    void correctionWithStandardWordingMovesTheDeadline() {
        NormalizedNotice n = BoampNoticeParser.parse(records.get("correction"));
        assertThat(n.procedureKey()).isEqualTo("FR-BOAMP:26-125479");
        assertThat(n.changeKind()).isEqualTo(ChangeKind.CHANGE);
        assertThat(n.formType()).isEqualTo(FormType.COMPETITION);
        assertThat(n.deadlines()).containsExactly(Instant.parse("2027-02-05T11:00:00Z"));
        assertThat(n.changeReason()).contains("lire 05/02/2027");
        assertThat(n.orderKey()).isGreaterThan(BoampNoticeParser.parse(records.get("contractNotice")).orderKey());
    }

    @Test
    void structuredMapaCorrection() {
        NormalizedNotice n = BoampNoticeParser.parse(records.get("orphanCorrection"));
        assertThat(n.procedureKey()).isEqualTo("FR-BOAMP:26-123781");
        assertThat(n.deadlines()).containsExactly(Instant.parse("2027-01-29T11:00:00Z"));
        assertThat(n.nutsCode()).isEqualTo("FRY50"); // Mayotte (976)
    }

    @Test
    void awardNamesWinnersWithoutGuessingValues() {
        NormalizedNotice n = BoampNoticeParser.parse(records.get("award"));
        assertThat(n.procedureKey()).isEqualTo("FR-BOAMP:26-89686");
        assertThat(n.formType()).isEqualTo(FormType.RESULT);
        assertThat(n.winners()).extracting(NormalizedNotice.Winner::name).containsExactly("ACO AMENAGEMENT", "EBGI");
        assertThat(n.winners()).allMatch(w -> w.value() == null);
        assertThat(n.nutsCode()).isNull(); // nine departments: country only
    }

    @Test
    void dspNoticeUsesStatedNuts() {
        NormalizedNotice n = BoampNoticeParser.parse(records.get("dspNotice"));
        assertThat(n.procedureType()).isEqualTo("fr-dsp");
        assertThat(n.nutsCode()).isEqualTo("FRE11");
        assertThat(n.estimatedValue()).isEqualByComparingTo(new BigDecimal("40000"));
        assertThat(n.referenceNumber()).isEqualTo("CCIR-PATRI-2026-83");
        assertThat(n.cpvCodes()).containsExactly("55320000");
        assertThat(n.description()).startsWith("La consultation porte sur"); // lot text, not the repeated title
    }

    @Test
    void cancellation() {
        NormalizedNotice n = BoampNoticeParser.parse(records.get("cancellation"));
        assertThat(n.changeKind()).isEqualTo(ChangeKind.CANCELLATION);
        assertThat(n.procedureKey()).isEqualTo("FR-BOAMP:26-118973");
    }

    @Test
    void departmentMapping() {
        assertThat(FrenchDepartments.nuts3("2A")).isEqualTo("FRM01");
        assertThat(FrenchDepartments.nuts3("1")).isEqualTo("FRK21");
        assertThat(FrenchDepartments.nuts3("974")).isEqualTo("FRY40");
        assertThat(FrenchDepartments.nuts3("99")).isNull();
        assertThat(BoampNoticeParser.nuts(JsonMapper.builder().build().createObjectNode(), List.of("75", "92")))
                .isNull();
    }
}
