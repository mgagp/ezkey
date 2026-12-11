/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: EnrollmentReenrollWebMvcTest
 * Description: HTTP contract for re-enrollment validation and problem types (#1788).
 */

package org.ezkey.admin.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.stream.Stream;
import org.ezkey.admin.config.AdminCorsTestFilterBeans;
import org.ezkey.admin.config.SecurityConfig;
import org.ezkey.admin.config.TrustedProxyConfig;
import org.ezkey.admin.connector.EnrollmentQrDeliveryService;
import org.ezkey.admin.exception.EnrollmentLinkedAsAdminException;
import org.ezkey.admin.exception.ReenrollPendingNameConflictException;
import org.ezkey.admin.exception.ReenrollReplacementPendingException;
import org.ezkey.admin.exception.ReenrollSourceNotRevokedException;
import org.ezkey.admin.security.AccessControlService;
import org.ezkey.admin.security.AdminPrincipal;
import org.ezkey.admin.service.EnrollmentReenrollResult;
import org.ezkey.admin.service.EnrollmentReenrollService;
import org.ezkey.admin.service.EnrollmentRevocationService;
import org.ezkey.admin.service.EnrollmentUpdateService;
import org.ezkey.admin.service.QrCodeGeneratorService;
import org.ezkey.admin.service.QrCodePayloadService;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.audit.support.AuditEntityFkResolver;
import org.ezkey.enrollment.domain.EnrollmentCreateRequest;
import org.ezkey.enrollment.domain.EnrollmentCreateResponse;
import org.ezkey.enrollment.domain.repository.EnrollmentRepository;
import org.ezkey.enrollment.dto.EnrollmentReenrollRequestDto;
import org.ezkey.enrollment.mapper.EnrollmentAdminMapperImpl;
import org.ezkey.enrollment.service.EnrollmentService;
import org.ezkey.exception.EnrollmentExceptionHandler;
import org.ezkey.exception.GlobalExceptionHandler;
import org.ezkey.exception.ResourceNotFoundException;
import org.ezkey.exception.SystemIntegrationEnrollmentCreationException;
import org.ezkey.exception.ValidationExceptionHandler;
import org.ezkey.integration.domain.entity.EzkeyAdmin.AdminType;
import org.ezkey.integration.domain.repository.EzkeyAdminRepository;
import org.ezkey.integration.domain.repository.IntegrationRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * HTTP contract for {@code POST /enrollments/{id}/reenroll} (#1788, T1, T8, T9, T11, T12, T24).
 *
 * @since 2026
 */
@WebMvcTest(controllers = EnrollmentController.class)
@Import({
  SecurityConfig.class,
  AdminCorsTestFilterBeans.class,
  TrustedProxyConfig.class,
  ValidationExceptionHandler.class,
  EnrollmentExceptionHandler.class,
  GlobalExceptionHandler.class,
  EnrollmentAdminMapperImpl.class
})
class EnrollmentReenrollWebMvcTest {

  private static final String VALIDATION_FAILED =
      "https://ezkey.io/problems/admin/validation-failed";
  private static final String NOT_FOUND = "https://ezkey.io/problems/admin/resource-not-found";

  @Autowired private MockMvc mockMvc;

  @MockitoBean private EnrollmentService enrollmentService;
  @MockitoBean private AuditLogService auditLogService;
  @MockitoBean private QrCodeGeneratorService qrCodeGeneratorService;
  @MockitoBean private QrCodePayloadService qrCodePayloadService;
  @MockitoBean private AccessControlService accessControlService;
  @MockitoBean private EnrollmentRepository enrollmentRepository;
  @MockitoBean private IntegrationRepository integrationRepository;
  @MockitoBean private EzkeyAdminRepository adminRepository;
  @MockitoBean private EnrollmentRevocationService enrollmentRevocationService;
  @MockitoBean private EnrollmentUpdateService enrollmentUpdateService;
  @MockitoBean private AuditEntityFkResolver auditEntityFkResolver;
  @MockitoBean private EnrollmentReenrollService enrollmentReenrollService;
  @MockitoBean private EnrollmentQrDeliveryService enrollmentQrDeliveryService;

  @Test
  @DisplayName("T1: unknown and foreign-tenant sources share one 404 body")
  void unknownAndForeignShareNotFound() throws Exception {
    when(accessControlService.canAccessEnrollment(any(), eq(41))).thenReturn(false);
    when(accessControlService.canAccessEnrollment(any(), eq(999))).thenReturn(false);

    String foreign = bodyOf(41);
    String unknown = bodyOf(999);

    org.assertj.core.api.Assertions.assertThat(foreign)
        .contains(NOT_FOUND)
        .contains("\"status\":404")
        .contains("Resource not found");
    org.assertj.core.api.Assertions.assertThat(unknown)
        .contains(NOT_FOUND)
        .contains("\"status\":404")
        .contains("Resource not found");
    org.assertj.core.api.Assertions.assertThat(foreign.replace("41", "ID"))
        .isEqualTo(unknown.replace("999", "ID"));
    verifyNoInteractions(enrollmentReenrollService);
  }

  @Test
  void sharedUserIdIsAnAdvisoryBooleanFromTheService() throws Exception {
    when(accessControlService.canAccessEnrollment(any(), eq(41))).thenReturn(true);
    when(enrollmentReenrollService.hasSharedUserId(41, "ada")).thenReturn(true);

    mockMvc
        .perform(
            post("/api/v1/enrollments/41/reenroll/shared-user-id")
                .with(tenantAdmin())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"userIdentifier\":\"ada\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$").value(true));
  }

  @Test
  void sharedUserIdDoesNotQueryAnOutOfScopeSource() throws Exception {
    when(accessControlService.canAccessEnrollment(any(), eq(41))).thenReturn(false);

    mockMvc
        .perform(
            post("/api/v1/enrollments/41/reenroll/shared-user-id")
                .with(tenantAdmin())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"userIdentifier\":\"ada\"}"))
        .andExpect(status().isNotFound());

    verifyNoInteractions(enrollmentReenrollService);
  }

  @Test
  @DisplayName("T1: a Global Admin and a missing id is the same 404")
  void globalAdminMissingIdIsNotFound() throws Exception {
    when(accessControlService.canAccessEnrollment(any(), eq(5))).thenReturn(true);
    when(enrollmentReenrollService.reenroll(eq(5), any(), any()))
        .thenThrow(new ResourceNotFoundException("Enrollment", 5));

    mockMvc
        .perform(
            post("/api/v1/enrollments/5/reenroll")
                .contentType(MediaType.APPLICATION_JSON)
                .content(validBody())
                .with(globalAdmin()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.type").value(NOT_FOUND));
  }

  @ParameterizedTest
  @MethodSource("rejectedReasons")
  @DisplayName("T8: an unsafe or too-short reason is 400 and the service is not called")
  void rejectedReasonDoesNotCallService(String reasonJson) throws Exception {
    mockMvc
        .perform(
            post("/api/v1/enrollments/41/reenroll")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body("Ada phone", "ada", reasonJson))
                .with(tenantAdmin()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.type").value(VALIDATION_FAILED));
    verifyNoInteractions(enrollmentReenrollService);
  }

  @Test
  @DisplayName("T8: ten characters after trim are accepted and stored trimmed")
  void trimmedReasonOfTenIsAccepted() throws Exception {
    when(accessControlService.canAccessEnrollment(any(), eq(41))).thenReturn(true);
    when(enrollmentReenrollService.reenroll(eq(41), any(), any())).thenReturn(created());

    mockMvc
        .perform(
            post("/api/v1/enrollments/41/reenroll")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body("Ada phone", "ada", "\"  1234567890  \""))
                .with(tenantAdmin()))
        .andExpect(status().isCreated());

    ArgumentCaptor<EnrollmentReenrollRequestDto> captor =
        ArgumentCaptor.forClass(EnrollmentReenrollRequestDto.class);
    verify(enrollmentReenrollService).reenroll(eq(41), captor.capture(), any());
    org.assertj.core.api.Assertions.assertThat(captor.getValue().reason().trim())
        .isEqualTo("1234567890");
  }

  @Test
  @DisplayName("T9: domain errors stay 404, 409 and 403 with their problem types")
  void domainErrorsAreNotInternal() throws Exception {
    when(accessControlService.canAccessEnrollment(any(), any())).thenReturn(true);
    expectProblem(new ResourceNotFoundException("Enrollment", 41), 404, NOT_FOUND, null);
    expectProblem(
        new ReenrollSourceNotRevokedException("not revoked"),
        409,
        "https://ezkey.io/problems/enrollment/reenroll-source-not-revoked",
        null);
    expectProblem(
        new ReenrollReplacementPendingException(88, "pending"),
        409,
        "https://ezkey.io/problems/enrollment/reenroll-replacement-pending",
        88);
    expectProblem(
        new ReenrollPendingNameConflictException(77, "name"),
        409,
        "https://ezkey.io/problems/enrollment/reenroll-pending-name-conflict",
        77);
    expectProblem(
        new EnrollmentLinkedAsAdminException("linked"),
        409,
        "https://ezkey.io/problems/enrollment/cannot-delete-linked-as-admin",
        null);
    expectProblem(
        new SystemIntegrationEnrollmentCreationException("system"),
        403,
        "https://ezkey.io/problems/enrollment/system-integration-create-not-allowed",
        null);
  }

  @Test
  @DisplayName("T11: an extra replacesEnrollmentId on plain create leaves the column unset")
  void plainCreateIgnoresReplacesEnrollmentId() throws Exception {
    when(accessControlService.canAccessIntegration(any(), eq(1))).thenReturn(true);
    when(integrationRepository.findById(1)).thenReturn(java.util.Optional.empty());
    EnrollmentCreateResponse created = new EnrollmentCreateResponse();
    created.setEnrollmentId(90);
    created.setEnrollmentChallenge(123456);
    when(enrollmentService.create(any())).thenReturn(created);

    mockMvc
        .perform(
            post("/api/v1/enrollments")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"integrationId\":1,\"name\":\"Ada\",\"replacesEnrollmentId\":41}")
                .with(tenantAdmin()))
        .andExpect(status().isCreated());

    ArgumentCaptor<EnrollmentCreateRequest> captor =
        ArgumentCaptor.forClass(EnrollmentCreateRequest.class);
    verify(enrollmentService).create(captor.capture());
    org.assertj.core.api.Assertions.assertThat(captor.getValue().getReplacesEnrollmentId())
        .isNull();
    verifyNoInteractions(enrollmentReenrollService);
  }

  @Test
  @DisplayName("T12: re-enroll name and user identifier keep the column limits")
  void reenrollHonoursIdentityLengths() throws Exception {
    mockMvc
        .perform(
            post("/api/v1/enrollments/41/reenroll")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body("n".repeat(65), "ada", "\"New phone after a loss\""))
                .with(tenantAdmin()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.type").value(VALIDATION_FAILED))
        .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("name")));
    mockMvc
        .perform(
            post("/api/v1/enrollments/41/reenroll")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body("Ada", "u".repeat(256), "\"New phone after a loss\""))
                .with(tenantAdmin()))
        .andExpect(status().isBadRequest())
        .andExpect(
            jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("userIdentifier")));
    verifyNoInteractions(enrollmentReenrollService);
  }

  @Test
  @DisplayName("T24: the re-enroll path does not call QR delivery")
  void reenrollDoesNotDeliverQr() throws Exception {
    when(accessControlService.canAccessEnrollment(any(), eq(41))).thenReturn(true);
    when(enrollmentReenrollService.reenroll(eq(41), any(), any())).thenReturn(created());

    mockMvc
        .perform(
            post("/api/v1/enrollments/41/reenroll")
                .contentType(MediaType.APPLICATION_JSON)
                .content(validBody())
                .with(tenantAdmin()))
        .andExpect(status().isCreated());

    verifyNoInteractions(enrollmentQrDeliveryService);
  }

  private void expectProblem(
      RuntimeException exception, int status, String type, Integer existingEnrollmentId)
      throws Exception {
    doThrow(exception).when(enrollmentReenrollService).reenroll(any(), any(), any());
    var result =
        mockMvc
            .perform(
                post("/api/v1/enrollments/41/reenroll")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validBody())
                    .with(tenantAdmin()))
            .andExpect(status().is(status))
            .andExpect(jsonPath("$.type").value(type));
    if (existingEnrollmentId == null) {
      result.andExpect(jsonPath("$.parameters").doesNotExist());
    } else {
      result.andExpect(jsonPath("$.parameters.existingEnrollmentId").value(existingEnrollmentId));
    }
  }

  private String bodyOf(int id) throws Exception {
    return mockMvc
        .perform(
            post("/api/v1/enrollments/" + id + "/reenroll")
                .contentType(MediaType.APPLICATION_JSON)
                .content(validBody())
                .with(tenantAdmin()))
        .andExpect(status().isNotFound())
        .andReturn()
        .getResponse()
        .getContentAsString();
  }

  private static Stream<String> rejectedReasons() {
    return Stream.of(
        "null",
        "\"\"",
        "\"123456789\"",
        "\"" + " ".repeat(10) + "\"",
        "\"line" + "\\n" + "break1\"",
        "\"line\\rbreak12\"",
        "\"\\t1234567890\"",
        "\"1234567890\\n\"",
        "\"nel\\u0085break1\"",
        "\"line\\u2028break\"",
        "\"zero\\u200Bwidth1\"",
        "\"bidi\\u202Aover1\"",
        "\"tag" + new String(Character.toChars(0xE0041)) + "xxxxx\"",
        "\"" + "a".repeat(501) + "\"");
  }

  private static String validBody() {
    return body("Ada phone", "ada", "\"New phone after a loss\"");
  }

  private static String body(String name, String userId, String reasonJson) {
    return "{\"name\":\""
        + name
        + "\",\"userIdentifier\":\""
        + userId
        + "\",\"reason\":"
        + reasonJson
        + "}";
  }

  private static EnrollmentReenrollResult created() {
    EnrollmentCreateResponse response = new EnrollmentCreateResponse();
    response.setEnrollmentId(90);
    response.setEnrollmentChallenge(123456);
    return new EnrollmentReenrollResult(response, 7, 41, "Ada phone");
  }

  private static RequestPostProcessor tenantAdmin() {
    return authentication(
        new UsernamePasswordAuthenticationToken(
            new AdminPrincipal(1, AdminType.TENANT_ADMIN, 1, null),
            null,
            List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
  }

  private static RequestPostProcessor globalAdmin() {
    return authentication(
        new UsernamePasswordAuthenticationToken(
            new AdminPrincipal(1, AdminType.GLOBAL_ADMIN, null, null),
            null,
            List.of(
                new SimpleGrantedAuthority("ROLE_ADMIN"),
                new SimpleGrantedAuthority("ROLE_GLOBAL_ADMIN"))));
  }
}
