export const DEFAULT_LOCALE = 'en';

export const SUPPORTED_LOCALES = ['en', 'fr'] as const;

export type SupportedLocale = (typeof SUPPORTED_LOCALES)[number];

/** Language setting: an explicit locale, or follow the phone (#1157). */
export type LanguagePreference = SupportedLocale | 'system';

const isSupportedLocale = (value: string): value is SupportedLocale =>
  SUPPORTED_LOCALES.includes(value as SupportedLocale);

export const normalizeLocale = (value?: string): SupportedLocale =>
  value && isSupportedLocale(value) ? value : DEFAULT_LOCALE;

/**
 * First supported locale in a BCP 47 list (`fr-CA` counts as `fr`), else the default.
 *
 * @param tags language tags in preference order
 * @returns a supported locale
 */
export const pickSupportedLocale = (tags: readonly string[]): SupportedLocale => {
  for (const tag of tags) {
    const primary = tag.split(/[-_]/)[0]?.toLowerCase() ?? '';
    if (isSupportedLocale(primary)) {
      return primary;
    }
  }
  return DEFAULT_LOCALE;
};
