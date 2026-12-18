/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Module: scanSignIn
 * Description: Select one enrolled device key locally before any authenticated request.
 * @since 2026
 */

import {cryptoService} from '../crypto';
import {validateAuthUrl} from '../../utils/urlValidation';
import type {StoredEnrollment} from '../storage/enrollmentStorage';
import {resolveEnrollmentTrustZoneId} from '../../utils/installationMetadata';
import {parseSignInQr, signInRouteHint} from '../../utils/signInQr';
import {claimPendingAttempt, type ClaimPendingFailClosedReason} from './claimPendingAttempt';
import type {PendingAttempt} from './types';

/**
 * Outcome of one scan.
 *
 * @since 2026
 */
export type ScanSignInResult =
  /** Not a sign-in QR (no `EZKA2` prefix). */
  | {kind: 'not_sign_in'}
  /** Starts with `EZKA2` but does not parse: "This QR is not a valid sign-in code". */
  | {kind: 'invalid_qr'}
  /** No unique local device key on the enrolled installation. No pull was made. */
  | {kind: 'no_enrollment'}
  /** The selected enrollment answered 204 (expired, already scanned, or another attempt). */
  | {kind: 'no_match'}
  | {kind: 'fail_closed'; reason: ClaimPendingFailClosedReason}
  | {kind: 'attempt'; enrollment: StoredEnrollment; attempt: PendingAttempt};

/**
 * Options for {@link signInWithScannedText}.
 *
 * @since 2026
 */
export type ScanSignInOptions = {
  /** Invalidated when the scanner or its owning screen closes. */
  isCurrent?: () => boolean;
  /** Record activity only for the unique match, immediately before its one pull. */
  onBeforePull?: (enrollment: StoredEnrollment, checkedAt: string) => Promise<void> | void;
};

/** Exclude admin credentials even when they are the only ones on the phone. */
export function isScanCandidate(enrollment: StoredEnrollment): boolean {
  return enrollment.isSystemIntegration !== true && enrollment.adminType == null;
}

/** Compare all public hints locally. A miss or ambiguity must never spend any pull budget. */
export async function signInWithScannedText(
  text: string,
  enrollments: readonly StoredEnrollment[],
  options?: ScanSignInOptions,
): Promise<ScanSignInResult> {
  const parsed = parseSignInQr(text);
  if (parsed.kind === 'not_sign_in') {
    return {kind: 'not_sign_in'};
  }
  if (parsed.kind === 'invalid') {
    return {kind: 'invalid_qr'};
  }
  const {qr} = parsed;
  let selected: StoredEnrollment | undefined;
  for (const enrollment of enrollments) {
    if (
      !isScanCandidate(enrollment) ||
      resolveEnrollmentTrustZoneId(enrollment) !== qr.authUrl ||
      validateAuthUrl(enrollment.installation?.authUrl) !== qr.authUrl
    ) {
      continue;
    }
    let key;
    try {
      key = await cryptoService.getPublicKey(enrollment.id);
    } catch (error) {
      if ((error as {code?: string} | null)?.code === 'EZK_KEY_NOT_FOUND') {
        continue;
      }
      throw error;
    }
    if (key && signInRouteHint(qr, key) === qr.routeHint) {
      if (selected) {
        return {kind: 'no_enrollment'};
      }
      selected = enrollment;
    }
  }
  if (!selected || options?.isCurrent?.() === false) {
    return {kind: 'no_enrollment'};
  }
  const checkedAt = new Date().toISOString();
  await options?.onBeforePull?.(selected, checkedAt);
  if (options?.isCurrent?.() === false) {
    return {kind: 'no_enrollment'};
  }
  const result = await claimPendingAttempt(selected, qr.code, {checkedAt, selector: qr.selector});
  if (result.kind === 'attempt') {
    return {kind: 'attempt', enrollment: selected, attempt: result.attempt};
  }
  return result.kind === 'none' ? {kind: 'no_match'} : result;
}
