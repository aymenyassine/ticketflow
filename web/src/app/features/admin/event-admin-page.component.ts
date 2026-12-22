import { Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { catchError, finalize, of, Subject, switchMap, tap } from 'rxjs';

import { type AdminEventResponse, EventAdminApiService } from '../../core/api/event-admin-api.service';
import { type ApiError, isApiError } from '../../core/api/event-api.service';
import { formatEventDate, formatPriceEur } from '../../shared/availability';
import { LoadingStateComponent } from '../../shared/loading-state/loading-state.component';

interface StatusDisplay {
  readonly label: string;
  readonly badgeClass: string;
}

const STATUS_DISPLAY_MAP: Record<string, StatusDisplay> = {
  DRAFT: { label: 'Brouillon', badgeClass: 'badge badge--draft' },
  PUBLISHED: { label: 'Publié', badgeClass: 'badge badge--available' },
  CLOSED: { label: 'Clôturé', badgeClass: 'badge badge--sold-out' },
};

function getStatusDisplay(status: string): StatusDisplay {
  return STATUS_DISPLAY_MAP[status] ?? { label: status, badgeClass: 'badge' };
}

function toSafeApiError(err: unknown, fallbackDetail: string): ApiError {
  return isApiError(err)
    ? err
    : {
        kind: 'HTTP_ERROR',
        status: null,
        title: 'Erreur inattendue',
        detail: fallbackDetail,
      };
}

@Component({
  selector: 'app-event-admin-page',
  standalone: true,
  imports: [RouterLink, LoadingStateComponent],
  template: `
    <div class="admin-page">
      <header class="admin-header">
        <div>
          <h1 class="admin-title">Console Organisateur</h1>
          <p class="admin-subtitle">
            Créez vos brouillons, ajustez les tarifs et publiez vos événements.
          </p>
        </div>
        <a routerLink="/admin/events/new" class="btn btn--primary">Créer un brouillon</a>
      </header>

      @if (actionError(); as bannerError) {
        <div class="error-banner" role="alert">
          <div class="error-banner__copy">
            <strong>{{ bannerError.title }}</strong>
            <span>{{ bannerError.detail }}</span>
          </div>
          <button
            type="button"
            class="btn btn--secondary btn--sm"
            (click)="dismissActionError()"
            aria-label="Fermer le message d'erreur"
          >
            Fermer
          </button>
        </div>
      }

      @if (loading()) {
        <app-loading-state
          mode="loading"
          title="Chargement de vos événements"
          message="Récupération des brouillons et événements gérés..."
        />
      } @else if (loadError(); as currentError) {
        <app-loading-state
          mode="error"
          [title]="currentError.title"
          [message]="currentError.detail"
          [showRetry]="true"
          retryLabel="Réessayer"
          (retry)="reload()"
        />
      } @else if (events().length === 0) {
        <app-loading-state
          mode="empty"
          title="Aucun événement géré"
          message="Vous n'avez encore aucun événement. Créez votre premier brouillon."
        />
      } @else {
        <div class="table-wrapper">
          <table class="events-table">
            <thead>
              <tr>
                <th scope="col">Titre</th>
                <th scope="col">Statut</th>
                <th scope="col">Date</th>
                <th scope="col">Lieu</th>
                <th scope="col">Tarif</th>
                <th scope="col">Version</th>
                <th scope="col">Actions</th>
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
                      Modifier
                    </a>
                    @if (event.status === 'DRAFT') {
                      <button
                        type="button"
                        class="btn btn--primary btn--sm"
                        [disabled]="isBusy"
                        (click)="onPublish(event)"
                      >
                        Publier
                      </button>
                    }
                    @if (event.status === 'PUBLISHED') {
                      <button
                        type="button"
                        class="btn btn--secondary btn--sm"
                        [disabled]="isBusy"
                        (click)="onClose(event)"
                      >
                        Clôturer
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
      font-size: clamp(1.5rem, 2.5vw, 2rem);
      color: var(--text-primary, #0f172a);
    }

    .admin-subtitle {
      margin: 0;
      color: var(--text-secondary, #475569);
    }

    .error-banner {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: center;
      gap: 1rem;
      padding: 1rem 1.25rem;
      border-radius: 0.75rem;
      border: 1px solid #f3b8b8;
      background: #fff5f5;
      color: #7f1d1d;
    }

    .error-banner__copy {
      display: grid;
      gap: 0.2rem;
    }

    .table-wrapper {
      overflow-x: auto;
      background: var(--surface-card, #ffffff);
      border: 1px solid var(--border-color, #d8dee9);
      border-radius: 0.75rem;
    }

    .events-table {
      width: 100%;
      border-collapse: collapse;
      text-align: left;
      font-size: 0.92rem;
    }

    .events-table th,
    .events-table td {
      padding: 0.85rem 1rem;
      border-bottom: 1px solid #e2e8f0;
      vertical-align: middle;
    }

    .events-table th {
      font-size: 0.78rem;
      text-transform: uppercase;
      letter-spacing: 0.04em;
      color: var(--text-secondary, #475569);
      background: #f8fafc;
    }

    .events-table tbody tr:last-child td {
      border-bottom: none;
    }

    .cell-title {
      font-weight: 600;
      color: var(--text-primary, #0f172a);
    }

    .cell-actions {
      display: flex;
      flex-wrap: wrap;
      gap: 0.5rem;
    }

    .badge--draft {
      background: #e2e8f0;
      color: #334155;
    }
  `,
})
export class EventAdminPageComponent {
  private readonly adminApi = inject(EventAdminApiService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly reloadTrigger = new Subject<void>();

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
                toSafeApiError(err, 'Impossible de charger la liste des événements.'),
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
    this.runEventAction(event.id, this.adminApi.publishEvent(event.id), 'Impossible de publier cet événement.');
  }

  onClose(event: AdminEventResponse): void {
    this.runEventAction(event.id, this.adminApi.closeEvent(event.id), 'Impossible de clôturer cet événement.');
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
