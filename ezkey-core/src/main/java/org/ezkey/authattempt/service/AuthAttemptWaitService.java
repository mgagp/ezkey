/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Service: AuthAttemptWaitService
 * Description: Specialized service for handling authentication wait operations.
 */

package org.ezkey.authattempt.service;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.ezkey.authattempt.domain.AuthAttemptStatus;
import org.ezkey.authattempt.domain.AuthAttemptWaitRequest;
import org.ezkey.authattempt.domain.AuthAttemptWaitResponse;
import org.ezkey.authattempt.domain.entity.AuthAttempt;
import org.ezkey.authattempt.domain.repository.AuthAttemptRepository;
import org.ezkey.exception.ResourceNotFoundException;
import org.ezkey.exception.auth.AuthAttemptWaitValidationException;
import org.ezkey.util.Sleeper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Specialized service for handling authentication wait operations and polling.
 *
 * <p>This service manages the synchronous polling mechanism for web applications awaiting
 * authentication responses from mobile devices. It implements efficient polling with configurable
 * timeouts and prevents long-running transactions.
 *
 * <p><b>Key Features:</b>
 *
 * <ul>
 *   <li><b>Configurable Timeouts:</b> Customizable timeout and polling intervals
 *   <li><b>Efficient Polling:</b> Short-lived transactions to prevent resource exhaustion
 *   <li><b>Status Calculation:</b> Intelligent status determination based on attempt state
 *   <li><b>Supersession Detection:</b> Handles newer authentication attempts appropriately
 *   <li><b>Expiration Handling:</b> Proper handling of expired authentication attempts
 * </ul>
 *
 * <p><b>Transaction Management:</b> No transaction surrounds the wait. Each poll reads the attempt
 * in its own short read-only transaction, which returns its connection to the pool before the
 * pause; the pause runs with no transaction, no synchronization and no bound {@code EntityManager}.
 * The class-level {@code NOT_SUPPORTED} used before did not achieve that: it opened a
 * synchronization scope in which the shared {@code EntityManager} stayed bound, and Hibernate's
 * {@code DELAYED_ACQUISITION_AND_HOLD} kept its connection for the whole wait (#1603). The caller
 * must not call it inside a transaction or under open-in-view, which would hold a connection again
 * ({@code docs/SECURITY_POSTURE.md} § Waits and database connections).
 *
 * <p><b>Performance Considerations:</b>
 *
 * <ul>
 *   <li><b>Short Transactions:</b> Each poll uses a brief read-only transaction
 *   <li><b>Efficient Queries:</b> Optimized database queries for status checking
 *   <li><b>Resource Management:</b> Proper cleanup and timeout handling
 * </ul>
 *
 * <p><b>Project:</b> Ezkey - Open Source Cryptographic MFA Platform
 *
 * <p><b>License:</b> MIT
 *
 * @author Ezkey contributors
 * @since 2025
 * @see AuthAttemptWaitRequest
 * @see AuthAttemptWaitResponse
 * @see AuthAttempt
 * @see AuthAttemptStatus
 */
@Service
public class AuthAttemptWaitService {

  private static final Logger logger = LoggerFactory.getLogger(AuthAttemptWaitService.class);

  private final AuthAttemptRepository authAttemptRepository;
  private final Clock clock;
  private final Sleeper sleeper;
  private final TransactionTemplate pollTransaction;

  /**
   * Constructs the wait service with required dependencies.
   *
   * @param authAttemptRepository the JPA repository for authentication attempts
   * @param clock time source for deadlines and expiry checks
   * @param sleeper pause between polls
   * @param transactionManager opens the short read-only transaction of each poll
   */
  public AuthAttemptWaitService(
      AuthAttemptRepository authAttemptRepository,
      Clock clock,
      Sleeper sleeper,
      PlatformTransactionManager transactionManager) {
    this.authAttemptRepository = authAttemptRepository;
    this.clock = clock;
    this.sleeper = sleeper;
    this.pollTransaction = new TransactionTemplate(transactionManager);
    this.pollTransaction.setReadOnly(true);
  }

  /**
   * One poll: the attempt and the newer attempt that supersedes it, if any.
   *
   * @param attempt the attempt as committed at this poll
   * @param newerAttempt a newer attempt for the same enrollment, or null
   */
  private record Poll(AuthAttempt attempt, AuthAttempt newerAttempt) {}

  /**
   * Waits for authentication response completion with configurable timeout and polling.
   *
   * <p>This method implements efficient polling without holding long-running transactions. It
   * checks the authentication attempt status at regular intervals until completion, timeout, or
   * supersession occurs.
   *
   * @param authAttemptId the ID of the authentication attempt to wait for
   * @param request the wait request containing timeout and polling configuration
   * @return the wait response with final status and metadata
   * @throws ResourceNotFoundException if the authentication attempt is not found
   * @throws AuthAttemptWaitValidationException if the wait request parameters are invalid
   */
  public AuthAttemptWaitResponse waitForResponse(
      Integer authAttemptId, AuthAttemptWaitRequest request) {
    logger.debug(
        "Starting wait operation for auth attempt {} with timeout={}s, polling={}s",
        authAttemptId,
        request.getTimeout(),
        request.getPolling());

    // Validate request parameters
    validateWaitRequest(request);

    long startTime = clock.millis();
    long deadline = startTime + (request.getTimeout() * 1000L);
    int pollCount = 0;

    while (true) {
      Poll poll = pollTransaction.execute(_ -> poll(authAttemptId));
      AuthAttempt authAttempt = poll.attempt();

      // Check for supersession
      if (poll.newerAttempt() != null) {
        int waitDuration = (int) ((clock.millis() - startTime) / 1000);
        logger.info(
            "Auth attempt {} superseded by newer attempt {} for enrollment {} during wait"
                + " operation",
            authAttemptId,
            poll.newerAttempt().getAuthAttemptId(),
            authAttempt.getEnrollmentId());
        return buildWaitResponse(authAttempt, "EXPIRED", false, waitDuration);
      }

      // Check if completed
      if (isAttemptCompleted(authAttempt)) {
        int waitDuration = (int) ((clock.millis() - startTime) / 1000);
        logger.info(
            "Auth attempt {} completed with status {} after {}s ({} polls)",
            authAttemptId,
            authAttempt.getAuthAttemptStatus(),
            waitDuration,
            pollCount);
        return buildWaitResponse(authAttempt, false, waitDuration);
      }

      // Check if status is already EXPIRED (e.g., from cancel operation)
      if (authAttempt.getAuthAttemptStatus() == AuthAttemptStatus.EXPIRED) {
        int waitDuration = (int) ((clock.millis() - startTime) / 1000);
        logger.info(
            "Auth attempt {} cancelled/expired with status EXPIRED after {}s ({} polls)",
            authAttemptId,
            waitDuration,
            pollCount);
        return buildWaitResponse(authAttempt, "EXPIRED", false, waitDuration);
      }

      // Check if expired (only for non-final statuses - final statuses are handled
      // above)
      // This ensures that REJECTED/ACCEPTED/INVALID statuses are not overridden by
      // expiration
      if (isAttemptExpired(authAttempt)) {
        int waitDuration = (int) ((clock.millis() - startTime) / 1000);
        logger.info(
            "Auth attempt {} expired during wait at {}", authAttemptId, authAttempt.getExpiresAt());
        return buildWaitResponse(authAttempt, "EXPIRED", false, waitDuration);
      }

      // Check timeout
      long nowMs = clock.millis();
      if (nowMs >= deadline) {
        int waitDuration = (int) ((nowMs - startTime) / 1000);
        logger.info(
            "Auth attempt {} timed out after {}s ({} polls)",
            authAttemptId,
            waitDuration,
            pollCount);
        return buildWaitResponse(authAttempt, true, waitDuration);
      }

      // Polls on fixed ticks; the last pause ends at the expiry, whatever the queries cost (#1586
      // R9)
      long pause =
          WaitPacing.pauseMillis(
              startTime,
              request.getPolling() * 1000L,
              clock.millis(),
              WaitPacing.stopAt(deadline, authAttempt.getExpiresAt()));
      try {
        if (pause > 0) {
          sleeper.sleep(pause);
        }
      } catch (InterruptedException ie) {
        Thread.currentThread().interrupt();
        logger.warn("Wait operation for auth attempt {} was interrupted", authAttemptId);
        throw new RuntimeException("Wait operation interrupted", ie);
      }

      pollCount++;
      if (pollCount % 10 == 0) {
        logger.debug("Auth attempt {} still pending after {} polls", authAttemptId, pollCount);
      }
    }
  }

  /**
   * Reads the attempt and its possible successor; runs inside the poll transaction.
   *
   * @param authAttemptId the ID of the authentication attempt
   * @return the poll result
   * @throws ResourceNotFoundException if the authentication attempt is not found
   */
  private Poll poll(Integer authAttemptId) {
    AuthAttempt authAttempt =
        authAttemptRepository
            .findById(authAttemptId)
            .orElseThrow(
                () -> new ResourceNotFoundException("Authorization attempt", authAttemptId));
    Optional<AuthAttempt> newerAttempt =
        authAttemptRepository.findNewerAttemptByEnrollmentId(
            authAttempt.getEnrollmentId(), authAttempt.getCreatedAt());
    return new Poll(authAttempt, newerAttempt.orElse(null));
  }

  /**
   * Validates the wait request parameters.
   *
   * <p>Ensures that timeout and polling parameters are within acceptable ranges and that polling is
   * not greater than timeout.
   *
   * @param request the wait request to validate
   * @throws AuthAttemptWaitValidationException if parameters are invalid
   */
  private void validateWaitRequest(AuthAttemptWaitRequest request) {
    if (request.getTimeout() == null || request.getTimeout() <= 0 || request.getTimeout() > 300) {
      throw new AuthAttemptWaitValidationException("Timeout must be between 1 and 300 seconds");
    }
    if (request.getPolling() == null || request.getPolling() <= 0 || request.getPolling() > 60) {
      throw new AuthAttemptWaitValidationException("Polling must be between 1 and 60 seconds");
    }
    if (request.getPolling() > request.getTimeout()) {
      throw new AuthAttemptWaitValidationException(
          "Polling interval cannot be greater than timeout");
    }
  }

  /**
   * Checks if the authentication attempt is in a completed state.
   *
   * @param authAttempt the authentication attempt to check
   * @return true if the attempt is completed (ACCEPTED, REJECTED, or INVALID)
   */
  private boolean isAttemptCompleted(AuthAttempt authAttempt) {
    return authAttempt.getAuthAttemptStatus() == AuthAttemptStatus.ACCEPTED
        || authAttempt.getAuthAttemptStatus() == AuthAttemptStatus.REJECTED
        || authAttempt.getAuthAttemptStatus() == AuthAttemptStatus.INVALID;
  }

  /**
   * Checks if the authentication attempt has expired.
   *
   * <p>Final statuses ({@code ACCEPTED}, {@code REJECTED}, {@code INVALID}) return {@code false} so
   * user decisions and validation results are not overridden by the TTL clock. Callers still check
   * {@link #isAttemptCompleted(AuthAttempt)} first; this guard is defense in depth.
   *
   * @param authAttempt the authentication attempt to check
   * @return true if the attempt has expired (only for non-final statuses)
   */
  private boolean isAttemptExpired(AuthAttempt authAttempt) {
    // Don't check expiration for final statuses - they represent user decisions or
    // validation
    // results that should not be overridden by expiration
    if (isAttemptCompleted(authAttempt)) {
      return false;
    }
    OffsetDateTime now = OffsetDateTime.now(clock);
    return authAttempt.getExpiresAt() != null && now.isAfter(authAttempt.getExpiresAt());
  }

  /**
   * Builds the wait response with calculated status and metadata.
   *
   * <p>Creates a complete AuthAttemptWaitResponse with the authentication attempt data, calculated
   * status, and wait operation metadata.
   *
   * @param authAttempt the authentication attempt data
   * @param timeoutReached whether the wait operation timed out
   * @param waitDuration the actual duration waited in seconds
   * @return the complete AuthAttemptWaitResponse
   */
  private AuthAttemptWaitResponse buildWaitResponse(
      AuthAttempt authAttempt, boolean timeoutReached, int waitDuration) {
    String status = calculateStatus(authAttempt);
    boolean completed = isAttemptCompleted(authAttempt);

    return new AuthAttemptWaitResponse(
        authAttempt, status, completed, timeoutReached, waitDuration, OffsetDateTime.now(clock));
  }

  /**
   * Builds the wait response with a specific status for special cases.
   *
   * <p>Creates a complete AuthAttemptWaitResponse with a specific status for cases where the normal
   * status calculation doesn't apply (e.g., superseded attempts).
   *
   * @param authAttempt the authentication attempt data
   * @param status the specific status to use
   * @param timeoutReached whether the wait operation timed out
   * @param waitDuration the actual duration waited in seconds
   * @return the complete AuthAttemptWaitResponse
   */
  private AuthAttemptWaitResponse buildWaitResponse(
      AuthAttempt authAttempt, String status, boolean timeoutReached, int waitDuration) {
    boolean completed = isAttemptCompleted(authAttempt);

    return new AuthAttemptWaitResponse(
        authAttempt, status, completed, timeoutReached, waitDuration, OffsetDateTime.now(clock));
  }

  /**
   * Calculates the authentication status based on the rules defined in ENDPOINT.md.
   *
   * <p>This method implements the status calculation logic as specified in the project
   * documentation. The status is determined by checking the authentication attempt flags in a
   * specific order of priority.
   *
   * <p><b>Status Priority:</b>
   *
   * <ol>
   *   <li>Final statuses (ACCEPTED, REJECTED, INVALID) take precedence - return immediately
   *   <li>For PENDING/READ statuses, check expiration
   *   <li>Otherwise return the current status
   * </ol>
   *
   * @param authAttempt the authentication attempt entity
   * @return the calculated status string (PENDING, READ, INVALID, REJECTED, ACCEPTED, EXPIRED)
   */
  private String calculateStatus(AuthAttempt authAttempt) {
    AuthAttemptStatus currentStatus = authAttempt.getAuthAttemptStatus();

    // If status is already final (ACCEPTED, REJECTED, INVALID), return it directly
    // Don't check expiration for final statuses - they represent user decisions or
    // validation
    // results
    if (currentStatus == AuthAttemptStatus.ACCEPTED
        || currentStatus == AuthAttemptStatus.REJECTED
        || currentStatus == AuthAttemptStatus.INVALID) {
      return currentStatus.name();
    }

    // For PENDING or READ statuses, check if expired
    if (isAttemptExpired(authAttempt)) {
      return AuthAttemptStatus.EXPIRED.name();
    }

    // Return the current status (PENDING or READ)
    return currentStatus.name();
  }
}
