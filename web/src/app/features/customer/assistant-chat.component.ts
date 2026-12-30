import { Component, DestroyRef, inject, input, output, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { finalize } from 'rxjs';

import { AssistantApiService } from '../../core/api/assistant-api.service';
import { isApiError } from '../../core/api/event-api.service';
import { formatEventDate } from '../../shared/availability';

interface ChatTurn {
  readonly id: string;
  readonly role: 'USER' | 'ASSISTANT';
  readonly text: string;
  readonly toolName: string | null;
  readonly timestamp: string;
}

const SESSION_STORAGE_KEY = 'ticketflow.assistant.sessionId';

@Component({
  selector: 'app-assistant-chat',
  standalone: true,
  imports: [ReactiveFormsModule],
  template: `
    <section class="assistant-page" [class.assistant-page--compact]="compact()" aria-labelledby="assistant-heading">
      <div class="assistant-head">
        <div>
          <span class="assistant-kicker">TICKETFLOW · ASSISTANT CONVERSATIONNEL IA</span>
          <h2 id="assistant-heading">Assistant TicketFlow</h2>
          @if (!compact()) {
            <p>Posez vos questions sur les événements publics, vos réservations ou le statut de vos billets.</p>
          }
        </div>
        <div class="assistant-head__actions">
          <button
            type="button"
            class="btn btn--secondary btn--sm"
            data-testid="assistant-reset-btn"
            [disabled]="sending()"
            (click)="resetConversation()"
          >
            Nouvelle conversation
          </button>
          @if (compact()) {
            <button
              type="button"
              class="btn btn--secondary btn--sm"
              aria-label="Fermer l’assistant"
              (click)="closed.emit()"
            >
              ✕
            </button>
          }
        </div>
      </div>

      <div class="quick-prompts" aria-label="Suggestions rapides">
        @for (prompt of suggestions; track prompt) {
          <button type="button" class="prompt-chip" [disabled]="sending()" (click)="sendQuickPrompt(prompt)">
            {{ prompt }}
          </button>
        }
      </div>

      <div class="chat-feed" [class.chat-feed--compact]="compact()" role="log" aria-live="polite">
        @if (messages().length === 0) {
          <div class="chat-empty-card">
            <strong>Votre assistant personnel est prêt</strong>
            <p>
              Connecté aux outils MCP TicketFlow (catalogue d’événements et suivi de vos réservations). Sélectionnez
              une suggestion ci-dessus ou écrivez votre demande.
            </p>
          </div>
        } @else {
          @for (msg of messages(); track msg.id) {
            <article [class]="'chat-card chat-card--' + msg.role.toLowerCase()">
              <div class="chat-card__meta">
                <span class="chat-author">{{ msg.role === 'USER' ? 'Vous' : 'Assistant TicketFlow' }}</span>
                <div class="chat-tags">
                  @if (msg.toolName) {
                    <span class="tool-badge">Outil MCP · {{ msg.toolName }}</span>
                  }
                  <small>{{ formatDate(msg.timestamp) }}</small>
                </div>
              </div>
              <p class="chat-card__body">{{ msg.text }}</p>
            </article>
          }
        }
        @if (sending()) {
          <article class="chat-card chat-card--assistant chat-card--typing">
            <span class="chat-author">Assistant TicketFlow</span>
            <p class="chat-card__body">Analyse de votre demande en cours…</p>
          </article>
        }
      </div>

      @if (errorMessage()) {
        <p class="chat-error" role="alert">{{ errorMessage() }}</p>
      }

      <form [formGroup]="chatForm" (ngSubmit)="submitMessage()" class="chat-composer">
        <input
          formControlName="message"
          placeholder="Ex. Quels sont les prochains concerts disponibles ?"
          maxlength="1000"
          data-testid="assistant-chat-input"
          autocomplete="off"
        />
        <button
          type="submit"
          class="btn chat-send-btn"
          data-testid="assistant-chat-send"
          [disabled]="sending() || chatForm.invalid"
        >
          {{ sending() ? 'Envoi…' : 'Envoyer' }}
        </button>
      </form>
    </section>
  `,
  styles: `
    .assistant-page {
      display: grid; gap: 1rem; padding: 1.2rem; border-radius: 1.25rem;
      background: #14111d; border: 1px solid rgb(255 255 255 / 0.12); color: #f5f2ff;
    }
    .assistant-page--compact {
      padding: 0.95rem; gap: 0.75rem;
      box-shadow: 0 24px 64px rgb(0 0 0 / 0.5);
    }
    .assistant-head {
      display: flex; justify-content: space-between; align-items: flex-start; gap: 0.75rem; flex-wrap: wrap;
      padding: 1rem 1.15rem; border-radius: 1rem; background: #1d182b;
      border: 1px solid rgb(255 255 255 / 0.1);
    }
    .assistant-head__actions { display: flex; gap: 0.45rem; align-items: center; }
    .assistant-kicker {
      display: block; font-size: 0.7rem; font-weight: 800; letter-spacing: 0.12em;
      text-transform: uppercase; color: #c6f46c; margin-bottom: 0.25rem;
    }
    .assistant-head h2 { margin: 0; font-size: 1.2rem; color: #fff; }
    .assistant-head p { margin: 0.3rem 0 0; font-size: 0.86rem; color: #c9c1df; }
    .quick-prompts { display: flex; gap: 0.5rem; flex-wrap: wrap; }
    .prompt-chip {
      padding: 0.45rem 0.85rem; border-radius: 999px; font: inherit; font-size: 0.78rem; cursor: pointer;
      background: #231d35; border: 1px solid rgb(198 244 108 / 0.28); color: #f3efff;
    }
    .prompt-chip:hover:not(:disabled) { border-color: #c6f46c; color: #c6f46c; background: #2c2442; }
    .chat-feed { display: grid; gap: 0.75rem; }
    .chat-feed--compact { max-height: 310px; overflow-y: auto; padding-right: 0.2rem; }
    .chat-empty-card {
      padding: 1.25rem; border-radius: 1rem; text-align: center;
      background: #1d182b; border: 1px dashed rgb(255 255 255 / 0.22); color: #cfc7e6;
    }
    .chat-empty-card strong { display: block; color: #fff; margin-bottom: 0.3rem; }
    .chat-empty-card p { margin: 0; font-size: 0.85rem; color: #c9c1df; }
    .chat-card {
      padding: 0.9rem 1.05rem; border-radius: 1rem; display: grid; gap: 0.4rem;
      border: 1px solid rgb(255 255 255 / 0.1);
    }
    .chat-card--user {
      background: linear-gradient(135deg, rgb(96 52 220 / 0.35), rgb(96 52 220 / 0.2));
      border-color: rgb(146 112 244 / 0.45);
    }
    .chat-card--assistant { background: #1d182b; border-left: 3px solid #c6f46c; }
    .chat-card--typing { opacity: 0.8; }
    .chat-card__meta { display: flex; justify-content: space-between; align-items: center; gap: 0.5rem; flex-wrap: wrap; }
    .chat-author { font-size: 0.75rem; font-weight: 800; text-transform: uppercase; letter-spacing: 0.08em; color: #c6f46c; }
    .chat-card--user .chat-author { color: #d8c8ff; }
    .chat-tags { display: flex; align-items: center; gap: 0.5rem; }
    .chat-tags small { color: #b7aed1; font-size: 0.74rem; }
    .tool-badge {
      padding: 0.16rem 0.55rem; border-radius: 999px; font-size: 0.7rem; font-weight: 700;
      background: rgb(198 244 108 / 0.16); color: #c6f46c;
    }
    .chat-card__body { margin: 0; white-space: pre-wrap; line-height: 1.5; color: #f5f2ff; font-size: 0.9rem; }
    .chat-error {
      margin: 0; padding: 0.7rem 0.95rem; border-radius: 0.8rem;
      background: rgb(239 68 68 / 0.16); border: 1px solid rgb(248 113 113 / 0.4); color: #fecaca; font-size: 0.85rem;
    }
    .chat-composer { display: flex; gap: 0.6rem; }
    .chat-composer input {
      flex: 1; padding: 0.72rem 0.95rem; border-radius: 999px;
      border: 1px solid rgb(255 255 255 / 0.22); background: #1d182b; color: #fff; font: inherit;
    }
    .chat-composer input::placeholder { color: #a89fc4; }
    .chat-composer input:focus { outline: none; border-color: #c6f46c; }
    .chat-send-btn {
      background: #c6f46c; color: #151b08; border: none; font-weight: 800;
      padding: 0.72rem 1.2rem; border-radius: 999px; cursor: pointer;
    }
    .chat-send-btn:disabled { opacity: 0.55; cursor: not-allowed; }
  `,
})
export class AssistantChatComponent {
  readonly compact = input(false);
  readonly closed = output<void>();
  private readonly assistantApi = inject(AssistantApiService);
  private readonly fb = inject(FormBuilder);
  private readonly destroyRef = inject(DestroyRef);

  readonly suggestions = [
    'Quels événements sont disponibles au catalogue ?',
    ' Affiche mes réservations en cours',
    'Comment récupérer mon billet QR ?',
  ];

  readonly sessionId = signal<string>(this.readOrCreateSession());
  readonly messages = signal<readonly ChatTurn[]>([]);
  readonly sending = signal(false);
  readonly errorMessage = signal('');

  readonly chatForm = this.fb.nonNullable.group({
    message: ['', [Validators.required, Validators.maxLength(1000)]],
  });

  readonly formatDate = formatEventDate;

  sendQuickPrompt(prompt: string): void {
    this.chatForm.controls.message.setValue(prompt.trim());
    this.submitMessage();
  }

  submitMessage(): void {
    if (this.chatForm.invalid || this.sending()) return;
    const text = this.chatForm.controls.message.value.trim();
    if (!text) return;

    this.errorMessage.set('');
    this.messages.update((list) => [
      ...list,
      {
        id: crypto.randomUUID(),
        role: 'USER',
        text,
        toolName: null,
        timestamp: new Date().toISOString(),
      },
    ]);
    this.chatForm.reset({ message: '' });
    this.sending.set(true);

    this.assistantApi
      .chat({ message: text, sessionId: this.sessionId() })
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.sending.set(false)),
      )
      .subscribe({
        next: (res) => {
          if (res.sessionId) {
            this.persistSession(res.sessionId);
          }
          this.messages.update((list) => [
            ...list,
            {
              id: crypto.randomUUID(),
              role: 'ASSISTANT',
              text: res.reply,
              toolName: res.toolUsed ? res.toolName : null,
              timestamp: res.generatedAt || new Date().toISOString(),
            },
          ]);
        },
        error: (err: unknown) => {
          this.errorMessage.set(
            isApiError(err) ? err.detail : 'L’assistant est momentanément indisponible.',
          );
        },
      });
  }

  resetConversation(): void {
    const current = this.sessionId();
    this.sending.set(true);
    this.errorMessage.set('');
    this.assistantApi
      .resetSession(current)
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.sending.set(false)),
      )
      .subscribe({
        next: () => {
          this.messages.set([]);
          this.persistSession(crypto.randomUUID());
        },
        error: () => {
          this.messages.set([]);
          this.persistSession(crypto.randomUUID());
        },
      });
  }

  private readOrCreateSession(): string {
    try {
      const existing = sessionStorage.getItem(SESSION_STORAGE_KEY);
      if (existing) return existing;
    } catch {
      // Ignore storage errors
    }
    const fresh = crypto.randomUUID();
    try {
      sessionStorage.setItem(SESSION_STORAGE_KEY, fresh);
    } catch {
      // Ignore storage errors
    }
    return fresh;
  }

  private persistSession(id: string): void {
    this.sessionId.set(id);
    try {
      sessionStorage.setItem(SESSION_STORAGE_KEY, id);
    } catch {
      // Ignore storage errors
    }
  }
}
