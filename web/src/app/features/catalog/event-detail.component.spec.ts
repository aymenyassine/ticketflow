import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';

import { routes } from '../../app.routes';
import { type EventResponse } from '../../core/api/event-api.service';
import { EventDetailComponent } from './event-detail.component';

const MOCK_EVENT: EventResponse = {
  id: '22222222-2222-4222-8222-222222222222',
  title: 'Symposium Tech',
  description: 'Conférence annuelle architecture distribuée.',
  venue: 'Palais des Congrès',
  startsAt: '2026-09-20T09:00:00Z',
  endsAt: '2026-09-20T18:00:00Z',
  price: 90,
  capacity: 1000,
  status: 'PUBLISHED',
  createdAt: '2026-01-10T10:00:00Z',
  venueId: null,
  city: 'Bordeaux',
  categoryId: null,
  category: 'Conférence',
  catalogVersion: 5,
  tiers: [
    {
      id: 'tier-1',
      name: 'Pass Standard',
      price: 90,
      maxPerOrder: 4,
      salesStart: '2026-02-01T00:00:00Z',
      salesEnd: '2026-09-19T23:59:59Z',
      availability: 'AVAILABLE',
    },
    {
      id: 'tier-2',
      name: 'Pass VIP',
      price: 220,
      maxPerOrder: 2,
      salesStart: '2026-02-01T00:00:00Z',
      salesEnd: '2026-09-19T23:59:59Z',
      availability: 'SOLD_OUT',
    },
  ],
};

describe('EventDetailComponent', () => {
  let httpMock: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      providers: [provideRouter(routes), provideHttpClient(), provideHttpClientTesting()],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('should render full event details, tiers, and accessible back link', async () => {
    const harness = await RouterTestingHarness.create();
    await harness.navigateByUrl(`/events/${MOCK_EVENT.id}`, EventDetailComponent);

    const req = httpMock.expectOne(`/event-service/api/v1/events/${MOCK_EVENT.id}`);
    expect(req.request.method).toBe('GET');
    req.flush(MOCK_EVENT);
    harness.detectChanges();

    const host = harness.routeNativeElement as HTMLElement;
    expect(host.textContent).toContain('Symposium Tech');
    expect(host.textContent).toContain('Palais des Congrès — Bordeaux');
    expect(host.textContent).toContain('Catalogue v5');
    expect(host.textContent).toContain('Pass Standard');
    expect(host.textContent).toContain('Disponible');
    expect(host.textContent).toContain('4 billet(s)');
    expect(host.textContent).toContain('Pass VIP');
    expect(host.textContent).toContain('Complet');

    const backLink = host.querySelector('a.back-link') as HTMLAnchorElement | null;
    expect(backLink?.getAttribute('href')).toBe('/catalog');
  });

  it('should handle 404 error without retry button', async () => {
    const harness = await RouterTestingHarness.create();
    await harness.navigateByUrl('/events/unknown-id', EventDetailComponent);

    httpMock
      .expectOne('/event-service/api/v1/events/unknown-id')
      .flush({ detail: 'Event unknown-id not found' }, { status: 404, statusText: 'Not Found' });
    harness.detectChanges();

    const host = harness.routeNativeElement as HTMLElement;
    const alert = host.querySelector('[role="alert"]');
    expect(alert?.textContent).toContain('Event unknown-id not found');
    expect(alert?.querySelector('button')).toBeNull();
  });

  it('should allow retry on transient 503 error', async () => {
    const harness = await RouterTestingHarness.create();
    await harness.navigateByUrl(`/events/${MOCK_EVENT.id}`, EventDetailComponent);

    httpMock
      .expectOne(`/event-service/api/v1/events/${MOCK_EVENT.id}`)
      .flush(null, { status: 503, statusText: 'Service Unavailable' });
    harness.detectChanges();

    const host = harness.routeNativeElement as HTMLElement;
    const retryBtn = host.querySelector('[role="alert"] button') as HTMLButtonElement | null;
    expect(retryBtn).not.toBeNull();
    retryBtn?.click();
    harness.detectChanges();

    httpMock
      .expectOne(`/event-service/api/v1/events/${MOCK_EVENT.id}`)
      .flush(MOCK_EVENT);
    harness.detectChanges();

    expect(host.textContent).toContain('Symposium Tech');
  });
});
