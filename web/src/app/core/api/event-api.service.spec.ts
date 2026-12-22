import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import {
  type ApiError,
  EventApiService,
  type EventResponse,
  type PublicEventPage,
} from './event-api.service';

describe('EventApiService', () => {
  let service: EventApiService;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(EventApiService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('should call GET /event-service/api/v1/events with populated HttpParams', () => {
    const mockPage: PublicEventPage = {
      content: [
        {
          id: '11111111-1111-4111-8111-111111111111',
          title: 'Jazz Night',
          startsAt: '2026-07-10T20:00:00Z',
          endsAt: null,
          city: 'Paris',
          categoryId: null,
          categoryName: 'Musique',
          startingPrice: 35,
          availability: 'AVAILABLE',
          catalogVersion: 3,
        },
      ],
      page: 1,
      size: 10,
      totalElements: 1,
      totalPages: 1,
      sort: 'price,asc',
    };

    let received: PublicEventPage | undefined;
    service
      .searchPublicEvents({
        q: '  jazz ',
        city: 'Paris',
        category: '',
        minPrice: 10,
        maxPrice: 100,
        from: '2026-07-01T00:00:00Z',
        to: '2026-07-31T23:59:59Z',
        page: 1,
        size: 10,
        sort: 'price,asc',
      })
      .subscribe((page) => {
        received = page;
      });

    const req = httpMock.expectOne((request) => request.url === '/event-service/api/v1/events');
    expect(req.request.method).toBe('GET');
    expect(req.request.params.get('q')).toBe('jazz');
    expect(req.request.params.get('city')).toBe('Paris');
    expect(req.request.params.has('category')).toBe(false);
    expect(req.request.params.get('minPrice')).toBe('10');
    expect(req.request.params.get('maxPrice')).toBe('100');
    expect(req.request.params.get('from')).toBe('2026-07-01T00:00:00Z');
    expect(req.request.params.get('to')).toBe('2026-07-31T23:59:59Z');
    expect(req.request.params.get('page')).toBe('1');
    expect(req.request.params.get('size')).toBe('10');
    expect(req.request.params.get('sort')).toBe('price,asc');

    req.flush(mockPage);
    expect(received).toEqual(mockPage);
  });

  it('should call GET /event-service/api/v1/events/:id with encoded id', () => {
    const eventId = '11111111-1111-4111-8111-111111111111';
    const mockEvent: EventResponse = {
      id: eventId,
      title: 'Jazz Night',
      description: 'Concert live',
      venue: 'Olympia',
      startsAt: '2026-07-10T20:00:00Z',
      price: 35,
      capacity: 500,
      status: 'PUBLISHED',
      createdAt: '2026-01-01T10:00:00Z',
      venueId: null,
      city: 'Paris',
      categoryId: null,
      category: 'Musique',
      endsAt: null,
      catalogVersion: 3,
      tiers: [],
    };

    let received: EventResponse | undefined;
    service.getPublicEvent(eventId).subscribe((event) => {
      received = event;
    });

    const req = httpMock.expectOne(`/event-service/api/v1/events/${eventId}`);
    expect(req.request.method).toBe('GET');
    req.flush(mockEvent);
    expect(received).toEqual(mockEvent);
  });

  it('should normalize 400, 404, 503 and network errors into ApiError', () => {
    let error400: ApiError | undefined;
    service.searchPublicEvents({ q: 'bad' }).subscribe({
      error: (err: ApiError) => {
        error400 = err;
      },
    });
    httpMock
      .expectOne((req) => req.url === '/event-service/api/v1/events')
      .flush(
        { title: 'Bad Request', detail: "Parameter 'minPrice' must not exceed 'maxPrice'" },
        { status: 400, statusText: 'Bad Request' },
      );
    expect(error400?.kind).toBe('BAD_REQUEST');
    expect(error400?.status).toBe(400);
    expect(error400?.detail).toContain('minPrice');

    let error404: ApiError | undefined;
    service.getPublicEvent('missing-id').subscribe({
      error: (err: ApiError) => {
        error404 = err;
      },
    });
    httpMock
      .expectOne('/event-service/api/v1/events/missing-id')
      .flush({ detail: 'Event not found' }, { status: 404, statusText: 'Not Found' });
    expect(error404?.kind).toBe('NOT_FOUND');
    expect(error404?.status).toBe(404);
    expect(error404?.detail).toBe('Event not found');

    let error503: ApiError | undefined;
    service.searchPublicEvents().subscribe({
      error: (err: ApiError) => {
        error503 = err;
      },
    });
    httpMock
      .expectOne('/event-service/api/v1/events')
      .flush(null, { status: 503, statusText: 'Service Unavailable' });
    expect(error503?.kind).toBe('SERVICE_UNAVAILABLE');
    expect(error503?.status).toBe(503);

    let networkError: ApiError | undefined;
    service.searchPublicEvents().subscribe({
      error: (err: ApiError) => {
        networkError = err;
      },
    });
    httpMock
      .expectOne('/event-service/api/v1/events')
      .error(new ProgressEvent('error'));
    expect(networkError?.kind).toBe('NETWORK');
    expect(networkError?.status).toBe(0);
  });
});
