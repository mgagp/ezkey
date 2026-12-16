/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * DTO: EnrollmentVerifyRequestDto
 * Description: Request DTO for enrollment verification completion in auth API.
 */

package org.ezkey.enrollment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.NotNull;
import org.ezkey.enrollment.domain.DevicePrivateKeyStorageTier;
import org.ezkey.util.LogSanitizer;

/**
 * Request DTO for enrollment verification completion in auth API.
 *
 * <p>This DTO represents the request data sent by mobile devices to complete the enrollment
 * verification process. It contains the device's generated cryptographic keys, signed enrollment
 * code, and challenge response that finalize the enrollment and activate the device for MFA
 * authentication.
 *
 * <p><b>Usage Context:</b> Used by mobile devices to complete enrollment with the auth-api after
 * receiving binding information. The mobile app generates its cryptographic key pair, signs the
 * enrollment code, and submits this verification request to activate the enrollment.
 *
 * <p><b>Cryptographic Completion:</b> Contains the mobile device's public key and signature of the
 * enrollment code, proving that the device has the corresponding private key and can participate in
 * future authentication flows.
 *
 * <p><b>Project:</b> Ezkey - Open Source Cryptographic MFA Platform
 *
 * <p><b>License:</b> MIT
 *
 * @param enrollmentId The enrollment ID being verified
 * @param challengeResponse User's response to the enrollment challenge
 * @param devicePublicKey The mobile device's generated public key
 * @param deviceKeyAlgorithm Device key algorithm token (ec-p256), part of the signed payload
 * @param enrollmentProofTokenSigned Device-signed enrollment proof token
 * @param devicePrivateKeyStorageTier Optional client-reported storage tier for the device private
 *     key
 * @author Ezkey contributors
 * @since 2025
 * @see org.ezkey.enrollment.domain.EnrollmentVerifyRequest
 * @see EnrollmentBindResponseDto
 * @see EnrollmentVerifyResponseDto
 */
@Schema(description = "Request DTO for enrollment verification completion")
public record EnrollmentVerifyRequestDto(
    @NotNull
        @Schema(
            description = "Enrollment ID being verified",
            example = "123",
            requiredMode = RequiredMode.REQUIRED)
        Integer enrollmentId,
    @Schema(
            description = "User's response to the enrollment challenge",
            example = "123456",
            requiredMode = RequiredMode.REQUIRED)
        Integer challengeResponse,
    @NotNull
        @Schema(
            description = "Mobile device's generated public key",
            example = "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEA...",
            requiredMode = RequiredMode.REQUIRED)
        String devicePublicKey,
    @NotNull
        @Schema(
            description =
                "Device key algorithm token, signed inside the verify canonical line. The only"
                    + " supported value is ec-p256 (EC P-256, ECDSA SHA-256). A missing or unknown"
                    + " value is refused.",
            example = "ec-p256",
            requiredMode = RequiredMode.REQUIRED)
        String deviceKeyAlgorithm,
    @NotNull
        @Schema(
            description = "Device-signed enrollment proof token",
            example = "eyJhbGciOiJSUzI1NiJ9...",
            requiredMode = RequiredMode.REQUIRED)
        String enrollmentProofTokenSigned,
    @Schema(
            description =
                "Client-reported tier for device private key protection: NONE (e.g. demo),"
                    + " STANDARD (hardware keystore), STRONG (StrongBox or equivalent)",
            example = "STANDARD",
            allowableValues = {"NONE", "STANDARD", "STRONG"},
            requiredMode = RequiredMode.NOT_REQUIRED)
        DevicePrivateKeyStorageTier devicePrivateKeyStorageTier) {

  /**
   * Returns a string representation with challenge and signed proof token masked.
   *
   * <p>Public keys and storage-tier enums are left visible; they are not secrets.
   *
   * @return string representation safe for logs
   */
  @Override
  public String toString() {
    return "EnrollmentVerifyRequestDto{"
        + "enrollmentId="
        + enrollmentId
        + ", challengeResponse="
        + (challengeResponse != null ? "[PROTECTED]" : "null")
        + ", devicePublicKey='"
        + devicePublicKey
        + '\''
        + ", deviceKeyAlgorithm='"
        + LogSanitizer.sanitizeForLog(deviceKeyAlgorithm)
        + '\''
        + ", enrollmentProofTokenSigned="
        + (enrollmentProofTokenSigned != null ? "[PROTECTED]" : "null")
        + ", devicePrivateKeyStorageTier="
        + devicePrivateKeyStorageTier
        + '}';
  }
}
