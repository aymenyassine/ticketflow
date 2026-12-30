import { Component, computed, DestroyRef, effect, inject, input, signal, untracked } from '@angular/core';
import { Router } from '@angular/router';
import { type Subscription } from 'rxjs';

import { type ApiErrorKind, isApiError } from '../../core/api/event-api.service';
import { BookingApiService, type BookingHoldResponse } from '../../core/api/booking-api.service';
import { formatEventDate } from '../availability';
import { LoadingStateComponent } from '../loading-state/loading-state.component';
import { type BookingDisplayState, resolveBookingState } from './booking-state';

interface StateCopy {
  readonly title: string;
  readonly message: string;
  readonly badgeClass: string;
}

interface LoadFailure {
  readonly title: string;
  readonly message: string;
  readonly retryable: boolean;
}

const STATE_COPY: Record<Exclude<BookingDisplayState, 'FAILED'>, StateCopy> = {
  PENDING_PAYMENT: {
    title: 'En attente de paiement',
    message: 'Vos places sont retenues temporairement. La réservation sera confirmée après le paiement.',
    badgeClass: 'badge badge--limited',
  },
  CHECKING: {
    title: 'Vérification…',
    message: "Le délai de paiement est atteint. Vérification de l'état de votre réservation.",
    badgeClass: 'badge badge--limited',
  },
  CONFIRMING: {
    title: 'Confirmation en cours',
    message: "Le paiement est en cours de traitement. La réservation n'est pas encore définitive.",
    badgeClass: 'badge badge--limited',
  },
  CONFIRMED: {
    title: 'Réservation confirmée',
    message: 'Vos places sont réservées. Vos billets électroniques sont disponibles dans votre espace client.',
    badgeClass: 'badge badge--available',
  },
  CANCELLED: {
    title: 'Réservation annulée',
    message: 'Réservation annulée.',
    badgeClass: 'badge badge--sold-out',
  },
  EXPIRED: {
    title: 'Réservation expirée',
    message: "Le délai de paiement est dépassé. Cette réservation n'est plus valable.",
    badgeClass: 'badge badge--sold-out',
  },
};

const HOLD_LABELS: Record<string, string> = {
  HELD: 'Places bloquées',
  COMMITTING: 'Validation en cours',
  COMMITTED: 'Places attribuées',
  RELEASE_PENDING: 'Libération en cours',
  RELEASED: 'Places libérées',
  EXPIRED: 'Blocage expiré',
};

const UNKNOWN_STATE_FAILURE: LoadFailure = {
  title: 'État indisponible',
  message: "L'état de votre réservation n'a pas pu être déterminé. Réessayez dans un instant.",
  retryable: true,
};

const MIN_REFRESH_DELAY_MS = 1_000;
const MAX_TIMER_DELAY_MS = 2_147_483_647;

function errorKind(error: unknown): ApiErrorKind {
  return isApiError(error) ? error.kind : 'HTTP_ERROR';
}

function describeLoadFailure(kind: ApiErrorKind): LoadFailure {
  switch (kind) {
    case 'NOT_FOUND':
    case 'BAD_REQUEST':
      return {
        title: 'Réservation introuvable',
        message: "Cette réservation n'existe pas ou n'est pas accessible avec votre compte.",
        retryable: false,
      };
    case 'UNAUTHORIZED':
      return {
        title: 'Connexion requise',
        message: 'Votre session est absente ou expirée. Reconnectez-vous pour consulter la réservation.',
        retryable: false,
      };
    case 'FORBIDDEN':
      return {
        title: 'Accès refusé',
        message: 'Un compte client est nécessaire pour consulter cette réservation.',
        retryable: false,
      };
    default:
      return UNKNOWN_STATE_FAILURE;
  }
}

