import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { customerRequest } from './customer-request';

export interface PersonalTicket {
  id: string;
  bookingId: string;
  eventId: string;
  issuedAt: string;
  status: 'VALID' | 'USED' | 'CANCELLED';
  code: string | null;
}
@Injectable({ providedIn: 'root' })
export class TicketApiService {
  private http = inject(HttpClient);
  mine() {
    return customerRequest(this.http.get<PersonalTicket[]>('/ticket-service/api/v1/tickets/me'));
  }
}
