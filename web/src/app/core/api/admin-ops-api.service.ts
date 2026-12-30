import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { catchError, type Observable, throwError } from 'rxjs';

import { type CustomerRequest, type CustomerResponse } from './customer-api.service';
import { normalizeApiError } from './event-api.service';

export interface HealthDashboardResponse {
  readonly timestamp: string;
  readonly gatewayStatus: string;
  readonly registeredServices?: Readonly<Record<string, number>>;
  readonly availableTelemetryMetrics?: readonly string[];
}

export interface AuditEntryView {
  readonly actor: string;
  readonly action: string;
  readonly resource: string;
  readonly timestamp: string;
  readonly correlationId: string | null;
  readonly outcome: string;
}

@Injectable({ providedIn: 'root' })
export class AdminOpsApiService {
  private readonly http = inject(HttpClient);
  private readonly customersUrl = '/customer-service/api/v1/customers';

  getHealthDashboard(): Observable<HealthDashboardResponse> {
    return this.http
      .get<HealthDashboardResponse>('/api/v1/admin/health-dashboard')
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }

  getAuditLog(): Observable<readonly AuditEntryView[]> {
    return this.http
      .get<readonly AuditEntryView[]>('/api/v1/admin/audit')
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }

  listCustomers(): Observable<readonly CustomerResponse[]> {
    return this.http
      .get<readonly CustomerResponse[]>(this.customersUrl)
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }

  createCustomer(request: CustomerRequest): Observable<CustomerResponse> {
    return this.http
      .post<CustomerResponse>(this.customersUrl, request)
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }

  updateCustomer(id: number, request: CustomerRequest): Observable<CustomerResponse> {
    return this.http
      .put<CustomerResponse>(`${this.customersUrl}/${id}`, request)
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }

  linkIdentity(id: number, subject: string): Observable<void> {
    return this.http
      .put<void>(`${this.customersUrl}/${id}/identity/${encodeURIComponent(subject.trim())}`, {})
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }

  deleteCustomer(id: number): Observable<void> {
    return this.http
      .delete<void>(`${this.customersUrl}/${id}`)
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }
}
