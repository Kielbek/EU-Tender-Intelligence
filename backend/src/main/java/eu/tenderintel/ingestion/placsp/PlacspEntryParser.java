package eu.tenderintel.ingestion.placsp;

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
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Turns one ATOM entry of the PLACSP open-data feeds (Spain, CODICE / UBL) into a {@link NormalizedNotice}.
 *
 * <p>Every entry is the full state of a contract folder at the moment it changed ({@code <updated>}), so each entry
 * becomes one version of the procedure. Codes follow the official CODICE code lists published by PLACSP
 * (SyndicationContractFolderStatusCode 2.04, ContractCode 2.08, SyndicationTenderingProcessCode 2.13,
 * TenderResultCode 2.09). Amounts are without VAT. Anything the entry does not carry stays {@code null}.
 */
public final class PlacspEntryParser {

    public static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
    static final String KEY_PREFIX = "ES-PLACSP:";
    private static final Set<String> AWARDED_RESULTS = Set.of("1", "2", "8", "9", "10", "11");

    private PlacspEntryParser() {
    }

    /**
     * True when the folder is above the EU thresholds or was sent to the EU Official Journal: that notice is imported
     * from TED, not from here (no duplicates).
     */
    public static boolean aboveThreshold(Element entry) {
        Element folder = child(entry, "ContractFolderStatus");
        if (folder == null) {
            return false;
        }
        if ("true".equalsIgnoreCase(text(path(folder, "TenderingProcess", "OverThresholdIndicator")))) {
            return true;
        }
        for (Element media : descendants(folder, "PublicationMediaName")) {
            if ("DOUE".equalsIgnoreCase(media.getTextContent().strip())) {
                return true;
            }
        }
        return false;
    }

    /** Folder key ("licitacionesPerfilContratante/20586305") from the entry id URL. */
    static String folderKey(String entryId) {
        int i = entryId.indexOf("/sindicacion/");
        return i >= 0 ? entryId.substring(i + "/sindicacion/".length()) : entryId;
    }

