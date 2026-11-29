/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: NightlyIntegrityValidationSchedulerTest
 * Description: Grid-aligned window end, OQ4 A′ row, non-blocking skip retry and give-up audit (#745).
 */

package org.ezkey.audit.integrity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.ezkey.audit.asyncjob.IntegrityAsyncJobService;
import org.ezkey.audit.asyncjob.IntegrityNightlyTerminalService;
import org.ezkey.audit.domain.EventStatus;
import org.ezkey.audit.domain.EventType;
import org.ezkey.audit.domain.entity.AuditLog;
import org.ezkey.audit.service.AuditLogService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * Unit tests for {@link NightlyIntegrityValidationScheduler}.
 *
 * @since 2026
 */
@ExtendWith(MockitoExtension.class)
class NightlyIntegrityValidationSchedulerTest {

  @Mock private NightlyIntegrityProperties nightlyProperties;
  @Mock private AuditChainProperties chainProperties;
  @Mock private RetroactiveIntegrityValidationService validationService;
  @Mock private ScheduledJobLastRunService jobLastRunService;
  @Mock private IntegrityHeavyCryptoGate heavyCryptoGate;
  @Mock private IntegrityAsyncJobService integrityAsyncJobService;
  @Mock private IntegrityNightlyTerminalService nightlyTerminalService;
  @Mock private ObjectProvider<IntegrityAsyncJobService> integrityAsyncJobServiceProvider;
  @Mock private ObjectProvider<IntegrityNightlyTerminalService> nightlyTerminalServiceProvider;
  @Mock private AuditLogService auditLogService;
  @Mock private ObjectProvider<TaskScheduler> taskSchedulerProvider;
  @Mock private ObjectProvider<LockProvider> lockProviderProvider;
  @Mock private LockProvider lockProvider;
  @Mock private SimpleLock simpleLock;

  /** Controllable scheduler: records one-shot retries; the test runs them by hand. */
  private final List<Runnable> scheduledRetries = new ArrayList<>();

  private final List<Instant> scheduledAt = new ArrayList<>();

  private NightlyIntegrityValidationScheduler scheduler;

  @BeforeEach
  void setUp() {
    when(integrityAsyncJobServiceProvider.getIfAvailable()).thenReturn(integrityAsyncJobService);
    lenient()
        .when(nightlyTerminalServiceProvider.getIfAvailable())
        .thenReturn(nightlyTerminalService);
    TaskScheduler recording = mock(TaskScheduler.class);
    lenient()
        .when(recording.schedule(any(Runnable.class), any(Instant.class)))
        .thenAnswer(inv -> {
          scheduledRetries.add(inv.getArgument(0));
          scheduledAt.add(inv.getArgument(1));
          return mock(ScheduledFuture.class);
        });
    lenient().when(taskSchedulerProvider.getIfUnique()).thenReturn(recording);
    lenient().when(lockProviderProvider.getIfAvailable()).thenReturn(lockProvider);
    lenient().when(lockProvider.lock(any())).thenReturn(Optional.of(simpleLock));
    lenient()
        .when(jobLastRunService.findLastExecutionAt(ScheduledJobKey.NIGHTLY_INTEGRITY_VALIDATION))
        .thenReturn(Optional.empty());
    scheduler =
        new NightlyIntegrityValidationScheduler(
            nightlyProperties,
            chainProperties,
            validationService,
            jobLastRunService,
            heavyCryptoGate,
            integrityAsyncJobServiceProvider,
            nightlyTerminalServiceProvider,
            auditLogService,
            taskSchedulerProvider,
            lockProviderProvider);
  }

  @Test
  void runNightlyValidation_passesGridAlignedWindowEnd() {
    when(chainProperties.getWindowMinutes()).thenReturn(5);
    when(nightlyProperties.getWindowHours()).thenReturn(24);
    when(integrityAsyncJobService.isOperatorSlotRunning()).thenReturn(false);
    when(heavyCryptoGate.tryEnter(IntegrityHeavyCryptoGate.Holder.NIGHTLY)).thenReturn(true);
    when(validationService.validateWindow(any()))
        .thenReturn(
            RetroactiveIntegrityValidationService.RetroactiveIntegrityValidationResult.skipped(
                "test", "unused", RetroactiveIntegrityValidationTriggerSource.SCHEDULED));

    scheduler.runNightlyValidation();

    verify(validationService)
        .validateWindow(
            argThat(windowEnd -> {
              OffsetDateTime expected =
                  AuditChainScheduler.roundDownToWindow(OffsetDateTime.now(ZoneOffset.UTC), 5);
              long deltaSeconds = Math.abs(ChronoUnit.SECONDS.between(windowEnd, expected));
              return deltaSeconds < 300
                  && windowEnd.getSecond() == 0
                  && windowEnd.getNano() == 0
                  && windowEnd.getMinute() % 5 == 0;
            }));
    verify(nightlyTerminalService).tryInsertNightlyTerminalSucceeded(any());
    verify(jobLastRunService)
        .recordSuccess(eq(ScheduledJobKey.NIGHTLY_INTEGRITY_VALIDATION), any());
    verify(heavyCryptoGate).exit(IntegrityHeavyCryptoGate.Holder.NIGHTLY);
  }

  @Test
  @DisplayName("gate busy: no wait, one retry scheduled 5 min later, nothing recorded yet")
  void runNightlyValidation_gateBusy_schedulesRetry() {
    when(chainProperties.getWindowMinutes()).thenReturn(5);
    when(integrityAsyncJobService.isOperatorSlotRunning()).thenReturn(false);
    when(heavyCryptoGate.tryEnter(IntegrityHeavyCryptoGate.Holder.NIGHTLY)).thenReturn(false);

    Instant before = Instant.now();
    scheduler.runNightlyValidation();

    verify(validationService, never()).validateWindow(any());
    verify(heavyCryptoGate, never()).exit(IntegrityHeavyCryptoGate.Holder.NIGHTLY);
    verify(jobLastRunService, never()).recordFailure(any(), any(), any());
    verify(auditLogService, never()).log(any());
    assertThat(scheduledRetries).hasSize(1);
    assertThat(scheduledAt.getFirst())
        .isBetween(
            before.plus(NightlyIntegrityValidationScheduler.RETRY_DELAY),
            Instant.now().plus(NightlyIntegrityValidationScheduler.RETRY_DELAY));
  }

  @Test
  @DisplayName("operator RUNNING then free: retry validates the same window end and succeeds")
  void runNightlyValidation_operatorRunningThenFree_retrySucceedsSameWindow() {
    when(chainProperties.getWindowMinutes()).thenReturn(5);
    when(integrityAsyncJobService.isOperatorSlotRunning()).thenReturn(true, false);
    when(heavyCryptoGate.tryEnter(IntegrityHeavyCryptoGate.Holder.NIGHTLY)).thenReturn(true);
    when(validationService.validateWindow(any()))
        .thenReturn(
            RetroactiveIntegrityValidationService.RetroactiveIntegrityValidationResult.skipped(
                "test", "unused", RetroactiveIntegrityValidationTriggerSource.SCHEDULED));

    OffsetDateTime gridBefore = expectedWindowEnd();
    scheduler.runNightlyValidation();
    OffsetDateTime gridAfter = expectedWindowEnd();
    verify(heavyCryptoGate, never()).tryEnter(any());
    assertThat(scheduledRetries).hasSize(1);

    scheduledRetries.getFirst().run();

    ArgumentCaptor<OffsetDateTime> windowEnd = ArgumentCaptor.forClass(OffsetDateTime.class);
    verify(validationService).validateWindow(windowEnd.capture());
    // Same grid-aligned window end as the cron attempt (not recomputed at retry time).
    assertThat(windowEnd.getValue()).isIn(gridBefore, gridAfter);
    verify(jobLastRunService)
        .recordSuccess(eq(ScheduledJobKey.NIGHTLY_INTEGRITY_VALIDATION), any());
    verify(jobLastRunService, never()).recordFailure(any(), any(), any());
    verify(auditLogService, never()).log(any());
    verify(heavyCryptoGate).exit(IntegrityHeavyCryptoGate.Holder.NIGHTLY);
    assertThat(scheduledRetries).hasSize(1);
  }

  @Test
  @DisplayName("gate busy for 12 retries: gives up with one registry failure and one audit entry")
  void runNightlyValidation_gateBusyEveryRetry_givesUpWithExactlyOneAudit() {
    when(chainProperties.getWindowMinutes()).thenReturn(5);
    when(nightlyProperties.getWindowHours()).thenReturn(24);
    when(integrityAsyncJobService.isOperatorSlotRunning()).thenReturn(false);
    when(heavyCryptoGate.tryEnter(IntegrityHeavyCryptoGate.Holder.NIGHTLY)).thenReturn(false);

    scheduler.runNightlyValidation();
    for (int i = 0; i < scheduledRetries.size(); i++) {
      scheduledRetries.get(i).run();
    }

    assertThat(scheduledRetries).hasSize(NightlyIntegrityValidationScheduler.MAX_RETRIES);
    verify(heavyCryptoGate, times(NightlyIntegrityValidationScheduler.MAX_RETRIES + 1))
        .tryEnter(IntegrityHeavyCryptoGate.Holder.NIGHTLY);
    verify(validationService, never()).validateWindow(any());
    verify(nightlyTerminalService, never()).tryInsertNightlyTerminalFailed(any(), any(), any());
    verify(jobLastRunService)
        .recordFailure(
            eq(ScheduledJobKey.NIGHTLY_INTEGRITY_VALIDATION),
            any(),
            eq(
                NightlyIntegrityValidationScheduler.GATE_BUSY_SKIP_SUMMARY
                    + " (gave up after 12 retries)"));

    ArgumentCaptor<AuditLog> audit = ArgumentCaptor.forClass(AuditLog.class);
    verify(auditLogService, times(1)).log(audit.capture());
    AuditLog entry = audit.getValue();
    assertThat(entry.getEventType()).isEqualTo(EventType.NIGHTLY_INTEGRITY_VALIDATION_COMPLETED);
    assertThat(entry.getEventAction())
        .isEqualTo(NightlyIntegrityValidationScheduler.SKIPPED_EVENT_ACTION);
    assertThat(entry.getEventStatus()).isEqualTo(EventStatus.FAILURE);
    assertThat(entry.getAdminId()).isNull();
    assertThat(entry.getEventDetails())
        .contains("\"outcome\":\"SKIPPED\"")
        .contains("\"attempts\":13")
        .contains("\"reason\":\"" + NightlyIntegrityValidationScheduler.GATE_BUSY_SKIP_SUMMARY)
        .contains("\"windowStart\"")
        .contains("\"windowEnd\"");
  }

  @Test
  @DisplayName("no TaskScheduler bean: gives up at once with one audit (operator reason)")
  void runNightlyValidation_noTaskScheduler_givesUpImmediately() {
    when(taskSchedulerProvider.getIfUnique()).thenReturn(null);
    when(chainProperties.getWindowMinutes()).thenReturn(5);
    when(nightlyProperties.getWindowHours()).thenReturn(24);
    when(integrityAsyncJobService.isOperatorSlotRunning()).thenReturn(true);

    scheduler.runNightlyValidation();

    verify(jobLastRunService)
        .recordFailure(
            eq(ScheduledJobKey.NIGHTLY_INTEGRITY_VALIDATION),
            any(),
            eq(NightlyIntegrityValidationScheduler.OPERATOR_JOB_SKIP_SUMMARY));
    ArgumentCaptor<AuditLog> audit = ArgumentCaptor.forClass(AuditLog.class);
    verify(auditLogService, times(1)).log(audit.capture());
    assertThat(audit.getValue().getEventDetails()).contains("\"attempts\":1");
  }

  @Test
  @DisplayName("operator-job check throws: counted as a skip, retries continue, no leak")
  void retry_probeThrows_isSkipAndRetries() {
    when(chainProperties.getWindowMinutes()).thenReturn(5);
    when(integrityAsyncJobService.isOperatorSlotRunning())
        .thenReturn(true)
        .thenThrow(new DataAccessResourceFailureException("SELECT secret"));

    scheduler.runNightlyValidation();
    scheduledRetries.getFirst().run();

    assertThat(scheduledRetries).hasSize(2);
    verify(jobLastRunService, never()).recordFailure(any(), any(), any());
    verify(auditLogService, never()).log(any());
  }

  @Test
  @DisplayName("retry runs under the nightly ShedLock and releases it")
  void retry_takesAndReleasesNightlyShedLock() {
    when(chainProperties.getWindowMinutes()).thenReturn(5);
    when(integrityAsyncJobService.isOperatorSlotRunning()).thenReturn(true, false);
    when(heavyCryptoGate.tryEnter(IntegrityHeavyCryptoGate.Holder.NIGHTLY)).thenReturn(true);
    when(validationService.validateWindow(any()))
        .thenReturn(
            RetroactiveIntegrityValidationService.RetroactiveIntegrityValidationResult.skipped(
                "test", "unused", RetroactiveIntegrityValidationTriggerSource.SCHEDULED));

    scheduler.runNightlyValidation();
    scheduledRetries.getFirst().run();

    verify(lockProvider)
        .lock(
            argThat(config ->
                NightlyIntegrityShedLockProbe.NIGHTLY_LOCK_NAME.equals(config.getName())
                    && config.getLockAtMostFor().equals(Duration.ofHours(2))));
    verify(simpleLock).unlock();
    verify(validationService).validateWindow(any());
  }

  @Test
  @DisplayName("retry finds the nightly lock held elsewhere: no validation, next retry scheduled")
  void retry_lockHeldElsewhere_reschedules() {
    when(chainProperties.getWindowMinutes()).thenReturn(5);
    when(integrityAsyncJobService.isOperatorSlotRunning()).thenReturn(true);
    when(lockProvider.lock(any())).thenReturn(Optional.empty());

    scheduler.runNightlyValidation();
    scheduledRetries.getFirst().run();

    verify(validationService, never()).validateWindow(any());
    verify(integrityAsyncJobService, times(1)).isOperatorSlotRunning();
    assertThat(scheduledRetries).hasSize(2);
  }

  @Test
  @DisplayName("peer node recorded tonight's run: retry stops, no validation, no audit")
  void retry_peerRecorded_stopsChain() {
    when(chainProperties.getWindowMinutes()).thenReturn(5);
    when(integrityAsyncJobService.isOperatorSlotRunning()).thenReturn(true);

    scheduler.runNightlyValidation();
    when(jobLastRunService.findLastExecutionAt(ScheduledJobKey.NIGHTLY_INTEGRITY_VALIDATION))
        .thenReturn(Optional.of(OffsetDateTime.now(ZoneOffset.UTC)));
    scheduledRetries.getFirst().run();

    verify(validationService, never()).validateWindow(any());
    verify(lockProvider, never()).lock(any());
    verify(auditLogService, never()).log(any());
    assertThat(scheduledRetries).hasSize(1);
  }

  @Test
  @DisplayName("new cron run supersedes an older chain: the old retry does nothing")
  void retry_supersededByNewCron_doesNothing() {
    when(chainProperties.getWindowMinutes()).thenReturn(5);
    when(integrityAsyncJobService.isOperatorSlotRunning()).thenReturn(true);

    scheduler.runNightlyValidation();
    scheduler.runNightlyValidation();
    scheduledRetries.getFirst().run();

    verify(integrityAsyncJobService, times(2)).isOperatorSlotRunning();
    assertThat(scheduledRetries).hasSize(2);
  }

  @Test
  @DisplayName("scheduler rejects the retry: gives up at once with one audit")
  void cron_retryRejected_givesUp() {
    TaskScheduler rejecting = mock(TaskScheduler.class);
    when(rejecting.schedule(any(Runnable.class), any(Instant.class)))
        .thenThrow(new org.springframework.core.task.TaskRejectedException("shutdown"));
    when(taskSchedulerProvider.getIfUnique()).thenReturn(rejecting);
    when(chainProperties.getWindowMinutes()).thenReturn(5);
    when(nightlyProperties.getWindowHours()).thenReturn(24);
    when(integrityAsyncJobService.isOperatorSlotRunning()).thenReturn(false);
    when(heavyCryptoGate.tryEnter(IntegrityHeavyCryptoGate.Holder.NIGHTLY)).thenReturn(false);

    scheduler.runNightlyValidation();

    verify(jobLastRunService)
        .recordFailure(
            eq(ScheduledJobKey.NIGHTLY_INTEGRITY_VALIDATION),
            any(),
            eq(NightlyIntegrityValidationScheduler.GATE_BUSY_SKIP_SUMMARY));
    verify(auditLogService, times(1)).log(any());
  }

  @Test
  @DisplayName("real single-thread scheduler: other tasks run while a retry waits")
  void retryWait_doesNotBlockOtherScheduledTasks() throws Exception {
    ThreadPoolTaskScheduler realScheduler = new ThreadPoolTaskScheduler();
    realScheduler.setPoolSize(1); // admin-api default
    realScheduler.initialize();
    try {
      when(taskSchedulerProvider.getIfUnique()).thenReturn(realScheduler);
      when(chainProperties.getWindowMinutes()).thenReturn(5);
      when(integrityAsyncJobService.isOperatorSlotRunning()).thenReturn(false);
      AtomicBoolean gateFree = new AtomicBoolean(false);
      when(heavyCryptoGate.tryEnter(IntegrityHeavyCryptoGate.Holder.NIGHTLY))
          .thenAnswer(_ -> gateFree.get());
      CountDownLatch validated = new CountDownLatch(1);
      when(validationService.validateWindow(any()))
          .thenAnswer(_ -> {
            validated.countDown();
            return RetroactiveIntegrityValidationService.RetroactiveIntegrityValidationResult
                .skipped("test", "unused", RetroactiveIntegrityValidationTriggerSource.SCHEDULED);
          });
      NightlyIntegrityValidationScheduler shortDelay =
          new NightlyIntegrityValidationScheduler(
              nightlyProperties,
              chainProperties,
              validationService,
              jobLastRunService,
              heavyCryptoGate,
              integrityAsyncJobServiceProvider,
              nightlyTerminalServiceProvider,
              auditLogService,
              taskSchedulerProvider,
              lockProviderProvider,
              Duration.ofMillis(100),
              1_000);

      // Cron attempt runs on the only scheduler thread, like @Scheduled in admin-api.
      CountDownLatch cronReturned = new CountDownLatch(1);
      realScheduler.execute(() -> {
        shortDelay.runNightlyValidation();
        cronReturned.countDown();
      });
      assertThat(cronReturned.await(2, TimeUnit.SECONDS)).isTrue();

      // Another task (stand-in for AuditChainScheduler / heartbeat) runs while the retry waits.
      CountDownLatch otherTaskRan = new CountDownLatch(1);
      realScheduler.execute(otherTaskRan::countDown);
      assertThat(otherTaskRan.await(2, TimeUnit.SECONDS)).isTrue();
      assertThat(validated.getCount()).isEqualTo(1);

      gateFree.set(true);
      assertThat(validated.await(5, TimeUnit.SECONDS)).isTrue();
    } finally {
      realScheduler.shutdown();
    }
  }

  @Test
  @DisplayName("validation exception: FAILED row + recordFailure both use simpleName (#741)")
  void runNightlyValidation_validationException_failedRowAndSimpleName() {
    when(chainProperties.getWindowMinutes()).thenReturn(5);
    when(nightlyProperties.getWindowHours()).thenReturn(24);
    when(integrityAsyncJobService.isOperatorSlotRunning()).thenReturn(false);
    when(heavyCryptoGate.tryEnter(IntegrityHeavyCryptoGate.Holder.NIGHTLY)).thenReturn(true);
    when(validationService.validateWindow(any()))
        .thenThrow(new DataAccessResourceFailureException("SELECT * FROM secrets WHERE x='leak'"));

    scheduler.runNightlyValidation();

    verify(nightlyTerminalService)
        .tryInsertNightlyTerminalFailed(any(), any(), eq("DataAccessResourceFailureException"));
    verify(jobLastRunService)
        .recordFailure(
            eq(ScheduledJobKey.NIGHTLY_INTEGRITY_VALIDATION),
            any(),
            eq("DataAccessResourceFailureException"));
    verify(jobLastRunService, never())
        .recordFailure(any(), any(), argThat(msg -> msg != null && msg.contains("SELECT")));
    verify(heavyCryptoGate).exit(IntegrityHeavyCryptoGate.Holder.NIGHTLY);
  }

  @Test
  @DisplayName("no async-job beans: still records SUCCESS without terminal insert")
  void runNightlyValidation_noAsyncJobBean_stillSucceeds() {
    when(integrityAsyncJobServiceProvider.getIfAvailable()).thenReturn(null);
    when(nightlyTerminalServiceProvider.getIfAvailable()).thenReturn(null);
    scheduler =
        new NightlyIntegrityValidationScheduler(
            nightlyProperties,
            chainProperties,
            validationService,
            jobLastRunService,
            heavyCryptoGate,
            integrityAsyncJobServiceProvider,
            nightlyTerminalServiceProvider,
            auditLogService,
            taskSchedulerProvider,
            lockProviderProvider);
    when(chainProperties.getWindowMinutes()).thenReturn(5);
    when(nightlyProperties.getWindowHours()).thenReturn(24);
    when(heavyCryptoGate.tryEnter(IntegrityHeavyCryptoGate.Holder.NIGHTLY)).thenReturn(true);
    when(validationService.validateWindow(any()))
        .thenReturn(
            RetroactiveIntegrityValidationService.RetroactiveIntegrityValidationResult.skipped(
                "test", "HMAC inactive", RetroactiveIntegrityValidationTriggerSource.SCHEDULED));

    scheduler.runNightlyValidation();

    verify(jobLastRunService)
        .recordSuccess(eq(ScheduledJobKey.NIGHTLY_INTEGRITY_VALIDATION), any());
    verify(heavyCryptoGate).exit(IntegrityHeavyCryptoGate.Holder.NIGHTLY);
  }

  private static OffsetDateTime expectedWindowEnd() {
    return AuditChainScheduler.roundDownToWindow(OffsetDateTime.now(ZoneOffset.UTC), 5);
  }
}
