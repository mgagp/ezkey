/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.admin.exception;

/**
 * Thrown when a blocking login or a {@code passwordless-wait} would exceed the concurrent wait cap
 * (#1603).
 *
 * <p>Mapped to HTTP 429 with problem type {@code
 * https://ezkey.io/problems/admin/rate-limit-exceeded} and a fixed detail, so the refusal carries
 * nothing about the account or the attempt.
 *
 * @since 2026
 */
@SuppressWarnings("serial")
public final class AdminWaitCapExceededException extends RuntimeException {

  /** Fixed client-facing detail. */
  public static final String DETAIL = "Too many authentication waits in progress. Retry shortly.";

  /** Constructs the exception with the fixed detail. */
  public AdminWaitCapExceededException() {
    super(DETAIL);
  }
}
