/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: RetroactiveIntegrityValidationServiceTest
 * Description: Unit tests for retroactive integrity orchestration.
 */

package org.ezkey.audit.integrity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.ezkey.alert.domain.AlertSeverity;
import org.ezkey.alert.domain.AlertStatus;
import org.ezkey.alert.domain.AlertType;
import org.ezkey.alert.domain.entity.Alert;
import org.ezkey.alert.repository.AlertRepository;
import org.ezkey.alert.service.AlertService;
import org.ezkey.audit.domain.EventType;
import org.ezkey.audit.domain.entity.AuditLog;
import org.ezkey.audit.domain.repository.AuditLogRepository;
import org.ezkey.audit.dto.EntryIntegrityConciliationStatus;
import org.ezkey.audit.dto.EntryIntegrityViolation;
import org.ezkey.audit.exception.IntegrityValidationDisabledException;
import org.ezkey.audit.service.AuditLogService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Unit tests for {@link RetroactiveIntegrityValidationService}.
 *
 * @since 2026
 */
@ExtendWith(MockitoExtension.class)
class RetroactiveIntegrityValidationServiceTest {

  private static final OffsetDateTime WINDOW_END =
      OffsetDateTime.of(2026, 6, 28, 2, 0, 0, 0, ZoneOffset.UTC);
  private static final OffsetDateTime WINDOW_START = WINDOW_END.minusHours(24);

  @Mock private NightlyIntegrityProperties nightlyProperties;
  private final IntegrityWindowCapProperties windowCapProperties =
      new IntegrityWindowCapProperties();
  @Mock private AuditChainVerificationService chainVerificationService;
  @Mock private AuditHmacService auditHmacService;
  @Mock private AuditLogRepository auditLogRepository;
  @Mock private AlertService alertService;
  @Mock private AlertRepository alertRepository;
  @Mock private AuditLogService auditLogService;
  @Mock private EntryIntegrityViolationClassifier entryIntegrityViolationClassifier;

  private RetroactiveIntegrityValidationService service;

  @BeforeEach
  void setUp() {
    service =
        new RetroactiveIntegrityValidationService(
            nightlyProperties,
            windowCapProperties,
            chainVerificationService,
            auditHmacService,
            auditLogRepository,
            alertService,
            alertRepository,
            auditLogService,
            entryIntegrityViolationClassifier);
    lenient().when(nightlyProperties.isEnabled()).thenReturn(true);
  }

  @Test
  void runValidation_whenNightlyDisabled_throwsAndWritesNoAudit() {
    when(nightlyProperties.isEnabled()).thenReturn(false);

    assertThrows(
        IntegrityValidationDisabledException.class,
        () ->
            service.runValidation(
                WINDOW_START, WINDOW_END, RetroactiveIntegrityValidationOptions.operator(true, 3)));

    verify(auditHmacService, never()).isActive();
    verify(auditLogService, never()).log(any());
  }

  private void stubNightlyWindowHours() {
    when(nightlyProperties.getWindowHours()).thenReturn(24);
  }

  @Test
  void validateWindow_skipsWhenHmacInactive() {
    stubNightlyWindowHours();
    when(auditHmacService.isActive()).thenReturn(false);

    RetroactiveIntegrityValidationService.RetroactiveIntegrityValidationResult result =
        service.validateWindow(WINDOW_END);

    assertTrue(result.skipped());
    assertFalse(result.alertRaised());
    verify(chainVerificationService, never()).verifyChain(any(), any(), any());
    verify(alertService, never()).raiseOrTouch(any(), any(), anyString(), any());
  }

  @Test
  void runValidation_operatorPath_returnsAlertIdAndTriggerSource() {
    when(auditHmacService.isActive()).thenReturn(true);
    EntryIntegrityViolation violation =
        new EntryIntegrityViolation(
            42L,
            "ADMIN_LOGIN",
            WINDOW_END.minusHours(1),
            "HMAC_MISMATCH",
            EntryIntegrityConciliationStatus.NONE,
            null);
    when(entryIntegrityViolationClassifier.collectRangeViolations(
            eq(auditLogRepository), eq(WINDOW_START), eq(WINDOW_END), any()))
        .thenReturn(
            new EntryIntegrityViolationClassifier.ViolationCollection(
                List.of(violation), List.of(violation)));
    when(chainVerificationService.verifyOperatorChain(any(), any(), any()))
        .thenReturn(intactReport());
    Alert saved = new Alert();
    saved.setAlertId(7L);
    when(alertService.raiseOrTouch(
            eq(AlertType.AUDIT_INTEGRITY_RUPTURE),
            eq(AlertSeverity.CRITICAL),
            anyString(),
            anyString()))
        .thenReturn(saved);

    RetroactiveIntegrityValidationService.RetroactiveIntegrityValidationResult result =
        service.runValidation(
            WINDOW_START, WINDOW_END, RetroactiveIntegrityValidationOptions.operator(true, 3));

    assertFalse(result.intact());
    assertTrue(result.alertRaised());
    assertEquals(7L, result.alertId());
    assertEquals(RetroactiveIntegrityValidationTriggerSource.OPERATOR, result.triggerSource());
    assertEquals(1, result.entryAlertEligibleCount());
  }

