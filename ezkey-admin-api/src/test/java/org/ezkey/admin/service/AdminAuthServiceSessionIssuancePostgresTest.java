/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AdminAuthServiceSessionIssuancePostgresTest
 * Description: Session issuance re-reads admin, enrollment and tenant from PostgreSQL (#1586 C1, C4,
 *   B-S1, R2).
 */

package org.ezkey.admin.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.ezkey.admin.config.AdminSecurityProperties;
import org.ezkey.admin.config.AdminTokenRotationProperties;
import org.ezkey.admin.dto.request.AdminLoginRequestDto;
import org.ezkey.admin.dto.response.AdminLoginResponseDto;
import org.ezkey.admin.exception.AdminAuthenticationException;
import org.ezkey.admin.security.AdminPrincipal;
import org.ezkey.alert.service.AlertService;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.audit.util.ClientContext;
import org.ezkey.authattempt.domain.entity.AuthAttempt;
import org.ezkey.authattempt.domain.repository.AuthAttemptRepository;
import org.ezkey.authattempt.service.AuthAttemptCapAlert;
import org.ezkey.authattempt.service.AuthAttemptCreateLock;
import org.ezkey.authattempt.service.AuthAttemptPendingService;
import org.ezkey.authattempt.service.AuthAttemptRespondService;
import org.ezkey.authattempt.service.AuthAttemptService;
import org.ezkey.authattempt.service.AuthAttemptWaitService;
import org.ezkey.config.EzkeyClockConfiguration;
import org.ezkey.config.EzkeyCoreProperties;
import org.ezkey.config.HttpRequestBudgetProperties;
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
import org.ezkey.security.TestEncryptionOperations;
import org.ezkey.service.EntityEligibilityService;
import org.ezkey.signature.SignatureService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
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
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Real PostgreSQL proof that an admin sign-in re-reads its administrator, enrollment and tenant
 * before it issues a session.
 *
 * <p>The login runs the production {@link AdminAuthService}, {@link AuthAttemptService} and {@link
 * AuthAttemptWaitService} against real repositories. The test commits a lifecycle change while the
 * login waits, then marks the attempt {@code ACCEPTED}. A refused issuance must surface as the
 * generic 401 {@link AdminAuthenticationException}, write no token and leave {@code
 * session_issued_at} empty. Only proof-token and challenge generation are stubbed.
 *
 * @since 2026
 */
