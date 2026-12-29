import { Component, inject, signal } from '@angular/core';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';

import { AuthService } from './core/auth/auth.service';
import { uiMessage } from './shared/i18n/messages';

@Component({
  selector: 'app-root',
  imports: [RouterLink, RouterLinkActive, RouterOutlet],
  templateUrl: './app.html',
  styleUrl: './app.scss',
})
export class App {
  readonly uiMessage = uiMessage;
  protected readonly title = signal('TicketFlow');
  protected readonly auth = inject(AuthService);
  private readonly router = inject(Router);

  logout(): void {
    this.auth.clearSession();
    sessionStorage.setItem('ticketflow.choose-account', '1');
    void this.router.navigate(['/catalog']);
  }
}
