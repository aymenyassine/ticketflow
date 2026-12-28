import type { EventResponse } from '../../core/api/event-api.service';

// Booking checks the start time again on the server, even for a published event.
export function canRequestBooking(event: EventResponse): boolean {
  return event.status === 'PUBLISHED' && Date.parse(event.startsAt) > Date.now();
}
