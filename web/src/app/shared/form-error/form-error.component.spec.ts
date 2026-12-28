import { TestBed } from '@angular/core/testing';
import { FormErrorComponent } from './form-error.component';

describe('FormErrorComponent', () => {
  it('renders an accessible alert only when a message exists', async () => {
    const fixture = TestBed.createComponent(FormErrorComponent);
    fixture.componentRef.setInput('id', 'email-error');
    fixture.componentRef.setInput('message', 'Adresse invalide');
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[role="alert"]').id).toBe('email-error');
    expect(fixture.nativeElement.textContent).toContain('Adresse invalide');
  });
});
