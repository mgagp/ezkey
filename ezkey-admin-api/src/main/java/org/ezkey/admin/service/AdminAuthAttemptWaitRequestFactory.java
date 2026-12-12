/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Factory: AdminAuthAttemptWaitRequestFactory
 * Description: Builds {@link org.ezkey.authattempt.domain.AuthAttemptWaitRequest} for admin
 *     passwordless flows, aligned with persisted auth attempt TTL.
 */

package org.ezkey.admin.service;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import org.ezkey.authattempt.domain.AuthAttemptWaitRequest;
import org.ezkey.authattempt.domain.entity.AuthAttempt;
import org.ezkey.authattempt.service.AuthAttemptWaitService;

/**
 * Builds {@link AuthAttemptWaitRequest} values for admin passwordless login and wait endpoints.
 *
 * <p>Timeouts are derived from {@code ezkey.core.auth-attempt.ttl-seconds} (or remaining time until
 * {@link AuthAttempt#getExpiresAt()}) plus a small slack, capped at the caller's maximum wait slice
 * ({@code ezkey.http.request-budget-seconds} minus a margin, #784), so a request never outlives the
 * proxy timeout.
 *
 * <p><b>Slices:</b> when the remaining time exceeds the slice, the wait ends with HTTP 408 while
 * the attempt row is still valid; the Admin UI then asks again until the attempt expires.
 *
 * <p><b>Project:</b> Ezkey - Open Source Cryptographic MFA Platform
 *
 * <p><b>License:</b> MIT
 *
 * @author Ezkey contributors
 * @since 2025
 */
public final class AdminAuthAttemptWaitRequestFactory {

  /**
   * Polling interval for {@link AuthAttemptWaitService} (seconds). Must be {@code <=} wait timeout.
   */
  public static final int POLLING_SECONDS = 2;

  /**
   * Extra seconds added to TTL or remaining time so the wait loop does not stop just before DB
   * expiry. The result is capped by the caller's maximum wait slice.
   */
  public static final int TIMEOUT_SLACK_SECONDS = 15;

  private AdminAuthAttemptWaitRequestFactory() {}

  /**
   * Wait request right after {@link org.ezkey.authattempt.service.AuthAttemptService#create}:
   * {@code min(maxWaitSeconds, ttlSeconds + slack)}.
   *
   * @param ttlSeconds from {@link org.ezkey.authattempt.domain.AuthAttemptCreateResponse
   *     #getTimeoutSeconds()} — null or non-positive falls back to {@code maxWaitSeconds}
   * @param maxWaitSeconds longest wait slice ({@code HttpRequestBudgetProperties#maxWaitSeconds()})
   */
  public static AuthAttemptWaitRequest forNewAttempt(Integer ttlSeconds, int maxWaitSeconds) {
    int ttl = ttlSeconds != null && ttlSeconds > 0 ? ttlSeconds : maxWaitSeconds;
    int timeout = Math.min(maxWaitSeconds, Math.max(1, ttl + TIMEOUT_SLACK_SECONDS));
    if (timeout < POLLING_SECONDS) {
      timeout = POLLING_SECONDS;
    }
    return new AuthAttemptWaitRequest(timeout, POLLING_SECONDS);
  }

  /**
   * Wait request for {@code /passwordless-wait}: remaining time until {@link
   * AuthAttempt#getExpiresAt()} plus slack, capped at {@code maxWaitSeconds}.
   *
   * @param authAttempt the loaded attempt
   * @param maxWaitSeconds longest wait slice
   */
  public static AuthAttemptWaitRequest forLoadedAttempt(
      AuthAttempt authAttempt, int maxWaitSeconds) {
    return forExpiresAt(authAttempt.getExpiresAt(), Clock.systemUTC(), maxWaitSeconds);
  }

  /**
   * Wait request for an attempt that expires at {@code expiresAt}: remaining time on {@code clock}
   * plus slack, capped at {@code maxWaitSeconds}. The login decoy uses it with the same clock as
   * its wait loop (#1586 A4).
   *
   * @param expiresAt attempt expiry; null falls back to {@code maxWaitSeconds}
   * @param clock time source for the remaining duration
   * @param maxWaitSeconds longest wait slice
   * @return the wait request
   */
  public static AuthAttemptWaitRequest forExpiresAt(
      OffsetDateTime expiresAt, Clock clock, int maxWaitSeconds) {
    if (expiresAt == null) {
      return new AuthAttemptWaitRequest(maxWaitSeconds, POLLING_SECONDS);
    }
    long remaining = Duration.between(OffsetDateTime.now(clock), expiresAt).getSeconds();
    int timeout = (int) Math.min(maxWaitSeconds, Math.max(1, remaining + TIMEOUT_SLACK_SECONDS));
    if (timeout < POLLING_SECONDS) {
      timeout = POLLING_SECONDS;
    }
    return new AuthAttemptWaitRequest(timeout, POLLING_SECONDS);
  }
}
