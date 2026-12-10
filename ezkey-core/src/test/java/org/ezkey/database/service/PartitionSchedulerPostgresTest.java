/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: PartitionSchedulerPostgresTest
 * Description: PostgreSQL proof that a missing month rejects inserts and that a function failure
 *              is recorded instead of being swallowed.
 */

package org.ezkey.database.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import net.javacrumbs.shedlock.core.LockProvider;
import org.ezkey.alert.domain.entity.Alert;
import org.ezkey.alert.repository.AlertRepository;
import org.ezkey.alert.service.AlertService;
import org.ezkey.audit.integrity.ScheduledJobLastRun;
import org.ezkey.audit.integrity.ScheduledJobLastRunRepository;
import org.ezkey.audit.integrity.ScheduledJobLastRunService;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.util.Sleeper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataAccessException;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * PostgreSQL proof of the month-boundary outage and of the scheduler's failure record.
 *
 * <p>The schema has only {@code 2026_11}. The service clock is fixed to that month, so the next
 * month is uncovered until a successful run. A login role without EXECUTE on {@code
 * create_monthly_partition} gets SQLSTATE {@code 42501}. The scheduler itself runs as the table
 * owner, so the failure-handling path replaces the function with one that raises the same SQLSTATE
 * (what grants drift looks like to the caller) and checks that the last-run row and the alert are
 * written while the insert still fails.
 *
 * @since 2026
 */
