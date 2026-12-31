import { Component, input } from '@angular/core';

export type EmptyIcon = 'search' | 'star' | 'target' | 'bell' | 'bookmark' | 'users' | 'mail' | 'history' | 'file'
  | 'briefcase' | 'award' | 'trophy' | 'calendar';

/**
 * Empty state: a quiet line illustration of its own for each topic (a magnifier over an empty list, a bell, a
 * calendar, a podium…), a title, an optional explanation and the next action (projected). All scenes share one
 * family: the same canvas, ground shadow, 1.5 px hairlines, white / light-grey fills and a single accent element,
 * drawn with the design tokens only. {@code compact} for empty panels inside cards.
 */
@Component({
  selector: 'eti-empty-state',
  host: { class: 'block' },
  template: `
    <div class="flex flex-col items-center text-center" [class]="compact() ? 'px-4 py-6' : 'px-6 py-10 sm:py-12'">
      <svg viewBox="0 0 168 120" fill="none" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"
           [class]="compact() ? 'h-[84px] w-[118px]' : 'h-[120px] w-[168px]'">
        <!-- shared ground and two quiet dots -->
        <ellipse cx="84" cy="108" rx="58" ry="5" class="fill-track" />
        <circle cx="16" cy="36" r="3" class="fill-border-strong" />
        <circle cx="154" cy="24" r="2" class="fill-border-strong" />
        @switch (icon()) {
          @case ('search') {
            <rect x="34" y="16" width="78" height="86" rx="9" class="fill-surface stroke-border-strong" stroke-width="1.5" />
            <rect x="46" y="30" width="38" height="6" rx="3" class="fill-border-strong" />
            <rect x="46" y="46" width="52" height="5" rx="2.5" class="fill-track" />
            <rect x="46" y="57" width="42" height="5" rx="2.5" class="fill-track" />
            <rect x="46" y="68" width="48" height="5" rx="2.5" class="fill-track" />
            <circle cx="114" cy="72" r="20" class="fill-surface stroke-accent" stroke-width="3" />
            <circle cx="114" cy="72" r="13" class="fill-accent-soft" />
            <path d="M128.5 86.5 140 98" class="stroke-accent" stroke-width="5" />
            <path d="M109 67l10 10M119 67l-10 10" class="stroke-accent" stroke-width="2" />
          }
          @case ('star') {
            <rect x="26" y="20" width="100" height="76" rx="10" class="fill-surface stroke-border-strong" stroke-width="1.5" />
            <rect x="38" y="34" width="34" height="6" rx="3" class="fill-border-strong" />
            <rect x="38" y="48" width="40" height="5" rx="2.5" class="fill-track" />
            <rect x="38" y="59" width="30" height="5" rx="2.5" class="fill-track" />
            <rect x="38" y="76" width="22" height="9" rx="4.5" class="fill-track" />
            <circle cx="106" cy="68" r="27" class="fill-accent-soft stroke-surface" stroke-width="4" />
            <path d="M106.0 49.0 L111.3 62.7 L126.0 63.5 L114.6 72.8 L118.3 87.0 L106.0 79.0 L93.7 87.0 L97.4 72.8 L86.0 63.5 L100.7 62.7 Z"
                  class="fill-surface stroke-accent" stroke-width="2" />
          }
          @case ('target') {
            <circle cx="80" cy="60" r="38" class="fill-surface stroke-border-strong" stroke-width="1.5" />
            <circle cx="80" cy="60" r="26" class="fill-track" />
            <circle cx="80" cy="60" r="14" class="fill-accent-soft stroke-accent" stroke-width="2" />
            <circle cx="80" cy="60" r="4" class="fill-accent" />
            <path d="M126 18 86 56" class="stroke-accent" stroke-width="2.5" />
            <path d="M126 18l9-2M126 18l2-9" class="stroke-accent" stroke-width="2.5" />
          }
          @case ('bell') {
            <path d="M84 26a3 3 0 1 1 0 .1" class="stroke-border-strong" stroke-width="3" />
            <path d="M62 74V56a22 22 0 0 1 44 0v18l7 9H55z" class="fill-surface stroke-border-strong" stroke-width="1.5" />
            <path d="M70 56a14 14 0 0 1 14-14" class="stroke-track" stroke-width="3" />
            <circle cx="84" cy="90" r="6" class="fill-accent" />
            <path d="M46 44q-8 12 0 24M118 44q8 12 0 24" class="stroke-accent" stroke-width="2" />
            <path d="M36 38q-11 18 0 36M128 38q11 18 0 36" class="stroke-accent-soft" stroke-width="2" />
          }
          @case ('bookmark') {
            <rect x="26" y="24" width="96" height="72" rx="10" class="fill-surface stroke-border-strong" stroke-width="1.5" />
            <path d="M40 44h66M40 60h66M40 76h66" class="stroke-track" stroke-width="4" />
            <circle cx="62" cy="44" r="5.5" class="fill-surface stroke-accent" stroke-width="2" />
            <circle cx="92" cy="60" r="5.5" class="fill-surface stroke-accent" stroke-width="2" />
            <circle cx="52" cy="76" r="5.5" class="fill-surface stroke-accent" stroke-width="2" />
            <path d="M112 12h24v44l-12-9-12 9z" class="fill-accent-soft stroke-accent" stroke-width="2" />
          }
          @case ('users') {
            <circle cx="106" cy="44" r="13" class="fill-track" />
            <path d="M82 92a24 24 0 0 1 48 0z" class="fill-track" />
            <circle cx="72" cy="48" r="15" class="fill-surface stroke-border-strong" stroke-width="1.5" />
            <path d="M42 100a30 30 0 0 1 60 0z" class="fill-surface stroke-border-strong" stroke-width="1.5" />
            <circle cx="126" cy="82" r="15" class="fill-accent-soft stroke-surface" stroke-width="4" />
            <path d="M126 75v14M119 82h14" class="stroke-accent" stroke-width="2.5" />
          }
          @case ('mail') {
            <rect x="48" y="16" width="72" height="56" rx="6" class="fill-surface stroke-border-strong" stroke-width="1.5" />
            <rect x="60" y="28" width="34" height="6" rx="3" class="fill-border-strong" />
            <rect x="60" y="40" width="46" height="5" rx="2.5" class="fill-track" />
            <rect x="36" y="44" width="96" height="58" rx="8" class="fill-surface stroke-border-strong" stroke-width="1.5" />
            <path d="M38 48l46 30 46-30" class="stroke-border-strong" stroke-width="1.5" />
            <circle cx="84" cy="78" r="7" class="fill-accent-soft stroke-accent" stroke-width="2" />
          }
          @case ('history') {
            <path d="M50 22v78" class="stroke-track" stroke-width="3" />
            <circle cx="50" cy="32" r="6" class="fill-accent-soft stroke-accent" stroke-width="2" />
            <circle cx="50" cy="60" r="6" class="fill-surface stroke-border-strong" stroke-width="1.5" />
            <circle cx="50" cy="88" r="6" class="fill-surface stroke-border-strong" stroke-width="1.5" />
            <rect x="64" y="22" width="74" height="20" rx="6" class="fill-surface stroke-border-strong" stroke-width="1.5" />
            <rect x="72" y="29.5" width="40" height="5" rx="2.5" class="fill-border-strong" />
            <rect x="64" y="50" width="64" height="20" rx="6" class="fill-surface stroke-border" stroke-width="1.5" />
            <rect x="72" y="57.5" width="32" height="5" rx="2.5" class="fill-track" />
            <rect x="64" y="78" width="54" height="20" rx="6" class="fill-track" />
          }
          @case ('file') {
            <path d="M48 12h72v82l-9 6-9-6-9 6-9-6-9 6-9-6-9 6-9-6z" class="fill-surface stroke-border-strong" stroke-width="1.5" />
            <rect x="60" y="26" width="30" height="6" rx="3" class="fill-border-strong" />
            <rect x="60" y="44" width="30" height="5" rx="2.5" class="fill-track" />
            <rect x="96" y="44" width="12" height="5" rx="2.5" class="fill-border-strong" />
            <rect x="60" y="56" width="24" height="5" rx="2.5" class="fill-track" />
            <rect x="96" y="56" width="12" height="5" rx="2.5" class="fill-border-strong" />
            <path d="M60 72h48" class="stroke-track" stroke-width="2" />
            <circle cx="120" cy="82" r="16" class="fill-accent-soft stroke-surface" stroke-width="4" />
            <path d="M113 82l5 5 9-10" class="stroke-accent" stroke-width="2.5" />
          }
          @case ('briefcase') {
            <path d="M68 40v-7a7 7 0 0 1 7-7h18a7 7 0 0 1 7 7v7" class="stroke-border-strong" stroke-width="3" />
            <rect x="36" y="40" width="96" height="62" rx="10" class="fill-surface stroke-border-strong" stroke-width="1.5" />
            <path d="M36 64h96" class="stroke-track" stroke-width="2" />
            <rect x="75" y="57" width="18" height="14" rx="3" class="fill-accent-soft stroke-accent" stroke-width="2" />
          }
          @case ('award') {
            <rect x="24" y="20" width="106" height="74" rx="8" class="fill-surface stroke-border-strong" stroke-width="1.5" />
            <rect x="31" y="27" width="92" height="60" rx="5" class="stroke-track" stroke-width="1.5" />
            <rect x="50" y="38" width="54" height="6" rx="3" class="fill-border-strong" />
            <rect x="44" y="51" width="66" height="4.5" rx="2.25" class="fill-track" />
            <rect x="54" y="61" width="46" height="4.5" rx="2.25" class="fill-track" />
            <path d="M116 90l-6 20 9-5 4 8 5-19" class="fill-accent-soft stroke-accent" stroke-width="1.5" />
            <circle cx="122" cy="84" r="15" class="fill-accent-soft stroke-accent" stroke-width="2" />
            <circle cx="122" cy="84" r="8" class="stroke-accent" stroke-width="1.5" />
          }
          @case ('trophy') {
            <rect x="28" y="72" width="38" height="30" rx="4" class="fill-surface stroke-border-strong" stroke-width="1.5" />
            <rect x="102" y="80" width="38" height="22" rx="4" class="fill-surface stroke-border-strong" stroke-width="1.5" />
            <rect x="65" y="58" width="38" height="44" rx="4" class="fill-accent-soft stroke-accent" stroke-width="1.5" />
            <path d="M72 22h24v10a12 12 0 0 1-24 0z" class="fill-surface stroke-accent" stroke-width="2" />
            <path d="M72 26h-5a5 5 0 0 0 5 8M96 26h5a5 5 0 0 1-5 8" class="stroke-accent" stroke-width="2" />
            <path d="M84 44v6" class="stroke-accent" stroke-width="3" />
            <rect x="77" y="50" width="14" height="4" rx="2" class="fill-accent" />
          }
          @case ('calendar') {
            <rect x="34" y="24" width="84" height="76" rx="10" class="fill-surface stroke-border-strong" stroke-width="1.5" />
            <path d="M34 34a10 10 0 0 1 10-10h64a10 10 0 0 1 10 10v8H34z" class="fill-track" />
            <path d="M56 16v14M96 16v14" class="stroke-border-strong" stroke-width="4" />
            <rect x="46" y="52" width="12" height="10" rx="2.5" class="fill-track" />
            <rect x="64" y="52" width="12" height="10" rx="2.5" class="fill-track" />
            <rect x="82" y="52" width="12" height="10" rx="2.5" class="fill-accent-soft stroke-accent" stroke-width="1.5" />
            <rect x="46" y="70" width="12" height="10" rx="2.5" class="fill-track" />
            <rect x="64" y="70" width="12" height="10" rx="2.5" class="fill-track" />
            <circle cx="120" cy="82" r="18" class="fill-surface stroke-accent" stroke-width="2.5" />
            <path d="M120 72v10l7 5" class="stroke-accent" stroke-width="2.5" />
          }
        }
      </svg>
      <p class="font-semibold text-ink" [class]="compact() ? 'mt-3 text-[13.5px]' : 'mt-5 text-[15px]'">{{ title() }}</p>
      @if (text()) {
        <p class="mx-auto mt-1 max-w-md leading-relaxed text-ink-muted" [class]="compact() ? 'text-[12.5px]' : 'text-[13px]'">{{ text() }}</p>
      }
      <div class="mt-4 flex flex-wrap justify-center gap-2 empty:hidden"><ng-content /></div>
    </div>
  `,
})
export class EmptyStateComponent {
  readonly icon = input.required<EmptyIcon>();
  readonly title = input.required<string>();
  readonly text = input<string | null>(null);
  readonly compact = input(false);
}