@Component({
  selector: 'app-booking-state',
  standalone: true,
  imports: [LoadingStateComponent],
  template: `
    <div class="booking-state-shell">
      @if (notice(); as text) {
        <p class="booking-state__notice" role="alert">{{ text }}</p>
      }
      @if (loading()) {
        <app-loading-state
          mode="loading"
          title="Chargement de la réservation"
          message="Récupération de l'état de votre réservation..."
        />
      } @else if (failure(); as currentFailure) {
        <app-loading-state
          mode="error"
          [title]="currentFailure.title"
          [message]="currentFailure.message"
          [showRetry]="currentFailure.retryable"
          (retry)="reload()"
        />
      } @else if (copy(); as currentCopy) {
        <section class="booking-state" aria-labelledby="booking-state-title">
          <header class="booking-state__banner">
            <div>
              <span class="booking-state__kicker">TICKETFLOW · SUIVI DE RÉSERVATION</span>
              <p class="booking-state__ref">Commande #{{ shortId() }}</p>
            </div>
            <span [class]="currentCopy.badgeClass">{{ currentCopy.title }}</span>
          </header>

          <div class="booking-state__body">
            <div class="booking-state__steps" aria-hidden="true">
              <div class="step-chip" [class.is-done]="stepIndex() >= 1" [class.is-stopped]="isStopped()">
                <span class="step-chip__num">1</span>
                <span>Places retenues</span>
              </div>
              <div class="step-chip" [class.is-done]="stepIndex() >= 2" [class.is-active]="stepIndex() === 1 && !isStopped()">
                <span class="step-chip__num">2</span>
                <span>Paiement</span>
              </div>
              <div class="step-chip" [class.is-done]="stepIndex() >= 3">
                <span class="step-chip__num">3</span>
                <span>Billets prêts</span>
              </div>
            </div>

            <div class="booking-state__status-card" role="status" aria-live="polite">
              <h1 id="booking-state-title" class="booking-state__title">
                {{ currentCopy.title }}
              </h1>
              <p class="booking-state__message">{{ currentCopy.message }}</p>
              @if (state() === 'PENDING_PAYMENT' && hold()?.expiresAt; as expiresAt) {
                <p class="booking-state__deadline">
                  Places retenues jusqu'au <time [attr.datetime]="expiresAt">{{ formatDate(expiresAt) }}</time>.
                </p>
              }
            </div>

            @if (hold(); as h) {
              <div class="booking-state__facts">
                <div class="fact-tile">
                  <span>Référence réservation</span>
                  <strong class="mono">{{ h.bookingId }}</strong>
                </div>
                <div class="fact-tile">
                  <span>État des places</span>
                  <strong>{{ holdLabel(h.holdState) }}</strong>
                </div>
              </div>
            }

            <div class="booking-state__actions">
              @if (state() === 'PENDING_PAYMENT' && hold()?.payable) {
                <a
                  class="btn btn--primary"
                  [href]="'/customer/payment/' + id()"
                  (click)="go($event, ['/customer/payment', id()])"
                >
                  Procéder au paiement →
                </a>
              }
              @if (state() === 'CONFIRMED') {
                <a
                  class="btn btn--primary"
                  href="/customer/tickets"
                  (click)="go($event, ['/customer/tickets'])"
                >
                  Voir mes billets →
                </a>
                <a
                  class="btn btn--secondary"
                  [href]="'/customer/payment/' + id()"
                  (click)="go($event, ['/customer/payment', id()])"
                >
                  Détail de la commande
                </a>
              }
              @if (canCancel()) {
                <button
                  type="button"
                  class="btn btn--secondary"
                  data-testid="cancel-booking"
                  [disabled]="cancelling()"
                  (click)="cancel()"
                >
                  {{ cancelling() ? 'Annulation...' : 'Annuler la réservation' }}
                </button>
              }
              @if (canRefresh()) {
                <button
                  type="button"
                  class="btn btn--secondary"
                  data-testid="refresh-booking"
                  (click)="reload()"
                >
                  Actualiser
                </button>
              }
              <a
                class="btn btn--secondary"
                href="/customer/history"
                (click)="go($event, ['/customer/history'])"
              >
                Mes réservations
              </a>
            </div>
          </div>
        </section>
      }
    </div>
  `,
  styles: `
    .booking-state-shell {
      max-width: 44rem;
      margin: 0.75rem auto 2rem;
    }

    .booking-state {
      border-radius: 1.35rem;
      border: 1px solid var(--border-color, #dcd5ec);
      background: var(--surface-card, #ffffff);
      box-shadow: 0 18px 42px rgba(20, 17, 29, 0.09);
      overflow: hidden;
    }

    .booking-state__banner {
      padding: 1.35rem 1.5rem;
      background: linear-gradient(120deg, #14111d 0%, #311f5e 100%);
      color: #ffffff;
      display: flex;
      align-items: center;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: 0.85rem;
    }

    .booking-state__kicker {
      display: block;
      font-size: 0.7rem;
      font-weight: 800;
      letter-spacing: 0.13em;
      color: #c6f46c;
    }

    .booking-state__ref {
      margin: 0.2rem 0 0;
      font-size: 1.25rem;
      font-weight: 800;
      color: #ffffff;
      letter-spacing: -0.02em;
    }

    .booking-state__body {
      padding: 1.4rem 1.5rem 1.5rem;
      display: grid;
      gap: 1.15rem;
    }

    .booking-state__steps {
      display: grid;
      grid-template-columns: repeat(3, minmax(0, 1fr));
      gap: 0.6rem;
    }

    .step-chip {
      display: flex;
      align-items: center;
      gap: 0.5rem;
      padding: 0.55rem 0.7rem;
      border-radius: 0.8rem;
      background: #f4f2f9;
      border: 1px solid #e5e0f0;
      font-size: 0.78rem;
      font-weight: 700;
      color: #6b6380;
    }

    .step-chip__num {
      width: 1.4rem;
      height: 1.4rem;
      border-radius: 50%;
      display: inline-grid;
      place-items: center;
      background: #e2ddef;
      color: #3f3657;
      font-size: 0.72rem;
      font-weight: 800;
      flex: none;
    }

    .step-chip.is-active {
      border-color: #6034dc;
      background: #f1ecff;
      color: #4821bb;
    }

    .step-chip.is-done {
      background: #ecfdf3;
      border-color: #bbf7d0;
      color: #166534;
    }

    .step-chip.is-done .step-chip__num {
      background: #16a34a;
      color: #ffffff;
    }

    .step-chip.is-stopped {
      background: #fef2f2;
      border-color: #fecaca;
      color: #991b1b;
    }

    .booking-state__status-card {
      padding: 1.1rem 1.2rem;
      border-radius: 1rem;
      background: #f8f6fc;
      border: 1px solid #e7e2f3;
    }

    .booking-state__title {
      margin: 0;
      font-size: 1.3rem;
      color: #191625;
    }

    .booking-state__message {
      margin: 0.35rem 0 0;
      color: var(--text-secondary, #5b546d);
      font-size: 0.94rem;
    }

    .booking-state__deadline {
      margin: 0.55rem 0 0;
      padding-top: 0.55rem;
      border-top: 1px dashed #dcd4ee;
      font-weight: 700;
      color: #4821bb;
      font-size: 0.88rem;
    }

    .booking-state__facts {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: 0.7rem;
    }

    .fact-tile {
      padding: 0.7rem 0.85rem;
      border-radius: 0.85rem;
      background: #ffffff;
      border: 1px solid #e6e1f0;
    }

    .fact-tile span {
      display: block;
      font-size: 0.68rem;
      font-weight: 750;
      text-transform: uppercase;
      letter-spacing: 0.06em;
      color: #6b6380;
    }

    .fact-tile strong {
      display: block;
      margin-top: 0.2rem;
      font-size: 0.85rem;
      color: #191625;
      overflow-wrap: anywhere;
    }

    .mono {
      font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
      font-size: 0.78rem;
    }

    .booking-state__notice {
      margin: 0 0 1rem;
      padding: 0.75rem 1rem;
      border: 1px solid #f3b8b8;
      border-radius: 0.75rem;
      background: #fff5f5;
      color: #991b1b;
    }

    .booking-state__actions {
      display: flex;
      flex-wrap: wrap;
      gap: 0.65rem;
      padding-top: 0.4rem;
    }

    @media (max-width: 640px) {
      .booking-state__steps,
      .booking-state__facts {
        grid-template-columns: minmax(0, 1fr);
      }
    }
  `,
})
export class BookingStateComponent {
  private readonly bookingApi = inject(BookingApiService);
  private readonly router = inject(Router, { optional: true });

