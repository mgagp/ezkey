/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Record: EnrollmentResponseDto
 * Description: Response DTO for enrollment data in admin API.
 */

package org.ezkey.enrollment.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Response DTO for enrollment data in admin API.
 *
 * <p>This DTO represents the complete enrollment information returned by the admin API for
 * administrative purposes. It provides comprehensive enrollment details including status,
 * configuration, and metadata while excluding sensitive cryptographic material for security
 * purposes.
 *
 * <p><b>Usage Context:</b> Used by admin API endpoints to return enrollment information to
 * administrators for monitoring and management purposes. Contains all non-sensitive data needed for
 * enrollment administration.
 *
 * <p><b>Core Identification Fields:</b>
 *
 * <ul>
 *   <li><b>enrollmentId:</b> Unique identifier for the enrollment
 *   <li><b>integrationId:</b> Integration identifier this enrollment belongs to
 *   <li><b>enrollmentName:</b> Human-readable name for the enrollment
 * </ul>
 *
 * <p><b>Status Fields:</b>
 *
 * <ul>
 *   <li><b>enrollmentStatus:</b> Enrollment lifecycle status (CREATED, BOUND, VERIFIED, INVALID)
 *   <li><b>enrollmentActive:</b> Flag indicating if the enrollment is currently active
 * </ul>
 *
 * <p><b>Authentication Configuration:</b>
 *
 * <ul>
 *   <li><b>enrollmentChallenge:</b> Challenge value for enrollment verification
 *   <li><b>enrollmentProofToken:</b> Unique code for enrollment verification
 * </ul>
 *
 * <p><b>Security Note:</b> This DTO carries only the crypto material an operator needs (#1180). The
 * enrollment proof token is returned only while the enrollment is {@code CREATED} (QR / manual bind
 * channel) and the challenge only while {@code CREATED} or {@code BOUND} (verify follows bind);
 * integration and device public keys, and all private keys, are never returned. The Auth API
 * verifies device signatures from the stored entity, not from this DTO.
 *
 * <p><b>Project:</b> Ezkey - Open Source Cryptographic MFA Platform
 *
 * <p><b>License:</b> MIT
 *
 * @param enrollmentId Unique identifier for the enrollment (auto-generated primary key)
 * @param integrationId Integration identifier this enrollment belongs to (foreign key reference)
 * @param enrollmentName Human-readable name for the enrollment (e.g., "John's iPhone")
 * @param enrollmentStatus Enrollment lifecycle status (CREATED, BOUND, VERIFIED, INVALID)
 * @param enrollmentActive Flag indicating if the enrollment is currently active
 * @param enrollmentChallenge Challenge value for enrollment verification; null unless CREATED or
 *     BOUND
 * @param enrollmentProofToken Bind secret for the QR / manual channel; null unless CREATED
 * @param verifiedAt When enrollment was verified (device completed binding)
 * @param expiresAt Optional expiration for pending enrollment (null = no expiration)
 * @param createdByAdminId Admin who created this enrollment (null when via API key)
 * @param createdByAdminUsername Username of the creating admin; null when unknown or admin removed
 * @param lastUsedAt When enrollment was last used for successful authentication
 * @param contactEmail Optional contact email for the end-user
 * @param contactPhoneNumber Optional contact phone number for the end-user
 * @param userIdentifier Optional user identifier from the integrating application
 * @param integrationName Display name for the enrollment's integration (e.g. "Ezkey System"); set
 *     when enrichment is used (list and GET by ID)
 * @param tenantId Tenant identifier for the enrollment's integration; set when enrichment is used
 * @param tenantName Tenant display name; set when enrichment is used (list and GET by ID)
 * @param isSystemIntegration Whether this enrollment's integration is the system integration; set
 *     when enrichment is used (e.g. GET by ID)
 * @param operational Whether the enrollment is currently operational: VERIFIED status, active flag
 *     true, and (when integration context is available) full parent chain also operational
 * @param ownerAdminId Administrator who owns this MFA enrollment (one administrator, one
 *     enrollment, #1313); set only on detail responses (GET and PATCH by ID) for a Global Admin
 *     caller, null otherwise
 * @param enrollmentCode The exact JSON of the enrollment QR code, for an authenticator that cannot
 *     scan (#1494); set only on detail responses while the proof token is returned and the Auth API
 *     address is configured, null otherwise
 * @param replacesEnrollmentId Source enrollment this row replaces, when it was created by
 *     re-enrollment; null otherwise (#1788)
 * @author Ezkey contributors
 * @since 2025
 * @see org.ezkey.enrollment.domain.entity.Enrollment
 * @see EnrollmentCreateRequestDto
 * @see EnrollmentCreateResponseDto
 */
@Schema(
    description =
        "Response DTO containing complete enrollment information for administrative purposes")
public record EnrollmentResponseDto(
    @Schema(description = "Unique identifier for the enrollment", example = "123")
        Integer enrollmentId,
    @Schema(
            description =
                "Optimistic lock version. Include in PATCH requests to prevent concurrent update",
            example = "0")
        Long version,
    @Schema(description = "Integration identifier this enrollment belongs to", example = "1")
        Integer integrationId,
    @Schema(description = "Human-readable name for the enrollment", example = "John's iPhone")
        String enrollmentName,
    @Schema(
            description = "Enrollment lifecycle status",
            example = "VERIFIED",
            allowableValues = {"CREATED", "BOUND", "VERIFIED", "INVALID", "REVOKED", "EXPIRED"})
        String enrollmentStatus,
    @Schema(description = "Flag indicating if the enrollment is currently active", example = "true")
        Boolean enrollmentActive,
    @Schema(
            description =
                "Challenge value for enrollment verification; returned only while the enrollment"
                    + " is CREATED or BOUND, null otherwise",
            example = "123456")
        Integer enrollmentChallenge,
    @Schema(
            description =
                "Enrollment bind secret for the QR / manual channel; returned only while the"
                    + " enrollment is CREATED, null otherwise")
        String enrollmentProofToken,
    @Schema(
            description =
                "Client-reported device private key storage tier at verify (NONE, STANDARD,"
                    + " STRONG); null if unknown or legacy",
            allowableValues = {"NONE", "STANDARD", "STRONG"})
        String devicePrivateKeyStorageTier,
    @Schema(description = "When enrollment was verified (device completed binding)")
        java.time.OffsetDateTime verifiedAt,
    @Schema(
            description =
                "Optional expiration for pending enrollment (CREATED/BOUND); null = no expiration")
        java.time.OffsetDateTime expiresAt,
    @Schema(description = "When the enrollment row was created (audit / sorting)")
        java.time.OffsetDateTime createdAt,
    @Schema(description = "Admin who created this enrollment (null when via API key)")
        Integer createdByAdminId,
    @Schema(
            description =
                "Username of the admin who created this enrollment; null when via API key, admin"
                    + " removed, or not resolved",
            example = "tenant.admin",
            nullable = true)
        String createdByAdminUsername,
    @Schema(description = "When enrollment was last used for successful authentication")
        java.time.OffsetDateTime lastUsedAt,
    @Schema(description = "Optional contact email for the end-user") String contactEmail,
    @Schema(
            description =
                "Optional contact phone number for the end-user in canonical E.164 format")
        String contactPhoneNumber,
    @Schema(description = "Optional user identifier from the integrating application")
        String userIdentifier,
    @Schema(
            description =
                "When the enrollment was deactivated (reversible soft-disable); null if never")
        java.time.OffsetDateTime deactivatedAt,
    @Schema(description = "Admin who deactivated this enrollment; null if never deactivated")
        Integer deactivatedByAdminId,
    @Schema(
            description = "Username of the admin who deactivated this enrollment; null if unknown",
            nullable = true)
        String deactivatedByAdminUsername,
    @Schema(description = "When the enrollment was permanently revoked; null if never")
        java.time.OffsetDateTime revokedAt,
    @Schema(description = "Admin who revoked this enrollment; null if never revoked")
        Integer revokedByAdminId,
    @Schema(
            description = "Username of the admin who revoked this enrollment; null if unknown",
            nullable = true)
        String revokedByAdminUsername,
    @Schema(
            description =
                "Display name for the enrollment's integration (e.g. Ezkey System); populated when"
                    + " integration context is joined (list and GET by ID)")
        String integrationName,
    @Schema(
            description =
                "Tenant identifier for the enrollment's integration; populated when integration"
                    + " context is joined")
        Integer tenantId,
    @Schema(
            description =
                "Tenant display name for the enrollment's integration; populated when integration"
                    + " context is joined (list and GET by ID)")
        String tenantName,
    @Schema(
            description =
                "Whether this enrollment's integration is the system integration; populated when"
                    + " integration context is joined")
        Boolean isSystemIntegration,
    @Schema(
            description =
                "Whether the enrollment is currently operational: VERIFIED status, active flag"
                    + " true, and (when integration context is available) full parent chain also"
                    + " operational",
            example = "true")
        Boolean operational,
    @Schema(
            description =
                "Administrator who owns this MFA enrollment (one administrator, one enrollment)."
                    + " Set only on detail responses (GET and PATCH by ID) for a Global Admin"
                    + " caller; null otherwise, including for an enrollment no administrator owns",
            nullable = true,
            example = "7")
        Integer ownerAdminId,
    @Schema(
            description =
                "Enrollment code: the exact JSON the enrollment QR code holds"
                    + " ({enrollmentProofToken, authUrl}), for an authenticator that cannot scan."
                    + " Set only on detail responses (GET and PATCH by ID), while the proof token"
                    + " is returned and ezkey.qr.auth-base-url is configured; null otherwise. It"
                    + " never contains the challenge code (#1494)",
            nullable = true)
        String enrollmentCode,
    @Schema(
            description =
                "Source enrollment this row replaces, when it was created by re-enrollment from a"
                    + " revoked record. Null for a plain create, and null after the source is"
                    + " deleted. Only the server sets it (#1788).",
            nullable = true,
            example = "41")
        Integer replacesEnrollmentId) {

  /**
   * Returns a copy of this response with the given enrollment code (#1494).
   *
   * @param code the enrollment code JSON, or null
   * @return a copy carrying {@code code} as {@link #enrollmentCode()}
   */
  public EnrollmentResponseDto withEnrollmentCode(String code) {
    return new EnrollmentResponseDto(
        enrollmentId,
        version,
        integrationId,
        enrollmentName,
        enrollmentStatus,
        enrollmentActive,
        enrollmentChallenge,
        enrollmentProofToken,
        devicePrivateKeyStorageTier,
        verifiedAt,
        expiresAt,
        createdAt,
        createdByAdminId,
        createdByAdminUsername,
        lastUsedAt,
        contactEmail,
        contactPhoneNumber,
        userIdentifier,
        deactivatedAt,
        deactivatedByAdminId,
        deactivatedByAdminUsername,
        revokedAt,
        revokedByAdminId,
        revokedByAdminUsername,
        integrationName,
        tenantId,
        tenantName,
        isSystemIntegration,
        operational,
        ownerAdminId,
        code,
        replacesEnrollmentId);
  }

  /**
   * Same layout as the default record {@code toString()}, with secret values masked (#756).
   *
   * @return string representation without secret values
   */
  @Override
  public String toString() {
    return "EnrollmentResponseDto["
        + "enrollmentId="
        + enrollmentId
        + ", version="
        + version
        + ", integrationId="
        + integrationId
        + ", enrollmentName="
        + enrollmentName
        + ", enrollmentStatus="
        + enrollmentStatus
        + ", enrollmentActive="
        + enrollmentActive
        + ", enrollmentChallenge="
        + (enrollmentChallenge != null ? "[PROTECTED]" : "null")
        + ", enrollmentProofToken="
        + (enrollmentProofToken != null ? "[PROTECTED]" : "null")
        + ", devicePrivateKeyStorageTier="
        + devicePrivateKeyStorageTier
        + ", verifiedAt="
        + verifiedAt
        + ", expiresAt="
        + expiresAt
        + ", createdAt="
        + createdAt
        + ", createdByAdminId="
        + createdByAdminId
        + ", createdByAdminUsername="
        + createdByAdminUsername
        + ", lastUsedAt="
        + lastUsedAt
        + ", contactEmail="
        + contactEmail
        + ", contactPhoneNumber="
        + contactPhoneNumber
        + ", userIdentifier="
        + userIdentifier
        + ", deactivatedAt="
        + deactivatedAt
        + ", deactivatedByAdminId="
        + deactivatedByAdminId
        + ", deactivatedByAdminUsername="
        + deactivatedByAdminUsername
        + ", revokedAt="
        + revokedAt
        + ", revokedByAdminId="
        + revokedByAdminId
        + ", revokedByAdminUsername="
        + revokedByAdminUsername
        + ", integrationName="
        + integrationName
        + ", tenantId="
        + tenantId
        + ", tenantName="
        + tenantName
        + ", isSystemIntegration="
        + isSystemIntegration
        + ", operational="
        + operational
        + ", ownerAdminId="
        + ownerAdminId
        + ", enrollmentCode="
        + (enrollmentCode != null ? "[PROTECTED]" : "null")
        + ", replacesEnrollmentId="
        + replacesEnrollmentId
        + ']';
  }
}
