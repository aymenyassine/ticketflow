import { Component, inject, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { BookingApiService, BookingResponse, BookingStatus } from '../../core/api/booking-api.service';
import { isApiError } from '../../core/api/event-api.service';
import { PersonalTicket, TicketApiService } from '../../core/api/ticket-api.service';
import { formatEventDate, formatPriceEur } from '../../shared/availability';
import { BookingStateComponent } from '../../shared/booking-state/booking-state.component';
import { LoadingStateComponent } from '../../shared/loading-state/loading-state.component';
import { ModalDialogComponent } from '../../shared/modal-dialog/modal-dialog.component';
import { StatusMessageComponent } from '../../shared/status-message/status-message.component';
import { CustomerStateComponent } from './customer-state.component';
import { TicketPassCardComponent } from './tickets.component';

export const bookingLabels: Record<BookingStatus, string> = {
  PENDING: 'En attente',
  CONFIRMED: 'Confirmée',
  CANCELLED: 'Annulée',
  EXPIRED: 'Expirée',
};

const statusBadges: Record<BookingStatus, string> = {
  CONFIRMED: 'tf-badge tf-badge--success',
  PENDING: 'tf-badge tf-badge--warning',
  CANCELLED: 'tf-badge tf-badge--danger',
  EXPIRED: 'tf-badge tf-badge--muted',
};

const statusCards: Record<BookingStatus, string> = {
  CONFIRMED: 'tf-card tf-card--interactive tf-card--accent-teal',
  PENDING: 'tf-card tf-card--interactive tf-card--accent-violet',
  CANCELLED: 'tf-card tf-card--interactive tf-card--accent-danger',
  EXPIRED: 'tf-card tf-card--interactive tf-card--accent-dark',
};

@Component({
  imports: [
    RouterLink,
    LoadingStateComponent,
    ModalDialogComponent,
    StatusMessageComponent,
    CustomerStateComponent,
    BookingStateComponent,
    TicketPassCardComponent,
  ],
  template: `
    <div class="tf-section-head">
      <div>
        <span class="tf-kicker">MES ACTIVITÉS</span>
        <h2>Historique des réservations</h2>
        <p class="tf-subtitle">Consultez le suivi ou le QR Code de vos billets directement en fenêtre rapide.</p>
      </div>
      <button
        class="btn btn--secondary"
        [disabled]="bookings.isLoading() || tickets.isLoading()"
        (click)="bookings.reload(); tickets.reload()"
      >
        Actualiser
      </button>
    </div>

    @if (cancelBanner()) {
      <app-status-message mode="success" title="Annulation & remboursement enregistrés" [message]="cancelBanner()" />
    }
    @if (cancelError()) {
      <app-status-message mode="error" title="Annulation impossible" [message]="cancelError()" />
    }

    <app-customer-state [source]="bookings" />

    @if (bookings.error()) {
      <a class="btn btn--secondary btn--sm" routerLink="/customer/profile">
        Vérifier ou créer mon profil
      </a>
    }

    @if (bookings.hasValue()) {
      @if (bookings.value().length > 0) {
        <div class="tf-card-grid--wide">
          @for (b of bookings.value(); track b.id) {
            <article [class]="cardClass[b.status]">
              <div class="tf-card__body">
                <div class="tf-card__top">
                  <div>
                    <span class="tf-kicker">COMMANDE #{{ b.id.slice(0, 8) }}</span>
                    <h3>{{ b.eventTitle }}</h3>
                  </div>
                  <span [class]="badgeClass[b.status]">{{ labels[b.status] }}</span>
                </div>

                <div class="tf-kv-grid">
                  <div class="tf-kv-tile">
                    <span>Places</span>
                    <strong>{{ b.quantity }} billet(s)</strong>
                  </div>
                  <div class="tf-kv-tile">
                    <span>Montant</span>
                    <strong style="color: #4821bb;">{{ price(b.totalPrice) }}</strong>
                  </div>
                  <div class="tf-kv-tile" style="grid-column: 1 / -1;">
                    <span>Réservée le</span>
                    <strong>{{ date(b.createdAt) }}</strong>
                  </div>
                </div>
              </div>

              <div class="tf-card__actions">
                <a class="tf-pill-link tf-pill-link--dark" [routerLink]="['/customer/payment', b.id]">
                  {{ b.status === 'PENDING' ? 'Paiement et résultat →' : 'Détail de la commande' }}
                </a>
                <button
                  type="button"
                  class="tf-pill-link"
                  style="cursor: pointer;"
                  (click)="modalBookingId.set(b.id)"
                >
                  État et suivi
                </button>

                @if (b.status === 'PENDING') {
                  <button
                    type="button"
                    class="tf-pill-link"
                    style="cursor: pointer; color: #b91c1c; border-color: rgb(239 68 68 / 0.35);"
                    [disabled]="cancellingId() === b.id"
                    (click)="cancelPendingBooking(b.id)"
                  >
                    {{ cancellingId() === b.id ? 'Annulation…' : 'Annuler' }}
                  </button>
                }

                @if (b.status === 'CONFIRMED' && validTicketsFor(b.id).length > 0) {
                  <button
                    type="button"
                    class="tf-pill-link"
                    style="cursor: pointer; color: #b91c1c; border-color: rgb(239 68 68 / 0.35);"
                    data-testid="open-cancel-tickets-modal"
                    [disabled]="cancellingId() === b.id"
                    (click)="openCancelModal(b)"
                  >
                    Annuler / Rembourser
                  </button>
                }

                @if (b.status === 'CONFIRMED') {
                  @if (tickets.error()) {
                    <a class="tf-pill-link" routerLink="/customer/tickets">Consulter mes billets</a>
                  } @else if (tickets.hasValue()) {
                    @for (ticket of tickets.value(); track ticket.id) {
                      @if (ticket.bookingId === b.id) {
                        <a
                          class="tf-pill-link"
                          [routerLink]="['/customer/tickets', ticket.id]"
                          (click)="openTicketModal($event, ticket)"
                        >
                          Billet #{{ ticket.id.slice(0, 8) }} (QR)
                        </a>
                      }
                    }
                    @if (!issued(b.id)) {
                      <span class="tf-badge tf-badge--warning">Émission des billets en attente</span>
                    }
                  }
                }
              </div>
            </article>
          }
        </div>
      } @else {
        <div class="tf-stack" style="justify-items: start;">
          <app-loading-state
            mode="empty"
            title="Aucune réservation"
            message="Choisissez un événement dans le catalogue."
          />
          <a class="btn btn--primary" routerLink="/catalog">Découvrir les événements ↗</a>
        </div>
      }
    }

    @if (modalBookingId(); as activeId) {
      <app-modal-dialog
        kicker="SUIVI EN DIRECT"
        [title]="'État de la réservation #' + activeId.slice(0, 8)"
        [wide]="true"
        (closed)="modalBookingId.set(null)"
      >
        <app-booking-state [id]="activeId" />
      </app-modal-dialog>
    }

    @if (modalTicket(); as activeTicket) {
      <app-modal-dialog
        kicker="CONTRÔLE D’ACCÈS"
        [title]="'Mon billet #' + activeTicket.id.slice(0, 8)"
        [wide]="true"
        (closed)="modalTicket.set(null)"
      >
        <app-ticket-pass-card [ticket]="activeTicket" />
      </app-modal-dialog>
    }

    @if (cancelModalBooking(); as target) {
      <app-modal-dialog
        kicker="ANNULATION & REMBOURSEMENT"
        [title]="'Sélectionner les billets à annuler — ' + target.eventTitle"
        [wide]="true"
        (closed)="cancelModalBooking.set(null)"
      >
        <div style="display: grid; gap: 0.9rem; color: #f4f0ff;">
          <p style="margin: 0; font-size: 0.9rem; color: #d5cde8;">
            Précisez le ou les billets que vous souhaitez annuler. Un remboursement automatique est enregistré
            (aucun débit réel sur cette plateforme) et un e-mail de confirmation avec le détail du remboursement vous sera envoyé.
          </p>

          @if (validTicketsFor(target.id).length > 1) {
            <div style="display: flex; justify-content: flex-end;">
              <button type="button" class="btn btn--secondary btn--sm" (click)="selectAllValid(target.id)">
                Tout sélectionner ({{ validTicketsFor(target.id).length }})
              </button>
            </div>
          }

          <div style="display: grid; gap: 0.55rem;">
            @for (t of ticketsForBooking(target.id); track t.id; let idx = $index) {
              <label
                style="display: flex; align-items: center; justify-content: space-between; gap: 0.75rem;
                       padding: 0.75rem 0.95rem; border-radius: 0.85rem; cursor: pointer;
                       background: rgb(255 255 255 / 0.06); border: 1px solid rgb(255 255 255 / 0.14);"
              >
                <span style="display: flex; align-items: center; gap: 0.65rem;">
                  <input
                    type="checkbox"
                    [disabled]="t.status !== 'VALID'"
                    [checked]="selectedTicketIds().includes(t.id)"
                    (change)="toggleTicketSelection(t.id)"
                  />
                  <span>
                    <strong>Billet #{{ idx + 1 }} · {{ t.id.slice(0, 8) }}</strong>
                    <small style="display: block; color: #b9b1ce;">Émis le {{ date(t.issuedAt) }}</small>
                  </span>
                </span>
                <span [class]="t.status === 'VALID' ? 'tf-badge tf-badge--success' : 'tf-badge tf-badge--muted'">
                  {{ t.status === 'VALID' ? 'Valide' : t.status === 'USED' ? 'Déjà scanné' : 'Annulé' }}
                </span>
              </label>
            }
          </div>

          <div style="display: flex; justify-content: flex-end; gap: 0.6rem; margin-top: 0.35rem;">
            <button type="button" class="btn btn--secondary" (click)="cancelModalBooking.set(null)">
              Fermer
            </button>
            <button
              type="button"
              class="btn btn--primary"
              data-testid="confirm-cancel-tickets"
              [disabled]="selectedTicketIds().length === 0 || cancellingId() === target.id"
              (click)="confirmSelectiveCancel()"
            >
              {{ cancellingId() === target.id ? 'Annulation…' : 'Confirmer l’annulation (' + selectedTicketIds().length + ')' }}
            </button>
          </div>
        </div>
      </app-modal-dialog>
    }
  `,
})
export class HistoryComponent {
  private api = inject(BookingApiService);
  private ticketApi = inject(TicketApiService);
  bookings = rxResource({ stream: () => this.api.mine() });
  tickets = rxResource({ stream: () => this.ticketApi.mine() });
  modalBookingId = signal<string | null>(null);
  modalTicket = signal<PersonalTicket | null>(null);
  cancelModalBooking = signal<BookingResponse | null>(null);
  selectedTicketIds = signal<readonly string[]>([]);
  cancellingId = signal<string | null>(null);
  cancelBanner = signal('');
  cancelError = signal('');

  issued(id: string) {
    return this.tickets.value()?.some((t) => t.bookingId === id);
  }

  ticketsForBooking(bookingId: string): PersonalTicket[] {
    return (this.tickets.value() ?? []).filter((t) => t.bookingId === bookingId);
  }

  validTicketsFor(bookingId: string): PersonalTicket[] {
    return this.ticketsForBooking(bookingId).filter((t) => t.status === 'VALID');
  }

  openCancelModal(booking: BookingResponse): void {
    this.cancelBanner.set('');
    this.cancelError.set('');
    const valid = this.validTicketsFor(booking.id);
    this.selectedTicketIds.set(valid.length === 1 ? [valid[0].id] : []);
    this.cancelModalBooking.set(booking);
  }

  selectAllValid(bookingId: string): void {
    this.selectedTicketIds.set(this.validTicketsFor(bookingId).map((t) => t.id));
  }

  toggleTicketSelection(ticketId: string): void {
    this.selectedTicketIds.update((list) =>
      list.includes(ticketId) ? list.filter((id) => id !== ticketId) : [...list, ticketId],
    );
  }

  cancelPendingBooking(id: string): void {
    if (this.cancellingId()) return;
    this.cancellingId.set(id);
    this.cancelBanner.set('');
    this.cancelError.set('');
    this.api.cancelBooking(id).subscribe({
      next: () => {
        this.cancellingId.set(null);
        this.cancelBanner.set('Réservation en attente annulée.');
        this.bookings.reload();
        this.tickets.reload();
      },
      error: (err: unknown) => {
        this.cancellingId.set(null);
        this.cancelError.set(isApiError(err) ? err.detail : 'Impossible d’annuler cette réservation.');
      },
    });
  }

  confirmSelectiveCancel(): void {
    const target = this.cancelModalBooking();
    const ids = this.selectedTicketIds();
    if (!target || ids.length === 0 || this.cancellingId()) return;

    this.cancellingId.set(target.id);
    this.cancelBanner.set('');
    this.cancelError.set('');
    this.api.cancelBooking(target.id, ids).subscribe({
      next: () => {
        this.cancellingId.set(null);
        this.cancelModalBooking.set(null);
        this.cancelBanner.set(
          `${ids.length} billet(s) annulé(s). Le remboursement est validé et un e-mail de confirmation vient d’être envoyé.`,
        );
        this.bookings.reload();
        this.tickets.reload();
      },
      error: (err: unknown) => {
        this.cancellingId.set(null);
        this.cancelModalBooking.set(null);
        this.cancelError.set(
          isApiError(err) ? err.detail : 'Impossible d’annuler les billets sélectionnés.',
        );
      },
    });
  }

  openTicketModal(event: MouseEvent, ticket: PersonalTicket): void {
    if (event.button === 0 && !event.metaKey && !event.ctrlKey && !event.shiftKey && !event.altKey) {
      event.preventDefault();
      this.modalTicket.set(ticket);
    }
  }

  date = formatEventDate;
  price = formatPriceEur;
  labels = bookingLabels;
  badgeClass = statusBadges;
  cardClass = statusCards;
}
