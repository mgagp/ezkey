/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AdminWaitConnectionHoldingPostgresTest
 * Description: Admin login waits, decoy and real, hold no JDBC connection between polls (#1603).
 */

package org.ezkey.admin.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;
import javax.sql.DataSource;
import org.ezkey.admin.dto.request.AdminLoginRequestDto;
import org.ezkey.admin.dto.response.AdminLoginResponseDto;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs more concurrent admin login waits than the Hikari pool has connections and samples the pool
 * between polls (#1603). A wait that held its connection would pin the pool at its maximum and
 * starve the probe query; a wait that borrows one only for each short poll leaves it nearly idle.
 *
 * <p>The waits are the service-level shapes (blocking decoy login, decoy and real {@code
 * passwordless-wait}). The web layer's OSIV exclusions are proven by {@code
 * AdminOpenInViewConfigPoolTest}.
 */
@SpringBootTest(
    classes = AdminAuthServiceSessionIssuancePostgresTest.TestConfiguration.class,
    webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers(disabledWithoutDocker = true)
class AdminWaitConnectionHoldingPostgresTest {

  private static final int POOL = 3;

  /** Polls run every 2 s from each wait's start; samples sit between them. */
  private static final long[] SAMPLE_AT_MILLIS = {800, 1000, 1200, 2800, 3000, 3200};

  /** One poll may overlap a sample; a held connection per waiter would show {@link #POOL}. */
  private static final int MAX_ACTIVE_BETWEEN_POLLS = 2;

  @Container @ServiceConnection
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:19-alpine").withDatabaseName("ezkey_wait_pool");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.jpa.hibernate.ddl-auto", () -> "create");
    registry.add("spring.flyway.enabled", () -> "false");
    registry.add("spring.sql.init.mode", () -> "never");
    registry.add("spring.jpa.open-in-view", () -> "false");
    registry.add("spring.datasource.hikari.maximum-pool-size", () -> String.valueOf(POOL));
    registry.add("spring.datasource.hikari.connection-timeout", () -> "1000");
  }

  @Autowired private AdminAuthService authService;
  @Autowired private EzkeyCoreProperties coreProperties;
  @Autowired private TenantRepository tenantRepository;
  @Autowired private IntegrationRepository integrationRepository;
  @Autowired private EnrollmentRepository enrollmentRepository;
  @Autowired private EzkeyAdminRepository adminRepository;
  @Autowired private TransactionTemplate tx;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private DataSource dataSource;

  private record PoolReading(
      int maxActive, int maxAwaiting, boolean probeOk, long probeMillis, List<String> outcomes) {}

  @BeforeEach
  void reset() {
    EncryptionOperationsHolder.clear();
    coreProperties.getAuthAttempt().setTtlSeconds(6);
    jdbc.execute(
        "TRUNCATE TABLE ezkey_admin_tokens, ezkey_auth_attempt, ezkey_admin, ezkey_enrollment,"
            + " ezkey_integration, ezkey_tenant RESTART IDENTITY CASCADE");
  }

  @Test
  @DisplayName("Blocking decoy logins beyond the pool size hold no connection while they wait")
  void decoyBlockingLoginsHoldNoConnection() throws Exception {
    PoolReading reading =
        runConcurrently(
            POOL + 1,
            i ->
                () ->
                    authService.authenticate(
                        new AdminLoginRequestDto("nobody-" + i, false, false)));

    assertNoConnectionHeld("decoy blocking login", reading);
  }

  @Test
  @DisplayName("Decoy passwordless waits beyond the pool size hold no connection while they wait")
  void decoyPasswordlessWaitsHoldNoConnection() throws Exception {
    List<AdminLoginResponseDto> ghosts = pendingLogins(ghostNames("ghost", POOL + 1));

    PoolReading reading = runConcurrently(POOL + 1, i -> () -> passwordlessWait(ghosts.get(i)));

    assertNoConnectionHeld("decoy passwordless-wait", reading);
  }

  @Test
  @DisplayName("Real passwordless waits beyond the pool size hold no connection while they wait")
  void realPasswordlessWaitsHoldNoConnection() throws Exception {
    List<AdminLoginResponseDto> real = pendingLogins(seedAdmins(POOL + 1));

    PoolReading reading = runConcurrently(POOL + 1, i -> () -> passwordlessWait(real.get(i)));

    assertNoConnectionHeld("real passwordless-wait", reading);
  }

  @Test
  @DisplayName("Three times the pool in mixed decoy and real waits leaves the pool usable")
  void mixedWaitsThreeTimesThePoolHoldNoConnection() throws Exception {
    List<AdminLoginResponseDto> real = pendingLogins(seedAdmins(POOL));
    List<AdminLoginResponseDto> ghosts = pendingLogins(ghostNames("mixed-ghost", POOL));

    PoolReading reading =
        runConcurrently(
            3 * POOL,
            i -> {
              int k = i / 3;
              return switch (i % 3) {
                case 0 ->
                    () ->
                        authService.authenticate(
                            new AdminLoginRequestDto("mixed-block-" + k, false, false));
                case 1 -> () -> passwordlessWait(ghosts.get(k));
                default -> () -> passwordlessWait(real.get(k));
              };
            });

    assertNoConnectionHeld("mixed 3x pool", reading);
  }

  private AdminLoginResponseDto passwordlessWait(AdminLoginResponseDto pending) {
    return authService.waitForPasswordlessAuth(
        pending.authAttemptId(), null, pending.waiterSecret());
  }

  private List<AdminLoginResponseDto> pendingLogins(List<String> usernames) {
    List<AdminLoginResponseDto> pending = new ArrayList<>();
    for (String username : usernames) {
      AdminLoginResponseDto response =
          authService.authenticate(new AdminLoginRequestDto(username, false, true));
      assertThat(response.status()).isEqualTo("pending");
      pending.add(response);
    }
    return pending;
  }

  private static List<String> ghostNames(String prefix, int count) {
    List<String> names = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      names.add(prefix + "-" + i);
    }
    return names;
  }

  /**
   * Starts every wait at once, samples the pool between polls, then probes it with one query.
   *
   * @param waiters number of concurrent waits
   * @param task the wait run by waiter {@code i}
   * @return the highest readings and each waiter's outcome
   */
  private PoolReading runConcurrently(int waiters, IntFunction<Callable<Object>> task)
      throws Exception {
    HikariPoolMXBean pool = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
    ExecutorService executor = Executors.newFixedThreadPool(waiters);
    try {
      List<Future<Object>> futures = new ArrayList<>();
      long start = System.nanoTime();
      for (int i = 0; i < waiters; i++) {
        Callable<Object> wait = task.apply(i);
        futures.add(
            executor.submit(() -> {
              try {
                return wait.call();
              } catch (Exception endOfWait) {
                return endOfWait;
              }
            }));
      }
      int maxActive = 0;
      int maxAwaiting = 0;
      for (long sampleAt : SAMPLE_AT_MILLIS) {
        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        Thread.sleep(Math.max(0, sampleAt - elapsed));
        maxActive = Math.max(maxActive, pool.getActiveConnections());
        maxAwaiting = Math.max(maxAwaiting, pool.getThreadsAwaitingConnection());
      }
      long probeStart = System.nanoTime();
      boolean probeOk;
      try {
        jdbc.queryForObject("SELECT 1", Integer.class);
        probeOk = true;
      } catch (RuntimeException poolExhausted) {
        probeOk = false;
      }
      long probeMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - probeStart);
      List<String> outcomes = new ArrayList<>();
      for (Future<Object> future : futures) {
        outcomes.add(describe(future.get(60, TimeUnit.SECONDS)));
      }
      return new PoolReading(maxActive, maxAwaiting, probeOk, probeMillis, outcomes);
    } finally {
      executor.shutdownNow();
    }
  }

  private static String describe(Object outcome) {
    if (outcome instanceof Exception e) {
      String message = String.valueOf(e.getMessage()).replaceAll("\\s+", " ");
      return e.getClass().getSimpleName() + ": " + message;
    }
    return outcome == null ? "null" : outcome.getClass().getSimpleName();
  }

  private static void assertNoConnectionHeld(String scenario, PoolReading reading) {
    System.out.printf(
        "WAIT-POOL %s: waiters=%d pool=%d maxActive=%d maxAwaiting=%d probeOk=%s probeMs=%d%n",
        scenario,
        reading.outcomes().size(),
        POOL,
        reading.maxActive(),
        reading.maxAwaiting(),
        reading.probeOk(),
        reading.probeMillis());
    assertThat(reading.probeOk()).as("%s: probe query during the waits", scenario).isTrue();
    assertThat(reading.maxActive())
        .as("%s: active connections between polls", scenario)
        .isLessThanOrEqualTo(MAX_ACTIVE_BETWEEN_POLLS);
    assertThat(reading.maxAwaiting()).as("%s: threads waiting for a connection", scenario).isZero();
    assertThat(reading.outcomes())
        .as("%s: no waiter failed on the pool", scenario)
        .noneMatch(o -> o.contains("Connection") || o.contains("EntityManager"));
  }

  private List<String> seedAdmins(int count) {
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
      List<String> usernames = new ArrayList<>();
      for (int i = 0; i < count; i++) {
        Enrollment enrollment = new Enrollment();
        enrollment.setIntegrationId(integration.getId());
        enrollment.setEnrollmentName("admin-device-" + i);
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
        admin.setUsername("admin-" + i);
        admin.setAdminType(EzkeyAdmin.AdminType.GLOBAL_ADMIN);
        admin.setEnrollment(enrollment);
        admin.setCreatedAt(now);
        admin.setActive(true);
        admin.setLifecycleStatus(EzkeyAdmin.AdminLifecycleStatus.ACTIVE);
        usernames.add(adminRepository.saveAndFlush(admin).getUsername());
      }
      return usernames;
    });
  }
}
