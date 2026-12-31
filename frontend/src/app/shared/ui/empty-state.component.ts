import { Component, input } from '@angular/core';
import {
  LucideAward, LucideBell, LucideBookmark, LucideBriefcase, LucideCalendarClock, LucideFileText, LucideHistory,
  LucideMail, LucideSearchX, LucideStar, LucideTarget, LucideTrophy, LucideUsers,
} from '@lucide/angular';

export type EmptyIcon = 'search' | 'star' | 'target' | 'bell' | 'bookmark' | 'users' | 'mail' | 'history' | 'file'
  | 'briefcase' | 'award' | 'trophy' | 'calendar';

/**
 * Empty state: a quiet line illustration (a stacked document card with a round badge carrying the motif's icon), a
 * title, an optional explanation and the next action (projected). Drawn in the design tokens only, so it fits the
 * light UI; {@code compact} for empty panels inside cards.
 */
@Component({
  selector: 'eti-empty-state',
  imports: [LucideAward, LucideBell, LucideBookmark, LucideBriefcase, LucideCalendarClock, LucideFileText, LucideHistory,
    LucideMail, LucideSearchX, LucideStar, LucideTarget, LucideTrophy, LucideUsers],
  host: { class: 'block' },
  template: `
    <div class="flex flex-col items-center text-center" [class]="compact() ? 'px-4 py-6' : 'px-6 py-10 sm:py-12'">
      <div class="relative" [class]="compact() ? 'h-[84px] w-[118px]' : 'h-[120px] w-[168px]'" aria-hidden="true">
        <svg viewBox="0 0 168 120" class="size-full" fill="none">
          <rect x="46" y="8" width="96" height="70" rx="10" class="fill-surface stroke-border" stroke-width="1.5" />
          <rect x="28" y="25" width="104" height="78" rx="11" class="fill-track" />
          <rect x="28" y="22" width="104" height="78" rx="11" class="fill-surface stroke-border-strong" stroke-width="1.5" />
          <rect x="42" y="38" width="40" height="7" rx="3.5" class="fill-border-strong" />
          <rect x="42" y="54" width="64" height="5" rx="2.5" class="fill-track" />
          <rect x="42" y="65" width="50" height="5" rx="2.5" class="fill-track" />
          <rect x="42" y="76" width="58" height="5" rx="2.5" class="fill-track" />
          <circle cx="128" cy="84" r="23" class="fill-accent-soft stroke-surface" stroke-width="4" />
          <circle cx="18" cy="34" r="3" class="fill-border-strong" />
          <circle cx="152" cy="22" r="2" class="fill-border-strong" />
        </svg>
        <span class="absolute flex items-center justify-center text-accent"
              [class]="compact() ? 'top-[44px] left-[75px] size-[30px]' : 'top-[67px] left-[111px] size-[34px]'">
          @switch (icon()) {
            @case ('search') { <svg lucideSearchX class="size-[18px]"></svg> }
            @case ('star') { <svg lucideStar class="size-[18px]"></svg> }
            @case ('target') { <svg lucideTarget class="size-[18px]"></svg> }
            @case ('bell') { <svg lucideBell class="size-[18px]"></svg> }
            @case ('bookmark') { <svg lucideBookmark class="size-[18px]"></svg> }
            @case ('users') { <svg lucideUsers class="size-[18px]"></svg> }
            @case ('mail') { <svg lucideMail class="size-[18px]"></svg> }
            @case ('history') { <svg lucideHistory class="size-[18px]"></svg> }
            @case ('file') { <svg lucideFileText class="size-[18px]"></svg> }
            @case ('briefcase') { <svg lucideBriefcase class="size-[18px]"></svg> }
            @case ('award') { <svg lucideAward class="size-[18px]"></svg> }
            @case ('trophy') { <svg lucideTrophy class="size-[18px]"></svg> }
            @case ('calendar') { <svg lucideCalendarClock class="size-[18px]"></svg> }
          }
        </span>
      </div>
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
