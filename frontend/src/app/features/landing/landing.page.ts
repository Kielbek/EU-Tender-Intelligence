import { HttpClient } from '@angular/common/http';
import { Component, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { TranslocoPipe, TranslocoService } from '@jsverse/transloco';
import {
  LucideArrowRight,
  LucideBell,
  LucideChartColumn,
  LucideCheck,
  LucideChevronDown,
  LucideFileSearch,
  LucideLandmark,
  LucideSearch,
  LucideShieldCheck,
  LucideTarget,
  LucideUsers,
} from '@lucide/angular';
import { catchError, of } from 'rxjs';
import { BillingService, PlanInfo, PlansResponse } from '../../core/api/billing.service';
import { intlLocale } from '../../core/format/format';
import { FORMAT_PIPES } from '../../core/format/format.pipes';
import { LanguageService } from '../../core/i18n/language.service';
import { LanguageSwitcherComponent } from '../../core/layout/language-switcher.component';
import { planFeatures, planPrice } from '../billing/plan-display';

interface Coverage {
  openTenders: number;
  countries: number;
  sources: string[];
  lastImportAt: string | null;
}

/**
 * Public front page for visitors who are not signed in. Every figure on it is live (coverage counted from the
 * database, plan limits and Stripe prices from the billing API); nothing here is a testimonial or a made-up number.
 */
@Component({
  selector: 'eti-landing-page',
  imports: [
    RouterLink,
    TranslocoPipe,
    ...FORMAT_PIPES,
    LanguageSwitcherComponent,
    LucideArrowRight,
    LucideBell,
    LucideChartColumn,
    LucideCheck,
    LucideChevronDown,
    LucideFileSearch,
    LucideLandmark,
    LucideSearch,
    LucideShieldCheck,
    LucideTarget,
    LucideUsers,
  ],
  templateUrl: './landing.page.html',
})
export class LandingPage {
  private readonly http = inject(HttpClient);
  private readonly billing = inject(BillingService);
  private readonly transloco = inject(TranslocoService);
  private readonly language = inject(LanguageService);
  private readonly translations = toSignal(this.transloco.selectTranslation(), { initialValue: {} });

  protected readonly lang = this.language.current;
  protected readonly year = new Date().getFullYear();
  protected readonly features = ['search', 'match', 'ai', 'market', 'alerts', 'team'] as const;
  protected readonly faq = [1, 2, 3, 4, 5, 6] as const;

  protected readonly coverage = toSignal(
    this.http.get<Coverage>('/api/v1/system/coverage').pipe(catchError(() => of(null))),
    { initialValue: null },
  );
  protected readonly plans = toSignal(
    this.billing.plans().pipe(catchError(() => of(null as PlansResponse | null))),
    { initialValue: null },
  );
  protected readonly visiblePlans = computed(() => (this.plans()?.plans ?? []).filter((p) => p.code !== 'ENTERPRISE'));
  protected readonly openFaq = signal<number | null>(1);

  protected planFeatures(p: PlanInfo): string[] {
    this.translations();
    return planFeatures(p, this.transloco);
  }

  protected price(p: PlanInfo): { amount: string; per: string; note: string } | null {
    this.translations();
    return planPrice(p, 'MONTH', this.language.current(), this.transloco);
  }

  protected num(n: number): string {
    return new Intl.NumberFormat(intlLocale(this.language.current())).format(n);
  }

  protected toggleFaq(i: number): void {
    this.openFaq.update((v) => (v === i ? null : i));
  }
}
