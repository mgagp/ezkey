/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: PartitionBoundsTimeZonePostgresTest
 * Description: Partition bounds are UTC months whatever the JDBC session time zone (#1359).
 */

package org.ezkey.database.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.TimeZone;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the scheduler under a non-UTC JDBC session and checks that the months it creates abut the
 * UTC month the schema already has (#1359).
 *
 * <p>The schema holds {@code 2026_11} with UTC bounds, as Flyway V4 creates it in a UTC session.
 * The clock is fixed to 2026-11-13 UTC. Unlike {@link PartitionSchedulerPostgresTest}, this class
 * does not pin {@code hibernate.jdbc.time_zone} or the session zone to UTC: production pins
 * neither. Each case moves the JVM default zone and the session zone together (one pooled
 * connection), which is what a JVM started under that {@code TZ} gets.
 *
 * <p>West of UTC, zone-less bounds left a gap at the start of each month: inserts there failed.
 * East of UTC, they overlapped the previous month and PostgreSQL refused the partition.
 *
 * @since 2026
 */
@SpringBootTest(classes = PartitionSchedulerPostgresTest.TestConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
@DisplayName("Partition bounds are UTC months whatever the session time zone (#1359)")
class PartitionBoundsTimeZonePostgresTest {

  private static final String FUNCTION =
      "create_monthly_partition(TEXT, TEXT, TIMESTAMPTZ, TIMESTAMPTZ)";

  /** Lower and upper bound of each month partition, read back as UTC instants. */
  private static final String BOUNDS =
      "SELECT c.relname,"
          + " (regexp_match(pg_get_expr(c.relpartbound, c.oid),"
          + " 'FROM \\(''([^'']+)''\\) TO'))[1]::timestamptz AT TIME ZONE 'UTC',"
          + " (regexp_match(pg_get_expr(c.relpartbound, c.oid),"
          + " 'TO \\(''([^'']+)''\\)'))[1]::timestamptz AT TIME ZONE 'UTC'"
          + " FROM pg_inherits i JOIN pg_class c ON c.oid = i.inhrelid"
          + " WHERE i.inhparent = ?::regclass ORDER BY 2";

  @Container @ServiceConnection
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:19-alpine").withDatabaseName("ezkey_partition_tz");

  @DynamicPropertySource
  static void datasourceProps(DynamicPropertyRegistry registry) {
    registry.add("spring.jpa.hibernate.ddl-auto", () -> "none");
    registry.add("spring.flyway.enabled", () -> "false");
    registry.add("spring.sql.init.mode", () -> "always");
    registry.add(
        "spring.sql.init.schema-locations", () -> "classpath:partition-scheduler-pg-schema.sql");
    registry.add("spring.datasource.hikari.maximum-pool-size", () -> "1");
    registry.add("spring.datasource.hikari.minimum-idle", () -> "1");
  }

  private final PartitionSchedulerService scheduler;
  private final JdbcTemplate jdbc;

  private final TimeZone jvmZone = TimeZone.getDefault();

  @Autowired
  PartitionBoundsTimeZonePostgresTest(PartitionSchedulerService scheduler, JdbcTemplate jdbc) {
    this.scheduler = scheduler;
    this.jdbc = jdbc;
  }

  @BeforeEach
  void resetHorizon() throws IOException {
    jdbc.execute("SET TIME ZONE 'UTC'");
    List<String> names =
        jdbc.queryForList(
            "SELECT relname FROM pg_class"
                + " WHERE relname ~ '^ezkey_(auth_attempt|audit_log)_[0-9]{4}_[0-9]{2}$'"
                + " AND relname NOT IN ('ezkey_auth_attempt_2026_11', 'ezkey_audit_log_2026_11')",
            String.class);
    for (String name : names) {
      if (name.matches("ezkey_(auth_attempt|audit_log)_\\d{4}_\\d{2}")) {
        jdbc.execute("DROP TABLE IF EXISTS " + name + " CASCADE");
      }
    }
    jdbc.execute("DROP FUNCTION IF EXISTS " + FUNCTION);
    jdbc.execute(functionSql());
    jdbc.update(
        "UPDATE ezkey_scheduled_job_last_run SET last_status = 'NEVER_RUN',"
            + " last_run_scope = NULL, last_error_summary = NULL"
            + " WHERE job_key = 'PARTITION_CREATION'");
    jdbc.execute("DELETE FROM ezkey_alert");
  }

  @AfterEach
  void backToUtc() {
    TimeZone.setDefault(jvmZone);
    jdbc.execute("SET TIME ZONE 'UTC'");
  }

  /**
   * Moves the JVM default zone and the open session to {@code zone}, as an Admin API started with
   * that {@code TZ} would have them: PgJDBC sends the JVM zone as the session {@code TimeZone} at
   * connect, and the driver formats zone-less values with it.
   */
  private void runIn(String zone) {
    TimeZone.setDefault(TimeZone.getTimeZone(zone));
    // Bound, not concatenated: is_local false keeps the zone on the session, like SET TIME ZONE.
    jdbc.queryForObject("SELECT set_config('TimeZone', ?, false)", String.class, zone);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"America/Toronto", "Asia/Tokyo"})
  @DisplayName("the horizon abuts the UTC month with no gap and no overlap")
  void horizonAbutsUtcMonth(String zone) {
    runIn(zone);

    scheduler.createNextMonthPartitions();

    assertThat(jobStatus()).isEqualTo("SUCCESS");
    for (String parent : List.of("ezkey_auth_attempt", "ezkey_audit_log")) {
      List<Bound> bounds = bounds(parent);
      assertThat(bounds).extracting(Bound::name).hasSize(4);
      for (int i = 0; i < bounds.size(); i++) {
        Bound bound = bounds.get(i);
        OffsetDateTime expected = OffsetDateTime.of(2026, 11, 1, 0, 0, 0, 0, ZoneOffset.UTC);
        expected = expected.plusMonths(i);
        assertThat(bound.from()).as(bound.name()).isEqualTo(expected.toLocalDateTime());
        assertThat(bound.to()).as(bound.name()).isEqualTo(expected.plusMonths(1).toLocalDateTime());
      }
    }
    // The first hours of December UTC: the gap under a west-of-UTC session.
    insertAuth("2026-12-01 00:30:00+00");
    insertAudit("2026-12-01 00:30:00+00");
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"America/Toronto", "Asia/Tokyo"})
  @DisplayName("the function refuses bounds that are not a UTC month (22023)")
  void functionRefusesNonUtcMonth(String zone) {
    runIn(zone);

    // Local midnight in a non-UTC session: the instant zone-less bounds used to produce.
    assertThat(sqlStateOf("ezkey_auth_attempt_2026_12", "2026-12-01 00:00:00", "2027-01-01"))
        .isEqualTo("22023");
    // A UTC month start, but two months wide.
    assertThat(
            sqlStateOf(
                "ezkey_auth_attempt_2026_12", "2026-12-01 00:00:00+00", "2027-02-01 00:00:00+00"))
        .isEqualTo("22023");
    // Bounds of December under the January name.
    assertThat(
            sqlStateOf(
                "ezkey_auth_attempt_2027_01", "2026-12-01 00:00:00+00", "2027-01-01 00:00:00+00"))
        .isEqualTo("22023");
    assertThat(partitionCount()).isZero();
  }

  private String sqlStateOf(String partition, String start, String end) {
    Throwable error =
        org.assertj.core.api.Assertions.catchThrowable(() ->
            jdbc.queryForObject(
                "SELECT create_monthly_partition('ezkey_auth_attempt', ?,"
                    + " CAST(? AS timestamptz), CAST(? AS timestamptz))",
                Boolean.class,
                partition,
                start,
                end));
    assertThat(error).isInstanceOf(DataAccessException.class);
    Throwable current = error;
    while (current != null) {
      if (current instanceof SQLException sql && sql.getSQLState() != null) {
        return sql.getSQLState();
      }
      current = current.getCause();
    }
    return "";
  }

  private int partitionCount() {
    Integer count =
        jdbc.queryForObject(
            "SELECT count(*) FROM pg_class WHERE relname ~"
                + " '^ezkey_auth_attempt_202(6_12|7_0[12])$'",
            Integer.class);
    return count == null ? 0 : count;
  }

  private List<Bound> bounds(String parent) {
    return jdbc.query(
        BOUNDS,
        (rs, row) ->
            new Bound(
                rs.getString(1),
                rs.getObject(2, LocalDateTime.class),
                rs.getObject(3, LocalDateTime.class)),
        parent);
  }

  private String jobStatus() {
    return jdbc.queryForObject(
        "SELECT last_status FROM ezkey_scheduled_job_last_run"
            + " WHERE job_key = 'PARTITION_CREATION'",
        String.class);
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
            + " VALUES ('PROBE', 'AUTH_API', ?::timestamptz)",
        createdAt);
  }

  private static String functionSql() throws IOException {
    try (InputStream in =
        PartitionBoundsTimeZonePostgresTest.class.getResourceAsStream(
            "/partition-scheduler-function.sql")) {
      if (in == null) {
        throw new IllegalStateException("missing partition-scheduler-function.sql");
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  /**
   * One month partition with its bounds at UTC.
   *
   * @param name month partition
   * @param from lower bound at UTC
   * @param to upper bound at UTC
   */
  private record Bound(String name, LocalDateTime from, LocalDateTime to) {}
}
