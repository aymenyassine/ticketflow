import { Component, input } from '@angular/core';

export type StatusMessageMode = 'loading' | 'empty' | 'error' | 'success';

@Component({
  selector: 'app-status-message',
  standalone: true,
  template: `<section class="status-message" [class]="'status-message status-message--' + mode()" [attr.role]="mode() === 'error' ? 'alert' : 'status'" aria-live="polite">
    <strong>{{ title() }}</strong><span>{{ message() }}</span>
  </section>`,
  styles: `
    .status-message {
      display: grid;
      gap: 0.3rem;
      padding: 1rem 1.2rem;
      border: 1px solid var(--tf-border-gold, rgba(212, 175, 55, 0.24));
      border-radius: var(--tf-radius-md, 16px);
      background: var(--tf-surface, #121218);
      color: var(--tf-text, #f6f2e9);
    }
    .status-message--error {
      border-color: rgba(248, 113, 113, 0.42);
      background: rgba(239, 68, 68, 0.12);
    }
    .status-message--success {
      border-color: rgba(52, 211, 153, 0.42);
      background: rgba(16, 185, 129, 0.12);
    }
    .status-message strong {
      font-family: var(--tf-font-serif, Georgia, serif);
      font-size: 1.08rem;
      color: var(--tf-text, #f6f2e9);
    }
    .status-message span {
      color: var(--tf-text-muted, #a69e8e);
      font-size: 0.94rem;
    }
  `,
})
export class StatusMessageComponent {
  readonly mode = input.required<StatusMessageMode>();
  readonly title = input.required<string>();
  readonly message = input.required<string>();
}
