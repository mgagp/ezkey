import {DEFAULT_LOCALE, normalizeLocale, pickSupportedLocale} from '../locales';

describe('locales', () => {
  it('normalizes missing or invalid locale values to English', () => {
    expect(normalizeLocale()).toBe(DEFAULT_LOCALE);
    expect(normalizeLocale('de')).toBe(DEFAULT_LOCALE);
    expect(normalizeLocale('fr')).toBe('fr');
  });

  it('picks the first supported language from a device list', () => {
    expect(pickSupportedLocale(['de-DE', 'fr-CA', 'en-US'])).toBe('fr');
    expect(pickSupportedLocale(['en_GB'])).toBe('en');
    expect(pickSupportedLocale(['es-ES'])).toBe(DEFAULT_LOCALE);
    expect(pickSupportedLocale([])).toBe(DEFAULT_LOCALE);
  });
});
