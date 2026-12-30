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
  template: `
    <div class="tf-section-head">
      <div>
        <span class="tf-kicker">CONFIGURATION</span>
        <h2>Paramètres du compte</h2>
        <p class="tf-subtitle">Mettez à jour vos coordonnées et vos préférences de réception des billets.</p>
      </div>
    </div>

    <app-customer-state [source]="profile" />

    @if (profile.hasValue()) {
      <div class="tf-split-grid">
        <form [formGroup]="identity" (ngSubmit)="saveProfile()" class="tf-card tf-card--accent-violet">
          <div class="tf-card__body">
            <div>
              <span class="tf-kicker">IDENTITÉ</span>
              <h3>Informations personnelles</h3>
            </div>

            <div class="tf-form-row">
              <label>Prénom
                <input formControlName="firstName" autocomplete="given-name" maxlength="255" required />
              </label>
              <label>Nom
                <input formControlName="lastName" autocomplete="family-name" maxlength="255" required />
              </label>
            </div>

            <label>E-mail (envoi des billets PDF)
              <input type="email" formControlName="email" autocomplete="email" maxlength="255" required />
            </label>

            <div class="tf-form-row">
              <label>Téléphone
                <input type="tel" formControlName="phone" autocomplete="tel" maxlength="50" />
              </label>
              <label>Nom affiché
                <input formControlName="displayName" maxlength="255" />
              </label>
            </div>
          </div>

          <div class="tf-card__actions">
            <button class="btn btn--primary btn--sm" [disabled]="identity.invalid || busy()">
              Enregistrer le profil
            </button>
            @if (profileMessage()) {
              <span class="tf-badge tf-badge--success" role="status">{{ profileMessage() }}</span>
            }
            @if (profileError()) {
              <p role="alert">{{ profileError() }}</p>
            }
          </div>
        </form>

        <div class="tf-stack">
          <app-customer-state [source]="preferences" />

          @if (preferences.hasValue()) {
            <form [formGroup]="prefs" (ngSubmit)="savePreferences()" class="tf-card tf-card--accent-teal">
              <div class="tf-card__body">
                <div>
                  <span class="tf-kicker">ALERTES & BILLETS</span>
                  <h3>Préférences de notification</h3>
                </div>

                <label>Langue des notifications
                  <select formControlName="locale">
                    <option value="fr">Français</option>
                    <option value="en">English</option>
                    <option value="ar">العربية</option>
                  </select>
                </label>

                <div class="pref-tiles">
                  <label class="pref-tile">
                    <input type="checkbox" formControlName="transactionalEmails" />
                    <div>
                      <strong>E-mails transactionnels</strong>
                      <small>Billets PDF, confirmations et reçus</small>
                    </div>
                  </label>
                  <label class="pref-tile">
                    <input type="checkbox" formControlName="informationalEmails" />
                    <div>
                      <strong>E-mails d’information</strong>
                      <small>Rappels et actualités des événements</small>
                    </div>
                  </label>
                </div>

                <fieldset class="channels-fieldset">
                  <legend class="tf-kicker">CANAUX ACTIFS</legend>
                  <div class="channels-grid">
                    @for (channel of channels; track channel) {
                      <label class="channel-chip">
                        <input type="checkbox" [formControlName]="channel" />
                        <span>{{ channelLabels[channel] }}</span>
                      </label>
                    }
                  </div>
                </fieldset>
              </div>

              <div class="tf-card__actions">
                <button class="btn btn--primary btn--sm" [disabled]="busy()">
                  Enregistrer les préférences
                </button>
                @if (prefsMessage()) {
                  <span class="tf-badge tf-badge--success" role="status">{{ prefsMessage() }}</span>
                }
                @if (prefsError()) {
                  <p role="alert">{{ prefsError() }}</p>
                }
              </div>
            </form>
          }

          <section class="tf-card tf-card--accent-danger">
            <div class="tf-card__body">
              <div>
                <span class="tf-kicker" style="color: #dc2626;">ZONE SENSIBLE</span>
                <h3>Fermer mon compte</h3>
              </div>
              <p>Les réservations actives peuvent empêcher cette opération.</p>

              @if (!confirming()) {
                <div>
                  <button
                    type="button"
                    class="btn btn--secondary btn--sm"
                    [disabled]="busy()"
                    (click)="confirming.set(true)"
                  >
                    Fermer mon compte
                  </button>
                </div>
              } @else {
                <p style="font-weight: 700; color: #991b1b;">Confirmez-vous la fermeture de votre compte ?</p>
                <div class="tf-card__actions" style="border-top: 0; padding-top: 0;">
                  <button type="button" class="btn btn--primary btn--sm" [disabled]="busy()" (click)="close()">
                    Confirmer la fermeture
                  </button>
                  <button
                    type="button"
                    class="btn btn--secondary btn--sm"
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
            </div>
          </section>
        </div>
      </div>
    }
  `,
  styles: [
    `
      .pref-tiles {
        display: grid;
        gap: 0.55rem;
      }
      .pref-tile {
        display: flex;
        align-items: flex-start;
        gap: 0.7rem;
        padding: 0.65rem 0.8rem;
        margin: 0;
        border-radius: 0.8rem;
        background: #f7f5fc;
        border: 1px solid #e6e0f3;
        cursor: pointer;
      }
      .pref-tile input {
        width: 1.1rem;
        height: 1.1rem;
        min-height: 1.1rem;
        margin-top: 0.15rem;
        accent-color: #6034dc;
      }
      .pref-tile strong {
        display: block;
        font-size: 0.86rem;
      }
      .pref-tile small {
        display: block;
        font-weight: 450;
      }
      .channels-fieldset {
        border: 0;
        padding: 0;
        margin: 0.25rem 0 0;
      }
      .channels-grid {
        display: grid;
        grid-template-columns: repeat(3, minmax(0, 1fr));
        gap: 0.5rem;
        margin-top: 0.35rem;
      }
      .channel-chip {
        display: flex;
        align-items: center;
        gap: 0.45rem;
        padding: 0.55rem 0.65rem;
        margin: 0;
        border-radius: 0.75rem;
        background: #f7f5fc;
        border: 1px solid #e4def0;
        font-size: 0.82rem;
        cursor: pointer;
      }
      .channel-chip input {
        width: 1rem;
        height: 1rem;
        min-height: 1rem;
        accent-color: #6034dc;
      }
      @media (max-width: 560px) {
        .channels-grid {
          grid-template-columns: minmax(0, 1fr);
        }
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
    IN_APP: 'Application',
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
