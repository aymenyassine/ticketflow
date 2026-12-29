import { Component, effect, inject, ViewEncapsulation } from '@angular/core';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';

@Component({
  selector: 'app-customer-area',
  imports: [RouterLink, RouterLinkActive, RouterOutlet],
  encapsulation: ViewEncapsulation.None,
  styleUrl: './customer-area.scss',
  template: `<div class="account-workspace">
    <header class="account-heading">
      <div><span class="account-kicker">TICKETFLOW · COMPTE CLIENT</span>
        <h1>Mon espace</h1>
        <p>Retrouvez vos réservations, billets et paramètres.</p>
      </div>
      <a routerLink="/catalog" class="account-discover">Explorer le catalogue <span aria-hidden="true">↗</span></a>
    </header>
    <div class="account-layout">
      <nav class="account-nav" aria-label="Espace client">
        @for (group of navigation; track group.label) {
          <div class="account-nav__group">
            <span class="account-nav__label">{{ group.label }}</span>
            @for (item of group.links; track item.path) {
              <a [routerLink]="item.path" routerLinkActive="active" ariaCurrentWhenActive="page">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7"
                  stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path [attr.d]="item.icon" /></svg>
                {{ item.label }}
              </a>
            }
          </div>
        }
      </nav>
      <section class="account-content" aria-label="Contenu de mon espace">
        @if (auth.isAuthenticated()) { <router-outlet /> }
      </section>
    </div>
  </div>`,
})
export class CustomerAreaComponent {
  readonly navigation = [
    { label: 'Mes activités', links: [
      { path: 'history', label: 'Mes réservations', icon: 'M4 7h16v13H4z M8 3v4 M16 3v4 M4 11h16' },
      { path: 'tickets', label: 'Mes billets', icon: 'M3 7h18v4a2 2 0 0 0 0 4v3H3v-3a2 2 0 0 0 0-4z M15 7v3 M15 14v4' },
      { path: 'payments', label: 'Mes paiements', icon: 'M3 6h18v13H3z M3 10h18 M7 15h4' },
    ] },
    { label: 'Mon compte', links: [
      { path: 'profile', label: 'Mon profil', icon: 'M16 8a4 4 0 1 1-8 0 4 4 0 0 1 8 0z M4 21v-2a8 8 0 0 1 16 0v2' },
      { path: 'settings', label: 'Préférences', icon: 'M4 7h16 M4 17h16 M8 4v6 M16 14v6' },
      { path: 'notifications', label: 'Notifications', icon: 'M6 16h12l-2-3V9a4 4 0 0 0-8 0v4z M10 19h4' },
    ] },
  ];
  readonly auth = inject(AuthService);
  private router = inject(Router);
  constructor() {
    effect((cleanup) => {
      if (!this.auth.isAuthenticated()) {
        void this.router.navigate(['/login'], {
          replaceUrl: true,
          queryParams: { returnTo: this.router.url },
        });
        return;
      }
      const expires = this.auth.expiresAt();
      if (expires !== null) {
        const timer = setTimeout(() => this.auth.clearSession(), Math.max(0, expires - Date.now()));
        cleanup(() => clearTimeout(timer));
      }
    });
  }
}
