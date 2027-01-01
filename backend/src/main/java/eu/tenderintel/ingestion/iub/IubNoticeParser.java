package eu.tenderintel.ingestion.iub;

import eu.tenderintel.ingestion.ChangeKind;
import eu.tenderintel.ingestion.CountryResolver;
import eu.tenderintel.ingestion.NormalizedNotice;
import eu.tenderintel.ingestion.NormalizedNotice.FormType;
import eu.tenderintel.ingestion.NormalizedNotice.Lot;
import eu.tenderintel.ingestion.NormalizedNotice.Party;
import eu.tenderintel.ingestion.NormalizedNotice.Winner;
import eu.tenderintel.ingestion.bkms.BkmsNoticeParser;
import eu.tenderintel.ingestion.ted.TedNoticeParser;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * Maps one notice of the open data of the Iepirkumu uzraudzības birojs (Latvia, open.iub.gov.lv, CC0) to a
 * {@link NormalizedNotice}. The files hold the IUB's own eForms-based JSON, one array per publication day.
 *
 * <p>Only national notices are imported: the legal basis {@code procedureLegalBasis} ending in {@code -over} marks a
 * notice under an EU directive, which comes from TED. Contract execution reports ({@code formType = execution}) say
 * how a concluded contract was performed and are not tender notices. Empty objects are serialised as {@code []} by
 * the source, so every object access tolerates an array.
 *
 * <p>A notice published again ("clonedFrom") replaces the earlier one in full; its order within a day is given by the
 * caller (the position in the clone chain), because the files are not in publication order.
 */
public final class IubNoticeParser {

    public static final ZoneId RIGA = ZoneId.of("Europe/Riga");
    public static final String KEY_PREFIX = "LV-IUB:";
    static final Set<String> PROCEDURES = Set.of("open", "restricted", "neg-w-call", "neg-wo-call", "comp-dial",
            "innovation", "comp-tend");
    private static final DateTimeFormatter DMY = DateTimeFormatter.ofPattern("dd/MM/uuuu")
            .withResolverStyle(java.time.format.ResolverStyle.STRICT);

    private IubNoticeParser() {
    }

    /** True for a notice under national law only (below the EU thresholds) that announces or decides a tender. */
    public static boolean national(JsonNode n) {
        String basis = text(n, "procedureLegalBasis");
        return basis != null && !basis.endsWith("-over") && !"execution".equals(text(n, "formType"));
    }