  @Test
  void runValidation_raiseAlertFalse_doesNotRaiseAlert() {
    when(auditHmacService.isActive()).thenReturn(true);
    EntryIntegrityViolation violation =
        new EntryIntegrityViolation(
            42L,
            "ADMIN_LOGIN",
            WINDOW_END.minusHours(1),
            "HMAC_MISMATCH",
            EntryIntegrityConciliationStatus.NONE,
            null);
    when(entryIntegrityViolationClassifier.collectRangeViolations(
            eq(auditLogRepository), eq(WINDOW_START), eq(WINDOW_END), any()))
        .thenReturn(
            new EntryIntegrityViolationClassifier.ViolationCollection(
                List.of(violation), List.of(violation)));
    when(chainVerificationService.verifyOperatorChain(any(), any(), any()))
        .thenReturn(intactReport());

    RetroactiveIntegrityValidationService.RetroactiveIntegrityValidationResult result =
        service.runValidation(
            WINDOW_START, WINDOW_END, RetroactiveIntegrityValidationOptions.operator(false, 3));

    assertFalse(result.intact());
    assertFalse(result.alertRaised());
    verify(alertService, never()).raiseOrTouch(any(), any(), anyString(), any());
    verify(auditLogService).log(any(AuditLog.class));
  }

  @Test
  void validateWindow_intactPath_doesNotRaiseAlert() {
    stubNightlyWindowHours();
    when(auditHmacService.isActive()).thenReturn(true);
    when(entryIntegrityViolationClassifier.collectRangeViolations(
            eq(auditLogRepository), eq(WINDOW_START), eq(WINDOW_END), any()))
        .thenReturn(
            new EntryIntegrityViolationClassifier.ViolationCollection(List.of(), List.of()));
    when(chainVerificationService.verifyChain(any(), any(), any())).thenReturn(intactReport());

    RetroactiveIntegrityValidationService.RetroactiveIntegrityValidationResult result =
        service.validateWindow(WINDOW_END);

    assertTrue(result.intact());
    assertFalse(result.alertRaised());
    verify(alertService, never()).raiseOrTouch(any(), any(), anyString(), any());
    verify(auditLogService).log(any(AuditLog.class));
  }

  @Test
  void validateWindow_entryHmacViolation_raisesIntegrityRuptureAlert() {
    stubNightlyWindowHours();
    when(auditHmacService.isActive()).thenReturn(true);
    EntryIntegrityViolation violation =
        new EntryIntegrityViolation(
            42L,
            "ADMIN_LOGIN",
            WINDOW_END.minusHours(1),
            "HMAC_MISMATCH",
            EntryIntegrityConciliationStatus.NONE,
            null);
    when(entryIntegrityViolationClassifier.collectRangeViolations(
            eq(auditLogRepository), eq(WINDOW_START), eq(WINDOW_END), any()))
        .thenReturn(
            new EntryIntegrityViolationClassifier.ViolationCollection(
                List.of(violation), List.of(violation)));
    when(chainVerificationService.verifyChain(any(), any(), any())).thenReturn(intactReport());
    Alert saved = new Alert();
    saved.setAlertId(7L);
    when(alertService.raiseOrTouch(
            eq(AlertType.AUDIT_INTEGRITY_RUPTURE),
            eq(AlertSeverity.CRITICAL),
            anyString(),
            anyString()))
        .thenReturn(saved);

    RetroactiveIntegrityValidationService.RetroactiveIntegrityValidationResult result =
        service.validateWindow(WINDOW_END);

    assertFalse(result.intact());
    assertTrue(result.alertRaised());
    verify(alertService)
        .raiseOrTouch(
            eq(AlertType.AUDIT_INTEGRITY_RUPTURE),
            eq(AlertSeverity.CRITICAL),
            anyString(),
            anyString());
  }

  @Test
  void validateWindow_c8_6_defersAlertWhenOnlyUndeclaredGapsAndHeartbeatOpen() {
    stubNightlyWindowHours();
    when(auditHmacService.isActive()).thenReturn(true);
    when(entryIntegrityViolationClassifier.collectRangeViolations(
            eq(auditLogRepository), eq(WINDOW_START), eq(WINDOW_END), any()))
        .thenReturn(
            new EntryIntegrityViolationClassifier.ViolationCollection(List.of(), List.of()));
    AuditChainVerificationService.UndeclaredGap gap =
        new AuditChainVerificationService.UndeclaredGap(
            WINDOW_END.minusHours(2), WINDOW_END.minusHours(1), 60);
    when(chainVerificationService.verifyChain(any(), any(), any()))
        .thenReturn(gapsOnlyReport(List.of(gap)));
    when(alertRepository.findByDedupeKeyAndStatus(
            AuditChainHeartbeatGuardService.HEARTBEAT_STALE_ALERT_DEDUPE_KEY, AlertStatus.OPEN))
        .thenReturn(Optional.of(new Alert()));

    RetroactiveIntegrityValidationService.RetroactiveIntegrityValidationResult result =
        service.validateWindow(WINDOW_END);

    assertFalse(result.intact());
    assertFalse(result.alertRaised());
    verify(alertService, never()).raiseOrTouch(any(), any(), anyString(), any());
  }

