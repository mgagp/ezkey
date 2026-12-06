/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: CreateMonthlyPartitionMigrationPostgresTest
 * Description: V33 replaces create_monthly_partition with an advisory lock and ATTACH PARTITION
 *              (#1656). Proves a clean migrate, an upgrade from V32, structure parity with a
 *              V4-style partition, and no 40P01 against a tenant-lock plus audit writer.
 */

package org.ezkey.database.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the Flyway migrations, including V33, on PostgreSQL. The concurrency proof calls the
 * migrated function. It does not execute {@code partition-scheduler-function.sql}.
 *
 * @since 2026
 */
@Testcontainers(disabledWithoutDocker = true)
@DisplayName("V33 create_monthly_partition ATTACH (#1656)")
class CreateMonthlyPartitionMigrationPostgresTest {

  private static final String CLEAN_DB = "ezkey_clean";

  private static final String UPGRADE_DB = "ezkey_upgrade";

  private static final int BARRIER_ITERATIONS = 3;

  /** How long the writer waits to see the DDL blocked on {@code ezkey_tenant}. */
  private static final long DDL_WAIT_TIMEOUT_SECONDS = 15;

  /**
   * Ungranted relation lock on {@code ezkey_tenant} held by the session that called {@code
   * create_monthly_partition}. The writer must not insert before this is true: an earlier insert
   * races the DDL and passes for both {@code PARTITION OF} and {@code ATTACH}.
   */
  private static final String DDL_WAITING_ON_TENANT =
      "SELECT 1 FROM pg_locks l"
          + " JOIN pg_class c ON c.oid = l.relation"
          + " JOIN pg_stat_activity a ON a.pid = l.pid"
          + " WHERE l.locktype = 'relation' AND NOT l.granted"
          + " AND c.relname = 'ezkey_tenant'"
          + " AND a.query LIKE '%create_monthly_partition%'";

  @Container
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:19-alpine")
          .withDatabaseName("ezkey_partition_fn")
          .withEnv("TZ", "UTC")
          .withCommand("postgres", "-c", "timezone=UTC", "-c", "log_lock_waits=on");

  @BeforeAll
  static void migrateCleanAndLeaveUpgradeAtV32() throws SQLException {
    createDatabase(CLEAN_DB);
    createDatabase(UPGRADE_DB);
    migrate(CLEAN_DB, "33");
    migrate(UPGRADE_DB, "32");
  }

  @Test
  @DisplayName("clean database: V33 applies and an attached partition matches a V4 partition")
  void cleanDatabase_attachedPartitionMatchesV4() throws Exception {
    assertThat(latestVersion(CLEAN_DB)).isEqualTo("33");
    assertMigratedFunction(CLEAN_DB);
    assertAttachedMatchesV4(CLEAN_DB, "2030-06");
  }

  @Test
  @DisplayName("upgraded database: V32 still has the V4 body, then V33 attaches like V4")
  void upgradedDatabase_v33ReplacesFunctionAndAttachedPartitionMatchesV4() throws Exception {
    assertThat(latestVersion(UPGRADE_DB)).isEqualTo("32");
    String before = functionSource(UPGRADE_DB);
    assertThat(before).contains("PARTITION OF");
    assertThat(before).doesNotContain("pg_advisory_xact_lock");
    assertThat(before).doesNotContain("ATTACH PARTITION");

    migrate(UPGRADE_DB, "33");

    assertThat(latestVersion(UPGRADE_DB)).isEqualTo("33");
    assertMigratedFunction(UPGRADE_DB);
    assertAttachedMatchesV4(UPGRADE_DB, "2030-08");
  }

  @Test
  @DisplayName("the test copy matches the migrated function body")
  void testCopy_matchesMigratedFunctionBody() throws IOException {
    String migration =
        readResource("db/migration/V33__partition_attach_without_writer_deadlock.sql");
    String copy = readResource("partition-scheduler-function.sql");
    String fromMigration = migration.substring(migration.indexOf("CREATE OR REPLACE FUNCTION"));
    fromMigration = fromMigration.substring(0, fromMigration.indexOf("\n$$;") + "\n$$;".length());
    String fromCopy = copy.substring(copy.indexOf("CREATE OR REPLACE FUNCTION")).trim();
    assertThat(fromCopy).isEqualTo(fromMigration.trim());
  }

  @RepeatedTest(value = BARRIER_ITERATIONS, name = "iteration {currentRepetition}")
  @DisplayName("migrated function vs a writer that holds ezkey_tenant and writes ezkey_audit_log")
  void migratedFunction_noDeadlockAgainstTenantLockAndAuditWriter(RepetitionInfo repetition)
      throws Exception {
    int month = repetition.getCurrentRepetition();
    String partition = String.format("ezkey_audit_log_2031_%02d", month);
    String start = String.format("2031-%02d-01 00:00:00+00", month);
    String end = String.format("2031-%02d-01 00:00:00+00", month + 1);

    CountDownLatch holdsTenant = new CountDownLatch(1);
    CountDownLatch startTogether = new CountDownLatch(1);
    AtomicReference<Throwable> writerFailure = new AtomicReference<>();
    AtomicReference<Throwable> ddlFailure = new AtomicReference<>();
    AtomicReference<Long> writerInsertMs = new AtomicReference<>();
    AtomicReference<Long> ddlMs = new AtomicReference<>();

    Thread writer =
        new Thread(
            () -> {
              try (Connection connection = connect(CLEAN_DB)) {
                connection.setAutoCommit(false);
                try (Statement statement = connection.createStatement()) {
                  statement.execute("LOCK TABLE ezkey_tenant IN SHARE ROW EXCLUSIVE MODE");
                  holdsTenant.countDown();
                  if (!startTogether.await(20, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("DDL did not start");
                  }
                  if (!awaitDdlWaitingOnTenant(statement)) {
                    throw new IllegalStateException(
                        "DDL never waited on ezkey_tenant within "
                            + DDL_WAIT_TIMEOUT_SECONDS
                            + "s");
                  }
                  long started = System.nanoTime();
                  statement.execute(
                      "INSERT INTO ezkey_audit_log"
                          + " (event_type, event_action, event_status, api_name, tenant_id,"
                          + " created_at) SELECT 'ADMIN_LOGIN', 'partition_barrier', 'SUCCESS',"
                          + " 'ADMIN_API', tenant_id, date_trunc('month', now()) + interval '1"
                          + " day' FROM ezkey_tenant ORDER BY tenant_id LIMIT 1");
                  writerInsertMs.set((System.nanoTime() - started) / 1_000_000L);
                }
                connection.commit();
              } catch (Exception ex) {
                writerFailure.set(ex);
                holdsTenant.countDown();
              }
            },
            "audit-writer-" + month);
    Thread ddl =
        new Thread(
            () -> {
              try (Connection connection = connect(CLEAN_DB)) {
                if (!holdsTenant.await(20, TimeUnit.SECONDS)) {
                  throw new IllegalStateException("writer did not lock ezkey_tenant");
                }
                startTogether.countDown();
                long started = System.nanoTime();
                selectCreatePartition(connection, "ezkey_audit_log", partition, start, end);
                ddlMs.set((System.nanoTime() - started) / 1_000_000L);
              } catch (Exception ex) {
                ddlFailure.set(ex);
                startTogether.countDown();
              }
            },
            "partition-ddl-" + month);

    writer.start();
    ddl.start();
    writer.join(20_000);
    ddl.join(20_000);

    assertThat(writer.isAlive()).isFalse();
    assertThat(ddl.isAlive()).isFalse();
    assertThat(sqlStateOf(writerFailure.get())).isNotEqualTo("40P01");
    assertThat(sqlStateOf(ddlFailure.get())).isNotEqualTo("40P01");
    assertThat(writerFailure.get()).isNull();
    assertThat(ddlFailure.get()).isNull();
    assertThat(postgres.getLogs()).doesNotContain("deadlock detected");
    assertThat(postgres.getLogs()).doesNotContain("40P01");
    assertThat(partitionPresent(CLEAN_DB, partition)).isTrue();
    assertThat(partitionPresent(CLEAN_DB, partition + "_admin")).isTrue();
    assertThat(partitionPresent(CLEAN_DB, partition + "_auth")).isTrue();
    assertThat(partitionPresent(CLEAN_DB, partition + "_integration")).isTrue();

    long insertMs = writerInsertMs.get() == null ? -1 : writerInsertMs.get();
    long createMs = ddlMs.get() == null ? -1 : ddlMs.get();
    System.out.println(
        "PARTITION-1656 iteration="
            + month
            + " writerInsertMs="
            + insertMs
            + " ddlMs="
            + createMs
            + " partition="
            + partition);
  }

  /**
   * Polls until the DDL session is blocked on {@code ezkey_tenant}, or the bound expires. Returning
   * false fails the test: a body that never queues on the tenant lock is not the scenario under
   * test.
   */
  private static boolean awaitDdlWaitingOnTenant(Statement statement) throws SQLException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(DDL_WAIT_TIMEOUT_SECONDS);
    while (System.nanoTime() < deadline) {
      try (ResultSet rs = statement.executeQuery(DDL_WAITING_ON_TENANT)) {
        if (rs.next()) {
          return true;
        }
      }
      try {
        Thread.sleep(20);
      } catch (InterruptedException ex) {
        Thread.currentThread().interrupt();
        return false;
      }
    }
    return false;
  }

  private static void assertMigratedFunction(String database) throws SQLException {
    String source = functionSource(database);
    assertThat(source).contains("pg_advisory_xact_lock");
    assertThat(source).contains("set_config('lock_timeout', '2s', true)");
    assertThat(source).contains("ATTACH PARTITION");
    assertThat(source).doesNotContain("PARTITION OF");
    int lockAt = source.indexOf("pg_advisory_xact_lock");
    int existsAt = source.indexOf("relname = p_partition_name");
    int attachAt = source.indexOf("ATTACH PARTITION");
    assertThat(lockAt).isLessThan(existsAt);
    assertThat(existsAt).isLessThan(attachAt);
  }

  private static void assertAttachedMatchesV4(String database, String yearMonth)
      throws SQLException {
    try (Connection connection = connect(database)) {
      String authReference = earliestPartition(connection, "ezkey_auth_attempt");
      String auditReference = earliestPartition(connection, "ezkey_audit_log");
      String authCreated = "ezkey_auth_attempt_" + yearMonth.replace("-", "_");
      String auditCreated = "ezkey_audit_log_" + yearMonth.replace("-", "_");
      String start = yearMonth + "-01 00:00:00+00";
      String end = nextMonth(yearMonth) + "-01 00:00:00+00";
      selectCreatePartition(connection, "ezkey_auth_attempt", authCreated, start, end);
      selectCreatePartition(connection, "ezkey_audit_log", auditCreated, start, end);
      insertAuditProbe(connection, "ADMIN_API", start, 1);
      insertAuditProbe(connection, "AUTH_API", start, 2);
      insertAuditProbe(connection, "INTEGRATION_API", start, 3);
      assertThat(signature(connection, authCreated))
          .isEqualTo(signature(connection, authReference));
      assertThat(signature(connection, auditCreated))
          .isEqualTo(signature(connection, auditReference));
    }
  }

  private static String nextMonth(String yearMonth) {
    String[] parts = yearMonth.split("-");
    int year = Integer.parseInt(parts[0]);
    int month = Integer.parseInt(parts[1]);
    if (month == 12) {
      return (year + 1) + "-01";
    }
    return String.format("%d-%02d", year, month + 1);
  }

  private static String earliestPartition(Connection connection, String parent)
      throws SQLException {
    try (PreparedStatement statement =
        connection.prepareStatement(
            "SELECT child.relname FROM pg_inherits i"
                + " JOIN pg_class parent ON parent.oid = i.inhparent"
                + " JOIN pg_class child ON child.oid = i.inhrelid"
                + " WHERE parent.relname = ? AND child.relname ~ ?"
                + " ORDER BY child.relname LIMIT 1")) {
      statement.setString(1, parent);
      statement.setString(2, "^" + parent + "_[0-9]{4}_[0-9]{2}$");
      try (ResultSet rs = statement.executeQuery()) {
        assertThat(rs.next()).as("V4-style partition of %s", parent).isTrue();
        return rs.getString(1);
      }
    }
  }

  /**
   * Catalog signature of a month partition and its leaves: kind, bounds shape, columns,
   * constraints, indexes. Names that embed the month are replaced so a V4 partition and an attached
   * one can be compared.
   */
  private static String signature(Connection connection, String partition) throws SQLException {
    List<String> lines = new ArrayList<>();
    try (PreparedStatement statement =
        connection.prepareStatement(
            "WITH RECURSIVE nodes AS ("
                + " SELECT c.oid, c.relname, c.relkind, 0 AS depth,"
                + " pg_get_expr(c.relpartbound, c.oid) AS bound"
                + " FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace"
                + " WHERE n.nspname = 'public' AND c.relname = ?"
                + " UNION ALL"
                + " SELECT child.oid, child.relname, child.relkind, nodes.depth + 1,"
                + " pg_get_expr(child.relpartbound, child.oid)"
                + " FROM nodes JOIN pg_inherits i ON i.inhparent = nodes.oid"
                + " JOIN pg_class child ON child.oid = i.inhrelid"
                + ") SELECT oid::bigint, relname, relkind, depth, bound FROM nodes")) {
      statement.setString(1, partition);
      try (ResultSet tree = statement.executeQuery()) {
        List<Node> nodes = new ArrayList<>();
        while (tree.next()) {
          nodes.add(
              new Node(
                  tree.getLong(1),
                  tree.getString(2),
                  tree.getString(3),
                  tree.getInt(4),
                  tree.getString(5)));
        }
        nodes.sort(
            Comparator.comparingInt((Node n) -> n.depth)
                .thenComparing(n -> normalizeBound(n.bound)));
        for (Node node : nodes) {
          String role = node.relname.replace(partition, "MONTH");
          lines.add(
              "rel "
                  + role
                  + " kind="
                  + node.relkind
                  + " bound="
                  + normalizeBound(node.bound)
                  + " strat="
                  + partStrat(connection, node.oid));
          lines.addAll(columnLines(connection, node.oid, partition, role));
          lines.addAll(constraintLines(connection, node.oid, partition));
          lines.addAll(indexLines(connection, node.oid, partition, role));
        }
      }
    }
    return String.join("\n", lines);
  }

  private static String partStrat(Connection connection, long oid) throws SQLException {
    try (PreparedStatement statement =
        connection.prepareStatement(
            "SELECT partstrat::text FROM pg_partitioned_table WHERE partrelid = ?")) {
      statement.setLong(1, oid);
      try (ResultSet rs = statement.executeQuery()) {
        if (!rs.next()) {
          return "-";
        }
        return rs.getString(1);
      }
    }
  }

  private static List<String> columnLines(
      Connection connection, long oid, String partition, String role) throws SQLException {
    List<String> lines = new ArrayList<>();
    try (PreparedStatement statement =
        connection.prepareStatement(
            "SELECT a.attname, format_type(a.atttypid, a.atttypmod), a.attnotnull,"
                + " a.attidentity, pg_get_expr(d.adbin, d.adrelid)"
                + " FROM pg_attribute a"
                + " LEFT JOIN pg_attrdef d ON d.adrelid = a.attrelid AND d.adnum = a.attnum"
                + " WHERE a.attrelid = ? AND a.attnum > 0 AND NOT a.attisdropped"
                + " ORDER BY a.attnum")) {
      statement.setLong(1, oid);
      try (ResultSet rs = statement.executeQuery()) {
        while (rs.next()) {
          String identity = rs.getString(4);
          String def = rs.getString(5);
          lines.add(
              "col "
                  + role
                  + " "
                  + rs.getString(1)
                  + "|"
                  + rs.getString(2)
                  + "|notnull="
                  + rs.getBoolean(3)
                  + "|identity="
                  + (identity == null || identity.isEmpty() ? "-" : identity)
                  + "|default="
                  + normalizeText(def, partition));
        }
      }
    }
    return lines;
  }

  private static List<String> constraintLines(Connection connection, long oid, String partition)
      throws SQLException {
    List<String> lines = new ArrayList<>();
    try (PreparedStatement statement =
        connection.prepareStatement(
            "SELECT contype::text, pg_get_constraintdef(oid)"
                + " FROM pg_constraint WHERE conrelid = ? ORDER BY 1, 2")) {
      statement.setLong(1, oid);
      try (ResultSet rs = statement.executeQuery()) {
        while (rs.next()) {
          lines.add("con " + rs.getString(1) + "|" + normalizeText(rs.getString(2), partition));
        }
      }
    }
    lines.sort(Comparator.naturalOrder());
    return lines;
  }

  private static List<String> indexLines(
      Connection connection, long oid, String partition, String role) throws SQLException {
    List<String> lines = new ArrayList<>();
    try (PreparedStatement statement =
        connection.prepareStatement(
            "SELECT pg_get_indexdef(indexrelid) FROM pg_index WHERE indrelid = ?")) {
      statement.setLong(1, oid);
      try (ResultSet rs = statement.executeQuery()) {
        while (rs.next()) {
          String def = normalizeText(rs.getString(1), partition);
          def = def.replace(role, "REL");
          def = def.replaceAll("INDEX\\s+\\S+\\s+ON", "INDEX ON");
          lines.add("idx " + def);
        }
      }
    }
    lines.sort(Comparator.naturalOrder());
    return lines;
  }

  private static String normalizeBound(String bound) {
    if (bound == null) {
      return "-";
    }
    return bound
        .replaceAll("(?is)FROM \\(.*?\\) TO \\(.*?\\)", "FROM (START) TO (END)")
        .replaceAll("\\s+", " ")
        .trim();
  }

  private static String normalizeText(String text, String partition) {
    if (text == null) {
      return "-";
    }
    return text.replace(partition, "MONTH").replaceAll("\\s+", " ").trim();
  }

  private static String functionSource(String database) throws SQLException {
    try (Connection connection = connect(database);
        Statement statement = connection.createStatement();
        ResultSet rs =
            statement.executeQuery(
                "SELECT prosrc FROM pg_proc WHERE proname = 'create_monthly_partition'")) {
      assertThat(rs.next()).isTrue();
      return rs.getString(1);
    }
  }

  private static String latestVersion(String database) throws SQLException {
    try (Connection connection = connect(database);
        Statement statement = connection.createStatement();
        ResultSet rs =
            statement.executeQuery(
                "SELECT version FROM flyway_schema_history WHERE success"
                    + " ORDER BY installed_rank DESC LIMIT 1")) {
      assertThat(rs.next()).isTrue();
      return rs.getString(1);
    }
  }

  private static boolean partitionPresent(String database, String name) throws SQLException {
    try (Connection connection = connect(database);
        PreparedStatement statement =
            connection.prepareStatement(
                "SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace"
                    + " WHERE n.nspname = 'public' AND c.relname = ?")) {
      statement.setString(1, name);
      try (ResultSet rs = statement.executeQuery()) {
        return rs.next();
      }
    }
  }

  /** Values are bound. Names and bounds never become part of the SQL text. */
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
        assertThat(rs.next()).isTrue();
      }
    }
  }

  private static void insertAuditProbe(
      Connection connection, String apiName, String start, int plusDays) throws SQLException {
    try (PreparedStatement statement =
        connection.prepareStatement(
            "INSERT INTO ezkey_audit_log (event_type, event_action, event_status, api_name,"
                + " created_at) VALUES ('ADMIN_LOGIN', 'partition_probe', 'SUCCESS', ?,"
                + " CAST(? AS timestamptz) + make_interval(days => ?))")) {
      statement.setString(1, apiName);
      statement.setString(2, start);
      statement.setInt(3, plusDays);
      statement.executeUpdate();
    }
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

  private static void createDatabase(String name) throws SQLException {
    String sql;
    if (CLEAN_DB.equals(name)) {
      sql = "CREATE DATABASE ezkey_clean";
    } else if (UPGRADE_DB.equals(name)) {
      sql = "CREATE DATABASE ezkey_upgrade";
    } else {
      throw new IllegalArgumentException("unexpected database name");
    }
    try (Connection connection = connect(postgres.getDatabaseName());
        Statement statement = connection.createStatement()) {
      statement.execute(sql);
    }
  }

  private static void migrate(String database, String target) {
    var configured =
        Flyway.configure()
            .dataSource(urlFor(database), postgres.getUsername(), postgres.getPassword())
            .locations("classpath:db/migration")
            .target(
                target == null ? MigrationVersion.LATEST : MigrationVersion.fromVersion(target));
    configured.load().migrate();
  }

  private static Connection connect(String database) throws SQLException {
    return DriverManager.getConnection(
        urlFor(database), postgres.getUsername(), postgres.getPassword());
  }

  private static String urlFor(String database) {
    return postgres.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/" + database + "$1");
  }

  private static String readResource(String path) throws IOException {
    try (InputStream in =
        CreateMonthlyPartitionMigrationPostgresTest.class
            .getClassLoader()
            .getResourceAsStream(path)) {
      assertThat(in).as(path).isNotNull();
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  private record Node(long oid, String relname, String relkind, int depth, String bound) {}
}
