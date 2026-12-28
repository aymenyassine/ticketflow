import { Component, input } from '@angular/core';

export type StatusMessageMode = 'loading' | 'empty' | 'error' | 'success';

@Component({
  selector: 'app-status-message',
  standalone: true,
  template: `<section class="status-message" [class]="'status-message status-message--' + mode()" [attr.role]="mode() === 'error' ? 'alert' : 'status'" aria-live="polite">
    <strong>{{ title() }}</strong><span>{{ message() }}</span>
  </section>`,
  styles: `.status-message { display:grid; gap:.25rem; padding:1rem; border:1px solid var(--border-color); border-radius:.5rem; background:var(--surface-card); } .status-message--error { border-color:#f3b8b8; background:#fff5f5; } .status-message--success { border-color:#86efac; background:#f0fdf4; } .status-message span { color:var(--text-secondary); }`,
})
export class StatusMessageComponent {
  readonly mode = input.required<StatusMessageMode>();
  readonly title = input.required<string>();
  readonly message = input.required<string>();
}
