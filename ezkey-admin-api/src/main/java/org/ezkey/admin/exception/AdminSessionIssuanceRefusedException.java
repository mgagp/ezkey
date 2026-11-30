/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Exception: AdminSessionIssuanceRefusedException
 * Description: Session issuance refused by the final database revalidation.
 */

package org.ezkey.admin.exception;

import java.io.Serial;

/**
 * Thrown when the final revalidation before session issuance finds the administrator, the
 * enrollment, or the tenant no longer operational.
 *
 * <p>The client sees the same generic HTTP 401 {@code invalid-credentials} as any other
 * authentication failure: the message is always {@code "Authentication failed"}. The {@link Reason}
 * is for the audit log only and must never reach the HTTP response.
 *
 * @author Ezkey contributors
 * @since 2026
 */
public class AdminSessionIssuanceRefusedException extends AdminAuthenticationException {

  @Serial private static final long serialVersionUID = 1L;

  /** Internal reason for the refusal; recorded in the audit log, never returned to the client. */
  public enum Reason {
    /** The administrator is missing, deactivated, or no longer in the ACTIVE lifecycle state. */
    ADMIN_NOT_OPERATIONAL,
    /** The administrator enrollment is missing, revoked, or no longer VERIFIED. */
    ENROLLMENT_NOT_OPERATIONAL,
    /** The tenant of a non-global administrator is missing or deactivated. */
    TENANT_NOT_OPERATIONAL
  }

  private final Reason reason;

  /**
   * Creates the exception with the generic client message.
   *
   * @param reason internal refusal reason for the audit log
   */
  public AdminSessionIssuanceRefusedException(Reason reason) {
    super("Authentication failed");
    this.reason = reason;
  }

  /**
   * Returns the internal refusal reason.
   *
   * @return reason for the audit log
   */
  public Reason getReason() {
    return reason;
  }
}
