/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Annotation: SafeAuditReason
 * Description: Rejects audit reasons that contain log-unsafe characters or no letter or digit.
 */

package org.ezkey.admin.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Requires an audit reason to contain at least one letter or digit and no character {@code
 * LogSanitizer} treats as unsafe (controls, line separators, format characters).
 *
 * <p>Null and blank values are valid here so {@code @NotBlank} owns that case. A failing value is
 * rejected, not sanitized (#1788).
 *
 * @author Ezkey contributors
 * @since 2026
 */
@Documented
@Constraint(validatedBy = SafeAuditReasonValidator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface SafeAuditReason {

  /**
   * Validation message.
   *
   * @return the message
   */
  String message() default
      "Reason must contain a letter or digit and no control or format characters";

  /**
   * Validation groups.
   *
   * @return groups
   */
  Class<?>[] groups() default {};

  /**
   * Payload.
   *
   * @return payload
   */
  Class<? extends Payload>[] payload() default {};
}
