/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: HeavyActionLeasePostgresTest
 * Description: Two gates on one PostgreSQL = two Admin API replicas sharing the heavy-action lease.
 */

package org.ezkey.audit.integrity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.ezkey.audit.integrity.IntegrityHeavyCryptoGate.Holder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Cross-replica exclusion for heavy actions (#790), on a real PostgreSQL with the V41 migration.
 *
 * <p>Each {@link IntegrityHeavyCryptoGate} stands for one Admin API replica: its process-local
 * state is separate, only the lease table is shared.
 */
@Testcontainers(disabledWithoutDocker = true)
class HeavyActionLeasePostgresTest {

  @Container
  static PostgreSQLContainer postgres =
      new PostgreSQLContainer("postgres:19-alpine").withDatabaseName("ezkey_it");

  private JdbcTemplate jdbc;
  private DataSourceTransactionManager txManager;
  private final List<IntegrityHeavyCryptoGate> gates = new ArrayList<>();

  @BeforeEach
  void setUp() {
    DriverManagerDataSource ds =
        new DriverManagerDataSource(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    jdbc = new JdbcTemplate(ds);
    txManager = new DataSourceTransactionManager(ds);
    jdbc.execute("DROP TABLE IF EXISTS ezkey_heavy_action_lease");
    createLeaseTable();
  }

  private void createLeaseTable() {
    ResourceDatabasePopulator populator =
        new ResourceDatabasePopulator(
            new ClassPathResource("db/migration/V41__heavy_action_lease.sql"));
    populator.setSqlScriptEncoding(StandardCharsets.UTF_8.name());
    populator.execute(jdbc.getDataSource());
  }

  @AfterEach
  void tearDown() {
    gates.forEach(IntegrityHeavyCryptoGate::shutdown);
    gates.clear();
  }

  private IntegrityHeavyCryptoGate replica(Duration ttl) {
    IntegrityHeavyCryptoGate gate =
        new IntegrityHeavyCryptoGate(new HeavyActionLeaseStore(jdbc, txManager, ttl));
    gates.add(gate);
    return gate;
  }

  @Test
  @DisplayName("A second replica is refused while the first holds the lease, and sees its holder")
  void secondReplicaRefusedAndSeesHolder() {
    IntegrityHeavyCryptoGate nodeA = replica(HeavyActionLeaseStore.LEASE_TTL);
    IntegrityHeavyCryptoGate nodeB = replica(HeavyActionLeaseStore.LEASE_TTL);

    assertThat(nodeA.tryEnter(Holder.NIGHTLY)).isTrue();

    assertThat(nodeB.tryEnter(Holder.REPORT_GET)).isFalse();
    assertThat(nodeB.isBusy()).isTrue();
    assertThat(nodeB.holder()).isEqualTo(Holder.NIGHTLY);

    nodeA.exit(Holder.NIGHTLY);

    assertThat(nodeB.isBusy()).isFalse();
    assertThat(nodeB.tryEnter(Holder.SEAL_ARCHIVE)).isTrue();
    assertThat(nodeA.holder()).isEqualTo(Holder.SEAL_ARCHIVE);
    nodeB.exit(Holder.SEAL_ARCHIVE);
    assertThat(jdbc.queryForObject("SELECT count(*) FROM ezkey_heavy_action_lease", Long.class))
        .isZero();
  }

  @Test
  @DisplayName("Concurrent acquisitions on many replicas: exactly one wins")
  void concurrentAcquisitionHasOneWinner() throws Exception {
    int replicas = 8;
    List<IntegrityHeavyCryptoGate> nodes = new ArrayList<>();
    for (int i = 0; i < replicas; i++) {
      nodes.add(replica(HeavyActionLeaseStore.LEASE_TTL));
    }
    ExecutorService pool = Executors.newFixedThreadPool(replicas);
    try {
      List<Future<Boolean>> results = new ArrayList<>();
      for (IntegrityHeavyCryptoGate node : nodes) {
        Callable<Boolean> attempt = () -> node.tryEnter(Holder.OPERATOR_JOB);
        results.add(pool.submit(attempt));
      }
      int winners = 0;
      for (Future<Boolean> result : results) {
        if (result.get()) {
          winners++;
        }
      }
      assertThat(winners).isEqualTo(1);
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  @DisplayName("A stale lease left by a dead replica is taken over; the dead one cannot release it")
  void staleLeaseIsTakenOver() {
    IntegrityHeavyCryptoGate dead = replica(Duration.ofMillis(200));
    IntegrityHeavyCryptoGate alive = replica(Duration.ofMillis(200));
    assertThat(dead.tryEnter(Holder.OPERATOR_JOB)).isTrue();
    jdbc.update("UPDATE ezkey_heavy_action_lease SET heartbeat_at = now() - interval '1 second'");

    assertThat(alive.isBusy()).isFalse();
    assertThat(alive.tryEnter(Holder.NIGHTLY)).isTrue();

    // The late exit of the "dead" node must not delete the new holder's lease.
    dead.exit(Holder.OPERATOR_JOB);
    assertThat(alive.holder()).isEqualTo(Holder.NIGHTLY);
    assertThat(jdbc.queryForObject("SELECT holder FROM ezkey_heavy_action_lease", String.class))
        .isEqualTo("NIGHTLY");
  }

  @Test
  @DisplayName("The heartbeat keeps a held lease fresh")
  void heartbeatRefreshesHeldLease() {
    IntegrityHeavyCryptoGate node = replica(Duration.ofMillis(500));
    assertThat(node.tryEnter(Holder.NIGHTLY)).isTrue();
    jdbc.update("UPDATE ezkey_heavy_action_lease SET heartbeat_at = now() - interval '10 seconds'");

    node.refreshHeldLease();

    IntegrityHeavyCryptoGate other = replica(Duration.ofMillis(500));
    assertThat(other.tryEnter(Holder.REPORT_GET)).isFalse();
    assertThat(other.holder()).isEqualTo(Holder.NIGHTLY);
  }

  @Test
  @DisplayName("A restarted node frees its own leftover lease, never a peer's")
  void restartFreesOnlyOwnLeftoverLease() {
    IntegrityHeavyCryptoGate beforeCrash = replica(HeavyActionLeaseStore.LEASE_TTL);
    assertThat(beforeCrash.tryEnter(Holder.OPERATOR_JOB)).isTrue();

    IntegrityHeavyCryptoGate restarted = replica(HeavyActionLeaseStore.LEASE_TTL);
    restarted.releaseLeftoverLeaseOfThisNode();
    assertThat(restarted.isBusy()).isFalse();

    jdbc.update(
        "INSERT INTO ezkey_heavy_action_lease (slot_key, holder, owner_token, owner_node)"
            + " VALUES ('GLOBAL', 'OPERATOR_JOB', ?, 'peer-node')",
        UUID.randomUUID());
    restarted.releaseLeftoverLeaseOfThisNode();
    assertThat(restarted.holder()).isEqualTo(Holder.OPERATOR_JOB);
  }

  @Test
  @DisplayName("SQL failure is fail-closed: entry refused, holder read propagates the error")
  void sqlFailureIsFailClosed() {
    IntegrityHeavyCryptoGate node = replica(HeavyActionLeaseStore.LEASE_TTL);
    jdbc.execute("DROP TABLE ezkey_heavy_action_lease");

    assertThat(node.tryEnter(Holder.REPORT_GET)).isFalse();
    assertThatThrownBy(node::isBusy).isInstanceOf(DataAccessException.class);

    // The refused attempt left no local claim behind: once the store is back, entry succeeds.
    createLeaseTable();
    assertThat(node.tryEnter(Holder.REPORT_GET)).isTrue();
    node.exit(Holder.REPORT_GET);
  }

  @Test
  @DisplayName("No connection is fail-closed and leaves no stuck local claim")
  void connectionFailureIsFailClosed() {
    DataSource real = jdbc.getDataSource();
    AtomicBoolean down = new AtomicBoolean(true);
    DataSource flaky =
        new DelegatingDataSource(real) {
          @Override
          public Connection getConnection() throws SQLException {
            if (down.get()) {
              throw new SQLException("connection refused (test)");
            }
            return super.getConnection();
          }
        };
    IntegrityHeavyCryptoGate node =
        new IntegrityHeavyCryptoGate(
            new HeavyActionLeaseStore(
                new JdbcTemplate(flaky),
                new DataSourceTransactionManager(flaky),
                HeavyActionLeaseStore.LEASE_TTL));
    gates.add(node);

    assertThat(node.tryEnter(Holder.NIGHTLY)).isFalse();

    down.set(false);
    assertThat(node.isBusy()).isFalse();
    assertThat(node.tryEnter(Holder.NIGHTLY)).isTrue();
    node.exit(Holder.NIGHTLY);
  }

  @Test
  @DisplayName("Graceful shutdown releases a held lease")
  void shutdownReleasesHeldLease() {
    IntegrityHeavyCryptoGate node = replica(HeavyActionLeaseStore.LEASE_TTL);
    assertThat(node.tryEnter(Holder.OPERATOR_JOB)).isTrue();

    node.shutdown();

    assertThat(replica(HeavyActionLeaseStore.LEASE_TTL).isBusy()).isFalse();
  }

  @Test
  @DisplayName("Owner token and node are recorded for diagnostics")
  void ownerColumnsRecorded() {
    IntegrityHeavyCryptoGate node = replica(HeavyActionLeaseStore.LEASE_TTL);
    assertThat(node.tryEnter(Holder.SEAL_ARCHIVE)).isTrue();
    UUID token =
        jdbc.queryForObject("SELECT owner_token FROM ezkey_heavy_action_lease", UUID.class);
    String ownerNode =
        jdbc.queryForObject("SELECT owner_node FROM ezkey_heavy_action_lease", String.class);
    assertThat(token).isNotNull();
    assertThat(ownerNode).isNotBlank();
    node.exit(Holder.SEAL_ARCHIVE);
  }
}
