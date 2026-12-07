/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AdminLoginBurstPostgresTest
 * Description: Simultaneous admin logins never hold one connection while asking for a second.
 */

package org.ezkey.admin.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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
import org.ezkey.admin.config.AdminBrowserSessionCookieProperties;
import org.ezkey.admin.config.AdminRateLimitProperties;
import org.ezkey.admin.config.AdminRecoveryProperties;
import org.ezkey.admin.config.AdminSecurityProperties;
import org.ezkey.admin.config.TrustedProxyProperties;
import org.ezkey.admin.constants.AdminAuditConstants;
import org.ezkey.admin.controller.AdminAuthController;
import org.ezkey.admin.security.AdminCsrfTokenService;
import org.ezkey.admin.security.AdminLoginResponseFloor;
import org.ezkey.admin.security.AdminRateLimitFilter;
import org.ezkey.admin.security.AdminSessionCookieService;
import org.ezkey.admin.security.AdminWaitLimiter;
import org.ezkey.alert.domain.entity.Alert;
import org.ezkey.alert.repository.AlertRepository;
import org.ezkey.alert.service.AlertService;
import org.ezkey.audit.domain.entity.AuditLog;
import org.ezkey.audit.domain.repository.AuditLogRepository;
import org.ezkey.audit.integrity.AuditChainCheckpointRepository;
import org.ezkey.audit.integrity.AuditHmacService;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.config.EzkeyCoreProperties;
import org.ezkey.config.QrCodeProperties;
import org.ezkey.enrollment.domain.EnrollmentStatus;
import org.ezkey.enrollment.domain.entity.Enrollment;
import org.ezkey.enrollment.domain.repository.EnrollmentRepository;
import org.ezkey.exception.AuthenticationExceptionHandler;
import org.ezkey.exception.GlobalExceptionHandler;
import org.ezkey.exception.ValidationExceptionHandler;
import org.ezkey.exception.auth.AuthAttemptPendingExistsException;
import org.ezkey.integration.domain.entity.EzkeyAdmin;
import org.ezkey.integration.domain.entity.Integration;
import org.ezkey.integration.domain.entity.Tenant;
import org.ezkey.integration.domain.repository.EzkeyAdminRepository;
import org.ezkey.integration.domain.repository.IntegrationRepository;
import org.ezkey.integration.domain.repository.TenantRepository;
import org.ezkey.security.EncryptionOperationsHolder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Releases three times the Hikari pool in simultaneous admin logins through a barrier, against the
 * real controller, services, audit log and PostgreSQL (#1603 N3).
 *
 * <p>The pool keeps the Admin API's settings (Hikari defaults: 10 connections, 30 s connection
 * timeout). A request that held its transaction's connection while it asked for a second (a {@code
 * REQUIRES_NEW} write nested in the login lookup, or in {@code prepareWait}) deadlocks the pool
 * once ten do so at once: the API stalls for the connection timeout, then answers 500. The data
 * source wrapper records every request for a second connection by a thread that already holds one.
 * This is the barrier for that nesting: {@code AnonymousAdminAuthTransactionGuardTest} only reads
 * {@code @Transactional} and cannot see a call inside {@code inTransaction}.
 *
 * @since 2026
 */
