/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Service: ReencryptionService
 * Description: Orchestrates batch re-encryption (scheduler, manual triggers). Row work is in
 *     {@link ReencryptionBatchProcessingService}; batch creation in {@link
 *     ReencryptionBatchCreationService}; parallel execution in {@link ReencryptionBatchParallelRunner}.
 */

package org.ezkey.security;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.ezkey.audit.domain.ApiName;
import org.ezkey.audit.domain.EventStatus;
import org.ezkey.audit.domain.EventType;
import org.ezkey.audit.domain.entity.AuditLog;
import org.ezkey.audit.integrity.IntegrityHeavyCryptoGate;
import org.ezkey.audit.integrity.ScheduledJobKey;
import org.ezkey.audit.integrity.ScheduledJobLastRunService;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.audit.util.AuditDetailsBuilder;
import org.ezkey.config.TinkProperties;
import org.ezkey.security.domain.entity.EncryptionKey;
import org.ezkey.security.domain.entity.ReencryptionBatch;
import org.ezkey.security.domain.entity.ReencryptionBatch.BatchStatus;
import org.ezkey.security.domain.repository.EncryptionKeyRepository;
import org.ezkey.security.domain.repository.ReencryptionBatchRepository;
import org.ezkey.security.exception.EncryptionLifecycleDisabledException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Orchestrates re-encryption batch creation and processing (scheduled and manual entry points).
 *
 * <p><b>Project:</b> Ezkey - Open Source Cryptographic MFA Platform
 *
 * <p><b>License:</b> MIT
 *
 * @author Ezkey contributors
 * @since 2025
 */
@Service
public class ReencryptionService {

  private static final Logger logger = LoggerFactory.getLogger(ReencryptionService.class);

  /**
   * ShedLock hold limit for the scheduled run. It must outlast a whole run, or the other node of a
   * two-node HA pair starts the same batches while this one still works on them (#1431).
   */
  static final String SCHEDULER_LOCK_AT_MOST_FOR = "PT4H";

  /**
   * Largest accepted {@code max-duration-minutes}: the lock minus one hour for the batch that is
   * still running when the duration cap is reached (the cap is only checked between batches, and
   * only in sequential mode: with {@code parallel-batch-workers > 1} a run is bounded by {@code
   * max-batches-per-run} instead, see {@code docs/REENCRYPTION_OPERATIONS.md}).
   */
  static final int MAX_DURATION_MINUTES_LIMIT =
      (int) java.time.Duration.parse(SCHEDULER_LOCK_AT_MOST_FOR).toMinutes() - 60;

  /**
   * Fails startup when the configured run duration could outlast the scheduler lock (#1431).
   * Fail-closed on purpose: a silent overlap in HA would run the same batches on both nodes.
   *
   * @param reencryption re-encryption settings
   * @throws IllegalStateException when re-encryption is enabled and {@code max-duration-minutes}
   *     exceeds {@link #MAX_DURATION_MINUTES_LIMIT}
   */
  public static void requireRunFitsSchedulerLock(TinkProperties.Reencryption reencryption) {
    if (reencryption.isEnabled()
        && reencryption.getMaxDurationMinutes() > MAX_DURATION_MINUTES_LIMIT) {
      throw new IllegalStateException(
          "ezkey.encryption.reencryption.max-duration-minutes="
              + reencryption.getMaxDurationMinutes()
              + " exceeds "
              + MAX_DURATION_MINUTES_LIMIT
              + ": the scheduled run could outlast its cluster lock ("
              + SCHEDULER_LOCK_AT_MOST_FOR
              + ") and run the same batches on two nodes");
    }
  }

  private final EncryptionOperations encryptionOperations;
  private final EncryptionKeyRepository keyRepository;
  private final ReencryptionBatchRepository batchRepository;
  private final TinkProperties properties;
  private final AuditLogService auditLogService;
  private final ReencryptionBatchCreationService batchCreationService;
  private final ReencryptionBatchProcessingService batchProcessingService;
  private final ReencryptionBatchParallelRunner parallelRunner;
  private final ScheduledJobLastRunService jobLastRunService;
  private final IntegrityHeavyCryptoGate heavyActionGate;

