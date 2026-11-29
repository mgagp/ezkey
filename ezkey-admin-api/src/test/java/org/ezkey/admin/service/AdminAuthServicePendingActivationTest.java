/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AdminAuthServicePendingActivationTest
 * Description: Verifies passwordless login rejection for pending admin activation state.
 */

package org.ezkey.admin.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
import org.ezkey.integration.domain.entity.EzkeyAdmin;
import org.ezkey.integration.domain.entity.EzkeyAdmin.AdminLifecycleStatus;
import org.ezkey.integration.domain.entity.EzkeyAdmin.AdminType;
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
class AdminAuthServicePendingActivationTest {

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
  @DisplayName("authenticate returns indistinguishable pending response for activation state")
  void authenticateRejectsPendingActivationAdmin() {
    EzkeyAdmin admin = new EzkeyAdmin("pending.admin", AdminType.TENANT_ADMIN);
    admin.setActive(true);
    admin.setLifecycleStatus(AdminLifecycleStatus.PENDING_ACTIVATION);

    when(adminRepository.findByUsernameWithEnrollment("pending.admin"))
        .thenReturn(Optional.of(admin));

    AdminLoginResponseDto response =
        adminAuthService.authenticate(new AdminLoginRequestDto("pending.admin", false, true));

    assertFalse(response.success());
    assertEquals("pending", response.status());
    assertNotNull(response.authAttemptId());
    verify(adminRepository).findByUsernameWithEnrollment("pending.admin");
    verify(authAttemptTxHelper, never()).createAuthAttempt(org.mockito.ArgumentMatchers.any());
  }
}