    public static NormalizedNotice parse(Element entry) {
        String id = text(child(entry, "id"));
        String updatedText = text(child(entry, "updated"));
        if (id == null || updatedText == null) {
            throw new IllegalArgumentException("PLACSP entry without id or updated");
        }
        Instant updated = OffsetDateTime.parse(updatedText).toInstant();
        Element folder = child(entry, "ContractFolderStatus");
        if (folder == null) {
            throw new IllegalArgumentException("PLACSP entry without ContractFolderStatus");
        }
        String key = folderKey(id);
        String status = text(child(folder, "ContractFolderStatusCode"));
        Element project = child(folder, "ProcurementProject");
        Element process = child(folder, "TenderingProcess");
        Element party = path(folder, "LocatedContractingParty", "Party");

        Instant deadline = deadline(child(process, "TenderSubmissionDeadlinePeriod"));
        FormType form;
        ChangeKind change;
        switch (status == null ? "" : status) {
            case "PRE" -> {
                form = FormType.PLANNING;
                change = ChangeKind.PRIOR_INFORMATION;
            }
            case "PUB", "EV" -> {
                form = FormType.COMPETITION;
                change = ChangeKind.COMPETITION;
            }
            case "ADJ", "RES" -> {
                form = FormType.RESULT;
                change = ChangeKind.AWARD;
            }
            case "ANUL" -> {
                form = FormType.OTHER;
                change = ChangeKind.CANCELLATION;
            }
            default -> {
                form = FormType.OTHER;
                change = ChangeKind.OTHER;
            }
        }

        List<String> cpvs = new ArrayList<>();
        for (Element c : descendants(project, "ItemClassificationCode")) {
            String code = c.getTextContent().strip();
            if (code.matches("\\d{8}")) {
                cpvs.add(code);
            }
        }
        // Lots repeat or refine the main classification.
        for (Element lot : children(folder, "ProcurementProjectLot")) {
            for (Element c : descendants(lot, "ItemClassificationCode")) {
                String code = c.getTextContent().strip();
                if (code.matches("\\d{8}")) {
                    cpvs.add(code);
                }
            }
        }
        cpvs = new ArrayList<>(new LinkedHashSet<>(cpvs));

        Element budget = child(project, "BudgetAmount");
        Element valueEl = child(budget, "EstimatedOverallContractAmount");
        if (amount(valueEl) == null) {
            valueEl = child(budget, "TaxExclusiveAmount");
        }
        BigDecimal value = amount(valueEl);

        String link = null;
        Element linkEl = child(entry, "link");
        if (linkEl != null && linkEl.hasAttribute("href")) {
            link = linkEl.getAttribute("href");
        }
        String nuts = text(path(project, "RealizedLocation", "CountrySubentityCode"));
        if (nuts != null && !nuts.matches("[A-Z]{2}[0-9A-Z]{0,3}")) {
            nuts = null;
        }
        String country = text(path(project, "RealizedLocation", "Address", "Country", "IdentificationCode"));
        if ("UK".equals(country)) {
            country = "GB"; // CODICE uses UK; ISO 3166 is GB
        }
        if (country == null || !country.matches("[A-Z]{2}")) {
            country = "ES";
        }
        if (nuts != null && !nuts.startsWith(country)) {
            nuts = null;
        }

        List<Winner> winners = new ArrayList<>();
        Integer received = null;
        LocalDate awardDate = null;
        for (Element result : children(folder, "TenderResult")) {
            String code = text(child(result, "ResultCode"));
            Integer r = integer(text(child(result, "ReceivedTenderQuantity")));
            if (r != null) {
                received = received == null ? r : Math.max(received, r);
            }
            LocalDate ad = date(text(child(result, "AwardDate")));
            if (ad != null && (awardDate == null || ad.isAfter(awardDate))) {
                awardDate = ad;
            }
            if (code != null && !AWARDED_RESULTS.contains(code)) {
                continue; // void, abandoned, revoked
            }
            Element winner = child(result, "WinningParty");
            String name = text(path(winner, "PartyName", "Name"));
            if (name == null) {
                continue;
            }
            Element total = path(result, "AwardedTenderedProject", "LegalMonetaryTotal", "TaxExclusiveAmount");
            BigDecimal awarded = amount(total);
            winners.add(new Winner(name, partyId(winner, "NIF"),
                    text(child(result, "AwardedOwnerNationalityCode")),
                    null, // only an SME yes/no flag, not the eForms size classes
                    awarded, awarded == null ? null : total.getAttribute("currencyID")));
        }

        List<Lot> lots = new ArrayList<>();
        for (Element lot : children(folder, "ProcurementProjectLot")) {
            Element lp = child(lot, "ProcurementProject");
            Element lb = path(lp, "BudgetAmount", "TaxExclusiveAmount");
            BigDecimal lv = amount(lb);
            lots.add(new Lot(text(child(lot, "ID")), text(child(lp, "Name")), lv,
                    lv == null ? null : lb.getAttribute("currencyID"), null));
        }

        // CODICE has no free-text description of the contract; the lot titles are the only detail it gives.
        String description = null;
        if (lots.size() > 1) {
            StringBuilder b = new StringBuilder("Lotes:");
            for (Lot l : lots) {
                if (l.title() != null) {
                    b.append("\n").append(l.identifier() == null ? "–" : l.identifier()).append(". ").append(l.title());
                }
            }
            description = b.length() > "Lotes:".length() ? b.toString() : null;
        }
        String buyerName = text(path(party, "PartyName", "Name"));
        String city = text(path(party, "PostalAddress", "CityName"));
        return new NormalizedNotice(
                key + "@" + updatedText,
                updated.toEpochMilli(),
                link,
                status == null ? null : status.toLowerCase(java.util.Locale.ROOT),
                form,
                change,
                null,
                updated,
                updated.atZone(MADRID).toLocalDate(),
                KEY_PREFIX + key,
                text(child(project, "Name")),
                "es",
                description,
                buyerName == null ? null : new Party(buyerName, partyId(party, "NIF"), "ES", city,
                        text(child(party, "WebsiteURI"))),
                country,
                nuts,
                city,
                contractType(text(child(project, "TypeCode"))),
                procedureType(text(child(process, "ProcedureCode"))),
                cpvs.isEmpty() ? null : cpvs.getFirst(),
                cpvs,
                value,
                value == null ? null : valueEl.getAttribute("currencyID"),
                deadline == null ? List.of() : List.of(deadline),
                deadline == null ? null : MADRID.getRules().getOffset(deadline).getId(),
                text(child(folder, "ContractFolderID")),
                link,
                lots,
                winners,
                received,
                awardDate,
                null); // the raw entry is stored by the ingestion service
    }

