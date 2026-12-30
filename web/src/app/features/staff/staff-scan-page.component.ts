import { HttpErrorResponse } from '@angular/common/http';
import { Component, computed, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { finalize } from 'rxjs';

import { TicketApiService } from '../../core/api/ticket-api.service';
import { AuthService } from '../../core/auth/auth.service';
import { formatEventDate } from '../../shared/availability';

interface ScanAttempt {
  readonly id: string;
  readonly codePreview: string;
  readonly status: 'VALIDATED' | 'ALREADY_USED' | 'NOT_FOUND' | 'FORBIDDEN' | 'ERROR';
  readonly title: string;
  readonly detail: string;
  readonly ticketId: string | null;
  readonly timestamp: string;
}

function maskCode(raw: string): string {
  const clean = raw.trim();
  if (clean.length <= 12) return clean;
  return `${clean.slice(0, 8)}…${clean.slice(-4)}`;
}

@Component({
  selector: 'app-staff-scan-page',
  standalone: true,
  imports: [ReactiveFormsModule],
  template: `
    <div class="scan-page">
      <header class="scan-hero">
        <div>
          <span class="scan-kicker">TICKETFLOW · CONTRÔLE D’ACCÈS STAFF</span>
          <h1>Scanner & Vérifier les billets</h1>
          <p>Validez les codes QR ou jetons de billets à l’entrée des événements qui vous sont attribués.</p>
        </div>
        <div class="scan-stats">
          <div class="stat-pill stat-pill--ok">
            <span>Validés</span>
            <strong>{{ validatedCount() }}</strong>
          </div>
          <div class="stat-pill stat-pill--ko">
            <span>Refusés</span>
            <strong>{{ rejectedCount() }}</strong>
          </div>
        </div>
      </header>

      <div class="scan-grid">
        <article class="scan-card">
          <span class="card-kicker">SAISIE DU CODE QR / DOUCHETTE</span>
          <h2>Vérification instantanée</h2>
          <p class="card-help">
            Scannez le QR code du billet avec un lecteur optique ou collez le code complet ci-dessous.
          </p>

          <form [formGroup]="scanForm" (ngSubmit)="submitScan()" class="scan-form">
            <label for="ticket-scan-code">Code du billet *
              <input
                id="ticket-scan-code"
                formControlName="code"
                placeholder="Collez ou scannez le code du billet…"
                autocomplete="off"
                data-testid="staff-scan-input"
                required
              />
            </label>
            <div class="scan-form__actions">
              <button
                type="submit"
                class="btn scan-submit-btn"
                data-testid="staff-scan-submit"
                [disabled]="scanning() || scanForm.invalid"
              >
                {{ scanning() ? 'Vérification…' : 'Vérifier et valider l’entrée' }}
              </button>
              <button
                type="button"
                class="btn btn--secondary"
                [disabled]="scanning()"
                (click)="scanForm.reset({ code: '' })"
              >
                Effacer
              </button>
            </div>
          </form>

          <div class="events-scope">
            <span class="card-kicker">ÉVÉNEMENTS AUTORISÉS (CLAIM TICKET_EVENTS)</span>
            @if (authorizedEvents().length > 0) {
              <div class="scope-chips">
                @for (ev of authorizedEvents(); track ev) {
                  <code class="scope-chip">{{ ev }}</code>
                }
              </div>
            } @else {
              <p class="scope-warning" role="status">
                Aucun identifiant <code>ticket_events</code> détecté dans votre jeton JWT. Un administrateur peut
                attribuer des UUID d’événements à votre compte STAFF.
              </p>
            }
          </div>
        </article>

        <article class="scan-card">
          <span class="card-kicker">DERNIER RÉSULTAT</span>
          @if (latestAttempt(); as latest) {
            <div [class]="'verdict-card verdict-card--' + latest.status.toLowerCase()" role="status">
              <span class="verdict-badge">{{ badgeLabel(latest.status) }}</span>
              <h3>{{ latest.title }}</h3>
              <p>{{ latest.detail }}</p>
              <div class="verdict-meta">
                <div><span>Code</span><code>{{ latest.codePreview }}</code></div>
                @if (latest.ticketId) {
                  <div><span>Billet</span><code>{{ latest.ticketId }}</code></div>
                }
                <div><span>Horodatage</span><strong>{{ formatDate(latest.timestamp) }}</strong></div>
              </div>
            </div>
          } @else {
            <div class="verdict-empty">
              <h3>Prêt à scanner</h3>
              <p>Le statut d’entrée (Valide, Déjà utilisé, Introuvable ou Non autorisé) s’affichera ici en grand format.</p>
            </div>
          }
        </article>
      </div>

      @if (history().length > 0) {
        <section class="history-section" aria-label="Historique des contrôles de la session">
          <div class="history-head">
            <h2>Contrôles récents de la session ({{ history().length }})</h2>
            <button type="button" class="btn btn--secondary btn--sm" (click)="history.set([])">
              Vider l’historique local
            </button>
          </div>
          <div class="history-cards">
            @for (item of history(); track item.id) {
              <article [class]="'attempt-card attempt-card--' + item.status.toLowerCase()">
                <div class="attempt-card__head">
                  <span class="attempt-pill">{{ badgeLabel(item.status) }}</span>
                  <small>{{ formatDate(item.timestamp) }}</small>
                </div>
                <h4>{{ item.title }}</h4>
                <p>{{ item.detail }}</p>
                <code>{{ item.codePreview }}</code>
              </article>
            }
          </div>
        </section>
      }
    </div>
  `,
  styles: `
    .scan-page { display: grid; gap: 1.35rem; color: #f7f4ff; }
    .scan-hero {
      display: flex; align-items: flex-end; justify-content: space-between; gap: 1rem; flex-wrap: wrap;
      padding: 1.5rem 1.7rem; border-radius: 1.3rem;
      background:
        radial-gradient(circle at 88% 15%, rgb(198 244 108 / 0.18), transparent 42%),
        linear-gradient(135deg, #211c32 0%, #171321 100%);
      border: 1px solid rgb(255 255 255 / 0.1);
    }
    .scan-kicker, .card-kicker {
      display: block; font-size: 0.72rem; font-weight: 800; letter-spacing: 0.13em;
      text-transform: uppercase; color: #c6f46c; margin-bottom: 0.3rem;
    }
    .scan-hero h1 { margin: 0; font-size: clamp(1.5rem, 2.5vw, 2.05rem); }
    .scan-hero p { margin: 0.35rem 0 0; color: #b9b1ce; font-size: 0.92rem; }
    .scan-stats { display: flex; gap: 0.65rem; }
    .stat-pill {
      padding: 0.6rem 1rem; border-radius: 0.95rem; min-width: 105px;
      background: rgb(255 255 255 / 0.05); border: 1px solid rgb(255 255 255 / 0.1);
    }
    .stat-pill span { display: block; font-size: 0.72rem; text-transform: uppercase; color: #b9b1ce; }
    .stat-pill strong { font-size: 1.35rem; font-weight: 800; }
    .stat-pill--ok strong { color: #c6f46c; }
    .stat-pill--ko strong { color: #fca5a5; }
    .scan-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(320px, 1fr)); gap: 1.1rem; }
    .scan-card {
      padding: 1.35rem; border-radius: 1.2rem; background: #1d182b;
      border: 1px solid rgb(255 255 255 / 0.1); display: grid; gap: 0.9rem; align-content: start;
    }
    .scan-card h2 { margin: 0; font-size: 1.2rem; }
    .card-help { margin: 0; color: #b9b1ce; font-size: 0.88rem; }
    .scan-form { display: grid; gap: 0.85rem; }
    .scan-form label { display: grid; gap: 0.38rem; font-size: 0.84rem; font-weight: 600; color: #dfd9f2; }
    .scan-form input {
      padding: 0.78rem 0.9rem; border-radius: 0.75rem; border: 1px solid rgb(255 255 255 / 0.18);
      background: rgb(255 255 255 / 0.06); color: #fff; font: inherit;
    }
    .scan-form input:focus { outline: none; border-color: #c6f46c; }
    .scan-form__actions { display: flex; gap: 0.6rem; flex-wrap: wrap; }
    .scan-submit-btn {
      background: #c6f46c; color: #151b08; border: none; font-weight: 800;
      padding: 0.7rem 1.15rem; border-radius: 999px; cursor: pointer;
    }
    .scan-submit-btn:disabled { opacity: 0.55; cursor: not-allowed; }
    .events-scope {
      padding-top: 0.85rem; border-top: 1px solid rgb(255 255 255 / 0.08); display: grid; gap: 0.45rem;
    }
    .scope-chips { display: flex; flex-wrap: wrap; gap: 0.4rem; }
    .scope-chip {
      padding: 0.25rem 0.55rem; border-radius: 0.5rem; font-size: 0.76rem;
      background: rgb(255 255 255 / 0.07); border: 1px solid rgb(255 255 255 / 0.12); color: #e9e4fa;
    }
    .scope-warning { margin: 0; font-size: 0.82rem; color: #fcd34d; }
    .verdict-card {
      padding: 1.2rem; border-radius: 1rem; display: grid; gap: 0.55rem;
      border: 1px solid rgb(255 255 255 / 0.14);
    }
    .verdict-card--validated { background: rgb(34 197 94 / 0.16); border-color: rgb(198 244 108 / 0.55); }
    .verdict-card--already_used { background: rgb(245 158 11 / 0.16); border-color: rgb(251 191 36 / 0.5); }
    .verdict-card--not_found, .verdict-card--forbidden, .verdict-card--error {
      background: rgb(239 68 68 / 0.16); border-color: rgb(248 113 113 / 0.5);
    }
    .verdict-badge, .attempt-pill {
      justify-self: start; padding: 0.22rem 0.65rem; border-radius: 999px;
      font-size: 0.72rem; font-weight: 800; letter-spacing: 0.07em; text-transform: uppercase;
      background: rgb(0 0 0 / 0.32); color: #fff;
    }
    .verdict-card h3 { margin: 0; font-size: 1.25rem; }
    .verdict-card p { margin: 0; color: #e9e4fa; font-size: 0.9rem; }
    .verdict-meta {
      display: grid; grid-template-columns: repeat(auto-fit, minmax(140px, 1fr)); gap: 0.55rem;
      margin-top: 0.4rem; padding-top: 0.65rem; border-top: 1px solid rgb(255 255 255 / 0.12);
    }
    .verdict-meta span { display: block; font-size: 0.7rem; text-transform: uppercase; color: #c7bfe0; }
    .verdict-empty {
      padding: 1.8rem 1.2rem; border-radius: 1rem; text-align: center;
      border: 1px dashed rgb(255 255 255 / 0.18); color: #b9b1ce;
    }
    .verdict-empty h3 { margin: 0 0 0.35rem; color: #fff; }
    .verdict-empty p { margin: 0; font-size: 0.88rem; }
    .history-section { display: grid; gap: 0.85rem; }
    .history-head { display: flex; align-items: center; justify-content: space-between; gap: 0.75rem; flex-wrap: wrap; }
    .history-head h2 { margin: 0; font-size: 1.1rem; }
    .history-cards { display: grid; grid-template-columns: repeat(auto-fill, minmax(250px, 1fr)); gap: 0.85rem; }
    .attempt-card {
      padding: 1rem; border-radius: 1rem; background: #1d182b;
      border: 1px solid rgb(255 255 255 / 0.1); display: grid; gap: 0.4rem;
    }
    .attempt-card--validated { border-left: 4px solid #c6f46c; }
    .attempt-card--already_used { border-left: 4px solid #fbbf24; }
    .attempt-card--not_found, .attempt-card--forbidden, .attempt-card--error { border-left: 4px solid #f87171; }
    .attempt-card__head { display: flex; justify-content: space-between; align-items: center; gap: 0.5rem; }
    .attempt-card__head small { color: #a79ec0; font-size: 0.75rem; }
    .attempt-card h4 { margin: 0; font-size: 0.96rem; }
    .attempt-card p { margin: 0; font-size: 0.82rem; color: #c7bfe0; }
    .attempt-card code { font-size: 0.76rem; color: #c6f46c; }
  `,
})
export class StaffScanPageComponent {
  private readonly ticketApi = inject(TicketApiService);
  private readonly auth = inject(AuthService);
  private readonly fb = inject(FormBuilder);
  private readonly destroyRef = inject(DestroyRef);

  readonly authorizedEvents = this.auth.ticketEvents;
  readonly scanning = signal(false);
  readonly history = signal<readonly ScanAttempt[]>([]);
  readonly latestAttempt = computed(() => this.history()[0] ?? null);
  readonly validatedCount = computed(
    () => this.history().filter((item) => item.status === 'VALIDATED').length,
  );
  readonly rejectedCount = computed(
    () => this.history().filter((item) => item.status !== 'VALIDATED').length,
  );

  readonly scanForm = this.fb.nonNullable.group({
    code: ['', [Validators.required, Validators.minLength(3)]],
  });

  readonly formatDate = formatEventDate;

  badgeLabel(status: ScanAttempt['status']): string {
    switch (status) {
      case 'VALIDATED':
        return 'ENTRÉE AUTORISÉE';
      case 'ALREADY_USED':
        return 'DÉJÀ UTILISÉ';
      case 'NOT_FOUND':
        return 'BILLET INTROUVABLE';
      case 'FORBIDDEN':
        return 'HORS PÉRIMÈTRE';
      default:
        return 'ERREUR';
    }
  }

  submitScan(): void {
    if (this.scanForm.invalid || this.scanning()) {
      this.scanForm.markAllAsTouched();
      return;
    }
    const code = this.scanForm.controls.code.value.trim();
    if (!code) return;

    this.scanning.set(true);
    this.ticketApi
      .verify(code)
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.scanning.set(false)),
      )
      .subscribe({
        next: (res) => {
          this.pushAttempt({
            id: crypto.randomUUID(),
            codePreview: maskCode(code),
            status: 'VALIDATED',
            title: 'Billet valide — Entrée enregistrée',
            detail: 'Le billet a été marqué comme utilisé en base de données.',
            ticketId: res.ticketId,
            timestamp: res.usedAt || new Date().toISOString(),
          });
          this.scanForm.reset({ code: '' });
        },
        error: (err: unknown) => {
          this.pushAttempt(this.mapScanError(code, err));
        },
      });
  }

  private pushAttempt(attempt: ScanAttempt): void {
    this.history.update((items) => [attempt, ...items].slice(0, 25));
  }

  private mapScanError(code: string, err: unknown): ScanAttempt {
    const httpStatus = err instanceof HttpErrorResponse ? err.status : null;
    const now = new Date().toISOString();
    if (httpStatus === 409) {
      return {
        id: crypto.randomUUID(),
        codePreview: maskCode(code),
        status: 'ALREADY_USED',
        title: 'Billet déjà scanné ou annulé',
        detail: 'Ce billet a déjà été consommé ou n’est plus au statut VALID.',
        ticketId: null,
        timestamp: now,
      };
    }
    if (httpStatus === 404) {
      return {
        id: crypto.randomUUID(),
        codePreview: maskCode(code),
        status: 'NOT_FOUND',
        title: 'Code de billet inconnu',
        detail: 'Aucun billet ne correspond à ce code cryptographique.',
        ticketId: null,
        timestamp: now,
      };
    }
    if (httpStatus === 403) {
      return {
        id: crypto.randomUUID(),
        codePreview: maskCode(code),
        status: 'FORBIDDEN',
        title: 'Événement non autorisé pour ce contrôleur',
        detail: 'Ce billet appartient à un événement absent de votre liste ticket_events.',
        ticketId: null,
        timestamp: now,
      };
    }
    return {
      id: crypto.randomUUID(),
      codePreview: maskCode(code),
      status: 'ERROR',
      title: 'Vérification indisponible',
      detail: 'Le service de billetterie n’a pas pu valider ce code. Réessayez.',
      ticketId: null,
      timestamp: now,
    };
  }
}
