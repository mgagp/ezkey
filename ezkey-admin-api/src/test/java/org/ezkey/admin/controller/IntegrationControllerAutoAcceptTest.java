/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.admin.controller;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import org.ezkey.admin.security.AccessControlService;
import org.ezkey.admin.security.AdminPrincipal;
import org.ezkey.admin.service.EnrollmentRevocationService;
import org.ezkey.audit.domain.EventStatus;
import org.ezkey.audit.domain.EventType;
import org.ezkey.audit.domain.entity.AuditLog;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.exception.ResourceNotFoundException;
import org.ezkey.integration.domain.entity.EzkeyAdmin;
import org.ezkey.integration.domain.entity.EzkeyAdmin.AdminType;
import org.ezkey.integration.domain.entity.Integration;
import org.ezkey.integration.domain.entity.Tenant;
import org.ezkey.integration.domain.repository.EzkeyAdminRepository;
import org.ezkey.integration.dto.IntegrationAutoAcceptRequestDto;
import org.ezkey.integration.exception.SystemIntegrationAutoAcceptException;
import org.ezkey.integration.mapper.IntegrationControllerMapper;
import org.ezkey.integration.service.IntegrationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/** The auto-accept switch of an integration (#1892): scope, audit on change only, system guard. */
@ExtendWith(MockitoExtension.class)
@DisplayName("IntegrationController auto-accept switch (#1892)")
class IntegrationControllerAutoAcceptTest {

  @Mock private IntegrationService integrationService;
  @Mock private IntegrationControllerMapper integrationControllerMapper;
  @Mock private EzkeyAdminRepository adminRepository;
  @Mock private AccessControlService accessControlService;
  @Mock private AuditLogService auditLogService;
  @Mock private EnrollmentRevocationService enrollmentRevocationService;

  private IntegrationController controller;

  @BeforeEach
  void setUp() {
    controller =
        new IntegrationController(
            integrationService,
            integrationControllerMapper,
            adminRepository,
            accessControlService,
            auditLogService,
            enrollmentRevocationService);
  }

  @AfterEach
  void tearDown() {
    SecurityContextHolder.clearContext();
  }

  @Test
  @DisplayName("a change is audited once, with the old and the new value")
  void change_isAudited() {
    EzkeyAdmin admin = tenantAdmin(42);
    authenticateAs(admin);
    Integration before = integration(5, 42, false);
    Integration after = integration(5, 42, true);
    when(integrationService.getById(5)).thenReturn(Optional.of(before));
    when(integrationService.setAutoAcceptEnabled(5, true))
        .thenReturn(new IntegrationService.AutoAcceptChange(after, false));

    controller.setAutoAccept(
        5, new IntegrationAutoAcceptRequestDto(true), new MockHttpServletRequest());

    verify(auditLogService)
        .log(
            argThat((AuditLog log) ->
                log.getEventType() == EventType.INTEGRATION_UPDATED
                    && "integration_auto_accept_changed".equals(log.getEventAction())
                    && log.getEventStatus() == EventStatus.SUCCESS
                    && log.getEventDetails().contains("\"auto_accept_enabled_old\":false")
                    && log.getEventDetails().contains("\"auto_accept_enabled_new\":true")));
  }

  @Test
  @DisplayName("setting the current value again writes no audit row")
  void unchanged_isNotAudited() {
    authenticateAs(tenantAdmin(42));
    Integration same = integration(5, 42, true);
    when(integrationService.getById(5)).thenReturn(Optional.of(same));
    when(integrationService.setAutoAcceptEnabled(5, true))
        .thenReturn(new IntegrationService.AutoAcceptChange(same, true));

    controller.setAutoAccept(
        5, new IntegrationAutoAcceptRequestDto(true), new MockHttpServletRequest());

    verify(auditLogService, never()).log(any());
  }

  @Test
  @DisplayName("a Tenant Admin of another tenant gets 404 and nothing changes")
  void crossTenant_isNotFound() {
    authenticateAs(tenantAdmin(42));
    when(integrationService.getById(5)).thenReturn(Optional.of(integration(5, 99, false)));

    assertThrows(
        ResourceNotFoundException.class,
        () ->
            controller.setAutoAccept(
                5, new IntegrationAutoAcceptRequestDto(true), new MockHttpServletRequest()));

    verify(integrationService, never()).setAutoAcceptEnabled(any(), any(Boolean.class));
    verify(auditLogService, never()).log(any());
  }

  @Test
  @DisplayName("an integration with no tenant is a 404 for a Tenant Admin, not a 500")
  void noTenant_isNotFoundForTenantAdmin() {
    authenticateAs(tenantAdmin(42));
    Integration orphan = new Integration();
    orphan.setId(5);
    when(integrationService.getById(5)).thenReturn(Optional.of(orphan));

    assertThrows(
        ResourceNotFoundException.class,
        () ->
            controller.setAutoAccept(
                5, new IntegrationAutoAcceptRequestDto(true), new MockHttpServletRequest()));
  }

  @Test
  @DisplayName("the system integration refuses, and the refused attempt is audited as a failure")
  void systemIntegration_refuses() {
    authenticateAs(globalAdmin());
    when(integrationService.getById(1)).thenReturn(Optional.of(integration(1, 1, false)));
    when(integrationService.setAutoAcceptEnabled(1, true))
        .thenThrow(new SystemIntegrationAutoAcceptException("system integration"));

    assertThrows(
        SystemIntegrationAutoAcceptException.class,
        () ->
            controller.setAutoAccept(
                1, new IntegrationAutoAcceptRequestDto(true), new MockHttpServletRequest()));

    verify(auditLogService)
        .log(
            argThat((AuditLog log) ->
                log.getEventType() == EventType.INTEGRATION_UPDATED
                    && "integration_auto_accept_refused".equals(log.getEventAction())
                    && log.getEventStatus() == EventStatus.FAILURE
                    && log.getEventDetails().contains("\"auto_accept_enabled_requested\":true")));
  }

  private static Integration integration(int id, int tenantId, boolean enabled) {
    Tenant tenant = new Tenant("T" + tenantId, "t" + tenantId);
    tenant.setTenantId(tenantId);
    Integration integration = new Integration();
    integration.setId(id);
    integration.setTenant(tenant);
    integration.setAutoAcceptEnabled(enabled);
    return integration;
  }

  private static EzkeyAdmin tenantAdmin(int tenantId) {
    Tenant tenant = new Tenant("Acme", "acme");
    tenant.setTenantId(tenantId);
    EzkeyAdmin admin = new EzkeyAdmin();
    admin.setAdminId(7);
    admin.setAdminType(AdminType.TENANT_ADMIN);
    admin.setTenant(tenant);
    return admin;
  }

  private static EzkeyAdmin globalAdmin() {
    EzkeyAdmin admin = new EzkeyAdmin();
    admin.setAdminId(1);
    admin.setAdminType(AdminType.GLOBAL_ADMIN);
    return admin;
  }

  private void authenticateAs(EzkeyAdmin admin) {
    when(adminRepository.findById(admin.getAdminId())).thenReturn(Optional.of(admin));
    Integer tenantId = admin.getTenant() != null ? admin.getTenant().getTenantId() : null;
    AdminPrincipal principal =
        new AdminPrincipal(admin.getAdminId(), admin.getAdminType(), tenantId, null);
    SecurityContextHolder.getContext()
        .setAuthentication(
            new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
  }
}
