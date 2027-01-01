package eu.tenderintel.ingestion.bkms;

import static org.assertj.core.api.Assertions.assertThat;

import eu.tenderintel.ingestion.ChangeKind;
import eu.tenderintel.ingestion.NormalizedNotice;
import eu.tenderintel.ingestion.NormalizedNotice.FormType;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;

/** Real notices of the Bekanntmachungsservice exports (December 2026), both profiles. */
class BkmsNoticeParserTest {

    static final Map<String, Element> FILES = new HashMap<>();

    @BeforeAll
    static void load() throws Exception {
        BkmsClient client = new BkmsClient(org.springframework.web.client.RestClient.builder(), TestProps.props());
        for (String day : new String[] {"2026-12-01", "2026-12-02"}) {
            Path tmp = Files.createTempFile("bkms-test", ".zip");
            try (var in = BkmsNoticeParserTest.class.getResourceAsStream("/bkms/" + day + ".zip")) {
                Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
            }
            for (BkmsClient.Notice n : client.notices(tmp)) {
                FILES.put(n.file(), n.root());
            }
            Files.delete(tmp);
        }
    }

    static NormalizedNotice parse(String file) {
        return BkmsNoticeParser.parse(FILES.get(file), LocalDate.of(2026, 12, 1));
    }

    @Test
    void euDirectiveNoticesAreLeftToTed() {
        assertThat(FILES).hasSize(9);
        assertThat(FILES.entrySet().stream().filter(e -> !BkmsNoticeParser.national(e.getValue())).map(Map.Entry::getKey))
                .containsExactly("0021574f-aa12-4438-b477-6a3a5941d432-01.xml");
    }

    @Test
    void awardOfTheEformsDeProfile() {
        NormalizedNotice n = parse("10666db0-f36d-4d7d-be1c-b6976e58ed95-01.xml");
        assertThat(n.formType()).isEqualTo(FormType.RESULT);
        assertThat(n.procedureKey()).isEqualTo("DE-BKMS:04d2f6ed-322a-43b5-9201-3c190c9462c1");
        assertThat(n.externalId()).isEqualTo("10666db0-f36d-4d7d-be1c-b6976e58ed95-1");
        assertThat(n.externalUrl()).isEqualTo("https://oeffentlichevergabe.de/ui/notices/10666db0-f36d-4d7d-be1c-b6976e58ed95");
        assertThat(n.buyer().name()).isEqualTo("Bundesanstalt für Immobilienaufgaben");
        assertThat(n.buyer().nationalId()).isEqualTo("991-80032-33");
        assertThat(n.nutsCode()).isEqualTo("DE136");
        assertThat(n.mainCpv()).isEqualTo("90919200");
        assertThat(n.contractType()).isEqualTo("SERVICES");
        assertThat(n.procedureType()).isEqualTo("neg-wo-call");
        assertThat(n.estimatedValue()).isEqualByComparingTo(new BigDecimal("46244.04"));
        assertThat(n.winners()).singleElement().satisfies(w -> {
            assertThat(w.name()).isEqualTo("Mr. Green Hausmeisterservice");
            assertThat(w.nationalId()).isNull(); // "keine Angabe"
            assertThat(w.size()).isEqualTo("small");
            assertThat(w.value()).isEqualByComparingTo(new BigDecimal("46244.04"));
        });
        assertThat(n.tendersReceived()).isEqualTo(3);
        assertThat(n.awardDate()).isNull(); // placeholder 2000-01-01
        assertThat(n.publishedAt()).isEqualTo(Instant.parse("2026-12-15T08:44:44Z"));
    }

    @Test
    void contractNoticeWithNationalProcedure() {
        NormalizedNotice n = parse("2f11c7d0-6e47-4c47-b3f2-20bf04534fce-1.xml");
        assertThat(n.formType()).isEqualTo(FormType.COMPETITION);
        assertThat(n.changeKind()).isEqualTo(ChangeKind.COMPETITION);
        assertThat(n.procedureType()).isEqualTo("open"); // de-open, Öffentliche Ausschreibung (UVgO)
        assertThat(n.mainCpv()).isEqualTo("80000000");
        assertThat(n.deadlines()).containsExactly(Instant.parse("2027-01-26T10:00:00Z")); // 11:00 German time
        assertThat(n.deadlineTz()).isEqualTo("+01:00");
        assertThat(n.referenceNumber()).isEqualTo("701-26-45ind-20348");
        assertThat(n.documentsUrl()).isEqualTo("https://www.evergabe-online.de/tenderdetails.html?id=914547");
        assertThat(n.city()).isEqualTo("Nürnberg");
        // the e-sender's address (Beschaffungsamt, Bonn, DEA22) is not the buyer's
        assertThat(n.nutsCode()).isNull();
        assertThat(n.description()).startsWith("individuellen Maßnahme Eventcoaching");
    }

    @Test
    void olderProfileCategoryCpvsAreDropped() {
        NormalizedNotice n = parse("26100116-1.xml");
        // no procedure id in this profile: the tender's link on the platform identifies it
        assertThat(n.procedureKey()).isEqualTo("DE-BKMS:url:www.meinauftrag.rib.de/public/DetailsByPlatformIdAndTenderId"
                + "/platformId/7/tenderId/121017259");
        assertThat(n.cpvCodes()).isEmpty(); // 45, 43, 44, 71: the platform's "works" category
        assertThat(n.contractType()).isEqualTo("WORKS");
        assertThat(n.nutsCode()).isEqualTo("DEF"); // the state only
        assertThat(n.city()).isEqualTo("Geesthacht");
        assertThat(n.publicationDate()).isEqualTo(LocalDate.of(2026, 11, 30));
    }

