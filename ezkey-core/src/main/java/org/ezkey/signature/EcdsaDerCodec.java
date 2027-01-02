/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Minimal ASN.1 DER encode/decode for ECDSA signatures (SEQUENCE of two INTEGER r, s).
 * Used so the backend can normalize ECDSA signatures to low-S without Bouncy Castle.
 */
package org.ezkey.signature;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.util.Arrays;

/**
 * JDK-only ECDSA signature DER helpers (secp256r1 and other ECDSA use).
 *
 * <p>This is the reference copy. Two mirrors must receive every fix to the decoder: Demo Device
 * {@code ezkey-demo-device/.../service/EcdsaDerCodec.java} and Android {@code
 * ezkey_mobile/android/.../crypto/EcdsaDerCodec.kt} (#1955, #1967). iOS has no copy.
 */
final class EcdsaDerCodec {

  private EcdsaDerCodec() {}

  /**
   * The largest DER signature this decoder accepts (bytes), sized for the one curve every caller
   * uses today ({@link org.ezkey.enrollment.domain.DeviceKeyAlgorithm#EC_P256}): a P-256 {@code r}
   * and {@code s} are each at most 33 bytes (a leading 0x00 pad plus 32 value bytes), each as a
   * short-form {@code INTEGER} (tag + 1-byte length + value = 35 bytes), under an outer {@code
   * SEQUENCE} whose 70-byte content also fits a short-form length (tag + length = 2 bytes): 2 * 35
   * + 2 = 72. Raise this, with the reasoning above redone for the new curve, before this codec
   * serves a larger one (for example P-521, whose signatures need 141 bytes and a long-form outer
   * length) — do not widen it speculatively (CWE-789; F-6cced8319c).
   */
  private static final int MAX_DER_SIGNATURE_LENGTH = 72;

  /**
   * Decodes an ECDSA DER signature into {@code r} and {@code s} components.
   *
   * <p><b>Security Note:</b> This method uses a broad {@code catch (RuntimeException)}
   * intentionally to handle malformed or malicious DER input safely. Any parsing exception (e.g.,
   * {@code ArrayIndexOutOfBoundsException}, {@code IllegalArgumentException}) returns {@code null}
   * without revealing structural details about the failure. This prevents attackers from probing
   * the parser to infer valid signature structure.
   *
   * <p>Every declared length ({@code seqLen}, {@code rLen}, {@code sLen}) is checked against the
   * bytes actually remaining in {@code der} before any copy: {@link Arrays#copyOfRange} silently
   * zero-pads past the end of the source array instead of failing, so an unchecked length let a
   * single small request drive a multi-gigabyte allocation (CWE-789; F-6cced8319c).
   *
   * @param der DER-encoded ECDSA signature bytes
   * @return array of [r, s] as {@code BigInteger}, or {@code null} if decoding fails
   */
  static BigInteger[] decodeSignature(byte[] der) {
    try {
      if (der.length < 8 || der.length > MAX_DER_SIGNATURE_LENGTH || der[0] != 0x30) {
        return null;
      }
      int pos = 1;
      int seqLen = readDerLength(der, pos);
      int seqLenFieldSize = lengthFieldSize(der[pos]);
      pos += seqLenFieldSize;
      if (seqLen < 0 || seqLen > der.length - pos) {
        return null;
      }
      if (der[pos++] != 0x02) {
        return null;
      }
      int rLen = readDerLength(der, pos);
      int rLenFieldSize = lengthFieldSize(der[pos]);
      pos += rLenFieldSize;
      if (rLen < 0 || rLen > der.length - pos) {
        return null;
      }
      byte[] rBytes = Arrays.copyOfRange(der, pos, pos + rLen);
      pos += rLen;
      BigInteger r = new BigInteger(1, rBytes);
      if (der[pos++] != 0x02) {
        return null;
      }
      int sLen = readDerLength(der, pos);
      int sLenFieldSize = lengthFieldSize(der[pos]);
      pos += sLenFieldSize;
      if (sLen < 0 || sLen > der.length - pos) {
        return null;
      }
      byte[] sBytes = Arrays.copyOfRange(der, pos, pos + sLen);
      BigInteger s = new BigInteger(1, sBytes);
      return new BigInteger[] {r, s};
    } catch (RuntimeException e) { // CHECKSTYLE IGNORE IllegalCatch
      return null;
    }
  }

  static byte[] encodeSignature(BigInteger r, BigInteger s) {
    byte[] rDer = encodeInteger(r);
    byte[] sDer = encodeInteger(s);
    int contentLen = rDer.length + sDer.length;
    ByteArrayOutputStream out = new ByteArrayOutputStream(2 + contentLen);
    out.write(0x30);
    writeDerLength(out, contentLen);
    out.writeBytes(rDer);
    out.writeBytes(sDer);
    return out.toByteArray();
  }

  private static int readDerLength(byte[] der, int idx) {
    int b = der[idx] & 0xFF;
    if ((b & 0x80) == 0) {
      return b;
    }
    int n = b & 0x7F;
    int len = 0;
    for (int i = 0; i < n; i++) {
      len = (len << 8) | (der[idx + 1 + i] & 0xFF);
    }
    return len;
  }

  private static int lengthFieldSize(int firstByte) {
    int b = firstByte & 0xFF;
    if ((b & 0x80) == 0) {
      return 1;
    }
    return 1 + (b & 0x7F);
  }

  private static byte[] encodeInteger(BigInteger v) {
    byte[] bits = v.toByteArray();
    if (bits[0] < 0) {
      byte[] padded = new byte[bits.length + 1];
      padded[0] = 0;
      System.arraycopy(bits, 0, padded, 1, bits.length);
      bits = padded;
    }
    ByteArrayOutputStream out = new ByteArrayOutputStream(2 + bits.length);
    out.write(0x02);
    writeDerLength(out, bits.length);
    out.writeBytes(bits);
    return out.toByteArray();
  }

  private static void writeDerLength(ByteArrayOutputStream out, int len) {
    if (len < 0x80) {
      out.write(len);
      return;
    }
    byte[] bytes = BigInteger.valueOf(len).toByteArray();
    int start = bytes[0] == 0 ? 1 : 0;
    int blen = bytes.length - start;
    out.write(0x80 | blen);
    out.write(bytes, start, blen);
  }
}
