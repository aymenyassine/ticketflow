import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { catchError, type Observable, throwError } from 'rxjs';

import { normalizeApiError } from './event-api.service';

export type BookingStatus = 'PENDING' | 'CONFIRMED' | 'CANCELLED' | 'EXPIRED';

export type PublicHoldState =
  | 'HELD'
  | 'COMMITTING'
  | 'COMMITTED'
  | 'RELEASE_PENDING'
  | 'RELEASED'
  | 'EXPIRED';

export interface BookingHoldResponse {
  readonly bookingId: string;
  readonly status: BookingStatus;
  /** `null` lorsque la réservation n'utilise pas l'inventaire distribué d'Event. */
  readonly holdState: PublicHoldState | null;
  readonly expiresAt: string | null;
  readonly payable: boolean;
  readonly serverTime: string;
}

@Injectable({ providedIn: 'root' })
export class BookingApiService {
  private readonly http = inject(HttpClient);
  private readonly baseUrl = '/booking-service/api/v1/bookings';

  getBookingHold(id: string): Observable<BookingHoldResponse> {
    return this.http
      .get<BookingHoldResponse>(`${this.bookingUrl(id)}/hold`)
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }

  cancelBooking(id: string): Observable<unknown> {
    return this.http
      .post<unknown>(`${this.bookingUrl(id)}/cancel`, null)
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }

  private bookingUrl(id: string): string {
    return `${this.baseUrl}/${encodeURIComponent(id.trim())}`;
  }
}
