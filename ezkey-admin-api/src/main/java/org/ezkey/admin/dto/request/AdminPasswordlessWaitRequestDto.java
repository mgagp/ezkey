/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * DTO: AdminPasswordlessWaitRequestDto
 * Description: Request DTO for waiting for passwordless authentication completion.
 */

package org.ezkey.admin.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * Request DTO for waiting for passwordless authentication completion.
 *
 * <p>The client received {@code authAttemptId}, {@code challengeCode} and {@code waiterSecret} from
 * {@code /login}. The waiterSecret is a one-time capability proving that the caller is the client
 * that initiated this sign-in; the challengeCode is the one the person types on the device.
 *
 * <p><b>Project:</b> Ezkey - Open Source Cryptographic MFA Platform
 *
 * <p><b>License:</b> MIT
 *
 * @author Ezkey contributors
 * @since 2025
 * @param authAttemptId Authentication attempt ID from the login response (required)
 * @param challengeCode Challenge code from the login response (required)
 * @param waiterSecret One-time waiter secret capability received from /login (required)
 */
public record AdminPasswordlessWaitRequestDto(
    @NotNull(message = "Auth attempt ID is required") Integer authAttemptId,
    @NotNull(message = "Challenge code is required") Integer challengeCode,
    @NotBlank(message = "Waiter secret is required") String waiterSecret) {

  /**
   * Returns a string representation of the passwordless wait request with protected credentials.
   *
   * @return string representation
   */
  @Override
  public String toString() {
    return "AdminPasswordlessWaitRequestDto{"
        + "authAttemptId="
        + authAttemptId
        + ", challengeCode=[PROTECTED]"
        + ", waiterSecret=[PROTECTED]"
        + '}';
  }
}
