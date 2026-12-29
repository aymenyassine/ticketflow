import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';

import { routes } from '../../app.routes';
import { type AdminEventResponse } from '../../core/api/event-admin-api.service';
import { AuthService } from '../../core/auth/auth.service';
import { EventAdminPageComponent } from './event-admin-page.component';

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

const DRAFT_EVENT: AdminEventResponse = {
  id: '44444444-4444-4444-8444-444444444444',
  title: 'Concert Brouillon',
  description: 'Description',
  venue: 'Zénith',
  startsAt: '2099-11-12T20:00:00Z',
  price: 40,
  capacity: 500,
  status: 'DRAFT',
  createdAt: '2099-01-01T10:00:00Z',
  venueId: null,
  city: 'Paris',
  categoryId: null,
  category: 'Musique',
  endsAt: null,
  catalogVersion: 0,
  tiers: [],
  version: 0,
};

describe('EventAdminPageComponent', () => {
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

  it('should list events and allow publishing a DRAFT and closing a PUBLISHED event', async () => {
    const harness = await RouterTestingHarness.create();
    await harness.navigateByUrl('/admin/events', EventAdminPageComponent);

    httpMock.expectOne('/event-service/api/v1/admin/events').flush([DRAFT_EVENT]);
    harness.detectChanges();

    const host = harness.routeNativeElement as HTMLElement;
    expect(host.textContent).toContain('Concert Brouillon');
    expect(host.textContent).toContain('Brouillon');

    const publishBtn = Array.from(host.querySelectorAll('button')).find(
      (btn) => btn.textContent?.trim() === 'Publier',
    );
    expect(publishBtn).toBeDefined();
    publishBtn?.click();
    harness.detectChanges();

    httpMock
      .expectOne(`/event-service/api/v1/admin/events/${DRAFT_EVENT.id}/publish`)
      .flush({ ...DRAFT_EVENT, status: 'PUBLISHED', version: 1 });
    harness.detectChanges();

    expect(host.textContent).toContain('Publié');
    const closeBtn = Array.from(host.querySelectorAll('button')).find(
      (btn) => btn.textContent?.trim() === 'Clôturer',
    );
    expect(closeBtn).toBeDefined();
    closeBtn?.click();
    harness.detectChanges();

    httpMock
      .expectOne(`/event-service/api/v1/admin/events/${DRAFT_EVENT.id}/close`)
      .flush({ ...DRAFT_EVENT, status: 'CLOSED', version: 2 });
    harness.detectChanges();

    expect(host.textContent).toContain('Clôturé');
  });

  it('should display an accessible error banner on 409 conflict during publish', async () => {
    const harness = await RouterTestingHarness.create();
    await harness.navigateByUrl('/admin/events', EventAdminPageComponent);

    httpMock.expectOne('/event-service/api/v1/admin/events').flush([DRAFT_EVENT]);
    harness.detectChanges();

    const host = harness.routeNativeElement as HTMLElement;
    const publishBtn = Array.from(host.querySelectorAll('button')).find(
      (btn) => btn.textContent?.trim() === 'Publier',
    );
    publishBtn?.click();
    harness.detectChanges();

    httpMock
      .expectOne(`/event-service/api/v1/admin/events/${DRAFT_EVENT.id}/publish`)
      .flush(
        { detail: 'Event must have future startsAt' },
        { status: 409, statusText: 'Conflict' },
      );
    harness.detectChanges();

    const alert = host.querySelector('[role="alert"]');
    expect(alert?.textContent).toContain('Event must have future startsAt');
  });

  it('should render localized i18n heading and accessible empty state', async () => {
    const harness = await RouterTestingHarness.create();
    await harness.navigateByUrl('/admin/events', EventAdminPageComponent);

    const host = harness.routeNativeElement as HTMLElement;
    expect(host.querySelector('[role="status"]')?.textContent).toContain(
      'Chargement de vos événements',
    );

    httpMock.expectOne('/event-service/api/v1/admin/events').flush([]);
    harness.detectChanges();

    expect(host.querySelector('h1')?.textContent?.trim()).toBe('Console Organisateur');
    expect(host.querySelector('[role="status"]')?.textContent).toContain('Aucun événement géré');
  });

  it('explains incomplete catalogue publication and sends no publish request', async () => {
    const harness = await RouterTestingHarness.create();
    const c = await harness.navigateByUrl('/admin/events', EventAdminPageComponent);
    const incomplete = { ...DRAFT_EVENT, categoryId: 'category' };
    httpMock.expectOne('/event-service/api/v1/admin/events').flush([incomplete]);
    harness.detectChanges();
    const host = harness.routeNativeElement as HTMLElement;
    expect(host.textContent).toContain('Sélectionnez un lieu référencé');
    const button = Array.from(host.querySelectorAll('button')).find(
      (b) => b.textContent?.trim() === 'Publier',
    );
    expect(button?.disabled).toBe(true);
    c.onPublish(incomplete);
    httpMock.expectNone((req) => req.method === 'POST');
  });
});
