import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { CustomerSettingsComponent } from './customer-settings.component';
import {
  PaymentsComponent,
  PaymentDetailComponent,
  NotificationsComponent,
} from './customer-activity.component';

const base = '/customer-service/api/v1/customers/me';
const profile = {
  id: 1,
  firstName: 'A',
  lastName: 'B',
  email: 'a@example.com',
  phone: null,
  displayName: null,
  status: 'ACTIVE',
};
const prefs = {
  locale: 'fr',
  transactionalEmails: true,
  informationalEmails: false,
  channels: { EMAIL: true, TELEGRAM: false, IN_APP: true },
};

describe('Customer account integration', () => {
  let http: HttpTestingController;
  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [
        CustomerSettingsComponent,
        PaymentsComponent,
        PaymentDetailComponent,
        NotificationsComponent,
      ],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    http = TestBed.inject(HttpTestingController);
  });
  afterEach(() => http.verify());

  it('saves profile and preferences using the customer contract', async () => {
    const fixture = TestBed.createComponent(CustomerSettingsComponent);
    fixture.detectChanges();
    http.expectOne(base).flush(profile);
    http.expectOne(base + '/preferences').flush(prefs);
    await fixture.whenStable();
    fixture.detectChanges();
    const component = fixture.componentInstance;
    component.identity.controls.firstName.setValue('Nadia');
    component.saveProfile();
    const update = http.expectOne(base);
    expect(update.request.method).toBe('PATCH');
    expect(update.request.body.firstName).toBe('Nadia');
    update.flush({ ...profile, firstName: 'Nadia' });
    component.prefs.controls.TELEGRAM.setValue(true);
    component.savePreferences();
    const save = http.expectOne(base + '/preferences');
    expect(save.request.method).toBe('PUT');
    expect(save.request.body.channels.TELEGRAM).toBe(true);
    save.flush({ ...prefs, channels: { ...prefs.channels, TELEGRAM: true } });
  });

  it('requires confirmation before closing and reports a conflict', async () => {
    const fixture = TestBed.createComponent(CustomerSettingsComponent);
    fixture.detectChanges();
    http.expectOne(base).flush(profile);
    http.expectOne(base + '/preferences').flush(prefs);
    await fixture.whenStable();
    fixture.detectChanges();
    const component = fixture.componentInstance;
    component.close();
    http.expectNone((req) => req.method === 'DELETE');
    component.confirming.set(true);
    component.close();
    const close = http.expectOne(base);
    expect(close.request.method).toBe('DELETE');
    close.flush({}, { status: 409, statusText: 'Conflict' });
    expect(component.closeError()).toBeTruthy();
    expect(component.busy()).toBe(false);
  });

  it('loads payment detail and displays notification service failures', async () => {
    const detail = TestBed.createComponent(PaymentDetailComponent);
    detail.componentRef.setInput('id', 'payment-id');
    detail.detectChanges();
    http.expectOne('/payment-service/api/v1/payments/attempts/payment-id').flush({
      id: 'payment-id',
      bookingId: 'booking-id',
      amount: 10,
      currency: 'MAD',
      status: 'SUCCEEDED',
      createdAt: '2026-01-01T00:00:00Z',
      updatedAt: '2026-01-01T00:00:00Z',
    });
    const notifications = TestBed.createComponent(NotificationsComponent);
    notifications.detectChanges();
    http
      .expectOne('/notification-service/api/v1/notifications/me')
      .flush({}, { status: 403, statusText: 'Forbidden' });
    await notifications.whenStable();
    notifications.detectChanges();
    expect(notifications.nativeElement.textContent).toContain('Chargement impossible');
  });
});
