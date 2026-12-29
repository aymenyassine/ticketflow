import { Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { catchError, finalize, of, Subject, switchMap, tap } from 'rxjs';

import { type AdminEventResponse, EventAdminApiService } from '../../core/api/event-admin-api.service';
import { type ApiError, isApiError } from '../../core/api/event-api.service';
import { formatEventDate, formatPriceEur } from '../../shared/availability';
import { LoadingStateComponent } from '../../shared/loading-state/loading-state.component';
import { StatusMessageComponent } from '../../shared/status-message/status-message.component';
import { UI_MESSAGES, uiMessage } from '../../shared/i18n/messages';

interface StatusDisplay {
  readonly labelKey: string;
  readonly badgeClass: string;
}

const STATUS_DISPLAY_MAP: Record<string, StatusDisplay> = {
  DRAFT: { labelKey: UI_MESSAGES.organizerStatusDraft, badgeClass: 'badge badge--draft' },
  PUBLISHED: { labelKey: UI_MESSAGES.organizerStatusPublished, badgeClass: 'badge badge--available' },
  CLOSED: { labelKey: UI_MESSAGES.organizerStatusClosed, badgeClass: 'badge badge--sold-out' },
};

function getStatusDisplay(status: string): { label: string; badgeClass: string } {
  const entry = STATUS_DISPLAY_MAP[status];
  return entry
    ? { label: uiMessage(entry.labelKey), badgeClass: entry.badgeClass }
    : { label: status, badgeClass: 'badge' };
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
  selector: 'app-event-admin-page',
  standalone: true,
  imports: [RouterLink, LoadingStateComponent, StatusMessageComponent],
  template: `
    <div class="admin-page">
      <header class="admin-header">
        <div>
          <h1 class="admin-title">{{ uiMessage(messages.organizerTitle) }}</h1>
          <p class="admin-subtitle">
            {{ uiMessage(messages.organizerSubtitle) }}
          </p>
        </div>
        <a routerLink="/admin/events/new" class="btn btn--primary">{{ uiMessage(messages.organizerCreateDraft) }}</a>
      </header>

      @if (actionError(); as bannerError) {
        <div class="error-banner-wrap">
          <app-status-message
            mode="error"
            [title]="bannerError.title"
            [message]="bannerError.detail"
          />
          <button
            type="button"
            class="btn btn--secondary btn--sm"
            (click)="dismissActionError()"
            [attr.aria-label]="uiMessage(messages.organizerDismissErrorAria)"
          >
            {{ uiMessage(messages.organizerDismissError) }}
          </button>
        </div>
      }

      @if (loading()) {
        <app-loading-state
          mode="loading"
          [title]="uiMessage(messages.organizerLoadingTitle)"
          [message]="uiMessage(messages.organizerLoadingMessage)"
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
      } @else if (events().length === 0) {
        <app-loading-state
          mode="empty"
          [title]="uiMessage(messages.organizerEmptyTitle)"
          [message]="uiMessage(messages.organizerEmptyMessage)"
        />
      } @else {
        <div class="table-wrapper">
          <table class="events-table">
            <thead>
              <tr>
                <th scope="col">{{ uiMessage(messages.organizerTableTitle) }}</th>
                <th scope="col">{{ uiMessage(messages.organizerTableStatus) }}</th>
                <th scope="col">{{ uiMessage(messages.organizerTableDate) }}</th>
                <th scope="col">{{ uiMessage(messages.organizerTableVenue) }}</th>
                <th scope="col">{{ uiMessage(messages.organizerTablePrice) }}</th>
                <th scope="col">{{ uiMessage(messages.organizerTableVersion) }}</th>
                <th scope="col">{{ uiMessage(messages.organizerTableActions) }}</th>
              </tr>
            </thead>
            <tbody>
              @for (event of events(); track event.id) {
                @let statusInfo = statusDisplay(event.status);
                @let isBusy = pendingEventId() === event.id;
                <tr>
                  <td class="cell-title">{{ event.title }}</td>
                  <td>
                    <span [class]="statusInfo.badgeClass">{{ statusInfo.label }}</span>
                  </td>
                  <td>{{ formatDate(event.startsAt) }}</td>
                  <td>{{ event.city || event.venue }}</td>
                  <td>{{ formatPrice(event.price) }}</td>
                  <td>v{{ event.version }}</td>
                  <td class="cell-actions">
                    <a
                      [routerLink]="['/admin/events', event.id, 'edit']"
                      class="btn btn--secondary btn--sm"
                    >
                      {{ uiMessage(messages.organizerActionEdit) }}
                    </a>
                    @if (event.status === 'DRAFT') {
                      <button
                        type="button"
                        class="btn btn--primary btn--sm"
                        [disabled]="isBusy"
                        (click)="onPublish(event)"
                      >
                        {{ uiMessage(messages.organizerActionPublish) }}
                      </button>
                    }
                    @if (event.status === 'PUBLISHED') {
                      <button
                        type="button"
                        class="btn btn--secondary btn--sm"
                        [disabled]="isBusy"
                        (click)="onClose(event)"
                      >
                        {{ uiMessage(messages.organizerActionClose) }}
                      </button>
                    }
                  </td>
                </tr>
              }
            </tbody>
          </table>
        </div>
      }
    </div>
  `,
  styles: `
    .admin-page {
      display: grid;
      gap: 1.5rem;
      color: #f6f2e9;
    }

    .admin-page > * {
      min-width: 0;
    }

    .admin-header {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: center;
      gap: 1rem;
    }

    .admin-title {
      margin: 0 0 0.25rem;
      font-family: 'Cormorant Garamond', Georgia, serif;
      font-size: clamp(1.6rem, 2.8vw, 2.2rem);
      color: #f6f2e9;
    }

    .admin-subtitle {
      margin: 0;
      color: #a69e8e;
    }

    .error-banner-wrap {
      display: grid;
      gap: 0.75rem;
      justify-items: start;
    }

    .error-banner-wrap app-status-message {
      width: 100%;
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

    .events-table {
      width: 100%;
      border-collapse: collapse;
      text-align: left;
      font-size: 0.92rem;
    }

    .events-table th,
    .events-table td {
      padding: 0.9rem 1rem;
      border-bottom: 1px solid rgba(212, 175, 55, 0.14);
      vertical-align: middle;
      color: #f6f2e9;
    }

    .events-table th {
      font-size: 0.76rem;
      text-transform: uppercase;
      letter-spacing: 0.06em;
      color: #d4af37;
      background: rgba(10, 10, 14, 0.75);
    }

    .events-table tbody tr:hover {
      background: rgba(212, 175, 55, 0.04);
    }

    .events-table tbody tr:last-child td {
      border-bottom: none;
    }

    .cell-title {
      font-weight: 600;
      color: #f6f2e9;
    }

    .cell-actions {
      display: flex;
      flex-wrap: wrap;
      gap: 0.5rem;
    }

    .badge--draft {
      background: rgba(166, 158, 142, 0.16);
      color: #d6cfc2;
      border: 1px solid rgba(166, 158, 142, 0.3);
    }

    .btn--primary {
      background: linear-gradient(135deg, #d4af37 0%, #f3d98b 100%);
      color: #0b0b0f;
      border: 1px solid #f3d98b;
      font-weight: 700;
    }

    .btn--secondary {
      background: rgba(24, 24, 32, 0.9);
      color: #f6f2e9;
      border: 1px solid rgba(212, 175, 55, 0.28);
    }

    .btn--secondary:hover:not(:disabled) {
      border-color: #d4af37;
      color: #f3d98b;
      background: rgba(212, 175, 55, 0.08);
    }
  `,
})
export class EventAdminPageComponent {
  private readonly adminApi = inject(EventAdminApiService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly reloadTrigger = new Subject<void>();

  readonly uiMessage = uiMessage;
  readonly messages = UI_MESSAGES;
  readonly loading = signal<boolean>(true);
  readonly loadError = signal<ApiError | null>(null);
  readonly actionError = signal<ApiError | null>(null);
  readonly events = signal<readonly AdminEventResponse[]>([]);
  readonly pendingEventId = signal<string | null>(null);

  readonly formatDate = formatEventDate;
  readonly formatPrice = formatPriceEur;
  readonly statusDisplay = getStatusDisplay;

  constructor() {
    this.reloadTrigger
      .pipe(
        tap(() => {
          this.loading.set(true);
          this.loadError.set(null);
        }),
        switchMap(() =>
          this.adminApi.listAdminEvents().pipe(
            catchError((err: unknown) => {
              this.loadError.set(
                toSafeApiError(err, uiMessage(UI_MESSAGES.organizerErrorLoadList)),
              );
              return of<readonly AdminEventResponse[] | null>(null);
            }),
            finalize(() => this.loading.set(false)),
          ),
        ),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((list) => {
        if (list !== null) {
          this.events.set(list);
        }
      });

    this.reloadTrigger.next();
  }

  reload(): void {
    this.reloadTrigger.next();
  }

  dismissActionError(): void {
    this.actionError.set(null);
  }

  onPublish(event: AdminEventResponse): void {
    this.runEventAction(
      event.id,
      this.adminApi.publishEvent(event.id),
      uiMessage(UI_MESSAGES.organizerErrorPublish),
    );
  }

  onClose(event: AdminEventResponse): void {
    this.runEventAction(
      event.id,
      this.adminApi.closeEvent(event.id),
      uiMessage(UI_MESSAGES.organizerErrorClose),
    );
  }

  private runEventAction(
    eventId: string,
    request$: ReturnType<EventAdminApiService['publishEvent']>,
    fallbackMessage: string,
  ): void {
    this.pendingEventId.set(eventId);
    this.actionError.set(null);

    request$
      .pipe(
        finalize(() => this.pendingEventId.set(null)),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe({
        next: (updated) => {
          this.events.update((current) =>
            current.map((item) => (item.id === updated.id ? updated : item)),
          );
        },
        error: (err: unknown) => {
          this.actionError.set(toSafeApiError(err, fallbackMessage));
        },
      });
  }
}
