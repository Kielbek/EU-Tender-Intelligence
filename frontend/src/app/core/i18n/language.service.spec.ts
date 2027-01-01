import { TestBed } from '@angular/core/testing';
import { TranslocoService } from '@jsverse/transloco';
import { translocoTesting } from '../../testing/transloco-testing';
import { LanguageService } from './language.service';
import { LANGUAGE_STORAGE_KEY, browserLanguage } from './languages';

function browserLanguages(langs: string[]): void {
  vi.spyOn(navigator, 'languages', 'get').mockReturnValue(langs);
}

describe('LanguageService', () => {
  afterEach(() => vi.restoreAllMocks());

  beforeEach(() => {
    localStorage.clear();
    TestBed.configureTestingModule({ imports: [translocoTesting()] });
  });

  it('defaults to Polish when the browser language is not available', () => {
    browserLanguages(['ja-JP', 'zh']);
    const service = TestBed.inject(LanguageService);
    service.init();
    expect(service.current()).toBe('pl');
    expect(document.documentElement.lang).toBe('pl');
  });

  it('follows the browser language when nothing is stored', () => {
    browserLanguages(['de-AT', 'en']);
    const service = TestBed.inject(LanguageService);
    service.init();
    expect(service.current()).toBe('de');
    expect(browserLanguage(['pt-BR'])).toBe('pt');
    expect(browserLanguage(['xx'])).toBeNull();
  });

  it('restores a stored language and ignores unsupported values', () => {
    browserLanguages(['ja']);
    localStorage.setItem(LANGUAGE_STORAGE_KEY, 'en');
    const service = TestBed.inject(LanguageService);
    service.init();
    expect(service.current()).toBe('en');

    localStorage.setItem(LANGUAGE_STORAGE_KEY, 'xx');
    service.init();
    expect(service.current()).toBe('pl');
  });

  it('switches Transloco and persists the choice', () => {
    const service = TestBed.inject(LanguageService);
    service.use('en');
    expect(TestBed.inject(TranslocoService).getActiveLang()).toBe('en');
    expect(localStorage.getItem(LANGUAGE_STORAGE_KEY)).toBe('en');
  });
});
