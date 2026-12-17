/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Module: signInQr
 * Description: Parser for the sign-in QR text `EZKA1|<integrationId>|<code>|<selector>|<authUrl>` (#1892).
 * Security Context: The QR selects one exact attempt; it is not a secret. A payload that starts with
 *                   `EZKA1` but does not parse is refused outright and never degrades into a typed pull
 *                   with a code taken from it (brief TB-2026-12-17 § Verification rules, rule 5). The text,
 *                   the code and the selector are never logged.
 * @since 2026
 */

import {validateAuthUrl} from './urlValidation';

/** Fixed prefix and version of the sign-in QR. An enrollment invitation is JSON and cannot start with it. */
export const SIGN_IN_QR_PREFIX = 'EZKA1';

/** 22 characters of Base64URL without padding (128 random bits). */
const SELECTOR_PATTERN = /^[A-Za-z0-9_-]{22}$/;
/** Decimal, no padding, no sign. */
const INTEGRATION_ID_PATTERN = /^[1-9][0-9]{0,17}$/;
/** 2 to 6 digits, no padding: the same shape the person can type (ADR-0021 §3). */
const CODE_PATTERN = /^[1-9][0-9]{1,5}$/;

/**
 * Parsed sign-in QR. Kept in memory for one scan only.
 *
 * @since 2026
 */
export type SignInQr = {
  /** Decimal integration id, as text (local enrollments store it as text). */
  integrationId: string;
  /** Challenge code shown on the same screen. */
  code: number;
  /** Attempt selector, sent with the scanned pull and signed by the device. */
  selector: string;
  /** Normalized Auth API base URL (same normalization as the enrollment trust zone). */
  authUrl: string;
};

/**
 * Result of reading a scanned text as a sign-in QR.
 *
 * - `not_sign_in`: the text does not start with {@link SIGN_IN_QR_PREFIX}; another path may handle it.
 * - `invalid`: it starts with the prefix but does not parse; refuse it, never pull with it.
 * - `sign_in`: a well-formed sign-in QR.
 *
 * @since 2026
 */
export type SignInQrParseResult =
  | {kind: 'not_sign_in'}
  | {kind: 'invalid'}
  | {kind: 'sign_in'; qr: SignInQr};

/**
 * True when the text claims to be a sign-in QR (starts with the prefix after trimming).
 *
 * @param value Scanned or pasted text.
 * @return Whether the sign-in path owns this text.
 * @since 2026
 */
export function isSignInQrText(value: string): boolean {
  return value.trim().startsWith(SIGN_IN_QR_PREFIX);
}

/**
 * Parses the sign-in QR text.
 *
 * Format: `EZKA1|<integrationId>|<code>|<selector>|<authUrl>`. The Auth API URL is the remainder after
 * the fourth `|`. Every segment is checked strictly; any deviation is `invalid`.
 *
 * @param value Scanned or pasted text.
 * @return Discriminated parse result.
 * @since 2026
 */
export function parseSignInQr(value: string): SignInQrParseResult {
  const trimmed = value.trim();
  if (!trimmed.startsWith(SIGN_IN_QR_PREFIX)) {
    return {kind: 'not_sign_in'};
  }
  const parts = trimmed.split('|');
  if (parts.length < 5 || parts[0] !== SIGN_IN_QR_PREFIX) {
    return {kind: 'invalid'};
  }
  const [, integrationId, codeText, selector] = parts;
  const rawAuthUrl = parts.slice(4).join('|');
  if (
    !INTEGRATION_ID_PATTERN.test(integrationId) ||
    !CODE_PATTERN.test(codeText) ||
    !SELECTOR_PATTERN.test(selector)
  ) {
    return {kind: 'invalid'};
  }
  const authUrl = validateAuthUrl(rawAuthUrl);
  if (authUrl == null || rawAuthUrl.includes('|')) {
    return {kind: 'invalid'};
  }
  return {
    kind: 'sign_in',
    qr: {integrationId, code: Number(codeText), selector, authUrl},
  };
}
