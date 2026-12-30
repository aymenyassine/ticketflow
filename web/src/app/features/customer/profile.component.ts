import { RouterLink } from '@angular/router';
import { Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { rxResource, takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { AssistantApiService, type TelegramLinkResponse } from '../../core/api/assistant-api.service';
import { CustomerApiService } from '../../core/api/customer-api.service';
import { isApiError } from '../../core/api/event-api.service';
import { customerError, resourceError } from '../../core/api/customer-request';
import { CustomerStateComponent } from './customer-state.component';
import { finalize } from 'rxjs';
import { FormErrorComponent } from '../../shared/form-error/form-error.component';
import { StatusMessageComponent } from '../../shared/status-message/status-message.component';
import { UI_MESSAGES, uiMessage } from '../../shared/i18n/messages';

const TELEGRAM_EXPIRY_FORMATTER = new Intl.DateTimeFormat('fr-FR', {
  dateStyle: 'short',
  timeStyle: 'short',
});

@Component({
  imports: [RouterLink, CustomerStateComponent, ReactiveFormsModule, FormErrorComponent, StatusMessageComponent],
  template: `
    <div class="tf-section-head">
      <div>
        <span class="tf-kicker">MON COMPTE</span>
        <h2>{{ uiMessage('profile.title') }}</h2>
        <p class="tf-subtitle">Consultez votre identité client et connectez votre assistant Telegram.</p>
      </div>
      @if (!missing() && profile.hasValue()) {
        <a class="btn btn--secondary btn--sm" routerLink="/customer/settings">
          Modifier mes préférences
        </a>
      }
    </div>

    @if (missing()) {
      <div class="tf-centered-card">
        <form [formGroup]="form" (ngSubmit)="create()" class="tf-card tf-card--accent-violet">
          <div>
            <span class="tf-kicker">ACTIVATION DU COMPTE</span>
            <h3>Créez votre profil avant de réserver</h3>
          </div>

          <div class="tf-form-row">
            <div>
              <label for="profile-first-name">Prénom</label>
              <input
                id="profile-first-name"
                formControlName="firstName"
                autocomplete="given-name"
                required
                maxlength="255"
                [attr.aria-invalid]="form.controls.firstName.invalid && form.controls.firstName.touched"
                aria-describedby="profile-first-name-error"
              />
              <app-form-error
                [id]="'profile-first-name-error'"
                [message]="form.controls.firstName.touched && form.controls.firstName.invalid ? 'Le prénom est requis.' : ''"
              />
            </div>

            <div>
              <label for="profile-last-name">Nom</label>
              <input
                id="profile-last-name"
                formControlName="lastName"
                autocomplete="family-name"
                required
                maxlength="255"
                [attr.aria-invalid]="form.controls.lastName.invalid && form.controls.lastName.touched"
                aria-describedby="profile-last-name-error"
              />
              <app-form-error
                [id]="'profile-last-name-error'"
                [message]="form.controls.lastName.touched && form.controls.lastName.invalid ? 'Le nom est requis.' : ''"
              />
            </div>
          </div>

          <div>
            <label for="profile-email">Adresse e-mail</label>
            <input
              id="profile-email"
              type="email"
              formControlName="email"
              autocomplete="email"
              required
              maxlength="255"
              [attr.aria-invalid]="form.controls.email.invalid && form.controls.email.touched"
              aria-describedby="profile-email-error"
            />
            <app-form-error
              [id]="'profile-email-error'"
              [message]="form.controls.email.touched && form.controls.email.invalid ? 'Saisissez une adresse e-mail valide.' : ''"
            />
          </div>

          <button class="btn btn--primary" [disabled]="form.invalid || busy()">
            Créer mon profil
          </button>

          @if (error()) {
            <app-status-message mode="error" [title]="uiMessage(messages.statusError)" [message]="error()" />
          }
        </form>
      </div>
    } @else {
      <app-customer-state [source]="profile" />
      @if (profile.hasValue()) {
        @let p = profile.value();
        <div class="tf-split-grid">
          <article class="tf-card">
            <div class="tf-card__dark-head">
              <div style="display: flex; align-items: center; gap: 0.85rem;">
                <span class="tf-avatar" aria-hidden="true">{{ initials(p.firstName, p.lastName) }}</span>
                <div>
                  <span class="tf-kicker">TITULAIRE DU COMPTE</span>
                  <h3>{{ p.firstName }} {{ p.lastName }}</h3>
                </div>
              </div>
              <span [class]="p.status === 'ACTIVE' ? 'tf-badge tf-badge--lime' : 'tf-badge tf-badge--danger'">
                Compte {{ p.status === 'ACTIVE' ? 'actif' : 'fermé' }}
              </span>
            </div>

            <div class="tf-kv-grid">
              <div class="tf-kv-tile" style="grid-column: 1 / -1;">
                <span>Adresse e-mail de réception des billets</span>
                <strong>{{ p.email }}</strong>
              </div>
              <div class="tf-kv-tile">
                <span>Téléphone</span>
                <strong>{{ p.phone || 'Non renseigné' }}</strong>
              </div>
              <div class="tf-kv-tile">
                <span>Nom affiché</span>
                <strong>{{ p.displayName || p.firstName }}</strong>
              </div>
            </div>

            <div class="tf-card__actions">
              <a class="btn btn--secondary btn--sm" routerLink="/customer/settings">
                Modifier mon profil et mes préférences →
              </a>
            </div>
          </article>

          <section class="tf-card tf-card--accent-violet" aria-labelledby="telegram-link-heading">
            <div class="tf-card__body">
              <div class="tf-card__top">
                <div>
                  <span class="tf-kicker">ASSISTANT IA & BOT</span>
                  <h3 id="telegram-link-heading">{{ uiMessage(messages.profileTelegramTitle) }}</h3>
                </div>
                <span class="tf-badge tf-badge--muted">Telegram</span>
              </div>

              <p>{{ uiMessage(messages.profileTelegramDescription) }}</p>

              <div class="tf-card__actions" style="border-top: 0; padding-top: 0.25rem;">
                <button
                  type="button"
                  class="btn btn--primary btn--sm"
                  data-testid="telegram-generate-btn"
                  [disabled]="telegramBusy()"
                  (click)="generateTelegramLink()"
                >
                  {{ telegramGenerating() ? uiMessage(messages.profileTelegramGenerating) : uiMessage(messages.profileTelegramGenerate) }}
                </button>
                <button
                  type="button"
                  class="btn btn--secondary btn--sm"
                  data-testid="telegram-revoke-btn"
                  [disabled]="telegramBusy()"
                  (click)="revokeTelegramLink()"
                >
                  {{ telegramRevoking() ? uiMessage(messages.profileTelegramRevoking) : uiMessage(messages.profileTelegramRevoke) }}
                </button>
              </div>

              @if (telegramError()) {
                <app-status-message mode="error" [title]="uiMessage(messages.statusError)" [message]="telegramError()" />
              }
              @if (telegramRevoked()) {
                <app-status-message
                  mode="success"
                  [title]="uiMessage(messages.statusSuccess)"
                  [message]="uiMessage(messages.profileTelegramRevokedSuccess)"
                />
              }
              @if (telegramLink(); as link) {
                <div class="tf-kv-tile" style="display: grid; gap: 0.45rem;" data-testid="telegram-link-result">
                  <div class="row">
                    <span>{{ uiMessage(messages.profileTelegramCodeLabel) }}</span>
                    <strong class="tf-mono">{{ link.code }}</strong>
                  </div>
                  <p style="font-size: 0.8rem;">{{ uiMessage(messages.profileTelegramCommandLabel) }} :</p>
                  <code>/link {{ link.code }}</code>
                  <small>{{ uiMessage(messages.profileTelegramExpiresLabel) }} : {{ formatExpiry(link.expiresAt) }}</small>
                </div>
              }
            </div>
          </section>
        </div>
      }
    }
  `,
})
export class ProfileComponent {
  readonly uiMessage = uiMessage;
  readonly messages = UI_MESSAGES;
  private api = inject(CustomerApiService);
  private assistantApi = inject(AssistantApiService);
  private destroy = inject(DestroyRef);
  profile = rxResource({ stream: () => this.api.me() });
  busy = signal(false);
  error = signal('');
  telegramGenerating = signal(false);
  telegramRevoking = signal(false);
  telegramBusy = computed(() => this.telegramGenerating() || this.telegramRevoking());
  telegramError = signal('');
  telegramRevoked = signal(false);
  telegramLink = signal<TelegramLinkResponse | null>(null);
  form = inject(FormBuilder).nonNullable.group({
    firstName: ['', Validators.pattern(/\S/)],
    lastName: ['', Validators.pattern(/\S/)],
    email: ['', [Validators.required, Validators.email]],
  });
  initials(first?: string | null, last?: string | null): string {
    return `${(first ?? 'T')[0] ?? 'T'}${(last ?? 'F')[0] ?? 'F'}`.toUpperCase();
  }
  missing() {
    const e = resourceError(this.profile.error());
    return isApiError(e) && e.status === 404;
  }
  create() {
    if (this.form.invalid || this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    this.api
      .create(this.form.getRawValue())
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.busy.set(false)),
      )
      .subscribe({
        next: (p) => this.profile.set(p),
        error: (e) => this.error.set(customerError(e)),
      });
  }
  generateTelegramLink() {
    if (this.telegramBusy()) return;
    this.telegramGenerating.set(true);
    this.telegramError.set('');
    this.telegramRevoked.set(false);
    this.assistantApi
      .generateTelegramLink()
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.telegramGenerating.set(false)),
      )
      .subscribe({
        next: (link) => this.telegramLink.set(link),
        error: (e) => this.telegramError.set(this.formatTelegramError(e)),
      });
  }
  revokeTelegramLink() {
    if (this.telegramBusy()) return;
    this.telegramRevoking.set(true);
    this.telegramError.set('');
    this.telegramRevoked.set(false);
    this.assistantApi
      .revokeTelegramLink()
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.telegramRevoking.set(false)),
      )
      .subscribe({
        next: () => {
          this.telegramLink.set(null);
          this.telegramRevoked.set(true);
        },
        error: (e) => this.telegramError.set(this.formatTelegramError(e)),
      });
  }
  formatExpiry(expiresAt: string): string {
    const date = new Date(expiresAt);
    return Number.isNaN(date.getTime()) ? expiresAt : TELEGRAM_EXPIRY_FORMATTER.format(date);
  }
  private formatTelegramError(error: unknown): string {
    return isApiError(error) && error.detail
      ? error.detail
      : uiMessage(UI_MESSAGES.profileTelegramError);
  }
}
