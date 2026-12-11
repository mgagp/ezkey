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
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs Flyway up to V38 in a non-UTC session, so V4 creates local months, then applies V39 in UTC.
 *
 * <p>Empty misaligned months are rebuilt on their UTC month. A misaligned month with rows is kept
 * on its local bounds (rows are never moved) and the month after it starts where it ends. V4
 * creates the current and next month of the real clock, so the assertions read bounds rather than
 * fixed dates.
 *
 * @since 2026
 */
@Testcontainers(disabledWithoutDocker = true)
@DisplayName("V39 audits month partitions created under a non-UTC session (#1359)")
class PartitionBoundsUtcMigrationPostgresTest {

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
    createDatabase("ezkey_tz_west");
    migrate("ezkey_tz_west", "38", "America/Toronto");
    assertThat(bounds("ezkey_tz_west")).isNotEmpty().noneMatch(Bound::utcMonth);

    migrate("ezkey_tz_west", null, "UTC");

    List<Bound> bounds = bounds("ezkey_tz_west");
    assertThat(bounds).hasSize(4).allMatch(Bound::utcMonth);
    assertContiguousAndCoversNow(bounds);
    assertThat(bounds).filteredOn(b -> b.parent().equals("ezkey_audit_log")).hasSize(2);
    for (Bound bound : bounds) {
      if (bound.parent().equals("ezkey_audit_log")) {
        assertThat(childCount("ezkey_tz_west", bound.name())).as(bound.name()).isEqualTo(3);
      }
    }
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"America/Toronto", "Asia/Tokyo"})
  @DisplayName("a local month with rows is kept and the next month starts where it ends")
  void localMonthWithRows_isKeptAndNextMonthAbutsIt(String zone) throws SQLException {
    String database = zone.startsWith("America") ? "ezkey_tz_west_rows" : "ezkey_tz_east_rows";
    createDatabase(database);
    migrate(database, "38", zone);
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

    migrate(database, null, "UTC");

    // V39 is the migration under test. Later migrations (V40 replaces_enrollment_id, #1788)
    // may follow it, so the applied version is at least 39.
    assertThat(MigrationVersion.fromVersion(latestVersion(database)))
        .isGreaterThanOrEqualTo(MigrationVersion.fromVersion("39"));
    List<Bound> after = bounds(database);
    assertThat(after).contains(kept);
    assertThat(after)
        .filteredOn(b -> !b.equals(kept))
        .filteredOn(b -> b.parent().equals("ezkey_audit_log"))
        .first()
        .satisfies(next -> assertThat(next.from()).isEqualTo(kept.to()));
    assertContiguousAndCoversNow(after);
    assertThat(auditRows(database)).isEqualTo(1);
  }

  private static void assertContiguousAndCoversNow(List<Bound> bounds) {
    LocalDateTime month =
        LocalDateTime.now(ZoneOffset.UTC).withDayOfMonth(1).toLocalDate().atStartOfDay();
    for (String parent : List.of("ezkey_auth_attempt", "ezkey_audit_log")) {
      List<Bound> own = bounds.stream().filter(b -> b.parent().equals(parent)).toList();
      for (int i = 1; i < own.size(); i++) {
        assertThat(own.get(i).from()).as(own.get(i).name()).isEqualTo(own.get(i - 1).to());
      }
      // From now, not from the month start: before its install a database has no rows to keep.
      assertThat(own.get(0).from()).as(parent).isBeforeOrEqualTo(LocalDateTime.now(ZoneOffset.UTC));
      assertThat(own.get(own.size() - 1).to()).as(parent).isAfterOrEqualTo(month.plusMonths(2));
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
    if (!name.matches("ezkey_tz_(west|east)(_rows)?")) {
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
