import { HttpClient, HttpParams } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { catchError, type Observable, throwError } from 'rxjs';

import { normalizeApiError } from './event-api.service';

export interface SalesReportResponse {
  readonly from: string;
  readonly to: string;
  readonly scope: string;
  readonly totalBookings: number;
  readonly confirmedBookings: number;
  readonly cancelledBookings: number;
  readonly pendingBookings: number;
  readonly totalRevenue: number;
  readonly currency: string;
  readonly generatedAt: string;
}

export interface EventCapacityLine {
  readonly eventId: string;
  readonly eventTitle: string;
  readonly totalSeats: number;
  readonly reservedSeats: number;
  readonly availableSeats: number;
  readonly occupancyRate: number;
}

export interface CapacityReportResponse {
  readonly from: string;
  readonly to: string;
  readonly scope: string;
  readonly events: readonly EventCapacityLine[];
  readonly generatedAt: string;
}

@Injectable({ providedIn: 'root' })
export class ReportApiService {
  private readonly http = inject(HttpClient);
  private readonly baseUrl = '/booking-service/api/v1/reports';

  getSalesReport(from: string, to: string): Observable<SalesReportResponse> {
    return this.http
      .get<SalesReportResponse>(`${this.baseUrl}/sales`, {
        params: this.buildRangeParams(from, to),
      })
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }

  getCapacityReport(from: string, to: string): Observable<CapacityReportResponse> {
    return this.http
      .get<CapacityReportResponse>(`${this.baseUrl}/capacity`, {
        params: this.buildRangeParams(from, to),
      })
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }

  private buildRangeParams(from: string, to: string): HttpParams {
    return new HttpParams().set('from', from).set('to', to);
  }
}
