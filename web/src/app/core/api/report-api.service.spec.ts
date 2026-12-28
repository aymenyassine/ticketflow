import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { type ApiError } from './event-api.service';
import {
  type CapacityReportResponse,
  ReportApiService,
  type SalesReportResponse,
} from './report-api.service';

const SAMPLE_SALES: SalesReportResponse = {
  from: '2026-01-01',
  to: '2026-01-31',
  scope: 'organizer:org-1',
  totalBookings: 12,
  confirmedBookings: 9,
  cancelledBookings: 2,
  pendingBookings: 1,
  totalRevenue: 4500,
  currency: 'MAD',
  generatedAt: '2026-01-31T12:00:00Z',
};

const SAMPLE_CAPACITY: CapacityReportResponse = {
  from: '2026-01-01',
  to: '2026-01-31',
  scope: 'organizer:org-1',
  events: [
    {
      eventId: '11111111-1111-4111-8111-111111111111',
      eventTitle: 'Festival Casablanca',
      totalSeats: 200,
      reservedSeats: 150,
      availableSeats: 50,
      occupancyRate: 75,
    },
  ],
  generatedAt: '2026-01-31T12:00:00Z',
};

describe('ReportApiService', () => {
  let service: ReportApiService;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(ReportApiService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('should fetch sales report with from and to query params', () => {
    let result: SalesReportResponse | undefined;
    service.getSalesReport('2026-01-01', '2026-01-31').subscribe((res) => (result = res));

    const req = httpMock.expectOne(
      (r) =>
        r.url === '/booking-service/api/v1/reports/sales' &&
        r.params.get('from') === '2026-01-01' &&
        r.params.get('to') === '2026-01-31',
    );
    expect(req.request.method).toBe('GET');
    req.flush(SAMPLE_SALES);

    expect(result).toEqual(SAMPLE_SALES);
  });

  it('should fetch capacity report with from and to query params', () => {
    let result: CapacityReportResponse | undefined;
    service.getCapacityReport('2026-01-01', '2026-01-31').subscribe((res) => (result = res));

    const req = httpMock.expectOne(
      (r) =>
        r.url === '/booking-service/api/v1/reports/capacity' &&
        r.params.get('from') === '2026-01-01' &&
        r.params.get('to') === '2026-01-31',
    );
    expect(req.request.method).toBe('GET');
    req.flush(SAMPLE_CAPACITY);

    expect(result).toEqual(SAMPLE_CAPACITY);
  });

  it('should normalize HTTP errors into ApiError', () => {
    let capturedError: ApiError | undefined;
    service.getSalesReport('2026-01-01', '2026-01-31').subscribe({
      error: (err: ApiError) => {
        capturedError = err;
      },
    });

    const req = httpMock.expectOne(
      '/booking-service/api/v1/reports/sales?from=2026-01-01&to=2026-01-31',
    );
    req.flush(
      { title: 'Accès refusé', detail: 'Rôle organisateur requis.' },
      { status: 403, statusText: 'Forbidden' },
    );

    expect(capturedError?.kind).toBe('FORBIDDEN');
    expect(capturedError?.status).toBe(403);
    expect(capturedError?.detail).toBe('Rôle organisateur requis.');
  });
});
