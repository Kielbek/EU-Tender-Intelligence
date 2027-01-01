package eu.tenderintel.ingestion.bkms;

import static eu.tenderintel.ingestion.xml.Xml.amount;
import static eu.tenderintel.ingestion.xml.Xml.child;
import static eu.tenderintel.ingestion.xml.Xml.children;
import static eu.tenderintel.ingestion.xml.Xml.date;
import static eu.tenderintel.ingestion.xml.Xml.descendants;
import static eu.tenderintel.ingestion.xml.Xml.integer;
import static eu.tenderintel.ingestion.xml.Xml.path;
import static eu.tenderintel.ingestion.xml.Xml.text;

import eu.tenderintel.ingestion.ChangeKind;
import eu.tenderintel.ingestion.NormalizedNotice;
import eu.tenderintel.ingestion.NormalizedNotice.FormType;
import eu.tenderintel.ingestion.NormalizedNotice.Lot;
import eu.tenderintel.ingestion.NormalizedNotice.Party;
import eu.tenderintel.ingestion.NormalizedNotice.Winner;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.w3c.dom.Element;

/**
 * Turns one eForms notice of the German Bekanntmachungsservice (oeffentlichevergabe.de) into a
 * {@link NormalizedNotice}.
 *
 * <p>Only national notices are taken (below the EU thresholds: UVgO, VOB/A, VOL/A, budget law): those under an EU
 * directive are forwarded to TED by the service and come from there. The service passes on what the contracting
 * platforms send, in two shapes: the eForms-DE profile (organisations in an extension, referenced by id) and an older
 * reduced profile ({@code eforms-sdk-0.1}, the party written in place, often no procedure id, CPV shortened to the
 * division, NUTS to the state). Both are read; what a notice lacks stays {@code null}.
 */
public final class BkmsNoticeParser {

    public static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    static final String KEY_PREFIX = "DE-BKMS:";
    static final String NOTICE_URL = "https://oeffentlichevergabe.de/ui/notices/";

    /** Award placeholders seen in the data ("2000-01-01") are not dates. */
    private static final LocalDate EARLIEST = LocalDate.of(2015, 1, 1);
    private static final Set<String> WINNER_STATUS = Set.of("selec-w");
    /** Bavarian ex-post notices of awarded contracts come as contract notices with this title prefix. */
    private static final Pattern AWARDED_PREFIX = Pattern.compile(
            "^\\s*(Vergebene[rn]?t?\\s+Auftrag\\s*:|Information nach §\\s*20 Abs\\.?\\s*3 VOB/A über die Erteilung "
                    + "eines Auftrag(e)?s\\s*[,:]?)\\s*", Pattern.CASE_INSENSITIVE);
    private static final Pattern UUID_IN_URL =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", Pattern.CASE_INSENSITIVE);
    private static final Pattern LOT_PARAM = Pattern.compile("(?i)([?&])(lot|los)=[^&]*&?");
    private static final Pattern STREET =
            Pattern.compile("(?i)(stra(ß|ss)e|str\\.|weg|platz|allee|gasse|damm|ufer)$");
    private static final Pattern NUTS = Pattern.compile("DE[0-9A-G][0-9A-Z]{0,2}");

    private BkmsNoticeParser() {
    }

    /**
     * Whether the notice falls under national law only. {@code de-…} domains are national; {@code other} is what
     * eForms-DE uses for the national subtypes E1–E5 (a standard subtype there would be a TED notice).
     */
    public static boolean national(Element notice) {
        String domain = text(child(notice, "RegulatoryDomain"));
        if (domain == null) {
            return false;
        }
        if (domain.startsWith("de-")) {
            return true;
        }
        if (!"other".equals(domain)) {
            return false;
        }
        String subtype = subtype(notice);
        return subtype == null || subtype.startsWith("E");
    }

