import { Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { catchError, finalize, forkJoin, of, Subject, switchMap, tap } from 'rxjs';

import { type ApiError, isApiError } from '../../core/api/event-api.service';
import {
  type CapacityReportResponse,
  ReportApiService,
  type SalesReportResponse,
} from '../../core/api/report-api.service';
import { formatPriceMad } from '../../shared/availability';
import { UI_MESSAGES, uiMessage } from '../../shared/i18n/messages';
import { LoadingStateComponent } from '../../shared/loading-state/loading-state.component';
import { StatusMessageComponent } from '../../shared/status-message/status-message.component';

interface ReportsBundle {
  readonly sales: SalesReportResponse;
  readonly capacity: CapacityReportResponse;
}

function defaultDateRange(): { from: string; to: string } {
  const today = new Date();
  const thirtyDaysAgo = new Date(today.getTime() - 30 * 24 * 60 * 60 * 1000);
  return {
    from: thirtyDaysAgo.toISOString().slice(0, 10),
    to: today.toISOString().slice(0, 10),
  };
}

function formatOccupancyRate(rate: number): string {
  if (!Number.isFinite(rate)) {
    return '0 %';
  }
  const formatted = new Intl.NumberFormat('fr-FR', {
    minimumFractionDigits: 0,
    maximumFractionDigits: 2,
  }).format(rate);
  return `${formatted} %`;
}

function toSafeApiError(err: unknown, fallbackDetail: string): ApiError {
  return isApiError(err)
    ? err
    : {
        kind: 'HTTP_ERROR',
        status: null,
        title: uiMessage(UI_MESSAGES.catalogErrorUnexpectedTitle),
        detail: fallbackDetail,
      };
}

@Component({
  selector: 'app-reports-page',
  standalone: true,
  imports: [RouterLink, LoadingStateComponent, StatusMessageComponent],
  template: `
    <div class="reports-page">
      <header class="reports-header">
        <div>
          <a routerLink="/admin/events" class="back-link">
            {{ uiMessage(messages.reportsBackToOrganizer) }}
          </a>
          <h1 class="reports-title">{{ uiMessage(messages.reportsTitle) }}</h1>
          <p class="reports-subtitle">{{ uiMessage(messages.reportsSubtitle) }}</p>
        </div>
      </header>

      <form
        class="filters-form"
        [attr.aria-label]="uiMessage(messages.reportsFiltersAria)"
        (submit)="onFilterSubmit($event)"
      >
        <div class="filter-field">
          <label for="report-from">{{ uiMessage(messages.reportsFilterFrom) }}</label>
          <input
            id="report-from"
            type="date"
            [value]="fromDate()"
            (input)="fromDate.set($any($event.target).value)"
            required
          />
        </div>
        <div class="filter-field">
          <label for="report-to">{{ uiMessage(messages.reportsFilterTo) }}</label>
          <input
            id="report-to"
            type="date"
            [value]="toDate()"
            (input)="toDate.set($any($event.target).value)"
            required
          />
        </div>
        <button type="submit" class="btn btn--primary" [disabled]="loading()">
          {{ uiMessage(messages.reportsActionRefresh) }}
        </button>
      </form>

      @if (loading()) {
        <app-loading-state
          mode="loading"
          [title]="uiMessage(messages.reportsLoadingTitle)"
          [message]="uiMessage(messages.reportsLoadingMessage)"
        />
      } @else if (loadError(); as currentError) {
        <app-loading-state
          mode="error"
          [title]="currentError.title"
          [message]="currentError.detail"
          [showRetry]="true"
          [retryLabel]="uiMessage(messages.catalogErrorRetry)"
          (retry)="reload()"
        />
      } @else if (isCompletelyEmpty()) {
        <app-loading-state
          mode="empty"
          [title]="uiMessage(messages.reportsEmptyTitle)"
          [message]="uiMessage(messages.reportsEmptyMessage)"
        />
      } @else {
        @if (salesReport(); as sales) {
          <section class="report-section" aria-labelledby="sales-heading">
            <div class="section-header">
              <h2 id="sales-heading" class="section-title">
                {{ uiMessage(messages.reportsSalesHeading) }}
              </h2>
              <span class="scope-badge">
                {{ uiMessage(messages.reportsSalesScope) }} : {{ sales.scope }}
              </span>
            </div>

            <div class="summary-grid">
              <article class="summary-card">
                <span class="summary-label">{{ uiMessage(messages.reportsSalesTotalBookings) }}</span>
                <strong class="summary-value">{{ sales.totalBookings }}</strong>
              </article>
              <article class="summary-card">
                <span class="summary-label">{{ uiMessage(messages.reportsSalesConfirmed) }}</span>
                <strong class="summary-value summary-value--confirmed">{{ sales.confirmedBookings }}</strong>
              </article>
              <article class="summary-card">
                <span class="summary-label">{{ uiMessage(messages.reportsSalesCancelled) }}</span>
                <strong class="summary-value summary-value--cancelled">{{ sales.cancelledBookings }}</strong>
              </article>
              <article class="summary-card">
                <span class="summary-label">{{ uiMessage(messages.reportsSalesPending) }}</span>
                <strong class="summary-value summary-value--pending">{{ sales.pendingBookings }}</strong>
              </article>
              <article class="summary-card summary-card--highlight">
                <span class="summary-label">{{ uiMessage(messages.reportsSalesTotalRevenue) }}</span>
                <strong class="summary-value">{{ formatPrice(sales.totalRevenue) }}</strong>
              </article>
            </div>
          </section>
        }

        @if (capacityReport(); as capacity) {
          <section class="report-section" aria-labelledby="capacity-heading">
            <h2 id="capacity-heading" class="section-title">
              {{ uiMessage(messages.reportsCapacityHeading) }}
            </h2>

            @if (capacity.events.length === 0) {
              <app-status-message
                mode="empty"
                [title]="uiMessage(messages.reportsCapacityEmptyTitle)"
                [message]="uiMessage(messages.reportsCapacityEmptyMessage)"
              />
            } @else {
              <div class="table-wrapper">
                <table class="reports-table">
                  <thead>
                    <tr>
                      <th scope="col">{{ uiMessage(messages.reportsTableEvent) }}</th>
                      <th scope="col">{{ uiMessage(messages.reportsTableCapacity) }}</th>
                      <th scope="col">{{ uiMessage(messages.reportsTableReserved) }}</th>
                      <th scope="col">{{ uiMessage(messages.reportsTableAvailable) }}</th>
                      <th scope="col">{{ uiMessage(messages.reportsTableOccupancy) }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    @for (line of capacity.events; track line.eventId) {
                      <tr>
                        <td class="cell-title">{{ line.eventTitle }}</td>
                        <td>{{ line.totalSeats }}</td>
                        <td>{{ line.reservedSeats }}</td>
                        <td>{{ line.availableSeats }}</td>
                        <td class="cell-rate">{{ formatRate(line.occupancyRate) }}</td>
                      </tr>
                    }
                  </tbody>
                </table>
              </div>
            }
          </section>
        }
      }
    </div>
  `,
  styles: `
    .reports-page {
      display: grid;
      gap: 1.5rem;
    }

    .reports-page > * {
      min-width: 0;
    }

    .back-link {
      display: inline-block;
      margin-bottom: 0.5rem;
      color: var(--brand-primary, #1d4ed8);
      text-decoration: none;
      font-weight: 500;
      font-size: 0.9rem;
    }

    .back-link:hover {
      text-decoration: underline;
    }

    .reports-title {
      margin: 0 0 0.25rem;
      font-size: clamp(1.5rem, 2.5vw, 2rem);
      color: var(--text-primary, #0f172a);
    }

    .reports-subtitle {
      margin: 0;
      color: var(--text-secondary, #475569);
    }

    .filters-form {
      display: flex;
      flex-wrap: wrap;
      align-items: flex-end;
      gap: 1rem;
      padding: 1rem 1.25rem;
      background: var(--surface-card, #ffffff);
      border: 1px solid var(--border-color, #d8dee9);
      border-radius: 0.75rem;
    }

    .filter-field {
      display: grid;
      gap: 0.35rem;
    }

    .filter-field label {
      font-size: 0.85rem;
      font-weight: 600;
      color: var(--text-secondary, #475569);
    }

    .filter-field input {
      padding: 0.5rem 0.75rem;
      border: 1px solid var(--border-color, #cbd5e1);
      border-radius: 0.5rem;
      font: inherit;
      color: var(--text-primary, #0f172a);
      background: #ffffff;
    }

    .report-section {
      display: grid;
      gap: 1rem;
    }

    .section-header {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: 0.75rem;
    }

    .section-title {
      margin: 0;
      font-size: 1.2rem;
      color: var(--text-primary, #0f172a);
    }

    .scope-badge {
      display: inline-flex;
      align-items: center;
      padding: 0.25rem 0.75rem;
      border-radius: 999px;
      font-size: 0.82rem;
      font-weight: 600;
      background: #e2e8f0;
      color: #334155;
    }

    .summary-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(170px, 1fr));
      gap: 1rem;
    }

    .summary-card {
      display: grid;
      gap: 0.35rem;
      padding: 1rem 1.25rem;
      background: var(--surface-card, #ffffff);
      border: 1px solid var(--border-color, #d8dee9);
      border-radius: 0.75rem;
    }

    .summary-card--highlight {
      border-color: #bfdbfe;
      background: #eff6ff;
    }

    .summary-label {
      font-size: 0.85rem;
      color: var(--text-secondary, #475569);
    }

    .summary-value {
      font-size: 1.5rem;
      font-weight: 700;
      color: var(--text-primary, #0f172a);
    }

    .summary-value--confirmed {
      color: #15803d;
    }

    .summary-value--cancelled {
      color: #b91c1c;
    }

    .summary-value--pending {
      color: #b45309;
    }

    .table-wrapper {
      max-width: 100%;
      overflow-x: auto;
      background: var(--surface-card, #ffffff);
      border: 1px solid var(--border-color, #d8dee9);
      border-radius: 0.75rem;
    }

    .reports-table {
      width: 100%;
      border-collapse: collapse;
      text-align: left;
      font-size: 0.92rem;
    }

    .reports-table th,
    .reports-table td {
      padding: 0.85rem 1rem;
      border-bottom: 1px solid #e2e8f0;
      vertical-align: middle;
    }

    .reports-table th {
      font-size: 0.78rem;
      text-transform: uppercase;
      letter-spacing: 0.04em;
      color: var(--text-secondary, #475569);
      background: #f8fafc;
    }

    .reports-table tbody tr:last-child td {
      border-bottom: none;
    }

    .cell-title {
      font-weight: 600;
      color: var(--text-primary, #0f172a);
    }

    .cell-rate {
      font-weight: 600;
    }
  `,
})
export class ReportsPageComponent {
  private readonly reportApi = inject(ReportApiService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly reloadTrigger = new Subject<{ from: string; to: string }>();

  private readonly initialRange = defaultDateRange();

  readonly uiMessage = uiMessage;
  readonly messages = UI_MESSAGES;
  readonly fromDate = signal<string>(this.initialRange.from);
  readonly toDate = signal<string>(this.initialRange.to);
  readonly loading = signal<boolean>(true);
  readonly loadError = signal<ApiError | null>(null);
  readonly salesReport = signal<SalesReportResponse | null>(null);
  readonly capacityReport = signal<CapacityReportResponse | null>(null);

  readonly formatPrice = formatPriceMad;
  readonly formatRate = formatOccupancyRate;

  constructor() {
    this.reloadTrigger
      .pipe(
        tap(() => {
          this.loading.set(true);
          this.loadError.set(null);
        }),
        switchMap(({ from, to }) =>
          forkJoin({
            sales: this.reportApi.getSalesReport(from, to),
            capacity: this.reportApi.getCapacityReport(from, to),
          }).pipe(
            catchError((err: unknown) => {
              this.loadError.set(toSafeApiError(err, uiMessage(UI_MESSAGES.reportsErrorLoad)));
              return of<ReportsBundle | null>(null);
            }),
            finalize(() => this.loading.set(false)),
          ),
        ),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((bundle) => {
        if (bundle !== null) {
          this.salesReport.set(bundle.sales);
          this.capacityReport.set(bundle.capacity);
        }
      });

    this.reload();
  }

  onFilterSubmit(event: Event): void {
    event.preventDefault();
    this.reload();
  }

  reload(): void {
    this.reloadTrigger.next({ from: this.fromDate(), to: this.toDate() });
  }

  isCompletelyEmpty(): boolean {
    const sales = this.salesReport();
    const capacity = this.capacityReport();
    if (!sales || !capacity) {
      return true;
    }
    return sales.totalBookings === 0 && capacity.events.length === 0;
  }
}