    /**
     * @param day   the publication day (the file the notice came from)
     * @param depth position in the chain of re-publications (0 = first publication)
     * @param rootId identifier of the first publication in the chain (the notice itself when not re-published)
     * @param fileUrl the daily file, linked when the notice has no page of its own
     */
    public static NormalizedNotice parse(JsonNode n, LocalDate day, int depth, String rootId, String fileUrl) {
        String id = text(n, "identifier");
        String title = text(n, "name");
        if (id == null || title == null) {
            throw new IllegalArgumentException("notice without identifier or name");
        }
        FormType form = TedNoticeParser.formType(text(n, "formType"));
        JsonNode extra = obj(n, "extraData");
        String reason = text(extra, "changeReasonCode");
        boolean isChange = obj(n, "clonedFrom") != null || reason != null;
        ChangeKind kind = TedNoticeParser.changeKind(form, reason, isChange);
        String changeReason = isChange ? first(text(extra, "changeDescription"), text(extra, "changeReasonDescription"))
                : null;

        JsonNode project = obj(n, "procurementProject");
        JsonNode process = obj(n, "tenderingProcess");
        JsonNode org = obj(n, "organizationData");
        String description = text(project, "description");
        if (description != null && description.equals(title)) {
            description = null;
        }

        String ppi = text(n, "procurementProcedureIdentifier");
        // Prior information notices and market consultations carry no procedure id (the source does not link them to
        // the later competition): each chain of re-publications is a planned tender of its own.
        String procedureKey = KEY_PREFIX + (ppi == null ? rootId : ppi);

        List<String> cpvs = new ArrayList<>(new LinkedHashSet<>(cpvCodes(n)));
        String mainCpv = cpvs.isEmpty() ? null : cpvs.getFirst();
        String contractType = BkmsNoticeParser.contractType(first(text(project, "mainNatureType"),
                text(n, "mainNatureType")));
        if (contractType == null && mainCpv != null) {
            contractType = BkmsNoticeParser.typeOfCpv(mainCpv);
        }

        String procedure = text(process, "procedureType");
        if (procedure != null && !PROCEDURES.contains(procedure)) {
            procedure = null;
        }
        if ("law-9".equals(text(n, "procedureLegalBasis"))) {
            // Article 9 of the Public Procurement Law: a national regime of its own (the source calls it "open")
            procedure = "lv-small";
        }

        List<Lot> lots = new ArrayList<>();
        List<Instant> deadlines = new ArrayList<>();
        BigDecimal lotSum = BigDecimal.ZERO;
        boolean allLotValues = true;
        String nuts = null;
        String city = null;
        Map<String, Winner> winners = new LinkedHashMap<>();
        Integer received = null;
        int lotCount = 0;
        LocalDate awardDate = null;
        for (JsonNode lot : array(n, "lots")) {
            lotCount++;
            JsonNode lp = obj(lot, "tenderingProcess");
            Instant deadline = deadline(lp);
            if (deadline != null) {
                deadlines.add(deadline);
            }
            BigDecimal value = amount(text(obj(lot, "additionalInformation"), "estimatedValue"));
            if (value == null) {
                allLotValues = false;
            } else {
                lotSum = lotSum.add(value);
            }
            lots.add(new Lot(text(lot, "id"), text(lot, "name"), value, value == null ? null : "EUR", deadline));
            JsonNode place = obj(lot, "place");
            if (nuts == null) {
                nuts = nuts(text(place, "placePerformanceCountrySubCode"));
            }
            if (city == null) {
                city = text(place, "placePerformanceCity");
            }
            if (lotCount == 1) {
                received = integer(text(obj(lp, "receivedSubmissionsStatistics"), "receivedNumberOfOffers"));
            }
            LocalDate decision = date(text(obj(lot, "result"), "decisionDate"));
            for (JsonNode contract : elements(lot.get("contracts"))) {
                LocalDate concluded = date(text(contract, "conclusionDate"));
                awardDate = earliest(awardDate, concluded != null ? concluded : decision);
                for (JsonNode w : elements(contract.get("winners"))) {
                    List<JsonNode> parties = elements(w.get("winnerBusinessParties"));
                    BigDecimal tenderValue = parties.size() == 1 ? amount(text(w, "tenderValue")) : null;
                    for (JsonNode p : parties) {
                        addWinner(winners, p, tenderValue);
                    }
                }
            }
        }
        if (lotCount != 1) {
            received = null; // one figure per lot: only a single-lot notice has an unambiguous count
        }
        if (lots.size() == 1) {
            lots = List.of();
        }
        BigDecimal estimated = amount(text(obj(obj(obj(n, "automaticallyCalculated"), "statementValue"),
                "estimatedValue"), "sum"));
        if (estimated == null && lotCount > 0 && allLotValues) {
            estimated = lotSum;
        }

        Party buyer = org == null ? null : new Party(text(org, "name"), text(org, "identifier"),
                CountryResolver.alpha2(text(org, "countryCode")), text(org, "city"), website(text(org,
                "internetAddress")));
        if (nuts == null) {
            nuts = nuts(text(org, "nutsCode"));
        }
        if (city == null && buyer != null) {
            city = buyer.city();
        }
        String documents = url(text(process, "documentsURL"));
        Instant published = day.atStartOfDay(RIGA).toInstant();
        long orderKey = published.getEpochSecond() * 100 + Math.min(depth, 15) * 5L + rank(form);

        return new NormalizedNotice(id, orderKey, documents != null ? documents : fileUrl, text(n, "noticeType"),
                form, kind, changeReason, published, day, procedureKey, title, "lv", description, buyer, "LV",
                nuts, city, contractType, procedure, mainCpv, cpvs, estimated, estimated == null ? null : "EUR",
                deadlines, offset(deadlines), text(project, "procurementIdentifier"), documents, lots,
                List.copyOf(winners.values()), received, awardDate, n.toString());
    }

    private static int rank(FormType form) {
        return switch (form) {
            case PLANNING -> 0;
            case COMPETITION -> 1;
            case RESULT, DIRECT_AWARD -> 2;
            case CONTRACT_MODIFICATION -> 3;
            case OTHER -> 4;
        };
    }

