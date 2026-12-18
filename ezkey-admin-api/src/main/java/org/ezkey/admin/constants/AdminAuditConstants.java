/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Constants: AdminAuditConstants
 * Description: Audit action constants for admin API operations.
 */

package org.ezkey.admin.constants;

import org.ezkey.audit.constants.AuthAttemptAuditConstants;

/**
 * Audit action constants for admin API operations.
 *
 * <p>This class centralizes all audit action strings used throughout the admin API controllers.
 * Centralizing these constants provides several benefits:
 *
 * <ul>
 *   <li>Eliminates magic strings scattered throughout the codebase
 *   <li>Prevents typos in audit action strings
 *   <li>Makes refactoring audit actions easier (single point of change)
 *   <li>Improves code readability and maintainability
 *   <li>Facilitates audit log analysis and querying
 * </ul>
 *
 * <p><b>Naming Convention:</b> Constants are grouped by feature area (LOGIN, LOGOUT, RECOVERY,
 * ENROLLMENT, AUTH_ATTEMPT) and follow the pattern: {FEATURE}_{STATUS}
 *
 * <p><b>Usage Example:</b>
 *
 * <pre>
 * auditLogService.log(
 *     AuditHelper.logSuccess(context, EventType.ADMIN_LOGIN,
 *         AdminAuditConstants.LOGIN_SUCCESS, "Username: john.doe"));
 * </pre>
 *
 * <p><b>Project:</b> Ezkey - Open Source Cryptographic MFA Platform
 *
 * <p><b>License:</b> MIT
 *
 * @author Ezkey contributors
 * @since 2025
 */
public final class AdminAuditConstants {

  private AdminAuditConstants() {
    // Prevent instantiation - this is a constants class
  }

  // ═══════════════════════════════════════════════════════════════════════════
  // Admin Authentication Actions
  // ═══════════════════════════════════════════════════════════════════════════

  /** Audit action for successful admin login. */
  public static final String LOGIN_SUCCESS = "login_success";

  /** Audit action when an MFA request was created and the client must call /passwordless-wait. */
  public static final String LOGIN_MFA_REQUESTED = "login_mfa_requested";

  /** Audit action when /passwordless-wait completed and a bearer session was issued. */
  public static final String LOGIN_MFA_SESSION_ISSUED = "login_mfa_session_issued";

  /** Audit action when the auth attempt expired before approval (including cancelled). */
  public static final String LOGIN_MFA_EXPIRED = "login_mfa_expired";

  /** Audit action when the device explicitly rejected the authentication request. */
  public static final String LOGIN_MFA_REJECTED = "login_mfa_rejected";

  /** Audit action when no device response was received within the wait window. */
  public static final String LOGIN_MFA_TIMEOUT = "login_mfa_timeout";

  /**
   * Audit action when the device signed a response but the code entered on it did not match (the
   * attempt ended {@code INVALID}). Before #1465 this case was recorded as {@code
   * login_mfa_invalid_signature}; older rows keep that value.
   */
  public static final String LOGIN_MFA_CHALLENGE_MISMATCH = "login_mfa_challenge_mismatch";

  /**
   * Audit action when the challenge code sent by the client to /passwordless-wait was missing,
   * unexpected or did not match the attempt (HTTP 401, before any device outcome).
   */
  public static final String LOGIN_MFA_INVALID_CHALLENGE = "login_mfa_invalid_challenge";

  /** Audit action for unexpected errors during /passwordless-wait. */
  public static final String LOGIN_MFA_ERROR = "login_mfa_error";

  /**
   * Audit action when the device approved but the final database revalidation found the
   * administrator, enrollment or tenant no longer operational. The client gets a generic 401; the
   * internal reason is in {@code error_message} only.
   */
  public static final String LOGIN_SESSION_ISSUANCE_REFUSED = "login_session_issuance_refused";

