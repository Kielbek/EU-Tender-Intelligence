import { Component, computed, input } from '@angular/core';

export type BadgeTone = 'neutral' | 'success' | 'warning' | 'danger' | 'info';

const TONES: Record<BadgeTone, string> = {
  neutral: 'bg-track text-ink-soft ring-border',
  success: 'bg-success-soft text-success ring-success/20',
  warning: 'bg-warning-soft text-warning ring-warning/25',
  danger: 'bg-danger-soft text-danger ring-danger/25',
  info: 'bg-accent-soft text-accent ring-accent/25',
};

@Component({
  selector: 'eti-badge',
  template: `<span [class]="classes()"><ng-content /></span>`,
})
export class BadgeComponent {
  readonly tone = input<BadgeTone>('neutral');
  protected readonly classes = computed(
    () =>
      'inline-flex items-center gap-1 rounded-full px-2.5 py-1 text-[11.5px] font-medium leading-none ring-1 ring-inset ' +
      TONES[this.tone()],
  );
}
