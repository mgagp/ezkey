/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: KeyRotationServiceTransactionBoundaryTest
 * Description: Regression test for TX-002 — transactional boundary on keyset startup sync.
 */

package org.ezkey.security;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.config.TinkProperties;
import org.ezkey.security.domain.entity.EncryptionKey;
import org.ezkey.security.domain.repository.EncryptionKeyRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Regression test for {@link KeyRotationService} startup keyset sync (assessment TX-002).
 *
 * <p>The public {@link KeyRotationService#initializeKeysetSync()} entry must open a Spring
 * transaction so empty-table sync saves run together. {@code @PostConstruct} would not apply a
 * declarative boundary.
 *
 * <p><b>Project:</b> Ezkey - Open Source Cryptographic MFA Platform
 *
 * <p><b>License:</b> MIT
 *
 * @author Ezkey contributors
 * @since 2026
 */
@SpringBootTest(
    classes = KeyRotationServiceTransactionBoundaryTest.MinimalSyncContext.class,
    webEnvironment = SpringBootTest.WebEnvironment.NONE)
class KeyRotationServiceTransactionBoundaryTest {

  private static final long PRIMARY_KEY_ID = 1L;

  @MockitoBean private KeyManagementOperations keyManagementOperations;

  @MockitoBean private EncryptionKeyRepository keyRepository;

  // Deep stubs: the ApplicationReadyEvent sync runs at context start, before stubSyncPath(); a mock
  // Keyset answers writer=false there, so the startup call idles (encryption is always on, #942).
  @MockitoBean(answers = Answers.RETURNS_DEEP_STUBS)
  private TinkProperties properties;

  @MockitoBean private AuditLogService auditLogService;

  @MockitoBean private EncryptionKeyMigrationScopeService migrationScopeService;

  @MockitoBean private KeyUsageVerificationService keyUsageVerificationService;

  @MockitoBean private KeyRetirementCrossCheckService retirementCrossCheck;

  @Autowired private KeyRotationService keyRotationService;

  @BeforeEach
  void stubSyncPath() {
    TinkProperties.Keyset keyset = new TinkProperties.Keyset();
    keyset.setWriter(true);
    when(properties.getKeyset()).thenReturn(keyset);
    when(properties.getAlgorithm()).thenReturn("AES256_GCM");
    when(keyManagementOperations.isInitialized()).thenReturn(true);
    when(keyManagementOperations.getCurrentPrimaryKeyId()).thenReturn(PRIMARY_KEY_ID);
    when(keyManagementOperations.getAllKeyIds()).thenReturn(List.of(PRIMARY_KEY_ID));
    AtomicReference<EncryptionKey> savedPrimary = new AtomicReference<>();
    when(keyRepository.count()).thenReturn(0L);
    when(keyRepository.findByKeyStatus(EncryptionKey.KeyStatus.PRIMARY))
        .thenAnswer(_ -> {
          EncryptionKey saved = savedPrimary.get();
          return saved == null ? List.of() : List.of(saved);
        });
    // Empty table until the sync's insert-if-absent; then the inserted row is read back.
    EncryptionKey inserted =
        new EncryptionKey(
            PRIMARY_KEY_ID,
            EncryptionKey.KeyStatus.PRIMARY,
            "AES256_GCM",
            OffsetDateTime.now(),
            "STARTUP_SYNC");
    when(keyRepository.findById(PRIMARY_KEY_ID))
        .thenReturn(Optional.empty())
        .thenReturn(Optional.of(inserted));
    when(keyRepository.insertIfAbsent(
            anyLong(), anyString(), anyString(), any(OffsetDateTime.class), anyString()))
        .thenAnswer(_ -> {
          assertTrue(
              TransactionSynchronizationManager.isActualTransactionActive(),
              "Keyset sync insert must run inside the initializeKeysetSync()"
                  + " transaction boundary (TX-002)");
          return 1;
        });
    when(keyRepository.save(any(EncryptionKey.class)))
        .thenAnswer(invocation -> {
          assertTrue(
              TransactionSynchronizationManager.isActualTransactionActive(),
              "Keyset sync save must run inside the initializeKeysetSync()"
                  + " transaction boundary (TX-002)");
          EncryptionKey key = invocation.getArgument(0);
          savedPrimary.set(key);
          return key;
        });
  }

  @Test
  @DisplayName("Public initializeKeysetSync() opens a transaction for empty-table sync saves")
  void publicReadyEntryOpensTransactionForSyncSaves() {
    assertDoesNotThrow(() -> keyRotationService.initializeKeysetSync());
  }

  @Test
  @DisplayName("A duplicate key that leaves the table empty still stops startup (#1259)")
  void duplicateKeyWithEmptyTableStopsStartup() {
    // Not the expected race (settled by ON CONFLICT): another constraint, table still empty.
    when(keyRepository.insertIfAbsent(
            anyLong(), anyString(), anyString(), any(OffsetDateTime.class), anyString()))
        .thenThrow(new DataIntegrityViolationException("check constraint"));

    assertThrows(
        DataIntegrityViolationException.class, () -> keyRotationService.initializeKeysetSync());
  }

  @Test
  @DisplayName("initializeKeysetSync @Order is KEYSET_SYNC so it runs before admin MFA bootstrap")
  void readyEntryOrderIsKeysetSync() throws NoSuchMethodException {
    Order order =
        KeyRotationService.class.getMethod("initializeKeysetSync").getAnnotation(Order.class);
    assertNotNull(order, "initializeKeysetSync must declare @Order");
    assertEquals(ApplicationReadyStartupOrder.KEYSET_SYNC, order.value());
  }

  /**
   * Minimal Spring context: {@link KeyRotationService} plus a JDBC transaction manager (no JPA).
   * Repositories and Tink collaborators are stubs so this test only asserts the TX boundary.
   */
  @SpringBootConfiguration
  @EnableTransactionManagement
  @Import(KeyRotationService.class)
  static class MinimalSyncContext {

    @Bean
    DataSource dataSource() {
      return new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2).build();
    }

    @Bean
    PlatformTransactionManager platformTransactionManager(DataSource dataSource) {
      return new DataSourceTransactionManager(dataSource);
    }
  }
}
