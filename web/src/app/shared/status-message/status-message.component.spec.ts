import { TestBed } from '@angular/core/testing';
import { StatusMessageComponent } from './status-message.component';

describe('StatusMessageComponent', () => {
  it.each(['loading', 'empty', 'error', 'success'] as const)('exposes %s as an announced state', async (mode) => {
    const fixture = TestBed.createComponent(StatusMessageComponent);
    fixture.componentRef.setInput('mode', mode);
    fixture.componentRef.setInput('title', 'État');
    fixture.componentRef.setInput('message', 'Message');
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[aria-live="polite"]')).toBeTruthy();
  });
});
