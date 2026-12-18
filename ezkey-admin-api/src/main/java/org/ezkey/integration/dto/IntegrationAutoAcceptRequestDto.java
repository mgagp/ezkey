/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.integration.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.NotNull;

/**
 * Request body of {@code POST /api/v1/integrations/{id}/auto-accept} (#1892).
 *
 * @param enabled {@code true} to allow the automatic sign-in from known browsers, {@code false} to
 *     turn it off (the kill switch)
 * @since 2026
 */
@Schema(description = "Turns the automatic sign-in from known browsers on or off")
public record IntegrationAutoAcceptRequestDto(
    @NotNull
        @Schema(
            description =
                "true to let a known browser sign in by scanning alone (when the person also opted"
                    + " in on the phone); false to turn it off. Off applies from the next pull or"
                    + " response, including to sign-ins already scanned.",
            example = "true",
            requiredMode = RequiredMode.REQUIRED)
        Boolean enabled) {}
