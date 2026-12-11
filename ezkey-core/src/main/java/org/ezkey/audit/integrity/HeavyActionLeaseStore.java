/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Component: HeavyActionLeaseStore
 * Description: PostgreSQL single-row lease behind the heavy-action gate (cross-replica, #790).
 */

package org.ezkey.audit.integrity;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Reads and writes the one-row {@code ezkey_heavy_action_lease} table (Flyway V41).
 *
 * <p>Every write runs in a short transaction of its own ({@code REQUIRES_NEW}) so the lease is
 * visible to the other replicas at once and never rolls back with a caller's transaction. The
 * holder read joins the caller's transaction instead: the Integrity screen polls it, and a second
 * pool connection per poll could exhaust the pool. A failing read propagates (ADR-0020: the caller
 * does not go on in an aborted transaction). The acquisition race is settled in SQL with {@code ON
 * CONFLICT DO NOTHING} (ADR-0020). Staleness is judged on the database clock, so replica clock skew
 * does not matter.
 *
 * <p>Only the Admin API calls it (through {@link IntegrityHeavyCryptoGate}); Auth and Integration
 * load the bean but never touch the table, and get no grant on it.
 *
 * @since 2026
 */
@Component
public class HeavyActionLeaseStore {

  /** A lease whose heartbeat is older than this may be taken over (holder presumed dead). */
  public static final Duration LEASE_TTL = Duration.ofMinutes(2);

  static final String SLOT_KEY = "GLOBAL";

  private static final String DELETE_STALE =
      "DELETE FROM ezkey_heavy_action_lease WHERE slot_key = ?"
          + " AND heartbeat_at < now() - make_interval(secs => ?)";

  private static final String INSERT =
      "INSERT INTO ezkey_heavy_action_lease (slot_key, holder, owner_token, owner_node)"
          + " VALUES (?, ?, ?, ?) ON CONFLICT (slot_key) DO NOTHING";

  private static final String DELETE_OWN =
      "DELETE FROM ezkey_heavy_action_lease WHERE slot_key = ? AND owner_token = ?";

  private static final String DELETE_NODE =
      "DELETE FROM ezkey_heavy_action_lease WHERE slot_key = ? AND owner_node = ?";

  private static final String REFRESH =
      "UPDATE ezkey_heavy_action_lease SET heartbeat_at = now()"
          + " WHERE slot_key = ? AND owner_token = ?";

  private static final String SELECT_HOLDER =
      "SELECT holder FROM ezkey_heavy_action_lease WHERE slot_key = ?"
          + " AND heartbeat_at >= now() - make_interval(secs => ?)";

  private final JdbcTemplate jdbcTemplate;
  private final TransactionTemplate ownTransaction;
  private final Duration ttl;

  /**
   * Spring constructor (TTL {@link #LEASE_TTL}).
   *
   * @param jdbcTemplate JDBC access
   * @param transactionManager transaction manager for the {@code REQUIRES_NEW} writes
   */
  @Autowired
  public HeavyActionLeaseStore(
      JdbcTemplate jdbcTemplate, PlatformTransactionManager transactionManager) {
    this(jdbcTemplate, transactionManager, LEASE_TTL);
  }

  /**
   * Test constructor with an explicit TTL.
   *
   * @param jdbcTemplate JDBC access
   * @param transactionManager transaction manager for the {@code REQUIRES_NEW} writes
   * @param ttl staleness threshold
   */
  HeavyActionLeaseStore(
      JdbcTemplate jdbcTemplate, PlatformTransactionManager transactionManager, Duration ttl) {
    this.jdbcTemplate = jdbcTemplate;
    this.ownTransaction = new TransactionTemplate(transactionManager);
    this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    this.ttl = ttl;
  }

  /**
   * Takes the lease when it is free or stale.
   *
   * @param holder intended holder
   * @param ownerToken token of this acquisition (needed to release or refresh it)
   * @param ownerNode node name, for diagnostics only
   * @return true when this call now holds the lease
   */
  public boolean tryAcquire(
      IntegrityHeavyCryptoGate.Holder holder, UUID ownerToken, String ownerNode) {
    Integer inserted =
        ownTransaction.execute(_ -> {
          jdbcTemplate.update(DELETE_STALE, SLOT_KEY, ttlSeconds());
          return jdbcTemplate.update(INSERT, SLOT_KEY, holder.name(), ownerToken, ownerNode);
        });
    return inserted != null && inserted == 1;
  }

  /**
   * Releases the lease when this token still holds it.
   *
   * @param ownerToken token returned to the acquirer
   * @return true when a row was deleted
   */
  public boolean release(UUID ownerToken) {
    Integer deleted =
        ownTransaction.execute(_ -> jdbcTemplate.update(DELETE_OWN, SLOT_KEY, ownerToken));
    return deleted != null && deleted == 1;
  }

  /**
   * Deletes a lease that a previous run of this node left behind (crash, kill).
   *
   * @param ownerNode this node's name
   * @return true when a leftover lease was deleted
   */
  public boolean releaseLeftoverOfNode(String ownerNode) {
    Integer deleted =
        ownTransaction.execute(_ -> jdbcTemplate.update(DELETE_NODE, SLOT_KEY, ownerNode));
    return deleted != null && deleted == 1;
  }

  /**
   * Refreshes the heartbeat when this token still holds the lease.
   *
   * @param ownerToken token returned to the acquirer
   * @return false when the lease was lost (expired and taken over, or deleted)
   */
  public boolean refresh(UUID ownerToken) {
    Integer updated =
        ownTransaction.execute(_ -> jdbcTemplate.update(REFRESH, SLOT_KEY, ownerToken));
    return updated != null && updated == 1;
  }

  /**
   * Current live holder on any replica.
   *
   * @return holder, or empty when the lease is free or stale
   */
  public Optional<IntegrityHeavyCryptoGate.Holder> currentHolder() {
    List<String> rows =
        jdbcTemplate.queryForList(SELECT_HOLDER, String.class, SLOT_KEY, ttlSeconds());
    if (rows.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(IntegrityHeavyCryptoGate.Holder.valueOf(rows.get(0)));
  }

  private double ttlSeconds() {
    return ttl.toMillis() / 1000.0;
  }
}