  readonly id = input.required<string>();

  readonly loading = signal<boolean>(true);
  readonly cancelling = signal<boolean>(false);
  readonly hold = signal<BookingHoldResponse | null>(null);
  readonly notice = signal<string | null>(null);
  readonly formatDate = formatEventDate;

  private readonly refreshing = signal<boolean>(false);
  private readonly loadFailure = signal<LoadFailure | null>(null);
  /** Dernière heure serveur estimée, comparée à l'échéance. */
  private readonly serverNowMs = signal<number>(0);

  readonly shortId = computed<string>(() => this.id().slice(0, 8));

  readonly state = computed<BookingDisplayState | null>(() => {
    if (this.loadFailure()) {
      return 'FAILED';
    }
    const current = this.hold();
    return current ? resolveBookingState(current, this.serverNowMs()) : null;
  });

  readonly isStopped = computed<boolean>(() => {
    const s = this.state();
    return s === 'CANCELLED' || s === 'EXPIRED';
  });

  readonly stepIndex = computed<number>(() => {
    switch (this.state()) {
      case 'CONFIRMED':
        return 3;
      case 'CONFIRMING':
        return 2;
      case 'PENDING_PAYMENT':
      case 'CHECKING':
        return 1;
      default:
        return 0;
    }
  });

  readonly failure = computed<LoadFailure | null>(() =>
    this.state() === 'FAILED' ? (this.loadFailure() ?? UNKNOWN_STATE_FAILURE) : null,
  );

