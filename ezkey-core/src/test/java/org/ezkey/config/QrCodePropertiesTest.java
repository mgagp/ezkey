/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** {@link QrCodeProperties#requireAuthBaseUrl()}: the Auth API address every invitation carries. */
class QrCodePropertiesTest {

  @Test
  void returnsTheTrimmedUrl() {
    QrCodeProperties properties = new QrCodeProperties();
    properties.setAuthBaseUrl("  https://auth.example.test:8443/ezkey  ");

    assertEquals("https://auth.example.test:8443/ezkey", properties.requireAuthBaseUrl());
  }

  @Test
  void acceptsPlainHttpBecauseTheAuthenticatorOwnsThatPolicy() {
    QrCodeProperties properties = new QrCodeProperties();
    properties.setAuthBaseUrl("http://localhost:8080");

    assertEquals("http://localhost:8080", properties.requireAuthBaseUrl());
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(
      strings = {
        "   ",
        "auth.example.test",
        "ftp://auth.example.test",
        "https://",
        "https://user:pw@auth.example.test",
        "https://auth.example.test?x=1",
        "https://auth.example.test#frag",
        "https://auth example.test",
        "http:///path"
      })
  void refusesMissingOrMalformedValuesWithoutEchoingThem(String value) {
    QrCodeProperties properties = new QrCodeProperties();
    properties.setAuthBaseUrl(value);

    IllegalStateException e =
        assertThrows(IllegalStateException.class, properties::requireAuthBaseUrl);
    assertFalse(value != null && !value.isBlank() && e.getMessage().contains(value));
  }
}
