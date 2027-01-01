/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: PartitionSchedulerServiceTest
 * Description: Horizon, failure registry, alert, and ShedLock startup behaviour.
 */

package org.ezkey.database.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.ezkey.alert.domain.AlertResolutionReason;
import org.ezkey.alert.domain.AlertSeverity;
import org.ezkey.alert.domain.AlertType;
import org.ezkey.alert.service.AlertService;
import org.ezkey.audit.integrity.ScheduledJobKey;
import org.ezkey.audit.integrity.ScheduledJobLastRunService;
import org.ezkey.util.Sleeper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Unit tests for {@link PartitionSchedulerService}.
 *
 * <p>The PostgreSQL proof of a missing partition and of a grants-style function failure lives in
 * {@link PartitionSchedulerPostgresTest}.
 *
 * @since 2026
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Partition scheduler service")
class PartitionSchedulerServiceTest {

  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2026-11-13T15:00:00Z"), ZoneOffset.UTC);

  private static final String SUCCESS_SCOPE = "UTC 2026-11..2027-02 monthsAhead=3";

  private static final String FAILURE_PAYLOAD =
      "{\"monthsAhead\":3,\"from\":\"2026-11\",\"to\":\"2027-02\",\"failedTargets\":8,"
          + "\"error\":\"PersistenceException\"}";

  @Mock private EntityManager entityManager;
  @Mock private jakarta.persistence.Query nativeQuery;
  @Mock private ScheduledJobLastRunService jobLastRunService;
  @Mock private AlertService alertService;
  @Mock private PlatformTransactionManager transactionManager;
  @Mock private ObjectProvider<LockProvider> lockProvider;

  private PartitionSchedulerService service;

  private final List<String> statementTimeouts = new ArrayList<>();

  @BeforeEach
  void setUp() {
    statementTimeouts.clear();
    lenient()
        .when(transactionManager.getTransaction(any()))
        .thenReturn(mock(TransactionStatus.class));
    service = newService(PartitionSchedulerService.DEFAULT_MONTHS_AHEAD, true);
  }

  @Test
  @DisplayName(
      "horizon calls create_monthly_partition for current month through three months ahead")
  void createNextMonthPartitions_coversCurrentMonthAndThreeAhead() {
    stubFunctionResult(Boolean.TRUE);

    service.createNextMonthPartitions();

    verify(entityManager, times(16)).createNativeQuery(anyString());
    assertEquals(8, statementTimeouts.size());
    assertTrue(
        statementTimeouts.stream()
            .allMatch(PartitionSchedulerService.statementTimeoutLiteral()::equals));
    ArgumentCaptor<String> tableCaptor = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<String> partitionCaptor = ArgumentCaptor.forClass(String.class);
    verify(nativeQuery, times(8)).setParameter(eq("tableName"), tableCaptor.capture());
    verify(nativeQuery, times(8)).setParameter(eq("partitionName"), partitionCaptor.capture());

    assertTrue(tableCaptor.getAllValues().contains("ezkey_auth_attempt"));
    assertTrue(tableCaptor.getAllValues().contains("ezkey_audit_log"));
    assertTrue(partitionCaptor.getAllValues().contains("ezkey_auth_attempt_2026_11"));
    assertTrue(partitionCaptor.getAllValues().contains("ezkey_auth_attempt_2027_02"));
    assertTrue(partitionCaptor.getAllValues().contains("ezkey_audit_log_2026_11"));
    assertTrue(partitionCaptor.getAllValues().contains("ezkey_audit_log_2027_02"));
    for (String partition : partitionCaptor.getAllValues()) {
      assertTrue(
          Pattern.matches("ezkey_(auth_attempt|audit_log)_\\d{4}_\\d{2}", partition), partition);
    }
    verify(jobLastRunService).recordSuccess(ScheduledJobKey.PARTITION_CREATION, SUCCESS_SCOPE);
    verify(alertService)
        .resolveByDedupeKey(
            PartitionSchedulerService.ALERT_DEDUPE_KEY,
            AlertResolutionReason.PARTITION_HORIZON_RESTORED,
            null);
    verify(alertService, never()).raiseOrTouch(any(), any(), any(), any());
  }

