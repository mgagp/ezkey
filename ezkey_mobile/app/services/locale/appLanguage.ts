/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Module: appLanguage
 * Description: Bridge to the system per-app language (Android Settings → App languages, iOS
 *              Settings → Ezkey → Language) and to the phone's own language list (#1157). Every
 *              supported platform has it (iOS, Android 17), so there is no in-app fallback (#1754).
 * @since 2026
 */

import {NativeModules} from 'react-native';
import {LanguagePreference} from '../../i18n/locales';

type NativeShape = {
  getApplicationLanguage(): Promise<string | null>;
  setApplicationLanguage(tag: string): Promise<void>;
  getSystemLanguages(): Promise<string[]>;
};

const native = NativeModules.EzkeyLocaleModule as NativeShape | undefined;

/**
 * Reads the per-app language chosen in system settings.
 *
 * @returns a language tag, or null when the app follows the phone
 * @since 2026
 */
export const readSystemAppLanguage = async (): Promise<string | null> => {
  const tag = await native?.getApplicationLanguage();
  return tag ? tag : null;
};

/**
 * Writes the per-app language so system settings show the same choice as the app.
 *
 * @param preference `system` clears the per-app language
 * @since 2026
 */
export const writeSystemAppLanguage = async (preference: LanguagePreference): Promise<void> => {
  await native?.setApplicationLanguage(preference === 'system' ? '' : preference);
};

/**
 * The phone's language list, unaffected by the per-app override.
 *
 * @returns language tags in preference order
 * @since 2026
 */
export const readDeviceLanguages = async (): Promise<string[]> => {
  if (native?.getSystemLanguages != null) {
    try {
      return await native.getSystemLanguages();
    } catch (error) {
      console.warn('[appLanguage] Failed to read the device languages:', error);
    }
  }
  return [Intl.DateTimeFormat().resolvedOptions().locale];
};
