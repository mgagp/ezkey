/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: EnrollmentReenrollPostgresTest
 * Description: Re-enrollment lock, live replacement and double submit on Postgres (#1788).
 */

package org.ezkey.admin.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import jakarta.persistence.EntityManager;
import jakarta.servlet.http.HttpServletRequest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.ezkey.admin.controller.EnrollmentController;
import org.ezkey.admin.exception.ReenrollPendingNameConflictException;
import org.ezkey.admin.exception.ReenrollReplacementPendingException;
import org.ezkey.admin.security.AccessControlService;
import org.ezkey.admin.security.AdminPrincipal;
import org.ezkey.audit.domain.entity.AuditLog;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.audit.support.AuditEntityFkResolver;
import org.ezkey.config.EnrollmentProperties;
import org.ezkey.config.EzkeyCoreProperties;
import org.ezkey.enrollment.domain.EnrollmentStatus;
import org.ezkey.enrollment.domain.entity.Enrollment;
import org.ezkey.enrollment.domain.repository.EnrollmentRepository;
import org.ezkey.enrollment.dto.EnrollmentReenrollRequestDto;
import org.ezkey.enrollment.mapper.EnrollmentAdminMapper;
import org.ezkey.enrollment.service.EnrollmentBindService;
import org.ezkey.enrollment.service.EnrollmentService;
import org.ezkey.enrollment.service.EnrollmentVerifyService;
import org.ezkey.exception.EnrollmentExceptionHandler;
import org.ezkey.exception.ResourceNotFoundException;
import org.ezkey.integration.domain.IntegrationLifecycleStatus;
import org.ezkey.integration.domain.entity.EzkeyAdmin.AdminType;
import org.ezkey.integration.domain.entity.Integration;
import org.ezkey.integration.domain.entity.Tenant;
import org.ezkey.integration.domain.repository.EzkeyAdminRepository;
import org.ezkey.integration.domain.repository.IntegrationRepository;
import org.ezkey.security.EncryptionEntityListener;
import org.ezkey.security.TestEncryptionOperations;
import org.ezkey.service.EntityEligibilityService;
import org.ezkey.signature.SignatureService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Postgres proof for the per-source lock, the live-replacement predicate and a double submission
 * (#1788, T6, T7, T15–T17).
 *
 * @since 2026
 */
@SpringBootTest(
    classes = EnrollmentReenrollPostgresTest.TestConfiguration.class,
    webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers(disabledWithoutDocker = true)
class EnrollmentReenrollPostgresTest {

  private static final int POOL = 4;

  private static final int INTEGRATION_ID = 7;

  @Container @ServiceConnection
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:19-alpine").withDatabaseName("ezkey_reenroll");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.jpa.hibernate.ddl-auto", () -> "create");
    registry.add("spring.flyway.enabled", () -> "false");
    registry.add("spring.sql.init.mode", () -> "never");
    registry.add("spring.jpa.open-in-view", () -> "false");
    registry.add("spring.datasource.hikari.maximum-pool-size", () -> String.valueOf(POOL));
    registry.add("spring.datasource.hikari.minimum-idle", () -> String.valueOf(POOL));
  }

  @Autowired private EnrollmentRepository enrollmentRepository;
  @Autowired private EnrollmentReenrollService service;
  @Autowired private IntegrationRepository integrationRepository;
  @Autowired private DataSource dataSource;
  @Autowired private PlatformTransactionManager transactionManager;
  @Autowired private EntityManager entityManager;
  @Autowired private EnrollmentController controller;
  @Autowired private AuditLogService auditLogService;
  @Autowired private AccessControlService accessControlService;

  private final AdminPrincipal principal = new AdminPrincipal(9, AdminType.TENANT_ADMIN, 3, null);
  private final EnrollmentExceptionHandler handler = new EnrollmentExceptionHandler();

  @BeforeEach
  void resetRowsAndIntegration() {
    // At-rest encryption is always on (#942). The listener refuses a flush until operations exist.
    TestEncryptionOperations.install();
    enrollmentRepository.deleteAll();
    Integration integration = new Integration();
    integration.setId(INTEGRATION_ID);
    integration.setCode("app");
    integration.setLifecycleStatus(IntegrationLifecycleStatus.ACTIVE);
    integration.setIsSystemIntegration(false);
    Tenant tenant = new Tenant("Acme", "tests");
    tenant.setTenantId(3);
    tenant.setActive(true);
    integration.setTenant(tenant);
    when(integrationRepository.findById(INTEGRATION_ID)).thenReturn(Optional.of(integration));
  }

  @Test
  void sharedUserIdRequiresAnExactActiveVerifiedMatchInTheSourceIntegration() {
    Enrollment source = save("source", EnrollmentStatus.REVOKED, false, null, null);
    Enrollment inactive = save("inactive", EnrollmentStatus.VERIFIED, false, null, null);
    inactive.setUserIdentifier("ada");
    enrollmentRepository.saveAndFlush(inactive);
    Enrollment pending = save("pending", EnrollmentStatus.CREATED, true, null, null);
    pending.setUserIdentifier("ada");
    enrollmentRepository.saveAndFlush(pending);
    assertThat(service.hasSharedUserId(source.getEnrollmentId(), "ada")).isFalse();

    Enrollment active = save("active", EnrollmentStatus.VERIFIED, true, null, null);
    active.setUserIdentifier("ada");
    active.setIntegrationId(INTEGRATION_ID + 1);
    enrollmentRepository.saveAndFlush(active);
    assertThat(service.hasSharedUserId(source.getEnrollmentId(), "ada")).isFalse();

    Enrollment match = save("match", EnrollmentStatus.VERIFIED, true, null, null);
    match.setUserIdentifier("ada");
    enrollmentRepository.saveAndFlush(match);

    assertThat(service.hasSharedUserId(source.getEnrollmentId(), " ada ")).isTrue();
    assertThat(service.hasSharedUserId(source.getEnrollmentId(), "Ada")).isFalse();
    assertThat(service.hasSharedUserId(source.getEnrollmentId(), "ad")).isFalse();
    assertThat(service.hasSharedUserId(source.getEnrollmentId(), " ")).isFalse();
  }

  @Test
  @DisplayName("T6: the new row has new secrets and the source secrets stay out of the log")
  void newRowDoesNotReuseSecrets() {
    Enrollment source = save("Ada phone", EnrollmentStatus.REVOKED, false, null, null);
    String proof = source.getEnrollmentProofToken();
    String privateKey = source.getIntegrationPrivateKey();
    Logger logger = (Logger) LoggerFactory.getLogger(EnrollmentReenrollService.class);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
    EnrollmentReenrollResult result;
    try {
      result = service.reenroll(source.getEnrollmentId(), request("Ada phone"), principal);
    } finally {
      logger.detachAppender(appender);
    }

    Enrollment created =
        enrollmentRepository.findById(result.response().getEnrollmentId()).orElseThrow();
    assertThat(created.getEnrollmentProofToken()).isNotEqualTo(proof);
    assertThat(created.getIntegrationPrivateKey()).isNotEqualTo(privateKey);
    assertThat(created.getIntegrationPublicKey()).isNotEqualTo(source.getIntegrationPublicKey());
    assertThat(created.getDevicePublicKey()).isNull();
    assertThat(created.getStatus()).isEqualTo(EnrollmentStatus.CREATED);
    assertThat(created.getActive()).isFalse();
    assertThat(created.getReplacesEnrollmentId()).isEqualTo(source.getEnrollmentId());
    assertThat(created.getEnrollmentChallenge()).isNotNull();
    assertThat(appender.list)
        .allSatisfy(event ->
            assertThat(event.getFormattedMessage())
                .doesNotContain(proof)
                .doesNotContain(privateKey));
  }

  @Test
  @DisplayName("T7: a live replacement blocks, and an expired or closed one does not")
  void liveReplacementPredicate() {
    assertBlocked(EnrollmentStatus.VERIFIED, true, null);
    assertBlocked(EnrollmentStatus.VERIFIED, false, null);
    assertBlocked(EnrollmentStatus.CREATED, false, null);
    assertBlocked(EnrollmentStatus.CREATED, false, OffsetDateTime.now().plusDays(1));
    assertBlocked(EnrollmentStatus.BOUND, false, OffsetDateTime.now().plusHours(1));

    assertAllowed(EnrollmentStatus.CREATED, OffsetDateTime.now().minusMinutes(1));
    assertAllowed(EnrollmentStatus.BOUND, OffsetDateTime.now().minusMinutes(1));
    assertAllowed(EnrollmentStatus.EXPIRED, null);
    assertAllowed(EnrollmentStatus.REVOKED, null);
    assertAllowed(EnrollmentStatus.INVALID, null);
  }

  @Test
  @DisplayName("Same-name pending invitation is a best-effort 409; an expired twin is not")
  void sameNameIsBestEffort() {
    Enrollment source = save("Ada phone", EnrollmentStatus.REVOKED, false, null, null);
    save("Ada phone", EnrollmentStatus.CREATED, false, OffsetDateTime.now().plusDays(1), null);

    assertThatThrownBy(
            () -> service.reenroll(source.getEnrollmentId(), request("Ada phone"), principal))
        .isInstanceOf(ReenrollPendingNameConflictException.class);

    enrollmentRepository.deleteAll();
    Enrollment again = save("Ada phone", EnrollmentStatus.REVOKED, false, null, null);
    save("Ada phone", EnrollmentStatus.CREATED, false, OffsetDateTime.now().minusMinutes(1), null);
    assertThat(
            service.reenroll(again.getEnrollmentId(), request("Ada phone"), principal).response())
        .isNotNull();
  }

  @Test
  @DisplayName("T15: re-enrolling a deleted source is not found")
  void deletedSourceIsNotFound() {
    Enrollment source = save("Ada phone", EnrollmentStatus.REVOKED, false, null, null);
    Integer id = source.getEnrollmentId();
    enrollmentRepository.delete(source);

    assertThatThrownBy(() -> service.reenroll(id, request("Ada phone"), principal))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  @DisplayName("A double submission on one source is exactly one 201 and one 409")
  void doubleSubmissionIsOneCreatedAndOneConflict() throws Exception {
    Enrollment source = save("Ada phone", EnrollmentStatus.REVOKED, false, null, null);
    List<Integer> statuses = submitConcurrently(source.getEnrollmentId(), 2);

    assertThat(statuses).containsExactlyInAnyOrder(201, 409);
    assertPoolIdle();
  }

  @Test
  @DisplayName("T16: three times the pool still leaves exactly one live replacement")
  void concurrentSubmissionsLeaveOneLiveReplacement() throws Exception {
    Enrollment source = save("Ada phone", EnrollmentStatus.REVOKED, false, null, null);
    List<Integer> statuses = submitConcurrently(source.getEnrollmentId(), 3 * POOL);

    assertThat(statuses.stream().filter(code -> code == 201).count()).isEqualTo(1);
    assertThat(statuses.stream().filter(code -> code == 409).count()).isEqualTo(3L * POOL - 1);
    assertThat(
            enrollmentRepository.findLiveReplacementId(
                source.getEnrollmentId(), OffsetDateTime.now()))
        .isPresent();
    assertPoolIdle();
  }

  @Test
  @DisplayName("The success audit runs after commit: no transaction, and the new row is visible")
  void successAuditSeesNoTransactionAndTheCommittedRow() {
    Enrollment source = save("Ada phone", EnrollmentStatus.REVOKED, false, null, null);
    when(accessControlService.canAccessEnrollment(any(), any())).thenReturn(true);
    doAnswer(
            invocation -> {
              assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
              AuditLog audit = invocation.getArgument(0);
              assertThat(audit.getEnrollmentId()).isNotNull();
              try (Connection connection = dataSource.getConnection();
                  PreparedStatement statement =
                      connection.prepareStatement(
                          "SELECT enrollment_status FROM ezkey_enrollment WHERE enrollment_id ="
                              + " ?")) {
                statement.setInt(1, audit.getEnrollmentId());
                try (ResultSet rows = statement.executeQuery()) {
                  assertThat(rows.next()).as("new enrollment committed before the audit").isTrue();
                  assertThat(rows.getString(1)).isEqualTo("CREATED");
                }
              }
              return null;
            })
        .when(auditLogService)
        .log(any());
    SecurityContextHolder.getContext()
        .setAuthentication(new UsernamePasswordAuthenticationToken(principal, null));
    HttpServletRequest http = mock(HttpServletRequest.class);
    when(http.getRemoteAddr()).thenReturn("127.0.0.1");
    when(http.getHeader("User-Agent")).thenReturn("test-agent");
    try {
      var response = controller.reenroll(source.getEnrollmentId(), request("Ada phone"), http);
      assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    } finally {
      SecurityContextHolder.clearContext();
    }
  }

  @Test
  @DisplayName("A row loaded earlier is re-read under the lock, so a committed REVOKED is 201")
  void reenrollUsesTheCommittedStatusWhenTheRowWasLoadedEarlier() {
    Enrollment source = save("Ada phone", EnrollmentStatus.CREATED, false, null, null);
    Integer sourceId = source.getEnrollmentId();
    TransactionTemplate template = new TransactionTemplate(transactionManager);
    EnrollmentReenrollResult result =
        template.execute(status -> {
          assertThat(entityManager.find(Enrollment.class, sourceId).getStatus())
              .isEqualTo(EnrollmentStatus.CREATED);
          try (Connection connection = dataSource.getConnection();
              Statement statement = connection.createStatement()) {
            connection.setAutoCommit(true);
            statement.executeUpdate(
                "UPDATE ezkey_enrollment SET enrollment_status = 'REVOKED' WHERE enrollment_id = "
                    + sourceId);
          } catch (SQLException exception) {
            throw new IllegalStateException(exception);
          }
          return service.reenroll(sourceId, request("Ada phone"), principal);
        });
    assertThat(result).isNotNull();
    assertThat(result.response().getEnrollmentId()).isNotNull();
    assertThat(result.response().getEnrollmentId()).isNotEqualTo(sourceId);
  }

  @Test
  @DisplayName("T17: FOR KEY SHARE proceeds while the repository holds FOR NO KEY UPDATE")
  void keyShareProceedsUnderNoKeyUpdate() throws Exception {
    Enrollment source = save("Ada phone", EnrollmentStatus.REVOKED, false, null, null);
    CyclicBarrier locked = new CyclicBarrier(2);
    TransactionTemplate template = new TransactionTemplate(transactionManager);
    ExecutorService executor = Executors.newSingleThreadExecutor();
    Future<Optional<Enrollment>> held =
        executor.submit(() ->
            template.execute(status -> {
              try {
                Optional<Enrollment> row =
                    enrollmentRepository.findAndLockById(source.getEnrollmentId());
                locked.await(10, TimeUnit.SECONDS);
                locked.await(10, TimeUnit.SECONDS);
                return row;
              } catch (Exception e) {
                throw new IllegalStateException(e);
              }
            }));
    locked.await(10, TimeUnit.SECONDS);
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement()) {
      statement.execute("SET lock_timeout = '2s'");
      long started = System.nanoTime();
      statement.execute(
          "SELECT enrollment_id FROM ezkey_enrollment WHERE enrollment_id = "
              + source.getEnrollmentId()
              + " FOR KEY SHARE");
      assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)).isLessThan(1500);
    } finally {
      locked.await(10, TimeUnit.SECONDS);
    }
    assertThat(held.get(10, TimeUnit.SECONDS)).isPresent();
    executor.shutdownNow();
  }

  private void assertBlocked(EnrollmentStatus status, boolean active, OffsetDateTime expires) {
    enrollmentRepository.deleteAll();
    Enrollment source =
        save("source-" + status + active, EnrollmentStatus.REVOKED, false, null, null);
    Enrollment replacement =
        save("child-" + status + active, status, active, expires, source.getEnrollmentId());
    Optional<Integer> live =
        enrollmentRepository.findLiveReplacementId(source.getEnrollmentId(), OffsetDateTime.now());
    assertThat(live).contains(replacement.getEnrollmentId());
    assertThatThrownBy(() ->
            service.reenroll(
                source.getEnrollmentId(), request(source.getEnrollmentName()), principal))
        .isInstanceOf(ReenrollReplacementPendingException.class)
        .extracting(ex -> ((ReenrollReplacementPendingException) ex).getExistingEnrollmentId())
        .isEqualTo(replacement.getEnrollmentId());
  }

  private void assertAllowed(EnrollmentStatus status, OffsetDateTime expires) {
    enrollmentRepository.deleteAll();
    String name = "allowed-" + status + "-" + UUID.randomUUID();
    Enrollment source = save(name, EnrollmentStatus.REVOKED, false, null, null);
    save("closed-" + name, status, false, expires, source.getEnrollmentId());
    assertThat(
            enrollmentRepository.findLiveReplacementId(
                source.getEnrollmentId(), OffsetDateTime.now()))
        .isEmpty();
    EnrollmentReenrollResult result =
        service.reenroll(source.getEnrollmentId(), request(name), principal);
    assertThat(result.response().getEnrollmentId()).isNotNull();
  }

  private List<Integer> submitConcurrently(Integer sourceId, int threads) throws Exception {
    CyclicBarrier start = new CyclicBarrier(threads);
    ExecutorService executor = Executors.newFixedThreadPool(threads);
    try {
      List<Future<Integer>> futures = new ArrayList<>();
      for (int i = 0; i < threads; i++) {
        futures.add(
            executor.submit(() -> {
              start.await(20, TimeUnit.SECONDS);
              try {
                service.reenroll(sourceId, request("Ada phone"), principal);
                return 201;
              } catch (ReenrollReplacementPendingException ex) {
                HttpServletRequest http = mock(HttpServletRequest.class);
                when(http.getRequestURI())
                    .thenReturn("/api/v1/enrollments/" + sourceId + "/reenroll");
                return handler
                    .handleReenrollReplacementPendingException(ex, http)
                    .getStatusCode()
                    .value();
              }
            }));
      }
      List<Integer> statuses = new ArrayList<>();
      for (Future<Integer> future : futures) {
        statuses.add(future.get(30, TimeUnit.SECONDS));
      }
      return statuses;
    } finally {
      executor.shutdownNow();
    }
  }

  private void assertPoolIdle() throws Exception {
    HikariPoolMXBean pool = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
    for (int i = 0; i < 50 && pool.getActiveConnections() > 0; i++) {
      Thread.sleep(100);
    }
    assertThat(pool.getActiveConnections()).isZero();
    assertThat(pool.getIdleConnections()).isEqualTo(POOL);
  }

  private Enrollment save(
      String name,
      EnrollmentStatus status,
      boolean active,
      OffsetDateTime expires,
      Integer replaces) {
    Enrollment row = new Enrollment(INTEGRATION_ID, name, "proof-" + UUID.randomUUID());
    row.setStatus(status);
    row.setActive(active);
    row.setExpiresAt(expires);
    row.setReplacesEnrollmentId(replaces);
    row.setIntegrationPrivateKey("private-" + UUID.randomUUID());
    row.setIntegrationPublicKey("public-" + UUID.randomUUID());
    return enrollmentRepository.saveAndFlush(row);
  }

  private static EnrollmentReenrollRequestDto request(String name) {
    return new EnrollmentReenrollRequestDto(
        name, null, null, "ada", null, "New phone after a loss");
  }

  /** Enrollment table only. The integration is a mock: the column is not a JPA association. */
  @SpringBootConfiguration
  @EnableAutoConfiguration
  @EntityScan(basePackageClasses = Enrollment.class)
  @EnableJpaRepositories(basePackageClasses = EnrollmentRepository.class)
  @Import({EnrollmentReenrollService.class, EncryptionEntityListener.class})
  static class TestConfiguration {

    @Bean
    IntegrationRepository integrationRepository() {
      return mock(IntegrationRepository.class);
    }

    @Bean
    EzkeyAdminRepository adminRepository() {
      EzkeyAdminRepository repository = mock(EzkeyAdminRepository.class);
      when(repository.findByEnrollmentId(org.mockito.ArgumentMatchers.any()))
          .thenReturn(Optional.empty());
      return repository;
    }

    @Bean
    AuditLogService auditLogService() {
      return mock(AuditLogService.class);
    }

    @Bean
    AccessControlService accessControlService() {
      return mock(AccessControlService.class);
    }

    @Bean
    EnrollmentController enrollmentController(
        EnrollmentReenrollService enrollmentReenrollService,
        EnrollmentRepository enrollmentRepository,
        IntegrationRepository integrationRepository,
        EzkeyAdminRepository adminRepository,
        AuditLogService auditLogService,
        AccessControlService accessControlService) {
      return new EnrollmentController(
          mock(EnrollmentService.class),
          mock(EnrollmentAdminMapper.class),
          auditLogService,
          mock(QrCodeGeneratorService.class),
          mock(QrCodePayloadService.class),
          accessControlService,
          enrollmentRepository,
          integrationRepository,
          adminRepository,
          mock(EnrollmentRevocationService.class),
          mock(EnrollmentUpdateService.class),
          new AuditEntityFkResolver(integrationRepository, enrollmentRepository),
          enrollmentReenrollService);
    }

    @Bean
    EnrollmentService enrollmentService(
        EnrollmentRepository enrollmentRepository, IntegrationRepository integrationRepository) {
      return new EnrollmentService(
          enrollmentRepository,
          new SignatureService(),
          new EzkeyCoreProperties(),
          new EnrollmentProperties(),
          integrationRepository,
          new EntityEligibilityService(),
          mock(EnrollmentBindService.class),
          mock(EnrollmentVerifyService.class));
    }
  }
}
