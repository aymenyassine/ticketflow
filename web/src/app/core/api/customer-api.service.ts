import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { customerRequest } from './customer-request';

export interface CustomerRequest {
  firstName: string;
  lastName: string;
  email: string;
  phone?: string;
}
export interface CustomerResponse {
  id: number;
  firstName: string;
  lastName: string;
  email: string;
  phone: string | null;
  displayName: string | null;
  status: 'ACTIVE' | 'CLOSED';
  createdAt: string;
  closedAt: string | null;
  anonymizedAt: string | null;
}
export type NotificationChannel = 'EMAIL' | 'TELEGRAM' | 'IN_APP';
export interface CustomerPreferences {
  locale: 'fr' | 'en' | 'ar';
  transactionalEmails: boolean;
  informationalEmails: boolean;
  channels: Record<NotificationChannel, boolean>;
}
export interface ProfilePatch extends Partial<CustomerRequest> { displayName?: string; }
@Injectable({ providedIn: 'root' })
export class CustomerApiService {
  private http = inject(HttpClient);
  private url = '/customer-service/api/v1/customers/me';
  me() {
    return customerRequest(this.http.get<CustomerResponse>(this.url));
  }
  update(profile: ProfilePatch) {
    return customerRequest(this.http.patch<CustomerResponse>(this.url, profile));
  }
  preferences() {
    return customerRequest(this.http.get<CustomerPreferences>(this.url + '/preferences'));
  }
  updatePreferences(preferences: CustomerPreferences) {
    return customerRequest(this.http.put<CustomerPreferences>(this.url + '/preferences', preferences));
  }
  close() {
    return customerRequest(this.http.delete<void>(this.url));
  }
  create(profile: CustomerRequest) {
    return customerRequest(this.http.post<CustomerResponse>(this.url, profile));
  }
}
