import { registerLocaleData } from '@angular/common';
import localeBg from '@angular/common/locales/bg';
import localeCs from '@angular/common/locales/cs';
import localeDa from '@angular/common/locales/da';
import localeDe from '@angular/common/locales/de';
import localeEl from '@angular/common/locales/el';
import localeEs from '@angular/common/locales/es';
import localeEt from '@angular/common/locales/et';
import localeFi from '@angular/common/locales/fi';
import localeFr from '@angular/common/locales/fr';
import localeGa from '@angular/common/locales/ga';
import localeHr from '@angular/common/locales/hr';
import localeHu from '@angular/common/locales/hu';
import localeIt from '@angular/common/locales/it';
import localeLt from '@angular/common/locales/lt';
import localeLv from '@angular/common/locales/lv';
import localeMt from '@angular/common/locales/mt';
import localeNl from '@angular/common/locales/nl';
import localePl from '@angular/common/locales/pl';
import localePt from '@angular/common/locales/pt-PT';
import localeRo from '@angular/common/locales/ro';
import localeSk from '@angular/common/locales/sk';
import localeSl from '@angular/common/locales/sl';
import localeSv from '@angular/common/locales/sv';

// Locale data for date/number/currency pipes. 'en' ships with Angular; every language in AVAILABLE_LANGUAGES is
// registered here (Portuguese as used in Portugal).
const LOCALES: [unknown, string][] = [
  [localeBg, 'bg'], [localeCs, 'cs'], [localeDa, 'da'], [localeDe, 'de'], [localeEl, 'el'], [localeEs, 'es'],
  [localeEt, 'et'], [localeFi, 'fi'], [localeFr, 'fr'], [localeGa, 'ga'], [localeHr, 'hr'], [localeHu, 'hu'],
  [localeIt, 'it'], [localeLt, 'lt'], [localeLv, 'lv'], [localeMt, 'mt'], [localeNl, 'nl'], [localePl, 'pl'],
  [localePt, 'pt'], [localeRo, 'ro'], [localeSk, 'sk'], [localeSl, 'sl'], [localeSv, 'sv'],
];
for (const [data, id] of LOCALES) {
  registerLocaleData(data, id);
}
