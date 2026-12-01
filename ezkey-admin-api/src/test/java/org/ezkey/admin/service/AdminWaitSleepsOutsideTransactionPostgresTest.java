/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AdminWaitSleepsOutsideTransactionPostgresTest
 * Description: Every wait pause runs with no transaction, synchronization or bound resource
 *   (#1603).
 */

package org.ezkey.admin.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.ezkey.admin.dto.request.AdminLoginRequestDto;
import org.ezkey.admin.dto.response.AdminLoginResponseDto;
import org.ezkey.authattempt.domain.AuthAttemptWaitRequest;
import org.ezkey.authattempt.service.AuthAttemptService;
import org.ezkey.config.EzkeyCoreProperties;
import org.ezkey.enrollment.domain.EnrollmentStatus;
import org.ezkey.enrollment.domain.entity.Enrollment;
import org.ezkey.enrollment.domain.repository.EnrollmentRepository;
import org.ezkey.integration.domain.entity.EzkeyAdmin;
import org.ezkey.integration.domain.entity.Integration;
import org.ezkey.integration.domain.entity.Tenant;
import org.ezkey.integration.domain.repository.EzkeyAdminRepository;
import org.ezkey.integration.domain.repository.IntegrationRepository;
import org.ezkey.integration.domain.repository.TenantRepository;
import org.ezkey.security.EncryptionOperationsHolder;
import org.ezkey.util.Sleeper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Guard for the rule in {@code docs/SECURITY_POSTURE.md} § Waits and database connections: no sleep
 * inside a transaction, a synchronization scope or a bound EntityManager (#1603).
 *
 * <p>A {@link Primary} spy {@link Sleeper} records every pause the wait paths take and flags those
 * taken while a transaction, a transaction synchronization or any bound resource (EntityManager,
 * connection holder, OSIV) is active on the thread. Any of them can keep a JDBC connection for the
 * whole wait. Pauses are shortened to keep the test quick; the waits keep their real deadlines.
 */
@SpringBootTest(
    classes = {
      AdminAuthServiceSessionIssuancePostgresTest.TestConfiguration.class,
      AdminWaitSleepsOutsideTransactionPostgresTest.SpySleeperConfiguration.class
    },
    webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers(disabledWithoutDocker = true)
class AdminWaitSleepsOutsideTransactionPostgresTest {

  private static final List<String> VIOLATIONS = new CopyOnWriteArrayList<>();
  private static final List<Long> PAUSES = new CopyOnWriteArrayList<>();

  /** Replaces the platform sleeper with one that checks the thread's transaction state. */
  static class SpySleeperConfiguration {

    @Bean
    @Primary
    Sleeper spySleeper() {
      return millis -> {
        PAUSES.add(millis);
        boolean transaction = TransactionSynchronizationManager.isActualTransactionActive();
        boolean synchronization = TransactionSynchronizationManager.isSynchronizationActive();
        List<String> resources =
            TransactionSynchronizationManager.getResourceMap().values().stream()
                .map(resource -> resource.getClass().getSimpleName())
                .toList();
        if (transaction || synchronization || !resources.isEmpty()) {
          VIOLATIONS.add(
              "tx=" + transaction + " sync=" + synchronization + " resources=" + resources);
        }
        Thread.sleep(Math.min(millis, 50));
      };
    }
  }

  @Container @ServiceConnection
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:19-alpine").withDatabaseName("ezkey_wait_spy");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.jpa.hibernate.ddl-auto", () -> "create");
    registry.add("spring.flyway.enabled", () -> "false");
    registry.add("spring.sql.init.mode", () -> "never");
    registry.add("spring.jpa.open-in-view", () -> "false");
  }

  @Autowired private AdminAuthService authService;
  @Autowired private AuthAttemptService authAttemptService;
  @Autowired private EzkeyCoreProperties coreProperties;
  @Autowired private TenantRepository tenantRepository;
  @Autowired private IntegrationRepository integrationRepository;
  @Autowired private EnrollmentRepository enrollmentRepository;
  @Autowired private EzkeyAdminRepository adminRepository;
  @Autowired private TransactionTemplate tx;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  void reset() {
    EncryptionOperationsHolder.clear();
    VIOLATIONS.clear();
    PAUSES.clear();
    coreProperties.getAuthAttempt().setTtlSeconds(3);
    jdbc.execute(
        "TRUNCATE TABLE ezkey_admin_tokens, ezkey_auth_attempt, ezkey_admin, ezkey_enrollment,"
            + " ezkey_integration, ezkey_tenant RESTART IDENTITY CASCADE");
  }

  @Test
  @DisplayName("Every wait pause, decoy and real, runs outside any transaction or bound resource")
  void everyWaitPauseRunsOutsideAnyTransaction() {
    String username = seedAdmin();

    untilWaitEnds(
        () -> authService.authenticate(new AdminLoginRequestDto("ghost-block", false, false)));
    AdminLoginResponseDto ghost =
        authService.authenticate(new AdminLoginRequestDto("ghost-wait", false, true));
    untilWaitEnds(() ->
        authService.waitForPasswordlessAuth(ghost.authAttemptId(), null, ghost.waiterSecret()));
    AdminLoginResponseDto real =
        authService.authenticate(new AdminLoginRequestDto(username, false, true));
    untilWaitEnds(
        () -> authService.waitForPasswordlessAuth(real.authAttemptId(), null, real.waiterSecret()));
    AdminLoginResponseDto forCoreWait =
        authService.authenticate(new AdminLoginRequestDto(username, false, true));
    untilWaitEnds(() ->
        authAttemptService.waitForResponse(
            forCoreWait.authAttemptId(), new AuthAttemptWaitRequest(2, 1)));
    untilWaitEnds(() -> authService.authenticate(new AdminLoginRequestDto(username, false, false)));

    System.out.printf(
        "WAIT-SPY pauses=%d violations=%d %s%n",
        PAUSES.size(), VIOLATIONS.size(), VIOLATIONS.stream().distinct().toList());
    assertThat(PAUSES).isNotEmpty();
    assertThat(VIOLATIONS).isEmpty();
  }

  private static void untilWaitEnds(Runnable wait) {
    try {
      wait.run();
    } catch (RuntimeException expiredOrTimedOut) {
      // Nobody answers these attempts; only the pauses taken on the way matter.
    }
  }

  private String seedAdmin() {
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
      Enrollment enrollment = new Enrollment();
      enrollment.setIntegrationId(integration.getId());
      enrollment.setEnrollmentName("admin-device");
      enrollment.setStatus(EnrollmentStatus.VERIFIED);
      enrollment.setActive(true);
      enrollment.setEnrollmentProofToken("enrollment-proof-" + UUID.randomUUID());
      enrollment.setIntegrationPrivateKey("integration-private");
      enrollment.setIntegrationPublicKey("integration-public");
      enrollment.setDevicePublicKey("device-public");
      enrollment.setAuthAttemptChallengeRequired(false);
      enrollment.setCreatedAt(now);
      enrollment.setVerifiedAt(now);
      enrollment = enrollmentRepository.saveAndFlush(enrollment);
      EzkeyAdmin admin = new EzkeyAdmin();
      admin.setUsername("spy-admin");
      admin.setAdminType(EzkeyAdmin.AdminType.GLOBAL_ADMIN);
      admin.setEnrollment(enrollment);
      admin.setCreatedAt(now);
      admin.setActive(true);
      admin.setLifecycleStatus(EzkeyAdmin.AdminLifecycleStatus.ACTIVE);
      return adminRepository.saveAndFlush(admin).getUsername();
    });
  }
}
