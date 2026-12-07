/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AuthApiRequestBodyLimitWebMvcTest
 * Description: The 256 KiB body cap is wired in front of the mobile pending endpoint.
 */

package org.ezkey.auth.controller;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.ezkey.audit.integrity.AuditChainHeartbeatGuardService;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.auth.config.SecurityConfig;
import org.ezkey.auth.config.TrustedProxyConfig;
import org.ezkey.authattempt.domain.repository.AuthAttemptRepository;
import org.ezkey.authattempt.mapper.AuthAttemptAuthApiMapper;
import org.ezkey.authattempt.service.AuthAttemptService;
import org.ezkey.enrollment.domain.repository.EnrollmentRepository;
import org.ezkey.exception.GlobalExceptionHandler;
import org.ezkey.integration.domain.repository.EzkeyAdminRepository;
import org.ezkey.integration.domain.repository.IntegrationRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Proves the scanned {@code RequestBodyLimitFilter} sits in front of {@code POST
 * /api/v1/auth-attempts/pending} (#1586 D3): one byte over 256 KiB is a 413 problem, a body just
 * under the cap is deserialized and reaches the controller.
 *
 * @since 2026
 */
@WebMvcTest(controllers = AuthAttemptController.class)
@Import({SecurityConfig.class, TrustedProxyConfig.class, GlobalExceptionHandler.class})
@DisplayName("Auth API request body cap wiring (#1586 D3)")
class AuthApiRequestBodyLimitWebMvcTest {

  private static final int CAP = 256 * 1024;

  @Autowired private MockMvc mockMvc;

  @MockitoBean private AuthAttemptService authAttemptService;
  @MockitoBean private AuthAttemptAuthApiMapper authAttemptMapper;
  @MockitoBean private AuditLogService auditLogService;
  @MockitoBean private AuditChainHeartbeatGuardService auditChainHeartbeatGuardService;
  @MockitoBean private AuthAttemptRepository authAttemptRepository;
  @MockitoBean private EnrollmentRepository enrollmentRepository;
  @MockitoBean private IntegrationRepository integrationRepository;
  @MockitoBean private EzkeyAdminRepository adminRepository;

  /** A body that passes request validation (the code is required) and is padded to the size. */
  private static String paddedValidObject(int totalBytes) {
    String head = "{\"authAttemptChallengeResponse\":42";
    return head + " ".repeat(totalBytes - head.length() - 1) + "}";
  }

  private static String paddedEmptyObject(int totalBytes) {
    return "{" + " ".repeat(totalBytes - 2) + "}";
  }

  @Test
  @DisplayName("256 KiB + 1 on POST /api/v1/auth-attempts/pending returns 413 problem+json")
  void oversizedBodyReturns413() throws Exception {
    mockMvc
        .perform(
            post("/api/v1/auth-attempts/pending")
                .contentType(MediaType.APPLICATION_JSON)
                .content(paddedEmptyObject(CAP + 1)))
        .andExpect(status().isPayloadTooLarge())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(
            jsonPath("$.type").value("https://ezkey.io/problems/resource/payload-too-large"));
    verifyNoInteractions(authAttemptService);
  }

  @Test
  @DisplayName("a body just under the cap reaches the controller")
  void bodyJustUnderCapIsNotRefusedByFilter() throws Exception {
    int status =
        mockMvc
            .perform(
                post("/api/v1/auth-attempts/pending")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(paddedValidObject(CAP)))
            .andReturn()
            .getResponse()
            .getStatus();

    assertNotEquals(413, status);
    verify(authAttemptMapper).toAuthAttemptPendingRequest(any());
  }
}
