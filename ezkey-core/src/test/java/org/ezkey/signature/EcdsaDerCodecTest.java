/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: EcdsaDerCodecTest
 * Description: Unit tests for EcdsaDerCodec, focused on malformed and adversarial DER input.
 */

package org.ezkey.signature;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link EcdsaDerCodec}.
 *
 * <p><b>Test Coverage:</b>
 *
 * <ul>
 *   <li>Round-trip encode/decode for ordinary and maximal P-256 {@code r}/{@code s} values
 *   <li>Regression coverage for F-6cced8319c (CWE-789): a declared {@code INTEGER} length that
 *       exceeds the bytes actually present must be refused, not zero-padded by {@link
 *       java.util.Arrays#copyOfRange}
 *   <li>The 72-byte P-256 cap: a 73-byte buffer is refused
 * </ul>
 *
 * <p><b>Project:</b> Ezkey - Open Source Cryptographic MFA Platform
 *
 * <p><b>License:</b> MIT
 *
 * @author Ezkey contributors
 * @since 2026
 * @see EcdsaDerCodec
 */
@DisplayName("EcdsaDerCodec Tests")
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
    // The largest magnitude that still needs the 0x00 sign-padding byte: a P-256 order is just
    // under 2^256, so the 33rd byte (the 0x00 pad) is always present at this size.
    BigInteger r = BigInteger.ONE.shiftLeft(255);
    BigInteger s = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.ONE);

    byte[] der = EcdsaDerCodec.encodeSignature(r, s);
    BigInteger[] decoded = EcdsaDerCodec.decodeSignature(der);

    assertArrayEquals(new BigInteger[] {r, s}, decoded);
  }

  @Test
  @DisplayName("F-6cced8319c: refuses an r length that overruns the buffer instead of zero-padding")
  void refusesOverrunRLength() {
    // SEQUENCE(6) { INTEGER, long-form 4-byte length = 0x7FFFFFF0 (~2 GB), no value bytes follow }.
    // Before the fix, readDerLength() returned this declared length unchecked and
    // Arrays.copyOfRange(der, pos, pos + rLen) zero-padded past the 8-byte buffer to honor it,
    // allocating an array of that size instead of failing. The fix must reject this before any
    // copy, in well under a second and with no OutOfMemoryError.
    byte[] attack = {0x30, 0x06, 0x02, (byte) 0x84, 0x7F, (byte) 0xFF, (byte) 0xFF, (byte) 0xF0};

    BigInteger[] result = assertDoesNotThrow(() -> EcdsaDerCodec.decodeSignature(attack));

    assertNull(result, "An r length past the end of the buffer must be refused, not honored");
  }

  @Test
  @DisplayName("Refuses an s length that overruns the buffer (same class as F-6cced8319c, for s)")
  void refusesOverrunSLength() {
    // SEQUENCE { INTEGER r=0x01 (valid, 1 byte), INTEGER, long-form 4-byte length = 0x7FFFFFF0 }.
    byte[] attack = {
      0x30, 0x0A, 0x02, 0x01, 0x01, 0x02, (byte) 0x84, 0x7F, (byte) 0xFF, (byte) 0xFF, (byte) 0xF0
    };

    BigInteger[] result = assertDoesNotThrow(() -> EcdsaDerCodec.decodeSignature(attack));

    assertNull(result, "An s length past the end of the buffer must be refused, not honored");
  }

  @Test
  @DisplayName("Refuses a declared SEQUENCE length that overruns the buffer")
  void refusesOverrunSequenceLength() {
    // SEQUENCE, long-form 4-byte length = 0x7FFFFFF0, with only 3 bytes actually following.
    byte[] attack = {0x30, (byte) 0x84, 0x7F, (byte) 0xFF, (byte) 0xFF, (byte) 0xF0, 0x02, 0x01};

    BigInteger[] result = assertDoesNotThrow(() -> EcdsaDerCodec.decodeSignature(attack));

    assertNull(result);
  }

  @Test
  @DisplayName("Refuses a buffer larger than the maximum DER ECDSA signature size")
  void refusesOversizedBuffer() {
    byte[] oversized = new byte[200];
    oversized[0] = 0x30;

    BigInteger[] result = EcdsaDerCodec.decodeSignature(oversized);

    assertNull(result);
  }

  @Test
  @DisplayName("Refuses a 73-byte buffer, one past the P-256 DER cap")
  void refusesOneByteOverCap() {
    byte[] oversized = new byte[73];
    oversized[0] = 0x30;

    assertNull(EcdsaDerCodec.decodeSignature(oversized));
  }

  @Test
  @DisplayName("Refuses a negative length produced by overflow in the long-form length bytes")
  void refusesOverflowedNegativeLength() {
    // Long-form length with the top bit of the accumulated value set: readDerLength() yields a
    // negative int. Must be refused outright, not treated as satisfying any bound check.
    byte[] attack = {
      0x30, 0x06, 0x02, (byte) 0x84, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF
    };

    BigInteger[] result = assertDoesNotThrow(() -> EcdsaDerCodec.decodeSignature(attack));

    assertNull(result);
  }

  @Test
  @DisplayName(
      "Decoding a crafted oversized-length signature finishes quickly (no multi-GB allocation)")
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

  @Test
  @DisplayName("Rejects input shorter than the minimum viable DER signature")
  void rejectsTooShortInput() {
    assertNull(EcdsaDerCodec.decodeSignature(new byte[] {0x30, 0x02, 0x02, 0x00}));
  }

  @Test
  @DisplayName("Rejects a buffer that does not start with the SEQUENCE tag")
  void rejectsWrongLeadingTag() {
    byte[] notASequence = {0x02, 0x06, 0x02, 0x01, 0x01, 0x02, 0x01, 0x01};

    assertNull(EcdsaDerCodec.decodeSignature(notASequence));
  }
}