  /**
   * Constructs the service.
   *
   * @param encryptionOperations encryption availability
   * @param keyRepository key lookup
   * @param batchRepository batch persistence
   * @param properties Tink / re-encryption settings
   * @param auditLogService audit emission
   * @param batchCreationService target discovery and batch creation
   * @param batchProcessingService row work
   * @param parallelRunner batch execution
   * @param jobLastRunService scheduled-job dashboard registry
   * @param heavyActionGate cross-replica heavy-action slot (scheduled batch creation, #791)
   */
  public ReencryptionService(
      EncryptionOperations encryptionOperations,
      EncryptionKeyRepository keyRepository,
      ReencryptionBatchRepository batchRepository,
      TinkProperties properties,
      AuditLogService auditLogService,
      ReencryptionBatchCreationService batchCreationService,
      ReencryptionBatchProcessingService batchProcessingService,
      ReencryptionBatchParallelRunner parallelRunner,
      ScheduledJobLastRunService jobLastRunService,
      IntegrityHeavyCryptoGate heavyActionGate) {
    this.encryptionOperations = encryptionOperations;
    this.keyRepository = keyRepository;
    this.batchRepository = batchRepository;
    this.properties = properties;
    this.auditLogService = auditLogService;
    this.batchCreationService = batchCreationService;
    this.batchProcessingService = batchProcessingService;
    this.parallelRunner = parallelRunner;
    this.jobLastRunService = jobLastRunService;
    this.heavyActionGate = heavyActionGate;
  }

  /**
   * Whether scheduled and manual re-encryption is enabled.
   *
   * @return {@code true} when {@code ezkey.encryption.reencryption.enabled} is on
   */
  public boolean isReencryptionEnabled() {
    return properties.getReencryption().isEnabled();
  }

  private void ensureReencryptionEnabled() {
    if (!isReencryptionEnabled()) {
      throw new EncryptionLifecycleDisabledException(
          EncryptionLifecycleDisabledException.Operation.REENCRYPTION);
    }
  }

  @Scheduled(cron = "${ezkey.encryption.reencryption.schedule:0 0 3 * * ?}")
  @SchedulerLock(name = "REENCRYPTION", lockAtMostFor = SCHEDULER_LOCK_AT_MOST_FOR)
  public void processReencryptionBatches() {
    if (!properties.getReencryption().isEnabled()) {
      logger.debug("Re-encryption is disabled via configuration");
      return;
    }

    if (!encryptionOperations.isEncryptionAvailable()) {
      logger.warn("Encryption not available, skipping re-encryption batch processing");
      return;
    }

    try {
      logger.info("🔄 Starting re-encryption batch processing...");

      OffsetDateTime startTime = OffsetDateTime.now();
      int maxBatches = properties.getReencryption().getMaxBatchesPerRun();
      int maxDurationMinutes = properties.getReencryption().getMaxDurationMinutes();
      int parallelWorkers = properties.getReencryption().getParallelBatchWorkers();

      List<ReencryptionBatch> batchesToProcess = batchRepository.findBatchesEligibleForResume();
      batchesToProcess.addAll(batchRepository.findByStatus(BatchStatus.PENDING));

      createBatchesUnderHeavyActionSlot();

      int batchesProcessed = 0;
      if (parallelWorkers <= 1) {
        for (ReencryptionBatch batch : batchesToProcess) {
          if (batchesProcessed >= maxBatches) {
            logger.info("Reached max batches per run limit: {}", maxBatches);
            break;
          }

          if (Thread.currentThread().isInterrupted()) {
            logger.info("Re-encryption run interrupted (shutdown); remaining batches stay queued");
            break;
          }

          long elapsedMinutes =
              java.time.Duration.between(startTime, OffsetDateTime.now()).toMinutes();
          if (elapsedMinutes >= maxDurationMinutes) {
            logger.info("Reached max duration limit: {} minutes", maxDurationMinutes);
            break;
          }

          try {
            batchProcessingService.processBatchInternal(batch);
            batchesProcessed++;
          } catch (Exception e) { // CHECKSTYLE IGNORE IllegalCatch
            logger.error("Failed to process batch {}: {}", batch.getBatchId(), e.getMessage(), e);
            // #785: persist classified reason only (never raw exception message).
            batchProcessingService.markBatchFailed(batch, classifiedFailureReason(e));
          }
        }
        logger.info(
            "✅ Re-encryption batch processing completed. Processed {} batches", batchesProcessed);
      } else {
        List<ReencryptionBatch> slice = new ArrayList<>();
        for (ReencryptionBatch batch : batchesToProcess) {
          if (slice.size() >= maxBatches) {
            break;
          }
          slice.add(batch);
        }
        parallelRunner.runBatches(
            slice,
            (batch, e) ->
                batchProcessingService.markBatchFailed(batch, classifiedFailureReason(e)));
        batchesProcessed = slice.size();
        logger.info(
            "✅ Re-encryption batch processing completed (parallel workers={}). Submitted {}"
                + " batches",
            parallelWorkers,
            batchesProcessed);
      }

      String scope = buildReencryptionScope(batchesProcessed);
      jobLastRunService.recordSuccess(ScheduledJobKey.REENCRYPTION, scope);
    } catch (Exception e) { // CHECKSTYLE IGNORE IllegalCatch
      logger.error("Failed to process re-encryption batches", e);
      // #785: persist classified reason only (same pattern as nightly integrity #741/#783).
      String failureReason = classifiedFailureReason(e);
      jobLastRunService.recordFailure(
          ScheduledJobKey.REENCRYPTION, "Batch re-encryption cycle", failureReason);
      auditLogService.log(
          AuditLog.builder()
              .eventType(EventType.REENCRYPTION_FAILED)
              .eventAction("scheduled_batch_processing")
              .eventStatus(EventStatus.ERROR)
              .apiName(ApiName.ADMIN_API)
              .ipAddress("127.0.0.1")
              .eventDetails(
                  AuditDetailsBuilder.builder()
                      .errorSummary("Scheduled batch processing failed: " + failureReason)
                      .toJson())
              .errorMessage(failureReason)
              .build());
    }
  }

