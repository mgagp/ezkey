/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.demo.device.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("ScannedQr (#1892)")
class ScannedQrTest {

  private static final String KEY =
      "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEHV3fn1nOPpqTNHs1dZz3hrJEvn40SrGStTfeL2cztynmtz"
          + "qHlHiOdYI7MQcohE65sKpvC4einoUiPNNWa8FO6Q==";
  private static final String SELECTOR = "AAECAwQFBgcICQoLDA0ODw";
  private static final String HINT = "8TwuT20EDLaFxFkYPaqn0A";
  private static final String URL = "https://auth.example.org";
  private static final String TEXT = "EZKA2|" + HINT + "|42|" + SELECTOR + "|" + URL;

  @Test
  @DisplayName("routes the same vector as Integration API and mobile before selecting a key")
  void matchesOnlyTheRightKeyAndStoredInstallation() {
    ScannedQr qr = ScannedQr.parse(TEXT).orElseThrow();
    assertThat(qr.code()).isEqualTo(42);
    assertThat(qr.selector()).isEqualTo(SELECTOR);
    assertThat(qr.toString()).doesNotContain(SELECTOR, HINT, "42");
    assertThat(qr.matches(KEY, "https://AUTH.example.org:443/")).isTrue();
    assertThat(qr.matches(KEY, URL + "/tenant")).isFalse();
    assertThat(qr.matches(KEY, URL + ":8443")).isFalse();
    assertThat(qr.matches("other", URL)).isFalse();
    assertThat(qr.matches(null, URL)).isFalse();
    assertThat(ScannedQr.parse(TEXT + "/").orElseThrow().matches(KEY, URL)).isFalse();
    assertThat(ScannedQr.parse(TEXT.replace("|42|", "|43|")).orElseThrow().matches(KEY, URL))
        .isFalse();
  }

  @Test
  @DisplayName("preserves encoded path segments and at signs outside the authority")
  void retainsRawPath() {
    assertThat(AuthApiUrlValidator.validate("https://AUTH.example.org:443/tenant%2F@a/"))
        .isEqualTo(URL + "/tenant%2F@a");
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(
      strings = {
        "EZKA1|3|42|" + SELECTOR + "|" + URL,
        "EZKA2|3|42|" + SELECTOR + "|" + URL,
        "EZKA2|" + HINT + "|7|" + SELECTOR + "|" + URL,
        "EZKA2|" + HINT + "|042|" + SELECTOR + "|" + URL,
        "EZKA2|" + HINT + "|42|AAECAwQFBgcICQoLDA0ODx|" + URL,
        "EZKA2|" + HINT + "|42|" + SELECTOR,
        TEXT + "|x",
        TEXT + "?query",
        TEXT + "#fragment",
        TEXT + ":90000",
        TEXT + "/%ZZ"
      })
  @DisplayName("refuses unknown versions, malformed fields and ambiguous URLs")
  void refusesMalformed(String text) {
    assertThat(ScannedQr.parse(text)).isEmpty();
  }
}