  @Test
  @DisplayName("an existing partition is still a successful horizon")
  void createNextMonthPartitions_whenAlreadyExists_recordsSuccess() {
    stubFunctionResult(Boolean.FALSE);

    service.createNextMonthPartitions();

    verify(jobLastRunService)
        .recordSuccess(eq(ScheduledJobKey.PARTITION_CREATION), eq(SUCCESS_SCOPE));
  }

  @Test
  @DisplayName("function failure is recorded and alerted without the driver message")
  void createNextMonthPartitions_whenFunctionFails_recordsFailureAndRaisesAlert() {
    stubQuery();
    when(nativeQuery.getSingleResult())
        .thenThrow(new PersistenceException("SELECT secret FROM ezkey_auth_attempt"));

    assertDoesNotThrow(() -> service.createNextMonthPartitions());

    verify(entityManager, times(16)).createNativeQuery(anyString());
    verify(jobLastRunService)
        .recordFailure(
            ScheduledJobKey.PARTITION_CREATION,
            "UTC 2026-11..2027-02 monthsAhead=3 failed=8/8",
            "PersistenceException");
    verify(jobLastRunService, never())
        .recordFailure(any(), any(), org.mockito.ArgumentMatchers.contains("SELECT"));
    verify(alertService)
        .raiseOrTouch(
            AlertType.PARTITION_CREATION_FAILED,
            AlertSeverity.CRITICAL,
            PartitionSchedulerService.ALERT_DEDUPE_KEY,
            FAILURE_PAYLOAD);
    verify(jobLastRunService, never()).recordSuccess(any(), any());
  }

  @Test
  @DisplayName("a non-boolean function result is a failure, not a created partition")
  void createNextMonthPartitions_whenResultIsNotBoolean_recordsFailureAndRaisesAlert() {
    stubQuery();
    when(nativeQuery.getSingleResult()).thenReturn("t");

    assertDoesNotThrow(() -> service.createNextMonthPartitions());

    String payload =
        "{\"monthsAhead\":3,\"from\":\"2026-11\",\"to\":\"2027-02\",\"failedTargets\":8,"
            + "\"error\":\"IllegalStateException\"}";
    verify(jobLastRunService)
        .recordFailure(
            ScheduledJobKey.PARTITION_CREATION,
            "UTC 2026-11..2027-02 monthsAhead=3 failed=8/8",
            "IllegalStateException");
    verify(alertService)
        .raiseOrTouch(
            AlertType.PARTITION_CREATION_FAILED,
            AlertSeverity.CRITICAL,
            PartitionSchedulerService.ALERT_DEDUPE_KEY,
            payload);
    verify(jobLastRunService, never()).recordSuccess(any(), any());
  }

  @Test
  @DisplayName("a down last-run registry still raises the partition alert")
  void createNextMonthPartitions_whenOutcomeRegistryFails_stillRaisesAlert() {
    stubQuery();
    when(nativeQuery.getSingleResult()).thenThrow(new PersistenceException("permission denied"));
    doThrow(new IllegalStateException("registry down"))
        .when(jobLastRunService)
        .recordFailure(any(), any(), any());

    assertDoesNotThrow(() -> service.createNextMonthPartitions());

    verify(alertService)
        .raiseOrTouch(
            eq(AlertType.PARTITION_CREATION_FAILED),
            eq(AlertSeverity.CRITICAL),
            eq(PartitionSchedulerService.ALERT_DEDUPE_KEY),
            eq(FAILURE_PAYLOAD));
  }

  @Test
  @DisplayName("a down alert store does not undo a restored horizon record")
  void createNextMonthPartitions_whenAlertResolveFails_stillRecordsSuccess() {
    stubFunctionResult(Boolean.TRUE);
    doThrow(new IllegalStateException("alert store down"))
        .when(alertService)
        .resolveByDedupeKey(any(), any(), isNull());

    assertDoesNotThrow(() -> service.createNextMonthPartitions());

    verify(jobLastRunService).recordSuccess(ScheduledJobKey.PARTITION_CREATION, SUCCESS_SCOPE);
  }

