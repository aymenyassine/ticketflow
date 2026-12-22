import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { catchError, type Observable, throwError } from 'rxjs';

export type Availability = 'AVAILABLE' | 'LIMITED' | 'SOLD_OUT';

export type PublicEventSort =
  | 'startAt,asc'
  | 'startAt,desc'
  | 'price,asc'
  | 'price,desc'
  | 'title,asc'
  | 'title,desc';

export interface PublicEventSearchParams {
  readonly q?: string;
  readonly city?: string;
  readonly category?: string;
  readonly from?: string;
  readonly to?: string;
  readonly minPrice?: number;
  readonly maxPrice?: number;
  readonly page?: number;
  readonly size?: number;
  readonly sort?: PublicEventSort;
}

export interface PublicEventResponse {
  readonly id: string;
  readonly title: string;
  readonly startsAt: string;
  readonly endsAt: string | null;
  readonly city: string | null;
  readonly categoryId: string | null;
  readonly categoryName: string | null;
  readonly startingPrice: number;
  readonly availability: Availability;
  readonly catalogVersion: number;
}

export interface PublicEventPage {
  readonly content: readonly PublicEventResponse[];
  readonly page: number;
  readonly size: number;
  readonly totalElements: number;
  readonly totalPages: number;
  readonly sort: string;
}

export interface EventTierResponse {
  readonly id: string;
  readonly name: string;
  readonly price: number;
  readonly maxPerOrder: number;
  readonly salesStart: string | null;
  readonly salesEnd: string | null;
  readonly availability: Availability;
}

export interface EventResponse {
  readonly id: string;
  readonly title: string;
  readonly description: string | null;
  readonly venue: string;
  readonly startsAt: string;
  readonly price: number;
  readonly capacity: number;
  readonly status: string;
  readonly createdAt: string;
  readonly venueId: string | null;
  readonly city: string | null;
  readonly categoryId: string | null;
  readonly category: string | null;
  readonly endsAt: string | null;
  readonly catalogVersion: number;
  readonly tiers: readonly EventTierResponse[];
}

export type ApiErrorKind =
  | 'BAD_REQUEST'
  | 'UNAUTHORIZED'
  | 'FORBIDDEN'
  | 'NOT_FOUND'
  | 'CONFLICT'
  | 'SERVICE_UNAVAILABLE'
  | 'NETWORK'
  | 'HTTP_ERROR';

