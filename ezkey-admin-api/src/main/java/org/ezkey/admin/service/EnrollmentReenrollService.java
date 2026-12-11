/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Service: EnrollmentReenrollService
 * Description: Creates a new invitation from a REVOKED enrollment without reusing its secrets.
 */

package org.ezkey.admin.service;

import jakarta.persistence.EntityManager;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.ezkey.admin.exception.EnrollmentLinkedAsAdminException;
import org.ezkey.admin.exception.ReenrollPendingNameConflictException;
import org.ezkey.admin.exception.ReenrollReplacementPendingException;
import org.ezkey.admin.exception.ReenrollSourceNotRevokedException;
import org.ezkey.admin.security.AdminPrincipal;
import org.ezkey.enrollment.domain.EnrollmentCreateRequest;
import org.ezkey.enrollment.domain.EnrollmentCreateResponse;
import org.ezkey.enrollment.domain.EnrollmentStatus;
import org.ezkey.enrollment.domain.entity.Enrollment;
import org.ezkey.enrollment.domain.repository.EnrollmentRepository;
import org.ezkey.enrollment.dto.EnrollmentReenrollRequestDto;
import org.ezkey.enrollment.service.EnrollmentService;
import org.ezkey.exception.ResourceNotFoundException;
import org.ezkey.exception.SystemIntegrationEnrollmentCreationException;
import org.ezkey.integration.domain.entity.Integration;
import org.ezkey.integration.domain.repository.EzkeyAdminRepository;
import org.ezkey.integration.domain.repository.IntegrationRepository;
import org.ezkey.util.LogSanitizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Re-enrolls a person from a revoked enrollment.
 *
 * <p>One transaction locks the source with {@code FOR NO KEY UPDATE}, applies the guards, and calls
 * {@link EnrollmentService#create} so the new row (new proof token, key pair and challenge) commits
 * with {@code replaces_enrollment_id} set. The controller writes the audit after this method
 * returns. No QR delivery is invoked: the operator shares the new code from the new record.
 *
 * <p>Atomicity is per source. A same-name invitation that does not point at this source is refused
 * on a best-effort basis only (#1788).
 *
 * @author Ezkey contributors
 * @since 2026
 */
@Service
public class EnrollmentReenrollService {

  private static final Logger logger = LoggerFactory.getLogger(EnrollmentReenrollService.class);

  private final EnrollmentRepository enrollmentRepository;
  private final IntegrationRepository integrationRepository;
  private final EzkeyAdminRepository adminRepository;
  private final EnrollmentService enrollmentService;
  private final EntityManager entityManager;

  /**
   * Creates the service.
   *
   * @param enrollmentRepository enrollment persistence, including the source lock
   * @param integrationRepository integration lookup for the system-integration guard
   * @param adminRepository administrator lookup for the admin-linked guard
   * @param enrollmentService enrollment creation, joined to this transaction
   * @param entityManager persistence context, used to re-read a row the caller already loaded
   */
  public EnrollmentReenrollService(
      EnrollmentRepository enrollmentRepository,
      IntegrationRepository integrationRepository,
      EzkeyAdminRepository adminRepository,
      EnrollmentService enrollmentService,
      EntityManager entityManager) {
    this.enrollmentRepository = enrollmentRepository;
    this.integrationRepository = integrationRepository;
    this.adminRepository = adminRepository;
    this.enrollmentService = enrollmentService;
    this.entityManager = entityManager;
  }

  /**
   * Checks whether the proposed User ID already has an active device in the source integration.
   *
   * <p>The caller must authorize access to the source first. This is an advisory read.
   *
   * @param sourceId the authorized source enrollment
   * @param userIdentifier the proposed User ID
   * @return whether an active, verified enrollment uses the User ID
   */
  @Transactional(readOnly = true)
  public boolean hasSharedUserId(Integer sourceId, String userIdentifier) {
    Enrollment source =
        enrollmentRepository
            .findById(sourceId)
            .orElseThrow(() -> new ResourceNotFoundException("Enrollment", sourceId));
    validateSource(source);
    String normalized = userIdentifier.trim();
    return !normalized.isEmpty()
        && enrollmentRepository.existsByIntegrationIdAndUserIdentifierAndStatusAndActive(
            source.getIntegrationId(), normalized, EnrollmentStatus.VERIFIED, true);
  }

  /**
   * Creates a new invitation that replaces {@code sourceId}.
   *
   * <p>The caller has already checked {@code canAccessEnrollment}. This method re-reads the source
   * under the row lock and refuses anything that is not a revoked, non-system, non-admin enrollment
   * without a live replacement. The status is the committed value: when this persistence context
   * already holds the row, {@link EntityManager#refresh} reloads it after the lock so an earlier
   * read cannot keep a stale status (#1793 tracks the same pattern on other paths).
   *
   * @param sourceId the revoked enrollment
   * @param request edited identity fields and the mandatory reason (the reason is audited by the
   *     controller, not stored on the row)
   * @param principal the operator, used as {@code createdByAdminId}
   * @return the committed new enrollment
   * @throws ResourceNotFoundException when the source disappeared before the lock
   * @throws SystemIntegrationEnrollmentCreationException when the source is on the system
   *     integration
   * @throws EnrollmentLinkedAsAdminException when the source is an administrator's enrollment
   * @throws ReenrollSourceNotRevokedException when the locked status is not REVOKED
   * @throws ReenrollReplacementPendingException when a live replacement of this source exists
   * @throws ReenrollPendingNameConflictException when a same-name pending invitation exists
   *     (best-effort)
   */
  @Transactional
  public EnrollmentReenrollResult reenroll(
      Integer sourceId, EnrollmentReenrollRequestDto request, AdminPrincipal principal) {
    Enrollment source =
        enrollmentRepository
            .findAndLockById(sourceId)
            .orElseThrow(() -> new ResourceNotFoundException("Enrollment", sourceId));
    if (entityManager.contains(source)) {
      entityManager.refresh(source);
    }
    validateSource(source);

    OffsetDateTime now = OffsetDateTime.now();
    Optional<Integer> liveReplacement = enrollmentRepository.findLiveReplacementId(sourceId, now);
    if (liveReplacement.isPresent()) {
      throw new ReenrollReplacementPendingException(
          liveReplacement.get(),
          "A re-enrollment invitation is already pending for this enrollment.");
    }

    String name = request.name().trim();
    Optional<Integer> sameName =
        enrollmentRepository.findPendingSameNameId(source.getIntegrationId(), name, now);
    if (sameName.isPresent()) {
      throw new ReenrollPendingNameConflictException(
          sameName.get(), "An invitation with this name is already pending on this integration.");
    }

    EnrollmentCreateRequest createRequest = new EnrollmentCreateRequest();
    createRequest.setIntegrationId(source.getIntegrationId());
    createRequest.setName(name);
    createRequest.setContactEmail(request.contactEmail());
    createRequest.setContactPhoneNumber(request.contactPhoneNumber());
    createRequest.setUserIdentifier(request.userIdentifier());
    createRequest.setExpiresAt(request.expiresAt());
    createRequest.setCreatedByAdminId(principal != null ? principal.adminId() : null);
    createRequest.setReplacesEnrollmentId(sourceId);

    logger.info(
        "Re-enrolling enrollment {} on integration {}", sourceId, source.getIntegrationId());

    EnrollmentCreateResponse response = enrollmentService.create(createRequest);
    logger.info(
        "Re-enrolled enrollment {} as {} ({})",
        sourceId,
        response.getEnrollmentId(),
        LogSanitizer.sanitizeForLog(name));
    return new EnrollmentReenrollResult(response, source.getIntegrationId(), sourceId, name);
  }

  private void validateSource(Enrollment source) {
    Integration integration =
        integrationRepository
            .findById(source.getIntegrationId())
            .orElseThrow(
                () -> new ResourceNotFoundException("Integration", source.getIntegrationId()));
    if (Boolean.TRUE.equals(integration.getIsSystemIntegration())) {
      throw new SystemIntegrationEnrollmentCreationException(
          "Cannot re-enroll an enrollment of the system integration. System integrations are"
              + " reserved for administrator authentication.");
    }
    if (adminRepository.findByEnrollmentId(source.getEnrollmentId()).isPresent()) {
      throw new EnrollmentLinkedAsAdminException(
          "Enrollment cannot be re-enrolled because it is linked to an administrator. Use the"
              + " recovery flow to reset that administrator enrollment first.");
    }
    if (source.getStatus() != EnrollmentStatus.REVOKED) {
      throw new ReenrollSourceNotRevokedException(
          "Only a revoked enrollment can be re-enrolled. Current status: " + source.getStatus());
    }
  }
}
