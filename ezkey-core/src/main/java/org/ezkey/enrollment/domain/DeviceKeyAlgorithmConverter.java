/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for license information.
 *
 * Converter: DeviceKeyAlgorithmConverter
 * Description: Persists DeviceKeyAlgorithm as its lowercase wire token (#1165).
 */

package org.ezkey.enrollment.domain;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/** Stores {@link DeviceKeyAlgorithm} as {@code ec-p256}, not as the Java constant name. */
@Converter
public class DeviceKeyAlgorithmConverter implements AttributeConverter<DeviceKeyAlgorithm, String> {

  @Override
  public String convertToDatabaseColumn(DeviceKeyAlgorithm attribute) {
    return attribute == null ? null : attribute.wireValue();
  }

  /** An unknown stored token fails loudly: no silent fallback (fail closed). */
  @Override
  public DeviceKeyAlgorithm convertToEntityAttribute(String dbData) {
    if (dbData == null) {
      return null;
    }
    return DeviceKeyAlgorithm.fromWire(dbData)
        .orElseThrow(
            () -> new IllegalStateException("Unsupported stored device key algorithm token"));
  }
}
