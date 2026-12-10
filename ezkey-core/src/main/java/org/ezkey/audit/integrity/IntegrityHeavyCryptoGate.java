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
import java.util.Optional;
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

/**
 * Single-flight gate for heavy actions (Integrity nightly, report GETs, seal-archive pre-verify,
 * operator async jobs), shared by every Admin API replica.
 *
 * <p><b>Authority (#790):</b> the one-row {@code ezkey_heavy_action_lease} table ({@link
 * HeavyActionLeaseStore}). A process-local {@link AtomicReference} stays in front as a fast path
 * and remembers this node's acquisition token. The holder refreshes the lease every {@value
 * #HEARTBEAT_MILLIS} ms on a daemon thread of its own (not the Spring scheduler: admin-api runs a
 * single scheduler thread, which the nightly validation occupies while it holds the gate); a lease
 * left by a crashed node goes stale after {@link HeavyActionLeaseStore#LEASE_TTL} and can be taken
 * over.
 *
 * <p><b>Fail-closed:</b> when the lease store errors, {@link #tryEnter} refuses (the heavy action
 * is never run unguarded) and {@link #isBusy} answers busy. A lease lost during a long action
 * (missed heartbeats past the TTL) logs WARN and the action completes: the next acquirer may then
 * overlap it, which is observable and bounded by the TTL.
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
    /** Synchronous report GET (chain / entry / retroactive). */
    REPORT_GET,
    /**
     * Synchronous seal-archive pre-verification ({@code POST …/lifecycle/seal-archive}).
     *
     * <p>Distinct from {@link #REPORT_GET} so operators can see which sync path holds the gate.
     */
    SEAL_ARCHIVE,
    /** Operator Integrity async job (VERIFY_* or RUN_VALIDATION). */
    OPERATOR_JOB
  }

  /** This node's acquisition. */
  private record Lease(Holder holder, UUID token) {}

  private final AtomicReference<Lease> local = new AtomicReference<>();
  private final HeavyActionLeaseStore store;
  private final String nodeName;
  private final ScheduledExecutorService heartbeat;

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
    if (store == null) {
      this.heartbeat = null;
    } else {
      this.heartbeat =
          Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "heavy-action-lease-heartbeat");
            thread.setDaemon(true);
            return thread;
          });
      this.heartbeat.scheduleWithFixedDelay(
          this::refreshHeldLease, HEARTBEAT_MILLIS, HEARTBEAT_MILLIS, TimeUnit.MILLISECONDS);
    }
  }

  /** Stops the heartbeat thread on shutdown. */
  @PreDestroy
  public void shutdown() {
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
    boolean acquired;
    try {
      acquired = store.tryAcquire(h, lease.token(), nodeName);
    } catch (DataAccessException ex) {
      logger.warn(
          "Heavy-action lease store unavailable; refusing {} (fail-closed): {}",
          h,
          ex.getClass().getSimpleName());
      acquired = false;
    }
    if (!acquired) {
      local.compareAndSet(lease, null);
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
      } catch (DataAccessException ex) {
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
   * @return true when busy, or when the lease store cannot answer (fail-closed)
   */
  public boolean isBusy() {
    if (local.get() != null) {
      return true;
    }
    if (store == null) {
      return false;
    }
    try {
      return store.currentHolder().isPresent();
    } catch (DataAccessException ex) {
      logger.warn(
          "Heavy-action lease store unavailable; reporting busy: {}",
          ex.getClass().getSimpleName());
      return true;
    }
  }

  /**
   * Current holder on any replica, or null when idle.
   *
   * @return holder or null (also null when the lease store cannot answer)
   */
  public Holder holder() {
    Lease current = local.get();
    if (current != null) {
      return current.holder();
    }
    if (store == null) {
      return null;
    }
    try {
      Optional<Holder> shared = store.currentHolder();
      return shared.orElse(null);
    } catch (DataAccessException ex) {
      logger.warn(
          "Heavy-action lease store unavailable; holder unknown: {}",
          ex.getClass().getSimpleName());
      return null;
    }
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
    } catch (DataAccessException ex) {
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
      if (!store.refresh(current.token())) {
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
