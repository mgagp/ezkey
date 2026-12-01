/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AdminPageSizeLimitWebMvcTest
 * Description: Admin API page-size contract on a real paginated controller.
 */

package org.ezkey.admin.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Page-size contract on {@code GET /api/v1/tenants} (#1586 E3): up to 100 rows are served, more is
 * a 400 {@code page-size-exceeded} with {@code parameters}, and an omitted size keeps the default
 * of 20. Zero and negative sizes are characterized as they behave today.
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
@DisplayName("Admin API page-size contract (#1586 E3)")
class AdminPageSizeLimitWebMvcTest {

  private static final String PAGE_SIZE_EXCEEDED =
      "https://ezkey.io/problems/admin/page-size-exceeded";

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

  private static MockHttpServletRequestBuilder listTenants() {
    return get("/api/v1/tenants").with(globalAdmin());
  }

  @BeforeEach
  @SuppressWarnings("unchecked")
  void emptyPage() {
    when(tenantRepository.findAll(any(Specification.class), any(Pageable.class)))
        .thenReturn(Page.empty());
  }

  @SuppressWarnings("unchecked")
  private Pageable servedPageable() {
    ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
    verify(tenantRepository).findAll(any(Specification.class), pageable.capture());
    return pageable.getValue();
  }

  @ParameterizedTest(name = "size={0} is served")
  @ValueSource(ints = {20, 100})
  @DisplayName("size 20 and 100 return 200 with that page size")
  void sizeUpToMaximumIsServed(int size) throws Exception {
    mockMvc.perform(listTenants().param("size", String.valueOf(size))).andExpect(status().isOk());

    assertEquals(size, servedPageable().getPageSize());
  }

  @ParameterizedTest(name = "size={0} is refused")
  @CsvSource({"101", "100000", "99999999999999999999"})
  @DisplayName("size above 100 returns 400 page-size-exceeded with parameters")
  void sizeAboveMaximumIsRefused(String size) throws Exception {
    mockMvc
        .perform(listTenants().param("size", size))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(PAGE_SIZE_EXCEEDED))
        .andExpect(jsonPath("$.parameters.maximum").value(100))
        .andExpect(jsonPath("$.parameters.requested").value(new java.math.BigInteger(size)));
    verifyNoInteractions(tenantRepository);
  }

  @Test
  @DisplayName("omitted size keeps the default of 20")
  void omittedSizeUsesDefault() throws Exception {
    mockMvc.perform(listTenants()).andExpect(status().isOk());

    assertEquals(20, servedPageable().getPageSize());
  }

  @ParameterizedTest(name = "size={0} falls back to the default")
  @ValueSource(strings = {"0", "-1", "abc"})
  @DisplayName("zero, negative or non-numeric size keeps today's fallback to the default")
  void zeroNegativeOrNonNumericSizeFallsBackToDefault(String size) throws Exception {
    mockMvc.perform(listTenants().param("size", size)).andExpect(status().isOk());

    assertEquals(20, servedPageable().getPageSize());
  }
}