@SpringBootTest(
    classes = {
      AdminAuthServiceSessionIssuancePostgresTest.TestConfiguration.class,
      AdminLoginBurstPostgresTest.AuditConfiguration.class
    },
    webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers(disabledWithoutDocker = true)
class AdminLoginBurstPostgresTest {

  /** Hikari's default pool size, which the Admin API does not override. */
  private static final int POOL = 10;

  private static final int BURST = 3 * POOL;

  private static final String LOGIN = "/api/v1/admin/auth/login";
  private static final String WAIT = "/api/v1/admin/auth/passwordless-wait";
  private static final String CANCEL = "/api/v1/admin/auth/passwordless-cancel";

  private static final List<String> SECOND_CONNECTION_REQUESTS = new CopyOnWriteArrayList<>();

  private static final ThreadLocal<int[]> HELD = ThreadLocal.withInitial(() -> new int[1]);

  @Container @ServiceConnection
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:19-alpine").withDatabaseName("ezkey_login_burst");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("spring.jpa.hibernate.ddl-auto", () -> "create");
    registry.add("spring.flyway.enabled", () -> "false");
    registry.add("spring.sql.init.mode", () -> "never");
    registry.add("spring.jpa.open-in-view", () -> "false");
  }

  /** Audit log on PostgreSQL, and the data source wrapper that spots a second connection. */
  @Configuration
  @EntityScan(basePackageClasses = {AuditLog.class, Alert.class})
  @EnableJpaRepositories(basePackageClasses = {AuditLogRepository.class, AlertRepository.class})
  @Import({AuditLogService.class, AlertService.class})
  static class AuditConfiguration {

    @Bean
    AuditChainCheckpointRepository auditChainCheckpointRepository() {
      return mock(AuditChainCheckpointRepository.class);
    }

    @Bean
    AuditHmacService auditHmacService() {
      return mock(AuditHmacService.class);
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

  private record Outcome(int status, String failure, JsonNode body) {}

  @Autowired private AdminAuthService authService;
  @Autowired private AuditLogService auditLogService;
  @Autowired private EzkeyCoreProperties coreProperties;
  @Autowired private TenantRepository tenantRepository;
  @Autowired private IntegrationRepository integrationRepository;
  @Autowired private EnrollmentRepository enrollmentRepository;
  @Autowired private EzkeyAdminRepository adminRepository;
  @Autowired private TransactionTemplate tx;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private DataSource dataSource;

  private final ObjectMapper json = new ObjectMapper();
  private MockMvc mockMvc;

  @BeforeEach
  void setUp() {
    EncryptionOperationsHolder.clear();
    SECOND_CONNECTION_REQUESTS.clear();
    coreProperties.getAuthAttempt().setTtlSeconds(4);
    jdbc.execute("CREATE SEQUENCE IF NOT EXISTS ezkey_audit_log_id_seq");
    // The partial unique index of V11, which the alert upsert's ON CONFLICT needs.
    jdbc.execute(
        "CREATE UNIQUE INDEX IF NOT EXISTS ux_alert_open_dedupe ON ezkey_alert (dedupe_key)"
            + " WHERE status = 'OPEN'");
    jdbc.execute(
        "TRUNCATE TABLE ezkey_audit_log, ezkey_admin_tokens, ezkey_auth_attempt, ezkey_admin,"
            + " ezkey_enrollment, ezkey_integration, ezkey_tenant, ezkey_alert RESTART IDENTITY"
            + " CASCADE");

    AdminRateLimitProperties rateLimitProperties = new AdminRateLimitProperties();
    rateLimitProperties.setEnabled(false);
    AdminAuthController controller =
        new AdminAuthController(
            authService,
            mock(AdminProvisioningService.class),
            mock(AdminRecoveryService.class),
            auditLogService,
            new AdminRateLimitFilter(
                rateLimitProperties, new TrustedProxyProperties(), new SimpleMeterRegistry()),
            mock(AdminRecoveryProperties.class),
            adminRepository,
            mock(AdminBrowserSessionCookieProperties.class),
            mock(AdminSessionCookieService.class),
            mock(AdminCsrfTokenService.class),
            new QrCodePayloadService(new QrCodeProperties()),
            new AdminLoginResponseFloor(
                Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), _ -> {}, new AdminSecurityProperties()),
            new AdminWaitLimiter(new AdminSecurityProperties(), new SimpleMeterRegistry()));
    mockMvc =
        MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(
                new AuthenticationExceptionHandler(),
                new GlobalExceptionHandler(),
                new ValidationExceptionHandler())
            .build();
  }

  @Test
  @DisplayName("3x the pool in simultaneous logins, decoy and real, then cancels")
  void simultaneousTwoCallLoginsNeverWaitForASecondConnection() throws Exception {
    List<String> real = seedAdmins(BURST / 2);

    List<Outcome> logins =
        burst(i -> {
          String username = i % 2 == 0 ? real.get(i / 2) : "ghost-" + i;
          return "{\"username\":\"%s\"}".formatted(username);
        });

    List<Outcome> cancels = new ArrayList<>();
    for (Outcome login : logins) {
      if (login.status() == 200) {
        cancels.add(
            perform(
                CANCEL,
                "{\"authAttemptId\":%d,\"waiterSecret\":\"%s\"}"
                    .formatted(
                        login.body().get("authAttemptId").asInt(),
                        login.body().get("waiterSecret").asText()),
                "192.0.2.250"));
      }
    }

    report("two-call", logins);
    assertNoPoolFailure("two-call logins", logins);
    assertThat(logins).extracting(Outcome::status).containsOnly(200);
    assertThat(cancels).extracting(Outcome::status).containsOnly(204);
    assertThat(auditRows(AdminAuditConstants.LOGIN_REFUSED_BEFORE_MFA))
        .as("one refusal audit per decoy login")
        .isEqualTo(BURST / 2);
    assertThat(auditRows(AdminAuditConstants.LOGIN_MFA_REQUESTED))
        .as("one MFA-request audit per real login")
        .isEqualTo(BURST / 2);
    assertThat(SECOND_CONNECTION_REQUESTS)
        .as("threads that asked for a second connection while holding one")
        .isEmpty();
  }

  @Test
  @DisplayName("3x the pool in simultaneous passwordless-waits")
  void simultaneousPasswordlessWaitsNeverWaitForASecondConnection() throws Exception {
    assertThat(dataSource.unwrap(HikariDataSource.class).getMaximumPoolSize())
        .as("the Admin API leaves Hikari's pool at its default, which is the production size")
        .isEqualTo(POOL);
    List<String> real = seedAdmins(BURST);
    List<Outcome> opened = new ArrayList<>();
    for (int i = 0; i < BURST; i++) {
      opened.add(
          perform(LOGIN, "{\"username\":\"%s\"}".formatted(real.get(i)), "203.0.113." + (i + 1)));
    }
    assertThat(opened).extracting(Outcome::status).containsOnly(200);
    assertThat(SECOND_CONNECTION_REQUESTS).as("the logins that open the attempts").isEmpty();

    List<Outcome> waits =
        burst(
            WAIT,
            i ->
                "{\"authAttemptId\":%d,\"challengeCode\":%d,\"waiterSecret\":\"%s\"}"
                    .formatted(
                        opened.get(i).body().get("authAttemptId").asInt(),
                        opened.get(i).body().get("challengeCode").asInt(),
                        opened.get(i).body().get("waiterSecret").asText()));

    report("passwordless-wait", waits);
    assertNoPoolFailure("passwordless-waits", waits);
    assertThat(waits)
        .as("nobody answers: every wait ends as an expired (400) or timed-out (408) attempt")
        .extracting(Outcome::status)
        .isSubsetOf(400, 408);
    assertThat(SECOND_CONNECTION_REQUESTS)
        .as("threads that asked for a second connection while holding one")
        .isEmpty();
  }

  @Test
  @DisplayName("logins past the cap, real and decoy alike: same 409s, one alert, one connection")
  void loginsAtTheCapAnswerAlikeAndRaiseTheAlertOnOneConnection() throws Exception {
    List<String> real = seedAdmins(3);
    List<String> ghosts = List.of("ghost-a", "ghost-b", "ghost-c");

    // 5 logins per name against a cap of 3, all released at once.
    List<Outcome> logins =
        burst(i -> {
          List<String> names = i % 2 == 0 ? real : ghosts;
          return "{\"username\":\"%s\"}".formatted(names.get((i / 2) % 3));
        });

    report("cap", logins);
    assertNoPoolFailure("logins at the cap", logins);
    for (int parity = 0; parity < 2; parity++) {
      int first = parity;
      List<Integer> statuses =
          java.util.stream.IntStream.range(0, BURST)
              .filter(i -> i % 2 == first)
              .mapToObj(i -> logins.get(i).status())
              .toList();
      assertThat(statuses).filteredOn(status -> status == 200).hasSize(9);
      assertThat(statuses).filteredOn(status -> status == 409).hasSize(6);
    }
    assertThat(logins)
        .filteredOn(outcome -> outcome.status() == 409)
        .extracting(outcome -> outcome.body().get("type").asText())
        .containsOnly(AuthAttemptPendingExistsException.TYPE);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM ezkey_alert WHERE alert_type = 'AUTH_ATTEMPT_CAP_REACHED'",
                Integer.class))
        .as("one open alert per real account at the cap, none for decoys")
        .isEqualTo(3);
    assertThat(auditRows(AdminAuditConstants.LOGIN_REFUSED_ATTEMPT_CAP))
        .as("one audit entry per refused login of a real account")
        .isEqualTo(6);
    assertThat(SECOND_CONNECTION_REQUESTS)
        .as("threads that asked for a second connection while holding one")
        .isEmpty();
  }

  /** Request body for request {@code i} of the burst. */
  @FunctionalInterface
  private interface LoginBody {
    String forLogin(int i);
  }

  private List<Outcome> burst(LoginBody body) throws Exception {
    return burst(LOGIN, body);
  }

  private List<Outcome> burst(String path, LoginBody body) throws Exception {
    CyclicBarrier barrier = new CyclicBarrier(BURST);
    ExecutorService executor = Executors.newFixedThreadPool(BURST);
    try {
      List<Future<Outcome>> futures = new ArrayList<>();
      for (int i = 0; i < BURST; i++) {
        String request = body.forLogin(i);
        String clientIp = "198.51.100." + (i + 1);
        futures.add(
            executor.submit(() -> {
              barrier.await(10, TimeUnit.SECONDS);
              return perform(path, request, clientIp);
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

  private Outcome perform(String path, String body, String clientIp) {
    try {
      MvcResult result =
          mockMvc
              .perform(
                  post(path)
                      .contentType(APPLICATION_JSON)
                      .content(body)
                      .with(request -> {
                        request.setRemoteAddr(clientIp);
                        return request;
                      }))
              .andReturn();
      MockHttpServletResponse response = result.getResponse();
      String content = response.getContentAsString();
      return new Outcome(
          response.getStatus(),
          describe(result.getResolvedException()),
          content.isEmpty() ? null : json.readTree(content));
    } catch (Exception unhandled) {
      return new Outcome(500, describe(unhandled), null);
    }
  }

  private static String describe(Throwable failure) {
    StringBuilder chain = new StringBuilder();
    for (Throwable t = failure; t != null; t = t.getCause()) {
      chain.append(t.getClass().getSimpleName()).append(": ").append(t.getMessage()).append(" | ");
    }
    return chain.toString();
  }

  private void report(String scenario, List<Outcome> outcomes) throws SQLException {
    long serverErrors = outcomes.stream().filter(o -> o.status() >= 500).count();
    System.out.printf(
        "LOGIN-BURST %s: logins=%d pool=%d 5xx=%d refusalAudits=%d mfaAudits=%d"
            + " secondConnectionRequests=%d poolActiveNow=%d%n",
        scenario,
        outcomes.size(),
        dataSource.unwrap(HikariDataSource.class).getMaximumPoolSize(),
        serverErrors,
        auditRows(AdminAuditConstants.LOGIN_REFUSED_BEFORE_MFA),
        auditRows(AdminAuditConstants.LOGIN_MFA_REQUESTED),
        SECOND_CONNECTION_REQUESTS.size(),
        dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean().getActiveConnections());
  }

  private static void assertNoPoolFailure(String scenario, List<Outcome> outcomes) {
    assertThat(outcomes).as("%s: no server error", scenario).noneMatch(o -> o.status() >= 500);
    assertThat(outcomes)
        .as("%s: no request failed on the pool", scenario)
        .noneMatch(o -> o.failure().contains("Connection is not available"));
  }

  private int auditRows(String eventAction) {
    Integer count =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM ezkey_audit_log WHERE event_action = ?",
            Integer.class,
            eventAction);
    return count == null ? 0 : count;
  }

  private List<String> seedAdmins(int count) {
    return tx.execute(_ -> {
      OffsetDateTime now = OffsetDateTime.now();
      Tenant system = new Tenant();
      system.setTenantName("system");
      system.setIsSystemTenant(true);
      system.setActive(true);
      system.setCreatedAt(now);
      system = tenantRepository.saveAndFlush(system);
      Integration integration = new Integration();
      integration.setTenant(system);
      integration.setName("admin-mfa");
      integration.setCode("admin-mfa");
      integration.setIsSystemIntegration(true);
      integration.setCreatedAt(now);
      integration = integrationRepository.saveAndFlush(integration);
      List<String> usernames = new ArrayList<>();
      for (int i = 0; i < count; i++) {
        Enrollment enrollment = new Enrollment();
        enrollment.setIntegrationId(integration.getId());
        enrollment.setEnrollmentName("burst-device-" + i);
        enrollment.setStatus(EnrollmentStatus.VERIFIED);
        enrollment.setActive(true);
        enrollment.setEnrollmentProofToken("enrollment-proof-" + UUID.randomUUID());
        enrollment.setIntegrationPrivateKey("integration-private");
        enrollment.setIntegrationPublicKey("integration-public");
        enrollment.setDevicePublicKey("device-public");
        enrollment.setCreatedAt(now);
        enrollment.setVerifiedAt(now);
        enrollment = enrollmentRepository.saveAndFlush(enrollment);
        EzkeyAdmin admin = new EzkeyAdmin();
        admin.setUsername("burst-admin-" + i);
        admin.setAdminType(EzkeyAdmin.AdminType.GLOBAL_ADMIN);
        admin.setEnrollment(enrollment);
        admin.setCreatedAt(now);
        admin.setActive(true);
        admin.setLifecycleStatus(EzkeyAdmin.AdminLifecycleStatus.ACTIVE);
        usernames.add(adminRepository.saveAndFlush(admin).getUsername());
      }
      return usernames;
    });
  }
}
