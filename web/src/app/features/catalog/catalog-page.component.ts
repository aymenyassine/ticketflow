import { Component, computed, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule } from '@angular/forms';
import { ActivatedRoute, type ParamMap, Router, RouterLink } from '@angular/router';
import { catchError, combineLatest, finalize, of, Subject, switchMap, tap } from 'rxjs';

import {
  type ApiError,
  EventApiService,
  isApiError,
  type PublicEventPage,
  type PublicEventSearchParams,
  type PublicEventSort,
} from '../../core/api/event-api.service';
import { formatEventDate, formatPriceEur, getAvailabilityDisplay } from '../../shared/availability';
import { LoadingStateComponent } from '../../shared/loading-state/loading-state.component';
import { UI_MESSAGES, uiMessage } from '../../shared/i18n/messages';

const DEFAULT_SORT: PublicEventSort = 'startAt,asc';
const DEFAULT_SIZE = 20;

const ALLOWED_SORTS: readonly PublicEventSort[] = [
  'startAt,asc',
  'startAt,desc',
  'price,asc',
  'price,desc',
  'title,asc',
  'title,desc',
];

function isPublicEventSort(value: string | null): value is PublicEventSort {
  return value !== null && (ALLOWED_SORTS as readonly string[]).includes(value);
}

function parseOptionalNumber(raw: string | null): number | null {
  if (raw === null || raw.trim().length === 0) {
    return null;
  }
  const parsed = Number(raw);
  return Number.isFinite(parsed) && parsed >= 0 ? parsed : null;
}

function parseNonNegativeInt(raw: string | null, fallback: number): number {
  if (raw === null || raw.trim().length === 0) {
    return fallback;
  }
  const parsed = Number.parseInt(raw, 10);
  return Number.isFinite(parsed) && parsed >= 0 ? parsed : fallback;
}

function parseBoundedSize(raw: string | null): number {
  const parsed = parseNonNegativeInt(raw, DEFAULT_SIZE);
  if (parsed < 1 || parsed > 50) {
    return DEFAULT_SIZE;
  }
  return parsed;
}

function toDateInputValue(raw: string | null): string {
  if (!raw) {
    return '';
  }
  const trimmed = raw.trim();
  if (/^\d{4}-\d{2}-\d{2}/.test(trimmed)) {
    return trimmed.slice(0, 10);
  }
  return '';
}

function toIsoInstant(dateInput: string, endOfDay: boolean): string | undefined {
  const trimmed = dateInput.trim();
  if (trimmed.length === 0) {
    return undefined;
  }
  if (/^\d{4}-\d{2}-\d{2}$/.test(trimmed)) {
    return endOfDay ? `${trimmed}T23:59:59Z` : `${trimmed}T00:00:00Z`;
  }
  return !Number.isNaN(Date.parse(trimmed)) ? trimmed : undefined;
}

