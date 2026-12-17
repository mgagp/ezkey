/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors Licensed under the MIT License. See LICENSE file in the
 * project root for full license information.
 *
 * Test: AuthAttemptControllerTest Description: Critical unit tests for AuthAttemptController REST
 * endpoints in auth-api.
 */

package org.ezkey.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.ezkey.audit.domain.EventStatus;
import org.ezkey.audit.domain.EventType;
import org.ezkey.audit.domain.entity.AuditLog;
import org.ezkey.audit.integrity.AuditChainHeartbeatGuardService;
import org.ezkey.auth.config.SecurityConfig;
import org.ezkey.auth.config.TrustedProxyConfig;
import org.ezkey.authattempt.domain.AuthAttemptPendingRequest;
import org.ezkey.authattempt.domain.AuthAttemptPendingResponse;
import org.ezkey.authattempt.domain.AuthAttemptRespondRequest;
import org.ezkey.authattempt.domain.AuthAttemptRespondResponse;
import org.ezkey.authattempt.domain.AuthenticationResult;
import org.ezkey.authattempt.dto.AuthAttemptPendingRequestDto;
import org.ezkey.authattempt.dto.AuthAttemptPendingResponseDto;
import org.ezkey.authattempt.dto.AuthAttemptRespondRequestDto;
import org.ezkey.authattempt.dto.AuthAttemptRespondResponseDto;
import org.ezkey.authattempt.mapper.AuthAttemptAuthApiMapper;
import org.ezkey.authattempt.service.AuthAttemptService;
import org.ezkey.exception.AuthApiProblemCatalog;
import org.ezkey.exception.GlobalExceptionHandler;
import org.ezkey.exception.NoPendingAuthAttemptException;
import org.ezkey.exception.auth.AuthAttemptRequestFailedException;
import org.ezkey.exception.auth.AuthAttemptStateConflictException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/**
 * Critical unit tests for {@link AuthAttemptController} in auth-api.
 *
 * <p>This test class provides comprehensive coverage of the AuthAttemptController REST endpoints
 * focusing on security-critical authentication operations. Tests cover cryptographic signature
 * validation, state management, and proper HTTP status code handling for mobile device
 * authentication.
 *
 * <p><b>Critical Test Coverage:</b>
 *
 * <ul>
 *   <li>POST /api/v1/auth-attempts/pending - Mobile polling for pending requests
 *   <li>POST /api/v1/auth-attempts/respond - Mobile response submission
 *   <li>Security validation - Cryptographic signature handling
 *   <li>State management - Proper status transitions
 *   <li>Error handling - Appropriate HTTP status codes
 * </ul>
 *
 * <p><b>Security Focus:</b> These tests validate the critical security aspects of mobile
 * authentication including signature validation, state consistency, and proper error handling to
 * prevent security vulnerabilities.
 *
 * <p><b>Project:</b> Ezkey - Open Source Cryptographic MFA Platform
 *
 * <p><b>License:</b> MIT
 *
 * @author Ezkey contributors
 * @since 2025
 * @see AuthAttemptController
 * @see AuthAttemptService
 * @see AuthAttemptAuthApiMapper
 */