    /** CODICE ContractCode 2.08: goods, services, works; concessions and other types have no equivalent. */
    static String contractType(String code) {
        if (code == null) {
            return null;
        }
        return switch (code) {
            case "1" -> "SUPPLIES";
            case "2" -> "SERVICES";
            case "3" -> "WORKS";
            default -> null;
        };
    }

    /** CODICE SyndicationTenderingProcessCode 2.13 → eForms-style codes; Spanish-only procedures get "es-…". */
    static String procedureType(String code) {
        if (code == null) {
            return null;
        }
        return switch (code) {
            case "1" -> "open";
            case "2" -> "restricted";
            case "3" -> "neg-wo-call";
            case "4", "13" -> "neg-w-call";
            case "5" -> "comp-dial";
            case "9", "14" -> "es-simplified";
            case "10" -> "innovation";
            default -> null;
        };
    }

    /** Deadline date and time are Spanish wall-clock time (peninsular); a date without time means end of that day. */
    static Instant deadline(Element period) {
        LocalDate d = date(text(child(period, "EndDate")));
        if (d == null) {
            return null;
        }
        String t = text(child(period, "EndTime"));
        LocalTime time = LocalTime.of(23, 59, 59);
        if (t != null) {
            try {
                time = LocalTime.parse(t.length() > 8 ? t.substring(0, 8) : t);
            } catch (DateTimeException e) {
                return null;
            }
        }
        return d.atTime(time).atZone(MADRID).toInstant();
    }

    // --- DOM helpers (namespace-agnostic: local names only) ---------------------------------------------------

    static String localName(Node n) {
        String name = n.getLocalName() != null ? n.getLocalName() : n.getNodeName();
        int i = name.indexOf(':');
        return i >= 0 ? name.substring(i + 1) : name;
    }

    static Element child(Element parent, String name) {
        if (parent == null) {
            return null;
        }
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && localName(e).equals(name)) {
                return e;
            }
        }
        return null;
    }

    static List<Element> children(Element parent, String name) {
        List<Element> out = new ArrayList<>();
        if (parent == null) {
            return out;
        }
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && localName(e).equals(name)) {
                out.add(e);
            }
        }
        return out;
    }

    static Element path(Element start, String... names) {
        Element e = start;
        for (String n : names) {
            e = child(e, n);
            if (e == null) {
                return null;
            }
        }
        return e;
    }

    static List<Element> descendants(Element root, String name) {
        List<Element> out = new ArrayList<>();
        if (root == null) {
            return out;
        }
        collect(root, name, out);
        return out;
    }

    private static void collect(Element e, String name, List<Element> out) {
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element c) {
                if (localName(c).equals(name)) {
                    out.add(c);
                }
                collect(c, name, out);
            }
        }
    }

    static String text(Element e) {
        if (e == null) {
            return null;
        }
        String s = e.getTextContent().strip();
        return s.isEmpty() ? null : s;
    }

    /** Identifier of the given scheme; masked ones (natural persons, "***9473**") count as absent. */
    private static String partyId(Element party, String scheme) {
        for (Element pid : children(party, "PartyIdentification")) {
            Element id = child(pid, "ID");
            if (id != null && scheme.equals(id.getAttribute("schemeName"))) {
                String v = text(id);
                return v == null || v.contains("*") ? null : v;
            }
        }
        return null;
    }

    private static BigDecimal amount(Element e) {
        String s = text(e);
        if (s == null) {
            return null;
        }
        try {
            BigDecimal d = new BigDecimal(s);
            return d.signum() > 0 ? d : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static Integer integer(String s) {
        try {
            return s == null ? null : Integer.valueOf(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static LocalDate date(String s) {
        if (s == null || s.length() < 10) {
            return null;
        }
        try {
            return LocalDate.parse(s.substring(0, 10));
        } catch (DateTimeException e) {
            return null;
        }
    }
}
