/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Interface: EncryptionOperations
 * Description: Minimal encryption contract used by core entities and JPA listeners.
 */

package org.ezkey.security;

/**
 * Minimal encryption contract needed by {@code ezkey-core}.
 *
 * <p>This interface exists to keep entities and JPA listeners decoupled from the concrete Tink
 * implementation so that the implementation can move to a dedicated module without breaking the
 * core domain model.
 *
 * @since 2025
 */
public interface EncryptionOperations {

  /**
   * Returns whether runtime encryption is currently available.
   *
   * @return true when runtime encryption is available
   */
  boolean isEncryptionAvailable();

  /**
   * Returns whether a value already matches the encrypted storage format.
   *
   * @param value candidate encrypted value
   * @return true when the value matches the encrypted storage format
   */
  boolean isEncrypted(String value);

  /**
   * Encrypts a plaintext value. At-rest encryption is always on (#942): there is no plaintext
   * fallback.
   *
   * @param plaintext plaintext value
   * @return encrypted value
   * @throws IllegalStateException when runtime encryption is unavailable or fails
   */
  String encrypt(String plaintext);

  /**
   * Decrypts a stored value.
   *
   * <p>A value without the encrypted format is returned unchanged: this method checks the format,
   * not the at-rest policy. Callers reading a protected column go through {@link
   * AtRestEncryptionAccess}, which refuses such a value (#942).
   *
   * @param encryptedValue stored value
   * @return decrypted plaintext, or the value unchanged when it is not in the encrypted format
   * @throws IllegalStateException when runtime encryption is unavailable or an encrypted value
   *     cannot be decrypted
   */
  String decrypt(String encryptedValue);

  /**
   * Parses the encryption key id embedded in an encrypted value's {@code ENC:keyId:} prefix.
   *
   * <p>Used to populate the indexed {@code *_encryption_key_id} companion columns (I-2026-0029) so
   * re-encryption discovery can use an equality lookup instead of a {@code LIKE} scan on the
   * ciphertext column.
   *
   * @param encryptedValue the encrypted value to parse
   * @return the key id if the value matches the encrypted format, or {@code null} otherwise
   *     (including when the value is plaintext)
   */
  Long parseKeyIdFromPrefix(String encryptedValue);
}
