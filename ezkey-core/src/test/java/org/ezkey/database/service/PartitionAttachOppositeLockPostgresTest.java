/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: PartitionAttachOppositeLockPostgresTest
 * Description: ATTACH PARTITION locks referenced tables one at a time. MFA bootstrap holds
 *              enrollment (and integration) and then updates admin, the opposite order.
 *              lock_timeout must fire as 55P03 before deadlock_timeout raises 40P01 (#1656).
 */

package org.ezkey.database.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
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
 * migrated function must lose that wait as {@code 55P03} ({@code lock_timeout} under {@code
 * deadlock_timeout}), release every lock, and a later call that holds nothing during the pause must
 * create the partition.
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

  private static final Pattern LOCK_TIMEOUT_SETTING =
      Pattern.compile("set_config\\('lock_timeout', '([^']+)', true\\)");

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

  @BeforeAll
  static void migrateLatest() {
    Flyway.configure()
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .locations("classpath:db/migration")
        .load()
        .migrate();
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
      long lockMs = intervalToMillis(lockTimeoutLiteral(functionSource(connection)));
      assertThat(lockMs).isEqualTo(PartitionSchedulerService.LOCK_TIMEOUT.toMillis());
      assertThat(lockMs).isLessThan(deadlockMs);
      assertThat(PartitionSchedulerService.LOCK_TIMEOUT)
          .isLessThan(PartitionSchedulerService.DEADLOCK_TIMEOUT);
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
    assertThat(outcome.ddlState()).isEqualTo("55P03");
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
    AtomicReference<Connection> ddlConnection = new AtomicReference<>();
    AtomicReference<String> ddlState = new AtomicReference<>("not-started");
    AtomicReference<String> ddlMessage = new AtomicReference<>("");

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
                runDdl(
                    table,
                    partition,
                    start,
                    end,
                    holdingBootstrapLocks,
                    ddlConnection,
                    ddlState,
                    ddlMessage),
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
      ddlThread.join(15_000);
      if (ddlThread.isAlive()) {
        closeQuietly(ddlConnection.get());
        ddlThread.join(5_000);
      }
      for (Thread writer : writerThreads) {
        writer.join(15_000);
      }
    } finally {
      takeConflict.countDown();
      for (Connection connection : writerConnections) {
        closeQuietly(connection);
      }
      closeQuietly(ddlConnection.get());
    }

    int sessionsDuringBackoff = 0;
    int locksDuringBackoff = 0;
    boolean partitionPresent = false;
    boolean leavesPresent = false;
    boolean deadlock = "40P01".equals(ddlState.get()) || writerStates.contains("40P01");
    if ("55P03".equals(ddlState.get())) {
      try (Connection probe = connect()) {
        sessionsDuringBackoff = countDdlSessions(probe);
        locksDuringBackoff = countDdlLocks(probe);
      }
      // Same pause the scheduler uses after the first 55P03, with the connection already closed.
      Thread.sleep(PartitionSchedulerService.retryDelay(1, 0).toMillis());
      try (Connection retry = connect()) {
        selectCreatePartition(retry, table, partition, start, end);
      }
    }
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
        sessionsDuringBackoff,
        locksDuringBackoff,
        partitionPresent,
        leavesPresent,
        deadlock,
        detail);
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

  private static void runDdl(
      String table,
      String partition,
      String start,
      String end,
      CountDownLatch holdingBootstrapLocks,
      AtomicReference<Connection> ddlConnection,
      AtomicReference<String> ddlState,
      AtomicReference<String> ddlMessage) {
    try (Connection connection = connect()) {
      ddlConnection.set(connection);
      if (!holdingBootstrapLocks.await(BARRIER_WAIT_SECONDS, TimeUnit.SECONDS)) {
        throw new IllegalStateException("bootstrap locks were not held");
      }
      selectCreatePartition(connection, table, partition, start, end);
      ddlState.set("ok");
    } catch (Exception ex) {
      ddlState.set(sqlStateOf(ex).isEmpty() ? ex.getClass().getSimpleName() : sqlStateOf(ex));
      ddlMessage.set(ex.getMessage() == null ? "" : ex.getMessage());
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

  private static int countDdlSessions(Connection connection) throws SQLException {
    try (Statement statement = connection.createStatement();
        ResultSet rs =
            statement.executeQuery(
                "SELECT count(*) FROM pg_stat_activity"
                    + " WHERE pid <> pg_backend_pid()"
                    + " AND query LIKE '%create_monthly_partition%'")) {
      rs.next();
      return rs.getInt(1);
    }
  }

  private static int countDdlLocks(Connection connection) throws SQLException {
    try (Statement statement = connection.createStatement();
        ResultSet rs =
            statement.executeQuery(
                "SELECT count(*) FROM pg_locks l"
                    + " JOIN pg_stat_activity a ON a.pid = l.pid"
                    + " WHERE a.pid <> pg_backend_pid()"
                    + " AND a.query LIKE '%create_monthly_partition%'")) {
      rs.next();
      return rs.getInt(1);
    }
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

  private static void selectCreatePartition(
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

  private static String lockTimeoutLiteral(String source) {
    Matcher matcher = LOCK_TIMEOUT_SETTING.matcher(source);
    assertThat(matcher.find()).as("lock_timeout set_config in %s", source).isTrue();
    return matcher.group(1);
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
      String detail) {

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
}
