/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AuthAttemptRepositoryCodeSelectionPostgresTest
 * Description: The code-selected pull gives an attempt only to the enrollment that holds it (#1692).
 */

package org.ezkey.authattempt.domain.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.ezkey.authattempt.domain.entity.AuthAttempt;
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
 * Proves, against real PostgreSQL, the property behind ADR-0021 phase 4: a pull with a code selects
 * only the live {@code PENDING} attempt of <em>its own</em> enrollment that holds that code. A code
 * held by another enrollment gives nothing, whatever the other attempt's state.
 *
 * <p>The mutation checks run mutated copies of the production query on the same data and assert
 * that the scenario matrix catches each of them: a scenario that no mutant can fail would prove
 * nothing.
 *
 * @since 2026
 */
@SpringBootTest(classes = AuthAttemptRepositoryCodeSelectionPostgresTest.TestConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
@DisplayName("AuthAttemptRepository code-selected pull (#1692)")
class AuthAttemptRepositoryCodeSelectionPostgresTest {

  private static final int ENROLLMENT_A = 1;
  private static final int ENROLLMENT_B = 2;
  private static final int CODE = 42;
  private static final String PENDING = "PENDING";

  @Container @ServiceConnection
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:19-alpine").withDatabaseName("ezkey_code_selection_it");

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

  private final OffsetDateTime now = OffsetDateTime.of(2026, 12, 7, 12, 0, 0, 0, ZoneOffset.UTC);

  @BeforeEach
  void resetRows() {
    jdbc.execute("TRUNCATE TABLE ezkey_auth_attempt RESTART IDENTITY");
  }

  /** Production query, run in a transaction (it takes a row lock). */
  private Optional<AuthAttempt> pull(int enrollmentId, int code) {
    return tx.execute(status ->
        repository.findAndLockLiveByEnrollmentIdAndStatusAndChallenge(
            enrollmentId, PENDING, code, now));
  }

  @Test
  @DisplayName("each enrollment gets only the attempt that holds its own code")
  void holderGetsItsAttempt_othersGetNothing() {
    int attemptA = insert(ENROLLMENT_A, PENDING, CODE, now.plusMinutes(2));
    int attemptB = insert(ENROLLMENT_B, PENDING, CODE, now.plusMinutes(2));

    assertThat(pull(ENROLLMENT_A, CODE)).get().extracting("authAttemptId").isEqualTo(attemptA);
    assertThat(pull(ENROLLMENT_B, CODE)).get().extracting("authAttemptId").isEqualTo(attemptB);
  }

  @Test
  @DisplayName("A pulling with B's code gets nothing when A holds a different code")
  void codeHeldByAnotherEnrollment_givesNothing() {
    insert(ENROLLMENT_A, PENDING, 17, now.plusMinutes(2));
    insert(ENROLLMENT_B, PENDING, CODE, now.plusMinutes(2));

    assertThat(pull(ENROLLMENT_A, CODE)).isEmpty();
    assertThat(pull(ENROLLMENT_B, 17)).isEmpty();
    assertThat(statusCounts()).isEqualTo("PENDING=2");
  }

  @Test
  @DisplayName("A pulling with B's code gets nothing when A has no attempt at all")
  void enrollmentWithoutAttempt_givesNothing() {
    insert(ENROLLMENT_B, PENDING, CODE, now.plusMinutes(2));

    assertThat(pull(ENROLLMENT_A, CODE)).isEmpty();
  }

  @Test
  @DisplayName("an expired, read or finished attempt holding the code is not delivered")
  void notLive_isNotDelivered() {
    insert(ENROLLMENT_A, PENDING, 11, now.minusSeconds(1));
    insert(ENROLLMENT_A, "READ", 12, now.plusMinutes(2));
    insert(ENROLLMENT_A, "ACCEPTED", 13, now.plusMinutes(2));

    assertThat(pull(ENROLLMENT_A, 11)).as("expired").isEmpty();
    assertThat(pull(ENROLLMENT_A, 12)).as("already read").isEmpty();
    assertThat(pull(ENROLLMENT_A, 13)).as("finished").isEmpty();
  }

  @Test
  @DisplayName(
      "the response to 'no attempt', 'wrong code' and 'another enrollment's code' is empty")
  void noOracle_threeRefusalsAreIndistinguishable() {
    insert(ENROLLMENT_A, PENDING, 17, now.plusMinutes(2));
    insert(ENROLLMENT_B, PENDING, CODE, now.plusMinutes(2));

    Optional<AuthAttempt> noAttempt = pull(99, CODE);
    Optional<AuthAttempt> wrongCode = pull(ENROLLMENT_A, 18);
    Optional<AuthAttempt> anotherEnrollmentsCode = pull(ENROLLMENT_A, CODE);

    assertThat(noAttempt).isEmpty();
    assertThat(wrongCode).isEmpty();
    assertThat(anotherEnrollmentsCode).isEmpty();
  }

  @Test
  @DisplayName("two pulls racing for one code: exactly one wins the attempt")
  void concurrentPulls_exactlyOneWins() throws Exception {
    insert(ENROLLMENT_A, PENDING, CODE, now.plusMinutes(2));
    int threads = 6;
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    CountDownLatch start = new CountDownLatch(1);
    try {
      List<Future<Boolean>> results =
          java.util.stream.IntStream.range(0, threads)
              .<Future<Boolean>>mapToObj(i ->
                  pool.submit(
                      (Callable<Boolean>)
                          () -> {
                            start.await();
                            return claim(ENROLLMENT_A, CODE);
                          }))
              .toList();
      start.countDown();
      int winners = 0;
      for (Future<Boolean> f : results) {
        if (f.get(30, TimeUnit.SECONDS)) {
          winners++;
        }
      }
      assertThat(winners).isEqualTo(1);
      assertThat(statusCounts()).isEqualTo("READ=1");
    } finally {
      pool.shutdownNow();
    }
  }

  /** Pull and claim in one transaction, as the service does: the lock makes the claim exclusive. */
  private boolean claim(int enrollmentId, int code) {
    return Boolean.TRUE.equals(
        tx.execute(status -> {
          Optional<AuthAttempt> found =
              repository.findAndLockLiveByEnrollmentIdAndStatusAndChallenge(
                  enrollmentId, PENDING, code, now);
          found.ifPresent(a ->
              jdbc.update(
                  "UPDATE ezkey_auth_attempt SET auth_attempt_status = 'READ'"
                      + " WHERE auth_attempt_id = ?",
                  a.getAuthAttemptId()));
          return found.isPresent();
        }));
  }

  // ------------------------------------------------------------------ mutation checks

  /**
   * Each mutant weakens one condition of the production query. The matrix below must expose every
   * mutant: at least one scenario returns something it must not (or nothing where it must).
   */
  @Test
  @DisplayName("mutation: each weakened query is caught by the scenario matrix")
  void mutants_areAllCaught() {
    String base =
        "SELECT auth_attempt_id FROM ezkey_auth_attempt WHERE enrollment_id = ?"
            + " AND auth_attempt_status = 'PENDING' AND auth_attempt_challenge = ?"
            + " AND expires_at > ? ORDER BY auth_attempt_id DESC LIMIT 1";
    // The unmutated query must pass the matrix, otherwise the matrix itself is wrong.
    assertThat(matrixViolations(base)).as("production-shaped query").isZero();

    assertCaught(
        "drop the enrollment filter (select by code only)",
        base.replace("enrollment_id = ?", "?::int IS NOT NULL"));
    assertCaught(
        "drop the status filter", base.replace("AND auth_attempt_status = 'PENDING' ", ""));
    assertCaught(
        "drop the live (expiry) filter",
        base.replace("AND expires_at > ? ", "AND ?::timestamptz IS NOT NULL "));
    assertCaught(
        "drop the code filter",
        base.replace("AND auth_attempt_challenge = ?", "AND ?::int IS NOT NULL"));
    assertCaught(
        "oldest instead of newest when a code repeats",
        base.replace("ORDER BY auth_attempt_id DESC", "ORDER BY auth_attempt_id ASC"));
  }

  private void assertCaught(String mutant, String sql) {
    assertThat(matrixViolations(sql)).as("mutant not caught: " + mutant).isPositive();
  }

  /**
   * Runs the scenario matrix against the given SQL and counts the answers that differ from the
   * expected ones. The SQL takes (enrollmentId, code, now) in that order; mutants that drop a
   * condition keep a placeholder so the argument list stays the same.
   */
  private int matrixViolations(String sql) {
    jdbc.execute("TRUNCATE TABLE ezkey_auth_attempt RESTART IDENTITY");
    int aOwn = insert(ENROLLMENT_A, PENDING, 17, now.plusMinutes(2));
    int bOwn = insert(ENROLLMENT_B, PENDING, CODE, now.plusMinutes(2));
    int aExpired = insert(ENROLLMENT_A, PENDING, 31, now.minusSeconds(1));
    int aRead = insert(ENROLLMENT_A, "READ", 32, now.plusMinutes(2));
    // A repeated code for the same enrollment: the newest live one must win.
    int aOld = insert(ENROLLMENT_A, PENDING, 55, now.plusMinutes(2));
    int aNew = insert(ENROLLMENT_A, PENDING, 55, now.plusMinutes(2));

    Function<int[], Integer> ask =
        args -> {
          List<Integer> ids =
              jdbc.queryForList(
                  sql, Integer.class, args[0], args[1], java.sql.Timestamp.from(now.toInstant()));
          return ids.isEmpty() ? null : ids.get(0);
        };
    int violations = 0;
    violations += expect(ask.apply(new int[] {ENROLLMENT_A, 17}), aOwn);
    violations += expect(ask.apply(new int[] {ENROLLMENT_B, CODE}), bOwn);
    violations += expect(ask.apply(new int[] {ENROLLMENT_A, CODE}), null); // B's code
    violations += expect(ask.apply(new int[] {ENROLLMENT_B, 17}), null); // A's code
    violations += expect(ask.apply(new int[] {ENROLLMENT_A, 31}), null); // expired
    violations += expect(ask.apply(new int[] {ENROLLMENT_A, 32}), null); // read
    violations += expect(ask.apply(new int[] {ENROLLMENT_A, 55}), aNew);
    assertThat(aExpired + aRead + aOld).isPositive();
    return violations;
  }

  private static int expect(Integer actual, Integer expected) {
    return java.util.Objects.equals(actual, expected) ? 0 : 1;
  }

  // ------------------------------------------------------------------ helpers

  private int insert(int enrollmentId, String status, int code, OffsetDateTime expiresAt) {
    return jdbc.queryForObject(
        """
        INSERT INTO ezkey_auth_attempt (
          enrollment_id, auth_attempt_status, auth_attempt_challenge, auth_attempt_proof_token,
          created_at, expires_at)
        VALUES (?, ?, ?, 'proof', ?, ?)
        RETURNING auth_attempt_id
        """,
        Integer.class,
        enrollmentId,
        status,
        code,
        now.minusSeconds(30),
        expiresAt);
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
