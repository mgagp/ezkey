/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: AuditChainSchedulerTransactionTest
 * Description: a failed gap check no longer dooms the checkpoint transaction (#1542).
 */

package org.ezkey.audit.integrity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.ezkey.alert.domain.AlertSeverity;
import org.ezkey.alert.domain.AlertType;
import org.ezkey.alert.service.AlertService;
import org.ezkey.audit.domain.repository.AuditLogRepository;
import org.ezkey.audit.service.AuditLogService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.SmartTransactionObject;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The checkpoint run behind its real transactional proxy: a repository or alert failure during the
 * pre-lookback gap check rolls back only the gap-check transaction, and the run still commits its
 * checkpoints without {@code UnexpectedRollbackException} (#1542).
 *
 * @since 2026
 */
@DisplayName("AuditChainScheduler transactions")
class AuditChainSchedulerTransactionTest {

  private final AuditChainProperties chainProperties = new AuditChainProperties();
  private final AuditChainCheckpointRepository checkpointRepository =
      mock(AuditChainCheckpointRepository.class);
  private final AuditLogRepository auditLogRepository = mock(AuditLogRepository.class);
  private final AuditHmacService auditHmacService = mock(AuditHmacService.class);
  private final AlertService alertService = mock(AlertService.class);
  private final ScheduledJobLastRunService jobLastRunService =
      mock(ScheduledJobLastRunService.class);
  private final RecordingTransactionManager tx = new RecordingTransactionManager();

  private AuditChainScheduler scheduler;

  @BeforeEach
  void setUp() {
    chainProperties.setWindowMinutes(5);
    chainProperties.setLookbackMinutes(60);
    when(auditHmacService.isActive()).thenReturn(true);
    when(auditHmacService.computeHmac(anyString())).thenReturn("hmac");
    scheduler = proxy();
  }

  @Test
  @DisplayName("a failed checkpoint read in the gap check rolls back only that check")
  void gapCheckReadFailure_runStillCommitsCheckpoints() {
    AtomicInteger findLatestCalls = new AtomicInteger();
    when(checkpointRepository.findLatest())
        .thenAnswer(_ -> {
          if (findLatestCalls.getAndIncrement() == 0) {
            failInParticipatingTransaction();
          }
          return Optional.empty();
        });

    assertDoesNotThrow(scheduler::createCheckpoints);

    assertThat(tx.rollbacks).as("gap-check transaction").isEqualTo(1);
    assertThat(tx.commits).as("checkpoint transaction").isEqualTo(1);
    verify(checkpointRepository).save(any(AuditChainCheckpoint.class));
    verify(jobLastRunService).recordSuccess(eq(ScheduledJobKey.AUDIT_CHAIN_CHECKPOINT), any());
  }

  @Test
  @DisplayName("a failed gap alert rolls back only the gap check; checkpoints still commit")
  void gapAlertFailure_runStillCommitsCheckpoints() {
    AuditChainCheckpoint stale = staleCheckpoint();
    when(checkpointRepository.findLatest()).thenReturn(Optional.of(stale));
    when(checkpointRepository.findEarliest()).thenReturn(Optional.of(stale));
    when(alertService.raiseOrTouch(any(), any(), anyString(), anyString()))
        .thenAnswer(_ -> {
          failInParticipatingTransaction();
          return null;
        });

    assertDoesNotThrow(scheduler::createCheckpoints);

    assertThat(tx.rollbacks).as("gap-check transaction").isEqualTo(1);
    assertThat(tx.commits).as("checkpoint transaction").isEqualTo(1);
    verify(checkpointRepository, times(12)).save(any(AuditChainCheckpoint.class));
  }

  @Test
  @DisplayName("a detected gap raises the alert in its own committed transaction")
  void gapDetected_alertCommittedSeparately() {
    AuditChainCheckpoint stale = staleCheckpoint();
    when(checkpointRepository.findLatest()).thenReturn(Optional.of(stale));
    when(checkpointRepository.findEarliest()).thenReturn(Optional.of(stale));

    assertDoesNotThrow(scheduler::createCheckpoints);

    verify(alertService)
        .raiseOrTouch(
            eq(AlertType.AUDIT_CHAIN_GAP_PENDING),
            eq(AlertSeverity.WARNING),
            eq("AUDIT_CHAIN_GAP_PENDING:7"),
            anyString());
    assertThat(tx.commits).as("gap check, then checkpoints").isEqualTo(2);
    assertThat(tx.rollbacks).isZero();
  }

  /** A checkpoint whose window ended a day ago: before any lookback window. */
  private static AuditChainCheckpoint staleCheckpoint() {
    OffsetDateTime end = OffsetDateTime.now(ZoneOffset.UTC).minusDays(1);
    AuditChainCheckpoint checkpoint = new AuditChainCheckpoint();
    checkpoint.setCheckpointId(7L);
    checkpoint.setWindowStart(end.minusMinutes(5));
    checkpoint.setWindowEnd(end);
    checkpoint.setChainHmac("prev");
    return checkpoint;
  }

  /** What a Spring Data or {@code @Transactional} call does when the database fails. */
  private void failInParticipatingTransaction() {
    new TransactionTemplate(tx)
        .executeWithoutResult(_ -> {
          throw new DataAccessResourceFailureException("connection refused");
        });
  }

  private AuditChainScheduler proxy() {
    AuditChainScheduler target =
        new AuditChainScheduler(
            chainProperties,
            checkpointRepository,
            auditLogRepository,
            auditHmacService,
            mock(AuditLogService.class),
            alertService,
            jobLastRunService,
            tx);
    ProxyFactory factory = new ProxyFactory(target);
    factory.setProxyTargetClass(true);
    factory.addAdvice(
        new TransactionInterceptor(
            (TransactionManager) tx, new AnnotationTransactionAttributeSource()));
    return (AuditChainScheduler) factory.getProxy();
  }

  /**
   * Records outcomes, honours participant rollback-only and supports REQUIRES_NEW. Like the JPA
   * manager, each call gets a fresh transaction object bound to the current resource; suspending
   * unbinds it, so a new transaction never shares rollback-only state with the suspended one.
   */
  private static final class RecordingTransactionManager
      extends AbstractPlatformTransactionManager {

    private static final long serialVersionUID = 1L;

    private transient Resource current;
    private int commits;
    private int rollbacks;

    @Override
    protected Object doGetTransaction() {
      return new TxObject(current);
    }

    @Override
    protected boolean isExistingTransaction(Object transaction) {
      return ((TxObject) transaction).resource != null;
    }

    @Override
    protected void doBegin(Object transaction, TransactionDefinition definition) {
      current = new Resource();
      ((TxObject) transaction).resource = current;
    }

    @Override
    protected Object doSuspend(Object transaction) {
      ((TxObject) transaction).resource = null;
      Resource suspended = current;
      current = null;
      return suspended;
    }

    @Override
    protected void doResume(Object transaction, Object suspendedResources) {
      current = (Resource) suspendedResources;
    }

    @Override
    protected void doCommit(DefaultTransactionStatus status) {
      commits++;
    }

    @Override
    protected void doRollback(DefaultTransactionStatus status) {
      rollbacks++;
    }

    @Override
    protected void doSetRollbackOnly(DefaultTransactionStatus status) {
      ((TxObject) status.getTransaction()).resource.rollbackOnly = true;
    }

    @Override
    protected void doCleanupAfterCompletion(Object transaction) {
      current = null;
    }
  }

  /** The bound "connection": carries the rollback-only flag that participants share. */
  private static final class Resource {
    private boolean rollbackOnly;
  }

  private static final class TxObject implements SmartTransactionObject {
    private Resource resource;

    TxObject(Resource resource) {
      this.resource = resource;
    }

    @Override
    public boolean isRollbackOnly() {
      return resource != null && resource.rollbackOnly;
    }

    @Override
    public void flush() {
      // nothing to flush
    }
  }
}
