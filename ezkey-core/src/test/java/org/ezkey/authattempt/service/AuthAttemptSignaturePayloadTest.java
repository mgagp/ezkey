/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.authattempt.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.ezkey.authattempt.domain.AuthenticationResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Unit tests for {@link AuthAttemptSignaturePayload} canonical payload building (NFC + format). */
@DisplayName("AuthAttemptSignaturePayload")
class AuthAttemptSignaturePayloadTest {

  @Nested
  @DisplayName("buildPendingRequestPayload")
  class BuildPendingRequestPayload {

    @Test
    void joins_device_proof_token_and_decimal_code() {
      assertThat(AuthAttemptSignaturePayload.buildPendingRequestPayload("dev", 42))
          .isEqualTo("dev|42");
    }

    @Test
    void six_digit_code_has_no_padding() {
      assertThat(AuthAttemptSignaturePayload.buildPendingRequestPayload("d", 123456))
          .isEqualTo("d|123456");
    }
  }

  @Nested
  @DisplayName("buildPendingPayload")
  class BuildPendingPayload {

    @Test
    void binds_proof_token_attempt_id_and_code() {
      assertThat(AuthAttemptSignaturePayload.buildPendingPayload("token123", 7, 42))
          .isEqualTo("token123|7|42");
    }
  }

  @Nested
  @DisplayName("buildRespondPayload")
  class BuildRespondPayload {

    @Test
    void accepted_true() {
      String payload = AuthAttemptSignaturePayload.buildRespondPayload("token", true);
      assertThat(payload).isEqualTo("token|true");
    }

    @Test
    void accepted_false() {
      String payload = AuthAttemptSignaturePayload.buildRespondPayload("token", false);
      assertThat(payload).isEqualTo("token|false");
    }
  }

  @Nested
  @DisplayName("QR sign-in builders (#1892)")
  class QrSignIn {

    private static final String SELECTOR = "q3JtU1b7x0V2m9aKd8s4Zw";

    @Test
    void scanned_pull_request_adds_the_selector_as_third_segment() {
      assertThat(AuthAttemptSignaturePayload.buildScannedPendingRequestPayload("dev", 42, SELECTOR))
          .isEqualTo("dev|42|q3JtU1b7x0V2m9aKd8s4Zw");
    }

    @Test
    void scanned_pending_answer_adds_the_literal_eligibility_as_fourth_segment() {
      assertThat(AuthAttemptSignaturePayload.buildScannedPendingPayload("tok", 7, 42, true))
          .isEqualTo("tok|7|42|true");
      assertThat(AuthAttemptSignaturePayload.buildScannedPendingPayload("tok", 7, 42, false))
          .isEqualTo("tok|7|42|false");
    }

    @Test
    void auto_respond_is_distinct_from_the_explicit_form() {
      assertThat(AuthAttemptSignaturePayload.buildAutoRespondPayload("tok"))
          .isEqualTo("tok|true|auto")
          .isNotEqualTo(AuthAttemptSignaturePayload.buildRespondPayload("tok", true));
    }

    @Test
    void the_four_existing_builders_are_unchanged_for_a_released_app() {
      assertThat(AuthAttemptSignaturePayload.buildPendingRequestPayload("dev", 42))
          .isEqualTo("dev|42");
      assertThat(AuthAttemptSignaturePayload.buildPendingPayload("tok", 7, 42))
          .isEqualTo("tok|7|42");
      assertThat(AuthAttemptSignaturePayload.buildRespondPayload("tok", true))
          .isEqualTo("tok|true");
      assertThat(
              AuthAttemptSignaturePayload.buildRespondResultPayload(
                  "tok", 7, AuthenticationResult.APPROVED, "ok"))
          .isEqualTo("tok|7|APPROVED|ok");
    }

    @Test
    void no_string_of_one_endpoint_can_be_read_as_another_form() {
      // Device-signed pulls: typed has 2 segments, scanned 3 (the third is the selector).
      // Integration-signed pending: typed has 3 segments, scanned 4.
      // Device-signed respond: explicit 2, auto 3 (the third is the literal auto, which a pull
      // string cannot carry in that position, and the second segment is "true", not a number).
      assertThat(
              AuthAttemptSignaturePayload.buildScannedPendingRequestPayload("t", 42, SELECTOR)
                  .split("\\|"))
          .hasSize(3);
      assertThat(AuthAttemptSignaturePayload.buildAutoRespondPayload("t").split("\\|"))
          .containsExactly("t", "true", "auto");
    }
  }

  @Nested
  @DisplayName("buildRespondResultPayload")
  class BuildRespondResultPayload {

    @Test
    void approved_with_all_fields() {
      String payload =
          AuthAttemptSignaturePayload.buildRespondResultPayload(
              "pt", 99, AuthenticationResult.APPROVED, "Done");
      assertThat(payload).isEqualTo("pt|99|APPROVED|Done");
    }

    @Test
    void failed_empty_proof_token_and_null_id_use_empty_segments() {
      String payload =
          AuthAttemptSignaturePayload.buildRespondResultPayload(
              null, null, AuthenticationResult.FAILED, "Auth attempt record not found");
      assertThat(payload).isEqualTo("||FAILED|Auth attempt record not found");
    }

    @Test
    void nfc_normalizes_message() {
      String payload =
          AuthAttemptSignaturePayload.buildRespondResultPayload(
              "", 1, AuthenticationResult.DENIED, "café");
      assertThat(payload).isEqualTo("|1|DENIED|café");
    }
  }

  @Nested
  @DisplayName("nfcOrEmpty")
  class NfcOrEmpty {

    @Test
    void null_returns_empty() {
      assertThat(AuthAttemptSignaturePayload.nfcOrEmpty(null)).isEmpty();
    }

    @Test
    void non_null_returns_nfc_normalized() {
      String s = "café";
      assertThat(AuthAttemptSignaturePayload.nfcOrEmpty(s)).isEqualTo("café");
    }
  }
}
