import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';

import { routes } from '../../app.routes';
import { type AdminEventResponse } from '../../core/api/event-admin-api.service';
import { AuthService } from '../../core/auth/auth.service';
import { EventEditorComponent } from './event-editor.component';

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

const EXISTING_EVENT: AdminEventResponse = {
  id: '55555555-5555-4555-8555-555555555555',
  title: 'Exposition Art',
  description: 'Exposition permanente',
  venue: 'Louvre',
  startsAt: '2026-12-01T10:00:00Z',
  price: 25,
  capacity: 300,
  status: 'DRAFT',
  createdAt: '2026-01-01T10:00:00Z',
  venueId: null,
  city: 'Paris',
  categoryId: null,
  category: 'Expo',
  endsAt: null,
  catalogVersion: 0,
  tiers: [],
  version: 3,
};

describe('EventEditorComponent', () => {
  let httpMock: HttpTestingController;
  let router: Router;

  beforeEach(async () => {
    sessionStorage.clear();
    await TestBed.configureTestingModule({
      providers: [provideRouter(routes), provideHttpClient(), provideHttpClientTesting()],
    }).compileComponents();

    TestBed.inject(AuthService).setToken(createOrganizerJwt());
    httpMock = TestBed.inject(HttpTestingController);
    router = TestBed.inject(Router);
  });

  afterEach(() => {
    httpMock.verify();
    sessionStorage.clear();
  });

  it('should validate required fields and create a new draft with dynamic tiers', async () => {
    const harness = await RouterTestingHarness.create();
    const component = await harness.navigateByUrl('/admin/events/new', EventEditorComponent);

    httpMock.expectOne('/event-service/api/v1/admin/events/venues').flush([]);
    httpMock.expectOne('/event-service/api/v1/admin/events/categories').flush([]);
    harness.detectChanges();

    component.onSubmit();
    harness.detectChanges();
    expect(component.validationMessage()).toBe('Le titre est obligatoire.');

    component.eventForm.patchValue({
      title: 'Nouveau Concert',
      description: 'Soirée acoustique',
      venue: 'Salle Pleyel',
      capacity: 250,
      price: 35,
      startsAt: '2026-12-15T20:00',
    });
    component.addTier({
      name: 'Fosse',
      price: 35,
      capacity: 200,
      maxPerOrder: 4,
      salesStart: '2026-06-01T08:00',
      salesEnd: '2026-12-15T19:00',
    });

    component.onSubmit();
    const createReq = httpMock.expectOne('/event-service/api/v1/admin/events');
    expect(createReq.request.method).toBe('POST');
    expect(createReq.request.body.tiers.length).toBe(1);
    createReq.flush(EXISTING_EVENT);
    await harness.fixture.whenStable();

    httpMock.expectOne('/event-service/api/v1/admin/events').flush([EXISTING_EVENT]);
    expect(router.url).toBe('/admin/events');
  });

  it('should load existing event for edit and preserve inputs on 409 conflict', async () => {
    const harness = await RouterTestingHarness.create();
    const component = await harness.navigateByUrl(
      `/admin/events/${EXISTING_EVENT.id}/edit`,
      EventEditorComponent,
    );

    httpMock.expectOne('/event-service/api/v1/admin/events/venues').flush([]);
    httpMock.expectOne('/event-service/api/v1/admin/events/categories').flush([]);
    httpMock
      .expectOne(`/event-service/api/v1/admin/events/${EXISTING_EVENT.id}`)
      .flush(EXISTING_EVENT);
    harness.detectChanges();

    expect(component.eventForm.controls.title.value).toBe('Exposition Art');
    expect(component.eventForm.controls.version.value).toBe(3);

    component.eventForm.patchValue({ title: 'Exposition Art Modifiée' });
    component.onSubmit();

    const updateReq = httpMock.expectOne(`/event-service/api/v1/admin/events/${EXISTING_EVENT.id}`);
    expect(updateReq.request.method).toBe('PUT');
    expect(updateReq.request.body.version).toBe(3);
    updateReq.flush({ detail: 'Optimistic lock conflict' }, { status: 409, statusText: 'Conflict' });
    harness.detectChanges();

    const host = harness.routeNativeElement as HTMLElement;
    expect(host.querySelector('[role="alert"]')?.textContent).toContain('Optimistic lock conflict');
    expect(component.eventForm.controls.title.value).toBe('Exposition Art Modifiée');
  });
});
