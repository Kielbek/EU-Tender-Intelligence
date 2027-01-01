package eu.tenderintel.ingestion.iub;

import static org.assertj.core.api.Assertions.assertThat;

import eu.tenderintel.ingestion.ChangeKind;
import eu.tenderintel.ingestion.NormalizedNotice;
import eu.tenderintel.ingestion.NormalizedNotice.FormType;
import java.io.InputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Real notices of 2, 8 and 14 December 2026 from open.iub.gov.lv. */
class IubNoticeParserTest {

    static final JsonMapper JSON = JsonMapper.builder().build();

    static List<JsonNode> day(String file) throws Exception {
        try (InputStream in = IubNoticeParserTest.class.getResourceAsStream("/iub/" + file)) {
            List<JsonNode> out = new ArrayList<>();
            JSON.readTree(in).forEach(out::add);
            return out;
        }
    }

    static JsonNode notice(String file, String idPrefix) throws Exception {
        return day(file).stream().filter(n -> n.get("identifier").asString().startsWith(idPrefix)).findFirst()
                .orElseThrow();
    }

    static NormalizedNotice parse(String file, String idPrefix, LocalDate day) throws Exception {
        JsonNode n = notice(file, idPrefix);
        return IubNoticeParser.parse(n, day, 0, n.get("identifier").asString(), "file");
    }

    @Test
    void keepsNationalNoticesOnly() throws Exception {
        List<JsonNode> d = day("02-12-2026.json");
        assertThat(d.stream().filter(IubNoticeParser::national).count()).isEqualTo(4);
        assertThat(IubNoticeParser.national(notice("02-12-2026.json", "52afb835"))).isFalse(); // pil-over
        assertThat(IubNoticeParser.national(notice("02-12-2026.json", "67b6b046"))).isFalse(); // execution report
    }

    @Test
    void competitionBelowThreshold() throws Exception {
        NormalizedNotice n = parse("02-12-2026.json", "6fe1ecbc", LocalDate.of(2026, 12, 2));
        assertThat(n.formType()).isEqualTo(FormType.COMPETITION);
        assertThat(n.changeKind()).isEqualTo(ChangeKind.COMPETITION);
        assertThat(n.procedureKey()).startsWith("LV-IUB:cd6fa82d-");
        assertThat(n.title()).startsWith("Objekta “Tilta izbūve pāri ūdenstecei");
        assertThat(n.buyer().name()).isEqualTo("Saulkrastu novada pašvaldība");
        assertThat(n.buyer().nationalId()).isEqualTo("90000068680");
        assertThat(n.buyer().countryCode()).isEqualTo("LV");
        assertThat(n.nutsCode()).isEqualTo("LV00C");
        assertThat(n.contractType()).isEqualTo("WORKS");
        assertThat(n.procedureType()).isEqualTo("open");
        assertThat(n.mainCpv()).isEqualTo("45221100");
        assertThat(n.cpvCodes()).containsExactly("45221100", "71242000", "71248000");
        assertThat(n.estimatedValue()).isEqualByComparingTo("45000");
        assertThat(n.currency()).isEqualTo("EUR");
        // 21/12/2026 09:00 Riga (UTC+2)
        assertThat(n.deadlines()).containsExactly(Instant.parse("2026-12-21T07:00:00Z"));
        assertThat(n.deadlineTz()).isEqualTo("+02:00");
        assertThat(n.referenceNumber()).isEqualTo("SNP 2026/46");
        assertThat(n.documentsUrl()).isEqualTo("https://www.eis.gov.lv/EKEIS/Supplier/Procurement/187072");
        assertThat(n.externalUrl()).isEqualTo(n.documentsUrl());
        assertThat(n.lots()).isEmpty(); // a single lot is the procedure itself
        assertThat(n.publicationDate()).isEqualTo(LocalDate.of(2026, 12, 2));
    }

    @Test
    void republishedNoticeIsAChange() throws Exception {
        NormalizedNotice first = parse("02-12-2026.json", "6fe1ecbc", LocalDate.of(2026, 12, 2));
        NormalizedNotice copy = parse("08-12-2026.json", "95273f77", LocalDate.of(2026, 12, 8));
        assertThat(copy.changeKind()).isEqualTo(ChangeKind.CHANGE);
        assertThat(copy.changeReason()).startsWith("Grozījums būvprojekta vadītāja kvalifikācijā");
        assertThat(copy.procedureKey()).isEqualTo(first.procedureKey());
        assertThat(copy.orderKey()).isGreaterThan(first.orderKey());
    }

