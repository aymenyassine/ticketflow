import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { AssistantChatComponent } from './assistant-chat.component';

describe('AssistantChatComponent', () => {
  let httpMock: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [AssistantChatComponent],
      providers: [provideHttpClient(), provideHttpClientTesting()],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('sends a chat message to /ai-assistant-service/api/v1/assistant/chat and resets session', () => {
    const fixture = TestBed.createComponent(AssistantChatComponent);
    fixture.detectChanges();

    fixture.componentInstance.chatForm.controls.message.setValue('Quels concerts ce soir ?');
    fixture.componentInstance.submitMessage();

    const chatReq = httpMock.expectOne('/ai-assistant-service/api/v1/assistant/chat');
    expect(chatReq.request.method).toBe('POST');
    expect(chatReq.request.body.message).toBe('Quels concerts ce soir ?');
    chatReq.flush({
      sessionId: 'sess-42',
      reply: 'Voici 2 concerts disponibles à Casablanca.',
      toolUsed: true,
      toolName: 'search_public_events',
      generatedAt: '2026-12-30T00:00:00Z',
    });
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('Voici 2 concerts disponibles à Casablanca.');
    expect(fixture.nativeElement.textContent).toContain('search_public_events');

    fixture.componentInstance.resetConversation();
    const resetReq = httpMock.expectOne('/ai-assistant-service/api/v1/assistant/sessions/sess-42');
    expect(resetReq.request.method).toBe('DELETE');
    resetReq.flush(null, { status: 204, statusText: 'No Content' });
    fixture.detectChanges();

    expect(fixture.componentInstance.messages().length).toBe(0);
  });
});
