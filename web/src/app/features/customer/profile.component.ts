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
  template: `<h2>{{ uiMessage('profile.title') }}</h2>
    @if (missing()) {
      <form [formGroup]="form" (ngSubmit)="create()">
        <h3>Créez votre profil avant de réserver</h3>
        <label for="profile-first-name">Prénom</label>
        <input id="profile-first-name"
          formControlName="firstName"
          autocomplete="given-name"
          required
          maxlength="255"
          [attr.aria-invalid]="form.controls.firstName.invalid && form.controls.firstName.touched"
          aria-describedby="profile-first-name-error"
        />
        <app-form-error [id]="'profile-first-name-error'" [message]="form.controls.firstName.touched && form.controls.firstName.invalid ? 'Le prénom est requis.' : ''" />
        <label for="profile-last-name">Nom</label>
        <input id="profile-last-name" formControlName="lastName" autocomplete="family-name" required maxlength="255"
          [attr.aria-invalid]="form.controls.lastName.invalid && form.controls.lastName.touched"
          aria-describedby="profile-last-name-error"
        />
        <app-form-error [id]="'profile-last-name-error'" [message]="form.controls.lastName.touched && form.controls.lastName.invalid ? 'Le nom est requis.' : ''" />
        <label for="profile-email">Adresse e-mail</label>
        <input id="profile-email"
          type="email"
          formControlName="email"
          autocomplete="email"
          required
          maxlength="255"
          [attr.aria-invalid]="form.controls.email.invalid && form.controls.email.touched"
          aria-describedby="profile-email-error"
        />
        <app-form-error [id]="'profile-email-error'" [message]="form.controls.email.touched && form.controls.email.invalid ? 'Saisissez une adresse e-mail valide.' : ''" />
        <button class="btn btn--primary" [disabled]="form.invalid || busy()">
          Créer mon profil
        </button>
        @if (error()) {
          <app-status-message mode="error" [title]="uiMessage(messages.statusError)" [message]="error()" />
        }
      </form>
    } @else {
      <app-customer-state [source]="profile" />
      @if (profile.hasValue()) {
        @let p = profile.value();
        <article>
          <h3>{{ p.firstName }} {{ p.lastName }}</h3>
          <p>{{ p.email }}</p>
          <p>{{ p.phone }}</p>
          <a class="btn btn--secondary" routerLink="/customer/settings">Modifier mon profil et mes préférences</a>
          <p>Compte {{ p.status === 'ACTIVE' ? 'actif' : 'fermé' }}</p>
        </article>
        <section class="card" aria-labelledby="telegram-link-heading">
          <h3 id="telegram-link-heading">{{ uiMessage(messages.profileTelegramTitle) }}</h3>
          <p>{{ uiMessage(messages.profileTelegramDescription) }}</p>
          <div class="telegram-actions">
            <button
              type="button"
              class="btn btn--primary"
              data-testid="telegram-generate-btn"
              [disabled]="telegramBusy()"
              (click)="generateTelegramLink()"
            >
              {{ telegramGenerating() ? uiMessage(messages.profileTelegramGenerating) : uiMessage(messages.profileTelegramGenerate) }}
            </button>
            <button
              type="button"
              class="btn btn--secondary"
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
            <div class="telegram-link-result" data-testid="telegram-link-result">
              <p>{{ uiMessage(messages.profileTelegramCodeLabel) }} : <strong>{{ link.code }}</strong></p>
              <p>{{ uiMessage(messages.profileTelegramCommandLabel) }} : <code>/link {{ link.code }}</code></p>
              <p>{{ uiMessage(messages.profileTelegramExpiresLabel) }} : {{ formatExpiry(link.expiresAt) }}</p>
            </div>
          }
        </section>
      }
    }`,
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
