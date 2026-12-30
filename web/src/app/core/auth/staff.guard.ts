import { inject } from '@angular/core';
import { type CanActivateFn, Router } from '@angular/router';

import { AuthService } from './auth.service';

export const staffGuard: CanActivateFn = (_, state) => {
  const authService = inject(AuthService);
  if (authService.isAuthenticated() && authService.hasAnyRole(['STAFF'])) {
    return true;
  }
  const router = inject(Router);
  return router.createUrlTree(['/login'], {
    queryParams: {
      returnTo: state?.url ?? '/staff/scan',
      ...(authService.isAuthenticated() ? { denied: true } : {}),
    },
  });
};
