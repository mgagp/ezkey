/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 */

package org.ezkey.exception;

import java.net.URI;
import java.time.OffsetDateTime;
import java.util.Set;
import org.ezkey.audit.integrity.AuditChainHeartbeatEvaluation;
import org.ezkey.audit.integrity.AuditChainHeartbeatGuardService;
import org.ezkey.auth.protocol.ProtocolGenerations;
import org.ezkey.auth.protocol.UnsupportedProtocolGenerationException;
import org.ezkey.exception.audit.AuditChainHeartbeatDegradedException;
import org.ezkey.exception.auth.AuthAttemptExpiredException;
import org.ezkey.exception.auth.AuthAttemptRequestFailedException;
import org.ezkey.exception.auth.AuthAttemptStateConflictException;
import org.ezkey.exception.auth.AuthPendingRateLimitExceededException;
import org.ezkey.exception.auth.AuthRespondRateLimitExceededException;
import org.ezkey.exception.auth.EnrollmentAlreadyBoundException;
import org.ezkey.exception.auth.EnrollmentBindingFailedException;
import org.ezkey.exception.auth.EnrollmentInstanceInfoFailedException;
import org.ezkey.exception.auth.EnrollmentIntegrationNotFoundException;
import org.ezkey.exception.auth.EnrollmentInvitationExpiredException;
import org.ezkey.exception.auth.EnrollmentNotAvailableAfterLockException;
import org.ezkey.exception.auth.EnrollmentVerifyFailedException;
import org.ezkey.exception.auth.EnrollmentVerifyStateConflictException;
import org.ezkey.exception.auth.IntegrationSigningUnavailableException;
import org.ezkey.util.LogSanitizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.NoHandlerFoundException;

/**
 * Centralized RFC 9457 exception handling for the Auth API. Raw exception messages are logged
 * server-side and never copied to {@link ProblemDetail#getDetail()} for security-sensitive flows.
 */
@RestControllerAdvice
@Order(100)
public class GlobalExceptionHandler extends AuthExceptionHandlerBase {

