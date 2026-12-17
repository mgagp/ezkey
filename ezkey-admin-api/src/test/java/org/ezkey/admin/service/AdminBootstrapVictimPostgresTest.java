/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AdminBootstrapVictimPostgresTest
 * Description: A bootstrap transaction chosen as the 40P01 victim leaves nothing behind (#1766).
 */

package org.ezkey.admin.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Timeout;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.support.SQLErrorCodeSQLExceptionTranslator;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The partition ATTACH side is simulated by two {@code LOCK TABLE ... SHARE ROW EXCLUSIVE}
 * statements in the order {@code ATTACH PARTITION} takes them on the foreign-key targets of {@code
 * ezkey_audit_log} ({@code ezkey_admin}, then {@code ezkey_enrollment}). The bootstrap side takes
 * them the other way round, as the real transaction does: it writes the integration, holds the
 * enrollment table, then updates the admin. The bootstrap session has the shorter {@code
 * deadlock_timeout}, so PostgreSQL picks it as the victim.
 *
 * <p>The decision under test (#1766): the victim's transaction rolls back as one unit, the failure
 * is recognised as a retryable lock conflict, and the other side commits.
 *
 * @since 2026
 */
@Testcontainers(disabledWithoutDocker = true)
@DisplayName("Admin MFA bootstrap as the deadlock victim (#1766)")
class AdminBootstrapVictimPostgresTest {

  private static final int INTEGRATION_ID = 4242;

  @Container
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:19-alpine")
          .withDatabaseName("ezkey_bootstrap_victim")
          .withEnv("TZ", "UTC")
          .withCommand("postgres", "-c", "timezone=UTC", "-c", "deadlock_timeout=2s");

  @BeforeAll
  static void migrate() {
    Flyway.configure()
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .locations("classpath:db/migration")
        .load()
        .migrate();
  }

  @RepeatedTest(value = 3, name = "victim run {currentRepetition}")
  @Timeout(value = 60, unit = TimeUnit.SECONDS)
  @DisplayName("40P01 on the bootstrap side: all of its writes vanish, the other side commits")
  void bootstrapVictim_rollsBackEverything_andIsRecognisedAsRetryable() throws Exception {
    try (Connection bootstrap = open();
        Connection ddl = open();
        Connection observer = open()) {
      // The bootstrap's detector fires first, so it is the one cancelled.
      try (Statement s = bootstrap.createStatement()) {
        s.execute("SET deadlock_timeout = '300ms'");
      }
      bootstrap.setAutoCommit(false);
      ddl.setAutoCommit(false);

      // Bootstrap: a real write, then the enrollment table (what the insert takes).
      try (Statement s = bootstrap.createStatement()) {
        s.execute(
            "INSERT INTO ezkey_integration (integration_id, integration_code)"
                + " OVERRIDING SYSTEM VALUE VALUES ("
                + INTEGRATION_ID
                + ", 'bootstrap-victim')");
        s.execute("LOCK TABLE ezkey_enrollment IN ROW EXCLUSIVE MODE");
      }
      // ATTACH: the admin table first, then the enrollment table (waits for the bootstrap).
      try (Statement s = ddl.createStatement()) {
        s.execute("LOCK TABLE ezkey_admin IN SHARE ROW EXCLUSIVE MODE");
      }
      CompletableFuture<Void> ddlSide =
          CompletableFuture.runAsync(() -> {
            try (Statement s = ddl.createStatement()) {
              s.execute("LOCK TABLE ezkey_enrollment IN SHARE ROW EXCLUSIVE MODE");
            } catch (SQLException ex) {
              throw new IllegalStateException(ex);
            }
          });
      waitUntilDdlIsWaiting(observer);

      // Bootstrap: the admin update closes the cycle.
      SQLException victim = null;
      try (Statement s = bootstrap.createStatement()) {
        s.execute("UPDATE ezkey_admin SET first_name = first_name WHERE username = 'admin'");
      } catch (SQLException ex) {
        victim = ex;
      }
      assertThat(victim != null).as("the bootstrap side is the victim").isTrue();
      assertThat(victim.getSQLState()).isEqualTo("40P01");

      // What the bootstrap code sees after Spring translates the driver exception.
      DataAccessException translated =
          new SQLErrorCodeSQLExceptionTranslator(new SingleConnectionDataSource(bootstrap, true))
              .translate("bootstrap", "UPDATE ezkey_admin", victim);
      assertThat((Object) translated).isInstanceOf(DeadlockLoserDataAccessException.class);
      assertThat(AdminBootstrapService.lockConflictState(translated)).isEqualTo("40P01");

      // The transaction rolls back as one unit.
      bootstrap.rollback();
      ddlSide.get(15, TimeUnit.SECONDS);
      ddl.commit();

      try (Statement s = observer.createStatement();
          ResultSet rs =
              s.executeQuery(
                  "SELECT count(*) FROM ezkey_integration WHERE integration_id = "
                      + INTEGRATION_ID)) {
        rs.next();
        assertThat(rs.getInt(1)).as("integration insert rolled back with the victim").isZero();
      }
    }
  }

  private static Connection open() throws SQLException {
    Connection connection =
        DriverManager.getConnection(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    connection.setAutoCommit(true);
    return connection;
  }

  /** The DDL statement is blocked behind the bootstrap's enrollment lock. */
  private static void waitUntilDdlIsWaiting(Connection observer) throws Exception {
    for (int i = 0; i < 100; i++) {
      try (Statement s = observer.createStatement();
          ResultSet rs =
              s.executeQuery(
                  "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'"
                      + " AND query LIKE 'LOCK TABLE ezkey_enrollment%'")) {
        rs.next();
        if (rs.getInt(1) > 0) {
          return;
        }
      }
      Thread.sleep(50);
    }
    throw new IllegalStateException("DDL side never started waiting");
  }
}