  @Test
  @DisplayName("one failed target still attempts the rest of the horizon")
  void createNextMonthPartitions_partialFailure_continues() {
    stubQuery();
    when(nativeQuery.getSingleResult())
        .thenThrow(new PersistenceException("permission denied"))
        .thenReturn(Boolean.TRUE);

    service.createNextMonthPartitions();

    verify(nativeQuery, times(8)).getSingleResult();
    verify(jobLastRunService)
        .recordFailure(
            eq(ScheduledJobKey.PARTITION_CREATION),
            eq("UTC 2026-11..2027-02 monthsAhead=3 failed=1/8"),
            eq("PersistenceException"));
  }

  @Test
  @DisplayName("months-ahead below 1 still covers the next month")
  void monthsAhead_belowMinimum_clampsToNextMonth() {
    service = newService(0, true);
    stubFunctionResult(Boolean.TRUE);

    service.createNextMonthPartitions();

    verify(entityManager, times(8)).createNativeQuery(anyString());
    verify(jobLastRunService)
        .recordSuccess(ScheduledJobKey.PARTITION_CREATION, "UTC 2026-11..2026-12 monthsAhead=1");
  }

  @Test
  @DisplayName("months-ahead above 12 is capped")
  void monthsAhead_aboveMaximum_capsAtTwelve() {
    service = newService(100, true);
    stubFunctionResult(Boolean.TRUE);

    service.createNextMonthPartitions();

    verify(entityManager, times(52)).createNativeQuery(anyString());
  }

  @Test
  @DisplayName("startup skips when another instance holds DB_PARTITION_CREATION")
  void startup_whenLockHeld_doesNotCreateOrRecordFailure() {
    LockProvider locks = mock(LockProvider.class);
    when(locks.lock(any())).thenReturn(Optional.empty());
    when(lockProvider.getIfAvailable()).thenReturn(locks);

    service.ensurePartitionsOnStartup();

    verify(entityManager, never()).createNativeQuery(anyString());
    verify(jobLastRunService, never()).recordFailure(any(), any(), any());
    verify(jobLastRunService, never()).recordSuccess(any(), any());
  }

  @Test
  @DisplayName("startup creates the horizon under the same lock and releases it")
  void startup_whenLockAcquired_createsHorizonAndUnlocks() {
    SimpleLock held = mock(SimpleLock.class);
    LockProvider locks = mock(LockProvider.class);
    when(locks.lock(any())).thenReturn(Optional.of(held));
    when(lockProvider.getIfAvailable()).thenReturn(locks);
    stubFunctionResult(Boolean.TRUE);

    service.ensurePartitionsOnStartup();

    verify(jobLastRunService).recordSuccess(ScheduledJobKey.PARTITION_CREATION, SUCCESS_SCOPE);
    verify(held).unlock();
  }

  @Test
  @DisplayName("worst case is attempts x (statement_timeout + backoff) x targets, inside PT10M")
  void worstCaseLockTimeoutStaysInsideShedLock() throws Exception {
    assertTrue(
        PartitionSchedulerService.LOCK_TIMEOUT.compareTo(PartitionSchedulerService.DEADLOCK_TIMEOUT)
            < 0);
    Duration backoff = PartitionSchedulerService.maxBackoff();
    int targets = (PartitionSchedulerService.MAX_MONTHS_AHEAD + 1) * 2;
    Duration perAttempt = PartitionSchedulerService.STATEMENT_TIMEOUT.plus(backoff);
    Duration worst =
        perAttempt
            .multipliedBy(PartitionSchedulerService.LOCK_NOT_AVAILABLE_ATTEMPTS)
            .multipliedBy(targets);
    assertEquals(worst, PartitionSchedulerService.maxPartitionPass());
    Duration lockTimeoutOnly =
        PartitionSchedulerService.LOCK_TIMEOUT
            .multipliedBy(PartitionSchedulerService.LOCK_NOT_AVAILABLE_ATTEMPTS)
            .multipliedBy(targets);
    assertTrue(
        worst.compareTo(lockTimeoutOnly) > 0,
        () -> worst + " must be the statement_timeout bound, not " + lockTimeoutOnly);
    SchedulerLock lock =
        PartitionSchedulerService.class
            .getMethod("createNextMonthPartitions")
            .getAnnotation(SchedulerLock.class);
    assertNotNull(lock);
    Duration atMost = Duration.parse(lock.lockAtMostFor());
    assertEquals(PartitionSchedulerService.LOCK_AT_MOST, atMost);
    assertEquals(Duration.ofMinutes(10), atMost);
    assertTrue(worst.compareTo(atMost) < 0, () -> worst + " is not under " + atMost);
    System.out.println(
        "PARTITION-1656 worstCase attempts="
            + PartitionSchedulerService.LOCK_NOT_AVAILABLE_ATTEMPTS
            + " statementTimeout="
            + PartitionSchedulerService.STATEMENT_TIMEOUT
            + " backoff="
            + backoff
            + " targets="
            + targets
            + " worst="
            + worst
            + " lockAtMostFor="
            + atMost);

    String sql = migration("db/migration/V37__partition_lock_timeout_under_deadlock_timeout.sql");
    assertTrue(
        sql.contains(
            "set_config('lock_timeout', '"
                + PartitionSchedulerService.lockTimeoutLiteral()
                + "', true)"));
    assertTrue(sql.contains("ezkey_auth_attempt"));
    assertTrue(sql.contains("ezkey_audit_log"));

    String v38 = migration("db/migration/V38__partition_attach_busy_instead_of_lock_timeout.sql");
    assertTrue(v38.contains("WHEN lock_not_available"));
    assertTrue(v38.contains("RETURN NULL"));
    assertTrue(v38.contains("LEAST(" + PartitionSchedulerService.LOCK_TIMEOUT.toMillis()));
    assertTrue(v38.contains("LEAST(500, deadlock_ms / 2)"));
    assertTrue(v38.contains("deadlock_timeout"));
    assertFalse(v38.contains("set_config('lock_timeout', '500ms', true)"));
    assertFalse(v38.contains("SET LOCAL statement_timeout"));
    assertTrue(v38.contains("set_config('statement_timeout'"));
    assertTrue(v38.contains("under 2 ms"));
    assertTrue(v38.contains("22023"));
    assertTrue(v38.contains("fail-closed"));
  }