    @Test
    void bavarianExPostNoticeIsAResult() {
        NormalizedNotice n = parse("26100032-1.xml");
        assertThat(n.formType()).isEqualTo(FormType.RESULT);
        assertThat(n.title()).isEqualTo("Uebungsunterstuetzung PSH"); // "Vergebener Auftrag: " removed
        assertThat(n.winners()).isEmpty();
        assertThat(n.city()).isEqualTo("Wildflecken"); // "97772 Wildflecken"
        assertThat(n.contractType()).isEqualTo("SERVICES");
    }

    @Test
    void changeNoticeMovesTheDeadline() {
        NormalizedNotice first = parse("03ae6baf-43e9-4ee1-99fb-e50a3d22b488-1.xml");
        NormalizedNotice change = parse("03ae6baf-43e9-4ee1-99fb-e50a3d22b488-2.xml");
        assertThat(change.changeKind()).isEqualTo(ChangeKind.CHANGE);
        assertThat(change.procedureKey()).isEqualTo(first.procedureKey());
        assertThat(change.orderKey()).isGreaterThan(first.orderKey());
        assertThat(first.deadlines()).containsExactly(Instant.parse("2026-12-18T11:00:00Z"));
        assertThat(change.deadlines()).containsExactly(Instant.parse("2027-01-08T11:00:00Z"));
    }

    @Test
    void streetIsNotATown() {
        assertThat(parse("26097998-1.xml").city()).isNotEqualTo("Michaelisstraße");
        assertThat(BkmsNoticeParser.city("38124 Braunschweig, Inhoffenstraße 7")).isEqualTo("Braunschweig");
        assertThat(BkmsNoticeParser.city("K 27 (Blekendorf - Högsdorf) und K 40")).isNull();
    }

    @Test
    void titleFallsBackToTheDescription() throws Exception {
        String xml = """
                <ContractNotice xmlns:cbc="urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2"
                    xmlns:cac="urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2">
                  <cbc:ID>26109904</cbc:ID><cbc:ContractFolderID/><cbc:RegulatoryDomain>de-vob</cbc:RegulatoryDomain>
                  <cbc:NoticeTypeCode listName="competition">cn-standard</cbc:NoticeTypeCode>
                  <cac:ProcurementProject><cbc:Name/><cbc:Description>Einfriedung, Fahrradstellplatz, Wegebau</cbc:Description>
                  </cac:ProcurementProject>
                </ContractNotice>""";
        Element root = eu.tenderintel.ingestion.xml.Xml.secureFactory().newDocumentBuilder()
                .parse(new org.xml.sax.InputSource(new java.io.StringReader(xml))).getDocumentElement();
        NormalizedNotice n = BkmsNoticeParser.parse(root, LocalDate.of(2026, 12, 2));
        assertThat(n.title()).isEqualTo("Einfriedung, Fahrradstellplatz, Wegebau");
        assertThat(n.description()).isNull(); // same as the title
    }

    @Test
    void platformLinkIdentifiesTheProcedure() {
        String lot = "https://bieterzugang.deutsche-evergabe.de/evergabe.bieter/api/supplier/external/deeplink/subproject/"
                + "17d820f4-fa11-42f0-845d-86cb78942d4b/awardnotice?lot=16";
        assertThat(BkmsNoticeParser.platformKey(lot)).isEqualTo("url:17d820f4-fa11-42f0-845d-86cb78942d4b");
        assertThat(BkmsNoticeParser.platformKey("https://vergabe.example.de/notice?id=51234&lot=2"))
                .isEqualTo("url:vergabe.example.de/notice?id=51234");
        assertThat(BkmsNoticeParser.platformKey("https://www.bsr.de/veroeffentlichungen-und-ausschreibungen")).isNull();
        assertThat(BkmsNoticeParser.platformKey("https://vergabe.brw-haan.de")).isNull();
        assertThat(BkmsNoticeParser.platformKey("https://vergabe.brw-haan.de/")).isNull();
        assertThat(BkmsNoticeParser.platformKey(null)).isNull();
    }

    @Test
    void codes() {
        assertThat(BkmsNoticeParser.cpv("45000000-7")).isEqualTo("45000000");
        assertThat(BkmsNoticeParser.cpv("50")).isEqualTo("50000000");
        assertThat(BkmsNoticeParser.cpv("4523")).isNull();
        assertThat(BkmsNoticeParser.procedureType("de-restricted-wo-call")).isEqualTo("de-restricted-wo-call");
        assertThat(BkmsNoticeParser.procedureType("us-free-no-tw")).isEqualTo("neg-wo-call");
        assertThat(BkmsNoticeParser.procedureType("beabsichtigte Beschränkte Ausschreibung")).isNull();
        assertThat(BkmsNoticeParser.nuts("DEA22")).isEqualTo("DEA22");
        assertThat(BkmsNoticeParser.nuts("FR101")).isNull();
        assertThat(BkmsNoticeParser.at(LocalDate.of(2027, 7, 1), "10:00:00Z", java.time.LocalTime.NOON))
                .isEqualTo(Instant.parse("2027-07-01T10:00:00Z"));
        assertThat(BkmsNoticeParser.at(LocalDate.of(2027, 7, 1), "10:00", java.time.LocalTime.NOON))
                .isEqualTo(Instant.parse("2027-07-01T08:00:00Z"));
    }
}
