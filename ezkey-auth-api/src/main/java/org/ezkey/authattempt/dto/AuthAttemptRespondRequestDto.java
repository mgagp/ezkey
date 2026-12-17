/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * DTO: AuthAttemptRespondRequestDto
 * Description: Request DTO for submitting authentication attempt responses in auth API.
 */

package org.ezkey.authattempt.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.NotNull;

/**
 * Request DTO for submitting authentication attempt responses in auth API.
 *
 * <p>This DTO represents the request data sent by mobile devices to submit their response to an
 * authentication attempt. It contains the user's decision (approve/deny), cryptographic signatures,
 * and challenge responses that complete the MFA authentication flow.
 *
 * <p><b>Usage Context:</b> Used by mobile devices to submit authentication responses to the
 * auth-api. After receiving a pending authentication request, the mobile app collects user approval
 * and submits this comprehensive response with all required cryptographic proofs.
 *
 * <p><b>Security Model:</b> Contains multiple layers of cryptographic validation including signed
 * codes and challenge responses. This ensures the authenticity of the user's decision and prevents
 * replay attacks or unauthorized responses.
 *
 * <p><b>Fields:</b>
 *
 * <ul>
 *   <li><b>authAttemptId:</b> Reference to the authentication attempt being answered
 *   <li><b>authAttemptEnrolleeCode:</b> Device's enrollee code for validation
 *   <li><b>authAttemptEnrolleeCodeSigned:</b> Signed device enrollee code
 *   <li><b>authAttemptCode:</b> The authentication code being responded to
 *   <li><b>authAttemptCodeSigned:</b> Signed authentication code
 *   <li><b>authAttemptChallengeResponse:</b> Response to any additional challenges
 *   <li><b>authAttemptAccepted:</b> User's decision to approve or deny
 * </ul>
 *
 * <p><b>Project:</b> Ezkey - Open Source Cryptographic MFA Platform
 *
 * <p><b>License:</b> MIT
 *
 * @author Ezkey contributors
 * @since 2025
 * @see org.ezkey.authattempt.domain.AuthAttemptRespondRequest
 * @see AuthAttemptPendingResponseDto
 * @see AuthAttemptRespondResponseDto
 */
@Schema(description = "Request DTO for submitting authentication attempt responses")
public record AuthAttemptRespondRequestDto(
    /**
     * The authentication attempt ID being responded to. Must reference a valid pending
     * authentication attempt.
     */
    @NotNull
        @Schema(
            description = "Authentication attempt ID being responded to",
            example = "123",
            requiredMode = RequiredMode.REQUIRED)
        Integer authAttemptId,

    /**
     * Device-signed proof token for cryptographic validation.
     *
     * <p>Contains the cryptographically signed proof token that validates the device's identity and
     * proves possession of the private key associated with this enrollment.
     */
    @Schema(
            description = "Device-signed proof token for authentication validation",
            example = "eyJhbGciOiJSUzI1NiJ9...",
            requiredMode = RequiredMode.REQUIRED)
        String authAttemptProofTokenSignedByDevice,

    /**
     * Response to the authentication challenge.
     *
     * <p>The code the person typed from the initiating screen; the same value that selected the
     * attempt at pull. Sent with an approval; a denial sends none.
     */
    @Schema(
            description =
                "User's response to authentication challenge (the code shown on the initiating"
                    + " screen; absent on deny)",
            example = "123456",
            nullable = true)
        Integer authAttemptChallengeResponse,

    /**
     * User's decision to accept or deny the authentication attempt.
     *
     * <p>Boolean flag indicating whether the user approved (true) or denied (false) the
     * authentication request through the mobile app.
     */
    @NotNull
        @Schema(
            description = "User's decision: true to approve, false to deny",
            example = "true",
            requiredMode = RequiredMode.REQUIRED)
        Boolean authAttemptAccepted,
    @Schema(
            description =
                "true when the device signed the automatic approval form"
                    + " proofToken|true|auto (only with authAttemptAccepted=true). Absent for an"
                    + " explicit Approve or Deny, which sign proofToken|accepted. The server"
                    + " accepts the automatic form only for an attempt it offered it for;"
                    + " otherwise, after a valid signature, the attempt becomes INVALID.",
            example = "true",
            nullable = true,
            requiredMode = RequiredMode.NOT_REQUIRED)
        @tools.jackson.databind.annotation.JsonDeserialize(
            using = org.ezkey.authattempt.dto.jackson.StrictBooleanDeserializer.class)
        Boolean authAttemptAutoAccepted) {

  /**
   * Returns a string representation with proof tokens, signatures, and challenge masked.
   *
   * @return string representation safe for logs
   */
  @Override
  public String toString() {
    return "AuthAttemptRespondRequestDto{"
        + "authAttemptId="
        + authAttemptId
        + ", authAttemptProofTokenSignedByDevice="
        + (authAttemptProofTokenSignedByDevice != null ? "[PROTECTED]" : "null")
        + ", authAttemptChallengeResponse="
        + (authAttemptChallengeResponse != null ? "[PROTECTED]" : "null")
        + ", authAttemptAccepted="
        + authAttemptAccepted
        + ", authAttemptAutoAccepted="
        + authAttemptAutoAccepted
        + '}';
  }
}
