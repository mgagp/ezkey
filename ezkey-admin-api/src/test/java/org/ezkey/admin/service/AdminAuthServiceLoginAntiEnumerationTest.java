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
import org.ezkey.admin.exception.AdminAuthenticationWaitSliceElapsedException;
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
import org.ezkey.config.HttpRequestBudgetProperties;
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
    MISSING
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
        adminAuthService.authenticate(new AdminLoginRequestDto("ghost"));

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
        adminAuthService.authenticate(new AdminLoginRequestDto("inactive.admin"));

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
        adminAuthService.authenticate(new AdminLoginRequestDto("tenant.blocked"));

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
        adminAuthService.authenticate(new AdminLoginRequestDto("no.device"));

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
        adminAuthService.authenticate(new AdminLoginRequestDto("unbound.device"));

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

    adminAuthService.authenticate(new AdminLoginRequestDto("ghost"), reasons::add);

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
        adminAuthService.authenticate(new AdminLoginRequestDto("real.admin"));
    AdminLoginResponseDto decoy = adminAuthService.authenticate(new AdminLoginRequestDto("ghost"));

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
    for (int i = 0; i < 25; i++) {
      // One name per login: decoys of a single name stop at the live-attempt cap.
      String name = "ghost" + i;
      when(adminRepository.findByUsernameWithEnrollment(name)).thenReturn(Optional.empty());
      AdminLoginResponseDto decoy = adminAuthService.authenticate(new AdminLoginRequestDto(name));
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
            () ->
                adminAuthService.waitForPasswordlessAuth(
                    REAL_ATTEMPT_ID, REAL_CHALLENGE, REAL_SECRET));
    long realElapsed = clock.millis() - realStart;

    when(adminRepository.findByUsernameWithEnrollment("ghost")).thenReturn(Optional.empty());
    AdminLoginResponseDto decoy = adminAuthService.authenticate(new AdminLoginRequestDto("ghost"));
    long decoyStart = clock.millis();
    AdminAuthenticationExpiredException decoyFailure =
        assertThrows(
            AdminAuthenticationExpiredException.class,
            () ->
                adminAuthService.waitForPasswordlessAuth(
                    decoy.authAttemptId(), decoy.challengeCode(), decoy.waiterSecret()));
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
    AuthAttempt attempt = stubPendingRealAttempt(REAL_CHALLENGE);
    lenient()
        .when(authAttemptRepository.findById(REAL_ATTEMPT_ID))
        .thenAnswer(invocation -> {
          clock.advance(QUERY_COST_MS);
          return Optional.of(attempt);
        });
    assertThrows(
        AdminAuthenticationExpiredException.class,
        () ->
            adminAuthService.waitForPasswordlessAuth(REAL_ATTEMPT_ID, REAL_CHALLENGE, REAL_SECRET));
    long realPastExpiry = clock.millis() - attempt.getExpiresAt().toInstant().toEpochMilli();

    when(adminRepository.findByUsernameWithEnrollment("ghost")).thenReturn(Optional.empty());
    AdminLoginResponseDto decoy = adminAuthService.authenticate(new AdminLoginRequestDto("ghost"));
    assertNotNull(decoy.expiresAt());
    assertThrows(
        AdminAuthenticationExpiredException.class,
        () ->
            adminAuthService.waitForPasswordlessAuth(
                decoy.authAttemptId(), decoy.challengeCode(), decoy.waiterSecret()));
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
  @DisplayName("decoy wait with a wrong secret, id or code fails at once like an unknown attempt")
  void decoyWaitWithWrongSecretOrCodeFailsImmediately() {
    when(adminRepository.findByUsernameWithEnrollment("ghost")).thenReturn(Optional.empty());
    AdminLoginResponseDto decoy = adminAuthService.authenticate(new AdminLoginRequestDto("ghost"));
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
    AdminLoginResponseDto decoy = adminAuthService.authenticate(new AdminLoginRequestDto("ghost"));

    long start = clock.millis();
    AdminAuthenticationExpiredException failure =
        assertThrows(
            AdminAuthenticationExpiredException.class,
            () ->
                replicaB.waitForPasswordlessAuth(
                    decoy.authAttemptId(), decoy.challengeCode(), decoy.waiterSecret()));

    assertEquals(AdminAuthService.EXPIRED_MESSAGE, failure.getMessage());
    assertTrue(clock.millis() - start >= 120 * ONE_SECOND_MS, "decoy ended before its expiry");
    AdminLoginResponseDto second = adminAuthService.authenticate(new AdminLoginRequestDto("ghost"));
    replicaB.cancelPasswordlessAuth(second.authAttemptId(), second.waiterSecret());
  }

  @Test
  @DisplayName("replicas with different decoy keys refuse each other's waiter secret (R8)")
  void decoyIssuedOnOneReplicaIsRefusedByAnotherWithDifferentKey() {
    byte[] otherSecret = new byte[32];
    Arrays.fill(otherSecret, (byte) 7);
    AdminAuthService replicaB = replica(decoyKey(Base64.getEncoder().encodeToString(otherSecret)));
    when(adminRepository.findByUsernameWithEnrollment("ghost")).thenReturn(Optional.empty());
    AdminLoginResponseDto decoy = adminAuthService.authenticate(new AdminLoginRequestDto("ghost"));
    long start = clock.millis();

    assertThrows(
        AdminAuthenticationException.class,
        () ->
            replicaB.waitForPasswordlessAuth(
                decoy.authAttemptId(), decoy.challengeCode(), decoy.waiterSecret()));
    assertThrows(
        AdminAuthenticationException.class,
        () -> replicaB.cancelPasswordlessAuth(decoy.authAttemptId(), decoy.waiterSecret()));
    assertEquals(0L, clock.millis() - start);
  }

  @Test
  @DisplayName("cancelled decoy: cancel succeeds and a later wait ends expired at once")
  void cancelledDecoyEndsExpiredLikeCancelledRealAttempt() {
    when(adminRepository.findByUsernameWithEnrollment("ghost")).thenReturn(Optional.empty());
    AdminLoginResponseDto decoy = adminAuthService.authenticate(new AdminLoginRequestDto("ghost"));

    adminAuthService.cancelPasswordlessAuth(decoy.authAttemptId(), decoy.waiterSecret());
    long start = clock.millis();
    AdminAuthenticationExpiredException failure =
        assertThrows(
            AdminAuthenticationExpiredException.class,
            () ->
                adminAuthService.waitForPasswordlessAuth(
                    decoy.authAttemptId(), decoy.challengeCode(), decoy.waiterSecret()));

    assertEquals(AdminAuthService.EXPIRED_MESSAGE, failure.getMessage());
    assertEquals(0L, clock.millis() - start);
    assertThrows(
        AdminAuthenticationException.class,
        () -> adminAuthService.cancelPasswordlessAuth(decoy.authAttemptId(), REAL_SECRET));
  }

  @Test
  @DisplayName(
      "decoys of one name coexist with distinct codes, then hit the cap like a real account")
  void decoysCoexistAndHitTheCap() {
    when(adminRepository.findByUsernameWithEnrollment("ghost")).thenReturn(Optional.empty());
    int cap = 3;

    java.util.Set<Integer> codes = new java.util.HashSet<>();
    java.util.Set<Integer> ids = new java.util.HashSet<>();
    for (int i = 0; i < cap; i++) {
      AdminLoginResponseDto decoy =
          adminAuthService.authenticate(new AdminLoginRequestDto("ghost"));
      codes.add(decoy.challengeCode());
      ids.add(decoy.authAttemptId());
    }
    assertEquals(cap, codes.size(), "live decoys of one name hold distinct codes");
    assertEquals(cap, ids.size());

    org.ezkey.exception.auth.AuthAttemptPendingExistsException refused =
        assertThrows(
            org.ezkey.exception.auth.AuthAttemptPendingExistsException.class,
            () -> adminAuthService.authenticate(new AdminLoginRequestDto("ghost")));
    org.junit.jupiter.api.Assertions.assertTrue(refused.getRetryAfterSeconds() >= 1L);

    // Another name is unaffected.
    when(adminRepository.findByUsernameWithEnrollment("other")).thenReturn(Optional.empty());
    adminAuthService.authenticate(new AdminLoginRequestDto("other"));
  }

  @Test
  @DisplayName("cancelling a decoy frees its slot, as cancelling a real attempt does")
  void cancelledDecoyFreesItsSlot() {
    when(adminRepository.findByUsernameWithEnrollment("ghost")).thenReturn(Optional.empty());
    AdminLoginResponseDto first = adminAuthService.authenticate(new AdminLoginRequestDto("ghost"));
    adminAuthService.authenticate(new AdminLoginRequestDto("ghost"));
    adminAuthService.authenticate(new AdminLoginRequestDto("ghost"));
    assertThrows(
        org.ezkey.exception.auth.AuthAttemptPendingExistsException.class,
        () -> adminAuthService.authenticate(new AdminLoginRequestDto("ghost")));

    adminAuthService.cancelPasswordlessAuth(first.authAttemptId(), first.waiterSecret());

    adminAuthService.authenticate(new AdminLoginRequestDto("ghost"));
  }

  @ParameterizedTest(name = "{0} challenge code")
  @EnumSource(ChallengeMistake.class)
  @DisplayName("a wrong or missing challenge code gets the same 401 body on a decoy (#1586 R1)")
  void challengeMistakeGetsSameBodyOnDecoyAndRealAttempt(ChallengeMistake mistake) {
    stubPendingRealAttempt(REAL_CHALLENGE);
    when(adminRepository.findByUsernameWithEnrollment("ghost")).thenReturn(Optional.empty());
    AdminLoginResponseDto decoy = adminAuthService.authenticate(new AdminLoginRequestDto("ghost"));

    AdminAuthenticationException realFailure =
        assertThrows(
            AdminAuthenticationException.class,
            () ->
                adminAuthService.waitForPasswordlessAuth(
                    REAL_ATTEMPT_ID, mistaken(mistake, REAL_CHALLENGE), REAL_SECRET));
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
    };
  }

  private static ResponseEntity<ProblemDetail> problem(AdminAuthenticationException failure) {
    MockHttpServletRequest request =
        new MockHttpServletRequest("POST", "/api/v1/admin/auth/passwordless-wait");
    return new AuthenticationExceptionHandler()
        .handleAdminAuthenticationException(failure, request);
  }

  /**
   * Budget wide enough for the 120 s attempts of these tests to run to their expiry in one call:
   * they pin the timing of the full wait, not the budget (see the slice test below).
   */
  private HttpRequestBudgetProperties requestBudget = budget(300);

  private static HttpRequestBudgetProperties budget(int seconds) {
    HttpRequestBudgetProperties properties = new HttpRequestBudgetProperties();
    properties.setRequestBudgetSeconds(seconds);
    return properties;
  }

  @Test
  @DisplayName(
      "default budget: real and decoy waits both end at the slice with the same timeout (#784)")
  void realAndDecoyWaitsEndAtTheSliceAlike() {
    requestBudget = budget(HttpRequestBudgetProperties.DEFAULT_REQUEST_BUDGET_SECONDS);
    AdminAuthService defaultBudget = replica(decoyKey(SHARED_DECOY_SECRET));
    stubPendingRealAttempt();
    long realStart = clock.millis();
    AdminAuthenticationWaitSliceElapsedException real =
        assertThrows(
            AdminAuthenticationWaitSliceElapsedException.class,
            () ->
                defaultBudget.waitForPasswordlessAuth(
                    REAL_ATTEMPT_ID, REAL_CHALLENGE, REAL_SECRET));
    long realElapsed = clock.millis() - realStart;

    when(adminRepository.findByUsernameWithEnrollment("ghost")).thenReturn(Optional.empty());
    AdminLoginResponseDto decoy = defaultBudget.authenticate(new AdminLoginRequestDto("ghost"));
    long decoyStart = clock.millis();
    AdminAuthenticationWaitSliceElapsedException ghost =
        assertThrows(
            AdminAuthenticationWaitSliceElapsedException.class,
            () ->
                defaultBudget.waitForPasswordlessAuth(
                    decoy.authAttemptId(), decoy.challengeCode(), decoy.waiterSecret()));
    long decoyElapsed = clock.millis() - decoyStart;

    assertEquals(real.getMessage(), ghost.getMessage());
    assertTrue(Math.abs(realElapsed - decoyElapsed) <= ONE_SECOND_MS);
    assertTrue(realElapsed <= 80 * ONE_SECOND_MS + ONE_SECOND_MS, "slice exceeded: " + realElapsed);
  }

  private AdminAuthService replica(AdminLoginDecoyKey decoyKey) {
    AdminLoginDecoy loginDecoy =
        new AdminLoginDecoy(
            authAttemptService,
            authAttemptRepository,
            clock,
            clock::advance,
            decoyKey,
            requestBudget);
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
        transactionManager,
        org.mockito.Mockito.mock(org.ezkey.authattempt.service.AuthAttemptCapAlert.class),
        requestBudget);
  }

  private static AdminLoginDecoyKey decoyKey(String base64Secret) {
    AdminSecurityProperties properties = new AdminSecurityProperties();
    properties.setLoginDecoyKey(base64Secret);
    return new AdminLoginDecoyKey(properties, Optional.empty());
  }

  private void stubPendingRealAttempt() {
    stubPendingRealAttempt(REAL_CHALLENGE);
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
