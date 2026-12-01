/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.admin.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import org.ezkey.admin.config.AdminBrowserSessionCookieProperties;
import org.ezkey.admin.config.AdminRecoveryProperties;
import org.ezkey.admin.config.AdminSecurityProperties;
import org.ezkey.admin.constants.AdminAuditConstants;
import org.ezkey.admin.dto.AdminAuthAuditContext;
import org.ezkey.admin.dto.request.AdminLoginRequestDto;
import org.ezkey.admin.dto.request.AdminPasswordlessCancelRequestDto;
import org.ezkey.admin.dto.request.AdminPasswordlessWaitRequestDto;
import org.ezkey.admin.dto.response.AdminLoginResponseDto;
import org.ezkey.admin.exception.AdminAuthenticationException;
import org.ezkey.admin.exception.AdminAuthenticationExpiredException;
import org.ezkey.admin.exception.AdminAuthenticationRejectedException;
import org.ezkey.admin.exception.AdminChallengeMismatchException;
import org.ezkey.admin.exception.AdminSessionIssuanceRefusedException;
import org.ezkey.admin.security.AdminCsrfTokenService;
import org.ezkey.admin.security.AdminLoginResponseFloor;
import org.ezkey.admin.security.AdminRateLimitFilter;
import org.ezkey.admin.security.AdminSessionCookieService;
import org.ezkey.admin.security.AdminWaitLimiter;
import org.ezkey.admin.service.AdminAuthService;
import org.ezkey.admin.service.AdminProvisioningService;
import org.ezkey.admin.service.AdminRecoveryService;
import org.ezkey.audit.domain.EventStatus;
import org.ezkey.audit.domain.EventType;
import org.ezkey.audit.domain.entity.AuditLog;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.integration.domain.repository.EzkeyAdminRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * Verifies audit logging for the two-call admin login: {@link AdminAuthController#login} pending
 * and {@link AdminAuthController#passwordlessWait} outcomes.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AdminAuthControllerPasswordlessAuditTest {

  @Mock private AdminAuthService authService;
  @Mock private AdminProvisioningService provisioningService;
  @Mock private AdminRecoveryService recoveryService;
  @Mock private AuditLogService auditLogService;
  @Mock private AdminRateLimitFilter rateLimitFilter;
  @Mock private AdminRecoveryProperties recoveryProperties;
  @Mock private EzkeyAdminRepository adminRepository;
  @Mock private AdminBrowserSessionCookieProperties browserSessionCookieProperties;
  @Mock private AdminSessionCookieService sessionCookieService;
  @Mock private AdminCsrfTokenService csrfTokenService;
  @Mock private HttpServletRequest httpRequest;
  @Mock private HttpServletResponse httpResponse;

  @Captor private ArgumentCaptor<AuditLog> auditCaptor;

  private final List<Long> floorPauses = new ArrayList<>();
  private AdminAuthController controller;

  private final AdminAuthAuditContext auditCtx = new AdminAuthAuditContext("admin1", 42, 1);

  @BeforeEach
  void setUp() {
    controller =
        new AdminAuthController(
            authService,
            provisioningService,
            recoveryService,
            auditLogService,
            rateLimitFilter,
            recoveryProperties,
            adminRepository,
            browserSessionCookieProperties,
            sessionCookieService,
            csrfTokenService,
            new org.ezkey.admin.service.QrCodePayloadService(
                new org.ezkey.config.QrCodeProperties()),
            new AdminLoginResponseFloor(
                Clock.fixed(Instant.EPOCH, ZoneOffset.UTC),
                floorPauses::add,
                new AdminSecurityProperties()),
            new AdminWaitLimiter(new AdminSecurityProperties(), new SimpleMeterRegistry()));
    when(browserSessionCookieProperties.isBrowserSessionCookieEnabled()).thenReturn(false);
    when(httpRequest.getHeader("X-Forwarded-For")).thenReturn(null);
    when(httpRequest.getRemoteAddr()).thenReturn("127.0.0.1");
    when(httpRequest.getHeader("User-Agent")).thenReturn("JUnit");
  }

  @Test
  @DisplayName("login pending emits login_mfa_requested audit with the authAttemptId (#1477)")
  void loginPending_emitsMfaRequestedAuditWithAuthAttemptId() {
    AdminLoginRequestDto request = new AdminLoginRequestDto("admin1", false, false);
    when(authService.authenticate(eq(request), any()))
        .thenReturn(
            AdminLoginResponseDto.pendingPasswordless(
                10,
                7,
                "admin1",
                "GLOBAL_ADMIN",
                "Confirm on your device",
                java.time.OffsetDateTime.now().plusMinutes(2),
                "secret123"));

    ResponseEntity<AdminLoginResponseDto> response =
        controller.login(request, httpRequest, httpResponse);

    assertEquals(HttpStatus.OK, response.getStatusCode());
    verify(auditLogService).log(auditCaptor.capture());
    AuditLog log = auditCaptor.getValue();
    assertEquals(EventType.ADMIN_LOGIN, log.getEventType());
    assertEquals(AdminAuditConstants.LOGIN_MFA_REQUESTED, log.getEventAction());
    assertEquals(Integer.valueOf(10), log.getAuthAttemptId());
  }

  @Test
  @DisplayName("decoy login audits login_refused_before_mfa FAILURE, not an MFA request (#1586)")
  void decoyLogin_auditsRefusedBeforeMfaInsteadOfMfaRequested() {
    AdminLoginRequestDto request = new AdminLoginRequestDto("ghost", false, true);
    AdminLoginResponseDto decoyResponse =
        AdminLoginResponseDto.pendingPasswordless(
            11,
            null,
            null,
            null,
            "Waiting for device response",
            java.time.OffsetDateTime.now().plusMinutes(2),
            "secret123");
    when(authService.authenticate(eq(request), any()))
        .thenAnswer(invocation -> {
          Consumer<String> decoyListener = invocation.getArgument(1);
          decoyListener.accept("unknown username");
          return decoyResponse;
        });

    ResponseEntity<AdminLoginResponseDto> response =
        controller.login(request, httpRequest, httpResponse);

    assertEquals(HttpStatus.OK, response.getStatusCode());
    assertEquals(decoyResponse, response.getBody());
    verify(rateLimitFilter).recordSuccessfulAttempt("127.0.0.1");
    verify(auditLogService, times(1)).log(auditCaptor.capture());
    AuditLog log = auditCaptor.getValue();
    assertEquals(EventType.ADMIN_LOGIN, log.getEventType());
    assertEquals(AdminAuditConstants.LOGIN_REFUSED_BEFORE_MFA, log.getEventAction());
    assertEquals(EventStatus.FAILURE, log.getEventStatus());
    assertEquals("Login refused before MFA: unknown username", log.getErrorMessage());
    assertNull(log.getAuthAttemptId());
  }

  @Test
  @DisplayName("real and decoy pending logins both wait out the response floor (#1586 R4)")
  void realAndDecoyPendingLoginsWaitOutTheSameFloor() {
    AdminLoginRequestDto realRequest = new AdminLoginRequestDto("admin1", true, true);
    AdminLoginRequestDto decoyRequest = new AdminLoginRequestDto("ghost", true, true);
    when(authService.authenticate(eq(realRequest), any()))
        .thenReturn(
            AdminLoginResponseDto.pendingPasswordless(
                10,
                42,
                null,
                null,
                "Challenge verification required",
                java.time.OffsetDateTime.now().plusMinutes(2),
                "secret123"));
    when(authService.authenticate(eq(decoyRequest), any()))
        .thenAnswer(invocation -> {
          Consumer<String> decoyListener = invocation.getArgument(1);
          decoyListener.accept("unknown username");
          return AdminLoginResponseDto.pendingPasswordless(
              11,
              43,
              null,
              null,
              "Challenge verification required",
              java.time.OffsetDateTime.now().plusMinutes(2),
              "secret456");
        });

    controller.login(realRequest, httpRequest, httpResponse);
    controller.login(decoyRequest, httpRequest, httpResponse);

    long floor = new AdminSecurityProperties().getLoginResponseFloorMs();
    assertEquals(List.of(floor, floor), floorPauses);
  }

  @Test
  @DisplayName("real, decoy and refused passwordless cancels all wait out the floor (#1586 R10)")
  void realDecoyAndRefusedCancelsWaitOutTheSameFloor() {
    AdminPasswordlessCancelRequestDto real = new AdminPasswordlessCancelRequestDto(10, "real");
    AdminPasswordlessCancelRequestDto decoy = new AdminPasswordlessCancelRequestDto(11, "decoy");
    AdminPasswordlessCancelRequestDto refused = new AdminPasswordlessCancelRequestDto(12, "wrong");
    doThrow(new AdminAuthenticationException("Authentication failed"))
        .when(authService)
        .cancelPasswordlessAuth(12, "wrong");

    assertEquals(HttpStatus.NO_CONTENT, controller.passwordlessCancel(real).getStatusCode());
    assertEquals(HttpStatus.NO_CONTENT, controller.passwordlessCancel(decoy).getStatusCode());
    assertThrows(AdminAuthenticationException.class, () -> controller.passwordlessCancel(refused));

    long floor = new AdminSecurityProperties().getLoginResponseFloorMs();
    assertEquals(List.of(floor, floor, floor), floorPauses);
  }

  @Test
  @DisplayName("passwordlessWait success emits login_mfa_session_issued SUCCESS audit")
  void success_emitsSessionIssuedAudit() {
    when(authService.findAuditContextForAuthAttempt(10)).thenReturn(Optional.of(auditCtx));
    AdminLoginResponseDto ok =
        new AdminLoginResponseDto(
            "token",
            "GLOBAL_ADMIN",
            "admin1",
            java.time.OffsetDateTime.now().plusHours(1),
            42,
            null,
            null);
    when(authService.waitForPasswordlessAuth(10, 7, "secret123")).thenReturn(ok);

    ResponseEntity<AdminLoginResponseDto> response =
        controller.passwordlessWait(
            new AdminPasswordlessWaitRequestDto(10, 7, "secret123"), httpRequest, httpResponse);

    assertEquals(HttpStatus.OK, response.getStatusCode());
    verify(auditLogService).log(auditCaptor.capture());
    AuditLog log = auditCaptor.getValue();
    assertEquals(EventType.ADMIN_LOGIN, log.getEventType());
    assertEquals(AdminAuditConstants.LOGIN_MFA_SESSION_ISSUED, log.getEventAction());
    assertEquals(EventStatus.SUCCESS, log.getEventStatus());
    assertEquals(Integer.valueOf(42), log.getAdminId());
    assertEquals(Integer.valueOf(10), log.getAuthAttemptId());
  }

  @Test
  @DisplayName("passwordlessWait expired emits login_mfa_expired FAILURE audit")
  void expired_emitsExpiredAudit() {
    when(authService.findAuditContextForAuthAttempt(10)).thenReturn(Optional.of(auditCtx));
    when(authService.waitForPasswordlessAuth(10, null, "secret123"))
        .thenThrow(new AdminAuthenticationExpiredException("expired"));

    try {
      controller.passwordlessWait(
          new AdminPasswordlessWaitRequestDto(10, null, "secret123"), httpRequest, httpResponse);
    } catch (AdminAuthenticationExpiredException e) {
      // expected
    }

    verify(auditLogService).log(auditCaptor.capture());
    AuditLog log = auditCaptor.getValue();
    assertEquals(AdminAuditConstants.LOGIN_MFA_EXPIRED, log.getEventAction());
    assertEquals(EventStatus.FAILURE, log.getEventStatus());
    assertEquals(Integer.valueOf(10), log.getAuthAttemptId());
  }

  @Test
  @DisplayName("passwordlessWait refused at issuance audits the internal reason only (#1586 B2)")
  void issuanceRefused_emitsRefusedAuditWithInternalReason() {
    when(authService.findAuditContextForAuthAttempt(10)).thenReturn(Optional.of(auditCtx));
    AdminSessionIssuanceRefusedException refused =
        new AdminSessionIssuanceRefusedException(
            AdminSessionIssuanceRefusedException.Reason.TENANT_NOT_OPERATIONAL);
    when(authService.waitForPasswordlessAuth(10, null, "secret123")).thenThrow(refused);

    AdminSessionIssuanceRefusedException thrown =
        assertThrows(
            AdminSessionIssuanceRefusedException.class,
            () ->
                controller.passwordlessWait(
                    new AdminPasswordlessWaitRequestDto(10, null, "secret123"),
                    httpRequest,
                    httpResponse));

    assertEquals("Authentication failed", thrown.getMessage());
    verify(auditLogService).log(auditCaptor.capture());
    AuditLog log = auditCaptor.getValue();
    assertEquals(AdminAuditConstants.LOGIN_SESSION_ISSUANCE_REFUSED, log.getEventAction());
    assertEquals(EventStatus.FAILURE, log.getEventStatus());
    assertEquals(Integer.valueOf(42), log.getAdminId());
    assertEquals("Login refused at issuance: TENANT_NOT_OPERATIONAL", log.getErrorMessage());
  }

  @Test
  @DisplayName("blocking login refused at issuance audits login_session_issuance_refused")
  void blockingLoginIssuanceRefused_emitsRefusedAudit() {
    AdminLoginRequestDto request = new AdminLoginRequestDto("admin1", false, false);
    when(authService.authenticate(eq(request), any()))
        .thenThrow(
            new AdminSessionIssuanceRefusedException(
                AdminSessionIssuanceRefusedException.Reason.ENROLLMENT_NOT_OPERATIONAL));

    assertThrows(
        AdminSessionIssuanceRefusedException.class,
        () -> controller.login(request, httpRequest, httpResponse));

    verify(auditLogService).log(auditCaptor.capture());
    AuditLog log = auditCaptor.getValue();
    assertEquals(AdminAuditConstants.LOGIN_SESSION_ISSUANCE_REFUSED, log.getEventAction());
    assertEquals(EventStatus.FAILURE, log.getEventStatus());
    assertEquals("Login refused at issuance: ENROLLMENT_NOT_OPERATIONAL", log.getErrorMessage());
  }

  @Test
  @DisplayName("passwordlessWait rejected emits login_mfa_rejected FAILURE audit")
  void rejected_emitsRejectedAudit() {
    when(authService.findAuditContextForAuthAttempt(10)).thenReturn(Optional.of(auditCtx));
    when(authService.waitForPasswordlessAuth(10, null, "secret123"))
        .thenThrow(new AdminAuthenticationRejectedException("no"));

    try {
      controller.passwordlessWait(
          new AdminPasswordlessWaitRequestDto(10, null, "secret123"), httpRequest, httpResponse);
    } catch (AdminAuthenticationRejectedException e) {
      // expected
    }

    verify(auditLogService).log(auditCaptor.capture());
    assertEquals(AdminAuditConstants.LOGIN_MFA_REJECTED, auditCaptor.getValue().getEventAction());
  }

  @Test
  @DisplayName("passwordlessWait challenge mismatch emits login_mfa_challenge_mismatch (#1465)")
  void challengeMismatch_emitsChallengeMismatchAudit() {
    when(authService.findAuditContextForAuthAttempt(10)).thenReturn(Optional.of(auditCtx));
    when(authService.waitForPasswordlessAuth(10, 7, "secret123"))
        .thenThrow(new AdminChallengeMismatchException());

    try {
      controller.passwordlessWait(
          new AdminPasswordlessWaitRequestDto(10, 7, "secret123"), httpRequest, httpResponse);
    } catch (AdminChallengeMismatchException e) {
      // expected
    }

    verify(auditLogService).log(auditCaptor.capture());
    AuditLog log = auditCaptor.getValue();
    assertEquals(AdminAuditConstants.LOGIN_MFA_CHALLENGE_MISMATCH, log.getEventAction());
    assertEquals(EventStatus.FAILURE, log.getEventStatus());
  }

  @Test
  @DisplayName("passwordlessWait does not emit session audit when service throws before success")
  void failure_doesNotEmitSuccessAudit() {
    when(authService.findAuditContextForAuthAttempt(10)).thenReturn(Optional.of(auditCtx));
    when(authService.waitForPasswordlessAuth(10, null, "secret123"))
        .thenThrow(new AdminAuthenticationExpiredException("expired"));

    try {
      controller.passwordlessWait(
          new AdminPasswordlessWaitRequestDto(10, null, "secret123"), httpRequest, httpResponse);
    } catch (AdminAuthenticationExpiredException e) {
      // expected
    }

    verify(auditLogService, never())
        .log(
            org.mockito.ArgumentMatchers.argThat(l ->
                AdminAuditConstants.LOGIN_MFA_SESSION_ISSUED.equals(
                    ((AuditLog) l).getEventAction())));
  }

  @Test
  @DisplayName("findAuditContext empty still logs failure with null tenant")
  void emptyContext_stillLogsFailure() {
    when(authService.findAuditContextForAuthAttempt(99)).thenReturn(Optional.empty());
    when(authService.waitForPasswordlessAuth(99, null, "secret123"))
        .thenThrow(new AdminAuthenticationExpiredException("expired"));

    try {
      controller.passwordlessWait(
          new AdminPasswordlessWaitRequestDto(99, null, "secret123"), httpRequest, httpResponse);
    } catch (AdminAuthenticationExpiredException e) {
      // expected
    }

    verify(auditLogService).log(auditCaptor.capture());
    AuditLog log = auditCaptor.getValue();
    assertEquals(AdminAuditConstants.LOGIN_MFA_EXPIRED, log.getEventAction());
    assertEquals(EventStatus.FAILURE, log.getEventStatus());
    // Unknown attempt: the caller-supplied id stays out of auth_attempt_id (#1477)
    assertEquals(null, log.getAuthAttemptId());
    assertEquals("Unresolved authAttemptId: 99", log.getEventDetails());
  }
}
