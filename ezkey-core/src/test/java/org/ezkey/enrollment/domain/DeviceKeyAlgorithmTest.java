/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for license information.
 */
package org.ezkey.enrollment.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Wire vocabulary and persistence mapping of the device key algorithm (#1165). */
class DeviceKeyAlgorithmTest {

  @Test
  @DisplayName("only the exact lowercase token ec-p256 parses")
  void parsesExactTokenOnly() {
    assertEquals(Optional.of(DeviceKeyAlgorithm.EC_P256), DeviceKeyAlgorithm.fromWire("ec-p256"));
    for (String bad : new String[] {null, "", " ec-p256", "EC-P256", "EC_P256", "ed25519"}) {
      assertTrue(DeviceKeyAlgorithm.fromWire(bad).isEmpty(), "must refuse: " + bad);
    }
  }

  @Test
  @DisplayName("the converter stores the wire token and refuses an unknown stored token")
  void converterRoundTripAndFailClosed() {
    DeviceKeyAlgorithmConverter converter = new DeviceKeyAlgorithmConverter();
    assertEquals("ec-p256", converter.convertToDatabaseColumn(DeviceKeyAlgorithm.EC_P256));
    assertEquals(DeviceKeyAlgorithm.EC_P256, converter.convertToEntityAttribute("ec-p256"));
    assertEquals(null, converter.convertToEntityAttribute(null));
    assertThrows(IllegalStateException.class, () -> converter.convertToEntityAttribute("rsa"));
  }
}
