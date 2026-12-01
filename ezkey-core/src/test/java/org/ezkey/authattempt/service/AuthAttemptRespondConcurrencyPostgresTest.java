/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AuthAttemptRespondConcurrencyPostgresTest
 * Description: Concurrent respond and cancel on one attempt make exactly one transition (#1586 C2).
 */

package org.ezkey.authattempt.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.authattempt.domain.AuthAttemptRespondRequest;
import org.ezkey.authattempt.domain.AuthAttemptStatus;
import org.ezkey.authattempt.domain.entity.AuthAttempt;
import org.ezkey.authattempt.domain.repository.AuthAttemptRepository;
import org.ezkey.config.EzkeyCoreProperties;
import org.ezkey.enrollment.domain.EnrollmentStatus;
import org.ezkey.enrollment.domain.entity.Enrollment;
import org.ezkey.enrollment.domain.repository.EnrollmentRepository;
import org.ezkey.exception.auth.AuthAttemptStateConflictException;
import org.ezkey.integration.domain.entity.Integration;
import org.ezkey.integration.domain.entity.Tenant;
import org.ezkey.integration.domain.repository.IntegrationRepository;
import org.ezkey.integration.domain.repository.TenantRepository;
import org.ezkey.security.EncryptionOperationsHolder;
import org.ezkey.signature.SignatureService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Sixteen callers released together on one {@code READ} attempt: device responds and user cancels
 * race through the conditional status updates. Exactly one transition commits; every other caller
 * gets {@link AuthAttemptStateConflictException} (409) and nothing else, with no deadlock.
 *
 * @since 2026
 */
@SpringBootTest(classes = AuthAttemptRespondConcurrencyPostgresTest.TestConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
class AuthAttemptRespondConcurrencyPostgresTest {

  private static final int CALLERS = 16;
  private static final int ROUNDS = 3;
  private static final String DEADLOCK_SQL_STATE = "40P01";

  @Container @ServiceConnection
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:19-alpine").withDatabaseName("ezkey_respond_concurrency");

  @DynamicPropertySource
  static void datasourceProps(DynamicPropertyRegistry registry) {
    registry.add("spring.jpa.hibernate.ddl-auto", () -> "create");
    registry.add("spring.flyway.enabled", () -> "false");
    registry.add("spring.sql.init.mode", () -> "never");
    registry.add("spring.datasource.hikari.maximum-pool-size", () -> "32");
  }

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @EntityScan(basePackageClasses = {AuthAttempt.class, Enrollment.class, Tenant.class})
  @EnableJpaRepositories(
      basePackageClasses = {
        AuthAttemptRepository.class,
        EnrollmentRepository.class,
        TenantRepository.class
      })
  static class TestConfiguration {

    @Bean
    SignatureService signatureService() {
      SignatureService signatureService = mock(SignatureService.class);
      when(signatureService.validateSignature(anyString(), anyString(), anyString()))
          .thenReturn(true);
      when(signatureService.signIntegrationPayload(anyString(), anyString()))
          .thenReturn("integration-signature");
      return signatureService;
    }

    @Bean
    AuthAttemptRespondService authAttemptRespondService(
        AuthAttemptRepository authAttemptRepository,
        EnrollmentRepository enrollmentRepository,
        SignatureService signatureService,
        ObjectProvider<AuthRespondOwnershipRateLimiter> ownershipRateLimiter,
        IntegrationRepository integrationRepository,
        PlatformTransactionManager transactionManager) {
      return new AuthAttemptRespondService(
          authAttemptRepository,
          enrollmentRepository,
          signatureService,
          mock(AuthAttemptTxHelper.class),
          mock(AuditLogService.class),
          ownershipRateLimiter,
          mock(AuthAttemptEnrollmentAlert.class),
          integrationRepository,
          transactionManager);
    }

    @Bean
    AuthAttemptService authAttemptService(
        AuthAttemptRepository authAttemptRepository,
        EnrollmentRepository enrollmentRepository,
        SignatureService signatureService,
        IntegrationRepository integrationRepository) {
      return new AuthAttemptService(
          authAttemptRepository,
          enrollmentRepository,
          signatureService,
          new EzkeyCoreProperties(),
          mock(AuthAttemptPendingService.class),
          mock(AuthAttemptRespondService.class),
          mock(AuthAttemptWaitService.class),
          integrationRepository,
          new AuthAttemptCreateLock(),
          Clock.systemUTC());
    }
  }

  @Autowired private AuthAttemptRespondService respondService;
  @Autowired private AuthAttemptService authAttemptService;
  @Autowired private TenantRepository tenantRepository;
  @Autowired private IntegrationRepository integrationRepository;
  @Autowired private EnrollmentRepository enrollmentRepository;
  @Autowired private AuthAttemptRepository authAttemptRepository;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  void resetRows() {
    EncryptionOperationsHolder.clear();
    jdbc.execute(
        "TRUNCATE TABLE ezkey_auth_attempt, ezkey_enrollment, ezkey_integration, ezkey_tenant"
            + " RESTART IDENTITY CASCADE");
  }

  @Test
  @DisplayName("16 mixed approve and cancel callers: one transition, 15 conflicts, nothing else")
  void mixedApproveAndCancelMakeExactlyOneTransition() throws Exception {
    for (int round = 0; round < ROUNDS; round++) {
      Integer attemptId = seedReadAttempt(round);
      List<Callable<Object>> callers = new ArrayList<>();
      for (int i = 0; i < CALLERS; i++) {
        Callable<Object> caller =
            i % 2 == 0
                ? () -> respondService.respond(approve(attemptId), null)
                : () -> authAttemptService.cancel(attemptId);
        callers.add(caller);
      }

      Outcome outcome = race(callers);

      assertThat(outcome.successes()).as("round %s transitions", round).isEqualTo(1);
      assertThat(outcome.conflicts()).as("round %s conflicts", round).isEqualTo(CALLERS - 1);
      assertThat(status(attemptId)).isIn(AuthAttemptStatus.ACCEPTED, AuthAttemptStatus.EXPIRED);
    }
  }

  @Test
  @DisplayName("16 concurrent approvals: one ACCEPTED, 15 conflicts, nothing else")
  void concurrentApprovalsAcceptOnce() throws Exception {
    for (int round = 0; round < ROUNDS; round++) {
      Integer attemptId = seedReadAttempt(round);
      List<Callable<Object>> callers = new ArrayList<>();
      for (int i = 0; i < CALLERS; i++) {
        callers.add(() -> respondService.respond(approve(attemptId), null));
      }

      Outcome outcome = race(callers);

      assertThat(outcome.successes()).as("round %s approvals", round).isEqualTo(1);
      assertThat(outcome.conflicts()).as("round %s conflicts", round).isEqualTo(CALLERS - 1);
      assertThat(status(attemptId)).isEqualTo(AuthAttemptStatus.ACCEPTED);
    }
  }

  private record Outcome(int successes, int conflicts) {}

  private static Outcome race(List<Callable<Object>> callers) throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(callers.size());
    CountDownLatch start = new CountDownLatch(1);
    try {
      List<Future<Object>> futures = new ArrayList<>();
      for (Callable<Object> caller : callers) {
        futures.add(
            pool.submit(() -> {
              start.await();
              return caller.call();
            }));
      }
      start.countDown();
      int successes = 0;
      int conflicts = 0;
      for (Future<Object> future : futures) {
        try {
          future.get(60, TimeUnit.SECONDS);
          successes++;
        } catch (ExecutionException ex) {
          Throwable cause = ex.getCause();
          assertThat(hasSqlState(cause, DEADLOCK_SQL_STATE)).as("deadlock: %s", cause).isFalse();
          assertThat(cause).isInstanceOf(AuthAttemptStateConflictException.class);
          conflicts++;
        }
      }
      return new Outcome(successes, conflicts);
    } finally {
      pool.shutdownNow();
    }
  }

  private Integer seedReadAttempt(int round) {
    OffsetDateTime now = OffsetDateTime.now();
    Tenant tenant = new Tenant();
    tenant.setTenantName("tenant-" + round);
    tenant.setIsSystemTenant(false);
    tenant.setActive(true);
    tenant.setCreatedAt(now);
    tenant = tenantRepository.saveAndFlush(tenant);

    Integration integration = new Integration();
    integration.setTenant(tenant);
    integration.setName("integration-" + round);
    integration.setCode("integration-" + round);
    integration.setCreatedAt(now);
    integration = integrationRepository.saveAndFlush(integration);

    Enrollment enrollment = new Enrollment();
    enrollment.setIntegrationId(integration.getId());
    enrollment.setEnrollmentName("device-" + round);
    enrollment.setStatus(EnrollmentStatus.VERIFIED);
    enrollment.setActive(true);
    enrollment.setEnrollmentProofToken("enrollment-proof-" + UUID.randomUUID());
    enrollment.setIntegrationPrivateKey("integration-private");
    enrollment.setIntegrationPublicKey("integration-public");
    enrollment.setDevicePublicKey("device-public");
    enrollment.setAuthAttemptChallengeRequired(false);
    enrollment.setCreatedAt(now);
    enrollment = enrollmentRepository.saveAndFlush(enrollment);

    AuthAttempt attempt = new AuthAttempt();
    attempt.setEnrollmentId(enrollment.getEnrollmentId());
    attempt.setAuthAttemptStatus(AuthAttemptStatus.READ);
    attempt.setAuthAttemptProofToken("attempt-proof-" + UUID.randomUUID());
    attempt.setCreatedAt(now);
    attempt.setExpiresAt(now.plusSeconds(120));
    return authAttemptRepository.saveAndFlush(attempt).getAuthAttemptId();
  }

  private AuthAttemptStatus status(Integer attemptId) {
    return AuthAttemptStatus.valueOf(
        jdbc.queryForObject(
            "SELECT auth_attempt_status FROM ezkey_auth_attempt WHERE auth_attempt_id = ?",
            String.class,
            attemptId));
  }

  private static AuthAttemptRespondRequest approve(Integer attemptId) {
    AuthAttemptRespondRequest request = new AuthAttemptRespondRequest();
    request.setAuthAttemptId(attemptId);
    request.setAuthAttemptAccepted(true);
    request.setAuthAttemptProofTokenSignedByDevice("device-signature");
    return request;
  }

  private static boolean hasSqlState(Throwable error, String sqlState) {
    for (Throwable t = error; t != null; t = t.getCause()) {
      if (t instanceof SQLException sql && sqlState.equals(sql.getSQLState())) {
        return true;
      }
    }
    return false;
  }
}
