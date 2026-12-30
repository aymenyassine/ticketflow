import { Component, inject, input, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { PaymentApiService, type PaymentAttemptResponse } from '../../core/api/payment-api.service';
import { NotificationApiService } from '../../core/api/notification-api.service';
import { formatEventDate } from '../../shared/availability';
import { LoadingStateComponent } from '../../shared/loading-state/loading-state.component';
import { ModalDialogComponent } from '../../shared/modal-dialog/modal-dialog.component';
import { CustomerStateComponent } from './customer-state.component';

function paymentPrice(amount: number, currency: string): string {
  try {
    return new Intl.NumberFormat('fr-FR', { style: 'currency', currency }).format(amount);
  } catch {
    return `${amount} ${currency}`;
  }
}

const PAYMENT_BADGES: Record<PaymentAttemptResponse['status'], string> = {
  SUCCEEDED: 'tf-badge tf-badge--success',
  PENDING: 'tf-badge tf-badge--warning',
  FAILED: 'tf-badge tf-badge--danger',
};

const PAYMENT_ACCENTS: Record<PaymentAttemptResponse['status'], string> = {
  SUCCEEDED: 'tf-card tf-card--interactive tf-card--accent-teal',
  PENDING: 'tf-card tf-card--interactive tf-card--accent-violet',
  FAILED: 'tf-card tf-card--interactive tf-card--accent-danger',
};

const CHANNEL_LABELS: Record<string, string> = {
  EMAIL: 'E-mail',
  IN_APP: 'Application',
  TELEGRAM: 'Telegram',
};

const NOTIFICATION_STATUS_LABELS: Record<string, string> = {
  SENT: 'Envoyée',
  PENDING: 'En cours',
  SKIPPED_OPT_OUT: 'Désactivée (préférences)',
  FAILED: 'Échec',
  DLQ: 'Non délivrée',
};

const NOTIFICATION_BADGES: Record<string, string> = {
  SENT: 'tf-badge tf-badge--success',
  PENDING: 'tf-badge tf-badge--warning',
  SKIPPED_OPT_OUT: 'tf-badge tf-badge--muted',
  FAILED: 'tf-badge tf-badge--danger',
  DLQ: 'tf-badge tf-badge--danger',
};

const SUBJECT_TRANSLATIONS: Record<string, string> = {
  'Your ticket is ready': 'Votre billet est prêt',
  'Booking confirmed': 'Réservation confirmée',
  'Booking cancelled': 'Réservation annulée',
  'Booking expired': 'Réservation expirée',
  'Payment received': 'Paiement confirmé',
  'Payment failed': 'Paiement refusé',
};

@Component({
  imports: [RouterLink, CustomerStateComponent, LoadingStateComponent, ModalDialogComponent],
  template: `
    <div class="tf-section-head">
      <div>
        <span class="tf-kicker">TRANSACTIONS</span>
        <h2>Mes paiements</h2>
        <p class="tf-subtitle">Consultez le détail de chaque reçu directement en fenêtre rapide.</p>
      </div>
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
      @if (payments.value().length > 0) {
        <div class="tf-card-grid">
          @for (p of payments.value(); track p.id) {
            <article [class]="cardClass[p.status]">
              <div class="tf-card__body">
                <div class="tf-card__top">
                  <div>
                    <span class="tf-kicker"> PAIEMENT #{{ p.id.slice(0, 8) }} </span>
                    <div class="tf-card__amount">{{ price(p.amount, p.currency) }}</div>
                  </div>
                  <span [class]="badgeClass[p.status]">{{ labels[p.status] }}</span>
                </div>

                <div class="tf-kv-grid">
                  <div class="tf-kv-tile">
                    <span>Date</span>
                    <strong>{{ date(p.createdAt) }}</strong>
                  </div>
                  <div class="tf-kv-tile">
                    <span>Réservation</span>
                    <strong class="tf-mono" [title]="p.bookingId">#{{ p.bookingId.slice(0, 8) }}</strong>
                  </div>
                </div>
              </div>

              <div class="tf-card__actions">
                <button
                  type="button"
                  class="tf-pill-link tf-pill-link--dark"
                  style="cursor: pointer;"
                  (click)="selectedPayment.set(p)"
                >
                  Détail du paiement
                </button>
                <a class="tf-pill-link" [routerLink]="['/customer/payment', p.bookingId]">
                  Commande
                </a>
              </div>
            </article>
          }
        </div>
      } @else {
        <app-loading-state
          mode="empty"
          title="Aucun paiement pour le moment"
          message="Vos règlements apparaîtront ici dès votre première réservation."
        />
      }
    }

    @if (selectedPayment(); as p) {
      <app-modal-dialog
        kicker="REÇU DE TRANSACTION"
        [title]="'Paiement #' + p.id.slice(0, 8)"
        (closed)="selectedPayment.set(null)"
      >
        <div class="tf-stack">
          <div class="row">
            <div class="tf-card__amount">{{ price(p.amount, p.currency) }}</div>
            <span [class]="badgeClass[p.status]">{{ labels[p.status] }}</span>
          </div>

          <div class="tf-kv-grid">
            <div class="tf-kv-tile">
              <span>Référence paiement</span>
              <strong class="tf-mono">{{ p.id }}</strong>
            </div>
            <div class="tf-kv-tile">
              <span>Réservation liée</span>
              <strong class="tf-mono">{{ p.bookingId }}</strong>
            </div>
            <div class="tf-kv-tile">
              <span>Créé le</span>
              <strong>{{ date(p.createdAt) }}</strong>
            </div>
            <div class="tf-kv-tile">
              <span>Mis à jour le</span>
              <strong>{{ date(p.updatedAt) }}</strong>
            </div>
            @if (p.providerReference) {
              <div class="tf-kv-tile">
                <span>Référence fournisseur</span>
                <strong class="tf-mono">{{ p.providerReference }}</strong>
              </div>
            }
            @if (p.failureReason) {
              <div class="tf-kv-tile">
                <span>Motif</span>
                <strong>{{ p.failureReason }}</strong>
              </div>
            }
          </div>

          <div class="tf-card__actions">
            <a class="btn btn--primary btn--sm" [routerLink]="['/customer/payment', p.bookingId]">
              Suivi de la commande →
            </a>
          </div>
        </div>
      </app-modal-dialog>
    }
  `,
})
export class PaymentsComponent {
  private api = inject(PaymentApiService);
  payments = rxResource({ stream: () => this.api.mine() });
  selectedPayment = signal<PaymentAttemptResponse | null>(null);
  date = formatEventDate;
  price = paymentPrice;
  labels = { PENDING: 'En attente', SUCCEEDED: 'Réussi', FAILED: 'Échoué' };
  badgeClass = PAYMENT_BADGES;
  cardClass = PAYMENT_ACCENTS;
}

@Component({
  imports: [RouterLink, CustomerStateComponent],
  template: `
    <div class="tf-centered-card">
      <div class="tf-section-head">
        <div>
          <span class="tf-kicker">REÇU DE TRANSACTION</span>
          <h2>Détail du paiement</h2>
        </div>
        <a class="btn btn--secondary btn--sm" routerLink="/customer/payments">← Mes paiements</a>
      </div>

      <app-customer-state [source]="payment" />

      @if (payment.hasValue()) {
        @let p = payment.value();
        <article class="tf-card">
          <div class="tf-card__dark-head">
            <div>
              <span class="tf-kicker">MONTANT RÉGLÉ</span>
              <h3 style="font-size: 1.65rem; margin-top: 0.2rem;">{{ price(p.amount, p.currency) }}</h3>
            </div>
            <span [class]="badgeClass[p.status]">{{ labels[p.status] }}</span>
          </div>

          <div class="tf-kv-grid">
            <div class="tf-kv-tile">
              <span>Référence paiement</span>
              <strong class="tf-mono">{{ p.id }}</strong>
            </div>
            <div class="tf-kv-tile">
              <span>Réservation liée</span>
              <strong class="tf-mono">{{ p.bookingId }}</strong>
            </div>
            <div class="tf-kv-tile">
              <span>Créé le</span>
              <strong>{{ date(p.createdAt) }}</strong>
            </div>
            <div class="tf-kv-tile">
              <span>Mis à jour le</span>
              <strong>{{ date(p.updatedAt) }}</strong>
            </div>
            @if (p.providerReference) {
              <div class="tf-kv-tile">
                <span>Référence fournisseur</span>
                <strong class="tf-mono">{{ p.providerReference }}</strong>
              </div>
            }
            @if (p.failureReason) {
              <div class="tf-kv-tile">
                <span>Motif</span>
                <strong>{{ p.failureReason }}</strong>
              </div>
            }
          </div>

          <div class="tf-card__actions">
            <a class="btn btn--primary btn--sm" [routerLink]="['/customer/payment', p.bookingId]">
              Suivi de la commande →
            </a>
            <a class="btn btn--secondary btn--sm" routerLink="/customer/payments">
              Retour aux paiements
            </a>
          </div>
        </article>
      }
    </div>
  `,
})
export class PaymentDetailComponent {
  private api = inject(PaymentApiService);
  id = input.required<string>();
  payment = rxResource({ params: () => this.id(), stream: ({ params }) => this.api.get(params) });
  date = formatEventDate;
  price = paymentPrice;
  labels = { PENDING: 'En attente', SUCCEEDED: 'Réussi', FAILED: 'Échoué' };
  badgeClass = PAYMENT_BADGES;
}

@Component({
  imports: [RouterLink, CustomerStateComponent, LoadingStateComponent],
  template: `
    <div class="tf-section-head">
      <div>
        <span class="tf-kicker">CENTRE D’ACTIVITÉ</span>
        <h2>Notifications</h2>
        <p class="tf-subtitle">Suivi des e-mails PDF et alertes envoyés selon vos préférences.</p>
      </div>
      <div class="row">
        <a class="btn btn--secondary btn--sm" routerLink="/customer/settings">Gérer mes canaux</a>
        <button
          class="btn btn--secondary btn--sm"
          [disabled]="notifications.isLoading()"
          (click)="notifications.reload()"
        >
          Actualiser
        </button>
      </div>
    </div>

    <app-customer-state [source]="notifications" />

    @if (notifications.hasValue()) {
      @if (notifications.value().length > 0) {
        <div class="tf-card-grid">
          @for (n of notifications.value(); track n.id) {
            <article [class]="n.status === 'SENT' ? 'tf-card tf-card--accent-violet' : 'tf-card tf-card--accent-dark'">
              <div class="tf-card__body">
                <div class="tf-card__top">
                  <span class="tf-badge tf-badge--muted">{{ channelLabel(n.channel) }}</span>
                  <span [class]="statusBadge(n.status)">{{ statusLabel(n.status) }}</span>
                </div>

                <h3>{{ formatSubject(n.subject, n.eventType) }}</h3>

                <div class="tf-kv-grid">
                  <div class="tf-kv-tile">
                    <span>Date d’envoi</span>
                    <strong>{{ date(n.createdAt) }}</strong>
                  </div>
                  <div class="tf-kv-tile">
                    <span>Événement métier</span>
                    <strong>{{ eventLabel(n.eventType) }}</strong>
                  </div>
                </div>
              </div>
            </article>
          }
        </div>
      } @else {
        <app-loading-state
          mode="empty"
          title="Aucune notification pour le moment"
          message="Vos confirmations de réservation et billets PDF apparaîtront ici."
        />
      }
    }
  `,
})
export class NotificationsComponent {
  private api = inject(NotificationApiService);
  notifications = rxResource({ stream: () => this.api.mine() });
  date = formatEventDate;

  channelLabel(channel: string): string {
    return CHANNEL_LABELS[channel] ?? channel;
  }

  statusLabel(status: string): string {
    return NOTIFICATION_STATUS_LABELS[status] ?? status;
  }

  statusBadge(status: string): string {
    return NOTIFICATION_BADGES[status] ?? 'tf-badge tf-badge--muted';
  }

  formatSubject(subject: string | null | undefined, eventType: string): string {
    if (subject && SUBJECT_TRANSLATIONS[subject]) {
      return SUBJECT_TRANSLATIONS[subject];
    }
    return subject || this.eventLabel(eventType);
  }

  eventLabel(eventType: string): string {
    switch (eventType) {
      case 'TicketIssued':
        return 'Émission billet';
      case 'BookingConfirmed':
        return 'Confirmation';
      case 'BookingCancelled':
        return 'Annulation';
      case 'PaymentSucceeded':
        return 'Paiement accepté';
      case 'PaymentFailed':
        return 'Paiement échoué';
      default:
        return eventType;
    }
  }
}
