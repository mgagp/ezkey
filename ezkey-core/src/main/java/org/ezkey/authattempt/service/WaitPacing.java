/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Utility: WaitPacing
 * Description: Deadline-paced pause schedule for auth-attempt wait loops (#1586 R9).
 */

package org.ezkey.authattempt.service;

import java.time.OffsetDateTime;

/**
 * Pause schedule shared by the loops that wait on an auth attempt.
 *
 * <p>Polls fall on fixed ticks counted from the start of the wait, whatever each poll costs, and
 * the last pause ends at the first instant the attempt counts as expired (or at the wait deadline,
 * whichever comes first). A loop that queries the database before each pause therefore ends at the
 * same moment as one that does not: with a fixed pause after each poll, the query time added up
 * over a 120 s wait, and the admin login decoy, which queries nothing, ended up to a second earlier
 * than a real attempt. — Coordination
 *
 * @since 2026
 */
public final class WaitPacing {

  private WaitPacing() {}

  /**
   * Returns how long to pause before the next poll.
   *
   * @param startMillis clock milliseconds when the wait started
   * @param pollingMillis polling interval, strictly positive
   * @param nowMillis current clock milliseconds
   * @param stopAtMillis instant at which the loop must check again regardless of the tick (see
   *     {@link #stopAt(long, OffsetDateTime)})
   * @return pause in milliseconds, 0 when the loop should poll again at once
   */
  public static long pauseMillis(
      long startMillis, long pollingMillis, long nowMillis, long stopAtMillis) {
    long elapsed = Math.max(0L, nowMillis - startMillis);
    long nextTick = startMillis + (elapsed / pollingMillis + 1) * pollingMillis;
    return Math.max(0L, Math.min(nextTick, stopAtMillis) - nowMillis);
  }

  /**
   * Returns the earliest instant the loop must check again: the wait deadline, or the first clock
   * millisecond at which {@code now.isAfter(expiresAt)} holds, whichever comes first.
   *
   * @param deadlineMillis wait deadline in clock milliseconds
   * @param expiresAt attempt expiry, or null when unknown
   * @return the stop instant in clock milliseconds
   */
  public static long stopAt(long deadlineMillis, OffsetDateTime expiresAt) {
    if (expiresAt == null) {
      return deadlineMillis;
    }
    long firstExpiredMillis = expiresAt.toInstant().toEpochMilli() + 1;
    return Math.min(deadlineMillis, firstExpiredMillis);
  }
}
