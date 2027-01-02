import { Component, computed, input } from '@angular/core';
import { LucideArrowDown, LucideArrowUp } from '@lucide/angular';

/** Dashboard metric with a trend or supporting detail. */
@Component({
  selector: 'eti-stat-tile',
  imports: [LucideArrowUp, LucideArrowDown],
  host: { class: 'block h-full min-w-0' },
  template: `
    <div class="flex h-full flex-col px-4 py-4 max-sm:px-3 max-sm:py-3 group-hover:bg-subtle sm:px-5">
      <p class="text-[13px] leading-snug font-medium text-ink-soft group-hover:text-accent" [title]="description()">
        <span class="max-sm:sr-only">{{ label() }}</span>
        <span class="sm:hidden" aria-hidden="true">{{ compactLabel() }}</span>
      </p>
      @if (description()) {
        <span class="sr-only">{{ description() }}</span>
      }
      <div class="mt-auto pt-2 max-sm:flex max-sm:flex-wrap max-sm:items-center max-sm:gap-x-2 max-sm:pt-1">
        <p class="eti-kpi break-words !text-[clamp(22px,6.6vw,28px)] sm:!text-[32px]">{{ value() }}</p>
        @if (trend() !== null) {
          <p class="mt-1 flex flex-wrap items-center gap-x-1 text-[12px] text-ink-muted">
            <span class="inline-flex items-center gap-0.5 font-semibold"
                  [class.text-success]="trend()! >= 0"
                  [class.text-danger]="trend()! < 0">
              @if (trend()! >= 0) {
                <svg lucideArrowUp class="size-3.5" aria-hidden="true"></svg>
              } @else {
                <svg lucideArrowDown class="size-3.5" aria-hidden="true"></svg>
              }
              {{ trendText() }}
            </span>
            <span class="max-sm:sr-only">{{ trendLabel() }}</span>
          </p>
        } @else if (hint()) {
          <p class="mt-1 text-[12px] text-ink-muted max-sm:sr-only">{{ hint() }}</p>
        }
      </div>
    </div>
  `,
})
export class StatTileComponent {
  readonly compactLabel = input.required<string>();
  readonly label = input.required<string>();
  readonly value = input.required<string>();
  readonly description = input<string | null>(null);
  readonly hint = input<string | null>(null);
  /** Dashboard metric with a trend or supporting detail. */
  readonly trend = input<number | null>(null);
  readonly trendLabel = input('');
  readonly locale = input('pl');

  protected readonly trendText = computed(() => {
    const t = Math.abs(this.trend() ?? 0);
    return `${t.toLocaleString(this.locale(), { maximumFractionDigits: 1 })}%`;
  });
}
