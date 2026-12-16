/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Enum: DeviceKeyAlgorithm
 * Description: Device signing algorithm identifiers carried on the wire and stored per enrollment.
 */

package org.ezkey.enrollment.domain;

import java.util.Optional;

/**
 * Algorithm of the device key pair, named on the wire by {@code deviceKeyAlgorithm} (#1165).
 *
 * <p>Tokens are lowercase, like {@code integrationKeyAlgorithm} ({@code ed25519}). The identifier
 * is part of the signed verify-device canonical line, persisted on the enrollment, and selects the
 * verification routine for pending and respond. An unknown or missing value is refused (fail
 * closed): there is no default and no guess.
 *
 * <p>Adding a value (for example a hybrid) means adding a constant here, a branch in {@code
 * SignatureService#validateDeviceSignature}, and a new row in the contract docs.
 */
public enum DeviceKeyAlgorithm {

  /** ECDSA with SHA-256 over EC P-256; X.509 SPKI public key, DER signature. */
  EC_P256("ec-p256");

  private final String wireValue;

  DeviceKeyAlgorithm(String wireValue) {
    this.wireValue = wireValue;
  }

  /**
   * Returns the exact lowercase token used on the wire and in the database.
   *
   * @return the wire token
   */
  public String wireValue() {
    return wireValue;
  }

  /**
   * Parses a wire token. Matching is exact and case-sensitive: no trimming, no case folding.
   *
   * @param value the token received, may be null
   * @return the algorithm, or empty when the value is null or not a supported token
   */
  public static Optional<DeviceKeyAlgorithm> fromWire(String value) {
    if (value == null) {
      return Optional.empty();
    }
    for (DeviceKeyAlgorithm a : values()) {
      if (a.wireValue.equals(value)) {
        return Optional.of(a);
      }
    }
    return Optional.empty();
  }
}
