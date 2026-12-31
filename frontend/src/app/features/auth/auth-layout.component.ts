import { Component } from '@angular/core';
import { RouterLink, RouterOutlet } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';
import { LucideCheck, LucideLandmark } from '@lucide/angular';
import { LanguageSwitcherComponent } from '../../core/layout/language-switcher.component';

@Component({
  selector: 'eti-auth-layout',
  imports: [RouterOutlet, RouterLink, TranslocoPipe, LanguageSwitcherComponent, LucideCheck, LucideLandmark],
  template: `
    <div class="flex min-h-dvh bg-canvas">
      <!-- Brand panel (desktop): what the product does, from real features only. -->
      <aside class="eti-sidebar relative hidden w-[44%] max-w-[620px] flex-col justify-between overflow-hidden p-12 text-white lg:flex">
        <a href="/" class="flex items-center gap-3">
          <span class="eti-brand-mark flex size-9 items-center justify-center rounded-lg" aria-hidden="true">
            <svg lucideLandmark class="size-5"></svg>
          </span>
          <span class="text-[16px] font-semibold tracking-[-0.02em]">Tender Intelligence</span>
        </a>
        <div class="relative">
          <p class="text-[13px] font-medium text-white/55">{{ 'auth.brand.eyebrow' | transloco }}</p>
          <h1 class="mt-4 max-w-md text-[34px] leading-[1.15] font-semibold tracking-[-0.035em]">{{ 'auth.brand.title' | transloco }}</h1>
          <ul class="mt-8 space-y-4">
            @for (i of points; track i) {
              <li class="flex gap-3 text-[14px] leading-relaxed text-white/75">
                <svg lucideCheck class="mt-1 size-4 shrink-0 text-white/50" aria-hidden="true"></svg>
                {{ 'auth.brand.points.' + i | transloco }}
              </li>
            }
          </ul>
        </div>
        <p class="text-[12px] text-white/40">{{ 'auth.brand.sources' | transloco }}</p>
      </aside>

      <div class="flex min-w-0 flex-1 flex-col">
        <header class="flex h-16 items-center justify-between px-4 sm:px-8">
          <a href="/" class="flex items-center gap-2.5 lg:invisible">
            <span class="eti-brand-mark flex size-8 items-center justify-center rounded-[9px] text-white" aria-hidden="true">
              <svg lucideLandmark class="size-4"></svg>
            </span>
            <span class="text-[15px] font-semibold tracking-[-0.02em] text-ink">Tender Intelligence</span>
          </a>
          <eti-language-switcher />
        </header>
        <main id="main" class="flex flex-1 items-start justify-center px-4 pt-6 pb-16 sm:pt-14">
          <div class="w-full max-w-[440px]">
            <div class="eti-card px-6 py-7 sm:px-9 sm:py-9">
              <router-outlet />
            </div>
            <p class="mt-6 text-center text-[13px] text-ink-muted">{{ 'auth.tagline' | transloco }}</p>
            <p class="mt-2 text-center text-[13px]">
              <a routerLink="/legal/terms" class="eti-link">{{ 'legal.terms' | transloco }}</a>
              <span class="text-ink-faint"> · </span>
              <a routerLink="/legal/privacy" class="eti-link">{{ 'legal.privacy' | transloco }}</a>
            </p>
          </div>
        </main>
      </div>
    </div>
  `,
})
export class AuthLayoutComponent {
  protected readonly points = [1, 2, 3, 4];
}
