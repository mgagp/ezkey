/**
 * Jest setup for React Native (see App.test.tsx and AsyncStorage Jest integration).
 */
import {webcrypto} from 'crypto';
import {NativeModules} from 'react-native';

/** Node/Jest: Web Crypto API for tests that still use `globalThis.crypto`. */
if (globalThis.crypto == null) {
  globalThis.crypto = webcrypto;
}

jest.mock('@react-native-async-storage/async-storage', () =>
  require('@react-native-async-storage/async-storage/jest'),
);

jest.mock('react-i18next', () => {
  const {resources} = require('./app/i18n/resources');

  const getValue = (path, source) =>
    path.split('.').reduce((accumulator, segment) => {
      if (accumulator == null || typeof accumulator !== 'object') {
        return undefined;
      }
      return accumulator[segment];
    }, source);

  const interpolate = (value, options = {}) =>
    value.replace(/{{\s*([^}]+)\s*}}/g, (_, key) => {
      const normalizedKey = String(key).trim();
      const replacement = options[normalizedKey];
      return replacement == null ? '' : String(replacement);
    });

  return {
    useTranslation: () => ({
      t: (key, options) => {
        const lookup = path =>
          getValue(path, resources.en.translation) ?? getValue(path, resources.en);
        // i18next context: `title` with {context: 'ios'} resolves `title_ios`, then falls back to `title`.
        const contextual =
          options?.context != null ? lookup(`${key}_${options.context}`) : undefined;
        const template = contextual ?? lookup(key) ?? key;

        return typeof template === 'string' ? interpolate(template, options) : key;
      },
      i18n: {
        language: 'en',
        resolvedLanguage: 'en',
        changeLanguage: jest.fn().mockResolvedValue(undefined),
      },
    }),
    initReactI18next: {
      type: '3rdParty',
      init: () => {},
    },
  };
});

/** ESM in node_modules — mock so Jest does not parse the real module. */
jest.mock('react-native-config', () => ({
  __esModule: true,
  default: {},
}));

/**
 * v11 loads TurboModuleRegistry.getEnforcing('RNKeychainManager') on import.
 * Use the manual mock in __mocks__/react-native-keychain.js. Suites that pass
 * their own factory (secureStorage and workflow tests) still override this.
 */
jest.mock('react-native-keychain');

/**
 * App imports cryptoService at load time; without a native module, CryptoService.create() throws.
 * Stub EzkeyCryptoModule so the tree can mount in Jest (no hardware keystore in Node).
 */
NativeModules.EzkeyPlayUpdateModule = {
  checkFlexibleUpdate: jest.fn().mockResolvedValue({available: false}),
  startFlexibleUpdate: jest.fn().mockResolvedValue(false),
};

NativeModules.EzkeyWindowSecurityModule = {
  setSensitiveScreen: jest.fn(),
  setCaptureMessage: jest.fn(),
};

NativeModules.EzkeyAppearanceModule = {
  setApplicationNightMode: jest.fn(),
};

NativeModules.EzkeyLocaleModule = {
  getApplicationLanguage: jest.fn().mockResolvedValue(''),
  setApplicationLanguage: jest.fn().mockResolvedValue(undefined),
  getSystemLanguages: jest.fn().mockResolvedValue(['en-US']),
};

NativeModules.EzkeyCryptoModule = {
  generateEnrollmentKeyPair: jest.fn().mockResolvedValue(true),
  getPublicKey: jest.fn().mockResolvedValue(
    'MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA',
  ),
  sign: jest.fn().mockResolvedValue('dGVzdA=='),
  verify: jest.fn().mockResolvedValue(true),
  deleteKeyPair: jest.fn().mockResolvedValue(true),
  getBuildTimestamp: jest.fn().mockResolvedValue('2025-01-01T00:00:00Z'),
  generateProofToken: jest
    .fn()
    .mockResolvedValue(
      'AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8.ICEiIyQlJicoKSorLC0uLw',
    ),
  getEnrollmentPrivateKeyStorageTier: jest.fn().mockResolvedValue('STANDARD'),
  sealSecret: jest.fn().mockImplementation(async (installationScopeId, logicalKey, plaintext) =>
    JSON.stringify({
      version: 1,
      algorithm: 'AES/GCM/NoPadding',
      installationScopeId,
      key: logicalKey,
      plaintext,
    }),
  ),
  unsealSecret: jest
    .fn()
    .mockImplementation(async (_installationScopeId, _logicalKey, sealedPayload) => {
      const parsed = JSON.parse(sealedPayload);
      return parsed.plaintext;
    }),
};

jest.mock('react-native-vision-camera', () => ({
  Camera: 'Camera',
  useCameraDevice: jest.fn(() => undefined),
  useObjectOutput: jest.fn(() => ({})),
  isScannedCode: jest.fn(() => true),
  useCameraPermission: jest.fn(() => ({
    hasPermission: true,
    requestPermission: jest.fn().mockResolvedValue(true),
  })),
}));

jest.mock('react-native-vision-camera-barcode-scanner', () => ({
  useBarcodeScannerOutput: jest.fn(() => ({})),
}));

jest.mock('react-native-nitro-modules', () => ({
  NitroModules: {createHybridObject: jest.fn()},
  callback: fn => fn,
}));

jest.mock('react-native-gesture-handler', () => {
  const {View} = require('react-native');
  return {
    GestureHandlerRootView: View,
    PanGestureHandler: View,
    TapGestureHandler: View,
    State: {},
  };
});

jest.mock('react-native-safe-area-context', () => {
  const React = require('react');
  const {View} = require('react-native');
  return {
    SafeAreaProvider: ({children}) => React.createElement(View, null, children),
    SafeAreaView: View,
    useSafeAreaInsets: () => ({top: 0, right: 0, bottom: 0, left: 0}),
  };
});
