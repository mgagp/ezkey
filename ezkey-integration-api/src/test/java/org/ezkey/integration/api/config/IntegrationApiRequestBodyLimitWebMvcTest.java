/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: IntegrationApiRequestBodyLimitWebMvcTest
 * Description: The 256 KiB body cap is wired in front of auth attempt creation.
 */

package org.ezkey.integration.api.config;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.ezkey.audit.integrity.AuditChainHeartbeatGuardService;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.audit.support.AuditEntityFkResolver;
import org.ezkey.authattempt.mapper.AuthAttemptIntegrationApiMapper;
import org.ezkey.authattempt.service.AuthAttemptService;
import org.ezkey.enrollment.domain.repository.EnrollmentRepository;
import org.ezkey.integration.api.controller.IntegrationApiAuthAttemptController;
import org.ezkey.integration.api.security.RateLimitService;
import org.ezkey.integration.domain.repository.IntegrationRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
 * Proves the scanned {@code RequestBodyLimitFilter} sits in front of {@code POST
 * /api/v1/auth-attempts} (#1586 D3): one byte over 256 KiB is a 413 problem, a body just under the
 * cap reaches the JSON reader and bean validation.
 *
 * @since 2026
 */
@WebMvcTest(controllers = IntegrationApiAuthAttemptController.class)
@Import({IntegrationApiSecurityConfig.class, IntegrationApiTestFilterBeans.class})
@DisplayName("Integration API request body cap wiring (#1586 D3)")
class IntegrationApiRequestBodyLimitWebMvcTest {

  private static final int CAP = 256 * 1024;

  @Autowired private MockMvc mockMvc;

  @MockitoBean private org.ezkey.authattempt.service.AuthAttemptCapAlert authAttemptCapAlert;
  @MockitoBean private org.ezkey.config.HttpRequestBudgetProperties requestBudget;
  @MockitoBean private AuthAttemptService authAttemptService;
  @MockitoBean private org.ezkey.authattempt.service.AuthAttemptQrService authAttemptQrService;
  @MockitoBean private AuthAttemptIntegrationApiMapper authAttemptMapper;
  @MockitoBean private AuditLogService auditLogService;
  @MockitoBean private RateLimitService rateLimitService;
  @MockitoBean private EnrollmentRepository enrollmentRepository;
  @MockitoBean private IntegrationRepository integrationRepository;
  @MockitoBean private AuditEntityFkResolver auditEntityFkResolver;
  @MockitoBean private AuditChainHeartbeatGuardService auditChainHeartbeatGuardService;
  @MockitoBean private ApiKeyRateLimitProperties rateLimitProperties;

  private static RequestPostProcessor apiKey() {
    return authentication(
        new UsernamePasswordAuthenticationToken(
            7, null, List.of(new SimpleGrantedAuthority("ROLE_API_KEY"))));
  }

  private static String paddedEmptyObject(int totalBytes) {
    return "{" + " ".repeat(totalBytes - 2) + "}";
  }

  @Test
  @DisplayName("256 KiB + 1 on POST /api/v1/auth-attempts returns 413 problem+json")
  void oversizedBodyReturns413() throws Exception {
    mockMvc
        .perform(
            post("/api/v1/auth-attempts")
                .contentType(MediaType.APPLICATION_JSON)
                .content(paddedEmptyObject(CAP + 1))
                .with(apiKey()))
        .andExpect(status().isPayloadTooLarge())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(
            jsonPath("$.type").value("https://ezkey.io/problems/resource/payload-too-large"));
    verifyNoInteractions(authAttemptService, rateLimitService);
  }

  /** A body of {@code totalBytes} whose only fault is a ttlSeconds under its minimum. */
  private static String paddedInvalidObject(int totalBytes) {
    String head = "{\"ttlSeconds\":1";
    return head + " ".repeat(totalBytes - head.length() - 1) + "}";
  }

  @Test
  @DisplayName("a body just under the cap reaches the JSON reader and bean validation")
  void bodyJustUnderCapIsNotRefusedByFilter() throws Exception {
    mockMvc
        .perform(
            post("/api/v1/auth-attempts")
                .contentType(MediaType.APPLICATION_JSON)
                .content(paddedInvalidObject(CAP))
                .with(apiKey()))
        .andExpect(status().isBadRequest())
        .andExpect(
            jsonPath("$.type").value("https://ezkey.io/problems/validation/request-invalid"));
  }
}
