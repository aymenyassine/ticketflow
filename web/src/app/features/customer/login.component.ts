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

@Component({
  imports: [RouterLink],
  template: `
    <section class="login-shell">
      <div class="login-visual" aria-hidden="true">
        <img
          src="/images/hero-obsidian-gold.jpg"
          alt=""
          class="login-visual__img"
        />
        <div class="login-visual__overlay"></div>
        <div class="login-visual__caption">
          <span class="login-eyebrow">TicketFlow Conciergerie</span>
          <p class="login-tagline">Accès privilégié à vos billets et réservations.</p>
        </div>
      </div>

      <div class="login-card">
        <span class="login-eyebrow">Espace Client</span>
        <h1>Connexion à mon espace</h1>
        @if (message()) {
          <p class="login-alert" role="alert">{{ message() }}</p>
          <button class="btn btn--primary" (click)="start()">Se connecter avec Keycloak</button>
        } @else {
          <p class="login-status" role="status">Connexion en cours…</p>
        }
        <p class="login-back"><a routerLink="/catalog">Retour au catalogue</a></p>
      </div>
    </section>
  `,
  styles: `
    .login-shell {
      display: grid;
      grid-template-columns: minmax(0, 1.05fr) minmax(0, 1fr);
      max-width: 920px;
      margin: 2rem auto;
      border-radius: 1.25rem;
      overflow: hidden;
      background: rgba(18, 18, 24, 0.88);
      backdrop-filter: blur(16px);
      border: 1px solid rgba(212, 175, 55, 0.28);
      box-shadow: 0 24px 60px rgba(0, 0, 0, 0.55);
    }

    .login-visual {
      position: relative;
      min-height: 320px;
      background: #0b0b0f;
      display: flex;
      align-items: flex-end;
      padding: 2rem;
    }

    .login-visual__img {
      position: absolute;
      inset: 0;
      width: 100%;
      height: 100%;
      object-fit: cover;
      opacity: 0.72;
    }

    .login-visual__overlay {
      position: absolute;
      inset: 0;
      background: linear-gradient(180deg, rgba(11, 11, 15, 0.25) 0%, rgba(11, 11, 15, 0.92) 100%);
    }

    .login-visual__caption {
      position: relative;
      z-index: 1;
    }

    .login-eyebrow {
      display: inline-block;
      font-size: 0.75rem;
      font-weight: 700;
      letter-spacing: 0.14em;
      text-transform: uppercase;
      color: #d4af37;
      margin-bottom: 0.5rem;
    }

    .login-tagline {
      margin: 0;
      font-family: 'Cormorant Garamond', Georgia, serif;
      font-size: 1.45rem;
      line-height: 1.3;
      color: #f6f2e9;
    }

    .login-card {
      display: flex;
      flex-direction: column;
      justify-content: center;
      gap: 1rem;
      padding: clamp(1.75rem, 4vw, 2.75rem);
      color: #f6f2e9;
    }

    .login-card h1 {
      margin: 0;
      font-family: 'Cormorant Garamond', Georgia, serif;
      font-size: clamp(1.75rem, 3vw, 2.25rem);
      color: #f6f2e9;
    }

    .login-status {
      margin: 0;
      color: #a69e8e;
    }

    .login-alert {
      margin: 0;
      padding: 0.85rem 1rem;
      border-radius: 0.65rem;
      background: rgba(248, 113, 113, 0.12);
      border: 1px solid rgba(248, 113, 113, 0.35);
      color: #fca5a5;
    }

    .login-card .btn--primary {
      background: linear-gradient(135deg, #d4af37 0%, #f3d98b 100%);
      color: #0b0b0f;
      border: 1px solid #f3d98b;
      font-weight: 700;
      align-self: flex-start;
    }

    .login-back {
      margin: 0.5rem 0 0;
    }

    .login-back a {
      color: #d4af37;
      font-weight: 600;
      text-decoration: none;
    }

    .login-back a:hover {
      color: #f3d98b;
      text-decoration: underline;
    }

    @media (max-width: 720px) {
      .login-shell {
        grid-template-columns: 1fr;
      }

      .login-visual {
        min-height: 180px;
      }
    }
  `,
})
export class LoginComponent {
  private router = inject(Router);
  private http = inject(HttpClient);
  private auth = inject(AuthService);
  private params = inject(ActivatedRoute).snapshot.queryParamMap;
  private redirect_uri = location.origin + '/login';
  private returnTo = customerReturn(this.params.get('returnTo'));
  message = signal('');
  ngOnInit() {
    if (this.params.has('denied'))
      this.message.set('Un compte avec le rôle CLIENT est nécessaire.');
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
        JSON.stringify({ state, verifier, returnTo: this.returnTo, created: Date.now() }),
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
      if (this.params.has('denied')) query.set('prompt', 'login');
      location.assign(endpoint + 'auth?' + query);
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
      this.returnTo = customerReturn(pending.returnTo);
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
      await this.router.navigateByUrl(this.returnTo, { replaceUrl: true });
    } catch {
      this.message.set('Connexion impossible ou expirée. Veuillez recommencer.');
    }
  }
}
