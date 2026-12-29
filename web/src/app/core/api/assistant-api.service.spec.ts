import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { AssistantApiService, type TelegramLinkResponse } from './assistant-api.service';
import { type ApiError } from './event-api.service';

const TELEGRAM_LINK_URL = '/ai-assistant-service/api/v1/assistant/telegram/link';

describe('AssistantApiService', () => {
  let service: AssistantApiService;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(AssistantApiService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('should generate a Telegram link code with POST through the Gateway', () => {
    const payload: TelegramLinkResponse = {
      code: 'TF-948271',
      expiresAt: '2026-12-29T13:15:00Z',
    };
    let received: TelegramLinkResponse | undefined;

    service.generateTelegramLink().subscribe((response) => {
      received = response;
    });

    const req = httpMock.expectOne(TELEGRAM_LINK_URL);
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toBeNull();
    req.flush(payload);
    expect(received).toEqual(payload);
  });

  it('should revoke a Telegram link with DELETE through the Gateway', () => {
    let completed = false;

    service.revokeTelegramLink().subscribe({
      complete: () => {
        completed = true;
      },
    });

    const req = httpMock.expectOne(TELEGRAM_LINK_URL);
    expect(req.request.method).toBe('DELETE');
    req.flush(null, { status: 204, statusText: 'No Content' });
    expect(completed).toBe(true);
  });

  it('should normalize errors from generateTelegramLink', () => {
    let error: ApiError | undefined;

    service.generateTelegramLink().subscribe({
      error: (err: ApiError) => {
        error = err;
      },
    });

    httpMock
      .expectOne(TELEGRAM_LINK_URL)
      .flush({ detail: 'Service unavailable' }, { status: 503, statusText: 'Service Unavailable' });

    expect(error?.kind).toBe('SERVICE_UNAVAILABLE');
    expect(error?.status).toBe(503);
    expect(error?.detail).toBe('Service unavailable');
  });

  it('should normalize errors from revokeTelegramLink', () => {
    let error: ApiError | undefined;

    service.revokeTelegramLink().subscribe({
      error: (err: ApiError) => {
        error = err;
      },
    });

    httpMock
      .expectOne(TELEGRAM_LINK_URL)
      .flush(null, { status: 404, statusText: 'Not Found' });

    expect(error?.kind).toBe('NOT_FOUND');
    expect(error?.status).toBe(404);
  });
});
