import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { BookingApiService, type BookingHoldResponse } from './booking-api.service';
import { type ApiError } from './event-api.service';

const BOOKING_ID = '11111111-1111-4111-8111-111111111111';

describe('BookingApiService', () => {
  let service: BookingApiService;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(BookingApiService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('should read the hold state through the Gateway', () => {
    const hold: BookingHoldResponse = {
      bookingId: BOOKING_ID,
      status: 'PENDING',
      holdState: 'HELD',
      expiresAt: '2026-12-25T10:15:00Z',
      payable: true,
      serverTime: '2026-12-25T10:02:00Z',
    };
    let received: BookingHoldResponse | undefined;
    service.getBookingHold(BOOKING_ID).subscribe((response) => {
      received = response;
    });

    const req = httpMock.expectOne(`/booking-service/api/v1/bookings/${BOOKING_ID}/hold`);
    expect(req.request.method).toBe('GET');
    req.flush(hold);
    expect(received).toEqual(hold);
  });

  it('should cancel with POST and no body', () => {
    let completed = false;
    service.cancelBooking(BOOKING_ID).subscribe({ complete: () => (completed = true) });

    const req = httpMock.expectOne(`/booking-service/api/v1/bookings/${BOOKING_ID}/cancel`);
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toBeNull();
    req.flush({ id: BOOKING_ID, status: 'CANCELLED' });
    expect(completed).toBe(true);
  });

  it('should encode the id so that it cannot change the path', () => {
    service.getBookingHold('../customer/2').subscribe();
    httpMock.expectOne('/booking-service/api/v1/bookings/..%2Fcustomer%2F2/hold').flush(null);
  });

  it('should normalize errors', () => {
    let error: ApiError | undefined;
    service.cancelBooking(BOOKING_ID).subscribe({ error: (err: ApiError) => (error = err) });
    httpMock
      .expectOne(`/booking-service/api/v1/bookings/${BOOKING_ID}/cancel`)
      .flush(null, { status: 409, statusText: 'Conflict' });
    expect(error?.kind).toBe('CONFLICT');
  });
});
