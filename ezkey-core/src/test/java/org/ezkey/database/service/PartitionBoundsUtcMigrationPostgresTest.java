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
import static org.assertj.core.api.Assertions.catchThrowable;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs Flyway up to V38 in a non-UTC session, so V4 creates local months, then applies V39 in UTC.
 *
 * <p>Empty misaligned months are rebuilt on their UTC month. A misaligned month with rows stops the
 * migration and names the partition: rows are not moved silently. V4 creates the current and next
 * month of the real clock, so the assertions read bounds rather than fixed dates.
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
    assertThat(bounds).filteredOn(b -> b.parent().equals("ezkey_audit_log")).hasSize(2);
    for (Bound bound : bounds) {
      if (bound.parent().equals("ezkey_audit_log")) {
        assertThat(childCount("ezkey_tz_west", bound.name())).as(bound.name()).isEqualTo(3);
      }
    }
  }

  @Test
  @DisplayName("a month with rows created east of UTC stops the migration and names it")
  void localMonthWithRows_stopsMigration() throws SQLException {
    createDatabase("ezkey_tz_east");
    migrate("ezkey_tz_east", "38", "Asia/Tokyo");
    String month = bounds("ezkey_tz_east").get(0).name();
    try (Connection connection = connect("ezkey_tz_east");
        Statement statement = connection.createStatement()) {
      // Midday of the first day of the month in the partition: inside the local bounds.
      statement.execute(
          "INSERT INTO ezkey_audit_log (event_type, event_action, event_status, api_name,"
              + " created_at) VALUES ('ADMIN_LOGIN', 'partition_probe', 'SUCCESS', 'ADMIN_API',"
              + " date_trunc('month', CURRENT_TIMESTAMP AT TIME ZONE 'Asia/Tokyo')"
              + " AT TIME ZONE 'Asia/Tokyo' + INTERVAL '12 hours')");
    }

    Throwable error = catchThrowable(() -> migrate("ezkey_tz_east", null, "UTC"));

    assertThat(error).isNotNull();
    assertThat(rootMessage(error)).contains(month).contains("not aligned on UTC months");
    assertThat(latestVersion("ezkey_tz_east")).isEqualTo("38");
  }

  private static String rootMessage(Throwable error) {
    StringBuilder text = new StringBuilder();
    Throwable current = error;
    while (current != null) {
      text.append(current.getMessage()).append('\n');
      current = current.getCause() == current ? null : current.getCause();
    }
    return text.toString();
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
    if (!name.matches("ezkey_tz_(west|east)")) {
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