    static String subtype(Element notice) {
        for (Element e : descendants(child(notice, "UBLExtensions"), "SubTypeCode")) {
            if ("notice-subtype".equals(e.getAttribute("listName"))) {
                return text(e);
            }
        }
        return null;
    }

    /**
     * @param exportDay the publication day of the export the notice came in (older-profile competition notices
     *     carry no issue date)
     */
    public static NormalizedNotice parse(Element notice, LocalDate exportDay) {
        String id = text(child(notice, "ID"));
        if (id == null) {
            throw new IllegalArgumentException("notice without ID");
        }
        int version = version(text(child(notice, "VersionID")));
        LocalDate issued = date(text(child(notice, "IssueDate")));
        if (issued == null) {
            issued = date(text(child(notice, "RequestedPublicationDate")));
        }
        if (issued == null) {
            issued = exportDay;
        }
        Instant published = at(issued, text(child(notice, "IssueTime")), LocalTime.NOON);

        String folder = text(child(notice, "ContractFolderID"));
        Map<String, Element> orgs = organisations(notice);
        Element buyerParty = party(path(notice, "ContractingParty", "Party"), orgs);
        Element project = child(notice, "ProcurementProject");
        List<Element> lotEls = children(notice, "ProcurementProjectLot");

        Element typeCode = child(notice, "NoticeTypeCode");
        String list = typeCode == null ? null : typeCode.getAttribute("listName");
        String title = text(child(project, "Name"));
        for (int i = 0; title == null && i < lotEls.size(); i++) {
            title = text(path(lotEls.get(i), "ProcurementProject", "Name"));
        }
        if (title == null) {
            // some platforms send only the description ("Einfriedung, Fahrradstellplatz, Wegebau")
            String d = text(child(project, "Description"));
            title = d == null ? null : d.lines().findFirst().orElse(d).strip();
            title = title != null && title.length() > 300 ? title.substring(0, 297) + "..." : title;
        }
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("notice without title or description");
        }
        boolean exPost = title != null && AWARDED_PREFIX.matcher(title).find();
        if (exPost) {
            title = AWARDED_PREFIX.matcher(title).replaceFirst("");
        }
        boolean changes = !descendants(child(notice, "UBLExtensions"), "Changes").isEmpty();
        String procedure = text(path(notice, "TenderingProcess", "ProcedureCode"));
        boolean intended = procedure != null && procedure.toLowerCase(Locale.ROOT).startsWith("beabsichtigte");

        FormType form;
        ChangeKind change;
        switch (list == null ? "" : list) {
            case "competition", "change" -> {
                if (exPost) {
                    form = FormType.RESULT;
                    change = ChangeKind.AWARD;
                } else if (intended) {
                    form = FormType.PLANNING;
                    change = ChangeKind.PRIOR_INFORMATION;
                } else {
                    form = FormType.COMPETITION;
                    change = "change".equals(list) || changes ? ChangeKind.CHANGE : ChangeKind.COMPETITION;
                }
            }
            case "result" -> {
                form = FormType.RESULT;
                change = ChangeKind.AWARD;
            }
            case "planning", "consultation" -> {
                form = FormType.PLANNING;
                change = ChangeKind.PRIOR_INFORMATION;
            }
            case "cont-modif" -> {
                form = FormType.CONTRACT_MODIFICATION;
                change = ChangeKind.MODIFICATION;
            }
            default -> {
                form = FormType.OTHER;
                change = ChangeKind.OTHER;
            }
        }

        List<String> cpvs = new ArrayList<>();
        addCpvs(project, cpvs);
        for (Element lot : lotEls) {
            addCpvs(child(lot, "ProcurementProject"), cpvs);
        }
        cpvs = new ArrayList<>(new LinkedHashSet<>(cpvs));
        String contractType = contractType(text(child(project, "ProcurementTypeCode")));
        if (contractType == null && !cpvs.isEmpty()) {
            contractType = typeOfCpv(cpvs.getFirst());
        }
        if (cpvs.size() > 2 && cpvs.stream().allMatch(c -> c.endsWith("000000"))) {
            // Older-profile platforms send a fixed set of divisions per category ("works" = 45, 43, 44, 71; "services"
            // = every division 50–98): it says what kind of contract it is, not what it is about.
            cpvs = List.of();
        }

