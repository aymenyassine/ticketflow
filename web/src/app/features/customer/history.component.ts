import { Component, inject } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { BookingApiService, BookingStatus } from '../../core/api/booking-api.service';
import { TicketApiService } from '../../core/api/ticket-api.service';
import { formatEventDate, formatPriceEur } from '../../shared/availability';
import { LoadingStateComponent } from '../../shared/loading-state/loading-state.component';
import { CustomerStateComponent } from './customer-state.component';

export const bookingLabels: Record<BookingStatus, string> = {
  PENDING: 'En attente',
  CONFIRMED: 'Confirmée',
  CANCELLED: 'Annulée',
  EXPIRED: 'Expirée',
};

@Component({
  imports: [RouterLink, LoadingStateComponent, CustomerStateComponent],
  template: `<div class="row">
      <h2>Historique des réservations</h2>
      <button
        class="btn btn--secondary"
        [disabled]="bookings.isLoading() || tickets.isLoading()"
        (click)="bookings.reload(); tickets.reload()"
      >
        Actualiser
      </button>
    </div>
    <app-customer-state [source]="bookings" />
    @if (bookings.error()) {
      <a routerLink="/customer/profile">Vérifier ou créer mon profil</a>
    }
    @if (bookings.hasValue()) {
      @for (b of bookings.value(); track b.id) {
        <article>
          <div class="row">
            <h3>{{ b.eventTitle }}</h3>
            <strong>{{ labels[b.status] }}</strong>
          </div>
          <small>Réf. {{ b.id }} · Réservée le {{ date(b.createdAt) }}</small>
          <p>{{ b.quantity }} billet(s) · {{ price(b.totalPrice) }}</p>
          <div class="row">
            <a [routerLink]="['/bookings', b.id]">État et suivi</a>
            <a [routerLink]="['/customer/payment', b.id]">{{
              b.status === 'PENDING' ? 'Paiement et résultat' : 'Détail de la commande'
            }}</a>
            @if (b.status === 'CONFIRMED') {
              @if (tickets.error()) {
                <a routerLink="/customer/tickets">Consulter mes billets</a>
              } @else if (tickets.hasValue()) {
                @for (ticket of tickets.value(); track ticket.id) {
                  @if (ticket.bookingId === b.id) {
                    <a [routerLink]="['/customer/tickets', ticket.id]"
                      >Billet {{ ticket.id.slice(0, 8) }}</a
                    >
                  }
                }
                @if (!issued(b.id)) {
                  <span>Émission des billets en attente</span>
                }
              }
            }
          </div>
        </article>
      } @empty {
        <app-loading-state
          mode="empty"
          title="Aucune réservation"
          message="Choisissez un événement dans le catalogue."
        />
        <a class="btn btn--primary" routerLink="/catalog">Découvrir les événements ↗</a>
      }
    }`,
})
export class HistoryComponent {
  private api = inject(BookingApiService);
  private ticketApi = inject(TicketApiService);
  bookings = rxResource({ stream: () => this.api.mine() });
  tickets = rxResource({ stream: () => this.ticketApi.mine() });
  issued(id: string) {
    return this.tickets.value()?.some((t) => t.bookingId === id);
  }
  date = formatEventDate;
  price = formatPriceEur;
  labels = bookingLabels;
}
