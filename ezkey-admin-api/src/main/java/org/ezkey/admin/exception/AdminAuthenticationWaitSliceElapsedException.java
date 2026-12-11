/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Exception: AdminAuthenticationWaitSliceElapsedException
 * Description: A passwordless wait slice ended while the attempt is still valid.
 */

package org.ezkey.admin.exception;

import java.io.Serial;

/**
 * A passwordless-wait call reached the end of its slice of the request budget (#784) while the
 * attempt can still be approved. It maps to the same HTTP 408 {@code auth-timeout} as a real
 * timeout, so the client renews the wait, but it is not a login failure: no failure audit event and
 * no warning is written for it.
 *
 * @since 2026
 */
public class AdminAuthenticationWaitSliceElapsedException
    extends AdminAuthenticationTimeoutException {

  @Serial private static final long serialVersionUID = 1L;

  /**
   * Creates the exception.
   *
   * @param message the detail message, identical to a real timeout so the response is unchanged
   */
  public AdminAuthenticationWaitSliceElapsedException(String message) {
    super(message);
  }
}
