package eu.tenderintel.ingestion.rhr;

import static org.assertj.core.api.Assertions.assertThat;

import eu.tenderintel.ingestion.ChangeKind;
import eu.tenderintel.ingestion.NormalizedNotice;
import eu.tenderintel.ingestion.NormalizedNotice.FormType;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Real notices of the Estonian Public Procurement Register open data (December 2026). */
class RhrNoticeParserTest {

    static final List<NormalizedNotice> CALLS = new ArrayList<>();
    static final List<NormalizedNotice> AWARDS = new ArrayList<>();

    @BeforeAll
    static void load() throws Exception {
        RhrClient.notices(Path.of(RhrNoticeParserTest.class.getResource("/rhr/notice-2026-12.xml").toURI()),
                (root, xml) -> CALLS.add(RhrNoticeParser.parse(root, "https://example.invalid/file.xml")));
        RhrClient.notices(Path.of(RhrNoticeParserTest.class.getResource("/rhr/notice_award-2026-12.xml").toURI()),
                (root, xml) -> AWARDS.add(RhrNoticeParser.parse(root, "https://example.invalid/file.xml")));
    }

    static NormalizedNotice find(List<NormalizedNotice> list, String idPrefix) {
        return list.stream().filter(n -> n.externalId().startsWith(idPrefix)).findFirst().orElseThrow();
    }

    @Test
    void readsEveryNoticeOfTheFiles() {
        assertThat(CALLS).hasSize(9);
        assertThat(AWARDS).hasSize(5);
    }

    @Test
    void simplifiedProcedureCall() {
        NormalizedNotice n = find(CALLS, "ec2123c6");
        assertThat(n.procedureKey()).isEqualTo("eforms:15c69066-d94f-46b5-86df-1cd1c60967d1");
        assertThat(n.externalId()).startsWith("ec2123c6-").endsWith("-1");
        assertThat(n.formType()).isEqualTo(FormType.COMPETITION);
        assertThat(n.changeKind()).isEqualTo(ChangeKind.COMPETITION);
        assertThat(n.procedureType()).isEqualTo("ee-simple");
        assertThat(n.title()).startsWith("Sillamäe Vanalinna Koolile kompleksturvateenuse");
        assertThat(n.buyer().name()).isEqualTo("Sillamäe Vanalinna Kool");
        assertThat(n.buyer().nationalId()).isEqualTo("75012044");
        assertThat(n.countryCode()).isEqualTo("EE");
        assertThat(n.titleLang()).isEqualTo("et");
        assertThat(n.referenceNumber()).isEqualTo("318636");
        assertThat(n.publicationDate()).isEqualTo(LocalDate.of(2026, 12, 7));
        assertThat(n.deadlines()).hasSize(1);
        assertThat(n.deadlineTz()).isEqualTo("+02:00");
        assertThat(n.externalUrl()).matches("https://riigihanked\\.riik\\.ee/rhr-web/#/procurement/\\d+/general-info");
        assertThat(n.cpvCodes()).isNotEmpty();
    }

    @Test
    void changeNoticeAndNationalProcedureNames() {
        NormalizedNotice change = find(CALLS, "6d2cb4a9");
        assertThat(change.changeKind()).isEqualTo(ChangeKind.CHANGE);
        assertThat(change.orderKey()).isGreaterThan(find(CALLS, "ec2123c6").orderKey());
        assertThat(find(CALLS, "253094e1").procedureType()).isEqualTo("ee-grant");
        assertThat(find(CALLS, "355c51e9").procedureType()).isEqualTo("ee-small");
        assertThat(find(CALLS, "164abb99").procedureType()).isEqualTo("open");
        assertThat(find(CALLS, "82df8422").lots()).hasSize(12);
    }

    @Test
    void awardWithWinner() {
        NormalizedNotice n = find(AWARDS, "a8707679");
        assertThat(n.formType()).isEqualTo(FormType.RESULT);
        assertThat(n.changeKind()).isEqualTo(ChangeKind.AWARD);
        assertThat(n.winners()).hasSize(1);
        assertThat(n.winners().getFirst().name()).isEqualTo("Forus Security AS");
        assertThat(n.winners().getFirst().nationalId()).isEqualTo("10622346");
        assertThat(n.winners().getFirst().countryCode()).isEqualTo("EE");
        assertThat(n.winners().getFirst().value()).isEqualByComparingTo("16812.00");
        // the award date is a "2000-01-01" placeholder: the contract conclusion date stands in
        assertThat(n.awardDate()).isEqualTo(LocalDate.of(2026, 12, 28));
        // award notices carry no procurement page: the monthly file is linked
        assertThat(n.externalUrl()).isEqualTo("https://example.invalid/file.xml");
    }

    @Test
    void awardWithoutWinner() {
        NormalizedNotice n = find(AWARDS, "e89f7d20");
        assertThat(n.formType()).isEqualTo(FormType.RESULT);
        assertThat(n.winners()).isEmpty();
        assertThat(n.awardDate()).isNull();
    }

    @Test
    void helpers() {
        assertThat(RhrNoticeParser.referenceNumber("316254-0000")).isEqualTo("316254");
        assertThat(RhrNoticeParser.nuts("EEZZZ")).isNull();
        assertThat(RhrNoticeParser.nuts("EE001")).isEqualTo("EE001");
        assertThat(RhrNoticeParser.procurementId(
                "https://riigihanked.riik.ee/rhr-web/#/procurement/9876543/documents?group=B")).isEqualTo("9876543");
    }
}