  /**
   * Audit action when {@code /login} refused the username before MFA (unknown, inactive, pending
   * activation, tenant deactivated, no bound device). The client gets the decoy pending response;
   * the internal reason is in {@code error_message} only (#1586 A10).
   */
  public static final String LOGIN_REFUSED_BEFORE_MFA = "login_refused_before_mfa";

  /**
   * Audit action when {@code /login} of an eligible administrator is refused because the enrollment
   * holds the maximum number of live attempts (ADR-0021, 409).
   */
  public static final String LOGIN_REFUSED_ATTEMPT_CAP = "login_refused_attempt_cap";

  /** Audit action for failed admin login (invalid credentials, etc.). */
  public static final String LOGIN_FAILURE = "login_failure";

  /** Audit action for successful admin logout. */
  public static final String LOGOUT_SUCCESS = "logout_success";

  // ═══════════════════════════════════════════════════════════════════════════
  // Admin Recovery Actions
  // ═══════════════════════════════════════════════════════════════════════════

  /** Audit action for successful use of recovery code. */
  public static final String RECOVERY_CODE_USED = "recovery_code_used";

  /** Audit action for failed recovery code validation. */
  public static final String RECOVERY_CODE_FAILED = "recovery_code_failed";

  /** Audit action for unexpected error during recovery. */
  public static final String RECOVERY_ERROR = "recovery_error";

  /** Audit action for successful consumption of an activation code. */
  public static final String ACTIVATION_CODE_USED = "activation_code_used";

  /** Audit action for failed activation-code validation or activation attempt. */
  public static final String ACTIVATION_CODE_FAILED = "activation_code_failed";

  /** Audit action for unexpected activation errors. */
  public static final String ACTIVATION_ERROR = "activation_error";

  /** Audit action when a Global Admin successfully re-issues a deferred activation code. */
  public static final String ACTIVATION_CODE_REISSUED = "activation_code_reissued";

  /** Audit action when activation-code re-issue is rejected. */
  public static final String ACTIVATION_CODE_REISSUE_FAILED = "activation_code_reissue_failed";

  /** Audit action when enrollment reset via recovery token completed successfully. */
  public static final String ENROLLMENT_RESET_VIA_RECOVERY = "enrollment_reset_via_recovery";

  /**
   * Audit action when enrollment reset via recovery token failed (expected or validation errors).
   */
  public static final String ENROLLMENT_RESET_VIA_RECOVERY_FAILED =
      "enrollment_reset_via_recovery_failed";

  /** Audit action for successful regeneration of recovery codes. */
  public static final String RECOVERY_CODES_REGENERATED = "recovery_codes_regenerated";

  /** Audit action for successful initial issuance of recovery codes. */
  public static final String RECOVERY_CODES_ISSUED = "recovery_codes_issued";

  /** Audit action for failed regeneration of recovery codes. */
  public static final String RECOVERY_CODES_REGENERATION_FAILED =
      "recovery_codes_regeneration_failed";

  /** Audit action for failed initial issuance of recovery codes. */
  public static final String RECOVERY_CODES_ISSUANCE_FAILED = "recovery_codes_issuance_failed";

  // ═══════════════════════════════════════════════════════════════════════════
  // Enrollment Management Actions
  // ═══════════════════════════════════════════════════════════════════════════

  /** Audit action for successful enrollment creation. */
  public static final String ENROLLMENT_CREATED = "enrollment_created";

  /** Re-enrollment of a revoked enrollment succeeded. Event type stays ENROLLMENT_CREATED. */
  public static final String ENROLLMENT_REENROLLED = "enrollment_reenrolled";

  /** Re-enrollment was refused. Event type stays ENROLLMENT_CREATED. */
  public static final String ENROLLMENT_REENROLL_FAILED = "enrollment_reenroll_failed";

  /** Audit action for failed enrollment creation (validation error). */
  public static final String ENROLLMENT_CREATION_FAILED = "enrollment_creation_failed";

