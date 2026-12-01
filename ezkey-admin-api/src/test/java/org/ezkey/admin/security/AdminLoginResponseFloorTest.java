/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AdminLoginResponseFloorTest
 * Description: Pause requested by the admin login response floor (#1586 R4).
 */

package org.ezkey.admin.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.ezkey.admin.config.AdminSecurityProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Runs the floor on a clock the test moves by hand and records the pause it requests, so no
 * wall-clock duration is measured.
 */
class AdminLoginResponseFloorTest {

  private final ManualClock clock = new ManualClock();
  private final List<Long> pauses = new ArrayList<>();

  @AfterEach
  void clearInterrupt() {
    Thread.interrupted();
  }

  @Test
  @DisplayName("pads the remainder of the floor after fast work")
  void padsRemainderAfterFastWork() {
    AdminLoginResponseFloor floor = floor(250);

    long start = floor.start();
    clock.advance(19);
    floor.pad(start);

    assertEquals(List.of(231L), pauses);
  }

  @Test
  @DisplayName("does not pause when the work already exceeded the floor")
  void noPauseWhenWorkExceedsFloor() {
    AdminLoginResponseFloor floor = floor(250);

    long start = floor.start();
    clock.advance(250);
    floor.pad(start);
    long secondStart = floor.start();
    clock.advance(900);
    floor.pad(secondStart);

    assertEquals(List.of(), pauses);
  }

  @Test
  @DisplayName("a floor of 0 or below disables the pause")
  void zeroOrNegativeFloorDisablesPause() {
    floor(0).pad(clock.millis());
    floor(-5).pad(clock.millis());

    assertEquals(List.of(), pauses);
  }

  @Test
  @DisplayName("an interrupted pause returns and keeps the interrupt flag")
  void interruptedPauseKeepsInterruptFlag() {
    AdminSecurityProperties properties = new AdminSecurityProperties();
    AdminLoginResponseFloor floor =
        new AdminLoginResponseFloor(
            clock,
            _ -> {
              throw new InterruptedException("test");
            },
            properties);

    floor.pad(floor.start());

    assertTrue(Thread.currentThread().isInterrupted());
  }

  private AdminLoginResponseFloor floor(long floorMillis) {
    AdminSecurityProperties properties = new AdminSecurityProperties();
    properties.setLoginResponseFloorMs(floorMillis);
    return new AdminLoginResponseFloor(clock, pauses::add, properties);
  }

  /** UTC clock moved only by the test. */
  private static final class ManualClock extends Clock {

    private Instant instant = Instant.parse("2026-11-30T12:00:00Z");

    void advance(long millis) {
      instant = instant.plusMillis(millis);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return instant;
    }
  }
}
