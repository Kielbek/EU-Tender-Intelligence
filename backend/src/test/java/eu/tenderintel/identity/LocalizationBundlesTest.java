package eu.tenderintel.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.MessageFormat;
import java.util.Locale;
import java.util.Properties;
import org.junit.jupiter.api.Test;

class LocalizationBundlesTest {

    private static Properties load(String name) throws Exception {
        Properties p = new Properties();
        try (var in = LocalizationBundlesTest.class.getResourceAsStream("/" + name)) {
            assertThat(in).as(name).isNotNull();
            p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        return p;
    }

    @Test
    void everyEuLanguageHasACompleteBundleThatFormats() throws Exception {
        Properties en = load("messages_en.properties");
        assertThat(load("messages.properties").stringPropertyNames()).isEqualTo(en.stringPropertyNames());
        for (String lang : SupportedLocales.EU_LANGUAGES) {
            Properties p = load("messages_" + lang + ".properties");
            assertThat(p.stringPropertyNames()).as(lang).isEqualTo(en.stringPropertyNames());
            for (String key : p.stringPropertyNames()) {
                String formatted = new MessageFormat(p.getProperty(key), Locale.forLanguageTag(lang))
                        .format(new Object[] {"A0", "A1", "A2"});
                if (en.getProperty(key).contains("{0}")) {
                    assertThat(formatted).as(lang + " " + key).contains("A0");
                }
                assertThat(formatted).as(lang + " " + key).doesNotContain("{");
            }
        }
    }

    @Test
    void resolvesLanguagesWithEnglishFallback() {
        assertThat(SupportedLocales.resolve("DE")).isEqualTo("de");
        assertThat(SupportedLocales.resolve("ru")).isEqualTo("en");
        assertThat(SupportedLocales.resolve(null)).isEqualTo("en");
        assertThat(SupportedLocales.englishName("mt")).isEqualTo("Maltese");
        assertThat(SupportedLocales.englishName("xx")).isEqualTo("English");
    }
}
