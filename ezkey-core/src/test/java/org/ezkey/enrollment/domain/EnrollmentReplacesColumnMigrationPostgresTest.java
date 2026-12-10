/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: EnrollmentReplacesColumnMigrationPostgresTest
 * Description: V40 adds replaces_enrollment_id without rewriting existing rows (#1788).
 */

package org.ezkey.enrollment.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Applies the real V40 script to a previous-shaped {@code ezkey_enrollment} (#1788, T13, T14, T18).
 *
 * @since 2026
 */
@Testcontainers(disabledWithoutDocker = true)
@DisplayName("V40 replaces_enrollment_id on Postgres (#1788)")
class EnrollmentReplacesColumnMigrationPostgresTest {

  private static final String MIGRATION = "db/migration/V40__enrollment_replaces_enrollment_id.sql";

  private static final String[] STATUSES = {
    "CREATED", "BOUND", "VERIFIED", "INVALID", "REVOKED", "EXPIRED"
  };

  @Container
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:19-alpine").withDatabaseName("ezkey_it");

  @BeforeEach
  void createPreviousShapedTable() throws SQLException {
    execute(
        """
        DROP TABLE IF EXISTS ezkey_enrollment;
        CREATE TABLE ezkey_enrollment (
            enrollment_id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
            enrollment_status VARCHAR(20) NOT NULL,
            enrollment_name VARCHAR(64) NOT NULL
        );
        """);
    for (String status : STATUSES) {
      execute(
          "INSERT INTO ezkey_enrollment (enrollment_status, enrollment_name) VALUES ('"
              + status
              + "', '"
              + status
              + " phone')");
    }
  }

  @Test
  @DisplayName("T13: the column, FK, partial index and check appear and rows stay NULL")
  void migrationAddsTheLinkWithoutBackfill() throws Exception {
    executeInTransaction(readMigration());

    assertThat(columnCount()).isEqualTo(1);
    assertThat(
            queryInt(
                "SELECT COUNT(*) FROM ezkey_enrollment WHERE replaces_enrollment_id IS NOT NULL"))
        .isZero();
    for (String status : STATUSES) {
      assertThat(
              queryInt(
                  "SELECT COUNT(*) FROM ezkey_enrollment WHERE enrollment_status = '"
                      + status
                      + "' AND enrollment_name = '"
                      + status
                      + " phone'"))
          .isEqualTo(1);
    }
    assertThat(
            queryInt(
                "SELECT COUNT(*) FROM pg_constraint WHERE conname ="
                    + " 'fk_enrollment_replaces_enrollment'"))
        .isEqualTo(1);
    assertThat(
            queryString(
                "SELECT confdeltype::text FROM pg_constraint WHERE conname ="
                    + " 'fk_enrollment_replaces_enrollment'"))
        .isEqualTo("n");
    assertThat(
            queryInt(
                "SELECT COUNT(*) FROM pg_constraint WHERE conname ="
                    + " 'chk_enrollment_replaces_enrollment_id'"))
        .isEqualTo(1);
    assertThat(
            queryString(
                "SELECT indexdef FROM pg_indexes WHERE indexname ="
                    + " 'idx_enrollment_replaces_enrollment_id'"))
        .contains("WHERE")
        .contains("replaces_enrollment_id IS NOT NULL");
    assertThat(
            queryString(
                """
                SELECT col_description(attrelid, attnum)
                FROM pg_attribute
                WHERE attrelid = 'ezkey_enrollment'::regclass
                  AND attname = 'replaces_enrollment_id'
                """))
        .contains("#1788");
  }

  @Test
  @DisplayName("T13: a conflicting lock fails the migration inside lock_timeout and adds nothing")
  void conflictingLockFailsFast() throws Exception {
    try (Connection locker = connect()) {
      locker.setAutoCommit(false);
      locker.createStatement().execute("LOCK TABLE ezkey_enrollment IN SHARE ROW EXCLUSIVE MODE");
      try {
        assertThatThrownBy(() -> executeInTransaction(readMigration(), 3_000))
            .isInstanceOf(SQLException.class)
            .hasMessageContaining("lock timeout");
      } finally {
        locker.rollback();
      }
    }
    assertThat(columnCount()).isZero();

    executeInTransaction(readMigration());
    assertThat(columnCount()).isEqualTo(1);
  }

  @Test
  @DisplayName("T14: deleting the source nulls the child and raises no foreign key error")
  void deleteSourceNullsTheChild() throws Exception {
    executeInTransaction(readMigration());
    execute(
        """
        INSERT INTO ezkey_enrollment (enrollment_status, enrollment_name)
        VALUES ('REVOKED', 'source');
        INSERT INTO ezkey_enrollment (enrollment_status, enrollment_name, replaces_enrollment_id)
        VALUES ('CREATED', 'child', (SELECT enrollment_id FROM ezkey_enrollment WHERE enrollment_name = 'source'));
        DELETE FROM ezkey_enrollment WHERE enrollment_name = 'source';
        """);
    assertThat(
            queryInt(
                "SELECT COUNT(*) FROM ezkey_enrollment WHERE enrollment_name = 'child' AND"
                    + " replaces_enrollment_id IS NULL"))
        .isEqualTo(1);
  }

  @Test
  @DisplayName("T18: the check refuses a self-reference and an id that is not lower")
  void checkRefusesSelfAndHigherIds() throws Exception {
    executeInTransaction(readMigration());
    int low = queryInt("SELECT MIN(enrollment_id) FROM ezkey_enrollment");
    int high = queryInt("SELECT MAX(enrollment_id) FROM ezkey_enrollment");

    assertThatThrownBy(() ->
            execute(
                "UPDATE ezkey_enrollment SET replaces_enrollment_id = enrollment_id WHERE"
                    + " enrollment_id = "
                    + high))
        .isInstanceOf(SQLException.class)
        .hasMessageContaining("chk_enrollment_replaces_enrollment_id");
    assertThatThrownBy(() ->
            execute(
                "UPDATE ezkey_enrollment SET replaces_enrollment_id = "
                    + high
                    + " WHERE enrollment_id = "
                    + low))
        .isInstanceOf(SQLException.class)
        .hasMessageContaining("chk_enrollment_replaces_enrollment_id");

    execute(
        "UPDATE ezkey_enrollment SET replaces_enrollment_id = "
            + low
            + " WHERE enrollment_id = "
            + high);
    assertThat(
            queryInt(
                "SELECT replaces_enrollment_id FROM ezkey_enrollment WHERE enrollment_id = "
                    + high))
        .isEqualTo(low);
  }

  private static int columnCount() throws SQLException {
    return queryInt(
        "SELECT COUNT(*) FROM information_schema.columns WHERE table_name = 'ezkey_enrollment' AND"
            + " column_name = 'replaces_enrollment_id'");
  }

  private static void execute(String sql) throws SQLException {
    try (Connection connection = connect();
        Statement statement = connection.createStatement()) {
      statement.execute(sql);
    }
  }

  private static void executeInTransaction(String sql) throws SQLException {
    executeInTransaction(sql, 0);
  }

  /**
   * {@code statementTimeoutMs} is a client backstop. V40 sets {@code lock_timeout} itself; if that
   * line is removed, the statement still fails inside this budget instead of waiting on the lock
   * (#1788).
   */
  private static void executeInTransaction(String sql, int statementTimeoutMs) throws SQLException {
    try (Connection connection = connect()) {
      connection.setAutoCommit(false);
      try (Statement statement = connection.createStatement()) {
        if (statementTimeoutMs > 0) {
          statement.execute("SET LOCAL statement_timeout = '" + statementTimeoutMs + "ms'");
        }
        statement.execute(sql);
        connection.commit();
      } catch (SQLException e) {
        connection.rollback();
        throw e;
      }
    }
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

  private static String readMigration() throws IOException {
    try (InputStream in =
        EnrollmentReplacesColumnMigrationPostgresTest.class
            .getClassLoader()
            .getResourceAsStream(MIGRATION)) {
      assertThat(in).isNotNull();
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }
}
