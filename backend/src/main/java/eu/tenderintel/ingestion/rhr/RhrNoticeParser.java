package eu.tenderintel.ingestion.rhr;

import static eu.tenderintel.ingestion.xml.Xml.amount;
import static eu.tenderintel.ingestion.xml.Xml.child;
import static eu.tenderintel.ingestion.xml.Xml.children;
import static eu.tenderintel.ingestion.xml.Xml.date;
import static eu.tenderintel.ingestion.xml.Xml.descendants;
import static eu.tenderintel.ingestion.xml.Xml.path;
import static eu.tenderintel.ingestion.xml.Xml.text;

import eu.tenderintel.ingestion.ChangeKind;
import eu.tenderintel.ingestion.CountryResolver;
import eu.tenderintel.ingestion.NormalizedNotice;
import eu.tenderintel.ingestion.NormalizedNotice.FormType;
import eu.tenderintel.ingestion.NormalizedNotice.Lot;
import eu.tenderintel.ingestion.NormalizedNotice.Party;
import eu.tenderintel.ingestion.bkms.BkmsNoticeParser;
import eu.tenderintel.ingestion.ted.TedNoticeParser;
import eu.tenderintel.ingestion.xml.Eforms;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.w3c.dom.Element;

/**
 * Turns one eForms notice of the Estonian Public Procurement Register (Riigihangete register) open data into a
 * {@link NormalizedNotice}.
 *
 * <p>The register publishes every notice in eForms, national and EU alike, with the same procedure identifier
 * ({@code ContractFolderID}) that TED shows. The procedure key is therefore the one the TED import uses, so a notice
 * that also reaches TED joins the same tender instead of duplicating it. National procedures are named in the
 * procedure description (BT-88): "Lihthange" (simplified procedure below the EU thresholds), "Väikehange" (small
 * procurement), "Toetuse saaja ost" (purchase by a grant recipient) and others.
 */
public final class RhrNoticeParser {

    public static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");
    /** Same key as the TED import: {@code eforms:} + the procedure identifier in lower case. */
    static final String KEY_PREFIX = "eforms:";
    static final String PROCUREMENT_URL = "https://riigihanked.riik.ee/rhr-web/#/procurement/";
    private static final Pattern NUTS = Pattern.compile("EE[0-9]{1,3}");
    private static final Pattern PROCUREMENT_IN_URL = Pattern.compile("rhr-web/#/procurement/(\\d+)(?:/|$)");

    private RhrNoticeParser() {
    }

    /** @param fileUrl the register's monthly file, linked when the notice has no procurement page (awards) */
    public static NormalizedNotice parse(Element notice, String fileUrl) {
        String id = text(child(notice, "ID"));
        String folder = text(child(notice, "ContractFolderID"));
        if (id == null || folder == null) {
            throw new IllegalArgumentException("notice without ID or procedure identifier");
        }
        int version = Eforms.version(text(child(notice, "VersionID")));
        LocalDate issued = date(text(child(notice, "IssueDate")));
        if (issued == null) {
            throw new IllegalArgumentException("notice " + id + " without issue date");
        }
        Instant published = Eforms.at(issued, text(child(notice, "IssueTime")), LocalTime.NOON, TALLINN);

        Map<String, Element> orgs = Eforms.organisations(notice);
        Element buyerParty = Eforms.party(path(notice, "ContractingParty", "Party"), orgs);
        Element project = child(notice, "ProcurementProject");
        List<Element> lotEls = children(notice, "ProcurementProjectLot");

        Element typeCode = child(notice, "NoticeTypeCode");
        String list = typeCode == null ? "" : typeCode.getAttribute("listName");
        FormType form = "change".equals(list) ? FormType.COMPETITION : TedNoticeParser.formType(list);
        List<Element> changes = descendants(child(notice, "UBLExtensions"), "Changes");
        String reason = changes.isEmpty() ? null : text(descendants(changes.getFirst(), "ReasonCode").stream()
                .findFirst().orElse(null));
        ChangeKind change = TedNoticeParser.changeKind(form, reason, !changes.isEmpty() || "change".equals(list));
        String changeText = changes.isEmpty() ? null
                : text(descendants(changes.getFirst(), "ChangeDescription").stream().findFirst().orElse(null));

        String title = text(child(project, "Name"));
        for (int i = 0; title == null && i < lotEls.size(); i++) {
            title = text(path(lotEls.get(i), "ProcurementProject", "Name"));
        }
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("notice " + id + " without title");
        }

