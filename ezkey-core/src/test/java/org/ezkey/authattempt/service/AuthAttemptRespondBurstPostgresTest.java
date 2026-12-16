/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AuthAttemptRespondBurstPostgresTest
 * Description: Simultaneous bad-signature responds never hold one connection while asking for a second.
 */

package org.ezkey.authattempt.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.zaxxer.hikari.HikariDataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.ezkey.audit.domain.entity.AuditLog;
import org.ezkey.audit.domain.repository.AuditLogRepository;
import org.ezkey.audit.integrity.AuditChainCheckpointRepository;
import org.ezkey.audit.integrity.AuditHmacService;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.authattempt.domain.AuthAttemptRespondRequest;
import org.ezkey.authattempt.domain.AuthAttemptRespondResponse;
import org.ezkey.authattempt.domain.AuthAttemptStatus;
import org.ezkey.authattempt.domain.AuthenticationResult;
import org.ezkey.authattempt.domain.entity.AuthAttempt;
import org.ezkey.authattempt.domain.repository.AuthAttemptRepository;
import org.ezkey.enrollment.domain.EnrollmentStatus;
import org.ezkey.enrollment.domain.entity.Enrollment;
import org.ezkey.enrollment.domain.repository.EnrollmentRepository;
import org.ezkey.exception.auth.AuthAttemptStateConflictException;
import org.ezkey.integration.domain.entity.Integration;
import org.ezkey.integration.domain.entity.Tenant;
import org.ezkey.integration.domain.repository.IntegrationRepository;
import org.ezkey.integration.domain.repository.TenantRepository;
import org.ezkey.security.TestEncryptionOperations;
import org.ezkey.signature.SignatureService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Releases three times the Hikari pool in simultaneous responds through a barrier, against the real
 * service, audit log and PostgreSQL (#1620).
 *
 * <p>The pool keeps Boot's default (10 connections, 30 s connection timeout), which the Auth API
 * does not override. A request that held its transaction's connection while it asked for a second
 * (the signature-rejected audit, or {@code markAsInvalid}) deadlocks the pool once ten do so at
 * once: the call stalls for the connection timeout, then fails in a way the API answers as 500. The
 * data source wrapper records every request for a second connection by a thread that already holds
 * one. Putting a {@code REQUIRES_NEW} back inside the request transaction turns this red.
 *
 * <p>Each request has its own enrollment, so the respond row lock does not serialize the burst. The
 * enrollment alert is a mock: its own after-commit transaction is not this barrier.
 *
 * @since 2026
 */
@SpringBootTest(classes = AuthAttemptRespondBurstPostgresTest.TestConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
class AuthAttemptRespondBurstPostgresTest {

  /** Hikari's default pool size, which the Auth API does not override. */
  private static final int POOL = 10;

  private static final int BURST = 3 * POOL;

  /** State conflict, the HTTP status a bad signature gets. Anything else here is a 500. */
  private static final int STATE_CONFLICT = 409;

  private static final int OK = 200;

  private static final int SERVER_ERROR = 500;

  private static final List<String> SECOND_CONNECTION_REQUESTS = new CopyOnWriteArrayList<>();

  private static final ThreadLocal<int[]> HELD = ThreadLocal.withInitial(() -> new int[1]);

  @Container @ServiceConnection
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:19-alpine").withDatabaseName("ezkey_respond_burst");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.jpa.hibernate.ddl-auto", () -> "create");
    registry.add("spring.flyway.enabled", () -> "false");
    registry.add("spring.sql.init.mode", () -> "never");
    registry.add("spring.jpa.open-in-view", () -> "false");
  }

  /** Respond service on PostgreSQL, and the data source wrapper that spots a second connection. */
  @SpringBootConfiguration
  @EnableAutoConfiguration
  @EntityScan(
      basePackageClasses = {AuthAttempt.class, Enrollment.class, Tenant.class, AuditLog.class})
  @EnableJpaRepositories(
      basePackageClasses = {
        AuthAttemptRepository.class,
        EnrollmentRepository.class,
        TenantRepository.class,
        AuditLogRepository.class
      })
  @Import(AuditLogService.class)
  static class TestConfiguration {

    @Bean
    SignatureService signatureService() {
      return mock(SignatureService.class);
    }

    @Bean
    AuditChainCheckpointRepository auditChainCheckpointRepository() {
      return mock(AuditChainCheckpointRepository.class);
    }

    @Bean
    AuditHmacService auditHmacService() {
      return mock(AuditHmacService.class);
    }

    @Bean
    @SuppressWarnings("unchecked")
    ObjectProvider<AuthRespondOwnershipRateLimiter> ownershipRateLimiter() {
      ObjectProvider<AuthRespondOwnershipRateLimiter> provider = mock(ObjectProvider.class);
      when(provider.getIfAvailable()).thenReturn(null);
      return provider;
    }

    @Bean
    AuthAttemptEnrollmentAlert enrollmentAlert() {
      return mock(AuthAttemptEnrollmentAlert.class);
    }

    @Bean
    AuthAttemptTxHelper authAttemptTxHelper(
        AuthAttemptRepository authAttemptRepository, AuthAttemptEnrollmentAlert enrollmentAlert) {
      return new AuthAttemptTxHelper(authAttemptRepository, enrollmentAlert);
    }

    @Bean
    AuthAttemptRespondService authAttemptRespondService(
        AuthAttemptRepository authAttemptRepository,
        EnrollmentRepository enrollmentRepository,
        SignatureService signatureService,
        AuthAttemptTxHelper authAttemptTxHelper,
        AuditLogService auditLogService,
        ObjectProvider<AuthRespondOwnershipRateLimiter> ownershipRateLimiter,
        AuthAttemptEnrollmentAlert enrollmentAlert,
        IntegrationRepository integrationRepository,
        PlatformTransactionManager transactionManager) {
      return new AuthAttemptRespondService(
          authAttemptRepository,
          enrollmentRepository,
          signatureService,
          authAttemptTxHelper,
          auditLogService,
          ownershipRateLimiter,
          enrollmentAlert,
          integrationRepository,
          transactionManager);
    }

    @Bean
    static BeanPostProcessor oneConnectionPerThread() {
      return new BeanPostProcessor() {
        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
          return bean instanceof HikariDataSource hikari
              ? new SecondConnectionRecorder(hikari)
              : bean;
        }
      };
    }
  }

  /** Counts the connections each thread holds and records a request for a second one. */
  static final class SecondConnectionRecorder extends DelegatingDataSource {

    SecondConnectionRecorder(DataSource target) {
      super(target);
    }

    @Override
    public Connection getConnection() throws SQLException {
      int[] held = HELD.get();
      if (held[0] > 0) {
        SECOND_CONNECTION_REQUESTS.add(Thread.currentThread().getName());
      }
      Connection connection = super.getConnection();
      held[0]++;
      AtomicBoolean closed = new AtomicBoolean();
      return (Connection)
          Proxy.newProxyInstance(
              Connection.class.getClassLoader(),
              new Class<?>[] {Connection.class},
              (proxy, method, args) -> {
                if ("close".equals(method.getName()) && closed.compareAndSet(false, true)) {
                  held[0]--;
                }
                try {
                  return method.invoke(connection, args);
                } catch (InvocationTargetException e) {
                  throw e.getCause();
                }
              });
    }
  }

  /** HTTP-shaped outcome. A bad signature is 409; an unexpected failure is 500. */
  private record Outcome(int status, String failure) {}

  @Autowired private AuthAttemptRespondService respondService;
  @Autowired private SignatureService signatureService;
  @Autowired private TenantRepository tenantRepository;
  @Autowired private IntegrationRepository integrationRepository;
  @Autowired private EnrollmentRepository enrollmentRepository;
  @Autowired private AuthAttemptRepository authAttemptRepository;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private DataSource dataSource;

  @BeforeEach
  void resetRows() {
    TestEncryptionOperations.install();
    SECOND_CONNECTION_REQUESTS.clear();
    jdbc.execute("CREATE SEQUENCE IF NOT EXISTS ezkey_audit_log_id_seq");
    jdbc.execute(
        "TRUNCATE TABLE ezkey_audit_log, ezkey_auth_attempt, ezkey_enrollment, ezkey_integration,"
            + " ezkey_tenant RESTART IDENTITY CASCADE");
  }

  @Test
  @DisplayName("3x the pool in simultaneous bad-signature responds: 0 second connections, 0x5xx")
  void simultaneousBadSignaturesNeverWaitForASecondConnection() throws Exception {
    assertThat(dataSource.unwrap(HikariDataSource.class).getMaximumPoolSize())
        .as("the Auth API leaves Hikari's pool at its default, which is the production size")
        .isEqualTo(POOL);
    when(signatureService.validateDeviceSignature(any(), anyString(), anyString(), anyString()))
        .thenReturn(false);
    List<Integer> attempts = seed(BURST, false);
    SECOND_CONNECTION_REQUESTS.clear();

    List<Outcome> outcomes = burst(attempts);

    report("bad-signature", outcomes);
    assertThat(outcomes)
        .as("every bad signature is a state conflict, which the API answers as 409")
        .extracting(Outcome::status)
        .containsOnly(STATE_CONFLICT);
    assertThat(outcomes.stream().filter(o -> o.status() >= SERVER_ERROR).count())
        .as("5xx")
        .isZero();
    assertThat(auditRows("AUTH_ATTEMPT_RESPOND_SIGNATURE_REJECTED"))
        .as("one signature-rejected audit per respond")
        .isEqualTo(BURST);
    assertThat(statusCount(AuthAttemptStatus.READ))
        .as("a bad signature leaves the attempt READ")
        .isEqualTo(BURST);
    assertThat(statusCount(AuthAttemptStatus.INVALID)).isZero();
    assertThat(SECOND_CONNECTION_REQUESTS)
        .as("threads that asked for a second connection while holding one")
        .isEmpty();
  }

  @Test
  @DisplayName("3x the pool in simultaneous wrong-challenge responds: invalidation stays outside")
  void simultaneousWrongChallengesNeverWaitForASecondConnection() throws Exception {
    when(signatureService.validateDeviceSignature(any(), anyString(), anyString(), anyString()))
        .thenReturn(true);
    when(signatureService.signIntegrationPayload(anyString(), anyString())).thenReturn("signed");
    List<Integer> attempts = seed(BURST, true);
    SECOND_CONNECTION_REQUESTS.clear();

    List<Outcome> outcomes = burst(attempts);

    report("wrong-challenge", outcomes);
    assertThat(outcomes)
        .extracting(Outcome::status)
        .as("a wrong challenge is a signed FAILED, HTTP 200, never a 5xx")
        .containsOnly(OK);
    assertThat(outcomes.stream().filter(o -> o.status() >= SERVER_ERROR).count())
        .as("5xx")
        .isZero();
    assertThat(statusCount(AuthAttemptStatus.INVALID))
        .as("each mismatch commits INVALID")
        .isEqualTo(BURST);
    assertThat(auditRows("AUTH_ATTEMPT_RESPOND_SIGNATURE_REJECTED")).isZero();
    assertThat(SECOND_CONNECTION_REQUESTS)
        .as("threads that asked for a second connection while holding one")
        .isEmpty();
  }

  private List<Outcome> burst(List<Integer> attempts) throws Exception {
    CyclicBarrier barrier = new CyclicBarrier(BURST);
    ExecutorService executor = Executors.newFixedThreadPool(BURST);
    try {
      List<Future<Outcome>> futures = new ArrayList<>();
      for (int i = 0; i < BURST; i++) {
        Integer attemptId = attempts.get(i);
        int challengeResponse = 99;
        futures.add(
            executor.submit(() -> {
              barrier.await(10, TimeUnit.SECONDS);
              return respond(attemptId, challengeResponse);
            }));
      }
      List<Outcome> outcomes = new ArrayList<>();
      for (Future<Outcome> future : futures) {
        outcomes.add(future.get(180, TimeUnit.SECONDS));
      }
      return outcomes;
    } finally {
      executor.shutdownNow();
    }
  }

  private Outcome respond(Integer attemptId, int challengeResponse) {
    AuthAttemptRespondRequest request = new AuthAttemptRespondRequest();
    request.setAuthAttemptId(attemptId);
    request.setAuthAttemptAccepted(true);
    request.setAuthAttemptProofTokenSignedByDevice("device-signature");
    request.setAuthAttemptChallengeResponse(challengeResponse);
    try {
      AuthAttemptRespondResponse response = respondService.respond(request, null);
      if (response.getResult() != AuthenticationResult.FAILED) {
        return new Outcome(SERVER_ERROR, "result=" + response.getResult());
      }
      return new Outcome(OK, null);
    } catch (AuthAttemptStateConflictException ex) {
      return new Outcome(STATE_CONFLICT, ex.getMessage());
    } catch (RuntimeException ex) {
      return new Outcome(SERVER_ERROR, describe(ex));
    }
  }

  private List<Integer> seed(int count, boolean challenge) {
    OffsetDateTime now = OffsetDateTime.now();
    Tenant tenant = new Tenant();
    tenant.setTenantName("tenant");
    tenant.setIsSystemTenant(false);
    tenant.setActive(true);
    tenant.setCreatedAt(now);
    tenant = tenantRepository.saveAndFlush(tenant);

    Integration integration = new Integration();
    integration.setTenant(tenant);
    integration.setName("integration");
    integration.setCode("integration");
    integration.setCreatedAt(now);
    integration = integrationRepository.saveAndFlush(integration);

    List<Integer> attempts = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      Enrollment enrollment = new Enrollment();
      enrollment.setIntegrationId(integration.getId());
      enrollment.setEnrollmentName("device-" + i);
      enrollment.setStatus(EnrollmentStatus.VERIFIED);
      enrollment.setActive(true);
      enrollment.setEnrollmentProofToken("enrollment-proof-" + UUID.randomUUID());
      enrollment.setIntegrationPrivateKey("integration-private");
      enrollment.setIntegrationPublicKey("integration-public");
      enrollment.setDevicePublicKey("device-public");
      enrollment.setCreatedAt(now);
      enrollment = enrollmentRepository.saveAndFlush(enrollment);

      AuthAttempt attempt = new AuthAttempt();
      attempt.setEnrollmentId(enrollment.getEnrollmentId());
      attempt.setAuthAttemptStatus(AuthAttemptStatus.READ);
      attempt.setAuthAttemptProofToken("attempt-proof-" + UUID.randomUUID());
      attempt.setAuthAttemptChallenge(challenge ? 42 : null);
      attempt.setCreatedAt(now);
      attempt.setExpiresAt(now.plusSeconds(120));
      attempts.add(authAttemptRepository.saveAndFlush(attempt).getAuthAttemptId());
    }
    return attempts;
  }

  private int auditRows(String eventType) {
    Integer count =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM ezkey_audit_log WHERE event_type = ?", Integer.class, eventType);
    return count == null ? 0 : count;
  }

  private int statusCount(AuthAttemptStatus status) {
    Integer count =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM ezkey_auth_attempt WHERE auth_attempt_status = ?",
            Integer.class,
            status.name());
    return count == null ? 0 : count;
  }

  private void report(String scenario, List<Outcome> outcomes) throws SQLException {
    long serverErrors = outcomes.stream().filter(o -> o.status() >= SERVER_ERROR).count();
    System.out.printf(
        "RESPOND-BURST %s: responds=%d pool=%d 5xx=%d secondConnectionRequests=%d"
            + " signatureAudits=%d invalid=%d read=%d%n",
        scenario,
        outcomes.size(),
        dataSource.unwrap(HikariDataSource.class).getMaximumPoolSize(),
        serverErrors,
        SECOND_CONNECTION_REQUESTS.size(),
        auditRows("AUTH_ATTEMPT_RESPOND_SIGNATURE_REJECTED"),
        statusCount(AuthAttemptStatus.INVALID),
        statusCount(AuthAttemptStatus.READ));
    if (serverErrors > 0) {
      outcomes.stream()
          .filter(o -> o.status() >= SERVER_ERROR)
          .limit(3)
          .forEach(o -> System.out.println("RESPOND-BURST failure: " + o.failure()));
    }
  }

  private static String describe(Throwable failure) {
    StringBuilder chain = new StringBuilder();
    for (Throwable current = failure; current != null; current = current.getCause()) {
      chain.append(current.getClass().getSimpleName()).append(": ").append(current.getMessage());
      chain.append(" | ");
    }
    return chain.toString();
  }
}
