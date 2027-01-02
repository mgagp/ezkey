/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.exception;

/**
 * Stable RFC 9457 {@code type} URIs and safe client-facing {@code title} / {@code detail} strings
 * for the Auth API. Exception messages from the Java stack must never be copied to clients verbatim
 * when they may leak identifiers or security-sensitive hints.
 */
public final class AuthApiProblemCatalog {

  /** Base URI for Auth API problem types. */
  public static final String BASE = "https://ezkey.io/problems/auth";

  public static final String TYPE_RESOURCE_NOT_FOUND = BASE + "/resource-not-found";
  public static final String TYPE_METHOD_NOT_ALLOWED = BASE + "/method-not-allowed";
  public static final String TYPE_ENROLLMENT_ALREADY_BOUND = BASE + "/enrollment-already-bound";
  public static final String TYPE_ENROLLMENT_BINDING_FAILED = BASE + "/enrollment-binding-failed";
  public static final String TYPE_ENROLLMENT_INVITATION_EXPIRED =
      BASE + "/enrollment-invitation-expired";
  public static final String TYPE_ENROLLMENT_NOT_AVAILABLE = BASE + "/enrollment-not-available";
  public static final String TYPE_ENROLLMENT_INTEGRATION_NOT_FOUND =
      BASE + "/enrollment-integration-not-found";
  public static final String TYPE_ENROLLMENT_VERIFY_FAILED = BASE + "/enrollment-verify-failed";
  public static final String TYPE_ENROLLMENT_INSTANCE_INFO_FAILED =
      BASE + "/enrollment-instance-info-failed";
  public static final String TYPE_ENROLLMENT_STATE_CONFLICT = BASE + "/enrollment-state-conflict";
  public static final String TYPE_AUTH_ATTEMPT_BINDING_FAILED =
      BASE + "/auth-attempt-binding-failed";

  /**
   * Unified client-facing conflict for {@code /respond}: attempt not found, still {@code PENDING},
   * or terminal / cancelled. Distinction stays in server logs only (#844 Marc m1). Wall-clock
   * expiry after {@code expiresAt} uses {@link #TYPE_AUTH_ATTEMPT_EXPIRED} instead (#895).
   */
  public static final String TYPE_AUTH_ATTEMPT_STATE_CONFLICT =
      BASE + "/auth-attempt-state-conflict";

  /**
   * Respond refused because the attempt's {@code expiresAt} has passed (#895). Distinct from {@link
   * #TYPE_AUTH_ATTEMPT_STATE_CONFLICT} so Demo Device / mobile can show an expired message.
   */
  public static final String TYPE_AUTH_ATTEMPT_EXPIRED = BASE + "/auth-attempt-expired";

  public static final String TYPE_AUTH_ATTEMPT_RESPOND_FAILED =
      BASE + "/auth-attempt-respond-failed";

  /**
   * Per-enrollment integration private key missing/blank when a signed respond body is required.
   * Runtime HTTP 503 (transaction rolls back) — never an unsigned 200; no JVM startup gate (#844).
   */
  public static final String TYPE_INTEGRATION_SIGNING_UNAVAILABLE =
      BASE + "/integration-signing-unavailable";

  public static final String TYPE_VALIDATION_FAILED = BASE + "/validation-failed";
  public static final String TYPE_INVALID_REQUEST_BODY = BASE + "/invalid-request-body";
  public static final String TYPE_UNSUPPORTED_MEDIA_TYPE = BASE + "/unsupported-media-type";
  public static final String TYPE_INTERNAL_ERROR = BASE + "/internal-error";

  /**
   * The request names a protocol generation this server does not support (#2036). The extension
   * property {@code supportedGenerations} tells the device which side must be updated.
   */
  public static final String TYPE_UNSUPPORTED_PROTOCOL_GENERATION =
      BASE + "/unsupported-protocol-generation";