  /** Audit action for unexpected error during enrollment creation. */
  public static final String ENROLLMENT_CREATION_ERROR = "enrollment_creation_error";

  /**
   * Audit action: an administrator's bind material (proof token, challenge or QR) was shown to an
   * operator through {@code /admins/{id}/onboarding*} (#1313).
   */
  public static final String ADMIN_BIND_MATERIAL_REVEALED = "admin_bind_material_revealed";

  /** Audit action for successful enrollment metadata update. */
  public static final String ENROLLMENT_UPDATED = "enrollment_updated";

  /** Audit action for failed enrollment update (validation, not found, optimistic lock). */
  public static final String ENROLLMENT_UPDATE_FAILED = "enrollment_update_failed";

  /** Audit action for successful enrollment deletion. */
  public static final String ENROLLMENT_DELETED = "enrollment_deleted";

  /** Audit action for failed enrollment deletion (not found). */
  public static final String ENROLLMENT_DELETION_FAILED = "enrollment_deletion_failed";

  /** Audit action for successful enrollment revocation (permanent, admin-initiated). */
  public static final String ENROLLMENT_REVOKED = "enrollment_revoked";

  /** Audit action: the provider took the enrollment QR email. */
  public static final String ENROLLMENT_QR_DELIVERY_ACCEPTED = "enrollment_qr_delivery_accepted";

  /** Audit action: the enrollment QR email did not leave. */
  public static final String ENROLLMENT_QR_DELIVERY_REJECTED = "enrollment_qr_delivery_rejected";

  /** Audit action: the enrollment QR email may have left. */
  public static final String ENROLLMENT_QR_DELIVERY_UNKNOWN = "enrollment_qr_delivery_unknown";

  /** Audit action: the core refused the send before calling a connector. */
  public static final String ENROLLMENT_QR_DELIVERY_REFUSED = "enrollment_qr_delivery_refused";

  /** Audit action for failed enrollment revocation. */
  public static final String ENROLLMENT_REVOCATION_FAILED = "enrollment_revocation_failed";

  /** Audit action for successful enrollment deactivation (reversible). */
  public static final String ENROLLMENT_DEACTIVATED = "enrollment_deactivated";

  /** Audit action for failed enrollment deactivation. */
  public static final String ENROLLMENT_DEACTIVATION_FAILED = "enrollment_deactivation_failed";

  /** Audit action for successful enrollment reactivation. */
  public static final String ENROLLMENT_REACTIVATED = "enrollment_reactivated";

  /** Audit action for failed enrollment reactivation. */
  public static final String ENROLLMENT_REACTIVATION_FAILED = "enrollment_reactivation_failed";

  /** Audit action for successful bulk enrollment revocation for an integration. */
  public static final String ENROLLMENT_REVOKE_ALL = "enrollment_revoke_all";

  /** Audit action for failed bulk enrollment revocation. */
  public static final String ENROLLMENT_REVOKE_ALL_FAILED = "enrollment_revoke_all_failed";

  /** Audit action for successful bulk enrollment deactivation for an integration. */
  public static final String ENROLLMENT_DEACTIVATE_ALL = "enrollment_deactivate_all";

  /** Audit action for failed bulk enrollment deactivation. */
  public static final String ENROLLMENT_DEACTIVATE_ALL_FAILED = "enrollment_deactivate_all_failed";

  /** Audit action for successful bulk enrollment reactivation for an integration. */
  public static final String ENROLLMENT_REACTIVATE_ALL = "enrollment_reactivate_all";

  /** Audit action for failed bulk enrollment reactivation. */
  public static final String ENROLLMENT_REACTIVATE_ALL_FAILED = "enrollment_reactivate_all_failed";

  /**
   * Audit action when an auth attempt creation is blocked due to inactive or revoked enrollment.
   */
  public static final String ENROLLMENT_AUTH_ATTEMPT_BLOCKED = "enrollment_auth_attempt_blocked";

