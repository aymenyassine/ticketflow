import { Component, HostListener, input, output } from '@angular/core';

@Component({
  selector: 'app-modal-dialog',
  standalone: true,
  template: `
    <div class="tf-modal-backdrop" (click)="onBackdropClick($event)">
      <div
        class="tf-modal-card"
        [class.tf-modal-card--wide]="wide()"
        role="dialog"
        aria-modal="true"
        [attr.aria-label]="title()"
      >
        <header class="tf-modal-head">
          <div>
            @if (kicker()) {
              <span class="tf-modal-kicker">{{ kicker() }}</span>
            }
            <h2 class="tf-modal-title">{{ title() }}</h2>
          </div>
          <button
            type="button"
            class="tf-modal-close"
            (click)="closed.emit()"
            aria-label="Fermer la fenêtre"
          >
            ✕ Fermer
          </button>
        </header>
        <div class="tf-modal-body">
          <ng-content />
        </div>
      </div>
    </div>
  `,
  styles: `
    .tf-modal-backdrop {
      position: fixed;
      inset: 0;
      z-index: 60;
      background: rgba(14, 11, 24, 0.68);
      backdrop-filter: blur(6px);
      display: grid;
      place-items: center;
      padding: 1rem;
      overflow-y: auto;
      animation: tfFadeIn 0.16s ease-out;
    }

    .tf-modal-card {
      width: min(100%, 40rem);
      max-height: calc(100vh - 2.5rem);
      display: flex;
      flex-direction: column;
      background: #ffffff;
      border: 1px solid #dcd5ec;
      border-radius: 1.35rem;
      box-shadow: 0 26px 64px rgba(10, 7, 19, 0.36);
      overflow: hidden;
      animation: tfSlideUp 0.18s ease-out;
    }

    .tf-modal-card--wide {
      width: min(100%, 52rem);
    }

    .tf-modal-head {
      padding: 1.1rem 1.35rem;
      background: linear-gradient(120deg, #14111d 0%, #2f1d5c 100%);
      color: #ffffff;
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: 0.85rem;
      flex: none;
    }

    .tf-modal-kicker {
      display: block;
      font-size: 0.68rem;
      font-weight: 800;
      letter-spacing: 0.13em;
      text-transform: uppercase;
      color: #c6f46c;
      margin-bottom: 0.15rem;
    }

    .tf-modal-title {
      margin: 0;
      font-size: 1.2rem;
      color: #ffffff;
      letter-spacing: -0.02em;
    }

    .tf-modal-close {
      min-height: 2.25rem;
      padding: 0.38rem 0.85rem;
      border-radius: 999px;
      border: 1px solid rgba(255, 255, 255, 0.24);
      background: rgba(255, 255, 255, 0.1);
      color: #ffffff;
      font: inherit;
      font-size: 0.8rem;
      font-weight: 750;
      cursor: pointer;
      transition: background 0.15s ease, border-color 0.15s ease;
    }

    .tf-modal-close:hover {
      background: #c6f46c;
      border-color: #c6f46c;
      color: #14111d;
    }

    .tf-modal-body {
      padding: 1.35rem;
      overflow-y: auto;
    }

    @keyframes tfFadeIn {
      from { opacity: 0; }
      to { opacity: 1; }
    }

    @keyframes tfSlideUp {
      from { opacity: 0; transform: translateY(10px) scale(0.98); }
      to { opacity: 1; transform: translateY(0) scale(1); }
    }
  `,
})
export class ModalDialogComponent {
  readonly title = input.required<string>();
  readonly kicker = input<string>('');
  readonly wide = input<boolean>(false);
  readonly closed = output<void>();

  @HostListener('document:keydown.escape')
  onEscape(): void {
    this.closed.emit();
  }

  onBackdropClick(event: MouseEvent): void {
    if (event.target === event.currentTarget) {
      this.closed.emit();
    }
  }
}
