import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import {
  type AdminEventResponse,
  type CategoryView,
  EventAdminApiService,
  type VenueView,
} from './event-admin-api.service';
import { type ApiError } from './event-api.service';

const SAMPLE_EVENT: AdminEventResponse = {
  id: '33333333-3333-4333-8333-333333333333',
  title: 'Salon Dev',
  description: 'Description',
  venue: 'Grande Halle',
  startsAt: '2026-10-01T09:00:00Z',
  price: 50,
  capacity: 200,
  status: 'DRAFT',
  createdAt: '2026-01-01T10:00:00Z',
  venueId: null,
  city: 'Paris',
  categoryId: null,
  category: 'Tech',
  endsAt: null,
  catalogVersion: 1,
  tiers: [],
  version: 0,
};

describe('EventAdminApiService', () => {
  let service: EventAdminApiService;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(EventAdminApiService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('should list, get, create, update, publish, and close admin events', () => {
    let listResult: readonly AdminEventResponse[] | undefined;
    service.listAdminEvents().subscribe((res) => (listResult = res));
    const listReq = httpMock.expectOne('/event-service/api/v1/admin/events');
    expect(listReq.request.method).toBe('GET');
    listReq.flush([SAMPLE_EVENT]);
    expect(listResult).toEqual([SAMPLE_EVENT]);

    service.getAdminEvent(SAMPLE_EVENT.id).subscribe();
    const getReq = httpMock.expectOne(`/event-service/api/v1/admin/events/${SAMPLE_EVENT.id}`);
    expect(getReq.request.method).toBe('GET');
    getReq.flush(SAMPLE_EVENT);

    service
      .createEvent({
        title: 'Salon Dev',
        description: 'Description',
        venue: 'Grande Halle',
        startsAt: '2026-10-01T09:00:00Z',
        price: 50,
        capacity: 200,
      })
      .subscribe();
    const createReq = httpMock.expectOne('/event-service/api/v1/admin/events');
    expect(createReq.request.method).toBe('POST');
    createReq.flush(SAMPLE_EVENT);

    service
      .updateEvent(SAMPLE_EVENT.id, {
        title: 'Salon Dev v2',
        description: 'Description',
        venue: 'Grande Halle',
        startsAt: '2026-10-01T09:00:00Z',
        price: 60,
        capacity: 200,
        version: 0,
      })
      .subscribe();
    const updateReq = httpMock.expectOne(`/event-service/api/v1/admin/events/${SAMPLE_EVENT.id}`);
    expect(updateReq.request.method).toBe('PUT');
    updateReq.flush({ ...SAMPLE_EVENT, title: 'Salon Dev v2', version: 1 });

    service.publishEvent(SAMPLE_EVENT.id).subscribe();
    const pubReq = httpMock.expectOne(`/event-service/api/v1/admin/events/${SAMPLE_EVENT.id}/publish`);
    expect(pubReq.request.method).toBe('POST');
    pubReq.flush({ ...SAMPLE_EVENT, status: 'PUBLISHED', version: 2 });

    service.closeEvent(SAMPLE_EVENT.id).subscribe();
    const closeReq = httpMock.expectOne(`/event-service/api/v1/admin/events/${SAMPLE_EVENT.id}/close`);
    expect(closeReq.request.method).toBe('POST');
    closeReq.flush({ ...SAMPLE_EVENT, status: 'CLOSED', version: 3 });
  });

  it('should list venues and categories and normalize 403/409 errors', () => {
    let venues: readonly VenueView[] | undefined;
    service.listVenues().subscribe((res) => (venues = res));
    httpMock
      .expectOne('/event-service/api/v1/admin/events/venues')
      .flush([{ id: 'v1', name: 'Bercy', city: 'Paris', address: null }]);
    expect(venues?.length).toBe(1);

    let categories: readonly CategoryView[] | undefined;
    service.listCategories().subscribe((res) => (categories = res));
    httpMock
      .expectOne('/event-service/api/v1/admin/events/categories')
      .flush([{ id: 'c1', name: 'Concert' }]);
    expect(categories?.length).toBe(1);

    let error409: ApiError | undefined;
    service.publishEvent(SAMPLE_EVENT.id).subscribe({
      error: (err: ApiError) => (error409 = err),
    });
    httpMock
      .expectOne(`/event-service/api/v1/admin/events/${SAMPLE_EVENT.id}/publish`)
      .flush({ detail: 'Version conflict' }, { status: 409, statusText: 'Conflict' });
    expect(error409?.kind).toBe('CONFLICT');
    expect(error409?.status).toBe(409);
    expect(error409?.detail).toBe('Version conflict');
  });
});
