import { HttpErrorResponse } from '@angular/common/http';
import { catchError, Observable, throwError } from 'rxjs';
import { normalizeApiError, isApiError } from './event-api.service';

export function customerRequest<T>(request: Observable<T>) {
  return request.pipe(
    catchError((error: unknown) => {
      const correlationId =
        error instanceof HttpErrorResponse
          ? error.headers.get('X-Correlation-ID')?.split(',')[0].trim() ||
            error.error?.correlationId
          : null;
      return throwError(() => ({ ...normalizeApiError(error), correlationId }));
    }),
  );
}

// rxResource wraps non-Error values (including the existing ApiError DTO).
export function resourceError(error: unknown) {
  return error instanceof Error && isApiError(error.cause) ? error.cause : error;
}

export function customerError(value: unknown) {
  const error = resourceError(value);
  if (!isApiError(error)) return 'Opération impossible. Réessayez.';
  const messages: Record<number, string> = {
    0: 'Connexion interrompue. Vérifiez le résultat avant de réessayer.',
    400: 'Vérifiez les informations saisies et la quantité.',
    401: 'Votre session a expiré.',
    403: 'Accès refusé. Vérifiez vos droits et votre profil.',
    404: 'Ressource indisponible ou introuvable.',
    409: /eligib/i.test(error.detail)
      ? 'Votre profil ne permet pas de réserver.'
      : 'Opération refusée. Vérifiez les places restantes, le tarif et l’état de votre demande.',
    503: 'Service temporairement indisponible. Réessayez.',
  };
  const reference =
    'correlationId' in error && typeof error.correlationId === 'string'
      ? ' Réf. ' + error.correlationId
      : '';
  return (messages[error.status ?? 0] ?? 'Une erreur est survenue. Réessayez.') + reference;
}
