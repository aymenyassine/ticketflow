import { publicationIssues } from './publication-validation';
import { Component, computed, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { catchError, finalize, of, Subject, switchMap, tap } from 'rxjs';

import {
  type AdminEventResponse,
  EventAdminApiService,
} from '../../core/api/event-admin-api.service';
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
  PUBLISHED: {
    labelKey: UI_MESSAGES.organizerStatusPublished,
    badgeClass: 'badge badge--available',
  },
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
          <span class="admin-eyebrow">ENCORE / ORGANIZER DESK</span>
          <h1 class="admin-title">{{ uiMessage(messages.organizerTitle) }}</h1>
          <p class="admin-subtitle">
            Pilotez les ventes, les capacités et vos événements depuis un seul espace.
          </p>
        </div>
        <div class="admin-header__actions">
          <a routerLink="/admin/reports" class="btn btn--secondary">Rapports</a>
          <a routerLink="/admin/events/new" class="btn btn--primary"
            >+ {{ uiMessage(messages.organizerCreateDraft) }}</a
          >
        </div>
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
        @let featured = featuredEvent();
        <section class="hero-event" aria-labelledby="featured-event-title">
          <div class="hero-event__copy">
            <span class="hero-event__eyebrow">UP NEXT · {{ featured?.status || 'EVENT' }}</span>
            <h2 id="featured-event-title">{{ featured?.title }}</h2>
            <p>
              {{ featured?.venue || 'Lieu à confirmer' }} ·
              {{ formatDate(featured?.startsAt ?? '') }}
            </p>
            <div class="hero-event__meter-label">
              <strong>{{ featured?.status }}</strong>
              <span>{{ featured?.capacity || 0 }} places de capacité</span>
            </div>
          </div>
          <div class="hero-event__revenue">
            <span>Prix de départ</span>
            <strong>{{ formatPrice(featured?.price ?? 0) }}</strong>
            <small>{{ featured?.tiers?.length || 0 }} niveaux de billets</small>
          </div>
        </section>

        <section class="metric-grid" aria-label="Vue d'ensemble">
          <article class="metric-card metric-card--dark">
            <span>Événements actifs</span><strong>{{ publishedCount() }}</strong
            ><small>sur {{ events().length }} au total</small>
          </article>
          <article class="metric-card metric-card--mint">
            <span>Capacité totale</span><strong>{{ totalCapacity() }}</strong
            ><small>places configurées</small>
          </article>
          <article class="metric-card metric-card--amber">
            <span>Prix moyen</span><strong>{{ formatPrice(averagePrice()) }}</strong
            ><small>par événement</small>
          </article>
        </section>

        <section class="section-block" aria-labelledby="next-events-title">
          <div class="section-heading">
            <div>
              <span class="section-kicker">PROGRAMMING</span>
              <h2 id="next-events-title">Next up</h2>
            </div>
            <span class="section-count">{{ events().length }} événements</span>
          </div>
          <div class="next-events">
            @for (event of events().slice(0, 4); track event.id) {
              @let statusInfo = statusDisplay(event.status);
              <article class="next-event-card">
                <div class="next-event-card__date">{{ formatDate(event.startsAt) }}</div>
                <div class="next-event-card__body">
                  <span [class]="statusInfo.badgeClass">{{ statusInfo.label }}</span>
                  <h3>{{ event.title }}</h3>
                  <p>{{ event.city || event.venue }}</p>
                </div>
                <a
                  [routerLink]="['/admin/events', event.id, 'edit']"
                  class="next-event-card__arrow"
                  aria-label="Consulter l’événement"
                  >↗</a
                >
              </article>
            }
          </div>
        </section>

        <div class="dashboard-lower-grid">
          <section class="checkin-card" aria-labelledby="checkin-title">
            <div class="section-heading">
              <div>
                <span class="section-kicker">VUE D’ENSEMBLE</span>
                <h2 id="checkin-title">Capacité des événements</h2>
              </div>
            </div>
            <div class="checkin-card__headline">
              <strong>{{ publishedCount() }}</strong
              ><span>événements publiés</span><strong>{{ totalCapacity() }}</strong
              ><span>places suivies</span>
            </div>
            <a routerLink="/admin/reports" class="btn btn--secondary">Consulter les rapports →</a>
          </section>

          <section class="tiers-card" aria-labelledby="tiers-title">
            <div class="section-heading">
              <div>
                <span class="section-kicker">TICKET TIERS</span>
                <h2 id="tiers-title">Billetterie</h2>
              </div>
              @if (featured) {
                <a
                  [routerLink]="['/admin/events', featured.id, 'edit']"
                  class="btn btn--secondary btn--sm"
                  >Modifier</a
                >
              }
            </div>
            <div class="tiers-list">
              <div class="tiers-list__head">
                <span>Tier</span><span>Prix</span><span>Limite</span><span>État</span>
              </div>
              @for (tier of (featured?.tiers ?? []).slice(0, 4); track tier.id) {
                <div class="tiers-list__row">
                  <strong>{{ tier.name }}</strong
                  ><span>{{ formatPrice(tier.price) }}</span
                  ><span>{{ tier.maxPerOrder }}</span
                  ><span class="tier-status">{{ tier.availability }}</span>
                </div>
              }
              @if ((featured?.tiers ?? []).length === 0) {
                <p class="tiers-empty">Aucun niveau de billet configuré.</p>
              }
            </div>
          </section>
        </div>

        <section class="events-table-section" aria-labelledby="all-events-title">
          <div class="section-heading">
            <div>
              <span class="section-kicker">WORKSPACE</span>
              <h2 id="all-events-title">Tous les événements</h2>
            </div>
          </div>
          <div class="admin-events-cards">
            @for (event of events(); track event.id) {
              @let statusInfo = statusDisplay(event.status);
              @let isBusy = pendingEventId() === event.id;
              <article class="admin-event-card">
                <div class="admin-event-card__head">
                  <div>
                    <span class="admin-event-card__date">{{ formatDate(event.startsAt) }}</span>
                    <h3 class="admin-event-card__title">{{ event.title }}</h3>
                  </div>
                  <span [class]="statusInfo.badgeClass">{{ statusInfo.label }}</span>
                </div>

                <div class="admin-event-card__facts">
                  <div class="admin-event-card__fact">
                    <span>Lieu</span>
                    <strong>{{ event.city || event.venue || 'À confirmer' }}</strong>
                  </div>
                  <div class="admin-event-card__fact">
                    <span>Prix de base</span>
                    <strong>{{ formatPrice(event.price) }}</strong>
                  </div>
                </div>

                @if (event.status === 'DRAFT' && publicationIssues(event).length) {
                  <ul class="admin-event-card__issues" aria-label="Conditions de publication">
                    @for (issue of publicationIssues(event); track issue) {
                      <li>{{ issue }}</li>
                    }
                  </ul>
                }

                <div class="admin-event-card__actions">
                  <a
                    [routerLink]="['/admin/events', event.id, 'edit']"
                    class="btn btn--secondary btn--sm"
                    >{{
                      event.status === 'DRAFT'
                        ? uiMessage(messages.organizerActionEdit)
                        : 'Consulter'
                    }}</a
                  >
                  @if (event.status === 'DRAFT') {
                    <button
                      type="button"
                      class="btn btn--primary btn--sm"
                      [disabled]="isBusy || publicationIssues(event).length > 0"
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
                </div>
              </article>
            }
          </div>
        </section>
      }
    </div>
  `,
  styles: `
    .admin-page {
      display: grid;
      gap: 1.5rem;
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
      font-size: clamp(1.5rem, 2.5vw, 2rem);
      color: var(--text-primary, #0f172a);
    }

    .admin-subtitle {
      margin: 0;
      color: var(--text-secondary, #475569);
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

    .admin-page {
      gap: 1.25rem;
    }

    .admin-header {
      align-items: end;
      padding: 0.6rem 0 0.3rem;
    }

    .admin-eyebrow,
    .section-kicker,
    .hero-event__eyebrow {
      display: block;
      margin-bottom: 0.45rem;
      color: var(--brand-accent-dark, #8f3f2c);
      font-size: 0.68rem;
      font-weight: 850;
      letter-spacing: 0.15em;
    }

    .admin-title {
      font-size: clamp(2.2rem, 4vw, 4.5rem);
      line-height: 0.96;
      letter-spacing: -0.055em;
    }

    .admin-header__actions {
      display: flex;
      flex-wrap: wrap;
      gap: 0.6rem;
    }

    .hero-event {
      display: grid;
      grid-template-columns: minmax(0, 1fr) auto;
      gap: 1.5rem;
      padding: 1.5rem 1.7rem;
      border-radius: 1.25rem;
      background: linear-gradient(115deg, #171323 15%, #30205a 65%, #193e5a 100%);
      color: var(--text-inverse, #fffdf9);
      overflow: hidden;
      position: relative;
    }

    .hero-event::after {
      content: '';
      position: absolute;
      width: 12rem;
      height: 12rem;
      right: 7rem;
      top: -5rem;
      border-radius: 50%;
      background: linear-gradient(135deg, #8756f5, #348fa2);
      opacity: 0.45;
    }

    .hero-event__copy,
    .hero-event__revenue {
      position: relative;
      z-index: 1;
    }
    .hero-event__eyebrow {
      color: var(--brand-accent, #efa646);
    }
    .hero-event h2 {
      margin: 0.1rem 0 0.55rem;
      max-width: 16ch;
      font-size: clamp(2.5rem, 6vw, 5.6rem);
      line-height: 0.86;
      letter-spacing: -0.07em;
      text-transform: uppercase;
    }
    .hero-event p {
      margin: 0;
      color: #c8d0ca;
      font-size: 0.9rem;
    }
    .hero-event__meter {
      height: 0.75rem;
      margin-top: 1.35rem;
      max-width: 38rem;
      background: #343a35;
      border-radius: 999px;
      overflow: hidden;
    }
    .hero-event__meter span {
      display: block;
      height: 100%;
      border-radius: inherit;
      background: linear-gradient(90deg, #8756f5, #648fe7, #64c8a5);
    }
    .hero-event__meter-label {
      display: flex;
      justify-content: space-between;
      gap: 1rem;
      max-width: 38rem;
      margin-top: 0.45rem;
      font-size: 0.78rem;
      color: #b8c1ba;
    }
    .hero-event__meter-label strong {
      color: var(--brand-accent, #efa646);
    }
    .hero-event__revenue {
      align-self: end;
      min-width: 11.5rem;
      padding: 1rem 1.15rem;
      border-radius: 1rem;
      background: linear-gradient(135deg, #e2d6ff, #c5dcff);
      color: #261947;
    }
    .hero-event__revenue span,
    .hero-event__revenue small {
      display: block;
      font-size: 0.75rem;
    }
    .hero-event__revenue strong {
      display: block;
      margin: 0.15rem 0;
      font-size: 1.8rem;
      letter-spacing: -0.05em;
    }

    .metric-grid {
      display: grid;
      grid-template-columns: repeat(3, minmax(0, 1fr));
      gap: 1rem;
    }
    .metric-card {
      display: grid;
      gap: 0.2rem;
      padding: 1.15rem 1.25rem;
      min-height: 8.5rem;
      border-radius: 1rem;
    }
    .metric-card span,
    .metric-card small {
      font-size: 0.78rem;
      opacity: 0.8;
    }
    .metric-card strong {
      font-size: 2.35rem;
      line-height: 1;
      letter-spacing: -0.06em;
    }
    .metric-card--dark {
      background: linear-gradient(125deg, #211831, #493080);
      color: #fffdf9;
    }
    .metric-card--dark strong {
      color: var(--brand-accent, #efa646);
    }
    .metric-card--mint {
      background: linear-gradient(125deg, #c2eddf, #9dd6c9);
      color: #123b32;
    }
    .metric-card--amber {
      background: linear-gradient(125deg, #e0d2ff, #bbd3fa);
      color: #292044;
    }

    .section-block,
    .events-table-section {
      display: grid;
      gap: 0.85rem;
    }
    .section-heading {
      display: flex;
      align-items: end;
      justify-content: space-between;
      gap: 1rem;
    }
    .section-heading h2 {
      margin: 0;
      font-size: 1.6rem;
      letter-spacing: -0.05em;
    }
    .section-kicker {
      margin: 0 0 0.25rem;
    }
    .section-count {
      color: var(--text-secondary, #66706a);
      font-size: 0.82rem;
    }

    .next-events {
      display: grid;
      grid-template-columns: repeat(4, minmax(0, 1fr));
      gap: 0.85rem;
    }
    .next-event-card {
      display: grid;
      grid-template-columns: 4rem minmax(0, 1fr) auto;
      align-items: center;
      gap: 0.7rem;
      min-height: 7.5rem;
      padding: 0.75rem;
      border-radius: 1rem;
      background: linear-gradient(135deg, #fff, #f0ebfc);
      border: 1px solid #ddd5ee;
    }
    .next-event-card:nth-child(4n + 2) {
      background: linear-gradient(135deg, #fff, #e6efff);
    }
    .next-event-card:nth-child(4n + 3) {
      background: linear-gradient(135deg, #fff, #e1f3ed);
    }
    .next-event-card:nth-child(4n + 2) .next-event-card__date {
      --date-start: #343b80;
      --date-end: #426cb0;
    }
    .next-event-card:nth-child(4n + 3) .next-event-card__date {
      --date-start: #27645f;
      --date-end: #39877b;
    }
    .next-event-card__date {
      display: grid;
      place-items: center;
      min-height: 5.8rem;
      padding: 0.35rem;
      border-radius: 0.7rem;
      background: linear-gradient(145deg, var(--date-start, #493080), var(--date-end, #6846bd));
      color: #fffdf9;
      text-align: center;
      font-size: 0.72rem;
      font-weight: 800;
      line-height: 1.1;
    }
    .next-event-card__body {
      min-width: 0;
    }
    .next-event-card__body .badge {
      margin-bottom: 0.35rem;
      font-size: 0.62rem;
    }
    .next-event-card__body h3 {
      margin: 0;
      font-size: 0.98rem;
      line-height: 1.05;
    }
    .next-event-card__body p {
      margin: 0.35rem 0 0;
      color: var(--text-secondary, #66706a);
      font-size: 0.75rem;
      white-space: nowrap;
      overflow: hidden;
      text-overflow: ellipsis;
    }
    .next-event-card__arrow {
      align-self: start;
      color: var(--brand-primary, #384c42);
      font-size: 1.1rem;
      text-decoration: none;
    }

    .dashboard-lower-grid {
      display: grid;
      grid-template-columns: minmax(0, 1.1fr) minmax(0, 1fr);
      gap: 1rem;
    }
    .checkin-card,
    .tiers-card {
      min-width: 0;
      padding: 1.25rem;
      border-radius: 1rem;
    }
    .checkin-card {
      background: linear-gradient(125deg, #c2eddf, #9dd6c9);
      color: #123b32;
    }
    .tiers-card {
      background: linear-gradient(125deg, #e0d2ff, #bbd3fa);
      color: #292044;
    }
    .live-dot {
      color: #28573d;
      font-size: 0.78rem;
      font-weight: 800;
    }
    .checkin-card__headline {
      display: flex;
      align-items: baseline;
      flex-wrap: wrap;
      gap: 0.3rem 0.6rem;
      margin: 1rem 0 0.5rem;
    }
    .checkin-card__headline strong {
      font-size: 2.65rem;
      letter-spacing: -0.07em;
    }
    .checkin-card__headline span {
      margin-right: 1.1rem;
      font-size: 0.75rem;
    }
    .checkin-card__chart {
      display: flex;
      align-items: end;
      gap: 0.45rem;
      height: 5.3rem;
      padding: 0.4rem 0;
      border-bottom: 1px solid rgba(16, 42, 34, 0.28);
      background: repeating-linear-gradient(
        to top,
        transparent 0,
        transparent 1.25rem,
        rgba(255, 255, 255, 0.2) 1.3rem
      );
    }
    .checkin-card__chart i {
      flex: 1;
      min-width: 0.5rem;
      border-radius: 0.3rem 0.3rem 0 0;
      background: rgba(255, 253, 249, 0.78);
    }
    .checkin-card__chart i:nth-child(1) {
      height: 18%;
    }
    .checkin-card__chart i:nth-child(2) {
      height: 35%;
    }
    .checkin-card__chart i:nth-child(3) {
      height: 42%;
    }
    .checkin-card__chart i:nth-child(4) {
      height: 58%;
    }
    .checkin-card__chart i:nth-child(5) {
      height: 76%;
    }
    .checkin-card__chart i:nth-child(6) {
      height: 65%;
    }
    .checkin-card__chart i:nth-child(7) {
      height: 88%;
    }
    .checkin-card__chart i:nth-child(8) {
      height: 72%;
    }
    .checkin-card__note {
      margin: 0.75rem 0 0;
      font-size: 0.76rem;
      opacity: 0.78;
    }
    .tiers-list {
      margin-top: 1rem;
    }
    .tiers-list__head,
    .tiers-list__row {
      display: grid;
      grid-template-columns: 1.3fr 0.7fr 0.7fr 0.8fr;
      gap: 0.5rem;
      align-items: center;
      padding: 0.65rem 0;
      border-bottom: 1px solid rgba(48, 37, 22, 0.18);
      font-size: 0.78rem;
    }
    .tiers-list__head {
      font-size: 0.68rem;
      opacity: 0.72;
    }
    .tier-status {
      color: var(--brand-accent-dark, #8f3f2c);
      font-weight: 800;
      font-size: 0.68rem;
    }
    .tiers-empty {
      font-size: 0.82rem;
      opacity: 0.7;
    }

    .events-table-section {
      margin-top: 0.5rem;
    }
    .events-table-section .table-wrapper {
      box-shadow: none;
    }

    @media (max-width: 900px) {
      .next-events {
        grid-template-columns: repeat(2, minmax(0, 1fr));
      }
      .dashboard-lower-grid {
        grid-template-columns: 1fr;
      }
    }

    @media (max-width: 640px) {
      .admin-header,
      .hero-event,
      .section-heading {
        align-items: flex-start;
        flex-direction: column;
      }
      .hero-event__revenue {
        width: 100%;
      }
      .metric-grid,
      .next-events {
        grid-template-columns: 1fr;
      }
      .next-event-card {
        grid-template-columns: 4.5rem minmax(0, 1fr) auto;
      }
      .tiers-list {
        overflow-x: auto;
      }
      .tiers-list__head,
      .tiers-list__row {
        min-width: 30rem;
      }
    }

    .admin-events-cards {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(100%, 20rem), 1fr));
      gap: 1.1rem;
    }

    .admin-event-card {
      display: flex;
      flex-direction: column;
      justify-content: space-between;
      gap: 0.9rem;
      padding: 1.2rem;
      background: #ffffff;
      border: 1px solid var(--border-color, #e1dfe8);
      border-top: 4px solid var(--brand-primary, #6034dc);
      border-radius: 1.15rem;
      box-shadow: var(--shadow-soft, 0 8px 24px rgba(32, 22, 60, 0.06));
      transition: transform 0.18s ease, box-shadow 0.18s ease;
    }

    .admin-event-card:hover {
      transform: translateY(-2px);
      box-shadow: 0 14px 32px rgba(32, 22, 60, 0.11);
    }

    .admin-event-card__head {
      display: flex;
      align-items: flex-start;
      justify-content: space-between;
      gap: 0.65rem;
    }

    .admin-event-card__date {
      display: block;
      font-size: 0.72rem;
      font-weight: 800;
      letter-spacing: 0.07em;
      text-transform: uppercase;
      color: var(--brand-primary, #6034dc);
    }

    .admin-event-card__title {
      margin: 0.2rem 0 0;
      font-size: 1.1rem;
      color: var(--text-primary, #191625);
    }

    .admin-event-card__facts {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: 0.55rem;
    }

    .admin-event-card__fact {
      padding: 0.55rem 0.7rem;
      border-radius: 0.75rem;
      background: #f6f4fb;
      border: 1px solid #eae5f5;
    }

    .admin-event-card__fact span {
      display: block;
      font-size: 0.68rem;
      font-weight: 700;
      text-transform: uppercase;
      color: #6b6380;
    }

    .admin-event-card__fact strong {
      display: block;
      margin-top: 0.15rem;
      font-size: 0.88rem;
    }

    .admin-event-card__issues {
      margin: 0;
      padding: 0.6rem 0.8rem 0.6rem 1.7rem;
      border-radius: 0.75rem;
      background: #fef3c7;
      color: #92400e;
      font-size: 0.8rem;
    }

    .admin-event-card__actions {
      display: flex;
      flex-wrap: wrap;
      gap: 0.5rem;
      padding-top: 0.65rem;
      border-top: 1px dashed #e5e0f0;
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

  readonly featuredEvent = computed(() => this.events()[0] ?? null);
  readonly publishedCount = computed(
    () => this.events().filter((event) => event.status === 'PUBLISHED').length,
  );
  readonly totalCapacity = computed(() =>
    this.events().reduce((total, event) => total + (event.capacity || 0), 0),
  );
  readonly averagePrice = computed(() => {
    const list = this.events();
    return list.length === 0
      ? 0
      : list.reduce((total, event) => total + (event.price || 0), 0) / list.length;
  });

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

  readonly publicationIssues = publicationIssues;
  onPublish(event: AdminEventResponse): void {
    if (this.pendingEventId()) return;
    const issues = publicationIssues(event);
    if (issues.length) {
      this.actionError.set({
        kind: 'BAD_REQUEST',
        status: 400,
        title: 'Publication à compléter',
        detail: issues.join(' '),
      });
      return;
    }
    this.runEventAction(
      event.id,
      this.adminApi.publishEvent(event.id),
      uiMessage(UI_MESSAGES.organizerErrorPublish),
    );
  }

  onClose(event: AdminEventResponse): void {
    if (this.pendingEventId() || event.status !== 'PUBLISHED') return;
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
