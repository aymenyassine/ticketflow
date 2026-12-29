import { Component, computed, DestroyRef, effect, inject, input, signal, untracked } from '@angular/core';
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
    message: 'Vos places sont réservées.',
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
        <div role="status" aria-live="polite">
          <h1 id="booking-state-title" class="booking-state__title">
            <span [class]="currentCopy.badgeClass">{{ currentCopy.title }}</span>
          </h1>
          <p class="booking-state__message">{{ currentCopy.message }}</p>
          @if (state() === 'PENDING_PAYMENT' && hold()?.expiresAt; as expiresAt) {
            <p class="booking-state__message">
              Places retenues jusqu'au <time [attr.datetime]="expiresAt">{{ formatDate(expiresAt) }}</time>.
            </p>
          }
        </div>

        @if (canCancel() || canRefresh()) {
          <div class="booking-state__actions">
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
          </div>
        }
      </section>
    }
  `,
  styles: `
    .booking-state {
      display: grid;
      gap: 1rem;
      padding: 1.5rem;
      border-radius: var(--tf-radius-md, 16px);
      border: 1px solid var(--tf-border-gold, rgba(212, 175, 55, 0.24));
      background: linear-gradient(180deg, rgba(24, 24, 32, 0.72) 0%, var(--tf-surface, #121218) 100%);
      box-shadow: 0 18px 40px rgba(0, 0, 0, 0.45);
    }

    .booking-state__title {
      margin: 0 0 0.75rem;
      font-size: 1.25rem;
    }

    .booking-state__message {
      margin: 0.25rem 0 0;
      color: var(--tf-text-muted, #a69e8e);
    }

    .booking-state__notice {
      margin: 0 0 1rem;
      padding: 0.8rem 1rem;
      border: 1px solid rgba(248, 113, 113, 0.42);
      border-radius: var(--tf-radius-sm, 10px);
      background: rgba(239, 68, 68, 0.12);
      color: #fca5a5;
    }

    .booking-state__actions {
      display: flex;
      flex-wrap: wrap;
      gap: 0.75rem;
    }
  `,
})
export class BookingStateComponent {
  private readonly bookingApi = inject(BookingApiService);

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

  readonly state = computed<BookingDisplayState | null>(() => {
    if (this.loadFailure()) {
      return 'FAILED';
    }
    const current = this.hold();
    return current ? resolveBookingState(current, this.serverNowMs()) : null;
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
