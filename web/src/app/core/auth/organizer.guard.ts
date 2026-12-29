import { inject } from '@angular/core';
import { type CanActivateFn, Router } from '@angular/router';

import { AuthService } from './auth.service';

export const ORGANIZER_ROLES: readonly string[] = ['ORGANISATEUR', 'ADMIN'];

export const organizerGuard: CanActivateFn = (_, state) => {
  const authService = inject(AuthService);
  if (authService.isAuthenticated() && authService.hasAnyRole(ORGANIZER_ROLES)) {
    return true;
  }
  const router = inject(Router);
  return router.createUrlTree(['/login'], { queryParams: { returnTo: state?.url ?? '/admin/events', ...(authService.isAuthenticated() ? { denied: true } : {}) } });
};
