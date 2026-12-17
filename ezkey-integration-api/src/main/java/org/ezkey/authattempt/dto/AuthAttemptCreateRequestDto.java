/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * DTO: AuthAttemptCreateRequestDto
 * Description: Request DTO for creating a new authentication attempt via the Integration API.
 */

package org.ezkey.authattempt.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.Min;
import org.ezkey.authattempt.dto.jackson.StrictBooleanDeserializer;
import org.ezkey.authattempt.dto.jackson.StrictIntegerDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * Request DTO for creating a new authentication attempt via the Integration API.
 *
 * <p>Supports two identification strategies for locating the target enrollment:
 *
 * <ul>
 *   <li><b>enrollmentId</b>: Direct reference to the enrollment (preferred for precision)
 *   <li><b>userIdentifier</b>: Indirect lookup by user identifier (convenient for single-device
 *       users)
 * </ul>
 *
 * <p>At least one of {@code enrollmentId} or {@code userIdentifier} must be provided. When both are
 * given, they are validated for consistency. The integration is always derived from the API key
 * credential used for authentication.
 *
 * <p><b>Note:</b> {@code integrationId} is NOT required here because it is always derived from the
 * API key used to authenticate the request. This differs from the admin API where an admin may
 * specify a target integration explicitly.
 *
 * <p><b>Project:</b> Ezkey - Open Source Cryptographic MFA Platform
 *
 * <p><b>License:</b> MIT
 *
 * @param enrollmentId direct enrollment ID (optional; required if userIdentifier not provided)
 * @param userIdentifier the user identifier to look up a verified enrollment (optional; required if
 *     enrollmentId not provided)
 * @param ttlSeconds optional per-request TTL in seconds (min 15; values above 120 are clamped;
 *     floats/strings/booleans/null rejected by {@link StrictIntegerDeserializer})
 * @author Ezkey contributors
 * @since 2025
 */
@Schema(
    description =
        "Request body for creating a new authentication attempt. Every attempt carries a"
            + " challenge code."
            + " Optional ttlSeconds overrides the server default TTL (clamped to a maximum of"
            + " 120 seconds; values below 15 are rejected; non-integer JSON rejected).")
public record AuthAttemptCreateRequestDto(
    /**
     * Direct reference to the enrollment. Optional when userIdentifier is provided; when both are
     * given they must refer to the same enrollment.
     */
    @Schema(
            description = "Enrollment ID (optional if userIdentifier is provided)",
            example = "7",
            requiredMode = RequiredMode.NOT_REQUIRED)
        Integer enrollmentId,
    /**
     * User identifier used to locate the verified enrollment within the API key's integration.
     * Optional when enrollmentId is provided.
     */
    @Schema(
            description =
                "User identifier for enrollment lookup (optional if enrollmentId is provided)",
            example = "john.doe@example.com",
            requiredMode = RequiredMode.NOT_REQUIRED)
        String userIdentifier,
    /**
     * Optional initiator-requested TTL in seconds. Absent uses {@code min(configured default,
     * 120)}. Values below 15 are rejected with 400 before enrollment lookup. Values above 120 are
     * clamped to 120. Non-integer JSON (float, string, boolean, explicit null) fails strict
     * deserialization → same generic 400 (#895 Patrick B2). Applied duration is returned as {@code
     * timeoutSeconds} with {@code expiresAt}.
     */
    @Schema(
            description =
                "Optional TTL in seconds for this attempt. JSON integer only (no float/string)."
                    + " Minimum 15. Values above 120 are clamped to 120. When omitted, min(server"
                    + " default, 120) applies.",
            example = "75",
            minimum = "15",
            requiredMode = RequiredMode.NOT_REQUIRED)
        @Min(value = 15, message = "ttlSeconds must be at least 15")
        @JsonProperty("ttlSeconds")
        @JsonDeserialize(using = StrictIntegerDeserializer.class)
        Integer ttlSeconds,
    @Schema(
            description =
                "Optional. true when the integrating application recognizes the browser that"
                    + " started this sign-in (its own known-browser cookie, bound to this"
                    + " username). It is one of the conditions for the automatic sign-in; the"
                    + " server never trusts it alone. JSON boolean only (no string/number, no"
                    + " null). When omitted, false.",
            example = "false",
            requiredMode = RequiredMode.NOT_REQUIRED)
        @JsonProperty("knownBrowser")
        @JsonDeserialize(using = StrictBooleanDeserializer.class)
        Boolean knownBrowser) {}
