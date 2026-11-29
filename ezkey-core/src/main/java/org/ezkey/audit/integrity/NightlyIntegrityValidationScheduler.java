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
import java.util.concurrent.ScheduledFuture;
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
 * job is {@code RUNNING} or when {@link IntegrityHeavyCryptoGate} is busy. A skipped run is retried
 * through one-shot {@link TaskScheduler#schedule} calls every {@link #RETRY_DELAY} (at most {@link
 * #MAX_RETRIES} retries, about one hour) with the same grid-aligned {@code windowEnd}. Nothing
 * waits on a scheduling thread: admin-api runs the default single-thread scheduler, and a blocking
 * wait would starve {@code AuditChainScheduler}, the heartbeat and key promotion. When every retry
 * is skipped, the run gives up: one WARN, {@link ScheduledJobLastRunService#recordFailure}
 * (dashboard) and one audit entry ({@link #SKIPPED_EVENT_ACTION}). A skip writes no nightly
 * terminal job row: it is not a validation verdict. Retry state is in memory on this node: a
 * restart during the hour loses the retry, and the registry still shows the last result.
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

  /** Skip reason when the process-local heavy-crypto gate is held at attempt time. */
  static final String GATE_BUSY_SKIP_SUMMARY = "skipped: heavy crypto gate busy";

  /** Skip reason when an operator Integrity async job holds the slot at attempt time. */
  static final String OPERATOR_JOB_SKIP_SUMMARY = "skipped: operator Integrity job running";

  /** Delay between two attempts after a skip. */
  static final Duration RETRY_DELAY = Duration.ofMinutes(5);

  /** Retries after the cron attempt; with {@link #RETRY_DELAY} the run gives up after one hour. */
  static final int MAX_RETRIES = 12;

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
  private final Duration retryDelay;

  /** Pending one-shot retry of tonight's run; guarded by {@code this}. */
  private ScheduledFuture<?> pendingRetry;

  /**
   * Constructs the scheduler.
   *
   * @param nightlyProperties nightly batch configuration
   * @param chainProperties rolling checkpoint window size (grid alignment)
   * @param validationService retroactive validation orchestration
   * @param jobLastRunService registry updates
   * @param heavyCryptoGate process-local exclusion vs operator async jobs
   * @param integrityAsyncJobService operator slot probe (Admin-only bean; empty on peripherals)
   * @param nightlyTerminalService nightly terminal row writer (Admin-only; empty on peripherals)
   * @param auditLogService give-up audit emission
   * @param taskScheduler one-shot retries (present where scheduling is enabled, i.e. admin-api)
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
      ObjectProvider<TaskScheduler> taskScheduler) {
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
        RETRY_DELAY);
  }

  /** Test seam: same as the public constructor with a shorter retry delay. */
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
      Duration retryDelay) {
    this.nightlyProperties = nightlyProperties;
    this.chainProperties = chainProperties;
    this.validationService = validationService;
    this.jobLastRunService = jobLastRunService;
    this.heavyCryptoGate = heavyCryptoGate;
    this.integrityAsyncJobService = integrityAsyncJobService;
    this.nightlyTerminalService = nightlyTerminalService;
    this.auditLogService = auditLogService;
    this.taskScheduler = taskScheduler;
    this.retryDelay = retryDelay;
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
    OffsetDateTime windowEnd =
        AuditChainScheduler.roundDownToWindow(
            OffsetDateTime.now(ZoneOffset.UTC), chainProperties.getWindowMinutes());
    // A new cron run supersedes a retry still pending from an earlier run (only reachable with a
    // cron shorter than the retry hour, e.g. an exploratory override).
    cancelPendingRetry();
    runAttempt(windowEnd, 0);
  }

  /**
   * One attempt for {@code windowEnd}: runs the validation, or schedules the next retry, or gives
   * up.
   *
   * <p>Retries carry no {@code @SchedulerLock}: they run on the node that won tonight's cron lock
   * (the other node is not running a nightly), and the one-hour bound cannot reach the next night.
   *
   * @param windowEnd grid-aligned window end, fixed by the cron attempt
   * @param retry 0 for the cron attempt, then 1 to {@link #MAX_RETRIES}
   */
  void runAttempt(OffsetDateTime windowEnd, int retry) {
    String skipReason = runIfFree(windowEnd);
    if (skipReason == null) {
      return;
    }
    TaskScheduler scheduler = taskScheduler.getIfUnique();
    if (retry < MAX_RETRIES && scheduler != null) {
      int next = retry + 1;
      Instant at = Instant.now().plus(retryDelay);
      if (retry == 0) {
        logger.warn(
            "Nightly integrity validation {}; retrying every {} min (at most {} retries)",
            skipReason,
            retryDelay.toMinutes(),
            MAX_RETRIES);
      } else {
        logger.info(
            "Nightly integrity validation {} (retry {}/{}); next at {}",
            skipReason,
            retry,
            MAX_RETRIES,
            at);
      }
      synchronized (this) {
        pendingRetry = scheduler.schedule(() -> runRetry(windowEnd, next), at);
      }
      return;
    }
    giveUp(windowEnd, skipReason, retry);
  }

  private void runRetry(OffsetDateTime windowEnd, int retry) {
    synchronized (this) {
      pendingRetry = null;
    }
    try {
      runAttempt(windowEnd, retry);
    } catch (RuntimeException e) { // CHECKSTYLE IGNORE IllegalCatch
      // The cron path lets a probe failure reach the scheduler's error handler; a retry records it
      // so the dashboard does not keep showing last night's result.
      logger.error("Nightly integrity validation retry failed: {}", e.getMessage(), e);
      jobLastRunService.recordFailure(
          ScheduledJobKey.NIGHTLY_INTEGRITY_VALIDATION,
          scopeFor(windowEnd),
          e.getClass().getSimpleName());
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
    if (asyncJobs != null && asyncJobs.isOperatorSlotRunning()) {
      return OPERATOR_JOB_SKIP_SUMMARY;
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

  private void giveUp(OffsetDateTime windowEnd, String skipReason, int retries) {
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
