/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: EnrollmentReplacesUpgradePostgresTest
 * Description: V43 applies on a database that already has main's V42 (#1788).
 */

package org.ezkey.enrollment.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * A database migrated by main is already at V42. Flyway with out-of-order off ignores a script
 * numbered below that, so {@code replaces_enrollment_id} must be a later version (#1788).
 *
 * <p>{@link #MAIN_TIP} is origin/main's latest migration when this test was added (V42, #1791).
 *
 * @since 2026
 */
@Testcontainers(disabledWithoutDocker = true)
@DisplayName("V43 follows a database already at main's V42 (#1788)")
class EnrollmentReplacesUpgradePostgresTest {

  /** Latest migration on origin/main (V42 heavy-action lease, #1791). */
  private static final String MAIN_TIP = "42";

  @Container
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:19-alpine")
          .withDatabaseName("ezkey_reenroll_upgrade")
          .withEnv("TZ", "UTC")
          .withCommand("postgres", "-c", "timezone=UTC");

  @Test
  @DisplayName("the column is absent at V42 and present after the next migrate")
  void columnAppearsWhenThePrMigrationFollowsMainsTip() throws Exception {
    migrate(MAIN_TIP);

    assertThat(latestVersion()).isEqualTo(MAIN_TIP);
    assertThat(replacesColumnCount()).isZero();

    migrate(null);

    assertThat(MigrationVersion.fromVersion(latestVersion()))
        .isGreaterThanOrEqualTo(MigrationVersion.fromVersion("43"));
    assertThat(replacesColumnCount()).isEqualTo(1);
  }

  private static void migrate(String target) {
    Flyway.configure()
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .locations("classpath:db/migration")
        .outOfOrder(false)
        .target(target == null ? MigrationVersion.LATEST : MigrationVersion.fromVersion(target))
        .load()
        .migrate();
  }

  private static String latestVersion() throws SQLException {
    return queryString(
        "SELECT version FROM flyway_schema_history WHERE success"
            + " ORDER BY installed_rank DESC LIMIT 1");
  }

  private static int replacesColumnCount() throws SQLException {
    return queryInt(
        "SELECT COUNT(*) FROM information_schema.columns"
            + " WHERE table_name = 'ezkey_enrollment'"
            + " AND column_name = 'replaces_enrollment_id'");
  }

  private static Connection connect() throws SQLException {
    return DriverManager.getConnection(
        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
  }

  private static int queryInt(String sql) throws SQLException {
    try (Connection connection = connect();
        Statement statement = connection.createStatement();
        ResultSet result = statement.executeQuery(sql)) {
      assertThat(result.next()).isTrue();
      return result.getInt(1);
    }
  }

  private static String queryString(String sql) throws SQLException {
    try (Connection connection = connect();
        Statement statement = connection.createStatement();
        ResultSet result = statement.executeQuery(sql)) {
      assertThat(result.next()).isTrue();
      return result.getString(1);
    }
  }
}
