package eu.tenderintel.ingestion.boamp;

import java.util.Map;

/**
 * French departments → NUTS-3 (NUTS 2024: one NUTS-3 region per department; checked against the region names of the
 * GISCO import in V18). Used when a BOAMP notice names a single department but no NUTS code.
 */
final class FrenchDepartments {

    private static final Map<String, String> NUTS3 = Map.<String, String>ofEntries(
            Map.entry("75", "FR101"), Map.entry("77", "FR102"), Map.entry("78", "FR103"), Map.entry("91", "FR104"),
            Map.entry("92", "FR105"), Map.entry("93", "FR106"), Map.entry("94", "FR107"), Map.entry("95", "FR108"),
            Map.entry("18", "FRB01"), Map.entry("28", "FRB02"), Map.entry("36", "FRB03"), Map.entry("37", "FRB04"),
            Map.entry("41", "FRB05"), Map.entry("45", "FRB06"),
            Map.entry("21", "FRC11"), Map.entry("58", "FRC12"), Map.entry("71", "FRC13"), Map.entry("89", "FRC14"),
            Map.entry("25", "FRC21"), Map.entry("39", "FRC22"), Map.entry("70", "FRC23"), Map.entry("90", "FRC24"),
            Map.entry("14", "FRD11"), Map.entry("50", "FRD12"), Map.entry("61", "FRD13"), Map.entry("27", "FRD21"),
            Map.entry("76", "FRD22"),
            Map.entry("59", "FRE11"), Map.entry("62", "FRE12"), Map.entry("02", "FRE21"), Map.entry("60", "FRE22"),
            Map.entry("80", "FRE23"),
            Map.entry("67", "FRF11"), Map.entry("68", "FRF12"), Map.entry("08", "FRF21"), Map.entry("10", "FRF22"),
            Map.entry("51", "FRF23"), Map.entry("52", "FRF24"), Map.entry("54", "FRF31"), Map.entry("55", "FRF32"),
            Map.entry("57", "FRF33"), Map.entry("88", "FRF34"),
            Map.entry("44", "FRG01"), Map.entry("49", "FRG02"), Map.entry("53", "FRG03"), Map.entry("72", "FRG04"),
            Map.entry("85", "FRG05"),
            Map.entry("22", "FRH01"), Map.entry("29", "FRH02"), Map.entry("35", "FRH03"), Map.entry("56", "FRH04"),
            Map.entry("24", "FRI11"), Map.entry("33", "FRI12"), Map.entry("40", "FRI13"), Map.entry("47", "FRI14"),
            Map.entry("64", "FRI15"), Map.entry("19", "FRI21"), Map.entry("23", "FRI22"), Map.entry("87", "FRI23"),
            Map.entry("16", "FRI31"), Map.entry("17", "FRI32"), Map.entry("79", "FRI33"), Map.entry("86", "FRI34"),
            Map.entry("11", "FRJ11"), Map.entry("30", "FRJ12"), Map.entry("34", "FRJ13"), Map.entry("48", "FRJ14"),
            Map.entry("66", "FRJ15"), Map.entry("09", "FRJ21"), Map.entry("12", "FRJ22"), Map.entry("31", "FRJ23"),
            Map.entry("32", "FRJ24"), Map.entry("46", "FRJ25"), Map.entry("65", "FRJ26"), Map.entry("81", "FRJ27"),
            Map.entry("82", "FRJ28"),
            Map.entry("03", "FRK11"), Map.entry("15", "FRK12"), Map.entry("43", "FRK13"), Map.entry("63", "FRK14"),
            Map.entry("01", "FRK21"), Map.entry("07", "FRK22"), Map.entry("26", "FRK23"), Map.entry("38", "FRK24"),
            Map.entry("42", "FRK25"), Map.entry("69", "FRK26"), Map.entry("73", "FRK27"), Map.entry("74", "FRK28"),
            Map.entry("04", "FRL01"), Map.entry("05", "FRL02"), Map.entry("06", "FRL03"), Map.entry("13", "FRL04"),
            Map.entry("83", "FRL05"), Map.entry("84", "FRL06"),
            Map.entry("2A", "FRM01"), Map.entry("2B", "FRM02"),
            Map.entry("971", "FRY10"), Map.entry("972", "FRY20"), Map.entry("973", "FRY30"), Map.entry("974", "FRY40"),
            Map.entry("976", "FRY50"));

    private FrenchDepartments() {
    }

    /** NUTS-3 of a department code ("44", "2A", "974"), or null if unknown. */
    static String nuts3(String department) {
        if (department == null) {
            return null;
        }
        String d = department.strip().toUpperCase(java.util.Locale.ROOT);
        if (d.length() == 1) {
            d = "0" + d;
        }
        return NUTS3.get(d);
    }

    static boolean isNuts3(String code) {
        return NUTS3.containsValue(code);
    }
}
