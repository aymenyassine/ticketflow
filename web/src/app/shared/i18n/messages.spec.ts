import { UI_MESSAGES, uiMessage } from './messages';

describe('UI_MESSAGES', () => {
  it('resolves stable keys to the existing French UI copy', () => {
    expect(uiMessage(UI_MESSAGES.skipToContent)).toBe('Aller au contenu principal');
    expect(uiMessage(UI_MESSAGES.bookingError)).toBe('Réservation impossible');
  });
});
