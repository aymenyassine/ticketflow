import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router, UrlTree } from '@angular/router';

import { authInterceptor } from './auth.interceptor';
import { AuthService } from './auth.service';
import { organizerGuard } from './organizer.guard';

function encodeBase64Url(value: string): string {
  const bytes = new TextEncoder().encode(value);
  let binary = '';
  for (const byte of bytes) {
    binary += String.fromCharCode(byte);
  }
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '');
}

function createUnsignedTestJwt(roles: readonly string[]): string {
  const header = encodeBase64Url(JSON.stringify({ alg: 'none', typ: 'JWT' }));
  const body = encodeBase64Url(
    JSON.stringify({
      sub: 'user-test',
      exp: Math.floor(Date.now() / 1000) + 3600,
      realm_access: { roles },
    }),
  );
  return `${header}.${body}.sig`;
}

describe('organizerGuard and authInterceptor', () => {
  let http: HttpClient;
  let httpMock: HttpTestingController;
  let authService: AuthService;
  let router: Router;

  beforeEach(() => {
    sessionStorage.clear();
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        provideHttpClient(withInterceptors([authInterceptor])),
        provideHttpClientTesting(),
      ],
    });
    http = TestBed.inject(HttpClient);
    httpMock = TestBed.inject(HttpTestingController);
    authService = TestBed.inject(AuthService);
    router = TestBed.inject(Router);
  });

  afterEach(() => {
    httpMock.verify();
    sessionStorage.clear();
  });

  it('should redirect unauthenticated or CLIENT users to login', () => {
    const anonResult = TestBed.runInInjectionContext(() =>
      organizerGuard({} as never, {} as never),
    );
    expect(anonResult instanceof UrlTree).toBe(true);
    expect(router.serializeUrl(anonResult as UrlTree)).toContain('/login?returnTo=');

    authService.setToken(createUnsignedTestJwt(['CLIENT']));
    const clientResult = TestBed.runInInjectionContext(() =>
      organizerGuard({} as never, {} as never),
    );
    expect(clientResult instanceof UrlTree).toBe(true);
    expect(router.serializeUrl(clientResult as UrlTree)).toContain('denied=true');
  });

  it('should allow ORGANISATEUR and ADMIN roles', () => {
    authService.setToken(createUnsignedTestJwt(['ORGANISATEUR']));
    expect(TestBed.runInInjectionContext(() => organizerGuard({} as never, {} as never))).toBe(true);

    authService.setToken(createUnsignedTestJwt(['ADMIN']));
    expect(TestBed.runInInjectionContext(() => organizerGuard({} as never, {} as never))).toBe(true);
  });

  it('should attach Authorization header only on Gateway requests when authenticated', () => {
    const token = createUnsignedTestJwt(['ORGANISATEUR']);
    authService.setToken(token);

    http.get('/event-service/api/v1/admin/events').subscribe();
    const gatewayReq = httpMock.expectOne('/event-service/api/v1/admin/events');
    expect(gatewayReq.request.headers.get('Authorization')).toBe(`Bearer ${token}`);
    gatewayReq.flush([]);

    http.get('https://example.com/public.json').subscribe();
    const externalReq = httpMock.expectOne('https://example.com/public.json');
    expect(externalReq.request.headers.has('Authorization')).toBe(false);
    externalReq.flush({});
  });
});