@Component({
  selector: 'app-catalog-page',
  standalone: true,
  imports: [ReactiveFormsModule, RouterLink, LoadingStateComponent],
  template: `
    <div class="catalog-page">
      <header class="catalog-header">
        <div>
          <span class="catalog-eyebrow">TICKETFLOW · LIVE</span>
          <h1 class="catalog-title">La scène vous attend.</h1>
          <p class="catalog-subtitle">
            {{ uiMessage(messages.catalogSubtitle) }}
          </p>
        </div>
        <a class="hero-explore" href="#catalog-search">Explorer le programme <span aria-hidden="true">↗</span></a>
      </header>

      <section id="catalog-search" class="catalog-search" [attr.aria-label]="uiMessage(messages.catalogFiltersAria)">
        <details class="catalog-filters">
          <summary class="catalog-filters__toggle">
            <svg aria-hidden="true" viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
              <path d="M3 6h18M6 12h12M9 18h6"/>
            </svg>
            Filtrer les événements
            <span class="catalog-filters__chevron" aria-hidden="true">⌄</span>
          </summary>
          <div class="filters-panel">
        <div class="filters-panel__heading">
          <div>
            <span class="filters-panel__eyebrow">DÉCOUVRIR</span>
            <h2>Rechercher un événement</h2>
          </div>
          <span class="filters-panel__hint">Affinez votre recherche en quelques secondes</span>
        </div>
        <form [formGroup]="filterForm" (ngSubmit)="onApplyFilters()" class="filters-form">
          <div class="filters-grid">
            <div class="field">
              <label for="catalog-filter-q">{{ uiMessage(messages.catalogFilterSearch) }}</label>
              <input
                id="catalog-filter-q"
                type="search"
                formControlName="q"
                placeholder="Titre, artiste, mot-clé..."
                maxlength="200"
              />
            </div>

            <div class="field">
              <label for="catalog-filter-city">{{ uiMessage(messages.catalogFilterCity) }}</label>
              <input id="catalog-filter-city" type="text" formControlName="city" placeholder="Paris, Lyon..." maxlength="200" />
            </div>
          </div>
          <details class="advanced-filters" [open]="hasAdvancedFilters()">
            <summary>Filtres avancés</summary>
            <div class="filters-grid">

            <div class="field">
              <label for="catalog-filter-category">{{ uiMessage(messages.catalogFilterCategory) }}</label>
              <input
                id="catalog-filter-category"
                type="text"
                formControlName="category"
                placeholder="ex. 550e8400-e29b-41d4-a716-446655440000"
              />
            </div>

            <div class="field">
              <label for="catalog-filter-min-price">{{ uiMessage(messages.catalogFilterMinPrice) }}</label>
              <input id="catalog-filter-min-price" type="number" min="0" step="0.01" formControlName="minPrice" placeholder="0" />
            </div>

            <div class="field">
              <label for="catalog-filter-max-price">{{ uiMessage(messages.catalogFilterMaxPrice) }}</label>
              <input id="catalog-filter-max-price" type="number" min="0" step="0.01" formControlName="maxPrice" placeholder="500" />
            </div>

            <div class="field">
              <label for="catalog-filter-from">{{ uiMessage(messages.catalogFilterFrom) }}</label>
              <input id="catalog-filter-from" type="date" formControlName="from" />
            </div>

            <div class="field">
              <label for="catalog-filter-to">{{ uiMessage(messages.catalogFilterTo) }}</label>
              <input id="catalog-filter-to" type="date" formControlName="to" />
            </div>

            <div class="field">
              <label for="catalog-filter-sort">{{ uiMessage(messages.catalogFilterSort) }}</label>
              <select id="catalog-filter-sort" formControlName="sort">
                <option value="startAt,asc">Date (plus proche)</option>
                <option value="startAt,desc">Date (plus lointaine)</option>
                <option value="price,asc">Prix croissant</option>
                <option value="price,desc">Prix décroissant</option>
                <option value="title,asc">Titre (A → Z)</option>
                <option value="title,desc">Titre (Z → A)</option>
              </select>
            </div>

            <div class="field">
              <label for="catalog-filter-size">{{ uiMessage(messages.catalogFilterSize) }}</label>
              <select id="catalog-filter-size" formControlName="size">
                <option [ngValue]="10">10</option>
                <option [ngValue]="20">20</option>
                <option [ngValue]="50">50</option>
              </select>
            </div>
          </div>
          </details>

          <div class="filters-actions">
            <button type="submit" class="btn btn--primary">{{ uiMessage(messages.catalogActionSearch) }}</button>
            <button type="button" class="btn btn--secondary" (click)="onResetFilters()">
              {{ uiMessage(messages.catalogActionReset) }}
            </button>
          </div>
        </form>
          </div>
        </details>
      </section>

      @if (loading()) {
        <app-loading-state
          mode="loading"
          [title]="uiMessage(messages.catalogLoadingTitle)"
          [message]="uiMessage(messages.catalogLoadingMessage)"
        />
      } @else if (error(); as currentError) {
        <app-loading-state
          mode="error"
          [title]="currentError.title"
          [message]="currentError.detail"
          [showRetry]="true"
          [retryLabel]="uiMessage(messages.catalogErrorRetry)"
          (retry)="reload()"
        />
      } @else if (events().length === 0) {
        <app-loading-state
          mode="empty"
          [title]="uiMessage(messages.catalogEmptyTitle)"
          [message]="uiMessage(messages.catalogEmptyMessage)"
          [showRetry]="true"
          [retryLabel]="uiMessage(messages.catalogEmptyRetry)"
          (retry)="onResetFilters()"
        />
      } @else {
        <section id="event-results" [attr.aria-label]="uiMessage(messages.catalogResultsAria)" class="results-section">
          <div class="results-meta">
            <div><span class="results-kicker">LE PROGRAMME</span><h2>Événements à découvrir <small>{{ totalElements() }} événement(s)</small></h2></div>
            <span>Page {{ displayPage() }} / {{ displayTotalPages() }}</span>
          </div>

          <div class="events-grid">
            @for (event of events(); track event.id) {
              @let availability = availabilityDisplay(event.availability);
              <article class="ticket-event-card">
                @let date = cardDate(event.startsAt);
                <div class="ticket-event-card__date" [attr.title]="formatDate(event.startsAt)" aria-hidden="true">
                  <span>{{ date.month }}</span>
                  <strong>{{ date.day }}</strong>
                  <span>{{ date.weekday }}</span>
                </div>
                <div class="ticket-event-card__image" [style.background-image]="coverFor(event.title)" aria-hidden="true"></div>
                <div class="ticket-event-card__content">
                  <h2>
                    <a [routerLink]="['/events', event.id]" class="event-card__link">{{ event.title }}</a>
                  </h2>
                  <p class="ticket-event-card__city">{{ event.city || uiMessage(messages.catalogCardCityFallback) }}</p>
                  <p class="ticket-event-card__price">Dès {{ formatPrice(event.startingPrice) }}</p>
                  <div class="ticket-event-card__meta">
                    <span>{{ availability.label }}</span>
                    <span [attr.title]="event.categoryName || uiMessage(messages.catalogCardNoCategory)">v{{ event.catalogVersion }}</span>
                  </div>
                  <span class="visually-hidden">{{ formatDate(event.startsAt) }} · {{ event.categoryName || uiMessage(messages.catalogCardNoCategory) }}</span>
                </div>
              </article>
            }
          </div>

          <nav class="pagination" [attr.aria-label]="uiMessage(messages.catalogPaginationAria)">
            <button
              type="button"
              class="btn btn--secondary"
              [disabled]="!hasPreviousPage()"
              (click)="onPageChange(currentPage() - 1)"
            >
              {{ uiMessage(messages.catalogPaginationPrevious) }}
            </button>
            <span class="pagination__info">
              Page {{ displayPage() }} / {{ displayTotalPages() }} ({{ totalElements() }} résultats)
            </span>
            <button
              type="button"
              class="btn btn--secondary"
              [disabled]="!hasNextPage()"
              (click)="onPageChange(currentPage() + 1)"
            >
              {{ uiMessage(messages.catalogPaginationNext) }}
            </button>
          </nav>
        </section>
      }
    </div>
  `,
  styles: `
    .catalog-page {
      display: grid;
      gap: 1.35rem;
    }

    .catalog-page > * {
      min-width: 0;
    }

    .catalog-title {
      margin: 0 0 0.25rem;
      font-size: clamp(2.2rem, 5vw, 4.5rem);
      line-height: .98;
      max-width: 12ch;
      color: var(--text-primary, #0f172a);
    }

    .catalog-header {
      display: flex;
      align-items: end;
      justify-content: space-between;
      gap: 1.5rem;
      padding: 1.25rem 0 .8rem;
    }

    .catalog-eyebrow,
    .filters-panel__eyebrow {
      display: block;
      margin-bottom: .75rem;
      color: var(--brand-accent-dark, #8f3f2c);
      font-size: .68rem;
      font-weight: 850;
      letter-spacing: .16em;
    }

    .catalog-header__pulse {
      display: grid;
      gap: .1rem;
      min-width: 12rem;
      padding: 1rem 1.2rem;
      border-radius: .9rem;
      background: var(--surface-dark, #050606);
      color: var(--text-inverse, #fffdf9);
      box-shadow: 0 14px 30px rgba(5, 6, 6, .14);
    }

    .catalog-header__pulse strong { font-size: 2.35rem; line-height: 1; color: var(--brand-accent, #efa646); }
    .catalog-header__pulse span { color: #b8c1ba; font-size: .82rem; }

    .catalog-subtitle {
      margin: 0;
      color: var(--text-secondary, #475569);
    }

    .filters-panel {
      background: var(--surface-card, #ffffff);
      border: 1px solid var(--border-color, #d8dee9);
      border-radius: 0.75rem;
      padding: 1.25rem;
      min-width: 0;
    }

    .filters-panel__heading {
      display: flex;
      align-items: end;
      justify-content: space-between;
      gap: 1rem;
      padding: .15rem .1rem 1rem;
      border-bottom: 1px solid var(--border-color, #d8dee9);
      margin-bottom: 1rem;
    }

    .filters-panel__heading h2 { margin: 0; font-size: 1.35rem; color: var(--text-primary, #0f172a); }
    .filters-panel__eyebrow { margin: 0 0 .3rem; }
    .filters-panel__hint { color: var(--text-secondary, #475569); font-size: .82rem; }

    .filters-form {
      display: grid;
      gap: 1rem;
    }

    .filters-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(min(190px, 100%), 1fr));
      gap: 0.875rem;
    }

    .field {
      display: grid;
      gap: 0.35rem;
      font-size: 0.875rem;
      font-weight: 500;
      color: var(--text-primary, #0f172a);
      min-width: 0;
    }

    .field input,
    .field select {
      width: 100%;
      padding: 0.5rem 0.65rem;
      border-radius: 0.5rem;
      border: 1px solid #cbd5e1;
      font: inherit;
      background: #ffffff;
      color: #0f172a;
      box-sizing: border-box;
    }

    .filters-actions {
      display: flex;
      flex-wrap: wrap;
      gap: 0.75rem;
    }

    .results-section {
      display: grid;
      gap: 1rem;
    }

    .results-meta {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: center;
      gap: 0.5rem;
      font-size: 0.9rem;
      color: var(--text-secondary, #475569);
    }

    .events-grid {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(280px, 100%), 1fr));
      gap: 1rem;
    }

    .event-card {
      display: flex;
      flex-direction: column;
      gap: 0.85rem;
      padding: 1.25rem;
      border-radius: 0.75rem;
      border: 1px solid var(--border-color, #d8dee9);
      background: var(--surface-card, #ffffff);
      min-width: 0;
      position: relative;
      overflow: hidden;
    }

    .event-card::before {
      content: '';
      display: block;
      height: .32rem;
      margin: -1.25rem -1.25rem .25rem;
      background: linear-gradient(90deg, var(--brand-accent-dark, #8f3f2c), var(--brand-accent, #efa646), var(--brand-primary, #384c42));
    }

    .event-card__top {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: center;
      gap: 0.5rem;
    }

    .event-card__category {
      font-size: 0.8rem;
      font-weight: 600;
      color: var(--text-secondary, #475569);
      text-transform: uppercase;
      letter-spacing: 0.03em;
    }

    .event-card__title {
      margin: 0;
      font-size: 1.15rem;
      line-height: 1.3;
    }

    .event-card__link {
      color: var(--text-primary, #0f172a);
      text-decoration: none;
    }

    .event-card__link:hover,
    .event-card__link:focus-visible {
      text-decoration: underline;
      color: var(--brand-primary, #1d4ed8);
    }

    .event-card__details {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: 0.65rem;
      margin: 0;
    }

    .event-card__details > div {
      min-width: 0;
    }

    .event-card__details dt {
      font-size: 0.75rem;
      color: var(--text-secondary, #475569);
    }

    .event-card__details dd {
      margin: 0;
      font-size: 0.9rem;
      font-weight: 500;
      color: var(--text-primary, #0f172a);
    }

    .event-card__price {
      color: var(--brand-primary, #1d4ed8);
      font-weight: 700;
    }

    .event-card__footer {
      margin-top: auto;
      padding-top: 0.25rem;
    }

    .pagination {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: center;
      gap: 0.75rem;
      padding-top: 0.5rem;
    }

    .pagination__info {
      font-size: 0.9rem;
      color: var(--text-secondary, #475569);
    }

    @media (max-width: 480px) {
      .catalog-header { align-items: stretch; flex-direction: column; }
      .catalog-title { font-size: 2.4rem; }
      .filters-panel__heading { align-items: flex-start; flex-direction: column; }
      .filters-panel,
      .event-card {
        padding: 0.9rem;
      }

      .event-card::before { margin: -.9rem -.9rem .25rem; }

      .event-card__details {
        grid-template-columns: 1fr;
      }
    }

    .catalog-page { gap: 2rem; }
    .catalog-page .catalog-header {
      display: flex;
      flex-direction: column;
      align-items: flex-start;
      justify-content: center;
      gap: 0;
      min-height: clamp(22rem, 32vw, 31rem);
      padding: clamp(1.6rem, 4.5vw, 4.5rem);
      border-radius: 1.5rem;
      background: linear-gradient(90deg, rgba(14,10,25,.94) 0%, rgba(20,12,36,.8) 34%, rgba(20,12,36,.18) 75%), url('/live-cover.png') center 48% / cover;
      color: white;
    }
    .catalog-page .catalog-header > div { width: min(100%, 39rem); }
    .catalog-page .catalog-title {
      color: #fff;
      max-width: 10ch;
      font-size: clamp(3.1rem, 6vw, 6rem);
      line-height: .94;
      letter-spacing: -.065em;
      margin: .8rem 0 1rem;
    }
    .catalog-page .catalog-eyebrow { color: #d3fa84; }
    .catalog-page .catalog-subtitle { color: #e9e4f2; max-width: 30rem; font-size: 1.05rem; }
    .hero-explore { display: inline-flex; align-items: center; gap: 1rem; }
    .catalog-page .filters-panel { border-radius: 1.25rem; padding: 1.3rem 1.5rem; }
    .filters-panel__heading { padding-bottom: .65rem; margin-bottom: .8rem; }
    .filters-form > .filters-grid { grid-template-columns: minmax(0, 2fr) minmax(0, 1fr); }
    .advanced-filters { color: var(--text-secondary); }
    .advanced-filters summary { cursor: pointer; font-size: .9rem; font-weight: 650; width: fit-content; }
    .advanced-filters .filters-grid { margin-top: .9rem; }
    .filters-form { gap: .8rem; }
    .catalog-page .event-card { padding: 0 0 1rem; gap: .7rem; border-radius: 1rem; }
    .catalog-page .event-card::before { display: none; }
    .event-card > :not(.event-art) { margin-left: 1rem; margin-right: 1rem; }
    .catalog-page .event-art {
      width: 100%;
      height: auto;
      aspect-ratio: 1.55;
      margin: 0 0 .25rem;
      background-size: cover;
      background-position: center;
      position: relative;
      border-radius: .95rem .95rem 0 0;
    }
    .event-art::after { content: ''; position: absolute; inset: 45% 0 0; background: linear-gradient(transparent,rgba(0,0,0,.64)); }
    .event-art__date { z-index: 1; left: 1rem; right: auto; bottom: .8rem; font-size: .75rem; letter-spacing: 0; }
    .event-card__details { gap: .65rem; }
    .event-card__footer { padding-top: .4rem; }
    @media (max-width: 640px) {
      .catalog-page .catalog-header { min-height: 21rem; background-position: 60% center; }
      .catalog-page .catalog-title { font-size: clamp(2.8rem, 11vw, 4rem); }
      .filters-form > .filters-grid { grid-template-columns: 1fr; }
    }
  `,
})
export class CatalogPageComponent {
  coverFor(title: string): string {
    const normalized = title.toLocaleLowerCase('fr');
    const file = normalized.includes('jazz') ? 'cover-jazz.png'
      : /danse|dance|ballet/.test(normalized) ? 'cover-dance.png'
      : /rock|guitare/.test(normalized) ? 'cover-rock.png' : 'live-cover.png';
    return `url('/${file}')`;
  }

