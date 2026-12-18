/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: EnrollmentDeletePostgresTest
 * Description: Enrollment delete and its audit events on the real Flyway schema (#1825).
 */

package org.ezkey.admin.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.ezkey.admin.controller.EnrollmentController;
import org.ezkey.admin.exception.EnrollmentCannotBeDeletedException;
import org.ezkey.admin.exception.EnrollmentLinkedAsAdminException;
import org.ezkey.admin.exception.SelfRevocationNotAllowedException;
import org.ezkey.admin.security.AccessControlService;
import org.ezkey.admin.security.AdminPrincipal;
import org.ezkey.audit.domain.ApiName;
import org.ezkey.audit.domain.EventStatus;
import org.ezkey.audit.domain.EventType;
import org.ezkey.audit.domain.entity.AuditLog;
import org.ezkey.audit.domain.repository.AuditLogRepository;
import org.ezkey.audit.integrity.AuditChainCheckpoint;
import org.ezkey.audit.integrity.AuditChainCheckpointRepository;
import org.ezkey.audit.integrity.AuditHmacProperties;
import org.ezkey.audit.integrity.AuditHmacService;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.audit.support.AuditEntityFkResolver;
import org.ezkey.authattempt.domain.entity.AuthAttempt;
import org.ezkey.authattempt.domain.repository.AuthAttemptRepository;
import org.ezkey.config.EnrollmentProperties;
import org.ezkey.config.EzkeyCoreProperties;
import org.ezkey.enrollment.domain.EnrollmentStatus;
import org.ezkey.enrollment.domain.entity.Enrollment;
import org.ezkey.enrollment.domain.repository.EnrollmentRepository;
import org.ezkey.enrollment.mapper.EnrollmentAdminMapper;
import org.ezkey.enrollment.service.EnrollmentBindService;
import org.ezkey.enrollment.service.EnrollmentService;
import org.ezkey.enrollment.service.EnrollmentVerifyService;
import org.ezkey.integration.domain.entity.EzkeyAdmin;
import org.ezkey.integration.domain.entity.EzkeyAdmin.AdminType;
import org.ezkey.integration.domain.repository.AdminTokenRepository;
import org.ezkey.integration.domain.repository.EzkeyAdminRepository;
import org.ezkey.integration.domain.repository.IntegrationRepository;
import org.ezkey.security.EncryptionEntityListener;
import org.ezkey.security.TestEncryptionOperations;
import org.ezkey.service.EntityEligibilityService;
import org.ezkey.signature.SignatureService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
import org.springframework.http.ResponseEntity;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Proves on PostgreSQL, with the schema Flyway applies, what {@code DELETE
 * /api/v1/enrollments/{id}} leaves behind in the enrollment table and in the sealed audit table
 * (#1825). Also covers the shared self-refusal audit for revoke and deactivate (#1907).
 *
 * <p>The schema, the foreign keys ({@code ezkey_audit_log.enrollment_id} {@code ON DELETE SET
 * NULL}, {@code ezkey_auth_attempt.enrollment_id} {@code NO ACTION}), the versioned removal and the
 * HMAC-sealed audit insert are all real; only the repositories this path does not touch are mocked.
 * The races are opened deterministically: a second connection holds a row lock, or a hook runs
 * between the delete guard and the {@code DELETE}.
 *
 * @since 2026
 */
@SpringBootTest(
    classes = EnrollmentDeletePostgresTest.TestConfiguration.class,
    webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers(disabledWithoutDocker = true)
class EnrollmentDeletePostgresTest {

  private static final int INTEGRATION_ID = 7;

  private static final Path HMAC_KEY_FILE = newHmacKeyPath();

  @Container @ServiceConnection
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:19-alpine")
          .withDatabaseName("ezkey_enrollment_delete")
          .withEnv("TZ", "UTC")
          .withCommand("postgres", "-c", "timezone=UTC");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.jpa.hibernate.ddl-auto", () -> "none");
    registry.add("spring.flyway.enabled", () -> "true");
    registry.add("spring.flyway.locations", () -> "classpath:db/migration");
    registry.add("spring.sql.init.mode", () -> "never");
    registry.add("spring.jpa.open-in-view", () -> "false");
    registry.add("ezkey.audit.integrity.enabled", () -> "true");
    registry.add("ezkey.audit.integrity.hmac-key-file", HMAC_KEY_FILE::toString);
    registry.add("ezkey.audit.integrity.instance-id", () -> "enrollment-delete-test");
  }

  @Autowired private EnrollmentController controller;
  @Autowired private EnrollmentRepository enrollmentRepository;
  @Autowired private AuditLogService auditLogService;
  @Autowired private GuardHook guardHook;
  @Autowired private DataSource dataSource;
  @Autowired private EzkeyAdminRepository adminRepository;

  private final AdminPrincipal principal =
      new AdminPrincipal(null, AdminType.GLOBAL_ADMIN, null, null);
  private final String reason = "delete-test-" + UUID.randomUUID();
  private HttpServletRequest http;

  @BeforeEach
  void setUp() throws SQLException {
    // At-rest encryption is always on (#942). The listener refuses a flush until operations exist.
    TestEncryptionOperations.install();
    execute(
        "INSERT INTO ezkey_integration (integration_id, integration_code)"
            + " OVERRIDING SYSTEM VALUE VALUES (?, 'app') ON CONFLICT DO NOTHING",
        INTEGRATION_ID);
    guardHook.afterFirstGuard = null;
    SecurityContextHolder.getContext()
        .setAuthentication(new UsernamePasswordAuthenticationToken(principal, null));
    http = mock(HttpServletRequest.class);
    when(http.getRemoteAddr()).thenReturn("127.0.0.1");
    when(http.getHeader("User-Agent")).thenReturn("test-agent");
  }

  @AfterEach
  void tearDown() {
    SecurityContextHolder.clearContext();
  }

  @Test
  @DisplayName("A committed deletion writes one SUCCESS with the id in the sealed details")
  void committedDeletionWritesOneSuccessAfterTheRowIsGone() throws SQLException {
    Enrollment row = save("committed");
    Integer id = row.getEnrollmentId();

    ResponseEntity<Void> response = controller.delete(id, reason, http);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    assertThat(enrollmentExists(id)).isFalse();
    List<AuditRow> events = auditRows();
    assertThat(events).hasSize(1);
    AuditRow success = events.get(0);
    assertThat(success.status()).isEqualTo("SUCCESS");
    assertThat(success.action()).isEqualTo("enrollment_deleted");
    // The FK column is empty: the row is gone, and naming it would have lost the event.
    assertThat(success.enrollmentId()).isNull();
    assertThat(success.details()).contains("enrollment id: " + id).contains("Enrollment name: ");
    assertThat(success.sealed()).as("entry_hmac is set: the event is sealed").isTrue();
  }

  @Test
  @DisplayName("An audit event naming a deleted enrollment is refused by the foreign key")
  void anEventNamingTheDeletedIdIsLost() throws SQLException {
    Enrollment row = save("named");
    Integer id = row.getEnrollmentId();
    controller.delete(id, reason, http);
    long before = auditRows().size();

    // What the old order made unavoidable to avoid: the id of a row that no longer exists.
    auditLogService.log(
        AuditLog.builder()
            .eventType(EventType.ENROLLMENT_DELETED)
            .eventAction("enrollment_deleted")
            .eventStatus(EventStatus.SUCCESS)
            .apiName(ApiName.ADMIN_API)
            .enrollmentId(id)
            .reason(reason)
            .build());

    assertThat(auditRows())
        .as("insert refused (fail-open: absorbed, ERROR log)")
        .hasSize((int) before);
  }

  @Test
  @DisplayName("A version conflict is a 409 path: the row stays and only a FAILURE is written")
  void versionConflictLeavesTheRowAndWritesOnlyAFailure() throws Exception {
    Enrollment row = save("conflict");
    Integer id = row.getEnrollmentId();
    ExecutorService executor = Executors.newSingleThreadExecutor();
    try (Connection other = dataSource.getConnection()) {
      other.setAutoCommit(false);
      try (PreparedStatement bump =
          other.prepareStatement(
              "UPDATE ezkey_enrollment SET version = version + 1 WHERE enrollment_id = ?")) {
        bump.setInt(1, id);
        bump.executeUpdate();
      }
      // The DELETE of the other request waits on the row lock, then finds a newer version.
      Future<ResponseEntity<Void>> call = executor.submit(() -> callDelete(id));
      awaitBlockedDelete();
      other.commit();

      assertThatThrownBy(() -> call.get(30, TimeUnit.SECONDS))
          .isInstanceOf(ExecutionException.class)
          .hasCauseInstanceOf(ObjectOptimisticLockingFailureException.class);
    } finally {
      executor.shutdownNow();
    }

    assertThat(enrollmentExists(id)).isTrue();
    List<AuditRow> events = auditRows();
    assertThat(events).hasSize(1);
    assertThat(events.get(0).status()).isEqualTo("FAILURE");
    assertThat(events.get(0).action()).isEqualTo("enrollment_deletion_failed");
    assertThat(events.get(0).enrollmentId())
        .as("the row exists, so the FK accepts it")
        .isEqualTo(id);
    assertThat(events.get(0).errorMessage()).isEqualTo("Optimistic lock conflict");

    // The retry reads the new version and deletes: one FAILURE then one SUCCESS, never two SUCCESS.
    assertThat(controller.delete(id, reason, http).getStatusCode())
        .isEqualTo(HttpStatus.NO_CONTENT);
    assertThat(auditRows()).extracting(AuditRow::status).containsExactly("FAILURE", "SUCCESS");
  }

  @Test
  @DisplayName("An attempt created after the guard is refused as 409, not as a bad request")
  void attemptCreatedAfterTheGuardIsARefusal() throws SQLException {
    Enrollment row = save("race");
    Integer id = row.getEnrollmentId();
    guardHook.afterFirstGuard = () -> insertAttempt(id);

    assertThatThrownBy(() -> controller.delete(id, reason, http))
        .isInstanceOf(EnrollmentCannotBeDeletedException.class);

    assertThat(enrollmentExists(id)).isTrue();
    List<AuditRow> events = auditRows();
    assertThat(events).hasSize(1);
    assertThat(events.get(0).status()).isEqualTo("FAILURE");
    assertThat(events.get(0).enrollmentId()).isEqualTo(id);
    assertThat(events.get(0).errorMessage()).contains("authentication history");
  }

  @Test
  @DisplayName("History refusal (409) deletes nothing and writes one linked FAILURE (#1827)")
  void historyRefusalWritesOneFailure() throws SQLException {
    Enrollment row = save("refused");
    Integer id = row.getEnrollmentId();
    insertAttempt(id);

    assertThatThrownBy(() -> controller.delete(id, reason, http))
        .isInstanceOf(EnrollmentCannotBeDeletedException.class);

    assertThat(enrollmentExists(id)).isTrue();
    assertRefusalAudited(id, "authentication history");
  }

  @Test
  @DisplayName("Admin-linked refusal (409) writes one linked FAILURE (#1827)")
  void adminLinkedRefusalWritesOneFailure() throws SQLException {
    Enrollment row = save("linked");
    Integer id = row.getEnrollmentId();
    EzkeyAdmin owner = new EzkeyAdmin("owner", AdminType.GLOBAL_ADMIN);
    owner.setAdminId(999);
    when(adminRepository.findByEnrollmentId(id)).thenReturn(Optional.of(owner));
    try {
      assertThatThrownBy(() -> controller.delete(id, reason, http))
          .isInstanceOf(EnrollmentLinkedAsAdminException.class);
    } finally {
      when(adminRepository.findByEnrollmentId(id)).thenReturn(Optional.empty());
    }

    assertThat(enrollmentExists(id)).isTrue();
    assertRefusalAudited(id, "linked to an administrator");
  }

  @ParameterizedTest
  @CsvSource({
    "ENROLLMENT_DELETED, enrollment_deletion_failed",
    "ENROLLMENT_REVOKED, enrollment_revocation_failed",
    "ENROLLMENT_DEACTIVATED, enrollment_deactivation_failed"
  })
  void selfRefusalWritesOneFailure(EventType type, String action) throws SQLException {
    Enrollment row = save("own");
    Integer id = row.getEnrollmentId();
    Integer adminId =
        (Integer)
            insertReturning(
                "INSERT INTO ezkey_admin (username, admin_type, lifecycle_status) VALUES (?,"
                    + " 'GLOBAL_ADMIN', 'ACTIVE') RETURNING admin_id",
                "self-" + UUID.randomUUID().toString().substring(0, 8));
    EzkeyAdmin owner = new EzkeyAdmin("self", AdminType.GLOBAL_ADMIN);
    owner.setAdminId(adminId);
    when(adminRepository.findByEnrollmentId(id)).thenReturn(Optional.of(owner));
    SecurityContextHolder.getContext()
        .setAuthentication(
            new UsernamePasswordAuthenticationToken(
                new AdminPrincipal(adminId, AdminType.GLOBAL_ADMIN, null, null), null));
    try {
      assertThatThrownBy(
              () -> {
                switch (type) {
                  case ENROLLMENT_DELETED -> controller.delete(id, reason, http);
                  case ENROLLMENT_REVOKED -> controller.revoke(id, reason, http);
                  case ENROLLMENT_DEACTIVATED -> controller.deactivate(id, reason, http);
                  default -> throw new AssertionError(type);
                }
              })
          .isInstanceOf(SelfRevocationNotAllowedException.class);
    } finally {
      when(adminRepository.findByEnrollmentId(id)).thenReturn(Optional.empty());
    }

    assertThat(enrollmentExists(id)).isTrue();
    String verb = type == EventType.ENROLLMENT_DELETED ? "delete" : "revoke or deactivate";
    String message = "Cannot " + verb + " your own enrollment. Use the recovery flow to reset it.";
    assertThat(
            count(
                "SELECT count(*) FROM ezkey_audit_log WHERE enrollment_id = ? OR reason = ?",
                id,
                reason))
        .isEqualTo(1);
    assertThat(
            count(
                "SELECT count(*) FROM ezkey_audit_log WHERE reason = ? AND admin_id = ?"
                    + " AND enrollment_id = ? AND integration_id = ? AND event_type = ?"
                    + " AND event_action = ? AND event_status = 'FAILURE' AND error_message = ?"
                    + " AND entry_hmac IS NOT NULL",
                reason,
                adminId,
                id,
                INTEGRATION_ID,
                type.name(),
                action,
                message))
        .isEqualTo(1);
  }

  /** Exactly one sealed FAILURE linked to the live enrollment, with the guard's fixed message. */
  private void assertRefusalAudited(Integer id, String messageFragment) throws SQLException {
    List<AuditRow> events = auditRows();
    assertThat(events).hasSize(1);
    AuditRow event = events.get(0);
    assertThat(event.status()).isEqualTo("FAILURE");
    assertThat(event.action()).isEqualTo("enrollment_deletion_failed");
    assertThat(event.enrollmentId()).isEqualTo(id);
    assertThat(event.errorMessage()).contains(messageFragment);
    assertThat(event.sealed()).isTrue();
  }

  private Object insertReturning(String sql, Object... args) throws SQLException {
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement = connection.prepareStatement(sql)) {
      for (int i = 0; i < args.length; i++) {
        statement.setObject(i + 1, args[i]);
      }
      try (ResultSet result = statement.executeQuery()) {
        result.next();
        return result.getObject(1);
      }
    }
  }

  @Test
  @DisplayName("A row deleted by someone else after the guard is a 404, never a second SUCCESS")
  void rowDeletedAfterTheGuardIsNotFoundAndNotASuccess() throws SQLException {
    Enrollment row = save("gone");
    Integer id = row.getEnrollmentId();
    guardHook.afterFirstGuard =
        () -> execute("DELETE FROM ezkey_enrollment WHERE enrollment_id = ?", id);

    ResponseEntity<Void> response = controller.delete(id, reason, http);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(auditRows()).as("no SUCCESS for a deletion this request did not perform").isEmpty();
    assertThat(
            count(
                "SELECT count(*) FROM ezkey_audit_log WHERE event_status = 'FAILURE'"
                    + " AND error_message = ?",
                "Enrollment not found: " + id))
        .isEqualTo(1);
  }

  // ---------------------------------------------------------------------------------------------

  private ResponseEntity<Void> callDelete(Integer id) {
    SecurityContextHolder.getContext()
        .setAuthentication(new UsernamePasswordAuthenticationToken(principal, null));
    try {
      return controller.delete(id, reason, http);
    } finally {
      SecurityContextHolder.clearContext();
    }
  }

  /** Waits until a backend is blocked on a row lock running the enrollment {@code DELETE}. */
  private void awaitBlockedDelete() throws Exception {
    for (int i = 0; i < 200; i++) {
      if (count(
              "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'"
                  + " AND query ILIKE 'delete from ezkey_enrollment%'")
          > 0) {
        return;
      }
      Thread.sleep(50);
    }
    throw new AssertionError("the DELETE never waited on the row lock");
  }

  private Enrollment save(String name) {
    Enrollment row =
        new Enrollment(
            INTEGRATION_ID, name + "-" + UUID.randomUUID(), "proof-" + UUID.randomUUID());
    row.setStatus(EnrollmentStatus.CREATED);
    row.setActive(false);
    row.setIntegrationPrivateKey("private-" + UUID.randomUUID());
    row.setIntegrationPublicKey("public-" + UUID.randomUUID());
    return enrollmentRepository.saveAndFlush(row);
  }

  private void insertAttempt(Integer enrollmentId) {
    execute(
        "INSERT INTO ezkey_auth_attempt (enrollment_id, auth_attempt_proof_token) VALUES (?, 'p')",
        enrollmentId);
  }

  private boolean enrollmentExists(Integer id) throws SQLException {
    return count("SELECT count(*) FROM ezkey_enrollment WHERE enrollment_id = ?", id) == 1;
  }

  /** The audit rows of this test, found by the unique reason it passes. */
  private List<AuditRow> auditRows() throws SQLException {
    List<AuditRow> rows = new ArrayList<>();
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement =
            connection.prepareStatement(
                "SELECT event_status, event_action, enrollment_id, event_details, error_message,"
                    + " entry_hmac FROM ezkey_audit_log WHERE reason = ? AND event_type ="
                    + " 'ENROLLMENT_DELETED' ORDER BY audit_log_id")) {
      statement.setString(1, reason);
      try (ResultSet result = statement.executeQuery()) {
        while (result.next()) {
          rows.add(
              new AuditRow(
                  result.getString(1),
                  result.getString(2),
                  (Integer) result.getObject(3),
                  result.getString(4),
                  result.getString(5),
                  result.getString(6) != null));
        }
      }
    }
    return rows;
  }

  private long count(String sql, Object... args) throws SQLException {
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement = connection.prepareStatement(sql)) {
      for (int i = 0; i < args.length; i++) {
        statement.setObject(i + 1, args[i]);
      }
      try (ResultSet result = statement.executeQuery()) {
        result.next();
        return result.getLong(1);
      }
    }
  }

  private void execute(String sql, Object... args) {
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement = connection.prepareStatement(sql)) {
      for (int i = 0; i < args.length; i++) {
        statement.setObject(i + 1, args[i]);
      }
      statement.executeUpdate();
    } catch (SQLException e) {
      throw new IllegalStateException(e);
    }
  }

  private static Path newHmacKeyPath() {
    try {
      return Files.createTempDirectory("ezkey-delete-test").resolve("audit-hmac.key");
    } catch (java.io.IOException e) {
      throw new IllegalStateException(e);
    }
  }

  /** One audit row as the test reads it. */
  private record AuditRow(
      String status,
      String action,
      Integer enrollmentId,
      String details,
      String errorMessage,
      boolean sealed) {}

  /**
   * The hook lives in its own bean: the revocation service is proxied (it has
   * {@code @Transactional} methods), and a field set on the proxy is not the one the target reads.
   */
  static class GuardHook {
    volatile Runnable afterFirstGuard;
  }

  /**
   * The real delete guard, with a hook that runs once right after it passes: the window between the
   * guard and the {@code DELETE} that a second request or a device can use.
   */
  static class HookedRevocationService extends EnrollmentRevocationService {

    private final GuardHook guardHook;

    HookedRevocationService(
        GuardHook guardHook,
        EnrollmentRepository enrollmentRepository,
        EzkeyAdminRepository adminRepository,
        AdminTokenRepository adminTokenRepository,
        IntegrationRepository integrationRepository,
        AuditLogService auditLogService,
        AuthAttemptRepository authAttemptRepository) {
      super(
          enrollmentRepository,
          adminRepository,
          adminTokenRepository,
          integrationRepository,
          auditLogService,
          authAttemptRepository);
      this.guardHook = guardHook;
    }

    @Override
    public void validateDelete(AdminPrincipal principal, Integer enrollmentId) {
      super.validateDelete(principal, enrollmentId);
      Runnable hook = guardHook.afterFirstGuard;
      if (hook != null) {
        guardHook.afterFirstGuard = null;
        hook.run();
      }
    }
  }

  /** Enrollment, auth attempt and audit tables; integration and tenant rows are plain SQL. */
  @SpringBootConfiguration
  @EnableAutoConfiguration
  @EntityScan(
      basePackageClasses = {
        Enrollment.class,
        AuthAttempt.class,
        AuditLog.class,
        AuditChainCheckpoint.class
      })
  @EnableJpaRepositories(
      basePackageClasses = {
        EnrollmentRepository.class,
        AuthAttemptRepository.class,
        AuditLogRepository.class,
        AuditChainCheckpointRepository.class
      })
  @Import({EncryptionEntityListener.class, AuditHmacService.class, AuditLogService.class})
  @org.springframework.boot.context.properties.EnableConfigurationProperties(
      AuditHmacProperties.class)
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
    AccessControlService accessControlService() {
      AccessControlService access = mock(AccessControlService.class);
      when(access.canAccessEnrollment(
              org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
          .thenReturn(true);
      when(access.canRevokeEnrollment(
              org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
          .thenReturn(true);
      return access;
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

    @Bean
    GuardHook guardHook() {
      return new GuardHook();
    }

    @Bean
    HookedRevocationService revocationService(
        GuardHook guardHook,
        EnrollmentRepository enrollmentRepository,
        EzkeyAdminRepository adminRepository,
        IntegrationRepository integrationRepository,
        AuditLogService auditLogService,
        AuthAttemptRepository authAttemptRepository) {
      return new HookedRevocationService(
          guardHook,
          enrollmentRepository,
          adminRepository,
          mock(AdminTokenRepository.class),
          integrationRepository,
          auditLogService,
          authAttemptRepository);
    }

    @Bean
    EnrollmentController enrollmentController(
        EnrollmentService enrollmentService,
        AuditLogService auditLogService,
        AccessControlService accessControlService,
        EnrollmentRepository enrollmentRepository,
        IntegrationRepository integrationRepository,
        EzkeyAdminRepository adminRepository,
        HookedRevocationService revocationService) {
      return new EnrollmentController(
          enrollmentService,
          mock(EnrollmentAdminMapper.class),
          auditLogService,
          mock(org.ezkey.admin.service.QrCodeGeneratorService.class),
          mock(org.ezkey.admin.service.QrCodePayloadService.class),
          accessControlService,
          enrollmentRepository,
          integrationRepository,
          adminRepository,
          revocationService,
          mock(EnrollmentUpdateService.class),
          new AuditEntityFkResolver(integrationRepository, enrollmentRepository),
          mock(EnrollmentReenrollService.class));
    }
  }
}
