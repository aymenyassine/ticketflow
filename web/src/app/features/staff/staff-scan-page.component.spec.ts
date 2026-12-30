import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { AuthService } from '../../core/auth/auth.service';
import { StaffScanPageComponent } from './staff-scan-page.component';

function buildToken(roles: string[], ticketEvents: string[]): string {
  const header = btoa(JSON.stringify({ alg: 'RS256', typ: 'JWT' }))
    .replaceAll('+', '-')
    .replaceAll('/', '_')
    .replace(/=+$/, '');
  const payload = btoa(
    JSON.stringify({
      sub: 'staff-user-1',
      exp: Math.floor(Date.now() / 1000) + 3600,
      realm_access: { roles },
      ticket_events: ticketEvents,
    }),
  )
    .replaceAll('+', '-')
    .replaceAll('/', '_')
    .replace(/=+$/, '');
  return `${header}.${payload}.sig`;
}

describe('StaffScanPageComponent', () => {
  let httpMock: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [StaffScanPageComponent],
      providers: [provideHttpClient(), provideHttpClientTesting()],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
    TestBed.inject(AuthService).setToken(
      buildToken(['STAFF'], ['8f6062ac-51f8-4073-9118-21787040cf5b']),
    );
  });

  afterEach(() => {
    httpMock.verify();
    TestBed.inject(AuthService).clearSession();
  });

  it('displays authorized ticket_events and verifies a valid ticket code', () => {
    const fixture = TestBed.createComponent(StaffScanPageComponent);
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('8f6062ac-51f8-4073-9118-21787040cf5b');

    fixture.componentInstance.scanForm.controls.code.setValue('QR_SECRET_TOKEN_123456');
    fixture.componentInstance.submitScan();

    const req = httpMock.expectOne('/ticket-service/api/v1/tickets/verify');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ code: 'QR_SECRET_TOKEN_123456' });
    req.flush({
      ticketId: '11111111-2222-3333-4444-555555555555',
      usedAt: '2026-12-30T00:00:00Z',
    });
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('ENTRÉE AUTORISÉE');
    expect(fixture.componentInstance.validatedCount()).toBe(1);
  });

  it('surfaces 409 conflict as ALREADY_USED verdict', () => {
    const fixture = TestBed.createComponent(StaffScanPageComponent);
    fixture.detectChanges();

    fixture.componentInstance.scanForm.controls.code.setValue('USED_QR_CODE_999');
    fixture.componentInstance.submitScan();

    const req = httpMock.expectOne('/ticket-service/api/v1/tickets/verify');
    req.flush({ detail: 'Already used' }, { status: 409, statusText: 'Conflict' });
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('DÉJÀ UTILISÉ');
    expect(fixture.componentInstance.rejectedCount()).toBe(1);
  });
});
