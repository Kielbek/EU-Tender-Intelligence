import { TranslocoService } from '@jsverse/transloco';
import { BillingInterval, PlanInfo } from '../../core/api/billing.service';
import { moneyMinor } from '../../core/format/format';

/** Plan limits as the lines of a plan card, straight from the limits the backend enforces. */
export function planFeatures(p: PlanInfo, transloco: TranslocoService): string[] {
  const t = (k: string, n?: number | null): string => transloco.translate('billing.feature.' + k, { n });
  const l = p.limits;
  return [
    l.seats === null ? t('seatsUnlimited') : t('seats', l.seats),
    t('savedSearches', l.savedSearchesPerUser),
    t('ai', l.aiAnalysesPerMonth),
    l.exportsPerMonth === null ? t('exportsUnlimited') : t('exports', l.exportsPerMonth),
    l.instantEmails ? t('instant') : t('digest'),
    t('market', l.marketHistoryMonths),
    t('competitors', l.watchedCompetitors),
  ];
}

/** Stripe price of the plan for the interval, formatted; null when Stripe has no such price. */
export function planPrice(
  p: PlanInfo,
  interval: BillingInterval,
  language: string,
  transloco: TranslocoService,
): { amount: string; per: string; note: string } | null {
  const price = p.prices.find((x) => x.interval === interval);
  if (!price) {
    return null;
  }
  return {
    amount: moneyMinor(price.unitAmount, price.currency, language),
    per: transloco.translate(price.interval === 'YEAR' ? 'billing.perYear' : 'billing.perMonth'),
    note: transloco.translate(price.taxBehavior === 'inclusive' ? 'billing.gross' : 'billing.netPlusVat'),
  };
}
