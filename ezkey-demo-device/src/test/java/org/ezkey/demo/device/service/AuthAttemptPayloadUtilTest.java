/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.demo.device.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AuthAttemptPayloadUtilTest {

  @Test
  void buildRespondResultPayload_matches_backend_canonical_form() {
    assertThat(
            AuthAttemptPayloadUtil.buildRespondResultPayload(
                "pt", 42, "APPROVED", "Auth attempt completed"))
        .isEqualTo("pt|42|APPROVED|Auth attempt completed");
  }

  @Test
  @DisplayName("pending request payload is deviceProofToken|code, no padding")
  void pendingRequestPayload() {
    assertThat(AuthAttemptPayloadUtil.buildPendingRequestPayload("dev", 42)).isEqualTo("dev|42");
    assertThat(AuthAttemptPayloadUtil.buildPendingRequestPayload("d", 123456))
        .isEqualTo("d|123456");
  }

  @Test
  @DisplayName("pending response payload is proofToken|authAttemptId|code")
  void pendingResponsePayload() {
    assertThat(AuthAttemptPayloadUtil.buildPendingPayload("tok", 7, 42)).isEqualTo("tok|7|42");
  }

  @Test
  @DisplayName("scanned strings match the backend builders (#1892)")
  void scannedPayloads() {
    String selector = "q3JtU1b7x0V2m9aKd8s4Zw";
    assertThat(AuthAttemptPayloadUtil.buildScannedPendingRequestPayload("dev", 42, selector))
        .isEqualTo("dev|42|" + selector);
    assertThat(AuthAttemptPayloadUtil.buildScannedPendingPayload("tok", 7, 42, true))
        .isEqualTo("tok|7|42|true");
    assertThat(AuthAttemptPayloadUtil.buildScannedPendingPayload("tok", 7, 42, false))
        .isEqualTo("tok|7|42|false");
    assertThat(AuthAttemptPayloadUtil.buildAutoRespondPayload("tok")).isEqualTo("tok|true|auto");
  }
}
