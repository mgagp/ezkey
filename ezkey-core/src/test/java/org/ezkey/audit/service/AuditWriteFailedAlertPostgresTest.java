/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AuditWriteFailedAlertPostgresTest
 * Description: End to end on PostgreSQL: an absorbed audit write raises, re-touches and reopens the
 *     operator alert, and a Global Admin closes it (#1581).
 */

package org.ezkey.audit.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.ezkey.alert.domain.AlertResolutionReason;
import org.ezkey.alert.domain.entity.Alert;
import org.ezkey.alert.repository.AlertRepository;
import org.ezkey.alert.service.AlertService;
import org.ezkey.audit.domain.ApiName;
import org.ezkey.audit.domain.EventStatus;
import org.ezkey.audit.domain.EventType;
import org.ezkey.audit.domain.entity.AuditLog;
import org.ezkey.audit.domain.repository.AuditLogRepository;
import org.ezkey.audit.integrity.AuditChainCheckpointRepository;
import org.ezkey.audit.integrity.AuditHmacService;
import org.ezkey.security.EncryptionOperationsHolder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
 * The whole chain with real beans and a real database: {@link AuditLogService}, {@link
 * AuditWriteFailureAlert}, {@link AlertService}. A trigger that refuses every insert on {@code
 * ezkey_audit_log} with SQLSTATE 42501 stands for a lost grant (it behaves like the revoked INSERT
 * permission proven on the real stack); dropping it stands for the operator's fix.
 *
 * <p>The audit HMAC signer is inactive so the insert needs no key file. The clock is a test clock
 * so the 60 s throttle can be crossed without waiting.
 *
 * @since 2026
 */
@SpringBootTest(classes = AuditWriteFailedAlertPostgresTest.TestConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
class AuditWriteFailedAlertPostgresTest {

  @Container @ServiceConnection
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:19-alpine").withDatabaseName("ezkey_audit_write_failed");

  @DynamicPropertySource
  static void datasourceProps(DynamicPropertyRegistry registry) {
    registry.add("spring.jpa.hibernate.ddl-auto", () -> "create");
    registry.add("spring.flyway.enabled", () -> "false");
    registry.add("spring.sql.init.mode", () -> "never");
  }

  @Autowired private JdbcTemplate jdbc;
  @Autowired private AuditLogService auditLogService;
  @Autowired private AlertService alertService;
  @Autowired private AlertRepository alertRepository;
  @Autowired private TestClock clock;

  @BeforeEach
  void reset() {
    EncryptionOperationsHolder.clear();
    jdbc.execute("CREATE SEQUENCE IF NOT EXISTS ezkey_audit_log_id_seq");
    jdbc.execute(
        "CREATE UNIQUE INDEX IF NOT EXISTS uq_alert_dedupe_key_open ON ezkey_alert (dedupe_key)"
            + " WHERE status = 'OPEN'");
    dropGrantLoss();
    jdbc.update("DELETE FROM ezkey_alert");
    jdbc.update("DELETE FROM ezkey_audit_log");
    clock.set(Instant.parse("2026-12-10T12:00:00Z"));
  }

  @Test
  @DisplayName("lost entries raise one alert, a later window touches it, the admin closes it")
  void lostEntries_raiseTouchResolveReopen() {
    // 1. The grant is lost: the business call goes on, the alert is raised.
    breakAuditInserts();
    assertThatCode(() -> auditLogService.log(entry())).doesNotThrowAnyException();

    assertThat(count("SELECT COUNT(*) FROM ezkey_audit_log")).isZero();
    Map<String, Object> first = onlyAlert();
    assertThat(first.get("status")).isEqualTo("OPEN");
    assertThat(first.get("alert_type")).isEqualTo("AUDIT_WRITE_FAILED");
    assertThat(first.get("severity")).isEqualTo("WARNING");
    assertThat(first.get("occurrence_count")).isEqualTo(1);
    assertThat((String) first.get("payload"))
        .isEqualTo("{\"eventType\":\"ADMIN_LOGIN\",\"error\":\"PSQLException\",\"absorbed\":1}");

    // 2. Within 60 s: throttled, no second alert write. The ALERT_RAISED entry of step 1 also
    //    failed and was counted (absorbed), so the next window reports three: that one, this
    //    call, and the one after the clock moved.
    auditLogService.log(entry());
    assertThat(onlyAlert().get("occurrence_count")).isEqualTo(1);

    // 3. Past 60 s: the same alert is touched, never duplicated.
    clock.advance(Duration.ofSeconds(61));
    auditLogService.log(entry());
    Map<String, Object> touched = onlyAlert();
    assertThat(touched.get("alert_id")).isEqualTo(first.get("alert_id"));
    assertThat(touched.get("occurrence_count")).isEqualTo(2);
    assertThat((String) touched.get("payload")).contains("\"absorbed\":3");

    // 4. The operator restores the grant. Entries are stored again, the alert stays open: the next
    //    good write must not hide the loss.
    dropGrantLoss();
    auditLogService.log(entry());
    assertThat(count("SELECT COUNT(*) FROM ezkey_audit_log WHERE event_type = 'ADMIN_LOGIN'"))
        .isEqualTo(1);
    assertThat(onlyAlert().get("status")).isEqualTo("OPEN");

    // 5. The Global Admin closes it with a note, as the Admin UI does.
    long alertId = ((Number) first.get("alert_id")).longValue();
    Optional<Alert> resolved =
        alertService.resolveOpenById(
            alertId, AlertResolutionReason.MANUAL, 1, "Grants restored; 3 entries lost.");
    assertThat(resolved).isPresent();
    Map<String, Object> closed = onlyAlert();
    assertThat(closed.get("status")).isEqualTo("RESOLVED");
    assertThat(closed.get("resolution_reason")).isEqualTo("MANUAL");
    assertThat(closed.get("resolved_by_admin_id")).isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "SELECT reason FROM ezkey_audit_log WHERE event_type = 'ALERT_RESOLVED'",
                String.class))
        .isEqualTo("Grants restored; 3 entries lost.");

    // 6. A new loss after the closure opens a fresh alert.
    breakAuditInserts();
    clock.advance(Duration.ofSeconds(61));
    auditLogService.log(entry());
    assertThat(
            count(
                "SELECT COUNT(*) FROM ezkey_alert WHERE dedupe_key = 'AUDIT_WRITE_FAILED'"
                    + " AND status = 'OPEN'"))
        .isEqualTo(1);
    assertThat(count("SELECT COUNT(*) FROM ezkey_alert")).isEqualTo(2);
  }

  private static AuditLog entry() {
    return AuditLog.builder()
        .eventType(EventType.ADMIN_LOGIN)
        .eventAction("login_attempt")
        .eventStatus(EventStatus.SUCCESS)
        .apiName(ApiName.ADMIN_API)
        .build();
  }

  private void breakAuditInserts() {
    jdbc.execute(
        "CREATE OR REPLACE FUNCTION ezkey_test_refuse_audit() RETURNS trigger AS $$ BEGIN"
            + " RAISE EXCEPTION 'permission denied' USING ERRCODE = '42501'; END; $$"
            + " LANGUAGE plpgsql");
    jdbc.execute("DROP TRIGGER IF EXISTS ezkey_test_refuse_audit ON ezkey_audit_log");
    jdbc.execute(
        "CREATE TRIGGER ezkey_test_refuse_audit BEFORE INSERT ON ezkey_audit_log"
            + " FOR EACH ROW EXECUTE FUNCTION ezkey_test_refuse_audit()");
  }

  private void dropGrantLoss() {
    jdbc.execute("DROP TRIGGER IF EXISTS ezkey_test_refuse_audit ON ezkey_audit_log");
  }

  private int count(String sql) {
    Integer value = jdbc.queryForObject(sql, Integer.class);
    return value == null ? 0 : value;
  }

  private Map<String, Object> onlyAlert() {
    return jdbc.queryForMap("SELECT * FROM ezkey_alert ORDER BY alert_id LIMIT 1");
  }

  /** Settable clock for the throttle. */
  static class TestClock extends Clock {
    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.EPOCH);

    void set(Instant instant) {
      now.set(instant);
    }

    void advance(Duration duration) {
      now.updateAndGet(i -> i.plus(duration));
    }

    @Override
    public java.time.ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(java.time.ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now.get();
    }
  }

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @EntityScan(basePackageClasses = {Alert.class, AuditLog.class})
  @EnableJpaRepositories(basePackageClasses = {AlertRepository.class, AuditLogRepository.class})
  @Import({AuditLogService.class, AuditWriteFailureAlert.class, AlertService.class})
  static class TestConfiguration {

    @Bean
    TestClock testClock() {
      return new TestClock();
    }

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
