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
                        <td class="cell-rate">
                          <div class="occupancy-cell">
                            <div class="progress-track" aria-hidden="true">
                              <div class="progress-fill" [style.width.%]="line.occupancyRate"></div>
                            </div>
                            <span>{{ formatRate(line.occupancyRate) }}</span>
                          </div>
                        </td>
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
      color: #f6f2e9;
    }

    .reports-page > * {
      min-width: 0;
    }

    .back-link {
      display: inline-block;
      margin-bottom: 0.5rem;
      color: #d4af37;
      text-decoration: none;
      font-weight: 600;
      font-size: 0.9rem;
    }

    .back-link:hover {
      color: #f3d98b;
      text-decoration: underline;
    }

    .reports-title {
      margin: 0 0 0.25rem;
      font-family: 'Cormorant Garamond', Georgia, serif;
      font-size: clamp(1.6rem, 2.8vw, 2.2rem);
      color: #f6f2e9;
    }

    .reports-subtitle {
      margin: 0;
      color: #a69e8e;
    }

    .filters-form {
      display: flex;
      flex-wrap: wrap;
      align-items: flex-end;
      gap: 1rem;
      padding: 1.1rem 1.35rem;
      background: rgba(18, 18, 24, 0.88);
      backdrop-filter: blur(16px);
      border: 1px solid rgba(212, 175, 55, 0.22);
      border-radius: 1rem;
      box-shadow: 0 18px 40px rgba(0, 0, 0, 0.45);
    }

    .filter-field {
      display: grid;
      gap: 0.35rem;
    }

    .filter-field label {
      font-size: 0.85rem;
      font-weight: 600;
      color: #f3d98b;
    }

    .filter-field input {
      padding: 0.5rem 0.75rem;
      border: 1px solid rgba(212, 175, 55, 0.26);
      border-radius: 0.55rem;
      font: inherit;
      color: #f6f2e9;
      background: rgba(10, 10, 14, 0.85);
    }

    .btn--primary {
      background: linear-gradient(135deg, #d4af37 0%, #f3d98b 100%);
      color: #0b0b0f;
      border: 1px solid #f3d98b;
      font-weight: 700;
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
      font-family: 'Cormorant Garamond', Georgia, serif;
      font-size: 1.35rem;
      color: #f6f2e9;
    }

    .scope-badge {
      display: inline-flex;
      align-items: center;
      padding: 0.25rem 0.8rem;
      border-radius: 999px;
      font-size: 0.82rem;
      font-weight: 600;
      background: rgba(212, 175, 55, 0.14);
      border: 1px solid rgba(212, 175, 55, 0.32);
      color: #f3d98b;
    }

    .summary-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(170px, 1fr));
      gap: 1rem;
    }

    .summary-card {
      display: grid;
      gap: 0.35rem;
      padding: 1.1rem 1.25rem;
      background: rgba(18, 18, 24, 0.88);
      backdrop-filter: blur(16px);
      border: 1px solid rgba(212, 175, 55, 0.22);
      border-radius: 1rem;
      box-shadow: 0 14px 32px rgba(0, 0, 0, 0.38);
    }

    .summary-card--highlight {
      border-color: rgba(212, 175, 55, 0.58);
      background: linear-gradient(135deg, rgba(212, 175, 55, 0.18) 0%, rgba(18, 18, 24, 0.94) 100%);
      box-shadow: 0 16px 36px rgba(212, 175, 55, 0.14);
    }

    .summary-card--highlight .summary-value {
      color: #f3d98b;
    }

    .summary-label {
      font-size: 0.85rem;
      color: #a69e8e;
    }

    .summary-value {
      font-size: 1.55rem;
      font-weight: 700;
      color: #f6f2e9;
    }

    .summary-value--confirmed {
      color: #4ade80;
    }

    .summary-value--cancelled {
      color: #f87171;
    }

    .summary-value--pending {
      color: #fbbf24;
    }

    .table-wrapper {
      max-width: 100%;
      overflow-x: auto;
      background: rgba(18, 18, 24, 0.88);
      backdrop-filter: blur(16px);
      border: 1px solid rgba(212, 175, 55, 0.22);
      border-radius: 1rem;
      box-shadow: 0 18px 40px rgba(0, 0, 0, 0.45);
    }

    .reports-table {
      width: 100%;
      border-collapse: collapse;
      text-align: left;
      font-size: 0.92rem;
    }

    .reports-table th,
    .reports-table td {
      padding: 0.9rem 1rem;
      border-bottom: 1px solid rgba(212, 175, 55, 0.14);
      vertical-align: middle;
      color: #f6f2e9;
    }

    .reports-table th {
      font-size: 0.76rem;
      text-transform: uppercase;
      letter-spacing: 0.06em;
      color: #d4af37;
      background: rgba(10, 10, 14, 0.75);
    }

    .reports-table tbody tr:hover {
      background: rgba(212, 175, 55, 0.04);
    }

    .reports-table tbody tr:last-child td {
      border-bottom: none;
    }

    .cell-title {
      font-weight: 600;
      color: #f6f2e9;
    }

    .cell-rate {
      font-weight: 600;
      min-width: 145px;
    }

    .occupancy-cell {
      display: flex;
      align-items: center;
      gap: 0.65rem;
    }

    .progress-track {
      flex: 1;
      min-width: 68px;
      height: 0.45rem;
      border-radius: 999px;
      background: rgba(212, 175, 55, 0.14);
      overflow: hidden;
    }

    .progress-fill {
      height: 100%;
      max-width: 100%;
      border-radius: 999px;
      background: linear-gradient(90deg, #d4af37 0%, #f3d98b 100%);
      transition: width 0.5s cubic-bezier(0.22, 1, 0.36, 1);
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
