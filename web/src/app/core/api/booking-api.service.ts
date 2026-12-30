import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { catchError, type Observable, throwError } from 'rxjs';

import { normalizeApiError } from './event-api.service';
import { customerRequest } from './customer-request';

export interface CreateBookingRequest {
  eventId: string;
  tierId?: string;
  quantity: number;
  idempotencyKey: string;
}

export interface BookingResponse {
  id: string;
  customerId: number;
  eventId: string;
  eventTitle: string;
  quantity: number;
  unitPrice: number;
  totalPrice: number;
  status: BookingStatus;
  createdAt: string;
  expiresAt: string | null;
  idempotencyKey: string | null;
  lines: {
    id: string;
    eventId: string;
    tierId: string | null;
    inventoryHoldId: string | null;
    quantity: number;
    unitPrice: number;
    eventTitle: string;
    tierLabel: string | null;
  }[];
}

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

  create({ eventId, tierId, quantity, idempotencyKey }: CreateBookingRequest) {
    return customerRequest(
      this.http.post<BookingResponse>(this.baseUrl, {
        eventId, ...(tierId ? { tierId } : {}), quantity, idempotencyKey,
      }),
    );
  }

  mine() {
    return customerRequest(this.http.get<BookingResponse[]>(this.baseUrl + '/me'));
  }

  get(id: string) {
    return customerRequest(this.http.get<BookingResponse>(this.bookingUrl(id)));
  }

  getBookingHold(id: string): Observable<BookingHoldResponse> {
    return this.http
      .get<BookingHoldResponse>(`${this.bookingUrl(id)}/hold`)
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }

  cancelBooking(id: string, ticketIds?: readonly string[]): Observable<unknown> {
    const body = ticketIds && ticketIds.length > 0 ? { ticketIds } : null;
    return this.http
      .post<unknown>(`${this.bookingUrl(id)}/cancel`, body)
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }

  private bookingUrl(id: string): string {
    return `${this.baseUrl}/${encodeURIComponent(id.trim())}`;
  }
}
