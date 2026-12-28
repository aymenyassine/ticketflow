/** Stable UI keys for the TF-026 localization boundary. Keep business/API values out of this map. */
export const UI_MESSAGES = {
  skipToContent: 'navigation.skipToContent',
  bookingError: 'booking.error',
  paymentError: 'payment.error',
  profileEmailError: 'profile.email.invalid',
  statusLoading: 'status.loading',
  statusEmpty: 'status.empty',
  statusError: 'status.error',
  statusSuccess: 'status.success',
  catalogTitle: 'catalog.title',
  organizerTitle: 'organizer.title',
  profileTitle: 'profile.title',
} as const;

const FRENCH_MESSAGES: Record<string, string> = {
  [UI_MESSAGES.skipToContent]: 'Aller au contenu principal',
  [UI_MESSAGES.bookingError]: 'Réservation impossible',
  [UI_MESSAGES.paymentError]: 'Paiement impossible',
  [UI_MESSAGES.profileEmailError]: 'Saisissez une adresse e-mail valide.',
  [UI_MESSAGES.statusLoading]: 'Chargement en cours…',
  [UI_MESSAGES.statusEmpty]: 'Aucun résultat',
  [UI_MESSAGES.statusError]: 'Une erreur est survenue',
  [UI_MESSAGES.statusSuccess]: 'Opération réussie',
  [UI_MESSAGES.catalogTitle]: 'Catalogue des événements',
  [UI_MESSAGES.organizerTitle]: 'Console Organisateur',
  [UI_MESSAGES.profileTitle]: 'Mon profil',
};

export function uiMessage(key: string): string { return FRENCH_MESSAGES[key] ?? key; }