        String nuts = null;
        String place = null;
        for (Element loc : descendants(project, "RealizedLocation")) {
            nuts = nuts == null ? nuts(text(path(loc, "Address", "CountrySubentityCode"))) : nuts;
            place = place == null ? city(text(path(loc, "Address", "CityName"))) : place;
        }
        for (Element lot : lotEls) {
            for (Element loc : descendants(child(lot, "ProcurementProject"), "RealizedLocation")) {
                nuts = nuts == null ? nuts(text(path(loc, "Address", "CountrySubentityCode"))) : nuts;
                place = place == null ? city(text(path(loc, "Address", "CityName"))) : place;
            }
        }
        Element buyerAddress = child(buyerParty, "PostalAddress");
        String buyerCity = city(text(child(buyerAddress, "CityName")));
        if (nuts == null) {
            nuts = nuts(text(child(buyerAddress, "CountrySubentityCode")));
        }

        Element valueEl = child(child(project, "RequestedTenderTotal"), "EstimatedOverallContractAmount");
        if (amount(valueEl) == null) {
            valueEl = child(child(project, "BudgetAmount"), "EstimatedOverallContractAmount");
        }
        BigDecimal value = amount(valueEl);
        String currency = value == null ? null : currency(valueEl);

        List<Instant> deadlines = new ArrayList<>();
        List<Lot> lots = new ArrayList<>();
        String documents = null;
        for (Element lot : lotEls) {
            Instant d = deadline(path(lot, "TenderingProcess", "TenderSubmissionDeadlinePeriod"));
            if (d != null && !deadlines.contains(d)) {
                deadlines.add(d);
            }
            Element lp = child(lot, "ProcurementProject");
            Element lv = child(child(lp, "RequestedTenderTotal"), "EstimatedOverallContractAmount");
            BigDecimal lotValue = amount(lv);
            lots.add(new Lot(text(child(lot, "ID")), text(child(lp, "Name")), lotValue,
                    lotValue == null ? null : currency(lv), d));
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
        deadlines.sort(null);
        if (lots.size() == 1) {
            lots = List.of(); // a single lot is the procedure itself
        }

        Integer received = null;
        List<Winner> winners = new ArrayList<>();
        Element result = descendants(child(notice, "UBLExtensions"), "NoticeResult").stream().findFirst().orElse(null);
        if (result != null) {
            Map<String, Element> tenders = new HashMap<>();
            for (Element t : children(result, "LotTender")) {
                tenders.put(text(child(t, "ID")), t);
            }
            Map<String, List<String>> partyOrgs = new HashMap<>();
            for (Element tp : children(result, "TenderingParty")) {
                List<String> ids = new ArrayList<>();
                for (Element tenderer : children(tp, "Tenderer")) {
                    ids.add(text(child(tenderer, "ID")));
                }
                partyOrgs.put(text(child(tp, "ID")), ids);
            }
            Set<String> seen = new LinkedHashSet<>();
            for (Element lr : children(result, "LotResult")) {
                for (Element s : children(lr, "ReceivedSubmissionsStatistics")) {
                    if ("tenders".equals(text(child(s, "StatisticsCode")))) {
                        Integer n = integer(text(child(s, "StatisticsNumeric")));
                        if (n != null) {
                            received = received == null ? n : Math.max(received, n);
                        }
                    }
                }
                String status = text(child(lr, "TenderResultCode"));
                if (status != null && !WINNER_STATUS.contains(status)) {
                    continue;
                }
                for (Element ref : children(lr, "LotTender")) {
                    String tenderId = text(child(ref, "ID"));
                    Element tender = tenders.get(tenderId);
                    if (tender == null || !seen.add(tenderId)) {
                        continue;
                    }
                    Element payable = path(tender, "LegalMonetaryTotal", "PayableAmount");
                    BigDecimal amount = amount(payable);
                    List<String> members = partyOrgs.getOrDefault(text(path(tender, "TenderingParty", "ID")), List.of());
                    for (String orgId : members) {
                        Element org = orgs.get(orgId);
                        String name = text(path(org, "PartyName", "Name"));
                        if (name == null) {
                            continue;
                        }
                        winners.add(new Winner(name, companyId(org),
                                iso2(text(path(org, "PostalAddress", "Country", "IdentificationCode"))),
                                size(text(child(org, "CompanySizeCode"))),
                                // the amount of a joint tender belongs to the group, not to each member
                                members.size() == 1 ? amount : null,
                                members.size() == 1 && amount != null ? currency(payable) : null));
                    }
                }
            }
        }
        LocalDate awardDate = null;
        for (Element tr : children(notice, "TenderResult")) {
            LocalDate ad = date(text(child(tr, "AwardDate")));
            if (ad != null && !ad.isBefore(EARLIEST) && (awardDate == null || ad.isAfter(awardDate))) {
                awardDate = ad;
            }
        }

        String description = text(child(project, "Description"));
        if (description != null && description.equals(title)) {
            description = null;
        }
        String buyerName = text(path(buyerParty, "PartyName", "Name"));
        String key = folder != null ? folder : platformKey(documents);
        if (key == null) {
            key = id;
        }
        Instant first = deadlines.isEmpty() ? null : deadlines.getFirst();
        return new NormalizedNotice(
                id + "-" + version,
                published.getEpochSecond() * 100 + Math.min(version, 99),
                NOTICE_URL + id,
                list == null ? null : list + ":" + text(typeCode),
                form,
                change,
                null,
                published,
                issued,
                KEY_PREFIX + key,
                title,
                "de",
                description,
                buyerName == null ? null : new Party(buyerName, companyId(buyerParty), "DE", buyerCity,
                        website(text(child(buyerParty, "WebsiteURI")))),
                "DE",
                nuts,
                place != null ? place : buyerCity,
                contractType,
                procedureType(procedure),
                cpvs.isEmpty() ? null : cpvs.getFirst(),
                cpvs,
                value,
                currency,
                deadlines,
                first == null ? null : BERLIN.getRules().getOffset(first).getId(),
                internalId(project, lotEls),
                documents,
                lots,
                winners,
                received,
                awardDate,
                null);
    }

