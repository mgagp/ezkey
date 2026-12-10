/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: EnrollmentReenrollServiceTest
 * Description: Guards for re-enrollment run before create and reuse no secret (#1788).
 */

package org.ezkey.admin.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.persistence.EntityManager;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.stream.Stream;
import org.ezkey.admin.exception.EnrollmentLinkedAsAdminException;
import org.ezkey.admin.exception.ReenrollPendingNameConflictException;
import org.ezkey.admin.exception.ReenrollReplacementPendingException;
import org.ezkey.admin.exception.ReenrollSourceNotRevokedException;
import org.ezkey.admin.security.AdminPrincipal;
import org.ezkey.enrollment.domain.EnrollmentCreateRequest;
import org.ezkey.enrollment.domain.EnrollmentCreateResponse;
import org.ezkey.enrollment.domain.EnrollmentStatus;
import org.ezkey.enrollment.domain.entity.Enrollment;
import org.ezkey.enrollment.domain.repository.EnrollmentRepository;
import org.ezkey.enrollment.dto.EnrollmentReenrollRequestDto;
import org.ezkey.enrollment.service.EnrollmentService;
import org.ezkey.exception.ResourceNotFoundException;
import org.ezkey.exception.SystemIntegrationEnrollmentCreationException;
import org.ezkey.integration.domain.IntegrationLifecycleStatus;
import org.ezkey.integration.domain.entity.EzkeyAdmin;
import org.ezkey.integration.domain.entity.Integration;
import org.ezkey.integration.domain.entity.Tenant;
import org.ezkey.integration.domain.repository.EzkeyAdminRepository;
import org.ezkey.integration.domain.repository.IntegrationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;

/**
 * Unit coverage for the re-enrollment guards (#1788, T1–T7 and T24).
 *
 * @since 2026
 */
@ExtendWith(MockitoExtension.class)
class EnrollmentReenrollServiceTest {

  private static final String SOURCE_PROOF = "source-proof-token-must-not-leak";
  private static final String SOURCE_PRIVATE = "source-private-key-must-not-leak";

  @Mock private EnrollmentRepository enrollmentRepository;
  @Mock private IntegrationRepository integrationRepository;
  @Mock private EzkeyAdminRepository adminRepository;
  @Mock private EnrollmentService enrollmentService;
  @Mock private EntityManager entityManager;

  private EnrollmentReenrollService service;
  private AdminPrincipal principal;

  @BeforeEach
  void setUp() {
    service =
        new EnrollmentReenrollService(
            enrollmentRepository,
            integrationRepository,
            adminRepository,
            enrollmentService,
            entityManager);
    principal = new AdminPrincipal(9, EzkeyAdmin.AdminType.TENANT_ADMIN, 3, null);
  }

  @Test
  @DisplayName("T1: a missing source is 404 and create is never called")
  void missingSourceIsNotFound() {
    when(enrollmentRepository.findAndLockById(41)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.reenroll(41, request(), principal))
        .isInstanceOf(ResourceNotFoundException.class);

    verify(enrollmentService, never()).create(any());
  }

  @ParameterizedTest
  @EnumSource(
      value = EnrollmentStatus.class,
      names = {"CREATED", "BOUND", "VERIFIED", "INVALID", "EXPIRED"})
  @DisplayName("T2: only REVOKED passes; every other status is 409 and create is never called")
  void onlyRevokedPasses(EnrollmentStatus status) {
    stubSource(status);
    when(integrationRepository.findById(7)).thenReturn(Optional.of(integration(false)));
    when(adminRepository.findByEnrollmentId(41)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.reenroll(41, request(), principal))
        .isInstanceOf(ReenrollSourceNotRevokedException.class);

    verify(enrollmentService, never()).create(any());
  }

  @Test
  @DisplayName("T3: a system-integration source is 403 and create is never called")
  void systemIntegrationIsForbidden() {
    stubSource(EnrollmentStatus.REVOKED);
    when(integrationRepository.findById(7)).thenReturn(Optional.of(integration(true)));

    assertThatThrownBy(() -> service.reenroll(41, request(), principal))
        .isInstanceOf(SystemIntegrationEnrollmentCreationException.class);

    verify(enrollmentService, never()).create(any());
  }

  @Test
  @DisplayName("T4: an admin-linked source is refused and create is never called")
  void adminLinkedSourceIsRefused() {
    stubSource(EnrollmentStatus.REVOKED);
    when(integrationRepository.findById(7)).thenReturn(Optional.of(integration(false)));
    when(adminRepository.findByEnrollmentId(41)).thenReturn(Optional.of(new EzkeyAdmin()));

    assertThatThrownBy(() -> service.reenroll(41, request(), principal))
        .isInstanceOf(EnrollmentLinkedAsAdminException.class);

    verify(enrollmentService, never()).create(any());
  }

  @Test
  @DisplayName(
      "T5: create receives the source integration, and the request type has no integration")
  void createUsesSourceIntegration() {
    stubHappyPath();
    EnrollmentCreateResponse created = new EnrollmentCreateResponse();
    created.setEnrollmentId(90);
    when(enrollmentService.create(any())).thenReturn(created);

    EnrollmentReenrollResult result = service.reenroll(41, request(), principal);

    ArgumentCaptor<EnrollmentCreateRequest> captor =
        ArgumentCaptor.forClass(EnrollmentCreateRequest.class);
    verify(enrollmentService).create(captor.capture());
    EnrollmentCreateRequest sent = captor.getValue();
    assertThat(sent.getIntegrationId()).isEqualTo(7);
    assertThat(sent.getReplacesEnrollmentId()).isEqualTo(41);
    assertThat(sent.getName()).isEqualTo("Ada phone");
    assertThat(sent.getCreatedByAdminId()).isEqualTo(9);
    assertThat(result.integrationId()).isEqualTo(7);
    assertThat(EnrollmentReenrollRequestDto.class.getRecordComponents())
        .extracting(java.lang.reflect.RecordComponent::getName)
        .doesNotContain("integrationId");
  }

  @Test
  @DisplayName("T6: the create request carries no source secret, and logs do not either")
  void createDoesNotCopySecretsAndLogsStayClean() {
    stubHappyPath();
    EnrollmentCreateResponse created = new EnrollmentCreateResponse();
    created.setEnrollmentId(90);
    when(enrollmentService.create(any())).thenReturn(created);
    Logger logger = (Logger) LoggerFactory.getLogger(EnrollmentReenrollService.class);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
    try {
      service.reenroll(41, request(), principal);
    } finally {
      logger.detachAppender(appender);
    }

    ArgumentCaptor<EnrollmentCreateRequest> captor =
        ArgumentCaptor.forClass(EnrollmentCreateRequest.class);
    verify(enrollmentService).create(captor.capture());
    String rendered = captor.getValue().toString();
    assertThat(rendered).doesNotContain(SOURCE_PROOF).doesNotContain(SOURCE_PRIVATE);
    assertThat(appender.list)
        .allSatisfy(event ->
            assertThat(event.getFormattedMessage())
                .doesNotContain(SOURCE_PROOF)
                .doesNotContain(SOURCE_PRIVATE));
  }

  @Test
  @DisplayName("T7: a live replacement is 409 with the existing id and create is never called")
  void liveReplacementIsConflict() {
    stubHappyPath();
    when(enrollmentRepository.findLiveReplacementId(any(), any())).thenReturn(Optional.of(88));

    assertThatThrownBy(() -> service.reenroll(41, request(), principal))
        .isInstanceOf(ReenrollReplacementPendingException.class)
        .extracting(ex -> ((ReenrollReplacementPendingException) ex).getExistingEnrollmentId())
        .isEqualTo(88);

    verify(enrollmentService, never()).create(any());
  }

  @ParameterizedTest
  @MethodSource("allowedReplacements")
  @DisplayName("T7: an expired, revoked or invalid replacement does not block")
  void nonLiveReplacementAllowsCreate(Optional<Integer> live) {
    stubHappyPath();
    when(enrollmentRepository.findLiveReplacementId(any(), any())).thenReturn(live);
    EnrollmentCreateResponse created = new EnrollmentCreateResponse();
    created.setEnrollmentId(90);
    when(enrollmentService.create(any())).thenReturn(created);

    assertThat(service.reenroll(41, request(), principal).response().getEnrollmentId())
        .isEqualTo(90);
  }

  @Test
  @DisplayName("Same-name pending invitation is a best-effort 409 and create is never called")
  void sameNamePendingIsBestEffortConflict() {
    stubHappyPath();
    when(enrollmentRepository.findPendingSameNameId(any(), any(), any()))
        .thenReturn(Optional.of(77));

    assertThatThrownBy(() -> service.reenroll(41, request(), principal))
        .isInstanceOf(ReenrollPendingNameConflictException.class)
        .extracting(ex -> ((ReenrollPendingNameConflictException) ex).getExistingEnrollmentId())
        .isEqualTo(77);

    verify(enrollmentService, never()).create(any());
  }

  @Test
  @DisplayName("T24: re-enrollment has no QR delivery collaborator to call")
  void reenrollDoesNotDeliverQr() {
    assertThat(EnrollmentReenrollService.class.getDeclaredFields())
        .extracting(java.lang.reflect.Field::getType)
        .noneMatch(type -> type.getSimpleName().contains("Qr"));
  }

  private static Stream<Optional<Integer>> allowedReplacements() {
    return Stream.of(Optional.empty());
  }

  private void stubHappyPath() {
    stubSource(EnrollmentStatus.REVOKED);
    when(integrationRepository.findById(7)).thenReturn(Optional.of(integration(false)));
    when(adminRepository.findByEnrollmentId(41)).thenReturn(Optional.empty());
    lenient()
        .when(enrollmentRepository.findLiveReplacementId(any(), any()))
        .thenReturn(Optional.empty());
    lenient()
        .when(enrollmentRepository.findPendingSameNameId(any(), any(), any()))
        .thenReturn(Optional.empty());
  }

  private void stubSource(EnrollmentStatus status) {
    Enrollment source = new Enrollment(7, "Ada phone", SOURCE_PROOF);
    source.setEnrollmentId(41);
    source.setStatus(status);
    source.setIntegrationPrivateKey(SOURCE_PRIVATE);
    source.setIntegrationPublicKey("source-public");
    when(enrollmentRepository.findAndLockById(41)).thenReturn(Optional.of(source));
  }

  private static Integration integration(boolean system) {
    Tenant tenant = new Tenant("Acme", "tests");
    tenant.setTenantId(3);
    tenant.setActive(true);
    Integration integration = new Integration();
    integration.setId(7);
    integration.setCode("app");
    integration.setLifecycleStatus(IntegrationLifecycleStatus.ACTIVE);
    integration.setIsSystemIntegration(system);
    integration.setTenant(tenant);
    return integration;
  }

  private static EnrollmentReenrollRequestDto request() {
    return new EnrollmentReenrollRequestDto(
        "Ada phone", "ada@example.com", null, "ada", null, "New phone after a loss");
  }

  @Test
  @DisplayName("The reason is not part of the create request")
  void reasonStaysOutOfCreate() {
    stubHappyPath();
    EnrollmentCreateResponse created = new EnrollmentCreateResponse();
    created.setEnrollmentId(90);
    when(enrollmentService.create(any())).thenReturn(created);
    EnrollmentReenrollRequestDto body =
        new EnrollmentReenrollRequestDto(
            "Ada phone",
            null,
            null,
            null,
            OffsetDateTime.now().plusDays(3),
            "New phone after a loss");

    service.reenroll(41, body, principal);

    ArgumentCaptor<EnrollmentCreateRequest> captor =
        ArgumentCaptor.forClass(EnrollmentCreateRequest.class);
    verify(enrollmentService).create(captor.capture());
    assertThat(captor.getValue().getExpiresAt()).isEqualTo(body.expiresAt());
    assertThat(captor.getValue().toString()).doesNotContain("New phone after a loss");
  }
}
