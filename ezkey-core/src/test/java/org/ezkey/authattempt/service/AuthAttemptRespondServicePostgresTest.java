/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AuthAttemptRespondServicePostgresTest
 * Description: Respond locks the enrollment against a concurrent revocation (#1586 C3).
 */

package org.ezkey.authattempt.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.authattempt.domain.AuthAttemptRespondRequest;
import org.ezkey.authattempt.domain.AuthAttemptStatus;
import org.ezkey.authattempt.domain.entity.AuthAttempt;
import org.ezkey.authattempt.domain.repository.AuthAttemptRepository;
import org.ezkey.enrollment.domain.EnrollmentStatus;
import org.ezkey.enrollment.domain.entity.Enrollment;
import org.ezkey.enrollment.domain.repository.EnrollmentRepository;
import org.ezkey.exception.auth.AuthAttemptStateConflictException;
import org.ezkey.integration.domain.entity.Integration;
import org.ezkey.integration.domain.entity.Tenant;
import org.ezkey.integration.domain.repository.IntegrationRepository;
import org.ezkey.integration.domain.repository.TenantRepository;
import org.ezkey.security.TestEncryptionOperations;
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
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Real PostgreSQL proof of the respond-side enrollment lock.
 *
 * <p>Respond reads the enrollment with {@code PESSIMISTIC_WRITE} ({@link
 * EnrollmentRepository#findByIdForRespondUpdate}). While that lock is held, a revocation cannot
 * update the row; once a revocation commits first, respond sees it and refuses with 409 without
 * changing the attempt.
 *
 * @since 2026
 */
@SpringBootTest(classes = AuthAttemptRespondServicePostgresTest.TestConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
class AuthAttemptRespondServicePostgresTest {

  private static final String LOCK_NOT_AVAILABLE_SQL_STATE = "55P03";
  private static final String REVOKE_ENROLLMENT_SQL =
      "UPDATE ezkey_enrollment SET enrollment_active = false WHERE enrollment_id = ?";

  @Container @ServiceConnection
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:19-alpine").withDatabaseName("ezkey_respond_revocation");

  @DynamicPropertySource
  static void datasourceProps(DynamicPropertyRegistry registry) {
    registry.add("spring.jpa.hibernate.ddl-auto", () -> "create");
    registry.add("spring.flyway.enabled", () -> "false");
    registry.add("spring.sql.init.mode", () -> "never");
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
    AuthAttemptRespondService authAttemptRespondService(
        AuthAttemptRepository authAttemptRepository,
        EnrollmentRepository enrollmentRepository,
        ObjectProvider<AuthRespondOwnershipRateLimiter> ownershipRateLimiter,
        IntegrationRepository integrationRepository,
        PlatformTransactionManager transactionManager) {
      SignatureService signatureService = mock(SignatureService.class);
      when(signatureService.validateDeviceSignature(any(), anyString(), anyString(), anyString()))
          .thenReturn(true);
      when(signatureService.signIntegrationPayload(anyString(), anyString()))
          .thenReturn("integration-signature");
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
  }

  private record Seeded(Integer enrollmentId, Integer attemptId) {}

  @Autowired private AuthAttemptRespondService respondService;
  @Autowired private TenantRepository tenantRepository;
  @Autowired private IntegrationRepository integrationRepository;
  @Autowired private EnrollmentRepository enrollmentRepository;
  @Autowired private AuthAttemptRepository authAttemptRepository;
  @Autowired private TransactionTemplate tx;
  @Autowired private DataSource dataSource;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  void resetRows() {
    TestEncryptionOperations.install();
    jdbc.execute(
        "TRUNCATE TABLE ezkey_auth_attempt, ezkey_enrollment, ezkey_integration, ezkey_tenant"
            + " RESTART IDENTITY CASCADE");
  }

  @Test
  @DisplayName("C3: the respond enrollment lock makes a concurrent revocation wait (55P03)")
  void respondBlocksConcurrentRevocation() throws Exception {
    Seeded seeded = seedReadAttempt();
    CountDownLatch locked = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      Future<?> holder =
          pool.submit(() ->
              tx.executeWithoutResult(_ -> {
                assertThat(enrollmentRepository.findByIdForRespondUpdate(seeded.enrollmentId()))
                    .isPresent();
                locked.countDown();
                awaitQuietly(release);
              }));
      assertThat(locked.await(30, TimeUnit.SECONDS)).isTrue();

      try (Connection revoker = dataSource.getConnection()) {
        revoker.setAutoCommit(false);
        try (Statement timeout = revoker.createStatement()) {
          timeout.execute("SET LOCAL lock_timeout = '500ms'");
        }
        try (PreparedStatement revoke = revoker.prepareStatement(REVOKE_ENROLLMENT_SQL)) {
          revoke.setInt(1, seeded.enrollmentId());
          assertThatThrownBy(revoke::executeUpdate)
              .isInstanceOfSatisfying(
                  SQLException.class,
                  ex -> assertThat(ex.getSQLState()).isEqualTo(LOCK_NOT_AVAILABLE_SQL_STATE));
        } finally {
          revoker.rollback();
        }
      } finally {
        release.countDown();
      }
      holder.get(30, TimeUnit.SECONDS);
    } finally {
      pool.shutdownNow();
    }
    assertThat(enrollmentActive(seeded.enrollmentId())).isTrue();
  }

  @Test
  @DisplayName("C3: a revocation committed before the locked re-read gives 409, attempt stays READ")
  void revocationCommittedBeforeReReadRefusesRespond() throws Exception {
    Seeded seeded = seedReadAttempt();
    ExecutorService pool = Executors.newSingleThreadExecutor();
    try (Connection revoker = dataSource.getConnection()) {
      revoker.setAutoCommit(false);
      try (PreparedStatement revoke = revoker.prepareStatement(REVOKE_ENROLLMENT_SQL)) {
        revoke.setInt(1, seeded.enrollmentId());
        assertThat(revoke.executeUpdate()).isEqualTo(1);
      }

      Future<?> respond =
          pool.submit(() -> respondService.respond(approve(seeded.attemptId()), null));
      awaitLockWaiter();
      revoker.commit();

      assertThatThrownBy(() -> respond.get(30, TimeUnit.SECONDS))
          .isInstanceOf(ExecutionException.class)
          .cause()
          .isInstanceOf(AuthAttemptStateConflictException.class)
          .hasMessageContaining("enrollment not operational");
    } finally {
      pool.shutdownNow();
    }
    assertThat(status(seeded.attemptId())).isEqualTo(AuthAttemptStatus.READ);
    assertThat(enrollmentActive(seeded.enrollmentId())).isFalse();
  }

  private Seeded seedReadAttempt() {
    OffsetDateTime now = OffsetDateTime.now();
    Tenant tenant = new Tenant();
    tenant.setTenantName("tenant");
    tenant.setIsSystemTenant(false);
    tenant.setActive(true);
    tenant.setCreatedAt(now);
    tenant = tenantRepository.saveAndFlush(tenant);

    Integration integration = new Integration();
    integration.setTenant(tenant);
    integration.setName("integration");
    integration.setCode("integration");
    integration.setCreatedAt(now);
    integration = integrationRepository.saveAndFlush(integration);

    Enrollment enrollment = new Enrollment();
    enrollment.setIntegrationId(integration.getId());
    enrollment.setEnrollmentName("device");
    enrollment.setStatus(EnrollmentStatus.VERIFIED);
    enrollment.setActive(true);
    enrollment.setEnrollmentProofToken("enrollment-proof-" + UUID.randomUUID());
    enrollment.setIntegrationPrivateKey("integration-private");
    enrollment.setIntegrationPublicKey("integration-public");
    enrollment.setDevicePublicKey("device-public");
    enrollment.setCreatedAt(now);
    enrollment = enrollmentRepository.saveAndFlush(enrollment);

    AuthAttempt attempt = new AuthAttempt();
    attempt.setEnrollmentId(enrollment.getEnrollmentId());
    attempt.setAuthAttemptStatus(AuthAttemptStatus.READ);
    attempt.setAuthAttemptProofToken("attempt-proof-" + UUID.randomUUID());
    attempt.setCreatedAt(now);
    attempt.setExpiresAt(now.plusSeconds(120));
    return new Seeded(
        enrollment.getEnrollmentId(),
        authAttemptRepository.saveAndFlush(attempt).getAuthAttemptId());
  }

  private void awaitLockWaiter() throws InterruptedException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
    while (System.nanoTime() < deadline) {
      Integer waiting =
          jdbc.queryForObject(
              "SELECT COUNT(*) FROM pg_stat_activity WHERE datname = current_database()"
                  + " AND wait_event_type = 'Lock'",
              Integer.class);
      if (waiting != null && waiting > 0) {
        return;
      }
      Thread.sleep(25);
    }
    throw new AssertionError("Respond never queued on the enrollment lock");
  }

  private boolean enrollmentActive(Integer enrollmentId) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            "SELECT enrollment_active FROM ezkey_enrollment WHERE enrollment_id = ?",
            Boolean.class,
            enrollmentId));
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

  private static void awaitQuietly(CountDownLatch latch) {
    try {
      latch.await(30, TimeUnit.SECONDS);
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
    }
  }
}
