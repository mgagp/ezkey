/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Validator: SafeAuditReasonValidator
 * Description: Applies the SafeAuditReason constraint.
 */

package org.ezkey.admin.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import org.ezkey.util.LogSanitizer;

/**
 * Validator for {@link SafeAuditReason}.
 *
 * @author Ezkey contributors
 * @since 2026
 */
public class SafeAuditReasonValidator implements ConstraintValidator<SafeAuditReason, String> {

  @Override
  public boolean isValid(String value, ConstraintValidatorContext context) {
    if (value == null) {
      return true;
    }
    if (LogSanitizer.containsUnsafe(value)) {
      return false;
    }
    int length = value.trim().length();
    if (length < 10 || length > 500) {
      context.disableDefaultConstraintViolation();
      context
          .buildConstraintViolationWithTemplate("Reason must be between 10 and 500 characters")
          .addConstraintViolation();
      return false;
    }
    int index = 0;
    while (index < value.length()) {
      int codePoint = value.codePointAt(index);
      if (Character.isLetterOrDigit(codePoint)) {
        return true;
      }
      index += Character.charCount(codePoint);
    }
    return false;
  }
}