  readonly copy = computed<StateCopy | null>(() => {
    const state = this.state();
    if (state === null || state === 'FAILED') {
      return null;
    }
    const copy = STATE_COPY[state];
    if (state === 'CHECKING' && !this.refreshing()) {
      return {
        ...copy,
        title: 'État à vérifier',
        message: "Le délai de paiement est atteint, mais l'état final n'est pas encore connu. Actualisez dans un instant.",
      };
    }
    return state === 'CANCELLED' && this.releasePending()
      ? { ...copy, message: 'Réservation annulée. La libération des places est en cours.' }
      : copy;
  });

  readonly canCancel = computed<boolean>(
    () => this.state() === 'PENDING_PAYMENT' && this.hold()?.payable === true,
  );

  readonly canRefresh = computed<boolean>(
    () =>
      this.state() === 'CONFIRMING' ||
      (this.state() === 'CHECKING' && !this.refreshing()) ||
      (this.state() === 'CANCELLED' && this.releasePending()),
  );

  private readonly releasePending = computed<boolean>(
    () => this.hold()?.holdState === 'RELEASE_PENDING',
  );

  private loadSubscription: Subscription | null = null;
  private cancelSubscription: Subscription | null = null;
  /** Échéance déjà relue automatiquement : une seule relecture par échéance. */
  private recheckedExpiry: string | null = null;
  private expiryTimer: ReturnType<typeof setTimeout> | null = null;

