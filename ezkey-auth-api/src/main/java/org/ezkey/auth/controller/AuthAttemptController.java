/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Controller: AuthAttemptController
 * Description: REST controller for mobile authentication attempt API v1.
 */

package org.ezkey.auth.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.ezkey.audit.constants.AuthAttemptAuditConstants;
import org.ezkey.audit.domain.ApiName;
import org.ezkey.audit.domain.EventStatus;
import org.ezkey.audit.domain.EventType;
import org.ezkey.audit.domain.entity.AuditLog;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.audit.util.ClientContext;
import org.ezkey.auth.config.TrustedProxyProperties;
import org.ezkey.auth.util.AuditHelper;
import org.ezkey.authattempt.domain.AuthAttemptPendingResponse;
import org.ezkey.authattempt.domain.AuthAttemptRespondResponse;
import org.ezkey.authattempt.domain.AuthenticationResult;
import org.ezkey.authattempt.domain.entity.AuthAttempt;
import org.ezkey.authattempt.domain.repository.AuthAttemptRepository;
import org.ezkey.authattempt.dto.AuthAttemptPendingRequestDto;
import org.ezkey.authattempt.dto.AuthAttemptPendingResponseDto;
import org.ezkey.authattempt.dto.AuthAttemptRespondRequestDto;
import org.ezkey.authattempt.dto.AuthAttemptRespondResponseDto;
import org.ezkey.authattempt.mapper.AuthAttemptAuthApiMapper;
import org.ezkey.authattempt.service.AuthAttemptService;
import org.ezkey.enrollment.domain.entity.Enrollment;
import org.ezkey.enrollment.domain.repository.EnrollmentRepository;
import org.ezkey.exception.auth.AuthAttemptStateConflictException;
import org.ezkey.integration.domain.entity.Integration;
import org.ezkey.integration.domain.repository.EzkeyAdminRepository;
import org.ezkey.integration.domain.repository.IntegrationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller for mobile authentication attempt API v1.
 *
 * <p>This controller provides REST endpoints for mobile device authentication operations in the
 * auth-api (external). It handles the mobile authentication flow where devices check for pending
 * authentication requests and submit their responses. Uses cryptographic signatures for secure
 * authentication validation.
 *
 * <p><b>Auth API Endpoints (Mobile):</b>
 *
 * <ul>
 *   <li><b>POST /api/v1/auth-attempts/pending</b> - Check for pending authentication requests
 *   <li><b>POST /api/v1/auth-attempts/respond</b> - Submit authentication response
 * </ul>
 *
 * <p><b>Usage Context:</b> This is part of the auth-api (port 8080) for mobile device consumption.
 * The mobile app uses these endpoints to implement the pull-based authentication model with
 * cryptographic signature validation.
 *
 * <p><b>Security Model:</b> All requests include cryptographic signatures in the body to ensure
 * request authenticity and prevent unauthorized access.
 *
 * <p><b>Project:</b> Ezkey - Open Source Cryptographic MFA Platform
 *
 * <p><b>License:</b> MIT
 *
 * @author Ezkey contributors
 * @since 2025
 * @see AuthAttemptService
 * @see AuthAttemptPendingRequestDto
 * @see AuthAttemptPendingResponseDto
 * @see AuthAttemptRespondRequestDto
 * @see AuthAttemptRespondResponseDto
 */
@RestController
@RequestMapping("/api/v1/auth-attempts")
@Tag(
    name = "Authentication Attempts",
    description =
        "Mobile authentication attempt operations for checking pending requests and submitting"
            + " responses")
public class AuthAttemptController {

  /** Logger for authentication attempt controller operations. */
  private static final Logger LOG = LoggerFactory.getLogger(AuthAttemptController.class);

  /** Rate limiting endpoint path for pending authentication requests. */
  public static final String ENDPOINT_PENDING = "/pending";

  /** Full rate limiting path for pending authentication requests. */
  public static final String FULL_PATH_PENDING = "/api/v1/auth-attempts" + ENDPOINT_PENDING;

  /** Rate limiting endpoint path for submitting authentication responses. */
  public static final String ENDPOINT_RESPOND = "/respond";

  /** Full rate limiting path for respond endpoint. */
  public static final String FULL_PATH_RESPOND = "/api/v1/auth-attempts" + ENDPOINT_RESPOND;

  /** Service for managing authentication attempt business logic. */
  private final AuthAttemptService authAttemptService;

  /** Mapper for converting between domain entities and DTOs. */
  private final AuthAttemptAuthApiMapper authAttemptMapper;

