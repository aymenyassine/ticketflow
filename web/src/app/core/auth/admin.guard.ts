import { inject } from '@angular/core';
import { type CanActivateFn, Router } from '@angular/router';

import { AuthService } from './auth.service';

export const adminGuard: CanActivateFn = (_, state) => {
  const authService = inject(AuthService);
  if (authService.isAuthenticated() && authService.hasAnyRole(['ADMIN'])) {
    return true;
  }
  const router = inject(Router);
  return router.createUrlTree(['/login'], {
    queryParams: {
      returnTo: state?.url ?? '/admin/users',
      ...(authService.isAuthenticated() ? { denied: true } : {}),
    },
  });
};