@SpringBootTest(classes = PartitionSchedulerPostgresTest.TestConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
class PartitionSchedulerPostgresTest {

  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2026-11-13T15:00:00Z"), ZoneOffset.UTC);

  private static final String FUNCTION =
      "create_monthly_partition(TEXT, TEXT, TIMESTAMPTZ, TIMESTAMPTZ)";

  private static String functionSql;

  /**
   * Production sleep, replaced in the backoff test so a pause can be checked for a held connection.
   */
  private static final AtomicReference<Sleeper> sleeper = new AtomicReference<>(Thread::sleep);

  private static final List<String> backoffViolations = new CopyOnWriteArrayList<>();

  @Container @ServiceConnection
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:19-alpine").withDatabaseName("ezkey_partition_scheduler");

  @DynamicPropertySource
  static void datasourceProps(DynamicPropertyRegistry registry) {
    registry.add("spring.jpa.hibernate.ddl-auto", () -> "none");
    registry.add("spring.flyway.enabled", () -> "false");
    registry.add("spring.sql.init.mode", () -> "always");
    registry.add(
        "spring.sql.init.schema-locations", () -> "classpath:partition-scheduler-pg-schema.sql");
    registry.add("spring.jpa.properties.hibernate.jdbc.time_zone", () -> "UTC");
    registry.add("spring.datasource.hikari.connection-init-sql", () -> "SET TIME ZONE 'UTC'");
    // One connection, so a session-level statement_timeout would be visible on the next checkout.
    registry.add("spring.datasource.hikari.maximum-pool-size", () -> "1");
    registry.add("spring.datasource.hikari.minimum-idle", () -> "1");
  }

  @BeforeAll
  static void loadFunctionSql() throws IOException {
    try (InputStream in =
        PartitionSchedulerPostgresTest.class.getResourceAsStream(
            "/partition-scheduler-function.sql")) {
      if (in == null) {
        throw new IllegalStateException("missing partition-scheduler-function.sql");
      }
      functionSql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @EntityScan(basePackageClasses = {Alert.class, ScheduledJobLastRun.class})
  @EnableJpaRepositories(
      basePackageClasses = {AlertRepository.class, ScheduledJobLastRunRepository.class})
  static class TestConfiguration {

    @Bean
    Clock clock() {
      return CLOCK;
    }

    @Bean
    AuditLogService auditLogService() {
      return org.mockito.Mockito.mock(AuditLogService.class);
    }

    @Bean
    AlertService alertService(AlertRepository alertRepository, AuditLogService auditLogService) {
      return new AlertService(alertRepository, auditLogService);
    }

    @Bean
    ScheduledJobLastRunService scheduledJobLastRunService(
        ScheduledJobLastRunRepository repository) {
      return new ScheduledJobLastRunService(repository);
    }

    @Bean
    PartitionSchedulerService partitionSchedulerService(
        jakarta.persistence.EntityManager entityManager,
        ScheduledJobLastRunService jobLastRunService,
        AlertService alertService,
        PlatformTransactionManager transactionManager,
        ObjectProvider<LockProvider> lockProvider,
        Clock clock) {
      return new PartitionSchedulerService(
          entityManager,
          jobLastRunService,
          alertService,
          transactionManager,
          lockProvider,
          clock,
          millis -> sleeper.get().sleep(millis),
          PartitionSchedulerService.DEFAULT_MONTHS_AHEAD,
          false);
    }
  }

  @Autowired private PartitionSchedulerService scheduler;
  @Autowired private JdbcTemplate jdbc;

  @BeforeEach
  void resetHorizon() {
    dropExtraPartitions();
    jdbc.execute("DROP FUNCTION IF EXISTS " + FUNCTION);
    jdbc.execute(
        "DROP FUNCTION IF EXISTS create_monthly_partition_real(TEXT, TEXT, TIMESTAMPTZ,"
            + " TIMESTAMPTZ)");
    jdbc.execute(functionSql);
    jdbc.execute("GRANT EXECUTE ON FUNCTION " + FUNCTION + " TO PUBLIC");
    jdbc.update(
        "UPDATE ezkey_scheduled_job_last_run SET last_execution_at = NULL, last_status ="
            + " 'NEVER_RUN', last_run_scope = NULL, last_error_summary = NULL, updated_at ="
            + " CURRENT_TIMESTAMP WHERE job_key = 'PARTITION_CREATION'");
    jdbc.execute("DELETE FROM ezkey_alert");
    jdbc.execute(
        "DO $$ BEGIN IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ezkey_no_ddl') THEN"
            + " CREATE ROLE ezkey_no_ddl LOGIN PASSWORD 'ezkey_no_ddl'; END IF; END $$");
  }

  @Test
  @DisplayName("current month accepts a row and the next month rejects it while uncovered")
  void uncoveredNextMonth_rejectsInsert() {
    insertAuth("2026-11-15 12:00:00+00");
    assertThat(countAuth("2026-11-01 00:00:00+00", "2026-12-01 00:00:00+00")).isEqualTo(1);

    assertThatThrownBy(() -> insertAuth("2026-12-15 12:00:00+00"))
        .isInstanceOf(DataAccessException.class)
        .hasMessageContaining("no partition");
    assertThatThrownBy(() -> insertAudit("2026-12-15 12:00:00+00"))
        .isInstanceOf(DataAccessException.class)
        .hasMessageContaining("no partition");
  }

  @Test
  @DisplayName(
      "missing EXECUTE is 42501, and a function failure is stored while the insert still fails")
  void grantsDrift_recordsFailureAndLeavesNextMonthUncovered() throws SQLException {
    jdbc.execute("REVOKE EXECUTE ON FUNCTION " + FUNCTION + " FROM PUBLIC");
    jdbc.execute("REVOKE EXECUTE ON FUNCTION " + FUNCTION + " FROM ezkey_no_ddl");

    try (Connection denied =
        DriverManager.getConnection(postgres.getJdbcUrl(), "ezkey_no_ddl", "ezkey_no_ddl")) {
      try (PreparedStatement statement =
          denied.prepareStatement(
              "SELECT create_monthly_partition('ezkey_auth_attempt', 'ezkey_auth_attempt_2026_12',"
                  + " '2026-12-01 00:00:00+00', '2027-01-01 00:00:00+00')")) {
        assertThatThrownBy(statement::executeQuery)
            .isInstanceOf(SQLException.class)
            .extracting(ex -> ((SQLException) ex).getSQLState())
            .isEqualTo("42501");
      }
    }
    assertThat(partitionExists("ezkey_auth_attempt_2026_12")).isFalse();

    jdbc.execute(failingFunction("permission denied for function create_monthly_partition"));

    scheduler.createNextMonthPartitions();

    JobRow job = jobRow();
    assertThat(job.status()).isEqualTo("FAILED");
    assertThat(job.scope()).isEqualTo("UTC 2026-11..2027-02 monthsAhead=3 failed=8/8");
    assertThat(job.errorSummary()).isNotBlank();
    assertThat(job.errorSummary()).doesNotContain(" ");
    assertThat(job.errorSummary()).doesNotContain("permission");
    assertThat(job.errorSummary()).doesNotContain("create_monthly_partition");

    AlertRow alert = alertRow();
    assertThat(alert.type()).isEqualTo("PARTITION_CREATION_FAILED");
    assertThat(alert.severity()).isEqualTo("CRITICAL");
    assertThat(alert.status()).isEqualTo("OPEN");
    assertThat(alert.payload()).contains("\"error\":\"" + job.errorSummary() + "\"");
    assertThat(alert.payload()).contains("\"from\":\"2026-11\"");
    assertThat(alert.payload()).contains("\"to\":\"2027-02\"");
    assertThat(alert.payload()).doesNotContain("permission denied");

    assertThat(partitionExists("ezkey_auth_attempt_2026_12")).isFalse();
    assertThatThrownBy(() -> insertAuth("2026-12-15 12:00:00+00"))
        .isInstanceOf(DataAccessException.class)
        .hasMessageContaining("no partition");
  }

  @Test
  @DisplayName("a second failure touches the open alert, then a clean run resolves it")
  void repeatedFailure_thenSuccess_resolvesAlert() {
    jdbc.execute(failingFunction("permission denied"));
    scheduler.createNextMonthPartitions();
    scheduler.createNextMonthPartitions();
    assertThat(alertRow().occurrences()).isEqualTo(2);
    assertThat(alertRow().status()).isEqualTo("OPEN");

    jdbc.execute(functionSql);
    jdbc.execute("GRANT EXECUTE ON FUNCTION " + FUNCTION + " TO PUBLIC");
    scheduler.createNextMonthPartitions();

    assertThat(jobRow().status()).isEqualTo("SUCCESS");
    assertThat(jobRow().scope()).isEqualTo("UTC 2026-11..2027-02 monthsAhead=3");
    assertThat(jobRow().errorSummary()).isNull();
    AlertRow alert = alertRow();
    assertThat(alert.status()).isEqualTo("RESOLVED");
    assertThat(alert.reason()).isEqualTo("PARTITION_HORIZON_RESTORED");
  }

  @Test
  @DisplayName(
      "success creates three months ahead, allows that horizon, and adds no DEFAULT partition")
  void success_createsHorizonWithoutDefaultPartition() {
    scheduler.createNextMonthPartitions();
    scheduler.createNextMonthPartitions();

    assertThat(partitionExists("ezkey_auth_attempt_2026_11")).isTrue();
    assertThat(partitionExists("ezkey_auth_attempt_2026_12")).isTrue();
    assertThat(partitionExists("ezkey_auth_attempt_2027_01")).isTrue();
    assertThat(partitionExists("ezkey_auth_attempt_2027_02")).isTrue();
    assertThat(partitionExists("ezkey_auth_attempt_2027_03")).isFalse();
    assertThat(partitionExists("ezkey_audit_log_2027_02")).isTrue();
    assertThat(partitionExists("ezkey_audit_log_2027_02_admin")).isTrue();
    assertThat(partitionExists("ezkey_audit_log_2027_02_auth")).isTrue();
    assertThat(partitionExists("ezkey_audit_log_2027_02_integration")).isTrue();
    assertThat(defaultPartitionCount()).isZero();

    insertAuth("2027-02-15 12:00:00+00");
    insertAudit("2027-02-15 12:00:00+00");
    assertThatThrownBy(() -> insertAuth("2027-03-15 12:00:00+00"))
        .isInstanceOf(DataAccessException.class)
        .hasMessageContaining("no partition");

    assertThat(jobRow().status()).isEqualTo("SUCCESS");
    assertThat(alertCount()).isZero();
  }

  @Test
  @DisplayName("a busy attach (NULL, not a logged 55P03) is retried and the partition exists")
  void lockTimeout55P03_retryCreatesPartition() throws Exception {
    applyMigratedFunction();
    String source = functionSource();
    assertThat(source).contains("pg_advisory_xact_lock");
    assertThat(source).contains("ATTACH PARTITION");
    assertThat(source).contains("WHEN lock_not_available");
    assertThat(source).contains("RETURN NULL");
    assertThat(source).contains("LEAST(" + PartitionSchedulerService.LOCK_TIMEOUT.toMillis());

    CountDownLatch locked = new CountDownLatch(1);
    AtomicReference<Throwable> holderFailure = new AtomicReference<>();
    Thread holder =
        new Thread(
            () -> {
              try (Connection connection =
                  DriverManager.getConnection(
                      postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
                connection.setAutoCommit(false);
                try (Statement statement = connection.createStatement()) {
                  statement.execute("LOCK TABLE ezkey_audit_log IN SHARE UPDATE EXCLUSIVE MODE");
                }
                locked.countDown();
                // Past one 500ms lock_timeout. The third attempt starts after the lock is released.
                Thread.sleep(2000);
                connection.commit();
              } catch (Exception ex) {
                holderFailure.set(ex);
                locked.countDown();
              }
            },
            "audit-log-lock-holder");
    holder.start();
    assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
    assertThat(holderFailure.get()).isNull();

    backoffViolations.clear();
    sleeper.set(millis -> {
      if (TransactionSynchronizationManager.isActualTransactionActive()
          || TransactionSynchronizationManager.isSynchronizationActive()
          || !TransactionSynchronizationManager.getResourceMap().isEmpty()) {
        backoffViolations.add(
            "tx="
                + TransactionSynchronizationManager.isActualTransactionActive()
                + " sync="
                + TransactionSynchronizationManager.isSynchronizationActive()
                + " resources="
                + TransactionSynchronizationManager.getResourceMap().keySet());
      }
      Thread.sleep(millis);
    });
    try {
      scheduler.createNextMonthPartitions();
    } finally {
      sleeper.set(Thread::sleep);
    }
    holder.join(15000);

    assertThat(holderFailure.get()).isNull();
    assertThat(backoffViolations).isEmpty();
    assertThat(partitionExists("ezkey_audit_log_2026_12")).isTrue();
    assertThat(partitionExists("ezkey_audit_log_2026_12_admin")).isTrue();
    assertThat(partitionExists("ezkey_audit_log_2026_12_auth")).isTrue();
    assertThat(partitionExists("ezkey_audit_log_2026_12_integration")).isTrue();
    assertThat(jobRow().status()).isEqualTo("SUCCESS");
    assertThat(postgres.getLogs()).doesNotContain("canceling statement due to lock timeout");
    assertThat(postgres.getLogs()).doesNotContain("deadlock detected");
    assertThat(postgres.getLogs()).doesNotContain("40P01");
  }

  @Test
  @DisplayName("busy on all three attempts leaves a persisted FAILED record and no partition")
  void lockTimeout55P03_exhaustedAttempts_recordsFailure() throws Exception {
    applyMigratedFunction();

    CountDownLatch locked = new CountDownLatch(1);
    AtomicReference<Throwable> holderFailure = new AtomicReference<>();
    Thread holder =
        new Thread(
            () -> {
              try (Connection connection =
                  DriverManager.getConnection(
                      postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
                connection.setAutoCommit(false);
                try (Statement statement = connection.createStatement()) {
                  statement.execute("LOCK TABLE ezkey_audit_log IN SHARE UPDATE EXCLUSIVE MODE");
                }
                locked.countDown();
                // Three 500ms lock waits plus the maximum backoff, with margin.
                Thread.sleep(8000);
                connection.commit();
              } catch (Exception ex) {
                holderFailure.set(ex);
                locked.countDown();
              }
            },
            "audit-log-lock-holder-exhaust");
    holder.start();
    assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
    assertThat(holderFailure.get()).isNull();

    scheduler.createNextMonthPartitions();
    holder.join(20000);

    assertThat(holderFailure.get()).isNull();
    assertThat(partitionExists("ezkey_audit_log_2026_12")).isFalse();
    JobRow job = jobRow();
    assertThat(job.status()).isEqualTo("FAILED");
    assertThat(job.errorSummary()).isEqualTo("busy");
    assertThat(job.errorSummary()).doesNotContain(" ");
    assertThat(job.scope()).contains("failed=");
    assertThat(postgres.getLogs()).doesNotContain("canceling statement due to lock timeout");
    assertThat(postgres.getLogs()).doesNotContain("deadlock detected");
    assertThat(postgres.getLogs()).doesNotContain("40P01");
  }

  /**
   * A test-only body sleeps longer than {@link PartitionSchedulerService#STATEMENT_TIMEOUT}. The
   * caller arms that timer with {@code set_config} in the same transaction before the function
   * statement. Removing that call lets {@code pg_sleep} finish, so this test stays green only while
   * the bound is real (#1656).
   */
  @Test
  @Timeout(20)
  @DisplayName("caller statement_timeout cancels a slow body with 57014 inside the bound")
  void callerStatementTimeout_cancelsSlowBodyWith57014() {
    jdbc.execute(
        "CREATE OR REPLACE FUNCTION create_monthly_partition("
            + " p_table_name TEXT, p_partition_name TEXT, p_start_date TIMESTAMPTZ,"
            + " p_end_date TIMESTAMPTZ) RETURNS BOOLEAN LANGUAGE plpgsql AS $$ BEGIN"
            + " PERFORM pg_sleep(12); RETURN true; END $$");
    long started = System.nanoTime();
    Throwable failure =
        catchThrowable(() ->
            scheduler.callCreatePartition(
                "ezkey_auth_attempt",
                "ezkey_auth_attempt_2099_01",
                LocalDate.of(2099, 1, 1),
                LocalDate.of(2099, 2, 1)));
    Duration elapsed = Duration.ofNanos(System.nanoTime() - started);

    assertThat(PartitionSchedulerService.sqlState(failure))
        .as("elapsed %s failure %s", elapsed, failure)
        .isEqualTo("57014");
    assertThat(elapsed)
        .as("elapsed %s", elapsed)
        .isLessThan(PartitionSchedulerService.STATEMENT_TIMEOUT.plusSeconds(4));
  }

  /**
   * {@code set_config(..., true)} is transaction-local. A pooled connection must show the server
   * default after a committed call and after {@code 57014}. Flipping {@code is_local} to false
   * leaves {@code STATEMENT_TIMEOUT} on that backend, and this test goes red (#1656).
   */
  @Test
  @Timeout(20)
  @DisplayName("statement_timeout does not stay on the pooled connection")
  void statementTimeout_doesNotLeakToThePooledConnection() {
    int backend = backendPid();
    String serverDefault = showStatementTimeout();
    assertThat(serverDefault).isIn("0", "0ms");

    scheduler.callCreatePartition(
        "ezkey_auth_attempt",
        "ezkey_auth_attempt_2098_01",
        LocalDate.of(2098, 1, 1),
        LocalDate.of(2098, 2, 1));
    assertThat(backendPid()).as("pool reused a different backend after create").isEqualTo(backend);
    String afterCreate = showStatementTimeout();
    assertThat(afterCreate).isEqualTo(serverDefault);

    jdbc.execute(
        "CREATE OR REPLACE FUNCTION create_monthly_partition("
            + " p_table_name TEXT, p_partition_name TEXT, p_start_date TIMESTAMPTZ,"
            + " p_end_date TIMESTAMPTZ) RETURNS BOOLEAN LANGUAGE plpgsql AS $$ BEGIN"
            + " PERFORM pg_sleep(12); RETURN true; END $$");
    Throwable failure =
        catchThrowable(() ->
            scheduler.callCreatePartition(
                "ezkey_auth_attempt",
                "ezkey_auth_attempt_2098_02",
                LocalDate.of(2098, 2, 1),
                LocalDate.of(2098, 3, 1)));
    assertThat(PartitionSchedulerService.sqlState(failure))
        .as("failure %s", failure)
        .isEqualTo("57014");
    assertThat(backendPid()).as("pool reused a different backend after 57014").isEqualTo(backend);
    String afterCancel = showStatementTimeout();
    assertThat(afterCancel).isEqualTo(serverDefault);
    System.out.println(
        "PARTITION-1656 pool statement_timeout before="
            + serverDefault
            + " afterCreate="
            + afterCreate
            + " after57014="
            + afterCancel
            + " backend="
            + backend);
  }

  @Test
  @DisplayName("one partition in the middle fails and the other seven still commit")
  void midHorizonFailure_commitsTheOtherTargetsThenResolves() {
    jdbc.execute("ALTER FUNCTION " + FUNCTION + " RENAME TO create_monthly_partition_real");
    jdbc.execute(wrapperThatRejects("ezkey_auth_attempt_2026_12"));

    scheduler.createNextMonthPartitions();

    assertThat(partitionExists("ezkey_auth_attempt_2026_11")).isTrue();
    assertThat(partitionExists("ezkey_audit_log_2026_11")).isTrue();
    assertThat(partitionExists("ezkey_auth_attempt_2026_12")).isFalse();
    assertAuditMonth("ezkey_audit_log_2026_12");
    assertThat(partitionExists("ezkey_auth_attempt_2027_01")).isTrue();
    assertAuditMonth("ezkey_audit_log_2027_01");
    assertThat(partitionExists("ezkey_auth_attempt_2027_02")).isTrue();
    assertAuditMonth("ezkey_audit_log_2027_02");

    JobRow job = jobRow();
    assertThat(job.status()).isEqualTo("FAILED");
    assertThat(job.scope()).isEqualTo("UTC 2026-11..2027-02 monthsAhead=3 failed=1/8");
    assertThat(job.errorSummary()).isNotBlank();
    assertThat(job.errorSummary()).doesNotContain(" ");
    assertThat(alertCount()).isEqualTo(1);
    AlertRow alert = alertRow();
    assertThat(alert.type()).isEqualTo("PARTITION_CREATION_FAILED");
    assertThat(alert.severity()).isEqualTo("CRITICAL");
    assertThat(alert.status()).isEqualTo("OPEN");

    jdbc.execute(functionSql);
    jdbc.execute("GRANT EXECUTE ON FUNCTION " + FUNCTION + " TO PUBLIC");
    scheduler.createNextMonthPartitions();

    assertThat(partitionExists("ezkey_auth_attempt_2026_12")).isTrue();
    assertThat(jobRow().status()).isEqualTo("SUCCESS");
    assertThat(jobRow().scope()).isEqualTo("UTC 2026-11..2027-02 monthsAhead=3");
    assertThat(jobRow().errorSummary()).isNull();
    assertThat(alertCount()).isEqualTo(1);
    AlertRow resolved = alertRow();
    assertThat(resolved.status()).isEqualTo("RESOLVED");
    assertThat(resolved.reason()).isEqualTo("PARTITION_HORIZON_RESTORED");
  }

  private static String wrapperThatRejects(String partitionName) {
    return "CREATE FUNCTION create_monthly_partition("
        + " p_table_name TEXT, p_partition_name TEXT, p_start_date TIMESTAMPTZ,"
        + " p_end_date TIMESTAMPTZ) RETURNS BOOLEAN LANGUAGE plpgsql"
        + " SECURITY DEFINER SET search_path = public AS $$ BEGIN"
        + " IF p_partition_name = '"
        + partitionName
        + "' THEN RAISE EXCEPTION 'mid-horizon partition refused'"
        + " USING ERRCODE = '42501'; END IF;"
        + " RETURN create_monthly_partition_real(p_table_name, p_partition_name, p_start_date,"
        + " p_end_date); END $$";
  }

  private void assertAuditMonth(String parent) {
    assertThat(partitionExists(parent)).isTrue();
    assertThat(partitionExists(parent + "_admin")).isTrue();
    assertThat(partitionExists(parent + "_auth")).isTrue();
    assertThat(partitionExists(parent + "_integration")).isTrue();
  }

  /** Installs {@code V38__partition_attach_busy_instead_of_lock_timeout.sql}, not the test copy. */
  private void applyMigratedFunction() throws IOException {
    String migration;
    try (InputStream in =
        PartitionSchedulerPostgresTest.class
            .getClassLoader()
            .getResourceAsStream(
                "db/migration/V38__partition_attach_busy_instead_of_lock_timeout.sql")) {
      if (in == null) {
        throw new IllegalStateException("missing V38 migration");
      }
      migration = new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
    for (String statement : splitSqlScript(migration)) {
      jdbc.execute(statement);
    }
    jdbc.execute("GRANT EXECUTE ON FUNCTION " + FUNCTION + " TO PUBLIC");
  }

  private int backendPid() {
    Integer pid = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
    if (pid == null) {
      throw new IllegalStateException("missing backend pid");
    }
    return pid;
  }

  private String showStatementTimeout() {
    String value = jdbc.queryForObject("SHOW statement_timeout", String.class);
    if (value == null) {
      throw new IllegalStateException("missing statement_timeout");
    }
    return value;
  }

  private String functionSource() {
    return jdbc.queryForObject(
        "SELECT prosrc FROM pg_proc WHERE proname = 'create_monthly_partition'", String.class);
  }

  /**
   * Splits a Flyway script on semicolons outside dollar quotes, line comments, and string literals.
   * Header comments in the migration contain semicolons.
   */
  private static List<String> splitSqlScript(String script) {
    List<String> statements = new ArrayList<>();
    StringBuilder current = new StringBuilder();
    boolean dollar = false;
    boolean lineComment = false;
    boolean singleQuote = false;
    for (int i = 0; i < script.length(); i++) {
      char c = script.charAt(i);
      char next = i + 1 < script.length() ? script.charAt(i + 1) : '\0';
      if (lineComment) {
        current.append(c);
        if (c == '\n') {
          lineComment = false;
        }
        continue;
      }
      if (!dollar && !singleQuote && c == '-' && next == '-') {
        lineComment = true;
        current.append(c);
        continue;
      }
      if (singleQuote) {
        current.append(c);
        if (c == '\'' && next == '\'') {
          current.append(next);
          i++;
        } else if (c == '\'') {
          singleQuote = false;
        }
        continue;
      }
      if (!dollar && c == '\'') {
        singleQuote = true;
        current.append(c);
        continue;
      }
      if (c == '$' && next == '$') {
        dollar = !dollar;
        current.append("$$");
        i++;
        continue;
      }
      if (c == ';' && !dollar) {
        String statement = current.toString().trim();
        current.setLength(0);
        if (executableSql(statement)) {
          statements.add(statement);
        }
        continue;
      }
      current.append(c);
    }
    String tail = current.toString().trim();
    if (executableSql(tail)) {
      statements.add(tail);
    }
    return statements;
  }

  private static boolean executableSql(String statement) {
    String stripped = statement.replaceAll("(?m)^--.*$", "").trim();
    return !stripped.isEmpty();
  }

  private static String failingFunction(String message) {
    return "CREATE OR REPLACE FUNCTION create_monthly_partition("
        + " p_table_name TEXT, p_partition_name TEXT, p_start_date TIMESTAMPTZ,"
        + " p_end_date TIMESTAMPTZ) RETURNS BOOLEAN LANGUAGE plpgsql AS $$ BEGIN"
        + " RAISE EXCEPTION '"
        + message
        + "' USING ERRCODE = '42501'; END $$";
  }

  private void insertAuth(String createdAt) {
    jdbc.update(
        "INSERT INTO ezkey_auth_attempt (enrollment_id, auth_attempt_status, created_at)"
            + " VALUES (1, 'PENDING', ?::timestamptz)",
        createdAt);
  }

  private void insertAudit(String createdAt) {
    jdbc.update(
        "INSERT INTO ezkey_audit_log (event_type, api_name, created_at)"
            + " VALUES ('ALERT_RAISED', 'ADMIN_API', ?::timestamptz)",
        createdAt);
  }

  private int countAuth(String from, String to) {
    Integer count =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM ezkey_auth_attempt WHERE created_at >= ?::timestamptz"
                + " AND created_at < ?::timestamptz",
            Integer.class,
            from,
            to);
    return count == null ? 0 : count;
  }

  private boolean partitionExists(String name) {
    Integer count =
        jdbc.queryForObject("SELECT COUNT(*) FROM pg_class WHERE relname = ?", Integer.class, name);
    return count != null && count > 0;
  }

  private int defaultPartitionCount() {
    Integer count =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM pg_partitioned_table pt"
                + " JOIN pg_class parent ON parent.oid = pt.partrelid"
                + " WHERE parent.relname IN ('ezkey_auth_attempt', 'ezkey_audit_log')"
                + " AND pt.partdefid <> 0",
            Integer.class);
    return count == null ? 0 : count;
  }

  private int alertCount() {
    Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM ezkey_alert", Integer.class);
    return count == null ? 0 : count;
  }

  private JobRow jobRow() {
    return jdbc.queryForObject(
        "SELECT last_status, last_run_scope, last_error_summary FROM ezkey_scheduled_job_last_run"
            + " WHERE job_key = 'PARTITION_CREATION'",
        (rs, row) -> new JobRow(rs.getString(1), rs.getString(2), rs.getString(3)));
  }

  private AlertRow alertRow() {
    return jdbc.queryForObject(
        "SELECT alert_type, severity, status, payload, occurrence_count, resolution_reason"
            + " FROM ezkey_alert WHERE dedupe_key = 'PARTITION_CREATION_FAILED'",
        (rs, row) ->
            new AlertRow(
                rs.getString(1),
                rs.getString(2),
                rs.getString(3),
                rs.getString(4),
                rs.getInt(5),
                rs.getString(6)));
  }

  private void dropExtraPartitions() {
    List<String> names =
        jdbc.queryForList(
            "SELECT c.relname FROM pg_class c"
                + " WHERE c.relname ~ '^ezkey_(auth_attempt|audit_log)_[0-9]{4}_[0-9]{2}$'"
                + " AND c.relname NOT IN ('ezkey_auth_attempt_2026_11', 'ezkey_audit_log_2026_11')",
            String.class);
    for (String name : names) {
      if (name.matches("ezkey_(auth_attempt|audit_log)_\\d{4}_\\d{2}")) {
        jdbc.execute("DROP TABLE IF EXISTS " + name + " CASCADE");
      }
    }
  }

  private record JobRow(String status, String scope, String errorSummary) {}

  private record AlertRow(
      String type,
      String severity,
      String status,
      String payload,
      int occurrences,
      String reason) {}
}