  /** Service for audit logging of security-critical operations. */
  private final AuditLogService auditLogService;

  /** Repository for resolving auth attempt to enrollment for tenant association. */
  private final AuthAttemptRepository authAttemptRepository;

  /** Repository for resolving enrollment to integration for tenant association. */
  private final EnrollmentRepository enrollmentRepository;

  /** Repository for resolving integration to tenant for audit log tenant association. */
  private final IntegrationRepository integrationRepository;

  /** Repository for resolving tenant from admin MFA enrollment for audit log tenant association. */
  private final EzkeyAdminRepository adminRepository;

  /** Trusted proxy CIDR list for client IP resolution in audit. */
  private final TrustedProxyProperties trustedProxyProperties;

  /**
   * Constructs the mobile authentication attempt controller with required dependencies.
   *
   * @param authAttemptService the JPA-based authorization attempt service
   * @param authAttemptMapper the MapStruct mapper for entity-DTO conversions
   * @param auditLogService the audit log service for security monitoring
   * @param authAttemptRepository the auth attempt repository for tenant resolution
   * @param enrollmentRepository the enrollment repository for tenant resolution
   * @param integrationRepository the integration repository for tenant resolution in audit logs
   * @param adminRepository the admin repository for resolving tenant from admin MFA enrollment
   * @param trustedProxyProperties trusted proxy CIDR list for client IP resolution (may be null)
   */
  public AuthAttemptController(
      final AuthAttemptService authAttemptService,
      final AuthAttemptAuthApiMapper authAttemptMapper,
      final AuditLogService auditLogService,
      final AuthAttemptRepository authAttemptRepository,
      final EnrollmentRepository enrollmentRepository,
      final IntegrationRepository integrationRepository,
      final EzkeyAdminRepository adminRepository,
      final TrustedProxyProperties trustedProxyProperties) {
    this.authAttemptService = authAttemptService;
    this.authAttemptMapper = authAttemptMapper;
    this.auditLogService = auditLogService;
    this.authAttemptRepository = authAttemptRepository;
    this.enrollmentRepository = enrollmentRepository;
    this.integrationRepository = integrationRepository;
    this.adminRepository = adminRepository;
    this.trustedProxyProperties = trustedProxyProperties;
  }

  /**
   * Retrieve pending authentication attempts for a mobile device.
   *
   * <p>Security Enhancement: Enrollment identification moved from URL path to request body using
   * enrollmentProofToken to prevent enumeration attacks.
   *
   * <p>The mobile device polls this endpoint to check if there are pending authentication requests
   * for its enrollment. The request body contains a cryptographic signature proving the
   * authenticity of the request. Returns 200 with the pending request details, or 204 No Content if
   * no pending requests exist.
   *
   * <p><b>MFA Security Context:</b> This endpoint implements the pull-based authentication model
   * where devices regularly poll for pending authentication requests. The absence of pending
   * requests (204 No Content) is a normal operational state, not an error.
   *
   * <p><b>Security Enhancement:</b> This endpoint now uses enrollmentProofToken in the request body
   * instead of enrollmentId in the URL path to prevent enumeration attacks. The
   * enrollmentProofToken provides cryptographic proof of enrollment ownership.
   *
   * @param request the pending request containing enrollment proof token and device authentication
   * @param httpRequest the HTTP servlet request for extracting audit information (IP, user agent)
   * @return ResponseEntity containing pending authentication details with HTTP 200, or 204 No
   *     Content if no pending requests, or 400 for invalid requests
   * @throws org.ezkey.exception.auth.AuthAttemptRequestFailedException if enrollment proof token is
   *     invalid or enrollment not found (mapped to HTTP 400 by {@code GlobalExceptionHandler})
   * @since 2025
   */
  @PostMapping("/pending")
  @Operation(
      summary = "Get pending authentication attempt",
      description =
          "Retrieve pending authentication attempts using secure enrollment proof token. This"
              + " endpoint prevents enumeration attacks by requiring cryptographic proof of"
              + " enrollment ownership.")
  @ApiResponses(
      value = {
        @ApiResponse(
            responseCode = "200",
            description = "Pending authentication attempt found",
            content =
                @io.swagger.v3.oas.annotations.media.Content(
                    schema =
                        @io.swagger.v3.oas.annotations.media.Schema(
                            implementation = AuthAttemptPendingResponseDto.class))),
        @ApiResponse(
            responseCode = "204",
            description = "No pending authentication attempts",
            content = @io.swagger.v3.oas.annotations.media.Content),
        @ApiResponse(
            responseCode = "400",
            description = "Invalid request or enrollment proof token",
            content =
                @io.swagger.v3.oas.annotations.media.Content(
                    schema =
                        @io.swagger.v3.oas.annotations.media.Schema(
                            implementation = ProblemDetail.class))),
        @ApiResponse(
            responseCode = "429",
            description = "Rate limit exceeded",
            content = @io.swagger.v3.oas.annotations.media.Content)
      })
  public ResponseEntity<AuthAttemptPendingResponseDto> pending(
      @Valid @RequestBody final AuthAttemptPendingRequestDto request,
      final HttpServletRequest httpRequest) {
    LOG.info("Processing pending request for enrollment with proof token");

    String clientIp =
        AuditHelper.extractClientIp(
            httpRequest,
            trustedProxyProperties != null ? trustedProxyProperties.getCidrs() : null,
            trustedProxyProperties != null
                && trustedProxyProperties.isTrustCloudflareConnectingIp());
    String userAgent = AuditHelper.extractUserAgent(httpRequest);

    AuthAttemptPendingResponse response =
        authAttemptService.pending(
            authAttemptMapper.toAuthAttemptPendingRequest(request),
            new ClientContext(clientIp, userAgent));

    Integer pendingTenantId = resolveTenantIdForAudit(response.getAuthAttemptId());
    Integer pendingAuthAttemptId = response.getAuthAttemptId();
    auditLogService.log(
        AuditLog.builder()
            .eventType(EventType.AUTH_ATTEMPT_PENDING)
            .eventAction("auth_attempt_pending_found")
            .eventStatus(EventStatus.SUCCESS)
            .apiName(ApiName.AUTH_API)
            .ipAddress(clientIp)
            .userAgent(userAgent)
            .authAttemptId(pendingAuthAttemptId)
            .authAttemptCreatedAt(response.getCreatedAt())
            .enrollmentId(resolveEnrollmentIdFromAuthAttempt(pendingAuthAttemptId))
            .integrationId(resolveIntegrationIdFromAuthAttempt(pendingAuthAttemptId))
            .tenantId(pendingTenantId)
            .build());

    return ResponseEntity.ok(authAttemptMapper.toAuthAttemptPendingResponseDto(response));
  }

