/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Component: AuthAttemptCapAlert
 * Description: Operator alert raised when an enrollment reaches its live-attempt cap (#1652).
 */

package org.ezkey.authattempt.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.ezkey.alert.domain.AlertSeverity;
import org.ezkey.alert.domain.AlertType;
import org.ezkey.alert.service.AlertService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Operator alert for a create refused at the live-attempt cap (ADR-0021).
 *
 * <p>Called by the caller of {@link AuthAttemptService#create} after the create transaction has
 * ended (rolled back), never from inside it, so no second connection is asked for while one is held
 * (#1603). Throttled in memory to one write per enrollment per {@value #THROTTLE_SECONDS} seconds
 * per replica, so a flood does not write once per refusal. Fail-open: an alert failure is logged
 * and never changes the 409.
 *
 * @since 2026
 */
@Component
public class AuthAttemptCapAlert {

  private static final Logger logger = LoggerFactory.getLogger(AuthAttemptCapAlert.class);

  private static final long THROTTLE_SECONDS = 60;
  private static final Duration THROTTLE = Duration.ofSeconds(THROTTLE_SECONDS);
  private static final int PURGE_ABOVE = 1_000;

  private final AlertService alertService;
  private final Clock clock;
  private final Map<Integer, Instant> lastRaised = new ConcurrentHashMap<>();

  /**
   * Creates the component.
   *
   * @param alertService alert subsystem entry point
   * @param clock time source of the throttle
   */
  public AuthAttemptCapAlert(AlertService alertService, Clock clock) {
    this.alertService = alertService;
    this.clock = clock;
  }

  /**
   * Raises or touches the cap alert of an enrollment, unless one was written in the last minute.
   *
   * @param enrollmentId the enrollment that holds the maximum number of live attempts
   */
  public void raiseOrTouch(Integer enrollmentId) {
    if (enrollmentId == null || !claimSlot(enrollmentId)) {
      return;
    }
    try {
      // Two steps, each with its own connection, one after the other (#1603).
      alertService
          .raiseOrTouchUnannounced(
              AlertType.AUTH_ATTEMPT_CAP_REACHED,
              AlertSeverity.WARNING,
              "AUTH_ATTEMPT_CAP_REACHED:" + enrollmentId,
              "{\"enrollmentId\":" + enrollmentId + "}")
          .ifPresent(alertService::announceRaised);
    } catch (RuntimeException ex) { // CHECKSTYLE IGNORE IllegalCatch
      logger.warn("Cap alert was not recorded for enrollment {}", enrollmentId, ex);
    }
  }

  private boolean claimSlot(Integer enrollmentId) {
    Instant now = clock.instant();
    if (lastRaised.size() > PURGE_ABOVE) {
      lastRaised.values().removeIf(at -> !at.plus(THROTTLE).isAfter(now));
    }
    boolean[] claimed = {false};
    lastRaised.compute(
        enrollmentId,
        (_, previous) -> {
          if (previous != null && previous.plus(THROTTLE).isAfter(now)) {
            return previous;
          }
          claimed[0] = true;
          return now;
        });
    return claimed[0];
  }
}
