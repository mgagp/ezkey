/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Component: IntegrityHeavyCryptoGate
 * Description: Single-flight gate for heavy actions, backed by a DB lease across replicas (#790).
 */

package org.ezkey.audit.integrity;

import jakarta.annotation.PreDestroy;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;

/**
 * Single-flight gate for heavy actions (Integrity nightly, report GETs, seal-archive pre-verify,
 * operator async jobs, re-encryption batch creation), shared by every Admin API replica. The name
 * predates the re-encryption holder (#791); the gate is the general heavy-action slot of #789.
 *
 * <p><b>Authority (#790):</b> the one-row {@code ezkey_heavy_action_lease} table ({@link
 * HeavyActionLeaseStore}). A process-local {@link AtomicReference} stays in front as a fast path
 * and remembers this node's acquisition token. The holder refreshes the lease every {@value
 * #HEARTBEAT_MILLIS} ms on a daemon thread of its own (not the Spring scheduler: admin-api runs a
 * single scheduler thread, which the nightly validation occupies while it holds the gate); a lease
 * left by a crashed node goes stale after {@link HeavyActionLeaseStore#LEASE_TTL} and can be taken
 * over.
 *
 * <p><b>Fail-closed:</b> when the lease store errors (SQL error or no connection), {@link
 * #tryEnter} refuses (the heavy action is never run unguarded), and {@link #isBusy} / {@link
 * #holder} propagate the error to the caller (the global handlers answer it; no heavy action
 * starts). A lease lost during a long action (missed heartbeats past the TTL) logs WARN and the
 * action completes: the next acquirer may then overlap it, which is observable and bounded by the
 * TTL.
 *
 * <p>Checkpoint creation keeps its own short ShedLock and is intentionally not held behind this
 * gate (blocking checkpoints for a long verify would starve the audit-chain heartbeat). The
 * cross-replica "nightly running" banner is still read from {@code ezkey_shedlock}.
 *
 * <p>The no-argument constructor builds a process-local gate (unit tests only).
 *
 * @since 2026
 */
@Component
public class IntegrityHeavyCryptoGate {

  /** Heartbeat period for a held lease; well under {@link HeavyActionLeaseStore#LEASE_TTL}. */
  static final long HEARTBEAT_MILLIS = 20_000L;

  private static final Logger logger = LoggerFactory.getLogger(IntegrityHeavyCryptoGate.class);

  /**
   * Who holds the heavy-action gate.
   *
   * @since 2026
   */
  public enum Holder {
    /** Nightly scheduled validation batch. */
    NIGHTLY,
    /**
     * Retired in #784: no synchronous report GET remains. Kept so existing lease rows and the
     * {@code chk_heavy_action_lease_holder} constraint stay valid.
     */
    REPORT_GET,
    /**
     * Synchronous seal-archive pre-verification ({@code POST …/lifecycle/seal-archive}).
     *
     * <p>The only synchronous path that holds the gate; busy callers see {@code SEAL_ARCHIVE}.
     */
    SEAL_ARCHIVE,
    /** Operator Integrity async job (VERIFY_* or RUN_VALIDATION). */
    OPERATOR_JOB,
    /**
     * Re-encryption target discovery and batch creation (operator triggers in the background, or
     * the scheduled run), #791.
     */
    REENCRYPTION
  }

  /** This node's acquisition. */
  private record Lease(Holder holder, UUID token) {}

  private final AtomicReference<Lease> local = new AtomicReference<>();
  private final HeavyActionLeaseStore store;
  private final String nodeName;
  private ScheduledExecutorService heartbeat;

  /** Process-local gate without a lease store (unit tests). */
  public IntegrityHeavyCryptoGate() {
    this(null);
  }

  /**
   * Gate backed by the cross-replica lease.
   *
   * @param store lease store; {@code null} keeps the gate process-local
   */
  @Autowired
  public IntegrityHeavyCryptoGate(HeavyActionLeaseStore store) {
    this.store = store;
    this.nodeName = resolveNodeName();
  }

  /** Starts the heartbeat thread on the first acquisition (Auth and Integration never get one). */
  private synchronized void ensureHeartbeatStarted() {
    if (heartbeat != null) {
      return;
    }
    heartbeat =
        Executors.newSingleThreadScheduledExecutor(runnable -> {
          Thread thread = new Thread(runnable, "heavy-action-lease-heartbeat");
          thread.setDaemon(true);
          return thread;
        });
    heartbeat.scheduleWithFixedDelay(
        this::refreshHeldLease, HEARTBEAT_MILLIS, HEARTBEAT_MILLIS, TimeUnit.MILLISECONDS);
  }

  /**
   * On graceful shutdown, releases a lease this node still holds (peers need not wait for the TTL),
   * then stops the heartbeat thread.
   */
  @PreDestroy
  public synchronized void shutdown() {
    Lease current = local.get();
    if (current != null && store != null) {
      try {
        store.release(current.token());
      } catch (DataAccessException | TransactionException ex) {
        logger.warn(
            "Heavy-action lease release at shutdown failed; it expires after the TTL: {}",
            ex.getClass().getSimpleName());
      }
    }
    if (heartbeat != null) {
      heartbeat.shutdownNow();
    }
  }

  /**
   * Attempts to enter the heavy-action critical section as {@code h}, without waiting.
   *
   * @param h intended holder (must not be null)
   * @return true if this caller owns the gate on every replica
   */
  public boolean tryEnter(Holder h) {
    if (h == null) {
      throw new IllegalArgumentException("holder must not be null");
    }
    Lease lease = new Lease(h, UUID.randomUUID());
    if (!local.compareAndSet(null, lease)) {
      return false;
    }
    if (store == null) {
      return true;
    }
    boolean acquired = false;
    try {
      acquired = store.tryAcquire(h, lease.token(), nodeName);
    } catch (DataAccessException | TransactionException ex) {
      logger.warn(
          "Heavy-action lease store unavailable; refusing {} (fail-closed): {}",
          h,
          ex.getClass().getSimpleName());
    } finally {
      if (!acquired) {
        local.compareAndSet(lease, null);
      }
    }
    if (acquired) {
      ensureHeartbeatStarted();
    }
    return acquired;
  }

  /**
   * Releases the gate when still held by {@code h} on this node.
   *
   * <p>A mismatched or empty holder logs WARN and does not clear another owner's claim. A lease
   * store error logs WARN; the lease then expires after its TTL.
   *
   * @param h holder that acquired the gate
   */
  public void exit(Holder h) {
    if (h == null) {
      throw new IllegalArgumentException("holder must not be null");
    }
    Lease current = local.get();
    if (current == null || current.holder() != h) {
      logger.warn(
          "Heavy-action gate exit mismatch: expected holder={}, actual={}",
          h,
          current == null ? null : current.holder());
      return;
    }
    if (store != null) {
      try {
        if (!store.release(current.token())) {
          logger.warn("Heavy-action lease for {} was already lost before release", h);
        }
      } catch (DataAccessException | TransactionException ex) {
        logger.warn(
            "Heavy-action lease release failed for {}; it expires after the TTL: {}",
            h,
            ex.getClass().getSimpleName());
      }
    }
    local.compareAndSet(current, null);
  }

  /**
   * Whether the gate is held on any replica.
   *
   * <p>Reads the lease in the caller's transaction (no second pool connection). A store error
   * propagates (fail-closed: the caller stops; never reported as free).
   *
   * @return true when busy
   */
  public boolean isBusy() {
    return holder() != null;
  }

  /**
   * Current holder on any replica, or null when idle.
   *
   * <p>A store error propagates (see {@link #isBusy}).
   *
   * @return holder or null
   */
  public Holder holder() {
    Lease current = local.get();
    if (current != null) {
      return current.holder();
    }
    if (store == null) {
      return null;
    }
    return store.currentHolder().orElse(null);
  }

  /**
   * At startup, frees a lease that a previous run of this node left behind (crash or kill), so a
   * restarted single node does not wait for the TTL. Nodes are told apart by host name; two
   * replicas must not share one. Admin API only (Auth and Integration have no grant).
   */
  public void releaseLeftoverLeaseOfThisNode() {
    if (store == null || local.get() != null) {
      return;
    }
    try {
      if (store.releaseLeftoverOfNode(nodeName)) {
        logger.warn("Freed a heavy-action lease left by a previous run of this node");
      }
    } catch (DataAccessException | TransactionException ex) {
      logger.warn(
          "Could not free a leftover heavy-action lease; it expires after the TTL: {}",
          ex.getClass().getSimpleName());
    }
  }

  /** Keeps this node's lease alive while it runs a long action (no-op when nothing is held). */
  void refreshHeldLease() {
    Lease current = local.get();
    if (current == null || store == null) {
      return;
    }
    try {
      if (!store.refresh(current.token()) && local.get() == current) {
        logger.warn(
            "Heavy-action lease for {} was lost (stale past the TTL); another replica may start"
                + " a heavy action before this one ends",
            current.holder());
      }
    } catch (RuntimeException ex) { // CHECKSTYLE IGNORE IllegalCatch
      // Never let an exception cancel the periodic task: the next tick retries.
      logger.warn(
          "Heavy-action lease heartbeat failed for {}: {}",
          current.holder(),
          ex.getClass().getSimpleName());
    }
  }

  private static String resolveNodeName() {
    try {
      return InetAddress.getLocalHost().getHostName();
    } catch (UnknownHostException ex) {
      return "unknown";
    }
  }
}