        List<String> cpvs = new ArrayList<>();
        Eforms.addCpvs(project, cpvs);
        for (Element lot : lotEls) {
            Eforms.addCpvs(child(lot, "ProcurementProject"), cpvs);
        }
        cpvs = new ArrayList<>(new LinkedHashSet<>(cpvs));
        String contractType = BkmsNoticeParser.contractType(text(child(project, "ProcurementTypeCode")));
        if (contractType == null && !cpvs.isEmpty()) {
            contractType = BkmsNoticeParser.typeOfCpv(cpvs.getFirst());
        }

        String nuts = null;
        String place = null;
        List<Element> locations = new ArrayList<>(descendants(project, "RealizedLocation"));
        for (Element lot : lotEls) {
            locations.addAll(descendants(child(lot, "ProcurementProject"), "RealizedLocation"));
        }
        for (Element loc : locations) {
            nuts = nuts == null ? nuts(text(path(loc, "Address", "CountrySubentityCode"))) : nuts;
            place = place == null ? city(text(path(loc, "Address", "CityName"))) : place;
        }
        Element buyerAddress = child(buyerParty, "PostalAddress");
        String buyerCity = city(text(child(buyerAddress, "CityName")));
        if (nuts == null) {
            nuts = nuts(text(child(buyerAddress, "CountrySubentityCode")));
        }

        Element valueEl = child(child(project, "RequestedTenderTotal"), "EstimatedOverallContractAmount");
        BigDecimal value = amount(valueEl);
        List<Instant> deadlines = new ArrayList<>();
        List<Lot> lots = new ArrayList<>();
        BigDecimal lotSum = BigDecimal.ZERO;
        String documents = null;
        for (Element lot : lotEls) {
            Instant d = Eforms.deadline(path(lot, "TenderingProcess", "TenderSubmissionDeadlinePeriod"), TALLINN);
            if (d != null && !deadlines.contains(d)) {
                deadlines.add(d);
            }
            Element lp = child(lot, "ProcurementProject");
            Element lv = child(child(lp, "RequestedTenderTotal"), "EstimatedOverallContractAmount");
            BigDecimal lotValue = amount(lv);
            lotSum = lotSum == null || lotValue == null ? null : lotSum.add(lotValue);
            lots.add(new Lot(text(child(lot, "ID")), text(child(lp, "Name")), lotValue,
                    lotValue == null ? null : Eforms.currency(lv), d));
            if (documents == null) {
                for (Element uri : descendants(path(lot, "TenderingTerms", "CallForTendersDocumentReference"), "URI")) {
                    String u = text(uri);
                    if (u != null && u.matches("(?i)https?://\\S+")) {
                        documents = u;
                        break;
                    }
                }
            }
        }
        if (value == null && lotSum != null && lotSum.signum() > 0 && !lotEls.isEmpty()) {
            value = lotSum;
            valueEl = child(child(child(lotEls.getFirst(), "ProcurementProject"), "RequestedTenderTotal"),
                    "EstimatedOverallContractAmount");
        }
        String currency = value == null ? null : Eforms.currency(valueEl);
        deadlines.sort(null);
        if (lots.size() == 1) {
            lots = List.of(); // a single lot is the procedure itself
        }

