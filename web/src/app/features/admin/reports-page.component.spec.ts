import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';

import { routes } from '../../app.routes';
import {
  type CapacityReportResponse,
  type SalesReportResponse,
} from '../../core/api/report-api.service';
import { AuthService } from '../../core/auth/auth.service';
import { ReportsPageComponent } from './reports-page.component';

function encodeBase64Url(value: string): string {
  const bytes = new TextEncoder().encode(value);
  let binary = '';
  for (const byte of bytes) {
    binary += String.fromCharCode(byte);
  }
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '');
}

function createOrganizerJwt(): string {
  const header = encodeBase64Url(JSON.stringify({ alg: 'none', typ: 'JWT' }));
  const body = encodeBase64Url(
    JSON.stringify({
      sub: 'org-1',
      exp: Math.floor(Date.now() / 1000) + 3600,
      realm_access: { roles: ['ORGANISATEUR'] },
    }),
  );
  return `${header}.${body}.sig`;
}

const SAMPLE_SALES: SalesReportResponse = {
  from: '2026-01-01',
  to: '2026-01-31',
  scope: 'organizer:org-1',
  totalBookings: 15,
  confirmedBookings: 10,
  cancelledBookings: 3,
  pendingBookings: 2,
  totalRevenue: 2450,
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
      eventTitle: 'Concert Rabat',
      totalSeats: 500,
      reservedSeats: 375,
      availableSeats: 125,
      occupancyRate: 75.5,
    },
  ],
  generatedAt: '2026-01-31T12:00:00Z',
};

describe('ReportsPageComponent', () => {
  let httpMock: HttpTestingController;

  beforeEach(async () => {
    sessionStorage.clear();
    await TestBed.configureTestingModule({
      providers: [provideRouter(routes), provideHttpClient(), provideHttpClientTesting()],
    }).compileComponents();

    TestBed.inject(AuthService).setToken(createOrganizerJwt());
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
    sessionStorage.clear();
  });

  it('should show loading state initially and render sales summary and capacity table', async () => {
    const harness = await RouterTestingHarness.create();
    await harness.navigateByUrl('/admin/reports', ReportsPageComponent);
    harness.detectChanges();

    const host = harness.routeNativeElement as HTMLElement;
    expect(host.querySelector('.state-box--loading')).not.toBeNull();
    expect(host.textContent).toContain('Chargement des rapports');

    const salesReq = httpMock.expectOne((r) => r.url === '/booking-service/api/v1/reports/sales');
    const capacityReq = httpMock.expectOne(
      (r) => r.url === '/booking-service/api/v1/reports/capacity',
    );
    salesReq.flush(SAMPLE_SALES);
    capacityReq.flush(SAMPLE_CAPACITY);
    harness.detectChanges();

    expect(host.querySelector('.state-box--loading')).toBeNull();
    expect(host.textContent).toContain('organizer:org-1');
    expect(host.textContent).toContain('15');
    expect(host.textContent).toContain('10');
    expect(host.textContent).toContain('3');
    expect(host.textContent).toContain('2');
    expect(host.textContent).toContain('MAD');

    expect(host.querySelector('.table-wrapper')).not.toBeNull();
    expect(host.textContent).toContain('Concert Rabat');
    expect(host.textContent).toContain('500');
    expect(host.textContent).toContain('375');
    expect(host.textContent).toContain('125');
    expect(host.textContent).toContain('75,5 %');
  });

  it('should reload reports when date range filter is submitted', async () => {
    const harness = await RouterTestingHarness.create();
    await harness.navigateByUrl('/admin/reports', ReportsPageComponent);

    httpMock.expectOne((r) => r.url === '/booking-service/api/v1/reports/sales').flush(SAMPLE_SALES);
    httpMock
      .expectOne((r) => r.url === '/booking-service/api/v1/reports/capacity')
      .flush(SAMPLE_CAPACITY);
    harness.detectChanges();

    const host = harness.routeNativeElement as HTMLElement;
    const fromInput = host.querySelector<HTMLInputElement>('#report-from')!;
    const toInput = host.querySelector<HTMLInputElement>('#report-to')!;
    expect(host.querySelector('label[for="report-from"]')).not.toBeNull();
    expect(host.querySelector('label[for="report-to"]')).not.toBeNull();

    fromInput.value = '2026-02-01';
    fromInput.dispatchEvent(new Event('input'));
    toInput.value = '2026-02-28';
    toInput.dispatchEvent(new Event('input'));
    harness.detectChanges();

    const form = host.querySelector('form')!;
    form.dispatchEvent(new Event('submit'));
    harness.detectChanges();

    const salesReq = httpMock.expectOne(
      '/booking-service/api/v1/reports/sales?from=2026-02-01&to=2026-02-28',
    );
    const capacityReq = httpMock.expectOne(
      '/booking-service/api/v1/reports/capacity?from=2026-02-01&to=2026-02-28',
    );
    salesReq.flush({ ...SAMPLE_SALES, from: '2026-02-01', to: '2026-02-28' });
    capacityReq.flush({ ...SAMPLE_CAPACITY, from: '2026-02-01', to: '2026-02-28' });
    harness.detectChanges();

    expect(host.textContent).toContain('Concert Rabat');
  });

  it('should render empty state when there are no bookings and no events', async () => {
    const harness = await RouterTestingHarness.create();
    await harness.navigateByUrl('/admin/reports', ReportsPageComponent);

    httpMock.expectOne((r) => r.url === '/booking-service/api/v1/reports/sales').flush({
      ...SAMPLE_SALES,
      totalBookings: 0,
      confirmedBookings: 0,
      cancelledBookings: 0,
      pendingBookings: 0,
      totalRevenue: 0,
    });
    httpMock.expectOne((r) => r.url === '/booking-service/api/v1/reports/capacity').flush({
      ...SAMPLE_CAPACITY,
      events: [],
    });
    harness.detectChanges();

    const host = harness.routeNativeElement as HTMLElement;
    expect(host.querySelector('.state-box--empty')).not.toBeNull();
    expect(host.textContent).toContain('Aucune donnée sur cette période');
  });

  it('should render error state when loading reports fails and allow retry', async () => {
    const harness = await RouterTestingHarness.create();
    await harness.navigateByUrl('/admin/reports', ReportsPageComponent);

    httpMock
      .expectOne((r) => r.url === '/booking-service/api/v1/reports/sales')
      .flush(
        { title: 'Service indisponible', detail: 'Erreur temporaire.' },
        { status: 503, statusText: 'Service Unavailable' },
      );
    const capacityReq = httpMock.match((r) => r.url === '/booking-service/api/v1/reports/capacity');
    for (const req of capacityReq) {
      if (!req.cancelled) {
        req.flush(SAMPLE_CAPACITY);
      }
    }
    harness.detectChanges();

    const host = harness.routeNativeElement as HTMLElement;
    expect(host.querySelector('.state-box--error')).not.toBeNull();
    expect(host.textContent).toContain('Erreur temporaire.');

    const retryBtn = host.querySelector<HTMLButtonElement>('.state-box--error button');
    expect(retryBtn).not.toBeNull();
    retryBtn?.click();
    harness.detectChanges();

    httpMock.expectOne((r) => r.url === '/booking-service/api/v1/reports/sales').flush(SAMPLE_SALES);
    httpMock
      .expectOne((r) => r.url === '/booking-service/api/v1/reports/capacity')
      .flush(SAMPLE_CAPACITY);
    harness.detectChanges();

    expect(host.querySelector('.state-box--error')).toBeNull();
    expect(host.textContent).toContain('Concert Rabat');
  });
});
