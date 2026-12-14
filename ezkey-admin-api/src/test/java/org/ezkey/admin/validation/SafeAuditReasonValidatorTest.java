/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: SafeAuditReasonValidatorTest
 * Description: Audit-reason edges the re-enroll HTTP test does not lock (#1788).
 */

package org.ezkey.admin.validation;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.util.List;
import org.ezkey.enrollment.dto.EnrollmentReenrollRequestDto;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Locks {@link SafeAuditReason} on the re-enroll request: trim is what counts for length, a reason
 * needs a letter or digit, and a log-unsafe character is not reported as a length problem.
 *
 * <p>The re-enroll web test rejects a sample of bad reasons with HTTP 400 and does not check which
 * rule fired, nor a reason whose raw length and trimmed length disagree (#1788).
 *
 * @since 2026
 */
class SafeAuditReasonValidatorTest {

  private static final String LENGTH = "Reason must be between 10 and 500 characters";

  private static final String CONTENT =
      "Reason must contain a letter or digit and no control or format characters";

  /** Deseret capital letter long I (U+10400), one supplementary-plane letter. */
  private static final String DESERET_LETTER = Character.toString(0x10400);

  private static ValidatorFactory factory;

  private static Validator validator;

  @BeforeAll
  static void setUp() {
    factory = Validation.buildDefaultValidatorFactory();
    validator = factory.getValidator();
  }

  @AfterAll
  static void tearDown() {
    factory.close();
  }

  @Test
  @DisplayName("null is NotBlank's case: SafeAuditReason adds no second message")
  void nullReasonIsOwnedByNotBlank() {
    assertThat(reasonMessages(null)).containsExactly("Reason is required");
  }

  @Test
  @DisplayName("ten letters, a letter among punctuation, and exactly 500 letters pass")
  void boundariesThatPass() {
    assertThat(reasonMessages("1234567890")).isEmpty();
    assertThat(reasonMessages("----a-----")).isEmpty();
    assertThat(reasonMessages("é".repeat(10))).isEmpty();
    assertThat(reasonMessages("a".repeat(500))).isEmpty();
    assertThat(reasonMessages("   " + "a".repeat(500) + "   ")).isEmpty();
  }

  @Test
  @DisplayName("a supplementary-plane letter counts; the code-point walk must not skip it")
  void supplementaryPlaneLetterCounts() {
    assertThat(DESERET_LETTER.codePoints().count()).isEqualTo(1);
    assertThat(reasonMessages(DESERET_LETTER.repeat(5))).isEmpty();
  }

  @Test
  @DisplayName("length uses the trimmed value, so padding cannot hide a short or a 500-char reason")
  void lengthIsMeasuredAfterTrim() {
    assertThat(reasonMessages("   " + "a".repeat(9) + "   ")).containsExactly(LENGTH);
    assertThat(reasonMessages("a".repeat(501))).containsExactly(LENGTH);
    assertThat(reasonMessages("   " + "a".repeat(501) + "   ")).containsExactly(LENGTH);
  }

  @Test
  @DisplayName("punctuation and emoji of a legal length fail the letter-or-digit rule")
  void punctuationAndSymbolsAreRejected() {
    assertThat(reasonMessages("-".repeat(10))).containsExactly(CONTENT);
    assertThat(reasonMessages("-".repeat(500))).containsExactly(CONTENT);
    assertThat(reasonMessages(Character.toString(0x1F600).repeat(5))).containsExactly(CONTENT);
  }

  @Test
  @DisplayName("a control or format character is not reported as a length error")
  void unsafeCharacterIsNotALengthError() {
    assertThat(reasonMessages("1234567890\n")).containsExactly(CONTENT);
    assertThat(reasonMessages("\n" + "a".repeat(500))).containsExactly(CONTENT);
    assertThat(reasonMessages("12345" + Character.toString(0x202A) + "67890"))
        .containsExactly(CONTENT);
  }

  private static List<String> reasonMessages(String reason) {
    EnrollmentReenrollRequestDto dto =
        new EnrollmentReenrollRequestDto("Ada phone", null, null, null, null, reason);
    return validator.validate(dto).stream()
        .filter(violation -> "reason".equals(violation.getPropertyPath().toString()))
        .map(ConstraintViolation::getMessage)
        .toList();
  }
}