        Eforms.Results results = Eforms.results(notice, orgs);
        String description = text(child(project, "Description"));
        if (description != null && description.equals(title)) {
            description = null;
        }
        String buyerName = text(path(buyerParty, "PartyName", "Name"));
        String procurement = procurementId(documents);
        Instant first = deadlines.isEmpty() ? null : deadlines.getFirst();
        String language = CountryResolver.language2(text(child(notice, "NoticeLanguageCode")));
        return new NormalizedNotice(
                id + "-" + version,
                published.getEpochSecond() * 100 + Math.min(version, 99),
                procurement != null ? PROCUREMENT_URL + procurement + "/general-info"
                        : documents != null ? documents : fileUrl,
                list + ":" + text(typeCode),
                form,
                change,
                changeText,
                published,
                issued,
                KEY_PREFIX + folder.toLowerCase(Locale.ROOT),
                title.strip(),
                language != null ? language : "et",
                description,
                buyerName == null ? null : new Party(buyerName, Eforms.companyId(buyerParty), "EE", buyerCity,
                        website(text(child(buyerParty, "WebsiteURI")))),
                "EE",
                nuts,
                place != null ? place : buyerCity,
                contractType,
                procedureType(notice),
                cpvs.isEmpty() ? null : cpvs.getFirst(),
                cpvs,
                value,
                currency,
                deadlines,
                first == null ? null : TALLINN.getRules().getOffset(first).getId(),
                referenceNumber(text(child(project, "ID"))),
                documents,
                lots,
                results.winners(),
                results.tendersReceived(),
                awardDate(notice),
                null);
    }

    /**
     * The national procedure named in the description (BT-88) where it has its own label, else the eForms code.
     * "Võrgustikusektori lihtsustatud menetlus" is the simplified procedure of the utilities sectors.
     */
    static String procedureType(Element notice) {
        Element process = child(notice, "TenderingProcess");
        String name = text(child(process, "Description"));
        if (name != null) {
            String n = name.strip().toLowerCase(Locale.ROOT);
            if (n.startsWith("lihthange") || n.startsWith("võrgustikusektori lihtsustatud")) {
                return "ee-simple";
            }
            if (n.startsWith("väikehange")) {
                return "ee-small";
            }
            if (n.startsWith("toetuse saaja ost")) {
                return "ee-grant";
            }
            if (n.startsWith("sotsiaal- ja eriteenuste")) {
                return "ee-social";
            }
        }
        String code = text(child(process, "ProcedureCode"));
        return code != null && code.matches("open|restricted|neg-w-call|neg-wo-call|comp-dial|innovation") ? code : null;
    }

    /**
     * The award date (BT-1451) where there is a real one; the register mostly fills in a "2000-01-01" placeholder,
     * then the earliest contract conclusion date (BT-145) stands in.
     */
    static LocalDate awardDate(Element notice) {
        LocalDate d = Eforms.awardDate(notice);
        if (d != null) {
            return d;
        }
        for (Element c : descendants(child(notice, "UBLExtensions"), "SettledContract")) {
            LocalDate concluded = date(text(child(c, "IssueDate")));
            if (concluded != null && concluded.getYear() >= 2015 && (d == null || concluded.isBefore(d))) {
                d = concluded;
            }
        }
        return d;
    }

    /** "316254-0000" → "316254", the reference number (viitenumber) the register shows. */
    static String referenceNumber(String projectId) {
        if (projectId == null) {
            return null;
        }
        return projectId.strip().replaceFirst("-0+$", "");
    }

    static String procurementId(String url) {
        if (url == null) {
            return null;
        }
        Matcher m = PROCUREMENT_IN_URL.matcher(url);
        return m.find() ? m.group(1) : null;
    }

    static String nuts(String code) {
        if (code == null) {
            return null;
        }
        String c = code.strip().toUpperCase(Locale.ROOT);
        return NUTS.matcher(c).matches() ? c : null;
    }

    static String city(String raw) {
        if (raw == null) {
            return null;
        }
        String c = raw.strip().lines().findFirst().orElse("").strip();
        return c.isEmpty() || c.length() > 60 || c.matches(".*\\d.*") ? null : c;
    }

    private static String website(String raw) {
        return raw != null && raw.matches("(?i)https?://\\S+") ? raw.strip() : null;
    }
}
