/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AdminAuthServiceLoginAntiEnumerationTest
 * Description: Verifies the admin login decoy is indistinguishable from a real attempt (SEC-006).
 */

package org.ezkey.admin.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.ezkey.admin.config.AdminSecurityProperties;
import org.ezkey.admin.config.AdminTokenRotationProperties;
import org.ezkey.admin.dto.request.AdminLoginRequestDto;
import org.ezkey.admin.dto.response.AdminLoginResponseDto;
import org.ezkey.admin.exception.AdminAuthenticationException;
import org.ezkey.admin.exception.AdminAuthenticationExpiredException;
import org.ezkey.authattempt.domain.AuthAttemptCreateResponse;
import org.ezkey.authattempt.domain.AuthAttemptStatus;
import org.ezkey.authattempt.domain.entity.AuthAttempt;
import org.ezkey.authattempt.domain.repository.AuthAttemptRepository;
import org.ezkey.authattempt.service.AuthAttemptCreateLock;
import org.ezkey.authattempt.service.AuthAttemptPendingService;
import org.ezkey.authattempt.service.AuthAttemptRespondService;
import org.ezkey.authattempt.service.AuthAttemptService;
import org.ezkey.authattempt.service.AuthAttemptWaitService;
import org.ezkey.config.EzkeyCoreProperties;
import org.ezkey.enrollment.domain.entity.Enrollment;
import org.ezkey.enrollment.domain.repository.EnrollmentRepository;
import org.ezkey.exception.AuthenticationExceptionHandler;
import org.ezkey.integration.domain.entity.EzkeyAdmin;
import org.ezkey.integration.domain.entity.EzkeyAdmin.AdminType;
import org.ezkey.integration.domain.entity.Tenant;
import org.ezkey.integration.domain.repository.AdminTokenRepository;
import org.ezkey.integration.domain.repository.EzkeyAdminRepository;
import org.ezkey.integration.domain.repository.IntegrationRepository;
import org.ezkey.security.SensitiveDataHasher;
import org.ezkey.service.EntityEligibilityService;
import org.ezkey.signature.SignatureService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Runs the real {@link AuthAttemptService}, {@link AuthAttemptWaitService} and {@link
 * AdminLoginDecoy} on a fake clock that the sleeper advances, so a real attempt and the decoy are
 * compared on the same time base without measuring wall-clock durations (#1586 A6).
 */
@ExtendWith(MockitoExtension.class)
class AdminAuthServiceLoginAntiEnumerationTest {

  private static final int REAL_ATTEMPT_ID = 41;
  private static final int REAL_ENROLLMENT_ID = 5;
  private static final String REAL_SECRET = "real-waiter-secret";
  private static final int REAL_CHALLENGE = 57;
  private static final long ONE_SECOND_MS = 1_000L;
  private static final long SUPERSEDE_AFTER_MS = 3 * ONE_SECOND_MS;
  private static final long QUERY_COST_MS = 25L;

  @Mock private EzkeyAdminRepository adminRepository;
  @Mock private AdminTokenRepository tokenRepository;
  @Mock private AdminTokenRotationProperties rotationProperties;
  @Mock private AuthAttemptRepository authAttemptRepository;
  @Mock private AdminAuthAttemptTxHelper authAttemptTxHelper;
  @Mock private EntityEligibilityService eligibilityService;
  @Mock private EntityManager entityManager;
  @Mock private EnrollmentRepository enrollmentRepository;
  @Mock private AuthAttemptPendingService pendingService;
  @Mock private AuthAttemptRespondService respondService;
  @Mock private IntegrationRepository integrationRepository;
  @Mock private AuthAttemptCreateLock createLock;
  @Mock private PlatformTransactionManager transactionManager;

  /** Ways a client can get the challenge code wrong on {@code passwordless-wait}. */
  enum ChallengeMistake {
    WRONG,
    MISSING,
    UNEXPECTED
  }

  private static final String SHARED_DECOY_SECRET =
      Base64.getEncoder()
          .encodeToString(
              new byte[] {
                1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16,
                17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32
              });

  private final EzkeyCoreProperties coreProperties = new EzkeyCoreProperties();
  private final AtomicLong sequence = new AtomicLong(1_000);
  private FakeClock clock;
  private AuthAttemptService authAttemptService;
  private AdminAuthService adminAuthService;

  @BeforeEach
  void setUp() {
    clock = new FakeClock(Instant.now());
    AuthAttemptWaitService waitService =
        new AuthAttemptWaitService(
            authAttemptRepository, clock, clock::advance, transactionManager);
    authAttemptService =
        new AuthAttemptService(
            authAttemptRepository,
            enrollmentRepository,
            new SignatureService(),
            coreProperties,
            pendingService,
            respondService,
            waitService,
            integrationRepository,
            createLock,
            clock);
    adminAuthService = replica(decoyKey(SHARED_DECOY_SECRET));
    lenient()
        .when(authAttemptRepository.reserveNextAuthAttemptId())
        .thenAnswer(invocation -> sequence.incrementAndGet());
  }

  @Test
  @DisplayName("authenticate returns indistinguishable pending response for unknown username")
  void authenticateRejectsUnknownUsernameWithGenericMessage() {
    when(adminRepository.findByUsernameWithEnrollment("ghost")).thenReturn(Optional.empty());

    AdminLoginResponseDto response =
        adminAuthService.authenticate(new AdminLoginRequestDto("ghost", false, true));

    assertFalse(response.success());
    assertEquals("pending", response.status());
    assertEquals(Integer.valueOf(1_001), response.authAttemptId());
    assertNotNull(response.waiterSecret());
    assertNull(response.username());
    assertNull(response.adminType());
    verify(authAttemptTxHelper, never()).createAuthAttempt(any());
  }

  @Test
  @DisplayName("authenticate returns indistinguishable pending response for deactivated account")
  void authenticateRejectsInactiveAccountWithGenericMessage() {
    EzkeyAdmin admin = activeAdmin("inactive.admin");
    admin.setActive(false);
    when(adminRepository.findByUsernameWithEnrollment("inactive.admin"))
        .thenReturn(Optional.of(admin));

    AdminLoginResponseDto response =
        adminAuthService.authenticate(new AdminLoginRequestDto("inactive.admin", false, true));

    assertFalse(response.success());
    assertEquals("pending", response.status());
    assertNotNull(response.authAttemptId());
    assertNull(response.username());
    verify(authAttemptTxHelper, never()).createAuthAttempt(any());
  }

  @Test
  @DisplayName("authenticate returns indistinguishable pending response for inactive tenant")
  void authenticateRejectsInactiveTenantWithGenericMessage() {
    EzkeyAdmin admin = activeAdmin("tenant.blocked");
    Tenant tenant = new Tenant();
    tenant.setActive(false);
    admin.setTenant(tenant);
    when(adminRepository.findByUsernameWithEnrollment("tenant.blocked"))
        .thenReturn(Optional.of(admin));

    AdminLoginResponseDto response =
        adminAuthService.authenticate(new AdminLoginRequestDto("tenant.blocked", false, true));

    assertFalse(response.success());
    assertEquals("pending", response.status());
    assertNotNull(response.authAttemptId());
    verify(authAttemptTxHelper, never()).createAuthAttempt(any());
  }

  @Test
  @DisplayName("authenticate returns indistinguishable pending response without enrollment")
  void authenticateRejectsMissingEnrollmentWithGenericMessage() {
    EzkeyAdmin admin = activeAdmin("no.device");
    admin.setEnrollment(null);
    when(adminRepository.findByUsernameWithEnrollment("no.device")).thenReturn(Optional.of(admin));

    AdminLoginResponseDto response =
        adminAuthService.authenticate(new AdminLoginRequestDto("no.device", false, true));

    assertFalse(response.success());
    assertEquals("pending", response.status());
    assertNotNull(response.authAttemptId());
    verify(authAttemptTxHelper, never()).createAuthAttempt(any());
  }

  @Test
  @DisplayName("authenticate returns indistinguishable pending response for unbound enrollment")
  void authenticateRejectsUnboundEnrollmentWithGenericMessage() {
    EzkeyAdmin admin = activeAdmin("unbound.device");
    Enrollment enrollment = new Enrollment();
    enrollment.setDevicePublicKey(null);
    admin.setEnrollment(enrollment);
    when(adminRepository.findByUsernameWithEnrollment("unbound.device"))
        .thenReturn(Optional.of(admin));

    AdminLoginResponseDto response =
        adminAuthService.authenticate(new AdminLoginRequestDto("unbound.device", false, true));

    assertFalse(response.success());
    assertEquals("pending", response.status());
    assertNotNull(response.authAttemptId());
    verify(authAttemptTxHelper, never()).createAuthAttempt(any());
  }

  @Test
  @DisplayName("decoy listener receives the internal refusal reason (#1586 A10)")
  void decoyListenerReceivesInternalReason() {
    when(adminRepository.findByUsernameWithEnrollment("ghost")).thenReturn(Optional.empty());
    List<String> reasons = new ArrayList<>();

    adminAuthService.authenticate(new AdminLoginRequestDto("ghost", false, true), reasons::add);

    assertEquals(List.of("unknown username"), reasons);
  }

  @Test
  @DisplayName("decoy and real challenge responses share one template (#1586 A1)")
  void decoyAndRealChallengeResponsesShareTemplate() {
    EzkeyAdmin admin = realGlobalAdmin("real.admin");
    when(adminRepository.findByUsernameWithEnrollment("real.admin")).thenReturn(Optional.of(admin));
    when(authAttemptTxHelper.createAuthAttempt(any())).thenReturn(createResponse(57));
    when(adminRepository.findByUsernameWithEnrollment("ghost")).thenReturn(Optional.empty());

    AdminLoginResponseDto real =
        adminAuthService.authenticate(new AdminLoginRequestDto("real.admin", true, true));
    AdminLoginResponseDto decoy =
        adminAuthService.authenticate(new AdminLoginRequestDto("ghost", true, true));

    assertEquals(template(real), template(decoy));
    assertEquals(real.success(), decoy.success());
    assertEquals(real.status(), decoy.status());
    assertEquals(real.username(), decoy.username());
    assertEquals(real.adminType(), decoy.adminType());
    assertEquals(real.waiterSecret().length(), decoy.waiterSecret().length());
    assertEquals(
        Duration.between(clock.now(), real.expiresAt()),
        Duration.between(clock.now(), decoy.expiresAt()));
  }

  @ParameterizedTest(name = "challenge digits = {0}")
  @ValueSource(ints = {2, 6})
  @DisplayName("decoy challenge code uses the configured digit count (#1586 A2)")
  void decoyChallengeCodeUsesConfiguredDigits(int digits) {
    coreProperties.getAuthAttempt().setChallengeDigits(digits);
    when(adminRepository.findByUsernameWithEnrollment("ghost")).thenReturn(Optional.empty());

    for (int i = 0; i < 25; i++) {
      AdminLoginResponseDto decoy =
          adminAuthService.authenticate(new AdminLoginRequestDto("ghost", true, true));
      assertEquals(digits, String.valueOf(decoy.challengeCode()).length());
    }
  }

  @Test
  @DisplayName("wait on a decoy ends like a real expiry, same exception, within 1 s (#1586 A4)")
  void waitOnDecoyEndsLikeRealExpiry() {
    stubPendingRealAttempt();
    long realStart = clock.millis();
    AdminAuthenticationExpiredException realFailure =
        assertThrows(
            AdminAuthenticationExpiredException.class,
            () -> adminAuthService.waitForPasswordlessAuth(REAL_ATTEMPT_ID, null, REAL_SECRET));
    long realElapsed = clock.millis() - realStart;

    when(adminRepository.findByUsernameWithEnrollment("ghost")).thenReturn(Optional.empty());
    AdminLoginResponseDto decoy =
        adminAuthService.authenticate(new AdminLoginRequestDto("ghost", false, true));
    long decoyStart = clock.millis();
    AdminAuthenticationExpiredException decoyFailure =
        assertThrows(
            AdminAuthenticationExpiredException.class,
            () ->
                adminAuthService.waitForPasswordlessAuth(
                    decoy.authAttemptId(), null, decoy.waiterSecret()));
    long decoyElapsed = clock.millis() - decoyStart;

    assertEquals(realFailure.getMessage(), decoyFailure.getMessage());
    assertTrue(
        Math.abs(realElapsed - decoyElapsed) <= ONE_SECOND_MS,
        "real " + realElapsed + " ms vs decoy " + decoyElapsed + " ms");
    assertTrue(decoyElapsed >= 120 * ONE_SECOND_MS, "decoy ended before its expiry");
  }

  @Test
  @DisplayName(
      "R9: a full wait ends at the expiry on both paths, even when each real poll costs time")
  void fullWaitEndsAtExpiryOnBothPathsWhenRealPollsCostTime() {
    AuthAttempt attempt = stubPendingRealAttempt(null);
    lenient()
        .when(authAttemptRepository.findById(REAL_ATTEMPT_ID))
        .thenAnswer(invocation -> {
          clock.advance(QUERY_COST_MS);
          return Optional.of(attempt);
        });
    assertThrows(
        AdminAuthenticationExpiredException.class,
        () -> adminAuthService.waitForPasswordlessAuth(REAL_ATTEMPT_ID, null, REAL_SECRET));
    long realPastExpiry = clock.millis() - attempt.getExpiresAt().toInstant().toEpochMilli();

    when(adminRepository.findByUsernameWithEnrollment("ghost")).thenReturn(Optional.empty());
    AdminLoginResponseDto decoy =
        adminAuthService.authenticate(new AdminLoginRequestDto("ghost", false, true));
    assertNotNull(decoy.expiresAt());
    assertThrows(
        AdminAuthenticationExpiredException.class,
        () ->
            adminAuthService.waitForPasswordlessAuth(
                decoy.authAttemptId(), null, decoy.waiterSecret()));
    long decoyPastExpiry = clock.millis() - decoy.expiresAt().toInstant().toEpochMilli();

    long oneFinalPoll = 2 * QUERY_COST_MS;
    assertTrue(
        realPastExpiry >= 0 && realPastExpiry <= oneFinalPoll,
        "real wait ended " + realPastExpiry + " ms after its expiry");
    assertTrue(
        decoyPastExpiry >= 0 && decoyPastExpiry <= oneFinalPoll,
        "decoy wait ended " + decoyPastExpiry + " ms after its expiry");
  }

  @Test
  @DisplayName("blocking decoy waits and fails like a real unanswered attempt (#1586 A5)")
  void blockingDecoyEndsWithSameTimeoutAsRealAttempt() {
    EzkeyAdmin admin = realGlobalAdmin("real.admin");
    when(adminRepository.findByUsernameWithEnrollment("real.admin")).thenReturn(Optional.of(admin));
    when(authAttemptTxHelper.createAuthAttempt(any())).thenReturn(createResponse(null));
    stubPendingRealAttempt();
    long realStart = clock.millis();
    AdminAuthenticationExpiredException realFailure =
        assertThrows(
            AdminAuthenticationExpiredException.class,
            () ->
                adminAuthService.authenticate(
                    new AdminLoginRequestDto("real.admin", false, false)));
    long realElapsed = clock.millis() - realStart;

    when(adminRepository.findByUsernameWithEnrollment("ghost")).thenReturn(Optional.empty());
    long decoyStart = clock.millis();
    AdminAuthenticationExpiredException decoyFailure =
        assertThrows(
            AdminAuthenticationExpiredException.class,
            () -> adminAuthService.authenticate(new AdminLoginRequestDto("ghost", false, false)));
    long decoyElapsed = clock.millis() - decoyStart;

    assertEquals(realFailure.getMessage(), decoyFailure.getMessage());
    assertTrue(
        Math.abs(realElapsed - decoyElapsed) <= ONE_SECOND_MS,
        "real " + realElapsed + " ms vs decoy " + decoyElapsed + " ms");
  }

  @Test
  @DisplayName("decoy wait with a wrong secret, id or code fails at once like an unknown attempt")
  void decoyWaitWithWrongSecretOrCodeFailsImmediately() {
    when(adminRepository.findByUsernameWithEnrollment("ghost")).thenReturn(Optional.empty());
    AdminLoginResponseDto decoy =
        adminAuthService.authenticate(new AdminLoginRequestDto("ghost", true, true));
    Integer id = decoy.authAttemptId();
    Integer code = decoy.challengeCode();
    String secret = decoy.waiterSecret();
    Integer wrongCode = code == 99 ? 10 : code + 1;
    long start = clock.millis();

    assertThrows(
        AdminAuthenticationException.class,
        () -> adminAuthService.waitForPasswordlessAuth(id, wrongCode, secret));
    assertThrows(
        AdminAuthenticationException.class,
        () -> adminAuthService.waitForPasswordlessAuth(id, null, secret));
    assertThrows(
        AdminAuthenticationException.class,
        () -> adminAuthService.waitForPasswordlessAuth(id + 1, code, secret));
    assertThrows(
        AdminAuthenticationException.class,
        () -> adminAuthService.waitForPasswordlessAuth(id, code, REAL_SECRET));

    assertEquals(0L, clock.millis() - start);
  }

  @Test
  @DisplayName("replicas sharing the decoy key: wait and cancel on B end like a real attempt (R8)")
  void decoyIssuedOnOneReplicaEndsLikeRealAttemptOnAnotherWithSharedKey() {
    AdminAuthService replicaB = replica(decoyKey(SHARED_DECOY_SECRET));
    when(adminRepository.findByUsernameWithEnrollment("ghost")).thenReturn(Optional.empty());
    AdminLoginResponseDto decoy =
        adminAuthService.authenticate(new AdminLoginRequestDto("ghost", true, true));

    long start = clock.millis();
    AdminAuthenticationExpiredException failure =
        assertThrows(
            AdminAuthenticationExpiredException.class,
            () ->
                replicaB.waitForPasswordlessAuth(
                    decoy.authAttemptId(), decoy.challengeCode(), decoy.waiterSecret()));

    assertEquals(AdminAuthService.EXPIRED_MESSAGE, failure.getMessage());
    assertTrue(clock.millis() - start >= 120 * ONE_SECOND_MS, "decoy ended before its expiry");
    AdminLoginResponseDto second =
        adminAuthService.authenticate(new AdminLoginRequestDto("ghost", false, true));
    replicaB.cancelPasswordlessAuth(second.authAttemptId(), second.waiterSecret());
  }

  @Test
  @DisplayName("replicas with different decoy keys refuse each other's waiter secret (R8)")
  void decoyIssuedOnOneReplicaIsRefusedByAnotherWithDifferentKey() {
    byte[] otherSecret = new byte[32];
    Arrays.fill(otherSecret, (byte) 7);
    AdminAuthService replicaB = replica(decoyKey(Base64.getEncoder().encodeToString(otherSecret)));
    when(adminRepository.findByUsernameWithEnrollment("ghost")).thenReturn(Optional.empty());
    AdminLoginResponseDto decoy =
        adminAuthService.authenticate(new AdminLoginRequestDto("ghost", false, true));
    long start = clock.millis();

    assertThrows(
        AdminAuthenticationException.class,
        () -> replicaB.waitForPasswordlessAuth(decoy.authAttemptId(), null, decoy.waiterSecret()));
    assertThrows(
        AdminAuthenticationException.class,
        () -> replicaB.cancelPasswordlessAuth(decoy.authAttemptId(), decoy.waiterSecret()));
    assertEquals(0L, clock.millis() - start);
  }

  @Test
  @DisplayName("cancelled decoy: cancel succeeds and a later wait ends expired at once")
  void cancelledDecoyEndsExpiredLikeCancelledRealAttempt() {
    when(adminRepository.findByUsernameWithEnrollment("ghost")).thenReturn(Optional.empty());
    AdminLoginResponseDto decoy =
        adminAuthService.authenticate(new AdminLoginRequestDto("ghost", false, true));

    adminAuthService.cancelPasswordlessAuth(decoy.authAttemptId(), decoy.waiterSecret());
    long start = clock.millis();
    AdminAuthenticationExpiredException failure =
        assertThrows(
            AdminAuthenticationExpiredException.class,
            () ->
                adminAuthService.waitForPasswordlessAuth(
                    decoy.authAttemptId(), null, decoy.waiterSecret()));

    assertEquals(AdminAuthService.EXPIRED_MESSAGE, failure.getMessage());
    assertEquals(0L, clock.millis() - start);
    assertThrows(
        AdminAuthenticationException.class,
        () -> adminAuthService.cancelPasswordlessAuth(decoy.authAttemptId(), REAL_SECRET));
  }

  @ParameterizedTest(name = "blocking login = {0}")
  @ValueSource(booleans = {true, false})
  @DisplayName(
      "a new login for the same name ends a waiting decoy like a superseded real attempt (#1586"
          + " R3)")
  void supersededDecoyEndsLikeSupersededRealAttempt(boolean blocking) {
    stubPendingRealAttempt();
    if (blocking) {
      when(adminRepository.findByUsernameWithEnrollment("real.admin"))
          .thenReturn(Optional.of(realGlobalAdmin("real.admin")));
      when(authAttemptTxHelper.createAuthAttempt(any())).thenReturn(createResponse(null));
    }
    when(adminRepository.findByUsernameWithEnrollment("ghost")).thenReturn(Optional.empty());
    long realStart = clock.millis();
    AuthAttempt newer = new AuthAttempt();
    newer.setAuthAttemptId(REAL_ATTEMPT_ID + 1);
    when(authAttemptRepository.findNewerAttemptByEnrollmentId(eq(REAL_ENROLLMENT_ID), any()))
        .thenAnswer(_ ->
            clock.millis() >= realStart + SUPERSEDE_AFTER_MS
                ? Optional.of(newer)
                : Optional.empty());

    AdminAuthenticationExpiredException realFailure =
        assertThrows(
            AdminAuthenticationExpiredException.class,
            () -> {
              if (blocking) {
                adminAuthService.authenticate(new AdminLoginRequestDto("real.admin", false, false));
              } else {
                adminAuthService.waitForPasswordlessAuth(REAL_ATTEMPT_ID, null, REAL_SECRET);
              }
            });
    long realElapsed = clock.millis() - realStart;

    AdminLoginResponseDto decoy =
        blocking
            ? null
            : adminAuthService.authenticate(new AdminLoginRequestDto("ghost", false, true));
    long decoyStart = clock.millis();
    clock.schedule(
        SUPERSEDE_AFTER_MS,
        () -> adminAuthService.authenticate(new AdminLoginRequestDto("ghost", false, true)));
    AdminAuthenticationExpiredException decoyFailure =
        assertThrows(
            AdminAuthenticationExpiredException.class,
            () -> {
              if (blocking) {
                adminAuthService.authenticate(new AdminLoginRequestDto("ghost", false, false));
              } else {
                adminAuthService.waitForPasswordlessAuth(
                    decoy.authAttemptId(), null, decoy.waiterSecret());
              }
            });
    long decoyElapsed = clock.millis() - decoyStart;

    assertEquals(
        4 * ONE_SECOND_MS, realElapsed, "real attempt sees the newer one at its next poll");
    assertEquals(realElapsed, decoyElapsed);
    MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/admin/auth/login");
    AuthenticationExceptionHandler handler = new AuthenticationExceptionHandler();
    ResponseEntity<ProblemDetail> realBody =
        handler.handleAdminAuthenticationExpiredException(realFailure, request);
    ResponseEntity<ProblemDetail> decoyBody =
        handler.handleAdminAuthenticationExpiredException(decoyFailure, request);
    assertEquals(realBody.getStatusCode(), decoyBody.getStatusCode());
    assertEquals(realBody.getBody(), decoyBody.getBody());
  }

  @ParameterizedTest(name = "{0} challenge code")
  @EnumSource(ChallengeMistake.class)
  @DisplayName(
      "a wrong, missing or unexpected challenge code gets the same 401 body on a decoy (#1586 R1)")
  void challengeMistakeGetsSameBodyOnDecoyAndRealAttempt(ChallengeMistake mistake) {
    boolean challenge = mistake != ChallengeMistake.UNEXPECTED;
    stubPendingRealAttempt(challenge ? REAL_CHALLENGE : null);
    when(adminRepository.findByUsernameWithEnrollment("ghost")).thenReturn(Optional.empty());
    AdminLoginResponseDto decoy =
        adminAuthService.authenticate(new AdminLoginRequestDto("ghost", challenge, true));

    AdminAuthenticationException realFailure =
        assertThrows(
            AdminAuthenticationException.class,
            () ->
                adminAuthService.waitForPasswordlessAuth(
                    REAL_ATTEMPT_ID,
                    mistaken(mistake, challenge ? REAL_CHALLENGE : null),
                    REAL_SECRET));
    AdminAuthenticationException decoyFailure =
        assertThrows(
            AdminAuthenticationException.class,
            () ->
                adminAuthService.waitForPasswordlessAuth(
                    decoy.authAttemptId(),
                    mistaken(mistake, decoy.challengeCode()),
                    decoy.waiterSecret()));

    assertEquals(realFailure.getClass(), decoyFailure.getClass());
    ResponseEntity<ProblemDetail> realBody = problem(realFailure);
    ResponseEntity<ProblemDetail> decoyBody = problem(decoyFailure);
    assertEquals(realBody.getStatusCode(), decoyBody.getStatusCode());
    assertEquals(realBody.getBody(), decoyBody.getBody());
  }

  private static Integer mistaken(ChallengeMistake mistake, Integer issuedCode) {
    return switch (mistake) {
      case WRONG -> issuedCode + 1;
      case MISSING -> null;
      case UNEXPECTED -> REAL_CHALLENGE;
    };
  }

  private static ResponseEntity<ProblemDetail> problem(AdminAuthenticationException failure) {
    MockHttpServletRequest request =
        new MockHttpServletRequest("POST", "/api/v1/admin/auth/passwordless-wait");
    return new AuthenticationExceptionHandler()
        .handleAdminAuthenticationException(failure, request);
  }

  private AdminAuthService replica(AdminLoginDecoyKey decoyKey) {
    AdminLoginDecoy loginDecoy =
        new AdminLoginDecoy(
            authAttemptService, authAttemptRepository, clock, clock::advance, decoyKey);
    return new AdminAuthService(
        adminRepository,
        tokenRepository,
        rotationProperties,
        authAttemptService,
        authAttemptRepository,
        authAttemptTxHelper,
        loginDecoy,
        eligibilityService,
        entityManager,
        transactionManager);
  }

  private static AdminLoginDecoyKey decoyKey(String base64Secret) {
    AdminSecurityProperties properties = new AdminSecurityProperties();
    properties.setLoginDecoyKey(base64Secret);
    return new AdminLoginDecoyKey(properties, Optional.empty());
  }

  private void stubPendingRealAttempt() {
    stubPendingRealAttempt(null);
  }

  private AuthAttempt stubPendingRealAttempt(Integer challenge) {
    AuthAttempt attempt = new AuthAttempt();
    attempt.setAuthAttemptChallenge(challenge);
    attempt.setAuthAttemptId(REAL_ATTEMPT_ID);
    attempt.setEnrollmentId(REAL_ENROLLMENT_ID);
    attempt.setAuthAttemptStatus(AuthAttemptStatus.PENDING);
    attempt.setCreatedAt(clock.now());
    attempt.setExpiresAt(clock.now().plusSeconds(120));
    attempt.setWaiterSecretHash(SensitiveDataHasher.sha256Hex(REAL_SECRET));
    lenient()
        .when(authAttemptRepository.findById(REAL_ATTEMPT_ID))
        .thenReturn(Optional.of(attempt));
    lenient()
        .when(adminRepository.findByEnrollmentId(REAL_ENROLLMENT_ID))
        .thenReturn(Optional.of(realGlobalAdmin("real.admin")));
    return attempt;
  }

  private AuthAttemptCreateResponse createResponse(Integer challengeCode) {
    AuthAttemptCreateResponse response = new AuthAttemptCreateResponse();
    response.setAuthAttemptId(REAL_ATTEMPT_ID);
    response.setAuthAttemptChallenge(challengeCode);
    response.setCreatedAt(clock.now());
    response.setTimeoutSeconds(120);
    response.setExpiresAt(clock.now().plusSeconds(120));
    return response;
  }

  private static String template(AdminLoginResponseDto response) {
    return response.message().replace(String.valueOf(response.challengeCode()), "<code>");
  }

  private static EzkeyAdmin realGlobalAdmin(String username) {
    EzkeyAdmin admin = new EzkeyAdmin(username, AdminType.GLOBAL_ADMIN);
    admin.setActive(true);
    admin.setChallengeRequired(false);
    Enrollment enrollment = new Enrollment();
    enrollment.setEnrollmentId(REAL_ENROLLMENT_ID);
    enrollment.setDevicePublicKey("device-public-key");
    admin.setEnrollment(enrollment);
    return admin;
  }

  private static EzkeyAdmin activeAdmin(String username) {
    EzkeyAdmin admin = new EzkeyAdmin(username, AdminType.TENANT_ADMIN);
    admin.setActive(true);
    Enrollment enrollment = new Enrollment();
    enrollment.setDevicePublicKey("device-public-key");
    admin.setEnrollment(enrollment);
    return admin;
  }

  /**
   * UTC clock that only moves when the sleeper advances it, running scheduled actions on the way.
   */
  private static final class FakeClock extends Clock {

    private record Scheduled(Instant at, Runnable action) {}

    private final List<Scheduled> scheduled = new ArrayList<>();
    private Instant instant;

    FakeClock(Instant start) {
      this.instant = start;
    }

    void schedule(long afterMillis, Runnable action) {
      scheduled.add(new Scheduled(instant.plusMillis(afterMillis), action));
      scheduled.sort(Comparator.comparing(Scheduled::at));
    }

    void advance(long millis) {
      Instant target = instant.plusMillis(millis);
      while (!scheduled.isEmpty() && !scheduled.get(0).at().isAfter(target)) {
        Scheduled next = scheduled.remove(0);
        instant = next.at();
        next.action().run();
      }
      instant = target;
    }

    OffsetDateTime now() {
      return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return instant;
    }
  }
}
