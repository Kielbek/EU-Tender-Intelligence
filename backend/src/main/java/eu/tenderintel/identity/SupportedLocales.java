package eu.tenderintel.identity;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class SupportedLocales {

    public static final Set<String> EU_LANGUAGES = Set.of("bg", "cs", "da", "de", "el", "en", "es", "et", "fi", "fr",
            "ga", "hr", "hu", "it", "lt", "lv", "mt", "nl", "pl", "pt", "ro", "sk", "sl", "sv");

    private static final Map<String, String> ENGLISH_NAMES = Map.ofEntries(Map.entry("bg", "Bulgarian"),
            Map.entry("cs", "Czech"), Map.entry("da", "Danish"), Map.entry("de", "German"), Map.entry("el", "Greek"),
            Map.entry("en", "English"), Map.entry("es", "Spanish"), Map.entry("et", "Estonian"),
            Map.entry("fi", "Finnish"), Map.entry("fr", "French"), Map.entry("ga", "Irish"),
            Map.entry("hr", "Croatian"), Map.entry("hu", "Hungarian"), Map.entry("it", "Italian"),
            Map.entry("lt", "Lithuanian"), Map.entry("lv", "Latvian"), Map.entry("mt", "Maltese"),
            Map.entry("nl", "Dutch"), Map.entry("pl", "Polish"), Map.entry("pt", "Portuguese"),
            Map.entry("ro", "Romanian"), Map.entry("sk", "Slovak"), Map.entry("sl", "Slovenian"),
            Map.entry("sv", "Swedish"));

    private SupportedLocales() {
    }

    /** The requested interface language if it is one of the 24 official EU languages, otherwise English. */
    public static String resolve(String requested) {
        if (requested == null) {
            return "en";
        }
        String code = requested.trim().toLowerCase(Locale.ROOT);
        return EU_LANGUAGES.contains(code) ? code : "en";
    }

    /** English name of a supported language (used in the AI prompt); English for anything unsupported. */
    public static String englishName(String code) {
        return ENGLISH_NAMES.get(resolve(code));
    }
}
