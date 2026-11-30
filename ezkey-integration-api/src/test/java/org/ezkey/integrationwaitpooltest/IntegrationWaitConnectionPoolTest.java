/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: IntegrationWaitConnectionPoolTest
 * Description: More concurrent /wait calls than the pool size hold no JDBC connection (#1603).
 */

package org.ezkey.integrationwaitpooltest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.ezkey.authattempt.domain.AuthAttemptStatus;
import org.ezkey.authattempt.domain.AuthAttemptWaitRequest;
import org.ezkey.authattempt.domain.AuthAttemptWaitResponse;
import org.ezkey.authattempt.domain.entity.AuthAttempt;
import org.ezkey.authattempt.domain.repository.AuthAttemptRepository;
import org.ezkey.authattempt.service.AuthAttemptWaitService;
import org.ezkey.config.EzkeyClockConfiguration;
import org.ezkey.integration.api.config.IntegrationOpenInViewConfig;
import org.ezkey.security.EncryptionOperationsHolder;
import org.ezkey.util.Sleeper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;

/**
 * Sends more concurrent {@code GET /api/v1/auth-attempts/{id}/wait} calls than the Hikari pool has
 * connections, through the module's real open-in-view setup, and samples the pool between polls
 * (#1603). Under open-in-view each wait kept its connection for the whole long poll and the
 * eleventh caller failed on the pool.
 *
 * <p>The controller stands in for the real one: it reads the attempt first, as the access check
 * does, then runs the real {@link AuthAttemptWaitService}. A spy {@link Sleeper} also flags any
 * pause taken while a transaction, a synchronization or a bound EntityManager is active.
 *
 * <p>In its own package, so the Integration API's component scan does not pick up its nested
 * classes. {@code spring.jpa.open-in-view} is not overridden: the module's {@code
 * application.properties} drives it.
 */
@SpringBootTest(
    classes = IntegrationWaitConnectionPoolTest.TestApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.MOCK,
    properties = {
      "spring.datasource.url=jdbc:h2:mem:waitpool;DB_CLOSE_DELAY=-1",
      "spring.datasource.driver-class-name=org.h2.Driver",
      "spring.datasource.username=sa",
      "spring.datasource.password=",
      "spring.datasource.hikari.maximum-pool-size=" + IntegrationWaitConnectionPoolTest.POOL,
      "spring.datasource.hikari.connection-timeout=500",
      "spring.jpa.hibernate.ddl-auto=create-drop",
      "spring.flyway.enabled=false"
    })
@DisplayName("Integration API long-poll wait and the database pool")
class IntegrationWaitConnectionPoolTest {

  /** Hikari's default, the Integration API's production pool size. */
  static final int POOL = 10;

  private static final int WAITERS = POOL + 2;

  /** Polls run every 2 s from each wait's start; samples sit between them. */
  private static final long[] SAMPLE_AT_MILLIS = {800, 1000, 1200, 2800, 3000, 3200};

  private static final int MAX_ACTIVE_BETWEEN_POLLS = 2;

  private static final List<String> VIOLATIONS = new CopyOnWriteArrayList<>();

  @Autowired private WebApplicationContext context;
  @Autowired private DataSource dataSource;
  @Autowired private AuthAttemptRepository authAttemptRepository;

  @BeforeEach
  void reset() {
    EncryptionOperationsHolder.clear();
    VIOLATIONS.clear();
    authAttemptRepository.deleteAll();
  }

  @Test
  @DisplayName("the pool really has the production size")
  void poolSize() {
    assertThat(dataSource).isInstanceOf(HikariDataSource.class);
    assertThat(((HikariDataSource) dataSource).getMaximumPoolSize()).isEqualTo(POOL);
  }

  @Test
  @DisplayName("more concurrent waits than the pool size hold no connection while they wait")
  void concurrentWaitsBeyondThePoolHoldNoConnection() throws Exception {
    List<Integer> ids = seedPendingAttempts(WAITERS);
    HikariPoolMXBean pool = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
    ExecutorService executor = Executors.newFixedThreadPool(WAITERS);
    try {
      List<Future<String>> outcomes = new ArrayList<>();
      long start = System.nanoTime();
      for (Integer id : ids) {
        outcomes.add(executor.submit(() -> callWait(id)));
      }
      int maxActive = 0;
      int maxAwaiting = 0;
      for (long sampleAt : SAMPLE_AT_MILLIS) {
        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        Thread.sleep(Math.max(0, sampleAt - elapsed));
        maxActive = Math.max(maxActive, pool.getActiveConnections());
        maxAwaiting = Math.max(maxAwaiting, pool.getThreadsAwaitingConnection());
      }
      boolean probeOk;
      try (Connection ignored = dataSource.getConnection()) {
        probeOk = true;
      } catch (SQLException poolExhausted) {
        probeOk = false;
      }
      List<String> results = new ArrayList<>();
      for (Future<String> outcome : outcomes) {
        results.add(outcome.get(30, TimeUnit.SECONDS));
      }
      System.out.printf(
          "INTEGRATION-WAIT-POOL waiters=%d pool=%d maxActive=%d maxAwaiting=%d probeOk=%s"
              + " violations=%s results=%s%n",
          WAITERS,
          POOL,
          maxActive,
          maxAwaiting,
          probeOk,
          VIOLATIONS.stream().distinct().toList(),
          results);

      assertThat(probeOk).as("probe connection during the waits").isTrue();
      assertThat(maxActive)
          .as("active connections between polls")
          .isLessThanOrEqualTo(MAX_ACTIVE_BETWEEN_POLLS);
      assertThat(maxAwaiting).as("threads waiting for a connection").isZero();
      assertThat(results).as("every wait ends normally").allMatch("200 timeout"::equals);
      assertThat(VIOLATIONS).as("pauses taken with a transaction or bound resource").isEmpty();
    } finally {
      executor.shutdownNow();
    }
  }

  private String callWait(Integer id) {
    try {
      MockMvc mvc = webAppContextSetup(context).build();
      var response =
          mvc.perform(get("/api/v1/auth-attempts/{id}/wait", id)).andReturn().getResponse();
      return response.getStatus() + " " + response.getContentAsString();
    } catch (Exception e) { // CHECKSTYLE IGNORE IllegalCatch
      Throwable root = e;
      while (root.getCause() != null) {
        root = root.getCause();
      }
      return root.getClass().getSimpleName() + ": " + root.getMessage();
    }
  }

  private List<Integer> seedPendingAttempts(int count) {
    OffsetDateTime now = OffsetDateTime.now();
    List<Integer> ids = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      AuthAttempt attempt = new AuthAttempt();
      attempt.setEnrollmentId(1000 + i);
      attempt.setAuthAttemptStatus(AuthAttemptStatus.PENDING);
      attempt.setAuthAttemptProofToken("proof-" + i);
      attempt.setCreatedAt(now);
      attempt.setExpiresAt(now.plusMinutes(5));
      ids.add(authAttemptRepository.save(attempt).getAuthAttemptId());
    }
    return ids;
  }

  /** Reads the attempt as the access check does, then runs the real long-poll wait. */
  @RestController
  static class WaitController {
    private final AuthAttemptRepository authAttemptRepository;
    private final AuthAttemptWaitService waitService;

    WaitController(AuthAttemptRepository authAttemptRepository, AuthAttemptWaitService service) {
      this.authAttemptRepository = authAttemptRepository;
      this.waitService = service;
    }

    @GetMapping("/api/v1/auth-attempts/{id}/wait")
    String waitForResponse(@PathVariable("id") Integer id) {
      authAttemptRepository.findById(id).orElseThrow();
      AuthAttemptWaitResponse response =
          waitService.waitForResponse(id, new AuthAttemptWaitRequest(4, 2));
      return Boolean.TRUE.equals(response.getTimeoutReached()) ? "timeout" : response.getStatus();
    }
  }

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @EntityScan(basePackageClasses = AuthAttempt.class)
  @EnableJpaRepositories(basePackageClasses = AuthAttemptRepository.class)
  @Import({
    IntegrationOpenInViewConfig.class,
    AuthAttemptWaitService.class,
    EzkeyClockConfiguration.class
  })
  static class TestApplication {

    @Bean
    WaitController waitController(
        AuthAttemptRepository authAttemptRepository, AuthAttemptWaitService waitService) {
      return new WaitController(authAttemptRepository, waitService);
    }

    @Bean
    @Primary
    Sleeper spySleeper() {
      return millis -> {
        if (TransactionSynchronizationManager.isActualTransactionActive()
            || TransactionSynchronizationManager.isSynchronizationActive()
            || !TransactionSynchronizationManager.getResourceMap().isEmpty()) {
          VIOLATIONS.add(
              "tx="
                  + TransactionSynchronizationManager.isActualTransactionActive()
                  + " sync="
                  + TransactionSynchronizationManager.isSynchronizationActive()
                  + " resources="
                  + TransactionSynchronizationManager.getResourceMap().values().stream()
                      .map(resource -> resource.getClass().getSimpleName())
                      .toList());
        }
        Thread.sleep(millis);
      };
    }
  }
}
