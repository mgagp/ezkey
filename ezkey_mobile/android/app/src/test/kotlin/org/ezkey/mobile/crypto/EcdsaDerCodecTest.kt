/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Android DER decoder must refuse the same adversarial lengths as ezkey-core (F-6cced8319c).
 */

package org.ezkey.mobile.crypto

import java.math.BigInteger
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

/**
 * JVM unit tests for the Android mirror of ezkey-core {@code EcdsaDerCodec}.
 *
 * [EcdsaLowS.isCanonicalLowS] feeds caller-supplied DER into this decoder before the low-S check.
 */
@DisplayName("Android EcdsaDerCodec")
class EcdsaDerCodecTest {

  @Test
  @DisplayName("round-trips ordinary r/s values")
  fun roundTripsOrdinaryValues() {
    val r = BigInteger.valueOf(12345)
    val s = BigInteger.valueOf(67890)

    val der = EcdsaDerCodec.encodeSignature(r, s)
    val decoded = EcdsaDerCodec.decodeSignature(der)

    assertArrayEquals(arrayOf(r, s), decoded)
  }

  @Test
  @DisplayName("round-trips the largest P-256 r/s values")
  fun roundTripsMaximalP256Values() {
    val r = BigInteger.ONE.shiftLeft(255)
    val s = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.ONE)

    val der = EcdsaDerCodec.encodeSignature(r, s)
    val decoded = EcdsaDerCodec.decodeSignature(der)

    assertArrayEquals(arrayOf(r, s), decoded)
    assertTrue(der.size <= 72, "A maximal P-256 signature must stay within the 72-byte cap")
  }

  @Test
  @DisplayName("F-6cced8319c: refuses an r length that overruns the buffer")
  fun refusesOverrunRLength() {
    val attack =
        byteArrayOf(0x30, 0x06, 0x02, 0x84.toByte(), 0x7F, 0xFF.toByte(), 0xFF.toByte(), 0xF0.toByte())

    val result = EcdsaDerCodec.decodeSignature(attack)

    assertNull(result, "An r length past the end of the buffer must be refused, not honored")
  }

  @Test
  @DisplayName("refuses an s length that overruns the buffer")
  fun refusesOverrunSLength() {
    val attack =
        byteArrayOf(
            0x30,
            0x0A,
            0x02,
            0x01,
            0x01,
            0x02,
            0x84.toByte(),
            0x7F,
            0xFF.toByte(),
            0xFF.toByte(),
            0xF0.toByte(),
        )

    val result = EcdsaDerCodec.decodeSignature(attack)

    assertNull(result, "An s length past the end of the buffer must be refused, not honored")
  }

  @Test
  @DisplayName("refuses a declared SEQUENCE length that overruns the buffer")
  fun refusesOverrunSequenceLength() {
    val attack =
        byteArrayOf(0x30, 0x84.toByte(), 0x7F, 0xFF.toByte(), 0xFF.toByte(), 0xF0.toByte(), 0x02, 0x01)

    assertNull(EcdsaDerCodec.decodeSignature(attack))
  }

  @Test
  @DisplayName("refuses a buffer larger than the maximum DER ECDSA signature size")
  fun refusesOversizedBuffer() {
    val oversized = ByteArray(73)
    oversized[0] = 0x30

    assertNull(EcdsaDerCodec.decodeSignature(oversized))
  }

  @Test
  @DisplayName("refuses a negative length produced by overflow in the long-form length bytes")
  fun refusesOverflowedNegativeLength() {
    val attack =
        byteArrayOf(
            0x30,
            0x06,
            0x02,
            0x84.toByte(),
            0xFF.toByte(),
            0xFF.toByte(),
            0xFF.toByte(),
            0xFF.toByte(),
        )

    assertNull(EcdsaDerCodec.decodeSignature(attack))
  }

  @Test
  @DisplayName("isCanonicalLowS rejects the crafted length without treating it as low-S")
  fun canonicalLowSRejectsCraftedLength() {
    val attack =
        byteArrayOf(0x30, 0x06, 0x02, 0x84.toByte(), 0x7F, 0xFF.toByte(), 0xFF.toByte(), 0xF0.toByte())

    assertFalse(EcdsaLowS.isCanonicalLowS(attack, EcdsaLowS.SECP256R1_ORDER))
  }

  @Test
  @DisplayName("decoding a crafted oversized-length signature finishes quickly")
  fun decodingOverrunLengthIsFast() {
    val attack =
        byteArrayOf(0x30, 0x06, 0x02, 0x84.toByte(), 0x7F, 0xFF.toByte(), 0xFF.toByte(), 0xF0.toByte())

    val startNanos = System.nanoTime()
    EcdsaDerCodec.decodeSignature(attack)
    val elapsedMillis = (System.nanoTime() - startNanos) / 1_000_000

    assertTrue(
        elapsedMillis < 1000,
        "Decoding a crafted oversized length must not attempt a large allocation (took " +
            elapsedMillis +
            " ms)",
    )
  }
}
