import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { customerRequest } from './customer-request';

export interface CreatePaymentAttemptRequest {
  bookingId: string;
  idempotencyKey: string;
  simulatedOutcome?: 'SUCCESS' | 'FAIL';
}
export interface PaymentAttemptResponse {
  id: string;
  bookingId: string;
  customerId: number;
  amount: number;
  currency: string;
  status: 'PENDING' | 'SUCCEEDED' | 'FAILED';
  idempotencyKey: string;
  providerReference: string | null;
  failureReason: string | null;
  createdAt: string;
  updatedAt: string;
}
@Injectable({ providedIn: 'root' })
export class PaymentApiService {
  private http = inject(HttpClient);
  private url = '/payment-service/api/v1/payments/attempts';
  mine() {
    return customerRequest(this.http.get<PaymentAttemptResponse[]>(this.url));
  }
  get(id: string) {
    return customerRequest(this.http.get<PaymentAttemptResponse>(this.url + '/' + encodeURIComponent(id)));
  }
  create({ bookingId, idempotencyKey, simulatedOutcome }: CreatePaymentAttemptRequest) {
    return customerRequest(
      this.http.post<PaymentAttemptResponse>(this.url, {
        bookingId,
        idempotencyKey,
        ...(simulatedOutcome ? { simulatedOutcome } : {}),
      }),
    );
  }
}
