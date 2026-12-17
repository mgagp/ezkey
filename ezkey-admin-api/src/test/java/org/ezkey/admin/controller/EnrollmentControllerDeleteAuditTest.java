/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: EnrollmentControllerDeleteAuditTest
 * Description: Order and content of the audit events written by the enrollment delete endpoint.
 */

package org.ezkey.admin.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Optional;
import org.ezkey.admin.constants.AdminAuditConstants;
import org.ezkey.admin.exception.EnrollmentCannotBeDeletedException;
import org.ezkey.admin.security.AccessControlService;
import org.ezkey.admin.security.AdminPrincipal;
import org.ezkey.admin.service.EnrollmentReenrollService;
import org.ezkey.admin.service.EnrollmentRevocationService;
import org.ezkey.admin.service.EnrollmentUpdateService;
import org.ezkey.admin.service.QrCodeGeneratorService;
import org.ezkey.admin.service.QrCodePayloadService;
import org.ezkey.audit.domain.EventStatus;
import org.ezkey.audit.domain.EventType;
import org.ezkey.audit.domain.entity.AuditLog;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.audit.support.AuditEntityFkResolver;
import org.ezkey.enrollment.domain.entity.Enrollment;
import org.ezkey.enrollment.domain.repository.EnrollmentRepository;
import org.ezkey.enrollment.mapper.EnrollmentAdminMapper;
import org.ezkey.enrollment.service.EnrollmentService;
import org.ezkey.exception.ResourceNotFoundException;
import org.ezkey.integration.domain.entity.EzkeyAdmin;
import org.ezkey.integration.domain.repository.EzkeyAdminRepository;
import org.ezkey.integration.domain.repository.IntegrationRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Unit tests for the audit events of {@code DELETE /api/v1/enrollments/{id}} (#1825).
 *
 * <p>The contract: an {@code ENROLLMENT_DELETED} {@code SUCCESS} exists only after the deletion
 * committed; a failure after the guard passed writes a {@code FAILURE}; a guard refusal writes the
 * same {@code FAILURE} (#1827). These tests use mocks, so they pin the order and the content of the
 * calls. The database behaviour (versioned removal, foreign keys, {@code ON DELETE SET NULL}) is
 * proven on PostgreSQL in {@code EnrollmentDeletePostgresTest}.
 *
 * @since 2026
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Enrollment delete – audit order and content (#1825)")
class EnrollmentControllerDeleteAuditTest {

  private static final int ENROLLMENT_ID = 42;
  private static final int INTEGRATION_ID = 1;
  private static final int ADMIN_ID = 7;
  private static final String REASON = "Decommissioned device returned";

  @Mock private EnrollmentService enrollmentService;
  @Mock private EnrollmentAdminMapper enrollmentMapper;
  @Mock private AuditLogService auditLogService;
  @Mock private QrCodeGeneratorService qrCodeGeneratorService;
  @Mock private QrCodePayloadService qrCodePayloadService;
  @Mock private AccessControlService accessControlService;
  @Mock private EnrollmentRepository enrollmentRepository;
  @Mock private IntegrationRepository integrationRepository;
  @Mock private EzkeyAdminRepository adminRepository;
  @Mock private EnrollmentRevocationService enrollmentRevocationService;
  @Mock private EnrollmentUpdateService enrollmentUpdateService;
  @Mock private EnrollmentReenrollService enrollmentReenrollService;
  @Mock private HttpServletRequest httpRequest;

  private EnrollmentController controller;

  @BeforeEach
  void setUp() {
    Authentication auth = org.mockito.Mockito.mock(Authentication.class);
    when(auth.getPrincipal())
        .thenReturn(new AdminPrincipal(ADMIN_ID, EzkeyAdmin.AdminType.GLOBAL_ADMIN, null, null));
    SecurityContextHolder.getContext().setAuthentication(auth);

    lenient()
        .when(
            accessControlService.canAccessEnrollment(any(Authentication.class), eq(ENROLLMENT_ID)))
        .thenReturn(true);

    Enrollment enrollment = new Enrollment();
    enrollment.setEnrollmentId(ENROLLMENT_ID);
    enrollment.setIntegrationId(INTEGRATION_ID);
    enrollment.setEnrollmentName("Test Device");
    lenient().when(enrollmentService.getById(ENROLLMENT_ID)).thenReturn(enrollment);
    lenient().when(integrationRepository.findById(INTEGRATION_ID)).thenReturn(Optional.empty());
    // The row still exists in the failure cases: the FK resolver may store its id.
    lenient().when(enrollmentRepository.existsById(ENROLLMENT_ID)).thenReturn(true);

    lenient().when(httpRequest.getRemoteAddr()).thenReturn("127.0.0.1");
    lenient().when(httpRequest.getHeader("User-Agent")).thenReturn("test-agent");

    controller =
        new EnrollmentController(
            enrollmentService,
            enrollmentMapper,
            auditLogService,
            qrCodeGeneratorService,
            qrCodePayloadService,
            accessControlService,
            enrollmentRepository,
            integrationRepository,
            adminRepository,
            enrollmentRevocationService,
            enrollmentUpdateService,
            new AuditEntityFkResolver(integrationRepository, enrollmentRepository),
            enrollmentReenrollService);
  }

  @AfterEach
  void tearDown() {
    SecurityContextHolder.clearContext();
  }

  private List<AuditLog> loggedEvents(int expected) {
    ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
    verify(auditLogService, times(expected)).log(captor.capture());
    return captor.getAllValues();
  }

  @Test
  @DisplayName("SUCCESS is written after the deletion, with the id in the details, not the column")
  void success_isWrittenAfterTheDeletion() {
    ResponseEntity<Void> response = controller.delete(ENROLLMENT_ID, REASON, httpRequest);

    assertEquals(HttpStatus.NO_CONTENT, response.getStatusCode());
    InOrder order = inOrder(enrollmentService, auditLogService);
    order.verify(enrollmentService).delete(ENROLLMENT_ID);
    order.verify(auditLogService).log(any(AuditLog.class));

    AuditLog event = loggedEvents(1).get(0);
    assertEquals(EventType.ENROLLMENT_DELETED, event.getEventType());
    assertEquals(AdminAuditConstants.ENROLLMENT_DELETED, event.getEventAction());
    assertEquals(EventStatus.SUCCESS, event.getEventStatus());
    assertEquals(REASON, event.getReason());
    assertEquals(ADMIN_ID, event.getAdminId());
    assertEquals(INTEGRATION_ID, event.getIntegrationId());
    // The row is gone, so the FK column stays empty; the id travels in the signed details.
    assertNull(event.getEnrollmentId());
    assertTrue(event.getEventDetails().contains("Enrollment name: Test Device"));
    assertTrue(event.getEventDetails().contains("enrollment id: " + ENROLLMENT_ID));
  }

  @Test
  @DisplayName("Version conflict: 409 path, FAILURE with the id, no SUCCESS")
  void versionConflict_writesFailureAndNoSuccess() {
    ObjectOptimisticLockingFailureException conflict =
        new ObjectOptimisticLockingFailureException(Enrollment.class, ENROLLMENT_ID);
    doThrow(conflict).when(enrollmentService).delete(ENROLLMENT_ID);

    ObjectOptimisticLockingFailureException thrown =
        assertThrows(
            ObjectOptimisticLockingFailureException.class,
            () -> controller.delete(ENROLLMENT_ID, REASON, httpRequest));

    assertSame(conflict, thrown);
    AuditLog event = loggedEvents(1).get(0);
    assertEquals(EventStatus.FAILURE, event.getEventStatus());
    assertEquals(AdminAuditConstants.ENROLLMENT_DELETION_FAILED, event.getEventAction());
    assertEquals(ENROLLMENT_ID, event.getEnrollmentId());
    assertEquals(REASON, event.getReason());
    assertEquals("Optimistic lock conflict", event.getErrorMessage());
  }

  @Test
  @DisplayName("Integrity violation and the guard now refuses: typed 409, FAILURE, no SUCCESS")
  void integrityViolation_whenGuardNowRefuses_throwsTheTypedRefusal() {
    EnrollmentCannotBeDeletedException refusal =
        new EnrollmentCannotBeDeletedException(
            "Enrollment cannot be deleted because it has authentication history.");
    doThrow(new DataIntegrityViolationException("fk"))
        .when(enrollmentService)
        .delete(ENROLLMENT_ID);
    // First guard check passes, the second one (after the violation) refuses.
    org.mockito.Mockito.doNothing()
        .doThrow(refusal)
        .when(enrollmentRevocationService)
        .validateDelete(any(AdminPrincipal.class), eq(ENROLLMENT_ID));

    EnrollmentCannotBeDeletedException thrown =
        assertThrows(
            EnrollmentCannotBeDeletedException.class,
            () -> controller.delete(ENROLLMENT_ID, REASON, httpRequest));

    assertSame(refusal, thrown);
    verify(enrollmentRevocationService, times(2))
        .validateDelete(any(AdminPrincipal.class), eq(ENROLLMENT_ID));
    AuditLog event = loggedEvents(1).get(0);
    assertEquals(EventStatus.FAILURE, event.getEventStatus());
    assertEquals(ENROLLMENT_ID, event.getEnrollmentId());
    assertEquals(refusal.getMessage(), event.getErrorMessage());
  }

  @Test
  @DisplayName("Integrity violation the guard does not explain: safety net kept, FAILURE written")
  void integrityViolation_whenGuardStillPasses_rethrowsTheViolation() {
    DataIntegrityViolationException violation = new DataIntegrityViolationException("fk");
    doThrow(violation).when(enrollmentService).delete(ENROLLMENT_ID);

    DataIntegrityViolationException thrown =
        assertThrows(
            DataIntegrityViolationException.class,
            () -> controller.delete(ENROLLMENT_ID, REASON, httpRequest));

    assertSame(violation, thrown);
    AuditLog event = loggedEvents(1).get(0);
    assertEquals(EventStatus.FAILURE, event.getEventStatus());
    assertEquals("Integrity constraint violation", event.getErrorMessage());
  }

  @Test
  @DisplayName("Row already gone: 404, FAILURE without the id (FK), no SUCCESS")
  void rowAlreadyGone_answersNotFoundWithoutSuccess() {
    doThrow(new ResourceNotFoundException("Enrollment", ENROLLMENT_ID))
        .when(enrollmentService)
        .delete(ENROLLMENT_ID);
    lenient().when(enrollmentRepository.existsById(ENROLLMENT_ID)).thenReturn(false);

    ResponseEntity<Void> response = controller.delete(ENROLLMENT_ID, REASON, httpRequest);

    assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
    AuditLog event = loggedEvents(1).get(0);
    assertEquals(EventStatus.FAILURE, event.getEventStatus());
    assertNull(event.getEnrollmentId());
  }

  @Test
  @DisplayName("Guard refusal: nothing is deleted, one FAILURE with the fixed message (#1827)")
  void guardRefusal_writesOneFailureAndDeletesNothing() {
    doThrow(new EnrollmentCannotBeDeletedException("history"))
        .when(enrollmentRevocationService)
        .validateDelete(any(AdminPrincipal.class), eq(ENROLLMENT_ID));

    assertThrows(
        EnrollmentCannotBeDeletedException.class,
        () -> controller.delete(ENROLLMENT_ID, REASON, httpRequest));

    verify(enrollmentService, never()).delete(any());
    ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
    verify(auditLogService).log(captor.capture());
    AuditLog event = captor.getValue();
    assertEquals(EventStatus.FAILURE, event.getEventStatus());
    assertEquals(AdminAuditConstants.ENROLLMENT_DELETION_FAILED, event.getEventAction());
    assertEquals("history", event.getErrorMessage());
    assertEquals(REASON, event.getReason());
  }
}
