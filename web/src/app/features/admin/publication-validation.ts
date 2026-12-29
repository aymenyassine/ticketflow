import type { AdminEventResponse } from '../../core/api/event-admin-api.service';

/** Conditions observable in the current API. The server still validates stock and venue conflicts. */
export function publicationIssues(event: AdminEventResponse, now = Date.now()): string[] {
  const issues: string[] = [];
  if (event.status !== 'DRAFT') issues.push('Seul un brouillon peut être publié.');
  if (!(Date.parse(event.startsAt) > now)) issues.push('Choisissez une date de début future.');
  if (event.venueId || event.categoryId || event.endsAt || event.tiers.length) {
    if (!event.venueId) issues.push('Sélectionnez un lieu référencé.');
    if (!event.categoryId) issues.push('Sélectionnez une catégorie.');
    if (!(Date.parse(event.endsAt ?? '') > Date.parse(event.startsAt)))
      issues.push('Renseignez une fin après le début.');
    if (!event.tiers.length) issues.push('Ajoutez au moins un tarif de billet.');
    if (
      event.tiers.some(
        (t) =>
          !(Date.parse(t.salesStart ?? '') < Date.parse(t.salesEnd ?? '')) ||
          Date.parse(t.salesEnd ?? '') > Date.parse(event.startsAt),
      )
    ) {
      issues.push(
        'Les ventes de chaque tarif doivent commencer avant leur fin et se terminer au plus tard au début de l’événement.',
      );
    }
  }
  return issues;
}
