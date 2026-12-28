import { UI_MESSAGES, uiMessage } from './messages';

describe('UI_MESSAGES', () => {
  it('resolves stable keys to the existing French UI copy', () => {
    expect(uiMessage(UI_MESSAGES.skipToContent)).toBe('Aller au contenu principal');
    expect(uiMessage(UI_MESSAGES.bookingError)).toBe('Réservation impossible');
    expect(uiMessage(UI_MESSAGES.catalogFilterMinPrice)).toBe('Prix min (MAD)');
    expect(uiMessage(UI_MESSAGES.catalogFilterMaxPrice)).toBe('Prix max (MAD)');
    expect(uiMessage(UI_MESSAGES.editorFieldPrice)).toBe('Tarif de base (MAD)');
    expect(uiMessage(UI_MESSAGES.editorTiersPrice)).toBe('Prix (MAD) *');
  });
});
