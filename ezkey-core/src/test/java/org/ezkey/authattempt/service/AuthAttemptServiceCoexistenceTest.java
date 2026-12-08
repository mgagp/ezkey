/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AuthAttemptServiceCoexistenceTest
 * Description: Attempts coexist up to a cap, with distinct codes, and a create at the cap is refused (#1652).
 */

package org.ezkey.authattempt.service;

import static java.util.stream.Collectors.toSet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.ezkey.authattempt.domain.AuthAttemptCreateRequest;
import org.ezkey.authattempt.domain.AuthAttemptCreateResponse;
import org.ezkey.authattempt.domain.AuthAttemptStatus;
import org.ezkey.authattempt.domain.entity.AuthAttempt;
import org.ezkey.authattempt.domain.repository.AuthAttemptRepository;
import org.ezkey.config.EzkeyCoreProperties;
import org.ezkey.enrollment.domain.EnrollmentStatus;
import org.ezkey.enrollment.domain.entity.Enrollment;
import org.ezkey.enrollment.domain.repository.EnrollmentRepository;
import org.ezkey.exception.auth.AuthAttemptPendingExistsException;
import org.ezkey.signature.SignatureService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Create rules of ADR-0021 phase 5: no attempt ends another, at most {@code
 * max-live-per-enrollment} live attempts per enrollment, live codes distinct, a refusal at the cap
 * carries the earliest expiry.
 *
 * @since 2026
 */
@DisplayName("AuthAttemptService coexistence and cap (#1652)")
class AuthAttemptServiceCoexistenceTest {

  private static final int ENROLLMENT_ID = 7;
  private static final OffsetDateTime NOW =
      OffsetDateTime.of(2026, 12, 7, 12, 0, 0, 0, ZoneOffset.UTC);

  private AuthAttemptRepository repository;
  private SignatureService signatureService;
  private AuthAttemptService service;

  @BeforeEach
  void setUp() {
    repository = mock(AuthAttemptRepository.class);
    signatureService = mock(SignatureService.class);
    EnrollmentRepository enrollments = mock(EnrollmentRepository.class);
    Enrollment enrollment = new Enrollment();
    enrollment.setEnrollmentId(ENROLLMENT_ID);
    enrollment.setActive(true);
    enrollment.setStatus(EnrollmentStatus.VERIFIED);
    when(enrollments.findById(ENROLLMENT_ID)).thenReturn(Optional.of(enrollment));
    when(signatureService.generateProofToken()).thenReturn("proof");
    AtomicInteger ids = new AtomicInteger(100);
    when(repository.save(any(AuthAttempt.class)))
        .thenAnswer(invocation -> {
          AuthAttempt saved = invocation.getArgument(0);
          saved.setAuthAttemptId(ids.incrementAndGet());
          return saved;
        });
    service =
        new AuthAttemptService(
            repository,
            enrollments,
            signatureService,
            new EzkeyCoreProperties(),
            mock(AuthAttemptPendingService.class),
            mock(AuthAttemptRespondService.class),
            mock(AuthAttemptWaitService.class),
            mock(AuthAttemptCreateLock.class),
            Clock.fixed(Instant.from(NOW), ZoneOffset.UTC));
  }

  @Test
  @DisplayName("a create below the cap ends no attempt and draws a code no live attempt holds")
  void belowCap_endsNothing_andDrawsADistinctCode() {
    when(repository.findByEnrollmentIdAndStatusIn(any(), anyList()))
        .thenReturn(List.of(live(1, 42, 60), live(2, 17, 90)));
    AuthAttemptCreateResponse response = service.create(request());

    assertThat(response.getAuthAttemptChallenge()).isBetween(10, 99).isNotIn(42, 17);
    verify(repository, never()).updateStatusForMultipleAttempts(anyList(), any(), anyList());
  }

  @Test
  @DisplayName("a create at the cap is refused with the earliest expiry")
  void atCap_isRefused_withEarliestExpiry() {
    when(repository.findByEnrollmentIdAndStatusIn(any(), anyList()))
        .thenReturn(List.of(live(1, 42, 90), live(2, 17, 45), live(3, 63, 100)));

    assertThatThrownBy(() -> service.create(request()))
        .isInstanceOfSatisfying(
            AuthAttemptPendingExistsException.class,
            ex -> assertThat(ex.getRetryAfterSeconds()).isEqualTo(45L));

    verify(repository, never()).save(any(AuthAttempt.class));
  }

  @Test
  @DisplayName("an attempt past its expiry does not count: it is closed and the create succeeds")
  void staleAttempt_doesNotCountAgainstTheCap() {
    when(repository.findByEnrollmentIdAndStatusIn(any(), anyList()))
        .thenReturn(List.of(live(1, 42, 90), live(2, 17, 45), live(3, 63, -5)));

    AuthAttemptCreateResponse response = service.create(request());

    assertThat(response.getAuthAttemptChallenge()).isNotIn(42, 17);
    verify(repository)
        .updateStatusForMultipleAttempts(eq(List.of(3)), eq(AuthAttemptStatus.EXPIRED), anyList());
  }

  @Test
  @DisplayName("the cap is configurable: a cap of one refuses a second live attempt")
  void configuredCap_isApplied() {
    EzkeyCoreProperties properties = new EzkeyCoreProperties();
    properties.getAuthAttempt().setMaxLivePerEnrollment(1);
    EnrollmentRepository enrollments = mock(EnrollmentRepository.class);
    Enrollment enrollment = new Enrollment();
    enrollment.setEnrollmentId(ENROLLMENT_ID);
    enrollment.setActive(true);
    enrollment.setStatus(EnrollmentStatus.VERIFIED);
    when(enrollments.findById(ENROLLMENT_ID)).thenReturn(Optional.of(enrollment));
    AuthAttemptService capOne =
        new AuthAttemptService(
            repository,
            enrollments,
            signatureService,
            properties,
            mock(AuthAttemptPendingService.class),
            mock(AuthAttemptRespondService.class),
            mock(AuthAttemptWaitService.class),
            mock(AuthAttemptCreateLock.class),
            Clock.fixed(Instant.from(NOW), ZoneOffset.UTC));
    when(repository.findByEnrollmentIdAndStatusIn(any(), anyList()))
        .thenReturn(List.of(live(1, 42, 60)));

    assertThatThrownBy(() -> capOne.create(request()))
        .isInstanceOf(AuthAttemptPendingExistsException.class);
  }

  @Test
  @DisplayName("with a single free code left, the draw lands on it")
  void drawIsAmongTheFreeCodes() {
    Set<Integer> allButOne =
        IntStream.rangeClosed(10, 99).filter(code -> code != 57).boxed().collect(toSet());

    assertThat(service.generateChallengeDistinctFrom(allButOne)).isEqualTo(57);
  }

  // ------------------------------------------------------------------ helpers

  private static AuthAttempt live(int id, int code, int secondsUntilExpiry) {
    AuthAttempt attempt = new AuthAttempt();
    attempt.setAuthAttemptId(id);
    attempt.setEnrollmentId(ENROLLMENT_ID);
    attempt.setAuthAttemptStatus(AuthAttemptStatus.PENDING);
    attempt.setAuthAttemptChallenge(code);
    attempt.setCreatedAt(NOW.minusSeconds(30));
    attempt.setExpiresAt(NOW.plusSeconds(secondsUntilExpiry));
    return attempt;
  }

  private static AuthAttemptCreateRequest request() {
    AuthAttemptCreateRequest request = new AuthAttemptCreateRequest();
    request.setEnrollmentId(ENROLLMENT_ID);
    return request;
  }
}