  /**
   * Submits the mobile device's response to an authentication request.
   *
   * <p>The mobile device uses this endpoint to submit the user's authentication response (approved,
   * denied, or signature) for a specific authentication attempt. The response includes
   * cryptographic signatures for validation. Returns 200 with the response status, or appropriate
   * error codes for invalid requests.
   *
   * @param request the response request DTO containing authentication attempt ID, user's decision
   *     and signatures
   * @param httpRequest the HTTP servlet request for extracting audit information (IP, user agent)
   * @return ResponseEntity containing response confirmation with HTTP 200 (always
   *     integration-signed), or 400/409/503 Problem Details — never an unsigned 200 (#844)
   */
  @PostMapping("/respond")
  @Operation(
      summary = "Submit authentication response",
      description =
          "Submits mobile device's response to an authentication request. The authAttemptId is"
              + " provided in the request body for uniform API design. HTTP 200 bodies"
              + " (APPROVED/DENIED/FAILED) are always integration-signed; the server never emits an"
              + " unsigned 200 (#844). Not-found, PENDING, and terminal / cancelled map to 409"
              + " auth-attempt-state-conflict (#844 Marc m1). Wall-clock expiry after expiresAt"
              + " maps to 409 auth-attempt-expired for the verified device, including an attempt"
              + " already stored EXPIRED by the expiry job or a cancel (#895, #1706). Missing"
              + " per-enrollment integration signing key → runtime 503"
              + " integration-signing-unavailable (transaction rolls back; no JVM startup gate).")
  @ApiResponses(
      value = {
        @ApiResponse(
            responseCode = "200",
            description =
                "Respond processed; body may be APPROVED, DENIED, or FAILED — always"
                    + " integration-signed (#844)",
            content =
                @io.swagger.v3.oas.annotations.media.Content(
                    schema =
                        @io.swagger.v3.oas.annotations.media.Schema(
                            implementation = AuthAttemptRespondResponseDto.class))),
        @ApiResponse(
            responseCode = "400",
            description = "Invalid response data or validation failed",
            content =
                @io.swagger.v3.oas.annotations.media.Content(
                    schema =
                        @io.swagger.v3.oas.annotations.media.Schema(
                            implementation = ProblemDetail.class))),
        @ApiResponse(
            responseCode = "409",
            description =
                "auth-attempt-state-conflict (not found, PENDING, terminal / cancelled"
                    + " — #844) or auth-attempt-expired (wall-clock expiry — #895)",
            content =
                @io.swagger.v3.oas.annotations.media.Content(
                    schema =
                        @io.swagger.v3.oas.annotations.media.Schema(
                            implementation = ProblemDetail.class))),
        @ApiResponse(
            responseCode = "503",
            description =
                "Per-enrollment integration signing key missing/blank — runtime 503,"
                    + " transaction rolls back (never unsigned 200)",
            content =
                @io.swagger.v3.oas.annotations.media.Content(
                    schema =
                        @io.swagger.v3.oas.annotations.media.Schema(
                            implementation = ProblemDetail.class))),
        @ApiResponse(
            responseCode = "500",
            description = "Internal server error",
            content =
                @io.swagger.v3.oas.annotations.media.Content(
                    schema =
                        @io.swagger.v3.oas.annotations.media.Schema(
                            implementation = ProblemDetail.class)))
      })
  public ResponseEntity<AuthAttemptRespondResponseDto> respond(
      @Valid @RequestBody final AuthAttemptRespondRequestDto request,
      final HttpServletRequest httpRequest) {

    String clientIp =
        AuditHelper.extractClientIp(
            httpRequest,
            trustedProxyProperties != null ? trustedProxyProperties.getCidrs() : null,
            trustedProxyProperties != null
                && trustedProxyProperties.isTrustCloudflareConnectingIp());
    String userAgent = AuditHelper.extractUserAgent(httpRequest);

    Integer respondTenantId = resolveTenantIdForAudit(request.authAttemptId());

    try {
      ClientContext clientContext = new ClientContext(clientIp, userAgent);
      AuthAttemptRespondResponse response =
          authAttemptService.respond(
              authAttemptMapper.toAuthAttemptRespondRequest(request), clientContext);

      RespondAuditOutcome outcome =
          RespondAuditOutcome.of(
              response.getResult(), response.isAutoAccepted(), response.isAutoAcceptRefused());

      auditLogService.log(
          AuditLog.builder()
              .eventType(EventType.AUTH_ATTEMPT_RESPOND)
              .eventAction(outcome.action())
              .eventStatus(outcome.status())
              .apiName(ApiName.AUTH_API)
              .ipAddress(clientIp)
              .userAgent(userAgent)
              .authAttemptId(response.getAuthAttemptId())
              .authAttemptCreatedAt(response.getCreatedAt())
              .enrollmentId(resolveEnrollmentIdFromAuthAttempt(request.authAttemptId()))
              .integrationId(resolveIntegrationIdFromAuthAttempt(request.authAttemptId()))
              .tenantId(respondTenantId)
              .eventDetails(outcome.details())
              .build());

      return ResponseEntity.ok(authAttemptMapper.toAuthAttemptRespondResponseDto(response));
    } catch (Exception e) { // CHECKSTYLE IGNORE IllegalCatch
      auditLogService.log(
          AuditLog.builder()
              .eventType(EventType.AUTH_ATTEMPT_RESPOND)
              .eventAction("auth_attempt_respond_failed")
              .eventStatus(EventStatus.FAILURE)
              .apiName(ApiName.AUTH_API)
              .ipAddress(clientIp)
              .userAgent(userAgent)
              .authAttemptId(request.authAttemptId())
              .authAttemptCreatedAt(null)
              .enrollmentId(resolveEnrollmentIdFromAuthAttempt(request.authAttemptId()))
              .integrationId(resolveIntegrationIdFromAuthAttempt(request.authAttemptId()))
              .tenantId(respondTenantId)
              .errorMessage(auditErrorSummary(e))
              .build());

      throw e;
    }
  }