@WebMvcTest(controllers = AuthAttemptController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({SecurityConfig.class, TrustedProxyConfig.class, GlobalExceptionHandler.class})
@DisplayName("AuthAttempt Controller Critical Tests")
class AuthAttemptControllerTest {

  private static final String BASE_URL = "/api/v1/auth-attempts";

  @Autowired private MockMvc mockMvc;

  @Autowired private ObjectMapper objectMapper;

  @MockitoBean private AuthAttemptService authAttemptService;

  @MockitoBean private AuthAttemptAuthApiMapper authAttemptMapper;

  @MockitoBean private org.ezkey.audit.service.AuditLogService auditLogService;

  @MockitoBean private AuditChainHeartbeatGuardService auditChainHeartbeatGuardService;

  @MockitoBean
  private org.ezkey.authattempt.domain.repository.AuthAttemptRepository authAttemptRepository;

  @MockitoBean
  private org.ezkey.enrollment.domain.repository.EnrollmentRepository enrollmentRepository;

  @MockitoBean
  private org.ezkey.integration.domain.repository.IntegrationRepository integrationRepository;

  @MockitoBean private org.ezkey.integration.domain.repository.EzkeyAdminRepository adminRepository;

  private AuthAttemptPendingRequestDto pendingRequestDto;

  private AuthAttemptPendingRequest pendingRequest;

  private AuthAttemptPendingResponse pendingResponse;

  private AuthAttemptPendingResponseDto pendingResponseDto;

  private AuthAttemptRespondRequestDto respondRequestDto;

  private AuthAttemptRespondRequest respondRequest;

  private AuthAttemptRespondResponse respondResponse;

  private AuthAttemptRespondResponseDto respondResponseDto;

  @BeforeEach
  void setUp() {
    // Setup pending request test data - Using record constructor
    pendingRequestDto =
        new AuthAttemptPendingRequestDto(
            123, // enrollmentId
            "EZK-ABC123-DEF456", // enrollmentProofToken
            "test-proof-token", // deviceProofToken
            "test-signature", // deviceProofTokenSigned
            42,
            null); // authAttemptChallengeResponse

    pendingRequest = new AuthAttemptPendingRequest();
    pendingRequest.setEnrollmentId(123);
    pendingRequest.setDeviceProofToken("test-proof-token");
    pendingRequest.setDeviceProofTokenSigned("test-signature");
    pendingRequest.setAuthAttemptChallengeResponse(42);

    pendingResponse = new AuthAttemptPendingResponse();
    pendingResponse.setAuthAttemptId(456);

    // Using record constructor for AuthAttemptPendingResponseDto
    pendingResponseDto =
        new AuthAttemptPendingResponseDto(
            456, // authAttemptId
            "eyJhbGciOiJSUzI1NiJ9...", // authAttemptProofToken
            "eyJhbGciOiJSUzI1NiJ9...",
            null); // authAttemptProofTokenSignedByIntegration

    // Setup respond request test data - Using record constructor
    respondRequestDto =
        new AuthAttemptRespondRequestDto(
            456, // authAttemptId
            "test-proof-token", // authAttemptProofTokenSignedByDevice
            123456, // authAttemptChallengeResponse
            true, // authAttemptAccepted
            null); // authAttemptAutoAccepted

    respondRequest = new AuthAttemptRespondRequest();
    respondRequest.setAuthAttemptId(456);
    respondRequest.setAuthAttemptProofTokenSignedByDevice("test-proof-token");
    respondRequest.setAuthAttemptAccepted(true);

    respondResponse = new AuthAttemptRespondResponse();
    respondResponse.setResult(AuthenticationResult.APPROVED);
    respondResponse.setMessage("Authentication approved");
    respondResponse.setAuthAttemptId(456);
    respondResponse.setAuthAttemptProofTokenResultSignedByIntegration(
        "dGVzdC1zaWduYXR1cmU="); // arbitrary base64 for tests

    // Using record constructor for AuthAttemptRespondResponseDto
    respondResponseDto =
        new AuthAttemptRespondResponseDto(
            456, // authAttemptId
            "APPROVED", // authAttemptResult
            "Authentication approved", // authAttemptMessage
            "dGVzdC1zaWduYXR1cmU=" // authAttemptProofTokenResultSignedByIntegration
            );
  }

  // ===== PENDING ENDPOINT TESTS =====

  @Test
  @DisplayName("POST /api/v1/auth-attempts/pending - Should return 200 when pending request found")
  void pending_WhenPendingRequestFound_ShouldReturn200() throws Exception {
    // Arrange
    when(authAttemptMapper.toAuthAttemptPendingRequest(any(AuthAttemptPendingRequestDto.class)))
        .thenReturn(pendingRequest);
    when(authAttemptService.pending(any(AuthAttemptPendingRequest.class), any()))
        .thenReturn(pendingResponse);
    when(authAttemptMapper.toAuthAttemptPendingResponseDto(pendingResponse))
        .thenReturn(pendingResponseDto);

    String json = objectMapper.writeValueAsString(pendingRequestDto);

    // Act & Assert
    mockMvc
        .perform(post(BASE_URL + "/pending").contentType(MediaType.APPLICATION_JSON).content(json))
        .andExpect(status().isOk());

    // Verify service interactions
    verify(authAttemptMapper, times(1))
        .toAuthAttemptPendingRequest(any(AuthAttemptPendingRequestDto.class));
    verify(authAttemptService, times(1)).pending(any(AuthAttemptPendingRequest.class), any());
    verify(authAttemptMapper, times(1)).toAuthAttemptPendingResponseDto(pendingResponse);
  }

  @Test
  @DisplayName("POST /api/v1/auth-attempts/pending - Should return 204 when no pending requests")
  void pending_WhenNoPendingRequests_ShouldReturn204() throws Exception {
    // Arrange
    when(authAttemptMapper.toAuthAttemptPendingRequest(any(AuthAttemptPendingRequestDto.class)))
        .thenReturn(pendingRequest);
    when(authAttemptService.pending(any(AuthAttemptPendingRequest.class), any()))
        .thenThrow(new NoPendingAuthAttemptException("No pending requests"));

    String json = objectMapper.writeValueAsString(pendingRequestDto);

    // Act & Assert
    mockMvc
        .perform(post(BASE_URL + "/pending").contentType(MediaType.APPLICATION_JSON).content(json))
        .andExpect(status().isNoContent());

    // Verify service interactions
    verify(authAttemptService, times(1)).pending(any(AuthAttemptPendingRequest.class), any());
  }

  @Test
  @DisplayName("POST /api/v1/auth-attempts/pending - Should return 400 on invalid request")
  void pending_WhenInvalidRequest_ShouldReturn400() throws Exception {
    // Arrange
    when(authAttemptMapper.toAuthAttemptPendingRequest(any(AuthAttemptPendingRequestDto.class)))
        .thenReturn(pendingRequest);
    when(authAttemptService.pending(any(AuthAttemptPendingRequest.class), any()))
        .thenThrow(new AuthAttemptRequestFailedException("Invalid enrollment or signature"));

    String json = objectMapper.writeValueAsString(pendingRequestDto);

    // Act & Assert
    mockMvc
        .perform(post(BASE_URL + "/pending").contentType(MediaType.APPLICATION_JSON).content(json))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.type").value(AuthApiProblemCatalog.TYPE_AUTH_ATTEMPT_BINDING_FAILED))
        .andExpect(jsonPath("$.title").value(AuthApiProblemCatalog.TITLE_BAD_REQUEST))
        .andExpect(jsonPath("$.detail").value(AuthApiProblemCatalog.DETAIL_AUTH_ATTEMPT_FAILED));

    // Verify service interactions
    verify(authAttemptService, times(1)).pending(any(AuthAttemptPendingRequest.class), any());
  }

  @Test
  @DisplayName("POST /api/v1/auth-attempts/pending - Should return 409 on state conflict")
  void pending_WhenStateConflict_ShouldReturn409() throws Exception {
    // Arrange
    when(authAttemptMapper.toAuthAttemptPendingRequest(any(AuthAttemptPendingRequestDto.class)))
        .thenReturn(pendingRequest);
    when(authAttemptService.pending(any(AuthAttemptPendingRequest.class), any()))
        .thenThrow(new AuthAttemptStateConflictException("Auth attempt already read"));

    String json = objectMapper.writeValueAsString(pendingRequestDto);

    // Act & Assert
    mockMvc
        .perform(post(BASE_URL + "/pending").contentType(MediaType.APPLICATION_JSON).content(json))
        .andExpect(status().isConflict())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.type").value(AuthApiProblemCatalog.TYPE_AUTH_ATTEMPT_STATE_CONFLICT))
        .andExpect(jsonPath("$.title").value(AuthApiProblemCatalog.TITLE_CONFLICT))
        .andExpect(
            jsonPath("$.detail").value(AuthApiProblemCatalog.DETAIL_AUTH_ATTEMPT_STATE_CONFLICT));

    // Verify service interactions
    verify(authAttemptService, times(1)).pending(any(AuthAttemptPendingRequest.class), any());
  }

  // ===== RESPOND ENDPOINT TESTS =====

  @Test
  @DisplayName(
      "POST /api/v1/auth-attempts/respond - Should return 200 when response submitted successfully")
  void respond_WhenResponseSubmitted_ShouldReturn200() throws Exception {
    // Arrange
    when(authAttemptMapper.toAuthAttemptRespondRequest(any(AuthAttemptRespondRequestDto.class)))
        .thenReturn(respondRequest);
    when(authAttemptService.respond(any(AuthAttemptRespondRequest.class), any()))
        .thenReturn(respondResponse);
    when(authAttemptMapper.toAuthAttemptRespondResponseDto(respondResponse))
        .thenReturn(respondResponseDto);

    String json = objectMapper.writeValueAsString(respondRequestDto);

    // Act & Assert
    mockMvc
        .perform(post(BASE_URL + "/respond").contentType(MediaType.APPLICATION_JSON).content(json))
        .andExpect(status().isOk());

    // Verify service interactions
    verify(authAttemptMapper, times(1))
        .toAuthAttemptRespondRequest(any(AuthAttemptRespondRequestDto.class));
    verify(authAttemptService, times(1)).respond(any(AuthAttemptRespondRequest.class), any());
    verify(authAttemptMapper, times(1)).toAuthAttemptRespondResponseDto(respondResponse);
  }

  @Test
  @DisplayName(
      "POST /api/v1/auth-attempts/respond - Should return 400 when service throws legacy "
          + "IllegalArgumentException")
  void respond_WhenServiceThrowsLegacyIllegalArgument_ShouldReturn400() throws Exception {
    when(authAttemptMapper.toAuthAttemptRespondRequest(any(AuthAttemptRespondRequestDto.class)))
        .thenReturn(respondRequest);
    when(authAttemptService.respond(any(AuthAttemptRespondRequest.class), any()))
        .thenThrow(new IllegalArgumentException("legacy validation"));

    String json = objectMapper.writeValueAsString(respondRequestDto);

    mockMvc
        .perform(post(BASE_URL + "/respond").contentType(MediaType.APPLICATION_JSON).content(json))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.type").value(AuthApiProblemCatalog.TYPE_VALIDATION_FAILED))
        .andExpect(jsonPath("$.title").value(AuthApiProblemCatalog.TITLE_BAD_REQUEST));

    verify(authAttemptService, times(1)).respond(any(AuthAttemptRespondRequest.class), any());
  }

  @Test
  @DisplayName(
      "POST /api/v1/auth-attempts/respond - Should return 400 when service throws "
          + "AuthAttemptRequestFailedException")
  void respond_WhenServiceThrowsAuthAttemptRequestFailed_ShouldReturn400() throws Exception {
    // Arrange
    when(authAttemptMapper.toAuthAttemptRespondRequest(any(AuthAttemptRespondRequestDto.class)))
        .thenReturn(respondRequest);
    when(authAttemptService.respond(any(AuthAttemptRespondRequest.class), any()))
        .thenThrow(new AuthAttemptRequestFailedException("Invalid signature or response data"));

    String json = objectMapper.writeValueAsString(respondRequestDto);

    // Act & Assert
    mockMvc
        .perform(post(BASE_URL + "/respond").contentType(MediaType.APPLICATION_JSON).content(json))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.type").value(AuthApiProblemCatalog.TYPE_AUTH_ATTEMPT_BINDING_FAILED))
        .andExpect(jsonPath("$.title").value(AuthApiProblemCatalog.TITLE_BAD_REQUEST))
        .andExpect(jsonPath("$.detail").value(AuthApiProblemCatalog.DETAIL_AUTH_ATTEMPT_FAILED));

    // Verify service interactions
    verify(authAttemptService, times(1)).respond(any(AuthAttemptRespondRequest.class), any());
  }

  @Test
  @DisplayName("POST /api/v1/auth-attempts/respond - Should return 409 on state conflict")
  void respond_WhenStateConflict_ShouldReturn409() throws Exception {
    // Arrange
    when(authAttemptMapper.toAuthAttemptRespondRequest(any(AuthAttemptRespondRequestDto.class)))
        .thenReturn(respondRequest);
    when(authAttemptService.respond(any(AuthAttemptRespondRequest.class), any()))
        .thenThrow(new AuthAttemptStateConflictException("Auth attempt already responded"));

    String json = objectMapper.writeValueAsString(respondRequestDto);

    // Act & Assert
    mockMvc
        .perform(post(BASE_URL + "/respond").contentType(MediaType.APPLICATION_JSON).content(json))
        .andExpect(status().isConflict())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.type").value(AuthApiProblemCatalog.TYPE_AUTH_ATTEMPT_STATE_CONFLICT))
        .andExpect(jsonPath("$.title").value(AuthApiProblemCatalog.TITLE_CONFLICT))
        .andExpect(
            jsonPath("$.detail").value(AuthApiProblemCatalog.DETAIL_AUTH_ATTEMPT_STATE_CONFLICT));

    // Verify service interactions
    verify(authAttemptService, times(1)).respond(any(AuthAttemptRespondRequest.class), any());
  }

  @Test
  @DisplayName("POST /api/v1/auth-attempts/respond - expired → 409 auth-attempt-expired (#895)")
  void respond_WhenExpired_ShouldReturn409AuthAttemptExpired() throws Exception {
    when(authAttemptMapper.toAuthAttemptRespondRequest(any(AuthAttemptRespondRequestDto.class)))
        .thenReturn(respondRequest);
    when(authAttemptService.respond(any(AuthAttemptRespondRequest.class), any()))
        .thenThrow(
            new org.ezkey.exception.auth.AuthAttemptExpiredException(
                "Authentication attempt expired"));

    String json = objectMapper.writeValueAsString(respondRequestDto);

    mockMvc
        .perform(post(BASE_URL + "/respond").contentType(MediaType.APPLICATION_JSON).content(json))
        .andExpect(status().isConflict())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.type").value(AuthApiProblemCatalog.TYPE_AUTH_ATTEMPT_EXPIRED))
        .andExpect(jsonPath("$.title").value(AuthApiProblemCatalog.TITLE_CONFLICT))
        .andExpect(jsonPath("$.detail").value(AuthApiProblemCatalog.DETAIL_AUTH_ATTEMPT_EXPIRED));

    verify(authAttemptService, times(1)).respond(any(AuthAttemptRespondRequest.class), any());
  }

  @Test
  @DisplayName("POST /api/v1/auth-attempts/respond - PENDING → unified 409 (#844 Marc m1)")
  void respond_WhenPending_ShouldReturn409StateConflict() throws Exception {
    when(authAttemptMapper.toAuthAttemptRespondRequest(any(AuthAttemptRespondRequestDto.class)))
        .thenReturn(respondRequest);
    when(authAttemptService.respond(any(AuthAttemptRespondRequest.class), any()))
        .thenThrow(new AuthAttemptStateConflictException("Auth attempt still PENDING"));

    String json = objectMapper.writeValueAsString(respondRequestDto);

    mockMvc
        .perform(post(BASE_URL + "/respond").contentType(MediaType.APPLICATION_JSON).content(json))
        .andExpect(status().isConflict())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.type").value(AuthApiProblemCatalog.TYPE_AUTH_ATTEMPT_STATE_CONFLICT))
        .andExpect(jsonPath("$.title").value(AuthApiProblemCatalog.TITLE_CONFLICT))
        .andExpect(
            jsonPath("$.detail").value(AuthApiProblemCatalog.DETAIL_AUTH_ATTEMPT_STATE_CONFLICT));

    verify(authAttemptService, times(1)).respond(any(AuthAttemptRespondRequest.class), any());
  }

  @Test
  @DisplayName("POST /api/v1/auth-attempts/respond - missing signing key → 503 (#844)")
  void respond_WhenIntegrationSigningUnavailable_ShouldReturn503() throws Exception {
    when(authAttemptMapper.toAuthAttemptRespondRequest(any(AuthAttemptRespondRequestDto.class)))
        .thenReturn(respondRequest);
    when(authAttemptService.respond(any(AuthAttemptRespondRequest.class), any()))
        .thenThrow(
            new org.ezkey.exception.auth.IntegrationSigningUnavailableException(
                "Integration private key missing"));

    String json = objectMapper.writeValueAsString(respondRequestDto);

    mockMvc
        .perform(post(BASE_URL + "/respond").contentType(MediaType.APPLICATION_JSON).content(json))
        .andExpect(status().isServiceUnavailable())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(
            jsonPath("$.type").value(AuthApiProblemCatalog.TYPE_INTEGRATION_SIGNING_UNAVAILABLE))
        .andExpect(jsonPath("$.title").value(AuthApiProblemCatalog.TITLE_SERVICE_UNAVAILABLE))
        .andExpect(
            jsonPath("$.detail")
                .value(AuthApiProblemCatalog.DETAIL_INTEGRATION_SIGNING_UNAVAILABLE));

    verify(authAttemptService, times(1)).respond(any(AuthAttemptRespondRequest.class), any());
  }

  @Test
  @DisplayName("POST /api/v1/auth-attempts/respond - not found → unified 409 (#844 Marc m1)")
  void respond_WhenNotFound_ShouldReturn409StateConflict() throws Exception {
    when(authAttemptMapper.toAuthAttemptRespondRequest(any(AuthAttemptRespondRequestDto.class)))
        .thenReturn(respondRequest);
    when(authAttemptService.respond(any(AuthAttemptRespondRequest.class), any()))
        .thenThrow(
            new AuthAttemptStateConflictException(
                "Cannot respond to authentication attempt: not found"));

    String json = objectMapper.writeValueAsString(respondRequestDto);

    mockMvc
        .perform(post(BASE_URL + "/respond").contentType(MediaType.APPLICATION_JSON).content(json))
        .andExpect(status().isConflict())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.type").value(AuthApiProblemCatalog.TYPE_AUTH_ATTEMPT_STATE_CONFLICT))
        .andExpect(jsonPath("$.title").value(AuthApiProblemCatalog.TITLE_CONFLICT))
        .andExpect(
            jsonPath("$.detail").value(AuthApiProblemCatalog.DETAIL_AUTH_ATTEMPT_STATE_CONFLICT));

    verify(authAttemptService, times(1)).respond(any(AuthAttemptRespondRequest.class), any());
  }

  @Test
  @DisplayName("POST /api/v1/auth-attempts/respond - Missing authAttemptId returns 400 not 500")
  void respond_WhenAuthAttemptIdMissing_ShouldReturn400() throws Exception {
    mockMvc
        .perform(
            post(BASE_URL + "/respond")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"authAttemptProofTokenSignedByDevice\":\"test-proof-token\",\"authAttemptAccepted\":true}"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.type").value(AuthApiProblemCatalog.TYPE_VALIDATION_FAILED))
        .andExpect(jsonPath("$.title").value(AuthApiProblemCatalog.TITLE_VALIDATION_FAILED))
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(jsonPath("$.path").value("/api/v1/auth-attempts/respond"));

    verify(authAttemptService, never()).respond(any(AuthAttemptRespondRequest.class), any());
  }

  @Test
  @DisplayName(
      "POST /api/v1/auth-attempts/respond - Missing authAttemptAccepted returns 400 not 500")
  void respond_WhenAcceptedMissing_ShouldReturn400() throws Exception {
    mockMvc
        .perform(
            post(BASE_URL + "/respond")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"authAttemptId\":456,\"authAttemptProofTokenSignedByDevice\":\"test-proof-token\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.type").value(AuthApiProblemCatalog.TYPE_VALIDATION_FAILED))
        .andExpect(jsonPath("$.title").value(AuthApiProblemCatalog.TITLE_VALIDATION_FAILED))
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(jsonPath("$.path").value("/api/v1/auth-attempts/respond"));

    verify(authAttemptService, never()).respond(any(AuthAttemptRespondRequest.class), any());
  }

  // ===== RESPOND AUDIT FOLLOWS THE RESULT (#1314) =====

  @Test
  @DisplayName("respond audit: APPROVED result is audited auth_attempt_approved / SUCCESS")
  void respondAudit_WhenApproved_ShouldLogApprovedSuccess() throws Exception {
    AuditLog row = respondAndCaptureAudit(true, AuthenticationResult.APPROVED);

    assertThat(row.getEventAction()).isEqualTo("auth_attempt_approved");
    assertThat(row.getEventStatus()).isEqualTo(EventStatus.SUCCESS);
    assertThat(row.getEventDetails()).isEqualTo("User approved authentication");
  }

  @Test
  @DisplayName("respond audit: DENIED result is audited auth_attempt_denied / SUCCESS")
  void respondAudit_WhenDenied_ShouldLogDeniedSuccess() throws Exception {
    AuditLog row = respondAndCaptureAudit(false, AuthenticationResult.DENIED);

    assertThat(row.getEventAction()).isEqualTo("auth_attempt_denied");
    assertThat(row.getEventStatus()).isEqualTo(EventStatus.SUCCESS);
    assertThat(row.getEventDetails()).isEqualTo("User denied authentication");
  }

  @Test
  @DisplayName(
      "respond audit: accept with a wrong challenge (FAILED) is audited"
          + " auth_attempt_challenge_failed / FAILURE, without the entered code")
  void respondAudit_WhenAcceptedButChallengeFailed_ShouldLogChallengeFailed() throws Exception {
    AuditLog row = respondAndCaptureAudit(true, AuthenticationResult.FAILED);

    assertThat(row.getEventAction()).isEqualTo("auth_attempt_challenge_failed");
    assertThat(row.getEventStatus()).isEqualTo(EventStatus.FAILURE);
    assertThat(row.getEventDetails())
        .isEqualTo("Challenge response missing or did not match")
        .doesNotContain(String.valueOf(respondRequestDto.authAttemptChallengeResponse()));
    assertThat(row.getErrorMessage()).isNull();
  }

  @Test
  @DisplayName(
      "respond audit: an unexpected result (EXPIRED) gets its own action, not the exception one")
  void respondAudit_WhenExpiredResult_ShouldLogUnexpectedResult() throws Exception {
    AuditLog row = respondAndCaptureAudit(true, AuthenticationResult.EXPIRED);

    assertThat(row.getEventAction()).isEqualTo("auth_attempt_respond_unexpected_result");
    assertThat(row.getEventStatus()).isEqualTo(EventStatus.FAILURE);
    assertThat(row.getEventDetails()).isEqualTo("Unexpected respond result: EXPIRED");
  }

  private AuditLog respondAndCaptureAudit(boolean accepted, AuthenticationResult result)
      throws Exception {
    AuthAttemptRespondRequestDto dto =
        new AuthAttemptRespondRequestDto(
            respondRequestDto.authAttemptId(),
            respondRequestDto.authAttemptProofTokenSignedByDevice(),
            respondRequestDto.authAttemptChallengeResponse(),
            accepted,
            null);
    respondRequest.setAuthAttemptAccepted(accepted);
    respondResponse.setResult(result);
    when(authAttemptMapper.toAuthAttemptRespondRequest(any(AuthAttemptRespondRequestDto.class)))
        .thenReturn(respondRequest);
    when(authAttemptService.respond(any(AuthAttemptRespondRequest.class), any()))
        .thenReturn(respondResponse);
    when(authAttemptMapper.toAuthAttemptRespondResponseDto(respondResponse))
        .thenReturn(respondResponseDto);

    mockMvc
        .perform(
            post(BASE_URL + "/respond")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(dto)))
        .andExpect(status().isOk());

    ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
    verify(auditLogService, times(1)).log(captor.capture());
    AuditLog row = captor.getValue();
    assertThat(row.getEventType()).isEqualTo(EventType.AUTH_ATTEMPT_RESPOND);
    return row;
  }
}
