/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AuthAttemptRepositoryScannedSelectionPostgresTest
 * Description: A scanned QR designates one exact attempt, not "the one that holds the code" (#1892).
 */

package org.ezkey.authattempt.domain.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.ezkey.authattempt.domain.entity.AuthAttempt;
import org.ezkey.authattempt.service.AuthAttemptSelector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Proves, against real PostgreSQL, that the scanned pull of the QR sign-in (#1892) selects by
 * enrollment, status, live expiry, code <em>and</em> selector hash. The code alone never designates
 * the attempt on that path: that is what removes the typo and the redrawn-code residuals of
 * ADR-0021, and what auto-accept rests on.
 *
 * <p>The mutation check runs the code-only query on the same rows: it hands back the wrong attempt,
 * which is the failure this test exists to catch.
 *
 * @since 2026
 */
@SpringBootTest(classes = AuthAttemptRepositoryScannedSelectionPostgresTest.TestConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
@DisplayName("AuthAttemptRepository scanned pull (#1892)")
class AuthAttemptRepositoryScannedSelectionPostgresTest {

  private static final int ENROLLMENT_A = 1;
  private static final int ENROLLMENT_B = 2;
  private static final int CODE = 42;
  private static final String PENDING = "PENDING";
  private static final String SELECTOR_1 = "q3JtU1b7x0V2m9aKd8s4Zw";
  private static final String SELECTOR_2 = "Zw4s8dKa9m2V0x7b1UtJ3q";

  @Container @ServiceConnection
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:19-alpine").withDatabaseName("ezkey_scanned_selection_it");

  @DynamicPropertySource
  static void datasourceProps(DynamicPropertyRegistry registry) {
    registry.add("spring.jpa.hibernate.ddl-auto", () -> "none");
    registry.add("spring.flyway.enabled", () -> "false");
    registry.add("spring.sql.init.mode", () -> "always");
    registry.add(
        "spring.sql.init.schema-locations", () -> "classpath:auth-attempt-newer-pg-schema.sql");
  }

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @EntityScan(basePackageClasses = AuthAttempt.class)
  @EnableJpaRepositories(basePackageClasses = AuthAttemptRepository.class)
  static class TestConfiguration {}

  @Autowired private AuthAttemptRepository repository;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private TransactionTemplate tx;

  private final OffsetDateTime now = OffsetDateTime.of(2026, 12, 17, 12, 0, 0, 0, ZoneOffset.UTC);

  @BeforeEach
  void resetRows() {
    jdbc.execute("TRUNCATE TABLE ezkey_auth_attempt RESTART IDENTITY");
  }

  private Optional<AuthAttempt> scannedPull(int enrollmentId, int code, String selector) {
    return tx.execute(status ->
        repository.findAndLockLiveByEnrollmentIdAndStatusAndChallengeAndSelectorHash(
            enrollmentId, PENDING, code, AuthAttemptSelector.hash(selector), now));
  }

  @Test
  @DisplayName("the selector designates its own attempt, even when another live one holds the code")
  void selector_designatesExactAttempt_whenTheCodeIsHeldTwice() {
    int older = insert(ENROLLMENT_A, PENDING, CODE, SELECTOR_1, now.plusMinutes(2));
    int newer = insert(ENROLLMENT_A, PENDING, CODE, SELECTOR_2, now.plusMinutes(2));

    assertThat(scannedPull(ENROLLMENT_A, CODE, SELECTOR_1))
        .get()
        .extracting("authAttemptId")
        .isEqualTo(older);
    assertThat(scannedPull(ENROLLMENT_A, CODE, SELECTOR_2))
        .get()
        .extracting("authAttemptId")
        .isEqualTo(newer);
  }

  @Test
  @DisplayName("RED proof: the code-only query would hand the newest attempt to the older scan")
  void mutant_codeOnlyQuery_isWrongOnTheSameRows() {
    int older = insert(ENROLLMENT_A, PENDING, CODE, SELECTOR_1, now.plusMinutes(2));
    int newer = insert(ENROLLMENT_A, PENDING, CODE, SELECTOR_2, now.plusMinutes(2));

    Optional<AuthAttempt> codeOnly =
        tx.execute(status ->
            repository.findAndLockLiveByEnrollmentIdAndStatusAndChallenge(
                ENROLLMENT_A, PENDING, CODE, now));

    assertThat(codeOnly).get().extracting("authAttemptId").isEqualTo(newer).isNotEqualTo(older);
  }

  @Test
  @DisplayName("a live attempt that holds the code with another selector gives 204 (empty)")
  void otherSelector_givesNothing_andChangesNothing() {
    insert(ENROLLMENT_A, PENDING, CODE, SELECTOR_1, now.plusMinutes(2));

    assertThat(scannedPull(ENROLLMENT_A, CODE, SELECTOR_2)).isEmpty();
    assertThat(statusCounts()).isEqualTo("PENDING=1");
  }

  @Test
  @DisplayName("a row created before the migration (null hash) can never match a scanned pull")
  void nullHash_neverMatches() {
    insert(ENROLLMENT_A, PENDING, CODE, null, now.plusMinutes(2));

    assertThat(scannedPull(ENROLLMENT_A, CODE, SELECTOR_1)).isEmpty();
  }

  @Test
  @DisplayName("another enrollment, a wrong code, an expired or an already read attempt: nothing")
  void otherEnrollment_wrongCode_expired_read_giveNothing() {
    insert(ENROLLMENT_B, PENDING, CODE, SELECTOR_1, now.plusMinutes(2));
    insert(ENROLLMENT_A, PENDING, 17, SELECTOR_1, now.plusMinutes(2));
    insert(ENROLLMENT_A, PENDING, 31, SELECTOR_2, now.minusSeconds(1));
    insert(ENROLLMENT_A, "READ", 32, SELECTOR_2, now.plusMinutes(2));

    assertThat(scannedPull(ENROLLMENT_A, CODE, SELECTOR_1)).as("other enrollment").isEmpty();
    assertThat(scannedPull(ENROLLMENT_A, 18, SELECTOR_1)).as("wrong code").isEmpty();
    assertThat(scannedPull(ENROLLMENT_A, 31, SELECTOR_2)).as("expired").isEmpty();
    assertThat(scannedPull(ENROLLMENT_A, 32, SELECTOR_2)).as("second scan (READ)").isEmpty();
  }

  private int insert(
      int enrollmentId, String status, int code, String selector, OffsetDateTime expiresAt) {
    return jdbc.queryForObject(
        """
        INSERT INTO ezkey_auth_attempt (
          enrollment_id, auth_attempt_status, auth_attempt_challenge, auth_attempt_proof_token,
          created_at, expires_at, auth_attempt_selector_hash)
        VALUES (?, ?, ?, 'proof', ?, ?, ?)
        RETURNING auth_attempt_id
        """,
        Integer.class,
        enrollmentId,
        status,
        code,
        now.minusSeconds(30),
        expiresAt,
        selector == null ? null : AuthAttemptSelector.hash(selector));
  }

  private String statusCounts() {
    return jdbc
        .queryForList(
            "SELECT auth_attempt_status || '=' || count(*) FROM ezkey_auth_attempt"
                + " GROUP BY auth_attempt_status ORDER BY 1",
            String.class)
        .stream()
        .reduce((a, b) -> a + "," + b)
        .orElse("");
  }
}
