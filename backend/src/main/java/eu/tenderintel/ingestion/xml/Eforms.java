package eu.tenderintel.ingestion.xml;

import static eu.tenderintel.ingestion.xml.Xml.amount;
import static eu.tenderintel.ingestion.xml.Xml.child;
import static eu.tenderintel.ingestion.xml.Xml.children;
import static eu.tenderintel.ingestion.xml.Xml.date;
import static eu.tenderintel.ingestion.xml.Xml.descendants;
import static eu.tenderintel.ingestion.xml.Xml.integer;
import static eu.tenderintel.ingestion.xml.Xml.path;
import static eu.tenderintel.ingestion.xml.Xml.text;

import eu.tenderintel.ingestion.CountryResolver;
import eu.tenderintel.ingestion.NormalizedNotice.Winner;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.w3c.dom.Element;

/** Reading parts of eForms UBL notices (the EU standard form, SDK 1.x) shared by the national sources that use it. */
public final class Eforms {

    /** Award placeholders seen in the data ("2000-01-01") are not dates. */
    private static final LocalDate EARLIEST = LocalDate.of(2015, 1, 1);
    private static final Set<String> WINNER_STATUS = Set.of("selec-w");
    private static final Pattern TIME =
            Pattern.compile("(\\d{2}:\\d{2})(:\\d{2})?(?:\\.\\d+)?(Z|[+-]\\d{2}:\\d{2})?");

    private Eforms() {
    }

    /** Winners of a result notice and the largest number of tenders received for a lot. */
    public record Results(List<Winner> winners, Integer tendersReceived) {
    }

    /** The notice subtype (BT-02 subtype: "16", "29", "E3", …). */
    public static String subtype(Element notice) {
        for (Element e : descendants(child(notice, "UBLExtensions"), "SubTypeCode")) {
            if ("notice-subtype".equals(e.getAttribute("listName"))) {
                return text(e);
            }
        }
        return null;
    }

    /** "01" → 1; missing or not a positive number → 1. */
    public static int version(String v) {
        Integer n = integer(v == null ? null : v.strip());
        return n == null || n < 1 ? 1 : n;
    }

    /** Organisations of the notice extension by id ("ORG-0001"). */
    public static Map<String, Element> organisations(Element notice) {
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

    /** The party written in place (reduced profiles) or the organisation it references. */
    public static Element party(Element party, Map<String, Element> orgs) {
        String ref = text(path(party, "PartyIdentification", "ID"));
        if (ref != null && orgs.containsKey(ref) && text(path(party, "PartyName", "Name")) == null) {
            return orgs.get(ref);
        }
        return party;
    }

    /** Main and additional CPV codes of a procurement project, normalised with {@code cpv}. */
    public static void addCpvs(Element project, List<String> out) {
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

    /** A registration number, without ICD prefix; free text and phone numbers are not identifiers. */
    public static String companyId(Element party) {
        String v = text(path(party, "PartyLegalEntity", "CompanyID"));
        if (v == null) {
            return null;
        }
        v = v.replaceFirst("^\\d{4}:\\s*", ""); // ICD prefix ("0204: 991-…", Leitweg-ID)
        return v.matches("[0-9A-Za-z][0-9A-Za-z./-]{3,40}") && v.matches(".*\\d.*") && !v.startsWith("+") ? v : null;
    }

    /** eForms economic-operator-size: micro, small, medium, large. */
    public static String size(String code) {
        return code != null && code.matches("micro|small|medium|large") ? code : null;
    }

    public static String currency(Element amount) {
        String c = amount.getAttribute("currencyID");
        return c == null || c.isBlank() ? "EUR" : c;
    }

    /**
     * Winners of the notice result (BT-142 "selec-w" lots), once per tender. The amount of a joint tender belongs to
     * the group, so members of a group get none.
     */
    public static Results results(Element notice, Map<String, Element> orgs) {
        Element result = descendants(child(notice, "UBLExtensions"), "NoticeResult").stream().findFirst().orElse(null);
        Integer received = null;
        List<Winner> winners = new ArrayList<>();
        if (result == null) {
            return new Results(winners, null);
        }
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
                            CountryResolver.alpha2(text(path(org, "PostalAddress", "Country", "IdentificationCode"))),
                            size(text(child(org, "CompanySizeCode"))),
                            members.size() == 1 ? amount : null,
                            members.size() == 1 && amount != null ? currency(payable) : null));
                }
            }
        }
        return new Results(winners, received);
    }

    /** The latest award date (BT-1451 / TenderResult) of the notice, placeholders dropped. */
    public static LocalDate awardDate(Element notice) {
        LocalDate awardDate = null;
        for (Element tr : children(notice, "TenderResult")) {
            LocalDate ad = date(text(child(tr, "AwardDate")));
            if (ad != null && !ad.isBefore(EARLIEST) && (awardDate == null || ad.isAfter(awardDate))) {
                awardDate = ad;
            }
        }
        return awardDate;
    }

    /** Date "2027-01-26+01:00" and time "11:00:00+01:00"; no time means the end of that day in the zone. */
    public static Instant deadline(Element period, ZoneId zone) {
        LocalDate d = date(text(child(period, "EndDate")));
        return d == null ? null : at(d, text(child(period, "EndTime")), LocalTime.of(23, 59, 59), zone);
    }

    /** The instant of a date and an eForms time; a time without offset, or a missing one, is in the zone. */
    public static Instant at(LocalDate d, String time, LocalTime fallback, ZoneId zone) {
        Matcher m = time == null ? null : TIME.matcher(time.strip());
        if (m == null || !m.matches()) {
            return d.atTime(fallback).atZone(zone).toInstant();
        }
        try {
            LocalTime t = LocalTime.parse(m.group(1) + (m.group(2) == null ? ":00" : m.group(2)));
            if (m.group(3) != null) {
                return OffsetDateTime.of(d, t, ZoneOffset.of(m.group(3))).toInstant();
            }
            return d.atTime(t).atZone(zone).toInstant();
        } catch (DateTimeException e) {
            return d.atTime(fallback).atZone(zone).toInstant();
        }
    }
}
