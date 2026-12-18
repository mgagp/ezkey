/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Module: signInQr
 * Description: Parser for the sign-in QR text `EZKA2|<routeHint>|<code>|<selector>|<authUrl>` (#1892).
 * Security Context: The QR selects one exact attempt; it is not a secret. A payload that starts with
 *                   `EZKA2` but does not parse is refused outright and never degrades into a typed pull
 *                   with a code taken from it (brief TB-2026-12-17 § Verification rules, rule 5). The text,
 *                   the code and the selector are never logged.
 * @since 2026
 */

import {sha256} from 'js-sha256';
import {validateAuthUrl} from './urlValidation';

/** Fixed prefix and version of the sign-in QR. An enrollment invitation is JSON and cannot start with it. */
export const SIGN_IN_QR_PREFIX = 'EZKA2';

/** 22 characters of Base64URL without padding (128 random bits). */
const TOKEN_PATTERN = /^[A-Za-z0-9_-]{21}[AQgw]$/;
/** 2 to 6 digits, no padding: the same shape the person can type (ADR-0021 §3). */
const CODE_PATTERN = /^[1-9][0-9]{1,5}$/;

/**
 * Parsed sign-in QR. Kept in memory for one scan only.
 *
 * @since 2026
 */
export type SignInQr = {
  /** Per-attempt hint. Public, never an authorization signal. */
  routeHint: string;
  /** Challenge code shown on the same screen. */
  code: number;
  /** Attempt selector, sent with the scanned pull and signed by the device. */
  selector: string;
  /** Normalized Auth API base URL (same normalization as the enrollment trust zone). */
  authUrl: string;
  rawAuthUrl: string;
};

/**
 * Result of reading a scanned text as a sign-in QR.
 *
 * - `not_sign_in`: the text is outside the reserved EZKA family.
 * - `invalid`: the format is unsupported or malformed. Never pull with it.
 * - `sign_in`: a well-formed sign-in QR.
 *
 * @since 2026
 */
export type SignInQrParseResult =
  {kind: 'not_sign_in'} | {kind: 'invalid'} | {kind: 'sign_in'; qr: SignInQr};

/**
 * True when the text claims to be a sign-in QR (starts with the prefix after trimming).
 *
 * @param value Scanned or pasted text.
 * @return Whether the sign-in path owns this text.
 * @since 2026
 */
export function isSignInQrText(value: string): boolean {
  return value.trim().startsWith('EZKA');
}

/**
 * Parses the sign-in QR text.
 *
 * Format: `EZKA2|<routeHint>|<code>|<selector>|<authUrl>`. The Auth API URL is the remainder after
 * the fourth `|`. Every segment is checked strictly; any deviation is `invalid`.
 *
 * @param value Scanned or pasted text.
 * @return Discriminated parse result.
 * @since 2026
 */
export function parseSignInQr(value: string): SignInQrParseResult {
  const trimmed = value.trim();
  if (!trimmed.startsWith('EZKA')) {
    return {kind: 'not_sign_in'};
  }
  const parts = trimmed.split('|');
  if (parts.length !== 5 || parts[0] !== SIGN_IN_QR_PREFIX) {
    return {kind: 'invalid'};
  }
  const [, routeHint, codeText, selector, rawAuthUrl] = parts;
  if (
    !TOKEN_PATTERN.test(routeHint) ||
    !CODE_PATTERN.test(codeText) ||
    !TOKEN_PATTERN.test(selector)
  ) {
    return {kind: 'invalid'};
  }
  const authUrl = validateAuthUrl(rawAuthUrl);
  // Userinfo is forbidden in the authority. An @ in the path is ordinary URL data.
  const authority = rawAuthUrl.split('/')[2] ?? '';
  const port = authority.split(':')[1];
  if (
    authUrl == null ||
    /[\s\\]/.test(rawAuthUrl) ||
    /[@%]/.test(authority) ||
    /%(?![0-9a-f]{2})/i.test(rawAuthUrl) ||
    (port != null && (!/^[1-9][0-9]{0,4}$/.test(port) || Number(port) > 65535))
  ) {
    return {kind: 'invalid'};
  }
  return {
    kind: 'sign_in',
    qr: {routeHint, code: Number(codeText), selector, authUrl, rawAuthUrl},
  };
}

/** First 16 digest bytes in canonical unpadded Base64URL. No private key operation. */
export function signInRouteHint(
  qr: Pick<SignInQr, 'selector' | 'code' | 'rawAuthUrl'>,
  spki: string,
): string {
  const input = ['EZKA2', 'route', sha256(spki), qr.selector, qr.code, qr.rawAuthUrl].join('|');
  const bytes = sha256.array(input).slice(0, 16);
  const alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_';
  // Pack each group of six digest bits into a Base64URL character.
  /* eslint-disable no-bitwise */
  let hint = '';
  let bits = 0;
  let value = 0;
  for (const byte of bytes) {
    value = (value << 8) | byte;
    bits += 8;
    while (bits >= 6) {
      bits -= 6;
      hint += alphabet[(value >>> bits) & 63];
    }
  }
  return hint + alphabet[(value << (6 - bits)) & 63];
  /* eslint-enable no-bitwise */
}