  constructor() {
    effect(() => {
      this.id();
      untracked(() => {
        this.cancelSubscription?.unsubscribe();
        this.cancelling.set(false);
        this.reload();
      });
    });

    inject(DestroyRef).onDestroy(() => {
      this.clearExpiryTimer();
      this.loadSubscription?.unsubscribe();
      this.cancelSubscription?.unsubscribe();
    });
  }

  holdLabel(state: string | null): string {
    if (!state) {
      return '—';
    }
    return HOLD_LABELS[state] ?? state;
  }

  go(event: MouseEvent, commands: string[]): void {
    if (this.router && event.button === 0 && !event.metaKey && !event.ctrlKey && !event.shiftKey && !event.altKey) {
      event.preventDefault();
      void this.router.navigate(commands);
    }
  }

  reload(): void {
    this.notice.set(null);
    this.recheckedExpiry = null;
    this.loading.set(true);
    this.load();
  }

  cancel(): void {
    if (this.cancelling() || !this.canCancel()) {
      return;
    }
    this.notice.set(null);
    this.cancelling.set(true);
    this.cancelSubscription = this.bookingApi.cancelBooking(this.id()).subscribe({
      next: () => {
        this.cancelling.set(false);
        this.reload();
      },
      error: (error: unknown) => {
        this.cancelling.set(false);
        const kind = errorKind(error);
        // Une réponse perdue ne dit pas si l'annulation a eu lieu : relire l'état réel.
        this.reload();
        this.notice.set(
          kind === 'CONFLICT'
            ? "L'état de la réservation a changé : elle ne peut plus être annulée."
            : "L'annulation n'a pas pu être vérifiée. Consultez l'état ci-dessous avant de réessayer.",
        );
      },
    });
  }

  private load(): void {
    this.clearExpiryTimer();
    this.loadSubscription?.unsubscribe();

    if (this.id().trim().length === 0) {
      this.showFailure('NOT_FOUND');
      return;
    }

    this.refreshing.set(true);
    this.loadSubscription = this.bookingApi.getBookingHold(this.id()).subscribe({
      next: (hold) => {
        const serverTime = Date.parse(hold.serverTime);
        const nowMs = Number.isNaN(serverTime) ? Date.now() : serverTime;
        const rechecked = hold.expiresAt !== null && hold.expiresAt === this.recheckedExpiry;
        this.serverNowMs.set(rechecked ? Math.max(nowMs, Date.parse(hold.expiresAt)) : nowMs);
        this.loadFailure.set(null);
        this.hold.set(hold);
        this.refreshing.set(false);
        this.loading.set(false);
        this.scheduleExpiry(hold);
      },
      error: (error: unknown) => this.showFailure(errorKind(error)),
    });
  }

  private showFailure(kind: ApiErrorKind): void {
    this.hold.set(null);
    this.refreshing.set(false);
    this.loadFailure.set(describeLoadFailure(kind));
    this.loading.set(false);
  }

  /** À l'échéance, relire l'état : le client a pu payer dans un autre onglet. */
  private scheduleExpiry(hold: BookingHoldResponse): void {
    const expiresAtMs = hold.expiresAt === null ? Number.NaN : Date.parse(hold.expiresAt);
    if (this.state() !== 'PENDING_PAYMENT' || Number.isNaN(expiresAtMs)) {
      return;
    }
    const delay = Math.max(MIN_REFRESH_DELAY_MS, expiresAtMs - this.serverNowMs());
    if (delay > MAX_TIMER_DELAY_MS) {
      return;
    }
    const serverTimeAtExpiry = this.serverNowMs() + delay;
    this.expiryTimer = setTimeout(() => {
      this.recheckedExpiry = hold.expiresAt;
      this.serverNowMs.set(serverTimeAtExpiry);
      this.load();
    }, delay);
  }

  private clearExpiryTimer(): void {
    if (this.expiryTimer !== null) {
      clearTimeout(this.expiryTimer);
      this.expiryTimer = null;
    }
  }
}
