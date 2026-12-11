/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Exception: ReenrollSourceNotRevokedException
 * Description: Re-enrollment was asked of an enrollment that is not REVOKED.
 */

package org.ezkey.admin.exception;

import java.io.Serial;

/**
 * Raised when re-enrollment is asked of an enrollment whose status, re-read under the row lock, is
 * not {@code REVOKED}.
 *
 * <p>The API answers 409 with problem type {@code
 * https://ezkey.io/problems/enrollment/reenroll-source-not-revoked}. Creation is not attempted.
 *
 * @author Ezkey contributors
 * @since 2026
 */
public class ReenrollSourceNotRevokedException extends RuntimeException {

  @Serial private static final long serialVersionUID = 1L;

  /**
   * Creates the exception.
   *
   * @param message operator-facing detail
   */
  public ReenrollSourceNotRevokedException(String message) {
    super(message);
  }
}
