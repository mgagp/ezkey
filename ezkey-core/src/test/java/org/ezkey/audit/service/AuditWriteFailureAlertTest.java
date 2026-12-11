/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AuditWriteFailureAlertTest
 * Description: Throttle, absorbed count and fail-open posture of the audit write alert (#1581).
 */

package org.ezkey.audit.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.ezkey.alert.domain.AlertSeverity;
import org.ezkey.alert.domain.AlertType;
import org.ezkey.alert.domain.entity.Alert;
import org.ezkey.alert.service.AlertService;
import org.ezkey.audit.domain.EventType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

/**
 * Producer of {@link AlertType#AUDIT_WRITE_FAILED}.
 *
 * @since 2026
 */
@DisplayName("Audit write failure alert (#1581)")
class AuditWriteFailureAlertTest {

  private static final Instant START = Instant.parse("2026-12-10T12:00:00Z");

  private final AlertService alerts = mock(AlertService.class);
  private final Clock clock = mock(Clock.class);
  private final PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
  private final AuditWriteFailureAlert alert;

  AuditWriteFailureAlertTest() {
    when(txManager.getTransaction(any(TransactionDefinition.class)))
        .thenReturn(mock(TransactionStatus.class));
    alert = new AuditWriteFailureAlert(alerts, clock, txManager);
  }

  @Test
  @DisplayName("one write per 60 s per replica; the payload counts the writes absorbed meanwhile")
  void throttles_andCountsAbsorbedWrites() {
    when(clock.instant())
        .thenReturn(START, START.plusSeconds(10), START.plusSeconds(59), START.plusSeconds(60));
    when(alerts.raiseOrTouchUnannounced(any(), any(), anyString(), anyString()))
        .thenReturn(Optional.empty());
    Exception failure =
        new DataAccessResourceFailureException("x", new SQLException("connection refused"));

    alert.recordAbsorbedWrite(EventType.ADMIN_LOGIN, failure);
    alert.recordAbsorbedWrite(EventType.ADMIN_LOGIN, failure);
    alert.recordAbsorbedWrite(EventType.ADMIN_LOGIN, failure);
    alert.recordAbsorbedWrite(EventType.ADMIN_LOGOUT, failure);

    verify(alerts)
        .raiseOrTouchUnannounced(
            AlertType.AUDIT_WRITE_FAILED,
            AlertSeverity.WARNING,
            "AUDIT_WRITE_FAILED",
            "{\"eventType\":\"ADMIN_LOGIN\",\"error\":\"SQLException\",\"absorbed\":1}");
    verify(alerts)
        .raiseOrTouchUnannounced(
            AlertType.AUDIT_WRITE_FAILED,
            AlertSeverity.WARNING,
            "AUDIT_WRITE_FAILED",
            "{\"eventType\":\"ADMIN_LOGOUT\",\"error\":\"SQLException\",\"absorbed\":3}");
    verify(alerts, times(2)).raiseOrTouchUnannounced(any(), any(), anyString(), anyString());
    verify(txManager, times(2))
        .getTransaction(
            argThat(def ->
                def.getPropagationBehavior() == TransactionDefinition.PROPAGATION_REQUIRES_NEW));
  }

  @Test
  @DisplayName("a new alert is announced after its own transaction")
  void newAlert_isAnnounced() {
    when(clock.instant()).thenReturn(START);
    Alert created = new Alert();
    when(alerts.raiseOrTouchUnannounced(any(), any(), anyString(), anyString()))
        .thenReturn(Optional.of(created));

    alert.recordAbsorbedWrite(EventType.ADMIN_LOGIN, new IllegalStateException("x"));

    verify(alerts).announceRaised(created);
  }

  @Test
  @DisplayName("a failing alert store never throws to the audit path")
  void failsOpen() {
    when(clock.instant()).thenReturn(START);
    when(alerts.raiseOrTouchUnannounced(any(), any(), anyString(), anyString()))
        .thenThrow(new IllegalStateException("down"));

    assertThatCode(() -> alert.recordAbsorbedWrite(EventType.ADMIN_LOGIN, new RuntimeException()))
        .doesNotThrowAnyException();
    verify(alerts, never()).announceRaised(any());
  }

  @Test
  @DisplayName("payload holds names only, never a message")
  void payload_holdsNamesOnly() {
    String payload =
        AuditWriteFailureAlert.payload(
            null, new RuntimeException("secret-ish message", new SQLException("row (1, x)")), 2);

    assertThat(payload)
        .isEqualTo("{\"eventType\":\"UNKNOWN\",\"error\":\"SQLException\",\"absorbed\":2}");
  }

  @Test
  @DisplayName("a cyclic cause chain does not spin the request thread")
  void cyclicCauseChain_terminates() {
    SQLException a = new SQLException("a", "42501");
    RuntimeException b = new RuntimeException("b", a);
    a.initCause(b);

    assertThat(AuditLogService.sqlState(b)).isEqualTo("42501");
    assertThatCode(() -> AuditWriteFailureAlert.rootErrorName(b)).doesNotThrowAnyException();
    assertThat(AuditWriteFailureAlert.isConnectionUnavailable(b)).isFalse();
  }

  @Test
  @DisplayName("no alert write when no connection can be had; the count carries over")
  void connectionUnavailable_skips_andKeepsCount() {
    when(clock.instant()).thenReturn(START);
    when(alerts.raiseOrTouchUnannounced(any(), any(), anyString(), anyString()))
        .thenReturn(Optional.empty());

    alert.recordAbsorbedWrite(
        EventType.ADMIN_LOGIN,
        new CannotCreateTransactionException(
            "pool", new SQLTransientConnectionException("timeout")));
    alert.recordAbsorbedWrite(EventType.ADMIN_LOGIN, new IllegalStateException("x"));

    verify(alerts)
        .raiseOrTouchUnannounced(
            AlertType.AUDIT_WRITE_FAILED,
            AlertSeverity.WARNING,
            "AUDIT_WRITE_FAILED",
            "{\"eventType\":\"ADMIN_LOGIN\",\"error\":\"IllegalStateException\",\"absorbed\":2}");
  }

  @Test
  @DisplayName("the count of a failed alert write carries over to the next one")
  void failedAlertWrite_keepsCount() {
    when(clock.instant()).thenReturn(START, START.plusSeconds(60));
    when(alerts.raiseOrTouchUnannounced(any(), any(), anyString(), anyString()))
        .thenThrow(new IllegalStateException("down"))
        .thenReturn(Optional.empty());

    alert.recordAbsorbedWrite(EventType.ADMIN_LOGIN, new IllegalStateException("x"));
    alert.recordAbsorbedWrite(EventType.ADMIN_LOGIN, new IllegalStateException("x"));

    verify(alerts).raiseOrTouchUnannounced(any(), any(), anyString(), contains("\"absorbed\":2"));
  }
}
