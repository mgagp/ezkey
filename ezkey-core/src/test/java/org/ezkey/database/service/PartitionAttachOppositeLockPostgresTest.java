/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: PartitionAttachOppositeLockPostgresTest
 * Description: ATTACH PARTITION locks referenced tables one at a time. MFA bootstrap holds
 *              enrollment (and integration) and then updates admin, the opposite order.
 *              lock_timeout must finish as busy (NULL) before deadlock_timeout raises 40P01
 *              (#1656).
 */

package org.ezkey.database.service;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import net.javacrumbs.shedlock.core.LockProvider;
import org.ezkey.alert.service.AlertService;
import org.ezkey.audit.integrity.ScheduledJobLastRunService;
import org.ezkey.util.Sleeper;
import org.flywaydb.core.Flyway;
import org.hibernate.jpa.HibernatePersistenceProvider;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Reproduces the HA clean-start cycle from #1656 on the migrated {@code create_monthly_partition}.
 *
 * <p>One session holds {@code ezkey_integration} and {@code ezkey_enrollment} in {@code ROW
 * EXCLUSIVE} (the locks an insert takes), then waits until {@code ATTACH PARTITION} has a
 * conflicting lock and is itself waiting, and only then takes the opposite lock. On the audit path
 * that lock is {@code ezkey_admin}. On the auth-attempt path it is {@code ezkey_encryption_key}
 * (the foreign key {@code ATTACH} locks in {@code SHARE ROW EXCLUSIVE}; the partitioned parent is
 * only {@code SHARE UPDATE EXCLUSIVE}, which does not conflict with {@code ROW EXCLUSIVE}). The
 * migrated function must lose that wait as SQL {@code NULL} (busy): it catches {@code
 * lock_not_available} so PostgreSQL does not log a cancelled statement. {@code lock_timeout} stays
 * under the session {@code deadlock_timeout}. The retry is {@code
 * PartitionSchedulerService#createPartitionIfNotExists}: the pause is the service's sleeper, and
 * this test samples the database during that pause. A connection or lock still held there fails the
 * test.
 *
 * @since 2026
 */
@Testcontainers(disabledWithoutDocker = true)
@DisplayName("ATTACH vs bootstrap opposite lock order (#1656)")
class PartitionAttachOppositeLockPostgresTest {

  private static final int BARRIER_ITERATIONS = 3;

  private static final int WRITERS_AT_THREE_TIMES = 3;

  private static final long BARRIER_WAIT_SECONDS = 8;

  private static final String DDL_LOCKS =
      "SELECT c.relname, l.granted, l.mode FROM pg_locks l"
          + " JOIN pg_class c ON c.oid = l.relation"
          + " JOIN pg_stat_activity a ON a.pid = l.pid"
          + " WHERE l.locktype = 'relation'"
          + " AND a.pid <> pg_backend_pid()"
          + " AND a.state = 'active'"
          + " AND a.query LIKE '%create_monthly_partition%'";

  /**
   * Same expression as {@code POSTGRES_LOCK_WAIT_RE} in {@code scripts/stack-health-check.mjs}. One
   * matching line is red for {@code containers.postgresLockWait} (#1662). Do not special-case it.
   */
  private static final Pattern POSTGRES_LOCK_WAIT =
      Pattern.compile(
          "lock timeout|\\b55P03\\b|still waiting for \\S*Lock", Pattern.CASE_INSENSITIVE);

  private static final int HARNESS_DDL_NODES = 2;

  /** Two months times the two partitioned tables. */
  private static final int HARNESS_TARGETS = 4;

  private static final int HARNESS_ATTEMPTS = 3;

  private static final long HARNESS_SEED = 7L;

  @Container
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:19-alpine")
          .withDatabaseName("ezkey_partition_opposite")
          .withEnv("TZ", "UTC")
          .withCommand(
              "postgres",
              "-c",
              "timezone=UTC",
              "-c",
              "log_lock_waits=on",
              "-c",
              "deadlock_timeout=1s",
              "-c",
              "log_line_prefix=%m [%p] ");

  private static EntityManagerFactory entityManagerFactory;

  @BeforeAll
  static void migrateLatest() {
    Flyway.configure()
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .locations("classpath:db/migration")
        .load()
        .migrate();
    entityManagerFactory = partitionEntityManagerFactory();
  }

  @AfterAll
  static void closeFactory() {
    if (entityManagerFactory != null) {
      entityManagerFactory.close();
    }
  }

  @RepeatedTest(value = BARRIER_ITERATIONS, name = "audit iteration {currentRepetition}")
  @Timeout(value = 60, unit = TimeUnit.SECONDS)
  @DisplayName("audit ATTACH vs bootstrap (integration, enrollment, then admin) is 55P03 not 40P01")
  void auditAttach_bootstrapOppositeLockOrder_isLockTimeoutNotDeadlock(RepetitionInfo repetition)
      throws Exception {
    int month = repetition.getCurrentRepetition();
    Outcome outcome =
        runOnce(
            "ezkey_audit_log",
            String.format("ezkey_audit_log_2041_%02d", month),
            String.format("2041-%02d-01 00:00:00+00", month),
            String.format("2041-%02d-01 00:00:00+00", month + 1),
            "ezkey_admin",
            1);
    assertRecovered(outcome);
  }

  @RepeatedTest(value = BARRIER_ITERATIONS, name = "auth_attempt iteration {currentRepetition}")
  @Timeout(value = 60, unit = TimeUnit.SECONDS)
  @DisplayName("auth_attempt ATTACH vs enrollment-then-encryption-key is 55P03 not 40P01")
  void authAttemptAttach_enrollmentThenEncryptionKey_isLockTimeoutNotDeadlock(
      RepetitionInfo repetition) throws Exception {
    int month = repetition.getCurrentRepetition();
    Outcome outcome =
        runOnce(
            "ezkey_auth_attempt",
            String.format("ezkey_auth_attempt_2042_%02d", month),
            String.format("2042-%02d-01 00:00:00+00", month),
            String.format("2042-%02d-01 00:00:00+00", month + 1),
            "ezkey_encryption_key",
            1);
    assertRecovered(outcome);
  }

  @Test
  @DisplayName("create_monthly_partition lock_timeout is strictly under deadlock_timeout")
  void lockTimeoutBelowDeadlockTimeout() throws Exception {
    try (Connection connection = connect()) {
      long deadlockMs = intervalToMillis(show(connection, "deadlock_timeout"));
      String source = functionSource(connection);
      assertThat(source).contains("WHEN lock_not_available");
      assertThat(source).contains("RETURN NULL");
      assertThat(source).contains("LEAST(500, deadlock_ms / 2)");
      assertThat(source).contains("current_setting('deadlock_timeout')::interval");
      long lockMs = Math.min(PartitionSchedulerService.LOCK_TIMEOUT.toMillis(), deadlockMs / 2);
      assertThat(lockMs).isPositive();
      assertThat(lockMs).isLessThan(deadlockMs);
      assertThat(PartitionSchedulerService.LOCK_TIMEOUT)
          .isLessThan(PartitionSchedulerService.DEADLOCK_TIMEOUT);
    }
  }

  @Test
  @Timeout(value = 60, unit = TimeUnit.SECONDS)
  @DisplayName("server deadlock_timeout of 400ms is busy, not 40P01")
  void serverDeadlockTimeoutBelowOneSecond_isBusyNotDeadlock() throws Exception {
    String database = postgres.getDatabaseName();
    assertThat(database).matches("[A-Za-z0-9_]+");
    try (Connection admin = connect();
        Statement statement = admin.createStatement()) {
      statement.execute("ALTER DATABASE " + database + " SET deadlock_timeout = '400ms'");
    }
    try {
      try (Connection check = connect()) {
        assertThat(intervalToMillis(show(check, "deadlock_timeout"))).isEqualTo(400L);
      }
      Outcome outcome =
          runOnce(
              "ezkey_audit_log",
              "ezkey_audit_log_2043_01",
              "2043-01-01 00:00:00+00",
              "2043-02-01 00:00:00+00",
              "ezkey_admin",
              1);
      assertRecovered(outcome);
    } finally {
      try (Connection admin = connect();
          Statement statement = admin.createStatement()) {
        statement.execute("ALTER DATABASE " + database + " RESET deadlock_timeout");
      }
    }
  }

  /**
   * Local proof for the lock-wait gate. Not part of CI: surefire does not set the variable. Two DDL
   * nodes, three attempts, exponential backoff, seed {@value #HARNESS_SEED}. Counts lines with the
   * quality-gate {@code postgresLockWait} expression. The baseline installs V37 (raises {@code
   * 55P03}); the remedy is V38 (returns NULL).
   */
  @Test
  @EnabledIfEnvironmentVariable(named = "EZKEY_PARTITION_LOCKWAIT_RUNS", matches = "[1-9]\\d*")
  @Timeout(value = 30, unit = TimeUnit.MINUTES)
  @DisplayName("seeded two-node trials log no lock-wait lines")
  void twoDdlNodes_seededTrials_zeroLockWaitLines() throws Exception {
    int trials = Integer.parseInt(System.getenv("EZKEY_PARTITION_LOCKWAIT_RUNS"));
    assertThat(HARNESS_ATTEMPTS).isEqualTo(PartitionSchedulerService.LOCK_NOT_AVAILABLE_ATTEMPTS);
    try {
      applyFunctionMigration("db/migration/V37__partition_lock_timeout_under_deadlock_timeout.sql");
      PhaseCount baselineTwo = runSeededPhase("v37-nodes-2", trials, HARNESS_DDL_NODES, 2500);
      PhaseCount baselineOne = runSeededPhase("v37-nodes-1", trials, 1, 2600);
      applyFunctionMigration("db/migration/V38__partition_attach_busy_instead_of_lock_timeout.sql");
      PhaseCount remedy = runSeededPhase("v38-nodes-2", trials, HARNESS_DDL_NODES, 2700);
      assertThat(remedy.deadlocks()).isZero();
      assertThat(remedy.lockWaitLines()).isZero();
      assertThat(remedy.busy()).isPositive();
      assertThat(baselineTwo.lockWaitLines()).isPositive();
      assertThat(baselineOne.deadlocks()).isZero();
      assertThat(baselineTwo.deadlocks()).isZero();
      // One creator often finishes before bootstrap takes its locks, so that
      // phase's lock-wait count is reported and not a second gate. Two creators
      // is the collision the quality-gate rule sees.
    } finally {
      applyFunctionMigration("db/migration/V38__partition_attach_busy_instead_of_lock_timeout.sql");
    }
  }

  /**
   * Local proof for A4. Not part of CI: surefire does not set the variable. Three bootstrap
   * sessions is the 3x case (one DDL, three writers).
   */
  @Test
  @EnabledIfEnvironmentVariable(named = "EZKEY_PARTITION_DEADLOCK_RUNS", matches = "[1-9]\\d*")
  @Timeout(value = 30, unit = TimeUnit.MINUTES)
  @DisplayName("3x bootstrap writers, many runs, zero 40P01")
  void threeWriters_manyRuns_zeroDeadlocks() throws Exception {
    int runs = Integer.parseInt(System.getenv("EZKEY_PARTITION_DEADLOCK_RUNS"));
    int deadlocks = 0;
    for (int run = 0; run < runs; run++) {
      int year = 2300 + (run / 12);
      int month = (run % 12) + 1;
      int endMonth = month == 12 ? 1 : month + 1;
      int endYear = month == 12 ? year + 1 : year;
      Outcome outcome =
          runOnce(
              "ezkey_audit_log",
              String.format("ezkey_audit_log_%d_%02d", year, month),
              String.format("%d-%02d-01 00:00:00+00", year, month),
              String.format("%d-%02d-01 00:00:00+00", endYear, endMonth),
              "ezkey_admin",
              WRITERS_AT_THREE_TIMES);
      if (outcome.deadlock()) {
        deadlocks++;
      }
      assertThat(outcome.sawBarrier())
          .as("run %s did not reach the opposite-lock barrier:%n%s", run, outcome.detail())
          .isTrue();
    }
    String logs = postgres.getLogs();
    int logged = countOf(logs, "deadlock detected");
    System.out.println(
        "PARTITION-1656 stress runs="
            + runs
            + " writers="
            + WRITERS_AT_THREE_TIMES
            + " deadlocks="
            + deadlocks
            + " loggedDeadlocks="
            + logged);
    assertThat(deadlocks).isZero();
    assertThat(logged).isZero();
  }

  private static void assertRecovered(Outcome outcome) {
    System.out.println("PARTITION-1656 " + outcome.summary());
    assertThat(outcome.sawBarrier())
        .as(
            "DDL never held %s while waiting on a bootstrap lock:%n%s",
            outcome.conflict(), outcome.detail())
        .isTrue();
    assertThat(outcome.ddlState())
        .as("first attempt must be busy, not a raised 55P03")
        .isEqualTo("busy");
    assertThat(countLockWaitLines(outcome.freshLogs()))
        .as("new PostgreSQL log lines matching lock timeout|55P03%n%s", outcome.freshLogs())
        .isZero();
    assertThat(outcome.freshLogs()).doesNotContain("40P01");
    assertThat(outcome.freshLogs()).doesNotContain("deadlock detected");
    assertThat(outcome.writerStates()).allMatch("ok"::equals);
    assertThat(outcome.deadlock()).isFalse();
    assertThat(outcome.sessionsDuringBackoff()).isZero();
    assertThat(outcome.locksDuringBackoff()).isZero();
    assertThat(outcome.partitionPresent()).isTrue();
    if ("ezkey_audit_log".equals(outcome.table())) {
      assertThat(outcome.auditLeavesPresent()).isTrue();
    }
  }

  private static Outcome runOnce(
      String table, String partition, String start, String end, String conflict, int writers)
      throws Exception {
    CountDownLatch holdingBootstrapLocks = new CountDownLatch(writers);
    CountDownLatch takeConflict = new CountDownLatch(1);
    List<String> writerStates = new CopyOnWriteArrayList<>();
    List<Connection> writerConnections = new CopyOnWriteArrayList<>();
    AtomicReference<String> ddlState = new AtomicReference<>("not-started");
    AtomicReference<String> ddlMessage = new AtomicReference<>("");
    AtomicInteger sessionsDuringBackoff = new AtomicInteger();
    AtomicInteger locksDuringBackoff = new AtomicInteger();

    Thread[] writerThreads = new Thread[writers];
    for (int index = 0; index < writers; index++) {
      writerThreads[index] =
          new Thread(
              () ->
                  runBootstrapWriter(
                      holdingBootstrapLocks,
                      takeConflict,
                      conflict,
                      writerConnections,
                      writerStates),
              "bootstrap-" + partition + "-" + index);
      writerThreads[index].start();
    }

    Thread ddlThread =
        new Thread(
            () ->
                runPartitionService(
                    table,
                    partition,
                    start,
                    end,
                    holdingBootstrapLocks,
                    ddlState,
                    ddlMessage,
                    sessionsDuringBackoff,
                    locksDuringBackoff),
            "partition-ddl-" + partition);

    String priorLogs = postgres.getLogs();
    int logMark = priorLogs.length();
    String detail = "";
    boolean sawBarrier = false;
    try (Connection observer = connect()) {
      if (!holdingBootstrapLocks.await(BARRIER_WAIT_SECONDS, TimeUnit.SECONDS)) {
        detail = "bootstrap did not take its locks\n" + lockDump(observer);
      } else {
        ddlThread.start();
        sawBarrier = awaitDdlHoldingConflict(observer, conflict);
        if (!sawBarrier) {
          detail = lockDump(observer);
        }
      }
      takeConflict.countDown();
      ddlThread.join(30_000);
      for (Thread writer : writerThreads) {
        writer.join(15_000);
      }
    } finally {
      takeConflict.countDown();
      for (Connection connection : writerConnections) {
        closeQuietly(connection);
      }
    }

    boolean partitionPresent = false;
    boolean leavesPresent = false;
    boolean deadlock = "40P01".equals(ddlState.get()) || writerStates.contains("40P01");
    try (Connection probe = connect()) {
      partitionPresent = relationExists(probe, partition);
      leavesPresent =
          relationExists(probe, partition + "_admin")
              && relationExists(probe, partition + "_auth")
              && relationExists(probe, partition + "_integration");
      if (!deadlock) {
        deadlock = lockDump(probe).contains("deadlock");
      }
    }
    String logs = postgres.getLogs();
    String freshLogs = logs.length() >= logMark ? logs.substring(logMark) : logs;
    if (freshLogs.contains("deadlock detected")) {
      deadlock = true;
    }
    return new Outcome(
        table,
        partition,
        conflict,
        sawBarrier,
        ddlState.get(),
        ddlMessage.get(),
        List.copyOf(writerStates),
        sessionsDuringBackoff.get(),
        locksDuringBackoff.get(),
        partitionPresent,
        leavesPresent,
        deadlock,
        detail,
        freshLogs);
  }

  private static void runBootstrapWriter(
      CountDownLatch holdingBootstrapLocks,
      CountDownLatch takeConflict,
      String conflict,
      List<Connection> writerConnections,
      List<String> writerStates) {
    Connection connection = null;
    boolean released = false;
    try {
      connection = connect();
      writerConnections.add(connection);
      connection.setAutoCommit(false);
      try (Statement statement = connection.createStatement()) {
        statement.execute("LOCK TABLE ezkey_integration IN ROW EXCLUSIVE MODE");
        statement.execute("LOCK TABLE ezkey_enrollment IN ROW EXCLUSIVE MODE");
        holdingBootstrapLocks.countDown();
        released = true;
        if (!takeConflict.await(BARRIER_WAIT_SECONDS, TimeUnit.SECONDS)) {
          throw new IllegalStateException("observer did not release the opposite lock");
        }
        statement.execute(conflictLockSql(conflict));
      }
      connection.commit();
      writerStates.add("ok");
    } catch (Exception ex) {
      if (!released) {
        holdingBootstrapLocks.countDown();
      }
      writerStates.add(sqlStateOf(ex).isEmpty() ? ex.getClass().getSimpleName() : sqlStateOf(ex));
    } finally {
      closeQuietly(connection);
    }
  }

  /**
   * The real scheduler path. The sleeper runs only after {@code createPartitionIfNotExists} has
   * left its transaction. A pause moved back inside that transaction still shows an idle
   * transaction, or {@code TransactionSynchronizationManager} still active, and the counts stay
   * non-zero.
   */
  private static void runPartitionService(
      String table,
      String partition,
      String start,
      String end,
      CountDownLatch holdingBootstrapLocks,
      AtomicReference<String> ddlState,
      AtomicReference<String> ddlMessage,
      AtomicInteger sessionsDuringBackoff,
      AtomicInteger locksDuringBackoff) {
    try {
      if (!holdingBootstrapLocks.await(BARRIER_WAIT_SECONDS, TimeUnit.SECONDS)) {
        throw new IllegalStateException("bootstrap locks were not held");
      }
      AtomicBoolean transactionHeld = new AtomicBoolean();
      AtomicInteger pauses = new AtomicInteger();
      List<String> errors = new ArrayList<>();
      Sleeper sleeper =
          millis -> {
            pauses.incrementAndGet();
            if (TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isSynchronizationActive()) {
              transactionHeld.set(true);
            }
            try (Connection probe = connect()) {
              sessionsDuringBackoff.accumulateAndGet(countIdlePartitionSessions(probe), Math::max);
              locksDuringBackoff.accumulateAndGet(countIdlePartitionLocks(probe), Math::max);
            } catch (SQLException ex) {
              throw new IllegalStateException(ex);
            }
            Thread.sleep(millis);
          };
      PartitionSchedulerService service = newScheduler(sleeper);
      service.createPartitionIfNotExists(
          table,
          partition,
          LocalDate.parse(start.substring(0, 10)),
          LocalDate.parse(end.substring(0, 10)),
          errors);
      if (transactionHeld.get()) {
        sessionsDuringBackoff.accumulateAndGet(1, Math::max);
        locksDuringBackoff.accumulateAndGet(1, Math::max);
        ddlMessage.set("transaction held during backoff");
      }
      if (!errors.isEmpty()) {
        ddlState.set(errors.get(0));
        if (ddlMessage.get().isEmpty()) {
          ddlMessage.set(errors.get(0));
        }
      } else if (pauses.get() > 0) {
        ddlState.set("busy");
        if (ddlMessage.get().isEmpty()) {
          ddlMessage.set("busy");
        }
      } else {
        ddlState.set("created");
      }
    } catch (Exception ex) {
      ddlState.set(sqlStateOf(ex).isEmpty() ? ex.getClass().getSimpleName() : sqlStateOf(ex));
      ddlMessage.set(ex.getMessage() == null ? "" : ex.getMessage());
    }
  }

  private static EntityManagerFactory partitionEntityManagerFactory() {
    DriverManagerDataSource dataSource = new DriverManagerDataSource();
    dataSource.setDriverClassName("org.postgresql.Driver");
    dataSource.setUrl(postgres.getJdbcUrl());
    dataSource.setUsername(postgres.getUsername());
    dataSource.setPassword(postgres.getPassword());
    LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
    factory.setDataSource(dataSource);
    factory.setPersistenceProviderClass(HibernatePersistenceProvider.class);
    factory.setPackagesToScan(PartitionAttachOppositeLockPostgresTest.class.getPackageName());
    Map<String, Object> jpa = new HashMap<>();
    jpa.put("hibernate.dialect", "org.hibernate.dialect.PostgreSQLDialect");
    jpa.put("hibernate.hbm2ddl.auto", "none");
    jpa.put("hibernate.jdbc.time_zone", "UTC");
    factory.setJpaPropertyMap(jpa);
    factory.afterPropertiesSet();
    EntityManagerFactory built = factory.getObject();
    if (built == null) {
      throw new IllegalStateException("partition entity manager factory was not created");
    }
    return built;
  }

  @SuppressWarnings("unchecked")
  private static PartitionSchedulerService newScheduler(Sleeper sleeper) {
    EntityManager entityManager =
        SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory);
    ObjectProvider<LockProvider> locks = Mockito.mock(ObjectProvider.class);
    return new PartitionSchedulerService(
        entityManager,
        Mockito.mock(ScheduledJobLastRunService.class),
        Mockito.mock(AlertService.class),
        new JpaTransactionManager(entityManagerFactory),
        locks,
        java.time.Clock.systemUTC(),
        sleeper,
        PartitionSchedulerService.DEFAULT_MONTHS_AHEAD,
        false);
  }

  private static int countIdlePartitionSessions(Connection connection) throws SQLException {
    try (Statement statement = connection.createStatement();
        ResultSet rs =
            statement.executeQuery(
                "SELECT count(*) FROM pg_stat_activity"
                    + " WHERE pid <> pg_backend_pid()"
                    + " AND state = 'idle in transaction'"
                    + " AND query LIKE '%create_monthly_partition%'")) {
      rs.next();
      return rs.getInt(1);
    }
  }

  private static int countIdlePartitionLocks(Connection connection) throws SQLException {
    try (Statement statement = connection.createStatement();
        ResultSet rs =
            statement.executeQuery(
                "SELECT count(*) FROM pg_locks l"
                    + " JOIN pg_stat_activity a ON a.pid = l.pid"
                    + " WHERE a.pid <> pg_backend_pid()"
                    + " AND a.state = 'idle in transaction'"
                    + " AND a.query LIKE '%create_monthly_partition%'")) {
      rs.next();
      return rs.getInt(1);
    }
  }

  /**
   * True once the DDL backend holds {@code conflict} in a mode that blocks {@code ROW EXCLUSIVE}
   * and is waiting on {@code ezkey_integration} or {@code ezkey_enrollment}.
   */
  private static boolean awaitDdlHoldingConflict(Connection observer, String conflict)
      throws SQLException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(BARRIER_WAIT_SECONDS);
    while (System.nanoTime() < deadline) {
      boolean waitingOnBootstrap = false;
      boolean holdsConflict = false;
      try (Statement statement = observer.createStatement();
          ResultSet rs = statement.executeQuery(DDL_LOCKS)) {
        while (rs.next()) {
          String relname = rs.getString(1);
          boolean granted = rs.getBoolean(2);
          String mode = rs.getString(3);
          if (!granted
              && ("ezkey_integration".equals(relname) || "ezkey_enrollment".equals(relname))
              && conflictsWithRowExclusive(mode)) {
            waitingOnBootstrap = true;
          }
          if (granted && conflict.equals(relname) && conflictsWithRowExclusive(mode)) {
            holdsConflict = true;
          }
        }
      }
      if (waitingOnBootstrap && holdsConflict) {
        return true;
      }
      try {
        Thread.sleep(10);
      } catch (InterruptedException ex) {
        Thread.currentThread().interrupt();
        return false;
      }
    }
    return false;
  }

  /** {@code ROW EXCLUSIVE} conflicts with every mode except access share and row share. */
  private static boolean conflictsWithRowExclusive(String mode) {
    return "RowExclusiveLock".equals(mode)
        || "ShareUpdateExclusiveLock".equals(mode)
        || "ShareLock".equals(mode)
        || "ShareRowExclusiveLock".equals(mode)
        || "ExclusiveLock".equals(mode)
        || "AccessExclusiveLock".equals(mode);
  }

  private static String conflictLockSql(String conflict) {
    if ("ezkey_admin".equals(conflict)) {
      return "LOCK TABLE ezkey_admin IN ROW EXCLUSIVE MODE";
    }
    if ("ezkey_encryption_key".equals(conflict)) {
      return "LOCK TABLE ezkey_encryption_key IN ROW EXCLUSIVE MODE";
    }
    throw new IllegalArgumentException(conflict);
  }

  private static String lockDump(Connection connection) throws SQLException {
    StringBuilder dump = new StringBuilder();
    try (Statement statement = connection.createStatement();
        ResultSet rs =
            statement.executeQuery(
                "SELECT a.pid, a.state, l.granted, l.mode, c.relname"
                    + " FROM pg_locks l"
                    + " JOIN pg_stat_activity a ON a.pid = l.pid"
                    + " LEFT JOIN pg_class c ON c.oid = l.relation"
                    + " WHERE l.locktype = 'relation'"
                    + " ORDER BY a.pid, c.relname")) {
      while (rs.next()) {
        dump.append(rs.getInt(1))
            .append(' ')
            .append(rs.getString(2))
            .append(" granted=")
            .append(rs.getBoolean(3))
            .append(' ')
            .append(rs.getString(4))
            .append(' ')
            .append(rs.getString(5))
            .append('\n');
      }
    }
    if (dump.isEmpty()) {
      dump.append("(no relation locks)");
    }
    return dump.toString();
  }

  private static boolean relationExists(Connection connection, String name) throws SQLException {
    try (PreparedStatement statement =
        connection.prepareStatement(
            "SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace"
                + " WHERE n.nspname = 'public' AND c.relname = ?")) {
      statement.setString(1, name);
      try (ResultSet rs = statement.executeQuery()) {
        return rs.next();
      }
    }
  }

  private static Boolean selectCreatePartition(
      Connection connection, String table, String partition, String start, String end)
      throws SQLException {
    try (PreparedStatement statement =
        connection.prepareStatement(
            "SELECT create_monthly_partition(?, ?, CAST(? AS timestamptz),"
                + " CAST(? AS timestamptz))")) {
      statement.setString(1, table);
      statement.setString(2, partition);
      statement.setString(3, start);
      statement.setString(4, end);
      try (ResultSet rs = statement.executeQuery()) {
        if (!rs.next()) {
          throw new SQLException("create_monthly_partition returned no row");
        }
        Object value = rs.getObject(1);
        if (value == null) {
          return null;
        }
        return (Boolean) value;
      }
    }
  }

  private static String functionSource(Connection connection) throws SQLException {
    try (Statement statement = connection.createStatement();
        ResultSet rs =
            statement.executeQuery(
                "SELECT prosrc FROM pg_proc WHERE proname = 'create_monthly_partition'")) {
      if (!rs.next()) {
        throw new SQLException("create_monthly_partition is missing");
      }
      return rs.getString(1);
    }
  }

  private static String show(Connection connection, String name) throws SQLException {
    if (!"deadlock_timeout".equals(name)) {
      throw new IllegalArgumentException(name);
    }
    try (Statement statement = connection.createStatement();
        ResultSet rs = statement.executeQuery("SHOW deadlock_timeout")) {
      if (!rs.next()) {
        throw new SQLException("SHOW deadlock_timeout returned no row");
      }
      return rs.getString(1);
    }
  }

  static long intervalToMillis(String raw) {
    String value = raw.trim().toLowerCase();
    if (value.endsWith("ms")) {
      return Long.parseLong(value.substring(0, value.length() - 2).trim());
    }
    if (value.endsWith("min")) {
      return Math.round(
          Double.parseDouble(value.substring(0, value.length() - 3).trim()) * 60_000d);
    }
    if (value.endsWith("s")) {
      return Math.round(Double.parseDouble(value.substring(0, value.length() - 1).trim()) * 1_000d);
    }
    throw new IllegalArgumentException("unparsed interval: " + raw);
  }

  private static String sqlStateOf(Throwable error) {
    Throwable current = error;
    while (current != null) {
      if (current instanceof SQLException sql && sql.getSQLState() != null) {
        return sql.getSQLState();
      }
      Throwable next = current.getCause();
      if (next == null || next == current) {
        return "";
      }
      current = next;
    }
    return "";
  }

  private static int countLockWaitLines(String logs) {
    int count = 0;
    for (String line : logs.split("\\R")) {
      if (POSTGRES_LOCK_WAIT.matcher(line).find()) {
        count++;
      }
    }
    return count;
  }

  private static void applyFunctionMigration(String resource) throws Exception {
    String sql;
    try (InputStream in =
        PartitionAttachOppositeLockPostgresTest.class
            .getClassLoader()
            .getResourceAsStream(resource)) {
      if (in == null) {
        throw new IllegalStateException("missing " + resource);
      }
      sql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
    int start = sql.indexOf("CREATE OR REPLACE FUNCTION");
    int end = sql.indexOf("\n$$;");
    if (start < 0 || end < start) {
      throw new IllegalStateException("function body missing in " + resource);
    }
    String function = sql.substring(start, end + "\n$$;".length());
    try (Connection connection = connect();
        Statement statement = connection.createStatement()) {
      statement.execute(function);
    }
  }

  /**
   * One phase of the seeded harness from the Engineering review of #1764. Each trial starts {@code
   * nodes} creators, then an MFA bootstrap 0–600 ms later. Creators build two months of both
   * partitioned tables (four targets), each call in its own transaction, with three attempts and
   * the scheduler's exponential backoff. Bootstrap locks integration, then enrollment, waits
   * 300–500 ms, then locks admin: the same order as insert integration, insert enrollment, and
   * update admin. Seed {@value #HARNESS_SEED}.
   */
  private static PhaseCount runSeededPhase(String variant, int trials, int nodes, int yearBase)
      throws Exception {
    Random random = new Random(HARNESS_SEED);
    int busy = 0;
    int deadlocks = 0;
    int exhausted = 0;
    int mark = postgres.getLogs().length();
    for (int trial = 0; trial < trials; trial++) {
      int delayMs = random.nextInt(601);
      int workMs = 300 + random.nextInt(201);
      long[][][] jitter = new long[nodes][HARNESS_TARGETS][HARNESS_ATTEMPTS - 1];
      for (int node = 0; node < nodes; node++) {
        for (int target = 0; target < HARNESS_TARGETS; target++) {
          for (int attempt = 0; attempt < HARNESS_ATTEMPTS - 1; attempt++) {
            long bound = PartitionSchedulerService.RETRY_JITTER_MAX.toMillis();
            jitter[node][target][attempt] = random.nextInt((int) bound);
          }
        }
      }
      TrialCount count = runHarnessTrial(yearBase, trial, nodes, delayMs, workMs, jitter);
      busy += count.busy();
      deadlocks += count.deadlocks();
      exhausted += count.exhausted();
    }
    String logs = postgres.getLogs();
    String fresh = logs.length() >= mark ? logs.substring(mark) : logs;
    int lines = countLockWaitLines(fresh);
    System.out.println(
        "PARTITION-1656 lockwait variant="
            + variant
            + " trials="
            + trials
            + " ddlNodes="
            + nodes
            + " attempts="
            + HARNESS_ATTEMPTS
            + " seed="
            + HARNESS_SEED
            + " busy="
            + busy
            + " deadlocks="
            + deadlocks
            + " exhausted="
            + exhausted
            + " lockWaitLines="
            + lines);
    return new PhaseCount(busy, deadlocks, lines, exhausted);
  }

  private static TrialCount runHarnessTrial(
      int yearBase, int trial, int nodes, int delayMs, int workMs, long[][][] jitter)
      throws Exception {
    String[][] targets = harnessTargets(yearBase, trial);
    AtomicReference<String> writerState = new AtomicReference<>("not-started");
    AtomicInteger busy = new AtomicInteger();
    AtomicInteger deadlocks = new AtomicInteger();
    AtomicInteger exhausted = new AtomicInteger();
    AtomicReference<Throwable> failure = new AtomicReference<>();
    Thread[] ddl = new Thread[nodes];
    for (int node = 0; node < nodes; node++) {
      long[][] nodeJitter = jitter[node];
      ddl[node] =
          new Thread(
              () -> {
                try {
                  runHarnessNode(targets, nodeJitter, busy, deadlocks, exhausted);
                } catch (Exception ex) {
                  failure.compareAndSet(null, ex);
                }
              },
              "harness-ddl-" + trial + "-" + node);
      ddl[node].start();
    }
    Thread bootstrap =
        new Thread(() -> runBootstrap(delayMs, workMs, writerState), "harness-bootstrap-" + trial);
    bootstrap.start();
    for (Thread node : ddl) {
      node.join(30_000);
    }
    bootstrap.join(30_000);
    if ("40P01".equals(writerState.get())) {
      deadlocks.incrementAndGet();
    }
    for (String[] target : targets) {
      dropPartition(target[1]);
    }
    if (failure.get() != null) {
      if (failure.get() instanceof Exception ex) {
        throw ex;
      }
      throw new IllegalStateException(failure.get());
    }
    return new TrialCount(busy.get(), deadlocks.get(), exhausted.get());
  }

  /** Two months, each for both partitioned tables. Columns: table, partition, start, end. */
  private static String[][] harnessTargets(int yearBase, int trial) {
    String[][] targets = new String[HARNESS_TARGETS][];
    int slot = 0;
    for (int offset = 0; offset < 2; offset++) {
      int index = trial * 2 + offset;
      int year = yearBase + index / 12;
      int month = index % 12 + 1;
      int endMonth = month == 12 ? 1 : month + 1;
      int endYear = month == 12 ? year + 1 : year;
      String suffix = String.format("%d_%02d", year, month);
      String start = String.format("%d-%02d-01 00:00:00+00", year, month);
      String end = String.format("%d-%02d-01 00:00:00+00", endYear, endMonth);
      targets[slot++] = new String[] {"ezkey_audit_log", "ezkey_audit_log_" + suffix, start, end};
      targets[slot++] =
          new String[] {"ezkey_auth_attempt", "ezkey_auth_attempt_" + suffix, start, end};
    }
    return targets;
  }

  /**
   * Lock order of the MFA bootstrap transaction: insert integration, insert enrollment, a short
   * pause of work, then update admin. {@code LOCK TABLE} takes the same {@code ROW EXCLUSIVE} mode
   * those statements take on the named tables.
   */
  private static void runBootstrap(int delayMs, int workMs, AtomicReference<String> writerState) {
    try {
      Thread.sleep(delayMs);
      try (Connection connection = connect()) {
        connection.setAutoCommit(false);
        try (Statement statement = connection.createStatement()) {
          statement.execute("LOCK TABLE ezkey_integration IN ROW EXCLUSIVE MODE");
          statement.execute("LOCK TABLE ezkey_enrollment IN ROW EXCLUSIVE MODE");
          Thread.sleep(workMs);
          statement.execute("LOCK TABLE ezkey_admin IN ROW EXCLUSIVE MODE");
        }
        connection.commit();
        writerState.set("ok");
      }
    } catch (Exception ex) {
      String state = sqlStateOf(ex);
      writerState.set(state.isEmpty() ? ex.getClass().getSimpleName() : state);
    }
  }

  private static void runHarnessNode(
      String[][] targets,
      long[][] jitter,
      AtomicInteger busy,
      AtomicInteger deadlocks,
      AtomicInteger exhausted)
      throws Exception {
    try (Connection connection = connect()) {
      for (int target = 0; target < targets.length; target++) {
        String[] spec = targets[target];
        boolean done = false;
        boolean deadlock = false;
        for (int attempt = 1; attempt <= HARNESS_ATTEMPTS; attempt++) {
          try {
            Boolean created = selectCreatePartition(connection, spec[0], spec[1], spec[2], spec[3]);
            if (created != null) {
              done = true;
              break;
            }
            busy.incrementAndGet();
          } catch (SQLException ex) {
            String state = sqlStateOf(ex);
            if ("40P01".equals(state)) {
              deadlocks.incrementAndGet();
              deadlock = true;
              break;
            }
            if (!"55P03".equals(state)) {
              throw ex;
            }
            busy.incrementAndGet();
          }
          if (attempt < HARNESS_ATTEMPTS) {
            long pause =
                PartitionSchedulerService.retryDelay(attempt, jitter[target][attempt - 1])
                    .toMillis();
            Thread.sleep(pause);
          }
        }
        if (!done && !deadlock) {
          exhausted.incrementAndGet();
        }
      }
    }
  }

  private static void dropPartition(String partition) throws SQLException {
    if (!partition.matches("ezkey_(audit_log|auth_attempt)_\\d{4}_\\d{2}")) {
      throw new IllegalArgumentException(partition);
    }
    try (Connection connection = connect();
        Statement statement = connection.createStatement()) {
      statement.execute("DROP TABLE IF EXISTS " + partition + " CASCADE");
    }
  }

  private static int countOf(String text, String needle) {
    int count = 0;
    int from = 0;
    while (from >= 0) {
      int found = text.indexOf(needle, from);
      if (found < 0) {
        return count;
      }
      count++;
      from = found + needle.length();
    }
    return count;
  }

  private static void closeQuietly(Connection connection) {
    if (connection == null) {
      return;
    }
    try {
      connection.close();
    } catch (SQLException ex) {
      // The caller is already failing or cleaning up a blocked session.
    }
  }

  private static Connection connect() throws SQLException {
    return DriverManager.getConnection(
        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
  }

  private record Outcome(
      String table,
      String partition,
      String conflict,
      boolean sawBarrier,
      String ddlState,
      String ddlMessage,
      List<String> writerStates,
      int sessionsDuringBackoff,
      int locksDuringBackoff,
      boolean partitionPresent,
      boolean auditLeavesPresent,
      boolean deadlock,
      String detail,
      String freshLogs) {

    String summary() {
      return "table="
          + table
          + " partition="
          + partition
          + " ddl="
          + ddlState
          + " writers="
          + writerStates
          + " barrier="
          + sawBarrier
          + " sessionsDuringBackoff="
          + sessionsDuringBackoff
          + " locksDuringBackoff="
          + locksDuringBackoff
          + " present="
          + partitionPresent
          + " deadlock="
          + deadlock
          + " message="
          + ddlMessage;
    }
  }

  private record PhaseCount(int busy, int deadlocks, int lockWaitLines, int exhausted) {}

  private record TrialCount(int busy, int deadlocks, int exhausted) {}
}
