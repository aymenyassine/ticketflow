import { type BookingHoldResponse } from '../../core/api/booking-api.service';

export type BookingDisplayState =
  | 'PENDING_PAYMENT'
  | 'CHECKING'
  | 'CONFIRMING'
  | 'CONFIRMED'
  | 'CANCELLED'
  | 'EXPIRED'
  | 'FAILED';

/**
 * Traduit la réponse de Booking en état affichable, à l'instant serveur `nowMs`.
 * Seul Booking décide : une échéance atteinte localement donne CHECKING, jamais EXPIRED,
 * et seul le statut CONFIRMED permet d'annoncer une réussite.
 */
export function resolveBookingState(
  hold: BookingHoldResponse,
  nowMs: number,
): BookingDisplayState {
  switch (hold.status) {
    case 'CONFIRMED':
    case 'CANCELLED':
    case 'EXPIRED':
      return hold.status;
    case 'PENDING':
      if (hold.holdState === 'COMMITTING' || hold.holdState === 'COMMITTED') {
        return 'CONFIRMING';
      }
      return hold.expiresAt !== null && Date.parse(hold.expiresAt) <= nowMs
        ? 'CHECKING'
        : 'PENDING_PAYMENT';
    default:
      return 'FAILED';
  }
}
