/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test fixture: TestEncryptionOperations
 * Description: Reversible fake cipher for tests that persist encrypted entity fields (copy of the
 *     ezkey-core test fixture; test sources are not shared between modules).
 */

package org.ezkey.security;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Reversible fake cipher for {@code ezkey-integration-api} tests that persist or read encrypted
 * entity fields without the Tink module.
 *
 * <p>At-rest encryption is always on (#942): with no {@link EncryptionOperations} wired, the entity
 * listener refuses to flush and entity getters refuse to read. Tests install this fixture with
 * {@link #install()} so the write path still produces {@code ENC:}-prefixed values. {@link
 * #parseKeyIdFromPrefix(String)} answers {@code null} so the companion {@code *_encryption_key_id}
 * columns stay null and no {@code ezkey_encryption_key} row is needed.
 *
 * @since 2026
 */
public final class TestEncryptionOperations implements EncryptionOperations {

  /** Prefix of every value this fixture encrypts. */
  public static final String PREFIX = "ENC:0:";

  /** Shared instance: the fixture holds no state. */
  public static final TestEncryptionOperations INSTANCE = new TestEncryptionOperations();

  private TestEncryptionOperations() {}

  /** Installs the fixture in {@link EncryptionOperationsHolder} for the current test. */
  public static void install() {
    EncryptionOperationsHolder.set(INSTANCE);
  }

  @Override
  public boolean isEncryptionAvailable() {
    return true;
  }

  @Override
  public boolean isEncrypted(String value) {
    return value != null && value.startsWith(PREFIX);
  }

  @Override
  public String encrypt(String plaintext) {
    if (plaintext == null) {
      return null;
    }
    return PREFIX + Base64.getEncoder().encodeToString(plaintext.getBytes(StandardCharsets.UTF_8));
  }

  @Override
  public String decrypt(String encryptedValue) {
    if (!isEncrypted(encryptedValue)) {
      throw new IllegalStateException("Not a test-encrypted value");
    }
    return new String(
        Base64.getDecoder().decode(encryptedValue.substring(PREFIX.length())),
        StandardCharsets.UTF_8);
  }

  @Override
  public Long parseKeyIdFromPrefix(String encryptedValue) {
    return null;
  }
}