  private readonly cardDateFormatter = new Intl.DateTimeFormat('fr-FR', {
    month: 'short', day: '2-digit', weekday: 'short',
  });

  cardDate(value: string): { month: string; day: string; weekday: string } {
    const date = new Date(value);
    if (Number.isNaN(date.getTime())) return { month: '—', day: '—', weekday: '—' };
    const parts = this.cardDateFormatter.formatToParts(date);
    const part = (type: Intl.DateTimeFormatPartTypes) =>
      (parts.find(item => item.type === type)?.value ?? '—').replace(/\.$/, '').toLocaleUpperCase('fr');
    return { month: part('month'), day: part('day'), weekday: part('weekday') };
  }

  hasAdvancedFilters(): boolean {
    const value = this.filterForm.getRawValue();
    return !!(value.category || value.from || value.to || value.minPrice !== null ||
      value.maxPrice !== null || value.sort !== DEFAULT_SORT || value.size !== DEFAULT_SIZE);
  }
  private readonly fb = inject(FormBuilder);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly eventApi = inject(EventApiService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly reloadTrigger = new Subject<void>();

  readonly uiMessage = uiMessage;
  readonly messages = UI_MESSAGES;

  readonly filterForm = this.fb.nonNullable.group({
    q: [''],
    city: [''],
    category: [''],
    minPrice: this.fb.control<number | null>(null),
    maxPrice: this.fb.control<number | null>(null),
    from: [''],
    to: [''],
    sort: [DEFAULT_SORT],
    size: [DEFAULT_SIZE],
  });

  readonly loading = signal<boolean>(true);
  readonly error = signal<ApiError | null>(null);
  readonly pageData = signal<PublicEventPage | null>(null);
  readonly currentPage = signal<number>(0);

  readonly events = computed(() => this.pageData()?.content ?? []);
  readonly totalElements = computed(() => this.pageData()?.totalElements ?? 0);
  readonly totalPages = computed(() => this.pageData()?.totalPages ?? 0);
  readonly displayPage = computed(() => this.currentPage() + 1);
  readonly displayTotalPages = computed(() => Math.max(this.totalPages(), 1));
  readonly hasPreviousPage = computed(() => this.currentPage() > 0);
  readonly hasNextPage = computed(() => this.currentPage() + 1 < this.totalPages());

  readonly formatDate = formatEventDate;
  readonly formatPrice = formatPriceEur;
  readonly availabilityDisplay = getAvailabilityDisplay;

  constructor() {
    combineLatest([this.route.queryParamMap, this.reloadTrigger])
      .pipe(
        tap(([paramMap]) => {
          this.syncFormFromQueryParams(paramMap);
          this.loading.set(true);
          this.error.set(null);
        }),
        switchMap(([paramMap]) => {
          const searchParams = this.buildSearchParamsFromQuery(paramMap);
          this.currentPage.set(searchParams.page ?? 0);
          return this.eventApi.searchPublicEvents(searchParams).pipe(
            catchError((err: unknown) => {
              this.error.set(
                isApiError(err)
                  ? err
                  : {
                      kind: 'HTTP_ERROR',
                      status: null,
                      title: uiMessage(UI_MESSAGES.catalogErrorUnexpectedTitle),
                      detail: uiMessage(UI_MESSAGES.catalogErrorLoadDetail),
                    },
              );
              return of<PublicEventPage | null>(null);
            }),
            finalize(() => this.loading.set(false)),
          );
        }),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((page) => {
        if (page !== null) {
          this.pageData.set(page);
        }
      });

    this.reloadTrigger.next();
  }

  onApplyFilters(): void {
    const queryParams = this.buildQueryParamsFromForm(0);
    void this.router.navigate([], {
      relativeTo: this.route,
      queryParams,
    });
  }

  onResetFilters(): void {
    this.filterForm.reset({
      q: '',
      city: '',
      category: '',
      minPrice: null,
      maxPrice: null,
      from: '',
      to: '',
      sort: DEFAULT_SORT,
      size: DEFAULT_SIZE,
    });
    void this.router.navigate([], {
      relativeTo: this.route,
      queryParams: {},
    });
  }

  onPageChange(targetPage: number): void {
    if (targetPage < 0) {
      return;
    }
    const queryParams = this.buildQueryParamsFromForm(targetPage);
    void this.router.navigate([], {
      relativeTo: this.route,
      queryParams,
    });
  }

  reload(): void {
    this.reloadTrigger.next();
  }

  private syncFormFromQueryParams(paramMap: ParamMap): void {
    const rawSort = paramMap.get('sort');
    const sort: PublicEventSort = isPublicEventSort(rawSort) ? rawSort : DEFAULT_SORT;
    const size = parseBoundedSize(paramMap.get('size'));

    this.filterForm.patchValue(
      {
        q: paramMap.get('q') ?? '',
        city: paramMap.get('city') ?? '',
        category: paramMap.get('category') ?? '',
        minPrice: parseOptionalNumber(paramMap.get('minPrice')),
        maxPrice: parseOptionalNumber(paramMap.get('maxPrice')),
        from: toDateInputValue(paramMap.get('from')),
        to: toDateInputValue(paramMap.get('to')),
        sort,
        size,
      },
      { emitEvent: false },
    );
  }

  private buildSearchParamsFromQuery(paramMap: ParamMap): PublicEventSearchParams {
    const rawSort = paramMap.get('sort');
    const sort: PublicEventSort = isPublicEventSort(rawSort) ? rawSort : DEFAULT_SORT;
    const minPrice = parseOptionalNumber(paramMap.get('minPrice'));
    const maxPrice = parseOptionalNumber(paramMap.get('maxPrice'));
    const from = toIsoInstant(paramMap.get('from') ?? '', false);
    const to = toIsoInstant(paramMap.get('to') ?? '', true);

    return {
      q: paramMap.get('q')?.trim() || undefined,
      city: paramMap.get('city')?.trim() || undefined,
      category: paramMap.get('category')?.trim() || undefined,
      from,
      to,
      minPrice: minPrice ?? undefined,
      maxPrice: maxPrice ?? undefined,
      page: parseNonNegativeInt(paramMap.get('page'), 0),
      size: parseBoundedSize(paramMap.get('size')),
      sort,
    };
  }

  private buildQueryParamsFromForm(page: number): Record<string, string | number> {
    const raw = this.filterForm.getRawValue();
    const queryParams: Record<string, string | number> = {};

    const textFields: readonly [string, string][] = [
      ['q', raw.q.trim()],
      ['city', raw.city.trim()],
      ['category', raw.category.trim()],
    ];
    for (const [key, value] of textFields) {
      if (value.length > 0) {
        queryParams[key] = value;
      }
    }

    const fromIso = toIsoInstant(raw.from, false);
    if (fromIso) {
      queryParams['from'] = fromIso;
    }
    const toIso = toIsoInstant(raw.to, true);
    if (toIso) {
      queryParams['to'] = toIso;
    }

    if (raw.minPrice !== null && Number.isFinite(raw.minPrice)) {
      queryParams['minPrice'] = raw.minPrice;
    }
    if (raw.maxPrice !== null && Number.isFinite(raw.maxPrice)) {
      queryParams['maxPrice'] = raw.maxPrice;
    }
    if (page > 0) {
      queryParams['page'] = page;
    }
    if (raw.size !== DEFAULT_SIZE) {
      queryParams['size'] = raw.size;
    }
    if (raw.sort !== DEFAULT_SORT) {
      queryParams['sort'] = raw.sort;
    }

    return queryParams;
  }
}
