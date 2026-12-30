import { Component, computed, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { catchError, combineLatest, finalize, of, Subject, switchMap, tap } from 'rxjs';

import { BookingApiService } from '../../core/api/booking-api.service';
import { customerError } from '../../core/api/customer-request';
import {
  type ApiError,
  EventApiService,
  type EventResponse,
  type EventTierResponse,
  isApiError,
} from '../../core/api/event-api.service';
import { AuthService } from '../../core/auth/auth.service';
import { formatEventDate, formatPriceEur, getAvailabilityDisplay } from '../../shared/availability';
import { canRequestBooking } from '../customer/booking-availability';
import { OperationKeyService } from '../customer/operation-key.service';
import { LoadingStateComponent } from '../../shared/loading-state/loading-state.component';
import { ModalDialogComponent } from '../../shared/modal-dialog/modal-dialog.component';
import { StatusMessageComponent } from '../../shared/status-message/status-message.component';
import { UI_MESSAGES, uiMessage } from '../../shared/i18n/messages';

@Component({
  selector: 'app-event-detail',
  standalone: true,
  imports: [FormsModule, RouterLink, LoadingStateComponent, ModalDialogComponent, StatusMessageComponent],
  template: `
    <div class="detail-page">
      <nav [attr.aria-label]="uiMessage(messages.eventDetailBreadcrumbAria)">
        <a routerLink="/catalog" class="back-link">{{ uiMessage(messages.eventDetailBackToCatalog) }}</a>
      </nav>

      @if (loading()) {
        <app-loading-state
          mode="loading"
          [title]="uiMessage(messages.eventDetailLoadingTitle)"
          [message]="uiMessage(messages.eventDetailLoadingMessage)"
        />
      } @else if (error(); as currentError) {
        <app-loading-state
          mode="error"
          [title]="currentError.title"
          [message]="currentError.detail"
          [showRetry]="currentError.kind !== 'NOT_FOUND'"
          [retryLabel]="uiMessage(messages.catalogErrorRetry)"
          (retry)="reload()"
        />
      } @else if (event(); as detail) {
        <article class="event-detail">
          <header class="event-detail__header">
            <div class="event-detail__meta">
              <span class="event-detail__category">{{ detail.category || uiMessage(messages.eventDetailCategoryFallback) }}</span>
              <span class="event-detail__version">Catalogue v{{ detail.catalogVersion }}</span>
            </div>
            <h1 class="event-detail__title">{{ detail.title }}</h1>
            @if (detail.description) {
              <p class="event-detail__description">{{ detail.description }}</p>
            }
          </header>

          <dl class="event-detail__facts">
            <div class="fact-card">
              <dt>{{ uiMessage(messages.eventDetailFactVenue) }}</dt>
              <dd>{{ detail.venue }}{{ detail.city ? ' — ' + detail.city : '' }}</dd>
            </div>
            <div class="fact-card">
              <dt>{{ uiMessage(messages.eventDetailFactStartsAt) }}</dt>
              <dd>{{ formatDate(detail.startsAt) }}</dd>
            </div>
            <div class="fact-card">
              <dt>{{ uiMessage(messages.eventDetailFactEndsAt) }}</dt>
              <dd>{{ formatDate(detail.endsAt) }}</dd>
            </div>
            <div class="fact-card">
              <dt>{{ uiMessage(messages.eventDetailFactBasePrice) }}</dt>
              <dd class="fact-card__price">{{ formatPrice(detail.price) }}</dd>
            </div>
          </dl>

          <section class="tiers-section" aria-labelledby="tiers-heading">
            <h2 id="tiers-heading" class="tiers-heading">{{ uiMessage(messages.eventDetailTiersHeading) }}</h2>

            @if (!canRequestBooking(detail)) {
              <p role="status">{{ uiMessage(messages.eventDetailBookingClosed) }}</p>
            }
            @if (detail.tiers.length === 0) {
              <app-loading-state
                mode="empty"
                [title]="uiMessage(messages.eventDetailTiersEmptyTitle)"
                [message]="uiMessage(messages.eventDetailTiersEmptyMessage)"
              />
              @if (canRequestBooking(detail)) {
                <a
                  class="btn btn--primary"
                  [routerLink]="['/customer/reserve', detail.id]"
                  (click)="openReserveModal($event, null)"
                >
                  {{ uiMessage(messages.eventDetailTiersBookSingle) }}
                </a>
              }
            } @else {
              <div class="tiers-grid">
                @for (tier of detail.tiers; track tier.id) {
                  @let availability = availabilityDisplay(tier.availability);
                  <article class="tier-card">
                    <div class="tier-card__header">
                      <h3 class="tier-card__name">{{ tier.name }}</h3>
                      <span [class]="availability.badgeClass">
                        {{ availability.label }}
                      </span>
                    </div>

                    <p class="tier-card__price">{{ formatPrice(tier.price) }}</p>

                    <dl class="tier-card__meta">
                      <div>
                        <dt>{{ uiMessage(messages.eventDetailTiersMaxPerOrder) }}</dt>
                        <dd>{{ tier.maxPerOrder }} billet(s)</dd>
                      </div>
                      <div>
                        <dt>{{ uiMessage(messages.eventDetailTiersSalesStart) }}</dt>
                        <dd>{{ formatDate(tier.salesStart) }}</dd>
                      </div>
                      <div>
                        <dt>{{ uiMessage(messages.eventDetailTiersSalesEnd) }}</dt>
                        <dd>{{ formatDate(tier.salesEnd) }}</dd>
                      </div>
                    </dl>
                    @if (canRequestBooking(detail) && tier.availability !== 'SOLD_OUT') {
                      <a
                        class="btn btn--primary"
                        [routerLink]="['/customer/reserve', detail.id]"
                        [queryParams]="{ tier: tier.id }"
                        [attr.aria-label]="uiMessage(messages.eventDetailTiersBook) + ' — ' + tier.name"
                        (click)="openReserveModal($event, tier.id)"
                      >{{ uiMessage(messages.eventDetailTiersBook) }}</a>
                    }
                  </article>
                }
              </div>
            }
          </section>
        </article>

        @if (reserveModalOpen()) {
          <app-modal-dialog
            kicker="BILLETTERIE RAPIDE"
            [title]="'Réserver · ' + detail.title"
            (closed)="closeReserveModal()"
          >
            <form (ngSubmit)="submitModalBooking()" style="display: grid; gap: 0.95rem;">
              @if (detail.tiers.length > 0) {
                <label style="display: grid; gap: 0.35rem; font-weight: 650; font-size: 0.88rem;">
                  Catégorie tarifaire
                  <select
                    name="modalTier"
                    [ngModel]="modalTierId()"
                    (ngModelChange)="modalTierId.set($event)"
                    [disabled]="bookingBusy()"
                    style="padding: 0.65rem 0.75rem; border-radius: 0.7rem; border: 1px solid #cfc9de;"
                  >
                    @for (t of detail.tiers; track t.id) {
                      <option [value]="t.id" [disabled]="t.availability === 'SOLD_OUT'">
                        {{ t.name }} · {{ formatPrice(t.price) }} ({{ availabilityDisplay(t.availability).label }})
                      </option>
                    }
                  </select>
                </label>
              }

              <label style="display: grid; gap: 0.35rem; font-weight: 650; font-size: 0.88rem;">
                Quantité (1 à {{ modalMaxQty() }})
                <input
                  type="number"
                  name="modalQty"
                  min="1"
                  [max]="modalMaxQty()"
                  step="1"
                  required
                  [ngModel]="modalQuantity()"
                  (ngModelChange)="modalQuantity.set(+$event)"
                  [disabled]="bookingBusy()"
                  style="padding: 0.65rem 0.75rem; border-radius: 0.7rem; border: 1px solid #cfc9de;"
                />
              </label>

              <div style="padding: 0.8rem 1rem; border-radius: 0.85rem; background: #f3efff; border: 1px solid #dfd5fb; display: flex; justify-content: space-between; align-items: center;">
                <span style="font-size: 0.86rem; font-weight: 650; color: #3a3252;">
                  Total estimé ({{ modalQuantity() }} billet(s))
                </span>
                <strong style="font-size: 1.2rem; color: #4821bb;">{{ formatPrice(modalEstimatedTotal()) }}</strong>
              </div>

              @if (bookingModalError()) {
                <app-status-message mode="error" title="Réservation impossible" [message]="bookingModalError()" />
              }

              <div style="display: flex; justify-content: flex-end; gap: 0.6rem; padding-top: 0.5rem;">
                <button type="button" class="btn btn--secondary" (click)="closeReserveModal()">
                  Fermer
                </button>
                <button
                  type="submit"
                  class="btn btn--primary"
                  [disabled]="bookingBusy() || modalQuantity() < 1 || modalQuantity() > modalMaxQty()"
                >
                  {{ bookingBusy() ? 'Réservation…' : 'Confirmer et payer →' }}
                </button>
              </div>
            </form>
          </app-modal-dialog>
        }
      }
    </div>
  `,
  styles: `
    .detail-page {
      display: grid;
      gap: 1.5rem;
    }

    .detail-page > * {
      min-width: 0;
    }

    .back-link {
      display: inline-flex;
      align-items: center;
      gap: 0.35rem;
      min-height: 2.75rem;
      color: var(--brand-primary, #1d4ed8);
      font-weight: 600;
      text-decoration: none;
      padding: 0.25rem 0;
    }

    .back-link:hover,
    .back-link:focus-visible {
      text-decoration: underline;
    }

    .event-detail {
      display: grid;
      gap: 1.5rem;
      background: var(--surface-card, #ffffff);
      border: 1px solid var(--border-color, #d8dee9);
      border-radius: 0.75rem;
      padding: 1.5rem;
      min-width: 0;
    }

    .event-detail__meta {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: center;
      gap: 0.5rem;
      margin-bottom: 0.5rem;
    }

    .event-detail__category {
      font-size: 0.85rem;
      font-weight: 700;
      text-transform: uppercase;
      letter-spacing: 0.04em;
      color: var(--brand-primary, #1d4ed8);
    }

    .event-detail__version {
      font-size: 0.85rem;
      color: var(--text-secondary, #475569);
    }

    .event-detail__title {
      margin: 0 0 0.75rem;
      font-size: clamp(1.5rem, 2.8vw, 2.2rem);
      color: var(--text-primary, #0f172a);
    }

    .event-detail__description {
      margin: 0;
      line-height: 1.6;
      color: var(--text-secondary, #334155);
    }

    .event-detail__facts {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(min(200px, 100%), 1fr));
      gap: 1rem;
      margin: 0;
    }

    .fact-card {
      padding: 0.9rem 1rem;
      border-radius: 0.6rem;
      background: #f8fafc;
      border: 1px solid #e2e8f0;
      min-width: 0;
    }

    .fact-card dt {
      font-size: 0.78rem;
      text-transform: uppercase;
      letter-spacing: 0.03em;
      color: var(--text-secondary, #475569);
      margin-bottom: 0.25rem;
    }

    .fact-card dd {
      margin: 0;
      font-weight: 600;
      color: var(--text-primary, #0f172a);
    }

    .fact-card__price {
      color: var(--brand-primary, #1d4ed8);
    }

    .tiers-section {
      display: grid;
      gap: 1rem;
    }

    .tiers-heading {
      margin: 0;
      font-size: 1.25rem;
      color: var(--text-primary, #0f172a);
    }

    .tiers-grid {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(250px, 100%), 1fr));
      gap: 1rem;
    }

    .tier-card {
      display: grid;
      gap: 0.75rem;
      padding: 1.15rem;
      border-radius: 0.75rem;
      border: 1px solid var(--border-color, #d8dee9);
      background: #ffffff;
      min-width: 0;
    }

    .tier-card__header {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: center;
      gap: 0.5rem;
    }

    .tier-card__name {
      margin: 0;
      font-size: 1.05rem;
      color: var(--text-primary, #0f172a);
    }

    .tier-card__price {
      margin: 0;
      font-size: 1.3rem;
      font-weight: 700;
      color: var(--brand-primary, #1d4ed8);
    }

    .tier-card__meta {
      display: grid;
      gap: 0.5rem;
      margin: 0;
    }

    .tier-card__meta dt {
      font-size: 0.75rem;
      color: var(--text-secondary, #475569);
    }

    .tier-card__meta dd {
      margin: 0;
      font-size: 0.9rem;
      font-weight: 500;
      color: var(--text-primary, #0f172a);
    }

    @media (max-width: 480px) {
      .event-detail,
      .tier-card {
        padding: 1rem;
      }
    }

    .detail-page { gap: 1rem; }
    .event-detail {
      padding: 0;
      background: transparent;
      border: 0;
      gap: clamp(1.5rem, 3vw, 3rem);
    }
    .event-detail__header {
      display: flex;
      flex-direction: column;
      justify-content: end;
      min-height: clamp(18rem, 30vw, 30rem);
      padding: clamp(1.5rem, 4.5vw, 5rem);
      border-radius: 1.5rem;
      background: linear-gradient(90deg, #14111ff5 0%, #211333d9 42%, #30185960 100%),
        url('/live-cover.png') center / cover;
      color: white;
    }
    .event-detail__meta { justify-content: start; }
    .event-detail__category, .event-detail__version {
      color: #d1f58a;
      border: 1px solid #ffffff36;
      background: #16122288;
      border-radius: 2rem;
      padding: .35rem .75rem;
      font-size: .75rem;
    }
    .event-detail__title {
      color: #fff;
      font-size: clamp(2.4rem, 5.5vw, 5.5rem);
      line-height: 1.02;
      letter-spacing: -.045em;
      overflow-wrap: anywhere;
      max-width: 18ch;
    }
    .event-detail__description {
      color: #f0eaf9;
      max-width: 65ch;
      font-size: clamp(1rem, 1.4vw, 1.2rem);
      white-space: pre-line;
    }
    .fact-card {
      background: linear-gradient(135deg, #fff, #eee9fa);
      border-color: #ddd5ed;
      border-radius: 1rem;
      padding: 1.2rem;
    }
    .fact-card__price { color: #5030b5; font-size: 1.35rem; }
    .tiers-section {
      background: var(--surface-card, #fff);
      border: 1px solid var(--border-color, #d8dee9);
      border-radius: 1.25rem;
      padding: clamp(1rem, 2.5vw, 2rem);
    }
    .tier-card {
      background: linear-gradient(145deg, #fff, #f2edff);
      border-radius: 1rem;
      border-color: #ded4f1;
      align-content: start;
    }
    .tier-card .btn { justify-self: start; }
    @media (max-width: 600px) {
      .event-detail { padding: 0; }
      .event-detail__header { background-position: center, 65% center; min-height: 17rem; }
      .event-detail__facts { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: .6rem; }
      .fact-card { padding: .8rem; overflow-wrap: anywhere; }
    }
  `,
})
export class EventDetailComponent {
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly eventApi = inject(EventApiService);
  private readonly bookingApi = inject(BookingApiService);
  private readonly auth = inject(AuthService);
  private readonly keys = inject(OperationKeyService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly reloadTrigger = new Subject<void>();

  readonly uiMessage = uiMessage;
  readonly messages = UI_MESSAGES;
  readonly loading = signal<boolean>(true);
  readonly error = signal<ApiError | null>(null);
  readonly event = signal<EventResponse | null>(null);

  readonly reserveModalOpen = signal<boolean>(false);
  readonly modalTierId = signal<string>('');
  readonly modalQuantity = signal<number>(1);
  readonly bookingBusy = signal<boolean>(false);
  readonly bookingModalError = signal<string>('');

  readonly modalSelectedTier = computed<EventTierResponse | undefined>(() => {
    const tiers = this.event()?.tiers ?? [];
    return tiers.find((t) => t.id === this.modalTierId()) ?? tiers[0];
  });

  readonly modalMaxQty = computed<number>(() => {
    const tier = this.modalSelectedTier();
    return tier && tier.maxPerOrder > 0 ? Math.min(tier.maxPerOrder, 10) : 10;
  });

  readonly modalEstimatedTotal = computed<number>(() => {
    const detail = this.event();
    if (!detail) return 0;
    const unit = this.modalSelectedTier()?.price ?? detail.price;
    const qty = Number.isFinite(this.modalQuantity()) ? Math.max(1, this.modalQuantity()) : 1;
    return unit * qty;
  });

  readonly formatDate = formatEventDate;
  readonly formatPrice = formatPriceEur;
  readonly availabilityDisplay = getAvailabilityDisplay;
  readonly canRequestBooking = canRequestBooking;

  constructor() {
    combineLatest([this.route.paramMap, this.reloadTrigger])
      .pipe(
        tap(() => {
          this.loading.set(true);
          this.error.set(null);
        }),
        switchMap(([paramMap]) => {
          const eventId = paramMap.get('id')?.trim() ?? '';
          if (eventId.length === 0) {
            this.error.set({
              kind: 'NOT_FOUND',
              status: 404,
              title: uiMessage(UI_MESSAGES.eventDetailErrorNotFoundTitle),
              detail: uiMessage(UI_MESSAGES.eventDetailErrorMissingId),
            });
            this.loading.set(false);
            return of<EventResponse | null>(null);
          }

          return this.eventApi.getPublicEvent(eventId).pipe(
            catchError((err: unknown) => {
              this.error.set(
                isApiError(err)
                  ? err
                  : {
                      kind: 'HTTP_ERROR',
                      status: null,
                      title: uiMessage(UI_MESSAGES.catalogErrorUnexpectedTitle),
                      detail: uiMessage(UI_MESSAGES.eventDetailErrorLoadDetail),
                    },
              );
              return of<EventResponse | null>(null);
            }),
            finalize(() => this.loading.set(false)),
          );
        }),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((detail) => {
        this.event.set(detail);
      });

    this.reloadTrigger.next();
  }

  reload(): void {
    this.reloadTrigger.next();
  }

  openReserveModal(mouseEvent: MouseEvent, tierId: string | null): void {
    if (
      this.auth.isAuthenticated() &&
      this.auth.hasAnyRole(['CLIENT']) &&
      mouseEvent.button === 0 &&
      !mouseEvent.metaKey &&
      !mouseEvent.ctrlKey &&
      !mouseEvent.shiftKey &&
      !mouseEvent.altKey
    ) {
      mouseEvent.preventDefault();
      this.modalTierId.set(tierId ?? this.event()?.tiers[0]?.id ?? '');
      this.modalQuantity.set(1);
      this.bookingModalError.set('');
      this.reserveModalOpen.set(true);
    }
  }

  closeReserveModal(): void {
    if (!this.bookingBusy()) {
      this.reserveModalOpen.set(false);
    }
  }

  submitModalBooking(): void {
    const detail = this.event();
    if (!detail || this.bookingBusy()) return;
    const qty = this.modalQuantity();
    if (!Number.isInteger(qty) || qty < 1 || qty > this.modalMaxQty()) {
      this.bookingModalError.set(`Saisissez un nombre entier entre 1 et ${this.modalMaxQty()}.`);
      return;
    }
    const tier = detail.tiers.length > 0 ? this.modalSelectedTier() : undefined;
    const op = this.keys.begin('booking', detail.id, tier?.id ?? '', qty);
    this.bookingBusy.set(true);
    this.bookingModalError.set('');
    this.bookingApi
      .create({
        eventId: detail.id,
        tierId: tier?.id,
        quantity: qty,
        idempotencyKey: op.key,
      })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (created) => {
          op.complete();
          this.bookingBusy.set(false);
          this.reserveModalOpen.set(false);
          void this.router.navigate(['/customer/payment', created.id]);
        },
        error: (err: unknown) => {
          this.bookingBusy.set(false);
          this.bookingModalError.set(customerError(err));
        },
      });
  }
}