    private static List<String> cpvCodes(JsonNode n) {
        List<String> out = new ArrayList<>();
        String main = BkmsNoticeParser.cpv(text(n, "cpvType"));
        if (main != null) {
            out.add(main);
        }
        for (JsonNode c : elements(n.get("additionalCpvType"))) {
            String code = c.isString() ? BkmsNoticeParser.cpv(c.asString()) : null;
            if (code != null) {
                out.add(code);
            }
        }
        return out;
    }

    /** Tender deadline of a lot (requests to participate when the procedure has no tender deadline), Riga time. */
    static Instant deadline(JsonNode lp) {
        Instant t = dateTime(text(lp, "deadlineReceiptTendersEndDate"), text(lp, "deadlineReceiptTendersEndTime"));
        return t != null ? t : dateTime(text(lp, "deadlineReceiptRequests"), text(lp, "deadlineReceiptRequestsTime"));
    }

    static Instant dateTime(String date, String time) {
        LocalDate d = date(date);
        if (d == null) {
            return null;
        }
        LocalTime t = LocalTime.of(23, 59, 59);
        if (time != null && time.matches("\\d{1,2}:\\d{2}")) {
            String[] hm = time.split(":");
            int h = Integer.parseInt(hm[0]);
            int m = Integer.parseInt(hm[1]);
            if (h < 24 && m < 60) {
                t = LocalTime.of(h, m);
            }
        }
        return LocalDateTime.of(d, t).atZone(RIGA).toInstant();
    }

    private static String offset(List<Instant> deadlines) {
        return deadlines.isEmpty() ? null : RIGA.getRules().getOffset(deadlines.getFirst()).getId();
    }

    private static void addWinner(Map<String, Winner> winners, JsonNode p, BigDecimal value) {
        String name = text(p, "name");
        if (name == null) {
            return;
        }
        String nationalId = text(p, "companyId");
        String key = (nationalId == null ? "" : nationalId) + "|" + name;
        Winner prev = winners.get(key);
        if (prev != null) {
            // the same company won several lots: the total is known only if every lot had its value
            BigDecimal sum = prev.value() == null || value == null ? null : prev.value().add(value);
            winners.put(key, new Winner(name, nationalId, prev.countryCode(), prev.size(), sum, sum == null ? null
                    : "EUR"));
            return;
        }
        String size = text(p, "winnerSize");
        winners.put(key, new Winner(name, nationalId, CountryResolver.alpha2(text(p, "countryCode")),
                size != null && size.matches("micro|small|medium|large") ? size : null, value,
                value == null ? null : "EUR"));
    }

    static String nuts(String code) {
        return code != null && code.matches("LV[0-9A-Z]{1,3}") ? code : null;
    }

    private static String website(String s) {
        String u = url(s);
        if (u == null && s != null && s.matches("(?i)www\\.[^\\s/]+\\.[a-z]{2,}(/\\S*)?")) {
            return "https://" + s;
        }
        return u;
    }

    private static String url(String s) {
        return s != null && s.matches("(?i)https?://\\S+") ? s : null;
    }

    private static LocalDate earliest(LocalDate a, LocalDate b) {
        return a == null ? b : b == null || !b.isBefore(a) ? a : b;
    }

    static LocalDate date(String s) {
        if (s == null) {
            return null;
        }
        try {
            LocalDate d = LocalDate.parse(s, DMY);
            return d.getYear() < 2015 ? null : d;
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    static BigDecimal amount(String s) {
        if (s == null) {
            return null;
        }
        try {
            BigDecimal v = new BigDecimal(s.replace(" ", "").replace(',', '.'));
            return v.signum() > 0 ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Integer integer(String s) {
        if (s == null || !s.matches("\\d{1,6}")) {
            return null;
        }
        return Integer.valueOf(s);
    }

    private static String first(String a, String b) {
        return a != null ? a : b;
    }

    // --- JSON helpers: the source writes empty objects as [] --------------------------------------------------

    static JsonNode obj(JsonNode n, String field) {
        JsonNode v = n == null ? null : n.get(field);
        return v != null && v.isObject() ? v : null;
    }

    static List<JsonNode> array(JsonNode n, String field) {
        return elements(n == null ? null : n.get(field));
    }

    /** Elements of an array, or the values of an object keyed by position ({"0": …}). */
    static List<JsonNode> elements(JsonNode v) {
        List<JsonNode> out = new ArrayList<>();
        if (v != null && (v.isArray() || v.isObject())) {
            for (JsonNode e : v.isArray() ? v : v.values()) {
                out.add(e);
            }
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
