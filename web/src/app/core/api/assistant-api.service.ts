import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { catchError, type Observable, throwError } from 'rxjs';

import { normalizeApiError } from './event-api.service';

export interface TelegramLinkResponse {
  code: string;
  expiresAt: string;
}

@Injectable({ providedIn: 'root' })
export class AssistantApiService {
  private readonly http = inject(HttpClient);
  private readonly telegramLinkUrl = '/ai-assistant-service/api/v1/assistant/telegram/link';

  generateTelegramLink(): Observable<TelegramLinkResponse> {
    return this.http
      .post<TelegramLinkResponse>(this.telegramLinkUrl, null)
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }

  revokeTelegramLink(): Observable<void> {
    return this.http
      .delete<void>(this.telegramLinkUrl)
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }
}
