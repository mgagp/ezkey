/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.integration.exception;

/**
 * Raised when the automatic sign-in setting is requested on the system integration, where every
 * administrator enrollment lives. Automatic sign-in is never offered there (#1892, L4), so the
 * setting cannot be changed, on or off.
 */
@SuppressWarnings("serial")
public class SystemIntegrationAutoAcceptException extends RuntimeException {

  /**
   * Creates the exception.
   *
   * @param message the reason, shown to the administrator
   */
  public SystemIntegrationAutoAcceptException(String message) {
    super(message);
  }
}
