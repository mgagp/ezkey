/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Exception: ReenrollPendingNameConflictException
 * Description: Best-effort refusal when the same name already has a pending invitation.
 */

package org.ezkey.admin.exception;

import java.io.Serial;

/**
 * Best-effort refusal when another CREATED or BOUND invitation, not expired, already uses the same
 * name on the same integration.
 *
 * <p>This check is not atomic. A concurrent plain create, or a re-enrollment of a different source,
 * can still leave two invitations. The unique VERIFIED name refuses the second verify, so the
 * system stays fail-closed. An advisory lock on (integration, name) stays in Later until a count of
 * {@code enrollment/reenroll-pending-name-conflict} 409s plus {@code enrollment_verify_failed} rows
 * whose detail says a VERIFIED enrollment already exists shows the best-effort check is not enough
 * (#1788).
 *
 * <p>The API answers 409 with problem type {@code
 * https://ezkey.io/problems/enrollment/reenroll-pending-name-conflict} and {@code
 * parameters.existingEnrollmentId}.
 *
 * @author Ezkey contributors
 * @since 2026
 */
public class ReenrollPendingNameConflictException extends RuntimeException {

  @Serial private static final long serialVersionUID = 1L;

  private final Integer existingEnrollmentId;

  /**
   * Creates the exception.
   *
   * @param existingEnrollmentId the pending invitation that holds the name
   * @param message operator-facing detail
   */
  public ReenrollPendingNameConflictException(Integer existingEnrollmentId, String message) {
    super(message);
    this.existingEnrollmentId = existingEnrollmentId;
  }

  /**
   * Returns the pending invitation id.
   *
   * @return the existing enrollment id
   */
  public Integer getExistingEnrollmentId() {
    return existingEnrollmentId;
  }
}
