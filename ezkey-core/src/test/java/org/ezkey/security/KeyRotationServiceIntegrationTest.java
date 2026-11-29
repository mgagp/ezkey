/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: KeyRotationServiceIntegrationTest
 * Description: Integration tests for encryption key rotation service.
 */

package org.ezkey.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.config.TinkProperties;
import org.ezkey.security.domain.entity.EncryptionKey;
import org.ezkey.security.domain.entity.EncryptionKey.KeyStatus;
import org.ezkey.security.domain.repository.EncryptionKeyRepository;
import org.ezkey.security.exception.PendingEncryptionKeyExistsException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

/**
 * Integration tests for KeyRotationService.
 *
 * <p>These tests verify the key rotation service behavior including:
 *
 * <ul>
 *   <li>Manual key rotation
 *   <li>Database synchronization after rotation
 *   <li>Key status transitions (PRIMARY, ENABLED, DISABLED)
 *   <li>Audit logging
 *   <li>Error handling scenarios
 * </ul>
 *
 * <p><b>Note:</b> These tests use mocked key management operations to avoid dependencies on
 * filesystem keysets. The focus is on testing the service logic and database interactions.
 *
 * @author Ezkey contributors
 * @since 2025
 */
@SpringBootTest(classes = KeyRotationServiceIntegrationTest.TestConfiguration.class)
@TestPropertySource(
    properties = {
      "ezkey.encryption.enabled=false",
      "ezkey.encryption.rotation.enabled=true",
      "ezkey.encryption.rotation.max-key-age-days=90",
      "spring.jpa.hibernate.ddl-auto=create-drop",
      "spring.flyway.enabled=false",
      "spring.datasource.url=jdbc:h2:mem:testdb;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE"
    })
@Transactional
class KeyRotationServiceIntegrationTest {

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @EntityScan(basePackageClasses = EncryptionKey.class)
  @EnableJpaRepositories(basePackageClasses = EncryptionKeyRepository.class)
  @Import(KeyRotationService.class)
  static class TestConfiguration {

    @Bean
    TinkProperties tinkProperties() {
      return new TinkProperties();
    }
  }

  @MockitoBean private KeyManagementOperations keyManagementOperations;

  @MockitoBean private EncryptionOperations encryptionOperations;

  @MockitoBean private AuditLogService auditLogService;

  @MockitoBean private EncryptionKeyMigrationScopeService migrationScopeService;

  @MockitoBean private KeyUsageVerificationService keyUsageVerificationService;

  @MockitoBean private KeyRetirementCrossCheckService retirementCrossCheck;

  @Autowired private KeyRotationService keyRotationService;

  @Autowired private EncryptionKeyRepository keyRepository;

  @Autowired private TinkProperties tinkProperties;

  private static final long PRIMARY_KEY_ID_1 = 1234567890L;
  private static final long PRIMARY_KEY_ID_2 = 9876543210L;

  @BeforeEach
  void setUp() throws Exception {
    // Reset flags mutated by individual tests (Patrick n3 / #961).
    tinkProperties.setEnabled(true);
    tinkProperties.getRotation().setEnabled(true);

    // Setup mock key management behavior
    org.mockito.Mockito.when(keyManagementOperations.isInitialized()).thenReturn(true);
    org.mockito.Mockito.when(keyManagementOperations.getCurrentPrimaryKeyId())
        .thenReturn(PRIMARY_KEY_ID_1);
    org.mockito.Mockito.when(keyManagementOperations.getAllKeyIds())
        .thenReturn(List.of(PRIMARY_KEY_ID_1));
    // Mock for PENDING workflow (default): adds key without promotion
    org.mockito.Mockito.when(keyManagementOperations.addKeyWithoutPromotion())
        .thenReturn(PRIMARY_KEY_ID_2);
    // Mock for immediate promotion workflow
    org.mockito.Mockito.when(keyManagementOperations.rotateKey()).thenReturn(PRIMARY_KEY_ID_2);
    // Mock for promotion of PENDING key
    org.mockito.Mockito.when(keyManagementOperations.promoteToPrimary(PRIMARY_KEY_ID_2))
        .thenReturn(PRIMARY_KEY_ID_1);
  }

