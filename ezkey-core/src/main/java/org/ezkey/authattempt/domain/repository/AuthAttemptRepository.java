/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Repository: EzkeyAuthAttemptRepository
 * Description: Spring Data JPA repository for EzkeyAuthAttempt entity.
 */

package org.ezkey.authattempt.domain.repository;

import jakarta.persistence.LockModeType;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.ezkey.authattempt.domain.AuthAttemptStatus;
import org.ezkey.authattempt.domain.entity.AuthAttempt;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/**
 * Spring Data JPA repository for EzkeyAuthAttempt entity.
 *
 * <p>This repository provides data access operations for authorization attempts, including custom
 * queries for business-specific operations like finding the most recent attempt by enrollment ID
 * and updating read/reply status.
 *
 * <p><b>Supported Operations:</b>
 *
 * <ul>
 *   <li><b>CRUD Operations:</b> Standard JPA repository operations
 *   <li><b>Custom Queries:</b> Business-specific queries for auth attempt management
 *   <li><b>Status Updates:</b> Atomic updates for read and reply status
 * </ul>
 *
 * <p><b>Project:</b> Ezkey - Open Source Cryptographic MFA Platform
 *
 * <p><b>License:</b> MIT
 *
 * <p><b>Usage:</b> Data access layer for authorization attempts
 *
 * @author Ezkey contributors
 * @since 2025
 * @see AuthAttempt
 */
