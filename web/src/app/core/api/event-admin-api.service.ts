import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { catchError, type Observable, throwError } from 'rxjs';

import { type EventResponse, normalizeApiError } from './event-api.service';

export interface EventTierRequest {
  readonly name: string;
  readonly price: number;
  readonly capacity: number;
  readonly maxPerOrder: number;
  readonly salesStart: string;
  readonly salesEnd: string;
}

export interface CreateEventRequest {
  readonly title: string;
  readonly description: string;
  readonly venue?: string;
  readonly startsAt: string;
  readonly price?: number;
  readonly capacity: number;
  readonly venueId?: string;
  readonly categoryId?: string;
  readonly endsAt?: string;
  readonly tiers?: readonly EventTierRequest[];
}

export interface UpdateEventRequest extends CreateEventRequest {
  readonly version: number;
}

export interface AdminEventResponse extends EventResponse {
  readonly version: number;
  readonly tiers: readonly (EventResponse['tiers'][number] & { readonly capacity?: number })[];
}

export interface VenueView {
  readonly id: string;
  readonly name: string;
  readonly city: string;
  readonly address: string | null;
}

export interface CategoryView {
  readonly id: string;
  readonly name: string;
}

@Injectable({ providedIn: 'root' })
export class EventAdminApiService {
  private readonly http = inject(HttpClient);
  private readonly baseUrl = '/event-service/api/v1/admin/events';

  listAdminEvents(): Observable<readonly AdminEventResponse[]> {
    return this.http
      .get<readonly AdminEventResponse[]>(this.baseUrl)
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }

  getAdminEvent(id: string): Observable<AdminEventResponse> {
    const encodedId = encodeURIComponent(id.trim());
    return this.http
      .get<AdminEventResponse>(`${this.baseUrl}/${encodedId}`)
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }

  createEvent(request: CreateEventRequest): Observable<AdminEventResponse> {
    return this.http
      .post<AdminEventResponse>(this.baseUrl, request)
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }

  updateEvent(id: string, request: UpdateEventRequest): Observable<AdminEventResponse> {
    const encodedId = encodeURIComponent(id.trim());
    return this.http
      .put<AdminEventResponse>(`${this.baseUrl}/${encodedId}`, request)
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }

  publishEvent(id: string): Observable<AdminEventResponse> {
    const encodedId = encodeURIComponent(id.trim());
    return this.http
      .post<AdminEventResponse>(`${this.baseUrl}/${encodedId}/publish`, {})
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }

  closeEvent(id: string): Observable<AdminEventResponse> {
    const encodedId = encodeURIComponent(id.trim());
    return this.http
      .post<AdminEventResponse>(`${this.baseUrl}/${encodedId}/close`, {})
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }

  listVenues(): Observable<readonly VenueView[]> {
    return this.http
      .get<readonly VenueView[]>(`${this.baseUrl}/venues`)
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }

  createVenue(request: { name: string; city: string; address?: string }): Observable<VenueView> {
    return this.http
      .post<VenueView>(`${this.baseUrl}/venues`, request)
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }

  listCategories(): Observable<readonly CategoryView[]> {
    return this.http
      .get<readonly CategoryView[]>(`${this.baseUrl}/categories`)
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }

  createCategory(request: { name: string }): Observable<CategoryView> {
    return this.http
      .post<CategoryView>(`${this.baseUrl}/categories`, request)
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }
}
