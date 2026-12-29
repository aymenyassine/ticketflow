import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { customerRequest } from './customer-request';
import { NotificationChannel } from './customer-api.service';

export interface NotificationResponse {
  id: string;
  eventId: string;
  eventType: string;
  channel: NotificationChannel;
  purpose: string;
  status: string;
  correlationId: string | null;
  subject: string | null;
  createdAt: string;
  sentAt: string | null;
}
@Injectable({ providedIn: 'root' })
export class NotificationApiService {
  private http = inject(HttpClient);
  mine() {
    return customerRequest(
      this.http.get<NotificationResponse[]>('/notification-service/api/v1/notifications/me'),
    );
  }
}
