import { Component, input, ResourceRef } from '@angular/core';
import { LoadingStateComponent } from '../../shared/loading-state/loading-state.component';
import { customerError } from '../../core/api/customer-request';

@Component({
  selector: 'app-customer-state',
  imports: [LoadingStateComponent],
  template: `@if (source().isLoading()) {
      <app-loading-state mode="loading" title="Chargement en cours…" />
    } @else if (source().error(); as error) {
      <app-loading-state
        mode="error"
        title="Chargement impossible"
        [message]="describe(error)"
        [showRetry]="true"
        (retry)="source().reload()"
      />
    }`,
})
export class CustomerStateComponent<T> {
  readonly source = input.required<ResourceRef<T>>();
  readonly describe = customerError;
}
