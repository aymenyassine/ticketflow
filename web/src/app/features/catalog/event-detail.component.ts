import { Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { catchError, combineLatest, finalize, of, Subject, switchMap, tap } from 'rxjs';

import {
  type ApiError,
  EventApiService,
  type EventResponse,
  isApiError,
} from '../../core/api/event-api.service';
import { formatEventDate, formatPriceEur, getAvailabilityDisplay } from '../../shared/availability';
import { canRequestBooking } from '../customer/booking-availability';
import { LoadingStateComponent } from '../../shared/loading-state/loading-state.component';
import { UI_MESSAGES, uiMessage } from '../../shared/i18n/messages';

function resolveDetailCover(category: string | null | undefined, title: string | null | undefined): string {
  const normalized = `${category ?? ''} ${title ?? ''}`.toLowerCase();
  if (normalized.includes('gala') || normalized.includes('conf') || normalized.includes('symposium') || normalized.includes('théât') || normalized.includes('theat')) {
    return '/images/event-gala-gold.jpg';
  }
  if (normalized.includes('festival')) {
    return '/images/event-festival-gold.jpg';
  }
  return '/images/event-concert-gold.jpg';
}

@Component({
  selector: 'app-event-detail',
  standalone: true,
  imports: [RouterLink, LoadingStateComponent],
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
          <div class="event-detail__split">
            <div class="event-detail__photo-frame">
              <img
                [src]="eventCover(detail.category, detail.title)"
                [alt]="detail.title"
                class="event-detail__photo"
              />
              <div class="event-detail__photo-scrim" aria-hidden="true"></div>
            </div>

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
          </div>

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
              <p class="tiers-closed" role="status">{{ uiMessage(messages.eventDetailBookingClosed) }}</p>
            }
            @if (detail.tiers.length === 0) {
              <app-loading-state
                mode="empty"
                [title]="uiMessage(messages.eventDetailTiersEmptyTitle)"
                [message]="uiMessage(messages.eventDetailTiersEmptyMessage)"
              />
              @if (canRequestBooking(detail)) {
                <a class="btn btn--primary" [routerLink]="['/customer/reserve', detail.id]">
                  {{ uiMessage(messages.eventDetailTiersBookSingle) }}
                </a>
              }
            } @else {
              <div class="tiers-grid">
                @for (tier of detail.tiers; track tier.id) {
                  @let availability = availabilityDisplay(tier.availability);
                  <article class="tier-card stagger-item">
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
                      <a class="btn btn--primary" [routerLink]="['/customer/reserve', detail.id]"
                         [queryParams]="{ tier: tier.id }" [attr.aria-label]="uiMessage(messages.eventDetailTiersBook) + ' — ' + tier.name">{{ uiMessage(messages.eventDetailTiersBook) }}</a>
                    }
                  </article>
                }
              </div>
            }
          </section>
        </article>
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
      gap: 0.45rem;
      min-height: 2.75rem;
      color: var(--tf-gold-light, #f3d98b);
      font-weight: 600;
      text-decoration: none;
      padding: 0.25rem 0;
      transition: color var(--tf-transition, 0.28s ease);
    }

    .back-link:hover,
    .back-link:focus-visible {
      color: var(--tf-text, #f6f2e9);
      text-decoration: underline;
    }

    .event-detail {
      display: grid;
      gap: 1.75rem;
      background: linear-gradient(180deg, rgba(24, 24, 32, 0.72) 0%, var(--tf-surface, #121218) 100%);
      border: 1px solid var(--tf-border-gold, rgba(212, 175, 55, 0.24));
      border-radius: var(--tf-radius-lg, 22px);
      padding: 1.75rem;
      min-width: 0;
      box-shadow: 0 24px 52px rgba(0, 0, 0, 0.5);
    }

    .event-detail__split {
      display: grid;
      grid-template-columns: 1.15fr 1fr;
      gap: 1.5rem;
      align-items: stretch;
    }

    .event-detail__photo-frame {
      position: relative;
      border-radius: var(--tf-radius-md, 16px);
      overflow: hidden;
      border: 1px solid var(--tf-border-gold, rgba(212, 175, 55, 0.24));
      min-height: 260px;
    }

    .event-detail__photo {
      width: 100%;
      height: 100%;
      object-fit: cover;
      display: block;
    }

    .event-detail__photo-scrim {
      position: absolute;
      inset: 0;
      background: linear-gradient(180deg, rgba(7, 7, 9, 0.12) 35%, rgba(7, 7, 9, 0.72) 100%);
      pointer-events: none;
    }

    .event-detail__header {
      display: flex;
      flex-direction: column;
      justify-content: center;
      padding: 0.5rem 0;
    }

    .event-detail__meta {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: center;
      gap: 0.5rem;
      margin-bottom: 0.75rem;
    }

    .event-detail__category {
      font-size: 0.76rem;
      font-weight: 700;
      text-transform: uppercase;
      letter-spacing: 0.12em;
      color: var(--tf-gold-light, #f3d98b);
      background: rgba(212, 175, 55, 0.12);
      border: 1px solid var(--tf-border-gold, rgba(212, 175, 55, 0.24));
      padding: 0.22rem 0.75rem;
      border-radius: var(--tf-radius-pill, 9999px);
    }

    .event-detail__version {
      font-size: 0.85rem;
      color: var(--tf-text-muted, #a69e8e);
    }

    .event-detail__title {
      margin: 0 0 0.85rem;
      font-family: var(--tf-font-serif, Georgia, serif);
      font-size: clamp(1.75rem, 3.2vw, 2.55rem);
      line-height: 1.12;
      color: var(--tf-text, #f6f2e9);
    }

    .event-detail__description {
      margin: 0;
      line-height: 1.65;
      color: var(--tf-text-muted, #a69e8e);
    }

    .event-detail__facts {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(min(200px, 100%), 1fr));
      gap: 1rem;
      margin: 0;
    }

    .fact-card {
      padding: 1rem 1.15rem;
      border-radius: var(--tf-radius-md, 16px);
      background: var(--tf-surface-glass, rgba(18, 18, 24, 0.86));
      border: 1px solid var(--tf-border-subtle, rgba(212, 175, 55, 0.14));
      min-width: 0;
    }

    .fact-card dt {
      font-size: 0.74rem;
      text-transform: uppercase;
      letter-spacing: 0.08em;
      color: var(--tf-text-muted, #a69e8e);
      margin-bottom: 0.3rem;
    }

    .fact-card dd {
      margin: 0;
      font-weight: 600;
      color: var(--tf-text, #f6f2e9);
    }

    .fact-card__price {
      color: var(--tf-gold-light, #f3d98b);
      font-weight: 700;
    }

    .tiers-section {
      display: grid;
      gap: 1.1rem;
    }

    .tiers-heading {
      margin: 0;
      font-family: var(--tf-font-serif, Georgia, serif);
      font-size: 1.55rem;
      color: var(--tf-text, #f6f2e9);
    }

    .tiers-closed {
      margin: 0;
      padding: 0.85rem 1rem;
      border-radius: var(--tf-radius-sm, 10px);
      border: 1px solid rgba(251, 191, 36, 0.35);
      background: rgba(245, 158, 11, 0.12);
      color: var(--tf-warning, #fbbf24);
    }

    .tiers-grid {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(260px, 100%), 1fr));
      gap: 1.1rem;
    }

    .tier-card {
      display: grid;
      gap: 0.85rem;
      padding: 1.25rem;
      border-radius: var(--tf-radius-md, 16px);
      border: 1px solid var(--tf-border-subtle, rgba(212, 175, 55, 0.14));
      background: var(--tf-surface-elevated, #171720);
      min-width: 0;
      transition:
        transform var(--tf-transition, 0.28s ease),
        border-color var(--tf-transition, 0.28s ease),
        box-shadow var(--tf-transition, 0.28s ease);
    }

    .tier-card:hover {
      transform: translateY(-2px);
      border-color: var(--tf-border-gold-strong, rgba(212, 175, 55, 0.45));
      box-shadow: 0 18px 36px rgba(0, 0, 0, 0.45), 0 0 24px rgba(212, 175, 55, 0.12);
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
      font-family: var(--tf-font-serif, Georgia, serif);
      font-size: 1.25rem;
      color: var(--tf-text, #f6f2e9);
    }

    .tier-card__price {
      margin: 0;
      font-size: 1.35rem;
      font-weight: 700;
      color: var(--tf-gold-light, #f3d98b);
    }

    .tier-card__meta {
      display: grid;
      gap: 0.55rem;
      margin: 0;
    }

    .tier-card__meta dt {
      font-size: 0.74rem;
      text-transform: uppercase;
      letter-spacing: 0.05em;
      color: var(--tf-text-muted, #a69e8e);
    }

    .tier-card__meta dd {
      margin: 0.1rem 0 0;
      font-size: 0.9rem;
      font-weight: 500;
      color: var(--tf-text, #f6f2e9);
    }

    @media (max-width: 768px) {
      .event-detail__split {
        grid-template-columns: 1fr;
      }
    }

    @media (max-width: 480px) {
      .event-detail,
      .tier-card {
        padding: 1rem;
      }
    }
  `,
})
export class EventDetailComponent {
  private readonly route = inject(ActivatedRoute);
  private readonly eventApi = inject(EventApiService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly reloadTrigger = new Subject<void>();

  readonly uiMessage = uiMessage;
  readonly messages = UI_MESSAGES;
  readonly loading = signal<boolean>(true);
  readonly error = signal<ApiError | null>(null);
  readonly event = signal<EventResponse | null>(null);

  readonly formatDate = formatEventDate;
  readonly formatPrice = formatPriceEur;
  readonly availabilityDisplay = getAvailabilityDisplay;
  readonly canRequestBooking = canRequestBooking;
  readonly eventCover = resolveDetailCover;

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
}