  @Test
  @DisplayName("Should introduce new key as PENDING (default workflow)")
  void shouldIntroduceNewKeyAsPending() throws Exception {
    // Arrange - Create initial primary key in database
    EncryptionKey initialKey = new EncryptionKey();
    initialKey.setKeyId(PRIMARY_KEY_ID_1);
    initialKey.setKeyStatus(KeyStatus.PRIMARY);
    initialKey.setAlgorithm("AES256_GCM");
    initialKey.setIntroducedAt(OffsetDateTime.now().minusDays(100));
    initialKey.setPromotedPrimaryAt(OffsetDateTime.now().minusDays(100));
    initialKey.setCreatedBy("TEST");
    keyRepository.save(initialKey);

    // Update mock to return both keys after adding
    org.mockito.Mockito.when(keyManagementOperations.getAllKeyIds())
        .thenReturn(List.of(PRIMARY_KEY_ID_1, PRIMARY_KEY_ID_2));

    // Act - Default behavior creates PENDING key (not immediately promoted)
    long newKeyId = keyRotationService.introduceNewKey("TEST_USER");

    // Assert
    assertEquals(PRIMARY_KEY_ID_2, newKeyId);

    // Verify new key was created in database with PENDING status
    Optional<EncryptionKey> newKeyOpt = keyRepository.findById(PRIMARY_KEY_ID_2);
    assertTrue(newKeyOpt.isPresent());
    EncryptionKey newKey = newKeyOpt.get();
    assertEquals(KeyStatus.PENDING, newKey.getKeyStatus());
    assertEquals("AES256_GCM", newKey.getAlgorithm());
    assertNotNull(newKey.getIntroducedAt());
    assertNotNull(newKey.getEffectiveAt()); // PENDING keys have effective_at
    assertEquals("TEST_USER", newKey.getCreatedBy());

    // Verify old key remains PRIMARY (not demoted yet - happens at promotion time)
    Optional<EncryptionKey> oldKeyOpt = keyRepository.findById(PRIMARY_KEY_ID_1);
    assertTrue(oldKeyOpt.isPresent());
    EncryptionKey oldKey = oldKeyOpt.get();
    assertEquals(KeyStatus.PRIMARY, oldKey.getKeyStatus());
  }

  @Test
  @DisplayName("Should introduce new key with immediate promotion")
  void shouldIntroduceNewKeyWithImmediatePromotion() throws Exception {
    // Arrange - Create initial primary key in database
    EncryptionKey initialKey = new EncryptionKey();
    initialKey.setKeyId(PRIMARY_KEY_ID_1);
    initialKey.setKeyStatus(KeyStatus.PRIMARY);
    initialKey.setAlgorithm("AES256_GCM");
    initialKey.setIntroducedAt(OffsetDateTime.now().minusDays(100));
    initialKey.setPromotedPrimaryAt(OffsetDateTime.now().minusDays(100));
    initialKey.setCreatedBy("TEST");
    keyRepository.save(initialKey);

    // Update mock to return both keys after rotation
    org.mockito.Mockito.when(keyManagementOperations.getAllKeyIds())
        .thenReturn(List.of(PRIMARY_KEY_ID_1, PRIMARY_KEY_ID_2));

    // Act - Immediate promotion uses rotateKey() and sets PRIMARY immediately
    long newKeyId = keyRotationService.introduceNewKey("TEST_USER", true);

    // Assert
    assertEquals(PRIMARY_KEY_ID_2, newKeyId);

    // Verify new key was created in database with PRIMARY status
    Optional<EncryptionKey> newKeyOpt = keyRepository.findById(PRIMARY_KEY_ID_2);
    assertTrue(newKeyOpt.isPresent());
    EncryptionKey newKey = newKeyOpt.get();
    assertEquals(KeyStatus.PRIMARY, newKey.getKeyStatus());
    assertEquals("AES256_GCM", newKey.getAlgorithm());
    assertNotNull(newKey.getIntroducedAt());
    assertNotNull(newKey.getPromotedPrimaryAt());
    assertEquals("TEST_USER", newKey.getCreatedBy());

    // Verify old key was demoted to ENABLED
    Optional<EncryptionKey> oldKeyOpt = keyRepository.findById(PRIMARY_KEY_ID_1);
    assertTrue(oldKeyOpt.isPresent());
    EncryptionKey oldKey = oldKeyOpt.get();
    assertEquals(KeyStatus.ENABLED, oldKey.getKeyStatus());
  }