  /** Stable problem type when audit-chain supervision cannot confirm checkpoint progress. */
  public static final String TYPE_AUDIT_CHAIN_HEARTBEAT_DEGRADED =
      "https://ezkey.io/problems/system/audit-chain-heartbeat-degraded";

  public static final String TITLE_RESOURCE_NOT_FOUND = "Resource not found";
  public static final String TITLE_METHOD_NOT_ALLOWED = "Method not allowed";
  public static final String TITLE_CONFLICT = "Request cannot be completed";
  public static final String TITLE_BAD_REQUEST = "Request not acceptable";
  public static final String TITLE_UNSUPPORTED_MEDIA_TYPE = "Unsupported media type";
  public static final String TITLE_VALIDATION_FAILED = "Validation failed";
  public static final String TITLE_INTERNAL_ERROR = "Internal error";
  public static final String TITLE_UNSUPPORTED_PROTOCOL_GENERATION =
      "Protocol generation not supported";

  public static final String TITLE_SERVICE_UNAVAILABLE = "Service unavailable";

  /** Safe detail when the resource type must not be disclosed. */
  public static final String DETAIL_RESOURCE_NOT_FOUND =
      "The requested resource could not be found.";

  public static final String DETAIL_METHOD_NOT_ALLOWED =
      "The HTTP method is not allowed for this resource.";

  public static final String DETAIL_ENROLLMENT_ALREADY_BOUND =
      "This enrollment is no longer available for binding.";
  public static final String DETAIL_ENROLLMENT_BINDING_FAILED =
      "Enrollment could not be completed. Verify the invitation and try again.";
  public static final String DETAIL_ENROLLMENT_INVITATION_EXPIRED =
      "This enrollment invitation is no longer valid.";
  public static final String DETAIL_ENROLLMENT_NOT_AVAILABLE =
      "Enrollment could not be completed. The invitation may already have been used.";
  public static final String DETAIL_ENROLLMENT_INTEGRATION_NOT_FOUND =
      "Enrollment could not be completed due to a configuration issue.";
  public static final String DETAIL_ENROLLMENT_VERIFY_FAILED =
      "Verification could not be completed. Check the request and try again.";
  public static final String DETAIL_ENROLLMENT_INSTANCE_INFO_FAILED =
      "Installation branding could not be retrieved. Check the request and try again.";
  public static final String DETAIL_ENROLLMENT_STATE_CONFLICT =
      "Enrollment is in a state that does not allow this operation.";
  public static final String DETAIL_AUTH_ATTEMPT_FAILED =
      "The authentication request could not be processed.";
  public static final String DETAIL_AUTH_ATTEMPT_STATE_CONFLICT =
      "The authentication request is in a state that does not allow this operation.";
  public static final String DETAIL_AUTH_ATTEMPT_EXPIRED =
      "This authentication request has expired.";
  public static final String DETAIL_AUTH_ATTEMPT_RESPOND_FAILED =
      "The response could not be processed.";
  public static final String DETAIL_INTEGRATION_SIGNING_UNAVAILABLE =
      "Authentication signing is temporarily unavailable. Retry later.";
  public static final String DETAIL_VALIDATION_FAILED =
      "One or more fields are invalid or missing.";
  public static final String DETAIL_INVALID_JSON = "The request body could not be read.";
  public static final String DETAIL_UNSUPPORTED_MEDIA_TYPE =
      "The request Content-Type is not supported.";
  public static final String DETAIL_UNSUPPORTED_PROTOCOL_GENERATION =
      "This server does not support the protocol generation of the request.";
  public static final String DETAIL_INTERNAL = "An unexpected error occurred. Please try again.";

  public static final String DETAIL_AUDIT_CHAIN_HEARTBEAT_DEGRADED =
      "Authentication is temporarily unavailable because audit-chain supervision cannot confirm "
          + "checkpoint progress. Retry later.";

  private AuthApiProblemCatalog() {}
}
