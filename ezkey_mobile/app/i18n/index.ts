import i18n from 'i18next';
import {initReactI18next} from 'react-i18next';
import {DEFAULT_LOCALE, LanguagePreference, pickSupportedLocale, SupportedLocale} from './locales';
import {
  readDeviceLanguages,
  readSystemAppLanguage,
  writeSystemAppLanguage,
} from '../services/locale/appLanguage';
import {setFormattingDeviceLocales} from '../utils/formatDateTime';
import {resources} from './resources';

let initialized = false;

/**
 * Current language setting, read from the system per-app language (iOS Settings, Android
 * Settings → App languages), so a change made there shows up here. Unset means follow the phone.
 *
 * Fail-open: a native failure follows the phone.
 *
 * @returns the language preference
 */
export const getLanguagePreference = async (): Promise<LanguagePreference> => {
  try {
    const system = await readSystemAppLanguage();
    return system != null ? pickSupportedLocale([system]) : 'system';
  } catch (error) {
    console.warn('[i18n] Failed to read the system app language:', error);
    return 'system';
  }
};

/**
 * Locale to render for a preference: `system` follows the phone when it is English or French.
 *
 * @param preference language setting
 * @returns the locale to render
 */
export const resolveLocale = async (preference: LanguagePreference): Promise<SupportedLocale> => {
  const deviceLanguages = await readDeviceLanguages();
  // Dates keep the phone's regional variant when it matches the app language (fr-CA → "15 h 34").
  setFormattingDeviceLocales(deviceLanguages);
  return preference === 'system' ? pickSupportedLocale(deviceLanguages) : preference;
};

export const initializeI18n = async () => {
  const locale = await resolveLocale(await getLanguagePreference());

  if (!initialized) {
    await i18n.use(initReactI18next).init({
      lng: locale,
      fallbackLng: DEFAULT_LOCALE,
      defaultNS: 'translation',
      interpolation: {
        escapeValue: false,
      },
      resources,
    });
    initialized = true;
    return locale;
  }

  if (i18n.language !== locale) {
    await i18n.changeLanguage(locale);
  }

  return locale;
};

/**
 * Re-applies the language setting, for example after the user changed it in system settings
 * while the app was in the background.
 *
 * @returns the rendered locale
 */
export const syncAppLanguage = async (): Promise<SupportedLocale> => {
  const locale = await resolveLocale(await getLanguagePreference());
  if (i18n.isInitialized && i18n.language !== locale) {
    await i18n.changeLanguage(locale);
  }
  return locale;
};

/**
 * Applies a language chosen in the app and writes it to the system per-app language, so system
 * settings show the same choice.
 *
 * Fail-open: if the system write fails, the choice still applies for this session and is not saved.
 *
 * @param preference `system`, `en` or `fr`
 * @returns the rendered locale
 */
export const changeAppLanguage = async (
  preference: LanguagePreference,
): Promise<SupportedLocale> => {
  try {
    await writeSystemAppLanguage(preference);
  } catch (error) {
    console.warn('[i18n] Failed to set the system app language:', error);
  }

  const nextLocale = await resolveLocale(preference);
  if (i18n.isInitialized && i18n.language !== nextLocale) {
    await i18n.changeLanguage(nextLocale);
  }

  return nextLocale;
};

export {i18n};
export type {LanguagePreference, SupportedLocale};
