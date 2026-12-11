/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AtRestEncryptionAccessTest
 * Description: Fail-closed at-rest policy (always on, #942).
 */

package org.ezkey.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
@DisplayName("AtRestEncryptionAccess")
class AtRestEncryptionAccessTest {

  @Mock private EncryptionOperations encryptionOperations;

  private static final String BCRYPT =
      "$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy";
  private static final String CIPHERTEXT = "ENC:1:abcdefghijklmnopqrstuvwxyz0123456789AB=";

  @Test
  @DisplayName("throws on read when encryption operations are not wired (#942)")
  void resolveEncryptedField_failsWhenOperationsMissing() {
    assertThrows(
        IllegalStateException.class,
        () -> AtRestEncryptionAccess.resolveEncryptedField(null, BCRYPT, "API key secret hash"));
  }

  @Test
  @DisplayName("throws on read when encryption is unavailable (#942)")
  void resolveEncryptedField_failsWhenUnavailable() {
    when(encryptionOperations.isEncryptionAvailable()).thenReturn(false);

    assertThrows(
        IllegalStateException.class,
        () ->
            AtRestEncryptionAccess.resolveEncryptedField(
                encryptionOperations, CIPHERTEXT, "API key secret hash"));
  }

  @Test
  @DisplayName("requireEncryptionAvailableForPersist throws when operations are not wired (#942)")
  void requireEncryptionAvailableForPersist_failsWhenOperationsMissing() {
    assertThrows(
        IllegalStateException.class,
        () -> AtRestEncryptionAccess.requireEncryptionAvailableForPersist(null, "API key hash"));
  }

  @Test
  @DisplayName("throws when value is not encrypted (always required, #942)")
  void resolveEncryptedField_failsWhenRequiredAndPlaintext() {
    when(encryptionOperations.isEncryptionAvailable()).thenReturn(true);
    when(encryptionOperations.isEncrypted(BCRYPT)).thenReturn(false);

    assertThrows(
        IllegalStateException.class,
        () ->
            AtRestEncryptionAccess.resolveEncryptedField(
                encryptionOperations, BCRYPT, "API key secret hash"));
  }

  @Test
  @DisplayName("decrypts when value is encrypted")
  void resolveEncryptedField_decryptsWhenRequiredAndEncrypted() {
    when(encryptionOperations.isEncryptionAvailable()).thenReturn(true);
    when(encryptionOperations.isEncrypted(CIPHERTEXT)).thenReturn(true);
    when(encryptionOperations.decrypt(CIPHERTEXT)).thenReturn(BCRYPT);

    assertEquals(
        BCRYPT,
        AtRestEncryptionAccess.resolveEncryptedField(
            encryptionOperations, CIPHERTEXT, "API key secret hash"));
  }

  @Test
  @DisplayName("throws when decrypt fails")
  void resolveEncryptedField_failsWhenRequiredAndDecryptFails() {
    when(encryptionOperations.isEncryptionAvailable()).thenReturn(true);
    when(encryptionOperations.isEncrypted(CIPHERTEXT)).thenReturn(true);
    when(encryptionOperations.decrypt(CIPHERTEXT)).thenReturn(CIPHERTEXT);

    assertThrows(
        IllegalStateException.class,
        () ->
            AtRestEncryptionAccess.resolveEncryptedField(
                encryptionOperations, CIPHERTEXT, "API key secret hash"));
  }

  @Test
  @DisplayName("requireEncryptionAvailableForPersist throws when unavailable")
  void requireEncryptionAvailableForPersist_failsWhenRequiredButUnavailable() {
    when(encryptionOperations.isEncryptionAvailable()).thenReturn(false);

    assertThrows(
        IllegalStateException.class,
        () ->
            AtRestEncryptionAccess.requireEncryptionAvailableForPersist(
                encryptionOperations, "API key secret hash"));
  }
}
