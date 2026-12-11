/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Utility: AtRestEncryptionAccess
 * Description: Fail-closed at-rest policy: encryption is always on (#942).
 */

package org.ezkey.security;

/**
 * Resolves persisted at-rest fields to plaintext with a fail-closed policy.
 *
 * <p>At-rest encryption is always on (SEC-002, #942): a value that is not stored in the encrypted
 * {@code ENC:} format, cannot be decrypted, or meets missing encryption operations (a wiring
 * defect) is never used. Callers receive {@link IllegalStateException} instead of a silent
 * plaintext fallback.
 *
 * @since 2025
 */
public final class AtRestEncryptionAccess {

  private AtRestEncryptionAccess() {}

  /**
   * Resolves a persisted sensitive field to plaintext for in-memory use.
   *
   * @param operations runtime encryption operations (null only on a wiring defect)
   * @param persistedValue value loaded from the database column
   * @param fieldDescription human-readable field label for error messages
   * @return plaintext value suitable for business logic (e.g. BCrypt comparison)
   * @throws IllegalStateException when encryption is unavailable, or the value is not encrypted or
   *     cannot be decrypted
   */
  public static String resolveEncryptedField(
      EncryptionOperations operations, String persistedValue, String fieldDescription) {
    if (persistedValue == null) {
      return null;
    }
    requireEncryptionAvailable(operations, fieldDescription, "on read");
    if (!operations.isEncrypted(persistedValue)) {
      throw violation(fieldDescription, "value is not encrypted at rest");
    }
    // decrypt() fails closed itself (IllegalStateException) on an undecryptable ENC: value.
    String decrypted = operations.decrypt(persistedValue);
    if (decrypted == null || operations.isEncrypted(decrypted)) {
      throw violation(fieldDescription, "decryption failed");
    }
    return decrypted;
  }

  /**
   * Ensures encryption operations are wired and available before persisting a sensitive field.
   *
   * @param operations runtime encryption operations (null only on a wiring defect)
   * @param fieldDescription human-readable field label for error messages
   * @throws IllegalStateException when encryption is unavailable at flush time
   */
  public static void requireEncryptionAvailableForPersist(
      EncryptionOperations operations, String fieldDescription) {
    requireEncryptionAvailable(operations, fieldDescription, "at persist time");
  }

  /**
   * Turns an encrypt failure into a fail-closed error: a sensitive field is never persisted in
   * plaintext.
   *
   * @param fieldDescription human-readable field label for error messages
   * @param encryptFailure the exception raised while encrypting
   * @return the exception to throw
   */
  public static IllegalStateException encryptFailure(
      String fieldDescription, Exception encryptFailure) {
    return new IllegalStateException(
        "At-rest encryption is mandatory (#942) but failed to encrypt " + fieldDescription,
        encryptFailure);
  }

  private static void requireEncryptionAvailable(
      EncryptionOperations operations, String fieldDescription, String when) {
    if (operations == null) {
      throw violation(fieldDescription, "encryption operations are not wired " + when);
    }
    if (!operations.isEncryptionAvailable()) {
      throw violation(fieldDescription, "encryption is not available " + when);
    }
  }

  private static IllegalStateException violation(String fieldDescription, String reason) {
    return new IllegalStateException(
        "At-rest encryption is mandatory (#942) but " + fieldDescription + " " + reason);
  }
}
