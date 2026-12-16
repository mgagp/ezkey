/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Service: EnrollmentVerifyService
 * Description: Specialized service for handling enrollment verification operations.
 */

package org.ezkey.enrollment.service;

import jakarta.persistence.EntityManager;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import org.ezkey.enrollment.domain.DeviceKeyAlgorithm;
import org.ezkey.enrollment.domain.EnrollmentStatus;
import org.ezkey.enrollment.domain.EnrollmentVerifyRequest;
import org.ezkey.enrollment.domain.EnrollmentVerifyResponse;
import org.ezkey.enrollment.domain.entity.Enrollment;
import org.ezkey.enrollment.domain.repository.EnrollmentRepository;
import org.ezkey.exception.auth.EnrollmentVerifyFailedException;
import org.ezkey.exception.auth.EnrollmentVerifyStateConflictException;
import org.ezkey.integration.domain.repository.EzkeyAdminRepository;
import org.ezkey.security.SensitiveDataHasher;
import org.ezkey.service.EntityEligibilityService;
import org.ezkey.signature.SignatureService;
import org.ezkey.util.LogSanitizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Specialized service for handling enrollment verification operations.
 *
 * <p>This service manages the enrollment verification process where a mobile device completes the
 * enrollment by providing cryptographic proof of device ownership. It implements comprehensive
 * security validation to prevent replay attacks and ensure enrollment integrity.
 *
 * <p><b>Security Features:</b>
 *
 * <ul>
 *   <li><b>Proof before mutation (#1024):</b> No invalidation, expiry write, or other state change
 *       until the signature verifies over the server-built payload. Security rests on the stored
 *       proof token (encrypted at rest). The device public key is still supplied in the request and
 *       is the verification key; it is not the secret and cannot forge that payload.
 *   <li><b>Device Key Uniqueness:</b> Prevents replay attacks using same public key, after proof
 *   <li><b>Challenge Verification:</b> One-shot challenge check after proof
 *   <li><b>State Consistency:</b> Ensures enrollment state integrity
 *   <li><b>Atomic Operations:</b> Uses row-level locking for thread safety
 * </ul>
 *
 * <p><b>Transaction Management:</b> This service uses Spring's declarative transaction management
 * to ensure data consistency during the enrollment verification process.
 *
 * <p><b>Project:</b> Ezkey - Open Source Cryptographic MFA Platform
 *
 * <p><b>License:</b> MIT
 *
 * @author Ezkey contributors
 * @since 2025
 * @see EnrollmentVerifyRequest
 * @see EnrollmentVerifyResponse
 * @see Enrollment
 * @see SignatureService
 */
@Service
@Transactional
public class EnrollmentVerifyService {

  private static final Logger logger = LoggerFactory.getLogger(EnrollmentVerifyService.class);

  /**
   * Single refusal before the caller has proved the stored enrollment proof token. The same text
   * covers a missing row, a non-{@code BOUND} row, and a signature that does not verify over the
   * server-built payload, so sequential ids do not distinguish those cases (#1024).
   */
  private static final String PRE_PROOF_REFUSAL = "Enrollment verification failed";

  private final EnrollmentRepository enrollmentRepository;
  private final EntityManager entityManager;
  private final EzkeyAdminRepository ezkeyAdminRepository;
  private final EntityEligibilityService eligibilityService;
  private final SignatureService signatureService;
  private final EnrollmentTxHelper enrollmentTxHelper;

  /**
   * Constructs the verify service with required dependencies.
   *
   * @param enrollmentRepository the JPA repository for enrollment operations
   * @param entityManager the persistence context used to refresh the locked enrollment
   * @param ezkeyAdminRepository the admin repository for admin-linked enrollment checks
   * @param eligibilityService centralized eligibility checks for admin-linked enrollments
   * @param signatureService the signature service for cryptographic operations
   * @param enrollmentTxHelper the transactional helper for marking expired and emitting audit in a
   *     separate transaction
   */
  public EnrollmentVerifyService(
      EnrollmentRepository enrollmentRepository,
      EntityManager entityManager,
      EzkeyAdminRepository ezkeyAdminRepository,
      EntityEligibilityService eligibilityService,
      SignatureService signatureService,
      EnrollmentTxHelper enrollmentTxHelper) {
    this.enrollmentRepository = enrollmentRepository;
    this.entityManager = entityManager;
    this.ezkeyAdminRepository = ezkeyAdminRepository;
    this.eligibilityService = eligibilityService;
    this.signatureService = signatureService;
    this.enrollmentTxHelper = enrollmentTxHelper;
  }

  /**
   * Verifies an enrollment with comprehensive security validation.
   *
   * <p>This method handles the enrollment confirmation process with multiple layers of security
   * validation including signature verification, device public key uniqueness validation, and
   * challenge verification. It implements the same security principles as AuthAttemptService to
   * prevent replay attacks and ensure enrollment integrity.
   *
   * <p>State changes (invalidation, expiry persistence) run only after signature verification. A
   * caller who does not know the stored proof token cannot produce a signature over the
   * server-built payload, including with a keypair they generated for this request (#1024, same
   * ordering as #912 on respond).
   *
   * @param request the verify request containing device keys and signatures
   * @return the verify response confirming successful enrollment
   * @throws EnrollmentVerifyFailedException if a check fails after proof (uniqueness, challenge, or
   *     expiry)
   * @throws EnrollmentVerifyStateConflictException if the request is refused before proof, or the
   *     enrollment state conflicts after proof
   */
  public EnrollmentVerifyResponse verify(EnrollmentVerifyRequest request) {
    logger.info(
        "Starting enrollment verify process for enrollment ID: {}", request.getEnrollmentId());

    // Step 1: Read-only. Non-BOUND and unknown ids do not mutate (#1024).
    Enrollment enrollment = validateEnrollmentState(request);
    // Refresh updates the managed instance in place. Keep the values used to validate the proof.
    String proofToken = enrollment.getEnrollmentProofToken();
    Integer challenge = enrollment.getEnrollmentChallenge();

    // Step 1b: Fail closed on a missing or unknown device key algorithm (#1165). Read-only.
    DeviceKeyAlgorithm algorithm = resolveDeviceKeyAlgorithm(request);

    // Step 2: Proof of the stored proof token. Failure does not mutate.
    validateSignature(request, enrollment, algorithm);

    // Steps below may change enrollment state. They run only after proof.
    validateAdminLinkedEnrollmentEligibility(enrollment);
    rejectIfPendingExpired(enrollment);

    // Step 3: Validate device public key uniqueness
    validateDeviceKeyUniqueness(request);

    // Step 4: Validate challenge response
    validateChallengeResponse(request, enrollment);

    // Step 5: Acquire lock and final validation
    Enrollment lockedEnrollment =
        acquireLockAndValidate(request.getEnrollmentId(), proofToken, challenge);

    // Step 6: Validate uniqueness - check for existing VERIFIED enrollment
    validateUniqueness(lockedEnrollment);

    // Step 7: Mark as verified and activate
    markAsVerified(lockedEnrollment, request, algorithm);

    // Step 8: Build and return response
    return buildVerifyResponse(lockedEnrollment);
  }

  /**
   * Validates the enrollment state and ensures it's ready for verification.
   *
   * <p>This method performs read-only pre-checks. It does not invalidate, expire, or otherwise
   * write the row: those transitions wait until the signature proves the stored proof token
   * (#1024).
   *
   * @param request the verify request
   * @return the validated enrollment, present and {@code BOUND}
   * @throws EnrollmentVerifyStateConflictException if enrollment is not found or not BOUND
   * @throws EnrollmentVerifyFailedException if the enrollment ID is missing
   */
  private Enrollment validateEnrollmentState(EnrollmentVerifyRequest request) {
    logger.debug(
        "Step 1: Performing read-only pre-checks for enrollment ID: {}", request.getEnrollmentId());

    if (request.getEnrollmentId() == null) {
      logger.warn("Validation failed: enrollment ID is missing");
      throw new EnrollmentVerifyFailedException("Enrollment verification failed");
    }

    Enrollment enrollment =
        enrollmentRepository
            .findById(request.getEnrollmentId())
            .orElseThrow(() -> {
              logger.warn(
                  "Validation failed: Enrollment not found for ID: {}", request.getEnrollmentId());
              return new EnrollmentVerifyStateConflictException(PRE_PROOF_REFUSAL);
            });

    logger.debug(
        "Enrollment found: ID={}, Status={}", enrollment.getEnrollmentId(), enrollment.getStatus());

    if (enrollment.getStatus() != EnrollmentStatus.BOUND) {
      logger.warn(
          "Validation failed before proof: enrollment not BOUND - ID: {}, Status: {}",
          enrollment.getEnrollmentId(),
          enrollment.getStatus());
      throw new EnrollmentVerifyStateConflictException(PRE_PROOF_REFUSAL);
    }

    logger.debug("Enrollment status validation passed: Status is BOUND");
    return enrollment;
  }

  /**
   * Persists {@code EXPIRED} when a proven verify finds a pending invitation past {@code
   * expiresAt}.
   *
   * <p>Called only after signature verification. An unproven request must not flip the row (#1024).
   *
   * @param enrollment the BOUND enrollment already proven by signature
   * @throws EnrollmentVerifyFailedException if the invitation has expired
   */
  private void rejectIfPendingExpired(Enrollment enrollment) {
    OffsetDateTime now = OffsetDateTime.now();
    if (!enrollment.isExpired(now)) {
      return;
    }
    logger.warn(
        "Validation failed: Enrollment invitation expired - ID: {}, expiresAt: {}",
        enrollment.getEnrollmentId(),
        enrollment.getExpiresAt());
    try {
      enrollmentTxHelper.markExpiredAndEmitAudit(
          enrollment.getEnrollmentId(),
          enrollment.getIntegrationId(),
          enrollment.getExpiresAt(),
          "enrollment_expired_verify_rejected");
    } catch (DataAccessException | IllegalArgumentException | IllegalStateException e) {
      logger.warn(
          "Failed to mark enrollment {} as EXPIRED and emit audit (client will still get 400): {}",
          enrollment.getEnrollmentId(),
          e.getMessage());
    }
    throw new EnrollmentVerifyFailedException("Enrollment invitation has expired");
  }

  private void validateAdminLinkedEnrollmentEligibility(Enrollment enrollment) {
    ezkeyAdminRepository
        .findByEnrollmentId(enrollment.getEnrollmentId())
        .ifPresent(admin -> {
          String ineligibilityReason =
              eligibilityService.adminLinkedEnrollmentIneligibilityReason(admin);
          if (ineligibilityReason != null) {
            logger.warn(
                "Validation failed: Admin-linked enrollment is not eligible for verify -"
                    + " enrollmentId: {}, adminId: {}, lifecycleStatus: {}, active: {},"
                    + " reason: {}",
                enrollment.getEnrollmentId(),
                admin.getAdminId(),
                admin.getLifecycleStatus(),
                admin.getActive(),
                ineligibilityReason);
            throw new EnrollmentVerifyFailedException(
                "Enrollment verification failed: " + ineligibilityReason);
          }
        });
  }

  /**
   * Parses the requested device key algorithm. A missing or unsupported token is a validation
   * failure (HTTP 400) before any proof or mutation: the value is not secret, so the refusal can be
   * specific (#1165, fail closed, no default).
   */
  private DeviceKeyAlgorithm resolveDeviceKeyAlgorithm(EnrollmentVerifyRequest request) {
    return DeviceKeyAlgorithm.fromWire(request.getDeviceKeyAlgorithm())
        .orElseThrow(() -> {
          logger.warn(
              "Validation failed: missing or unsupported device key algorithm for enrollment ID:"
                  + " {}",
              request.getEnrollmentId());
          return new EnrollmentVerifyFailedException(
              "Unsupported or missing deviceKeyAlgorithm; supported: ec-p256");
        });
  }

  /**
   * Validates the device signature for the enrollment.
   *
   * <p>This method ensures that the device signature is valid and corresponds to the enrollment
   * proof token.
   *
   * <p>The verification key is {@code request.devicePublicKey} because this call is where the
   * device introduces that key (bind does not store it). The key is not proof of possession by
   * itself. {@code signedPayload} is built here from the stored proof token, so a keypair the
   * caller generated can produce a verifying signature only when they already know that token. A
   * signature that is valid under the supplied key for any other payload is rejected, and the
   * enrollment is left unchanged (#1024).
   *
   * @param request the verify request containing device signature
   * @param enrollment the enrollment containing proof token
   * @param algorithm the validated device key algorithm (signed inside the payload)
   * @throws EnrollmentVerifyStateConflictException if the signature does not prove the stored token
   */
  private void validateSignature(
      EnrollmentVerifyRequest request, Enrollment enrollment, DeviceKeyAlgorithm algorithm) {
    logger.debug("Step 2: Validating signature for enrollment ID: {}", request.getEnrollmentId());

    String signedPayload =
        EnrollmentSignaturePayload.buildVerifyDevicePayload(
            enrollment.getEnrollmentProofToken(),
            request.getEnrollmentId(),
            request.getChallengeResponse(),
            request.getDevicePublicKey(),
            algorithm.wireValue());
    boolean valid =
        signatureService.validateDeviceSignature(
            algorithm,
            signedPayload,
            request.getEnrollmentProofTokenSigned(),
            request.getDevicePublicKey());

    if (!valid) {
      logger.warn(
          "Validation failed before proof: device signature does not match the stored proof token"
              + " for enrollment ID: {}",
          request.getEnrollmentId());
      throw new EnrollmentVerifyStateConflictException(PRE_PROOF_REFUSAL);
    }

    logger.debug("Signature validation passed for enrollment ID: {}", request.getEnrollmentId());
  }

  /**
   * Validates the device public key uniqueness to prevent replay attacks.
   *
   * <p>This method ensures that the device public key has not been used for any other verified
   * enrollment to prevent enrollment hijacking. Uses SHA-256 hash for validation to ensure
   * uniqueness independent of encryption format.
   *
   * @param request the verify request containing device public key
   * @throws EnrollmentVerifyFailedException if device public key is already used
   */
  private void validateDeviceKeyUniqueness(EnrollmentVerifyRequest request) {
    logger.debug(
        "Step 3: Validating device public key uniqueness for enrollment ID: {}",
        request.getEnrollmentId());

    // Calculate hash of device public key for uniqueness validation
    String devicePublicKeyHash = SensitiveDataHasher.sha256Hex(request.getDevicePublicKey());

    if (enrollmentRepository.existsByDevicePublicKeyHash(devicePublicKeyHash)) {
      logger.warn(
          "Validation failed: Device public key already used for verified enrollment - ID: {},"
              + " DevicePublicKeyHash: {}",
          request.getEnrollmentId(),
          devicePublicKeyHash);
      enrollmentTxHelper.markInvalidAndClear(request.getEnrollmentId());
      throw new EnrollmentVerifyFailedException("Enrollment verification failed");
    }

    logger.debug(
        "Device public key uniqueness validation passed for enrollment ID: {}",
        request.getEnrollmentId());
  }

  /**
   * Validates the challenge response for the enrollment.
   *
   * <p>This method ensures that the challenge response matches the expected value to complete the
   * enrollment verification process.
   *
   * @param request the verify request containing challenge response
   * @param enrollment the enrollment containing expected challenge
   * @throws EnrollmentVerifyFailedException if challenge response is invalid
   */
  private void validateChallengeResponse(EnrollmentVerifyRequest request, Enrollment enrollment) {
    logger.debug(
        "Step 4: Validating challenge response for enrollment ID: {}", request.getEnrollmentId());

    if (!request.getChallengeResponse().equals(enrollment.getEnrollmentChallenge())) {
      logger.warn(
          "Validation failed: Invalid challenge response for enrollment ID: {}",
          request.getEnrollmentId());
      enrollmentTxHelper.markInvalidAndClear(request.getEnrollmentId());
      throw new EnrollmentVerifyFailedException("Invalid challenge response");
    }

    logger.debug(
        "Challenge response validation passed for enrollment ID: {}", request.getEnrollmentId());
  }

  /**
   * Acquires a lock on the enrollment and performs final validation.
   *
   * <p>This method implements the read-once guarantee by atomically locking and validating the
   * enrollment state.
   *
   * @param enrollmentId the enrollment checked before locking
   * @param proofToken the token used to validate the signature
   * @param challenge the challenge checked before locking
   * @return the locked enrollment
   * @throws EnrollmentVerifyStateConflictException if enrollment is not found or in invalid state
   */
  private Enrollment acquireLockAndValidate(
      Integer enrollmentId, String proofToken, Integer challenge) {
    logger.debug("Step 5: Acquiring lock for enrollment ID: {}", enrollmentId);

    Enrollment enrollment = enrollmentRepository.findAndLockBoundById(enrollmentId).orElse(null);

    if (enrollment == null) {
      logger.warn(
          "Validation failed: Enrollment not found or already verified after lock acquisition for"
              + " ID: {}",
          enrollmentId);
      throw new EnrollmentVerifyStateConflictException("Enrollment already verified");
    }

    // The native lock query can return the managed instance already loaded above.
    entityManager.refresh(enrollment);

    logger.debug("Lock acquired successfully for enrollment ID: {}", enrollment.getEnrollmentId());

    if (enrollment.getStatus() != EnrollmentStatus.BOUND) {
      String message = resolveNotBoundMessage(enrollment.getStatus());
      logger.warn(
          "Validation failed: Enrollment not in BOUND state after lock - ID: {}, Status: {}",
          enrollment.getEnrollmentId(),
          enrollment.getStatus());
      throw new EnrollmentVerifyStateConflictException(message);
    }

    logger.debug("Post-lock status validation passed: Status is BOUND");

    // Guard against state changes between snapshot and lock
    logger.debug(
        "Step 6: Validating state consistency between snapshot and locked enrollment for ID: {}",
        enrollmentId);
    if (!Objects.equals(proofToken, enrollment.getEnrollmentProofToken())
        || !Objects.equals(challenge, enrollment.getEnrollmentChallenge())) {
      logger.warn(
          "Validation failed: Enrollment state changed between snapshot and lock - ID: {}",
          enrollmentId);
      throw new EnrollmentVerifyStateConflictException("Enrollment state changed");
    }

    if (enrollment.isExpired(OffsetDateTime.now())) {
      throw new EnrollmentVerifyFailedException("Enrollment invitation has expired");
    }

    logger.debug("State consistency validation passed for enrollment ID: {}", enrollmentId);
    return enrollment;
  }

  /**
   * Validates that no other VERIFIED enrollment exists with the same integration and name.
   *
   * <p>This method ensures uniqueness constraint at the application level before database
   * constraint violations occur. A duplicate VERIFIED name tells the operator to revoke that
   * enrollment (or choose another name) and create a new invitation (#1788). The administrator
   * recovery path is unchanged and lives in {@code AdminProvisioningService}.
   *
   * @param enrollment the enrollment being verified
   * @throws EnrollmentVerifyStateConflictException if a VERIFIED enrollment already exists with the
   *     same integration and name
   */
  private void validateUniqueness(Enrollment enrollment) {
    logger.debug(
        "Step 6: Validating uniqueness for enrollment ID: {}", enrollment.getEnrollmentId());

    // Check for existing VERIFIED enrollments with same integration and name
    List<Enrollment> existingVerifiedEnrollments =
        enrollmentRepository.findByIntegrationIdAndEnrollmentNameAndStatusAndEnrollmentIdNot(
            enrollment.getIntegrationId(),
            enrollment.getEnrollmentName(),
            EnrollmentStatus.VERIFIED,
            enrollment.getEnrollmentId());

    if (!existingVerifiedEnrollments.isEmpty()) {
      Enrollment existing = existingVerifiedEnrollments.get(0);
      logger.warn(
          "Enrollment verification rejected: VERIFIED enrollment {} (ID: {}) already exists for"
              + " integration {} and name '{}'. An administrator must revoke it or choose another"
              + " name, then create a new invitation.",
          LogSanitizer.sanitizeForLog(existing.getEnrollmentName()),
          existing.getEnrollmentId(),
          enrollment.getIntegrationId(),
          LogSanitizer.sanitizeForLog(enrollment.getEnrollmentName()));
      throw new EnrollmentVerifyStateConflictException(
          "A verified enrollment with the same name already exists for this integration. This"
              + " invitation cannot be completed: an administrator must revoke the existing"
              + " enrollment (or choose another name), then create a new invitation.");
    }

    logger.debug(
        "Uniqueness validation passed for enrollment ID: {}", enrollment.getEnrollmentId());
  }

  /**
   * Marks the enrollment as verified and activates it.
   *
   * <p>This method updates the enrollment status to VERIFIED and sets it as active, completing the
   * enrollment process. Also calculates and stores the SHA-256 hash of the device public key for
   * uniqueness validation.
   *
   * @param enrollment the enrollment to mark as verified
   * @param request the verify request containing device public key
   * @param algorithm the device key algorithm validated and signed at verify (same value)
   */
  private void markAsVerified(
      Enrollment enrollment, EnrollmentVerifyRequest request, DeviceKeyAlgorithm algorithm) {
    logger.info("Step 7: Marking enrollment as VERIFIED - ID: {}", enrollment.getEnrollmentId());

    enrollment.setStatus(EnrollmentStatus.VERIFIED);
    enrollment.setActive(true);
    enrollment.setVerifiedAt(OffsetDateTime.now());
    enrollment.setDevicePublicKey(request.getDevicePublicKey());
    enrollment.setDeviceKeyAlgorithm(algorithm);

    // Calculate and store SHA-256 hash of device public key for uniqueness
    // validation
    String devicePublicKeyHash = SensitiveDataHasher.sha256Hex(request.getDevicePublicKey());
    enrollment.setDevicePublicKeyHash(devicePublicKeyHash);
    enrollment.setDevicePrivateKeyStorageTier(request.getDevicePrivateKeyStorageTier());

    enrollmentRepository.saveAndFlush(enrollment);

    logger.info(
        "Enrollment successfully verified - ID: {}, Status: VERIFIED, Active: true,"
            + " DevicePublicKeyHash: {}",
        enrollment.getEnrollmentId(),
        devicePublicKeyHash);
  }

  /**
   * Resolves the user-facing error message when enrollment is not in BOUND state.
   *
   * <p>Differentiates between CREATED (never bound), INVALID (invalidated by failed verification),
   * REVOKED, and EXPIRED so the client receives an accurate message.
   *
   * @param status the current enrollment status
   * @return the appropriate error message for the status
   */
  private static String resolveNotBoundMessage(EnrollmentStatus status) {
    return switch (status) {
      case CREATED -> "Enrollment must be bound before verification";
      case INVALID ->
          "Enrollment verification failed. The enrollment was invalidated due to a previous failed"
              + " verification attempt.";
      case REVOKED -> "Enrollment has been revoked and cannot be verified.";
      case EXPIRED -> "Enrollment invitation has expired.";
      default -> "Enrollment is not available for verification";
    };
  }

  /**
   * Builds the verification response.
   *
   * <p>This method creates a response confirming that the enrollment has been successfully verified
   * and activated.
   *
   * @return the verification response
   */
  private EnrollmentVerifyResponse buildVerifyResponse(Enrollment enrollment) {
    logger.debug("Step 8: Building verify response");

    String message = EnrollmentSignaturePayload.defaultVerifySuccessMessage();
    String resultPayload =
        EnrollmentSignaturePayload.buildVerifyResultPayload(
            enrollment.getEnrollmentProofToken(),
            enrollment.getEnrollmentId(),
            EnrollmentSignaturePayload.EnrollmentVerificationOutcome.VERIFIED,
            message);
    String resultSignature =
        signatureService.signIntegrationPayload(
            resultPayload, enrollment.getIntegrationPrivateKey());
    String normalizedIntegrationPublicKey =
        signatureService.normalizeIntegrationPublicKeyToBase64(
            enrollment.getIntegrationPublicKey());
    if (!signatureService.verifyIntegrationSignature(
        resultPayload, resultSignature, normalizedIntegrationPublicKey)) {
      logger.error(
          "Verify response integration signature self-verification failed for enrollment ID: {}",
          enrollment.getEnrollmentId());
    }

    EnrollmentVerifyResponse response = new EnrollmentVerifyResponse();
    response.setActive(true);
    response.setEnrollmentVerifyMessage(message);
    response.setEnrollmentVerifyPayloadSignedByIntegration(resultSignature);

    logger.info("Enrollment verify process completed successfully");
    return response;
  }
}
