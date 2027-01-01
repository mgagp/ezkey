/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: PartitionBoundsUtcMigrationPostgresTest
 * Description: V39 audits month partitions created under a non-UTC session (#1359).
 */

package org.ezkey.database.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs Flyway up to V38, installs month partitions that match a non-UTC V4 at a fixed instant, then
 * applies V39 in UTC.
 *
 * <p>Empty misaligned months are rebuilt on their UTC month. A misaligned month with rows is kept
 * on its local bounds (rows are never moved) and the month after it starts where it ends. V4 used
 * {@code CURRENT_TIMESTAMP} in the session zone; this class reconstructs that shape from a fixed
 * instant so the assertions do not depend on the wall clock. Cases include month boundaries where
 * UTC and a far-ahead or far-behind zone are in different months, including December to January.
 *
 * @since 2026
 */
@Testcontainers(disabledWithoutDocker = true)
@DisplayName("V39 audits month partitions created under a non-UTC session (#1359)")
class PartitionBoundsUtcMigrationPostgresTest {

  /**
   * Fixed "now" for empty west-of-UTC installs: UTC and America/Toronto are both in November 2026.
   */
  private static final Instant EMPTY_WEST_AS_OF = Instant.parse("2026-11-13T15:00:00Z");

  private static final String BOUNDS =
      "SELECT p.relname, c.relname,"
          + " (regexp_match(pg_get_expr(c.relpartbound, c.oid),"
          + " 'FROM \\(''([^'']+)''\\) TO'))[1]::timestamptz AT TIME ZONE 'UTC',"
          + " (regexp_match(pg_get_expr(c.relpartbound, c.oid),"
          + " 'TO \\(''([^'']+)''\\)'))[1]::timestamptz AT TIME ZONE 'UTC'"
          + " FROM pg_inherits i JOIN pg_class c ON c.oid = i.inhrelid"
          + " JOIN pg_class p ON p.oid = i.inhparent"
          + " WHERE p.relname IN ('ezkey_auth_attempt', 'ezkey_audit_log') ORDER BY 1, 3";

  @Container
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:19-alpine")
          .withDatabaseName("ezkey_partition_utc")
          .withEnv("TZ", "UTC")
          .withCommand("postgres", "-c", "timezone=UTC");

  @Test
  @DisplayName("empty months from a west-of-UTC V4 are rebuilt on UTC months")
  void emptyLocalMonths_areRebuiltOnUtcMonths() throws SQLException {
    String database = "ezkey_tz_west";
    String zone = "America/Toronto";
    createDatabase(database);
    migrate(database, "38", "UTC");
    replaceWithLocalMonths(database, zone, EMPTY_WEST_AS_OF);
    assertThat(bounds(database)).isNotEmpty().noneMatch(Bound::utcMonth);

    migrate(database, "39", "UTC");

    List<Bound> after = bounds(database);
    // V39 also ensures the wall-clock current and next UTC months, so when this fixed November
    // install is audited later the set can be larger than the two local months V4 created.
    assertThat(after).isNotEmpty().allMatch(Bound::utcMonth);
    assertContiguousAndCoversWallClockUtcHorizon(after);
    assertThat(after).filteredOn(b -> b.parent().equals("ezkey_audit_log")).isNotEmpty();
    for (Bound bound : after) {
      if (bound.parent().equals("ezkey_audit_log")) {
        assertThat(childCount(database, bound.name())).as(bound.name()).isEqualTo(3);
      }
    }
  }

  @ParameterizedTest(name = "{0} at {1}")
  @CsvSource({
    "America/Toronto, 2026-12-31T17:00:00Z, ezkey_tz_west_rows",
    "Asia/Tokyo, 2026-12-31T17:00:00Z, ezkey_tz_tokyo_rows",
    "Pacific/Kiritimati, 2026-12-31T17:00:00Z, ezkey_tz_kiritimati_rows",
    "Pacific/Pago_Pago, 2026-12-31T17:00:00Z, ezkey_tz_pago_rows",
    "Asia/Tokyo, 2027-01-01T10:00:00Z, ezkey_tz_tokyo_jan_rows",
    "Pacific/Pago_Pago, 2027-01-01T10:00:00Z, ezkey_tz_pago_jan_rows"
  })
  @DisplayName("a local month with rows is kept and the next month starts where it ends")
  void localMonthWithRows_isKeptAndNextMonthAbutsIt(String zone, Instant asOf, String database)
      throws SQLException {
    createDatabase(database);
    migrate(database, "38", "UTC");
    replaceWithLocalMonths(database, zone, asOf);
    Bound kept =
        bounds(database).stream()
            .filter(b -> b.parent().equals("ezkey_audit_log"))
            .findFirst()
            .orElseThrow();
    try (Connection connection = connect(database);
        PreparedStatement statement =
            connection.prepareStatement(
                "INSERT INTO ezkey_audit_log (event_type, event_action, event_status, api_name,"
                    + " created_at) VALUES ('ADMIN_LOGIN', 'partition_probe', 'SUCCESS',"
                    + " 'ADMIN_API', (CAST(? AS timestamp) AT TIME ZONE 'UTC') + INTERVAL '12"
                    + " hours')")) {
      statement.setObject(1, kept.from());
      statement.executeUpdate();
    }

    migrate(database, "39", "UTC");

    // V39 is the migration under test. Later migrations (V43 replaces_enrollment_id, #1788)
    // may follow it, so the applied version is at least 39.
    assertThat(MigrationVersion.fromVersion(latestVersion(database)))
        .isGreaterThanOrEqualTo(MigrationVersion.fromVersion("39"));
    List<Bound> after = bounds(database);
    assertThat(after).contains(kept);
    // Not .first(): when the local install is already in the next month while UTC is not, V39
    // also creates the current UTC month, which sorts before the kept partition.
    assertThat(after)
        .filteredOn(b -> b.parent().equals("ezkey_audit_log"))
        .filteredOn(b -> b.from().equals(kept.to()))
        .as("month after kept %s must start at kept.to", kept.name())
        .hasSize(1);
    assertContiguousAndCoversWallClockUtcHorizon(after);
    assertThat(auditRows(database)).isEqualTo(1);
  }

  /**
   * Drops the UTC months V4 created under a UTC session and installs the two local months V4 would
   * have created at {@code asOf} in {@code zone}.
   */
  private static void replaceWithLocalMonths(String database, String zone, Instant asOf)
      throws SQLException {
    ZoneId zoneId = ZoneId.of(zone);
    ZonedDateTime local = asOf.atZone(zoneId);
    LocalDate currentMonth = local.toLocalDate().withDayOfMonth(1);
    LocalDate nextMonth = currentMonth.plusMonths(1);
    try (Connection connection = connect(database)) {
      installLocalMonthHelpers(connection);
      dropMonthPartitions(connection);
      createLocalMonth(connection, "ezkey_auth_attempt", currentMonth, zoneId, false);
      createLocalMonth(connection, "ezkey_auth_attempt", nextMonth, zoneId, false);
      createLocalMonth(connection, "ezkey_audit_log", currentMonth, zoneId, true);
      createLocalMonth(connection, "ezkey_audit_log", nextMonth, zoneId, true);
    }
  }

  /**
   * Session helpers so CREATE/DROP identifiers and bounds are bound parameters. Java never
   * concatenates those values into SQL (CodeQL {@code java/sql-injection}).
   */
  private static void installLocalMonthHelpers(Connection connection) throws SQLException {
    try (Statement statement = connection.createStatement()) {
      statement.execute(
          "CREATE OR REPLACE FUNCTION pg_temp.ezkey_drop_month_partition(p_name text)"
              + " RETURNS void LANGUAGE plpgsql AS $fn$"
              + " BEGIN"
              + " IF p_name !~ '^ezkey_(auth_attempt|audit_log)_[0-9]{4}_[0-9]{2}$' THEN"
              + " RAISE EXCEPTION 'unexpected partition name';"
              + " END IF;"
              + " EXECUTE format('DROP TABLE IF EXISTS %I CASCADE', p_name);"
              + " END $fn$");
      statement.execute(
          "CREATE OR REPLACE FUNCTION pg_temp.ezkey_create_local_month("
              + " p_parent text, p_name text, p_from timestamptz, p_to timestamptz,"
              + " p_audit boolean) RETURNS void LANGUAGE plpgsql AS $fn$"
              + " BEGIN"
              + " IF p_parent NOT IN ('ezkey_auth_attempt', 'ezkey_audit_log') THEN"
              + " RAISE EXCEPTION 'unexpected parent';"
              + " END IF;"
              + " IF p_name !~ '^ezkey_(auth_attempt|audit_log)_[0-9]{4}_[0-9]{2}$' THEN"
              + " RAISE EXCEPTION 'unexpected partition name';"
              + " END IF;"
              + " IF p_audit THEN"
              + " EXECUTE format("
              + " 'CREATE TABLE %I PARTITION OF %I FOR VALUES FROM (%L) TO (%L)"
              + " PARTITION BY LIST (api_name)', p_name, p_parent, p_from, p_to);"
              + " EXECUTE format("
              + " 'CREATE TABLE %I PARTITION OF %I FOR VALUES IN (%L)',"
              + " p_name || '_admin', p_name, 'ADMIN_API');"
              + " EXECUTE format("
              + " 'CREATE TABLE %I PARTITION OF %I FOR VALUES IN (%L)',"
              + " p_name || '_auth', p_name, 'AUTH_API');"
              + " EXECUTE format("
              + " 'CREATE TABLE %I PARTITION OF %I FOR VALUES IN (%L)',"
              + " p_name || '_integration', p_name, 'INTEGRATION_API');"
              + " ELSE"
              + " EXECUTE format("
              + " 'CREATE TABLE %I PARTITION OF %I FOR VALUES FROM (%L) TO (%L)',"
              + " p_name, p_parent, p_from, p_to);"
              + " END IF;"
              + " END $fn$");
    }
  }

  private static void dropMonthPartitions(Connection connection) throws SQLException {
    try (Statement statement = connection.createStatement();
        ResultSet rs =
            statement.executeQuery(
                "SELECT c.relname FROM pg_inherits i JOIN pg_class c ON c.oid = i.inhrelid"
                    + " JOIN pg_class p ON p.oid = i.inhparent"
                    + " WHERE p.relname IN ('ezkey_auth_attempt', 'ezkey_audit_log')"
                    + " AND c.relname ~ '^ezkey_(auth_attempt|audit_log)_\\d{4}_\\d{2}$'"
                    + " ORDER BY c.relname")) {
      List<String> names = new ArrayList<>();
      while (rs.next()) {
        names.add(rs.getString(1));
      }
      try (PreparedStatement drop =
          connection.prepareStatement("SELECT pg_temp.ezkey_drop_month_partition(?)")) {
        for (String name : names) {
          drop.setString(1, name);
          drop.execute();
        }
      }
    }
  }

  private static void createLocalMonth(
      Connection connection, String parent, LocalDate month, ZoneId zoneId, boolean audit)
      throws SQLException {
    String name = parent + "_" + String.format("%04d_%02d", month.getYear(), month.getMonthValue());
    OffsetDateTime from = month.atStartOfDay(zoneId).toOffsetDateTime();
    OffsetDateTime to = month.plusMonths(1).atStartOfDay(zoneId).toOffsetDateTime();
    try (PreparedStatement create =
        connection.prepareStatement("SELECT pg_temp.ezkey_create_local_month(?, ?, ?, ?, ?)")) {
      create.setString(1, parent);
      create.setString(2, name);
      create.setObject(3, from);
      create.setObject(4, to);
      create.setBoolean(5, audit);
      create.execute();
    }
  }

  /**
   * Contiguous coverage of the UTC months V39 ensures from PostgreSQL {@code now()} (wall clock at
   * migrate time). Local-month shapes under test are fixed by {@code asOf}; the ensure set is not.
   */
  private static void assertContiguousAndCoversWallClockUtcHorizon(List<Bound> bounds) {
    Clock utc = Clock.systemUTC();
    LocalDateTime utcMonth = LocalDate.now(utc).withDayOfMonth(1).atStartOfDay();
    LocalDateTime nowUtc = LocalDateTime.now(utc);
    for (String parent : List.of("ezkey_auth_attempt", "ezkey_audit_log")) {
      List<Bound> own = bounds.stream().filter(b -> b.parent().equals(parent)).toList();
      assertThat(own).as(parent).isNotEmpty();
      for (int i = 1; i < own.size(); i++) {
        assertThat(own.get(i).from()).as(own.get(i).name()).isEqualTo(own.get(i - 1).to());
      }
      // From now, not from the month start: before its install a database has no rows to keep.
      assertThat(own.get(0).from()).as(parent).isBeforeOrEqualTo(nowUtc);
      assertThat(own.get(own.size() - 1).to()).as(parent).isAfterOrEqualTo(utcMonth.plusMonths(2));
    }
  }

  private static int auditRows(String database) throws SQLException {
    try (Connection connection = connect(database);
        Statement statement = connection.createStatement();
        ResultSet rs = statement.executeQuery("SELECT count(*) FROM ezkey_audit_log")) {
      assertThat(rs.next()).isTrue();
      return rs.getInt(1);
    }
  }

  private static List<Bound> bounds(String database) throws SQLException {
    List<Bound> bounds = new ArrayList<>();
    try (Connection connection = connect(database);
        Statement statement = connection.createStatement();
        ResultSet rs = statement.executeQuery(BOUNDS)) {
      while (rs.next()) {
        bounds.add(
            new Bound(
                rs.getString(1),
                rs.getString(2),
                rs.getObject(3, LocalDateTime.class),
                rs.getObject(4, LocalDateTime.class)));
      }
    }
    return bounds;
  }

  private static int childCount(String database, String parent) throws SQLException {
    try (Connection connection = connect(database);
        PreparedStatement statement =
            connection.prepareStatement(
                "SELECT count(*) FROM pg_inherits WHERE inhparent = ?::regclass")) {
      statement.setString(1, parent);
      try (ResultSet rs = statement.executeQuery()) {
        assertThat(rs.next()).isTrue();
        return rs.getInt(1);
      }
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

  private static void createDatabase(String name) throws SQLException {
    if (!name.matches("ezkey_tz_[a-z0-9_]+")) {
      throw new IllegalArgumentException("unexpected database name");
    }
    try (Connection connection = connect(postgres.getDatabaseName());
        Statement statement = connection.createStatement()) {
      statement.execute("CREATE DATABASE " + name);
    }
  }

  /** Flyway in the given session zone, as an ezkey-migration JVM started with that TZ. */
  private static void migrate(String database, String target, String zone) {
    Flyway.configure()
        .dataSource(urlFor(database), postgres.getUsername(), postgres.getPassword())
        .locations("classpath:db/migration")
        .initSql(setTimeZone(zone))
        .target(target == null ? MigrationVersion.LATEST : MigrationVersion.fromVersion(target))
        .load()
        .migrate();
  }

  /** Flyway's init SQL takes no parameters, so only these literal statements are used. */
  private static String setTimeZone(String zone) {
    return switch (zone) {
      case "UTC" -> "SET TIME ZONE 'UTC'";
      case "America/Toronto" -> "SET TIME ZONE 'America/Toronto'";
      case "Asia/Tokyo" -> "SET TIME ZONE 'Asia/Tokyo'";
      case "Pacific/Kiritimati" -> "SET TIME ZONE 'Pacific/Kiritimati'";
      case "Pacific/Pago_Pago" -> "SET TIME ZONE 'Pacific/Pago_Pago'";
      default -> throw new IllegalArgumentException("unexpected zone");
    };
  }

  private static Connection connect(String database) throws SQLException {
    return DriverManager.getConnection(
        urlFor(database), postgres.getUsername(), postgres.getPassword());
  }

  private static String urlFor(String database) {
    return postgres.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/" + database + "$1");
  }

  /**
   * One month partition with its bounds at UTC.
   *
   * @param parent partitioned table
   * @param name month partition
   * @param from lower bound at UTC
   * @param to upper bound at UTC
   */
  private record Bound(String parent, String name, LocalDateTime from, LocalDateTime to) {

    boolean utcMonth() {
      String suffix = name.substring(name.length() - 7);
      LocalDateTime month =
          LocalDateTime.of(
              Integer.parseInt(suffix.substring(0, 4)),
              Integer.parseInt(suffix.substring(5)),
              1,
              0,
              0);
      return from.equals(month) && to.equals(month.plusMonths(1));
    }
  }
}
