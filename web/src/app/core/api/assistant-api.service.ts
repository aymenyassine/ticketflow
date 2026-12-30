import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { catchError, type Observable, throwError } from 'rxjs';

import { normalizeApiError } from './event-api.service';

export interface TelegramLinkResponse {
  code: string;
  expiresAt: string;
}

export interface AssistantChatRequest {
  readonly message: string;
  readonly sessionId?: string | null;
}

export interface AssistantChatResponse {
  readonly sessionId: string;
  readonly reply: string;
  readonly toolUsed: boolean;
  readonly toolName: string | null;
  readonly generatedAt: string;
}

@Injectable({ providedIn: 'root' })
export class AssistantApiService {
  private readonly http = inject(HttpClient);
  private readonly baseUrl = '/ai-assistant-service/api/v1/assistant';
  private readonly telegramLinkUrl = `${this.baseUrl}/telegram/link`;

  chat(request: AssistantChatRequest): Observable<AssistantChatResponse> {
    return this.http
      .post<AssistantChatResponse>(`${this.baseUrl}/chat`, request)
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }

  resetSession(sessionId: string): Observable<void> {
    return this.http
      .delete<void>(`${this.baseUrl}/sessions/${encodeURIComponent(sessionId.trim())}`)
      .pipe(catchError((error: unknown) => throwError(() => normalizeApiError(error))));
  }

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
