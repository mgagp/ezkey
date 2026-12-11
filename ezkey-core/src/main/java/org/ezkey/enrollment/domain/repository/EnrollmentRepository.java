/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Repository: EzkeyEnrollmentRepository
 * Description: Spring Data JPA repository for EzkeyEnrollment entity.
 */

package org.ezkey.enrollment.domain.repository;

import jakarta.persistence.LockModeType;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.ezkey.enrollment.domain.EnrollmentStatus;
import org.ezkey.enrollment.domain.entity.Enrollment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/**
 * Spring Data JPA repository for EzkeyEnrollment entity.
 *
 * <p>This repository provides data access methods for enrollment operations, including CRUD
 * operations and custom queries for enrollment management. It extends JpaRepository to inherit
 * standard database operations.
 *
 * <p><b>Supported Operations:</b>
 *
 * <ul>
 *   <li><b>CRUD Operations:</b> Standard JPA repository operations
 *   <li><b>Custom Queries:</b> Business-specific queries for enrollment management
 *   <li><b>Status Updates:</b> Atomic updates for read and verification status
 *   <li><b>Security:</b> Row-level locking for enrollment binding operations
 * </ul>
 *
 * <p><b>Project:</b> Ezkey - Open Source Cryptographic MFA Platform
 *
 * <p><b>License:</b> MIT
 *
 * <p><b>Usage:</b> Enrollment data access layer
 *
 * @author Ezkey contributors
 * @since 2025
 * @see org.ezkey.enrollment.domain.entity.Enrollment
 */
