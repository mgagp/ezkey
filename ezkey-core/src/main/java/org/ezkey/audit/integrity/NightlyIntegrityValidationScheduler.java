/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Scheduler: NightlyIntegrityValidationScheduler
 * Description: Scheduled nightly retroactive integrity validation batch.
 */

package org.ezkey.audit.integrity;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicLong;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.ezkey.audit.asyncjob.IntegrityAsyncJobService;
import org.ezkey.audit.asyncjob.IntegrityNightlyTerminalService;
import org.ezkey.audit.domain.ApiName;
import org.ezkey.audit.domain.EventStatus;
import org.ezkey.audit.domain.EventType;
import org.ezkey.audit.domain.entity.AuditLog;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.audit.util.AuditDetailsBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Runs the nightly retroactive integrity validation batch (detective layer per {@code
 * V-2026-0004}).
 *
 * <p>Delegates orchestration to {@link RetroactiveIntegrityValidationService}. Disabling {@code
 * ezkey.audit.integrity.nightly.enabled} idles this scheduler <strong>and</strong> fail-closes
 * operator {@code POST …/integrity-validation/run} (same flag, not the product profile name).
 *
 * <p><strong>Skip and retry (#745).</strong> The run is skipped when an operator Integrity async
 * job is {@code RUNNING}, when {@link IntegrityHeavyCryptoGate} is busy, or when the operator-job
 * check itself fails. A skipped run is retried through one-shot {@link TaskScheduler#schedule}
 * calls every {@link #RETRY_DELAY} (at most {@link #MAX_RETRIES} retries, about one hour) with the
 * same grid-aligned {@code windowEnd}. Nothing waits on a scheduling thread: admin-api runs the
 * default single-thread scheduler, and a blocking wait would starve {@code AuditChainScheduler},
 * the heartbeat and key promotion. Each retry runs under the same {@code
 * NIGHTLY_INTEGRITY_VALIDATION} ShedLock as the cron (other nodes see {@code busyHolder=NIGHTLY})
 * and stops when the job registry shows a run recorded by another node since the cron attempt
 * (2-node HA: the lock is released between attempts, so a peer whose cron fires a moment later may
 * run tonight's validation). When every retry is skipped, the run gives up: one WARN, {@link
 * ScheduledJobLastRunService#recordFailure} (dashboard) and one audit entry ({@link
 * #SKIPPED_EVENT_ACTION}). A skip writes no nightly terminal job row: it is not a validation
 * verdict. Retry state is in memory on this node: a restart during the hour loses the retry, and
 * the registry still shows the last result.
 *
 * <p>After a successful {@code validateWindow}, inserts a terminal SUCCEEDED nightly row into
 * {@code ezkey_integrity_async_job} (OQ4 A′, Integrity cut 3) when the Admin async-job bean is
 * present. Skipped HMAC-inactive runs leave no row. Insert failure is WARN-only (registry stays
 * SUCCESS).
 *
 * @since 2026
 */
@Component
@ConditionalOnProperty(
    name = "ezkey.audit.integrity.nightly.enabled",
    havingValue = "true",
    matchIfMissing = true)
public class NightlyIntegrityValidationScheduler {

  private static final Logger logger =
      LoggerFactory.getLogger(NightlyIntegrityValidationScheduler.class);

  /** Skip reason when the heavy-action gate is held on any replica at attempt time. */
  static final String GATE_BUSY_SKIP_SUMMARY = "skipped: heavy crypto gate busy";

  /** Skip reason when an operator Integrity async job holds the slot at attempt time. */
  static final String OPERATOR_JOB_SKIP_SUMMARY = "skipped: operator Integrity job running";

  /** Skip reason when the operator-job check fails (for example a database failover). */
  static final String PROBE_FAILED_SKIP_SUMMARY = "skipped: operator job check failed";

  /** Skip reason when a retry finds the nightly ShedLock held by another node. */
  static final String LOCK_HELD_SKIP_SUMMARY = "skipped: nightly lock held elsewhere";

  /** Delay between two attempts after a skip. */
  static final Duration RETRY_DELAY = Duration.ofMinutes(5);

  /** Retries after the cron attempt; with {@link #RETRY_DELAY} the run gives up after one hour. */
  static final int MAX_RETRIES = 12;

  /** Same bound as the cron {@code @SchedulerLock}. */
  private static final Duration RETRY_LOCK_AT_MOST_FOR = Duration.ofHours(2);

  /** Clock-skew margin when reading a peer's registry write against this node's cron time. */
  private static final Duration PEER_RECORD_MARGIN = Duration.ofMinutes(1);

  /**
   * Persisted {@code event_action} of the give-up audit. The event type stays {@code
   * NIGHTLY_INTEGRITY_VALIDATION_COMPLETED} (integrity family, no contract change); this action and
   * {@code outcome=SKIPPED} in the details say that no validation ran.
   */
  public static final String SKIPPED_EVENT_ACTION = "nightly-integrity-validation-skipped";

  private final NightlyIntegrityProperties nightlyProperties;
  private final AuditChainProperties chainProperties;
  private final RetroactiveIntegrityValidationService validationService;
  private final ScheduledJobLastRunService jobLastRunService;
  private final IntegrityHeavyCryptoGate heavyCryptoGate;
  private final ObjectProvider<IntegrityAsyncJobService> integrityAsyncJobService;
  private final ObjectProvider<IntegrityNightlyTerminalService> nightlyTerminalService;
  private final AuditLogService auditLogService;
  private final ObjectProvider<TaskScheduler> taskScheduler;
  private final ObjectProvider<LockProvider> lockProvider;
  private final Duration retryDelay;
  private final int maxRetries;

  /** Generation of the latest cron run; an older retry chain stops when it sees a newer one. */
  private final AtomicLong generation = new AtomicLong();

  /** Pending one-shot retry of the latest chain; guarded by {@code this}. */
  private ScheduledFuture<?> pendingRetry;

  /** One cron run and its retries. */
  private record Chain(OffsetDateTime windowEnd, long generation, OffsetDateTime startedAt) {}

  /**
   * Constructs the scheduler.
   *
   * @param nightlyProperties nightly batch configuration
   * @param chainProperties rolling checkpoint window size (grid alignment)
   * @param validationService retroactive validation orchestration
   * @param jobLastRunService registry updates
   * @param heavyCryptoGate heavy-action gate (DB lease) vs operator async jobs
   * @param integrityAsyncJobService operator slot probe (Admin-only bean; empty on peripherals)
   * @param nightlyTerminalService nightly terminal row writer (Admin-only; empty on peripherals)
   * @param auditLogService give-up audit emission
   * @param taskScheduler one-shot retries (present where scheduling is enabled, i.e. admin-api)
   * @param lockProvider ShedLock provider for retries (admin-api; empty on peripherals)
   */
  @Autowired
  public NightlyIntegrityValidationScheduler(
      NightlyIntegrityProperties nightlyProperties,
      AuditChainProperties chainProperties,
      RetroactiveIntegrityValidationService validationService,
      ScheduledJobLastRunService jobLastRunService,
      IntegrityHeavyCryptoGate heavyCryptoGate,
      ObjectProvider<IntegrityAsyncJobService> integrityAsyncJobService,
      ObjectProvider<IntegrityNightlyTerminalService> nightlyTerminalService,
      AuditLogService auditLogService,
      ObjectProvider<TaskScheduler> taskScheduler,
      ObjectProvider<LockProvider> lockProvider) {
    this(
        nightlyProperties,
        chainProperties,
        validationService,
        jobLastRunService,
        heavyCryptoGate,
        integrityAsyncJobService,
        nightlyTerminalService,
        auditLogService,
        taskScheduler,
        lockProvider,
        RETRY_DELAY,
        MAX_RETRIES);
  }

  /** Test seam: same as the public constructor with another retry delay and count. */
  NightlyIntegrityValidationScheduler(
      NightlyIntegrityProperties nightlyProperties,
      AuditChainProperties chainProperties,
      RetroactiveIntegrityValidationService validationService,
      ScheduledJobLastRunService jobLastRunService,
      IntegrityHeavyCryptoGate heavyCryptoGate,
      ObjectProvider<IntegrityAsyncJobService> integrityAsyncJobService,
      ObjectProvider<IntegrityNightlyTerminalService> nightlyTerminalService,
      AuditLogService auditLogService,
      ObjectProvider<TaskScheduler> taskScheduler,
      ObjectProvider<LockProvider> lockProvider,
      Duration retryDelay,
      int maxRetries) {
    this.nightlyProperties = nightlyProperties;
    this.chainProperties = chainProperties;
    this.validationService = validationService;
    this.jobLastRunService = jobLastRunService;
    this.heavyCryptoGate = heavyCryptoGate;
    this.integrityAsyncJobService = integrityAsyncJobService;
    this.nightlyTerminalService = nightlyTerminalService;
    this.auditLogService = auditLogService;
    this.taskScheduler = taskScheduler;
    this.lockProvider = lockProvider;
    this.retryDelay = retryDelay;
    this.maxRetries = maxRetries;
  }

  /**
   * Scheduled nightly retroactive integrity validation.
   *
   * <p>Batch infrastructure failures update the job registry only (C9); integrity ruptures raise
   * alerts via {@link RetroactiveIntegrityValidationService}.
   *
   * <p>{@code windowEnd} is rounded down to the checkpoint grid (ADR-0008) so sub-second wall-clock
   * precision cannot exclude the first aligned checkpoint and invent a leading undeclared gap.
   */
  @Scheduled(cron = "${ezkey.audit.integrity.nightly.cron:0 0 2 * * ?}")
  @SchedulerLock(name = "NIGHTLY_INTEGRITY_VALIDATION", lockAtMostFor = "PT2H")
  public void runNightlyValidation() {
    OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
    OffsetDateTime windowEnd =
        AuditChainScheduler.roundDownToWindow(now, chainProperties.getWindowMinutes());
    // A new cron run supersedes a chain still retrying (only reachable with a cron shorter than
    // the retry hour, e.g. an exploratory override): cancel its pending retry, and the generation
    // check stops one that is executing right now.
    Chain chain = new Chain(windowEnd, generation.incrementAndGet(), now);
    cancelPendingRetry();
    runAttempt(chain, 0);
  }

  /**
   * One attempt: runs the validation, or schedules the next retry, or gives up.
   *
   * @param chain tonight's cron run (fixed window end)
   * @param retry 0 for the cron attempt, then 1 to the retry limit
   */
  private void runAttempt(Chain chain, int retry) {
    String skipReason = runIfFree(chain.windowEnd());
    if (skipReason != null) {
      retryOrGiveUp(chain, retry, skipReason);
    }
  }

  private void retryOrGiveUp(Chain chain, int retry, String skipReason) {
    if (isSuperseded(chain)) {
      return;
    }
    TaskScheduler scheduler = taskScheduler.getIfUnique();
    if (retry < maxRetries && scheduler != null) {
      int next = retry + 1;
      Instant at = Instant.now().plus(retryDelay);
      try {
        synchronized (this) {
          pendingRetry = scheduler.schedule(() -> runRetry(chain, next), at);
        }
      } catch (TaskRejectedException e) {
        // Scheduler shutting down: record the skip now rather than lose it.
        logger.warn(
            "Nightly integrity validation retry rejected: {}", e.getClass().getSimpleName());
        giveUp(chain, skipReason, retry);
        return;
      }
      if (retry == 0) {
        logger.warn(
            "Nightly integrity validation {}; retrying every {} min (at most {} retries)",
            skipReason,
            retryDelay.toMinutes(),
            maxRetries);
      } else {
        logger.info(
            "Nightly integrity validation {} (retry {}/{}); next at {}",
            skipReason,
            retry,
            maxRetries,
            at);
      }
      return;
    }
    giveUp(chain, skipReason, retry);
  }

  private void runRetry(Chain chain, int retry) {
    synchronized (this) {
      pendingRetry = null;
    }
    try {
      if (isSuperseded(chain)) {
        return;
      }
      if (peerRecordedSince(chain)) {
        logger.info("Nightly integrity validation recorded by another node; stopping retries");
        return;
      }
      LockProvider provider = lockProvider.getIfAvailable();
      if (provider == null) {
        runAttempt(chain, retry);
        return;
      }
      // Same lock as the cron, so another node's Integrity screen shows busyHolder=NIGHTLY and its
      // cron cannot start tonight's run while this retry validates.
      Optional<SimpleLock> lock =
          provider.lock(
              new LockConfiguration(
                  Instant.now(),
                  NightlyIntegrityShedLockProbe.NIGHTLY_LOCK_NAME,
                  RETRY_LOCK_AT_MOST_FOR,
                  Duration.ZERO));
      if (lock.isEmpty()) {
        retryOrGiveUp(chain, retry, LOCK_HELD_SKIP_SUMMARY);
        return;
      }
      try {
        runAttempt(chain, retry);
      } finally {
        lock.get().unlock();
      }
    } catch (RuntimeException e) { // CHECKSTYLE IGNORE IllegalCatch
      // Last resort (lock provider failure): record it so the dashboard does not keep showing
      // last night's result.
      logger.error("Nightly integrity validation retry failed: {}", e.getMessage(), e);
      jobLastRunService.recordFailure(
          ScheduledJobKey.NIGHTLY_INTEGRITY_VALIDATION,
          scopeFor(chain.windowEnd()),
          e.getClass().getSimpleName());
    }
  }

  private boolean isSuperseded(Chain chain) {
    return chain.generation() != generation.get();
  }

  /** Whether another node recorded a nightly run (success or give-up) since this chain started. */
  private boolean peerRecordedSince(Chain chain) {
    try {
      return jobLastRunService
          .findLastExecutionAt(ScheduledJobKey.NIGHTLY_INTEGRITY_VALIDATION)
          .map(at -> at.isAfter(chain.startedAt().minus(PEER_RECORD_MARGIN)))
          .orElse(false);
    } catch (RuntimeException e) { // CHECKSTYLE IGNORE IllegalCatch
      logger.warn("Nightly job registry read failed: {}", e.getClass().getSimpleName());
      return false;
    }
  }

  private synchronized void cancelPendingRetry() {
    if (pendingRetry != null) {
      pendingRetry.cancel(false);
      pendingRetry = null;
    }
  }

  /**
   * Runs the validation when neither the operator slot nor the heavy-crypto gate is held.
   *
   * @return {@code null} when the validation ran (success or failure), else the skip reason
   */
  private String runIfFree(OffsetDateTime windowEnd) {
    IntegrityAsyncJobService asyncJobs = integrityAsyncJobService.getIfAvailable();
    try {
      if (asyncJobs != null && asyncJobs.isOperatorSlotRunning()) {
        return OPERATOR_JOB_SKIP_SUMMARY;
      }
    } catch (RuntimeException e) { // CHECKSTYLE IGNORE IllegalCatch
      logger.warn("Nightly integrity operator-job check failed: {}", e.getClass().getSimpleName());
      return PROBE_FAILED_SKIP_SUMMARY;
    }
    if (!heavyCryptoGate.tryEnter(IntegrityHeavyCryptoGate.Holder.NIGHTLY)) {
      return GATE_BUSY_SKIP_SUMMARY;
    }
    IntegrityNightlyTerminalService terminalRows = nightlyTerminalService.getIfAvailable();
    String scope = scopeFor(windowEnd);
    try {
      RetroactiveIntegrityValidationService.RetroactiveIntegrityValidationResult result =
          validationService.validateWindow(windowEnd);
      if (result.scope() != null) {
        scope = result.scope();
      }
      // Terminal row after validateWindow (own REQUIRES_NEW bean); never markSucceeded
      // (double-audit). tryInsert swallows all insert failures so they cannot flip the registry
      // to FAILED after a successful validation.
      if (terminalRows != null) {
        terminalRows.tryInsertNightlyTerminalSucceeded(result);
      }
      jobLastRunService.recordSuccess(ScheduledJobKey.NIGHTLY_INTEGRITY_VALIDATION, scope);
    } catch (Exception e) { // CHECKSTYLE IGNORE IllegalCatch
      logger.error("Nightly integrity validation batch failed: {}", e.getMessage(), e);
      String simpleName = e.getClass().getSimpleName();
      if (terminalRows != null) {
        terminalRows.tryInsertNightlyTerminalFailed(windowStart(windowEnd), windowEnd, simpleName);
      }
      // #741: persist simple name only in the dashboard last-run registry.
      jobLastRunService.recordFailure(
          ScheduledJobKey.NIGHTLY_INTEGRITY_VALIDATION, scope, simpleName);
    } finally {
      heavyCryptoGate.exit(IntegrityHeavyCryptoGate.Holder.NIGHTLY);
    }
    return null;
  }

  private void giveUp(Chain chain, String skipReason, int retries) {
    if (retries > 0 && peerRecordedSince(chain)) {
      logger.info("Nightly integrity validation recorded by another node; no skip record here");
      return;
    }
    OffsetDateTime windowEnd = chain.windowEnd();
    String summary =
        retries == 0 ? skipReason : skipReason + " (gave up after " + retries + " retries)";
    logger.warn(
        "Nightly integrity validation not run for window ending {}: {}", windowEnd, summary);
    jobLastRunService.recordFailure(
        ScheduledJobKey.NIGHTLY_INTEGRITY_VALIDATION, scopeFor(windowEnd), summary);
    emitSkippedAudit(windowEnd, skipReason, retries);
  }

  private void emitSkippedAudit(OffsetDateTime windowEnd, String skipReason, int retries) {
    String details =
        AuditDetailsBuilder.builder()
            .custom("outcome", "SKIPPED")
            .custom("windowStart", windowStart(windowEnd).toString())
            .custom("windowEnd", windowEnd.toString())
            .custom("attempts", retries + 1)
            .custom("reason", skipReason)
            .custom("triggerSource", RetroactiveIntegrityValidationTriggerSource.SCHEDULED.name())
            .toJson();
    // Builder validation (required fields) must fail loudly — do not wrap build().
    AuditLog entry =
        AuditLog.builder()
            .apiName(ApiName.ADMIN_API)
            .eventType(EventType.NIGHTLY_INTEGRITY_VALIDATION_COMPLETED)
            .eventAction(SKIPPED_EVENT_ACTION)
            .eventStatus(EventStatus.FAILURE)
            .eventDetails(details)
            .build();
    try {
      auditLogService.log(entry);
    } catch (RuntimeException ex) { // CHECKSTYLE IGNORE IllegalCatch
      logger.warn("Failed to emit nightly integrity skip audit: {}", ex.getMessage());
    }
  }

  private OffsetDateTime windowStart(OffsetDateTime windowEnd) {
    return windowEnd.minusHours(nightlyProperties.getWindowHours());
  }

  private String scopeFor(OffsetDateTime windowEnd) {
    return "Validated " + nightlyProperties.getWindowHours() + " h ending " + windowEnd;
  }
}
