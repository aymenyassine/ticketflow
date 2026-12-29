import { type HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { Router } from '@angular/router';
import { tap } from 'rxjs';

import { AuthService } from './auth.service';

const GATEWAY_PREFIXES: readonly string[] = [
  '/event-service/',
  '/customer-service/',
  '/booking-service/',
  '/payment-service/',
  '/notification-service/',
  '/ticket-service/',
  '/ai-assistant-service/',
];

function isGatewayRequest(url: string): boolean {
  return GATEWAY_PREFIXES.some((prefix) => url.startsWith(prefix));
}

export const authInterceptor: HttpInterceptorFn = (req, next) => {
  if (!isGatewayRequest(req.url) || req.headers.has('Authorization')) {
    return next(req);
  }

  const authService = inject(AuthService);
  if (!authService.isAuthenticated()) {
    return next(req);
  }

  const token = authService.token();
  if (!token) {
    return next(req);
  }

  const authenticatedReq = req.clone({
    setHeaders: {
      Authorization: `Bearer ${token}`,
    },
  });

  const router = inject(Router);
  if (!router.url.startsWith('/customer/')) {
    return next(authenticatedReq);
  }
  const request = authenticatedReq.headers.has('X-Correlation-ID')
    ? authenticatedReq
    : authenticatedReq.clone({ setHeaders: { 'X-Correlation-ID': crypto.randomUUID() } });
  return next(request).pipe(
    tap({
      error: (error) => {
        if (
          error.status === 401 &&
          authService.token() === token &&
          router.url.startsWith('/customer/')
        ) {
          authService.clearSession();
        }
      },
    }),
  );
};
