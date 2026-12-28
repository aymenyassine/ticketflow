import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';

import { routes } from '../../app.routes';
import { type PublicEventPage } from '../../core/api/event-api.service';
import { CatalogPageComponent } from './catalog-page.component';

function createPage(overrides: Partial<PublicEventPage> = {}): PublicEventPage {
  return {
    content: [
      {
        id: '11111111-1111-4111-8111-111111111111',
        title: 'Festival Électro',
        startsAt: '2026-08-15T19:00:00Z',
        endsAt: '2026-08-15T23:30:00Z',
        city: 'Lyon',
        categoryId: null,
        categoryName: 'Concert',
        startingPrice: 45,
        availability: 'LIMITED',
        catalogVersion: 2,
      },
    ],
    page: 0,
    size: 20,
    totalElements: 1,
    totalPages: 1,
    sort: 'startAt,asc',
    ...overrides,
  };
}

describe('CatalogPageComponent', () => {
  let httpMock: HttpTestingController;
  let router: Router;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      providers: [provideRouter(routes), provideHttpClient(), provideHttpClientTesting()],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
    router = TestBed.inject(Router);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('should restore filters from URL query params and render event cards', async () => {
    const harness = await RouterTestingHarness.create();
    const component = await harness.navigateByUrl(
      '/catalog?q=electro&city=Lyon&sort=price,asc&page=1&size=10',
      CatalogPageComponent,
    );

    const req = httpMock.expectOne((r) => r.url === '/event-service/api/v1/events');
    expect(req.request.params.get('q')).toBe('electro');
    expect(req.request.params.get('city')).toBe('Lyon');
    expect(req.request.params.get('sort')).toBe('price,asc');
    expect(req.request.params.get('page')).toBe('1');
    expect(req.request.params.get('size')).toBe('10');

    req.flush(
      createPage({
        page: 1,
        size: 10,
        totalElements: 25,
        totalPages: 3,
      }),
    );
    harness.detectChanges();

    expect(component.filterForm.controls.q.value).toBe('electro');
    expect(component.filterForm.controls.city.value).toBe('Lyon');
    expect(component.filterForm.controls.sort.value).toBe('price,asc');
    expect(component.filterForm.controls.size.value).toBe(10);

    const host = harness.routeNativeElement as HTMLElement;
    expect(host.textContent).toContain('Festival Électro');
    expect(host.textContent).toContain('Lyon');
    expect(host.textContent).toContain('Places limitées');
    expect(host.textContent).toContain('v2');
    expect(host.textContent).toContain('Page 2 / 3');
    expect(host.textContent).toContain('25 événement(s)');

    const detailLink = host.querySelector('a.event-card__link') as HTMLAnchorElement | null;
    expect(detailLink?.getAttribute('href')).toBe('/events/11111111-1111-4111-8111-111111111111');
  });

  it('should sync submitted filters to URL query params and support reset', async () => {
    const harness = await RouterTestingHarness.create();
    const component = await harness.navigateByUrl('/catalog?page=2', CatalogPageComponent);

    httpMock
      .expectOne((r) => r.url === '/event-service/api/v1/events')
      .flush(createPage({ page: 2, totalElements: 50, totalPages: 3 }));
    harness.detectChanges();

    component.filterForm.patchValue({
      q: 'rock',
      city: 'Paris',
      minPrice: 20,
      sort: 'title,desc',
    });
    component.onApplyFilters();
    await harness.fixture.whenStable();

    const searchReq = httpMock.expectOne((r) => r.url === '/event-service/api/v1/events');
    expect(searchReq.request.params.get('q')).toBe('rock');
    expect(searchReq.request.params.get('city')).toBe('Paris');
    expect(searchReq.request.params.get('minPrice')).toBe('20');
    expect(searchReq.request.params.get('sort')).toBe('title,desc');
    expect(searchReq.request.params.get('page')).toBe('0');
    searchReq.flush(createPage());
    harness.detectChanges();

    expect(router.url).toContain('q=rock');
    expect(router.url).toContain('city=Paris');

    component.onResetFilters();
    await harness.fixture.whenStable();

    const resetReq = httpMock.expectOne((r) => r.url === '/event-service/api/v1/events');
    expect(resetReq.request.params.has('q')).toBe(false);
    expect(resetReq.request.params.has('city')).toBe(false);
    resetReq.flush(createPage());
    harness.detectChanges();

    expect(router.url).toBe('/catalog');
  });

  it('should preserve filter inputs on empty and error states and allow retry', async () => {
    const harness = await RouterTestingHarness.create();
    const component = await harness.navigateByUrl('/catalog?q=introuvable', CatalogPageComponent);

    httpMock
      .expectOne((r) => r.url === '/event-service/api/v1/events')
      .flush(createPage({ content: [], totalElements: 0, totalPages: 0 }));
    harness.detectChanges();

    const host = harness.routeNativeElement as HTMLElement;
    expect(host.textContent).toContain('Aucun événement trouvé');
    expect(component.filterForm.controls.q.value).toBe('introuvable');

    component.reload();
    harness.detectChanges();

    httpMock
      .expectOne((r) => r.url === '/event-service/api/v1/events')
      .flush({ detail: 'Gateway timeout' }, { status: 503, statusText: 'Service Unavailable' });
    harness.detectChanges();

    expect(host.querySelector('[role="alert"]')?.textContent).toContain('Gateway timeout');
    expect(component.filterForm.controls.q.value).toBe('introuvable');

    const retryButton = host.querySelector('[role="alert"] button') as HTMLButtonElement | null;
    expect(retryButton).not.toBeNull();
    retryButton?.click();
    harness.detectChanges();

    httpMock
      .expectOne((r) => r.url === '/event-service/api/v1/events')
      .flush(createPage());
    harness.detectChanges();

    expect(host.textContent).toContain('Festival Électro');
  });

  it('should render localized i18n headings, explicit filter labels, and accessible status roles', async () => {
    const harness = await RouterTestingHarness.create();
    await harness.navigateByUrl('/catalog', CatalogPageComponent);

    const host = harness.routeNativeElement as HTMLElement;
    expect(host.querySelector('[role="status"]')?.textContent).toContain('Chargement du catalogue');

    httpMock
      .expectOne((r) => r.url === '/event-service/api/v1/events')
      .flush(createPage({ content: [], totalElements: 0, totalPages: 0 }));
    harness.detectChanges();

    expect(host.querySelector('h1')?.textContent?.trim()).toBe('Catalogue des événements');
    expect(host.querySelector('label[for="catalog-filter-q"]')?.textContent?.trim()).toBe(
      'Recherche',
    );
    expect(host.querySelector('[role="status"]')?.textContent).toContain('Aucun événement trouvé');
  });
});