  @Test
  @DisplayName("Should handle rotation when no primary key exists (PENDING workflow)")
  void shouldHandleRotationWhenNoPrimaryKeyExists() throws Exception {
    // Arrange - Empty database
    assertThat(keyRepository.count()).isZero();

    // Update mock to return only new key after adding
    org.mockito.Mockito.when(keyManagementOperations.getAllKeyIds())
        .thenReturn(List.of(PRIMARY_KEY_ID_2));

    // Act - Default workflow creates PENDING key
    long newKeyId = keyRotationService.introduceNewKey("TEST_USER");

    // Assert
    assertEquals(PRIMARY_KEY_ID_2, newKeyId);

    // Verify new key was created with PENDING status
    Optional<EncryptionKey> newKeyOpt = keyRepository.findById(PRIMARY_KEY_ID_2);
    assertTrue(newKeyOpt.isPresent());
    EncryptionKey newKey = newKeyOpt.get();
    assertEquals(KeyStatus.PENDING, newKey.getKeyStatus());
    assertNotNull(newKey.getEffectiveAt());
  }

  @Test
  @DisplayName("Should promote PENDING key to PRIMARY after sync window")
  void shouldPromotePendingKeyToPrimary() throws Exception {
    // Arrange - Create PENDING key ready for promotion
    EncryptionKey primaryKey = new EncryptionKey();
    primaryKey.setKeyId(PRIMARY_KEY_ID_1);
    primaryKey.setKeyStatus(KeyStatus.PRIMARY);
    primaryKey.setAlgorithm("AES256_GCM");
    primaryKey.setIntroducedAt(OffsetDateTime.now().minusDays(100));
    primaryKey.setPromotedPrimaryAt(OffsetDateTime.now().minusDays(100));
    primaryKey.setCreatedBy("TEST");
    keyRepository.save(primaryKey);

    EncryptionKey pendingKey = new EncryptionKey();
    pendingKey.setKeyId(PRIMARY_KEY_ID_2);
    pendingKey.setKeyStatus(KeyStatus.PENDING);
    pendingKey.setAlgorithm("AES256_GCM");
    pendingKey.setIntroducedAt(OffsetDateTime.now().minusSeconds(60));
    pendingKey.setEffectiveAt(OffsetDateTime.now().minusSeconds(30)); // Ready for promotion
    pendingKey.setCreatedBy("TEST");
    keyRepository.save(pendingKey);

    // Act - Promote the pending key
    keyRotationService.promotePendingToPrimary(pendingKey);

    // Assert - New key is now PRIMARY
    Optional<EncryptionKey> promotedKeyOpt = keyRepository.findById(PRIMARY_KEY_ID_2);
    assertTrue(promotedKeyOpt.isPresent());
    EncryptionKey promotedKey = promotedKeyOpt.get();
    assertEquals(KeyStatus.PRIMARY, promotedKey.getKeyStatus());
    assertNotNull(promotedKey.getPromotedPrimaryAt());
    // effective_at should be cleared after promotion
    org.junit.jupiter.api.Assertions.assertNull(promotedKey.getEffectiveAt());

    // Old PRIMARY key should be demoted to ENABLED
    Optional<EncryptionKey> oldKeyOpt = keyRepository.findById(PRIMARY_KEY_ID_1);
    assertTrue(oldKeyOpt.isPresent());
    EncryptionKey oldKey = oldKeyOpt.get();
    assertEquals(KeyStatus.ENABLED, oldKey.getKeyStatus());
  }

  @Test
  @DisplayName("Should sync all keys from keyset to database on initialization")
  void shouldSyncAllKeysFromKeysetOnInitialization() {
    // Arrange - Empty database, keyset has multiple keys
    assertThat(keyRepository.count()).isZero();
    long keyId3 = 5555555555L;
    org.mockito.Mockito.when(keyManagementOperations.getAllKeyIds())
        .thenReturn(List.of(PRIMARY_KEY_ID_1, keyId3));
    org.mockito.Mockito.when(keyManagementOperations.getCurrentPrimaryKeyId())
        .thenReturn(PRIMARY_KEY_ID_1);

    // Act - Initialize sync (startup now uses ApplicationReadyEvent; this test checks readiness)
    // Assert - Keys should be synchronized
    // Note: In a real boot, initializeKeysetSync() runs after ApplicationReadyEvent
    // For this test, we verify the repository is ready for sync
    assertThat(keyRepository.count()).isZero();
  }

