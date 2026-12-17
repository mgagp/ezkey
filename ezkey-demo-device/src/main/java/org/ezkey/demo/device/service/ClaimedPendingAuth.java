/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.demo.device.service;

import java.time.Instant;

/**
 * Session-cached pending auth claim after a successful Auth API {@code pending} pull.
 *
 * <p>Auth API pending is read-once ({@code PENDING} → {@code READ}). Demo Device keeps the claim in
 * HTTP session so a second GET (double navigation, re-check, refresh) can re-show Approve/Deny
 * without calling pending again and getting HTTP 204.
 *
 * <p>{@code expiresAt} bounds how long that rehydration may hide a newer pending pull. Prefer the
 * server value from the pending JSON when present; otherwise {@link ClaimExpiresAtResolver} uses
 * {@code claimedAt + ezkey.demo-device.claimed-pending-attempt-ttl} (default 120 s). Auth API
 * pending currently omits expiry (#834). {@link PendingAuthClaimSession#findOpen} invalidates at
 * {@code min(expiresAt, claimedAt + 10 min)} when {@code expiresAt} is present.
 *
 * @param enrollmentId enrollment that claimed the attempt
 * @param authAttemptId claimed auth attempt id
 * @param authAttemptProofToken proof token required for respond
 * @param challengeCode the code the person typed; it selected the attempt and is sent again at
 *     respond (never logged)
 * @param claimedAt instant when the claim was stored in session
 * @param expiresAt session invalidation instant for this claim; {@code null} means use only the
 *     session TTL cap
 * @param autoAcceptEligible the signed eligibility flag of a scanned pull (#1892); {@code null} for
 *     a typed pull, which has none
 * @since 2026
 */
public record ClaimedPendingAuth(
    Integer enrollmentId,
    Integer authAttemptId,
    String authAttemptProofToken,
    int challengeCode,
    Instant claimedAt,
    Instant expiresAt,
    Boolean autoAcceptEligible) {

  /**
   * Typed-code claim: no QR was scanned, so no eligibility answer exists ({@code null}).
   *
   * @param enrollmentId local enrollment id
   * @param authAttemptId claimed attempt id
   * @param authAttemptProofToken proof token from the pending answer
   * @param challengeCode the code
   * @param claimedAt when the claim was made
   * @param expiresAt when the attempt expires, or {@code null}
   */
  public ClaimedPendingAuth(
      Integer enrollmentId,
      Integer authAttemptId,
      String authAttemptProofToken,
      int challengeCode,
      Instant claimedAt,
      Instant expiresAt) {
    this(
        enrollmentId,
        authAttemptId,
        authAttemptProofToken,
        challengeCode,
        claimedAt,
        expiresAt,
        null);
  }

  /** Masks the proof token and the code so a stray log line cannot leak them. */
  @Override
  public String toString() {
    return "ClaimedPendingAuth{enrollmentId="
        + enrollmentId
        + ", authAttemptId="
        + authAttemptId
        + ", authAttemptProofToken=[PROTECTED], challengeCode=[PROTECTED], claimedAt="
        + claimedAt
        + ", expiresAt="
        + expiresAt
        + ", autoAcceptEligible="
        + autoAcceptEligible
        + '}';
  }

  /**
   * Creates a claim snapshot at the current instant.
   *
   * @param enrollmentId enrollment that claimed the attempt
   * @param authAttemptId claimed auth attempt id
   * @param authAttemptProofToken proof token required for respond
   * @param challengeCode the code the person typed
   * @param expiresAt session invalidation instant (may be {@code null})
   * @return claim with {@code claimedAt} set to {@link Instant#now()}
   */
  public static ClaimedPendingAuth of(
      Integer enrollmentId,
      Integer authAttemptId,
      String authAttemptProofToken,
      int challengeCode,
      Instant expiresAt) {
    return new ClaimedPendingAuth(
        enrollmentId,
        authAttemptId,
        authAttemptProofToken,
        challengeCode,
        Instant.now(),
        expiresAt);
  }
}