  @Test
  void validateWindow_emitsCompletionAuditWithEventTypeAndTriggerSource() {
    stubNightlyWindowHours();
    when(auditHmacService.isActive()).thenReturn(true);
    when(entryIntegrityViolationClassifier.collectRangeViolations(
            eq(auditLogRepository), eq(WINDOW_START), eq(WINDOW_END), any()))
        .thenReturn(
            new EntryIntegrityViolationClassifier.ViolationCollection(List.of(), List.of()));
    when(chainVerificationService.verifyChain(any(), any(), any())).thenReturn(intactReport());

    service.validateWindow(WINDOW_END);

    ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
    verify(auditLogService).log(captor.capture());
    assertTrue(
        captor.getValue().getEventType() == EventType.NIGHTLY_INTEGRITY_VALIDATION_COMPLETED);
    assertEquals("retroactive-integrity-validation", captor.getValue().getEventAction());
  }

  @Test
  void validateWindow_onlyExplainedEntryViolations_doesNotRaiseAlert() {
    stubNightlyWindowHours();
    when(auditHmacService.isActive()).thenReturn(true);
    EntryIntegrityViolation explained =
        new EntryIntegrityViolation(
            42L,
            "ADMIN_LOGIN",
            WINDOW_END.minusHours(1),
            "HMAC_MISMATCH",
            EntryIntegrityConciliationStatus.NONE,
            null);
    when(entryIntegrityViolationClassifier.collectRangeViolations(
            eq(auditLogRepository), eq(WINDOW_START), eq(WINDOW_END), any()))
        .thenReturn(
            new EntryIntegrityViolationClassifier.ViolationCollection(
                List.of(explained), List.of()));
    when(chainVerificationService.verifyChain(any(), any(), any())).thenReturn(intactReport());

    RetroactiveIntegrityValidationService.RetroactiveIntegrityValidationResult result =
        service.validateWindow(WINDOW_END);

    assertFalse(result.intact());
    assertFalse(result.alertRaised());
    verify(alertService, never()).raiseOrTouch(any(), any(), anyString(), any());
  }

  @Test
  @DisplayName("validateOperatorWindow uses async max-window-days (async RUN_VALIDATION path)")
  void validateOperatorWindow_allowsWindowWithinAsyncCap() {
    service.validateOperatorWindow(
        WINDOW_START, WINDOW_START.plus(windowCapProperties.maxWindow()));
  }

  @Test
  @DisplayName("validateOperatorWindow rejects beyond async cap with capKind=ASYNC")
  void validateOperatorWindow_rejectsWindowExceedingAsyncCap() {
    windowCapProperties.setMaxWindowDays(1);

    org.ezkey.audit.exception.IntegrityWindowOverCapException ex =
        assertThrows(
            org.ezkey.audit.exception.IntegrityWindowOverCapException.class,
            () ->
                service.validateOperatorWindow(
                    WINDOW_START,
                    WINDOW_START.plus(windowCapProperties.maxWindow()).plusSeconds(1)));

    assertEquals(1, ex.getMaxWindowDays());
    assertEquals(
        org.ezkey.audit.exception.IntegrityWindowOverCapException.CAP_KIND_ASYNC, ex.getCapKind());
    assertEquals(null, ex.getAsyncAlternative());
    assertTrue(ex.getMessage().contains("1"));
  }

  private static AuditChainVerificationService.ChainVerificationReport intactReport() {
    return new AuditChainVerificationService.ChainVerificationReport(
        1,
        1,
        0,
        0,
        0,
        List.of(),
        List.of(),
        List.of(),
        WINDOW_START,
        WINDOW_END,
        WINDOW_START,
        WINDOW_END,
        true,
        true,
        "INTACT");
  }

  private static AuditChainVerificationService.ChainVerificationReport gapsOnlyReport(
      List<AuditChainVerificationService.UndeclaredGap> gaps) {
    return new AuditChainVerificationService.ChainVerificationReport(
        0,
        0,
        0,
        0,
        0,
        List.of("Undeclared gap"),
        List.of(),
        gaps,
        null,
        null,
        WINDOW_START,
        WINDOW_END,
        false,
        false,
        "UNDECLARED_GAPS");
  }
}
