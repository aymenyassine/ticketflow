import { Component, inject, input } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { PaymentApiService } from '../../core/api/payment-api.service';
import { NotificationApiService } from '../../core/api/notification-api.service';
import { formatEventDate } from '../../shared/availability';
import { CustomerStateComponent } from './customer-state.component';

function paymentPrice(amount: number, currency: string): string {
  try {
    return new Intl.NumberFormat('fr-FR', { style: 'currency', currency }).format(amount);
  } catch {
    return `${amount} ${currency}`;
  }
}

@Component({
  imports: [RouterLink, CustomerStateComponent],
  template: `<div class="row">
      <h2>Mes paiements</h2>
      <button
        class="btn btn--secondary"
        (click)="payments.reload()"
        [disabled]="payments.isLoading()"
      >
        Actualiser
      </button>
    </div>
    <app-customer-state [source]="payments" />
    @if (payments.hasValue()) {
      @for (p of payments.value(); track p.id) {
        <article>
          <h3>{{ price(p.amount, p.currency) }} · {{ labels[p.status] }}</h3>
          <p>{{ date(p.createdAt) }} · Réservation {{ p.bookingId }}</p>
          <a [routerLink]="['/customer/payments', p.id]">Détail du paiement</a>
        </article>
      } @empty {
        <p>Aucun paiement pour le moment.</p>
      }
    }`,
})
export class PaymentsComponent {
  private api = inject(PaymentApiService);
  payments = rxResource({ stream: () => this.api.mine() });
  date = formatEventDate;
  price = paymentPrice;
  labels = { PENDING: 'En attente', SUCCEEDED: 'Réussi', FAILED: 'Échoué' };
}

@Component({
  imports: [RouterLink, CustomerStateComponent],
  template: `<a routerLink="/customer/payments">← Mes paiements</a>
    <h2>Détail du paiement</h2>
    <app-customer-state [source]="payment" />
    @if (payment.hasValue()) {
      @let p = payment.value();
      <article>
        <h3>{{ price(p.amount, p.currency) }}</h3>
        <p>État · {{ labels[p.status] }}</p>
        <p>Référence · {{ p.id }}</p>
        <p>Réservation · {{ p.bookingId }}</p>
        <p>Créé le {{ date(p.createdAt) }}</p>
        <p>Mis à jour le {{ date(p.updatedAt) }}</p>
        @if (p.providerReference) {
          <p>Référence fournisseur · {{ p.providerReference }}</p>
        }
        @if (p.failureReason) {
          <p>Motif · {{ p.failureReason }}</p>
        }
        <a [routerLink]="['/customer/payment', p.bookingId]">Suivi de la commande</a>
      </article>
    }`,
})
export class PaymentDetailComponent {
  private api = inject(PaymentApiService);
  id = input.required<string>();
  payment = rxResource({ params: () => this.id(), stream: ({ params }) => this.api.get(params) });
  date = formatEventDate;
  price = paymentPrice;
  labels = { PENDING: 'En attente', SUCCEEDED: 'Réussi', FAILED: 'Échoué' };
}

@Component({
  imports: [CustomerStateComponent],
  template: `<div class="row">
      <h2>Notifications</h2>
      <button
        class="btn btn--secondary"
        [disabled]="notifications.isLoading()"
        (click)="notifications.reload()"
      >
        Actualiser
      </button>
    </div>
    <app-customer-state [source]="notifications" />
    @if (notifications.hasValue()) {
      @for (n of notifications.value(); track n.id) {
        <article>
          <h3>{{ n.subject || n.eventType }}</h3>
          <p>{{ date(n.createdAt) }} · {{ n.channel }} · {{ n.status }}</p>
        </article>
      } @empty {
        <p>Aucune notification pour le moment.</p>
      }
    }`,
})
export class NotificationsComponent {
  private api = inject(NotificationApiService);
  notifications = rxResource({ stream: () => this.api.mine() });
  date = formatEventDate;
}
