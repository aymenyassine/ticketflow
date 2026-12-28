import { type BookingHoldResponse, type BookingStatus } from '../../core/api/booking-api.service';
import { resolveBookingState } from './booking-state';

const NOW = Date.parse('2026-12-25T10:02:00Z');

function hold(overrides: Partial<BookingHoldResponse> = {}): BookingHoldResponse {
  return {
    bookingId: '11111111-1111-4111-8111-111111111111',
    status: 'PENDING',
    holdState: 'HELD',
    expiresAt: '2026-12-25T10:15:00Z',
    payable: true,
    serverTime: '2026-12-25T10:02:00Z',
    ...overrides,
  };
}

describe('resolveBookingState', () => {
  it('should show a live pending booking as awaiting payment', () => {
    expect(resolveBookingState(hold(), NOW)).toBe('PENDING_PAYMENT');
    expect(resolveBookingState(hold({ holdState: null, expiresAt: null }), NOW)).toBe(
      'PENDING_PAYMENT',
    );
  });

  it('should ask for a check, not announce expiry, from the exact deadline', () => {
    const deadline = Date.parse('2026-12-25T10:15:00Z');
    expect(resolveBookingState(hold(), deadline - 1)).toBe('PENDING_PAYMENT');
    expect(resolveBookingState(hold(), deadline)).toBe('CHECKING');
  });

  it('should never announce success before Booking is CONFIRMED', () => {
    const late = Date.parse('2026-12-25T11:00:00Z');
    expect(resolveBookingState(hold({ holdState: 'COMMITTING', payable: false }), late)).toBe(
      'CONFIRMING',
    );
    expect(resolveBookingState(hold({ holdState: 'COMMITTED', payable: false }), NOW)).toBe(
      'CONFIRMING',
    );
    expect(resolveBookingState(hold({ status: 'CONFIRMED', holdState: 'COMMITTED' }), NOW)).toBe(
      'CONFIRMED',
    );
  });

  it('should keep final statuses whatever the hold state', () => {
    expect(resolveBookingState(hold({ status: 'CANCELLED', holdState: 'RELEASE_PENDING' }), NOW)).toBe(
      'CANCELLED',
    );
    expect(resolveBookingState(hold({ status: 'EXPIRED', holdState: 'RELEASED' }), NOW)).toBe(
      'EXPIRED',
    );
  });

  it('should fail safely on an unknown status', () => {
    expect(resolveBookingState(hold({ status: 'OTHER' as BookingStatus }), NOW)).toBe('FAILED');
  });
});
