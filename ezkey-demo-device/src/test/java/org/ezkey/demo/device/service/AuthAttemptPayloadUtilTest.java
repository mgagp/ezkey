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
}
