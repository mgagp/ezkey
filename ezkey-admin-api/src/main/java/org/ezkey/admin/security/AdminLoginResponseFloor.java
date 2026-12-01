/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Component: AdminLoginResponseFloor
 * Description: Common latency floor for admin login and cancel responses (#1586 R4, R10).
 */

package org.ezkey.admin.security;

import java.time.Clock;
import org.ezkey.admin.config.AdminSecurityProperties;
import org.ezkey.util.Sleeper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Holds every {@code POST /login} and {@code POST /passwordless-cancel} response until a common
 * floor has elapsed since the request reached the controller.
 *
 * <p>Cancel had the same gap as login (QA: median 5.0 ms real, 2.8 ms decoy): a real cancel reads
 * and writes the attempt, a decoy cancel only checks the HMAC, so it waits out the same floor
 * (#1586 R10).
 *
 * <p>A real pending login creates an auth attempt (lock, inserts, commit); the decoy only reserves
 * an id and seals a secret, so its first response came back faster (campaign 02 re-measure: median
 * 19 ms real, 8 ms decoy). Doing the same work on the decoy path would mean writing rows for
 * unknown names, so both paths instead wait out a floor calibrated above the real path. The pause
 * runs in the controller, outside any transaction, on routes excluded from open-in-view ({@code
 * AdminOpenInViewConfig}), so it holds no database connection (#1603); a servlet filter would run
 * after the body is written. A response whose work exceeds the floor is not padded, so the floor
 * hides the difference only while both paths stay under it (residual recorded in {@code
 * docs/SECURITY_POSTURE.md}). — Coordination
 *
 * @since 2026
 */
@Component
public class AdminLoginResponseFloor {

  private static final Logger logger = LoggerFactory.getLogger(AdminLoginResponseFloor.class);

  private final Clock clock;
  private final Sleeper sleeper;
  private final long floorMillis;

  /**
   * Creates the floor.
   *
   * @param clock time source shared with the login wait loops
   * @param sleeper pause implementation
   * @param securityProperties source of {@code ezkey.security.admin.login-response-floor-ms}
   */
  public AdminLoginResponseFloor(
      Clock clock, Sleeper sleeper, AdminSecurityProperties securityProperties) {
    this.clock = clock;
    this.sleeper = sleeper;
    this.floorMillis = Math.max(0L, securityProperties.getLoginResponseFloorMs());
  }

  /**
   * Marks the start of a login request.
   *
   * @return the start instant in clock milliseconds, to pass to {@link #pad(long)}
   */
  public long start() {
    return clock.millis();
  }

  /**
   * Pauses until the floor has elapsed since {@code startMillis}; returns at once when it has.
   *
   * @param startMillis value returned by {@link #start()} for this request
   */
  public void pad(long startMillis) {
    long remaining = floorMillis - (clock.millis() - startMillis);
    if (remaining <= 0) {
      return;
    }
    try {
      sleeper.sleep(remaining);
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      logger.warn("Login response floor interrupted");
    }
  }
}
