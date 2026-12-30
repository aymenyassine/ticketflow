import { Component, inject, input, signal } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { TicketApiService, PersonalTicket } from '../../core/api/ticket-api.service';
import { formatEventDate } from '../../shared/availability';
import { LoadingStateComponent } from '../../shared/loading-state/loading-state.component';
import { ModalDialogComponent } from '../../shared/modal-dialog/modal-dialog.component';
import { QrCodeComponent } from '../../shared/qr-code/qr-code.component';
import { CustomerStateComponent } from './customer-state.component';

const labels: Record<PersonalTicket['status'], string> = {
  VALID: 'Valide',
  USED: 'Utilisé',
  CANCELLED: 'Annulé',
};

const statusBadges: Record<PersonalTicket['status'], string> = {
  VALID: 'tf-badge tf-badge--lime',
  USED: 'tf-badge tf-badge--muted',
  CANCELLED: 'tf-badge tf-badge--danger',
};

function personalTickets() {
  const api = inject(TicketApiService);
  return rxResource({ stream: () => api.mine() });
}

@Component({
  selector: 'app-ticket-pass-card',
  standalone: true,
  imports: [RouterLink, QrCodeComponent],
  template: `
    @let t = ticket();
    <article class="tf-boarding-pass">
      <header class="tf-boarding-pass__banner">
        <div>
          <span class="tf-kicker" style="color: #c6f46c;">TICKETFLOW · BILLET OFFICIEL</span>
          <h3>Pass #{{ t.id.slice(0, 8) }}</h3>
        </div>
        <span [class]="badges[t.status]">{{ labels[t.status] }}</span>
      </header>

      <div class="tf-boarding-pass__grid">
        <div class="tf-boarding-pass__main">
          <div class="tf-kv-grid">
            <div class="tf-kv-tile">
              <span>Identifiant du billet</span>
              <strong class="tf-mono">{{ t.id }}</strong>
            </div>
            <div class="tf-kv-tile">
              <span>Date d’émission</span>
              <strong>{{ date(t.issuedAt) }}</strong>
            </div>
            <div class="tf-kv-tile">
              <span>Réservation associée</span>
              <strong class="tf-mono">{{ t.bookingId }}</strong>
            </div>
            <div class="tf-kv-tile">
              <span>Identifiant événement</span>
              <strong class="tf-mono">{{ t.eventId || '—' }}</strong>
            </div>
          </div>

          <div class="tf-card__actions">
            @if (t.eventId) {
              <a class="tf-pill-link" [routerLink]="['/events', t.eventId]">
                Voir l’événement ↗
              </a>
            }
            <a class="tf-pill-link" [routerLink]="['/customer/payment', t.bookingId]">
              Détail commande
            </a>
          </div>
        </div>

        <div class="tf-boarding-pass__stub" style="text-align: center; align-items: center;">
          <span class="tf-kicker">SOUCHE DE CONTRÔLE</span>
          @if (t.status === 'VALID' && t.code) {
            <app-qr-code [value]="t.code" label="QR Code personnel du billet" />
            <p style="font-weight: 650; color: #191625; font-size: 0.8rem;">
              Scannez le QR code ou présentez la référence :
            </p>
            <code style="width: 100%; font-size: 0.76rem; padding: 0.6rem 0.75rem;">{{ t.code }}</code>
            <button type="button" class="btn btn--secondary btn--sm" (click)="copyCode(t.code)">
              {{ copied() ? 'Code copié ✓' : 'Copier le code' }}
            </button>
          } @else {
            <p>Ce billet n’est plus actif pour le contrôle d’entrée ({{ labels[t.status] }}).</p>
          }
        </div>
      </div>
    </article>
  `,
})
export class TicketPassCardComponent {
  readonly ticket = input.required<PersonalTicket>();
  readonly copied = signal(false);
  readonly labels = labels;
  readonly badges = statusBadges;
  readonly date = formatEventDate;

  copyCode(code: string): void {
    void navigator.clipboard?.writeText(code);
    this.copied.set(true);
    setTimeout(() => this.copied.set(false), 2000);
  }
}