  // ═══════════════════════════════════════════════════════════════════════════
  // Authentication Attempt Actions
  // ═══════════════════════════════════════════════════════════════════════════

  /** Audit action for successful auth attempt creation. */
  public static final String AUTH_ATTEMPT_CREATED = "auth_attempt_created";

  /** Audit action for failed auth attempt creation (validation error). */
  public static final String AUTH_ATTEMPT_CREATION_FAILED = "auth_attempt_creation_failed";

  /** Audit action for unexpected error during auth attempt creation. */
  public static final String AUTH_ATTEMPT_CREATION_ERROR = "auth_attempt_creation_error";

  /** Audit action for successful auth attempt cancellation. */
  public static final String AUTH_ATTEMPT_CANCELLED = "auth_attempt_cancelled";

  /** Audit action for failed auth attempt cancellation (already completed or not found). */
  public static final String AUTH_ATTEMPT_CANCELLATION_FAILED = "auth_attempt_cancellation_failed";

  /**
   * Auth attempt passed {@code expires_at} while still {@code PENDING} or {@code READ}; scheduled
   * job persisted {@code EXPIRED}.
   *
   * <p>Same value as {@link AuthAttemptAuditConstants#AUTH_ATTEMPT_EXPIRED_SCHEDULER}.
   */
  public static final String AUTH_ATTEMPT_EXPIRED_SCHEDULER =
      AuthAttemptAuditConstants.AUTH_ATTEMPT_EXPIRED_SCHEDULER;

  // ═══════════════════════════════════════════════════════════════════════════
  // Token Prefixes
  // ═══════════════════════════════════════════════════════════════════════════

  /** Prefix for recovery tokens to distinguish them from bearer tokens. */
  public static final String RECOVERY_TOKEN_PREFIX = "ezkey_recovery_";

  /** Prefix for activation tokens to distinguish them from bearer and recovery tokens. */
  public static final String ACTIVATION_TOKEN_PREFIX = "ezkey_activation_";

  /** Prefix for bearer tokens in Authorization header. */
  public static final String BEARER_PREFIX = "Bearer ";

  // ═══════════════════════════════════════════════════════════════════════════
  // API Key Actions
  // ═══════════════════════════════════════════════════════════════════════════

  /** Audit action for successful API key creation. */
  public static final String API_KEY_CREATED = "api_key_created";

  /** Audit action for failed API key creation. */
  public static final String API_KEY_CREATION_FAILED = "api_key_creation_failed";

  /** Audit action for successful API key config update. */
  public static final String API_KEY_UPDATED = "api_key_updated";

  /** Audit action for failed API key update (validation, not found, optimistic lock). */
  public static final String API_KEY_UPDATE_FAILED = "api_key_update_failed";

  /** Audit action for successful API key revocation. */
  public static final String API_KEY_REVOKED = "api_key_revoked";

  /** Audit action for API key not found during revocation. */
  public static final String API_KEY_REVOCATION_NOT_FOUND = "api_key_revocation_not_found";

  // ═══════════════════════════════════════════════════════════════════════════
  // Integration Actions
  // ═══════════════════════════════════════════════════════════════════════════

  /** Audit action for successful integration creation. */
  public static final String INTEGRATION_CREATED = "integration_created";

  /** Audit action for a pending-attempt policy change. */
  public static final String INTEGRATION_UPDATED = "integration_updated";

  /** Audit action for failed integration creation. */
  public static final String INTEGRATION_CREATION_FAILED = "integration_creation_failed";

  /** Audit action for unexpected integration creation errors. */
  public static final String INTEGRATION_CREATION_ERROR = "integration_creation_error";

  /**
   * Audit action for a change of the automatic sign-in setting of an integration (#1892). Recorded
   * under the {@code INTEGRATION_UPDATED} event type, with the old and the new value.
   */
  public static final String INTEGRATION_AUTO_ACCEPT_CHANGED = "integration_auto_accept_changed";