    /**
     * Older-profile notices have no procedure id, and platforms re-publish a tender under a new notice number or send
     * one award notice per lot. The link to the tender on the platform identifies it: its project UUID where it has
     * one, else the link without the lot parameter. A bare host or a listing page identifies nothing.
     */
    static String platformKey(String url) {
        if (url == null) {
            return null;
        }
        Matcher uuid = UUID_IN_URL.matcher(url);
        if (uuid.find()) {
            return "url:" + uuid.group().toLowerCase(Locale.ROOT);
        }
        String u = LOT_PARAM.matcher(url.strip()).replaceAll("$1").replaceFirst("[?&]$", "");
        java.net.URI uri;
        try {
            uri = java.net.URI.create(u);
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (uri.getHost() == null || ((uri.getPath() == null || uri.getPath().length() <= 1) && uri.getQuery() == null)) {
            return null;
        }
        String rest = u.substring(u.indexOf(uri.getHost()) + uri.getHost().length());
        // A listing page ("/veroeffentlichungen-und-ausschreibungen") is shared by many tenders: only a link that
        // carries a number or hex id points at one.
        if (!rest.matches("(?s).*(\\d{4,}|[0-9a-fA-F]{16,}).*")) {
            return null;
        }
        return "url:" + uri.getHost().toLowerCase(Locale.ROOT) + rest;
    }

    /** Organisations of the eForms-DE profile by id ("ORG-0001"). */
    private static Map<String, Element> organisations(Element notice) {
        Map<String, Element> out = new HashMap<>();
        for (Element org : descendants(child(notice, "UBLExtensions"), "Organization")) {
            Element company = child(org, "Company");
            String oid = text(path(company, "PartyIdentification", "ID"));
            if (oid != null) {
                out.put(oid, company);
            }
        }
        return out;
    }

    /** The party written in place (older profile) or the organisation it references (eForms-DE). */
    private static Element party(Element party, Map<String, Element> orgs) {
        String ref = text(path(party, "PartyIdentification", "ID"));
        if (ref != null && orgs.containsKey(ref) && text(path(party, "PartyName", "Name")) == null) {
            return orgs.get(ref);
        }
        return party;
    }

    private static void addCpvs(Element project, List<String> out) {
        if (project == null) {
            return;
        }
        List<Element> codes = new ArrayList<>();
        Element main = child(project, "MainCommodityClassification");
        if (main != null) {
            codes.add(child(main, "ItemClassificationCode"));
        }
        for (Element add : children(project, "AdditionalCommodityClassification")) {
            codes.add(child(add, "ItemClassificationCode"));
        }
        for (Element c : codes) {
            String code = cpv(text(c));
            if (code != null) {
                out.add(code);
            }
        }
    }

    /**
     * "45000000", "45000000-7" (check digit) or a division shortened to "45" → "45000000". Anything else, like a
     * 3–7 digit prefix that may not be a real code, is dropped.
     */
    public static String cpv(String code) {
        if (code == null) {
            return null;
        }
        String c = code.strip();
        if (c.matches("\\d{8}(-\\d)?")) {
            return c.substring(0, 8);
        }
        if (c.matches("\\d{2}")) {
            return c + "000000";
        }
        return null;
    }

    static String nuts(String code) {
        if (code == null) {
            return null;
        }
        String c = code.strip().toUpperCase(Locale.ROOT);
        return NUTS.matcher(c).matches() ? c : null;
    }

    /** "97772 Wildflecken" and "38124 Braunschweig, Inhoffenstraße 7" (older profile) → the town. */
    static String city(String raw) {
        if (raw == null) {
            return null;
        }
        String c = raw.strip().lines().findFirst().orElse("").strip().replaceFirst("^\\d{5}\\s+", "");
        int comma = c.indexOf(',');
        if (comma > 0) {
            c = c.substring(0, comma).strip();
        }
        // Free text like "K 27 (Blekendorf - Högsdorf) und K 40" describes a site, not a town.
        // so does a street ("Michaelisstraße") written where the town belongs.
        return c.isEmpty() || c.length() > 40 || c.matches(".*[\\d()/;].*") || STREET.matcher(c).find() ? null : c;
    }

    private static String companyId(Element party) {
        String v = text(path(party, "PartyLegalEntity", "CompanyID"));
        if (v == null) {
            return null;
        }
        v = v.replaceFirst("^\\d{4}:\\s*", ""); // ICD prefix ("0204: 991-…", Leitweg-ID)
        // "keine Angabe", phone numbers and other free text are not identifiers
        return v.matches("[0-9A-Za-z][0-9A-Za-z./-]{3,40}") && v.matches(".*\\d.*") && !v.startsWith("+") ? v : null;
    }

    private static String website(String raw) {
        return raw != null && raw.matches("(?i)https?://\\S+") ? raw : null;
    }

    private static String iso2(String alpha3) {
        if (alpha3 == null) {
            return null;
        }
        return switch (alpha3) {
            case "DEU" -> "DE";
            case "AUT" -> "AT";
            case "CHE" -> "CH";
            case "NLD" -> "NL";
            case "POL" -> "PL";
            case "FRA" -> "FR";
            case "CZE" -> "CZ";
            case "DNK" -> "DK";
            case "BEL" -> "BE";
            case "LUX" -> "LU";
            case "ITA" -> "IT";
            default -> null;
        };
    }

    /** eForms economic-operator-size: micro, small, medium, large. */
    private static String size(String code) {
        return code != null && code.matches("micro|small|medium|large") ? code : null;
    }

    private static String currency(Element amount) {
        String c = amount.getAttribute("currencyID");
        return c == null || c.isBlank() ? "EUR" : c;
    }

    private static String internalId(Element project, List<Element> lots) {
        String v = text(child(project, "ID"));
        for (int i = 0; v == null && i < lots.size(); i++) {
            v = text(path(lots.get(i), "ProcurementProject", "ID"));
        }
        return v;
    }

    /** Division 45 is construction work, 50 and above services, below that goods. */
    public static String typeOfCpv(String cpv) {
        int division = Integer.parseInt(cpv.substring(0, 2));
        return division == 45 ? "WORKS" : division >= 50 ? "SERVICES" : "SUPPLIES";
    }

    public static String contractType(String code) {
        if (code == null) {
            return null;
        }
        return switch (code) {
            case "works" -> "WORKS";
            case "supplies" -> "SUPPLIES";
            case "services" -> "SERVICES";
            default -> null;
        };
    }

    /**
     * eForms-DE procedure codes (national list) → codes used across sources. Öffentliche Ausschreibung = open;
     * Beschränkte Ausschreibung with a call for competition = restricted, without one it has its own label;
     * Verhandlungsvergabe / Freihändige Vergabe = negotiated with or without a call.
     */
    static String procedureType(String code) {
        if (code == null) {
            return null;
        }
        return switch (code) {
            case "open", "de-open", "us-open" -> "open";
            case "restricted", "de-restricted-w-call", "us-res-tw" -> "restricted";
            case "de-restricted-wo-call", "us-res-no-tw" -> "de-restricted-wo-call";
            case "neg-w-call", "de-comp-w-call", "de-comp-neg-w-call", "us-neg-w-call", "us-free-tw" -> "neg-w-call";
            case "neg-wo-call", "de-comp-wo-call", "de-comp-neg-wo-call", "us-neg-wo-call", "us-free-no-tw" ->
                "neg-wo-call";
            case "comp-dial" -> "comp-dial";
            case "innovation" -> "innovation";
            default -> null;
        };
    }

    /** Date "2027-01-26+01:00" and time "11:00:00+01:00"; no time means the end of that (German) day. */
    static Instant deadline(Element period) {
        LocalDate d = date(text(child(period, "EndDate")));
        return d == null ? null : at(d, text(child(period, "EndTime")), LocalTime.of(23, 59, 59));
    }

    private static final Pattern TIME =
            Pattern.compile("(\\d{2}:\\d{2})(:\\d{2})?(?:\\.\\d+)?(Z|[+-]\\d{2}:\\d{2})?");

    /** The instant of a date and an eForms time; a time without offset, or a missing one, is German time. */
    static Instant at(LocalDate d, String time, LocalTime fallback) {
        Matcher m = time == null ? null : TIME.matcher(time.strip());
        if (m == null || !m.matches()) {
            return d.atTime(fallback).atZone(BERLIN).toInstant();
        }
        try {
            LocalTime t = LocalTime.parse(m.group(1) + (m.group(2) == null ? ":00" : m.group(2)));
            if (m.group(3) != null) {
                return OffsetDateTime.of(d, t, ZoneOffset.of(m.group(3))).toInstant();
            }
            return d.atTime(t).atZone(BERLIN).toInstant();
        } catch (DateTimeException e) {
            return d.atTime(fallback).atZone(BERLIN).toInstant();
        }
    }

    static int version(String v) {
        Integer n = integer(v == null ? null : v.strip());
        return n == null || n < 1 ? 1 : n;
    }
}
