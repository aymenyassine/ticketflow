import { Component, input } from '@angular/core';

@Component({
  selector: 'app-form-error',
  standalone: true,
  template: `@if (message()) { <p class="form-error" [id]="id()" role="alert">{{ message() }}</p> }`,
  styles: `.form-error { margin: .25rem 0 0; color: #991b1b; font-size: .875rem; }`,
})
export class FormErrorComponent {
  readonly id = input.required<string>();
  readonly message = input<string>('');
}
