import { Component, DestroyRef, inject, signal } from '@angular/core';
import { rxResource, takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { CustomerApiService } from '../../core/api/customer-api.service';
import { isApiError } from '../../core/api/event-api.service';
import { customerError, resourceError } from '../../core/api/customer-request';
import { CustomerStateComponent } from './customer-state.component';
import { finalize } from 'rxjs';
import { FormErrorComponent } from '../../shared/form-error/form-error.component';
import { StatusMessageComponent } from '../../shared/status-message/status-message.component';
import { UI_MESSAGES, uiMessage } from '../../shared/i18n/messages';

@Component({
  imports: [CustomerStateComponent, ReactiveFormsModule, FormErrorComponent, StatusMessageComponent],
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
          <p>Compte {{ p.status === 'ACTIVE' ? 'actif' : 'fermé' }}</p>
        </article>
      }
    }`,
})
export class ProfileComponent {
  readonly uiMessage = uiMessage;
  readonly messages = UI_MESSAGES;
  private api = inject(CustomerApiService);
  private destroy = inject(DestroyRef);
  profile = rxResource({ stream: () => this.api.me() });
  busy = signal(false);
  error = signal('');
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
}
