/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Class: ProtocolGenerations
 * Description: Protocol generations this Auth API speaks with devices.
 */

package org.ezkey.auth.protocol;

import java.util.List;

/**
 * The generations of the Auth API ↔ device protocol that this server supports (ADR-0023, #2036).
 *
 * <p>A generation is one incompatible wire contract, not a product version. The device names its
 * generation in the {@value #HEADER} request header. The header is not signed: it selects a
 * contract and never proves anything.
 *
 * @since 2026
 */
public final class ProtocolGenerations {

  /** Request header that carries the protocol generation of the device. */
  public static final String HEADER = "Ezkey-Protocol-Generation";

  /** Supported generations, in ascending order. A request without the header means generation 1. */
  public static final List<Integer> SUPPORTED = List.of(1);

  private ProtocolGenerations() {}

  /**
   * Tells whether a header value names a supported generation. Only the plain decimal form is
   * accepted: {@code 01}, {@code +1} and {@code 1, 1} are not.
   *
   * @param headerValue raw header value
   * @return true when the value is exactly a supported generation
   */
  static boolean isSupported(String headerValue) {
    return SUPPORTED.stream().anyMatch(generation -> generation.toString().equals(headerValue));
  }
}