  /**
   * Audit action, status and fixed detail for a processed respond, derived from the result the
   * server computed, not from the decision the device sent (#1314). A wrong or missing challenge
   * code on accept yields FAILED and is audited as {@code auth_attempt_challenge_failed} / FAILURE.
   * Details are fixed strings: the code entered on the device is never written to the audit row.
   *
   * @param action audit event action
   * @param status audit event status
   * @param details fixed audit event details
   */
  private record RespondAuditOutcome(String action, EventStatus status, String details) {

    private static RespondAuditOutcome of(
        AuthenticationResult result, boolean autoAccepted, boolean autoAcceptRefused) {
      if (result == null) {
        return unexpected("none");
      }
      if (result == AuthenticationResult.FAILED && autoAcceptRefused) {
        return new RespondAuditOutcome(
            AuthAttemptAuditConstants.AUTH_ATTEMPT_AUTO_ACCEPT_REFUSED,
            EventStatus.FAILURE,
            "Automatic approval was not offered for this attempt");
      }
      return switch (result) {
        case APPROVED ->
            new RespondAuditOutcome(
                AuthAttemptAuditConstants.AUTH_ATTEMPT_APPROVED,
                EventStatus.SUCCESS,
                autoAccepted
                    ? "User approved authentication (automatic)"
                    : "User approved authentication");
        case DENIED ->
            new RespondAuditOutcome(
                AuthAttemptAuditConstants.AUTH_ATTEMPT_DENIED,
                EventStatus.SUCCESS,
                "User denied authentication");
        case FAILED ->
            new RespondAuditOutcome(
                AuthAttemptAuditConstants.AUTH_ATTEMPT_CHALLENGE_FAILED,
                EventStatus.FAILURE,
                "Challenge response missing or did not match");
        case EXPIRED -> unexpected("EXPIRED");
      };
    }

