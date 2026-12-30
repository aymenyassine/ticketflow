import { Component, computed, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import {
  FormArray,
  FormBuilder,
  type FormControl,
  type FormGroup,
  ReactiveFormsModule,
  Validators,
} from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { catchError, forkJoin, finalize, of, switchMap, tap } from 'rxjs';

import {
  type AdminEventResponse,
  type CategoryView,
  type CreateEventRequest,
  EventAdminApiService,
  type EventTierRequest,
  type UpdateEventRequest,
  type VenueView,
} from '../../core/api/event-admin-api.service';
import { type ApiError, isApiError } from '../../core/api/event-api.service';
import { LoadingStateComponent } from '../../shared/loading-state/loading-state.component';
import { FormErrorComponent } from '../../shared/form-error/form-error.component';
import { ModalDialogComponent } from '../../shared/modal-dialog/modal-dialog.component';
import { StatusMessageComponent } from '../../shared/status-message/status-message.component';
import { UI_MESSAGES, uiMessage } from '../../shared/i18n/messages';

interface TierFormControls {
  readonly name: FormControl<string>;
  readonly price: FormControl<number>;
  readonly capacity: FormControl<number>;
  readonly maxPerOrder: FormControl<number>;
  readonly salesStart: FormControl<string>;
  readonly salesEnd: FormControl<string>;
}

type TierFormGroup = FormGroup<TierFormControls>;
type MainValidatedField = 'title' | 'description' | 'capacity' | 'price' | 'startsAt';
type TierValidatedField = keyof TierFormControls;

const MAIN_FIELD_ERROR_KEYS: Record<MainValidatedField, string> = {
  title: UI_MESSAGES.editorErrorTitleInline,
  description: UI_MESSAGES.editorErrorDescriptionInline,
  capacity: UI_MESSAGES.editorErrorCapacityMin,
  price: UI_MESSAGES.editorErrorPriceMin,
  startsAt: UI_MESSAGES.editorErrorStartsAtRequired,
};

const TIER_FIELD_ERROR_KEYS: Record<TierValidatedField, string> = {
  name: UI_MESSAGES.editorErrorTierNameRequired,
  price: UI_MESSAGES.editorErrorTierPriceMin,
  capacity: UI_MESSAGES.editorErrorTierCapacityMin,
  maxPerOrder: UI_MESSAGES.editorErrorTierMaxPerOrderMin,
  salesStart: UI_MESSAGES.editorErrorTierSalesStartRequired,
  salesEnd: UI_MESSAGES.editorErrorTierSalesEndRequired,
};

function toDateTimeLocalValue(isoString: string | null): string {
  if (!isoString) {
    return '';
  }
  const timestamp = Date.parse(isoString);
  if (Number.isNaN(timestamp)) {
    return '';
  }
  const date = new Date(timestamp);
  const pad = (value: number): string => String(value).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

function toIsoInstantString(rawValue: string): string {
  const trimmed = rawValue.trim();
  const parsed = Date.parse(trimmed);
  return Number.isNaN(parsed) ? trimmed : new Date(parsed).toISOString();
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
  selector: 'app-event-editor',
  standalone: true,
  imports: [
    ReactiveFormsModule,
    RouterLink,
    LoadingStateComponent,
    FormErrorComponent,
    ModalDialogComponent,
    StatusMessageComponent,
  ],
  template: `
    <div class="editor-page">
      <nav [attr.aria-label]="uiMessage(messages.eventDetailBreadcrumbAria)">
        <a routerLink="/admin/events" class="back-link">{{
          uiMessage(messages.editorBackToOrganizer)
        }}</a>
      </nav>

      <header class="editor-header">
        <h1 class="editor-title">
          {{
            readOnly()
              ? 'Consulter l’événement'
              : isEditMode()
                ? uiMessage(messages.editorTitleEdit)
                : uiMessage(messages.editorTitleCreate)
          }}
        </h1>
        @if (isEditMode()) {
          <span class="version-pill"
            >Version optimiste : v{{ eventForm.controls.version.value }}</span
          >
        }
      </header>

      @if (loading()) {
        <app-loading-state
          mode="loading"
          [title]="uiMessage(messages.editorLoadingTitle)"
          [message]="uiMessage(messages.editorLoadingMessage)"
        />
      } @else if (loadError(); as fatalError) {
        <app-loading-state mode="error" [title]="fatalError.title" [message]="fatalError.detail" />
      } @else {
        @if (submitError(); as formError) {
          <app-status-message mode="error" [title]="formError.title" [message]="formError.detail" />
        }

        @if (validationMessage(); as clientError) {
          <app-status-message
            mode="error"
            [title]="uiMessage(messages.editorValidationTitle)"
            [message]="clientError"
          />
        }

        @if (readOnly()) {
          <p role="status">
            Cet événement est publié ou clôturé. Ses informations sont en lecture seule.
          </p>
        }
        @if (capacityWarning() && !readOnly()) {
          <p role="alert">
            Les capacités enregistrées des tarifs ne sont pas disponibles. Renseignez explicitement
            la capacité de chaque tarif avant d’enregistrer.
          </p>
        }
        @if (referenceError()) {
          <p role="alert">
            Impossible de charger les lieux ou catégories. Rechargez la page pour réessayer.
          </p>
        }
        <form [formGroup]="eventForm" (ngSubmit)="onSubmit()" class="editor-form" novalidate>
          <section class="form-section">
            <h2 class="section-title">{{ uiMessage(messages.editorSectionGeneral) }}</h2>

            <div class="form-grid">
              <div class="field field--wide">
                <label for="event-title">{{ uiMessage(messages.editorFieldTitle) }}</label>
                <input
                  id="event-title"
                  type="text"
                  formControlName="title"
                  maxlength="255"
                  required
                  [attr.aria-invalid]="isInvalid('title')"
                  aria-describedby="event-title-error"
                />
                <app-form-error [id]="'event-title-error'" [message]="fieldError('title')" />
              </div>

              <div class="field field--wide">
                <label for="event-description">{{
                  uiMessage(messages.editorFieldDescription)
                }}</label>
                <textarea
                  id="event-description"
                  formControlName="description"
                  rows="4"
                  maxlength="2000"
                  required
                  [attr.aria-invalid]="isInvalid('description')"
                  aria-describedby="event-description-error"
                ></textarea>
                <app-form-error
                  [id]="'event-description-error'"
                  [message]="fieldError('description')"
                />
              </div>

              <div class="field">
                <div class="field__label-row">
                  <label for="event-venue-id">{{ uiMessage(messages.editorFieldVenueId) }}</label>
                  @if (!readOnly()) {
                    <button
                      type="button"
                      class="quick-create-link"
                      data-testid="open-create-venue-modal"
                      (click)="openVenueModal()"
                    >
                      + Nouveau lieu
                    </button>
                  }
                </div>
                <select id="event-venue-id" formControlName="venueId">
                  <option value="">— Saisie manuelle ci-contre —</option>
                  @for (venue of venues(); track venue.id) {
                    <option [value]="venue.id">{{ venue.name }} ({{ venue.city }})</option>
                  }
                </select>
              </div>

              <div class="field">
                <label for="event-venue">{{ uiMessage(messages.editorFieldVenue) }}</label>
                <input
                  id="event-venue"
                  type="text"
                  formControlName="venue"
                  maxlength="255"
                  placeholder="ex. Zénith de Paris"
                />
              </div>

              <div class="field">
                <div class="field__label-row">
                  <label for="event-category-id">{{
                    uiMessage(messages.editorFieldCategoryId)
                  }}</label>
                  @if (!readOnly()) {
                    <button
                      type="button"
                      class="quick-create-link"
                      data-testid="open-create-category-modal"
                      (click)="openCategoryModal()"
                    >
                      + Nouvelle catégorie
                    </button>
                  }
                </div>
                <select id="event-category-id" formControlName="categoryId">
                  <option value="">— Sans catégorie —</option>
                  @for (category of categories(); track category.id) {
                    <option [value]="category.id">{{ category.name }}</option>
                  }
                </select>
              </div>

              <div class="field">
                <label for="event-capacity">{{ uiMessage(messages.editorFieldCapacity) }}</label>
                <input
                  id="event-capacity"
                  type="number"
                  min="1"
                  step="1"
                  formControlName="capacity"
                  required
                  [attr.aria-invalid]="isInvalid('capacity')"
                  aria-describedby="event-capacity-error"
                />
                <app-form-error [id]="'event-capacity-error'" [message]="fieldError('capacity')" />
              </div>

              <div class="field">
                <label for="event-price">{{ uiMessage(messages.editorFieldPrice) }}</label>
                <input
                  id="event-price"
                  type="number"
                  min="0"
                  step="0.01"
                  formControlName="price"
                  [attr.aria-invalid]="isInvalid('price')"
                  aria-describedby="event-price-error"
                />
                <app-form-error [id]="'event-price-error'" [message]="fieldError('price')" />
              </div>

              <div class="field">
                <label for="event-starts-at">{{ uiMessage(messages.editorFieldStartsAt) }}</label>
                <input
                  id="event-starts-at"
                  type="datetime-local"
                  formControlName="startsAt"
                  required
                  [attr.aria-invalid]="isInvalid('startsAt')"
                  aria-describedby="event-starts-at-error"
                />
                <app-form-error [id]="'event-starts-at-error'" [message]="fieldError('startsAt')" />
              </div>

              <div class="field">
                <label for="event-ends-at">{{ uiMessage(messages.editorFieldEndsAt) }}</label>
                <input id="event-ends-at" type="datetime-local" formControlName="endsAt" />
              </div>
            </div>
          </section>

          <section class="form-section" aria-labelledby="tiers-editor-heading">
            <div class="section-header">
              <h2 id="tiers-editor-heading" class="section-title">
                {{ uiMessage(messages.editorSectionTiers) }}
              </h2>
              <button
                type="button"
                class="btn btn--secondary btn--sm"
                (click)="addTier()"
                [disabled]="readOnly()"
              >
                {{ uiMessage(messages.editorTiersAdd) }}
              </button>
            </div>

            @if (tiersArray.length === 0) {
              <p class="muted-hint">
                  Ajoutez au moins un tarif pour publier cet événement avec billetterie.
              </p>
            } @else {
              <div formArrayName="tiers" class="tiers-list">
                @for (tierGroup of tiersArray.controls; track $index; let idx = $index) {
                  <div [formGroupName]="idx" class="tier-row">
                    <div class="tier-row__grid">
                      <div class="field">
                        <label [attr.for]="'tier-name-' + idx">{{
                          uiMessage(messages.editorTiersName)
                        }}</label>
                        <input
                          [id]="'tier-name-' + idx"
                          type="text"
                          formControlName="name"
                          maxlength="100"
                          required
                          [attr.aria-invalid]="isTierInvalid(idx, 'name')"
                          [attr.aria-describedby]="'tier-name-' + idx + '-error'"
                        />
                        <app-form-error
                          [id]="'tier-name-' + idx + '-error'"
                          [message]="tierFieldError(idx, 'name')"
                        />
                      </div>
                      <div class="field">
                        <label [attr.for]="'tier-price-' + idx">{{
                          uiMessage(messages.editorTiersPrice)
                        }}</label>
                        <input
                          [id]="'tier-price-' + idx"
                          type="number"
                          min="0"
                          step="0.01"
                          formControlName="price"
                          required
                          [attr.aria-invalid]="isTierInvalid(idx, 'price')"
                          [attr.aria-describedby]="'tier-price-' + idx + '-error'"
                        />
                        <app-form-error
                          [id]="'tier-price-' + idx + '-error'"
                          [message]="tierFieldError(idx, 'price')"
                        />
                      </div>
                      <div class="field">
                        <label [attr.for]="'tier-capacity-' + idx">{{
                          uiMessage(messages.editorTiersCapacity)
                        }}</label>
                        <input
                          [id]="'tier-capacity-' + idx"
                          type="number"
                          min="1"
                          step="1"
                          formControlName="capacity"
                          required
                          [attr.aria-invalid]="isTierInvalid(idx, 'capacity')"
                          [attr.aria-describedby]="'tier-capacity-' + idx + '-error'"
                        />
                        <app-form-error
                          [id]="'tier-capacity-' + idx + '-error'"
                          [message]="tierFieldError(idx, 'capacity')"
                        />
                      </div>
                      <div class="field">
                        <label [attr.for]="'tier-max-per-order-' + idx">{{
                          uiMessage(messages.editorTiersMaxPerOrder)
                        }}</label>
                        <input
                          [id]="'tier-max-per-order-' + idx"
                          type="number"
                          min="1"
                          step="1"
                          formControlName="maxPerOrder"
                          required
                          [attr.aria-invalid]="isTierInvalid(idx, 'maxPerOrder')"
                          [attr.aria-describedby]="'tier-max-per-order-' + idx + '-error'"
                        />
                        <app-form-error
                          [id]="'tier-max-per-order-' + idx + '-error'"
                          [message]="tierFieldError(idx, 'maxPerOrder')"
                        />
                      </div>
                      <div class="field">
                        <label [attr.for]="'tier-sales-start-' + idx">{{
                          uiMessage(messages.editorTiersSalesStart)
                        }}</label>
                        <input
                          [id]="'tier-sales-start-' + idx"
                          type="datetime-local"
                          formControlName="salesStart"
                          required
                          [attr.aria-invalid]="isTierInvalid(idx, 'salesStart')"
                          [attr.aria-describedby]="'tier-sales-start-' + idx + '-error'"
                        />
                        <app-form-error
                          [id]="'tier-sales-start-' + idx + '-error'"
                          [message]="tierFieldError(idx, 'salesStart')"
                        />
                      </div>
                      <div class="field">
                        <label [attr.for]="'tier-sales-end-' + idx">{{
                          uiMessage(messages.editorTiersSalesEnd)
                        }}</label>
                        <input
                          [id]="'tier-sales-end-' + idx"
                          type="datetime-local"
                          formControlName="salesEnd"
                          required
                          [attr.aria-invalid]="isTierInvalid(idx, 'salesEnd')"
                          [attr.aria-describedby]="'tier-sales-end-' + idx + '-error'"
                        />
                        <app-form-error
                          [id]="'tier-sales-end-' + idx + '-error'"
                          [message]="tierFieldError(idx, 'salesEnd')"
                        />
                      </div>
                    </div>
                    <button
                      type="button"
                      class="btn btn--secondary btn--sm"
                      (click)="removeTier(idx)"
                      [disabled]="readOnly()"
                    >
                      {{ uiMessage(messages.editorTiersRemove) }}
                    </button>
                  </div>
                }
              </div>
            }
          </section>

          @if (validationMessage(); as clientError) {
            <p role="alert">{{ clientError }}</p>
          }
          @if (submitError(); as formError) {
            <p role="alert">{{ formError.detail }}</p>
          }
          <div class="form-actions">
            <button type="submit" class="btn btn--primary" [disabled]="submitting() || readOnly()">
              {{
                submitting()
                  ? uiMessage(messages.editorActionSubmitting)
                  : isEditMode()
                    ? uiMessage(messages.editorActionSave)
                    : uiMessage(messages.editorActionCreate)
              }}
            </button>
            <a routerLink="/admin/events" class="btn btn--secondary">{{
              uiMessage(messages.editorActionCancel)
            }}</a>
          </div>
        </form>
      }

      @if (venueModalOpen()) {
        <app-modal-dialog
          kicker="RÉFÉRENTIEL CATALOGUE"
          title="Créer un nouveau lieu"
          (closed)="venueModalOpen.set(false)"
        >
          <form [formGroup]="venueForm" (ngSubmit)="submitVenue()" class="ref-modal-form">
            <label>Nom du lieu *
              <input formControlName="name" placeholder="ex. Complexe Mohammed V" required />
            </label>
            <label>Ville *
              <input formControlName="city" placeholder="ex. Casablanca" required />
            </label>
            <label>Adresse (optionnel)
              <input formControlName="address" placeholder="ex. Boulevard Zerktouni" />
            </label>
            @if (refModalError()) {
              <p class="ref-error" role="alert">{{ refModalError() }}</p>
            }
            <div class="ref-modal-actions">
              <button type="button" class="btn btn--secondary" (click)="venueModalOpen.set(false)">
                Annuler
              </button>
              <button type="submit" class="btn btn--primary" [disabled]="refSubmitting() || venueForm.invalid">
                {{ refSubmitting() ? 'Création…' : 'Créer et sélectionner' }}
              </button>
            </div>
          </form>
        </app-modal-dialog>
      }

      @if (categoryModalOpen()) {
        <app-modal-dialog
          kicker="RÉFÉRENTIEL CATALOGUE"
          title="Créer une nouvelle catégorie"
          (closed)="categoryModalOpen.set(false)"
        >
          <form [formGroup]="categoryForm" (ngSubmit)="submitCategory()" class="ref-modal-form">
            <label>Nom de la catégorie *
              <input formControlName="name" placeholder="ex. Festival, Concert, Théâtre" required />
            </label>
            @if (refModalError()) {
              <p class="ref-error" role="alert">{{ refModalError() }}</p>
            }
            <div class="ref-modal-actions">
              <button type="button" class="btn btn--secondary" (click)="categoryModalOpen.set(false)">
                Annuler
              </button>
              <button type="submit" class="btn btn--primary" [disabled]="refSubmitting() || categoryForm.invalid">
                {{ refSubmitting() ? 'Création…' : 'Créer et sélectionner' }}
              </button>
            </div>
          </form>
        </app-modal-dialog>
      }
    </div>
  `,
  styles: `
    .editor-page {
      display: grid;
      gap: 1.5rem;
    }

    .editor-page > * {
      min-width: 0;
    }

    .back-link {
      display: inline-flex;
      align-items: center;
      min-height: 2.75rem;
      color: var(--brand-primary, #1d4ed8);
      font-weight: 600;
      text-decoration: none;
    }

    .back-link:hover,
    .back-link:focus-visible {
      text-decoration: underline;
    }

    .editor-header {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: center;
      gap: 0.75rem;
    }

    .editor-title {
      margin: 0;
      font-size: clamp(1.5rem, 2.5vw, 2rem);
      color: var(--text-primary, #0f172a);
    }

    .version-pill {
      padding: 0.25rem 0.7rem;
      border-radius: 999px;
      background: #e2e8f0;
      color: #334155;
      font-size: 0.85rem;
      font-weight: 600;
    }

    .editor-form {
      display: grid;
      gap: 1.5rem;
    }

    .form-section {
      display: grid;
      gap: 1rem;
      padding: 1.25rem;
      border-radius: 0.75rem;
      border: 1px solid var(--border-color, #d8dee9);
      background: var(--surface-card, #ffffff);
      min-width: 0;
    }

    .section-header {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      align-items: center;
      gap: 0.75rem;
    }

    .section-title {
      margin: 0;
      font-size: 1.15rem;
      color: var(--text-primary, #0f172a);
    }

    .form-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(min(220px, 100%), 1fr));
      gap: 1rem;
    }

    .field {
      display: grid;
      gap: 0.35rem;
      font-size: 0.875rem;
      font-weight: 500;
      color: var(--text-primary, #0f172a);
      min-width: 0;
    }

    .field--wide {
      grid-column: 1 / -1;
    }

    .field input,
    .field select,
    .field textarea {
      width: 100%;
      padding: 0.5rem 0.65rem;
      border-radius: 0.5rem;
      border: 1px solid #cbd5e1;
      font: inherit;
      background: #ffffff;
      color: #0f172a;
      box-sizing: border-box;
    }

    .muted-hint {
      margin: 0;
      color: var(--text-secondary, #475569);
      font-size: 0.92rem;
    }

    .tiers-list {
      display: grid;
      gap: 1rem;
    }

    .tier-row {
      display: grid;
      gap: 0.75rem;
      padding: 1rem;
      border-radius: 0.65rem;
      border: 1px solid #e2e8f0;
      background: #f8fafc;
      justify-items: start;
      min-width: 0;
    }

    .tier-row__grid {
      width: 100%;
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(min(170px, 100%), 1fr));
      gap: 0.75rem;
    }

    .form-actions {
      display: flex;
      flex-wrap: wrap;
      gap: 0.75rem;
    }

    .field__label-row {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 0.5rem;
    }

    .quick-create-link {
      border: none;
      background: none;
      padding: 0;
      font: inherit;
      font-size: 0.78rem;
      font-weight: 700;
      color: #6034dc;
      cursor: pointer;
    }

    .quick-create-link:hover {
      text-decoration: underline;
    }

    .ref-modal-form {
      display: grid;
      gap: 0.85rem;
    }

    .ref-modal-form label {
      display: grid;
      gap: 0.32rem;
      font-size: 0.85rem;
      font-weight: 600;
      color: #e4def7;
    }

    .ref-modal-form input {
      padding: 0.68rem 0.8rem;
      border-radius: 0.7rem;
      border: 1px solid rgb(255 255 255 / 0.18);
      background: rgb(255 255 255 / 0.07);
      color: #fff;
      font: inherit;
    }

    .ref-error {
      margin: 0;
      font-size: 0.84rem;
      color: #fca5a5;
    }

    .ref-modal-actions {
      display: flex;
      justify-content: flex-end;
      gap: 0.6rem;
      margin-top: 0.3rem;
    }

    @media (max-width: 480px) {
      .form-section,
      .tier-row {
        padding: 0.9rem;
      }
    }
  `,
})
export class EventEditorComponent {
  private readonly fb = inject(FormBuilder);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly adminApi = inject(EventAdminApiService);
  private readonly destroyRef = inject(DestroyRef);

  readonly uiMessage = uiMessage;
  readonly messages = UI_MESSAGES;
  readonly loading = signal<boolean>(true);
  readonly loadError = signal<ApiError | null>(null);
  readonly submitError = signal<ApiError | null>(null);
  readonly validationMessage = signal<string | null>(null);
  readonly submitting = signal<boolean>(false);
  readonly eventId = signal<string | null>(null);
  readonly readOnly = signal(false);
  readonly capacityWarning = signal(false);
  readonly referenceError = signal(false);

  readonly venueModalOpen = signal(false);
  readonly categoryModalOpen = signal(false);
  readonly refSubmitting = signal(false);
  readonly refModalError = signal('');

  readonly venueForm = this.fb.nonNullable.group({
    name: ['', [Validators.required, Validators.maxLength(255)]],
    city: ['', [Validators.required, Validators.maxLength(255)]],
    address: ['', [Validators.maxLength(255)]],
  });

  readonly categoryForm = this.fb.nonNullable.group({
    name: ['', [Validators.required, Validators.maxLength(255)]],
  });

  openVenueModal(): void {
    this.refModalError.set('');
    this.venueForm.reset({ name: '', city: '', address: '' });
    this.venueModalOpen.set(true);
  }

  openCategoryModal(): void {
    this.refModalError.set('');
    this.categoryForm.reset({ name: '' });
    this.categoryModalOpen.set(true);
  }

  submitVenue(): void {
    if (this.venueForm.invalid || this.refSubmitting()) return;
    const raw = this.venueForm.getRawValue();
    this.refSubmitting.set(true);
    this.refModalError.set('');
    this.adminApi
      .createVenue({
        name: raw.name.trim(),
        city: raw.city.trim(),
        ...(raw.address.trim() ? { address: raw.address.trim() } : {}),
      })
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.refSubmitting.set(false)),
      )
      .subscribe({
        next: (created) => {
          this.venues.update((list) => [...list, created].sort((a, b) => a.name.localeCompare(b.name)));
          this.eventForm.controls.venueId.setValue(created.id);
          this.venueModalOpen.set(false);
        },
        error: (err: unknown) =>
          this.refModalError.set(toSafeApiError(err, 'Impossible de créer ce lieu.').detail),
      });
  }

  submitCategory(): void {
    if (this.categoryForm.invalid || this.refSubmitting()) return;
    const raw = this.categoryForm.getRawValue();
    this.refSubmitting.set(true);
    this.refModalError.set('');
    this.adminApi
      .createCategory({ name: raw.name.trim() })
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.refSubmitting.set(false)),
      )
      .subscribe({
        next: (created) => {
          this.categories.update((list) =>
            [...list, created].sort((a, b) => a.name.localeCompare(b.name)),
          );
          this.eventForm.controls.categoryId.setValue(created.id);
          this.categoryModalOpen.set(false);
        },
        error: (err: unknown) =>
          this.refModalError.set(toSafeApiError(err, 'Impossible de créer cette catégorie.').detail),
      });
  }

  isInvalid(name: MainValidatedField): boolean {
    const control = this.eventForm.controls[name];
    return control.invalid && (control.touched || control.dirty);
  }

  fieldError(name: MainValidatedField): string {
    return this.isInvalid(name) ? uiMessage(MAIN_FIELD_ERROR_KEYS[name]) : '';
  }

  isTierInvalid(index: number, name: TierValidatedField): boolean {
    const group = this.tiersArray.at(index);
    const control = group?.controls[name];
    return Boolean(control && control.invalid && (control.touched || control.dirty));
  }

  tierFieldError(index: number, name: TierValidatedField): string {
    return this.isTierInvalid(index, name) ? uiMessage(TIER_FIELD_ERROR_KEYS[name]) : '';
  }
  readonly venues = signal<readonly VenueView[]>([]);
  readonly categories = signal<readonly CategoryView[]>([]);

  readonly isEditMode = computed(() => this.eventId() !== null);

  readonly eventForm = this.fb.nonNullable.group({
    title: ['', [Validators.required, Validators.maxLength(255)]],
    description: ['', [Validators.required, Validators.maxLength(2000)]],
    venueId: [''],
    venue: ['', [Validators.maxLength(255)]],
    categoryId: [''],
    capacity: [100, [Validators.required, Validators.min(1)]],
    price: this.fb.control<number | null>(0, [Validators.min(0)]),
    startsAt: ['', [Validators.required]],
    endsAt: [''],
    version: [0, [Validators.min(0)]],
    tiers: this.fb.array<TierFormGroup>([]),
  });

  get tiersArray(): FormArray<TierFormGroup> {
    return this.eventForm.controls.tiers;
  }

  constructor() {
    this.route.paramMap
      .pipe(
        tap(() => {
          this.loading.set(true);
          this.loadError.set(null);
          this.submitError.set(null);
        }),
        switchMap((paramMap) => {
          const id = paramMap.get('id')?.trim() || null;
          this.eventId.set(id);

          return forkJoin({
            venues: this.adminApi.listVenues().pipe(
              catchError(() => {
                this.referenceError.set(true);
                return of<readonly VenueView[]>([]);
              }),
            ),
            categories: this.adminApi.listCategories().pipe(
              catchError(() => {
                this.referenceError.set(true);
                return of<readonly CategoryView[]>([]);
              }),
            ),
            event: id
              ? this.adminApi.getAdminEvent(id).pipe(
                  catchError((err: unknown) => {
                    this.loadError.set(
                      toSafeApiError(err, uiMessage(UI_MESSAGES.editorErrorLoadEvent)),
                    );
                    return of<AdminEventResponse | null>(null);
                  }),
                )
              : of<AdminEventResponse | null>(null),
          }).pipe(finalize(() => this.loading.set(false)));
        }),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe(({ venues, categories, event }) => {
        this.venues.set(venues);
        this.categories.set(categories);
        if (event !== null) {
          this.patchFormFromEvent(event);
        }
      });
  }

  addTier(
    initial?: Partial<{
      name: string;
      price: number;
      capacity: number;
      maxPerOrder: number;
      salesStart: string;
      salesEnd: string;
    }>,
  ): void {
    if (this.readOnly()) return;
    const eventStart = this.eventForm.controls.startsAt.value;
    const now = toDateTimeLocalValue(new Date().toISOString());
    const salesEnd = eventStart && Date.parse(eventStart) > Date.parse(now) ? eventStart : '';
    const group: TierFormGroup = this.fb.nonNullable.group({
      name: [initial?.name ?? '', [Validators.required, Validators.maxLength(100)]],
      price: [initial?.price ?? 0, [Validators.required, Validators.min(0)]],
      capacity: [initial?.capacity ?? 50, [Validators.required, Validators.min(1)]],
      maxPerOrder: [initial?.maxPerOrder ?? 4, [Validators.required, Validators.min(1)]],
      salesStart: [initial?.salesStart ?? now, [Validators.required]],
      salesEnd: [initial?.salesEnd ?? salesEnd, [Validators.required]],
    });
    this.tiersArray.push(group);
  }

  removeTier(index: number): void {
    if (this.readOnly()) return;
    if (index >= 0 && index < this.tiersArray.length) {
      this.tiersArray.removeAt(index);
    }
  }

  onSubmit(): void {
    if (this.submitting() || this.loading() || this.loadError() || this.readOnly()) return;
    this.submitError.set(null);
    this.validationMessage.set(null);

    const validationIssue = this.validateForm();
    if (validationIssue !== null) {
      this.validationMessage.set(validationIssue);
      return;
    }

    const basePayload = this.buildCreateRequest();
    const currentId = this.eventId();

    this.submitting.set(true);
    const request$ =
      currentId !== null
        ? this.adminApi.updateEvent(currentId, {
            ...basePayload,
            version: this.eventForm.controls.version.value,
          } satisfies UpdateEventRequest)
        : this.adminApi.createEvent(basePayload);

    request$
      .pipe(
        finalize(() => this.submitting.set(false)),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe({
        next: () => {
          void this.router.navigate(['/admin/events']);
        },
        error: (err: unknown) => {
          this.submitError.set(toSafeApiError(err, uiMessage(UI_MESSAGES.editorErrorSaveEvent)));
        },
      });
  }

  private patchFormFromEvent(event: AdminEventResponse): void {
    this.readOnly.set(false);
    this.eventForm.enable();
    this.capacityWarning.set(event.tiers.some((t) => t.capacity === undefined));
    this.eventForm.patchValue({
      title: event.title,
      description: event.description ?? '',
      venueId: event.venueId ?? '',
      venue: event.venue,
      categoryId: event.categoryId ?? '',
      capacity: event.capacity,
      price: event.price,
      startsAt: toDateTimeLocalValue(event.startsAt),
      endsAt: toDateTimeLocalValue(event.endsAt),
      version: event.version,
    });

    this.tiersArray.clear();
    for (const tier of event.tiers) {
      this.addTier({
        name: tier.name,
        price: tier.price,
        capacity: tier.capacity ?? 0,
        maxPerOrder: tier.maxPerOrder,
        salesStart: toDateTimeLocalValue(tier.salesStart),
        salesEnd: toDateTimeLocalValue(tier.salesEnd),
      });
    }
    this.readOnly.set(event.status !== 'DRAFT');
    if (this.readOnly()) this.eventForm.disable();
  }

  private validateForm(): string | null {
    this.eventForm.markAllAsTouched();
    const raw = this.eventForm.getRawValue();

    if (raw.title.trim().length === 0) {
      return uiMessage(UI_MESSAGES.editorErrorTitleRequired);
    }
    if (raw.description.trim().length === 0) {
      return uiMessage(UI_MESSAGES.editorErrorDescriptionRequired);
    }
    if (raw.venueId.trim().length === 0 && raw.venue.trim().length === 0) {
      return uiMessage(UI_MESSAGES.editorErrorVenueRequired);
    }
    if (raw.startsAt.trim().length === 0 || Number.isNaN(Date.parse(raw.startsAt))) {
      return uiMessage(UI_MESSAGES.editorErrorStartsAtRequired);
    }
    if (raw.endsAt.trim().length > 0) {
      const startMs = Date.parse(raw.startsAt);
      const endMs = Date.parse(raw.endsAt);
      if (Number.isNaN(endMs) || endMs <= startMs) {
        return uiMessage(UI_MESSAGES.editorErrorEndsAtInvalid);
      }
    }
    if (!Number.isFinite(raw.capacity) || raw.capacity < 1) {
      return uiMessage(UI_MESSAGES.editorErrorCapacityMin);
    }
    if (
      raw.tiers.length === 0 &&
      (raw.price === null || !Number.isFinite(raw.price) || raw.price < 0)
    ) {
      return uiMessage(UI_MESSAGES.editorErrorPriceMin);
    }
    if (!(Date.parse(raw.startsAt) > Date.now())) return 'Choisissez une date de début future.';
    if (raw.tiers.length && raw.tiers.some((t) => !Number.isInteger(t.capacity) || t.capacity < 1))
      return 'Renseignez une capacité entière positive pour chaque tarif.';
    if (!Number.isInteger(raw.capacity)) return 'La capacité totale doit être un nombre entier.';
    if (raw.tiers.reduce((sum, t) => sum + t.capacity, 0) > raw.capacity)
      return 'La somme des capacités des tarifs dépasse la capacité totale.';
    const names = raw.tiers.map((t) => t.name.trim().toLocaleLowerCase());
    if (new Set(names).size !== names.length) return 'Chaque tarif doit avoir un nom distinct.';
    for (const tier of raw.tiers) {
      if (!Number.isInteger(tier.maxPerOrder) || tier.maxPerOrder > tier.capacity)
        return 'La limite par commande doit être entière et ne pas dépasser la capacité du tarif.';
      if (!(Date.parse(tier.salesStart) < Date.parse(tier.salesEnd)))
        return 'La fin des ventes doit suivre leur début.';
      if (Date.parse(tier.salesEnd) > Date.parse(raw.startsAt))
        return 'Les ventes doivent se terminer au plus tard au début de l’événement.';
    }
    if ((raw.categoryId || raw.endsAt || raw.tiers.length) && !raw.venueId)
      return 'Avec une catégorie, une date de fin ou des tarifs, sélectionnez un lieu référencé pour conserver le lieu de votre événement.';
    if (this.eventForm.invalid) {
      return uiMessage(UI_MESSAGES.editorErrorFormInvalid);
    }
    return null;
  }

  private buildCreateRequest(): CreateEventRequest {
    const raw = this.eventForm.getRawValue();
    const venueId = raw.venueId.trim() || undefined;
    const venue = raw.venue.trim() || undefined;
    const categoryId = raw.categoryId.trim() || undefined;
    const endsAt = raw.endsAt.trim() ? toIsoInstantString(raw.endsAt) : undefined;
    const tiers: readonly EventTierRequest[] | undefined =
      raw.tiers.length > 0
        ? raw.tiers.map((tier) => ({
            name: tier.name.trim(),
            price: Number(tier.price),
            capacity: Number(tier.capacity),
            maxPerOrder: Number(tier.maxPerOrder),
            salesStart: toIsoInstantString(tier.salesStart),
            salesEnd: toIsoInstantString(tier.salesEnd),
          }))
        : undefined;

    return {
      title: raw.title.trim(),
      description: raw.description.trim(),
      venue,
      venueId,
      categoryId,
      startsAt: toIsoInstantString(raw.startsAt),
      endsAt,
      capacity: Number(raw.capacity),
      price: raw.price !== null && Number.isFinite(raw.price) ? Number(raw.price) : undefined,
      tiers,
    };
  }
}
