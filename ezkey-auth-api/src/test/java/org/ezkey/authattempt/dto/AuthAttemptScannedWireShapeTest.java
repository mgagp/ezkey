/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.authattempt.dto;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wire shape of the scanned pull (#1892): a typed pull's response carries no eligibility key, and a
 * malformed selector is a validation failure before anything is read.
 *
 * @author Ezkey contributors
 * @since 2026
 */
@DisplayName("Scanned pull wire shape (#1892)")
class AuthAttemptScannedWireShapeTest {

  private final ObjectMapper mapper = JsonMapper.builder().build();
  private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

  @Test
  @DisplayName("typed pull response omits the eligibility key entirely")
  void typedResponse_omitsEligibilityKey() throws Exception {
    String json =
        mapper.writeValueAsString(new AuthAttemptPendingResponseDto(1, "proof", "sig", null));
    assertThat(json).doesNotContain("authAttemptAutoAcceptEligible");
  }

  @Test
  @DisplayName("scanned pull response carries the eligibility flag, true or false")
  void scannedResponse_carriesFlag() throws Exception {
    assertThat(
            mapper.writeValueAsString(new AuthAttemptPendingResponseDto(1, "proof", "sig", true)))
        .contains("\"authAttemptAutoAcceptEligible\":true");
    assertThat(
            mapper.writeValueAsString(new AuthAttemptPendingResponseDto(1, "proof", "sig", false)))
        .contains("\"authAttemptAutoAcceptEligible\":false");
  }

  @Test
  @DisplayName("a well-formed selector and an absent selector both validate")
  void goodAndAbsentSelector_validate() {
    assertThat(validator.validate(request("q3JtU1b7x0V2m9aKd8s4Zw"))).isEmpty();
    assertThat(validator.validate(request(null))).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "short",
        "q3JtU1b7x0V2m9aKd8s4Zw1",
        "q3JtU1b7x0V2m9aKd8s4Z=",
        "q3JtU1b7x0V2m9aKd8s4Z+",
        "q3JtU1b7x0V2m9aKd8s4Z|",
        " q3JtU1b7x0V2m9aKd8s4Zw"
      })
  @DisplayName("any other shape is a validation failure")
  void malformedSelector_isRejected(String selector) {
    assertThat(validator.validate(request(selector))).isNotEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"\"true\"", "1", "0", "[]", "{}"})
  @DisplayName("authAttemptAutoAccepted accepts only the true and false literals")
  void autoFlag_isStrict(String raw) {
    org.junit.jupiter.api.Assertions.assertThrows(
        tools.jackson.core.JacksonException.class,
        () ->
            mapper.readValue(
                "{\"authAttemptId\":1,\"authAttemptAccepted\":true,\"authAttemptAutoAccepted\":"
                    + raw
                    + "}",
                AuthAttemptRespondRequestDto.class));
  }

  @Test
  @DisplayName("authAttemptAutoAccepted: literals, absent and null are accepted")
  void autoFlag_literalsAbsentAndNull() throws Exception {
    assertThat(
            mapper
                .readValue(
                    "{\"authAttemptId\":1,\"authAttemptAccepted\":true,"
                        + "\"authAttemptAutoAccepted\":true}",
                    AuthAttemptRespondRequestDto.class)
                .authAttemptAutoAccepted())
        .isTrue();
    assertThat(
            mapper
                .readValue(
                    "{\"authAttemptId\":1,\"authAttemptAccepted\":true}",
                    AuthAttemptRespondRequestDto.class)
                .authAttemptAutoAccepted())
        .isNull();
    assertThat(
            mapper
                .readValue(
                    "{\"authAttemptId\":1,\"authAttemptAccepted\":true,"
                        + "\"authAttemptAutoAccepted\":null}",
                    AuthAttemptRespondRequestDto.class)
                .authAttemptAutoAccepted())
        .isNull();
  }

  private static AuthAttemptPendingRequestDto request(String selector) {
    return new AuthAttemptPendingRequestDto(1, "enroll-token", "device-token", "sig", 42, selector);
  }
}