    @Test
    void resultWithoutWinner() throws Exception {
        NormalizedNotice n = parse("14-12-2026.json", "0601de78", LocalDate.of(2026, 12, 14));
        assertThat(n.formType()).isEqualTo(FormType.RESULT);
        assertThat(n.changeKind()).isEqualTo(ChangeKind.AWARD);
        assertThat(n.winners()).isEmpty();
        assertThat(n.tendersReceived()).isZero();
        assertThat(n.procedureKey()).isEqualTo(parse("02-12-2026.json", "6fe1ecbc", LocalDate.of(2026, 12, 2))
                .procedureKey());
    }

    @Test
    void sameWinnerOfTwoLotsIsOneWinnerWithTheTotal() throws Exception {
        NormalizedNotice n = parse("14-12-2026.json", "a9aad3cc", LocalDate.of(2026, 12, 14));
        assertThat(n.winners()).hasSize(1);
        assertThat(n.winners().getFirst().name()).isEqualTo("Sabiedrība ar ierobežotu atbildību \"TERMOLAT\"");
        assertThat(n.winners().getFirst().nationalId()).isEqualTo("40103306998");
        assertThat(n.winners().getFirst().countryCode()).isEqualTo("LV");
        assertThat(n.winners().getFirst().value()).isEqualByComparingTo("626118.19");
        assertThat(n.awardDate()).isEqualTo(LocalDate.of(2026, 12, 14));
        assertThat(n.tendersReceived()).isNull(); // two lots
        assertThat(n.nutsCode()).isEqualTo("LV009");
        assertThat(n.lots()).hasSize(2);
        assertThat(n.externalUrl()).isEqualTo("file"); // no page of its own: the daily file
    }

    @Test
    void lotsAndTheirSum() throws Exception {
        NormalizedNotice n = parse("02-12-2026.json", "b6b19597", LocalDate.of(2026, 12, 2));
        assertThat(n.lots()).hasSize(6);
        assertThat(n.lots().getFirst().title()).isEqualTo("Lote Nr. 1 – CO₂ membrānu sistēma");
        assertThat(n.estimatedValue()).isEqualByComparingTo("1200000");
        assertThat(n.mainCpv()).isNull();
        assertThat(n.contractType()).isEqualTo("SUPPLIES");
        assertThat(n.procedureType()).isNull();
        assertThat(n.nutsCode()).isEqualTo("LV009"); // buyer's region
    }

    @Test
    void smallProcurementAndPlanning() throws Exception {
        NormalizedNotice small = parse("02-12-2026.json", "4888a946", LocalDate.of(2026, 12, 2));
        assertThat(small.procedureType()).isEqualTo("lv-small");
        NormalizedNotice plan = parse("02-12-2026.json", "eadec2d3", LocalDate.of(2026, 12, 2));
        assertThat(plan.formType()).isEqualTo(FormType.PLANNING);
        assertThat(plan.changeKind()).isEqualTo(ChangeKind.PRIOR_INFORMATION);
        // planning notices have no procedure id: keyed by the notice
        assertThat(plan.procedureKey()).startsWith("LV-IUB:eadec2d3");
    }

    @Test
    void copiesComeAfterTheirOriginalWithinADay() throws Exception {
        List<IubIngestionService.Item> items = IubIngestionService.ordered(day("08-12-2026.json"));
        List<String> ids = items.stream().map(i -> i.node().get("identifier").asString().substring(0, 8)).toList();
        assertThat(ids.indexOf("30805bcc")).isLessThan(ids.indexOf("bdfcb457"));
        IubIngestionService.Item copy = items.stream()
                .filter(i -> i.node().get("identifier").asString().startsWith("bdfcb457")).findFirst().orElseThrow();
        assertThat(copy.depth()).isEqualTo(1);
        assertThat(copy.rootId()).startsWith("30805bcc");
    }

    @Test
    void codes() {
        assertThat(IubNoticeParser.nuts("LV00A")).isEqualTo("LV00A");
        assertThat(IubNoticeParser.nuts("EE001")).isNull();
        assertThat(IubNoticeParser.dateTime("04/01/2027", "")).isEqualTo(Instant.parse("2027-01-04T21:59:59Z"));
        assertThat(IubNoticeParser.amount("0.00")).isNull();
        assertThat(IubNoticeParser.date("31/02/2026")).isNull();
    }
}
