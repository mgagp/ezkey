/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * DTO: AuthAttemptPendingRequestDto
 * Description: Request DTO for checking pending authentication attempts in auth API.
 */

package org.ezkey.authattempt.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.ezkey.authattempt.service.AuthAttemptSelector;

/**
 * Request DTO for retrieving pending authentication attempts. Updated to include
 * enrollmentProofToken for secure enrollment identification.
 *
 * <p>This DTO represents the request data sent by mobile devices to check for pending
 * authentication attempts. It contains cryptographic signatures that prove the authenticity of the
 * request and ensure that only legitimate enrolled devices can access pending authentication
 * requests.
 *
 * <p><b>Usage Context:</b> Used by mobile devices to poll the auth-api for pending authentication
 * requests. The mobile app calls this endpoint with cryptographic proof to retrieve authentication
 * challenges waiting for user approval.
 *
 * <p><b>Security Model:</b> Contains cryptographic signatures that validate the device's identity
 * and ensure request authenticity. This prevents unauthorized access to pending authentication
 * attempts.
 *
 * <p><b>Security Enhancement:</b> This DTO now includes enrollmentProofToken to prevent enumeration
 * attacks by removing the enrollment ID from the URL path. The enrollmentProofToken provides
 * cryptographic proof of enrollment ownership while maintaining the security of the authentication
 * flow.
 *
 * <p><b>Fields:</b>
 *
 * <ul>
 *   <li><b>enrollmentId:</b> Target enrollment to check for pending attempts (validated against
 *       proof token)
 *   <li><b>enrollmentProofToken:</b> Cryptographic proof token that authenticates the enrollment
 *   <li><b>deviceProofToken:</b> Device's proof token for authentication
 *   <li><b>deviceProofTokenSigned:</b> Cryptographically signed device proof token
 * </ul>
 *
 * <p><b>Project:</b> Ezkey - Open Source Cryptographic MFA Platform
 *
 * <p><b>License:</b> MIT
 *
 * @author Ezkey contributors
 * @since 2025
 * @see org.ezkey.authattempt.domain.AuthAttemptPendingRequest
 * @see AuthAttemptPendingResponseDto
 */
@Schema(description = "Request DTO for checking pending authentication attempts")
public record AuthAttemptPendingRequestDto(
    /**
     * The enrollment ID for internal processing. Note: This field is validated against the
     * enrollmentProofToken for security.
     *
     * <p>Must reference an existing and active enrollment. Used to identify which device enrollment
     * is requesting pending authentication attempts. This field is validated against the
     * enrollmentProofToken to prevent enumeration attacks and ensure enrollment ownership.
     */
    @Schema(
            description = "Enrollment ID to check for pending authentication attempts",
            example = "123",
            requiredMode = RequiredMode.REQUIRED)
        Integer enrollmentId,

    /**
     * Cryptographic proof token that authenticates the enrollment.
     *
     * <p>This token replaces URL-based enrollment identification to prevent enumeration attacks. It
     * provides cryptographic proof that the requesting device owns the enrollment and prevents
     * unauthorized access to pending authentication attempts.
     */
    @Schema(
            description = "Cryptographic proof token that authenticates the enrollment",
            example = "EZK-ABC123-DEF456",
            requiredMode = RequiredMode.REQUIRED)
        String enrollmentProofToken,

    /**
     * The device's proof token for authentication.
     *
     * <p>Contains the device-specific proof token used to identify and authenticate the requesting
     * device during the authentication flow. Generated during enrollment and unique to each device.
     */
    @Schema(
            description = "Device proof token for authentication",
            example = "eyJhbGciOiJSUzI1NiJ9...",
            requiredMode = RequiredMode.REQUIRED)
        String deviceProofToken,

    /**
     * Cryptographically signed device proof token.
     *
     * <p>Contains the signed version of the device proof token, providing cryptographic proof of
     * device authenticity and preventing request forgery or unauthorized access to pending
     * authentication attempts.
     */
    @Schema(
            description = "Cryptographically signed device proof token",
            example = "eyJhbGciOiJSUzI1NiJ9...",
            requiredMode = RequiredMode.REQUIRED)
        String deviceProofTokenSigned,

    /**
     * Challenge code the person read on the initiating screen and typed on the phone.
     *
     * <p>It selects the attempt and is part of the device-signed data: the device signs {@code
     * deviceProofToken|code}.
     */
    @Schema(
            description =
                "Challenge code typed by the person (2 to 6 digits). Selects the attempt; the"
                    + " device signs deviceProofToken|code",
            example = "42",
            minimum = "10",
            maximum = "999999",
            requiredMode = RequiredMode.REQUIRED)
        @NotNull(message = "authAttemptChallengeResponse is required")
        @Min(value = 10, message = "authAttemptChallengeResponse must have 2 to 6 digits")
        @Max(value = 999999, message = "authAttemptChallengeResponse must have 2 to 6 digits")
        Integer authAttemptChallengeResponse,
    @Schema(
            description =
                "QR selector of a scanned sign-in: 22 characters of [A-Za-z0-9_-]. Present only"
                    + " when the person scanned the QR; absent for a typed code, which keeps"
                    + " today's behavior. The device then signs"
                    + " deviceProofToken|code|selector instead of deviceProofToken|code. Any"
                    + " other shape is a validation 400 before any proof or database read.",
            example = "q3JtU1b7x0V2m9aKd8s4Zw",
            minLength = 22,
            maxLength = 22,
            pattern = AuthAttemptSelector.REGEX,
            nullable = true,
            requiredMode = RequiredMode.NOT_REQUIRED)
        @Pattern(
            regexp = AuthAttemptSelector.REGEX,
            message = "authAttemptSelector must be 22 characters of A-Z, a-z, 0-9, _ or -")
        String authAttemptSelector) {

  /**
   * Returns a string representation with proof tokens and signatures masked.
   *
   * @return string representation safe for logs
   */
  @Override
  public String toString() {
    return "AuthAttemptPendingRequestDto{"
        + "enrollmentId="
        + enrollmentId
        + ", enrollmentProofToken="
        + (enrollmentProofToken != null ? "[PROTECTED]" : "null")
        + ", deviceProofToken="
        + (deviceProofToken != null ? "[PROTECTED]" : "null")
        + ", deviceProofTokenSigned="
        + (deviceProofTokenSigned != null ? "[PROTECTED]" : "null")
        + ", authAttemptChallengeResponse="
        + (authAttemptChallengeResponse != null ? "[PROTECTED]" : "null")
        + ", authAttemptSelector="
        + (authAttemptSelector != null ? "[PROTECTED]" : "null")
        + '}';
  }
}
