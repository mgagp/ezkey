/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: EcdsaDerCodecTest
 * Description: Demo Device DER decoder must refuse the same adversarial lengths as ezkey-core.
 */

package org.ezkey.demo.device.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for the Demo Device mirror of {@code org.ezkey.signature.EcdsaDerCodec}.
 *
 * <p>The Auth API length guards from F-6cced8319c must hold here too: {@code
 * DeviceCryptoService.validateSignature} feeds caller-supplied DER into this decoder before the
 * low-S check.
 *
 * @since 2026
 */
@DisplayName("Demo Device EcdsaDerCodec Tests")
class EcdsaDerCodecTest {

  @Test
  @DisplayName("Round-trips ordinary r/s values")
  void roundTripsOrdinaryValues() {
    BigInteger r = BigInteger.valueOf(12345);
    BigInteger s = BigInteger.valueOf(67890);

    byte[] der = EcdsaDerCodec.encodeSignature(r, s);
    BigInteger[] decoded = EcdsaDerCodec.decodeSignature(der);

    assertArrayEquals(new BigInteger[] {r, s}, decoded);
  }

  @Test
  @DisplayName("Round-trips the largest P-256 r/s values (33-byte INTEGER, sign-padded)")
  void roundTripsMaximalP256Values() {
    BigInteger r = BigInteger.ONE.shiftLeft(255);
    BigInteger s = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.ONE);

    byte[] der = EcdsaDerCodec.encodeSignature(r, s);
    BigInteger[] decoded = EcdsaDerCodec.decodeSignature(der);

    assertArrayEquals(new BigInteger[] {r, s}, decoded);
    assertTrue(der.length <= 72, "A maximal P-256 signature must stay within the 72-byte cap");
  }

  @Test
  @DisplayName("F-6cced8319c: refuses an r length that overruns the buffer instead of zero-padding")
  void refusesOverrunRLength() {
    byte[] attack = {0x30, 0x06, 0x02, (byte) 0x84, 0x7F, (byte) 0xFF, (byte) 0xFF, (byte) 0xF0};

    BigInteger[] result = assertDoesNotThrow(() -> EcdsaDerCodec.decodeSignature(attack));

    assertNull(result, "An r length past the end of the buffer must be refused, not honored");
  }

  @Test
  @DisplayName("Refuses an s length that overruns the buffer")
  void refusesOverrunSLength() {
    byte[] attack = {
      0x30, 0x0A, 0x02, 0x01, 0x01, 0x02, (byte) 0x84, 0x7F, (byte) 0xFF, (byte) 0xFF, (byte) 0xF0
    };

    BigInteger[] result = assertDoesNotThrow(() -> EcdsaDerCodec.decodeSignature(attack));

    assertNull(result, "An s length past the end of the buffer must be refused, not honored");
  }

  @Test
  @DisplayName("Refuses a declared SEQUENCE length that overruns the buffer")
  void refusesOverrunSequenceLength() {
    byte[] attack = {0x30, (byte) 0x84, 0x7F, (byte) 0xFF, (byte) 0xFF, (byte) 0xF0, 0x02, 0x01};

    assertNull(assertDoesNotThrow(() -> EcdsaDerCodec.decodeSignature(attack)));
  }

  @Test
  @DisplayName("Refuses a buffer larger than the maximum DER ECDSA signature size")
  void refusesOversizedBuffer() {
    byte[] oversized = new byte[73];
    oversized[0] = 0x30;

    assertNull(EcdsaDerCodec.decodeSignature(oversized));
  }

  @Test
  @DisplayName("Refuses a negative length produced by overflow in the long-form length bytes")
  void refusesOverflowedNegativeLength() {
    byte[] attack = {
      0x30, 0x06, 0x02, (byte) 0x84, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF
    };

    assertNull(assertDoesNotThrow(() -> EcdsaDerCodec.decodeSignature(attack)));
  }

  @Test
  @DisplayName("Decoding a crafted oversized-length signature finishes quickly")
  void decodingOverrunLengthIsFast() {
    byte[] attack = {0x30, 0x06, 0x02, (byte) 0x84, 0x7F, (byte) 0xFF, (byte) 0xFF, (byte) 0xF0};

    long startNanos = System.nanoTime();
    EcdsaDerCodec.decodeSignature(attack);
    long elapsedMillis = (System.nanoTime() - startNanos) / 1_000_000;

    assertTrue(
        elapsedMillis < 1000,
        "Decoding a crafted oversized length must not attempt a large allocation (took "
            + elapsedMillis
            + " ms)");
  }
}
