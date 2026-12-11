/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: TinkKeyManagerRequiredEncryptionTest
 * Description: Verifies SEC-002 required encryption fail-fast behavior.
 */

package org.ezkey.security;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

import org.ezkey.config.TinkProperties;
import org.ezkey.security.domain.repository.KeysetBlobRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/**
 * Unit tests for {@link TinkKeyManager} mandatory encryption (SEC-002, #942).
 *
 * <p>At-rest encryption has no off-switch: every failed initialization stops startup, whatever the
 * storage mode.
 *
 * @since 2026
 */
class TinkKeyManagerRequiredEncryptionTest {

  @Test
  @DisplayName("#942: init fails on a missing master key with default properties")
  void initialize_missingMasterKey_throws() {
    TinkProperties properties = new TinkProperties();
    properties.setMasterKeyFile("/nonexistent/ezkey/master.key");

    TinkKeyManager manager = new TinkKeyManager(properties, repositoryProvider(mock()));

    assertThrows(IllegalStateException.class, manager::initialize);
    assertFalse(manager.isInitialized());
  }

  @Test
  @DisplayName("#942: init fails when no master key file is configured at all")
  void initialize_noMasterKeyConfigured_throws() {
    TinkKeyManager manager = new TinkKeyManager(new TinkProperties(), repositoryProvider(mock()));

    assertThrows(IllegalStateException.class, manager::initialize);
  }

  @Test
  @DisplayName("#942: init fails when the keyset blob repository is not wired")
  void initialize_noKeysetRepository_throws() {
    TinkProperties properties = new TinkProperties();
    properties.setMasterKeyFile("/nonexistent/ezkey/master.key");

    TinkKeyManager manager = new TinkKeyManager(properties, repositoryProvider(null));

    assertThrows(IllegalStateException.class, manager::initialize);
  }

  @Test
  @DisplayName("#942: the removed switches reject false and accept true as a no-op")
  void removedSwitches_rejectFalse() {
    TinkProperties properties = new TinkProperties();

    assertThrows(IllegalArgumentException.class, () -> properties.setEnabled(false));
    assertThrows(IllegalArgumentException.class, () -> properties.setRequired(false));
    assertDoesNotThrow(() -> properties.setEnabled(true));
    assertDoesNotThrow(() -> properties.setRequired(true));
  }

  private static ObjectProvider<KeysetBlobRepository> repositoryProvider(
      KeysetBlobRepository repository) {
    return new ObjectProvider<>() {
      @Override
      public KeysetBlobRepository getObject(Object... args) {
        return repository;
      }

      @Override
      public KeysetBlobRepository getIfAvailable() {
        return repository;
      }

      @Override
      public KeysetBlobRepository getIfUnique() {
        return repository;
      }

      @Override
      public KeysetBlobRepository getObject() {
        return repository;
      }
    };
  }
}
