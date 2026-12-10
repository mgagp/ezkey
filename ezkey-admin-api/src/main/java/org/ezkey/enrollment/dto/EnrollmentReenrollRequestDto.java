/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Record: EnrollmentReenrollRequestDto
 * Description: Request body for re-enrolling from a revoked enrollment.
 */

package org.ezkey.enrollment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import org.ezkey.admin.validation.SafeAuditReason;

/**
 * Request body for {@code POST /api/v1/enrollments/{id}/reenroll}.
 *
 * <p>The integration is taken from the source enrollment. This record has no {@code integrationId},
 * so an older server cannot confuse the call with a plain create: the path itself is unknown and
 * answers 404.
 *
 * @param name device label, 1 to 64 characters; carried from the source and editable
 * @param contactEmail optional contact email
 * @param contactPhoneNumber optional contact phone; normalized to E.164 on write
 * @param userIdentifier optional user identifier, at most 255 characters
 * @param expiresAt optional invitation expiry; omit to use the instance default
 * @param reason mandatory audit reason, 10 to 500 characters after trim, with a letter or digit and
 *     no control or format characters
 * @author Ezkey contributors
 * @since 2026
 */
@Schema(description = "Request body for re-enrolling from a revoked enrollment")
public record EnrollmentReenrollRequestDto(
    @Schema(
            description = "Human-readable name for the new enrollment",
            example = "Ada's phone",
            maxLength = 64,
            requiredMode = RequiredMode.REQUIRED)
        @NotNull(message = "Enrollment name is required")
        @NotBlank(message = "Enrollment name cannot be blank")
        @Size(min = 1, max = 64, message = "Enrollment name must be 1 to 64 characters")
        String name,
    @Schema(description = "Optional contact email for the end-user") String contactEmail,
    @Schema(description = "Optional contact phone number for the end-user")
        String contactPhoneNumber,
    @Schema(
            description = "Optional user identifier from the integrating application",
            maxLength = 255)
        @Size(max = 255, message = "User identifier must not exceed 255 characters")
        String userIdentifier,
    @Schema(
            description =
                "Optional invitation expiry (UTC instant). Omit to use"
                    + " ezkey.enrollment.pending-expiration-days.")
        @Future(message = "expiresAt must be in the future")
        OffsetDateTime expiresAt,
    @Schema(
            description =
                "Why this person is being re-enrolled. Required for the audit log. 10 to 500"
                    + " characters after trim.",
            example = "New phone after a loss",
            minLength = 10,
            maxLength = 500,
            requiredMode = RequiredMode.REQUIRED)
        @NotBlank(message = "Reason is required")
        @Size(min = 10, max = 500, message = "Reason must be between 10 and 500 characters")
        @SafeAuditReason
        String reason) {

  /**
   * Trims name, user identifier and reason before validation, so the length bounds apply to the
   * stored value.
   */
  public EnrollmentReenrollRequestDto {
    name = name != null ? name.trim() : null;
    userIdentifier = userIdentifier != null ? userIdentifier.trim() : null;
    reason = reason != null ? reason.trim() : null;
  }
}
