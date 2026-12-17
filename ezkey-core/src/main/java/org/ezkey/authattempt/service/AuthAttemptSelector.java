/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Selector carried by the QR sign-in payload (#1892).
 */

package org.ezkey.authattempt.service;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.regex.Pattern;
import org.ezkey.security.SensitiveDataHasher;

/**
 * The selector of a QR sign-in: 128 random bits from {@link SecureRandom}, Base64URL without
 * padding, 22 characters. The code already selects among at most k live attempts; the selector
 * binds a scan to one exact attempt. Only its SHA-256 is stored, taken over the 22-character ASCII
 * string itself (not over decoded bytes).
 *
 * <p>The plaintext leaves the server once, in the Integration API create response. Never log it.
 *
 * @since 2026
 */
public final class AuthAttemptSelector {

  /** Length of the Base64URL form of 16 bytes, without padding. */
  public static final int LENGTH = 22;

  /** Regular expression of a well-formed selector, for request validation. */
  public static final String REGEX = "[A-Za-z0-9_-]{22}";

  private static final Pattern PATTERN = Pattern.compile(REGEX);
  private static final int BYTES = 16;

  private AuthAttemptSelector() {}

  /**
   * Draws a new selector.
   *
   * @param random the source of randomness
   * @return a 22-character Base64URL string without padding
   */
  public static String generate(SecureRandom random) {
    byte[] bytes = new byte[BYTES];
    random.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  /**
   * Tells whether a value has the shape of a selector.
   *
   * @param value the candidate, possibly null
   * @return {@code true} for exactly 22 characters of {@code [A-Za-z0-9_-]}
   */
  public static boolean isWellFormed(String value) {
    return value != null && PATTERN.matcher(value).matches();
  }

  /**
   * Hashes a selector for storage and lookup: SHA-256 (hex) of the UTF-8 bytes of the 22-character
   * string.
   *
   * @param selector a well-formed selector
   * @return the lowercase hex digest
   */
  public static String hash(String selector) {
    return SensitiveDataHasher.sha256Hex(selector);
  }
}
