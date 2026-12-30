import { Component, inject, signal } from '@angular/core';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { HttpClient, HttpParams } from '@angular/common/http';
import { firstValueFrom } from 'rxjs';
import { AuthService } from '../../core/auth/auth.service';

const issuer = 'http://localhost:8180/realms/ticketflow';
const endpoint = issuer + '/protocol/openid-connect/';
const client_id = 'ticketflow-web';
const transaction = 'ticketflow.pkce';

function base64url(bytes: Uint8Array) {
  return btoa(String.fromCharCode(...bytes))
    .replaceAll('+', '-')
    .replaceAll('/', '_')
    .replace(/=+$/, '');
}
export function customerReturn(value: string | null) {
  return value && /^\/customer(?:\/[a-zA-Z0-9-]+){0,2}(?:\?tier=[a-zA-Z0-9-]+)?$/.test(value)
    ? value
    : '/customer';
}

function safeReturn(value: string | null): string {
  if (value && /^\/admin\/(?:events(?:\/new|\/[a-zA-Z0-9-]+\/edit)?|reports|users|ops)$/.test(value)) return value;
  if (value === '/staff/scan' || value === '/catalog') return value;
  return customerReturn(value);
}

@Component({
  imports: [RouterLink],
  template: `<section class="login-panel"><span class="login-kicker">TICKETFLOW · COMPTE</span><h1>{{ registering ? 'Créer mon compte' : 'Connexion à mon espace' }}</h1>
    @if (message()) {
      <p role="alert">{{ message() }}</p>
      <button class="btn btn--primary" (click)="start()">{{ registering ? 'Créer un compte' : 'Se connecter avec Keycloak' }}</button>
    } @else {
      <p role="status">Connexion en cours…</p>
    }
    <p><a routerLink="/catalog">← Retour au catalogue</a></p></section>`,
})
export class LoginComponent {
  private router = inject(Router);
  private http = inject(HttpClient);
  private auth = inject(AuthService);
  private params = inject(ActivatedRoute).snapshot.queryParamMap;
  readonly registering = this.params.get('register') === 'true';
  private redirect_uri = location.origin + '/login';
  private returnTo = safeReturn(this.params.get('returnTo'));
  message = signal('');
  ngOnInit() {
    if (this.params.has('denied'))
      this.message.set('Ce compte ne possède pas le rôle nécessaire. Choisissez un autre compte.');
    else if (this.params.has('error')) this.message.set('Connexion annulée ou refusée.');
    else if (this.params.has('code')) void this.finish();
    else void this.start();
  }
  async start() {
    this.message.set('');
    try {
      const verifier = base64url(crypto.getRandomValues(new Uint8Array(32)));
      const state = crypto.randomUUID();
      const hash = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(verifier));
      sessionStorage.setItem(
        transaction,
        JSON.stringify({ state, verifier, returnTo: this.returnTo, explicitReturn: this.params.has('returnTo'), created: Date.now() }),
      );
      const query = new URLSearchParams({
        client_id,
        redirect_uri: this.redirect_uri,
        response_type: 'code',
        scope: 'openid',
        state,
        code_challenge_method: 'S256',
        code_challenge: base64url(new Uint8Array(hash)),
      });
      if (this.params.has('denied') || sessionStorage.getItem('ticketflow.choose-account')) {
        query.set('prompt', 'login');
        sessionStorage.removeItem('ticketflow.choose-account');
      }
      location.assign(endpoint + (this.registering ? 'registrations?' : 'auth?') + query);
    } catch {
      this.message.set(
        'Connexion impossible. Vérifiez le stockage de session et l’accès sécurisé.',
      );
    }
  }
  private async finish() {
    try {
      const stored = sessionStorage.getItem(transaction);
      sessionStorage.removeItem(transaction);
      history.replaceState(history.state, '', this.redirect_uri);
      if (!stored) throw Error();
      const pending = JSON.parse(stored);
      if (
        !pending.state ||
        pending.state !== this.params.get('state') ||
        Date.now() - pending.created > 600000 ||
        (this.params.has('iss') && this.params.get('iss') !== issuer)
      )
        throw Error();
      this.returnTo = safeReturn(pending.returnTo);
      const body = new HttpParams({
        fromObject: {
          client_id,
          redirect_uri: this.redirect_uri,
          grant_type: 'authorization_code',
          code: this.params.get('code')!,
          code_verifier: pending.verifier,
        },
      });
      const result = await firstValueFrom(
        this.http.post<{ access_token: string }>(endpoint + 'token', body),
      );
      if (!this.auth.setToken(result.access_token)) throw Error();
      if (pending.explicitReturn === false || (pending.explicitReturn == null && !pending.returnTo)) {
        this.returnTo = this.auth.hasAnyRole(['CLIENT'])
          ? '/catalog'
          : this.auth.hasAnyRole(['ORGANISATEUR', 'ADMIN'])
            ? '/admin/events'
            : this.auth.hasAnyRole(['STAFF'])
              ? '/staff/scan'
              : '/catalog';
      }
      await this.router.navigateByUrl(this.returnTo, { replaceUrl: true });
    } catch {
      this.message.set('Connexion impossible ou expirée. Veuillez recommencer.');
    }
  }
}