  @Test
  @DisplayName("55P03 backoff runs with no transaction, synchronization, or bound resource")
  void retryBackoffHoldsNoConnectionOrLock() {
    Object resourceKey = new Object();
    org.mockito.stubbing.Answer<Object> release =
        invocation -> {
          TransactionSynchronizationManager.unbindResource(resourceKey);
          TransactionSynchronizationManager.clearSynchronization();
          TransactionSynchronizationManager.setActualTransactionActive(false);
          return null;
        };
    when(transactionManager.getTransaction(any()))
        .thenAnswer(invocation -> {
          TransactionSynchronizationManager.setActualTransactionActive(true);
          TransactionSynchronizationManager.initSynchronization();
          TransactionSynchronizationManager.bindResource(resourceKey, Boolean.TRUE);
          return mock(TransactionStatus.class);
        });
    doAnswer(release).when(transactionManager).commit(any());
    doAnswer(release).when(transactionManager).rollback(any());

    List<Long> pauses = new ArrayList<>();
    List<String> violations = new ArrayList<>();
    Sleeper sleeper =
        millis -> {
          pauses.add(millis);
          if (TransactionSynchronizationManager.isActualTransactionActive()
              || TransactionSynchronizationManager.isSynchronizationActive()
              || TransactionSynchronizationManager.hasResource(resourceKey)) {
            violations.add(
                "tx="
                    + TransactionSynchronizationManager.isActualTransactionActive()
                    + " sync="
                    + TransactionSynchronizationManager.isSynchronizationActive());
          }
        };
    service = newService(PartitionSchedulerService.DEFAULT_MONTHS_AHEAD, true, sleeper);
    stubQuery();
    when(nativeQuery.getSingleResult())
        .thenThrow(sqlState("55P03", "canceling statement due to lock timeout"))
        .thenReturn(Boolean.TRUE);

    try {
      service.createNextMonthPartitions();
    } finally {
      TransactionSynchronizationManager.clear();
    }

    assertTrue(violations.isEmpty(), () -> String.join(",", violations));
    assertEquals(1, pauses.size());
    long min = PartitionSchedulerService.retryDelay(1, 0).toMillis();
    long max =
        PartitionSchedulerService.retryDelay(
                1, PartitionSchedulerService.RETRY_JITTER_MAX.toMillis() - 1)
            .toMillis();
    assertTrue(pauses.get(0) >= min && pauses.get(0) <= max, () -> "pause " + pauses.get(0));
    verify(jobLastRunService).recordSuccess(ScheduledJobKey.PARTITION_CREATION, SUCCESS_SCOPE);
  }

