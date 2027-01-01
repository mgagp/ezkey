/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Class: UnsupportedProtocolGenerationException
 * Description: The device names a protocol generation this server does not support.
 */

package org.ezkey.auth.protocol;

/**
 * Raised when a device request names a protocol generation that this server does not support. It
 * carries no caller-controlled value, so nothing raw can reach a log or the response.
 *
 * @since 2026
 */
public class UnsupportedProtocolGenerationException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception with a fixed message. */
  public UnsupportedProtocolGenerationException() {
    super("Unsupported protocol generation");
  }
}