  /** Automatic sign-in refused on the system integration (an attempt to bend L4, #1922). */
  public static final String INTEGRATION_AUTO_ACCEPT_REFUSED = "integration_auto_accept_refused";

  /** Audit action for successful integration retirement. */
  public static final String INTEGRATION_RETIRED = "integration_retired";

  /** Audit action for successful integration deletion. */
  public static final String INTEGRATION_DELETED = "integration_deleted";

  // ═══════════════════════════════════════════════════════════════════════════
  // Tenant Actions
  // ═══════════════════════════════════════════════════════════════════════════

  /** Audit action for successful tenant creation. */
  public static final String TENANT_CREATED = "tenant_created";

  /** Audit action for failed tenant creation. */
  public static final String TENANT_CREATION_FAILED = "tenant_creation_failed";

  /** Audit action for successful tenant update. */
  public static final String TENANT_UPDATED = "tenant_updated";

  /** Audit action for successful tenant deactivation. */
  public static final String TENANT_DEACTIVATED = "tenant_deactivated";

  /** Audit action for successful tenant activation (reactivation). */
  public static final String TENANT_ACTIVATED = "tenant_activated";

  // ═══════════════════════════════════════════════════════════════════════════════════════════════
  // Admin Provisioning Actions
  // ═══════════════════════════════════════════════════════════════════════════════════════════════

  /** Audit action for successful global administrator creation. */
  public static final String ADMIN_GLOBAL_CREATED = "admin_global_created";

  /** Audit action for failed global administrator creation. */
  public static final String ADMIN_GLOBAL_CREATION_FAILED = "admin_global_creation_failed";

  /** Audit action for successful tenant administrator creation. */
  public static final String ADMIN_TENANT_CREATED = "admin_tenant_created";

  /** Audit action for failed tenant administrator creation. */
  public static final String ADMIN_TENANT_CREATION_FAILED = "admin_tenant_creation_failed";

  /** Audit action for successful administrator profile update. */
  public static final String ADMIN_PROFILE_UPDATED = "admin_profile_updated";

  /** Audit action for failed administrator profile update. */
  public static final String ADMIN_PROFILE_UPDATE_FAILED = "admin_profile_update_failed";

  /** Audit action for successful administrator deactivation. */
  public static final String ADMIN_DEACTIVATED = "admin_deactivated";

  /**
   * Audit action for failed administrator deactivation (not found, limit, or self-deactivation).
   */
  public static final String ADMIN_DEACTIVATION_FAILED = "admin_deactivation_failed";

  /** Audit action for successful administrator activation (reactivation). */
  public static final String ADMIN_ACTIVATED = "admin_activated";

  /** Audit action for failed administrator activation (not found). */
  public static final String ADMIN_ACTIVATION_FAILED = "admin_activation_failed";

  // ═══════════════════════════════════════════════════════════════════════════════════════════════
  // Encryption Key Actions
  // ═══════════════════════════════════════════════════════════════════════════════════════════════

  /** Audit action for a manually triggered encryption key rotation. */
  public static final String ENCRYPTION_KEY_ROTATION_MANUAL = "encryption_key_rotation_manual";

  /** Audit action for accepting a manual full re-encryption enqueue. */
  public static final String ENCRYPTION_FULL_REENCRYPTION_ACCEPTED =
      "manual_full_reencryption_accepted";

  /** Audit action for accepting re-encryption enqueue for a specific old key. */
  public static final String ENCRYPTION_KEY_REENCRYPTION_ACCEPTED =
      "manual_key_reencryption_accepted";

  /** Audit action for creating re-encryption batches without processing. */
  public static final String ENCRYPTION_BATCH_CREATION_MANUAL = "manual_batch_creation";

  /** Audit action for resuming a failed or paused re-encryption batch. */
  public static final String ENCRYPTION_BATCH_RESUME = "manual_batch_resume";
}
