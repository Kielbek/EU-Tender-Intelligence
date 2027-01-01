import { Component, computed, input } from '@angular/core';
import { LucideArrowDown, LucideArrowUp } from '@lucide/angular';

/**
 * KPI card: title, one-line explanation, large figure and either the change vs the previous period or a short hint.
 * Compact on phones (two tiles per row): the explanation is hidden there and the figure is smaller.
 */
@Component({
  selector: 'eti-stat-tile',
  imports: [LucideArrowUp, LucideArrowDown],
  host: { class: 'block h-full min-w-0' },
  template: `
    <div class="eti-card flex h-full flex-col p-3 transition-[box-shadow,border-color] duration-200 group-hover:border-border-strong group-hover:shadow-lift sm:px-[22px] sm:py-5">
      <div class="flex flex-col gap-2 sm:flex-row sm:items-center sm:gap-3">
        <ng-content />
        <p class="text-[13px] leading-snug font-semibold text-ink sm:text-sm">{{ label() }}</p>
      </div>
      @if (description()) {
        <p class="mt-2 hidden text-[12.5px] leading-relaxed text-ink-muted sm:block">{{ description() }}</p>
      }
      <div class="mt-auto pt-4 sm:pt-6">
        <p class="eti-kpi break-words !text-[clamp(18px,5.6vw,26px)] sm:!text-[32px]">{{ value() }}</p>
        @if (trend() !== null) {
          <p class="mt-2 flex flex-wrap items-center gap-x-1 text-[12px] text-ink-muted sm:mt-2.5 sm:text-[13px]">
            <span class="inline-flex items-center gap-0.5 rounded-full px-1.5 py-0.5 font-semibold"
                  [class.text-success]="trend()! >= 0" [class.bg-success-soft]="trend()! >= 0"
                  [class.text-danger]="trend()! < 0" [class.bg-danger-soft]="trend()! < 0">
              @if (trend()! >= 0) {
                <svg lucideArrowUp class="size-3.5" aria-hidden="true"></svg>
              } @else {
                <svg lucideArrowDown class="size-3.5" aria-hidden="true"></svg>
              }
              {{ trendText() }}
            </span>
            {{ trendLabel() }}
          </p>
        } @else if (hint()) {
          <p class="mt-2 text-[12px] text-ink-muted sm:mt-2.5 sm:text-[13px]">{{ hint() }}</p>
        }
      </div>
    </div>
  `,
})
export class StatTileComponent {
  readonly label = input.required<string>();
  readonly value = input.required<string>();
  readonly description = input<string | null>(null);
  readonly hint = input<string | null>(null);
  /** Relative change in percent (e.g. 12.5 = +12.5 %); null hides the line. */
  readonly trend = input<number | null>(null);
  readonly trendLabel = input('');
  readonly locale = input('pl');

  protected readonly trendText = computed(() => {
    const t = Math.abs(this.trend() ?? 0);
    return `${t.toLocaleString(this.locale(), { maximumFractionDigits: 1 })}%`;
  });
}
