import { Component, DestroyRef, inject, input, signal } from '@angular/core';
import { rxResource, takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { FormsModule } from '@angular/forms';
import { EMPTY, map, expand, forkJoin, switchMap, timer } from 'rxjs';
import {
  BookingApiService,
  BookingResponse,
  BookingHoldResponse,
  BookingStatus,
} from '../../core/api/booking-api.service';
import {
  PaymentApiService,
  PaymentAttemptResponse,
} from '../../core/api/payment-api.service';
import { customerError } from '../../core/api/customer-request';
import { formatPriceEur, formatEventDate } from '../../shared/availability';
import { resolveBookingState } from '../../shared/booking-state/booking-state';
import { OperationKeyService } from './operation-key.service';
import { CustomerStateComponent } from './customer-state.component';
import { bookingLabels } from './history.component';
import { StatusMessageComponent } from '../../shared/status-message/status-message.component';
import { uiMessage } from '../../shared/i18n/messages';

interface Snapshot {
  booking: BookingResponse;
  hold: BookingHoldResponse;
  attempts: PaymentAttemptResponse[];
}
function attempt(s: Snapshot) {
  const mine = s.attempts.filter((p) => p.bookingId === s.booking.id);
  return (
    mine.find((p) => p.status === 'SUCCEEDED') ??
    mine.find((p) => p.status === 'PENDING') ??
    mine[0]
  );
}
function waiting(s: Snapshot) {
  return (
    s.booking.status === 'PENDING' &&
    (!!attempt(s) || s.hold.holdState === 'COMMITTING' || s.hold.holdState === 'COMMITTED')
  );
}

const BOOKING_BADGES: Record<BookingStatus, string> = {
  CONFIRMED: 'tf-badge tf-badge--lime',
  PENDING: 'tf-badge tf-badge--warning',
  CANCELLED: 'tf-badge tf-badge--danger',
  EXPIRED: 'tf-badge tf-badge--muted',
};

const OUTCOME_BADGES: Record<PaymentAttemptResponse['status'], string> = {
  SUCCEEDED: 'tf-badge tf-badge--success',
  PENDING: 'tf-badge tf-badge--warning',
  FAILED: 'tf-badge tf-badge--danger',
};

@Component({
  imports: [FormsModule, RouterLink, CustomerStateComponent, StatusMessageComponent],
  template: `
    <div class="tf-section-head">
      <div>
        <span class="tf-kicker">COMMANDE & RÈGLEMENT</span>
        <h2>Paiement</h2>
        <p class="tf-subtitle">Vérifiez le récapitulatif de vos places et l’état du paiement.</p>
      </div>
      <div class="row">
        <a class="btn btn--secondary btn--sm" routerLink="/customer/history">← Mes réservations</a>
        <button
          class="btn btn--secondary btn--sm"
          [disabled]="busy() || state.isLoading()"
          (click)="refresh()"
        >
          Actualiser
        </button>
      </div>
    </div>

    <app-customer-state [source]="state" />

    @if (state.hasValue()) {
      @let s = state.value();
      @let b = s.booking;
      <div class="tf-checkout-grid">
        <article class="tf-card">
          <div class="tf-card__cover">
            <div class="tf-card__top">
              <span class="tf-kicker" style="color: #c6f46c; margin: 0;">ÉVÉNEMENT RÉSERVÉ</span>
              <span [class]="bookingBadge[b.status]">Réservation · {{ labels[b.status] }}</span>
            </div>
            <h3>{{ b.eventTitle }}</h3>
            <p class="tf-mono">Réf. {{ b.id }}</p>
          </div>

          <div class="tf-card__body">
            @if (b.lines.length > 0) {
              <div class="tf-stack" style="gap: 0.5rem;">
                @for (line of b.lines; track line.id) {
                  <div class="tf-kv-tile" style="display: flex; justify-content: space-between; align-items: center;">
                    <div>
                      <span>Catégorie</span>
                      <strong>{{ line.tierLabel || 'Standard' }}</strong>
                    </div>
                    <strong style="color: #4821bb;">{{ line.quantity }} × {{ price(line.unitPrice) }}</strong>
                  </div>
                }
              </div>
            }

            <div class="tf-kv-grid">
              <div class="tf-kv-tile">
                <span>Nombre de places</span>
                <strong>{{ b.quantity }} billet(s)</strong>
              </div>
              <div class="tf-kv-tile">
                <span>Montant total</span>
                <strong style="color: #4821bb; font-size: 1.05rem;">Total {{ price(b.totalPrice) }}</strong>
              </div>
            </div>
          </div>
        </article>

        <div class="tf-stack">
          <article class="tf-card tf-card--accent-violet">
            <div class="tf-card__body">
              <div class="tf-card__top">
                <div>
                  <span class="tf-kicker">STATUT DU RÈGLEMENT</span>
                  <h3>Suivi du paiement</h3>
                </div>
                @if (result(s); as p) {
                  <span [class]="outcomeBadge[p.status]" role="status">{{ outcomes[p.status] }}</span>
                }
              </div>

              @if (result(s); as p) {
                <div class="tf-kv-grid">
                  <div class="tf-kv-tile">
                    <span>Résultat</span>
                    <strong>{{ outcomes[p.status] }}</strong>
                  </div>
                  <div class="tf-kv-tile">
                    <span>Transaction</span>
                    <strong class="tf-mono">#{{ p.id.slice(0, 8) }}</strong>
                  </div>
                </div>
              }

              @if (b.status === 'CONFIRMED') {
                <p role="status" style="color: #166534; font-weight: 650;">
                  Réservation confirmée. L’émission des billets peut prendre quelques instants.
                </p>
                <div class="tf-card__actions">
                  <a class="btn btn--primary btn--sm" routerLink="/customer/tickets">Voir mes billets →</a>
                  <a class="btn btn--secondary btn--sm" [routerLink]="['/bookings', b.id]">Suivi réservation</a>
                </div>
              } @else if (waiting(s)) {
                <p role="status">Mise à jour de la réservation en attente. Actualisez si nécessaire.</p>
              } @else if (b.status === 'PENDING' && !payable(s)) {
                <p>Paiement indisponible. Vérifiez l’état de la réservation.</p>
              }
            </div>

            @if (payable(s)) {
              <form (ngSubmit)="pay()" style="display: grid; gap: 0.75rem; padding-top: 0.75rem; border-top: 1px dashed #e5e0f0;">
                @if (s.hold.expiresAt) {
                  <div class="tf-kv-tile">
                    <span>Échéance du blocage</span>
                    <strong>Places retenues jusqu’au {{ date(s.hold.expiresAt) }}</strong>
                  </div>
                }
                <button class="btn btn--primary" [disabled]="busy()">
                  {{ busy() ? 'Traitement…' : 'Confirmer le paiement' }}
                </button>
              </form>
            }
          </article>

          @if (error()) {
            <app-status-message mode="error" [title]="uiMessage('payment.error')" [message]="error()" />
          }
        </div>
      </div>
    }
  `,
})
export class PaymentComponent {
  readonly uiMessage = uiMessage;
  id = input.required<string>();
  private bookings = inject(BookingApiService);
  private payments = inject(PaymentApiService);
  private keys = inject(OperationKeyService);
  private destroy = inject(DestroyRef);
  private submitted = signal<PaymentAttemptResponse | null>(null);
  private revision = signal(0);
  busy = signal(false);
  error = signal('');
  price = formatPriceEur;
  date = formatEventDate;
  labels = bookingLabels;
  bookingBadge = BOOKING_BADGES;
  outcomeBadge = OUTCOME_BADGES;
  outcomes = {
    PENDING: 'Paiement en attente',
    FAILED: 'Paiement refusé',
    SUCCEEDED: 'Paiement accepté',
  };
  result = attempt;
  waiting = waiting;
  // A new refresh cancels the previous stream, including any outstanding timer.
  state = rxResource({
    params: () => ({ id: this.id(), revision: this.revision() }),
    stream: ({ params: { id } }) => {
      const read = () =>
        forkJoin({
          booking: this.bookings.get(id),
          hold: this.bookings.getBookingHold(id),
          attempts: this.payments.mine(),
        });
      return read().pipe(
        map((snapshot) => this.withSubmitted(snapshot)),
        expand((snapshot, index) => {
          if (index >= 10 || !waiting(snapshot)) return EMPTY;
          // After a terminal provider result only Booking can advance the workflow.
          const payment = attempt(snapshot);
          return timer(2000).pipe(
            switchMap(() =>
              payment && payment.status !== 'PENDING'
                ? this.bookings.get(id).pipe(map((booking) => ({ ...snapshot, booking })))
                : read(),
            ),
          );
        }),
      );
    },
  });
  private withSubmitted(snapshot: Snapshot) {
    const p = this.submitted();
    return p && p.bookingId === snapshot.booking.id && !snapshot.attempts.some((a) => a.id === p.id)
      ? { ...snapshot, attempts: [p, ...snapshot.attempts] }
      : snapshot;
  }
  payable(s: Snapshot) {
    return (
      !attempt(s) &&
      s.booking.status === 'PENDING' &&
      s.hold.payable &&
      resolveBookingState(s.hold, Date.parse(s.hold.serverTime)) === 'PENDING_PAYMENT'
    );
  }
  refresh() {
    this.error.set('');
    this.revision.update((n) => n + 1);
  }
  pay() {
    if (this.busy() || !this.state.hasValue() || !this.payable(this.state.value())) return;
    const bookingId = this.state.value().booking.id;
    const operation = this.keys.begin('payment', bookingId);
    this.busy.set(true);
    this.error.set('');
    this.payments
      .create({ bookingId, idempotencyKey: operation.key })
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe({
        next: (p) => {
          operation.complete();
          this.submitted.set(p);
          this.refresh();
          this.busy.set(false);
        },
        error: (e) => {
          this.error.set(customerError(e));
          this.busy.set(false);
        },
      });
  }
}
