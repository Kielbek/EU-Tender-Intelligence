package eu.tenderintel.ingestion.boamp;

import eu.tenderintel.ingestion.ChangeKind;
import eu.tenderintel.ingestion.NormalizedNotice;
import eu.tenderintel.ingestion.NormalizedNotice.FormType;
import eu.tenderintel.ingestion.NormalizedNotice.Party;
import eu.tenderintel.ingestion.NormalizedNotice.Winner;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns one record of the BOAMP open-data API (DILA, {@code boamp-datadila.opendatasoft.com}, dataset {@code boamp})
 * into a {@link NormalizedNotice}.
 *
 * <p>Only below-threshold families are imported ({@link #FAMILIES}: FNS = 90 k€ up to the EU thresholds, MAPA =
 * adapted procedures under 90 k€, DSP = public service delegations); the JOUE family is the same notice as in TED and
 * comes from there. The record carries flat fields (title, buyer, dates, departments, linked notice) and the notice
 * itself as a JSON string ({@code donnees}) whose shape differs between families (FNSimple, MAPA, DSP); values are
 * read from it by key wherever they sit. Anything not found is {@code null} – never guessed.
 */
public final class BoampNoticeParser {

    public static final List<String> FAMILIES = List.of("FNS", "MAPA", "DSP");
    public static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    static final String KEY_PREFIX = "FR-BOAMP:";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern NUTS_TEXT = Pattern.compile("NUTS\\s*:?\\s*(FR[A-Z0-9]{3})\\b");
    private static final Pattern LIRE_DATE = Pattern.compile(
            "(?i)\\blire\\s*:?\\s*(?:le\\s+)?(\\d{1,2})/(\\d{1,2})/(\\d{4})\\s*(?:à|a)\\s*(\\d{1,2})\\s*[h:]\\s*(\\d{2})?");
    private static final Pattern CPV = Pattern.compile("\\d{8}");
    private static final Pattern NOTICE_NO = Pattern.compile("(\\d{2})-(\\d{1,7})");

    private BoampNoticeParser() {
    }

    public static NormalizedNotice parse(JsonNode r) {
        String idweb = text(r, "idweb");
        if (idweb == null) {
            throw new IllegalArgumentException("BOAMP record without idweb");
        }
        String nature = text(r, "nature");
        JsonNode notice = donnees(r);
        LocalDate published = LocalDate.parse(text(r, "dateparution"));
        Instant publishedAt = published.atStartOfDay(PARIS).toInstant();

        Instant deadline = localDateTime(text(r, "datelimitereponse"));
        if (deadline == null && "RECTIFICATIF".equals(nature)) {
            deadline = rectifiedDeadline(notice);
        }
        ChangeKind change;
        FormType form;
        switch (nature == null ? "" : nature) {
            case "APPEL_OFFRE" -> {
                change = ChangeKind.COMPETITION;
                form = FormType.COMPETITION;
            }
            case "ATTRIBUTION" -> {
                change = ChangeKind.AWARD;
                form = FormType.RESULT;
            }
            case "RECTIFICATIF" -> {
                change = ChangeKind.CHANGE;
                // Without a (new) deadline the correction says nothing about the status: keep the previous one.
                form = deadline != null ? FormType.COMPETITION : FormType.OTHER;
            }
            case "ANNULATION" -> {
                change = ChangeKind.CANCELLATION;
                form = FormType.OTHER;
            }
            default -> {
                change = ChangeKind.OTHER;
                form = FormType.OTHER;
            }
        }

        List<String> cpvs = new ArrayList<>(new LinkedHashSet<>(cpvCodes(notice)));
        BigDecimal value = null;
        String currency = null;
        JsonNode v = firstObject(notice, k -> k.equals("valeurEstimee") || k.equals("estimationValeurTotal"));
        if (v != null) {
            value = decimal(text(v, "valeur"));
            currency = value == null ? null : orDefault(text(v, "@devise"), "EUR");
        }
        String title = text(r, "objet");
        // The first description that says more than the title (the notice-level one often repeats it).
        String description = firstText(notice, k -> k.equals("description") || k.equals("principales"),
                d -> title == null || !d.strip().equalsIgnoreCase(title.strip()));
        String buyerName = text(r, "nomacheteur");
        String siret = firstText(notice, k -> k.equals("codeIdentificationNational") || k.equals("siret"));
        String city = firstText(notice, k -> k.equals("ville"));
        List<String> departments = strings(r.get("code_departement"));

        return new NormalizedNotice(
                idweb,
                orderKey(published, idweb),
                text(r, "url_avis"),
                nature == null ? null : nature.toLowerCase(Locale.ROOT),
                form,
                change,
                "RECTIFICATIF".equals(nature) ? truncate(rectificationText(notice), 1000) : null,
                publishedAt,
                published,
                procedureKey(r, nature, idweb),
                title,
                "fr",
                description,
                buyerName == null ? null : new Party(buyerName, siret != null && siret.matches("\\d{14}") ? siret : null,
                        "FR", city, null),
                "FR",
                nuts(notice, departments),
                city,
                contractType(strings(r.get("type_marche"))),
                procedureType(text(r, "type_procedure"), text(r, "famille"), notice),
                cpvs.isEmpty() ? null : cpvs.getFirst(),
                cpvs,
                value,
                currency,
                deadline == null ? List.of() : List.of(deadline),
                deadline == null ? null : PARIS.getRules().getOffset(deadline).getId(), // as TED: offset
                firstText(notice, k -> k.equals("idMarche") || k.equals("numeroReference")
                        || k.equals("identifiantInterne")),
                firstText(notice, k -> k.startsWith("urlProfilAch") || k.equals("urlDocument")
                        || k.equals("urlParticipation"), s -> s.startsWith("http")),
                List.of(),
                winners(r),
                null,
                null,
                r.toString());
    }

    /**
     * Contract notices open their own procedure; results, corrections and cancellations attach to the initial
     * notice they name ({@code annonce_lie}).
     */
    static String procedureKey(JsonNode r, String nature, String idweb) {
        if (!"APPEL_OFFRE".equals(nature)) {
            List<String> linked = strings(r.get("annonce_lie"));
            if (!linked.isEmpty()) {
                return KEY_PREFIX + linked.getFirst();
            }
        }
        return KEY_PREFIX + idweb;
    }

    /** Publication day first, then the BOAMP running number ("26-125724"): later notices sort after earlier ones. */
    static long orderKey(LocalDate published, String idweb) {
        Matcher m = NOTICE_NO.matcher(idweb);
        long seq = m.matches() ? Long.parseLong(m.group(2)) : 0;
        return published.toEpochDay() * 10_000_000L + seq;
    }

    /**
     * Place of performance: a NUTS-3 code stated in the notice, else the department when the notice names exactly
     * one (French NUTS-3 regions are the departments), else none – the tender is then matched by country only.
     */
    static String nuts(JsonNode notice, List<String> departments) {
        String stated = null;
        for (String code : allTexts(notice, k -> k.equals("codeNUTS"))) {
            if (code.matches("FR[A-Z0-9]{3}")) {
                stated = code;
                break;
            }
        }
        if (stated == null) {
            Matcher m = NUTS_TEXT.matcher(notice.toString());
            if (m.find()) {
                stated = m.group(1);
            }
        }
        if (stated != null && FrenchDepartments.isNuts3(stated)) {
            return stated;
        }
        return departments.size() == 1 ? FrenchDepartments.nuts3(departments.getFirst()) : null;
    }

    static String contractType(List<String> types) {
        if (types.size() != 1) {
            return null; // mixed or missing
        }
        return switch (types.getFirst()) {
            case "TRAVAUX" -> "WORKS";
            case "FOURNITURES" -> "SUPPLIES";
            case "SERVICES" -> "SERVICES";
            default -> null;
        };
    }

    /**
     * "fr-dsp" = délégation de service public; "fr-adapted" = procédure adaptée (MAPA). Every FNS/MAPA notice seen in the
     * data is an adapted procedure (open or restricted variant, {@code procedureAdapteeO/R}) even when the flat
     * {@code type_procedure} says OUVERT, so the notice body decides; the flat field only when the body says nothing.
     */
    static String procedureType(String type, String family, JsonNode notice) {
        if ("DSP".equals(family) || "DSP".equals(type)) {
            return "fr-dsp";
        }
        boolean adapted = "MAPA".equals(family) || "PROCEDURE_ADAPTE".equals(type)
                || walk(notice).stream().anyMatch(e -> e.getKey().startsWith("procedureAdaptee"));
        if (adapted) {
            return "fr-adapted";
        }
        if ("OUVERT".equals(type)) {
            return "open";
        }
        if ("RESTREINT".equals(type)) {
            return "restricted";
        }
        return null;
    }

    /** Winners named in the structured {@code titulaire} field; values stay unset (lots and amounts are free text). */
    static List<Winner> winners(JsonNode r) {
        List<Winner> out = new ArrayList<>();
        for (String name : new LinkedHashSet<>(strings(r.get("titulaire")))) {
            out.add(new Winner(name, null, null, null, null, null));
        }
        return out;
    }

    /**
     * New submission deadline of a correction: the structured MAPA form ({@code rubDelais = ReceptionOffres},
     * {@code lireDate}), or the standard French wording "Au lieu de 15/01/2027 à 12h00, lire 05/02/2027 à 12h00" when
     * the correction is about the deadline for tenders ("date limite … réception"). Anything else: none.
     */
    static Instant rectifiedDeadline(JsonNode notice) {
        JsonNode rect = firstObject(notice, k -> k.equals("infosRectif"));
        if (rect != null && "ReceptionOffres".equals(text(rect, "rubDelais"))) {
            return localDateTime(text(rect, "lireDate"));
        }
        String txt = rectificationText(notice);
        if (txt == null) {
            return null;
        }
        String lower = txt.toLowerCase(Locale.ROOT);
        if (!lower.contains("limite") || !lower.contains("ception")) {
            return null;
        }
        Matcher m = LIRE_DATE.matcher(txt);
        Instant found = null;
        while (m.find()) {
            if (found != null) {
                return null; // several new dates (lots, stages): ambiguous
            }
            try {
                found = LocalDateTime.of(LocalDate.of(Integer.parseInt(m.group(3)), Integer.parseInt(m.group(2)),
                        Integer.parseInt(m.group(1))), java.time.LocalTime.of(Integer.parseInt(m.group(4)),
                        m.group(5) == null ? 0 : Integer.parseInt(m.group(5)))).atZone(PARIS).toInstant();
            } catch (java.time.DateTimeException e) {
                return null;
            }
        }
        return found;
    }

    private static String rectificationText(JsonNode notice) {
        JsonNode rect = firstObject(notice, k -> k.equals("infosRectif"));
        if (rect == null) {
            return firstText(notice, k -> k.equals("infosRectif"));
        }
        List<String> parts = allTexts(rect, k -> true);
        return parts.isEmpty() ? null : String.join(" ", parts);
    }

    /**
     * BOAMP gives deadlines as French wall-clock time; the API appends "+00:00" without converting, so the offset is
     * dropped and the time read in Europe/Paris ({@code donnees} has the same time without any offset).
     */
    static Instant localDateTime(String s) {
        if (s == null || s.length() < 16) {
            return null;
        }
        try {
            return LocalDateTime.parse(s.substring(0, 19)).atZone(PARIS).toInstant();
        } catch (DateTimeParseException | StringIndexOutOfBoundsException e) {
            return null;
        }
    }

    static List<String> cpvCodes(JsonNode notice) {
        List<String> out = new ArrayList<>();
        for (String code : allTexts(notice, k -> k.equals("classPrincipale"))) {
            if (CPV.matcher(code).matches()) {
                out.add(code);
            }
        }
        return out;
    }

    static JsonNode donnees(JsonNode r) {
        JsonNode d = r.get("donnees");
        if (d == null || d.isNull()) {
            return JSON.createObjectNode();
        }
        return d.isString() ? JSON.readTree(d.asString()) : d;
    }

    // --- JSON helpers -----------------------------------------------------------------------------------------

    static String text(JsonNode n, String field) {
        JsonNode v = n == null ? null : n.get(field);
        if (v == null || v.isNull() || v.isContainer()) {
            return null;
        }
        String s = v.asString().strip();
        return s.isEmpty() ? null : s;
    }

    static List<String> strings(JsonNode n) {
        List<String> out = new ArrayList<>();
        if (n == null || n.isNull()) {
            return out;
        }
        if (n.isArray()) {
            n.forEach(e -> {
                if (!e.isNull() && !e.isContainer() && !e.asString().isBlank()) {
                    out.add(e.asString().strip());
                }
            });
        } else if (!n.isContainer() && !n.asString().isBlank()) {
            out.add(n.asString().strip());
        }
        return out;
    }

    /** Breadth-first: the value nearest the top wins (notice-level before lot-level). */
    private static List<Map.Entry<String, JsonNode>> walk(JsonNode root) {
        List<Map.Entry<String, JsonNode>> out = new ArrayList<>();
        Deque<JsonNode> queue = new ArrayDeque<>();
        queue.add(root);
        while (!queue.isEmpty()) {
            JsonNode n = queue.poll();
            if (n.isObject()) {
                for (Map.Entry<String, JsonNode> e : n.properties()) {
                    out.add(e);
                    if (e.getValue().isContainer()) {
                        queue.add(e.getValue());
                    }
                }
            } else if (n.isArray()) {
                n.forEach(e -> {
                    if (e.isContainer()) {
                        queue.add(e);
                    }
                });
            }
        }
        return out;
    }

    private static List<String> allTexts(JsonNode root, Predicate<String> key) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, JsonNode> e : walk(root)) {
            if (key.test(e.getKey())) {
                for (String s : strings(e.getValue())) {
                    out.add(s);
                }
            }
        }
        return out;
    }

    private static String firstText(JsonNode root, Predicate<String> key) {
        return firstText(root, key, s -> true);
    }

    private static String firstText(JsonNode root, Predicate<String> key, Predicate<String> accept) {
        for (String s : allTexts(root, key)) {
            if (accept.test(s)) {
                return s;
            }
        }
        return null;
    }

    private static JsonNode firstObject(JsonNode root, Predicate<String> key) {
        for (Map.Entry<String, JsonNode> e : walk(root)) {
            if (key.test(e.getKey()) && e.getValue().isObject()) {
                return e.getValue();
            }
        }
        return null;
    }

    private static BigDecimal decimal(String s) {
        if (s == null) {
            return null;
        }
        try {
            BigDecimal d = new BigDecimal(s.replace(" ", "").replace(',', '.'));
            return d.signum() > 0 ? d : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String orDefault(String s, String d) {
        return s == null ? d : s;
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
