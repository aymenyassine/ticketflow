import { Component, DestroyRef, inject, signal } from '@angular/core';
import { rxResource, takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { CustomerApiService } from '../../core/api/customer-api.service';
import { isApiError } from '../../core/api/event-api.service';
import { customerError, resourceError } from '../../core/api/customer-request';
import { CustomerStateComponent } from './customer-state.component';
import { finalize } from 'rxjs';

@Component({
  imports: [CustomerStateComponent, ReactiveFormsModule],
  template: `<h2>Mon profil</h2>
    @if (missing()) {
      <form [formGroup]="form" (ngSubmit)="create()">
        <h3>Créez votre profil avant de réserver</h3>
        <label
          >Prénom<input
            formControlName="firstName"
            autocomplete="given-name"
            required
            maxlength="255"
        /></label>
        <label
          >Nom<input formControlName="lastName" autocomplete="family-name" required maxlength="255"
        /></label>
        <label
          >Adresse e-mail<input
            type="email"
            formControlName="email"
            autocomplete="email"
            required
            maxlength="255"
        /></label>
        <button class="btn btn--primary" [disabled]="form.invalid || busy()">
          Créer mon profil
        </button>
        @if (error()) {
          <p role="alert">{{ error() }}</p>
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
