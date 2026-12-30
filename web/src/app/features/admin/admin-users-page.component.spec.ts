import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router, type UrlTree } from '@angular/router';

import { type AdminAccount } from '../../core/api/admin-account-api.service';
import { adminGuard } from '../../core/auth/admin.guard';
import { AuthService } from '../../core/auth/auth.service';
import { encodeQrMatrix } from '../../shared/qr-code/qr-code.component';
import { AdminUsersPageComponent } from './admin-users-page.component';

function createJwtWithRole(role: string): string {
  const header = btoa(JSON.stringify({ alg: 'none', typ: 'JWT' })).replace(/=+$/, '');
  const payload = btoa(
    JSON.stringify({
      sub: 'admin-sub',
      exp: Math.floor(Date.now() / 1000) + 3600,
      realm_access: { roles: [role] },
    }),
  ).replace(/=+$/, '');
  return `${header}.${payload}.sig`;
}

const SAMPLE_ACCOUNTS: AdminAccount[] = [
  {
    id: 'kc-1',
    username: 'admin_test',
    firstName: 'Admin',
    lastName: 'Root',
    email: 'admin@gmail.com',
    enabled: true,
    roles: ['ADMIN'],
    customerId: null,
    customerStatus: null,
  },
  {
    id: 'kc-2',
    username: 'test',
    firstName: 'Ayman',
    lastName: 'Yassine',
    email: 'aymenyassine801@gmail.com',
    enabled: true,
    roles: ['CLIENT'],
    customerId: 2,
    customerStatus: 'ACTIVE',
  },
];

describe('AdminUsersPageComponent & QR Code', () => {
  let httpMock: HttpTestingController;
  let auth: AuthService;
  let router: Router;

  beforeEach(() => {
    sessionStorage.clear();
    TestBed.configureTestingModule({
      imports: [AdminUsersPageComponent],
      providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting()],
    });
    httpMock = TestBed.inject(HttpTestingController);
    auth = TestBed.inject(AuthService);
    router = TestBed.inject(Router);
  });

  afterEach(() => {
    httpMock.verify();
    sessionStorage.clear();
  });

  it('restricts /admin/users strictly to ADMIN role via adminGuard', () => {
    auth.setToken(createJwtWithRole('ORGANISATEUR'));
    const denied = TestBed.runInInjectionContext(() =>
      adminGuard({} as never, { url: '/admin/users' } as never),
    );
    expect(denied).not.toBe(true);
    expect(router.serializeUrl(denied as UrlTree)).toContain('denied=true');

    auth.setToken(createJwtWithRole('ADMIN'));
    const allowed = TestBed.runInInjectionContext(() =>
      adminGuard({} as never, { url: '/admin/users' } as never),
    );
    expect(allowed).toBe(true);
  });

  it('opens the modal form without page redirect and creates an account with a specific role', () => {
    auth.setToken(createJwtWithRole('ADMIN'));
    const fixture = TestBed.createComponent(AdminUsersPageComponent);
    fixture.detectChanges();

    httpMock.expectOne('/customer-service/api/v1/customers/accounts').flush(SAMPLE_ACCOUNTS);
    fixture.detectChanges();

    const host = fixture.nativeElement as HTMLElement;
    expect(host.textContent).toContain('@admin_test');
    expect(host.querySelector('[role="dialog"]')).toBeNull();

    // Open modal popup
    host.querySelector<HTMLButtonElement>('[data-testid="open-create-account-modal"]')!.click();
    fixture.detectChanges();
    expect(host.querySelector('[role="dialog"]')).not.toBeNull();

    // Fill specific role STAFF and account details
    const comp = fixture.componentInstance;
    comp.selectRole('STAFF');
    comp.createForm.patchValue({
      username: 'staff_gate1',
      password: 'SecretPassword1!',
      firstName: 'Karim',
      lastName: 'Idrissi',
      email: 'karim.staff@ticketflow.ma',
      ticketEventsRaw: '8f6062ac-51f8-4073-9118-21787040cf5b',
    });
    fixture.detectChanges();

    host.querySelector<HTMLButtonElement>('[data-testid="submit-create-account"]')!.click();
    const postReq = httpMock.expectOne('/customer-service/api/v1/customers/accounts');
    expect(postReq.request.method).toBe('POST');
    expect(postReq.request.body.role).toBe('STAFF');
    expect(postReq.request.body.ticketEvents).toEqual(['8f6062ac-51f8-4073-9118-21787040cf5b']);

    postReq.flush({
      id: 'kc-3',
      username: 'staff_gate1',
      firstName: 'Karim',
      lastName: 'Idrissi',
      email: 'karim.staff@ticketflow.ma',
      enabled: true,
      roles: ['STAFF'],
      customerId: null,
      customerStatus: null,
    });
    fixture.detectChanges();

    // Modal closes automatically and new account card is shown
    expect(host.querySelector('[role="dialog"]')).toBeNull();
    expect(host.textContent).toContain('@staff_gate1');
  });

  it('encodes a real ISO/IEC 18004 QR matrix with finder patterns for ticket codes', () => {
    const matrix = encodeQrMatrix('6G9PIBZFPPfJINF84xM2t-Ennao5EG6TSlkwnbzMV90');
    expect(matrix.length).toBe(29); // Version 3-L (29x29)
    // Top-left 7x7 finder outer corners and center module must be dark
    expect(matrix[0][0]).toBe(true);
    expect(matrix[0][6]).toBe(true);
    expect(matrix[6][0]).toBe(true);
    expect(matrix[3][3]).toBe(true);
  });
});
