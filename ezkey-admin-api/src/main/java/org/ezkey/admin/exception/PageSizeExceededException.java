/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.admin.exception;

import java.math.BigInteger;

/**
 * Thrown when a paginated Admin API read asks for more rows than the served maximum.
 *
 * <p>Mapped to RFC 9457 problem type {@code https://ezkey.io/problems/admin/page-size-exceeded}
 * with extension property {@code parameters} ({@code maximum}, {@code requested}).
 *
 * @since 2026
 */
@SuppressWarnings("serial")
public final class PageSizeExceededException extends RuntimeException {

  private final int maximum;
  private final BigInteger requested;

  /**
   * Constructs the exception.
   *
   * @param maximum largest page size the Admin API serves
   * @param requested page size sent by the client
   */
  public PageSizeExceededException(int maximum, BigInteger requested) {
    super("The page size must not exceed %d.".formatted(maximum));
    this.maximum = maximum;
    this.requested = requested;
  }

  public int getMaximum() {
    return maximum;
  }

  public BigInteger getRequested() {
    return requested;
  }
}