export interface ApiError {
  readonly kind: ApiErrorKind;
  readonly status: number | null;
  readonly title: string;
  readonly detail: string;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function readStringField(record: Record<string, unknown>, key: string): string | null {
  const value = record[key];
  return typeof value === 'string' && value.trim().length > 0 ? value.trim() : null;
}

export function isApiError(value: unknown): value is ApiError {
  if (!isRecord(value)) {
    return false;
  }
  return (
    typeof value['kind'] === 'string' &&
    (value['status'] === null || typeof value['status'] === 'number') &&
    typeof value['title'] === 'string' &&
    typeof value['detail'] === 'string'
  );
}

function extractProblemDetail(errorBody: unknown): { title: string | null; detail: string | null } {
  if (typeof errorBody === 'string' && errorBody.trim().length > 0) {
    try {
      const parsed: unknown = JSON.parse(errorBody);
      if (isRecord(parsed)) {
        return {
          title: readStringField(parsed, 'title'),
          detail: readStringField(parsed, 'detail') ?? readStringField(parsed, 'message'),
        };
      }
    } catch {
      return { title: null, detail: errorBody.trim() };
    }
  }
  if (isRecord(errorBody)) {
    return {
      title: readStringField(errorBody, 'title'),
      detail: readStringField(errorBody, 'detail') ?? readStringField(errorBody, 'message'),
    };
  }
  return { title: null, detail: null };
}

export function normalizeApiError(error: unknown): ApiError {
  if (!(error instanceof HttpErrorResponse)) {
    return {
      kind: 'NETWORK',
      status: null,
      title: 'Erreur réseau',
      detail: 'Impossible de contacter le serveur. Vérifiez votre connexion.',
    };
  }

  if (error.status === 0) {
    return {
      kind: 'NETWORK',
      status: 0,
      title: 'Passerelle inaccessible',
      detail: 'Le serveur ou la passerelle API est momentanément inaccessible.',
    };
  }

  const problem = extractProblemDetail(error.error);

  if (error.status === 400) {
    return {
      kind: 'BAD_REQUEST',
      status: 400,
      title: problem.title ?? 'Paramètres invalides',
      detail: problem.detail ?? 'Veuillez vérifier les données saisies.',
    };
  }

  if (error.status === 401) {
    return {
      kind: 'UNAUTHORIZED',
      status: 401,
      title: problem.title ?? 'Session expirée ou absente',
      detail: problem.detail ?? 'Authentification requise pour accéder à cette ressource.',
    };
  }

  if (error.status === 403) {
    return {
      kind: 'FORBIDDEN',
      status: 403,
      title: problem.title ?? 'Accès refusé',
      detail: problem.detail ?? "Vous n'avez pas les droits requis (ORGANISATEUR ou ADMIN).",
    };
  }

  if (error.status === 404) {
    return {
      kind: 'NOT_FOUND',
      status: 404,
      title: problem.title ?? 'Événement introuvable',
      detail: problem.detail ?? "L'événement demandé n'existe pas ou n'est pas accessible.",
    };
  }

  if (error.status === 409) {
    return {
      kind: 'CONFLICT',
      status: 409,
      title: problem.title ?? 'Conflit de version ou d’état',
      detail: problem.detail ?? "L'événement a été modifié entre-temps ou son état interdit cette action.",
    };
  }

  if (error.status === 503) {
    return {
      kind: 'SERVICE_UNAVAILABLE',
      status: 503,
      title: problem.title ?? 'Service indisponible',
      detail: problem.detail ?? 'Le service catalogue est temporairement indisponible. Réessayez plus tard.',
    };
  }

  return {
    kind: 'HTTP_ERROR',
    status: error.status,
    title: problem.title ?? `Erreur HTTP ${error.status}`,
    detail: problem.detail ?? 'Une erreur inattendue est survenue lors de la communication avec le catalogue.',
  };
}

function buildSearchParams(params: PublicEventSearchParams): HttpParams {
  let httpParams = new HttpParams();

  const textEntries: readonly [string, string | undefined][] = [
    ['q', params.q],
    ['city', params.city],
    ['category', params.category],
    ['from', params.from],
    ['to', params.to],
    ['sort', params.sort],
  ];

  for (const [key, rawValue] of textEntries) {
    if (typeof rawValue === 'string') {
      const trimmed = rawValue.trim();
      if (trimmed.length > 0) {
        httpParams = httpParams.set(key, trimmed);
      }
    }
  }

  const numericEntries: readonly [string, number | undefined][] = [
    ['minPrice', params.minPrice],
    ['maxPrice', params.maxPrice],
    ['page', params.page],
    ['size', params.size],
  ];

  for (const [key, value] of numericEntries) {
    if (typeof value === 'number' && Number.isFinite(value)) {
      httpParams = httpParams.set(key, String(value));
    }
  }

  return httpParams;
}

@Injectable({ providedIn: 'root' })
export class EventApiService {
  private readonly http = inject(HttpClient);
  private readonly baseUrl = '/event-service/api/v1/events';

  searchPublicEvents(params: PublicEventSearchParams = {}): Observable<PublicEventPage> {
    const httpParams = buildSearchParams(params);
    return this.http
      .get<PublicEventPage>(this.baseUrl, { params: httpParams })
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }

  getPublicEvent(id: string): Observable<EventResponse> {
    const encodedId = encodeURIComponent(id.trim());
    return this.http
      .get<EventResponse>(`${this.baseUrl}/${encodedId}`)
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }
}