@SpringBootTest(
    classes = AdminAuthServiceSessionIssuancePostgresTest.TestConfiguration.class,
    webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers(disabledWithoutDocker = true)
class AdminAuthServiceSessionIssuancePostgresTest {

  private static final int PARALLEL_ROUNDS = 8;
  private static final long LOGIN_RESULT_TIMEOUT_SECONDS = 60;
  private static final String DEADLOCK_SQL_STATE = "40P01";

  @Container @ServiceConnection
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:19-alpine").withDatabaseName("ezkey_admin_issuance");

  @DynamicPropertySource
  static void datasourceProps(DynamicPropertyRegistry registry) {
    registry.add("spring.jpa.hibernate.ddl-auto", () -> "create");
    registry.add("spring.flyway.enabled", () -> "false");
    registry.add("spring.sql.init.mode", () -> "never");
    registry.add("spring.jpa.open-in-view", () -> "false");
    // Headroom so the parallel issuance and deactivation transactions, blocked on row locks, never
    // surface as pool timeouts. The waits themselves hold no connection (#1603).
    registry.add("spring.datasource.hikari.maximum-pool-size", () -> "48");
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
    EntityEligibilityService.class,
    TenantService.class
  })
  static class TestConfiguration {

    @Bean
    HttpRequestBudgetProperties httpRequestBudgetProperties() {
      return new HttpRequestBudgetProperties();
    }

    @Bean
    EzkeyCoreProperties ezkeyCoreProperties() {
      return new EzkeyCoreProperties();
    }

    @Bean
    AdminTokenRotationProperties adminTokenRotationProperties() {
      return new AdminTokenRotationProperties();
    }

    @Bean
    EnrollmentRevocationService enrollmentRevocationService(
        EnrollmentRepository enrollmentRepository,
        EzkeyAdminRepository adminRepository,
        AdminTokenRepository adminTokenRepository,
        IntegrationRepository integrationRepository,
        AuthAttemptRepository authAttemptRepository) {
      return new EnrollmentRevocationService(
          enrollmentRepository,
          adminRepository,
          adminTokenRepository,
          integrationRepository,
          mock(AuditLogService.class),
          authAttemptRepository);
    }

    @Bean
    AdminProvisioningService adminProvisioningService(
        TenantRepository tenantRepository,
        EzkeyAdminRepository adminRepository,
        IntegrationRepository integrationRepository,
        EnrollmentRepository enrollmentRepository,
        AdminTokenRepository adminTokenRepository) {
      return new AdminProvisioningService(
          tenantRepository,
          adminRepository,
          integrationRepository,
          enrollmentRepository,
          mock(AdminRecoveryService.class),
          mock(SignatureService.class),
          new AdminSecurityProperties(),
          adminTokenRepository);
    }

    @Bean
    AuthAttemptCapAlert authAttemptCapAlert(ObjectProvider<AlertService> alerts, Clock clock) {
      return new AuthAttemptCapAlert(alerts.getIfAvailable(() -> mock(AlertService.class)), clock);
    }

    @Bean
    AuthAttemptCreateLock authAttemptCreateLock() {
      return new AuthAttemptCreateLock();
    }

    @Bean
    AuthAttemptService authAttemptService(
        AuthAttemptRepository authAttemptRepository,
        EnrollmentRepository enrollmentRepository,
        EzkeyCoreProperties coreProperties,
        AuthAttemptWaitService waitService,
        IntegrationRepository integrationRepository,
        AuthAttemptCreateLock createLock,
        Clock clock) {
      AtomicInteger tokens = new AtomicInteger();
      SignatureService signatureService = mock(SignatureService.class);
      when(signatureService.generateProofToken())
          .thenAnswer(_ -> "proof-" + tokens.incrementAndGet() + "-" + UUID.randomUUID());
      when(signatureService.generateSecureChallenge(anyInt()))
          .thenAnswer(_ -> 10 + java.util.concurrent.ThreadLocalRandom.current().nextInt(90));
      return new AuthAttemptService(
          authAttemptRepository,
          enrollmentRepository,
          signatureService,
          coreProperties,
          mock(AuthAttemptPendingService.class),
          mock(AuthAttemptRespondService.class),
          waitService,
          createLock,
          clock);
    }
  }

  /** Lifecycle change committed while the login waits for the device. */
  enum Revocation {
    TENANT_DEACTIVATED(
        "UPDATE ezkey_tenant SET active = false, version = version + 1 WHERE tenant_id = ?"),
    ENROLLMENT_REVOKED(
        "UPDATE ezkey_enrollment SET enrollment_active = false, enrollment_status = 'REVOKED',"
            + " version = version + 1 WHERE enrollment_id = ?"),
    ADMIN_DEACTIVATED(
        "UPDATE ezkey_admin SET active = false, lifecycle_status = 'DEACTIVATED',"
            + " version = version + 1 WHERE admin_id = ?");

    private final String sql;

    Revocation(String sql) {
      this.sql = sql;
    }

    Integer target(Seeded seeded) {
      return switch (this) {
        case TENANT_DEACTIVATED -> seeded.tenantId();
        case ENROLLMENT_REVOKED -> seeded.enrollmentId();
        case ADMIN_DEACTIVATED -> seeded.adminId();
      };
    }
  }

  /**
   * Lifecycle write that sweeps an administrator's tokens, with the row type it writes. The test
   * holds those rows so that each login (inside issuance) and each write queue on the same lock.
   */
  enum SweepingWrite {
    ENROLLMENT_REVOKE("ezkey_enrollment", "enrollment_id"),
    ENROLLMENT_DEACTIVATE("ezkey_enrollment", "enrollment_id"),
    ADMIN_DEACTIVATE("ezkey_admin", "admin_id");

    private final String table;
    private final String keyColumn;

    SweepingWrite(String table, String keyColumn) {
      this.table = table;
      this.keyColumn = keyColumn;
    }

    Integer key(Seeded seeded) {
      return this == ADMIN_DEACTIVATE ? seeded.adminId() : seeded.enrollmentId();
    }
  }

  private record Seeded(Integer adminId, String username, Integer enrollmentId, Integer tenantId) {}

  @Autowired private AdminAuthService authService;
  @Autowired private TenantService tenantService;
  @Autowired private EnrollmentRevocationService revocationService;
  @Autowired private AdminProvisioningService provisioningService;
  @Autowired private TenantRepository tenantRepository;
  @Autowired private IntegrationRepository integrationRepository;
  @Autowired private EnrollmentRepository enrollmentRepository;
  @Autowired private EzkeyAdminRepository adminRepository;
  @Autowired private TransactionTemplate tx;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private DataSource dataSource;

  private final AtomicInteger sequence = new AtomicInteger();

  @BeforeEach
  void resetRows() {
    TestEncryptionOperations.install();
    jdbc.execute(
        "TRUNCATE TABLE ezkey_admin_tokens, ezkey_auth_attempt, ezkey_admin, ezkey_enrollment,"
            + " ezkey_integration, ezkey_tenant RESTART IDENTITY CASCADE");
  }

  @ParameterizedTest(name = "{0} during a wait gives 401 and no session")
  @EnumSource(Revocation.class)
  @DisplayName("C1 (a)(b)(c): revocation committed during the wait refuses issuance with 401")
  void revocationDuringWaitRefusesIssuance(Revocation revocation) throws Exception {
    Seeded seeded = seed(EzkeyAdmin.AdminType.TENANT_ADMIN);
    ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      Future<AdminLoginResponseDto> login = pool.submit(() -> signIn(seeded));
      Integer attemptId = awaitPendingAttempt(seeded.enrollmentId());

      jdbc.update(revocation.sql, revocation.target(seeded));
      accept(attemptId);

      Throwable failure = failureOf(login);
      assertThat(failure)
          .as("issuance after %s", revocation)
          .isInstanceOf(AdminAuthenticationException.class)
          .hasMessage("Authentication failed");
      assertThat(tokenCount(seeded.adminId())).isZero();
      assertThat(sessionIssuedAt(attemptId)).isNull();
    } finally {
      pool.shutdownNow();
    }
  }

  @ParameterizedTest(name = "{0} gets a session")
  @EnumSource(EzkeyAdmin.AdminType.class)
  @DisplayName("C1 (d): an operational Global, Tenant or Integration Admin gets a session")
  void operationalAdminGetsSession(EzkeyAdmin.AdminType adminType) throws Exception {
    Seeded seeded = seed(adminType);
    ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      Future<AdminLoginResponseDto> login = pool.submit(() -> signIn(seeded));
      Integer attemptId = awaitPendingAttempt(seeded.enrollmentId());

      accept(attemptId);

      AdminLoginResponseDto response = login.get(LOGIN_RESULT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
      assertThat(response.token()).startsWith("ezkey_");
      assertThat(response.adminId()).isEqualTo(seeded.adminId());
      assertThat(tokenCount(seeded.adminId())).isEqualTo(1);
      assertThat(sessionIssuedAt(attemptId)).isNotNull();
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  @DisplayName("C4: logins and tenant deactivations in parallel never deadlock nor fail with 5xx")
  void parallelLoginAndTenantDeactivationNeverDeadlock() throws Exception {
    Seeded actor = seed(EzkeyAdmin.AdminType.GLOBAL_ADMIN);
    AdminPrincipal principal =
        new AdminPrincipal(actor.adminId(), EzkeyAdmin.AdminType.GLOBAL_ADMIN, null, null);
    List<Seeded> tenants = new ArrayList<>();
    for (int i = 0; i < PARALLEL_ROUNDS; i++) {
      Seeded seeded = seed(EzkeyAdmin.AdminType.TENANT_ADMIN);
      // A live session makes login rotation and the deactivation sweep contend on token rows.
      insertActiveSession(seeded);
      tenants.add(seeded);
    }

    ExecutorService pool = Executors.newFixedThreadPool(PARALLEL_ROUNDS * 2);
    try (Connection blocker = dataSource.getConnection()) {
      List<Future<AdminLoginResponseDto>> logins = new ArrayList<>();
      for (Seeded seeded : tenants) {
        logins.add(pool.submit(() -> signIn(seeded)));
      }
      List<Integer> attemptIds = new ArrayList<>();
      for (Seeded seeded : tenants) {
        attemptIds.add(awaitPendingAttempt(seeded.enrollmentId()));
      }

      // A third transaction holds every tenant row so that each login (already holding its admin
      // and enrollment rows) and each deactivation queue on the same tenant lock, then race.
      blocker.setAutoCommit(false);
      try (PreparedStatement lock =
          blocker.prepareStatement(
              "SELECT tenant_id FROM ezkey_tenant WHERE tenant_id = ANY (?) FOR UPDATE")) {
        lock.setArray(
            1,
            blocker.createArrayOf(
                "integer", tenants.stream().map(Seeded::tenantId).toArray(Integer[]::new)));
        lock.executeQuery().close();
      }
      // PostgreSQL grants a row lock to waiters in arrival order: even rounds queue the login
      // first, odd rounds queue the deactivation first, so both orders are exercised.
      List<Future<Boolean>> deactivations = new ArrayList<>();
      for (int i = 0; i < tenants.size(); i++) {
        if (i % 2 == 0) {
          accept(attemptIds.get(i));
        } else {
          deactivations.add(deactivate(pool, tenants.get(i), principal));
        }
      }
      awaitLockWaiters(PARALLEL_ROUNDS);
      for (int i = 0; i < tenants.size(); i++) {
        if (i % 2 == 0) {
          deactivations.add(deactivate(pool, tenants.get(i), principal));
        } else {
          accept(attemptIds.get(i));
        }
      }
      awaitLockWaiters(PARALLEL_ROUNDS * 2);
      blocker.commit();

      for (Future<Boolean> deactivation : deactivations) {
        assertThat(deactivation.get(LOGIN_RESULT_TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
      }
      int issued = 0;
      int refused = 0;
      for (Future<AdminLoginResponseDto> login : logins) {
        try {
          login.get(LOGIN_RESULT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
          issued++;
        } catch (ExecutionException ex) {
          assertThat(hasSqlState(ex.getCause(), DEADLOCK_SQL_STATE))
              .as("deadlock in %s", ex.getCause())
              .isFalse();
          assertThat(ex.getCause())
              .as("only the generic 401 may refuse a login")
              .isInstanceOf(AdminAuthenticationException.class);
          refused++;
        }
      }
      assertThat(issued).as("logins that won the tenant lock").isPositive();
      assertThat(refused).as("logins that queued behind a deactivation").isPositive();
    } finally {
      pool.shutdownNow();
    }

    for (Seeded seeded : tenants) {
      assertThat(activeTokenCount(seeded.adminId()))
          .as("no live session survives the deactivation of tenant %s", seeded.tenantId())
          .isZero();
    }
  }

  @ParameterizedTest(name = "{0}")
  @EnumSource(SweepingWrite.class)
  @DisplayName(
      "B-S1: logins and enrollment or admin revocations in parallel never deadlock; the"
          + " revocation succeeds and no session survives it")
  void parallelLoginAndRevocationNeverDeadlock(SweepingWrite write) throws Exception {
    Seeded actor = seed(EzkeyAdmin.AdminType.GLOBAL_ADMIN);
    AdminPrincipal principal =
        new AdminPrincipal(actor.adminId(), EzkeyAdmin.AdminType.GLOBAL_ADMIN, null, null);
    List<Seeded> targets = new ArrayList<>();
    for (int i = 0; i < PARALLEL_ROUNDS; i++) {
      Seeded seeded = seed(EzkeyAdmin.AdminType.TENANT_ADMIN);
      insertActiveSession(seeded);
      targets.add(seeded);
    }

    ExecutorService pool = Executors.newFixedThreadPool(PARALLEL_ROUNDS * 2);
    try (Connection blocker = dataSource.getConnection()) {
      List<Future<AdminLoginResponseDto>> logins = new ArrayList<>();
      for (Seeded seeded : targets) {
        logins.add(pool.submit(() -> signIn(seeded)));
      }
      List<Integer> attemptIds = new ArrayList<>();
      for (Seeded seeded : targets) {
        attemptIds.add(awaitPendingAttempt(seeded.enrollmentId()));
      }

      blocker.setAutoCommit(false);
      try (PreparedStatement lock =
          blocker.prepareStatement(
              "SELECT 1 FROM "
                  + write.table
                  + " WHERE "
                  + write.keyColumn
                  + " = ANY (?) FOR UPDATE")) {
        lock.setArray(
            1,
            blocker.createArrayOf(
                "integer", targets.stream().map(write::key).toArray(Integer[]::new)));
        lock.executeQuery().close();
      }
      List<Future<?>> revocations = new ArrayList<>();
      for (int i = 0; i < targets.size(); i++) {
        if (i % 2 == 0) {
          accept(attemptIds.get(i));
        } else {
          revocations.add(revoke(pool, write, targets.get(i), principal));
        }
      }
      awaitLockWaiters(PARALLEL_ROUNDS);
      for (int i = 0; i < targets.size(); i++) {
        if (i % 2 == 0) {
          revocations.add(revoke(pool, write, targets.get(i), principal));
        } else {
          accept(attemptIds.get(i));
        }
      }
      awaitLockWaiters(PARALLEL_ROUNDS * 2);
      blocker.commit();

      for (Future<?> revocation : revocations) {
        try {
          revocation.get(LOGIN_RESULT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException ex) {
          throw new AssertionError(write + " failed: " + ex.getCause(), ex.getCause());
        }
      }
      int issued = 0;
      int refused = 0;
      for (Future<AdminLoginResponseDto> login : logins) {
        try {
          login.get(LOGIN_RESULT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
          issued++;
        } catch (ExecutionException ex) {
          assertThat(hasSqlState(ex.getCause(), DEADLOCK_SQL_STATE))
              .as("deadlock in %s", ex.getCause())
              .isFalse();
          assertThat(ex.getCause())
              .as("only the generic 401 may refuse a login")
              .isInstanceOf(AdminAuthenticationException.class);
          refused++;
        }
      }
      assertThat(issued).as("logins that won the row lock").isPositive();
      assertThat(refused).as("logins that queued behind the revocation").isPositive();
    } finally {
      pool.shutdownNow();
    }

    for (Seeded seeded : targets) {
      assertThat(activeTokenCount(seeded.adminId()))
          .as("no live session survives %s of admin %s", write, seeded.adminId())
          .isZero();
    }
  }

  @Test
  @DisplayName(
      "R2: a second cancel of a real pending login succeeds, as it does for an unknown username")
  void secondCancelOfRealLoginSucceedsLikeDecoy() {
    Seeded seeded = seed(EzkeyAdmin.AdminType.TENANT_ADMIN);
    AdminLoginResponseDto real =
        authService.authenticate(new AdminLoginRequestDto(seeded.username()));
    AdminLoginResponseDto decoy =
        authService.authenticate(new AdminLoginRequestDto("ghost-" + sequence.incrementAndGet()));

    authService.cancelPasswordlessAuth(real.authAttemptId(), real.waiterSecret());
    authService.cancelPasswordlessAuth(real.authAttemptId(), real.waiterSecret());
    authService.cancelPasswordlessAuth(decoy.authAttemptId(), decoy.waiterSecret());
    authService.cancelPasswordlessAuth(decoy.authAttemptId(), decoy.waiterSecret());

    assertThat(
            jdbc.queryForObject(
                "SELECT auth_attempt_status FROM ezkey_auth_attempt WHERE auth_attempt_id = ?",
                String.class,
                real.authAttemptId()))
        .isEqualTo("EXPIRED");
  }

  private Future<?> revoke(
      ExecutorService pool, SweepingWrite write, Seeded seeded, AdminPrincipal principal) {
    ClientContext context = new ClientContext("127.0.0.1", "issuance-test");
    return pool.submit(() -> {
      switch (write) {
        case ENROLLMENT_REVOKE ->
            revocationService.revoke(seeded.enrollmentId(), principal, "test", context, null);
        case ENROLLMENT_DEACTIVATE ->
            revocationService.deactivate(seeded.enrollmentId(), principal, "test", context, null);
        case ADMIN_DEACTIVATE ->
            assertThat(provisioningService.deactivateAdmin(seeded.adminId(), principal)).isTrue();
      }
      return null;
    });
  }

  private Future<Boolean> deactivate(
      ExecutorService pool, Seeded seeded, AdminPrincipal principal) {
    return pool.submit(() -> tenantService.deactivateTenant(seeded.tenantId(), principal));
  }

  private AdminLoginResponseDto signIn(Seeded seeded) {
    AdminLoginResponseDto pending =
        authService.authenticate(new AdminLoginRequestDto(seeded.username()));
    return authService.waitForPasswordlessAuth(
        pending.authAttemptId(), pending.challengeCode(), pending.waiterSecret());
  }

  private Seeded seed(EzkeyAdmin.AdminType adminType) {
    int n = sequence.incrementAndGet();
    return tx.execute(_ -> {
      OffsetDateTime now = OffsetDateTime.now();
      Tenant system = tenant("system-" + n, true, now);
      Integration adminIntegration = integration(system, "admin-mfa-" + n, true, now);
      Enrollment enrollment = enrollment(adminIntegration.getId(), n, now);

      EzkeyAdmin admin = new EzkeyAdmin();
      admin.setUsername("admin-" + n);
      admin.setAdminType(adminType);
      admin.setEnrollment(enrollment);
      admin.setCreatedAt(now);
      admin.setActive(true);
      admin.setLifecycleStatus(EzkeyAdmin.AdminLifecycleStatus.ACTIVE);
      Integer tenantId = null;
      if (adminType != EzkeyAdmin.AdminType.GLOBAL_ADMIN) {
        Tenant tenant = tenant("tenant-" + n, false, now);
        admin.setTenant(tenant);
        tenantId = tenant.getTenantId();
        if (adminType == EzkeyAdmin.AdminType.INTEGRATION_ADMIN) {
          admin.setIntegration(integration(tenant, "scoped-" + n, false, now));
        }
      }
      EzkeyAdmin saved = adminRepository.saveAndFlush(admin);
      return new Seeded(
          saved.getAdminId(), saved.getUsername(), enrollment.getEnrollmentId(), tenantId);
    });
  }

  private Tenant tenant(String name, boolean system, OffsetDateTime now) {
    Tenant tenant = new Tenant();
    tenant.setTenantName(name);
    tenant.setIsSystemTenant(system);
    tenant.setActive(true);
    tenant.setCreatedAt(now);
    return tenantRepository.saveAndFlush(tenant);
  }

  private Integration integration(Tenant tenant, String code, boolean system, OffsetDateTime now) {
    Integration integration = new Integration();
    integration.setTenant(tenant);
    integration.setName(code);
    integration.setCode(code);
    integration.setIsSystemIntegration(system);
    integration.setCreatedAt(now);
    return integrationRepository.saveAndFlush(integration);
  }

  private Enrollment enrollment(Integer integrationId, int n, OffsetDateTime now) {
    Enrollment enrollment = new Enrollment();
    enrollment.setIntegrationId(integrationId);
    enrollment.setEnrollmentName("admin-device-" + n);
    enrollment.setStatus(EnrollmentStatus.VERIFIED);
    enrollment.setActive(true);
    enrollment.setEnrollmentProofToken("enrollment-proof-" + n + "-" + UUID.randomUUID());
    enrollment.setIntegrationPrivateKey("integration-private-" + n);
    enrollment.setIntegrationPublicKey("integration-public-" + n);
    enrollment.setDevicePublicKey("device-public-" + n);
    enrollment.setCreatedAt(now);
    enrollment.setVerifiedAt(now);
    return enrollmentRepository.saveAndFlush(enrollment);
  }

  private Integer awaitPendingAttempt(Integer enrollmentId) throws InterruptedException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(LOGIN_RESULT_TIMEOUT_SECONDS);
    while (System.nanoTime() < deadline) {
      List<Integer> ids =
          jdbc.queryForList(
              "SELECT auth_attempt_id FROM ezkey_auth_attempt WHERE enrollment_id = ?"
                  + " AND auth_attempt_status = 'PENDING'",
              Integer.class,
              enrollmentId);
      if (!ids.isEmpty()) {
        return ids.get(0);
      }
      Thread.sleep(25);
    }
    throw new AssertionError("No pending auth attempt for enrollment " + enrollmentId);
  }

  private void insertActiveSession(Seeded seeded) {
    jdbc.update(
        "INSERT INTO ezkey_admin_tokens (bearer_token_hash, admin_id, admin_type, token_purpose,"
            + " tenant_id, created_at, expires_at, active) VALUES (?, ?, 'TENANT_ADMIN', 'SESSION',"
            + " ?, now(), now() + interval '1 hour', true)",
        UUID.randomUUID().toString().replace("-", ""),
        seeded.adminId(),
        seeded.tenantId());
  }

  private void awaitLockWaiters(int expected) throws InterruptedException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(LOGIN_RESULT_TIMEOUT_SECONDS);
    while (System.nanoTime() < deadline) {
      Integer waiting =
          jdbc.queryForObject(
              "SELECT COUNT(*) FROM pg_stat_activity WHERE datname = current_database()"
                  + " AND wait_event_type = 'Lock'",
              Integer.class);
      if (waiting != null && waiting >= expected) {
        return;
      }
      Thread.sleep(25);
    }
    throw new AssertionError("Fewer than " + expected + " sessions queued on the tenant locks");
  }

  private void accept(Integer attemptId) {
    jdbc.update(
        "UPDATE ezkey_auth_attempt SET auth_attempt_status = 'ACCEPTED' WHERE auth_attempt_id = ?",
        attemptId);
  }

  private int tokenCount(Integer adminId) {
    return jdbc.queryForObject(
        "SELECT COUNT(*) FROM ezkey_admin_tokens WHERE admin_id = ?", Integer.class, adminId);
  }

  private int activeTokenCount(Integer adminId) {
    return jdbc.queryForObject(
        "SELECT COUNT(*) FROM ezkey_admin_tokens WHERE admin_id = ? AND active = true",
        Integer.class,
        adminId);
  }

  private OffsetDateTime sessionIssuedAt(Integer attemptId) {
    return jdbc.queryForObject(
        "SELECT session_issued_at FROM ezkey_auth_attempt WHERE auth_attempt_id = ?",
        OffsetDateTime.class,
        attemptId);
  }

  private static Throwable failureOf(Future<?> future) throws Exception {
    try {
      Object value = future.get(LOGIN_RESULT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
      throw new AssertionError("Expected a refused issuance, got " + value);
    } catch (ExecutionException ex) {
      return ex.getCause();
    }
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
