/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AuthAttemptCapAlertTest
 * Description: The cap alert is throttled per enrollment and never fails the refusal (#1652).
 */

package org.ezkey.authattempt.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.ezkey.alert.domain.AlertSeverity;
import org.ezkey.alert.domain.AlertType;
import org.ezkey.alert.service.AlertService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Throttle and fail-open posture of {@link AuthAttemptCapAlert}.
 *
 * @since 2026
 */
@DisplayName("Cap alert (#1652)")
class AuthAttemptCapAlertTest {

  private final AlertService alerts = mock(AlertService.class);
  private final Clock clock = mock(Clock.class);
  private final AuthAttemptCapAlert capAlert = new AuthAttemptCapAlert(alerts, clock);

  @Test
  @DisplayName("one write per enrollment per 60 s")
  void throttlesPerEnrollment() {
    Instant start = Instant.parse("2026-12-07T12:00:00Z");
    when(clock.instant())
        .thenReturn(start, start.plusSeconds(59), start.plusSeconds(59), start.plusSeconds(60));
    when(alerts.raiseOrTouchUnannounced(any(), any(), anyString(), anyString()))
        .thenReturn(Optional.empty());

    capAlert.raiseOrTouch(7);
    capAlert.raiseOrTouch(7);
    capAlert.raiseOrTouch(8);
    capAlert.raiseOrTouch(7);

    verify(alerts, times(2))
        .raiseOrTouchUnannounced(
            eq(AlertType.AUTH_ATTEMPT_CAP_REACHED),
            eq(AlertSeverity.WARNING),
            eq("AUTH_ATTEMPT_CAP_REACHED:7"),
            eq("{\"enrollmentId\":7}"));
    verify(alerts)
        .raiseOrTouchUnannounced(any(), any(), eq("AUTH_ATTEMPT_CAP_REACHED:8"), anyString());
  }

  @Test
  @DisplayName("a failing alert store never changes the refusal")
  void failsOpen() {
    when(clock.instant()).thenReturn(Instant.parse("2026-12-07T12:00:00Z"));
    when(alerts.raiseOrTouchUnannounced(any(), any(), anyString(), anyString()))
        .thenThrow(new IllegalStateException("down"));

    assertThatCode(() -> capAlert.raiseOrTouch(7)).doesNotThrowAnyException();
  }
}
