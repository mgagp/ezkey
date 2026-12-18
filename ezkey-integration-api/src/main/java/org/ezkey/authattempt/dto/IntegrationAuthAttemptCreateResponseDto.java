/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.authattempt.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.OffsetDateTime;

/**
 * Response of the Integration API create: the shared create answer plus the QR sign-in fields
 * (#1892). The Admin API keeps the core {@link AuthAttemptCreateResponseDto}, which has no QR
 * field, so an administrator attempt can never be scanned.
 *
 * <p>The schema keeps the name {@code AuthAttemptCreateResponseDto}: the Integration API contract
 * and its generated clients see the same type, with two optional fields more.
 *
 * @param authAttemptId unique ID of the created attempt
 * @param authAttemptChallenge code to display to the person
 * @param timeoutSeconds applied TTL in seconds
 * @param expiresAt absolute expiration timestamp
 * @param authAttemptQrPayload the QR text, returned once
 * @param authAttemptQrSvg the QR as an SVG document, returned once
 * @since 2026
 */
@Schema(
    name = "AuthAttemptCreateResponseDto",
    description = "Response returned after creating a new authentication attempt")
public record IntegrationAuthAttemptCreateResponseDto(
    @Schema(
            description = "Unique ID of the created auth attempt (use for wait/cancel calls)",
            example = "42",
            requiredMode = RequiredMode.REQUIRED)
        Integer authAttemptId,
    @Schema(
            description = "Numeric challenge code to display to the user (null if not requested)",
            example = "123456",
            requiredMode = RequiredMode.NOT_REQUIRED)
        Integer authAttemptChallenge,
    @Schema(
            description =
                "Applied TTL in seconds (after server clamp of request ttlSeconds, or server"
                    + " default when omitted). Use with expiresAt; prefer this duration over"
                    + " comparing wall clocks.",
            example = "120",
            requiredMode = RequiredMode.REQUIRED)
        Integer timeoutSeconds,
    @Schema(
            description = "Absolute expiration timestamp with timezone",
            example = "2025-01-27T10:05:00+01:00",
            requiredMode = RequiredMode.REQUIRED)
        OffsetDateTime expiresAt,
    @Schema(
            description =
                "Text to encode as a QR code next to the code, so a person can sign in by"
                    + " scanning with the Ezkey app instead of typing the code. Format"
                    + " EZKA2|routeHint|code|selector|authUrl. Plain text, not a URL. Returned"
                    + " once and never stored or logged by Ezkey. Omitted when the server cannot"
                    + " build it (ezkey.qr.auth-base-url unset or invalid): the typed code still"
                    + " works.",
            example =
                "EZKA2|8TwuT20EDLaFxFkYPaqn0A|123456|q3JtU1b7x0V2m9aKd8s4Zw|https://auth.example.com",
            requiredMode = RequiredMode.NOT_REQUIRED)
        @JsonInclude(JsonInclude.Include.NON_NULL)
        String authAttemptQrPayload,
    @Schema(
            description =
                "The same QR as an SVG document, rendered by the server, so the integrating"
                    + " application needs no QR library (show it as an image, for example a"
                    + " data:image/svg+xml URL). Returned once. Omitted with authAttemptQrPayload.",
            requiredMode = RequiredMode.NOT_REQUIRED)
        @JsonInclude(JsonInclude.Include.NON_NULL)
        String authAttemptQrSvg) {

  /**
   * Returns this answer with the QR fields set.
   *
   * @param qrPayload the QR text
   * @param qrSvg the QR as SVG
   * @return a copy that carries the QR fields
   */
  public IntegrationAuthAttemptCreateResponseDto withQr(String qrPayload, String qrSvg) {
    return new IntegrationAuthAttemptCreateResponseDto(
        authAttemptId, authAttemptChallenge, timeoutSeconds, expiresAt, qrPayload, qrSvg);
  }

  @Override
  public String toString() {
    return "IntegrationAuthAttemptCreateResponseDto["
        + "authAttemptId="
        + authAttemptId
        + ", authAttemptChallenge="
        + (authAttemptChallenge != null ? "[PROTECTED]" : "null")
        + ", timeoutSeconds="
        + timeoutSeconds
        + ", expiresAt="
        + expiresAt
        + ", authAttemptQrPayload="
        + (authAttemptQrPayload != null ? "[PROTECTED]" : "null")
        + ", authAttemptQrSvg="
        + (authAttemptQrSvg != null ? "[PROTECTED]" : "null")
        + ']';
  }
}
