import type { Availability } from '../core/api/event-api.service';

export interface AvailabilityDisplay {
  readonly label: string;
  readonly badgeClass: string;
}

const AVAILABILITY_MAP: Record<Availability, AvailabilityDisplay> = {
  AVAILABLE: { label: 'Disponible', badgeClass: 'badge badge--available' },
  LIMITED: { label: 'Places limitées', badgeClass: 'badge badge--limited' },
  SOLD_OUT: { label: 'Complet', badgeClass: 'badge badge--sold-out' },
};

export function getAvailabilityDisplay(availability: Availability): AvailabilityDisplay {
  return AVAILABILITY_MAP[availability];
}

export function formatEventDate(isoString: string | null): string {
  if (!isoString) {
    return 'Non précisée';
  }
  const timestamp = Date.parse(isoString);
  if (Number.isNaN(timestamp)) {
    return isoString;
  }
  return new Intl.DateTimeFormat('fr-FR', {
    dateStyle: 'medium',
    timeStyle: 'short',
  }).format(new Date(timestamp));
}

export function formatPriceMad(amount: number): string {
  if (!Number.isFinite(amount)) {
    return '0,00 MAD';
  }
  return new Intl.NumberFormat('fr-FR', {
    style: 'currency',
    currency: 'MAD',
  }).format(amount);
}

/** Compatibility alias; TicketFlow monetary amounts are MAD in the API contracts. */
export const formatPriceEur = formatPriceMad;
