/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Exception: ReenrollReplacementPendingException
 * Description: A live replacement of this source enrollment already exists.
 */

package org.ezkey.admin.exception;

import java.io.Serial;

/**
 * Raised when a live replacement of the source already exists: a row with {@code
 * replaces_enrollment_id} pointing at the source that is CREATED or BOUND and not expired, or
 * VERIFIED (active or deactivated).
 *
 * <p>The API answers 409 with problem type {@code
 * https://ezkey.io/problems/enrollment/reenroll-replacement-pending} and {@code
 * parameters.existingEnrollmentId}.
 *
 * @author Ezkey contributors
 * @since 2026
 */
public class ReenrollReplacementPendingException extends RuntimeException {

  @Serial private static final long serialVersionUID = 1L;

  private final Integer existingEnrollmentId;

  /**
   * Creates the exception.
   *
   * @param existingEnrollmentId the live replacement
   * @param message operator-facing detail
   */
  public ReenrollReplacementPendingException(Integer existingEnrollmentId, String message) {
    super(message);
    this.existingEnrollmentId = existingEnrollmentId;
  }

  /**
   * Returns the live replacement id.
   *
   * @return the existing enrollment id
   */
  public Integer getExistingEnrollmentId() {
    return existingEnrollmentId;
  }
}
