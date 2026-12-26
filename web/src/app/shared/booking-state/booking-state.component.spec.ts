import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  type TestRequest,
} from '@angular/common/http/testing';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { vi } from 'vitest';

import { routes } from '../../app.routes';
import { type BookingHoldResponse } from '../../core/api/booking-api.service';
import { authGuard } from '../../core/auth/auth.guard';
import { BookingStateComponent } from './booking-state.component';

const BOOKING_ID = '11111111-1111-4111-8111-111111111111';
const OTHER_ID = '22222222-2222-4222-8222-222222222222';
const BASE_URL = '/booking-service/api/v1/bookings';

function hold(overrides: Partial<BookingHoldResponse> = {}): BookingHoldResponse {
  return {
    bookingId: BOOKING_ID,
    status: 'PENDING',
    holdState: 'HELD',
    expiresAt: '2026-12-25T10:15:00Z',
    payable: true,
    serverTime: '2026-12-25T10:02:00Z',
    ...overrides,
  };
}

describe('BookingStateComponent', () => {
  let fixture: ComponentFixture<BookingStateComponent>;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    // Horloge du navigateur volontairement décalée de celle du serveur.
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'Date'] });
    vi.setSystemTime(new Date('2027-03-01T00:00:00Z'));
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    httpMock = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(BookingStateComponent);
    fixture.componentRef.setInput('id', BOOKING_ID);
    fixture.detectChanges();
  });

  afterEach(() => {
    httpMock.verify();
    fixture.destroy();
    vi.useRealTimers();
  });

  const host = (): HTMLElement => fixture.nativeElement as HTMLElement;
  const text = (): string => host().textContent ?? '';
  const button = (testId: string): HTMLButtonElement | null =>
    host().querySelector<HTMLButtonElement>(`[data-testid="${testId}"]`);
  const holdRequest = (id = BOOKING_ID): TestRequest => httpMock.expectOne(`${BASE_URL}/${id}/hold`);
  const cancelRequest = (): TestRequest => httpMock.expectOne(`${BASE_URL}/${BOOKING_ID}/cancel`);

  function respond(overrides: Partial<BookingHoldResponse> = {}): void {
    holdRequest().flush(hold(overrides));
    fixture.detectChanges();
  }

  it('should show loading then the pending payment state', () => {
    expect(host().querySelector('[aria-busy="true"]')).not.toBeNull();
    respond();
    expect(host().querySelector('[role="status"]')?.textContent).toContain('En attente de paiement');
    expect(text()).toContain("Places retenues jusqu'au");
    expect(button('cancel-booking')).not.toBeNull();
  });

  it('should never present COMMITTING as confirmed', () => {
    respond({ holdState: 'COMMITTING', payable: false });
    expect(text()).toContain('Confirmation en cours');
    expect(text()).not.toContain('Réservation confirmée');
    expect(button('cancel-booking')).toBeNull();

    button('refresh-booking')?.click();
    respond({ status: 'CONFIRMED', holdState: 'COMMITTED', payable: false });
    expect(text()).toContain('Réservation confirmée');
    expect(button('refresh-booking')).toBeNull();
  });

  it('should show an expired booking without cancel button', () => {
    respond({ status: 'EXPIRED', holdState: 'RELEASED', payable: false });
    expect(text()).toContain('Réservation expirée');
    expect(button('cancel-booking')).toBeNull();
  });

  it('should tell when seats are still being released after a cancellation', () => {
    respond({ status: 'CANCELLED', holdState: 'RELEASE_PENDING', payable: false });
    expect(text()).toContain('Réservation annulée. La libération des places est en cours.');
  });

  function reachDeadline(): void {
    vi.advanceTimersByTime(13 * 60_000);
    fixture.detectChanges();
  }

  it('should check the real state at the server deadline before announcing expiry', () => {
    respond();
    vi.advanceTimersByTime(13 * 60_000 - 1);
    fixture.detectChanges();
    expect(text()).toContain('En attente de paiement');

    vi.advanceTimersByTime(1);
    fixture.detectChanges();
    expect(text()).toContain('Vérification…');
    expect(text()).not.toContain('expirée');
    expect(button('cancel-booking')).toBeNull();
    expect(button('refresh-booking')).toBeNull();

    respond({
      status: 'EXPIRED',
      holdState: 'RELEASED',
      payable: false,
      serverTime: '2026-12-25T10:15:00Z',
    });
    expect(text()).toContain('Réservation expirée');
    expect(vi.getTimerCount()).toBe(0);
  });

  it('should show a booking paid in another tab as confirmed at the deadline', () => {
    respond();
    reachDeadline();
    expect(text()).not.toContain('expirée');
    respond({ status: 'CONFIRMED', holdState: 'COMMITTED', payable: false });
    expect(text()).toContain('Réservation confirmée');
  });

  it('should show a recoverable error, not expiry, when the check fails', () => {
    respond();
    reachDeadline();
    holdRequest().flush(null, { status: 503, statusText: 'Service Unavailable' });
    fixture.detectChanges();
    expect(text()).toContain('État indisponible');
    expect(text()).not.toContain('expirée');

    host().querySelector<HTMLButtonElement>('[role="alert"] button')?.click();
    respond({ status: 'EXPIRED', holdState: 'RELEASED', payable: false });
    expect(text()).toContain('Réservation expirée');
  });

  for (const serverTime of ['2026-12-25T10:15:00Z', '2026-12-25T10:14:59Z']) {
    it(`should not loop when the server still answers PENDING at ${serverTime}`, () => {
      respond();
      reachDeadline();
      respond({ serverTime });
      expect(text()).toContain('État à vérifier');
      expect(text()).not.toContain('expirée');
      expect(button('cancel-booking')).toBeNull();
      expect(vi.getTimerCount()).toBe(0);
      vi.advanceTimersByTime(60 * 60_000);
      httpMock.expectNone(`${BASE_URL}/${BOOKING_ID}/hold`);

      button('refresh-booking')?.click();
      respond({ status: 'EXPIRED', holdState: 'RELEASED', payable: false });
      expect(text()).toContain('Réservation expirée');
    });
  }

  it('should wait at least one second before reloading at the deadline', () => {
    respond({ serverTime: '2026-12-25T10:14:59.990Z' });
    vi.advanceTimersByTime(999);
    httpMock.expectNone(`${BASE_URL}/${BOOKING_ID}/hold`);
    vi.advanceTimersByTime(1);
    respond({ status: 'EXPIRED', holdState: 'EXPIRED', payable: false });
  });

  it('should recover from a 503 with retry', () => {
    holdRequest().flush(null, { status: 503, statusText: 'Service Unavailable' });
    fixture.detectChanges();
    const alert = host().querySelector('[role="alert"]');
    expect(alert?.textContent).toContain('État indisponible');
    expect(alert?.textContent).not.toContain('catalogue');

    alert?.querySelector('button')?.click();
    respond();
    expect(text()).toContain('En attente de paiement');
  });

  it('should not offer retry on 404', () => {
    holdRequest().flush(null, { status: 404, statusText: 'Not Found' });
    fixture.detectChanges();
    const alert = host().querySelector('[role="alert"]');
    expect(alert?.textContent).toContain('Réservation introuvable');
    expect(alert?.querySelector('button')).toBeNull();
  });

  it('should send a single cancellation on double click then reload', () => {
    respond();
    const cancelButton = button('cancel-booking');
    cancelButton?.click();
    cancelButton?.click();
    fixture.detectChanges();
    expect(button('cancel-booking')?.disabled).toBe(true);

    const req = cancelRequest();
    expect(req.request.method).toBe('POST');
    req.flush({ id: BOOKING_ID, status: 'CANCELLED' });
    respond({ status: 'CANCELLED', holdState: 'RELEASED', payable: false });
    expect(text()).toContain('Réservation annulée');
    expect(text()).not.toContain('en cours');
  });

  it('should reload the real state after a 409 on cancel', () => {
    respond();
    button('cancel-booking')?.click();
    cancelRequest().flush(null, { status: 409, statusText: 'Conflict' });
    respond({ status: 'CONFIRMED', holdState: 'COMMITTED', payable: false });
    expect(host().querySelector('[role="alert"]')?.textContent).toContain('ne peut plus être annulée');
    expect(text()).toContain('Réservation confirmée');
  });

  it('should not claim a cancellation when its response is lost', () => {
    respond();
    button('cancel-booking')?.click();
    cancelRequest().error(new ProgressEvent('error'));
    respond();
    expect(host().querySelector('[role="alert"]')?.textContent).toContain("n'a pas pu être vérifiée");
    expect(text()).not.toContain('Réservation annulée');
    expect(button('cancel-booking')?.disabled).toBe(false);
  });

  it('should drop the previous booking when the id changes', () => {
    const previous = holdRequest();
    fixture.componentRef.setInput('id', OTHER_ID);
    fixture.detectChanges();
    expect(previous.cancelled).toBe(true);
    holdRequest(OTHER_ID).flush(hold({ bookingId: OTHER_ID }));
    fixture.detectChanges();
    expect(text()).toContain('En attente de paiement');
  });

  it('should clear the expiry timer on destroy', () => {
    respond();
    expect(vi.getTimerCount()).toBe(1);
    fixture.destroy();
    expect(vi.getTimerCount()).toBe(0);
  });

  it('should be routed behind the authentication guard', () => {
    respond();
    const route = routes.find((candidate) => candidate.path === 'bookings/:id');
    expect(route?.component).toBe(BookingStateComponent);
    expect(route?.canActivate).toEqual([authGuard]);
  });
});
