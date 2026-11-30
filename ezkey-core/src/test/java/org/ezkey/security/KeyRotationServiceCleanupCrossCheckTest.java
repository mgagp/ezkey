/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: KeyRotationServiceCleanupCrossCheckTest
 * Description: cleanupOldKeys disables a DRAINED key only when the ciphertext cross-check agrees.
 */

package org.ezkey.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.util.List;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.config.TinkProperties;
import org.ezkey.security.domain.entity.EncryptionKey;
import org.ezkey.security.domain.entity.EncryptionKey.KeyStatus;
import org.ezkey.security.domain.repository.EncryptionKeyRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Unit tests for the #1551 fail-closed step in {@link KeyRotationService#cleanupOldKeys()}.
 *
 * @since 2026
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("KeyRotationService cleanup: ciphertext cross-check before disable (#1551)")
class KeyRotationServiceCleanupCrossCheckTest {

  private static final long OLD_KEY_ID = 1111111111L;

  @Mock private KeyManagementOperations keyManagementOperations;
  @Mock private EncryptionKeyRepository keyRepository;
  @Mock private AuditLogService auditLogService;
  @Mock private EncryptionKeyMigrationScopeService migrationScopeService;
  @Mock private KeyUsageVerificationService keyUsageVerificationService;
  @Mock private KeyRetirementCrossCheckService retirementCrossCheck;
  @Mock private PlatformTransactionManager transactionManager;

  private KeyRotationService service;
  private EncryptionKey oldKey;

  @BeforeEach
  void setUp() {
    TinkProperties properties = new TinkProperties();
    properties.getRotation().setAutoDisableDays(30);
    service =
        new KeyRotationService(
            keyManagementOperations,
            keyRepository,
            properties,
            auditLogService,
            migrationScopeService,
            keyUsageVerificationService,
            retirementCrossCheck,
            transactionManager);
    oldKey = new EncryptionKey();
    oldKey.setKeyId(OLD_KEY_ID);
    oldKey.setKeyStatus(KeyStatus.ENABLED);
    oldKey.setIntroducedAt(OffsetDateTime.now().minusDays(400));
    when(keyRepository.findKeysEligibleForDisable(any())).thenReturn(List.of(oldKey));
    when(keyUsageVerificationService.computeSnapshot(oldKey))
        .thenReturn(
            new KeyUsageVerificationService.KeyUsageSnapshot(
                KeyUsageVerificationService.LIFECYCLE_DRAINED,
                0L,
                0,
                OffsetDateTime.now(),
                KeyUsageVerificationService.VERIFICATION_VERIFIED_ZERO,
                true,
                false,
                null));
  }

  @Test
  @DisplayName("DRAINED by key-id columns but a ciphertext still names the key: not disabled")
  void drainedKeyStillNamedByCiphertext_isNotDisabled() {
    when(retirementCrossCheck.allowsDisable(OLD_KEY_ID)).thenReturn(false);

    service.cleanupOldKeys();

    assertThat(oldKey.getKeyStatus()).isEqualTo(KeyStatus.ENABLED);
    verify(keyRepository, never()).save(any());
    verify(auditLogService, never()).log(any());
  }

  @Test
  @DisplayName("DRAINED and the cross-check is clean: disabled as before")
  void drainedKeyWithCleanCrossCheck_isDisabled() {
    when(retirementCrossCheck.allowsDisable(OLD_KEY_ID)).thenReturn(true);

    service.cleanupOldKeys();

    assertThat(oldKey.getKeyStatus()).isEqualTo(KeyStatus.DISABLED);
    verify(keyRepository).save(oldKey);
  }
}