  @Test
  @DisplayName("NULL from the function is busy and backs off with no transaction held")
  void nullResult_isBusyAndBacksOffOutsideTransaction() {
    Object resourceKey = new Object();
    org.mockito.stubbing.Answer<Object> release =
        invocation -> {
          TransactionSynchronizationManager.unbindResource(resourceKey);
          TransactionSynchronizationManager.clearSynchronization();
          TransactionSynchronizationManager.setActualTransactionActive(false);
          return null;
        };
    when(transactionManager.getTransaction(any()))
        .thenAnswer(invocation -> {
          TransactionSynchronizationManager.setActualTransactionActive(true);
          TransactionSynchronizationManager.initSynchronization();
          TransactionSynchronizationManager.bindResource(resourceKey, Boolean.TRUE);
          return mock(TransactionStatus.class);
        });
    doAnswer(release).when(transactionManager).commit(any());

    List<Long> pauses = new ArrayList<>();
    List<String> violations = new ArrayList<>();
    Sleeper sleeper =
        millis -> {
          pauses.add(millis);
          if (TransactionSynchronizationManager.isActualTransactionActive()
              || TransactionSynchronizationManager.isSynchronizationActive()
              || TransactionSynchronizationManager.hasResource(resourceKey)) {
            violations.add("held");
          }
        };
    service = newService(PartitionSchedulerService.DEFAULT_MONTHS_AHEAD, true, sleeper);
    stubQuery();
    when(nativeQuery.getSingleResult()).thenReturn(null).thenReturn(Boolean.TRUE);

    try {
      service.createNextMonthPartitions();
    } finally {
      TransactionSynchronizationManager.clear();
    }

    assertTrue(violations.isEmpty(), () -> String.join(",", violations));
    assertEquals(1, pauses.size());
    long min = PartitionSchedulerService.retryDelay(1, 0).toMillis();
    long max =
        PartitionSchedulerService.retryDelay(
                1, PartitionSchedulerService.RETRY_JITTER_MAX.toMillis() - 1)
            .toMillis();
    assertTrue(pauses.get(0) >= min && pauses.get(0) <= max, () -> "pause " + pauses.get(0));
    verify(jobLastRunService).recordSuccess(ScheduledJobKey.PARTITION_CREATION, SUCCESS_SCOPE);
    verify(jobLastRunService, never()).recordFailure(any(), any(), eq("IllegalStateException"));
  }

  @Test
  @DisplayName("NULL on all three attempts is recorded as busy, not an illegal state")
  void nullResult_exhaustedAttempts_recordsBusy() {
    stubQuery();
    when(nativeQuery.getSingleResult())
        .thenReturn(null)
        .thenReturn(null)
        .thenReturn(null)
        .thenReturn(Boolean.TRUE);

    service.createNextMonthPartitions();

    verify(nativeQuery, times(10)).getSingleResult();
    verify(jobLastRunService)
        .recordFailure(
            eq(ScheduledJobKey.PARTITION_CREATION),
            eq("UTC 2026-11..2027-02 monthsAhead=3 failed=1/8"),
            eq("busy"));
    verify(jobLastRunService, never()).recordFailure(any(), any(), eq("IllegalStateException"));
  }

