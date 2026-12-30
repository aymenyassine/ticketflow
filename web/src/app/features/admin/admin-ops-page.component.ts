import { Component, computed, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { finalize, forkJoin } from 'rxjs';

import {
  AdminOpsApiService,
  type AuditEntryView,
  type HealthDashboardResponse,
} from '../../core/api/admin-ops-api.service';
import { type CustomerResponse } from '../../core/api/customer-api.service';
import { type ApiError, isApiError } from '../../core/api/event-api.service';
import { formatEventDate } from '../../shared/availability';
import { LoadingStateComponent } from '../../shared/loading-state/loading-state.component';
import { ModalDialogComponent } from '../../shared/modal-dialog/modal-dialog.component';
import { StatusMessageComponent } from '../../shared/status-message/status-message.component';

type OpsTab = 'HEALTH' | 'AUDIT' | 'CUSTOMERS';

function toSafeError(err: unknown, fallback: string): ApiError {
  return isApiError(err)
    ? err
    : { kind: 'HTTP_ERROR', status: null, title: 'Erreur inattendue', detail: fallback };
}

@Component({
  selector: 'app-admin-ops-page',
  standalone: true,
  imports: [ReactiveFormsModule, LoadingStateComponent, ModalDialogComponent, StatusMessageComponent],
  template: `
    <div class="ops-page">
      <header class="ops-hero">
        <div>
          <span class="ops-kicker">TICKETFLOW · SUPERVISION & GOUVERNANCE</span>
          <h1>Santé, Audit & Clients</h1>
          <p>Supervisez la passerelle, consultez le journal d’audit et administrez le référentiel clients.</p>
        </div>
        <div class="ops-hero__actions">
          <button type="button" class="btn btn--secondary" [disabled]="loading()" (click)="reload()">
            Actualiser
          </button>
          @if (activeTab() === 'CUSTOMERS') {
            <button
              type="button"
              class="btn hero-action-btn"
              data-testid="open-create-customer-modal"
              (click)="openCreateCustomerModal()"
            >
              + Nouveau profil client
            </button>
          }
        </div>
      </header>

      @if (bannerMessage()) {
        <app-status-message mode="success" title="Opération confirmée" [message]="bannerMessage()" />
      }
      @if (actionError(); as err) {
        <app-status-message mode="error" [title]="err.title" [message]="err.detail" />
      }

      <div class="tab-pills" role="tablist" aria-label="Sections de supervision">
        <button
          type="button"
          role="tab"
          class="tab-pill"
          [class.is-active]="activeTab() === 'HEALTH'"
          (click)="activeTab.set('HEALTH')"
        >
          Santé & Métriques
        </button>
        <button
          type="button"
          role="tab"
          class="tab-pill"
          [class.is-active]="activeTab() === 'AUDIT'"
          (click)="activeTab.set('AUDIT')"
        >
          Journal d’audit ({{ auditEntries().length }})
        </button>
        <button
          type="button"
          role="tab"
          class="tab-pill"
          [class.is-active]="activeTab() === 'CUSTOMERS'"
          (click)="activeTab.set('CUSTOMERS')"
        >
          Référentiel Clients ({{ customers().length }})
        </button>
      </div>

      @if (loading()) {
        <app-loading-state
          mode="loading"
          title="Chargement de la supervision"
          message="Interrogation de la Gateway, du journal d’audit et du service client…"
        />
      } @else if (loadError(); as err) {
        <app-loading-state
          mode="error"
          [title]="err.title"
          [message]="err.detail"
          [showRetry]="true"
          (retry)="reload()"
        />
      } @else if (activeTab() === 'HEALTH') {
        @if (health(); as h) {
          <div class="health-summary-grid">
            <article class="ops-card">
              <span class="card-kicker">ÉTAT GATEWAY</span>
              <div class="status-big">
                <span [class]="h.gatewayStatus === 'UP' ? 'dot dot--up' : 'dot dot--down'"></span>
                <strong>{{ h.gatewayStatus }}</strong>
              </div>
              <small>Dernière sonde : {{ formatDate(h.timestamp) }}</small>
            </article>
            <article class="ops-card">
              <span class="card-kicker">SERVICES EUREKA DÉTECTÉS</span>
              <strong class="metric-big">{{ serviceEntries().length }}</strong>
              <small>Microservices enregistrés dans le registre</small>
            </article>
            <article class="ops-card">
              <span class="card-kicker">SONDES TÉLÉMÉTRIE</span>
              <strong class="metric-big">{{ (h.availableTelemetryMetrics ?? []).length }}</strong>
              <small>Métriques Micrometer & Resilience4j actives</small>
            </article>
          </div>

          <section class="section-block">
            <h2>Microservices enregistrés</h2>
            <div class="cards-grid">
              @for (svc of serviceEntries(); track svc.name) {
                <article class="service-card">
                  <div class="service-card__top">
                    <strong>{{ svc.name }}</strong>
                    <span [class]="svc.instances > 0 ? 'pill pill--up' : 'pill pill--down'">
                      {{ svc.instances }} instance{{ svc.instances > 1 ? 's' : '' }}
                    </span>
                  </div>
                  <small>{{ svc.instances > 0 ? 'Routage actif via Gateway' : 'Aucune instance active' }}</small>
                </article>
              } @empty {
                <p class="muted">Aucun service remonté par le client de découverte.</p>
              }
            </div>
          </section>

          @if ((h.availableTelemetryMetrics ?? []).length > 0) {
            <section class="section-block">
              <h2>Métriques de télémétrie exposées</h2>
              <div class="metric-chips">
                @for (metric of h.availableTelemetryMetrics ?? []; track metric) {
                  <code class="metric-chip">{{ metric }}</code>
                }
              </div>
            </section>
          }
        }
      } @else if (activeTab() === 'AUDIT') {
        @if (auditEntries().length === 0) {
          <app-loading-state
            mode="empty"
            title="Aucune entrée d’audit"
            message="Les actions privilégiées apparaîtront ici dès leur exécution."
          />
        } @else {
          <div class="cards-grid">
            @for (entry of auditEntries(); track entry.timestamp + entry.action + $index) {
              <article class="audit-card">
                <div class="audit-card__head">
                  <span class="pill pill--up">{{ entry.outcome }}</span>
                  <small>{{ formatDate(entry.timestamp) }}</small>
                </div>
                <h3>{{ entry.action }}</h3>
                <div class="fact-list">
                  <div><span>Ressource</span><code>{{ entry.resource }}</code></div>
                  <div><span>Acteur</span><code>{{ entry.actor }}</code></div>
                  @if (entry.correlationId) {
                    <div><span>Corrélation</span><code>{{ entry.correlationId }}</code></div>
                  }
                </div>
              </article>
            }
          </div>
        }
      } @else {
        @if (customers().length === 0) {
          <app-loading-state
            mode="empty"
            title="Aucun profil client"
            message="Créez un profil client ou ajoutez un compte CLIENT depuis Comptes & Rôles."
          />
        } @else {
          <div class="cards-grid">
            @for (cust of customers(); track cust.id) {
              <article class="customer-card">
                <div class="customer-card__head">
                  <div>
                    <span class="card-kicker">CLIENT #{{ cust.id }}</span>
                    <h3>{{ cust.firstName }} {{ cust.lastName }}</h3>
                  </div>
                  <span [class]="cust.status === 'ACTIVE' ? 'pill pill--up' : 'pill pill--down'">
                    {{ cust.status }}
                  </span>
                </div>
                <div class="fact-list">
                  <div><span>E-mail</span><strong>{{ cust.email }}</strong></div>
                  <div><span>Téléphone</span><strong>{{ cust.phone || '—' }}</strong></div>
                  <div><span>Créé le</span><strong>{{ formatDate(cust.createdAt) }}</strong></div>
                </div>
                <div class="customer-card__actions">
                  <button type="button" class="btn btn--secondary btn--sm" (click)="openEditCustomerModal(cust)">
                    Modifier
                  </button>
                  <button type="button" class="btn btn--secondary btn--sm" (click)="openLinkModal(cust)">
                    Lier sub JWT
                  </button>
                  @if (cust.status === 'ACTIVE') {
                    <button
                      type="button"
                      class="btn btn--danger btn--sm"
                      [disabled]="submitting()"
                      (click)="deleteCustomer(cust)"
                    >
                      Clôturer / Supprimer
                    </button>
                  }
                </div>
              </article>
            }
          </div>
        }
      }

      @if (customerModalOpen()) {
        <app-modal-dialog
          [kicker]="editingCustomer() ? 'MODIFIER LE PROFIL CLIENT' : 'NOUVEAU PROFIL CLIENT'"
          [title]="editingCustomer() ? 'Client #' + editingCustomer()!.id : 'Créer une fiche client'"
          (closed)="closeCustomerModal()"
        >
          <form [formGroup]="customerForm" (ngSubmit)="submitCustomer()" class="modal-form">
            <div class="form-two">
              <label>Prénom *
                <input formControlName="firstName" required />
              </label>
              <label>Nom *
                <input formControlName="lastName" required />
              </label>
            </div>
            <label>E-mail *
              <input type="email" formControlName="email" required />
            </label>
            <label>Téléphone
              <input type="tel" formControlName="phone" placeholder="+212 6..." />
            </label>
            <div class="modal-actions">
              <button type="button" class="btn btn--secondary" (click)="closeCustomerModal()">Annuler</button>
              <button type="submit" class="btn hero-action-btn" [disabled]="submitting() || customerForm.invalid">
                {{ submitting() ? 'Enregistrement…' : 'Enregistrer' }}
              </button>
            </div>
          </form>
        </app-modal-dialog>
      }

      @if (linkingCustomer(); as target) {
        <app-modal-dialog
          kicker="RATTACHEMENT KEYCLOAK"
          [title]="'Lier une identité JWT au client #' + target.id"
          (closed)="linkingCustomer.set(null)"
        >
          <form [formGroup]="linkForm" (ngSubmit)="submitLink()" class="modal-form">
            <label>Identifiant Subject Keycloak (UUID) *
              <input
                formControlName="subject"
                placeholder="ex. 4b9e6c1a-1234-4abc-9def-0123456789ab"
                required
              />
            </label>
            <div class="modal-actions">
              <button type="button" class="btn btn--secondary" (click)="linkingCustomer.set(null)">Annuler</button>
              <button type="submit" class="btn hero-action-btn" [disabled]="submitting() || linkForm.invalid">
                {{ submitting() ? 'Liaison…' : 'Rattacher l’identité' }}
              </button>
            </div>
          </form>
        </app-modal-dialog>
      }
    </div>
  `,
  styles: `
    .ops-page { display: grid; gap: 1.25rem; color: #f7f4ff; }
    .ops-hero {
      display: flex; align-items: flex-end; justify-content: space-between; gap: 1rem; flex-wrap: wrap;
      padding: 1.5rem 1.7rem; border-radius: 1.3rem;
      background:
        radial-gradient(circle at 88% 18%, rgb(198 244 108 / 0.16), transparent 42%),
        linear-gradient(135deg, #211c32 0%, #171321 100%);
      border: 1px solid rgb(255 255 255 / 0.1);
    }
    .ops-kicker, .card-kicker {
      display: block; font-size: 0.72rem; font-weight: 800; letter-spacing: 0.12em;
      text-transform: uppercase; color: #c6f46c; margin-bottom: 0.28rem;
    }
    .ops-hero h1 { margin: 0; font-size: clamp(1.5rem, 2.5vw, 2rem); }
    .ops-hero p { margin: 0.35rem 0 0; color: #b9b1ce; font-size: 0.92rem; }
    .ops-hero__actions { display: flex; gap: 0.6rem; flex-wrap: wrap; }
    .hero-action-btn {
      background: #c6f46c; color: #151b08; border: none; font-weight: 800;
      padding: 0.62rem 1.1rem; border-radius: 999px; cursor: pointer;
    }
    .tab-pills { display: flex; gap: 0.55rem; flex-wrap: wrap; }
    .tab-pill {
      padding: 0.52rem 1rem; border-radius: 999px; cursor: pointer; font: inherit; font-weight: 700;
      background: rgb(255 255 255 / 0.05); border: 1px solid rgb(255 255 255 / 0.12); color: #d8d1ec;
    }
    .tab-pill.is-active { background: #c6f46c; color: #151b08; border-color: #c6f46c; }
    .health-summary-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(220px, 1fr)); gap: 1rem; }
    .ops-card, .service-card, .audit-card, .customer-card {
      padding: 1.15rem 1.25rem; border-radius: 1.1rem; background: #1d182b;
      border: 1px solid rgb(255 255 255 / 0.1); display: grid; gap: 0.55rem;
    }
    .status-big { display: flex; align-items: center; gap: 0.55rem; font-size: 1.55rem; }
    .metric-big { font-size: 1.7rem; font-weight: 800; color: #c6f46c; }
    .dot { width: 12px; height: 12px; border-radius: 50%; display: inline-block; }
    .dot--up { background: #c6f46c; box-shadow: 0 0 10px #c6f46c; }
    .dot--down { background: #f87171; }
    .section-block { display: grid; gap: 0.8rem; }
    .section-block h2 { margin: 0; font-size: 1.12rem; }
    .cards-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(280px, 1fr)); gap: 0.95rem; }
    .service-card__top, .audit-card__head, .customer-card__head {
      display: flex; align-items: flex-start; justify-content: space-between; gap: 0.5rem;
    }
    .audit-card h3, .customer-card h3 { margin: 0; font-size: 1.05rem; }
    .pill {
      padding: 0.2rem 0.6rem; border-radius: 999px; font-size: 0.72rem; font-weight: 800;
      text-transform: uppercase; letter-spacing: 0.05em;
    }
    .pill--up { background: rgb(198 244 108 / 0.18); color: #c6f46c; }
    .pill--down { background: rgb(248 113 113 / 0.18); color: #fca5a5; }
    .fact-list { display: grid; gap: 0.35rem; font-size: 0.84rem; }
    .fact-list div {
      display: flex; justify-content: space-between; gap: 0.6rem;
      padding: 0.35rem 0.55rem; border-radius: 0.55rem; background: rgb(255 255 255 / 0.04);
    }
    .fact-list span { color: #b9b1ce; }
    .fact-list code { color: #e8e2fa; font-size: 0.78rem; word-break: break-all; }
    .metric-chips { display: flex; flex-wrap: wrap; gap: 0.45rem; }
    .metric-chip {
      padding: 0.3rem 0.6rem; border-radius: 0.55rem; font-size: 0.78rem;
      background: #1d182b; border: 1px solid rgb(255 255 255 / 0.1); color: #dfd9f2;
    }
    .customer-card__actions { display: flex; gap: 0.45rem; flex-wrap: wrap; margin-top: 0.3rem; }
    .btn--danger {
      background: rgb(239 68 68 / 0.18); color: #fca5a5; border: 1px solid rgb(248 113 113 / 0.4);
    }
    .modal-form { display: grid; gap: 0.85rem; }
    .form-two { display: grid; grid-template-columns: 1fr 1fr; gap: 0.75rem; }
    .modal-form label { display: grid; gap: 0.32rem; font-size: 0.84rem; font-weight: 600; color: #dfd9f2; }
    .modal-form input {
      padding: 0.68rem 0.8rem; border-radius: 0.7rem; border: 1px solid rgb(255 255 255 / 0.18);
      background: rgb(255 255 255 / 0.06); color: #fff; font: inherit;
    }
    .modal-actions { display: flex; justify-content: flex-end; gap: 0.6rem; margin-top: 0.4rem; }
    .muted { color: #b9b1ce; }
  `,
})
export class AdminOpsPageComponent {
  private readonly opsApi = inject(AdminOpsApiService);
  private readonly fb = inject(FormBuilder);
  private readonly destroyRef = inject(DestroyRef);

  readonly activeTab = signal<OpsTab>('HEALTH');
  readonly loading = signal(true);
  readonly submitting = signal(false);
  readonly loadError = signal<ApiError | null>(null);
  readonly actionError = signal<ApiError | null>(null);
  readonly bannerMessage = signal('');

  readonly health = signal<HealthDashboardResponse | null>(null);
  readonly auditEntries = signal<readonly AuditEntryView[]>([]);
  readonly customers = signal<readonly CustomerResponse[]>([]);

  readonly customerModalOpen = signal(false);
  readonly editingCustomer = signal<CustomerResponse | null>(null);
  readonly linkingCustomer = signal<CustomerResponse | null>(null);

  readonly serviceEntries = computed(() => {
    const map = this.health()?.registeredServices ?? {};
    return Object.entries(map).map(([name, instances]) => ({ name, instances }));
  });

  readonly customerForm = this.fb.nonNullable.group({
    firstName: ['', [Validators.required]],
    lastName: ['', [Validators.required]],
    email: ['', [Validators.required, Validators.email]],
    phone: [''],
  });

  readonly linkForm = this.fb.nonNullable.group({
    subject: ['', [Validators.required, Validators.minLength(10)]],
  });

  readonly formatDate = formatEventDate;

  constructor() {
    this.reload();
  }

  reload(): void {
    this.loading.set(true);
    this.loadError.set(null);
    forkJoin({
      health: this.opsApi.getHealthDashboard(),
      audit: this.opsApi.getAuditLog(),
      customers: this.opsApi.listCustomers(),
    })
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.loading.set(false)),
      )
      .subscribe({
        next: (data) => {
          this.health.set(data.health);
          this.auditEntries.set(data.audit);
          this.customers.set(data.customers);
        },
        error: (err: unknown) => {
          this.loadError.set(toSafeError(err, 'Impossible de charger les données de supervision.'));
        },
      });
  }

  openCreateCustomerModal(): void {
    this.editingCustomer.set(null);
    this.customerForm.reset({ firstName: '', lastName: '', email: '', phone: '' });
    this.customerModalOpen.set(true);
  }

  openEditCustomerModal(cust: CustomerResponse): void {
    this.editingCustomer.set(cust);
    this.customerForm.reset({
      firstName: cust.firstName,
      lastName: cust.lastName,
      email: cust.email,
      phone: cust.phone ?? '',
    });
    this.customerModalOpen.set(true);
  }

  closeCustomerModal(): void {
    this.customerModalOpen.set(false);
    this.editingCustomer.set(null);
  }

  submitCustomer(): void {
    if (this.customerForm.invalid || this.submitting()) return;
    const raw = this.customerForm.getRawValue();
    const payload = {
      firstName: raw.firstName.trim(),
      lastName: raw.lastName.trim(),
      email: raw.email.trim(),
      ...(raw.phone.trim() ? { phone: raw.phone.trim() } : {}),
    };

    this.submitting.set(true);
    this.actionError.set(null);
    const editing = this.editingCustomer();
    const req$ = editing
      ? this.opsApi.updateCustomer(editing.id, payload)
      : this.opsApi.createCustomer(payload);

    req$
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.submitting.set(false)),
      )
      .subscribe({
        next: () => {
          this.bannerMessage.set(
            editing ? `Profil client #${editing.id} mis à jour.` : 'Nouveau profil client créé.',
          );
          this.closeCustomerModal();
          this.reload();
        },
        error: (err: unknown) =>
          this.actionError.set(toSafeError(err, 'Échec de l’enregistrement du profil client.')),
      });
  }

  openLinkModal(cust: CustomerResponse): void {
    this.linkingCustomer.set(cust);
    this.linkForm.reset({ subject: '' });
  }

  submitLink(): void {
    const target = this.linkingCustomer();
    if (!target || this.linkForm.invalid || this.submitting()) return;
    this.submitting.set(true);
    this.actionError.set(null);
    this.opsApi
      .linkIdentity(target.id, this.linkForm.controls.subject.value)
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.submitting.set(false)),
      )
      .subscribe({
        next: () => {
          this.bannerMessage.set(`Identité Keycloak rattachée au client #${target.id}.`);
          this.linkingCustomer.set(null);
          this.reload();
        },
        error: (err: unknown) =>
          this.actionError.set(toSafeError(err, 'Impossible de rattacher ce subject JWT.')),
      });
  }

  deleteCustomer(cust: CustomerResponse): void {
    if (this.submitting()) return;
    this.submitting.set(true);
    this.actionError.set(null);
    this.opsApi
      .deleteCustomer(cust.id)
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.submitting.set(false)),
      )
      .subscribe({
        next: () => {
          this.bannerMessage.set(`Profil client #${cust.id} clôturé.`);
          this.reload();
        },
        error: (err: unknown) =>
          this.actionError.set(toSafeError(err, 'Impossible de supprimer ce client (obligations actives ?).')),
      });
  }
}