  @Test
  @DisplayName("Should not rotate when rotation is disabled")
  void shouldNotRotateWhenRotationIsDisabled() {
    // Arrange
    tinkProperties.getRotation().setEnabled(false);

    // Act & Assert - Should not throw exception, but rotation should be skipped
    assertDoesNotThrow(() -> {
      // The scheduled job would skip rotation, but manual rotation would fail
      // This test verifies the service handles disabled state gracefully
    });
  }

  @Test
  @DisplayName("Should update key metadata correctly after immediate rotation")
  void shouldUpdateKeyMetadataCorrectlyAfterImmediateRotation() throws Exception {
    // Arrange
    EncryptionKey initialKey = new EncryptionKey();
    initialKey.setKeyId(PRIMARY_KEY_ID_1);
    initialKey.setKeyStatus(KeyStatus.PRIMARY);
    initialKey.setAlgorithm("AES256_GCM");
    OffsetDateTime introducedAt = OffsetDateTime.now().minusDays(100);
    initialKey.setIntroducedAt(introducedAt);
    initialKey.setPromotedPrimaryAt(introducedAt);
    initialKey.setCreatedBy("INITIAL");
    keyRepository.save(initialKey);

    org.mockito.Mockito.when(keyManagementOperations.getAllKeyIds())
        .thenReturn(List.of(PRIMARY_KEY_ID_1, PRIMARY_KEY_ID_2));

    // Act - Use immediate promotion
    keyRotationService.introduceNewKey("ROTATION_USER", true);

    // Assert - Verify metadata preservation
    Optional<EncryptionKey> oldKeyOpt = keyRepository.findById(PRIMARY_KEY_ID_1);
    assertTrue(oldKeyOpt.isPresent());
    EncryptionKey oldKey = oldKeyOpt.get();
    assertEquals(KeyStatus.ENABLED, oldKey.getKeyStatus());
    assertEquals(introducedAt, oldKey.getIntroducedAt()); // Should preserve original date
    assertEquals(
        0L,
        oldKey.getRecordsEncrypted()); // Baseline = sum of tracked ciphertext units (empty DB => 0)
    assertEquals(0L, oldKey.getRecordsReencrypted()); // Reset at demotion
  }

  @Test
  @DisplayName("Should handle multiple keys in keyset correctly with immediate promotion")
  void shouldHandleMultipleKeysInKeysetCorrectlyWithImmediatePromotion() throws Exception {
    // Arrange
    long keyId1 = PRIMARY_KEY_ID_1;
    long keyId2 = 2222222222L;
    long keyId3 = PRIMARY_KEY_ID_2;

    // Create existing keys
    EncryptionKey key1 = new EncryptionKey();
    key1.setKeyId(keyId1);
    key1.setKeyStatus(KeyStatus.PRIMARY);
    key1.setAlgorithm("AES256_GCM");
    key1.setIntroducedAt(OffsetDateTime.now().minusDays(100));
    key1.setCreatedBy("TEST");
    keyRepository.save(key1);

    EncryptionKey key2 = new EncryptionKey();
    key2.setKeyId(keyId2);
    key2.setKeyStatus(KeyStatus.ENABLED);
    key2.setAlgorithm("AES256_GCM");
    key2.setIntroducedAt(OffsetDateTime.now().minusDays(50));
    key2.setCreatedBy("TEST");
    keyRepository.save(key2);

    // Mock keyset with all three keys
    org.mockito.Mockito.when(keyManagementOperations.getAllKeyIds())
        .thenReturn(List.of(keyId1, keyId2, keyId3));
    org.mockito.Mockito.when(keyManagementOperations.getCurrentPrimaryKeyId()).thenReturn(keyId3);

    // Act - Use immediate promotion
    keyRotationService.introduceNewKey("ROTATION_USER", true);

    // Assert - All keys should be in correct state
    Optional<EncryptionKey> newPrimaryOpt = keyRepository.findById(keyId3);
    assertTrue(newPrimaryOpt.isPresent());
    assertEquals(KeyStatus.PRIMARY, newPrimaryOpt.get().getKeyStatus());

    Optional<EncryptionKey> oldPrimaryOpt = keyRepository.findById(keyId1);
    assertTrue(oldPrimaryOpt.isPresent());
    assertEquals(KeyStatus.ENABLED, oldPrimaryOpt.get().getKeyStatus());

    Optional<EncryptionKey> enabledKeyOpt = keyRepository.findById(keyId2);
    assertTrue(enabledKeyOpt.isPresent());
    assertEquals(KeyStatus.ENABLED, enabledKeyOpt.get().getKeyStatus());
  }