@Component({
  imports: [
    RouterLink,
    CustomerStateComponent,
    LoadingStateComponent,
    ModalDialogComponent,
    TicketPassCardComponent,
  ],
  template: `
    <div class="tf-section-head">
      <div>
        <span class="tf-kicker">PASS ÉLECTRONIQUES</span>
        <h2>Mes billets</h2>
        <p class="tf-subtitle">Ouvrez votre billet directement en fenêtre rapide pour afficher le QR Code.</p>
      </div>
      <button
        class="btn btn--secondary"
        (click)="tickets.reload()"
        [disabled]="tickets.isLoading()"
      >
        Actualiser
      </button>
    </div>

    <app-customer-state [source]="tickets" />

    @if (tickets.hasValue()) {
      @if (tickets.value().length > 0) {
        <div class="tf-card-grid">
          @for (t of tickets.value(); track t.id) {
            <article class="tf-ticket-stub">
              <div class="tf-ticket-stub__head">
                <div>
                  <span class="tf-kicker" style="color: #c6f46c; margin: 0;">TICKETFLOW PASS</span>
                  <h3>Billet #{{ t.id.slice(0, 8) }}</h3>
                </div>
                <span [class]="badges[t.status]">{{ labels[t.status] }}</span>
              </div>

              <div class="tf-ticket-stub__perforation" aria-hidden="true"></div>

              <div class="tf-ticket-stub__body">
                <div class="tf-kv-grid">
                  <div class="tf-kv-tile">
                    <span>Émis le</span>
                    <strong>{{ date(t.issuedAt) }}</strong>
                  </div>
                  <div class="tf-kv-tile">
                    <span>Réservation</span>
                    <strong class="tf-mono" [title]="t.bookingId">#{{ t.bookingId.slice(0, 8) }}</strong>
                  </div>
                </div>

                <div class="tf-card__actions">
                  <button
                    type="button"
                    class="tf-pill-link tf-pill-link--dark"
                    style="cursor: pointer;"
                    (click)="modalTicket.set(t)"
                  >
                    Ouvrir le billet (QR)
                  </button>
                  @if (t.eventId) {
                    <a class="tf-pill-link" [routerLink]="['/events', t.eventId]">
                      Fiche événement
                    </a>
                  }
                </div>
              </div>
            </article>
          }
        </div>
      } @else {
        <app-loading-state
          mode="empty"
          title="Aucun billet émis"
          message="Après confirmation de votre réservation, actualisez cette page."
        />
      }
    }

    @if (modalTicket(); as activeTicket) {
      <app-modal-dialog
        kicker="CONTRÔLE D’ACCÈS"
        [title]="'Mon billet #' + activeTicket.id.slice(0, 8)"
        [wide]="true"
        (closed)="modalTicket.set(null)"
      >
        <app-ticket-pass-card [ticket]="activeTicket" />
      </app-modal-dialog>
    }
  `,
})
export class TicketListComponent {
  tickets = personalTickets();
  modalTicket = signal<PersonalTicket | null>(null);
  labels = labels;
  badges = statusBadges;
  date = formatEventDate;
}

@Component({
  imports: [RouterLink, CustomerStateComponent, TicketPassCardComponent],
  template: `
    <div class="tf-section-head">
      <div>
        <span class="tf-kicker">CONTRÔLE D’ACCÈS</span>
        <h2>Mon billet</h2>
      </div>
      <a class="btn btn--secondary btn--sm" routerLink="/customer/tickets">← Retour à mes billets</a>
    </div>

    <app-customer-state [source]="tickets" />

    @if (tickets.hasValue()) {
      @if (selected(); as t) {
        <app-ticket-pass-card [ticket]="t" />
      } @else {
        <div class="tf-card tf-card--accent-danger">
          <p role="alert">Billet introuvable ou accès refusé.</p>
        </div>
      }
    }
  `,
})
export class TicketDetailComponent {
  id = input.required<string>();
  tickets = personalTickets();
  selected() {
    return this.tickets.value()?.find((t) => t.id === this.id());
  }
}
