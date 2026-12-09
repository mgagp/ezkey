/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.enrollment.domain;

/**
 * Client-reported tier describing how the device private key material is protected on the client.
 *
 * <p>Asserted by the device at enrollment verification time (not cryptographically attested by the
 * server in the current model). Android Keystore reports all three tiers; iOS reports {@link
 * #STRONG} for a Secure Enclave key and {@link #NONE} for the simulator's software key, never
 * {@link #STANDARD}.
 */
public enum DevicePrivateKeyStorageTier {

  /**
   * Private key is not stored in hardware-backed keystore (e.g. demo device, simulators, or
   * explicit software storage).
   */
  NONE,

  /**
   * Private key in platform hardware-backed keystore without isolated StrongBox / Secure Enclave
   * class protection.
   */
  STANDARD,

  /**
   * Private key in StrongBox (Android) or equivalent strongly isolated hardware (Secure Enclave on
   * iOS).
   */
  STRONG
}
