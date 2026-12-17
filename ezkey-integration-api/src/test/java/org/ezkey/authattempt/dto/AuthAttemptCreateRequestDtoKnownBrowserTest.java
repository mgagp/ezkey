/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.authattempt.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code knownBrowser} is a strict optional boolean on the Integration API create request (#1892):
 * the literals {@code true} and {@code false} only, absent means no signal.
 *
 * @author Ezkey contributors
 * @since 2026
 */
@DisplayName("AuthAttemptCreateRequestDto strict knownBrowser (#1892)")
class AuthAttemptCreateRequestDtoKnownBrowserTest {

  private final ObjectMapper mapper = JsonMapper.builder().build();

  @Test
  @DisplayName("absent → null (no signal)")
  void absent_isNull() throws Exception {
    AuthAttemptCreateRequestDto dto =
        mapper.readValue("{\"enrollmentId\":1}", AuthAttemptCreateRequestDto.class);
    assertThat(dto.knownBrowser()).isNull();
  }

  @Test
  @DisplayName("true and false literals are accepted")
  void literals_accepted() throws Exception {
    assertThat(
            mapper
                .readValue(
                    "{\"enrollmentId\":1,\"knownBrowser\":true}", AuthAttemptCreateRequestDto.class)
                .knownBrowser())
        .isTrue();
    assertThat(
            mapper
                .readValue(
                    "{\"enrollmentId\":1,\"knownBrowser\":false}",
                    AuthAttemptCreateRequestDto.class)
                .knownBrowser())
        .isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"null", "\"true\"", "1", "0", "\"yes\"", "[]", "{}"})
  @DisplayName("null, strings, numbers and structures are rejected")
  void nonLiterals_rejected(String raw) {
    assertThatThrownBy(() ->
            mapper.readValue(
                "{\"enrollmentId\":1,\"knownBrowser\":" + raw + "}",
                AuthAttemptCreateRequestDto.class))
        .isInstanceOf(JacksonException.class);
  }
}
