import { Component, effect, inject, ViewEncapsulation } from '@angular/core';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';

@Component({
  selector: 'app-customer-area',
  imports: [RouterLink, RouterLinkActive, RouterOutlet],
  encapsulation: ViewEncapsulation.None,
  styleUrl: './customer-area.scss',
  template: `<h1>Mon espace</h1>
    <nav aria-label="Espace client">
      <a routerLink="history" routerLinkActive="active" ariaCurrentWhenActive="page"
        >Mes réservations</a
      >
      <a routerLink="tickets" routerLinkActive="active" ariaCurrentWhenActive="page">Mes billets</a>
      <a routerLink="profile" routerLinkActive="active" ariaCurrentWhenActive="page">Mon profil</a>
      <a routerLink="/catalog">Nouvelle réservation</a>
    </nav>
    @if (auth.isAuthenticated()) {
      <router-outlet />
    }`,
})
export class CustomerAreaComponent {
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
