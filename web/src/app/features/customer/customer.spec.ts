import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter, withComponentInputBinding, UrlTree } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { vi } from 'vitest';
import { routes } from '../../app.routes';
import { AuthService } from '../../core/auth/auth.service';
import { authInterceptor } from '../../core/auth/auth.interceptor';
import { customerAreaGuard } from '../../core/auth/customer-area.guard';
import { customerReturn } from './login.component';
import { BookingComponent } from './booking.component';
import { PaymentComponent } from './payment.component';
import { HistoryComponent } from './history.component';
import { ProfileComponent } from './profile.component';
import { TicketDetailComponent, TicketListComponent } from './tickets.component';

const bookings = '/booking-service/api/v1/bookings';
const tickets = '/ticket-service/api/v1/tickets/me';
const payments = '/payment-service/api/v1/payments/attempts';
const profile = '/customer-service/api/v1/customers/me';
const eventUrl = '/event-service/api/v1/events/event';
const event = {
  id: 'event',
  title: 'Concert',
  startsAt: '2099-01-01T00:00:00Z',
  status: 'PUBLISHED',
  tiers: [{ id: 'tier', name: 'Balcon', price: 15, maxPerOrder: 3, availability: 'AVAILABLE' }],
};
const ticket = { id: 'ticket', bookingId: 'booking', status: 'VALID', code: 'opaque-personnel' };
const booking = {
  id: 'booking',
  eventTitle: 'Concert',
  status: 'PENDING',
  totalPrice: 30,
  quantity: 2,
  lines: [],
};
const refused = { status: 409, statusText: 'Conflict' };
const failure = { status: 503, statusText: 'Unavailable' };

