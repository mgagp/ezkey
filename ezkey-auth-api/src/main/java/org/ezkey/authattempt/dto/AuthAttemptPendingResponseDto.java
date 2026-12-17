/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * DTO: AuthAttemptPendingResponseDto
 * Description: Response DTO for pending authentication attempts in auth API.
 */

package org.ezkey.authattempt.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;

/**
 * Response DTO for pending authentication attempts in auth API.
 *
 * <p>This DTO represents the response data returned to mobile devices when they check for pending
 * authentication attempts. It contains the attempt the person's typed code selected: its id, its
 * proof token and the integration's signature over {@code proofToken|authAttemptId|code}.
 *
 * <p><b>Project:</b> Ezkey - Open Source Cryptographic MFA Platform
 *
 * <p><b>License:</b> MIT
 *
 * @author Ezkey contributors
 * @since 2025
 * @see org.ezkey.authattempt.domain.AuthAttemptPendingResponse
 * @see AuthAttemptPendingRequestDto
 * @see AuthAttemptRespondRequestDto
 */
@Schema(description = "Response DTO containing pending authentication attempt details")
public record AuthAttemptPendingResponseDto(
    /**
     * Unique identifier of the authentication attempt.
     *
     * <p>Used by the mobile device to reference this specific authentication attempt when
     * submitting a response.
     */
    @Schema(
            description = "Unique identifier of the authentication attempt",
            example = "123",
            requiredMode = RequiredMode.REQUIRED)
        Integer authAttemptId,

    /**
     * Authentication proof token containing challenge data.
     *
     * <p>Contains the challenge data and integration information that needs to be cryptographically
     * signed by the mobile device to prove possession of the private key and complete
     * authentication.
     */
    @Schema(
            description = "Authentication proof token containing challenge data",
            example = "eyJhbGciOiJSUzI1NiJ9...",
            requiredMode = RequiredMode.REQUIRED)
        String authAttemptProofToken,

    /**
     * Integration-signed authentication proof token.
     *
     * <p>Contains the cryptographically signed version of the proof token, signed by the
     * integration's private key. Provides integrity protection and prevents tampering.
     */
    @Schema(
            description = "Integration-signed authentication proof token for integrity",
            example = "eyJhbGciOiJSUzI1NiJ9...",
            requiredMode = RequiredMode.REQUIRED)
        String authAttemptProofTokenSignedByIntegration,
    @Schema(
            description =
                "Whether the server offers the automatic sign-in for this attempt. Present only"
                    + " on the answer to a scanned pull, where it is signed (the integration"
                    + " signs proofToken|authAttemptId|code|eligible). Omitted, not null, on the"
                    + " answer to a typed pull, which is unchanged. true only when the pull was"
                    + " scanned, the attempt was created for a known browser, the integration's"
                    + " autoAcceptEnabled is true now, and the integration is not the system"
                    + " integration.",
            example = "false",
            requiredMode = RequiredMode.NOT_REQUIRED)
        @JsonInclude(JsonInclude.Include.NON_NULL)
        Boolean authAttemptAutoAcceptEligible) {

  /**
   * Returns a string representation with proof tokens and signatures masked.
   *
   * @return string representation safe for logs
   */
  @Override
  public String toString() {
    return "AuthAttemptPendingResponseDto{"
        + "authAttemptId="
        + authAttemptId
        + ", authAttemptProofToken="
        + (authAttemptProofToken != null ? "[PROTECTED]" : "null")
        + ", authAttemptProofTokenSignedByIntegration="
        + (authAttemptProofTokenSignedByIntegration != null ? "[PROTECTED]" : "null")
        + '}';
  }
}
