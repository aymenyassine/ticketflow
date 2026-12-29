import { Component, DestroyRef, inject, input, signal } from '@angular/core';
import { rxResource, takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { FormsModule } from '@angular/forms';
import { EMPTY, map, expand, forkJoin, switchMap, timer } from 'rxjs';
import {
  BookingApiService,
  BookingResponse,
  BookingHoldResponse,
} from '../../core/api/booking-api.service';
import {
  PaymentApiService,
  PaymentAttemptResponse,
  CreatePaymentAttemptRequest,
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

@Component({
  imports: [FormsModule, RouterLink, CustomerStateComponent, StatusMessageComponent],
  template: `<div class="row">
      <h2>Paiement simulé</h2>
      <button
        class="btn btn--secondary"
        [disabled]="busy() || state.isLoading()"
        (click)="refresh()"
      >
        Actualiser
      </button>
    </div>
    <app-customer-state [source]="state" />
    @if (state.hasValue()) {
      @let s = state.value(); @let b = s.booking;
      <ol class="checkout-stepper" aria-label="Étapes de réservation">
        <li class="checkout-step checkout-step--done">
          <span class="checkout-step__num">1</span>
          <span class="checkout-step__label">1. Billets</span>
        </li>
        <li
          class="checkout-step"
          [class.checkout-step--done]="b.status === 'CONFIRMED'"
          [class.checkout-step--active]="b.status !== 'CONFIRMED'"
          [attr.aria-current]="b.status !== 'CONFIRMED' ? 'step' : null"
        >
          <span class="checkout-step__num">2</span>
          <span class="checkout-step__label">2. Paiement</span>
        </li>
        <li
          class="checkout-step"
          [class.checkout-step--active]="b.status === 'CONFIRMED'"
          [attr.aria-current]="b.status === 'CONFIRMED' ? 'step' : null"
        >
          <span class="checkout-step__num">3</span>
          <span class="checkout-step__label">3. Confirmation</span>
        </li>
      </ol>
      <article class="checkout-summary">
        <h3>{{ b.eventTitle }}</h3>
        <small>Réf. {{ b.id }}</small>
        @for (line of b.lines; track line.id) {
          <p>{{ line.tierLabel }} · {{ line.quantity }} × {{ price(line.unitPrice) }}</p>
        }
        <div class="row">
          <p>{{ b.quantity }} billet(s)</p>
          <strong>Total {{ price(b.totalPrice) }}</strong>
        </div>
        <p role="status">Réservation · {{ labels[b.status] }}</p>
        @if (result(s); as p) {
          <p role="status">{{ outcomes[p.status] }} · {{ p.amount }} {{ p.currency }}</p>
        }
        @if (b.status === 'CONFIRMED') {
          <p>Réservation confirmée. L’émission des billets peut prendre quelques instants.</p>
          <a routerLink="/customer/tickets">Voir mes billets</a>
        } @else if (waiting(s)) {
          <p role="status">Mise à jour de la réservation en attente. Actualisez si nécessaire.</p>
        } @else if (b.status === 'PENDING' && !payable(s)) {
          <p>Paiement indisponible. Vérifiez l’état de la réservation.</p>
        }
      </article>
      @if (payable(s)) {
        <form (ngSubmit)="pay()">
          @if (s.hold.expiresAt) {
            <p>Places retenues jusqu’au {{ date(s.hold.expiresAt) }}</p>
          }
          <label for="payment-outcome">Scénario du fournisseur simulé</label>
            <select id="payment-outcome" name="outcome" [(ngModel)]="outcome" [disabled]="busy()">
              <option value="SUCCESS">Acceptation</option>
              <option value="FAIL">Refus</option>
            </select>
          <button class="btn btn--primary" [disabled]="busy()">
            {{ busy() ? 'Traitement…' : 'Simuler le paiement' }}
          </button>
        </form>
      }
    }
    @if (error()) {
      <app-status-message mode="error" [title]="uiMessage('payment.error')" [message]="error()" />
    }
    <a routerLink="/customer/history">Retour à mes réservations</a>`,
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
  outcome: CreatePaymentAttemptRequest['simulatedOutcome'] = 'SUCCESS';
  price = formatPriceEur;
  date = formatEventDate;
  labels = bookingLabels;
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
      .create({ bookingId, idempotencyKey: operation.key, simulatedOutcome: this.outcome })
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
