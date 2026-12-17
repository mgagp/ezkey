/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.authattempt.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The QR selector: 22 Base64URL characters of 128 random bits, hashed as its ASCII string (#1892).
 *
 * @since 2026
 */
@DisplayName("AuthAttemptSelector (#1892)")
class AuthAttemptSelectorTest {

  @Test
  @DisplayName("a generated selector has 22 URL-safe characters and no padding")
  void generated_hasTheExpectedShape() {
    SecureRandom random = new SecureRandom();
    for (int i = 0; i < 200; i++) {
      String selector = AuthAttemptSelector.generate(random);
      assertThat(selector).hasSize(22).matches("[A-Za-z0-9_-]{22}");
      assertThat(AuthAttemptSelector.isWellFormed(selector)).isTrue();
    }
  }

  @Test
  @DisplayName("two draws differ (128 random bits)")
  void generated_isNotConstant() {
    SecureRandom random = new SecureRandom();
    assertThat(AuthAttemptSelector.generate(random))
        .isNotEqualTo(AuthAttemptSelector.generate(random));
  }

  @Test
  @DisplayName("any other shape is not well formed")
  void malformed_isRefused() {
    assertThat(AuthAttemptSelector.isWellFormed(null)).isFalse();
    assertThat(AuthAttemptSelector.isWellFormed("")).isFalse();
    assertThat(AuthAttemptSelector.isWellFormed("q3JtU1b7x0V2m9aKd8s4Z")).as("21").isFalse();
    assertThat(AuthAttemptSelector.isWellFormed("q3JtU1b7x0V2m9aKd8s4Zwx")).as("23").isFalse();
    assertThat(AuthAttemptSelector.isWellFormed("q3JtU1b7x0V2m9aKd8s4Z=")).as("padding").isFalse();
    assertThat(AuthAttemptSelector.isWellFormed("q3JtU1b7x0V2m9aKd8s4Z+")).as("plus").isFalse();
    assertThat(AuthAttemptSelector.isWellFormed("q3JtU1b7x0V2m9aKd8s4Z|")).as("pipe").isFalse();
    assertThat(AuthAttemptSelector.isWellFormed("q3JtU1b7x0V2m9aKd8s4Z\n")).as("newline").isFalse();
  }

  @Test
  @DisplayName("the hash is SHA-256 hex of the 22-character string, not of decoded bytes")
  void hash_isOverTheAsciiString() throws Exception {
    String selector = "q3JtU1b7x0V2m9aKd8s4Zw";
    String expected =
        HexFormat.of()
            .formatHex(
                MessageDigest.getInstance("SHA-256")
                    .digest(selector.getBytes(StandardCharsets.UTF_8)));
    assertThat(AuthAttemptSelector.hash(selector)).isEqualTo(expected).hasSize(64);
  }
}
