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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.persistence.EntityManager;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.ezkey.admin.config.AdminTokenRotationProperties;
import org.ezkey.admin.dto.request.AdminLoginRequestDto;
import org.ezkey.admin.dto.response.AdminLoginResponseDto;
import org.ezkey.authattempt.domain.repository.AuthAttemptRepository;
import org.ezkey.authattempt.service.AuthAttemptService;
import org.ezkey.integration.domain.entity.EzkeyAdmin;
import org.ezkey.integration.domain.entity.EzkeyAdmin.AdminLifecycleStatus;
import org.ezkey.integration.domain.entity.EzkeyAdmin.AdminType;
import org.ezkey.integration.domain.repository.AdminTokenRepository;
import org.ezkey.integration.domain.repository.EzkeyAdminRepository;
import org.ezkey.service.EntityEligibilityService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;

@ExtendWith(MockitoExtension.class)
class AdminAuthServicePendingActivationTest {

  @Mock private EzkeyAdminRepository adminRepository;
  @Mock private AdminTokenRepository tokenRepository;
  @Mock private AdminTokenRotationProperties rotationProperties;
  @Mock private AuthAttemptService authAttemptService;
  @Mock private AuthAttemptRepository authAttemptRepository;
  @Mock private AdminAuthAttemptTxHelper authAttemptTxHelper;
  @Mock private EntityEligibilityService eligibilityService;
  @Mock private EntityManager entityManager;
  @Mock private AdminLoginDecoy loginDecoy;

  @Mock private PlatformTransactionManager transactionManager;

  @Spy
  private org.ezkey.config.HttpRequestBudgetProperties requestBudget =
      new org.ezkey.config.HttpRequestBudgetProperties();

  @InjectMocks private AdminAuthService adminAuthService;

  @Test
  @DisplayName("authenticate returns indistinguishable pending response for activation state")
  void authenticateRejectsPendingActivationAdmin() {
    EzkeyAdmin admin = new EzkeyAdmin("pending.admin", AdminType.TENANT_ADMIN);
    admin.setActive(true);
    admin.setLifecycleStatus(AdminLifecycleStatus.PENDING_ACTIVATION);

    when(adminRepository.findByUsernameWithEnrollment("pending.admin"))
        .thenReturn(Optional.of(admin));
    when(loginDecoy.issue("pending.admin"))
        .thenReturn(
            new AdminLoginDecoy.Issued(
                77, 42, OffsetDateTime.now().plusSeconds(120), "decoy-secret"));

    AdminLoginResponseDto response =
        adminAuthService.authenticate(new AdminLoginRequestDto("pending.admin"));

    assertFalse(response.success());
    assertEquals("pending", response.status());
    assertEquals(Integer.valueOf(77), response.authAttemptId());
    verify(adminRepository).findByUsernameWithEnrollment("pending.admin");
    verify(authAttemptTxHelper, never()).createAuthAttempt(org.mockito.ArgumentMatchers.any());
  }
}