  /**
   * Scheduled batch creation under the heavy-action slot (#791), so it never races an operator
   * trigger or another heavy action on any replica. When the slot is busy, this run skips creation
   * and still processes the batches that exist; the next run creates the missing ones.
   */
  private void createBatchesUnderHeavyActionSlot() {
    if (!heavyActionGate.tryEnter(IntegrityHeavyCryptoGate.Holder.REENCRYPTION)) {
      logger.warn(
          "Heavy-action slot busy; scheduled re-encryption skips batch creation this run"
              + " (existing batches still processed; the next run creates the missing ones)");
      return;
    }
    try {
      batchCreationService.createBatchesForOldKeys();
    } finally {
      heavyActionGate.exit(IntegrityHeavyCryptoGate.Holder.REENCRYPTION);
    }
  }

  public void processBatch(ReencryptionBatch batch) {
    batchProcessingService.processBatchInternal(batch);
  }

  /**
   * Schedules one or more batches on the background executor (HTTP-safe; does not wait for
   * completion).
   *
   * @param batches batches to process asynchronously
   */
  public void enqueueBatchProcessing(List<ReencryptionBatch> batches) {
    ensureReencryptionEnabled();
    submitBatchesForBackgroundProcessing(batches);
  }

  /** Enqueues batches for all applicable old keys and targets (no row crypto). */
  public void createBatchesForOldKeys() {
    ensureReencryptionEnabled();
    batchCreationService.createBatchesForOldKeys();
  }

  /**
   * Enqueues full manual re-encryption: creates batches, then schedules processing on the batch
   * executor (non-blocking for HTTP callers).
   *
   * @return enqueue summary with batch ids submitted for processing
   */
  public ManualReencryptionEnqueueResult enqueueFullReencryption() {
    ensureReencryptionEnabled();
    if (!encryptionOperations.isEncryptionAvailable()) {
      throw new IllegalStateException("Encryption not available");
    }

    logger.info("Manual full re-encryption accepted (enqueue)");

    batchCreationService.createBatchesForOldKeys();

    List<ReencryptionBatch> batchesToProcess = collectPendingAndResumableBatches();
    submitBatchesForBackgroundProcessing(batchesToProcess);

    List<Integer> batchIds = batchesToProcess.stream().map(ReencryptionBatch::getBatchId).toList();

    logger.info("Manual full re-encryption enqueued {} batch(es): {}", batchIds.size(), batchIds);

    return new ManualReencryptionEnqueueResult(batchIds.size(), batchIds);
  }

