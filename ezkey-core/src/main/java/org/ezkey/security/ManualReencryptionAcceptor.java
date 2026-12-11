/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Service: ManualReencryptionAcceptor
 * Description: Accepts operator re-encryption triggers (202) and runs them under the heavy-action slot.
 */

package org.ezkey.security;

import jakarta.annotation.PreDestroy;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import org.ezkey.audit.domain.ApiName;
import org.ezkey.audit.domain.EventStatus;
import org.ezkey.audit.domain.EventType;
import org.ezkey.audit.domain.entity.AuditLog;
import org.ezkey.audit.exception.HeavyActionBusyException;
import org.ezkey.audit.integrity.IntegrityHeavyCryptoGate;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.audit.util.AuditDetailsBuilder;
import org.ezkey.security.domain.entity.EncryptionKey;
import org.ezkey.security.domain.repository.EncryptionKeyRepository;
import org.ezkey.security.exception.EncryptionLifecycleDisabledException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Accepts operator re-encryption triggers and runs them in the background (#791).
 *
 * <p>Target discovery and row counting scale with data volume, so no trigger runs them in the HTTP
 * request (Cloudflare Free cuts the origin at 100 s; product principle <em>Heavy actions are
 * asynchronous and exclusive</em>, #789). The request only checks cheap preconditions, takes the
 * cross-replica heavy-action slot as {@link IntegrityHeavyCryptoGate.Holder#REENCRYPTION} (busy →
 * {@link HeavyActionBusyException}, HTTP 409), and returns. One background thread then creates the
 * batches (and, for the full and per-key triggers, enqueues their processing) and releases the
 * slot. Progress is read from {@code GET /api/v1/encryption-keys/reencryption-batches}.
 *
 * <p>The slot covers discovery and batch creation only. Row re-encryption itself runs on the batch
 * executor, bounded per batch and by {@code max-batches-per-run} / {@code max-duration-minutes} on
 * the scheduled path, and never inside a request.
 *
 * @since 2026
 */
@Service
public class ManualReencryptionAcceptor {

  private static final Logger logger = LoggerFactory.getLogger(ManualReencryptionAcceptor.class);

  /** Audit action for a background run that failed after acceptance. */
  static final String FAILED_ACTION = "manual_reencryption_background_failed";

  /** What the operator asked for. */
  public enum Kind {
    /** Create batches for every old key and enqueue their processing. */
    FULL,
    /** Create batches for one old key, resume its FAILED batches, enqueue processing. */
    KEY,
    /** Create batches for every old key only (the scheduled run processes them). */
    CREATE_ONLY
  }

  private final ReencryptionService reencryptionService;
  private final EncryptionOperations encryptionOperations;
  private final EncryptionKeyRepository keyRepository;
  private final IntegrityHeavyCryptoGate heavyActionGate;
  private final AuditLogService auditLogService;
  private final Executor executor;
  private final ExecutorService ownedExecutor;

  /**
   * Spring constructor: one daemon background thread (the slot allows one run at a time anyway).
   *
   * @param reencryptionService batch creation and enqueue
   * @param encryptionOperations encryption availability
   * @param keyRepository key lookup for the per-key trigger
   * @param heavyActionGate cross-replica heavy-action slot
   * @param auditLogService failure audit
   */
  @Autowired
  public ManualReencryptionAcceptor(
      ReencryptionService reencryptionService,
      EncryptionOperations encryptionOperations,
      EncryptionKeyRepository keyRepository,
      IntegrityHeavyCryptoGate heavyActionGate,
      AuditLogService auditLogService) {
    this(
        reencryptionService,
        encryptionOperations,
        keyRepository,
        heavyActionGate,
        auditLogService,
        Executors.newSingleThreadExecutor(runnable -> {
          Thread thread = new Thread(runnable, "manual-reencryption");
          thread.setDaemon(true);
          return thread;
        }));
  }

  /**
   * Test constructor with an explicit executor.
   *
   * @param reencryptionService batch creation and enqueue
   * @param encryptionOperations encryption availability
   * @param keyRepository key lookup for the per-key trigger
   * @param heavyActionGate cross-replica heavy-action slot
   * @param auditLogService failure audit
   * @param executor background executor
   */
  ManualReencryptionAcceptor(
      ReencryptionService reencryptionService,
      EncryptionOperations encryptionOperations,
      EncryptionKeyRepository keyRepository,
      IntegrityHeavyCryptoGate heavyActionGate,
      AuditLogService auditLogService,
      Executor executor) {
    this.reencryptionService = reencryptionService;
    this.encryptionOperations = encryptionOperations;
    this.keyRepository = keyRepository;
    this.heavyActionGate = heavyActionGate;
    this.auditLogService = auditLogService;
    this.executor = executor;
    this.ownedExecutor = executor instanceof ExecutorService service ? service : null;
  }

  /** Stops the background thread on shutdown (an interrupted run leaves its batches PENDING). */
  @PreDestroy
  public void shutdown() {
    if (ownedExecutor != null) {
      ownedExecutor.shutdownNow();
    }
  }

  /**
   * Checks preconditions, takes the heavy-action slot and starts the run in the background.
   *
   * @param kind what to run
   * @param keyId old key for {@link Kind#KEY}; ignored otherwise
   * @param adminId acting Global Admin (for the failure audit)
   * @throws EncryptionLifecycleDisabledException when re-encryption is disabled
   * @throws IllegalStateException when encryption is not available (FULL, KEY)
   * @throws IllegalArgumentException when the key is unknown or PRIMARY (KEY)
   * @throws HeavyActionBusyException when another heavy action holds the slot
   */
  public void accept(Kind kind, Long keyId, Integer adminId) {
    if (!reencryptionService.isReencryptionEnabled()) {
      throw new EncryptionLifecycleDisabledException(
          EncryptionLifecycleDisabledException.Operation.REENCRYPTION);
    }
    if (kind != Kind.CREATE_ONLY && !encryptionOperations.isEncryptionAvailable()) {
      throw new IllegalStateException("Encryption not available");
    }
    if (kind == Kind.KEY) {
      EncryptionKey key =
          keyRepository
              .findById(keyId)
              .orElseThrow(() -> new IllegalArgumentException("Key not found: " + keyId));
      if (key.getKeyStatus() == EncryptionKey.KeyStatus.PRIMARY) {
        throw new IllegalArgumentException("Cannot re-encrypt PRIMARY key: " + keyId);
      }
    }
    if (!heavyActionGate.tryEnter(IntegrityHeavyCryptoGate.Holder.REENCRYPTION)) {
      throw new HeavyActionBusyException(heavyActionGate.holder());
    }
    try {
      executor.execute(() -> run(kind, keyId, adminId));
    } catch (RejectedExecutionException ex) {
      heavyActionGate.exit(IntegrityHeavyCryptoGate.Holder.REENCRYPTION);
      throw ex;
    }
  }

  private void run(Kind kind, Long keyId, Integer adminId) {
    try {
      switch (kind) {
        case FULL -> {
          ReencryptionService.ManualReencryptionEnqueueResult result =
              reencryptionService.enqueueFullReencryption();
          logger.info(
              "Manual full re-encryption: {} batch(es) enqueued: {}",
              result.batchesEnqueued(),
              result.batchIds());
        }
        case KEY -> {
          ReencryptionService.ManualReencryptionEnqueueResult result =
              reencryptionService.enqueueReencryptionForKey(keyId);
          logger.info(
              "Manual re-encryption for key {}: {} batch(es) enqueued: {}",
              keyId,
              result.batchesEnqueued(),
              result.batchIds());
        }
        case CREATE_ONLY -> {
          reencryptionService.createBatchesForOldKeys();
          logger.info("Manual re-encryption batch creation finished");
        }
        default -> throw new IllegalStateException("Unknown kind " + kind);
      }
    } catch (RuntimeException ex) { // CHECKSTYLE IGNORE IllegalCatch
      // Full exception in the log only; the audit row carries the class name (#785 pattern).
      logger.error("Manual re-encryption ({}) failed in the background", kind, ex);
      auditFailure(kind, keyId, adminId, ex);
    } finally {
      heavyActionGate.exit(IntegrityHeavyCryptoGate.Holder.REENCRYPTION);
    }
  }

  private void auditFailure(Kind kind, Long keyId, Integer adminId, RuntimeException failure) {
    String reason = failure.getClass().getSimpleName();
    AuditDetailsBuilder details =
        AuditDetailsBuilder.builder()
            .custom("kind", kind.name())
            .errorSummary("Manual re-encryption failed in the background: " + reason);
    if (keyId != null) {
      details.custom("key_id", keyId);
    }
    try {
      auditLogService.log(
          AuditLog.builder()
              .eventType(EventType.REENCRYPTION_FAILED)
              .eventAction(FAILED_ACTION)
              .eventStatus(EventStatus.ERROR)
              .apiName(ApiName.ADMIN_API)
              .ipAddress("127.0.0.1")
              .adminId(adminId)
              .eventDetails(details.toJson())
              .errorMessage(reason)
              .build());
    } catch (RuntimeException ex) { // CHECKSTYLE IGNORE IllegalCatch
      logger.warn("Failed to audit the manual re-encryption failure: {}", ex.getMessage());
    }
  }
}
