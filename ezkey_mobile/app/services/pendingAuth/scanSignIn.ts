/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Module: scanSignIn
 * Description: Scan-to-sign-in orchestration (#1892): parse the sign-in QR, find the local enrollments it
 *              is for, and run the scanned pull on each in turn until one answers with an attempt.
 * Security Context: The QR's Auth API URL is only used to match a local enrollment; every call goes to the
 *                   URL the enrollment was bound with, and a QR no local enrollment matches makes no network
 *                   call (brief TB-2026-12-17 § Delegated decisions, §12). A malformed `EZKA1` text is refused,
 *                   never turned into a typed pull (rule 5). The text and the selector are never logged.
 * @since 2026
 */

import {isAuthAttemptBindingFailed} from '../api/authApiProblem';
import type {StoredEnrollment} from '../storage/enrollmentStorage';
import {resolveEnrollmentTrustZoneId} from '../../utils/installationMetadata';
import {ENROLLMENT_KEY_MISSING} from '../../utils/localEnrollmentIdentity';
import {parseSignInQr, type SignInQr} from '../../utils/signInQr';
import {claimPendingAttempt, type ClaimPendingFailClosedReason} from './claimPendingAttempt';
import type {PendingAttempt} from './types';

/**
 * Outcome of one scan.
 *
 * @since 2026
 */
export type ScanSignInResult =
  /** Not a sign-in QR (no `EZKA1` prefix). */
  | {kind: 'not_sign_in'}
  /** Starts with `EZKA1` but does not parse: "This QR is not a valid sign-in code". */
  | {kind: 'invalid_qr'}
  /** No local enrollment for this integration and installation: no network call was made. */
  | {kind: 'no_enrollment'}
  /** Every matching enrollment answered 204 (expired, already scanned, or another attempt). */
  | {kind: 'no_match'}
  | {kind: 'fail_closed'; reason: ClaimPendingFailClosedReason}
  | {kind: 'attempt'; enrollment: StoredEnrollment; attempt: PendingAttempt};

/**
 * Options for {@link signInWithScannedText}.
 *
 * @since 2026
 */
export type ScanSignInOptions = {
  /** Called before each pull, for example to record the enrollment's last verification time. */
  onBeforePull?: (enrollment: StoredEnrollment, checkedAt: string) => Promise<void> | void;
};

/**
 * Local enrollments a sign-in QR may be for: same normalized Auth API URL (installation), minus
 * administrator enrollments (no QR selects an administrator attempt in v0.3.0; pulling them would
 * only spend their budget and link them to the scan).
 *
 * The QR's integration id is parsed and validated but not matched: the bind response carries no
 * integration id, so a stored `integrationId` holds the server enrollment id and cannot be compared
 * (#1892). Each candidate is pulled in turn; the selector lets only the attempt's own enrollment
 * answer, and no call ever goes to a host the phone was not enrolled with.
 *
 * @param enrollments Healthy local enrollments.
 * @param qr Parsed sign-in QR.
 * @return Matching enrollments, in list order.
 * @since 2026
 */
export function findEnrollmentsForSignInQr(
  enrollments: readonly StoredEnrollment[],
  qr: SignInQr,
): StoredEnrollment[] {
  return enrollments.filter(
    enrollment =>
      enrollment.isSystemIntegration !== true &&
      enrollment.adminType == null &&
      resolveEnrollmentTrustZoneId(enrollment) === qr.authUrl,
  );
}

const isRateLimited = (error: unknown): boolean =>
  typeof error === 'object' &&
  error != null &&
  (error as {response?: {status?: unknown}}).response?.status === 429;

/** Failures that belong to one candidate: the scan moves on and reports it only if nothing answers. */
const isEnrollmentLocalFailure = (error: unknown): boolean =>
  isAuthAttemptBindingFailed(error) ||
  isRateLimited(error) ||
  (error instanceof Error && error.name === ENROLLMENT_KEY_MISSING);

/**
 * Runs one scan: parse, match, then the scanned pull on each matching enrollment until a `200`.
 *
 * A `204` moves to the next enrollment. A failure that belongs to one enrollment (the server no longer
 * accepts it, or its key is gone) also moves on; if no enrollment yields an attempt, the first such
 * error is thrown so the caller shows its usual message. Any other failure stops at once: a bad
 * signature is fail-closed, and a transport error is reported as is.
 *
 * @param text Scanned (or, in a debug harness, pasted) text.
 * @param enrollments Healthy local enrollments.
 * @param options Optional hook before each pull.
 * @return The scan outcome.
 * @throws Error from the pull when it cannot be settled here.
 * @since 2026
 */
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
  const candidates = findEnrollmentsForSignInQr(enrollments, qr);
  if (candidates.length === 0) {
    return {kind: 'no_enrollment'};
  }

  let firstLocalFailure: unknown;
  for (const enrollment of candidates) {
    const checkedAt = new Date().toISOString();
    await options?.onBeforePull?.(enrollment, checkedAt);
    let result;
    try {
      result = await claimPendingAttempt(enrollment, qr.code, {checkedAt, selector: qr.selector});
    } catch (error) {
      if (isEnrollmentLocalFailure(error)) {
        firstLocalFailure ??= error;
        continue;
      }
      throw error;
    }
    if (result.kind === 'attempt') {
      return {kind: 'attempt', enrollment, attempt: result.attempt};
    }
    if (result.kind === 'fail_closed') {
      return {kind: 'fail_closed', reason: result.reason};
    }
  }
  if (firstLocalFailure !== undefined) {
    throw firstLocalFailure;
  }
  return {kind: 'no_match'};
}