  /**
   * Enqueues re-encryption for one old key: creates target batches, then schedules processing on
   * the batch executor (non-blocking for HTTP callers). Also resumes that key's FAILED batches.
   *
   * @param keyId old key identifier (must not be PRIMARY)
   * @return enqueue summary with batch ids submitted for processing
   */
  public ManualReencryptionEnqueueResult enqueueReencryptionForKey(Long keyId) {
    ensureReencryptionEnabled();
    if (!encryptionOperations.isEncryptionAvailable()) {
      throw new IllegalStateException("Encryption not available");
    }

    EncryptionKey oldKey =
        keyRepository
            .findById(keyId)
            .orElseThrow(() -> new IllegalArgumentException("Key not found: " + keyId));

    if (oldKey.getKeyStatus() == EncryptionKey.KeyStatus.PRIMARY) {
      throw new IllegalArgumentException("Cannot re-encrypt PRIMARY key: " + keyId);
    }

    logger.info("Manual re-encryption accepted for key {} (enqueue)", keyId);

    EncryptionKey primaryKey = batchCreationService.getPrimaryKeyFromKeyset();
    if (primaryKey == null) {
      throw new IllegalStateException("No PRIMARY key found");
    }

    List<ReencryptionBatchCreationService.Target> targets =
        batchCreationService.discoverReencryptableTargets();

    List<ReencryptionBatch> created = new ArrayList<>();

    for (ReencryptionBatchCreationService.Target target : targets) {
      created.addAll(
          batchCreationService.createBatchesForTarget(oldKey, primaryKey, target, "ADMIN_MANUAL"));
    }

    // #1431: FAILED batches now block creation for their (target, old key), so an explicit
    // per-key request resumes them instead of creating duplicates (retry budget not checked: the
    // operator asked for this key).
    for (ReencryptionBatch failed :
        batchRepository.findByOldKey_KeyIdAndStatus(keyId, BatchStatus.FAILED)) {
      if (created.stream().noneMatch(b -> b.getBatchId().equals(failed.getBatchId()))) {
        created.add(failed);
      }
    }

    submitBatchesForBackgroundProcessing(created);

    List<Integer> batchIds = created.stream().map(ReencryptionBatch::getBatchId).toList();

    logger.info(
        "Manual re-encryption for key {} enqueued {} batch(es): {}",
        keyId,
        batchIds.size(),
        batchIds);

    return new ManualReencryptionEnqueueResult(batchIds.size(), batchIds);
  }

  private List<ReencryptionBatch> collectPendingAndResumableBatches() {
    List<ReencryptionBatch> batchesToProcess = new ArrayList<>();
    batchesToProcess.addAll(batchRepository.findBatchesEligibleForResume());
    batchesToProcess.addAll(batchRepository.findByStatus(BatchStatus.PENDING));
    return batchesToProcess;
  }

  private void submitBatchesForBackgroundProcessing(List<ReencryptionBatch> batches) {
    if (batches.isEmpty()) {
      return;
    }
    batchCreationService.refreshKeysetIfStale();
    parallelRunner.runBatchesAsync(
        batches,
        (batch, e) -> {
          logger.error("Failed to process batch {}: {}", batch.getBatchId(), e.getMessage(), e);
          batchProcessingService.markBatchFailed(batch, classifiedFailureReason(e));
        });
  }

  /**
   * Classified failure reason for persisted batch / job-registry rows (#785).
   *
   * <p>Same pattern as nightly integrity (#741/#783): store the exception simple name only so SQL,
   * tokens, or other message text never land in operator-visible failure columns.
   *
   * @param failure caught failure
   * @return non-null simple class name
   */
  private static String classifiedFailureReason(Throwable failure) {
    if (failure == null) {
      return "UnknownFailure";
    }
    return failure.getClass().getSimpleName();
  }

  private static String buildReencryptionScope(int batchesProcessed) {
    if (batchesProcessed == 1) {
      return "Batch re-encryption cycle (1 batch)";
    }
    return "Batch re-encryption cycle (" + batchesProcessed + " batches)";
  }

  /**
   * Result of accepting a manual re-encryption trigger (HTTP returns before row crypto completes).
   *
   * @param batchesEnqueued number of batches submitted to the background executor
   * @param batchIds identifiers of enqueued batches (may be empty when nothing to process)
   */
  public record ManualReencryptionEnqueueResult(int batchesEnqueued, List<Integer> batchIds) {}
}
