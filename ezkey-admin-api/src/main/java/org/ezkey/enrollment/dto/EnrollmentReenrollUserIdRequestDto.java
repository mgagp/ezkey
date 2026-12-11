/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.enrollment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Proposed User ID for the re-enrollment advisory check.
 *
 * @param userIdentifier the User ID for the replacement
 * @since 2026
 */
@Schema(description = "Proposed User ID for the re-enrollment advisory")
public record EnrollmentReenrollUserIdRequestDto(
    @Schema(description = "User ID to check against active enrollments in the source integration")
        @NotNull
        @Size(max = 255)
        String userIdentifier) {}
