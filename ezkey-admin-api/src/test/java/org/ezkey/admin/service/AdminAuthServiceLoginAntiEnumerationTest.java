/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AdminAuthServiceLoginAntiEnumerationTest
 * Description: Verifies pre-authentication login failures use a generic HTTP 401 message (SEC-006).
 */

package org.ezkey.admin.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import org.ezkey.admin.config.AdminTokenRotationProperties;
import org.ezkey.admin.dto.request.AdminLoginRequestDto;
import org.ezkey.admin.dto.response.AdminLoginResponseDto;
import org.ezkey.authattempt.domain.repository.AuthAttemptRepository;
import org.ezkey.authattempt.service.AuthAttemptService;
import org.ezkey.config.EzkeyCoreProperties;
import org.ezkey.enrollment.domain.entity.Enrollment;
import org.ezkey.integration.domain.entity.EzkeyAdmin;
import org.ezkey.integration.domain.entity.EzkeyAdmin.AdminType;
import org.ezkey.integration.domain.entity.Tenant;
import org.ezkey.integration.domain.repository.AdminTokenRepository;
import org.ezkey.integration.domain.repository.EzkeyAdminRepository;
import org.ezkey.integration.domain.repository.TenantRepository;
import org.ezkey.service.EntityEligibilityService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AdminAuthServiceLoginAntiEnumerationTest {

  @Mock private EzkeyAdminRepository adminRepository;
  @Mock private AdminTokenRepository tokenRepository;
  @Mock private AdminTokenRotationProperties rotationProperties;
  @Mock private AuthAttemptService authAttemptService;
  @Mock private AuthAttemptRepository authAttemptRepository;
  @Mock private AdminAuthAttemptTxHelper authAttemptTxHelper;
  @Mock private EntityEligibilityService eligibilityService;
  @Mock private TenantRepository tenantRepository;
  @Mock private EzkeyCoreProperties coreProperties;
  @Mock private EzkeyCoreProperties.AuthAttempt authAttemptProperties;

  @InjectMocks private AdminAuthService adminAuthService;

  @org.junit.jupiter.api.BeforeEach
  void configureCoreProperties() {
    when(coreProperties.getAuthAttempt()).thenReturn(authAttemptProperties);
    when(authAttemptProperties.getTtlSeconds()).thenReturn(120);
  }

  @Test
  @DisplayName("authenticate returns indistinguishable pending response for unknown username")
  void authenticateRejectsUnknownUsernameWithGenericMessage() {
    when(adminRepository.findByUsernameWithEnrollment("ghost")).thenReturn(Optional.empty());

    AdminLoginResponseDto response =
        adminAuthService.authenticate(new AdminLoginRequestDto("ghost", false, true));

    assertFalse(response.success());
    assertEquals("pending", response.status());
    assertNotNull(response.authAttemptId());
    assertNotNull(response.waiterSecret());
    assertNull(response.username());
    assertNull(response.adminType());
    verify(authAttemptTxHelper, never()).createAuthAttempt(org.mockito.ArgumentMatchers.any());
  }

  @Test
  @DisplayName("authenticate returns indistinguishable pending response for deactivated account")
  void authenticateRejectsInactiveAccountWithGenericMessage() {
    EzkeyAdmin admin = activeAdmin("inactive.admin");
    admin.setActive(false);
    when(adminRepository.findByUsernameWithEnrollment("inactive.admin"))
        .thenReturn(Optional.of(admin));

    AdminLoginResponseDto response =
        adminAuthService.authenticate(new AdminLoginRequestDto("inactive.admin", false, true));

    assertFalse(response.success());
    assertEquals("pending", response.status());
    assertNotNull(response.authAttemptId());
    assertNull(response.username());
    verify(authAttemptTxHelper, never()).createAuthAttempt(org.mockito.ArgumentMatchers.any());
  }

  @Test
  @DisplayName("authenticate returns indistinguishable pending response for inactive tenant")
  void authenticateRejectsInactiveTenantWithGenericMessage() {
    EzkeyAdmin admin = activeAdmin("tenant.blocked");
    Tenant tenant = new Tenant();
    tenant.setActive(false);
    admin.setTenant(tenant);
    when(adminRepository.findByUsernameWithEnrollment("tenant.blocked"))
        .thenReturn(Optional.of(admin));

    AdminLoginResponseDto response =
        adminAuthService.authenticate(new AdminLoginRequestDto("tenant.blocked", false, true));

    assertFalse(response.success());
    assertEquals("pending", response.status());
    assertNotNull(response.authAttemptId());
    verify(authAttemptTxHelper, never()).createAuthAttempt(org.mockito.ArgumentMatchers.any());
  }

  @Test
  @DisplayName("authenticate returns indistinguishable pending response without enrollment")
  void authenticateRejectsMissingEnrollmentWithGenericMessage() {
    EzkeyAdmin admin = activeAdmin("no.device");
    admin.setEnrollment(null);
    when(adminRepository.findByUsernameWithEnrollment("no.device")).thenReturn(Optional.of(admin));

    AdminLoginResponseDto response =
        adminAuthService.authenticate(new AdminLoginRequestDto("no.device", false, true));

    assertFalse(response.success());
    assertEquals("pending", response.status());
    assertNotNull(response.authAttemptId());
    verify(authAttemptTxHelper, never()).createAuthAttempt(org.mockito.ArgumentMatchers.any());
  }

  @Test
  @DisplayName("authenticate returns indistinguishable pending response for unbound enrollment")
  void authenticateRejectsUnboundEnrollmentWithGenericMessage() {
    EzkeyAdmin admin = activeAdmin("unbound.device");
    Enrollment enrollment = new Enrollment();
    enrollment.setDevicePublicKey(null);
    admin.setEnrollment(enrollment);
    when(adminRepository.findByUsernameWithEnrollment("unbound.device"))
        .thenReturn(Optional.of(admin));

    AdminLoginResponseDto response =
        adminAuthService.authenticate(new AdminLoginRequestDto("unbound.device", false, true));

    assertFalse(response.success());
    assertEquals("pending", response.status());
    assertNotNull(response.authAttemptId());
    verify(authAttemptTxHelper, never()).createAuthAttempt(org.mockito.ArgumentMatchers.any());
  }

  private static EzkeyAdmin activeAdmin(String username) {
    EzkeyAdmin admin = new EzkeyAdmin(username, AdminType.TENANT_ADMIN);
    admin.setActive(true);
    Enrollment enrollment = new Enrollment();
    enrollment.setDevicePublicKey("device-public-key");
    admin.setEnrollment(enrollment);
    return admin;
  }
}
