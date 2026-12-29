import { Component, input } from '@angular/core';

@Component({
  selector: 'app-form-error',
  standalone: true,
  template: `@if (message()) { <p class="form-error" [id]="id()" role="alert">{{ message() }}</p> }`,
  styles: `.form-error { margin: .3rem 0 0; color: #fca5a5; font-size: .875rem; font-weight: 500; }`,
})
export class FormErrorComponent {
  readonly id = input.required<string>();
  readonly message = input<string>('');
}
