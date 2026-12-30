import { Component, computed, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { finalize } from 'rxjs';

import {
  type AdminAccount,
  AdminAccountApiService,
  type TicketFlowRole,
} from '../../core/api/admin-account-api.service';
import { type ApiError, isApiError } from '../../core/api/event-api.service';
import { LoadingStateComponent } from '../../shared/loading-state/loading-state.component';
import { ModalDialogComponent } from '../../shared/modal-dialog/modal-dialog.component';
import { StatusMessageComponent } from '../../shared/status-message/status-message.component';

interface RoleOption {
  readonly role: TicketFlowRole;
  readonly label: string;
  readonly description: string;
  readonly badgeClass: string;
}

const ROLE_OPTIONS: readonly RoleOption[] = [
  {
    role: 'CLIENT',
    label: 'Client',
    description: 'Réserve, paie et reçoit ses billets PDF par e-mail (profil client lié automatiquement).',
    badgeClass: 'role-pill role-pill--client',
  },
  {
    role: 'ORGANISATEUR',
    label: 'Organisateur',
    description: 'Crée, édite, publie ses événements et consulte ses rapports de ventes.',
    badgeClass: 'role-pill role-pill--organizer',
  },
  {
    role: 'STAFF',
    label: 'Contrôleur (Staff)',
    description: 'Vérifie et scanne les billets QR à l’entrée des événements attribués.',
    badgeClass: 'role-pill role-pill--staff',
  },
  {
    role: 'SUPPORT',
    label: 'Support',
    description: 'Compte d’assistance client et suivi opérationnel.',
    badgeClass: 'role-pill role-pill--support',
  },
  {
    role: 'ADMIN',
    label: 'Administrateur',
    description: 'Accès complet : gestion des comptes, rôles, tous les événements, rapports et audit.',
    badgeClass: 'role-pill role-pill--admin',
  },
];

@Component({
  selector: 'app-admin-users-page',
  standalone: true,
  imports: [ReactiveFormsModule, LoadingStateComponent, ModalDialogComponent, StatusMessageComponent],
  template: `
    <div class="users-page">
      <header class="users-hero">
        <div>
          <span class="users-kicker">TICKETFLOW · ADMINISTRATION IAM</span>
          <h1>Comptes & Rôles</h1>
          <p>Créez des comptes utilisateurs avec un rôle spécifique et pilotez les habilitations Keycloak.</p>
        </div>
        <div class="users-hero__actions">
          <button type="button" class="btn btn--secondary" [disabled]="loading()" (click)="reload()">
            Actualiser
          </button>
          <button
            type="button"
            class="btn hero-create-btn"
            data-testid="open-create-account-modal"
            (click)="openCreateModal()"
          >
            + Créer un compte
          </button>
        </div>
      </header>

      @if (bannerSuccess()) {
        <app-status-message mode="success" title="Opération effectuée" [message]="bannerSuccess()" />
      }

      <div class="filter-pills" role="toolbar" aria-label="Filtrer par rôle">
        <button
          type="button"
          class="filter-pill"
          [class.is-active]="roleFilter() === 'ALL'"
          (click)="roleFilter.set('ALL')"
        >
          Tous ({{ accounts().length }})
        </button>
        @for (opt of roleOptions; track opt.role) {
          <button
            type="button"
            class="filter-pill"
            [class.is-active]="roleFilter() === opt.role"
            (click)="roleFilter.set(opt.role)"
          >
            {{ opt.label }} ({{ countByRole(opt.role) }})
          </button>
        }
      </div>

      @if (loading()) {
        <app-loading-state
          mode="loading"
          title="Chargement des comptes"
          message="Récupération des utilisateurs et rôles depuis Keycloak..."
        />
      } @else if (loadError(); as err) {
        <app-loading-state
          mode="error"
          [title]="err.title"
          [message]="err.detail"
          [showRetry]="true"
          (retry)="reload()"
        />
      } @else if (filteredAccounts().length === 0) {
        <app-loading-state
          mode="empty"
          title="Aucun compte pour ce filtre"
          message="Créez un nouveau compte ou changez le filtre de rôle."
        />
      } @else {
        <div class="accounts-grid">
          @for (acc of filteredAccounts(); track acc.id) {
            <article class="account-card">
              <div class="account-card__top">
                <div class="account-card__identity">
                  <span class="account-avatar" aria-hidden="true">{{ initials(acc) }}</span>
                  <div>
                    <h3>{{ fullName(acc) }}</h3>
                    <span class="account-username">@{{ acc.username }}</span>
                  </div>
                </div>
                <span [class]="acc.enabled ? 'status-dot status-dot--on' : 'status-dot status-dot--off'">
                  {{ acc.enabled ? 'Actif' : 'Désactivé' }}
                </span>
              </div>

              <div class="account-card__roles">
                @for (role of acc.roles; track role) {
                  <span [class]="roleBadge(role)">{{ roleLabel(role) }}</span>
                } @empty {
                  <span class="role-pill">Sans rôle</span>
                }
              </div>

              <div class="account-card__facts">
                <div class="fact-box">
                  <span>E-mail</span>
                  <strong>{{ acc.email || '—' }}</strong>
                </div>
                <div class="fact-box">
                  <span>Profil Client</span>
                  <strong>{{ acc.customerId ? '#' + acc.customerId + ' · ' + acc.customerStatus : 'Non rattaché' }}</strong>
                </div>
              </div>

              <div class="account-card__footer">
                <button
                  type="button"
                  class="btn btn--secondary btn--sm"
                  (click)="openRoleModal(acc)"
                >
                  Changer le rôle
                </button>
              </div>
            </article>
          }
        </div>
      }

      @if (createModalOpen()) {
        <app-modal-dialog
          kicker="NOUVEAU COMPTE KEYCLOAK"
          title="Créer un compte avec un rôle spécifique"
          [wide]="true"
          (closed)="closeCreateModal()"
        >
          <form [formGroup]="createForm" (ngSubmit)="submitCreate()" class="modal-form">
            <div>
              <span class="field-kicker">1. CHOISIR LE RÔLE SPÉCIFIQUE</span>
              <div class="role-cards">
                @for (opt of roleOptions; track opt.role) {
                  <button
                    type="button"
                    class="role-pick"
                    [class.is-selected]="createForm.controls.role.value === opt.role"
                    (click)="selectRole(opt.role)"
                  >
                    <div class="role-pick__head">
                      <strong>{{ opt.label }}</strong>
                      <span [class]="opt.badgeClass">{{ opt.role }}</span>
                    </div>
                    <small>{{ opt.description }}</small>
                  </button>
                }
              </div>
            </div>

            <div>
              <span class="field-kicker">2. IDENTIFIANTS & COORDONNÉES</span>
              <div class="form-grid-2">
                <label>Identifiant (username) *
                  <input
                    formControlName="username"
                    placeholder="ex. org_mawazine"
                    autocomplete="off"
                    required
                  />
                </label>
                <label>Mot de passe initial (min. 6 caractères) *
                  <input
                    type="password"
                    formControlName="password"
                    placeholder="••••••••"
                    autocomplete="new-password"
                    required
                  />
                </label>
                <label>Prénom *
                  <input formControlName="firstName" placeholder="Sami" required />
                </label>
                <label>Nom *
                  <input formControlName="lastName" placeholder="Bennani" required />
                </label>
                <label>Adresse e-mail *
                  <input
                    type="email"
                    formControlName="email"
                    placeholder="utilisateur@exemple.com"
                    required
                  />
                </label>
                @if (createForm.controls.role.value === 'CLIENT') {
                  <label>Téléphone (optionnel)
                    <input type="tel" formControlName="phone" placeholder="+212 6..." />
                  </label>
                }
                @if (createForm.controls.role.value === 'STAFF') {
                  <label>Événements autorisés au scan (UUID séparés par virgule)
                    <input
                      formControlName="ticketEventsRaw"
                      placeholder="8f6062ac-51f8-4073-9118-21787040cf5b"
                    />
                  </label>
                }
              </div>
            </div>

            @if (modalError()) {
              <app-status-message mode="error" title="Création impossible" [message]="modalError()" />
            }

            <div class="modal-actions">
              <button type="button" class="btn btn--secondary" (click)="closeCreateModal()">
                Annuler
              </button>
              <button
                type="submit"
                class="btn btn--primary"
                data-testid="submit-create-account"
                [disabled]="createForm.invalid || saving()"
              >
                {{ saving() ? 'Création en cours…' : 'Créer le compte (' + createForm.controls.role.value + ')' }}
              </button>
            </div>
          </form>
        </app-modal-dialog>
      }

      @if (editingAccount(); as target) {
        <app-modal-dialog
          kicker="HABILITATION"
          [title]="'Changer le rôle de @' + target.username"
          (closed)="closeRoleModal()"
        >
          <div class="modal-form">
            <div class="role-cards">
              @for (opt of roleOptions; track opt.role) {
                <button
                  type="button"
                  class="role-pick"
                  [class.is-selected]="selectedEditRole() === opt.role"
                  (click)="selectedEditRole.set(opt.role)"
                >
                  <div class="role-pick__head">
                    <strong>{{ opt.label }}</strong>
                    <span [class]="opt.badgeClass">{{ opt.role }}</span>
                  </div>
                  <small>{{ opt.description }}</small>
                </button>
              }
            </div>

            @if (modalError()) {
              <app-status-message mode="error" title="Mise à jour impossible" [message]="modalError()" />
            }

            <div class="modal-actions">
              <button type="button" class="btn btn--secondary" (click)="closeRoleModal()">
                Annuler
              </button>
              <button
                type="button"
                class="btn btn--primary"
                [disabled]="saving()"
                (click)="submitRoleUpdate()"
              >
                {{ saving() ? 'Enregistrement…' : 'Appliquer le rôle ' + selectedEditRole() }}
              </button>
            </div>
          </div>
        </app-modal-dialog>
      }
    </div>
  `,
  styles: `
    .users-page {
      display: grid;
      gap: 1.35rem;
    }

    .users-hero {
      display: flex;
      align-items: center;
      justify-content: space-between;
      flex-wrap: wrap;
      gap: 1.25rem;
      padding: 1.5rem clamp(1.3rem, 3vw, 2.4rem);
      border-radius: 1.35rem;
      color: #ffffff;
      background: linear-gradient(105deg, rgba(20, 17, 29, 0.96) 0%, rgba(49, 29, 95, 0.88) 60%, rgba(24, 16, 44, 0.78) 100%),
        url('/live-cover.png') center / cover;
      box-shadow: 0 14px 34px rgba(20, 17, 29, 0.14);
    }

    .users-kicker {
      display: block;
      font-size: 0.72rem;
      font-weight: 800;
      letter-spacing: 0.13em;
      color: #c6f46c;
    }

    .users-hero h1 {
      margin: 0.25rem 0;
      font-size: clamp(1.75rem, 3vw, 2.6rem);
      color: #ffffff;
    }

    .users-hero p {
      margin: 0;
      color: #e3ddf2;
      max-width: 42rem;
    }

    .users-hero__actions {
      display: flex;
      flex-wrap: wrap;
      gap: 0.65rem;
    }

    .hero-create-btn {
      background: #c6f46c;
      color: #14111d;
      border-color: #c6f46c;
    }

    .hero-create-btn:hover {
      background: #d8fb92;
    }

    .filter-pills {
      display: flex;
      flex-wrap: wrap;
      gap: 0.5rem;
    }

    .filter-pill {
      min-height: 2.3rem;
      padding: 0.4rem 0.9rem;
      border-radius: 999px;
      border: 1px solid #dbd4ec;
      background: #ffffff;
      color: #3a3252;
      font: inherit;
      font-size: 0.82rem;
      font-weight: 750;
      cursor: pointer;
    }

    .filter-pill.is-active {
      background: #14111d;
      border-color: #14111d;
      color: #c6f46c;
    }

    .accounts-grid {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(100%, 19.5rem), 1fr));
      gap: 1.15rem;
    }

    .account-card {
      display: flex;
      flex-direction: column;
      justify-content: space-between;
      gap: 0.9rem;
      padding: 1.2rem;
      background: #ffffff;
      border: 1px solid #e1dcef;
      border-top: 4px solid #6034dc;
      border-radius: 1.15rem;
      box-shadow: 0 10px 26px rgba(24, 17, 43, 0.05);
    }

    .account-card__top {
      display: flex;
      align-items: flex-start;
      justify-content: space-between;
      gap: 0.65rem;
    }

    .account-card__identity {
      display: flex;
      align-items: center;
      gap: 0.75rem;
    }

    .account-avatar {
      width: 2.75rem;
      height: 2.75rem;
      border-radius: 0.85rem;
      background: #14111d;
      color: #c6f46c;
      display: inline-grid;
      place-items: center;
      font-weight: 850;
      font-size: 0.95rem;
      flex: none;
    }

    .account-card h3 {
      margin: 0;
      font-size: 1.03rem;
      color: #191625;
    }

    .account-username {
      font-size: 0.8rem;
      color: #675f7b;
      font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
    }

    .status-dot {
      padding: 0.2rem 0.55rem;
      border-radius: 999px;
      font-size: 0.72rem;
      font-weight: 800;
    }

    .status-dot--on { background: #dcfce7; color: #166534; }
    .status-dot--off { background: #fee2e2; color: #991b1b; }

    .account-card__roles {
      display: flex;
      flex-wrap: wrap;
      gap: 0.4rem;
    }

    .role-pill {
      padding: 0.22rem 0.62rem;
      border-radius: 999px;
      font-size: 0.72rem;
      font-weight: 800;
      letter-spacing: 0.03em;
      background: #edeaf5;
      color: #463e5c;
    }

    .role-pill--admin { background: #14111d; color: #c6f46c; }
    .role-pill--organizer { background: #ede5ff; color: #4821bb; }
    .role-pill--client { background: #dcfce7; color: #166534; }
    .role-pill--staff { background: #fef3c7; color: #92400e; }
    .role-pill--support { background: #e0f2fe; color: #075985; }

    .account-card__facts {
      display: grid;
      gap: 0.5rem;
    }

    .fact-box {
      padding: 0.55rem 0.7rem;
      border-radius: 0.75rem;
      background: #f6f4fb;
      border: 1px solid #eae5f5;
    }

    .fact-box span {
      display: block;
      font-size: 0.67rem;
      font-weight: 700;
      text-transform: uppercase;
      color: #6b6380;
    }

    .fact-box strong {
      display: block;
      margin-top: 0.1rem;
      font-size: 0.84rem;
      color: #191625;
      overflow-wrap: anywhere;
    }

    .account-card__footer {
      padding-top: 0.65rem;
      border-top: 1px dashed #e5e0f0;
      display: flex;
      justify-content: flex-end;
    }

    .modal-form {
      display: grid;
      gap: 1.15rem;
    }

    .field-kicker {
      display: block;
      font-size: 0.7rem;
      font-weight: 800;
      letter-spacing: 0.11em;
      color: #6034dc;
      margin-bottom: 0.55rem;
    }

    .role-cards {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(min(100%, 13rem), 1fr));
      gap: 0.6rem;
    }

    .role-pick {
      text-align: left;
      padding: 0.75rem 0.85rem;
      border-radius: 0.9rem;
      border: 1px solid #e0daee;
      background: #faf9fd;
      font: inherit;
      cursor: pointer;
      display: grid;
      gap: 0.35rem;
      transition: border-color 0.15s ease, background 0.15s ease;
    }

    .role-pick:hover {
      border-color: #8756f5;
      background: #f3efff;
    }

    .role-pick.is-selected {
      border: 2px solid #6034dc;
      background: #f1ecff;
    }

    .role-pick__head {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 0.4rem;
    }

    .role-pick small {
      color: #625b76;
      font-size: 0.76rem;
      line-height: 1.35;
    }

    .form-grid-2 {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: 0.8rem;
    }

    .form-grid-2 label {
      display: grid;
      gap: 0.3rem;
      font-size: 0.84rem;
      font-weight: 650;
      color: #191625;
    }

    .form-grid-2 input {
      width: 100%;
      padding: 0.6rem 0.75rem;
      border-radius: 0.65rem;
      border: 1px solid #cfc9de;
      background: #fcfbfe;
    }

    .modal-actions {
      display: flex;
      justify-content: flex-end;
      flex-wrap: wrap;
      gap: 0.65rem;
      padding-top: 0.75rem;
      border-top: 1px solid #ebe6f5;
    }

    @media (max-width: 640px) {
      .form-grid-2 {
        grid-template-columns: minmax(0, 1fr);
      }
    }
  `,
})
export class AdminUsersPageComponent {
  private readonly api = inject(AdminAccountApiService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly fb = inject(FormBuilder).nonNullable;

  readonly roleOptions = ROLE_OPTIONS;
  readonly loading = signal(true);
  readonly saving = signal(false);
  readonly loadError = signal<ApiError | null>(null);
  readonly modalError = signal('');
  readonly bannerSuccess = signal('');
  readonly accounts = signal<readonly AdminAccount[]>([]);
  readonly roleFilter = signal<'ALL' | TicketFlowRole>('ALL');

  readonly createModalOpen = signal(false);
  readonly editingAccount = signal<AdminAccount | null>(null);
  readonly selectedEditRole = signal<TicketFlowRole>('CLIENT');

  readonly filteredAccounts = computed(() => {
    const filter = this.roleFilter();
    const list = this.accounts();
    return filter === 'ALL' ? list : list.filter((a) => a.roles.includes(filter));
  });

  readonly createForm = this.fb.group({
    role: this.fb.control<TicketFlowRole>('ORGANISATEUR'),
    username: ['', [Validators.required, Validators.minLength(3), Validators.pattern(/^[a-zA-Z0-9._-]+$/)]],
    password: ['', [Validators.required, Validators.minLength(6)]],
    firstName: ['', [Validators.required, Validators.pattern(/\S/)]],
    lastName: ['', [Validators.required, Validators.pattern(/\S/)]],
    email: ['', [Validators.required, Validators.email]],
    phone: [''],
    ticketEventsRaw: [''],
  });

  constructor() {
    this.reload();
  }

  reload(): void {
    this.loading.set(true);
    this.loadError.set(null);
    this.api
      .listAccounts()
      .pipe(
        finalize(() => this.loading.set(false)),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe({
        next: (list) => this.accounts.set(list),
        error: (err: unknown) =>
          this.loadError.set(
            isApiError(err)
              ? err
              : {
                  kind: 'HTTP_ERROR',
                  status: null,
                  title: 'Chargement impossible',
                  detail: 'Impossible de récupérer les comptes Keycloak.',
                },
          ),
      });
  }

  countByRole(role: TicketFlowRole): number {
    return this.accounts().filter((a) => a.roles.includes(role)).length;
  }

  roleLabel(role: string): string {
    return ROLE_OPTIONS.find((r) => r.role === role)?.label ?? role;
  }

  roleBadge(role: string): string {
    return ROLE_OPTIONS.find((r) => r.role === role)?.badgeClass ?? 'role-pill';
  }

  fullName(acc: AdminAccount): string {
    const full = `${acc.firstName ?? ''} ${acc.lastName ?? ''}`.trim();
    return full || acc.username;
  }

  initials(acc: AdminAccount): string {
    const a = (acc.firstName || acc.username || 'T')[0] ?? 'T';
    const b = (acc.lastName || acc.username[1] || 'F')[0] ?? 'F';
    return `${a}${b}`.toUpperCase();
  }

  selectRole(role: TicketFlowRole): void {
    this.createForm.controls.role.setValue(role);
  }

  openCreateModal(): void {
    this.modalError.set('');
    this.bannerSuccess.set('');
    this.createForm.reset({
      role: 'ORGANISATEUR',
      username: '',
      password: '',
      firstName: '',
      lastName: '',
      email: '',
      phone: '',
      ticketEventsRaw: '',
    });
    this.createModalOpen.set(true);
  }

  closeCreateModal(): void {
    if (!this.saving()) {
      this.createModalOpen.set(false);
    }
  }

  submitCreate(): void {
    if (this.createForm.invalid || this.saving()) return;
    const raw = this.createForm.getRawValue();
    const ticketEvents = raw.ticketEventsRaw
      .split(',')
      .map((s) => s.trim())
      .filter((s) => s.length > 0);

    this.saving.set(true);
    this.modalError.set('');
    this.api
      .createAccount({
        username: raw.username.trim(),
        firstName: raw.firstName.trim(),
        lastName: raw.lastName.trim(),
        email: raw.email.trim(),
        password: raw.password,
        role: raw.role,
        ...(raw.phone.trim() ? { phone: raw.phone.trim() } : {}),
        ...(ticketEvents.length > 0 ? { ticketEvents } : {}),
      })
      .pipe(
        finalize(() => this.saving.set(false)),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe({
        next: (created) => {
          this.accounts.update((curr) => [created, ...curr.filter((item) => item.id !== created.id)]);
          this.createModalOpen.set(false);
          this.bannerSuccess.set(
            `Compte @${created.username} créé avec le rôle ${created.roles.join(', ')}.`,
          );
        },
        error: (err: unknown) => {
          this.modalError.set(
            isApiError(err) && err.detail ? err.detail : 'Impossible de créer le compte.',
          );
        },
      });
  }

  openRoleModal(acc: AdminAccount): void {
    this.modalError.set('');
    this.bannerSuccess.set('');
    const current = (acc.roles.find((r) => ROLE_OPTIONS.some((o) => o.role === r)) as TicketFlowRole | undefined) ?? 'CLIENT';
    this.selectedEditRole.set(current);
    this.editingAccount.set(acc);
  }

  closeRoleModal(): void {
    if (!this.saving()) {
      this.editingAccount.set(null);
    }
  }

  submitRoleUpdate(): void {
    const target = this.editingAccount();
    if (!target || this.saving()) return;
    const role = this.selectedEditRole();
    this.saving.set(true);
    this.modalError.set('');
    this.api
      .updateRole(target.id, role)
      .pipe(
        finalize(() => this.saving.set(false)),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe({
        next: (updated) => {
          this.accounts.update((curr) => curr.map((item) => (item.id === updated.id ? updated : item)));
          this.editingAccount.set(null);
          this.bannerSuccess.set(`Rôle de @${updated.username} mis à jour en ${role}.`);
        },
        error: (err: unknown) => {
          this.modalError.set(
            isApiError(err) && err.detail ? err.detail : 'Impossible de modifier le rôle.',
          );
        },
      });
  }
}
