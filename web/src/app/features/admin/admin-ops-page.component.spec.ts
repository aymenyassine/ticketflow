import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { AdminOpsPageComponent } from './admin-ops-page.component';

describe('AdminOpsPageComponent', () => {
  let httpMock: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [AdminOpsPageComponent],
      providers: [provideHttpClient(), provideHttpClientTesting()],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('loads health dashboard, audit log and customer directory and renders cards', () => {
    const fixture = TestBed.createComponent(AdminOpsPageComponent);
    fixture.detectChanges();

    httpMock.expectOne('/api/v1/admin/health-dashboard').flush({
      timestamp: '2026-12-30T00:00:00Z',
      gatewayStatus: 'UP',
      registeredServices: { 'customer-service': 1, 'ticket-service': 1 },
      availableTelemetryMetrics: ['http.server.requests'],
    });
    httpMock.expectOne('/api/v1/admin/audit').flush([
      {
        actor: 'admin-sub',
        action: 'ADMIN_CREATE_ACCOUNT',
        resource: 'keycloak:user:1',
        timestamp: '2026-12-30T00:00:00Z',
        correlationId: 'corr-1',
        outcome: 'SUCCESS',
      },
    ]);
    httpMock.expectOne('/customer-service/api/v1/customers').flush([
      {
        id: 2,
        firstName: 'Aymen',
        lastName: 'Yassine',
        email: 'aymenyassine801@gmail.com',
        phone: null,
        displayName: null,
        status: 'ACTIVE',
        createdAt: '2026-12-29T10:00:00Z',
        closedAt: null,
        anonymizedAt: null,
      },
    ]);
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('UP');
    expect(fixture.nativeElement.textContent).toContain('customer-service');

    fixture.componentInstance.activeTab.set('AUDIT');
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('ADMIN_CREATE_ACCOUNT');

    fixture.componentInstance.activeTab.set('CUSTOMERS');
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Aymen Yassine');
  });
});
