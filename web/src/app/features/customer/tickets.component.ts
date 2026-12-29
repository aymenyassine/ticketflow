import { Component, inject, input } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { TicketApiService, PersonalTicket } from '../../core/api/ticket-api.service';
import { formatEventDate } from '../../shared/availability';
import { LoadingStateComponent } from '../../shared/loading-state/loading-state.component';
import { CustomerStateComponent } from './customer-state.component';

const labels: Record<PersonalTicket['status'], string> = {
  VALID: 'Valide',
  USED: 'Utilisé',
  CANCELLED: 'Annulé',
};
function personalTickets() {
  const api = inject(TicketApiService);
  return rxResource({ stream: () => api.mine() });
}

@Component({
  imports: [RouterLink, CustomerStateComponent, LoadingStateComponent],
  template: `<div class="row">
      <h2>Mes billets</h2>
      <button
        class="btn btn--secondary"
        (click)="tickets.reload()"
        [disabled]="tickets.isLoading()"
      >
        Actualiser
      </button>
    </div>
    <app-customer-state [source]="tickets" />
    @if (tickets.hasValue()) {
      <div class="grid">
        @for (t of tickets.value(); track t.id) {
          <article class="vip-pass">
            <div class="row">
              <h3>Billet {{ t.id.slice(0, 8) }}</h3>
              <strong
                class="vip-pass__badge"
                [class.vip-pass__badge--valid]="t.status === 'VALID'"
                [class.vip-pass__badge--used]="t.status === 'USED'"
                [class.vip-pass__badge--cancelled]="t.status === 'CANCELLED'"
              >
                {{ labels[t.status] }}
              </strong>
            </div>
            <p>Émis le {{ date(t.issuedAt) }}</p>
            <p>Réservation {{ t.bookingId }}</p>
            <hr class="vip-pass__divider" aria-hidden="true" />
            <a [routerLink]="['/customer/tickets', t.id]">Ouvrir le billet</a>
          </article>
        } @empty {
          <app-loading-state
            mode="empty"
            title="Aucun billet émis"
            message="Après confirmation de votre réservation, actualisez cette page."
          />
        }
      </div>
    }`,
})
export class TicketListComponent {
  tickets = personalTickets();
  labels = labels;
  date = formatEventDate;
}

@Component({
  imports: [RouterLink, CustomerStateComponent],
  template: `<h2>Mon billet</h2>
    <app-customer-state [source]="tickets" />
    @if (tickets.hasValue()) {
      @if (selected(); as t) {
        <article class="vip-pass">
          <div class="row">
            <h3>{{ labels[t.status] }}</h3>
            <span
              class="vip-pass__badge"
              [class.vip-pass__badge--valid]="t.status === 'VALID'"
              [class.vip-pass__badge--used]="t.status === 'USED'"
              [class.vip-pass__badge--cancelled]="t.status === 'CANCELLED'"
            >
              VIP Pass
            </span>
          </div>
          <p>Billet {{ t.id }} · Émis le {{ date(t.issuedAt) }}</p>
          <p>Événement {{ t.eventId }}</p>
          <p>Réservation {{ t.bookingId }}</p>
          @if (t.status === 'VALID' && t.code) {
            <hr class="vip-pass__divider" aria-hidden="true" />
            <p>Code personnel à présenter au contrôle</p>
            <code class="vip-pass__code">{{ t.code }}</code>
          }
        </article>
      } @else {
        <p role="alert">Billet introuvable ou accès refusé.</p>
      }
    }
    <a routerLink="/customer/tickets">Retour à mes billets</a>`,
})
export class TicketDetailComponent {
  id = input.required<string>();
  tickets = personalTickets();
  selected() {
    return this.tickets.value()?.find((t) => t.id === this.id());
  }
  labels = labels;
  date = formatEventDate;
}
