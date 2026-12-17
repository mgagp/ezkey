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

  private static final String SELECTOR = "q3JtU1b7x0V2m9aKd8s4Zw";

  @Test
  @DisplayName("a well-formed EZKA1 text yields the code and the selector")
  void parsesWellFormedText() {
    ScannedQr qr =
        ScannedQr.parse("EZKA1|3|654321|" + SELECTOR + "|https://auth.example.org").orElseThrow();
    assertThat(qr.code()).isEqualTo(654321);
    assertThat(qr.selector()).isEqualTo(SELECTOR);
    assertThat(qr.toString()).doesNotContain(SELECTOR).doesNotContain("654321");
  }

  @Test
  @DisplayName("the auth URL is the remainder, even when it contains a separator")
  void authUrlIsTheRemainder() {
    assertThat(ScannedQr.parse("EZKA1|3|42|" + SELECTOR + "|https://a.example/x|y")).isPresent();
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(
      strings = {
        "EZKA2|3|42|q3JtU1b7x0V2m9aKd8s4Zw|u",
        "EZKA1|3|42|q3JtU1b7x0V2m9aKd8s4Zw",
        "EZKA1|3|42|q3JtU1b7x0V2m9aKd8s4Zw|",
        "EZKA1|3|42|q3JtU1b7x0V2m9aKd8s4Z|u",
        "EZKA1|3|42|q3JtU1b7x0V2m9aKd8s4Zw1|u",
        "EZKA1|x|42|q3JtU1b7x0V2m9aKd8s4Zw|u",
        "EZKA1|3|7|q3JtU1b7x0V2m9aKd8s4Zw|u",
        "EZKA1|3|0123|q3JtU1b7x0V2m9aKd8s4Zw|u",
        "EZKA1|3|42|q3JtU1b7x0V2m9aKd8s4Z=|u"
      })
  @DisplayName("anything else is refused")
  void refusesMalformed(String text) {
    assertThat(ScannedQr.parse(text)).isEmpty();
  }
}