    private static RespondAuditOutcome unexpected(String result) {
      return new RespondAuditOutcome(
          AuthAttemptAuditConstants.AUTH_ATTEMPT_RESPOND_UNEXPECTED_RESULT,
          EventStatus.FAILURE,
          "Unexpected respond result: " + result);
    }
  }

  /**
   * Audit-safe error summary: exception type only (no message that could contain sensitive hints).
   */
  private static String auditErrorSummary(Exception e) {
    if (e == null) {
      return null;
    }
    if (e instanceof AuthAttemptStateConflictException) {
      return "AuthAttemptStateConflictException";
    }
    return e.getClass().getSimpleName();
  }

  /**
   * Resolves the tenant ID for audit log association for an auth attempt.
   *
   * <p>For enrollments that belong to an administrator, returns that admin's tenant so that tenant
   * admins see pending/respond events in their tenant's audit view. For other enrollments, falls
   * back to the integration's tenant.
   *
   * @param authAttemptId the auth attempt ID to resolve the tenant from
   * @return the tenant ID for audit, or {@code null} if not resolvable
   */
  private Integer resolveTenantIdForAudit(Integer authAttemptId) {
    if (authAttemptId == null) {
      return null;
    }
    Integer enrollmentId = resolveEnrollmentIdFromAuthAttempt(authAttemptId);
    if (enrollmentId == null) {
      return resolveTenantIdFromAuthAttempt(authAttemptId);
    }
    return adminRepository
        .findTenantIdByEnrollmentId(enrollmentId)
        .orElseGet(() -> resolveTenantIdFromAuthAttempt(authAttemptId));
  }

  /**
   * Resolves the tenant ID from an auth attempt by traversing auth attempt to enrollment to
   * integration to tenant.
   *
   * @param authAttemptId the auth attempt ID to resolve the tenant from
   * @return the tenant ID, or {@code null} if not resolvable
   */
  private Integer resolveTenantIdFromAuthAttempt(Integer authAttemptId) {
    if (authAttemptId == null) {
      return null;
    }
    return authAttemptRepository
        .findById(authAttemptId)
        .map(AuthAttempt::getEnrollmentId)
        .flatMap(enrollmentRepository::findById)
        .map(Enrollment::getIntegrationId)
        .flatMap(integrationRepository::findById)
        .map(Integration::getTenant)
        .map(tenant -> tenant.getTenantId())
        .orElse(null);
  }

  /**
   * Resolves the enrollment ID for an auth attempt (for audit log enrichment).
   *
   * @param authAttemptId the auth attempt ID
   * @return the enrollment ID, or null if not found
   */
  private Integer resolveEnrollmentIdFromAuthAttempt(Integer authAttemptId) {
    if (authAttemptId == null) {
      return null;
    }
    return authAttemptRepository
        .findById(authAttemptId)
        .map(AuthAttempt::getEnrollmentId)
        .orElse(null);
  }

  /**
   * Resolves the integration ID for an auth attempt (for audit log enrichment).
   *
   * @param authAttemptId the auth attempt ID
   * @return the integration ID, or null if not found
   */
  private Integer resolveIntegrationIdFromAuthAttempt(Integer authAttemptId) {
    if (authAttemptId == null) {
      return null;
    }
    return authAttemptRepository
        .findById(authAttemptId)
        .map(AuthAttempt::getEnrollmentId)
        .flatMap(enrollmentRepository::findById)
        .map(Enrollment::getIntegrationId)
        .orElse(null);
  }
}
