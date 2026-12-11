/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: EnrollmentReenrollAuditTest
 * Description: Re-enrollment audit is written after the service returns (#1788).
 */

package org.ezkey.admin.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.servlet.http.HttpServletRequest;
import java.sql.SQLException;
import java.util.Optional;
import org.ezkey.admin.constants.AdminAuditConstants;
import org.ezkey.admin.exception.ReenrollSourceNotRevokedException;
import org.ezkey.admin.security.AccessControlService;
import org.ezkey.admin.security.AdminPrincipal;
import org.ezkey.admin.service.EnrollmentReenrollResult;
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
import org.ezkey.enrollment.domain.EnrollmentCreateResponse;
import org.ezkey.enrollment.domain.EnrollmentStatus;
import org.ezkey.enrollment.domain.entity.Enrollment;
import org.ezkey.enrollment.domain.repository.EnrollmentRepository;
import org.ezkey.enrollment.dto.EnrollmentCreateResponseDto;
import org.ezkey.enrollment.dto.EnrollmentReenrollRequestDto;
import org.ezkey.enrollment.mapper.EnrollmentAdminMapper;
import org.ezkey.exception.ResourceNotFoundException;
import org.ezkey.integration.domain.entity.EzkeyAdmin.AdminType;
import org.ezkey.integration.domain.entity.Integration;
import org.ezkey.integration.domain.entity.Tenant;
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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Audit order and failure rows for re-enrollment (#1788, T10 and the deleted-source mapping).
 *
 * @since 2026
 */
@ExtendWith(MockitoExtension.class)
class EnrollmentReenrollAuditTest {

  @Mock private org.ezkey.enrollment.service.EnrollmentService enrollmentService;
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
  @Mock private HttpServletRequest httpRequest;
  @Mock private EnrollmentReenrollService enrollmentReenrollService;

  private EnrollmentController controller;

  @BeforeEach
  void setUp() {
    SecurityContextHolder.getContext()
        .setAuthentication(
            new UsernamePasswordAuthenticationToken(
                new AdminPrincipal(42, AdminType.TENANT_ADMIN, 1, null), null));
    when(httpRequest.getRemoteAddr()).thenReturn("127.0.0.1");
    when(httpRequest.getHeader("User-Agent")).thenReturn("test-agent");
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

  @Test
  @DisplayName("T10: the success audit is written after the service returns")
  void successAuditFollowsTheService() {
    when(accessControlService.canAccessEnrollment(any(), org.mockito.ArgumentMatchers.eq(41)))
        .thenReturn(true);
    when(integrationRepository.existsById(7)).thenReturn(true);
    EnrollmentCreateResponse created = new EnrollmentCreateResponse();
    created.setEnrollmentId(90);
    created.setEnrollmentChallenge(123456);
    when(enrollmentReenrollService.reenroll(org.mockito.ArgumentMatchers.eq(41), any(), any()))
        .thenReturn(new EnrollmentReenrollResult(created, 7, 41, "Ada phone"));
    when(enrollmentMapper.toCreateResponseDto(created))
        .thenReturn(new EnrollmentCreateResponseDto(90, 123456, null));

    var response = controller.reenroll(41, request(), httpRequest);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    InOrder order = inOrder(enrollmentReenrollService, auditLogService);
    order
        .verify(enrollmentReenrollService)
        .reenroll(org.mockito.ArgumentMatchers.eq(41), any(), any());
    ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
    order.verify(auditLogService).log(captor.capture());
    AuditLog audit = captor.getValue();
    assertThat(audit.getEventType()).isEqualTo(EventType.ENROLLMENT_CREATED);
    assertThat(audit.getEventAction()).isEqualTo(AdminAuditConstants.ENROLLMENT_REENROLLED);
    assertThat(audit.getEventStatus()).isEqualTo(EventStatus.SUCCESS);
    assertThat(audit.getEnrollmentId()).isEqualTo(90);
    assertThat(audit.getReason()).isEqualTo("New phone after a loss");
    assertThat(audit.getEventDetails()).contains("replacesEnrollmentId").contains("Ada phone");
    assertThat(audit.getEventDetails()).doesNotContain("proof").doesNotContain("private");
  }

  @Test
  @DisplayName("A source that is not REVOKED is a failure audit naming the source, then the 409")
  void notRevokedAuditsThenRethrows() {
    when(accessControlService.canAccessEnrollment(any(), org.mockito.ArgumentMatchers.eq(41)))
        .thenReturn(true);
    when(enrollmentReenrollService.reenroll(any(), any(), any()))
        .thenThrow(new ReenrollSourceNotRevokedException("not revoked"));
    stubVisibleSourceTenant(3);

    assertThatThrownBy(() -> controller.reenroll(41, request(), httpRequest))
        .isInstanceOf(ReenrollSourceNotRevokedException.class);

    AuditLog audit = capturedAudit();
    assertThat(audit.getEventAction()).isEqualTo(AdminAuditConstants.ENROLLMENT_REENROLL_FAILED);
    assertThat(audit.getEventStatus()).isEqualTo(EventStatus.FAILURE);
    assertThat(audit.getEnrollmentId()).isEqualTo(41);
    assertThat(audit.getTenantId()).isEqualTo(3);
  }

  @Test
  @DisplayName("An unauthorized source is a 404 failure audit with no enrollment id")
  void unauthorizedSourceOmitsEnrollmentId() {
    when(accessControlService.canAccessEnrollment(any(), org.mockito.ArgumentMatchers.eq(41)))
        .thenReturn(false);

    assertThatThrownBy(() -> controller.reenroll(41, request(), httpRequest))
        .isInstanceOf(ResourceNotFoundException.class);

    AuditLog audit = capturedAudit();
    assertThat(audit.getEventAction()).isEqualTo(AdminAuditConstants.ENROLLMENT_REENROLL_FAILED);
    assertThat(audit.getEnrollmentId()).isNull();
    assertThat(audit.getTenantId()).isNull();
    verify(enrollmentReenrollService, org.mockito.Mockito.never()).reenroll(any(), any(), any());
  }

  @Test
  @DisplayName("T15: a deleted source foreign key becomes 404, not 400 or 500")
  void deletedSourceForeignKeyIsNotFound() {
    when(accessControlService.canAccessEnrollment(any(), org.mockito.ArgumentMatchers.eq(41)))
        .thenReturn(true);
    SQLException sql =
        new SQLException(
            "insert violates fk_enrollment_replaces_enrollment on replaces_enrollment_id", "23503");
    when(enrollmentReenrollService.reenroll(any(), any(), any()))
        .thenThrow(new DataIntegrityViolationException("constraint", sql));

    assertThatThrownBy(() -> controller.reenroll(41, request(), httpRequest))
        .isInstanceOf(ResourceNotFoundException.class);

    assertThat(capturedAudit().getEnrollmentId()).isNull();
  }

  @Test
  @DisplayName("A different integrity violation is not rewritten as 404")
  void otherIntegrityViolationIsRethrown() {
    when(accessControlService.canAccessEnrollment(any(), org.mockito.ArgumentMatchers.eq(41)))
        .thenReturn(true);
    DataIntegrityViolationException violation =
        new DataIntegrityViolationException("other", new SQLException("duplicate", "23505"));
    when(enrollmentReenrollService.reenroll(any(), any(), any())).thenThrow(violation);

    assertThatThrownBy(() -> controller.reenroll(41, request(), httpRequest)).isSameAs(violation);
  }

  private void stubVisibleSourceTenant(int tenantId) {
    Enrollment source = new Enrollment();
    source.setEnrollmentId(41);
    source.setIntegrationId(7);
    source.setStatus(EnrollmentStatus.REVOKED);
    when(enrollmentRepository.findById(41)).thenReturn(Optional.of(source));
    Tenant tenant = new Tenant("Acme", "tests");
    tenant.setTenantId(tenantId);
    Integration integration = new Integration();
    integration.setId(7);
    integration.setTenant(tenant);
    when(integrationRepository.findById(7)).thenReturn(Optional.of(integration));
  }

  private AuditLog capturedAudit() {
    ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
    verify(auditLogService).log(captor.capture());
    return captor.getValue();
  }

  private static EnrollmentReenrollRequestDto request() {
    return new EnrollmentReenrollRequestDto(
        "Ada phone", null, null, "ada", null, "  New phone after a loss  ");
  }
}
