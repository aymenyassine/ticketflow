import { Component, DestroyRef, effect, inject, signal } from '@angular/core';
import { rxResource, takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router } from '@angular/router';
import {
  CustomerApiService,
  CustomerPreferences,
  NotificationChannel,
} from '../../core/api/customer-api.service';
import { customerError } from '../../core/api/customer-request';
import { AuthService } from '../../core/auth/auth.service';
import { CustomerStateComponent } from './customer-state.component';
import { finalize } from 'rxjs';

@Component({
  imports: [ReactiveFormsModule, CustomerStateComponent],
  template: `<h2>Paramètres du compte</h2>
    <app-customer-state [source]="profile" />
    @if (profile.hasValue()) {
      <form [formGroup]="identity" (ngSubmit)="saveProfile()">
        <h3>Informations personnelles</h3>
        <label
          >Prénom
          <input formControlName="firstName" autocomplete="given-name" maxlength="255" required
        /></label>
        <label
          >Nom
          <input formControlName="lastName" autocomplete="family-name" maxlength="255" required
        /></label>
        <label
          >E-mail
          <input type="email" formControlName="email" autocomplete="email" maxlength="255" required
        /></label>
        <label
          >Téléphone <input type="tel" formControlName="phone" autocomplete="tel" maxlength="50"
        /></label>
        <label>Nom affiché <input formControlName="displayName" maxlength="255" /></label>
        <button class="btn btn--primary" [disabled]="identity.invalid || busy()">
          Enregistrer le profil
        </button>
        @if (profileMessage()) {
          <p role="status">{{ profileMessage() }}</p>
        }
        @if (profileError()) {
          <p role="alert">{{ profileError() }}</p>
        }
      </form>
      <app-customer-state [source]="preferences" />
      @if (preferences.hasValue()) {
        <form [formGroup]="prefs" (ngSubmit)="savePreferences()">
          <h3>Préférences de notification</h3>
          <label
            >Langue des notifications
            <select formControlName="locale">
              <option value="fr">Français</option>
              <option value="en">English</option>
              <option value="ar">العربية</option>
            </select>
          </label>
          <label class="check"
            ><input type="checkbox" formControlName="transactionalEmails" /> E-mails
            transactionnels</label
          >
          <label class="check"
            ><input type="checkbox" formControlName="informationalEmails" /> E-mails
            d’information</label
          >
          <fieldset>
            <legend>Canaux</legend>
            @for (channel of channels; track channel) {
              <label class="check"
                ><input type="checkbox" [formControlName]="channel" />
                {{ channelLabels[channel] }}</label
              >
            }
          </fieldset>
          <button class="btn btn--primary" [disabled]="busy()">Enregistrer les préférences</button>
          @if (prefsMessage()) {
            <p role="status">{{ prefsMessage() }}</p>
          }
          @if (prefsError()) {
            <p role="alert">{{ prefsError() }}</p>
          }
        </form>
      }
      <section class="card">
        <h3>Fermer mon compte</h3>
        <p>Les réservations actives peuvent empêcher cette opération.</p>
        @if (!confirming()) {
          <button class="btn btn--secondary" [disabled]="busy()" (click)="confirming.set(true)">
            Fermer mon compte
          </button>
        } @else {
          <p>Confirmez-vous la fermeture de votre compte ?</p>
          <div class="row">
            <button class="btn btn--primary" [disabled]="busy()" (click)="close()">
              Confirmer la fermeture
            </button>
            <button
              class="btn btn--secondary"
              [disabled]="busy()"
              (click)="confirming.set(false); closeError.set('')"
            >
              Annuler
            </button>
          </div>
        }
        @if (closeError()) {
          <p role="alert">{{ closeError() }}</p>
        }
      </section>
    }`,
  styles: [
    `
      .check {
        display: flex;
        align-items: center;
        gap: 0.6rem;
      }
      .check input {
        width: auto;
      }
    `,
  ],
})
export class CustomerSettingsComponent {
  private api = inject(CustomerApiService);
  private destroy = inject(DestroyRef);
  private auth = inject(AuthService);
  private router = inject(Router);
  private fb = inject(FormBuilder).nonNullable;
  profile = rxResource({ stream: () => this.api.me() });
  preferences = rxResource({ stream: () => this.api.preferences() });
  busy = signal(false);
  confirming = signal(false);
  profileMessage = signal('');
  profileError = signal('');
  prefsMessage = signal('');
  prefsError = signal('');
  closeError = signal('');
  readonly channels: NotificationChannel[] = ['EMAIL', 'TELEGRAM', 'IN_APP'];
  readonly channelLabels: Record<NotificationChannel, string> = {
    EMAIL: 'E-mail',
    TELEGRAM: 'Telegram',
    IN_APP: 'Dans l’application',
  };
  identity = this.fb.group({
    firstName: ['', [Validators.required, Validators.pattern(/\S/), Validators.maxLength(255)]],
    lastName: ['', [Validators.required, Validators.pattern(/\S/), Validators.maxLength(255)]],
    email: ['', [Validators.required, Validators.email, Validators.maxLength(255)]],
    phone: ['', Validators.maxLength(50)],
    displayName: ['', Validators.maxLength(255)],
  });
  prefs = this.fb.group({
    locale: this.fb.control<CustomerPreferences['locale']>('fr'),
    transactionalEmails: true,
    informationalEmails: false,
    EMAIL: true,
    TELEGRAM: false,
    IN_APP: false,
  });
  constructor() {
    effect(() => {
      if (this.profile.hasValue()) {
        const p = this.profile.value();
        this.identity.patchValue({
          firstName: p.firstName,
          lastName: p.lastName,
          email: p.email,
          phone: p.phone ?? '',
          displayName: p.displayName ?? '',
        });
      }
    });
    effect(() => {
      if (this.preferences.hasValue()) {
        const p = this.preferences.value();
        this.prefs.patchValue({
          locale: p.locale,
          transactionalEmails: p.transactionalEmails,
          informationalEmails: p.informationalEmails,
          EMAIL: p.channels.EMAIL,
          TELEGRAM: p.channels.TELEGRAM,
          IN_APP: p.channels.IN_APP,
        });
      }
    });
  }
  saveProfile() {
    if (this.identity.invalid || this.busy()) return;
    const { displayName, ...data } = this.identity.getRawValue();
    this.busy.set(true);
    this.profileError.set('');
    this.profileMessage.set('');
    this.api
      .update({ ...data, ...(displayName.trim() ? { displayName: displayName.trim() } : {}) })
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.busy.set(false)),
      )
      .subscribe({
        next: (p) => {
          this.profile.set(p);
          this.profileMessage.set('Profil enregistré.');
        },
        error: (e) => this.profileError.set(customerError(e)),
      });
  }
  savePreferences() {
    if (this.busy()) return;
    const { EMAIL, TELEGRAM, IN_APP, ...data } = this.prefs.getRawValue();
    this.busy.set(true);
    this.prefsError.set('');
    this.prefsMessage.set('');
    this.api
      .updatePreferences({ ...data, channels: { EMAIL, TELEGRAM, IN_APP } })
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.busy.set(false)),
      )
      .subscribe({
        next: (p) => {
          this.preferences.set(p);
          this.prefsMessage.set('Préférences enregistrées.');
        },
        error: (e) => this.prefsError.set(customerError(e)),
      });
  }
  close() {
    if (!this.confirming() || this.busy()) return;
    this.busy.set(true);
    this.closeError.set('');
    this.api
      .close()
      .pipe(
        takeUntilDestroyed(this.destroy),
        finalize(() => this.busy.set(false)),
      )
      .subscribe({
        next: () => {
          this.auth.clearSession();
          void this.router.navigate(['/catalog']);
        },
        error: (e) => this.closeError.set(customerError(e)),
      });
  }
}
