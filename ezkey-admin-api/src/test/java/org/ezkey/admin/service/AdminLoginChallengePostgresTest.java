/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AdminLoginChallengePostgresTest
 * Description: Every admin sign-in carries the code of its own attempt, and a competing sign-in
 *   never gets a session from the victim's approval (#1642, #1646, #1648).
 */

package org.ezkey.admin.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.ezkey.admin.config.AdminSecurityProperties;
import org.ezkey.admin.config.AdminTokenRotationProperties;
import org.ezkey.admin.dto.request.AdminLoginRequestDto;
import org.ezkey.admin.dto.response.AdminLoginResponseDto;
import org.ezkey.admin.exception.AdminAuthenticationExpiredException;
import org.ezkey.admin.exception.AdminChallengeMismatchException;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.authattempt.domain.AuthAttemptPendingRequest;
import org.ezkey.authattempt.domain.AuthAttemptPendingResponse;
import org.ezkey.authattempt.domain.AuthAttemptRespondRequest;
import org.ezkey.authattempt.domain.entity.AuthAttempt;
import org.ezkey.authattempt.domain.repository.AuthAttemptRepository;
import org.ezkey.authattempt.service.AuthAttemptCreateLock;
import org.ezkey.authattempt.service.AuthAttemptEnrollmentAlert;
import org.ezkey.authattempt.service.AuthAttemptPendingService;
import org.ezkey.authattempt.service.AuthAttemptRespondService;
import org.ezkey.authattempt.service.AuthAttemptService;
import org.ezkey.authattempt.service.AuthAttemptTxHelper;
import org.ezkey.authattempt.service.AuthAttemptWaitService;
import org.ezkey.authattempt.service.AuthPendingOwnershipRateLimiter;
import org.ezkey.authattempt.service.AuthRespondOwnershipRateLimiter;
import org.ezkey.config.EzkeyClockConfiguration;
import org.ezkey.config.EzkeyCoreProperties;
import org.ezkey.enrollment.domain.EnrollmentStatus;
import org.ezkey.enrollment.domain.entity.Enrollment;
import org.ezkey.enrollment.domain.repository.EnrollmentRepository;
import org.ezkey.integration.domain.entity.EzkeyAdmin;
import org.ezkey.integration.domain.entity.Integration;
import org.ezkey.integration.domain.entity.Tenant;
import org.ezkey.integration.domain.repository.AdminTokenRepository;
import org.ezkey.integration.domain.repository.EzkeyAdminRepository;
import org.ezkey.integration.domain.repository.IntegrationRepository;
import org.ezkey.integration.domain.repository.TenantRepository;
import org.ezkey.security.EncryptionOperationsHolder;
import org.ezkey.service.EntityEligibilityService;
import org.ezkey.signature.SignatureService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The code binds the person to the attempt (#1648).
 *
 * <p>Whatever the stored flags say, sign-in returns the code of the attempt it created and succeeds
 * with it. Two actors, one administrator: the victim starts a sign-in, an attacker who knows the
 * username starts another one, and the victim approves on the phone with the code their own screen
 * shows.
 *
 * <p>The production sign-in, create, pending, respond and wait services run against PostgreSQL;
 * only the signature primitives are stubbed, because the property under test is the binding between
 * the person and the attempt, not the cryptography. The attacker must never get a session.
 *
 * <p>While attempts still replace each other (#1646 phases 1 to 4) the phone serves the attacker's
 * attempt and the victim's code does not match it: the attacker's attempt ends {@code INVALID} and
 * the victim's sign-in ends expired. The flip (#1652) turns this into "the victim's own attempt is
 * served".
 *
 * @since 2026
 */
@SpringBootTest(
    classes = AdminLoginChallengePostgresTest.TestConfiguration.class,
    webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers(disabledWithoutDocker = true)
class AdminLoginChallengePostgresTest {

  private static final int VICTIM_CODE = 42;
  private static final int ATTACKER_CODE = 77;

  @Container @ServiceConnection
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:19-alpine").withDatabaseName("ezkey_login_challenge");

  @DynamicPropertySource
  static void datasourceProps(DynamicPropertyRegistry registry) {
    registry.add("spring.jpa.hibernate.ddl-auto", () -> "create");
    registry.add("spring.flyway.enabled", () -> "false");
    registry.add("spring.sql.init.mode", () -> "never");
    registry.add("spring.jpa.open-in-view", () -> "false");
  }

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @EntityScan(basePackageClasses = {Tenant.class, Enrollment.class, AuthAttempt.class})
  @EnableJpaRepositories(
      basePackageClasses = {
        EzkeyAdminRepository.class,
        EnrollmentRepository.class,
        AuthAttemptRepository.class
      })
  @Import({
    AdminAuthService.class,
    AdminAuthAttemptTxHelper.class,
    AdminLoginDecoy.class,
    AdminLoginDecoyKey.class,
    AdminSecurityProperties.class,
    AuthAttemptWaitService.class,
    EzkeyClockConfiguration.class,
    EntityEligibilityService.class
  })
  static class TestConfiguration {

    @Bean
    EzkeyCoreProperties ezkeyCoreProperties() {
      return new EzkeyCoreProperties();
    }

    @Bean
    AdminTokenRotationProperties adminTokenRotationProperties() {
      return new AdminTokenRotationProperties();
    }

    @Bean
    AuthAttemptCreateLock authAttemptCreateLock() {
      return new AuthAttemptCreateLock();
    }

    @Bean
    SignatureService signatureService() {
      AtomicInteger tokens = new AtomicInteger();
      AtomicInteger codes = new AtomicInteger();
      SignatureService signatureService = mock(SignatureService.class);
      when(signatureService.generateProofToken())
          .thenAnswer(_ -> "proof-" + tokens.incrementAndGet() + "-" + UUID.randomUUID());
      // The victim signs in first, the attacker second: two different codes.
      when(signatureService.generateSecureChallenge(anyInt()))
          .thenAnswer(_ -> codes.getAndIncrement() % 2 == 0 ? VICTIM_CODE : ATTACKER_CODE);
      when(signatureService.validateSignature(anyString(), anyString(), anyString()))
          .thenReturn(true);
      when(signatureService.signIntegrationPayload(anyString(), anyString()))
          .thenReturn("integration-signature");
      when(signatureService.verifyIntegrationSignature(any(), any(), any())).thenReturn(true);
      return signatureService;
    }

    @Bean
    AuthAttemptPendingService authAttemptPendingService(
        AuthAttemptRepository authAttemptRepository,
        EnrollmentRepository enrollmentRepository,
        SignatureService signatureService,
        ObjectProvider<AuthPendingOwnershipRateLimiter> ownershipRateLimiter) {
      return new AuthAttemptPendingService(
          authAttemptRepository, enrollmentRepository, signatureService, ownershipRateLimiter);
    }

    @Bean
    AuthAttemptEnrollmentAlert authAttemptEnrollmentAlert() {
      return mock(AuthAttemptEnrollmentAlert.class);
    }

    @Bean
    AuthAttemptTxHelper authAttemptTxHelper(
        AuthAttemptRepository authAttemptRepository, AuthAttemptEnrollmentAlert alert) {
      return new AuthAttemptTxHelper(authAttemptRepository, alert);
    }

    @Bean
    AuthAttemptRespondService authAttemptRespondService(
        AuthAttemptRepository authAttemptRepository,
        EnrollmentRepository enrollmentRepository,
        SignatureService signatureService,
        ObjectProvider<AuthRespondOwnershipRateLimiter> ownershipRateLimiter,
        IntegrationRepository integrationRepository,
        AuthAttemptTxHelper authAttemptTxHelper,
        AuthAttemptEnrollmentAlert alert,
        PlatformTransactionManager transactionManager) {
      return new AuthAttemptRespondService(
          authAttemptRepository,
          enrollmentRepository,
          signatureService,
          authAttemptTxHelper,
          mock(AuditLogService.class),
          ownershipRateLimiter,
          alert,
          integrationRepository,
          transactionManager);
    }

    @Bean
    AuthAttemptService authAttemptService(
        AuthAttemptRepository authAttemptRepository,
        EnrollmentRepository enrollmentRepository,
        SignatureService signatureService,
        EzkeyCoreProperties coreProperties,
        AuthAttemptPendingService pendingService,
        AuthAttemptRespondService respondService,
        AuthAttemptWaitService waitService,
        IntegrationRepository integrationRepository,
        AuthAttemptCreateLock createLock,
        Clock clock) {
      return new AuthAttemptService(
          authAttemptRepository,
          enrollmentRepository,
          signatureService,
          coreProperties,
          pendingService,
          respondService,
          waitService,
          integrationRepository,
          createLock,
          clock);
    }
  }

  @Autowired private AdminAuthService authService;
  @Autowired private AuthAttemptPendingService pendingService;
  @Autowired private AuthAttemptRespondService respondService;
  @Autowired private TenantRepository tenantRepository;
  @Autowired private IntegrationRepository integrationRepository;
  @Autowired private EnrollmentRepository enrollmentRepository;
  @Autowired private EzkeyAdminRepository adminRepository;
  @Autowired private AdminTokenRepository tokenRepository;
  @Autowired private TransactionTemplate tx;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  void reset() {
    EncryptionOperationsHolder.clear();
    jdbc.execute(
        "TRUNCATE TABLE ezkey_admin_tokens, ezkey_auth_attempt, ezkey_admin, ezkey_enrollment,"
            + " ezkey_integration, ezkey_tenant RESTART IDENTITY CASCADE");
  }

  @Test
  @DisplayName("an attacker's competing sign-in gets no session from the victim's approval")
  void attackerNeverGetsASessionFromTheVictimsApproval() {
    Victim victim = seedAdmin();

    AdminLoginResponseDto mine = signIn(victim);
    AdminLoginResponseDto attacker = signIn(victim);
    assertThat(mine.challengeCode()).isEqualTo(VICTIM_CODE);
    assertThat(attacker.challengeCode()).isEqualTo(ATTACKER_CODE);

    // The phone pulls, and the person types the code their own screen shows.
    AuthAttemptPendingResponse served = pendingService.pending(pull(victim));
    assertThat(served.getAuthAttemptId()).isEqualTo(attacker.authAttemptId());
    respondService.respond(approve(served.getAuthAttemptId(), mine.challengeCode()), null);

    assertThatThrownBy(() ->
            authService.waitForPasswordlessAuth(
                attacker.authAttemptId(), attacker.challengeCode(), attacker.waiterSecret()))
        .isInstanceOf(AdminChallengeMismatchException.class);
    assertThatThrownBy(() ->
            authService.waitForPasswordlessAuth(
                mine.authAttemptId(), mine.challengeCode(), mine.waiterSecret()))
        .isInstanceOf(AdminAuthenticationExpiredException.class);
    assertThat(status(attacker.authAttemptId())).isEqualTo("INVALID");
    assertThat(tokenRepository.count()).as("no session for anyone").isZero();
  }

  @ParameterizedTest(name = "enrollment requires a code: {0}, admin requires a code: {1}")
  @CsvSource({"false,false", "true,false", "false,true", "true,true"})
  @DisplayName("sign-in returns the created attempt's code and succeeds with it")
  void signInSucceedsWithTheReturnedCodeWhateverTheStoredFlags(
      boolean enrollmentRequires, boolean adminRequires) {
    Victim victim = seedAdmin();
    jdbc.update(
        "UPDATE ezkey_enrollment SET auth_attempt_challenge_required = ?", enrollmentRequires);
    jdbc.update("UPDATE ezkey_admin SET challenge_required = ?", adminRequires);

    AdminLoginResponseDto login = signIn(victim);
    assertThat(login.challengeCode())
        .isNotNull()
        .isEqualTo(
            jdbc.queryForObject(
                "SELECT auth_attempt_challenge FROM ezkey_auth_attempt WHERE auth_attempt_id = ?",
                Integer.class,
                login.authAttemptId()));

    pendingService.pending(pull(victim));
    respondService.respond(approve(login.authAttemptId(), login.challengeCode()), null);

    assertThat(
            authService
                .waitForPasswordlessAuth(
                    login.authAttemptId(), login.challengeCode(), login.waiterSecret())
                .success())
        .isTrue();
  }

  private AdminLoginResponseDto signIn(Victim victim) {
    return authService.authenticate(new AdminLoginRequestDto(victim.username(), null));
  }

  private AuthAttemptPendingRequest pull(Victim victim) {
    AuthAttemptPendingRequest request = new AuthAttemptPendingRequest();
    request.setEnrollmentId(victim.enrollmentId());
    request.setEnrollmentProofToken(victim.proofToken());
    request.setDeviceProofToken("device-proof-" + UUID.randomUUID());
    request.setDeviceProofTokenSigned("device-signature");
    return request;
  }

  private static AuthAttemptRespondRequest approve(Integer attemptId, Integer code) {
    AuthAttemptRespondRequest request = new AuthAttemptRespondRequest();
    request.setAuthAttemptId(attemptId);
    request.setAuthAttemptAccepted(true);
    request.setAuthAttemptChallengeResponse(code);
    request.setAuthAttemptProofTokenSignedByDevice("device-signature");
    return request;
  }

  private String status(Integer attemptId) {
    return jdbc.queryForObject(
        "SELECT auth_attempt_status FROM ezkey_auth_attempt WHERE auth_attempt_id = ?",
        String.class,
        attemptId);
  }

  private record Victim(String username, Integer enrollmentId, String proofToken) {}

  private Victim seedAdmin() {
    return tx.execute(_ -> {
      OffsetDateTime now = OffsetDateTime.now();
      Tenant system = new Tenant();
      system.setTenantName("system");
      system.setIsSystemTenant(true);
      system.setActive(true);
      system.setCreatedAt(now);
      system = tenantRepository.saveAndFlush(system);
      Integration integration = new Integration();
      integration.setTenant(system);
      integration.setName("admin-mfa");
      integration.setCode("admin-mfa");
      integration.setIsSystemIntegration(true);
      integration.setCreatedAt(now);
      integration = integrationRepository.saveAndFlush(integration);
      String proofToken = "enrollment-proof-" + UUID.randomUUID();
      Enrollment enrollment = new Enrollment();
      enrollment.setIntegrationId(integration.getId());
      enrollment.setEnrollmentName("admin-device");
      enrollment.setStatus(EnrollmentStatus.VERIFIED);
      enrollment.setActive(true);
      enrollment.setEnrollmentProofToken(proofToken);
      enrollment.setIntegrationPrivateKey("integration-private");
      enrollment.setIntegrationPublicKey("integration-public");
      enrollment.setDevicePublicKey("device-public");
      enrollment.setAuthAttemptChallengeRequired(false);
      enrollment.setCreatedAt(now);
      enrollment.setVerifiedAt(now);
      enrollment = enrollmentRepository.saveAndFlush(enrollment);
      EzkeyAdmin admin = new EzkeyAdmin();
      admin.setUsername("victim-admin");
      admin.setAdminType(EzkeyAdmin.AdminType.GLOBAL_ADMIN);
      admin.setEnrollment(enrollment);
      admin.setCreatedAt(now);
      admin.setActive(true);
      admin.setLifecycleStatus(EzkeyAdmin.AdminLifecycleStatus.ACTIVE);
      adminRepository.saveAndFlush(admin);
      return new Victim(admin.getUsername(), enrollment.getEnrollmentId(), proofToken);
    });
  }
}
