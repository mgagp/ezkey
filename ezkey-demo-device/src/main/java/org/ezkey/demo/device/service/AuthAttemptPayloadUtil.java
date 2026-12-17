/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Canonical payload builder for Pending (verify integration signature) and Respond (device sign).
 * Must match backend format: see docs/AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md and
 * ezkey-core AuthAttemptSignaturePayload.
 */

package org.ezkey.demo.device.service;

import java.text.Normalizer;

/**
 * Builds canonical signature payloads for auth attempt Pending and Respond. Uses Unicode NFC for
 * the respond-result message and pipe-separated format (UTF-8).
 */
public final class AuthAttemptPayloadUtil {

  private static final String SEP = "|";
  private static final String TRUE = "true";
  private static final String FALSE = "false";

  private AuthAttemptPayloadUtil() {}

  /**
   * Builds the payload the device must sign for the Pending request. Format: deviceProofToken|code
   * (the decimal code the person typed, no padding).
   */
  public static String buildPendingRequestPayload(String deviceProofToken, int code) {
    return deviceProofToken + SEP + code;
  }

  /**
   * Builds the payload that the integration signed for the Pending response. Used to verify the
   * integration signature. Format: proofToken|authAttemptId|code.
   */
  public static String buildPendingPayload(String proofToken, int authAttemptId, int code) {
    return proofToken + SEP + authAttemptId + SEP + code;
  }

  /**
   * Builds the payload the device must sign for the Respond request. Format: proofToken|accepted.
   */
  public static String buildRespondPayload(String proofToken, boolean accepted) {
    String acceptedStr = accepted ? TRUE : FALSE;
    return proofToken + SEP + acceptedStr;
  }

  /**
   * Payload the device signs for a scanned pull (#1892). Format: deviceProofToken|code|selector,
   * the selector being the 22-character string from the QR text.
   */
  public static String buildScannedPendingRequestPayload(
      String deviceProofToken, int code, String selector) {
    return deviceProofToken + SEP + code + SEP + selector;
  }

  /**
   * Payload the integration signs for a scanned pull answer (#1892). Format:
   * proofToken|authAttemptId|code|eligible.
   */
  public static String buildScannedPendingPayload(
      String proofToken, int authAttemptId, int code, boolean eligible) {
    return proofToken + SEP + authAttemptId + SEP + code + SEP + (eligible ? TRUE : FALSE);
  }

  /** Payload the device signs for the automatic respond (#1892). Format: proofToken|true|auto. */
  public static String buildAutoRespondPayload(String proofToken) {
    return proofToken + SEP + TRUE + SEP + "auto";
  }

  /**
   * Payload the integration signs for the Respond HTTP response. Must match backend
   * AuthAttemptSignaturePayload.buildRespondResultPayload (proofToken|authAttemptId|result|message;
   * NFC on message). See docs/AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md.
   */
  public static String buildRespondResultPayload(
      String proofToken, Integer authAttemptId, String resultName, String message) {
    String pt = proofToken != null ? proofToken : "";
    String idStr = authAttemptId != null ? String.valueOf(authAttemptId) : "";
    String res = resultName != null ? resultName : "";
    String msg = nfcOrEmpty(message);
    return pt + SEP + idStr + SEP + res + SEP + msg;
  }

  private static String nfcOrEmpty(String s) {
    if (s == null) {
      return "";
    }
    return Normalizer.normalize(s, Normalizer.Form.NFC);
  }
}
