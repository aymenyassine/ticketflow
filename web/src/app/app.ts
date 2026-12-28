import { Component, inject, signal } from '@angular/core';
import { RouterLink, RouterOutlet } from '@angular/router';

import { AuthService } from './core/auth/auth.service';
import { uiMessage } from './shared/i18n/messages';

@Component({
  selector: 'app-root',
  imports: [RouterLink, RouterOutlet],
  templateUrl: './app.html',
  styleUrl: './app.scss',
})
export class App {
  readonly uiMessage = uiMessage;
  protected readonly title = signal('TicketFlow');
  protected readonly auth = inject(AuthService);
}
