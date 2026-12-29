import { Component, DestroyRef, inject, input, signal } from '@angular/core';
import { rxResource, takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { forkJoin } from 'rxjs';
import { BookingApiService } from '../../core/api/booking-api.service';
import { CustomerApiService } from '../../core/api/customer-api.service';
import { EventApiService, EventTierResponse } from '../../core/api/event-api.service';
import { customerError } from '../../core/api/customer-request';
import { formatEventDate, formatPriceEur, getAvailabilityDisplay } from '../../shared/availability';
import { CustomerStateComponent } from './customer-state.component';
import { OperationKeyService } from './operation-key.service';
import { canRequestBooking } from './booking-availability';
import { FormErrorComponent } from '../../shared/form-error/form-error.component';
import { StatusMessageComponent } from '../../shared/status-message/status-message.component';
import { uiMessage } from '../../shared/i18n/messages';

@Component({
  imports: [
    FormsModule,
    RouterLink,
    CustomerStateComponent,
    FormErrorComponent,
    StatusMessageComponent,
  ],
  template: `<h2>Réserver</h2>
    <app-customer-state [source]="data" />
    @if (data.error()) {
      <a routerLink="/customer/profile">Vérifier ou créer mon profil</a>
    }
    @if (data.hasValue()) {
      @let event = data.value().event;
      <article>
        <h3>{{ event.title }}</h3>
        <p>{{ date(event.startsAt) }} · {{ event.venue }} {{ event.city }}</p>
      </article>
      @if (data.value().profile.status !== 'ACTIVE') {
        <p role="alert">Votre compte ne permet pas de réserver.</p>
      } @else if (!canRequestBooking(event)) {
        <p>Événement indisponible.</p>
      } @else {
        @let choice = selected();
        <form #reservation="ngForm" (ngSubmit)="submit()">
          @if (event.tiers.length) {
            <label for="booking-tier">Tarif</label
            ><select
              id="booking-tier"
              name="tier"
              required
              [ngModel]="choice?.id"
              (ngModelChange)="selection.set($event)"
              [disabled]="busy()"
            >
              @for (item of event.tiers; track item.id) {
                <option [value]="item.id" [disabled]="!open(item)">
                  {{ item.name }} · {{ price(item.price) }} ·
                  {{ availability(item.availability).label }}
                </option>
              }
            </select>
          } @else {
            <p>Tarif unique · {{ price(event.price) }}</p>
          }
          @if ((event.tiers.length || tier()) && !choice) {
            <p role="alert">
              Le tarif demandé est indisponible. Choisissez un tarif dans la liste ou revenez à la
              fiche de l’événement.
            </p>
          }
          @if (choice || !event.tiers.length) {
            <label for="booking-quantity">Quantité (1 à {{ limit(choice) }})</label
            ><input
              id="booking-quantity"
              type="number"
              name="quantity"
              min="1"
              [max]="limit(choice)"
              step="1"
              required
              [(ngModel)]="quantity"
              [disabled]="busy()"
              [attr.aria-invalid]="!valid(choice)"
              [attr.aria-describedby]="'booking-quantity-error'"
            />
            <app-form-error [id]="'booking-quantity-error'" [message]="quantityError(choice)" />
            @if (valid(choice)) {
              <p>
                Estimation pour {{ quantity }} billet(s) ·
                {{ price((choice?.price ?? event.price) * quantity) }}. Montant définitif à l’étape
                suivante.
              </p>
            }
            <button
              class="btn btn--primary"
              [disabled]="busy() || reservation.invalid || !valid(choice)"
            >
              {{ busy() ? 'Réservation en cours…' : 'Confirmer ma demande' }}
            </button>
          }
          @if (error()) {
            <app-status-message
              mode="error"
              [title]="uiMessage('booking.error')"
              [message]="error()"
            />
            <a routerLink="/customer/history">Vérifier mes réservations</a>
          }
        </form>
      }
    }`,
})
export class BookingComponent {
  readonly uiMessage = uiMessage;
  id = input.required<string>();
  tier = input<string>();
  private events = inject(EventApiService);
  private customers = inject(CustomerApiService);
  private bookings = inject(BookingApiService);
  private keys = inject(OperationKeyService);
  private router = inject(Router);
  private destroy = inject(DestroyRef);
  data = rxResource({
    params: () => this.id(),
    stream: ({ params }) =>
      forkJoin({ event: this.events.getPublicEvent(params), profile: this.customers.me() }),
  });
  selection = signal('');
  quantity = 1;
  busy = signal(false);
  error = signal('');
  date = formatEventDate;
  price = formatPriceEur;
  availability = getAvailabilityDisplay;
  canRequestBooking = canRequestBooking;
  selected(): EventTierResponse | undefined {
    const tiers = this.data.value()?.event.tiers ?? [];
    const requested = this.selection() || this.tier();
    return requested
      ? tiers.find((t) => t.id === requested)
      : (tiers.find((t) => this.open(t)) ?? tiers[0]);
  }
  open(t?: EventTierResponse) {
    if (!t) return this.data.value()?.event.tiers.length === 0 && !this.tier() && !this.selection();
    const now = Date.now();
    return (
      t.availability !== 'SOLD_OUT' &&
      (!t.salesStart || Date.parse(t.salesStart) <= now) &&
      (!t.salesEnd || Date.parse(t.salesEnd) > now)
    );
  }
  limit(t?: EventTierResponse) {
    return t && t.maxPerOrder > 0 ? Math.min(t.maxPerOrder, 10) : 10;
  }
  valid(t?: EventTierResponse) {
    return (
      this.open(t) &&
      Number.isInteger(this.quantity) &&
      this.quantity >= 1 &&
      this.quantity <= this.limit(t)
    );
  }
  quantityError(t?: EventTierResponse): string {
    if (!this.open(t)) {
      return 'Ce tarif est complet ou hors période de vente.';
    }
    if (!this.valid(t)) {
      return `Saisissez un nombre entier entre 1 et ${this.limit(t)}.`;
    }
    return '';
  }
  submit() {
    if (this.busy() || !this.data.hasValue()) return;
    const { event, profile } = this.data.value();
    const tier = this.selected();
    if ((event.tiers.length > 0 && !tier) || (this.tier() && !tier)) {
      this.error.set('Ce tarif n’est plus disponible. Sélectionnez un tarif de cet événement.');
      return;
    }
    if (!canRequestBooking(event) || profile.status !== 'ACTIVE' || !this.valid(tier)) return;
    const operation = this.keys.begin('booking', event.id, tier?.id ?? '', this.quantity);
    this.busy.set(true);
    this.error.set('');
    this.bookings
      .create({
        eventId: event.id,
        tierId: tier?.id,
        quantity: this.quantity,
        idempotencyKey: operation.key,
      })
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe({
        next: (b) => {
          if (!b?.id) {
            this.error.set('Réponse de réservation invalide. Vérifiez votre historique.');
            this.busy.set(false);
            return;
          }
          operation.complete();
          void this.router.navigate(['/customer/payment', b.id]).then((ok) => {
            if (!ok) {
              this.busy.set(false);
            }
          });
        },
        error: (e) => {
          this.error.set(customerError(e));
          this.busy.set(false);
        },
      });
  }
}
