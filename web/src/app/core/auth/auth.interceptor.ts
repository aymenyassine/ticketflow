import { type HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';

import { AuthService } from './auth.service';

const GATEWAY_PREFIXES: readonly string[] = [
  '/event-service/',
  '/customer-service/',
  '/booking-service/',
  '/payment-service/',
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

  return next(authenticatedReq);
};
