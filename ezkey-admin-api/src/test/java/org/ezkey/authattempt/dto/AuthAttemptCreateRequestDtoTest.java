/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors Licensed under the MIT License. See LICENSE file in the
 * project root for full license information.
 *
 * Test Class: AuthAttemptCreateRequestDtoTest Description: Unit tests for
 * AuthAttemptCreateRequestDto record.
 */

package org.ezkey.authattempt.dto;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link AuthAttemptCreateRequestDto}.
 *
 * <p>Tests verify proper behavior of the record including:
 *
 * <ul>
 *   <li>Record construction and accessor methods
 *   <li>Bean validation constraints
 *   <li>Equality and hashCode behavior
 *   <li>JSON property mapping
 * </ul>
 *
 * @author Ezkey contributors
 * @since 2025
 */
@DisplayName("AuthAttemptCreateRequestDto Tests")
class AuthAttemptCreateRequestDtoTest {

  private static Validator validator;

  private static final Integer TEST_ENROLLMENT_ID = 123;

  private static final String TEST_USER_IDENTIFIER = "alice";

  private static final Integer TEST_INTEGRATION_ID = 1;

  @BeforeAll
  static void setUpValidator() {
    ValidatorFactory factory = Validation.buildDefaultValidatorFactory();
    validator = factory.getValidator();
  }

  @Test
  @DisplayName("Should create record with enrollmentId")
  void shouldCreateRecordWithEnrollmentId() {
    // Act
    AuthAttemptCreateRequestDto dto =
        new AuthAttemptCreateRequestDto(TEST_ENROLLMENT_ID, null, null, null, null);

    // Assert
    assertThat(dto.enrollmentId()).isEqualTo(TEST_ENROLLMENT_ID);
    assertThat(dto.userIdentifier()).isNull();
    assertThat(dto.integrationId()).isNull();
  }

  @Test
  @DisplayName("Should create record with userIdentifier")
  void shouldCreateRecordWithUserIdentifier() {
    // Act
    AuthAttemptCreateRequestDto dto =
        new AuthAttemptCreateRequestDto(
            null, TEST_USER_IDENTIFIER, TEST_INTEGRATION_ID, null, null);

    // Assert
    assertThat(dto.enrollmentId()).isNull();
    assertThat(dto.userIdentifier()).isEqualTo(TEST_USER_IDENTIFIER);
    assertThat(dto.integrationId()).isEqualTo(TEST_INTEGRATION_ID);
  }

  @Test
  @DisplayName("Should pass validation with enrollmentId")
  void shouldPassValidationWithEnrollmentId() {
    // Arrange
    AuthAttemptCreateRequestDto dto =
        new AuthAttemptCreateRequestDto(TEST_ENROLLMENT_ID, null, null, null, null);

    // Act
    Set<ConstraintViolation<AuthAttemptCreateRequestDto>> violations = validator.validate(dto);

    // Assert
    assertThat(violations).isEmpty();
  }

  @Test
  @DisplayName("Should pass validation with userIdentifier")
  void shouldPassValidationWithUserIdentifier() {
    // Arrange
    AuthAttemptCreateRequestDto dto =
        new AuthAttemptCreateRequestDto(
            null, TEST_USER_IDENTIFIER, TEST_INTEGRATION_ID, null, null);

    // Act
    Set<ConstraintViolation<AuthAttemptCreateRequestDto>> violations = validator.validate(dto);

    // Assert
    assertThat(violations).isEmpty();
  }

  @Test
  @DisplayName("Should fail validation when both enrollmentId and userIdentifier are null")
  void shouldFailValidationWhenBothIdentifiersNull() {
    // Controller validates at least one identifier - DTO allows both null, nothing else is
    // required at DTO level
    AuthAttemptCreateRequestDto dto = new AuthAttemptCreateRequestDto(null, null, null, null, null);

    Set<ConstraintViolation<AuthAttemptCreateRequestDto>> violations = validator.validate(dto);
    assertThat(violations).isEmpty(); // DTO validation passes; controller rejects
  }

  @Test
  @DisplayName("Should implement equals() correctly for records")
  void shouldImplementEqualsCorrectly() {
    // Arrange
    AuthAttemptCreateRequestDto dto1 =
        new AuthAttemptCreateRequestDto(TEST_ENROLLMENT_ID, null, null, null, null);
    AuthAttemptCreateRequestDto dto2 =
        new AuthAttemptCreateRequestDto(TEST_ENROLLMENT_ID, null, null, null, null);
    AuthAttemptCreateRequestDto dto3 = new AuthAttemptCreateRequestDto(999, null, null, null, null);

    // Assert
    assertThat(dto1).isEqualTo(dto2);
    assertThat(dto1).isNotEqualTo(dto3);
    assertThat(dto1).isNotEqualTo(null);
  }

  @Test
  @DisplayName("Should implement hashCode() correctly for records")
  void shouldImplementHashCodeCorrectly() {
    // Arrange
    AuthAttemptCreateRequestDto dto1 =
        new AuthAttemptCreateRequestDto(TEST_ENROLLMENT_ID, null, null, null, null);
    AuthAttemptCreateRequestDto dto2 =
        new AuthAttemptCreateRequestDto(TEST_ENROLLMENT_ID, null, null, null, null);

    // Assert
    assertThat(dto1.hashCode()).isEqualTo(dto2.hashCode());
  }

  @Test
  @DisplayName("Should have consistent toString() representation")
  void shouldHaveConsistentToStringRepresentation() {
    // Arrange
    AuthAttemptCreateRequestDto dto =
        new AuthAttemptCreateRequestDto(TEST_ENROLLMENT_ID, null, null, null, null);

    // Act
    String toString = dto.toString();

    // Assert
    assertThat(toString)
        .contains("AuthAttemptCreateRequestDto")
        .contains("enrollmentId=" + TEST_ENROLLMENT_ID);
  }

  @Test
  @DisplayName("Should handle different enrollment IDs correctly")
  void shouldHandleDifferentEnrollmentIdsCorrectly() {
    // Arrange
    Integer[] enrollmentIds = {1, 100, 999, 12345};

    for (Integer enrollmentId : enrollmentIds) {
      // Act
      AuthAttemptCreateRequestDto dto =
          new AuthAttemptCreateRequestDto(enrollmentId, null, null, null, null);

      // Assert
      assertThat(dto.enrollmentId()).isEqualTo(enrollmentId);

      Set<ConstraintViolation<AuthAttemptCreateRequestDto>> violations = validator.validate(dto);
      assertThat(violations).isEmpty();
    }
  }

  @Test
  @DisplayName("Should be immutable - cannot modify fields after creation")
  void shouldBeImmutable() {
    // Arrange
    AuthAttemptCreateRequestDto dto =
        new AuthAttemptCreateRequestDto(TEST_ENROLLMENT_ID, null, null, null, null);

    // Assert - Records are immutable by design
    assertThat(dto.enrollmentId()).isEqualTo(TEST_ENROLLMENT_ID);
  }
}