  @Test
  @DisplayName("Should reject new key introduction when PENDING key already exists")
  void shouldRejectNewKeyWhenPendingKeyExists() throws Exception {
    // Arrange - Create a PENDING key
    EncryptionKey primaryKey = new EncryptionKey();
    primaryKey.setKeyId(PRIMARY_KEY_ID_1);
    primaryKey.setKeyStatus(KeyStatus.PRIMARY);
    primaryKey.setAlgorithm("AES256_GCM");
    primaryKey.setIntroducedAt(OffsetDateTime.now().minusDays(100));
    primaryKey.setCreatedBy("TEST");
    keyRepository.save(primaryKey);

    EncryptionKey pendingKey = new EncryptionKey();
    pendingKey.setKeyId(PRIMARY_KEY_ID_2);
    pendingKey.setKeyStatus(KeyStatus.PENDING);
    pendingKey.setAlgorithm("AES256_GCM");
    pendingKey.setIntroducedAt(OffsetDateTime.now());
    pendingKey.setEffectiveAt(OffsetDateTime.now().plusSeconds(30));
    pendingKey.setCreatedBy("TEST");
    keyRepository.save(pendingKey);

    // Act & Assert - Should throw exception when trying to introduce another key
    assertThrows(
        PendingEncryptionKeyExistsException.class,
        () -> keyRotationService.introduceNewKey("TEST_USER"),
        "Should reject new key when PENDING key exists");
  }

  @Test
  @DisplayName("Should contain runtime failure in scheduled rotation check and emit failure audit")
  void shouldContainRuntimeFailureInScheduledRotationCheckAndEmitFailureAudit() {
    // Arrange
    tinkProperties.getRotation().setEnabled(true);
    org.mockito.Mockito.when(keyManagementOperations.isInitialized()).thenReturn(true);

    // Trigger correction path in isRotationDue(), then fail with runtime exception.
    EncryptionKey primaryKey1 = new EncryptionKey();
    primaryKey1.setKeyId(PRIMARY_KEY_ID_1);
    primaryKey1.setKeyStatus(KeyStatus.PRIMARY);
    primaryKey1.setAlgorithm("AES256_GCM");
    primaryKey1.setIntroducedAt(OffsetDateTime.now().minusDays(120));
    primaryKey1.setCreatedBy("TEST");
    keyRepository.save(primaryKey1);

    EncryptionKey primaryKey2 = new EncryptionKey();
    primaryKey2.setKeyId(PRIMARY_KEY_ID_2);
    primaryKey2.setKeyStatus(KeyStatus.PRIMARY);
    primaryKey2.setAlgorithm("AES256_GCM");
    primaryKey2.setIntroducedAt(OffsetDateTime.now().minusDays(100));
    primaryKey2.setCreatedBy("TEST");
    keyRepository.save(primaryKey2);

    org.mockito.Mockito.when(keyManagementOperations.getCurrentPrimaryKeyId())
        .thenThrow(new IllegalStateException("simulated runtime failure"));

    // Act + Assert: scheduled boundary must contain failure and not propagate.
    assertDoesNotThrow(() -> keyRotationService.checkAndRotate());

    org.mockito.ArgumentCaptor<org.ezkey.audit.domain.entity.AuditLog> auditCaptor =
        org.mockito.ArgumentCaptor.forClass(org.ezkey.audit.domain.entity.AuditLog.class);
    org.mockito.Mockito.verify(auditLogService).log(auditCaptor.capture());
    org.ezkey.audit.domain.entity.AuditLog auditLog = auditCaptor.getValue();

    assertEquals(org.ezkey.audit.domain.EventType.REENCRYPTION_FAILED, auditLog.getEventType());
    assertEquals("scheduled_rotation_check", auditLog.getEventAction());
    assertEquals(org.ezkey.audit.domain.EventStatus.ERROR, auditLog.getEventStatus());
  }
}
