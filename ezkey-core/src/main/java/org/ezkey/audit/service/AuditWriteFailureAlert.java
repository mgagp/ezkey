/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Component: AuditWriteFailureAlert
 * Description: Operator alert raised when AuditLogService absorbs a failed audit write (#1581).
 */

package org.ezkey.audit.service;

import java.sql.SQLTransientConnectionException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.ezkey.alert.domain.AlertSeverity;
import org.ezkey.alert.domain.AlertType;
import org.ezkey.alert.domain.entity.Alert;
import org.ezkey.alert.service.AlertService;
import org.ezkey.audit.domain.EventType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Makes an absorbed audit write visible to a Global Admin (#1581).
 *
 * <p>{@link AuditLogService#log} is fail-open: a failed write is logged and the business operation
 * continues. This component turns that ERROR line into an operator alert {@link
 * AlertType#AUDIT_WRITE_FAILED} on the existing alert path, so a lost audit entry is not visible in
 * application logs only.
 *
 * <ul>
 *   <li>One stable dedupe key for the instance; no automatic resolution, since the next good write
 *       would hide the loss. A Global Admin resolves it by hand.
 *   <li>The payload names the event type that was lost, the root exception class and the number of
 *       writes this replica absorbed since its last alert write. No event details, ids, or message
 *       text.
 *   <li>At most one alert write per {@value #THROTTLE_SECONDS} seconds per replica. The slot is
 *       claimed before the write, so the {@code ALERT_RAISED} audit entry that a new alert emits
 *       cannot loop back here if it fails too.
 *   <li>The alert upsert runs in its own transaction, never in the caller's, and any failure of it
 *       is logged and absorbed: this component adds no failure path to the caller.
 *   <li>No alert write is tried when the failure is that no connection could be had (pool timeout,
 *       refused connection): it would wait a second timeout and fail the same way. The absorbed
 *       count, and the count of a failed alert write, carry over to the next alert write.
 * </ul>
 *
 * <p><b>Honest limit:</b> when the database itself is unreachable, the alert cannot be written
 * either; the ERROR log line of {@link AuditLogService} is then the only signal.
 *
 * @since 2026
 */
@Component
public class AuditWriteFailureAlert {

  /** Stable dedupe key: one open alert for the whole instance. */
  public static final String DEDUPE_KEY = "AUDIT_WRITE_FAILED";

  private static final Logger logger = LoggerFactory.getLogger(AuditWriteFailureAlert.class);

  /** Bound on cause-chain walks, so a cyclic chain cannot spin the request thread. */
  static final int MAX_CAUSE_DEPTH = 32;

  private static final long THROTTLE_SECONDS = 60;
  private static final Duration THROTTLE = Duration.ofSeconds(THROTTLE_SECONDS);

  private final AlertService alertService;
  private final Clock clock;
  private final TransactionTemplate requiresNewTx;
  private final AtomicReference<Instant> lastWrite = new AtomicReference<>();
  private final AtomicLong absorbedSinceLastWrite = new AtomicLong();

  /**
   * Creates the component.
   *
   * @param alertService alert subsystem entry point
   * @param clock time source of the throttle
   * @param transactionManager transaction manager for the alert's own transaction
   */
  public AuditWriteFailureAlert(
      AlertService alertService, Clock clock, PlatformTransactionManager transactionManager) {
    this.alertService = alertService;
    this.clock = clock;
    TransactionTemplate tx = new TransactionTemplate(transactionManager);
    tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    this.requiresNewTx = tx;
  }

  /**
   * Records one absorbed audit write and raises or touches the alert unless one was written in the
   * last minute by this replica. Never throws.
   *
   * @param lostEventType event type of the entry that was not stored, may be {@code null}
   * @param error the absorbed failure
   */
  public void recordAbsorbedWrite(EventType lostEventType, Throwable error) {
    long absorbed = absorbedSinceLastWrite.incrementAndGet();
    if (isConnectionUnavailable(error) || !claimSlot()) {
      // No connection to be had: asking for one more would only wait a second pool timeout
      // while the caller may hold one (#1603). The count is kept for the next alert write.
      return;
    }
    absorbedSinceLastWrite.addAndGet(-absorbed);
    boolean stored = false;
    try {
      String payload = payload(lostEventType, error, absorbed);
      // Upsert in its own transaction, then the ALERT_RAISED audit entry in another (#1603).
      Optional<Alert> created =
          requiresNewTx.execute(_ ->
              alertService.raiseOrTouchUnannounced(
                  AlertType.AUDIT_WRITE_FAILED, AlertSeverity.WARNING, DEDUPE_KEY, payload));
      stored = true;
      if (created != null) {
        created.ifPresent(alertService::announceRaised);
      }
    } catch (RuntimeException ex) { // CHECKSTYLE IGNORE IllegalCatch
      logger.warn("Audit write failure alert was not recorded: {}", ex.getClass().getSimpleName());
    } finally {
      if (!stored) {
        absorbedSinceLastWrite.addAndGet(absorbed);
      }
    }
  }

  private boolean claimSlot() {
    Instant now = clock.instant();
    Instant previous = lastWrite.get();
    if (previous != null && previous.plus(THROTTLE).isAfter(now)) {
      return false;
    }
    return lastWrite.compareAndSet(previous, now);
  }

  static String payload(EventType lostEventType, Throwable error, long absorbed) {
    String eventType = lostEventType != null ? lostEventType.name() : "UNKNOWN";
    return "{\"eventType\":\""
        + eventType
        + "\",\"error\":\""
        + rootErrorName(error)
        + "\",\"absorbed\":"
        + absorbed
        + "}";
  }

  static String rootErrorName(Throwable error) {
    if (error == null) {
      return "Exception";
    }
    Throwable root = error;
    for (int depth = 0;
        depth < MAX_CAUSE_DEPTH && root.getCause() != null && root.getCause() != root;
        depth++) {
      root = root.getCause();
    }
    String name = root.getClass().getSimpleName();
    return name == null || name.isBlank() ? "Exception" : name;
  }

  /**
   * Whether the failure is that no database connection could be had (pool timeout or refused
   * connection), in which case the alert write would fail the same way.
   */
  static boolean isConnectionUnavailable(Throwable error) {
    Throwable t = error;
    for (int depth = 0; t != null && depth < MAX_CAUSE_DEPTH; depth++) {
      if (t instanceof CannotCreateTransactionException
          || t instanceof SQLTransientConnectionException) {
        return true;
      }
      t = t.getCause() == t ? null : t.getCause();
    }
    return false;
  }
}
