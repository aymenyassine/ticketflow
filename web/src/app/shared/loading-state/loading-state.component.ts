import { Component, input, output } from '@angular/core';

export type LoadingStateMode = 'loading' | 'empty' | 'error';

@Component({
  selector: 'app-loading-state',
  standalone: true,
  template: `
    @if (mode() === 'loading') {
      <section class="state-box state-box--loading" role="status" aria-live="polite" aria-busy="true">
        <span class="state-spinner" aria-hidden="true"></span>
        <div class="state-copy">
          @if (title()) {
            <h2 class="state-title">{{ title() }}</h2>
          }
          <p class="state-message">{{ message() || 'Chargement en cours...' }}</p>
        </div>
      </section>
    } @else if (mode() === 'error') {
      <section class="state-box state-box--error" role="alert">
        <div class="state-copy">
          <h2 class="state-title">{{ title() || 'Une erreur est survenue' }}</h2>
          <p class="state-message">{{ message() || 'Impossible de charger les données demandées.' }}</p>
        </div>
        @if (showRetry()) {
          <button type="button" class="btn btn--secondary" (click)="retry.emit()">
            {{ retryLabel() }}
          </button>
        }
      </section>
    } @else {
      <section class="state-box state-box--empty" role="status" aria-live="polite">
        <div class="state-copy">
          <h2 class="state-title">{{ title() || 'Aucun résultat' }}</h2>
          <p class="state-message">{{ message() || 'Aucun élément ne correspond à vos critères.' }}</p>
        </div>
        @if (showRetry()) {
          <button type="button" class="btn btn--secondary" (click)="retry.emit()">
            {{ retryLabel() }}
          </button>
        }
      </section>
    }
  `,
  styles: `
    .state-box {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: 1rem;
      padding: 1.5rem;
      border-radius: var(--tf-radius-md, 16px);
      border: 1px solid var(--tf-border-gold, rgba(212, 175, 55, 0.24));
      background: var(--tf-surface, #121218);
      box-shadow: 0 16px 36px rgba(0, 0, 0, 0.4);
    }

    .state-box--loading {
      justify-content: flex-start;
    }

    .state-box--error {
      border-color: rgba(248, 113, 113, 0.42);
      background: rgba(239, 68, 68, 0.1);
    }

    .state-box--empty {
      background: rgba(18, 18, 24, 0.72);
    }

    .state-spinner {
      width: 1.5rem;
      height: 1.5rem;
      border-radius: 50%;
      border: 3px solid rgba(212, 175, 55, 0.22);
      border-top-color: var(--tf-gold-light, #f3d98b);
      animation: spin 0.8s linear infinite;
      flex-shrink: 0;
    }

    .state-copy {
      display: grid;
      gap: 0.25rem;
    }

    .state-title {
      margin: 0;
      font-family: var(--tf-font-serif, Georgia, serif);
      font-size: 1.25rem;
      font-weight: 600;
      color: var(--tf-text, #f6f2e9);
    }

    .state-message {
      margin: 0;
      color: var(--tf-text-muted, #a69e8e);
      font-size: 0.95rem;
    }

    @keyframes spin {
      to {
        transform: rotate(360deg);
      }
    }
  `,
})
export class LoadingStateComponent {
  readonly mode = input.required<LoadingStateMode>();
  readonly title = input<string>('');
  readonly message = input<string>('');
  readonly retryLabel = input<string>('Réessayer');
  readonly showRetry = input<boolean>(false);
  readonly retry = output<void>();
}
