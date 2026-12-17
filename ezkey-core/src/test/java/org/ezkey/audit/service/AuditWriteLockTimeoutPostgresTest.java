/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AuditWriteLockTimeoutPostgresTest
 * Description: On PostgreSQL, an audit write that waits for a row lock held by the caller's own
 *     transaction ends at lock_timeout and is absorbed (fail-open), instead of waiting without
 *     bound (#1767).
 */

package org.ezkey.audit.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Duration;
import javax.sql.DataSource;
import org.ezkey.audit.domain.ApiName;
import org.ezkey.audit.domain.EventStatus;
import org.ezkey.audit.domain.EventType;
import org.ezkey.audit.domain.entity.AuditLog;
import org.ezkey.audit.domain.repository.AuditLogRepository;
import org.ezkey.audit.integrity.AuditChainCheckpointRepository;
import org.ezkey.audit.integrity.AuditHmacService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The caller's transaction holds {@code SELECT ... FOR UPDATE} on a row that the audit entry
 * references. The foreign-key check of the audit insert (on its own connection, {@code
 * REQUIRES_NEW}) needs a key-share lock on that row and waits for the caller, who waits for the
 * audit call. PostgreSQL sees two sessions, not a cycle, so it never raises {@code 40P01}. The
 * bound is {@code ezkey.audit.write.lock-timeout} (500 ms here).
 *
 * @since 2026
 */
@SpringBootTest(
    classes = AuditWriteLockTimeoutPostgresTest.TestConfiguration.class,
    properties = "ezkey.audit.write.lock-timeout=500ms")
@Testcontainers(disabledWithoutDocker = true)
class AuditWriteLockTimeoutPostgresTest {

  @Container @ServiceConnection
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:19-alpine").withDatabaseName("ezkey_audit_lock_timeout");

  @DynamicPropertySource
  static void datasourceProps(DynamicPropertyRegistry registry) {
    registry.add("spring.jpa.hibernate.ddl-auto", () -> "create");
    registry.add("spring.flyway.enabled", () -> "false");
    registry.add("spring.sql.init.mode", () -> "never");
  }

  @Autowired private JdbcTemplate jdbc;
  @Autowired private DataSource dataSource;
  @Autowired private AuditLogService auditLogService;

  private ListAppender<ILoggingEvent> logs;
  private Logger serviceLogger;

  @BeforeEach
  void reset() {
    jdbc.execute("CREATE SEQUENCE IF NOT EXISTS ezkey_audit_log_id_seq");
    jdbc.execute("CREATE TABLE IF NOT EXISTS lock_parent (id INT PRIMARY KEY)");
    jdbc.execute("ALTER TABLE ezkey_audit_log DROP CONSTRAINT IF EXISTS fk_lock_parent");
    jdbc.execute(
        "ALTER TABLE ezkey_audit_log ADD CONSTRAINT fk_lock_parent"
            + " FOREIGN KEY (enrollment_id) REFERENCES lock_parent (id)");
    jdbc.update("DELETE FROM ezkey_audit_log");
    jdbc.update("DELETE FROM lock_parent");
    jdbc.update("INSERT INTO lock_parent (id) VALUES (1)");
    serviceLogger = (Logger) LoggerFactory.getLogger(AuditLogService.class);
    logs = new ListAppender<>();
    logs.start();
    serviceLogger.addAppender(logs);
  }

  @AfterEach
  void detach() {
    serviceLogger.detachAppender(logs);
  }

  @Test
  @DisplayName(
      "a lock held by the caller ends at lock_timeout; the entry is absorbed, then stored"
          + " once the lock is gone")
  void lockHeldByCaller_endsAtLockTimeout_failOpen() throws Exception {
    try (Connection caller = dataSource.getConnection()) {
      caller.setAutoCommit(false);
      try (Statement st = caller.createStatement()) {
        st.execute("SELECT id FROM lock_parent WHERE id = 1 FOR UPDATE");
      }

      long start = System.nanoTime();
      assertThatCode(() -> auditLogService.log(entry(1))).doesNotThrowAnyException();
      Duration waited = Duration.ofNanos(System.nanoTime() - start);

      // Bounded: it waited about the configured 500 ms, not until the caller finished.
      assertThat(waited).isBetween(Duration.ofMillis(400), Duration.ofSeconds(5));
      assertThat(count("SELECT COUNT(*) FROM ezkey_audit_log")).isZero();

      // The loss is visible and names the cause, without row content.
      assertThat(logs.list)
          .anySatisfy(e -> {
            assertThat(e.getLevel()).isEqualTo(Level.ERROR);
            assertThat(e.getFormattedMessage())
                .contains("Audit entry lost (fail-open)")
                .contains("sqlState=55P03");
          });

      caller.commit();
    }

    // Lock gone: the same call stores the entry.
    auditLogService.log(entry(1));
    assertThat(count("SELECT COUNT(*) FROM ezkey_audit_log WHERE enrollment_id = 1")).isEqualTo(1);
  }

  @Test
  @DisplayName("without a competing lock the entry is stored and lock_timeout stays local")
  void noLock_stored_andTimeoutDoesNotLeak() {
    auditLogService.log(entry(1));
    assertThat(count("SELECT COUNT(*) FROM ezkey_audit_log")).isEqualTo(1);
    // set_config(..., is_local = true): a later session on the pool keeps the server default.
    assertThat(jdbc.queryForObject("SHOW lock_timeout", String.class)).isEqualTo("0");
  }

  private static AuditLog entry(Integer enrollmentId) {
    return AuditLog.builder()
        .eventType(EventType.ADMIN_LOGIN)
        .eventAction("login_attempt")
        .eventStatus(EventStatus.SUCCESS)
        .apiName(ApiName.ADMIN_API)
        .enrollmentId(enrollmentId)
        .build();
  }

  private int count(String sql) {
    Integer value = jdbc.queryForObject(sql, Integer.class);
    return value == null ? 0 : value;
  }

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @EntityScan(basePackageClasses = AuditLog.class)
  @EnableJpaRepositories(basePackageClasses = AuditLogRepository.class)
  @Import(AuditLogService.class)
  static class TestConfiguration {

    @Bean
    AuditChainCheckpointRepository auditChainCheckpointRepository() {
      return mock(AuditChainCheckpointRepository.class);
    }

    @Bean
    AuditHmacService auditHmacService() {
      return mock(AuditHmacService.class);
    }
  }
}
