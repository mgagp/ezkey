/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: RequestBodyLimitWiringWebMvcTest
 * Description: The 256 KiB body cap is wired in front of an Admin API controller.
 */

package org.ezkey.admin.controller;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.ezkey.admin.config.AdminCorsTestFilterBeans;
import org.ezkey.admin.config.SecurityConfig;
import org.ezkey.admin.config.TrustedProxyConfig;
import org.ezkey.admin.mapper.TenantMapper;
import org.ezkey.admin.security.AdminPrincipal;
import org.ezkey.admin.service.AdminProvisioningService;
import org.ezkey.admin.service.TenantService;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.audit.support.AuditEntityFkResolver;
import org.ezkey.exception.ValidationExceptionHandler;
import org.ezkey.integration.domain.entity.EzkeyAdmin.AdminType;
import org.ezkey.integration.domain.repository.EzkeyAdminRepository;
import org.ezkey.integration.domain.repository.TenantRepository;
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
 * Proves the scanned {@code RequestBodyLimitFilter} sits in front of {@code POST /api/v1/tenants}
 * (#1586 D3): one byte over 256 KiB is a 413 problem, a body just under the cap reaches the JSON
 * reader and bean validation.
 *
 * @since 2026
 */
@WebMvcTest(controllers = TenantController.class)
@Import({
  SecurityConfig.class,
  AdminCorsTestFilterBeans.class,
  TrustedProxyConfig.class,
  ValidationExceptionHandler.class
})
@DisplayName("Admin API request body cap wiring (#1586 D3)")
class RequestBodyLimitWiringWebMvcTest {

  private static final int CAP = 256 * 1024;

  @Autowired private MockMvc mockMvc;

  @MockitoBean private AdminProvisioningService provisioningService;
  @MockitoBean private TenantRepository tenantRepository;
  @MockitoBean private TenantService tenantService;
  @MockitoBean private TenantMapper tenantMapper;
  @MockitoBean private AuditLogService auditLogService;
  @MockitoBean private EzkeyAdminRepository adminRepository;
  @MockitoBean private AuditEntityFkResolver auditEntityFkResolver;

  private static RequestPostProcessor globalAdmin() {
    return authentication(
        new UsernamePasswordAuthenticationToken(
            new AdminPrincipal(1, AdminType.GLOBAL_ADMIN, null, null),
            null,
            List.of(new SimpleGrantedAuthority("ROLE_GLOBAL_ADMIN"))));
  }

  private static String paddedEmptyObject(int totalBytes) {
    return "{" + " ".repeat(totalBytes - 2) + "}";
  }

  @Test
  @DisplayName("256 KiB + 1 on POST /api/v1/tenants returns 413 problem+json")
  void oversizedBodyReturns413() throws Exception {
    mockMvc
        .perform(
            post("/api/v1/tenants")
                .contentType(MediaType.APPLICATION_JSON)
                .content(paddedEmptyObject(CAP + 1))
                .with(globalAdmin()))
        .andExpect(status().isPayloadTooLarge())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(
            jsonPath("$.type").value("https://ezkey.io/problems/resource/payload-too-large"));
    verifyNoInteractions(provisioningService);
  }

  @Test
  @DisplayName("a body just under the cap reaches bean validation")
  void bodyJustUnderCapIsNotRefusedByFilter() throws Exception {
    mockMvc
        .perform(
            post("/api/v1/tenants")
                .contentType(MediaType.APPLICATION_JSON)
                .content(paddedEmptyObject(CAP))
                .with(globalAdmin()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.type").value("https://ezkey.io/problems/admin/validation-failed"));
  }
}
