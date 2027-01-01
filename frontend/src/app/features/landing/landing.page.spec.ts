import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { PlansResponse } from '../../core/api/billing.service';
import { translocoTesting } from '../../testing/transloco-testing';
import { LandingPage } from './landing.page';

const limits = { seats: 1, savedSearchesPerUser: 3, aiAnalysesPerMonth: 2, exportsPerMonth: 3, instantEmails: false,
  marketHistoryMonths: 3, watchedCompetitors: 1 };
const plans = (configured: boolean): PlansResponse => ({
  configured,
  plans: [
    { code: 'FREE', purchasable: false, limits, prices: [] },
    { code: 'STARTER', purchasable: configured, limits: { ...limits, seats: 3, instantEmails: true },
      prices: configured ? [{ interval: 'MONTH', unitAmount: 24900, currency: 'pln', taxBehavior: 'exclusive' }] : [] },
    { code: 'ENTERPRISE', purchasable: false, limits, prices: [] },
  ],
});

function setup(p: PlansResponse, coverage: unknown) {
  TestBed.configureTestingModule({
    imports: [LandingPage, translocoTesting()],
    providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting()],
  });
  const fixture = TestBed.createComponent(LandingPage);
  const http = TestBed.inject(HttpTestingController);
  fixture.detectChanges();
  const cov = http.expectOne('/api/v1/system/coverage');
  if (coverage) {
    cov.flush(coverage);
  } else {
    cov.flush(null, { status: 503, statusText: 'Unavailable' });
  }
  http.expectOne('/api/v1/billing/plans').flush(p);
  fixture.detectChanges();
  return { fixture, el: fixture.nativeElement as HTMLElement };
}

describe('LandingPage', () => {
  it('shows live coverage, connected sources and plan limits from the API', () => {
    const { el } = setup(plans(true), { openTenders: 8407, countries: 38, sources: ['TED', 'PL_EZAMOWIENIA'],
      lastImportAt: '2027-01-01T21:20:00Z' });
    expect(el.textContent).toContain('8407');
    expect(el.textContent).toContain('38');
    expect(el.textContent).toContain('TED – Tenders Electronic Daily');
    expect(el.textContent).toContain('249,00');
    // Enterprise is agreed individually, so it has no card.
    expect([...el.querySelectorAll('#pricing article h3')].map((h) => h.textContent!.trim())).toEqual(['Free', 'Starter']);
    expect(el.textContent).toContain('Użytkownicy: 3');
  });

  it('says so when figures or prices are not available instead of inventing them', () => {
    const { el } = setup(plans(false), null);
    expect(el.textContent).toContain('Dane o zasięgu są chwilowo niedostępne');
    expect(el.textContent).toContain('Ceny planów płatnych pojawią się tutaj');
    expect(el.querySelector('#sources ul')).toBeNull();
  });

  it('opens one FAQ answer at a time', () => {
    const { fixture, el } = setup(plans(false), null);
    const questions = el.querySelectorAll<HTMLButtonElement>('#faq button');
    expect(questions[0].getAttribute('aria-expanded')).toBe('true');
    questions[1].click();
    fixture.detectChanges();
    expect(questions[0].getAttribute('aria-expanded')).toBe('false');
    expect(questions[1].getAttribute('aria-expanded')).toBe('true');
    expect(el.querySelector<HTMLElement>('#faq-a-2')!.hidden).toBe(false);
  });
});
