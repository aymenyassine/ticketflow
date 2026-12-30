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
  template: `
    <div class="tf-section-head">
      <div>
        <span class="tf-kicker">BILLETTERIE</span>
        <h2>Réserver mes places</h2>
        <p class="tf-subtitle">Sélectionnez votre catégorie tarifaire et le nombre de billets.</p>
      </div>
      @if (data.hasValue()) {
        <a class="btn btn--secondary btn--sm" [routerLink]="['/events', data.value().event.id]">
          ← Fiche événement
        </a>
      }
    </div>

    <app-customer-state [source]="data" />

    @if (data.error()) {
      <a class="btn btn--secondary btn--sm" routerLink="/customer/profile">
        Vérifier ou créer mon profil
      </a>
    }

    @if (data.hasValue()) {
      @let event = data.value().event;
      @let choice = selected();
      <div class="tf-checkout-grid">
        <article class="tf-card">
          <div class="tf-card__cover">
            <span class="tf-kicker" style="color: #c6f46c; margin: 0;">ÉVÉNEMENT SÉLECTIONNÉ</span>
            <h3>{{ event.title }}</h3>
            <p>{{ date(event.startsAt) }}</p>
          </div>

          <div class="tf-card__body">
            <div class="tf-kv-grid">
              <div class="tf-kv-tile">
                <span>Lieu</span>
                <strong>{{ event.venue || 'À confirmer' }}</strong>
              </div>
              <div class="tf-kv-tile">
                <span>Ville</span>
                <strong>{{ event.city || '—' }}</strong>
              </div>
            </div>

            @if (event.tiers.length) {
              <div class="tf-stack" style="gap: 0.5rem;">
                <span class="tf-kicker" style="margin: 0;">CATÉGORIES DISPONIBLES</span>
                @for (item of event.tiers; track item.id) {
                  <button
                    type="button"
                    class="tier-pick-card"
                    [class.is-selected]="choice?.id === item.id"
                    [disabled]="!open(item) || busy()"
                    (click)="selection.set(item.id)"
                  >
                    <div>
                      <strong>{{ item.name }}</strong>
                      <small style="display: block;">Max {{ item.maxPerOrder }} billet(s)</small>
                    </div>
                    <div style="text-align: right;">
                      <strong style="display: block; color: #4821bb;">{{ price(item.price) }}</strong>
                      <span [class]="availability(item.availability).badgeClass">
                        {{ availability(item.availability).label }}
                      </span>
                    </div>
                  </button>
                }
              </div>
            }
          </div>
        </article>

        <div class="tf-card tf-card--accent-violet">
          @if (data.value().profile.status !== 'ACTIVE') {
            <p role="alert">Votre compte ne permet pas de réserver.</p>
          } @else if (!canRequestBooking(event)) {
            <p>Événement indisponible.</p>
          } @else {
            <form #reservation="ngForm" (ngSubmit)="submit()" class="tf-stack" style="gap: 0.9rem;">
              <div>
                <span class="tf-kicker">CONFIGURATION</span>
                <h3>Votre commande</h3>
              </div>

              @if (event.tiers.length) {
                <label for="booking-tier">Tarif
                  <select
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
                </label>
              } @else {
                <div class="tf-kv-tile">
                  <span>Tarification</span>
                  <strong>Tarif unique · {{ price(event.price) }}</strong>
                </div>
              }

              @if ((event.tiers.length || tier()) && !choice) {
                <p role="alert">
                  Le tarif demandé est indisponible. Choisissez un tarif dans la liste ou revenez à la
                  fiche de l’événement.
                </p>
              }

              @if (choice || !event.tiers.length) {
                <label for="booking-quantity">Quantité (1 à {{ limit(choice) }})
                  <input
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
                </label>
                <app-form-error [id]="'booking-quantity-error'" [message]="quantityError(choice)" />

                @if (valid(choice)) {
                  <div class="tf-kv-tile" style="background: #f2edff; border-color: #dfd5fb;">
                    <span>Estimation ({{ quantity }} billet(s))</span>
                    <strong style="font-size: 1.15rem; color: #4821bb;">
                      {{ price((choice?.price ?? event.price) * quantity) }}
                    </strong>
                    <small style="display: block; margin-top: 0.15rem;">
                      Montant définitif confirmé à l’étape suivante.
                    </small>
                  </div>
                }

                <button
                  class="btn btn--primary"
                  [disabled]="busy() || reservation.invalid || !valid(choice)"
                >
                  {{ busy() ? 'Réservation en cours…' : 'Confirmer ma demande →' }}
                </button>
              }

              @if (error()) {
                <app-status-message
                  mode="error"
                  [title]="uiMessage('booking.error')"
                  [message]="error()"
                />
                <a class="tf-pill-link" routerLink="/customer/history">Vérifier mes réservations</a>
              }
            </form>
          }
        </div>
      </div>
    }
  `,
  styles: `
    .tier-pick-card {
      width: 100%;
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 0.75rem;
      text-align: left;
      padding: 0.7rem 0.85rem;
      border-radius: 0.85rem;
      border: 1px solid #e4def0;
      background: #faf9fd;
      font: inherit;
      cursor: pointer;
      transition: border-color 0.15s ease, background 0.15s ease;
    }
    .tier-pick-card:hover:not(:disabled) {
      border-color: #8756f5;
      background: #f3efff;
    }
    .tier-pick-card.is-selected {
      border: 2px solid #6034dc;
      background: #f1ecff;
    }
    .tier-pick-card:disabled {
      opacity: 0.55;
      cursor: not-allowed;
    }
  `,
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
