import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { AuthService } from './auth.service';

export const customerAreaGuard: CanActivateFn = (_, state) => {
  const auth = inject(AuthService);
  const router = inject(Router);
  if (!auth.isAuthenticated() || (auth.expiresAt() ?? Infinity) <= Date.now()) {
    auth.clearSession();
    return router.createUrlTree(['/login'], { queryParams: { returnTo: state.url } });
  }
  return auth.subject() && auth.hasAnyRole(['CLIENT'])
    ? true
    : router.createUrlTree(['/login'], { queryParams: { denied: true, returnTo: state.url } });
};
