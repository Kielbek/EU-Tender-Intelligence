package eu.tenderintel.ingestion.khmdhs;

import eu.tenderintel.ingestion.ChangeKind;
import eu.tenderintel.ingestion.NormalizedNotice;
import eu.tenderintel.ingestion.NormalizedNotice.FormType;
import eu.tenderintel.ingestion.NormalizedNotice.Party;
import eu.tenderintel.ingestion.NormalizedNotice.Winner;
import eu.tenderintel.ingestion.bkms.BkmsNoticeParser;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * Maps records of the ΚΗΜΔΗΣ open data API (Greece, Central Electronic Registry of Public Contracts,
 * cerpp.eprocurement.gov.gr/khmdhs-opendata) to {@link NormalizedNotice}s: calls for tenders ("notice":
 * Πρόσκληση / Προκήρυξη / Διακήρυξη), their cancellations and award decisions ("auction": Ανάθεση).
 *
 * <p>Only the legal contexts below the EU thresholds (Law 4412/2016, Books I and II, {@link #NATIONAL}) are imported;
 * notices above the thresholds come from TED. The registry publishes direct-award invitations too; they keep their
 * own procedure type ({@code gr-direct}) so they can be filtered. Amounts are taken without VAT.
 *
 * <p>Procedures are identified by the reference number (ΑΔΑΜ) of the first notice; an amending notice has a new
 * number pointing at the amended one, and an award points at its notice. The caller resolves those pointers to the
 * procedure key ({@code procedureKey} argument).
 */
public final class KhmdhsParser {

    public static final ZoneId ATHENS = ZoneId.of("Europe/Athens");
    public static final String KEY_PREFIX = "GR-KHMDHS:";
    static final String API = "https://cerpp.eprocurement.gov.gr/khmdhs-opendata";
    /** legalContext keys: 5 = Book I below the thresholds, 7 = Book II (utilities) below the thresholds. */
    static final Set<String> NATIONAL = Set.of("5", "7");
    private static final Map<String, String> PROCEDURES = Map.of(
            "1", "open", "2", "restricted", "12", "neg-wo-call", "6", "gr-direct");
    private static final Map<String, String> CONTRACT_TYPES = Map.of(
            "9", "SERVICES", "12", "SERVICES", "14", "SERVICES", "13", "SUPPLIES", "10", "WORKS");

    private KhmdhsParser() {
    }

    public static boolean national(JsonNode r) {
        return NATIONAL.contains(key(r, "legalContext"));
    }

    public static String reference(JsonNode r) {
        return text(r, "referenceNumber");
    }

    /** The notice this one amends, if any. */
    public static String amends(JsonNode r) {
        return text(r, "amendedNoticeADAM");
    }

    /** The notice an award belongs to, if any. */
    public static String noticeOf(JsonNode award) {
        return text(award, "noticeRefNo");
    }

    /** A call for tenders, or its amendment. */
    public static NormalizedNotice notice(JsonNode r, String procedureKey) {
        String ref = required(r);
        boolean amending = amends(r) != null;
        Instant submitted = instant(text(r, "submissionDate"));
        FormType form = FormType.COMPETITION;
        ChangeKind kind = amending ? ChangeKind.CHANGE : ChangeKind.COMPETITION;
        List<Instant> deadlines = new ArrayList<>();
        Instant deadline = instant(text(r, "finalSubmissionDate"));
        if (deadline != null) {
            deadlines.add(deadline);
        }
        return build(r, ref + "-" + version(r), orderKey(submitted, version(r)), form, kind,
                amending ? "Τροποποίηση της " + amends(r) : null, submitted, procedureKey, deadlines, List.of(),
                null, noticeUrl(r, ref), "notice");
    }

    /** The cancellation of a call (Ματαίωση), applied after the call itself. */
    public static NormalizedNotice cancellation(JsonNode r, String procedureKey) {
        String ref = required(r);
        Instant cancelled = instant(text(r, "cancellationDate"));
        Instant at = cancelled != null ? cancelled : instant(text(r, "submissionDate"));
        String reason = join(text(r, "cancellationType"), text(r, "cancellationReason"));
        return build(r, ref + "-cancel", orderKey(at, 99), FormType.COMPETITION, ChangeKind.CANCELLATION, reason, at,
                procedureKey, List.of(), List.of(), null, noticeUrl(r, ref), "notice");
    }

    /** An award decision of a known call. The awarded value is linked to the winner only when there is one. */
    public static NormalizedNotice award(JsonNode r, String procedureKey) {
        String ref = required(r);
        Instant submitted = instant(text(r, "submissionDate"));
        List<JsonNode> members = elements(obj(r, "contractingDataDetails") == null ? null
                : obj(r, "contractingDataDetails").get("contractingMembersDataList"));
        BigDecimal value = amount(r.get("totalCostWithoutVAT"));
        List<Winner> winners = new ArrayList<>();
        for (JsonNode m : members) {
            String name = text(m, "name");
            if (name == null) {
                continue;
            }
            BigDecimal v = members.size() == 1 ? value : null;
            String country = key(m, "installationCountry");
            winners.add(new Winner(name, vat(text(m, "vatNumber")), country != null && country.matches("[A-Z]{2}")
                    ? ("EL".equals(country) ? "GR" : country) : null, null, v, v == null ? null : "EUR"));
        }
        LocalDate signed = date(text(r, "signedDate"));
        String doc = url(text(r, "documentLink"));
        return build(r, ref + "-" + version(r), orderKey(submitted, version(r)), FormType.RESULT, ChangeKind.AWARD, null,
                submitted, procedureKey, List.of(), winners, signed,
                doc != null ? doc : API + "/auction/attachment/" + ref, "Ανάθεση");
    }

    private static NormalizedNotice build(JsonNode r, String externalId, long orderKey, FormType form, ChangeKind kind,
            String changeReason, Instant published, String procedureKey, List<Instant> deadlines, List<Winner> winners,
            LocalDate awardDate, String externalUrl, String type) {
        if (published == null) {
            throw new IllegalArgumentException("record without submission date");
        }
        String title = text(r, "title");
        if (title == null) {
            throw new IllegalArgumentException("record without title");
        }
        List<JsonNode> items = elements(r.has("objectDetails") ? r.get("objectDetails") : r.get("objectDetailsList"));
        LinkedHashSet<String> cpvs = new LinkedHashSet<>();
        LinkedHashSet<String> descriptions = new LinkedHashSet<>();
        for (JsonNode item : items) {
            for (JsonNode c : elements(item.get("cpvs"))) {
                String code = BkmsNoticeParser.cpv(text(c, "key"));
                if (code != null) {
                    cpvs.add(code);
                }
            }
            String d = text(item, "shortDescription");
            if (d != null && !d.equalsIgnoreCase(title)) {
                descriptions.add(d);
            }
        }
        List<String> cpvList = List.copyOf(cpvs);
        String contractType = CONTRACT_TYPES.get(key(r, "contractType"));
        if (contractType == null && !cpvList.isEmpty()) {
            contractType = BkmsNoticeParser.typeOfCpv(cpvList.getFirst());
        }
        String procedure = PROCEDURES.get(key(r, r.has("typeOfProcedure") ? "typeOfProcedure" : "procedureType"));
        BigDecimal value = amount(r.get("totalCostWithoutVAT"));
        if (value == null) {
            value = amount(r.get("budget"));
        }
        String nuts = key(r, "nutsCode");
        if (nuts == null || !nuts.matches("EL[0-9A-Z]{1,3}")) {
            nuts = null;
        }
        String city = text(r, "nutsCity");
        Party buyer = new Party(value(r, "organization"), vat(first(text(r, "organizationVatNumber"),
                text(r, "greekOrganizationVatNumber"))), "GR", city, null);
        String documents = first(url(text(r, "documentLink")), url(text(r, "biddingWebsite")));
        if (title.matches("\\d{2}[A-Z]{3,4}\\d{6,}") && !descriptions.isEmpty()) {
            // a bare reference number in place of a title: the first item says what is bought
            title = descriptions.removeFirst();
        }
        String description = descriptions.isEmpty() ? null : String.join("\n", descriptions);
        LocalDate day = published.atZone(ATHENS).toLocalDate();
        return new NormalizedNotice(externalId, orderKey, externalUrl, value(r, "noticeType") != null
                ? value(r, "noticeType") : type, form, kind, changeReason, published, day, procedureKey, title, "el",
                description, buyer, "GR", nuts, city, contractType, procedure, cpvList.isEmpty() ? null
                : cpvList.getFirst(), cpvList, value, value == null ? null : "EUR", deadlines, deadlines.isEmpty()
                ? null : ATHENS.getRules().getOffset(deadlines.getFirst()).getId(), reference(r), documents, List.of(),
                winners, null, awardDate, r.toString());
    }

    static String noticeUrl(JsonNode r, String ref) {
        String doc = url(text(r, "documentLink"));
        return doc != null ? doc : API + "/notice/attachment/" + ref;
    }

    /** Later versions of a record sort after earlier ones published in the same second. */
    static long orderKey(Instant at, int version) {
        return at.getEpochSecond() * 100 + Math.min(Math.max(version, 0), 99);
    }

    private static int version(JsonNode r) {
        JsonNode v = r.get("version");
        return v != null && v.isNumber() ? v.asInt() : 1;
    }

    private static String required(JsonNode r) {
        String ref = reference(r);
        if (ref == null) {
            throw new IllegalArgumentException("record without reference number");
        }
        return ref;
    }

    /** Timestamps are Greek local time without an offset ("2026-12-23T09:00:00", "2026-12-16"). */
    static Instant instant(String s) {
        if (s == null) {
            return null;
        }
        try {
            LocalDateTime t = s.length() == 10 ? LocalDate.parse(s).atStartOfDay() : LocalDateTime.parse(s);
            return t.atZone(ATHENS).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    static LocalDate date(String s) {
        if (s == null || s.length() < 10) {
            return null;
        }
        try {
            LocalDate d = LocalDate.parse(s.substring(0, 10));
            return d.getYear() < 2015 ? null : d;
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    static BigDecimal amount(JsonNode v) {
        if (v == null || v.isNull()) {
            return null;
        }
        try {
            BigDecimal d = v.isNumber() ? v.decimalValue() : new BigDecimal(v.asString().strip());
            return d.signum() > 0 ? d : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Greek VAT numbers (ΑΦΜ) have 9 digits; anything else is not an identifier. */
    static String vat(String s) {
        return s != null && s.strip().matches("\\d{9}") ? s.strip() : null;
    }

    private static String url(String s) {
        return s != null && s.matches("(?i)https?://\\S+") ? s : null;
    }

    private static String join(String a, String b) {
        return a == null ? b : b == null ? a : a + ": " + b;
    }

    private static String first(String a, String b) {
        return a != null ? a : b;
    }

    // --- JSON helpers: code lists are {"key": …, "value": …} objects -----------------------------------------

    static String key(JsonNode n, String field) {
        return text(obj(n, field), "key");
    }

    static String value(JsonNode n, String field) {
        return text(obj(n, field), "value");
    }

    static JsonNode obj(JsonNode n, String field) {
        JsonNode v = n == null ? null : n.get(field);
        return v != null && v.isObject() ? v : null;
    }

    static List<JsonNode> elements(JsonNode v) {
        List<JsonNode> out = new ArrayList<>();
        if (v != null && v.isArray()) {
            v.forEach(out::add);
        }
        return out;
    }

    static String text(JsonNode n, String field) {
        JsonNode v = n == null ? null : n.get(field);
        if (v == null || v.isNull() || v.isContainer()) {
            return null;
        }
        String s = v.asString().strip();
        return s.isEmpty() ? null : s;
    }
}
