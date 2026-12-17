/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Service: AuthAttemptRespondService
 * Description: Specialized service for processing authentication responses.
 */

package org.ezkey.authattempt.service;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Supplier;
import org.ezkey.audit.constants.AuthAttemptAuditConstants;
import org.ezkey.audit.domain.ApiName;
import org.ezkey.audit.domain.EventStatus;
import org.ezkey.audit.domain.EventType;
import org.ezkey.audit.domain.entity.AuditLog;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.audit.util.AuditDetailsBuilder;
import org.ezkey.audit.util.ClientContext;
import org.ezkey.authattempt.domain.AuthAttemptRespondRequest;
import org.ezkey.authattempt.domain.AuthAttemptRespondResponse;
import org.ezkey.authattempt.domain.AuthAttemptStatus;
import org.ezkey.authattempt.domain.AuthenticationResult;
import org.ezkey.authattempt.domain.entity.AuthAttempt;
import org.ezkey.authattempt.domain.repository.AuthAttemptRepository;
import org.ezkey.enrollment.domain.entity.Enrollment;
import org.ezkey.enrollment.domain.repository.EnrollmentRepository;
import org.ezkey.exception.auth.AuthAttemptExpiredException;
import org.ezkey.exception.auth.AuthAttemptStateConflictException;
import org.ezkey.exception.auth.AuthRespondRateLimitExceededException;
import org.ezkey.exception.auth.IntegrationSigningUnavailableException;
import org.ezkey.integration.domain.repository.IntegrationRepository;
import org.ezkey.signature.SignatureService;
import org.ezkey.util.LogSanitizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Specialized service for processing authentication responses from mobile devices.
 *
 * <p>This service handles the completion of authentication attempts when mobile devices submit
 * their responses (approve/deny) with cryptographic proof. It validates device signatures, checks
 * challenge responses if required, and updates authentication attempt status accordingly.
 *
 * <p><b>Security Validations:</b>
 *
 * <ul>
 *   <li><b>Signature Verification:</b> Validates device signature using enrollment public key
 *   <li><b>Challenge Validation:</b> Verifies challenge response if required by enrollment
 *   <li><b>Status Validation:</b> Ensures authentication attempt is in READ status
 *   <li><b>Proof Token Validation:</b> Verifies authentication attempt proof token signature
 *   <li><b>Expiration Check:</b> Validates authentication attempt has not expired
 * </ul>
 *
 * <p><b>Signed outcomes (#844):</b> Only decisions and final statuses leave this service as HTTP
 * 200 bodies, and those bodies are always integration-signed. Not-found, PENDING, and terminal
 * statuses all map to HTTP <b>409</b> {@code auth-attempt-state-conflict} for clients (distinction
 * stays in server logs only — Marc m1). Missing integration private key → HTTP <b>503</b>. Never an
 * unsigned 200.
 *
 * <p><b>Wall-clock expiry (#895, Christophe + Patrick M1/M2):</b> {@code auth-attempt-expired} is
 * raised only <em>after</em> enrollment load and device-signature (ownership) verification succeed,
 * and <em>before</em> challenge validation — so an owner with a valid signature on an expired
 * attempt gets typed expiry even when the challenge is wrong. An unknown attempt, a still-{@code
 * PENDING} or terminal attempt (except the stored expiry below), a missing device public key, or a
 * non-owner device (invalid signature) keep the generic {@code auth-attempt-state-conflict} surface
 * (no {@code INVALID} flip) so sequential ids do not reveal expiry or READ state before the caller
 * is verified (#912).
 *
 * <p><b>Stored expiry (#1706):</b> {@link AuthAttemptExpiryScheduler} writes {@code EXPIRED} on
 * attempts past {@code expiresAt}. That write does not change what the owner is told: past {@code
 * expiresAt}, a stored {@code EXPIRED} attempt (expired or cancelled) answers {@code
 * auth-attempt-expired} to a valid device signature on an operational enrollment, and the generic
 * conflict to anyone else. This path only reads: no row lock, no rate-limit refund or per-id debit,
 * and no signature-rejected audit.
 *
 * <p><b>Invalid signature / missing device key (#912):</b> Before proof of possession, never
 * transition the attempt and return generic 409. Emit audit {@code
 * AUTH_ATTEMPT_RESPOND_SIGNATURE_REJECTED} (attempt id, enrollment id, sanitized IP/UA — never the
 * signature).
 *
 * <p><b>Transaction Management:</b> One short transaction decides and commits. Approve and deny
 * update the status and sign the result inside it, so a missing integration key rolls that status
 * change back. A bad-signature audit and a wrong-challenge invalidation each need their own
 * transaction ({@code REQUIRES_NEW}). They run only after the request transaction has released its
 * connection, so a burst of responds cannot take a second connection from the pool while the first
 * is held (#1620, the same shape as #1604 N3). Statuses, audit events and invalidation are
 * unchanged.
 *
 * <p><b>Project:</b> Ezkey - Open Source Cryptographic MFA Platform
 *
 * <p><b>License:</b> MIT
 *
 * @author Ezkey contributors
 * @since 2025
 * @see AuthAttemptRespondRequest
 * @see AuthAttemptRespondResponse
 * @see AuthAttempt
 * @see Enrollment
 * @see SignatureService
 * @see AuthenticationResult
 */
@Service
public class AuthAttemptRespondService {

  private static final Logger logger = LoggerFactory.getLogger(AuthAttemptRespondService.class);

  /**
   * Client-visible message for FAILED results. Must not echo internal exception messages (IDs,
   * signature hints).
   */
  private static final String RESPOND_FAILURE_CLIENT_MESSAGE =
      "The response could not be processed.";

  private final AuthAttemptRepository authAttemptRepository;

  private final EnrollmentRepository enrollmentRepository;

  private final SignatureService signatureService;

  private final AuthAttemptTxHelper authAttemptTxHelper;

  private final AuditLogService auditLogService;

  private final ObjectProvider<AuthRespondOwnershipRateLimiter> ownershipRateLimiter;

  private final AuthAttemptEnrollmentAlert enrollmentAlert;
  private final IntegrationRepository integrationRepository;
  private final TransactionTemplate transactionTemplate;

  /**
   * Constructs the respond service with required dependencies.
   *
   * @param authAttemptRepository the JPA repository for authentication attempts
   * @param enrollmentRepository the JPA repository for enrollments
   * @param signatureService the signature service for cryptographic operations
   * @param authAttemptTxHelper the transaction helper for independent status commits
   * @param auditLogService audit trail (signature-rejected probes, #912)
   * @param ownershipRateLimiter optional post-ownership per-id budget (#912 C1); empty when rate
   *     limiting is disabled
   * @param enrollmentAlert operator alert raised after a device deny commits
   * @param integrationRepository integration store for the operational re-read
   * @param transactionManager starts the request transaction, which commits before any second one
   */
  public AuthAttemptRespondService(
      AuthAttemptRepository authAttemptRepository,
      EnrollmentRepository enrollmentRepository,
      SignatureService signatureService,
      AuthAttemptTxHelper authAttemptTxHelper,
      AuditLogService auditLogService,
      ObjectProvider<AuthRespondOwnershipRateLimiter> ownershipRateLimiter,
      AuthAttemptEnrollmentAlert enrollmentAlert,
      IntegrationRepository integrationRepository,
      PlatformTransactionManager transactionManager) {
    this.authAttemptRepository = authAttemptRepository;
    this.enrollmentRepository = enrollmentRepository;
    this.authAttemptTxHelper = authAttemptTxHelper;
    this.signatureService = signatureService;
    this.auditLogService = auditLogService;
    this.ownershipRateLimiter = ownershipRateLimiter;
    this.enrollmentAlert = enrollmentAlert;
    this.integrationRepository = integrationRepository;
    this.transactionTemplate = new TransactionTemplate(transactionManager);
  }

  /**
   * Processes an authentication response from a mobile device.
   *
   * <p>This method handles the completion of an authentication attempt when a mobile device submits
   * its response (approve/deny) with cryptographic proof. It validates the device signature, checks
   * challenge responses if required, and updates the authentication attempt status accordingly.
   *
   * <p>The transaction only decides. Writes that need their own transaction (the signature-rejected
   * audit, the {@code INVALID} update) run after it commits, from the returned supplier. Approve
   * and deny, including the integration signature, stay inside the transaction.
   *
   * @param request the authentication response request from mobile device
   * @param clientContext optional client IP/UA for signature-rejected audit (#912); may be null
   * @return the authentication response result with status and message
   */
  public AuthAttemptRespondResponse respond(
      AuthAttemptRespondRequest request, ClientContext clientContext) {
    return inTransaction(() -> prepare(request, clientContext)).get();
  }

  /**
   * Runs the respond decision inside the request transaction and returns the rest of the call.
   *
   * <p>The caller invokes the supplier only after this transaction has committed and released its
   * connection. A bad signature and a wrong challenge therefore audit or invalidate with nothing
   * open around them.
   *
   * @param request the authentication response request from mobile device
   * @param clientContext optional client IP/UA for the reject audit
   * @return the rest of the respond, run after the request transaction
   */
  private Supplier<AuthAttemptRespondResponse> prepare(
      AuthAttemptRespondRequest request, ClientContext clientContext) {
    AuthAttempt authAttempt = validateAndGetAttempt(request);
    if (authAttempt.getAuthAttemptStatus() == AuthAttemptStatus.EXPIRED) {
      throw storedExpiryRefusal(request, authAttempt);
    }
    Enrollment enrollment = validateEnrollment(authAttempt);
    if (!deviceSignatureValid(request, authAttempt, enrollment)) {
      logger.warn(
          "Respond refused: invalid device signature on auth attempt {}"
              + " (client → 409 state-conflict)",
          authAttempt.getAuthAttemptId());
      return () -> rejectSignature(authAttempt, clientContext);
    }
    refundFailIpAfterOwnership(clientContext);
    consumeOwnershipRateLimit(authAttempt.getAuthAttemptId());
    ensureNotExpired(authAttempt);
    if (isAutoRequest(request) && !autoAcceptStillOffered(authAttempt, enrollment)) {
      // The device signed the automatic form for an attempt the server never offered it for, or
      // the switch was turned off since the scan: a client bug, a tampered client, or the kill
      // switch (#1892). Fail closed, no approval.
      logger.warn(
          "Auto-accept refused: not offered on auth attempt {}", authAttempt.getAuthAttemptId());
      return () -> refuseAutoAccept(request, authAttempt);
    }
    if (challengeRejected(request, authAttempt, enrollment)) {
      logger.warn(
          "❌ Challenge validation failed for authAttemptId: {}", authAttempt.getAuthAttemptId());
      return () -> failChallenge(request, authAttempt);
    }
    updateAttemptStatus(authAttempt, enrollment, request);
    AuthAttemptRespondResponse response = buildResponse(request, authAttempt, enrollment);
    return () -> response;
  }

  /**
   * Records the signature rejection and answers the generic state conflict, after the request
   * transaction has ended. The attempt stays {@code READ}.
   *
   * @param authAttempt the attempt under respond
   * @param clientContext optional client IP/UA for the reject audit
   * @return never, the conflict is thrown
   */
  private AuthAttemptRespondResponse rejectSignature(
      AuthAttempt authAttempt, ClientContext clientContext) {
    auditSignatureRejected(authAttempt, clientContext);
    throw new AuthAttemptStateConflictException(
        "Cannot respond to authentication attempt: not authorized");
  }

  /**
   * Commits {@code INVALID} and then signs the {@code FAILED} body, each in its own transaction,
   * after the request transaction has ended. Invalidation is already committed if signing then
   * fails, so a retry sees a terminal attempt.
   *
   * @param request the authentication response request
   * @param authAttempt the attempt whose challenge did not match
   * @return the signed FAILED response
   */
  private AuthAttemptRespondResponse failChallenge(
      AuthAttemptRespondRequest request, AuthAttempt authAttempt) {
    authAttemptTxHelper.markAsInvalid(authAttempt.getAuthAttemptId());
    return inTransaction(() -> buildFailedResponse(request, authAttempt));
  }

  /**
   * Commits {@code INVALID} and signs the {@code FAILED} body for an automatic approval that was
   * never offered. Same shape as {@link #failChallenge}; the Auth API audits it as {@code
   * auth_attempt_auto_accept_refused} (#1892).
   *
   * @param request the authentication response request
   * @param authAttempt the attempt the server did not offer the automatic form for
   * @return the signed FAILED response, flagged as an auto-accept refusal
   */
  private AuthAttemptRespondResponse refuseAutoAccept(
      AuthAttemptRespondRequest request, AuthAttempt authAttempt) {
    authAttemptTxHelper.markAsInvalid(authAttempt.getAuthAttemptId());
    AuthAttemptRespondResponse response =
        inTransaction(() -> buildFailedResponse(request, authAttempt));
    response.setAutoAcceptRefused(true);
    return response;
  }

  /**
   * Tells whether the automatic form can still be accepted: the pull offered it, and the
   * integration's switch is on now and it is not the system integration, so turning the switch off
   * is immediate (#1892).
   *
   * @param authAttempt the attempt under respond
   * @param enrollment the enrollment of the attempt
   * @return {@code true} only when all three hold
   */
  private boolean autoAcceptStillOffered(AuthAttempt authAttempt, Enrollment enrollment) {
    return authAttempt.isAuthAttemptAutoAcceptOffered()
        && integrationRepository
            .findById(enrollment.getIntegrationId())
            .map(i -> i.isAutoAcceptEnabled() && !Boolean.TRUE.equals(i.getIsSystemIntegration()))
            .orElse(false);
  }

  /**
   * Tells whether the request carries the automatic-approval flag.
   *
   * @param request the authentication response request
   * @return {@code true} when {@code authAttemptAutoAccepted} is {@code true}
   */
  private static boolean isAutoRequest(AuthAttemptRespondRequest request) {
    return Boolean.TRUE.equals(request.getAuthAttemptAutoAccepted());
  }

  private <T> T inTransaction(Supplier<T> work) {
    return transactionTemplate.execute(_ -> work.get());
  }

  /**
   * Validates and retrieves the authentication attempt.
   *
   * <p>This method ensures the authentication attempt exists and is in the correct state for
   * processing a response.
   *
   * @param request the authentication response request
   * @return the validated authentication attempt
   */
  private AuthAttempt validateAndGetAttempt(AuthAttemptRespondRequest request) {
    Optional<AuthAttempt> authAttemptOpt =
        authAttemptRepository.findById(request.getAuthAttemptId());
    if (authAttemptOpt.isEmpty()) {
      // Client sees unified 409; log keeps not-found distinct (#844 Marc m1).
      logger.warn(
          "Respond refused: auth attempt {} not found (client → 409 state-conflict)",
          request.getAuthAttemptId());
      throw new AuthAttemptStateConflictException(
          "Cannot respond to authentication attempt: not found");
    }
    AuthAttempt authAttempt = authAttemptOpt.get();

    AuthAttemptStatus status = authAttempt.getAuthAttemptStatus();
    if (status == AuthAttemptStatus.PENDING) {
      // Protocol violation — client still gets unified 409; log keeps PENDING distinct (#844 m1).
      logger.warn(
          "Respond refused: auth attempt {} still PENDING (respond before claim;"
              + " client → 409 state-conflict)",
          authAttempt.getAuthAttemptId());
      throw new AuthAttemptStateConflictException(
          "Cannot respond to authentication attempt: status is PENDING");
    }
    boolean storedExpiry = status == AuthAttemptStatus.EXPIRED && isWallClockExpired(authAttempt);
    if (status != AuthAttemptStatus.READ && !storedExpiry) {
      // Terminal: ACCEPTED, REJECTED, INVALID, EXPIRED before expiresAt (cancel) → 409 (#844).
      throw terminalConflict(authAttempt);
    }
    // Wall-clock expiry is checked only after device-signature ownership (#895 Christophe).
    return authAttempt;
  }

  /**
   * Logs and builds the generic conflict for an attempt that is already terminal.
   *
   * @param authAttempt the terminal attempt
   * @return the exception to throw
   */
  private static AuthAttemptStateConflictException terminalConflict(AuthAttempt authAttempt) {
    AuthAttemptStatus status = authAttempt.getAuthAttemptStatus();
    logger.warn(
        "Respond refused: auth attempt {} status {} (client → 409 state-conflict)",
        authAttempt.getAuthAttemptId(),
        status);
    return new AuthAttemptStateConflictException(
        "Cannot respond to authentication attempt: status is " + status);
  }

  /**
   * Chooses the refusal for an attempt stored {@code EXPIRED} past its {@code expiresAt}: typed
   * expiry for the owning device, the generic conflict otherwise (#1706).
   *
   * <p>Reads only. The enrollment row is not locked and the rate-limit budgets are not touched, so
   * the IP ceiling keeps bounding repeated responds on old attempts.
   *
   * @param request the authentication response request
   * @param authAttempt the stored {@code EXPIRED} attempt
   * @return the exception to throw
   */
  private RuntimeException storedExpiryRefusal(
      AuthAttemptRespondRequest request, AuthAttempt authAttempt) {
    boolean owner =
        enrollmentRepository
            .findById(authAttempt.getEnrollmentId())
            .filter(this::isOperational)
            .filter(enrollment -> enrollment.getDevicePublicKey() != null)
            .map(enrollment -> deviceSignatureValid(request, authAttempt, enrollment))
            .orElse(false);
    return owner
        ? new AuthAttemptExpiredException("Authentication attempt expired (stored EXPIRED)")
        : terminalConflict(authAttempt);
  }

  /**
   * Returns whether the enrollment, its integration and its tenant still allow a respond.
   *
   * @param enrollment the enrollment of the attempt
   * @return {@code true} when all three are operational
   */
  private boolean isOperational(Enrollment enrollment) {
    var integration = integrationRepository.findById(enrollment.getIntegrationId()).orElse(null);
    return enrollment.getStatus() == org.ezkey.enrollment.domain.EnrollmentStatus.VERIFIED
        && Boolean.TRUE.equals(enrollment.getActive())
        && integration != null
        && integration.isOperational()
        && integration.getTenant() != null
        && Boolean.TRUE.equals(integration.getTenant().getActive());
  }

  /**
   * Returns whether the attempt's wall-clock {@code expiresAt} has been reached (fail-closed:
   * refuse at {@code expiresAt}, not only after).
   *
   * @param authAttempt the attempt to inspect
   * @return {@code true} when {@code expiresAt} is set and not strictly after now
   */
  private static boolean isWallClockExpired(AuthAttempt authAttempt) {
    OffsetDateTime expiresAt = authAttempt.getExpiresAt();
    return expiresAt != null && !expiresAt.isAfter(OffsetDateTime.now());
  }

  /**
   * Raises typed expiry after enrollment and device-signature checks succeed, and before challenge
   * validation (#895 Christophe; Patrick M1).
   *
   * @param authAttempt the attempt under respond
   * @throws AuthAttemptExpiredException when {@code expiresAt} has been reached
   */
  private void ensureNotExpired(AuthAttempt authAttempt) {
    if (isWallClockExpired(authAttempt)) {
      throw new AuthAttemptExpiredException("Authentication attempt expired");
    }
  }

  /**
   * Returns the filter's IP-ceiling token after device ownership is proven (#918).
   *
   * @param clientContext optional client IP; null skips the refund
   */
  private void refundFailIpAfterOwnership(ClientContext clientContext) {
    if (clientContext == null
        || clientContext.clientIp() == null
        || clientContext.clientIp().isBlank()) {
      return;
    }
    AuthRespondOwnershipRateLimiter limiter = ownershipRateLimiter.getIfAvailable();
    if (limiter == null) {
      return;
    }
    limiter.refundFailIpAfterOwnership(clientContext.clientIp());
  }

  /**
   * Debits the optional post-ownership per-id respond budget (#912 C1).
   *
   * @param authAttemptId attempt id
   */
  private void consumeOwnershipRateLimit(Integer authAttemptId) {
    AuthRespondOwnershipRateLimiter limiter = ownershipRateLimiter.getIfAvailable();
    if (limiter == null) {
      return;
    }
    OptionalLong retryAfter = limiter.tryConsumeAfterOwnership(authAttemptId);
    if (retryAfter.isPresent()) {
      throw new AuthRespondRateLimitExceededException(retryAfter.getAsLong());
    }
  }

  /**
   * Validates the enrollment for the authentication attempt.
   *
   * <p>This method ensures the enrollment exists and contains the necessary cryptographic keys for
   * validation.
   *
   * <p><b>Locking:</b> only the enrollment row is locked ({@code FOR UPDATE} through {@link
   * EnrollmentRepository#findByIdForRespondUpdate}), so a concurrent revocation waits for this
   * transaction or is seen by it. The integration and its tenant are re-read without a lock: a
   * deactivation committed after this read does not block the approval. No stricter guarantee
   * ({@code FOR SHARE} on those rows) was requested.
   *
   * <p><b>Administrator enrollments:</b> they belong to the system integration, so {@code
   * integration.getTenant()} is the system tenant, not the tenant of a Tenant Admin. Deactivating
   * that administrator's tenant is enforced at session issuance in the Admin API ({@code
   * AdminAuthService#requireCurrentlyOperationalAdmin}), not here. — Coordination
   *
   * @param authAttempt the authentication attempt
   * @return the validated enrollment
   */
  private Enrollment validateEnrollment(AuthAttempt authAttempt) {
    Optional<Enrollment> enrollmentOpt =
        enrollmentRepository.findByIdForRespondUpdate(authAttempt.getEnrollmentId());
    if (enrollmentOpt.isEmpty()) {
      logger.warn(
          "Respond refused: enrollment {} not found for auth attempt {} (client → 409"
              + " state-conflict)",
          authAttempt.getEnrollmentId(),
          authAttempt.getAuthAttemptId());
      throw new AuthAttemptStateConflictException(
          "Cannot respond to authentication attempt: enrollment not found");
    }
    Enrollment enrollment = enrollmentOpt.get();
    if (!isOperational(enrollment)) {
      logger.warn(
          "Respond refused: enrollment or integration is no longer operational for auth attempt {}",
          authAttempt.getAuthAttemptId());
      throw new AuthAttemptStateConflictException(
          "Cannot respond to authentication attempt: enrollment not operational");
    }

    // Validate device public key — missing key: generic 409, no INVALID (#895 Patrick M2 / #912)
    String devicePublicKey = enrollment.getDevicePublicKey();
    if (devicePublicKey == null) {
      logger.warn(
          "Respond refused: missing device public key on auth attempt {}"
              + " (client → 409 state-conflict)",
          authAttempt.getAuthAttemptId());
      throw new AuthAttemptStateConflictException(
          "Cannot respond to authentication attempt: not authorized");
    }
    return enrollment;
  }

  /**
   * Checks the device signature for the authentication attempt.
   *
   * <p>The device signs the canonical payload {@code proofToken|accepted} (UTF-8) so that
   * authAttemptAccepted cannot be flipped by a MITM. See {@link AuthAttemptSignaturePayload} and
   * docs/AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md.
   *
   * <p>An invalid signature is reported by the caller after this transaction ends: generic 409, no
   * status transition, audit {@code AUTH_ATTEMPT_RESPOND_SIGNATURE_REJECTED} (#912 / #895). The
   * signature bytes are never logged.
   *
   * @param request the authentication response request
   * @param authAttempt the authentication attempt
   * @param enrollment the enrollment containing device public key
   * @return {@code true} when the device signature verifies
   */
  private boolean deviceSignatureValid(
      AuthAttemptRespondRequest request, AuthAttempt authAttempt, Enrollment enrollment) {
    boolean accepted = Boolean.TRUE.equals(request.getAuthAttemptAccepted());
    // Exactly one string is verified, chosen by the fields present (#1892): the auto form when the
    // flag is set, the explicit form otherwise. No fallback. An auto flag without an approval
    // cannot verify, and the explicit signature sent with the auto flag fails the auto string.
    if (isAutoRequest(request) && !accepted) {
      return false;
    }
    String payload =
        isAutoRequest(request)
            ? AuthAttemptSignaturePayload.buildAutoRespondPayload(
                authAttempt.getAuthAttemptProofToken())
            : AuthAttemptSignaturePayload.buildRespondPayload(
                authAttempt.getAuthAttemptProofToken(), accepted);
    return signatureService.validateDeviceSignature(
        enrollment.getDeviceKeyAlgorithm(),
        payload,
        request.getAuthAttemptProofTokenSignedByDevice(),
        enrollment.getDevicePublicKey());
  }

  /**
   * Audits a failed ownership (device-signature) check. Never includes the signature in details or
   * logs. IP and User-Agent are passed through {@link LogSanitizer}.
   *
   * @param authAttempt the attempt under respond
   * @param clientContext optional client context (null-safe)
   */
  private void auditSignatureRejected(AuthAttempt authAttempt, ClientContext clientContext) {
    String clientIp =
        clientContext != null ? LogSanitizer.sanitizeForLog(clientContext.clientIp()) : null;
    String userAgent =
        clientContext != null ? LogSanitizer.sanitizeForLog(clientContext.userAgent()) : null;
    String details =
        AuditDetailsBuilder.builder()
            .custom("authAttemptId", authAttempt.getAuthAttemptId())
            .custom("enrollmentId", authAttempt.getEnrollmentId())
            .toJson();
    auditLogService.log(
        AuditLog.builder()
            .eventType(EventType.AUTH_ATTEMPT_RESPOND_SIGNATURE_REJECTED)
            .eventAction(AuthAttemptAuditConstants.AUTH_ATTEMPT_RESPOND_SIGNATURE_REJECTED)
            .eventStatus(EventStatus.FAILURE)
            .apiName(ApiName.AUTH_API)
            .ipAddress(clientIp)
            .userAgent(userAgent)
            .authAttemptId(authAttempt.getAuthAttemptId())
            .authAttemptCreatedAt(authAttempt.getCreatedAt())
            .enrollmentId(authAttempt.getEnrollmentId())
            .eventDetails(details)
            .build());
  }

  /**
   * Checks the challenge code of an approval.
   *
   * <p>Every attempt carries a code (#1649): an approval whose response is missing or different is
   * refused. A refusal needs no code, so it is recorded as REJECTED rather than INVALID.
   *
   * <p>Only an attempt created before the upgrade can have no code; it is answered without one
   * until it expires, and that case is logged.
   *
   * @param request the authentication response request
   * @param authAttempt the authentication attempt
   * @param enrollment the enrollment of the attempt
   * @return {@code true} when the challenge does not match and the attempt must become {@code
   *     INVALID} after this transaction
   */
  private boolean challengeRejected(
      AuthAttemptRespondRequest request, AuthAttempt authAttempt, Enrollment enrollment) {
    // Skip challenge validation if user rejected - no need to validate challenge for rejects
    // This ensures rejects are properly marked as REJECTED rather than INVALID
    if (Boolean.FALSE.equals(request.getAuthAttemptAccepted())) {
      logger.debug(
          "Skipping challenge validation for rejected auth attempt: {}",
          authAttempt.getAuthAttemptId());
      return false;
    }

    if (authAttempt.getAuthAttemptChallenge() == null) {
      logger.warn(
          "Auth attempt {} has no challenge code (created before the upgrade): approved without"
              + " one",
          authAttempt.getAuthAttemptId());
      return false;
    }
    if (request.getAuthAttemptChallengeResponse() != null
        && request
            .getAuthAttemptChallengeResponse()
            .equals(authAttempt.getAuthAttemptChallenge())) {
      logger.debug(
          "✅ Challenge validated successfully for authAttemptId: {}",
          authAttempt.getAuthAttemptId());
      return false;
    }
    return true;
  }

  /**
   * Updates the authentication attempt status based on the user's decision.
   *
   * <p>Uses a conditional {@code UPDATE … WHERE status = READ AND expiresAt > now} so a concurrent
   * cancel that already committed {@code EXPIRED}, or a wall-clock expiry, cannot be overwritten by
   * approve/deny (#833 m1, #895).
   *
   * @param authAttempt the authentication attempt to update
   * @param enrollment the enrollment (last-used timestamp on accept)
   * @param request the authentication response request
   * @throws AuthAttemptExpiredException if the attempt expired between the pre-check and UPDATE
   * @throws AuthAttemptStateConflictException if the attempt is no longer READ (cancel won)
   */
  private void updateAttemptStatus(
      AuthAttempt authAttempt, Enrollment enrollment, AuthAttemptRespondRequest request) {
    AuthAttemptStatus newStatus =
        Boolean.TRUE.equals(request.getAuthAttemptAccepted())
            ? AuthAttemptStatus.ACCEPTED
            : AuthAttemptStatus.REJECTED;
    OffsetDateTime now = OffsetDateTime.now();
    int updated =
        authAttemptRepository.updateStatusIfCurrent(
            authAttempt.getAuthAttemptId(), AuthAttemptStatus.READ, newStatus, now);
    if (updated != 1) {
      AuthAttempt latest =
          authAttemptRepository
              .findById(authAttempt.getAuthAttemptId())
              .orElseThrow(() ->
                  new AuthAttemptStateConflictException(
                      "Cannot respond to authentication attempt: not found after update"));
      OffsetDateTime recheckNow = OffsetDateTime.now();
      if (latest.getExpiresAt() != null && !latest.getExpiresAt().isAfter(recheckNow)) {
        throw new AuthAttemptExpiredException(
            "Authentication attempt expired (conditional update refused)");
      }
      throw new AuthAttemptStateConflictException(
          "Cannot respond to authentication attempt: status is no longer READ"
              + " (cancelled or already finalized)");
    }
    authAttempt.setAuthAttemptStatus(newStatus);
    if (newStatus == AuthAttemptStatus.ACCEPTED) {
      if (isAutoRequest(request)) {
        // The approval mode is the string that verified; stored for the audit and the Admin UI.
        authAttemptRepository.markAutoAccepted(authAttempt.getAuthAttemptId());
        authAttempt.setAuthAttemptAutoAccepted(true);
      }
      // Bulk update: saving the entity would bump @Version on every approval (#940, #1433).
      enrollmentRepository.touchLastUsedAt(enrollment.getEnrollmentId(), OffsetDateTime.now());
    } else if (newStatus == AuthAttemptStatus.REJECTED) {
      enrollmentAlert.raiseAfterCommit(authAttempt.getEnrollmentId());
    }
  }

  /**
   * Builds the authentication response with the appropriate result and integration signature over
   * the canonical Respond result payload.
   *
   * @param request the authentication response request
   * @param authAttempt the updated attempt
   * @param enrollment enrollment (integration private key for signing)
   * @return the authentication response with result, message, and signature
   */
  private AuthAttemptRespondResponse buildResponse(
      AuthAttemptRespondRequest request, AuthAttempt authAttempt, Enrollment enrollment) {
    AuthAttemptRespondResponse response = new AuthAttemptRespondResponse();

    if (Boolean.TRUE.equals(request.getAuthAttemptAccepted())) {
      response.setResult(AuthenticationResult.APPROVED);
    } else {
      response.setResult(AuthenticationResult.DENIED);
    }
    response.setMessage("Auth attempt completed");
    response.setAutoAccepted(
        isAutoRequest(request) && Boolean.TRUE.equals(request.getAuthAttemptAccepted()));
    response.setAuthAttemptId(authAttempt.getAuthAttemptId());
    response.setCreatedAt(authAttempt.getCreatedAt());
    attachRespondResultSignature(response, enrollment, authAttempt.getAuthAttemptProofToken());
    return response;
  }

  /**
   * Builds a FAILED result for validation errors and signs with the integration key. A missing or
   * blank per-enrollment key throws {@link IntegrationSigningUnavailableException} → HTTP 503 (no
   * unsigned 200); there is no JVM startup check for integration keys (#844).
   *
   * <p>Note: callers that already committed {@code INVALID} via {@link
   * AuthAttemptTxHelper#markAsInvalid} (REQUIRES_NEW) keep that status if signing then fails — a
   * client retry sees terminal → 409, not a second 503.
   */
  private AuthAttemptRespondResponse buildFailedResponse(
      AuthAttemptRespondRequest request, AuthAttempt authAttempt) {
    AuthAttemptRespondResponse response =
        new AuthAttemptRespondResponse(AuthenticationResult.FAILED, RESPOND_FAILURE_CLIENT_MESSAGE);
    if (authAttempt == null) {
      // Should not happen: not-found / state gates no longer throw RequestFailed into this catch.
      throw new IllegalStateException(
          "buildFailedResponse requires a loaded auth attempt; refuse unsigned FAILED (#844)");
    }
    response.setAuthAttemptId(authAttempt.getAuthAttemptId());
    response.setCreatedAt(authAttempt.getCreatedAt());
    String proofToken =
        authAttempt.getAuthAttemptProofToken() != null
            ? authAttempt.getAuthAttemptProofToken()
            : "";
    Optional<Enrollment> enrollmentOpt =
        enrollmentRepository.findByIdForRespondUpdate(authAttempt.getEnrollmentId());
    if (enrollmentOpt.isEmpty()) {
      logger.warn(
          "Respond FAILED path: enrollment {} missing for auth attempt {} (client → 409"
              + " state-conflict)",
          authAttempt.getEnrollmentId(),
          authAttempt.getAuthAttemptId());
      throw new AuthAttemptStateConflictException(
          "Cannot respond to authentication attempt: enrollment not found");
    }
    attachRespondResultSignature(response, enrollmentOpt.get(), proofToken);
    return response;
  }

  /**
   * Signs {@code proofToken|authAttemptId|result|message} with the enrollment's integration private
   * key. When the key is missing or blank, throws {@link IntegrationSigningUnavailableException}
   * (HTTP 503) instead of returning an unsigned body (#844). Integration keys are per enrollment —
   * there is no application-startup gate; the request transaction rolls back (so a status flip to
   * ACCEPTED/REJECTED in that transaction is undone).
   *
   * @param response respond body being built
   * @param enrollment enrollment holding the integration private key
   * @param proofToken attempt proof token (may be empty string for FAILED edge paths)
   * @throws IntegrationSigningUnavailableException when the key cannot sign
   */
  private void attachRespondResultSignature(
      AuthAttemptRespondResponse response, Enrollment enrollment, String proofToken) {
    if (enrollment == null) {
      throw new IntegrationSigningUnavailableException(
          "Enrollment required to sign respond result");
    }
    String privateKey = enrollment.getIntegrationPrivateKey();
    if (privateKey == null || privateKey.isBlank()) {
      throw new IntegrationSigningUnavailableException(
          "Integration private key missing or blank on enrollment");
    }
    String payload =
        AuthAttemptSignaturePayload.buildRespondResultPayload(
            proofToken, response.getAuthAttemptId(), response.getResult(), response.getMessage());
    String signature = signatureService.signIntegrationPayload(payload, privateKey);
    response.setAuthAttemptProofTokenResultSignedByIntegration(signature);
  }
}
