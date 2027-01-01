/**
 * Interface languages: the 24 official languages of the European Union, each with a complete translation file in
 * public/i18n. A language is added only together with its translation – never as an empty option.
 */
export const AVAILABLE_LANGUAGES = [
  'bg', 'cs', 'da', 'de', 'el', 'en', 'es', 'et', 'fi', 'fr', 'ga', 'hr',
  'hu', 'it', 'lt', 'lv', 'mt', 'nl', 'pl', 'pt', 'ro', 'sk', 'sl', 'sv',
] as const;
export type Language = (typeof AVAILABLE_LANGUAGES)[number];
export const DEFAULT_LANGUAGE: Language = 'pl';
export const LANGUAGE_STORAGE_KEY = 'eti.lang';

/** Each language under its own name, so a user finds it whatever language the interface is in. */
export const LANGUAGE_NAMES: Record<Language, string> = {
  bg: 'Български', cs: 'Čeština', da: 'Dansk', de: 'Deutsch', el: 'Ελληνικά', en: 'English', es: 'Español',
  et: 'Eesti', fi: 'Suomi', fr: 'Français', ga: 'Gaeilge', hr: 'Hrvatski', hu: 'Magyar', it: 'Italiano',
  lt: 'Lietuvių', lv: 'Latviešu', mt: 'Malti', nl: 'Nederlands', pl: 'Polski', pt: 'Português', ro: 'Română',
  sk: 'Slovenčina', sl: 'Slovenščina', sv: 'Svenska',
};

export function isLanguage(value: unknown): value is Language {
  return typeof value === 'string' && (AVAILABLE_LANGUAGES as readonly string[]).includes(value);
}

/** The browser's preferred interface language, if it is one of ours ("de-AT" → "de"). */
export function browserLanguage(languages: readonly string[]): Language | null {
  for (const l of languages) {
    const code = l.toLowerCase().split('-')[0];
    if (isLanguage(code)) {
      return code;
    }
  }
  return null;
}
