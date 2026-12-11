/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Service: PartitionSchedulerService
 * Description: Scheduled service for automatic creation of monthly partitions for partitioned tables.
 */

package org.ezkey.database.service;

import jakarta.persistence.EntityManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import net.javacrumbs.shedlock.core.LockConfiguration;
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
import org.hibernate.JDBCException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Creates monthly partitions for {@code ezkey_auth_attempt} and {@code ezkey_audit_log}.
 *
 * <p>The horizon is the current month on the injected clock plus {@code months-ahead} future months
 * (default {@value #DEFAULT_MONTHS_AHEAD}). Production supplies a UTC clock, so that selection is a
 * UTC month. The bounds sent to {@code create_monthly_partition} are UTC instants ({@link
 * OffsetDateTime} at {@link ZoneOffset#UTC}), whatever the JVM or JDBC session time zone, so every
 * month abuts the UTC months Flyway created. The function refuses any other bound with {@code
 * 22023} (#1359). The buffer is why a stretch of failed runs (for example EXECUTE grants drifting
 * off {@code create_monthly_partition}) does not become an MFA outage on the first day of the next
 * month. Flyway still creates the current and next month at migrate time; this service re-checks
 * the same horizon at startup and once a day.
 *
 * <p>There is no DEFAULT partition. A default child would accept rows outside the planned months,
 * so a later month drop or audit purge could not tell those rows from the months operators intend
 * to keep. {@code ezkey_audit_log} is RANGE then LIST({@code api_name}); a default child would need
 * its own list sub-partitions or inserts would still fail. The horizon plus an operator alert is
 * the safety net.
 *
 * <p>Creation uses the PostgreSQL SECURITY DEFINER function {@code create_monthly_partition}. The
 * application role needs EXECUTE, not CREATE TABLE. The function returns {@code true} when it
 * created the partition, {@code false} when it already existed, and SQL {@code NULL} when the
 * attach was busy.
 *
 * <p>Each partition call runs in its own transaction. One failure does not stop the remaining
 * targets. Any failure records {@link ScheduledJobKey#PARTITION_CREATION} as FAILED and raises
 * {@link AlertType#PARTITION_CREATION_FAILED}. A later clean run records SUCCESS and resolves that
 * alert. The registry stores the exception class name only, not the driver message.
 *
 * <p><b>HA:</b> the daily run keeps {@code @SchedulerLock} name {@value #LOCK_NAME}. Startup takes
 * the same lock through {@link LockProvider}. If another instance holds it, startup skips and does
 * not record a failure. If the lock store itself errors, startup still creates partitions.
 * Idempotent does not mean concurrency-safe: the function itself takes {@code
 * pg_advisory_xact_lock} and attaches a standalone table (#1656). {@code ATTACH PARTITION} still
 * locks referenced tables one at a time, so MFA bootstrap (enrollment, then admin) can cycle with
 * it. {@code lock_timeout} is the lesser of {@link #LOCK_TIMEOUT} and half the session {@code
 * deadlock_timeout}, so that cycle is {@code lock_not_available} rather than {@code 40P01} even
 * when the server sets {@code deadlock_timeout} below 1s. A {@code deadlock_timeout} under 2 ms
 * leaves no positive {@code lock_timeout} strictly under it; the function then raises {@code 22023}
 * instead of disabling the lock timer (fail-closed). The function catches {@code
 * lock_not_available} and returns SQL {@code NULL} (busy) so PostgreSQL does not log a cancelled
 * statement. The caller sets {@code statement_timeout} to {@link #STATEMENT_TIMEOUT} with {@code
 * set_config} in the same transaction before the function statement. PostgreSQL arms that timer
 * when the client statement starts, so {@code SET LOCAL} inside the function does not bound the
 * call. The third argument is {@code is_local}: the setting ends with the transaction and does not
 * stay on a pooled connection. {@code lock_timeout} bounds one wait, not the whole call. This
 * service treats that NULL the same way it treats a raised {@code 55P03}: up to {@value
 * #LOCK_NOT_AVAILABLE_ATTEMPTS} attempts per target, pausing between attempts with no transaction
 * and no connection held. A statement cancelled with {@code 57014} ({@code query_canceled}) is not
 * one of those retries. That target is recorded FAILED (fail-closed). Skipping the pass on a
 * lock-store error would recreate the outage the lock is meant to protect.
 *
 * <p><b>Configuration:</b>
 *
 * <ul>
 *   <li>{@code ezkey.database.partition.scheduler.enabled} (default {@code true})
 *   <li>{@code ezkey.database.partition.scheduler.cron} (default {@code 0 0 1 * * ?})
 *   <li>{@code ezkey.database.partition.scheduler.months-ahead} (default {@value
 *       #DEFAULT_MONTHS_AHEAD}, clamped to {@value #MIN_MONTHS_AHEAD}–{@value #MAX_MONTHS_AHEAD})
 *   <li>{@code ezkey.database.partition.scheduler.startup-enabled} (default {@code true})
 * </ul>
 *
 * @author Ezkey contributors
 * @since 2025
 */
@Component
@ConditionalOnProperty(
    name = "ezkey.database.partition.scheduler.enabled",
    havingValue = "true",
    matchIfMissing = true)
public class PartitionSchedulerService {

  private static final Logger logger = LoggerFactory.getLogger(PartitionSchedulerService.class);

  /** ShedLock name shared by the daily job and the startup pass. */
  public static final String LOCK_NAME = "DB_PARTITION_CREATION";

  /** Singleton dedupe key for the partition-creation alert. */
  public static final String ALERT_DEDUPE_KEY = "PARTITION_CREATION_FAILED";

  /**
   * Future months beyond the current one. Three months means a full month of failed daily runs
   * still leaves the next two months already created.
   */
  public static final int DEFAULT_MONTHS_AHEAD = 3;

  /** At least the next month, which is the previous scheduler's only target. */
  static final int MIN_MONTHS_AHEAD = 1;

  /** Caps a bad configuration value so a typo cannot create a year of empty partitions. */
  static final int MAX_MONTHS_AHEAD = 12;

  /**
   * Attempts per target when PostgreSQL cancels the call with {@code lock_not_available} ({@value
   * #LOCK_NOT_AVAILABLE_SQL_STATE}). One timeout must not leave the month missing (#1656).
   */
  static final int LOCK_NOT_AVAILABLE_ATTEMPTS = 3;

  /** PostgreSQL {@code lock_not_available}. Raised when {@code lock_timeout} fires. */
  static final String LOCK_NOT_AVAILABLE_SQL_STATE = "55P03";

  /**
   * ShedLock ceiling on {@link #createNextMonthPartitions()} ({@code lockAtMostFor = "PT10M"}).
   * {@link #maxPartitionPass()} must stay under it.
   */
  static final Duration LOCK_AT_MOST = Duration.ofMinutes(10);

  /**
   * Caller-side {@code statement_timeout} on every {@code create_monthly_partition} statement.
   * {@code lock_timeout} bounds one lock wait, not the call: one attach can wait more than once.
   * PostgreSQL arms this timer when the client statement starts, so {@link #invokeCreateFunction}
   * runs {@code set_config} in the same transaction before the call. {@code SET LOCAL} inside the
   * function does not bound it. This cap is what {@link #maxPartitionPass()} multiplies (#1656).
   */
  static final Duration STATEMENT_TIMEOUT = Duration.ofSeconds(5);

  /**
   * PostgreSQL's default {@code deadlock_timeout}. Ezkey does not set it on the server. The
   * function reads the session value and keeps {@link #LOCK_TIMEOUT} strictly under it (#1656).
   */
  static final Duration DEADLOCK_TIMEOUT = Duration.ofSeconds(1);

  /**
   * Ceiling for {@code lock_timeout} inside {@code create_monthly_partition}. V38 uses the lesser
   * of this value and half the session {@code deadlock_timeout}. Same ceiling as the {@code 500ms}
   * literal in V37. Strictly under {@link #DEADLOCK_TIMEOUT}.
   */
  static final Duration LOCK_TIMEOUT = Duration.ofMillis(500);

  /**
   * Base pause after a {@code 55P03}, before the next attempt. Attempt {@code n} (1-based) waits
   * this base times two to the power of {@code n-1}, plus a jitter strictly below {@link
   * #RETRY_JITTER_MAX}. The pause runs after the partition transaction has released its connection
   * and locks.
   */
  static final Duration RETRY_BACKOFF_BASE = Duration.ofMillis(200);

  /** Exclusive upper bound of the jitter added to {@link #RETRY_BACKOFF_BASE}. */
  static final Duration RETRY_JITTER_MAX = Duration.ofMillis(200);

  private static final DateTimeFormatter PARTITION_SUFFIX = DateTimeFormatter.ofPattern("yyyy_MM");

  private static final DateTimeFormatter MONTH_LABEL = DateTimeFormatter.ofPattern("yyyy-MM");

  private static final String AUTH_ATTEMPT = "ezkey_auth_attempt";

  private static final String AUDIT_LOG = "ezkey_audit_log";

  private static final String FUNCTION_CALL =
      "SELECT create_monthly_partition(:tableName, :partitionName, :startDate, :endDate)";

  /**
   * Arms {@link #STATEMENT_TIMEOUT} for the following statement. The third argument is {@code
   * is_local} and has to stay {@code true}: {@code false} would leave the timeout on the pooled
   * connection after commit and after {@code 57014}. It has to run before {@link #FUNCTION_CALL},
   * in the same transaction. A {@code SET LOCAL} inside the function is too late for that
   * statement.
   */
  private static final String STATEMENT_TIMEOUT_CALL =
      "SELECT set_config('statement_timeout', :timeout, true)";

  private final EntityManager entityManager;

  private final ScheduledJobLastRunService jobLastRunService;

  private final AlertService alertService;

  private final ObjectProvider<LockProvider> lockProvider;

  private final Clock clock;

  private final Sleeper sleeper;

  private final int monthsAhead;

  private final boolean startupEnabled;

  private final TransactionTemplate partitionTransaction;

  /**
   * Constructs the scheduler.
   *
   * @param entityManager persistence context used for the partition function call
   * @param jobLastRunService last-run registry
   * @param alertService operator alert raise and resolve
   * @param transactionManager commits each partition call on its own
   * @param lockProvider ShedLock provider; absent only outside Admin API
   * @param clock clock that selects the current month; production supplies UTC. Bounds are UTC
   *     month starts whatever this clock's zone
   * @param sleeper pause between busy attempts; production sleeps the calling thread
   * @param monthsAhead future months beyond the current one
   * @param startupEnabled when false, the ready event does not create partitions
   */
  public PartitionSchedulerService(
      EntityManager entityManager,
      ScheduledJobLastRunService jobLastRunService,
      AlertService alertService,
      PlatformTransactionManager transactionManager,
      ObjectProvider<LockProvider> lockProvider,
      Clock clock,
      Sleeper sleeper,
      @Value("${ezkey.database.partition.scheduler.months-ahead:" + DEFAULT_MONTHS_AHEAD + "}")
          int monthsAhead,
      @Value("${ezkey.database.partition.scheduler.startup-enabled:true}") boolean startupEnabled) {
    this.entityManager = entityManager;
    this.jobLastRunService = jobLastRunService;
    this.alertService = alertService;
    this.lockProvider = lockProvider;
    this.clock = clock;
    this.sleeper = sleeper;
    this.monthsAhead = clampMonthsAhead(monthsAhead);
    this.startupEnabled = startupEnabled;
    this.partitionTransaction = new TransactionTemplate(transactionManager);
    this.partitionTransaction.setPropagationBehavior(
        TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    if (monthsAhead != this.monthsAhead) {
      logger.warn(
          "ezkey.database.partition.scheduler.months-ahead={} is outside {}-{}; using {}",
          monthsAhead,
          MIN_MONTHS_AHEAD,
          MAX_MONTHS_AHEAD,
          this.monthsAhead);
    }
  }

  /**
   * Daily pass. ShedLock allows one Admin API instance to run it.
   *
   * <p>The method itself is not transactional: each partition commits on its own, so a failure
   * cannot mark the rest of the horizon rollback-only.
   */
  @Scheduled(cron = "${ezkey.database.partition.scheduler.cron:0 0 1 * * ?}")
  @SchedulerLock(name = LOCK_NAME, lockAtMostFor = "PT10M")
  public void createNextMonthPartitions() {
    ensurePartitionHorizon();
  }

  /**
   * Creates or verifies the horizon once the application is ready to use the database.
   *
   * <p>Uses {@value #LOCK_NAME}, the same name as the daily job, so startup does not race another
   * instance. A held lock skips this pass without a failure record.
   */
  @EventListener(ApplicationReadyEvent.class)
  public void ensurePartitionsOnStartup() {
    if (!startupEnabled) {
      logger.info("Partition creation at startup is disabled");
      return;
    }
    LockProvider provider = lockProvider.getIfAvailable();
    if (provider == null) {
      logger.warn(
          "ShedLock LockProvider is absent; creating partitions at startup without {}", LOCK_NAME);
      ensurePartitionHorizon();
      return;
    }
    switch (tryLock(provider)) {
      case Acquired(SimpleLock held) -> {
        try {
          ensurePartitionHorizon();
        } finally {
          held.unlock();
        }
      }
      case HeldByOther() ->
          logger.info(
              "Skipping partition creation at startup; another instance holds {}", LOCK_NAME);
      case StoreFailed() -> ensurePartitionHorizon();
    }
  }

  /**
   * Creates the horizon without waiting for the daily schedule.
   *
   * <p>Does not take the distributed lock. Prefer the scheduled method in a multi-instance
   * deployment.
   */
  public void createPartitionsManually() {
    logger.info("Manually triggering partition creation");
    ensurePartitionHorizon();
  }

  /** Creates the current month and the configured future months for both partitioned tables. */
  void ensurePartitionHorizon() {
    LocalDate currentMonth = LocalDate.now(clock).withDayOfMonth(1);
    LocalDate lastMonth = currentMonth.plusMonths(monthsAhead);
    String fromLabel = currentMonth.format(MONTH_LABEL);
    String toLabel = lastMonth.format(MONTH_LABEL);
    List<String> errorNames = new ArrayList<>();
    int targets = 0;
    logger.info(
        "Starting partition horizon check UTC {}..{} monthsAhead={}",
        fromLabel,
        toLabel,
        monthsAhead);
    for (int offset = 0; offset <= monthsAhead; offset++) {
      LocalDate start = currentMonth.plusMonths(offset);
      LocalDate end = start.plusMonths(1);
      String suffix = start.format(PARTITION_SUFFIX);
      targets +=
          createPartitionIfNotExists(
              AUTH_ATTEMPT, AUTH_ATTEMPT + "_" + suffix, start, end, errorNames);
      targets +=
          createPartitionIfNotExists(AUDIT_LOG, AUDIT_LOG + "_" + suffix, start, end, errorNames);
    }
    String scope = "UTC " + fromLabel + ".." + toLabel + " monthsAhead=" + monthsAhead;
    if (errorNames.isEmpty()) {
      recordOutcome(true, scope, null, fromLabel, toLabel, 0);
      logger.info("Partition horizon check completed");
      return;
    }
    String failedScope = scope + " failed=" + errorNames.size() + "/" + targets;
    recordOutcome(false, failedScope, errorNames.get(0), fromLabel, toLabel, errorNames.size());
  }

  int createPartitionIfNotExists(
      String tableName,
      String partitionName,
      LocalDate startDate,
      LocalDate endDate,
      List<String> errorNames) {
    for (int attempt = 1; attempt <= LOCK_NOT_AVAILABLE_ATTEMPTS; attempt++) {
      try {
        Boolean created =
            partitionTransaction.execute(
                _ -> invokeCreateFunction(tableName, partitionName, startDate, endDate));
        // NULL is busy: V38 caught lock_not_available and returned NULL instead of raising,
        // which is what keeps the cancellation out of the PostgreSQL log (#1656).
        if (created == null) {
          if (attempt < LOCK_NOT_AVAILABLE_ATTEMPTS) {
            if (waitAndRetry(partitionName, "busy", attempt, errorNames)) {
              continue;
            }
            return 1;
          }
          errorNames.add("busy");
          logger.error("Partition {} still busy after {} attempts", partitionName, attempt);
          return 1;
        }
        if (created) {
          logger.info("Created partition: {} for table: {}", partitionName, tableName);
        } else {
          logger.debug("Partition {} already exists for table: {}", partitionName, tableName);
        }
        return 1;
      } catch (Exception ex) { // CHECKSTYLE IGNORE IllegalCatch
        if (isLockNotAvailable(ex) && attempt < LOCK_NOT_AVAILABLE_ATTEMPTS) {
          if (waitAndRetry(partitionName, LOCK_NOT_AVAILABLE_SQL_STATE, attempt, errorNames)) {
            continue;
          }
          return 1;
        }
        errorNames.add(safeErrorName(ex));
        logger.error(
            "Error creating partition {} for table {}: {}",
            partitionName,
            tableName,
            safeErrorName(ex),
            ex);
        return 1;
      }
    }
    return 1;
  }

  /**
   * Pauses outside the partition transaction, then tells the caller to try again.
   *
   * <p>{@code busy} is the NULL result from the function. {@code 55P03} is the same wait when the
   * driver still sees a raised {@code lock_not_available}, which is the path left when the
   * function's catch is absent (#1656).
   *
   * @param partitionName partition being created
   * @param reason {@code busy} or {@value #LOCK_NOT_AVAILABLE_SQL_STATE}
   * @param attempt 1-based attempt that just failed; below {@link #LOCK_NOT_AVAILABLE_ATTEMPTS}
   * @param errorNames receives {@code InterruptedException} when the wait is interrupted
   * @return {@code false} when the wait was interrupted and the caller must stop
   */
  private boolean waitAndRetry(
      String partitionName, String reason, int attempt, List<String> errorNames) {
    logger.warn(
        "Partition {} busy ({}); retry {} of {}",
        partitionName,
        reason,
        attempt,
        LOCK_NOT_AVAILABLE_ATTEMPTS - 1);
    if (!pauseBeforeRetry(attempt)) {
      errorNames.add("InterruptedException");
      return false;
    }
    return true;
  }

  private Boolean invokeCreateFunction(
      String tableName, String partitionName, LocalDate startDate, LocalDate endDate) {
    // UTC instants, not zone-less values: a zone-less bound became local midnight under a non-UTC
    // JVM and left a gap (west) or an overlap (east) next to the UTC months (#1359).
    OffsetDateTime startDateTime = utcMonthStart(startDate);
    OffsetDateTime endDateTime = utcMonthStart(endDate);
    // The timer starts with the next client statement. is_local keeps it in this transaction.
    entityManager
        .createNativeQuery(STATEMENT_TIMEOUT_CALL)
        .setParameter("timeout", statementTimeoutLiteral())
        .getSingleResult();
    Object result =
        entityManager
            .createNativeQuery(FUNCTION_CALL)
            .setParameter("tableName", tableName)
            .setParameter("partitionName", partitionName)
            .setParameter("startDate", startDateTime)
            .setParameter("endDate", endDateTime)
            .getSingleResult();
    // SQL NULL is busy. instanceof does not match null, so this has to return before that check.
    if (result == null) {
      return null;
    }
    if (result instanceof Boolean created) {
      return created;
    }
    throw new IllegalStateException("Unexpected partition function result");
  }

  /**
   * Start of a month as a UTC instant, the only bound {@code create_monthly_partition} accepts.
   *
   * @param month any day of the month; only year and month are used
   * @return the first instant of that month at UTC
   */
  static OffsetDateTime utcMonthStart(LocalDate month) {
    return month.withDayOfMonth(1).atStartOfDay().atOffset(ZoneOffset.UTC);
  }

  /**
   * One partition call, including the caller-side statement timeout.
   *
   * <p>The statement-timeout proof installs a slow body and reads SQLSTATE {@code 57014} from the
   * failure. Removing the {@code set_config} in {@link #invokeCreateFunction} lets that body
   * finish.
   *
   * @param tableName parent table
   * @param partitionName month partition
   * @param startDate inclusive month start
   * @param endDate exclusive month end
   */
  void callCreatePartition(
      String tableName, String partitionName, LocalDate startDate, LocalDate endDate) {
    partitionTransaction.execute(
        _ -> invokeCreateFunction(tableName, partitionName, startDate, endDate));
  }

  private void recordOutcome(
      boolean success,
      String scope,
      String errorName,
      String fromLabel,
      String toLabel,
      int failed) {
    if (success) {
      try {
        jobLastRunService.recordSuccess(ScheduledJobKey.PARTITION_CREATION, scope);
      } catch (Exception ex) { // CHECKSTYLE IGNORE IllegalCatch
        logger.error("Could not record partition job success: {}", safeErrorName(ex), ex);
      }
      try {
        alertService.resolveByDedupeKey(
            ALERT_DEDUPE_KEY, AlertResolutionReason.PARTITION_HORIZON_RESTORED, null);
      } catch (Exception ex) { // CHECKSTYLE IGNORE IllegalCatch
        logger.error("Could not resolve partition creation alert: {}", safeErrorName(ex), ex);
      }
      return;
    }
    try {
      jobLastRunService.recordFailure(ScheduledJobKey.PARTITION_CREATION, scope, errorName);
    } catch (Exception ex) { // CHECKSTYLE IGNORE IllegalCatch
      logger.error("Could not record partition job outcome: {}", safeErrorName(ex), ex);
    }
    try {
      String payload =
          "{\"monthsAhead\":"
              + monthsAhead
              + ",\"from\":\""
              + fromLabel
              + "\",\"to\":\""
              + toLabel
              + "\",\"failedTargets\":"
              + failed
              + ",\"error\":\""
              + errorName
              + "\"}";
      alertService.raiseOrTouch(
          AlertType.PARTITION_CREATION_FAILED, AlertSeverity.CRITICAL, ALERT_DEDUPE_KEY, payload);
    } catch (Exception ex) { // CHECKSTYLE IGNORE IllegalCatch
      logger.error("Could not raise partition creation alert: {}", safeErrorName(ex), ex);
    }
  }

  /**
   * Tries to take {@value #LOCK_NAME}.
   *
   * <p>Three outcomes, and no null. An empty {@code Optional} from ShedLock means another instance
   * holds the lock. A failure of the lock store is a different outcome: startup still creates the
   * horizon, because the partition function already serializes nodes (#1656). Returning null from
   * an {@code Optional} would let a later {@code orElse} treat a store outage as "someone else
   * holds it" and skip the horizon.
   *
   * @param provider ShedLock provider
   * @return which of the three startup paths to take
   */
  private StartupLock tryLock(LockProvider provider) {
    LockConfiguration configuration =
        new LockConfiguration(Instant.now(), LOCK_NAME, LOCK_AT_MOST, Duration.ZERO);
    try {
      Optional<SimpleLock> acquired = provider.lock(configuration);
      if (acquired.isEmpty()) {
        return new HeldByOther();
      }
      return new Acquired(acquired.get());
    } catch (Exception ex) { // CHECKSTYLE IGNORE IllegalCatch
      logger.error(
          "Could not acquire {} at startup; creating partitions without the ShedLock because the"
              + " function takes its own advisory lock (#1656)",
          LOCK_NAME,
          ex);
      return new StoreFailed();
    }
  }

  private static int clampMonthsAhead(int configured) {
    if (configured < MIN_MONTHS_AHEAD) {
      return MIN_MONTHS_AHEAD;
    }
    if (configured > MAX_MONTHS_AHEAD) {
      return MAX_MONTHS_AHEAD;
    }
    return configured;
  }

  /**
   * Pauses before the next attempt. The partition transaction has already ended, so the pause holds
   * no connection and no lock (#1656).
   *
   * @param failedAttempt 1-based count of failures so far for this target
   * @return {@code false} when the wait is interrupted
   */
  private boolean pauseBeforeRetry(int failedAttempt) {
    long jitter = ThreadLocalRandom.current().nextLong(RETRY_JITTER_MAX.toMillis());
    try {
      sleeper.sleep(retryDelay(failedAttempt, jitter).toMillis());
      return true;
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      logger.warn("Partition retry wait interrupted");
      return false;
    }
  }

  /**
   * Pause before the attempt that follows {@code failedAttempt} failures.
   *
   * @param failedAttempt 1-based failure count, at least 1 and below {@link
   *     #LOCK_NOT_AVAILABLE_ATTEMPTS}
   * @param jitterMillis jitter from 0 inclusive to {@link #RETRY_JITTER_MAX} exclusive
   * @return the pause
   */
  static Duration retryDelay(int failedAttempt, long jitterMillis) {
    if (failedAttempt < 1 || failedAttempt >= LOCK_NOT_AVAILABLE_ATTEMPTS) {
      throw new IllegalArgumentException("failedAttempt out of range");
    }
    long jitterBound = RETRY_JITTER_MAX.toMillis();
    if (jitterMillis < 0 || jitterMillis >= jitterBound) {
      throw new IllegalArgumentException("jitterMillis out of range");
    }
    long exponential = RETRY_BACKOFF_BASE.toMillis() << (failedAttempt - 1);
    return Duration.ofMillis(Math.addExact(exponential, jitterMillis));
  }

  /**
   * Longest single backoff, the pause after the last retryable failure at maximum jitter.
   *
   * @return that pause
   */
  static Duration maxBackoff() {
    return retryDelay(LOCK_NOT_AVAILABLE_ATTEMPTS - 1, RETRY_JITTER_MAX.toMillis() - 1);
  }

  /**
   * Worst case for one horizon at {@link #MAX_MONTHS_AHEAD}: attempts × ({@link #STATEMENT_TIMEOUT}
   * + {@link #maxBackoff()}) × every target (both tables, current month through the cap). Each call
   * can run until {@code statement_timeout}, then pause. Stays under {@link #LOCK_AT_MOST}. {@code
   * lock_timeout} alone is not this bound (#1656).
   *
   * @return the bound
   */
  static Duration maxPartitionPass() {
    int targets = (MAX_MONTHS_AHEAD + 1) * 2;
    Duration perAttempt = STATEMENT_TIMEOUT.plus(maxBackoff());
    return perAttempt.multipliedBy(LOCK_NOT_AVAILABLE_ATTEMPTS).multipliedBy(targets);
  }

  /**
   * Literal passed to {@code set_config('statement_timeout', ..., true)} before {@code
   * create_monthly_partition}.
   *
   * @return the PostgreSQL interval, for example {@code 5s}
   */
  static String statementTimeoutLiteral() {
    Duration oneSecond = Duration.ofSeconds(1);
    if (STATEMENT_TIMEOUT.toNanos() % oneSecond.toNanos() == 0) {
      return STATEMENT_TIMEOUT.dividedBy(oneSecond) + "s";
    }
    return STATEMENT_TIMEOUT.toMillis() + "ms";
  }

  /**
   * Literal passed to {@code set_config('lock_timeout', ..., true)} in V37.
   *
   * @return the PostgreSQL interval, for example {@code 500ms}
   */
  static String lockTimeoutLiteral() {
    Duration oneSecond = Duration.ofSeconds(1);
    if (LOCK_TIMEOUT.toNanos() % oneSecond.toNanos() == 0) {
      return LOCK_TIMEOUT.dividedBy(oneSecond) + "s";
    }
    return LOCK_TIMEOUT.toMillis() + "ms";
  }

  /**
   * First SQLSTATE on the failure, walking the cause chain and Hibernate's {@link
   * JDBCException#getSQLException()}, which is not always the same object as {@link
   * Throwable#getCause()}.
   *
   * @param error failure from the partition call
   * @return the SQLSTATE, or null when the failure did not come from the driver
   */
  static String sqlState(Throwable error) {
    Throwable current = error;
    while (current != null) {
      if (current instanceof SQLException sql && sql.getSQLState() != null) {
        return sql.getSQLState();
      }
      if (current instanceof JDBCException jdbc) {
        SQLException sql = jdbc.getSQLException();
        if (sql != null && sql.getSQLState() != null) {
          return sql.getSQLState();
        }
      }
      Throwable next = current.getCause();
      if (next == null || next == current) {
        return null;
      }
      current = next;
    }
    return null;
  }

  /**
   * True when PostgreSQL cancelled the statement because {@code lock_timeout} expired.
   *
   * @param error failure from the partition call
   * @return {@code true} when SQLSTATE is {@value #LOCK_NOT_AVAILABLE_SQL_STATE}
   */
  static boolean isLockNotAvailable(Throwable error) {
    return LOCK_NOT_AVAILABLE_SQL_STATE.equals(sqlState(error));
  }

  /**
   * Root exception class name. Driver messages can contain SQL text and must not land in the
   * registry or the alert payload.
   *
   * @param error failure from the partition call or the registry
   * @return simple class name of the root cause
   */
  static String safeErrorName(Throwable error) {
    Throwable root = error;
    while (root.getCause() != null && root.getCause() != root) {
      root = root.getCause();
    }
    String name = root.getClass().getSimpleName();
    if (name == null || name.isBlank()) {
      return "Exception";
    }
    return name;
  }

  /** Startup lock outcome. The held lock exists only when this instance acquired it. */
  private sealed interface StartupLock permits Acquired, HeldByOther, StoreFailed {}

  /** This instance holds {@code DB_PARTITION_CREATION}. */
  private record Acquired(SimpleLock lock) implements StartupLock {}

  /**
   * Another instance holds the lock. Startup must not create partitions and must not record a
   * failure.
   */
  private record HeldByOther() implements StartupLock {}

  /** The lock store threw. Startup still creates the horizon. */
  private record StoreFailed() implements StartupLock {}
}
