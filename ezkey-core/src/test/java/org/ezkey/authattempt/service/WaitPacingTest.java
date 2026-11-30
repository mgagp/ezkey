/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: WaitPacingTest
 * Description: Deadline-paced pause schedule of the auth-attempt wait loops (#1586 R9).
 */

package org.ezkey.authattempt.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WaitPacingTest {

  private static final long START = 1_000_000L;
  private static final long POLLING = 2_000L;

  @Test
  @DisplayName("the pause ends on the next tick from the start, whatever the poll cost")
  void pauseEndsOnNextTickRegardlessOfPollCost() {
    long stopAt = START + 120_000L;

    assertEquals(POLLING, WaitPacing.pauseMillis(START, POLLING, START, stopAt));
    assertEquals(POLLING - 25, WaitPacing.pauseMillis(START, POLLING, START + 25, stopAt));
    assertEquals(POLLING - 700, WaitPacing.pauseMillis(START, POLLING, START + 4_700, stopAt));
  }

  @Test
  @DisplayName("a poll slower than the interval skips the missed ticks instead of catching up")
  void slowPollSkipsMissedTicks() {
    assertEquals(1_000L, WaitPacing.pauseMillis(START, POLLING, START + 5_000, START + 120_000L));
  }

  @Test
  @DisplayName("the last pause ends at the stop instant, not on the tick after it")
  void lastPauseEndsAtStopInstant() {
    long stopAt = START + 119_001L;

    assertEquals(1_001L, WaitPacing.pauseMillis(START, POLLING, START + 118_000, stopAt));
    assertEquals(0L, WaitPacing.pauseMillis(START, POLLING, stopAt, stopAt));
  }

  @Test
  @DisplayName("stop instant is the first millisecond after the expiry, or the deadline if earlier")
  void stopAtIsFirstMillisecondAfterExpiryOrDeadline() {
    OffsetDateTime expiresAt =
        OffsetDateTime.ofInstant(Instant.ofEpochSecond(1_000, 500_000), ZoneOffset.UTC);
    long expected = 1_000_001L;

    assertEquals(expected, WaitPacing.stopAt(Long.MAX_VALUE, expiresAt));
    assertTrue(
        OffsetDateTime.ofInstant(Instant.ofEpochMilli(expected), ZoneOffset.UTC)
            .isAfter(expiresAt));
    assertEquals(999_000L, WaitPacing.stopAt(999_000L, expiresAt));
    assertEquals(999_000L, WaitPacing.stopAt(999_000L, null));
  }
}
