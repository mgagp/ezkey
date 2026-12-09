import {NativeModules} from 'react-native';
import {changeAppLanguage, getLanguagePreference, i18n, resolveLocale, syncAppLanguage} from '../app/i18n';

const nativeLocale = NativeModules.EzkeyLocaleModule as {
  getApplicationLanguage: jest.Mock;
  setApplicationLanguage: jest.Mock;
  getSystemLanguages: jest.Mock;
};

describe('app language', () => {
  let changeLanguageSpy: jest.SpiedFunction<typeof i18n.changeLanguage>;

  beforeEach(() => {
    jest.clearAllMocks();
    changeLanguageSpy = jest.spyOn(i18n, 'changeLanguage').mockResolvedValue(i18n.t);
    Object.defineProperty(i18n, 'isInitialized', {configurable: true, value: true});
    Object.defineProperty(i18n, 'language', {configurable: true, writable: true, value: 'en'});
    nativeLocale.getApplicationLanguage.mockResolvedValue('');
    nativeLocale.setApplicationLanguage.mockResolvedValue(undefined);
    nativeLocale.getSystemLanguages.mockResolvedValue(['en-US']);
  });

  afterEach(() => {
    jest.restoreAllMocks();
  });

  describe('System default', () => {
    it('follows a French phone', async () => {
      nativeLocale.getSystemLanguages.mockResolvedValue(['fr-CA', 'en-US']);

      await expect(resolveLocale('system')).resolves.toBe('fr');
    });

    it('falls back to English for a language Ezkey does not ship', async () => {
      nativeLocale.getSystemLanguages.mockResolvedValue(['es-ES']);

      await expect(resolveLocale('system')).resolves.toBe('en');
    });

    it('follows the phone list when nothing was chosen', async () => {
      nativeLocale.getSystemLanguages.mockResolvedValue(['fr-CA', 'en-CA']);

      await expect(resolveLocale(await getLanguagePreference())).resolves.toBe('fr');
    });
  });

  describe('system per-app language', () => {
    it('writes the choice to system settings and applies it in-process', async () => {
      const next = await changeAppLanguage('fr');

      expect(next).toBe('fr');
      expect(nativeLocale.setApplicationLanguage).toHaveBeenCalledWith('fr');
      expect(changeLanguageSpy).toHaveBeenCalledWith('fr');
    });

    it('clears the per-app language for System default', async () => {
      await changeAppLanguage('system');

      expect(nativeLocale.setApplicationLanguage).toHaveBeenCalledWith('');
    });

    it('does not call changeLanguage when the locale is already active', async () => {
      Object.defineProperty(i18n, 'language', {configurable: true, writable: true, value: 'fr'});

      await changeAppLanguage('fr');

      expect(changeLanguageSpy).not.toHaveBeenCalled();
    });

    it('reads a language chosen in system settings', async () => {
      nativeLocale.getApplicationLanguage.mockResolvedValue('fr');

      await expect(getLanguagePreference()).resolves.toBe('fr');
    });

    it('reads the regional tag system settings store', async () => {
      nativeLocale.getApplicationLanguage.mockResolvedValue('fr-CA');

      await expect(getLanguagePreference()).resolves.toBe('fr');
    });

    it('applies a change made in system settings when the app returns', async () => {
      nativeLocale.getApplicationLanguage.mockResolvedValue('fr');

      await expect(syncAppLanguage()).resolves.toBe('fr');
      expect(changeLanguageSpy).toHaveBeenCalledWith('fr');
    });

    it('follows the phone when reading the system language fails', async () => {
      nativeLocale.getApplicationLanguage.mockRejectedValue(new Error('boom'));
      jest.spyOn(console, 'warn').mockImplementation(jest.fn());

      await expect(getLanguagePreference()).resolves.toBe('system');
    });

    it('still applies the choice for this session when writing it fails', async () => {
      nativeLocale.setApplicationLanguage.mockRejectedValue(new Error('boom'));
      const warn = jest.spyOn(console, 'warn').mockImplementation(jest.fn());

      await expect(changeAppLanguage('fr')).resolves.toBe('fr');
      expect(changeLanguageSpy).toHaveBeenCalledWith('fr');
      expect(warn).toHaveBeenCalled();
    });
  });
});