describe('TF-024', () => {
  let http: HttpTestingController;
  let auth: AuthService;
  let router: Router;
  function login(role = 'CLIENT', exp = Date.now() / 1000 + 300) {
    auth.setToken(
      'abc.' +
        btoa(JSON.stringify({ sub: 'subject', realm_access: { roles: [role] }, exp })).replace(
          /=+$/,
          '',
        ) +
        '.sig',
    );
  }
  beforeEach(() => {
    sessionStorage.clear();
    TestBed.configureTestingModule({
      providers: [
        provideRouter(routes, withComponentInputBinding()),
        provideHttpClient(withInterceptors([authInterceptor])),
        provideHttpClientTesting(),
      ],
    });
    auth = TestBed.inject(AuthService);
    router = TestBed.inject(Router);
    http = TestBed.inject(HttpTestingController);
    login();
  });
  afterEach(() => {
    vi.useRealTimers();
    sessionStorage.clear();
    http.verify();
  });
  function guard() {
    const result = TestBed.runInInjectionContext(() =>
      customerAreaGuard({} as never, { url: '/customer/history' } as never),
    );
    return result === true ? 'ok' : router.serializeUrl(result as UrlTree);
  }
  async function render<T>(f: ComponentFixture<T>) {
    f.detectChanges();
    await Promise.resolve();
    await Promise.resolve();
    f.detectChanges();
    return (f.nativeElement as HTMLElement).textContent;
  }
  it('routes visitors to login with a local return path', () => {
    auth.clearSession();
    expect(guard()).toBe('/login?returnTo=%2Fcustomer%2Fhistory');
    expect(customerReturn('//evil.test')).toBe('/customer');
    expect(customerReturn('/customer/../admin')).toBe('/customer');
    expect(customerReturn('/customer/reserve/a?tier=b')).toBe('/customer/reserve/a?tier=b');
  });
  it('rejects a non-client without a redirect loop', () => {
    login('ADMIN');
    expect(guard()).toContain('denied=true');
  });
  it('rechecks expiry even when claims are cached', () => {
    vi.useFakeTimers({ toFake: ['Date'] });
    login('CLIENT', Date.now() / 1000 + 1);
    expect(guard()).toBe('ok');
    vi.setSystemTime(Date.now() + 2000);
    expect(guard()).toContain('/login');
    expect(auth.token()).toBeNull();
  });
  it('opens the guarded area and sends personal requests through Gateway', async () => {
    const harness = await RouterTestingHarness.create('/customer');
    harness.detectChanges();
    expect(router.url).toBe('/customer/history');
    const req = http.expectOne(tickets);
    expect(req.request.method).toBe('GET');
    expect(req.request.headers.get('Authorization')).toBe('Bearer ' + auth.token());
    expect(req.request.headers.get('X-Correlation-ID')).toBeTruthy();
    req.flush([]);
    http.expectOne(bookings + '/me').flush([]);
  });
  it('clears the session on a Gateway 401 and returns to login', async () => {
    const harness = await RouterTestingHarness.create('/customer/tickets');
    harness.detectChanges();
    const redirect = vi.spyOn(router, 'navigate').mockResolvedValue(true);
    http.expectOne(tickets).flush(null, { status: 401, statusText: 'Unauthorized' });
    harness.detectChanges();
    expect(auth.token()).toBeNull();
    expect(redirect).toHaveBeenCalledWith(['/login'], {
      replaceUrl: true,
      queryParams: { returnTo: '/customer/tickets' },
    });
  });
  it('links the published tier to the guarded booking form', async () => {
    const harness = await RouterTestingHarness.create('/events/event');
    http.expectOne(eventUrl).flush(event);
    harness.detectChanges();
    expect(
      harness.routeNativeElement?.querySelector('a[href*="reserve"]')?.getAttribute('href'),
    ).toBe('/customer/reserve/event?tier=tier');
  });
  it('rejects a mismatching OIDC state without exchanging the code', async () => {
    auth.clearSession();
    sessionStorage.setItem(
      'ticketflow.pkce',
      JSON.stringify({ state: 'original', created: Date.now() }),
    );
    const harness = await RouterTestingHarness.create('/login?state=other&code=unused');
    harness.detectChanges();
    expect(harness.routeNativeElement?.textContent).toContain('Connexion impossible');
    expect(auth.token()).toBeNull();
  });
  it('exchanges the authorization code with the stored verifier and restores the selected tier', async () => {
    const token = auth.token();
    auth.clearSession();
    const returnTo = '/customer/reserve/event?tier=tier';
    sessionStorage.setItem(
      'ticketflow.pkce',
      JSON.stringify({ state: 'expected', verifier: 'verifier', created: Date.now(), returnTo }),
    );
    const harness = await RouterTestingHarness.create('/login?state=expected&code=temporary');
    const req = http.expectOne(
      'http://localhost:8180/realms/ticketflow/protocol/openid-connect/token',
    );
    expect(req.request.body.get('code_verifier')).toBe('verifier');
    expect(req.request.body.get('code')).toBe('temporary');
    expect(req.request.body.has('client_secret')).toBe(false);
    expect(req.request.headers.has('Authorization')).toBe(false);
    req.flush({ access_token: token });
    await vi.waitFor(() => expect(router.url).toBe(returnTo));
    harness.detectChanges();
    http.expectOne(eventUrl).flush(event);
    http.expectOne(profile).flush({ status: 'ACTIVE' });
    await harness.fixture.whenStable();
    harness.detectChanges();
    expect(harness.routeNativeElement?.querySelector('select')?.value).toBe('tier');
    expect(sessionStorage.getItem('ticketflow.pkce')).toBeNull();
  });
  it('navigates from booking to payment, confirmed history and the personal ticket', async () => {
    const harness = await RouterTestingHarness.create('/customer/reserve/event?tier=tier');
    const page = () => harness.routeNativeElement!;
    async function settle() {
      harness.detectChanges();
      await harness.fixture.whenStable();
      harness.detectChanges();
    }
    http.expectOne(eventUrl).flush(event);
    http.expectOne(profile).flush({ status: 'ACTIVE' });
    await settle();
    page().querySelector<HTMLButtonElement>('form button')!.click();
    http.expectOne(bookings).flush(booking);
    await vi.waitFor(() => expect(router.url).toBe('/customer/payment/booking'));
    harness.detectChanges();
    snapshot();
    await settle();
    page().querySelector<HTMLButtonElement>('form button')!.click();
    const paid = {
      id: 'attempt',
      bookingId: 'booking',
      amount: 30,
      currency: 'EUR',
      status: 'SUCCEEDED',
    };
    http.expectOne(payments).flush(paid);
    harness.detectChanges();
    snapshot('CONFIRMED', [paid]);
    await settle();
    expect(page().textContent).toContain('Réservation confirmée');
    await harness.navigateByUrl('/customer/history');
    http.expectOne(bookings + '/me').flush([{ ...booking, status: 'CONFIRMED' }]);
    http.expectOne(tickets).flush([ticket]);
    await settle();
    const href = page().querySelector('a[href*="/tickets/"]')!.getAttribute('href')!;
    await harness.navigateByUrl(href);
    http.expectOne(tickets).flush([ticket]);
    await settle();
    expect(page().querySelector('code')?.textContent).toBe(ticket.code);
  });
  it('shows loading, a correlated error and empty history after retry', async () => {
    const f = TestBed.createComponent(HistoryComponent);
    expect(await render(f)).toContain('Chargement');
    http.expectOne(tickets).flush([]);
    http.expectOne(bookings + '/me').flush({ correlationId: 'tf-123' }, failure);
    expect(await render(f)).toContain('tf-123');
    f.componentInstance.bookings.reload();
    await render(f);
    http.expectOne(bookings + '/me').flush([]);
    expect(await render(f)).toContain('Aucune réservation');
  });
  it('shows a repeated Gateway correlation header only once', async () => {
    const f = TestBed.createComponent(TicketListComponent);
    await render(f);
    http.expectOne(tickets).flush(null, {
      ...failure,
      headers: { 'X-Correlation-ID': 'tf024-check, tf024-check' },
    });
    expect((await render(f))?.match(/tf024-check/g)).toHaveLength(1);
  });
  it('does not offer a ticket before confirmation', async () => {
    const f = TestBed.createComponent(HistoryComponent);
    await render(f);
    http.expectOne(tickets).flush([ticket]);
    http.expectOne(bookings + '/me').flush([booking]);
    expect(await render(f)).toContain('En attente');
    expect(f.nativeElement.querySelector('a[href*="tickets"]')).toBeNull();
  });
  it('creates the current profile only on request after 404', async () => {
    const f = TestBed.createComponent(ProfileComponent);
    await render(f);
    http.expectOne(profile).flush(null, { status: 404, statusText: 'Not Found' });
    expect(await render(f)).toContain('Créez votre profil');
    const data = { firstName: 'Ada', lastName: 'Lovelace', email: 'ada@example.com' };
    f.componentInstance.form.setValue(data);
    f.componentInstance.create();
    const req = http.expectOne(profile);
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(data);
    req.flush({ ...data, status: 'ACTIVE' });
    expect(await render(f)).toContain('Ada Lovelace');
  });
  it('disables booking for a past concert even if still published', async () => {
    const harness = await RouterTestingHarness.create('/events/event');
    http.expectOne(eventUrl).flush({ ...event, startsAt: '2000-01-01T00:00:00Z' });
    harness.detectChanges();
    expect(harness.routeNativeElement?.textContent).toContain('réservations sont fermées');
    expect(harness.routeNativeElement?.querySelector('a[href*="reserve"]')).toBeNull();
  });

  it('books a future single-price event without inventing a tier or sending a price', async () => {
    const f = TestBed.createComponent(BookingComponent);
    f.componentRef.setInput('id', 'event');
    await render(f);
    http.expectOne(eventUrl).flush({ ...event, tiers: [], price: 150 });
    http.expectOne(profile).flush({ status: 'ACTIVE' });
    expect(await render(f)).toContain('Tarif unique');
    f.componentInstance.submit();
    const req = http.expectOne(bookings);
    expect(req.request.body).toEqual({
      eventId: 'event',
      quantity: 1,
      idempotencyKey: expect.any(String),
    });
    req.flush(null, refused);
  });

  async function reserve() {
    const f = TestBed.createComponent(BookingComponent);
    f.componentRef.setInput('id', 'event');
    await render(f);
    http.expectOne(eventUrl).flush(event);
    http.expectOne(profile).flush({ status: 'ACTIVE' });
    await render(f);
    return f;
  }
  it('validates quantity, suppresses double submit and reuses the exact key after network loss', async () => {
    const f = await reserve();
    const c = f.componentInstance;
    const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);
    for (const n of [0, 4, 1.5]) {
      c.quantity = n;
      c.submit();
    }
    http.expectNone(bookings);
    c.quantity = 2;
    c.submit();
    c.submit();
    const req = http.expectOne(bookings);
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({
      eventId: 'event',
      tierId: 'tier',
      quantity: 2,
      idempotencyKey: expect.any(String),
    });
    req.error(new ProgressEvent('error'));
    c.submit();
    const retry = http.expectOne(bookings);
    expect(retry.request.body).toEqual(req.request.body);
    retry.flush(booking);
    expect(navigate).toHaveBeenCalledWith(['/customer/payment', 'booking']);
  });
  it('reports stock conflicts without proceeding to payment', async () => {
    const f = await reserve();
    f.componentInstance.submit();
    http.expectOne(bookings).flush({ detail: 'Insufficient stock' }, refused);
    expect(await render(f)).toContain('places restantes');
    http.expectNone(payments);
  });
  function snapshot(status = 'PENDING', attempts: object[] = []) {
    http.expectOne(bookings + '/booking').flush({ ...booking, status });
    http.expectOne(bookings + '/booking/hold').flush({
      bookingId: 'booking',
      status,
      payable: status === 'PENDING',
      holdState: 'HELD',
      expiresAt: null,
      serverTime: '2026-10-01T10:00:00Z',
    });
    http.expectOne(payments).flush(attempts);
  }
  async function payment() {
    const f = TestBed.createComponent(PaymentComponent);
    f.componentRef.setInput('id', 'booking');
    await render(f);
    snapshot();
    await render(f);
    return f;
  }
  it('waits for Booking after acceptance and stops polling at confirmation', async () => {
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] });
    const f = await payment();
    f.componentInstance.pay();
    f.componentInstance.pay();
    const req = http.expectOne(payments);
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({
      bookingId: 'booking',
      idempotencyKey: expect.any(String),
      simulatedOutcome: 'SUCCESS',
    });
    const paid = {
      id: 'pay',
      bookingId: 'booking',
      status: 'SUCCEEDED',
      amount: 30,
      currency: 'EUR',
    };
    req.flush(paid);
    await render(f);
    snapshot('PENDING', [paid]);
    const text = await render(f);
    expect(text).toContain('Paiement accepté');
    expect(text).toContain('en attente');
    expect(text).not.toContain('Voir mes billets');
    vi.advanceTimersByTime(2000);
    http.expectOne(bookings + '/booking').flush({ ...booking, status: 'CONFIRMED' });
    expect(await render(f)).toContain('Réservation confirmée');
    vi.advanceTimersByTime(30000);
  });
  it('bounds polling when the provider remains pending', async () => {
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] });
    const f = TestBed.createComponent(PaymentComponent);
    f.componentRef.setInput('id', 'booking');
    await render(f);
    for (let i = 0; i <= 10; i++) {
      snapshot('PENDING', [{ id: 'p', bookingId: 'booking', status: 'PENDING' }]);
      vi.advanceTimersByTime(2000);
    }
    expect(await render(f)).toContain('Paiement en attente');
  });
  it('shows provider refusal, prevents another payment and stops on destruction', async () => {
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] });
    const f = await payment();
    f.componentInstance.outcome = 'FAIL';
    f.componentInstance.pay();
    const req = http.expectOne(payments);
    expect(req.request.body.simulatedOutcome).toBe('FAIL');
    req.flush({ id: 'p', bookingId: 'booking', status: 'FAILED' });
    await render(f);
    snapshot();
    expect(await render(f)).toContain('Paiement refusé');
    f.componentInstance.pay();
    http.expectNone(payments);
    f.destroy();
    vi.advanceTimersByTime(5000);
  });
  it('lists personal tickets without revealing their codes', async () => {
    const f = TestBed.createComponent(TicketListComponent);
    await render(f);
    http.expectOne(tickets).flush([ticket]);
    const text = await render(f);
    expect(text).toContain('Ouvrir le billet');
    expect(text).not.toContain(ticket.code);
  });
  it.each([
    ['ticket', 'VALID', true],
    ['foreign', 'VALID', false],
    ['ticket', 'USED', false],
  ])('opens %s with status %s only from /me', async (id, status, visible) => {
    const f = TestBed.createComponent(TicketDetailComponent);
    f.componentRef.setInput('id', id);
    await render(f);
    http.expectOne(tickets).flush([{ ...ticket, status }]);
    const text = await render(f);
    expect(text?.includes(ticket.code)).toBe(visible);
    if (id === 'foreign') expect(text).toContain('accès refusé');
  });
  it('associates explicit labels on ProfileComponent and renders error via status-message', async () => {
    const f = TestBed.createComponent(ProfileComponent);
    await render(f);
    http
      .expectOne(profile)
      .flush({ detail: 'Not found' }, { status: 404, statusText: 'Not Found' });
    await render(f);

    const el = f.nativeElement as HTMLElement;
    expect(el.querySelector('label[for="profile-first-name"]')).not.toBeNull();
    expect(el.querySelector('label[for="profile-last-name"]')).not.toBeNull();
    expect(el.querySelector('label[for="profile-email"]')).not.toBeNull();

    f.componentInstance.form.setValue({
      firstName: 'Ada',
      lastName: 'Lovelace',
      email: 'ada@example.com',
    });
    f.componentInstance.create();
    http.expectOne(profile).flush({ detail: 'Conflict' }, { status: 409, statusText: 'Conflict' });
    await render(f);

    expect(el.querySelector('app-status-message [role="alert"]')?.textContent).toContain(
      'Opération refusée',
    );
  });
  it('exposes aria-invalid, aria-describedby, and app-form-error on BookingComponent #booking-quantity', async () => {
    const f = TestBed.createComponent(BookingComponent);
    f.componentRef.setInput('id', event.id);
    await render(f);
    http.expectOne(`/event-service/api/v1/events/${event.id}`).flush(event);
    http
      .expectOne(profile)
      .flush({
        id: 'c1',
        firstName: 'Ada',
        lastName: 'Lovelace',
        email: 'ada@example.com',
        phone: null,
        status: 'ACTIVE',
      });
    await render(f);

    f.componentInstance.quantity = 0;
    await render(f);

    const el = f.nativeElement as HTMLElement;
    const qtyInput = el.querySelector('#booking-quantity') as HTMLInputElement | null;
    expect(qtyInput?.getAttribute('aria-invalid')).toBe('true');
    expect(qtyInput?.getAttribute('aria-describedby')).toBe('booking-quantity-error');
    expect(el.querySelector('p#booking-quantity-error[role="alert"]')?.textContent).toContain(
      'Saisissez un nombre entier entre 1 et',
    );
  });

  it('generates and revokes a Telegram link code from ProfileComponent', async () => {
    const f = TestBed.createComponent(ProfileComponent);
    await render(f);
    http.expectOne(profile).flush({
      id: 1,
      firstName: 'Ada',
      lastName: 'Lovelace',
      email: 'ada@example.com',
      phone: null,
      displayName: null,
      status: 'ACTIVE',
      createdAt: '2026-12-01T10:00:00Z',
      closedAt: null,
      anonymizedAt: null,
    });
    await render(f);

    const el = f.nativeElement as HTMLElement;
    expect(el.textContent).toContain('Lier mon compte Telegram');

    const generateBtn = el.querySelector<HTMLButtonElement>(
      '[data-testid="telegram-generate-btn"]',
    );
    const revokeBtn = el.querySelector<HTMLButtonElement>('[data-testid="telegram-revoke-btn"]');
    expect(generateBtn).not.toBeNull();
    expect(revokeBtn).not.toBeNull();

    generateBtn!.click();
    f.detectChanges();
    expect(generateBtn!.disabled).toBe(true);
    expect(revokeBtn!.disabled).toBe(true);

    const linkReq = http.expectOne('/ai-assistant-service/api/v1/assistant/telegram/link');
    expect(linkReq.request.method).toBe('POST');
    expect(linkReq.request.headers.get('Authorization')).toBe('Bearer ' + auth.token());
    linkReq.flush({ code: 'TG-123456', expiresAt: '2026-12-29T14:30:00Z' });
    await render(f);

    const resultBox = el.querySelector('[data-testid="telegram-link-result"]');
    expect(resultBox?.textContent).toContain('TG-123456');
    expect(resultBox?.querySelector('code')?.textContent).toBe('/link TG-123456');
    expect(resultBox?.textContent).toContain('Expire le');

    revokeBtn!.click();
    f.detectChanges();
    const revokeReq = http.expectOne('/ai-assistant-service/api/v1/assistant/telegram/link');
    expect(revokeReq.request.method).toBe('DELETE');
    expect(revokeReq.request.headers.get('Authorization')).toBe('Bearer ' + auth.token());
    revokeReq.flush(null, { status: 204, statusText: 'No Content' });
    await render(f);

    expect(el.querySelector('[data-testid="telegram-link-result"]')).toBeNull();
    expect(el.querySelector('app-status-message [role="status"]')?.textContent).toContain(
      'Votre liaison Telegram a été révoquée.',
    );
  });

  it('displays an error status message when Telegram link generation fails', async () => {
    const f = TestBed.createComponent(ProfileComponent);
    await render(f);
    http.expectOne(profile).flush({
      id: 1,
      firstName: 'Ada',
      lastName: 'Lovelace',
      email: 'ada@example.com',
      phone: null,
      displayName: null,
      status: 'ACTIVE',
      createdAt: '2026-12-01T10:00:00Z',
      closedAt: null,
      anonymizedAt: null,
    });
    await render(f);

    const el = f.nativeElement as HTMLElement;
    el.querySelector<HTMLButtonElement>('[data-testid="telegram-generate-btn"]')!.click();
    http
      .expectOne('/ai-assistant-service/api/v1/assistant/telegram/link')
      .flush({ detail: 'Assistant indisponible' }, { status: 503, statusText: 'Unavailable' });
    await render(f);

    expect(el.querySelector('app-status-message [role="alert"]')?.textContent).toContain(
      'Assistant indisponible',
    );
  });

  it('never silently replaces an unknown requested tier or sends a tierless booking', async () => {
    const f = TestBed.createComponent(BookingComponent);
    f.componentRef.setInput('id', 'event');
    f.componentRef.setInput('tier', 'missing');
    await render(f);
    http.expectOne(eventUrl).flush(event);
    http.expectOne(profile).flush({ id: 1, status: 'ACTIVE' });
    await render(f);
    expect(f.componentInstance.selected()).toBeUndefined();
    f.componentInstance.submit();
    http.expectNone(bookings);
    expect(f.componentInstance.error()).toContain('tarif');
  });

  it('treats the exact end of sales as closed', () => {
    vi.useFakeTimers({ toFake: ['Date'] });
    vi.setSystemTime(new Date('2098-12-01T12:00:00Z'));
    const f = TestBed.createComponent(BookingComponent);
    expect(
      f.componentInstance.open({
        ...event.tiers[0],
        availability: 'AVAILABLE',
        salesStart: null,
        salesEnd: '2098-12-01T12:00:00Z',
      }),
    ).toBe(false);
  });
});
