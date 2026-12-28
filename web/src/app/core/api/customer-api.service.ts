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
@Injectable({ providedIn: 'root' })
export class CustomerApiService {
  private http = inject(HttpClient);
  private url = '/customer-service/api/v1/customers/me';
  me() {
    return customerRequest(this.http.get<CustomerResponse>(this.url));
  }
  create(profile: CustomerRequest) {
    return customerRequest(this.http.post<CustomerResponse>(this.url, profile));
  }
}