@Repository
public interface AuthAttemptRepository
    extends JpaRepository<AuthAttempt, Integer>, JpaSpecificationExecutor<AuthAttempt> {

  /**
   * Loads an auth attempt with a pessimistic write lock for re-encryption persistence (see {@link
   * EnrollmentRepository#findByIdForReencryptionUpdate(Integer)}).
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT a FROM AuthAttempt a WHERE a.authAttemptId = :id")
  Optional<AuthAttempt> findByIdForReencryptionUpdate(@Param("id") Integer id);

  /**
   * Finds the most recent authorization attempt for a given enrollment ID.
   *
   * <p>This method returns the authorization attempt with the highest ID (most recent) for the
   * specified enrollment.
   *
   * @param enrollmentId the enrollment ID to search for
   * @return the most recent authorization attempt, or empty if none found
   */
  @Query(
      "SELECT a FROM AuthAttempt a WHERE a.enrollmentId = :enrollmentId ORDER BY a.authAttemptId"
          + " DESC")
  List<AuthAttempt> findByEnrollmentIdOrderByAuthAttemptIdDesc(
      @Param("enrollmentId") Integer enrollmentId);

  /**
   * Finds the most recent pending authorization attempt for a given enrollment ID.
   *
   * <p>This method returns the first (most recent) pending authorization attempt for the specified
   * enrollment. Only attempts with PENDING status are considered.
   *
   * @param enrollmentId the enrollment ID to search for
   * @return the most recent pending authorization attempt, or empty if none found
   */
  @Query(
      "SELECT a FROM AuthAttempt a WHERE a.enrollmentId = :enrollmentId AND a.authAttemptStatus ="
          + " :status ORDER BY a.authAttemptId DESC")
  Optional<AuthAttempt> findMostRecentByEnrollmentIdAndStatus(
      @Param("enrollmentId") Integer enrollmentId, @Param("status") AuthAttemptStatus status);

  /**
   * Finds the most recent valid (non-expired) pending authorization attempt for a given enrollment
   * ID.
   *
   * <p>This method returns the first (most recent) pending and non-expired authorization attempt
   * for the specified enrollment. Only attempts with PENDING status and haven't expired are
   * considered.
   *
   * @param enrollmentId the enrollment ID to search for
   * @param now the current timestamp for expiration comparison
   * @return the most recent valid pending authorization attempt, or empty if none found
   */
  @Query(
      "SELECT a FROM AuthAttempt a WHERE a.enrollmentId = :enrollmentId AND a.authAttemptStatus ="
          + " :status AND a.expiresAt > :now ORDER BY a.authAttemptId DESC")
  Optional<AuthAttempt> findMostRecentValidByEnrollmentIdAndStatus(
      @Param("enrollmentId") Integer enrollmentId,
      @Param("status") AuthAttemptStatus status,
      @Param("now") java.time.OffsetDateTime now);

  /**
   * Finds and locks the most recent pending authorization attempt for a given enrollment ID.
   *
   * <p>This method uses SELECT FOR NO KEY UPDATE to lock the row atomically, preventing race
   * conditions and ensuring exclusive access to the auth attempt. The lock is acquired at the row
   * level to minimize contention.
   *
   * @param enrollmentId the enrollment ID to search for
   * @return the most recent pending authorization attempt with row lock, or empty if none found
   */
  @NativeQuery(
      """
      SELECT * FROM ezkey_auth_attempt
      WHERE enrollment_id = :enrollmentId
        AND auth_attempt_status = :status
      ORDER BY auth_attempt_id DESC
      LIMIT 1
      FOR NO KEY UPDATE
      """)
  Optional<AuthAttempt> findAndLockMostRecentByEnrollmentIdAndStatus(
      @Param("enrollmentId") Integer enrollmentId, @Param("status") String status);

  /**
   * Finds and locks the live pending authorization attempt of an enrollment that holds a given
   * challenge code.
   *
   * <p>The code selects the attempt: the person typed it from the initiating screen. The row is
   * locked with SELECT FOR NO KEY UPDATE so that two pulls cannot claim the same attempt. Only
   * attempts with the given status that have not expired are considered; the most recent one wins
   * if a code was ever drawn twice for the enrollment.
   *
   * @param enrollmentId the enrollment ID to search for
   * @param status the required attempt status (PENDING)
   * @param challenge the challenge code typed by the person
   * @param now the current timestamp for expiration comparison
   * @return the matching attempt with row lock, or empty if none matches
   */
  @NativeQuery(
      """
      SELECT * FROM ezkey_auth_attempt
      WHERE enrollment_id = :enrollmentId
        AND auth_attempt_status = :status
        AND auth_attempt_challenge = :challenge
        AND expires_at > :now
      ORDER BY auth_attempt_id DESC
      LIMIT 1
      FOR NO KEY UPDATE
      """)
  Optional<AuthAttempt> findAndLockLiveByEnrollmentIdAndStatusAndChallenge(
      @Param("enrollmentId") Integer enrollmentId,
      @Param("status") String status,
      @Param("challenge") Integer challenge,
      @Param("now") java.time.OffsetDateTime now);

  /**
   * Atomically updates status only when the attempt is still in {@code currentStatus} and has not
   * passed {@code expiresAt}.
   *
   * <p>Used by respond to transition {@code READ → ACCEPTED/REJECTED} without a read-modify-write
   * gap against cancel (#833 m1) or wall-clock expiry (#895). The {@code expiresAt > :now} clause
   * is fail-closed against TOCTOU between a Java pre-check and this UPDATE.
   *
   * @param authAttemptId the authorization attempt ID to update
   * @param currentStatus required current status (typically READ)
   * @param newStatus the new status to set
   * @param now server clock used for the expiry predicate
   * @return the number of rows affected (1 if updated, 0 if status mismatched, expired, or missing)
   */
  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query(
      "UPDATE AuthAttempt a SET a.authAttemptStatus = :newStatus WHERE a.authAttemptId ="
          + " :authAttemptId AND a.authAttemptStatus = :currentStatus AND a.expiresAt > :now")
  int updateStatusIfCurrent(
      @Param("authAttemptId") Integer authAttemptId,
      @Param("currentStatus") AuthAttemptStatus currentStatus,
      @Param("newStatus") AuthAttemptStatus newStatus,
      @Param("now") OffsetDateTime now);

  /**
   * Atomically marks an auth attempt {@code EXPIRED} only when it is still {@code PENDING} or
   * {@code READ}. Wins the cancel/approve race without a read-modify-write gap (#833 m1).
   *
   * @param authAttemptId attempt primary key
   * @param statuses typically PENDING and READ
   * @param expired target status (EXPIRED)
   * @return 1 if cancelled, 0 if already final or missing
   */
  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query(
      "UPDATE AuthAttempt a SET a.authAttemptStatus = :expired WHERE a.authAttemptId = :id AND"
          + " a.authAttemptStatus IN :statuses")
  int expireIfPendingOrRead(
      @Param("id") Integer authAttemptId,
      @Param("statuses") List<AuthAttemptStatus> statuses,
      @Param("expired") AuthAttemptStatus expired);

  /**
   * Finds all authorization attempts for a given enrollment ID.
   *
   * <p>This method returns all authorization attempts associated with the specified enrollment,
   * ordered by creation time (newest first).
   *
   * @param enrollmentId the enrollment ID to search for
   * @return list of authorization attempts for the enrollment
   */
  @Query(
      "SELECT a FROM AuthAttempt a WHERE a.enrollmentId = :enrollmentId ORDER BY a.createdAt DESC")
  List<AuthAttempt> findAllByEnrollmentId(@Param("enrollmentId") Integer enrollmentId);

  /**
   * Returns whether any authentication attempt exists for the given enrollment.
   *
   * <p>Used to prevent enrollment deletion when authentication history exists (e.g. admin API
   * returns RFC 9457 instead of a database constraint violation).
   *
   * @param enrollmentId the enrollment ID to check
   * @return true if at least one auth attempt exists for this enrollment
   */
  boolean existsByEnrollmentId(Integer enrollmentId);

  /**
   * Checks if a device proof token hash already exists on a persisted {@code AuthAttempt} row.
   *
   * <p>Used when validating pending polls: a hash appears only after a pending attempt has been
   * claimed and the device proof token recorded. Empty polls (no pending attempt) do not write a
   * row, so the same device proof token may be sent again until a claim occurs.
   *
   * @param deviceProofTokenHash the SHA-256 hash of the device proof token to check
   * @return true if the device proof token hash already exists, false otherwise
   */
  @Query(
      "SELECT COUNT(a) > 0 FROM AuthAttempt a WHERE a.deviceProofTokenHash = :deviceProofTokenHash")
  boolean existsByDeviceProofTokenHash(@Param("deviceProofTokenHash") String deviceProofTokenHash);

  /**
   * Finds a newer authentication attempt for the same enrollment.
   *
   * <p>This method checks if there exists a more recent authentication attempt for the same
   * enrollment, which would make the current attempt conceptually expired. This implements the
   * business rule that only the most recent authentication attempt for a person should be valid.
   *
   * <p><b>#727:</b> When several attempts land within the same second, multiple rows can match.
   * This default method always returns at most one row (latest {@code createdAt}, then highest
   * {@code authAttemptId}) via {@link Pageable} size 1, so wait/respond never raise {@code
   * NonUniqueResultException}.
   *
   * @param enrollmentId the enrollment ID to check
   * @param createdAt the creation time of the current attempt
   * @return the newer authentication attempt if it exists, empty otherwise
   */
  default Optional<AuthAttempt> findNewerAttemptByEnrollmentId(
      Integer enrollmentId, OffsetDateTime createdAt) {
    List<AuthAttempt> newer =
        findNewerAttemptsByEnrollmentId(enrollmentId, createdAt, PageRequest.of(0, 1));
    return newer.stream().findFirst();
  }

  /**
   * Pageable lookup of newer attempts for an enrollment (newest first).
   *
   * @param enrollmentId the enrollment ID to check
   * @param createdAt the creation time of the current attempt
   * @param pageable page request (callers that need a single row use size 1)
   * @return matching attempts ordered by {@code createdAt} descending, then {@code authAttemptId}
   *     descending (stable tie-breaker when timestamps collide)
   */
  @Query(
      "SELECT a FROM AuthAttempt a WHERE a.enrollmentId = :enrollmentId AND a.createdAt >"
          + " :createdAt ORDER BY a.createdAt DESC, a.authAttemptId DESC")
  List<AuthAttempt> findNewerAttemptsByEnrollmentId(
      @Param("enrollmentId") Integer enrollmentId,
      @Param("createdAt") OffsetDateTime createdAt,
      Pageable pageable);

  /**
   * Finds all non-final authentication attempts for a given enrollment ID.
   *
   * <p>This method returns all authentication attempts that are not in final states (PENDING, READ)
   * for the specified enrollment. Used for supersession logic.
   *
   * @param enrollmentId the enrollment ID to search for
   * @return list of non-final authentication attempts
   */
  @Query(
      "SELECT a FROM AuthAttempt a WHERE a.enrollmentId = :enrollmentId AND a.authAttemptStatus IN"
          + " (:statuses)")
  List<AuthAttempt> findByEnrollmentIdAndStatusIn(
      @Param("enrollmentId") Integer enrollmentId,
      @Param("statuses") List<AuthAttemptStatus> statuses);

  /**
   * Creation times of attempts in the given statuses at or after {@code since}.
   *
   * <p>Used to derive the creation cooldown from existing rows. Ordered oldest first.
   *
   * @param enrollmentId enrollment whose attempts are counted
   * @param statuses counted statuses: device-signed REJECTED and INVALID only
   * @param since inclusive lower bound on {@code createdAt}
   * @return matching creation timestamps
   */
  @Query(
      "SELECT a.createdAt FROM AuthAttempt a WHERE a.enrollmentId = :enrollmentId AND"
          + " a.authAttemptStatus IN :statuses AND a.createdAt >= :since ORDER BY a.createdAt"
          + " ASC")
  List<OffsetDateTime> findCreatedAtByEnrollmentIdAndStatusInSince(
      @Param("enrollmentId") Integer enrollmentId,
      @Param("statuses") List<AuthAttemptStatus> statuses,
      @Param("since") OffsetDateTime since);

  /**
   * Finds non-terminal auth attempts whose {@code expiresAt} is strictly before {@code now}, for
   * scheduled expiry processing.
   *
   * @param statuses typically {@link AuthAttemptStatus#PENDING} and {@link AuthAttemptStatus#READ}
   * @param now upper bound; rows with {@code expiresAt} &lt; {@code now} match
   * @return matching attempts ordered by primary key for stable processing
   */
  List<AuthAttempt> findByAuthAttemptStatusInAndExpiresAtBeforeOrderByAuthAttemptIdAsc(
      List<AuthAttemptStatus> statuses, OffsetDateTime now);

  /**
   * Atomically marks one auth attempt {@code EXPIRED} only if it is still in a non-terminal status
   * and past its deadline. Used to avoid racing with approve/deny/cancel between read and update.
   *
   * @return number of rows updated (0 or 1)
   */
  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query(
      "UPDATE AuthAttempt a SET a.authAttemptStatus = :expired WHERE a.authAttemptId = :id AND"
          + " a.authAttemptStatus IN :statuses AND a.expiresAt < :now")
  int expireIfStale(
      @Param("id") Integer id,
      @Param("statuses") List<AuthAttemptStatus> statuses,
      @Param("now") OffsetDateTime now,
      @Param("expired") AuthAttemptStatus expired);

  /**
   * Expires live authentication attempts.
   *
   * <p>Used when a new attempt supersedes rows that are still {@code PENDING} or {@code READ}. The
   * status predicate is part of the update, so a row that already carries {@code REJECTED}, {@code
   * INVALID}, or another final status is left unchanged and is not treated as superseded.
   *
   * @param authAttemptIds list of authentication attempt IDs to update
   * @param newStatus status to set, {@code EXPIRED} for supersession
   * @param liveStatuses statuses this update may replace, {@code PENDING} and {@code READ}
   * @return the number of rows affected
   */
  @Modifying
  @Query(
      "UPDATE AuthAttempt a SET a.authAttemptStatus = :newStatus WHERE a.authAttemptId IN"
          + " (:authAttemptIds) AND a.authAttemptStatus IN :liveStatuses")
  int updateStatusForMultipleAttempts(
      @Param("authAttemptIds") List<Integer> authAttemptIds,
      @Param("newStatus") AuthAttemptStatus newStatus,
      @Param("liveStatuses") List<AuthAttemptStatus> liveStatuses);

  /**
   * Counts auth attempts whose auth attempt proof token was encrypted with the given key id.
   *
   * <p>Used for re-encryption batch operations to identify records encrypted with a specific key.
   * Indexed equality lookup on {@code auth_attempt_proof_token_encryption_key_id}, replacing the
   * historical {@code LIKE 'ENC:{keyId}:%'} prefix scan (I-2026-0029).
   *
   * @param keyId the encryption key id
   * @param shardIndex when {@code shardCount} is set, {@code mod(auth_attempt_id, shardCount) =
   *     shardIndex}; ignored when {@code shardCount} is null
   * @param shardCount when non-null ({@code >= 2}), restricts to that shard; null for full table
   * @return count of matching records
   */
  @NativeQuery(
      """
      SELECT COUNT(*) FROM ezkey_auth_attempt
      WHERE auth_attempt_proof_token_encryption_key_id = :keyId
        AND (:shardCount IS NULL OR mod(auth_attempt_id, :shardCount) = :shardIndex)
      """)
  int countByAuthAttemptProofTokenEncryptionKeyId(
      @Param("keyId") Long keyId,
      @Param("shardIndex") Integer shardIndex,
      @Param("shardCount") Integer shardCount);

  /**
   * Finds auth attempts whose auth attempt proof token was encrypted with the given key id.
   *
   * <p>Used for re-encryption batch operations to fetch records for processing. Results are ordered
   * by auth_attempt_id for resumable batch processing. Indexed equality lookup on {@code
   * auth_attempt_proof_token_encryption_key_id}, replacing the historical {@code LIKE
   * 'ENC:{keyId}:%'} prefix scan (I-2026-0029).
   *
   * @param keyId the encryption key id
   * @param lastId the last processed auth attempt ID (for resumability), or null to start from
   *     beginning
   * @param shardIndex when {@code shardCount} is set, {@code mod(auth_attempt_id, shardCount) =
   *     shardIndex}; ignored when {@code shardCount} is null
   * @param shardCount when non-null ({@code >= 2}), restricts to that shard; null for full table
   * @param limit maximum number of records to return
   * @return list of matching auth attempts
   */
  @NativeQuery(
      """
      SELECT * FROM ezkey_auth_attempt
      WHERE auth_attempt_proof_token_encryption_key_id = :keyId
        AND (:lastId IS NULL OR auth_attempt_id > :lastId)
        AND (:shardCount IS NULL OR mod(auth_attempt_id, :shardCount) = :shardIndex)
      ORDER BY auth_attempt_id ASC
      LIMIT :limit
      """)
  List<AuthAttempt> findByAuthAttemptProofTokenEncryptionKeyId(
      @Param("keyId") Long keyId,
      @Param("lastId") Integer lastId,
      @Param("shardIndex") Integer shardIndex,
      @Param("shardCount") Integer shardCount,
      @Param("limit") int limit);

  /**
   * Atomically marks the auth attempt as consumed for admin session issuance.
   *
   * @param id the auth attempt ID
   * @param now the timestamp when the session is being issued
   * @return 1 if successfully marked, 0 if already consumed
   */
  @Modifying(clearAutomatically = true, flushAutomatically = true)
  @Query(
      "UPDATE AuthAttempt a SET a.sessionIssuedAt = :now WHERE a.authAttemptId = :id AND"
          + " a.sessionIssuedAt IS NULL")
  int markSessionIssued(@Param("id") Integer id, @Param("now") OffsetDateTime now);

  /**
   * Reserves the next value of the auth-attempt identity sequence without inserting a row.
   *
   * <p>The Admin API login decoy takes its id here so that a decoy and a real attempt created in
   * sequence carry consecutive ids (#1586 A3). The value is consumed even though no row is written.
   *
   * @return the reserved auth attempt id
   */
  @NativeQuery("SELECT nextval(pg_get_serial_sequence('ezkey_auth_attempt', 'auth_attempt_id'))")
  long reserveNextAuthAttemptId();
}
