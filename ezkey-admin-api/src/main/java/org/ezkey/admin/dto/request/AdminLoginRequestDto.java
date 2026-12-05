/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * DTO: AdminLoginRequestDto
 * Description: Request DTO for administrator login.
 */

package org.ezkey.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request DTO for administrator login (passwordless-only).
 *
 * <p>This DTO contains the credentials required for passwordless administrator authentication using
 * Ezkey's cryptographic authentication system. Passwords are not supported.
 *
 * <p><b>Project:</b> Ezkey - Open Source Cryptographic MFA Platform
 *
 * <p><b>License:</b> MIT
 *
 * @param username Administrator username for passwordless authentication
 * @param challengeRequested Ignored: every admin sign-in carries a challenge code (#1648); removed
 *     in a later change
 * @author Ezkey contributors
 * @since 2025
 */
@Schema(description = "Request DTO for passwordless administrator login")
public record AdminLoginRequestDto(
    @Schema(
            description = "Administrator username for passwordless authentication",
            example = "admin",
            requiredMode = RequiredMode.REQUIRED)
        @NotBlank(message = "Username is required")
        @Size(min = 3, max = 50, message = "Username must be between 3 and 50 characters")
        String username,
    @Schema(
            description =
                "Ignored: every admin sign-in carries a challenge code. Accepted for"
                    + " compatibility until the field is removed.",
            example = "true",
            requiredMode = RequiredMode.NOT_REQUIRED,
            deprecated = true)
        Boolean challengeRequested) {}
