/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Module: qrPayload
 * Description: Parser for enrollment QR code payloads (JSON and pipe-delimited formats).
 * Security Context: Validates and normalizes the Auth API URL embedded in QR codes. Enforces HTTPS-only
 *                   connections in production to prevent server impersonation via a crafted QR code.
 * @since 2025
 */

import {validateAuthUrl} from './urlValidation';

/**
 * Parsed result of an enrollment QR code payload.
 *
 * @since 2025
 */
export type QrPayload = {
  enrollmentProofToken: string;
  /** Validated and normalized Auth API base URL carried by the QR code (required, #1300). */
  authUrl: string;
};

/**
 * Parses the enrollment QR payload which may be JSON or a pipe-delimited fallback.
 *
 * The JSON format is the primary format and requires an `authUrl` field pointing to the Ezkey Auth API
 * host for this enrollment (#1300). The URL is validated (HTTPS enforced, dev loopback tolerated). There
 * is no fallback host: an invitation without `authUrl` cannot say which server to call, so it is refused.
 *
 * A leftover `enrollmentId` key is ignored. The enrollment id is returned by bind, not carried in the
 * invitation (ADR-0019). A `proofToken|authUrl` paste is normalized by the enrollment wizard before parse.
 *
 * The function enforces the payload constraints described in `docs/ENDPOINT.md` ensuring we extract proof tokens
 * without introducing alternate parsing paths that could weaken enrollment verification.
 *
 * @param value Raw QR code payload string.
 * @return Structured enrollment payload including the validated `authUrl`.
 * @throws Error when the payload is empty, lacks an Auth API URL, contains an invalid one, or matches no supported format.
 * @since 2025
 */
export const parseQrPayload = (value: string): QrPayload => {
  const trimmed = value.trim();
  if (!trimmed) {
    throw new Error('Empty payload');
  }

  // Try JSON format first. Only JSON.parse itself is wrapped — validation errors propagate directly.
  let parsed: {enrollmentProofToken?: string; authUrl?: string} | undefined;
  try {
    parsed = JSON.parse(trimmed) as typeof parsed;
  } catch {
    throw new Error('Unsupported QR format');
  }

  if (!parsed?.enrollmentProofToken) {
    throw new Error('Unsupported QR format');
  }
  if (parsed.authUrl === undefined || parsed.authUrl === null || parsed.authUrl === '') {
    throw new Error('Missing Auth API URL in QR payload.');
  }
  const authUrl = validateAuthUrl(parsed.authUrl);
  if (authUrl == null) {
    throw new Error('Invalid Auth API URL in QR payload.');
  }
  return {
    enrollmentProofToken: String(parsed.enrollmentProofToken),
    authUrl,
  };
};
