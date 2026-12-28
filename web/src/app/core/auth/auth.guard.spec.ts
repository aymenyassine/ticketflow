import { TestBed } from '@angular/core/testing';
import { provideRouter, Router, UrlTree } from '@angular/router';

import { authGuard } from './auth.guard';
import { ACCESS_TOKEN_STORAGE_KEY, AuthService } from './auth.service';

function encodeBase64Url(value: string): string {
  const bytes = new TextEncoder().encode(value);
  let binary = '';
  for (const byte of bytes) {
    binary += String.fromCharCode(byte);
  }
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '');
}

function createUnsignedTestJwt(payload: Record<string, unknown>): string {
  const header = encodeBase64Url(JSON.stringify({ alg: 'none', typ: 'JWT' }));
  const body = encodeBase64Url(JSON.stringify(payload));
  return `${header}.${body}.sig`;
}

describe('authGuard and AuthService', () => {
  beforeEach(() => {
    sessionStorage.clear();
    TestBed.configureTestingModule({
      providers: [provideRouter([])],
    });
  });

  afterEach(() => {
    sessionStorage.clear();
  });

  it('should redirect unauthenticated users to /catalog', () => {
    const router = TestBed.inject(Router);
    const result = TestBed.runInInjectionContext(() =>
      authGuard({} as never, {} as never),
    );

    expect(result instanceof UrlTree).toBe(true);
    expect(router.serializeUrl(result as UrlTree)).toBe('/catalog');
  });

  it('should allow authenticated users with valid JWT and decode roles', () => {
    const authService = TestBed.inject(AuthService);
    const futureExp = Math.floor(Date.now() / 1000) + 3600;
    const token = createUnsignedTestJwt({
      sub: 'user-123',
      exp: futureExp,
      realm_access: { roles: ['CLIENT', 'ORGANISATEUR'] },
    });

    expect(authService.setToken(token)).toBe(true);
    expect(sessionStorage.getItem(ACCESS_TOKEN_STORAGE_KEY)).toBe(token);
    expect(authService.isAuthenticated()).toBe(true);
    expect(authService.subject()).toBe('user-123');
    expect(authService.roles()).toEqual(['CLIENT', 'ORGANISATEUR']);
    expect(authService.hasAnyRole(['ADMIN', 'CLIENT'])).toBe(true);
    expect(authService.hasAnyRole(['ADMIN'])).toBe(false);

    const guardResult = TestBed.runInInjectionContext(() =>
      authGuard({} as never, {} as never),
    );
    expect(guardResult).toBe(true);

    authService.clearSession();
    expect(authService.isAuthenticated()).toBe(false);
    expect(sessionStorage.getItem(ACCESS_TOKEN_STORAGE_KEY)).toBeNull();
  });

  it('should reject expired or malformed tokens', () => {
    const authService = TestBed.inject(AuthService);
    const expiredToken = createUnsignedTestJwt({
      sub: 'user-expired',
      exp: Math.floor(Date.now() / 1000) - 60,
    });

    expect(authService.setToken(expiredToken)).toBe(false);
    expect(authService.isAuthenticated()).toBe(false);

    expect(authService.setToken('not-a-jwt')).toBe(false);
    expect(authService.isAuthenticated()).toBe(false);
  });
});