@Repository
public interface EnrollmentRepository
    extends JpaRepository<Enrollment, Integer>, JpaSpecificationExecutor<Enrollment> {

  /**
   * Finds all enrollments for a specific integration.
   *
   * <p>This method retrieves all enrollments associated with a particular integration, useful for
   * integration management and reporting.
   *
   * @param integrationId the integration ID to search for
   * @return list of enrollments for the specified integration
   */
  List<Enrollment> findByIntegrationId(Integer integrationId);

  /**
   * Returns whether at least one enrollment exists for the given integration.
   *
   * <p>Use this for cheap existence checks (e.g. before deleting an integration) without loading
   * enrollment entities.
   *
   * @param integrationId the integration ID to check
   * @return true if at least one enrollment exists for the integration, false otherwise
   */
  boolean existsByIntegrationId(Integer integrationId);

  /**
   * Loads an enrollment with a pessimistic write lock for re-encryption persistence so concurrent
   * {@code version} bumps cannot win the race between read and write on the same row.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT e FROM Enrollment e WHERE e.enrollmentId = :id")
  Optional<Enrollment> findByIdForReencryptionUpdate(@Param("id") Integer id);

  /** Loads and locks an enrollment for final auth-response eligibility validation. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT e FROM Enrollment e WHERE e.enrollmentId = :id")
  Optional<Enrollment> findByIdForRespondUpdate(@Param("id") Integer id);

  /**
   * Finds and locks a CREATED enrollment by ID for secure binding.
   *
   * <p>This method uses SELECT FOR NO KEY UPDATE to lock the row atomically, preventing race
   * conditions and ensuring exclusive access to the enrollment during the binding process. The lock
   * is acquired at the row level to minimize contention.
   *
   * @param enrollmentId the enrollment ID to find and lock
   * @return the CREATED enrollment with row lock, or empty if not found or already bound
   */
  @NativeQuery(
      """
      SELECT * FROM ezkey_enrollment
      WHERE enrollment_id = :enrollmentId
        AND enrollment_status = 'CREATED'
      FOR NO KEY UPDATE
      """)
  Optional<Enrollment> findAndLockUnreadById(@Param("enrollmentId") Integer enrollmentId);

  /**
   * Finds and locks a BOUND enrollment by ID for secure binding.
   *
   * <p>This method uses SELECT FOR NO KEY UPDATE to lock the row atomically, preventing race
   * conditions and ensuring exclusive access to the enrollment during the binding process. The lock
   * is acquired at the row level to minimize contention.
   *
   * @param enrollmentId the enrollment ID to find and lock
   * @return the BOUND enrollment with row lock, or empty if not found or already verified
   */
  @NativeQuery(
      """
      SELECT * FROM ezkey_enrollment
      WHERE enrollment_id = :enrollmentId
        AND enrollment_status = 'BOUND'
      FOR NO KEY UPDATE
      """)
  Optional<Enrollment> findAndLockBoundById(@Param("enrollmentId") Integer enrollmentId);

  /**
   * Locks one enrollment row regardless of status, for re-enrollment (#1788).
   *
   * <p>{@code FOR NO KEY UPDATE} blocks a second re-enrollment of the same source and still allows
   * a concurrent audit insert that references the row ({@code FOR KEY SHARE}). {@code FOR UPDATE}
   * would self-wait with that insert.
   *
   * @param enrollmentId the enrollment to lock
   * @return the locked row, or empty when it does not exist
   */
  @NativeQuery(
      """
      SELECT * FROM ezkey_enrollment
      WHERE enrollment_id = :enrollmentId
      FOR NO KEY UPDATE
      """)
  Optional<Enrollment> findAndLockById(@Param("enrollmentId") Integer enrollmentId);

  /**
   * Live replacement of a source: a row whose {@code replaces_enrollment_id} is the source and that
   * is still an invitation (CREATED or BOUND, not expired) or a VERIFIED enrollment, active or
   * deactivated (#1788).
   *
   * <p>Called while the source row is locked, so two re-enrollments of the same source cannot both
   * pass. A same-name invitation created from another source is not covered here.
   *
   * @param sourceId the revoked enrollment being replaced
   * @param now instant used to treat a past {@code expires_at} as no longer live
   * @return the live replacement id, when one exists
   */
  @Query(
      value =
          """
          SELECT enrollment_id FROM ezkey_enrollment
          WHERE replaces_enrollment_id = :sourceId
            AND (
              enrollment_status = 'VERIFIED'
              OR (
                enrollment_status IN ('CREATED', 'BOUND')
                AND (expires_at IS NULL OR expires_at > :now)
              )
            )
          ORDER BY enrollment_id
          LIMIT 1
          """,
      nativeQuery = true)
  Optional<Integer> findLiveReplacementId(
      @Param("sourceId") Integer sourceId, @Param("now") OffsetDateTime now);

  /**
   * Best-effort twin: another CREATED or BOUND invitation, not expired, with the same name on the
   * same integration (#1788).
   *
   * <p>Not atomic. A plain {@code POST /enrollments} or a re-enrollment of a different source can
   * still create a second invitation. Verify stays fail-closed through the unique VERIFIED name.
   *
   * @param integrationId the integration of the new invitation
   * @param enrollmentName the name that would be stored
   * @param now instant used to treat a past {@code expires_at} as no longer pending
   * @return one matching invitation id, when one exists
   */
  @Query(
      value =
          """
          SELECT enrollment_id FROM ezkey_enrollment
          WHERE integration_id = :integrationId
            AND enrollment_name = :enrollmentName
            AND enrollment_status IN ('CREATED', 'BOUND')
            AND (expires_at IS NULL OR expires_at > :now)
          ORDER BY enrollment_id
          LIMIT 1
          """,
      nativeQuery = true)
  Optional<Integer> findPendingSameNameId(
      @Param("integrationId") Integer integrationId,
      @Param("enrollmentName") String enrollmentName,
      @Param("now") OffsetDateTime now);

  /**
   * Updates the enrollment status to BOUND.
   *
   * <p>This method marks an enrollment as bound by the device, updating the enrollment_status field
   * to BOUND for the specified enrollment.
   *
   * @param enrollmentId the ID of the enrollment to mark as bound
   * @return number of rows affected (should be 1 if successful)
   */
  @Modifying
  @Query("UPDATE Enrollment e SET e.status = :status WHERE e.enrollmentId = :enrollmentId")
  int updateEnrollmentStatus(
      @Param("enrollmentId") Integer enrollmentId, @Param("status") EnrollmentStatus status);

  /**
   * Records the last successful authentication of an enrollment without touching its
   * optimistic-lock version.
   *
   * <p>Saving the loaded {@link Enrollment} bumped {@code @Version} on every accepted
   * authentication, so an Admin UI form opened before the approval failed its next save with an
   * optimistic-lock error (#940, #1433). {@code lastUsedAt} is a usage hint, not guarded state.
   *
   * @param enrollmentId enrollment primary key
   * @param lastUsedAt last-used timestamp to persist
   * @return number of rows updated (1 when the enrollment exists)
   */
  @Modifying
  @Query("UPDATE Enrollment e SET e.lastUsedAt = :lastUsedAt WHERE e.enrollmentId = :enrollmentId")
  int touchLastUsedAt(
      @Param("enrollmentId") Integer enrollmentId, @Param("lastUsedAt") OffsetDateTime lastUsedAt);

  /**
   * Checks if a device public key hash is already used by a verified enrollment.
   *
   * <p>This method provides security validation to prevent replay attacks and ensure that each
   * device public key can only be associated with one verified enrollment. It uses the SHA-256 hash
   * of the device public key for validation, allowing uniqueness checking independent of encryption
   * format.
   *
   * <p><b>Security Purpose:</b>
   *
   * <ul>
   *   <li>Prevents replay attacks using the same device public key
   *   <li>Ensures enrollment integrity by preventing key reuse
   *   <li>Maintains one-to-one relationship between device public keys and enrollments
   *   <li>Works independently of encryption format (hash computed from plaintext)
   *   <li>Aligns with AuthAttemptService security model for consistency
   * </ul>
   *
   * <p><b>Usage Context:</b> Called during enrollment verification to validate that the device
   * public key has not been previously used to complete another enrollment. This prevents
   * enrollment hijacking and ensures cryptographic identity uniqueness.
   *
   * @param devicePublicKeyHash the SHA-256 hash of the device public key (hexadecimal, 64 chars)
   * @return true if the device public key hash is already used by a verified enrollment, false
   *     otherwise
   * @see
   *     org.ezkey.authattempt.service.AuthAttemptService#pending(org.ezkey.authattempt.domain.AuthAttemptPendingRequest)
   * @since 2025
   */
  @Query(
      "SELECT COUNT(e) > 0 FROM Enrollment e WHERE e.devicePublicKeyHash = :devicePublicKeyHash AND"
          + " e.status = 'VERIFIED'")
  boolean existsByDevicePublicKeyHash(@Param("devicePublicKeyHash") String devicePublicKeyHash);

  /**
   * Find enrollment by ID and proof token for secure binding.
   *
   * <p>This method provides secure access to enrollment data by requiring both the enrollment ID
   * and the enrollment proof token. This prevents enumeration attacks where attackers could
   * systematically test enrollment IDs to discover valid enrollments and obtain sensitive
   * information.
   *
   * <p><b>Security Purpose:</b>
   *
   * <ul>
   *   <li>Prevents enumeration attacks on enrollment IDs
   *   <li>Ensures only parties with valid proof tokens can access enrollment data
   *   <li>Protects sensitive enrollment information from unauthorized access
   *   <li>Maintains enrollment proof token confidentiality
   * </ul>
   *
   * @param enrollmentId the enrollment ID
   * @param enrollmentProofToken the enrollment proof token
   * @return Optional enrollment if found and token matches
   */
  Optional<Enrollment> findByEnrollmentIdAndEnrollmentProofTokenHash(
      Integer enrollmentId, String enrollmentProofTokenHash);

  /**
   * Find an enrollment by its proof-token hash.
   *
   * <p>Bind uses this lookup. The hash column is unique ({@code uq_enrollment_proof_token_hash}),
   * so the token is a sufficient invitation handle. The enrollment id stays a primary key returned
   * after the row is found (ADR-0019). Callers that need an operational enrollment should use
   * {@link #findByEnrollmentProofTokenHashAndActive(String, Boolean)} instead.
   *
   * @param enrollmentProofTokenHash SHA-256 hex of the enrollment proof token
   * @return the enrollment when the hash matches
   * @since 2026
   */
  Optional<Enrollment> findByEnrollmentProofTokenHash(String enrollmentProofTokenHash);

  /**
   * Find active enrollment by proof token. Used for secure enrollment identification in PENDING
   * requests.
   *
   * <p>This method provides secure access to enrollment data using only the enrollment proof token.
   * This prevents enumeration attacks by removing the need to expose enrollment IDs in URLs while
   * maintaining security through cryptographic proof token validation.
   *
   * <p><b>Security Purpose:</b>
   *
   * <ul>
   *   <li>Prevents enumeration attacks on enrollment IDs
   *   <li>Ensures only parties with valid proof tokens can access enrollment data
   *   <li>Protects sensitive enrollment information from unauthorized access
   *   <li>Validates that enrollment is active and can be used for authentication
   * </ul>
   *
   * @param enrollmentProofToken the cryptographic proof token
   * @param active whether the enrollment is active
   * @return enrollment if found and active
   * @since 2025
   */
  Optional<Enrollment> findByEnrollmentProofTokenHashAndActive(
      String enrollmentProofTokenHash, Boolean active);

  /**
   * Counts enrollments whose integration private key was encrypted with the given key id.
   *
   * <p>Used for re-encryption batch operations to identify records encrypted with a specific key.
   * Indexed equality lookup on {@code integration_private_key_encryption_key_id}, replacing the
   * historical {@code LIKE 'ENC:{keyId}:%'} prefix scan (I-2026-0029).
   *
   * @param keyId the encryption key id
   * @return count of matching records
   */
  @NativeQuery(
      "SELECT COUNT(*) FROM ezkey_enrollment WHERE integration_private_key_encryption_key_id ="
          + " :keyId")
  int countByIntegrationPrivateKeyEncryptionKeyId(@Param("keyId") Long keyId);

  /**
   * Counts enrollments whose enrollment proof token was encrypted with the given key id.
   *
   * <p>Used for re-encryption batch operations to identify records encrypted with a specific key.
   * Indexed equality lookup on {@code enrollment_proof_token_encryption_key_id}, replacing the
   * historical {@code LIKE 'ENC:{keyId}:%'} prefix scan (I-2026-0029).
   *
   * @param keyId the encryption key id
   * @return count of matching records
   */
  @NativeQuery(
      "SELECT COUNT(*) FROM ezkey_enrollment WHERE enrollment_proof_token_encryption_key_id ="
          + " :keyId")
  int countByEnrollmentProofTokenEncryptionKeyId(@Param("keyId") Long keyId);

  /**
   * Finds enrollments whose integration private key was encrypted with the given key id.
   *
   * <p>Used for re-encryption batch operations to fetch records for processing. Results are ordered
   * by enrollment_id for resumable batch processing. Indexed equality lookup on {@code
   * integration_private_key_encryption_key_id}, replacing the historical {@code LIKE
   * 'ENC:{keyId}:%'} prefix scan (I-2026-0029).
   *
   * @param keyId the encryption key id
   * @param lastId the last processed enrollment ID (for resumability), or null to start from
   *     beginning
   * @param limit maximum number of records to return
   * @return list of matching enrollments
   */
  @NativeQuery(
      """
      SELECT * FROM ezkey_enrollment
      WHERE integration_private_key_encryption_key_id = :keyId
        AND (:lastId IS NULL OR enrollment_id > :lastId)
      ORDER BY enrollment_id ASC
      LIMIT :limit
      """)
  List<Enrollment> findByIntegrationPrivateKeyEncryptionKeyId(
      @Param("keyId") Long keyId, @Param("lastId") Integer lastId, @Param("limit") int limit);

  /**
   * Finds enrollments whose enrollment proof token was encrypted with the given key id.
   *
   * <p>Used for re-encryption batch operations to fetch records for processing. Results are ordered
   * by enrollment_id for resumable batch processing. Indexed equality lookup on {@code
   * enrollment_proof_token_encryption_key_id}, replacing the historical {@code LIKE
   * 'ENC:{keyId}:%'} prefix scan (I-2026-0029).
   *
   * @param keyId the encryption key id
   * @param lastId the last processed enrollment ID (for resumability), or null to start from
   *     beginning
   * @param limit maximum number of records to return
   * @return list of matching enrollments
   */
  @NativeQuery(
      """
      SELECT * FROM ezkey_enrollment
      WHERE enrollment_proof_token_encryption_key_id = :keyId
        AND (:lastId IS NULL OR enrollment_id > :lastId)
      ORDER BY enrollment_id ASC
      LIMIT :limit
      """)
  List<Enrollment> findByEnrollmentProofTokenEncryptionKeyId(
      @Param("keyId") Long keyId, @Param("lastId") Integer lastId, @Param("limit") int limit);

  /**
   * Finds enrollments with the same integration, name, and status.
   *
   * <p>This method is used for validation during enrollment creation to check if a VERIFIED
   * enrollment already exists with the same integration and name. It allows the system to enforce
   * uniqueness constraints at the application level before database constraint violations occur.
   *
   * <p><b>Usage Context:</b> Called during enrollment creation to validate that no active VERIFIED
   * enrollment exists with the same name for the same integration. This provides early feedback to
   * users and prevents unnecessary enrollment creation attempts.
   *
   * @param integrationId the integration ID to search for
   * @param enrollmentName the enrollment name to search for
   * @param status the enrollment status to filter by
   * @return list of enrollments matching the criteria
   * @since 2025
   */
  List<Enrollment> findByIntegrationIdAndEnrollmentNameAndStatus(
      Integer integrationId, String enrollmentName, EnrollmentStatus status);

  /**
   * Finds VERIFIED enrollments with the same integration and name, excluding a specific enrollment.
   *
   * <p>This method is used for validation during enrollment verification to check if another
   * VERIFIED enrollment already exists with the same integration and name. It excludes the current
   * enrollment being verified to allow checking for duplicates.
   *
   * <p><b>Usage Context:</b> Called during enrollment verification to ensure that only one VERIFIED
   * enrollment can exist per (integration_id, enrollment_name) combination. This enforces the
   * uniqueness constraint at the application level and provides clear error messages before
   * database constraint violations occur.
   *
   * @param integrationId the integration ID to search for
   * @param enrollmentName the enrollment name to search for
   * @param status the enrollment status to filter by (typically VERIFIED)
   * @param excludeEnrollmentId the enrollment ID to exclude from results (current enrollment being
   *     verified)
   * @return list of VERIFIED enrollments matching the criteria
   * @since 2025
   */
  List<Enrollment> findByIntegrationIdAndEnrollmentNameAndStatusAndEnrollmentIdNot(
      Integer integrationId,
      String enrollmentName,
      EnrollmentStatus status,
      Integer excludeEnrollmentId);

  /**
   * Finds active VERIFIED enrollments by integration and user identifier.
   *
   * <p>Used for auth attempt creation when the client provides userIdentifier instead of
   * enrollmentId. Returns all matching enrollments to support multi-device scenarios (user may have
   * multiple devices). Caller must handle: 0 matches (not found), 1 match (use it), 2+ matches
   * (disambiguation required).
   *
   * @param integrationId the integration ID to search for
   * @param userIdentifier the user identifier (username, user_id) to search for
   * @param status the enrollment status to filter by (typically VERIFIED)
   * @param active whether the enrollment is active (typically true)
   * @return list of matching enrollments
   * @since 2025
   */
  List<Enrollment> findByIntegrationIdAndUserIdentifierAndStatusAndActive(
      Integer integrationId, String userIdentifier, EnrollmentStatus status, Boolean active);

  /**
   * Checks whether the integration has an enrollment matching the exact User ID and state.
   *
   * @param integrationId the integration scope
   * @param userIdentifier the normalized, case-sensitive User ID
   * @param status the required enrollment status
   * @param active the required active flag
   * @return whether a matching row exists
   */
  boolean existsByIntegrationIdAndUserIdentifierAndStatusAndActive(
      Integer integrationId, String userIdentifier, EnrollmentStatus status, Boolean active);

  /**
   * Finds all enrollments for an integration matching the given status and active flag.
   *
   * <p>Used by bulk revocation to retrieve all active VERIFIED enrollments for a given integration.
   *
   * @param integrationId the integration ID
   * @param status the enrollment status to filter by (typically VERIFIED)
   * @param active whether the enrollment is active (typically true)
   * @return list of matching enrollments
   * @since 2025
   */
  List<Enrollment> findByIntegrationIdAndStatusAndActive(
      Integer integrationId, EnrollmentStatus status, Boolean active);

  /**
   * Finds all enrollments for an integration whose status is contained in the provided set.
   *
   * <p>Used by bulk revocation to select revocable enrollments independently from the weaker active
   * flag.
   */
  List<Enrollment> findByIntegrationIdAndStatusIn(
      Integer integrationId, List<EnrollmentStatus> statuses);

  /**
   * Finds CREATED enrollments that have expired (expires_at is set and expires_at &lt; now). Used
   * by the scheduled job to mark them as EXPIRED and emit ENROLLMENT_EXPIRED audit events.
   *
   * @param now the current timestamp (expires_at must be before this)
   * @return list of CREATED enrollments that are past their expiration time
   */
  @Query(
      "SELECT e FROM Enrollment e WHERE e.status = :status AND e.expiresAt IS NOT NULL AND"
          + " e.expiresAt < :now")
  List<Enrollment> findCreatedEnrollmentsExpiredBefore(
      @Param("status") EnrollmentStatus status, @Param("now") OffsetDateTime now);
}