  private static String migration(String resource) throws IOException {
    try (InputStream in =
        PartitionSchedulerServiceTest.class.getClassLoader().getResourceAsStream(resource)) {
      if (in == null) {
        throw new IllegalStateException("missing " + resource);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  @Test
  @DisplayName("55P03 is retried and the later attempt is a successful horizon")
  void createNextMonthPartitions_whenLockTimesOut_retriesAndRecordsSuccess() {
    stubQuery();
    when(nativeQuery.getSingleResult())
        .thenThrow(sqlState("55P03", "canceling statement due to lock timeout"))
        .thenReturn(Boolean.TRUE);

    service.createNextMonthPartitions();

    verify(nativeQuery, times(9)).getSingleResult();
    verify(jobLastRunService).recordSuccess(ScheduledJobKey.PARTITION_CREATION, SUCCESS_SCOPE);
    verify(jobLastRunService, never()).recordFailure(any(), any(), any());
  }

  @Test
  @DisplayName("55P03 stops after the bounded attempts and the other targets still run")
  void createNextMonthPartitions_whenLockTimeoutPersists_recordsFailure() {
    stubQuery();
    when(nativeQuery.getSingleResult())
        .thenThrow(sqlState("55P03", "canceling statement due to lock timeout"))
        .thenThrow(sqlState("55P03", "canceling statement due to lock timeout"))
        .thenThrow(sqlState("55P03", "canceling statement due to lock timeout"))
        .thenReturn(Boolean.TRUE);

    service.createNextMonthPartitions();

    verify(nativeQuery, times(10)).getSingleResult();
    verify(jobLastRunService)
        .recordFailure(
            eq(ScheduledJobKey.PARTITION_CREATION),
            eq("UTC 2026-11..2027-02 monthsAhead=3 failed=1/8"),
            eq("SQLException"));
  }

  @Test
  @DisplayName("40P01 is not retried")
  void createNextMonthPartitions_whenDeadlock_doesNotRetry() {
    stubQuery();
    when(nativeQuery.getSingleResult())
        .thenThrow(sqlState("40P01", "deadlock detected"))
        .thenReturn(Boolean.TRUE);

    service.createNextMonthPartitions();

    verify(nativeQuery, times(8)).getSingleResult();
    verify(jobLastRunService)
        .recordFailure(
            eq(ScheduledJobKey.PARTITION_CREATION),
            eq("UTC 2026-11..2027-02 monthsAhead=3 failed=1/8"),
            eq("SQLException"));
  }

  @Test
  @DisplayName("startup still creates partitions when the lock store errors")
  void startup_whenLockStoreFails_stillCreatesPartitions() {
    LockProvider locks = mock(LockProvider.class);
    when(locks.lock(any())).thenThrow(new IllegalStateException("shedlock down"));
    when(lockProvider.getIfAvailable()).thenReturn(locks);
    stubFunctionResult(Boolean.TRUE);

    service.ensurePartitionsOnStartup();

    verify(jobLastRunService).recordSuccess(ScheduledJobKey.PARTITION_CREATION, SUCCESS_SCOPE);
  }

  @Test
  @DisplayName("startup can be disabled without touching the database")
  void startup_whenDisabled_doesNothing() {
    service = newService(PartitionSchedulerService.DEFAULT_MONTHS_AHEAD, false);

    service.ensurePartitionsOnStartup();

    verify(entityManager, never()).createNativeQuery(anyString());
    verify(lockProvider, never()).getIfAvailable();
  }

  @Test
  @DisplayName("daily job keeps the ShedLock name used by startup")
  void scheduledMethod_keepsDistributedLock() throws NoSuchMethodException {
    SchedulerLock lock =
        PartitionSchedulerService.class
            .getDeclaredMethod("createNextMonthPartitions")
            .getAnnotation(SchedulerLock.class);
    Scheduled scheduled =
        PartitionSchedulerService.class
            .getDeclaredMethod("createNextMonthPartitions")
            .getAnnotation(Scheduled.class);

    assertNotNull(lock);
    assertEquals(PartitionSchedulerService.LOCK_NAME, lock.name());
    assertEquals("PT10M", lock.lockAtMostFor());
    assertNotNull(scheduled);
    assertEquals("${ezkey.database.partition.scheduler.cron:0 0 1 * * ?}", scheduled.cron());
  }

  private static PersistenceException sqlState(String sqlState, String message) {
    return new PersistenceException(new SQLException(message, sqlState));
  }

  @Test
  @DisplayName(
      "UTC clock on 31 Dec selects December through March even when Asia/Tokyo is already January")
  void horizon_atUtcYearRollover_usesUtcMonthNotFarEastLocalMonth() {
    Clock yearRollover = Clock.fixed(Instant.parse("2026-12-31T17:00:00Z"), ZoneOffset.UTC);
    // Asia/Tokyo and Pacific/Kiritimati are already 2027-01-01 at this instant; production still
    // selects the UTC month from the injected UTC clock (#1359 month-boundary).
    assertEquals(1, yearRollover.instant().atZone(ZoneId.of("Asia/Tokyo")).getMonthValue());
    assertEquals(1, yearRollover.instant().atZone(ZoneId.of("Pacific/Kiritimati")).getMonthValue());
    assertEquals(12, LocalDate.now(yearRollover).getMonthValue());

    service = newService(yearRollover, PartitionSchedulerService.DEFAULT_MONTHS_AHEAD, true);
    stubFunctionResult(Boolean.TRUE);

    service.createNextMonthPartitions();

    ArgumentCaptor<String> partitionCaptor = ArgumentCaptor.forClass(String.class);
    verify(nativeQuery, times(8)).setParameter(eq("partitionName"), partitionCaptor.capture());
    assertTrue(partitionCaptor.getAllValues().contains("ezkey_auth_attempt_2026_12"));
    assertTrue(partitionCaptor.getAllValues().contains("ezkey_auth_attempt_2027_03"));
    assertFalse(partitionCaptor.getAllValues().contains("ezkey_auth_attempt_2027_04"));
    verify(jobLastRunService)
        .recordSuccess(ScheduledJobKey.PARTITION_CREATION, "UTC 2026-12..2027-03 monthsAhead=3");
  }

  @Test
  @DisplayName(
      "UTC clock on 1 Jan selects January through April even when Pacific/Pago_Pago is still"
          + " December")
  void horizon_atUtcNewYear_usesUtcMonthNotFarWestLocalMonth() {
    Clock newYear = Clock.fixed(Instant.parse("2027-01-01T10:00:00Z"), ZoneOffset.UTC);
    assertEquals(12, newYear.instant().atZone(ZoneId.of("Pacific/Pago_Pago")).getMonthValue());
    assertEquals(1, LocalDate.now(newYear).getMonthValue());

    service = newService(newYear, PartitionSchedulerService.DEFAULT_MONTHS_AHEAD, true);
    stubFunctionResult(Boolean.TRUE);

    service.createNextMonthPartitions();

    ArgumentCaptor<String> partitionCaptor = ArgumentCaptor.forClass(String.class);
    verify(nativeQuery, times(8)).setParameter(eq("partitionName"), partitionCaptor.capture());
    assertTrue(partitionCaptor.getAllValues().contains("ezkey_auth_attempt_2027_01"));
    assertTrue(partitionCaptor.getAllValues().contains("ezkey_auth_attempt_2027_04"));
    assertFalse(partitionCaptor.getAllValues().contains("ezkey_auth_attempt_2026_12"));
    verify(jobLastRunService)
        .recordSuccess(ScheduledJobKey.PARTITION_CREATION, "UTC 2027-01..2027-04 monthsAhead=3");
  }

  private PartitionSchedulerService newService(int monthsAhead, boolean startupEnabled) {
    return newService(CLOCK, monthsAhead, startupEnabled, millis -> {});
  }

  private PartitionSchedulerService newService(
      int monthsAhead, boolean startupEnabled, Sleeper sleeper) {
    return newService(CLOCK, monthsAhead, startupEnabled, sleeper);
  }

  private PartitionSchedulerService newService(
      Clock clock, int monthsAhead, boolean startupEnabled) {
    return newService(clock, monthsAhead, startupEnabled, millis -> {});
  }

  private PartitionSchedulerService newService(
      Clock clock, int monthsAhead, boolean startupEnabled, Sleeper sleeper) {
    return new PartitionSchedulerService(
        entityManager,
        jobLastRunService,
        alertService,
        transactionManager,
        lockProvider,
        clock,
        sleeper,
        monthsAhead,
        startupEnabled);
  }

  private void stubFunctionResult(Boolean result) {
    stubQuery();
    when(nativeQuery.getSingleResult()).thenReturn(result);
  }

  private void stubQuery() {
    when(entityManager.createNativeQuery(anyString()))
        .thenAnswer(invocation -> {
          String sql = invocation.getArgument(0);
          if (sql.contains("set_config('statement_timeout'")) {
            jakarta.persistence.Query timeoutQuery = mock(jakarta.persistence.Query.class);
            lenient()
                .when(timeoutQuery.setParameter(anyString(), any()))
                .thenAnswer(call -> {
                  statementTimeouts.add(String.valueOf(call.getArguments()[1]));
                  return timeoutQuery;
                });
            lenient().when(timeoutQuery.getSingleResult()).thenReturn("5s");
            return timeoutQuery;
          }
          return nativeQuery;
        });
    when(nativeQuery.setParameter(anyString(), any())).thenReturn(nativeQuery);
  }
}