  private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);

  private final AuditChainHeartbeatGuardService auditChainHeartbeatGuardService;

  /**
   * Creates the global Auth API exception handler.
   *
   * @param auditChainHeartbeatGuardService guard used for heartbeat-degraded diagnostic context on
   *     503 responses
   */
  public GlobalExceptionHandler(AuditChainHeartbeatGuardService auditChainHeartbeatGuardService) {
    this.auditChainHeartbeatGuardService = auditChainHeartbeatGuardService;
  }

  private static String pathFrom(WebRequest request) {
    return request.getDescription(false).replace("uri=", "");
  }

  @ExceptionHandler(NoPendingAuthAttemptException.class)
  public ResponseEntity<Void> handleNoPendingAuthAttempt(
      NoPendingAuthAttemptException ex, WebRequest request) {
    LOG.debug(
        "No pending auth attempt: {}", LogSanitizer.sanitizeForLog(request.getDescription(false)));
    return ResponseEntity.noContent().build();
  }

  /**
   * 400 when the device names a protocol generation this server does not support (#2036). The
   * supported generations let the device say which side must be updated.
   *
   * @param ex refusal raised before the body is read
   * @param request current web request
   * @return 400 problem with {@code supportedGenerations}
   */
  @ExceptionHandler(UnsupportedProtocolGenerationException.class)
  public ResponseEntity<ProblemDetail> handleUnsupportedProtocolGeneration(
      UnsupportedProtocolGenerationException ex, WebRequest request) {
    LOG.warn(
        "Unsupported protocol generation refused: path={}",
        LogSanitizer.sanitizeForLog(pathFrom(request)));
    ResponseEntity<ProblemDetail> response =
        problemResponse(
            HttpStatus.BAD_REQUEST,
            AuthApiProblemCatalog.TYPE_UNSUPPORTED_PROTOCOL_GENERATION,
            AuthApiProblemCatalog.TITLE_UNSUPPORTED_PROTOCOL_GENERATION,
            AuthApiProblemCatalog.DETAIL_UNSUPPORTED_PROTOCOL_GENERATION,
            pathFrom(request));
    response.getBody().setProperty("supportedGenerations", ProtocolGenerations.SUPPORTED);
    return response;
  }

  @ExceptionHandler(EnrollmentBindingFailedException.class)
  public ResponseEntity<ProblemDetail> handleEnrollmentBindingFailed(
      EnrollmentBindingFailedException ex, WebRequest request) {
    LOG.warn("Enrollment bind rejected: {}", LogSanitizer.sanitizeForLog(ex.getMessage()));
    return problemResponse(
        HttpStatus.BAD_REQUEST,
        AuthApiProblemCatalog.TYPE_ENROLLMENT_BINDING_FAILED,
        AuthApiProblemCatalog.TITLE_BAD_REQUEST,
        AuthApiProblemCatalog.DETAIL_ENROLLMENT_BINDING_FAILED,
        pathFrom(request));
  }

  @ExceptionHandler(EnrollmentInvitationExpiredException.class)
  public ResponseEntity<ProblemDetail> handleEnrollmentInvitationExpired(
      EnrollmentInvitationExpiredException ex, WebRequest request) {
    LOG.warn("Enrollment invitation expired: {}", LogSanitizer.sanitizeForLog(ex.getMessage()));
    return problemResponse(
        HttpStatus.BAD_REQUEST,
        AuthApiProblemCatalog.TYPE_ENROLLMENT_INVITATION_EXPIRED,
        AuthApiProblemCatalog.TITLE_BAD_REQUEST,
        AuthApiProblemCatalog.DETAIL_ENROLLMENT_INVITATION_EXPIRED,
        pathFrom(request));
  }

  @ExceptionHandler(EnrollmentNotAvailableAfterLockException.class)
  public ResponseEntity<ProblemDetail> handleEnrollmentNotAvailableAfterLock(
      EnrollmentNotAvailableAfterLockException ex, WebRequest request) {
    LOG.warn(
        "Enrollment not available after lock: {}", LogSanitizer.sanitizeForLog(ex.getMessage()));
    return problemResponse(
        HttpStatus.BAD_REQUEST,
        AuthApiProblemCatalog.TYPE_ENROLLMENT_NOT_AVAILABLE,
        AuthApiProblemCatalog.TITLE_BAD_REQUEST,
        AuthApiProblemCatalog.DETAIL_ENROLLMENT_NOT_AVAILABLE,
        pathFrom(request));
  }

  @ExceptionHandler(EnrollmentIntegrationNotFoundException.class)
  public ResponseEntity<ProblemDetail> handleEnrollmentIntegrationNotFound(
      EnrollmentIntegrationNotFoundException ex, WebRequest request) {
    LOG.error("Enrollment integration missing: {}", LogSanitizer.sanitizeForLog(ex.getMessage()));
    return problemResponse(
        HttpStatus.NOT_FOUND,
        AuthApiProblemCatalog.TYPE_ENROLLMENT_INTEGRATION_NOT_FOUND,
        AuthApiProblemCatalog.TITLE_RESOURCE_NOT_FOUND,
        AuthApiProblemCatalog.DETAIL_ENROLLMENT_INTEGRATION_NOT_FOUND,
        pathFrom(request));
  }

  @ExceptionHandler(EnrollmentAlreadyBoundException.class)
  public ResponseEntity<ProblemDetail> handleEnrollmentAlreadyBound(
      EnrollmentAlreadyBoundException ex, WebRequest request) {
    LOG.warn("Enrollment already bound: {}", LogSanitizer.sanitizeForLog(ex.getMessage()));
    return problemResponse(
        HttpStatus.CONFLICT,
        AuthApiProblemCatalog.TYPE_ENROLLMENT_ALREADY_BOUND,
        AuthApiProblemCatalog.TITLE_CONFLICT,
        AuthApiProblemCatalog.DETAIL_ENROLLMENT_ALREADY_BOUND,
        pathFrom(request));
  }

  @ExceptionHandler(EnrollmentVerifyFailedException.class)
  public ResponseEntity<ProblemDetail> handleEnrollmentVerifyFailed(
      EnrollmentVerifyFailedException ex, WebRequest request) {
    LOG.warn("Enrollment verify failed: {}", LogSanitizer.sanitizeForLog(ex.getMessage()));
    return problemResponse(
        HttpStatus.BAD_REQUEST,
        AuthApiProblemCatalog.TYPE_ENROLLMENT_VERIFY_FAILED,
        AuthApiProblemCatalog.TITLE_BAD_REQUEST,
        AuthApiProblemCatalog.DETAIL_ENROLLMENT_VERIFY_FAILED,
        pathFrom(request));
  }

  @ExceptionHandler(EnrollmentInstanceInfoFailedException.class)
  public ResponseEntity<ProblemDetail> handleEnrollmentInstanceInfoFailed(
      EnrollmentInstanceInfoFailedException ex, WebRequest request) {
    LOG.warn("Enrollment instance-info rejected: {}", LogSanitizer.sanitizeForLog(ex.getMessage()));
    return problemResponse(
        HttpStatus.BAD_REQUEST,
        AuthApiProblemCatalog.TYPE_ENROLLMENT_INSTANCE_INFO_FAILED,
        AuthApiProblemCatalog.TITLE_BAD_REQUEST,
        AuthApiProblemCatalog.DETAIL_ENROLLMENT_INSTANCE_INFO_FAILED,
        pathFrom(request));
  }

  @ExceptionHandler(EnrollmentVerifyStateConflictException.class)
  public ResponseEntity<ProblemDetail> handleEnrollmentVerifyStateConflict(
      EnrollmentVerifyStateConflictException ex, WebRequest request) {
    LOG.warn("Enrollment verify conflict: {}", LogSanitizer.sanitizeForLog(ex.getMessage()));
    return problemResponse(
        HttpStatus.CONFLICT,
        AuthApiProblemCatalog.TYPE_ENROLLMENT_STATE_CONFLICT,
        AuthApiProblemCatalog.TITLE_CONFLICT,
        AuthApiProblemCatalog.DETAIL_ENROLLMENT_STATE_CONFLICT,
        pathFrom(request));
  }

  @ExceptionHandler(AuthAttemptRequestFailedException.class)
  public ResponseEntity<ProblemDetail> handleAuthAttemptRequestFailed(
      AuthAttemptRequestFailedException ex, WebRequest request) {
    LOG.warn("Auth attempt request failed: {}", LogSanitizer.sanitizeForLog(ex.getMessage()));
    return problemResponse(
        HttpStatus.BAD_REQUEST,
        AuthApiProblemCatalog.TYPE_AUTH_ATTEMPT_BINDING_FAILED,
        AuthApiProblemCatalog.TITLE_BAD_REQUEST,
        AuthApiProblemCatalog.DETAIL_AUTH_ATTEMPT_FAILED,
        pathFrom(request));
  }

  /**
   * Unified 409 for respond not-found / PENDING / terminal (#844 Marc m1). Exception message is
   * logged for server diagnosis; client receives a stable catalog detail only. Wall-clock expiry
   * uses {@link #handleAuthAttemptExpired} (#895).
   */
  @ExceptionHandler(AuthAttemptStateConflictException.class)
  public ResponseEntity<ProblemDetail> handleAuthAttemptStateConflict(
      AuthAttemptStateConflictException ex, WebRequest request) {
    LOG.warn("Auth attempt state conflict: {}", LogSanitizer.sanitizeForLog(ex.getMessage()));
    return problemResponse(
        HttpStatus.CONFLICT,
        AuthApiProblemCatalog.TYPE_AUTH_ATTEMPT_STATE_CONFLICT,
        AuthApiProblemCatalog.TITLE_CONFLICT,
        AuthApiProblemCatalog.DETAIL_AUTH_ATTEMPT_STATE_CONFLICT,
        pathFrom(request));
  }

  /**
   * Empty-body 429 when the post-ownership per-id respond budget is exhausted (#912 C1). Same
   * surface as the servlet filter rate-limit response.
   */
  @ExceptionHandler(AuthRespondRateLimitExceededException.class)
  public ResponseEntity<Void> handleAuthRespondRateLimitExceeded(
      AuthRespondRateLimitExceededException ex, WebRequest request) {
    LOG.warn(
        "Respond rate limit after ownership: path={} retryAfter={}",
        LogSanitizer.sanitizeForLog(pathFrom(request)),
        ex.getRetryAfterSeconds());
    return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
        .header(HttpHeaders.RETRY_AFTER, String.valueOf(ex.getRetryAfterSeconds()))
        .build();
  }

  /**
   * Empty-body 429 when the post-ownership per-enrollment pending budget is exhausted (#1124). Same
   * surface as the servlet filter rate-limit response.
   *
   * @param ex pending budget exhausted after proof
   * @param request current web request
   * @return 429 with {@code Retry-After} and no body
   */
  @ExceptionHandler(AuthPendingRateLimitExceededException.class)
  public ResponseEntity<Void> handleAuthPendingRateLimitExceeded(
      AuthPendingRateLimitExceededException ex, WebRequest request) {
    LOG.warn(
        "Pending rate limit after ownership: path={} retryAfter={}",
        LogSanitizer.sanitizeForLog(pathFrom(request)),
        ex.getRetryAfterSeconds());
    return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
        .header(HttpHeaders.RETRY_AFTER, String.valueOf(ex.getRetryAfterSeconds()))
        .build();
  }

  /**
   * 409 when respond arrives at or after {@code expiresAt} (#895). Typed separately from state
   * conflict so clients can show an expired message.
   */
  @ExceptionHandler(AuthAttemptExpiredException.class)
  public ResponseEntity<ProblemDetail> handleAuthAttemptExpired(
      AuthAttemptExpiredException ex, WebRequest request) {
    LOG.warn("Auth attempt expired: {}", LogSanitizer.sanitizeForLog(ex.getMessage()));
    return problemResponse(
        HttpStatus.CONFLICT,
        AuthApiProblemCatalog.TYPE_AUTH_ATTEMPT_EXPIRED,
        AuthApiProblemCatalog.TITLE_CONFLICT,
        AuthApiProblemCatalog.DETAIL_AUTH_ATTEMPT_EXPIRED,
        pathFrom(request));
  }

  /**
   * Per-enrollment integration private key missing or blank when a signed respond body is required
   * (#844). Runtime HTTP 503 — never an unsigned 200. There is no JVM startup check for these keys
   * (they are stored per enrollment); the respond transaction rolls back on this exception.
   */
  @ExceptionHandler(IntegrationSigningUnavailableException.class)
  public ResponseEntity<ProblemDetail> handleIntegrationSigningUnavailable(
      IntegrationSigningUnavailableException ex, WebRequest request) {
    LOG.error("Integration signing unavailable: {}", LogSanitizer.sanitizeForLog(ex.getMessage()));
    return problemResponse(
        HttpStatus.SERVICE_UNAVAILABLE,
        AuthApiProblemCatalog.TYPE_INTEGRATION_SIGNING_UNAVAILABLE,
        AuthApiProblemCatalog.TITLE_SERVICE_UNAVAILABLE,
        AuthApiProblemCatalog.DETAIL_INTEGRATION_SIGNING_UNAVAILABLE,
        pathFrom(request));
  }

  @ExceptionHandler(ResourceNotFoundException.class)
  public ResponseEntity<ProblemDetail> handleResourceNotFound(
      ResourceNotFoundException ex, WebRequest request) {
    LOG.warn("Resource not found (detail redacted for client)");
    return problemResponse(
        HttpStatus.NOT_FOUND,
        AuthApiProblemCatalog.TYPE_RESOURCE_NOT_FOUND,
        AuthApiProblemCatalog.TITLE_RESOURCE_NOT_FOUND,
        AuthApiProblemCatalog.DETAIL_RESOURCE_NOT_FOUND,
        pathFrom(request));
  }

  /** Missing static resources and similar; do not log at ERROR with stack (scanner noise). */
  @ExceptionHandler(org.springframework.web.servlet.resource.NoResourceFoundException.class)
  public ResponseEntity<ProblemDetail> handleNoResourceFoundException(
      org.springframework.web.servlet.resource.NoResourceFoundException ex, WebRequest request) {
    LOG.debug("No resource: {}", LogSanitizer.sanitizeForLog(pathFrom(request)));
    return problemResponse(
        HttpStatus.NOT_FOUND,
        AuthApiProblemCatalog.TYPE_RESOURCE_NOT_FOUND,
        AuthApiProblemCatalog.TITLE_RESOURCE_NOT_FOUND,
        AuthApiProblemCatalog.DETAIL_RESOURCE_NOT_FOUND,
        pathFrom(request));
  }

  /**
   * No handler for the request URL (when the dispatcher raises this); same policy as {@link
   * #handleNoResourceFoundException}.
   */
  @ExceptionHandler(NoHandlerFoundException.class)
  public ResponseEntity<ProblemDetail> handleNoHandlerFoundException(
      NoHandlerFoundException ex, WebRequest request) {
    LOG.debug(
        "No handler: {} {}",
        LogSanitizer.sanitizeForLog(ex.getHttpMethod()),
        LogSanitizer.sanitizeForLog(ex.getRequestURL()));
    return problemResponse(
        HttpStatus.NOT_FOUND,
        AuthApiProblemCatalog.TYPE_RESOURCE_NOT_FOUND,
        AuthApiProblemCatalog.TITLE_RESOURCE_NOT_FOUND,
        AuthApiProblemCatalog.DETAIL_RESOURCE_NOT_FOUND,
        pathFrom(request));
  }

  /**
   * Unsupported verb on a mapped path. Must be handled before {@link #handleGenericException} so
   * scanners cannot flood ERROR logs or inflate 5xx metrics.
   */
  @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
  public ResponseEntity<ProblemDetail> handleHttpRequestMethodNotSupported(
      HttpRequestMethodNotSupportedException ex, WebRequest request) {
    LOG.debug(
        "Method not allowed: {} {}",
        LogSanitizer.sanitizeForLog(ex.getMethod()),
        LogSanitizer.sanitizeForLog(pathFrom(request)));
    ResponseEntity<ProblemDetail> response =
        problemResponse(
            HttpStatus.METHOD_NOT_ALLOWED,
            AuthApiProblemCatalog.TYPE_METHOD_NOT_ALLOWED,
            AuthApiProblemCatalog.TITLE_METHOD_NOT_ALLOWED,
            AuthApiProblemCatalog.DETAIL_METHOD_NOT_ALLOWED,
            pathFrom(request));
    Set<HttpMethod> allowed = ex.getSupportedHttpMethods();
    if (allowed == null || allowed.isEmpty()) {
      return response;
    }
    return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
        .headers(response.getHeaders())
        .allow(allowed.toArray(HttpMethod[]::new))
        .body(response.getBody());
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  public ResponseEntity<ProblemDetail> handleMethodArgumentNotValid(
      MethodArgumentNotValidException ex, WebRequest request) {
    LOG.warn("Validation failed: {}", LogSanitizer.sanitizeForLog(ex.getMessage()));
    return problemResponse(
        HttpStatus.BAD_REQUEST,
        AuthApiProblemCatalog.TYPE_VALIDATION_FAILED,
        AuthApiProblemCatalog.TITLE_VALIDATION_FAILED,
        AuthApiProblemCatalog.DETAIL_VALIDATION_FAILED,
        pathFrom(request));
  }

  @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
  public ResponseEntity<ProblemDetail> handleUnsupportedMediaType(
      HttpMediaTypeNotSupportedException ex, WebRequest request) {
    LOG.debug("Unsupported media type at {}", LogSanitizer.sanitizeForLog(pathFrom(request)));
    return problemResponse(
        HttpStatus.UNSUPPORTED_MEDIA_TYPE,
        AuthApiProblemCatalog.TYPE_UNSUPPORTED_MEDIA_TYPE,
        AuthApiProblemCatalog.TITLE_UNSUPPORTED_MEDIA_TYPE,
        AuthApiProblemCatalog.DETAIL_UNSUPPORTED_MEDIA_TYPE,
        pathFrom(request));
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  public ResponseEntity<ProblemDetail> handleHttpMessageNotReadable(
      HttpMessageNotReadableException ex, WebRequest request) {
    LOG.warn("Unreadable message: {}", LogSanitizer.sanitizeForLog(ex.getMessage()));
    return problemResponse(
        HttpStatus.BAD_REQUEST,
        AuthApiProblemCatalog.TYPE_INVALID_REQUEST_BODY,
        AuthApiProblemCatalog.TITLE_BAD_REQUEST,
        AuthApiProblemCatalog.DETAIL_INVALID_JSON,
        pathFrom(request));
  }

  /**
   * Legacy fallback for code paths still throwing generic {@link IllegalArgumentException}. More
   * specific types (e.g. {@link AuthAttemptRequestFailedException}) use dedicated handlers above.
   */
  @ExceptionHandler(IllegalArgumentException.class)
  public ResponseEntity<ProblemDetail> handleLegacyIllegalArgument(
      IllegalArgumentException ex, WebRequest request) {
    LOG.warn("Illegal argument (legacy): {}", LogSanitizer.sanitizeForLog(ex.getMessage()));
    return problemResponse(
        HttpStatus.BAD_REQUEST,
        AuthApiProblemCatalog.TYPE_VALIDATION_FAILED,
        AuthApiProblemCatalog.TITLE_BAD_REQUEST,
        AuthApiProblemCatalog.DETAIL_AUTH_ATTEMPT_FAILED,
        pathFrom(request));
  }

  /**
   * Legacy fallback for generic {@link IllegalStateException}. {@link
   * AuthAttemptStateConflictException} uses the dedicated handler above.
   */
  @ExceptionHandler(IllegalStateException.class)
  public ResponseEntity<ProblemDetail> handleLegacyIllegalState(
      IllegalStateException ex, WebRequest request) {
    LOG.warn("Illegal state (legacy): {}", LogSanitizer.sanitizeForLog(ex.getMessage()));
    return problemResponse(
        HttpStatus.CONFLICT,
        AuthApiProblemCatalog.TYPE_AUTH_ATTEMPT_STATE_CONFLICT,
        AuthApiProblemCatalog.TITLE_CONFLICT,
        AuthApiProblemCatalog.DETAIL_AUTH_ATTEMPT_STATE_CONFLICT,
        pathFrom(request));
  }

  @ExceptionHandler(AuditChainHeartbeatDegradedException.class)
  public ResponseEntity<ProblemDetail> handleAuditChainHeartbeatDegraded(
      AuditChainHeartbeatDegradedException ex, WebRequest request) {
    String path = pathFrom(request);
    AuditChainHeartbeatEvaluation ev = auditChainHeartbeatGuardService.evaluate();
    LOG.warn(
        "Auth API 503 heartbeat-degraded (path={}, phase={}, anchorCheckpointId={},"
            + " latestWindowEnd={}, stalePhaseStartsAt={}, failClosedNotBefore={},"
            + " problemType=https://ezkey.io/problems/system/audit-chain-heartbeat-degraded)",
        LogSanitizer.sanitizeForLog(path),
        ev.phase(),
        ev.anchorCheckpointId(),
        ev.latestWindowEnd(),
        ev.stalePhaseStartsAt(),
        ev.failClosedNotBefore());
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.SERVICE_UNAVAILABLE,
            AuthApiProblemCatalog.DETAIL_AUDIT_CHAIN_HEARTBEAT_DEGRADED);
    problem.setType(URI.create(AuthApiProblemCatalog.TYPE_AUDIT_CHAIN_HEARTBEAT_DEGRADED));
    problem.setTitle(AuthApiProblemCatalog.TITLE_SERVICE_UNAVAILABLE);
    problem.setProperty("path", path);
    problem.setProperty("timestamp", OffsetDateTime.now().toString());
    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
        .header(HttpHeaders.RETRY_AFTER, "60")
        .body(problem);
  }

  @ExceptionHandler(RuntimeException.class)
  public ResponseEntity<ProblemDetail> handleRuntimeException(
      RuntimeException ex, WebRequest request) {
    String path = pathFrom(request);
    if (path != null && path.startsWith("/actuator/")) {
      return null;
    }
    LOG.error("Unexpected runtime error", ex);
    return problemResponse(
        HttpStatus.INTERNAL_SERVER_ERROR,
        AuthApiProblemCatalog.TYPE_INTERNAL_ERROR,
        AuthApiProblemCatalog.TITLE_INTERNAL_ERROR,
        AuthApiProblemCatalog.DETAIL_INTERNAL,
        path);
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<ProblemDetail> handleGenericException(Exception ex, WebRequest request) {
    String path = pathFrom(request);
    if (path != null && path.startsWith("/actuator/")) {
      return null;
    }
    LOG.error("Unhandled exception", ex);
    return problemResponse(
        HttpStatus.INTERNAL_SERVER_ERROR,
        AuthApiProblemCatalog.TYPE_INTERNAL_ERROR,
        AuthApiProblemCatalog.TITLE_INTERNAL_ERROR,
        AuthApiProblemCatalog.DETAIL_INTERNAL,
        path);
  }
}
