/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.admin.config;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.ezkey.config.QrCodeProperties;
import org.junit.jupiter.api.Test;

/** The Admin API refuses to start without the Auth API address its invitations carry (#1300). */
class QrAuthBaseUrlStartupCheckTest {

  @Test
  void startsWithAValidAuthBaseUrl() {
    QrCodeProperties properties = new QrCodeProperties();
    properties.setAuthBaseUrl("https://auth.example.test");

    assertDoesNotThrow(() -> new QrAuthBaseUrlStartupCheck(properties));
  }

  @Test
  void refusesToStartWithoutAnAuthBaseUrl() {
    assertThrows(
        IllegalStateException.class, () -> new QrAuthBaseUrlStartupCheck(new QrCodeProperties()));
  }

  @Test
  void refusesToStartWithAMalformedAuthBaseUrl() {
    QrCodeProperties properties = new QrCodeProperties();
    properties.setAuthBaseUrl("auth.example.test");

    assertThrows(IllegalStateException.class, () -> new QrAuthBaseUrlStartupCheck(properties));
  }
}
