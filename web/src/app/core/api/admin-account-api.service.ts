import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { catchError, type Observable, throwError } from 'rxjs';

import { normalizeApiError } from './event-api.service';

export type TicketFlowRole = 'CLIENT' | 'ORGANISATEUR' | 'STAFF' | 'SUPPORT' | 'ADMIN';

export interface AdminAccount {
  readonly id: string;
  readonly username: string;
  readonly firstName: string | null;
  readonly lastName: string | null;
  readonly email: string | null;
  readonly enabled: boolean;
  readonly roles: readonly string[];
  readonly customerId: number | null;
  readonly customerStatus: string | null;
}

export interface CreateAdminAccountRequest {
  readonly username: string;
  readonly firstName: string;
  readonly lastName: string;
  readonly email: string;
  readonly password: string;
  readonly role: TicketFlowRole;
  readonly phone?: string;
  readonly ticketEvents?: readonly string[];
}

@Injectable({ providedIn: 'root' })
export class AdminAccountApiService {
  private readonly http = inject(HttpClient);
  private readonly baseUrl = '/customer-service/api/v1/customers/accounts';

  listAccounts(): Observable<readonly AdminAccount[]> {
    return this.http
      .get<readonly AdminAccount[]>(this.baseUrl)
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }

  createAccount(request: CreateAdminAccountRequest): Observable<AdminAccount> {
    return this.http
      .post<AdminAccount>(this.baseUrl, request)
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }

  updateRole(userId: string, role: TicketFlowRole): Observable<AdminAccount> {
    const encodedId = encodeURIComponent(userId.trim());
    return this.http
      .put<AdminAccount>(`${this.baseUrl}/${encodedId}/role`, { role })
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }
}
