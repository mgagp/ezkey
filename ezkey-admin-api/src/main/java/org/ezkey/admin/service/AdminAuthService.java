/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Service: AdminAuthService
 * Description: Service for passwordless administrator authentication.
 */

package org.ezkey.admin.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.LockModeType;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.ezkey.admin.config.AdminTokenRotationProperties;
import org.ezkey.admin.dto.AdminAuthAuditContext;
import org.ezkey.admin.dto.request.AdminLoginRequestDto;
import org.ezkey.admin.dto.response.AdminLoginResponseDto;
import org.ezkey.admin.exception.AdminAuthenticationException;
import org.ezkey.admin.exception.AdminAuthenticationExpiredException;
import org.ezkey.admin.exception.AdminAuthenticationRejectedException;
import org.ezkey.admin.exception.AdminAuthenticationTimeoutException;
import org.ezkey.admin.exception.AdminChallengeMismatchException;
import org.ezkey.admin.exception.AdminSessionIssuanceRefusedException;
import org.ezkey.admin.exception.AdminSessionIssuanceRefusedException.Reason;
import org.ezkey.authattempt.domain.AuthAttemptCreateRequest;
import org.ezkey.authattempt.domain.AuthAttemptCreateResponse;
import org.ezkey.authattempt.domain.AuthAttemptWaitRequest;
import org.ezkey.authattempt.domain.AuthAttemptWaitResponse;
import org.ezkey.authattempt.domain.entity.AuthAttempt;
import org.ezkey.authattempt.domain.repository.AuthAttemptRepository;
import org.ezkey.authattempt.service.AuthAttemptService;
import org.ezkey.enrollment.domain.entity.Enrollment;
import org.ezkey.exception.auth.AuthAttemptStateConflictException;
import org.ezkey.integration.domain.AdminTokenPurpose;
import org.ezkey.integration.domain.entity.AdminToken;
import org.ezkey.integration.domain.entity.EzkeyAdmin;
import org.ezkey.integration.domain.entity.EzkeyAdmin.AdminLifecycleStatus;
import org.ezkey.integration.domain.entity.Tenant;
import org.ezkey.integration.domain.repository.AdminTokenRepository;
import org.ezkey.integration.domain.repository.EzkeyAdminRepository;
import org.ezkey.security.SensitiveDataHasher;
import org.ezkey.service.EntityEligibilityService;
import org.ezkey.util.LogSanitizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Service for passwordless administrator authentication.
 *
 * <p>This service handles passwordless authentication of administrators using Ezkey's cryptographic
 * authentication system ("eating our own dogfood"). It eliminates passwords entirely, providing
 * superior security through device-bound credentials.
 *
 * <p><b>Authentication Modes:</b>
 *
 * <ul>
 *   <li><b>Single-call (no challenge):</b> Blocking wait for device approval
 *   <li><b>Two-call (with challenge):</b> Return challenge code, wait separately
 * </ul>
 *
 * <p><b>Token Rotation:</b> When token rotation on login is enabled, this service deactivates all
 * existing active tokens for an administrator when they log in, ensuring only one active token
 * exists at any time.
 *
 * <p><b>Transactions:</b> no class-level {@code @Transactional}. A login or a {@code
 * passwordless-wait} runs its checks in one short transaction, waits for the device (or runs out
 * the decoy timer) outside any transaction, and issues the session in a second short transaction
 * that revalidates the administrator under {@code PESSIMISTIC_WRITE}. No JDBC connection is held
 * while a request waits, and no request holds one connection while it asks for a second: the
 * refusal audit, the decoy id and the new auth attempt are written after the lookup transaction has
 * committed (#1603; table in {@code docs/SECURITY_POSTURE.md} § Waits and database connections).
 *
 * <p><b>Project:</b> Ezkey - Open Source Cryptographic MFA Platform
 *
 * <p><b>License:</b> MIT
 *
 * @author Ezkey contributors
 * @since 2025
 */
@Service
public class AdminAuthService {

  private static final Logger logger = LoggerFactory.getLogger(AdminAuthService.class);

  private static final SecureRandom SECURE_RANDOM = new SecureRandom();

  static final String EXPIRED_MESSAGE = "Authentication attempt expired - please try again";
  static final String TIMEOUT_MESSAGE = "No device response within timeout period";
  static final String NON_BLOCKING_PENDING_MESSAGE =
      "Waiting for device response. Poll /passwordless-wait with authAttemptId"
          + " to complete authentication.";

  private final EzkeyAdminRepository adminRepository;
  private final AdminTokenRepository tokenRepository;
  private final AdminTokenRotationProperties rotationProperties;
  private final AuthAttemptService authAttemptService;
  private final AuthAttemptRepository authAttemptRepository;
  private final AdminAuthAttemptTxHelper authAttemptTxHelper;
  private final AdminLoginDecoy loginDecoy;
  private final EntityEligibilityService eligibilityService;
  private final EntityManager entityManager;
  private final TransactionTemplate transactionTemplate;

  /**
   * Creates the service.
   *
   * @param adminRepository administrator repository
   * @param tokenRepository admin session token repository
   * @param rotationProperties token rotation settings
   * @param authAttemptService auth attempt operations, including the wait
   * @param authAttemptRepository auth attempt repository
   * @param authAttemptTxHelper creates the auth attempt in its own committed transaction
   * @param loginDecoy decoy for logins refused before MFA
   * @param eligibilityService operational checks for session issuance
   * @param entityManager used for the locking refresh before session issuance
   * @param transactionManager opens the short transactions around each wait
   */
  public AdminAuthService(
      EzkeyAdminRepository adminRepository,
      AdminTokenRepository tokenRepository,
      AdminTokenRotationProperties rotationProperties,
      AuthAttemptService authAttemptService,
      AuthAttemptRepository authAttemptRepository,
      AdminAuthAttemptTxHelper authAttemptTxHelper,
      AdminLoginDecoy loginDecoy,
      EntityEligibilityService eligibilityService,
      EntityManager entityManager,
      PlatformTransactionManager transactionManager) {
    this.adminRepository = adminRepository;
    this.tokenRepository = tokenRepository;
    this.rotationProperties = rotationProperties;
    this.authAttemptService = authAttemptService;
    this.authAttemptRepository = authAttemptRepository;
    this.authAttemptTxHelper = authAttemptTxHelper;
    this.loginDecoy = loginDecoy;
    this.eligibilityService = eligibilityService;
    this.entityManager = entityManager;
    this.transactionTemplate = new TransactionTemplate(transactionManager);
  }

  /**
   * Authenticate administrator using passwordless Ezkey authentication.
   *
   * <p>This is the only authentication method - passwords are not supported. Delegates to {@link
   * #authenticatePasswordless(AdminLoginRequestDto)} internally.
   *
   * <p>Exceptions thrown during authentication are handled by GlobalExceptionHandler and converted
   * to RFC 9457 ProblemDetail responses.
   *
   * @param request the login request containing username and optional challenge flag
   * @return AdminLoginResponseDto with authentication result (success only)
   * @throws AdminAuthenticationException if a later authentication state check fails (HTTP 401;
   *     generic message). Initial unknown/ineligible usernames receive an indistinguishable decoy
   *     pending response to prevent account enumeration (SEC-006).
   * @throws AdminAuthenticationExpiredException if auth attempt expired (HTTP 400)
   * @throws AdminAuthenticationRejectedException if device rejected (HTTP 400)
   * @throws AdminChallengeMismatchException if the code entered on the device did not match (HTTP
   *     400)
   * @throws AdminAuthenticationTimeoutException if no device response (HTTP 408)
   */
  public AdminLoginResponseDto authenticate(AdminLoginRequestDto request) {
    return authenticate(request, _ -> {});
  }

  /**
   * Same as {@link #authenticate(AdminLoginRequestDto)}, and reports a login refused before MFA.
   *
   * <p>The client gets the decoy, indistinguishable from a real pending attempt; {@code
   * decoyListener} receives the internal refusal reason first, so the caller can write an honest
   * audit entry instead of an MFA request (#1586 A10).
   *
   * @param request the login request containing username and optional challenge flag
   * @param decoyListener receives the internal reason when the login gets the decoy
   * @return AdminLoginResponseDto with authentication result
   */
  public AdminLoginResponseDto authenticate(
      AdminLoginRequestDto request, Consumer<String> decoyListener) {
    logger.info("Passwordless authentication attempt for user: {}", request.username());
    return inTransaction(() -> authenticatePasswordless(request, decoyListener)).get();
  }

  /**
   * Authenticate administrator using passwordless Ezkey cryptographic authentication.
   *
   * <p>This method implements "eat your own dogfood" by using Ezkey's MFA system for admin
   * authentication without passwords. The flow:
   *
   * <ol>
   *   <li>Validate username and passwordless eligibility
   *   <li>Create auth attempt internally
   *   <li>Branch based on challenge requirement and nonBlocking flag:
   *       <ul>
   *         <li><b>Challenge required (any mode):</b> Return immediately with challenge code
   *             (non-blocking)
   *         <li><b>No challenge + nonBlocking=true:</b> Return immediately with authAttemptId for
   *             client polling (enables countdown timer in TUI)
   *         <li><b>No challenge + nonBlocking=false/null:</b> Block and wait for device response
   *       </ul>
   *   <li>Issue bearer token on approval
   * </ol>
   *
   * <p><b>Security:</b> This provides superior security compared to passwords:
   *
   * <ul>
   *   <li>No password to steal or guess
   *   <li>Phishing resistant (cryptographic signatures)
   *   <li>Device-bound credentials
   *   <li>Optional local device confirmation in the enrolled app; not server-attested
   * </ul>
   *
   * <p>Runs inside the caller's short transaction, which only reads, and returns the rest of the
   * login, which the caller runs after that transaction has ended: the refusal audit and the decoy,
   * or the new auth attempt, each in its own short transaction, then the pending response or the
   * blocking wait. No connection is held while it waits, and none while another is requested.
   *
   * @param request the login request with username, optional challenge flag, and optional
   *     nonBlocking flag
   * @return the rest of the login: a pending response, or the blocking wait
   * @throws AdminAuthenticationException if a later authentication state check fails (HTTP 401).
   *     Unknown, inactive, and otherwise ineligible usernames receive a decoy pending response.
   * @throws AdminAuthenticationExpiredException if auth expired (HTTP 400)
   * @throws AdminAuthenticationRejectedException if device rejected (HTTP 400)
   * @throws AdminChallengeMismatchException if the code entered on the device did not match (HTTP
   *     400)
   * @throws AdminAuthenticationTimeoutException if timeout (HTTP 408)
   * @since 2025
   */
  private Supplier<AdminLoginResponseDto> authenticatePasswordless(
      AdminLoginRequestDto request, Consumer<String> decoyListener) {
    logger.info("🔐 Passwordless authentication initiated for user: {}", request.username());

    // 1. Validate username and passwordless eligibility
    Optional<EzkeyAdmin> adminMatch =
        adminRepository.findByUsernameWithEnrollment(request.username());
    if (adminMatch.isEmpty()) {
      logger.warn("Passwordless login rejected for unknown username");
      return decoy(request, decoyListener, "unknown username");
    }
    EzkeyAdmin admin = adminMatch.get();

    if (!admin.getActive()) {
      logger.warn("Passwordless login rejected for account: account deactivated");
      return decoy(request, decoyListener, "account deactivated");
    }

    if (admin.getLifecycleStatus() == AdminLifecycleStatus.PENDING_ACTIVATION) {
      logger.warn("Passwordless login rejected for account: account pending activation");
      return decoy(request, decoyListener, "account pending activation");
    }

    // Check if admin's tenant is active (tenant deactivation blocks login)
    if (admin.getTenant() != null && !admin.getTenant().getActive()) {
      logger.warn("Passwordless login rejected for account: tenant deactivated");
      return decoy(request, decoyListener, "tenant deactivated");
    }

    // Passwordless is the ONLY mode - no flag to check
    // Just ensure enrollment exists and is bound
    if (admin.getEnrollment() == null || admin.getEnrollment().getDevicePublicKey() == null) {
      logger.warn("Passwordless login rejected for account: no bound device enrollment");
      return decoy(request, decoyListener, "no bound device enrollment");
    }

    // 2. The attempt is created after this transaction has committed, so the login never holds a
    // connection while it asks for another (#1603 N3). Apply OR logic: challenge required if the
    // database demands it OR the client requests it, so admin.getChallengeRequired() wins.
    boolean challengeRequested =
        admin.getChallengeRequired() || Boolean.TRUE.equals(request.challengeRequested());
    Integer enrollmentId = admin.getEnrollment().getEnrollmentId();
    return () -> startRealAttempt(admin, enrollmentId, challengeRequested, request);
  }

  /**
   * Creates the auth attempt of an eligible administrator, outside any transaction of the caller,
   * and returns the pending response or runs the blocking wait.
   *
   * @param admin the administrator resolved by the lookup (detached)
   * @param enrollmentId the administrator's bound enrollment
   * @param challengeRequested whether the attempt carries a challenge code
   * @param request the login request
   * @return the pending response, or the session after a blocking wait
   */
  private AdminLoginResponseDto startRealAttempt(
      EzkeyAdmin admin,
      Integer enrollmentId,
      boolean challengeRequested,
      AdminLoginRequestDto request) {
    AuthAttemptCreateRequest attemptReq = new AuthAttemptCreateRequest();
    attemptReq.setEnrollmentId(enrollmentId);
    attemptReq.setChallengeRequested(challengeRequested);

    String waiterSecret = null;
    if (challengeRequested || Boolean.TRUE.equals(request.nonBlocking())) {
      waiterSecret = generateWaiterSecret();
      String waiterSecretHash = SensitiveDataHasher.sha256Hex(waiterSecret);
      attemptReq.setWaiterSecretHash(waiterSecretHash);
    }

    AuthAttemptCreateResponse attemptResponse = authAttemptTxHelper.createAuthAttempt(attemptReq);

    logger.info(
        "🔐 Passwordless auth attempt created (ID: {}, challenge: {})",
        attemptResponse.getAuthAttemptId(),
        challengeRequested);

    // 3. Branch based on challenge requirement and nonBlocking flag
    // Challenge mode is always non-blocking (immediate return with challenge code)
    // Non-challenge mode can be:
    // - blocking (wait for response) or
    // - non-blocking (return with authAttemptId) if nonBlocking=true
    if (challengeRequested) {
      // CHALLENGE MODE: Return immediately with challenge info (non-blocking)
      Integer challengeCode = attemptResponse.getAuthAttemptChallenge();

      if (challengeCode == null) {
        logger.error(
            "❌ Challenge requested but not generated for authAttemptId: {}",
            attemptResponse.getAuthAttemptId());
        throw new IllegalStateException("Challenge code not generated");
      }

      logger.info(
          "📋 Passwordless with challenge: returning auth attempt info (ID: {})",
          attemptResponse.getAuthAttemptId());

      return pendingResponse(
          attemptResponse.getAuthAttemptId(),
          challengeCode,
          attemptResponse.getExpiresAt(),
          waiterSecret);
    } else if (Boolean.TRUE.equals(request.nonBlocking())) {
      // NO CHALLENGE + NON-BLOCKING MODE: Return immediately with authAttemptId
      // Client will poll /passwordless-wait and display countdown based on expiresAt
      logger.info(
          "📋 Passwordless (no challenge, non-blocking): returning auth attempt info"
              + " for polling");

      return pendingResponse(
          attemptResponse.getAuthAttemptId(), null, attemptResponse.getExpiresAt(), waiterSecret);
    } else {
      // NO CHALLENGE + BLOCKING MODE: Block and wait (original behavior, backward
      // compatible)
      logger.info("⏳ Passwordless (no challenge): waiting for device response...");

      AuthAttemptWaitRequest waitReq =
          AdminAuthAttemptWaitRequestFactory.forNewAttempt(attemptResponse.getTimeoutSeconds());
      return awaitDevice(
          admin, attemptResponse.getAuthAttemptId(), waitReq, "blocking", null, null);
    }
  }

  /**
   * Waits for passwordless authentication completion (two-step flow).
   *
   * <p>Supports challenge mode (validates {@code challengeCode} against the stored challenge to
   * prevent enumeration) and non-blocking mode ({@code challengeCode} null). Requires a valid
   * {@code waiterSecret} issued exclusively to the client that initiated login, and enforces
   * single-issuance atomic CAS on {@code sessionIssuedAt}. Uses a wait window aligned with the
   * persisted attempt expiry (see {@link AdminAuthAttemptWaitRequestFactory}).
   *
   * <p>The checks run in a short transaction, the wait (real or decoy) outside any transaction, and
   * the session issuance in a second short transaction.
   *
   * @param authAttemptId the authentication attempt ID
   * @param challengeCode the challenge code from the login response when challenge mode; null for
   *     non-blocking flow
   * @param waiterSecret the one-time waiter secret capability received at login
   * @return authentication response with token on success
   * @throws AdminAuthenticationException if auth attempt is not found, already consumed, waiter
   *     secret is missing or invalid, or challenge code does not match
   */
  public AdminLoginResponseDto waitForPasswordlessAuth(
      Integer authAttemptId, Integer challengeCode, String waiterSecret) {
    logger.info(
        "⏳ Waiting for passwordless auth completion (authAttemptId: {}, hasChallenge: {})",
        authAttemptId,
        challengeCode != null);
    return inTransaction(() -> prepareWait(authAttemptId, challengeCode, waiterSecret)).get();
  }

  /**
   * Checks a {@code passwordless-wait} request inside the caller's short transaction.
   *
   * @param authAttemptId the authentication attempt ID
   * @param challengeCode the challenge code from the login response, or null
   * @param waiterSecret the one-time waiter secret capability received at login
   * @return the wait to run after that transaction has ended (real or decoy)
   * @throws AdminAuthenticationException if the waiter secret or the challenge code is invalid, or
   *     the attempt is already consumed
   */
  private Supplier<AdminLoginResponseDto> prepareWait(
      Integer authAttemptId, Integer challengeCode, String waiterSecret) {
    // 1. Fetch auth attempt and verify waiter secret capability; a login decoy has no row and
    // ends like an attempt nobody answers (#1586 A4)
    Optional<AuthAttempt> stored = authAttemptRepository.findById(authAttemptId);
    if (stored.isEmpty()) {
      return () -> awaitDecoy(authAttemptId, challengeCode, waiterSecret);
    }
    AuthAttempt authAttempt = requireWaiterSecret(stored.get(), waiterSecret);

    // 2. Pre-check CAS: attempt must not already have issued a session
    if (authAttempt.getSessionIssuedAt() != null) {
      logger.warn("❌ Auth attempt {} already consumed for session issuance", authAttemptId);
      throw new AdminAuthenticationException("Authentication failed");
    }

    // 4. SECURITY: Enforce challenge requirement from persisted auth attempt state.
    // If an attempt has a stored challenge, clients must provide a matching challengeCode.
    Integer persistedChallenge = authAttempt.getAuthAttemptChallenge();
    if (persistedChallenge != null) {
      if (challengeCode == null) {
        logger.warn(
            "❌ Missing challenge code for challenge-backed authAttemptId: {}"
                + " (enumeration attack detected)",
            authAttemptId);
        throw invalidChallengeCode();
      }
      if (!challengeCode.equals(persistedChallenge)) {
        logger.warn(
            "❌ Invalid challenge code for authAttemptId: {} (enumeration attack detected)",
            authAttemptId);
        throw invalidChallengeCode();
      }
      logger.debug("✅ Challenge code verified for authAttemptId: {}", authAttemptId);
    } else if (challengeCode != null) {
      logger.warn(
          "❌ Unexpected challenge code for non-challenge authAttemptId: {}"
              + " (enumeration attack detected)",
          authAttemptId);
      throw invalidChallengeCode();
    } else {
      logger.debug("ℹ️ No challenge code (non-blocking flow) for authAttemptId: {}", authAttemptId);
    }

    // 5. Get admin from enrollment
    EzkeyAdmin admin =
        adminRepository
            .findByEnrollmentId(authAttempt.getEnrollmentId())
            .orElseThrow(
                () -> new IllegalArgumentException("Admin not found for this auth attempt"));

    // Resolve tenant display fields before the wait, which runs after this transaction and its
    // persistence context have ended. Use the scalar query — do not EntityGraph-load Tenant here
    // (system-tenant shared
    // collection hazard on administrator MFA enrollments). Prefer List<Object[]> over
    // Optional<Object[]> to avoid Spring Data native multi-column nesting.
    Integer scopedTenantId = null;
    String scopedTenantName = null;
    if (admin.getAdminType() != EzkeyAdmin.AdminType.GLOBAL_ADMIN) {
      List<Object[]> tenantRows =
          adminRepository.findTenantInfoByAdminEnrollmentId(authAttempt.getEnrollmentId());
      Object[] row = tenantRows.isEmpty() ? null : normalizeTenantInfoRow(tenantRows.get(0));
      if (row != null && row.length > 0) {
        scopedTenantId = row[0] instanceof Number n ? n.intValue() : null;
        scopedTenantName = row.length > 1 && row[1] != null ? row[1].toString() : null;
      }
    }

    // 6. Wait for device response (timeout aligned with persisted expiresAt, capped at 300s)
    AuthAttemptWaitRequest waitReq =
        AdminAuthAttemptWaitRequestFactory.forLoadedAttempt(authAttempt);
    String flowType = challengeCode != null ? "challenge" : "non-blocking";
    Integer tenantId = scopedTenantId;
    String tenantName = scopedTenantName;
    return () -> awaitDevice(admin, authAttemptId, waitReq, flowType, tenantId, tenantName);
  }

  /**
   * {@code passwordless-wait} on an id with no stored attempt: runs out the decoy, outside any
   * transaction, or answers like an unknown attempt.
   *
   * @param authAttemptId the id from the client
   * @param challengeCode the challenge code from the client, or null
   * @param waiterSecret the waiter secret from the client
   * @return never returns normally
   * @throws AdminAuthenticationException when the id is not a decoy, or its challenge code is wrong
   */
  private AdminLoginResponseDto awaitDecoy(
      Integer authAttemptId, Integer challengeCode, String waiterSecret) {
    Optional<AdminLoginDecoy.Outcome> decoyOutcome =
        loginDecoy.awaitIfDecoy(authAttemptId, challengeCode, waiterSecret);
    if (decoyOutcome.isEmpty()) {
      throw attemptNotFound(authAttemptId);
    }
    if (decoyOutcome.get() == AdminLoginDecoy.Outcome.CHALLENGE_MISMATCH) {
      logger.warn(
          "❌ Invalid challenge code for authAttemptId: {} (enumeration attack detected)",
          authAttemptId);
    }
    throw decoyOutcomeException(decoyOutcome.get());
  }

  /**
   * Waits for the device outside any transaction, then issues the session in a short one.
   *
   * @param admin the administrator resolved before the wait (detached)
   * @param authAttemptId the attempt to wait on
   * @param waitReq the wait window
   * @param flowType "blocking", "challenge" or "non-blocking", for the logs
   * @param scopedTenantId tenant id resolved before the wait, or null
   * @param scopedTenantName tenant display name resolved before the wait, or null
   * @return the login response with the bearer token
   * @throws AdminAuthenticationRejectedException if the device rejected (HTTP 400)
   * @throws AdminChallengeMismatchException if the code entered on the device did not match
   * @throws AdminAuthenticationExpiredException if the attempt was superseded or expired
   * @throws AdminAuthenticationTimeoutException if no device response within the window
   * @throws AdminAuthenticationException if the session cannot be issued
   */
  private AdminLoginResponseDto awaitDevice(
      EzkeyAdmin admin,
      Integer authAttemptId,
      AuthAttemptWaitRequest waitReq,
      String flowType,
      Integer scopedTenantId,
      String scopedTenantName) {
    AuthAttemptWaitResponse waitResp = authAttemptService.waitForResponse(authAttemptId, waitReq);
    String status = waitResp.getStatus();

    if ("ACCEPTED".equals(status)) {
      return inTransaction(() ->
          issueSession(
              admin,
              authAttemptId,
              flowType,
              waitResp.getWaitDuration(),
              scopedTenantId,
              scopedTenantName));
    } else if ("REJECTED".equals(status)) {
      logger.warn("❌ Passwordless auth rejected by device for admin: {}", admin.getUsername());
      throw new AdminAuthenticationRejectedException("Device rejected the authentication request");
    } else if ("INVALID".equals(status)) {
      // INVALID is set only after a valid device signature, on challenge mismatch (#912, #1465)
      logger.warn(
          "❌ Passwordless auth INVALID (challenge code mismatch on device) for admin: {}",
          LogSanitizer.sanitizeForLog(admin.getUsername()));
      throw new AdminChallengeMismatchException();
    } else if ("EXPIRED".equals(status)) {
      logger.warn(
          "⏱️ Passwordless auth expired for admin: {} after {}s (superseded or expired)",
          admin.getUsername(),
          waitResp.getWaitDuration());
      throw new AdminAuthenticationExpiredException(EXPIRED_MESSAGE);
    } else if (Boolean.TRUE.equals(waitResp.getTimeoutReached())) {
      logger.warn(
          "⏱️ Passwordless auth timeout for admin: {} after {}s",
          admin.getUsername(),
          waitResp.getWaitDuration());
      throw new AdminAuthenticationTimeoutException(TIMEOUT_MESSAGE);
    } else {
      logger.error("❌ Unexpected passwordless auth status: {}", status);
      throw new AdminAuthenticationException("Authentication failed");
    }
  }

  /**
   * Issues the session of an accepted attempt; runs in its own short transaction.
   *
   * <p>{@link #requireCurrentlyOperationalAdmin} takes its {@code PESSIMISTIC_WRITE} locks first
   * (administrator, enrollment, tenant), then the single-issuance CAS and the token rows follow, in
   * the same order as before (C07).
   *
   * @param admin the administrator resolved before the wait (detached)
   * @param authAttemptId the accepted attempt
   * @param flowType "blocking", "challenge" or "non-blocking", for the logs
   * @param waitDuration seconds waited, for the logs
   * @param scopedTenantId tenant id resolved before the wait, or null
   * @param scopedTenantName tenant display name resolved before the wait, or null
   * @return the login response with the bearer token
   * @throws AdminAuthenticationException if the session was already issued, or the administrator is
   *     no longer operational
   */
  private AdminLoginResponseDto issueSession(
      EzkeyAdmin admin,
      Integer authAttemptId,
      String flowType,
      Integer waitDuration,
      Integer scopedTenantId,
      String scopedTenantName) {
    EzkeyAdmin current = requireCurrentlyOperationalAdmin(admin);
    int updated = authAttemptRepository.markSessionIssued(authAttemptId, OffsetDateTime.now());
    if (updated == 0) {
      logger.warn(
          "❌ Auth attempt {} session already issued (concurrent wait or replay)", authAttemptId);
      throw new AdminAuthenticationException("Authentication failed");
    }
    rotateTokensIfEnabled(current);
    TokenIssueResult result = generateAndPersistToken(current);
    updateLastLogin(current);

    logger.info(
        "✅ Passwordless auth ({} flow) successful for admin: {} after {}s",
        flowType,
        current.getUsername(),
        waitDuration);

    return buildSuccessResponse(
        current, result.token(), result.plainToken(), scopedTenantId, scopedTenantName);
  }

  private <T> T inTransaction(Supplier<T> work) {
    return transactionTemplate.execute(_ -> work.get());
  }

  /**
   * Issue a bearer token after successful MFA validation.
   *
   * <p>Used by recovery flow after device re-enrollment. Rotates tokens if configured, generates a
   * new bearer token, updates last login.
   *
   * @param admin authenticated admin (MFA already satisfied)
   * @return login response with bearer token
   */
  @Transactional
  public AdminLoginResponseDto authenticateAfterMfa(EzkeyAdmin admin) {
    admin = requireCurrentlyOperationalAdmin(admin);
    rotateTokensIfEnabled(admin);
    TokenIssueResult result = generateAndPersistToken(admin);
    updateLastLogin(admin);
    return buildSuccessResponse(admin, result.token(), result.plainToken());
  }

  /**
   * Rotate tokens on login if enabled in configuration.
   *
   * <p>Deactivates all existing active tokens for this admin to enforce the "one active token per
   * admin" security policy.
   *
   * @param admin the administrator whose tokens should be rotated
   */
  private void rotateTokensIfEnabled(EzkeyAdmin admin) {
    if (!rotationProperties.isRotationOnLoginEnabled()) {
      return;
    }

    int deactivated = tokenRepository.deactivateAllTokensForAdmin(admin.getAdminId());

    if (deactivated > 0) {
      logger.info("Rotated {} old tokens for admin: {}", deactivated, admin.getUsername());
    }
  }

  /** Result of issuing a bearer token: entity (with hash stored) and plain token for the client. */
  private record TokenIssueResult(AdminToken token, String plainToken) {

    /**
     * Masks the plain token and shows the entity by id only (#756): AdminToken's own {@code
     * toString()} prints a prefix of the token hash.
     *
     * @return string representation without secret values
     */
    @Override
    public String toString() {
      return "TokenIssueResult["
          + "tokenId="
          + (token != null ? token.getTokenId() : null)
          + ", plainToken="
          + (plainToken != null ? "[PROTECTED]" : "null")
          + ']';
    }
  }

  /**
   * Generate a new bearer token and persist only its SHA-256 hash to database.
   *
   * @param admin the administrator for whom to generate the token
   * @return the persisted token entity and the plain token to return to the client
   */
  private TokenIssueResult generateAndPersistToken(EzkeyAdmin admin) {
    String plainToken = generateBearerToken();
    String hash = SensitiveDataHasher.sha256Hex(plainToken);
    if (hash == null) {
      throw new IllegalStateException("Token hash could not be computed");
    }
    int hours = Math.max(1, rotationProperties.getExpirationHours());
    OffsetDateTime expiresAt = OffsetDateTime.now().plusHours(hours);

    AdminToken token =
        new AdminToken(
            hash, admin, admin.getAdminType().name(), expiresAt, AdminTokenPurpose.SESSION);
    token.setTenant(admin.getTenant());
    token.setIntegration(admin.getIntegration());
    token.setCreatedAt(OffsetDateTime.now());
    token.setActive(true);

    tokenRepository.save(token);
    logger.debug("Token created for admin: {}", admin.getUsername());

    return new TokenIssueResult(token, plainToken);
  }

  /**
   * Generate a secure bearer token string.
   *
   * <p>Format: ezkey_[UUID without hyphens]
   *
   * @return the generated bearer token string
   */
  private String generateBearerToken() {
    return "ezkey_" + UUID.randomUUID().toString().replace("-", "");
  }

  /**
   * Generate a secure waiter secret capability string.
   *
   * @return the generated 32-byte URL-safe base64 waiter secret
   */
  private static String generateWaiterSecret() {
    byte[] bytes = new byte[32];
    SECURE_RANDOM.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  /**
   * Update the admin's last login timestamp.
   *
   * @param admin the administrator whose last login should be updated
   */
  private void updateLastLogin(EzkeyAdmin admin) {
    admin.setLastLoginAt(OffsetDateTime.now());
    adminRepository.save(admin);
  }

  /**
   * Build success response DTO.
   *
   * @param admin the authenticated administrator
   * @param token the generated token entity
   * @param plainToken the plain bearer token to return to the client (not stored in DB)
   * @return success response DTO
   */
  private AdminLoginResponseDto buildSuccessResponse(
      EzkeyAdmin admin, AdminToken token, String plainToken) {
    return buildSuccessResponse(admin, token, plainToken, null, null);
  }

  /**
   * Build success response DTO with optional pre-resolved tenant scope.
   *
   * <p>When {@code scopedTenantId}/{@code scopedTenantName} are provided (resolved before a {@code
   * NOT_SUPPORTED} wait), they are preferred so login does not touch a lazy {@code Tenant} proxy
   * after the persistence context was suspended.
   *
   * @param admin the authenticated administrator
   * @param token the generated token entity
   * @param plainToken the plain bearer token to return to the client (not stored in DB)
   * @param scopedTenantId pre-resolved tenant id, or null
   * @param scopedTenantName pre-resolved tenant display name, or null
   * @return success response DTO
   */
  private AdminLoginResponseDto buildSuccessResponse(
      EzkeyAdmin admin,
      AdminToken token,
      String plainToken,
      Integer scopedTenantId,
      String scopedTenantName) {
    logger.info("Authentication successful for: {}", admin.getUsername());

    Integer tenantId = null;
    String tenantName = null;
    if (admin.getAdminType() != EzkeyAdmin.AdminType.GLOBAL_ADMIN) {
      if (scopedTenantId != null || scopedTenantName != null) {
        tenantId = scopedTenantId;
        tenantName = scopedTenantName;
      } else if (admin.getTenant() != null) {
        // Paths that already initialized tenant (e.g. authenticatePasswordless tenant-active check)
        tenantId = admin.getTenant().getTenantId();
        tenantName = admin.getTenant().getTenantName();
      }
    }
    return new AdminLoginResponseDto(
        plainToken,
        admin.getAdminType().name(),
        admin.getUsername(),
        token.getExpiresAt(),
        admin.getAdminId(),
        tenantId,
        tenantName);
  }

  /**
   * Unwraps Spring Data native multi-column nesting when present ({@code row[0]} is itself an
   * {@code Object[]}).
   *
   * @param row raw repository row
   * @return flat {@code [tenantId, tenantName, tenantDescription]} or null
   */
  private static Object[] normalizeTenantInfoRow(Object[] row) {
    if (row == null || row.length == 0) {
      return null;
    }
    if (row.length == 1 && row[0] instanceof Object[] nested) {
      return nested;
    }
    return row;
  }

  /**
   * Cancels a pending passwordless login attempt using the waiter secret issued at login.
   *
   * <p>Marks the attempt {@code EXPIRED} so any in-flight {@code passwordless-wait} unblocks and an
   * immediate retry is not blocked by a dangling PENDING attempt (#831). Uses a conditional {@code
   * UPDATE … WHERE status IN (PENDING, READ)} so a concurrent approve/deny wins cleanly (#833 m1).
   * Idempotent when the attempt is already in a final state.
   *
   * <p>No transaction around the method: the lookup and the conditional update each run in their
   * own short transaction, so an anonymous caller never holds a connection across both (#1603 N3).
   *
   * @param authAttemptId the authentication attempt ID from the login response
   * @param waiterSecret the one-time waiter secret capability received at login
   * @throws AdminAuthenticationException if the attempt is missing or the waiter secret is invalid
   */
  public void cancelPasswordlessAuth(Integer authAttemptId, String waiterSecret) {
    Optional<AuthAttempt> stored = authAttemptRepository.findById(authAttemptId);
    if (stored.isEmpty()) {
      if (loginDecoy.cancelIfDecoy(authAttemptId, waiterSecret)) {
        return;
      }
      throw attemptNotFound(authAttemptId);
    }
    requireWaiterSecret(stored.get(), waiterSecret);
    try {
      authAttemptService.cancel(authAttemptId);
      logger.info(
          "Passwordless auth attempt {} cancelled via waiter-secret cancel (#831)", authAttemptId);
    } catch (AuthAttemptStateConflictException ex) {
      // Approve/deny won the race, or the attempt was already final — both are success for cancel.
      logger.info(
          "Passwordless auth attempt {} already final; cancel treated as success", authAttemptId);
    }
  }

  private static AdminAuthenticationException attemptNotFound(Integer authAttemptId) {
    logger.warn("❌ Auth attempt not found for id: {}", authAttemptId);
    return new AdminAuthenticationException("Authentication failed");
  }

  /**
   * Verifies the waiter secret capability of a stored auth attempt (constant-time compare).
   *
   * @param authAttempt the stored authentication attempt
   * @param waiterSecret plaintext waiter secret from the login client
   * @return the auth attempt entity
   * @throws AdminAuthenticationException if the secret is missing or invalid
   */
  private AuthAttempt requireWaiterSecret(AuthAttempt authAttempt, String waiterSecret) {
    Integer authAttemptId = authAttempt.getAuthAttemptId();
    if (authAttempt.getWaiterSecretHash() == null
        || waiterSecret == null
        || waiterSecret.isBlank()) {
      logger.warn("❌ Missing waiter secret for authAttemptId: {}", authAttemptId);
      throw new AdminAuthenticationException("Authentication failed");
    }
    String incomingHash = SensitiveDataHasher.sha256Hex(waiterSecret.trim());
    if (incomingHash == null
        || !MessageDigest.isEqual(
            incomingHash.getBytes(StandardCharsets.UTF_8),
            authAttempt.getWaiterSecretHash().getBytes(StandardCharsets.UTF_8))) {
      logger.warn("❌ Invalid waiter secret for authAttemptId: {}", authAttemptId);
      throw new AdminAuthenticationException("Authentication failed");
    }
    logger.debug("✅ Waiter secret verified for authAttemptId: {}", authAttemptId);
    return authAttempt;
  }

  /**
   * Resolves username, admin id, and tenant id for audit logging for an auth attempt, when the
   * attempt exists and is linked to an administrator enrollment.
   *
   * @param authAttemptId the authentication attempt id
   * @return context if resolvable; empty if the attempt or admin link is missing
   */
  @Transactional(readOnly = true)
  public Optional<AdminAuthAuditContext> findAuditContextForAuthAttempt(Integer authAttemptId) {
    if (authAttemptId == null) {
      return Optional.empty();
    }
    return authAttemptRepository
        .findById(authAttemptId)
        .flatMap(attempt ->
            adminRepository
                .findByEnrollmentId(attempt.getEnrollmentId())
                .map(admin ->
                    new AdminAuthAuditContext(
                        admin.getUsername(),
                        admin.getAdminId(),
                        admin.getTenant() != null ? admin.getTenant().getTenantId() : null)));
  }

  /**
   * Returns the admin ID associated with an active bearer token for audit purposes.
   *
   * <p>Read-only lookup; does not update last-used or invalidate the token. Use before calling
   * {@link #logout(String)} when audit logging the logout event with adminId.
   *
   * @param bearerToken the bearer token
   * @return the admin ID, or null if token not found or inactive
   */
  @Transactional(readOnly = true)
  public Integer getAdminIdForToken(String bearerToken) {
    if (bearerToken == null || bearerToken.isBlank()) {
      return null;
    }
    String hash = SensitiveDataHasher.sha256Hex(bearerToken);
    if (hash == null) {
      return null;
    }
    return tokenRepository
        .findByBearerTokenHashAndActiveTrue(hash)
        .map(AdminToken::getAdmin)
        .map(EzkeyAdmin::getAdminId)
        .orElse(null);
  }

  /**
   * Logout administrator by invalidating token.
   *
   * <p>This method invalidates the bearer token, effectively logging out the administrator from the
   * system.
   *
   * @param bearerToken the bearer token to invalidate
   */
  @Transactional
  public void logout(String bearerToken) {
    try {
      String hash = SensitiveDataHasher.sha256Hex(bearerToken);
      if (hash == null) {
        return;
      }
      AdminToken token = tokenRepository.findByBearerTokenHashAndActiveTrue(hash).orElse(null);

      if (token != null) {
        token.setActive(false);
        tokenRepository.save(token);
      }
    } catch (Exception e) { // CHECKSTYLE IGNORE IllegalCatch
      // Best-effort logout: never fail the API surface; token TTL remains the backstop.
      logger.warn("Logout token invalidation failed", e);
    }
  }

  /**
   * Answers a login refused before MFA with the decoy (SEC-006, #1586 A).
   *
   * <p>Challenge and non-blocking logins get a pending response built by {@link #pendingResponse}
   * like a real one. A blocking login waits like an attempt nobody answers and ends with the same
   * exception as a real one.
   *
   * @param request the login request
   * @param decoyListener receives the internal reason before the client is answered
   * @param reason internal refusal reason, for the audit log only
   * @return the rest of the login, which the caller runs after its transaction has ended, like the
   *     real one: the listener (the refusal audit writes in its own transaction), the decoy id
   *     reserved in a short transaction, then the pending decoy response or the decoy wait
   */
  private Supplier<AdminLoginResponseDto> decoy(
      AdminLoginRequestDto request, Consumer<String> decoyListener, String reason) {
    return () -> {
      decoyListener.accept(reason);
      boolean challengeRequested = Boolean.TRUE.equals(request.challengeRequested());
      AdminLoginDecoy.Issued issued =
          inTransaction(() -> loginDecoy.issue(request.username(), challengeRequested));
      if (!challengeRequested && !Boolean.TRUE.equals(request.nonBlocking())) {
        throw decoyOutcomeException(loginDecoy.awaitUnanswered(issued));
      }
      return pendingResponse(
          issued.authAttemptId(),
          issued.challengeCode(),
          issued.expiresAt(),
          issued.waiterSecret());
    };
  }

  private static RuntimeException decoyOutcomeException(AdminLoginDecoy.Outcome outcome) {
    return switch (outcome) {
      case TIMED_OUT -> new AdminAuthenticationTimeoutException(TIMEOUT_MESSAGE);
      case EXPIRED -> new AdminAuthenticationExpiredException(EXPIRED_MESSAGE);
      case CHALLENGE_MISMATCH -> invalidChallengeCode();
    };
  }

  /** Wrong, missing or unexpected challenge code: one exception for real attempts and decoys. */
  private static AdminAuthenticationException invalidChallengeCode() {
    return new AdminAuthenticationException("Invalid challenge code - authentication failed");
  }

  /**
   * Pending passwordless response shared by real attempts and the decoy, so both carry the same
   * message template (#1586 A1).
   */
  private static AdminLoginResponseDto pendingResponse(
      Integer authAttemptId, Integer challengeCode, OffsetDateTime expiresAt, String waiterSecret) {
    String message =
        challengeCode != null
            ? "Challenge verification required. Enter code "
                + challengeCode
                + " on your device, then call /passwordless-wait."
            : NON_BLOCKING_PENDING_MESSAGE;
    return AdminLoginResponseDto.pendingPasswordless(
        authAttemptId, challengeCode, null, null, message, expiresAt, waiterSecret);
  }

  /**
   * Revalidates the administrator, its enrollment and, for non-global administrators, its tenant
   * from the database immediately before a session is issued.
   *
   * <p>Runs in the short issuance transaction that follows the wait (#1603). The administrator
   * resolved before the wait is detached; this re-reads it, then each row with {@link
   * EntityManager#refresh(Object, LockModeType)} under {@code PESSIMISTIC_WRITE}, which loads the
   * committed state even when a persistence context outlived the wait, and holds the lock until the
   * session is written. (Before #1603 the entities loaded at login stayed cached through the wait,
   * and a {@code @Version} mismatch on the tenant surfaced as a 409.)
   *
   * <p><b>Lock order:</b> administrator, then enrollment, then tenant; token rows are written only
   * after this method returns (rotation, then the new session). {@link
   * TenantService#deactivateTenant} flushes its tenant update before it sweeps the token rows of
   * that tenant, and never locks an administrator or an enrollment row. Both paths therefore take
   * the tenant row before any token row: they serialise on the tenant and cannot form a cycle, and
   * a session issued first is revoked by the sweep that follows. Proven by {@code
   * AdminAuthServiceSessionIssuancePostgresTest} (C4). — Coordination
   *
   * @param admin the administrator resolved at login
   * @return the refreshed, locked administrator
   * @throws AdminSessionIssuanceRefusedException (HTTP 401, generic) when any link is no longer
   *     operational; the reason is for the audit log only
   */
  private EzkeyAdmin requireCurrentlyOperationalAdmin(EzkeyAdmin admin) {
    EzkeyAdmin current =
        adminRepository
            .findById(admin.getAdminId())
            .orElseThrow(() -> refused(Reason.ADMIN_NOT_OPERATIONAL));
    refreshForUpdate(current, Reason.ADMIN_NOT_OPERATIONAL);
    Enrollment enrollment = current.getEnrollment();
    if (enrollment == null) {
      throw refused(Reason.ENROLLMENT_NOT_OPERATIONAL);
    }
    refreshForUpdate(enrollment, Reason.ENROLLMENT_NOT_OPERATIONAL);
    boolean globalAdmin = current.getAdminType() == EzkeyAdmin.AdminType.GLOBAL_ADMIN;
    if (!globalAdmin) {
      Tenant tenant = current.getTenant();
      if (tenant == null) {
        throw refused(Reason.TENANT_NOT_OPERATIONAL);
      }
      refreshForUpdate(tenant, Reason.TENANT_NOT_OPERATIONAL);
      if (!eligibilityService.isTenantOperational(tenant)) {
        throw refused(Reason.TENANT_NOT_OPERATIONAL);
      }
    }
    if (!eligibilityService.isEnrollmentOperational(enrollment)) {
      throw refused(Reason.ENROLLMENT_NOT_OPERATIONAL);
    }
    if (!eligibilityService.isAdminOperational(current)) {
      throw refused(Reason.ADMIN_NOT_OPERATIONAL);
    }
    return current;
  }

  private void refreshForUpdate(Object entity, Reason reasonIfGone) {
    try {
      entityManager.refresh(entity, LockModeType.PESSIMISTIC_WRITE);
    } catch (EntityNotFoundException ex) {
      throw refused(reasonIfGone);
    }
  }

  private static AdminSessionIssuanceRefusedException refused(Reason reason) {
    logger.warn("❌ Session issuance refused after database revalidation: {}", reason);
    return new AdminSessionIssuanceRefusedException(reason);
  }
}
