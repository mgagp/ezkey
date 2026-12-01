/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Service: RetroactiveIntegrityValidationService
 * Description: Retroactive integrity validation over a completed time window.
 */

package org.ezkey.audit.integrity;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.ezkey.alert.domain.AlertSeverity;
import org.ezkey.alert.domain.AlertStatus;
import org.ezkey.alert.domain.AlertType;
import org.ezkey.alert.domain.entity.Alert;
import org.ezkey.alert.repository.AlertRepository;
import org.ezkey.alert.service.AlertService;
import org.ezkey.audit.domain.ApiName;
import org.ezkey.audit.domain.EventStatus;
import org.ezkey.audit.domain.EventType;
import org.ezkey.audit.domain.entity.AuditLog;
import org.ezkey.audit.domain.repository.AuditLogRepository;
import org.ezkey.audit.dto.ChainIntegrityViolation;
import org.ezkey.audit.dto.EntryIntegrityViolation;
import org.ezkey.audit.dto.IntegrityViolationCappedList;
import org.ezkey.audit.exception.IntegrityValidationDisabledException;
import org.ezkey.audit.exception.IntegrityWindowOverCapException;
import org.ezkey.audit.service.AuditLogService;
import org.ezkey.audit.util.AuditDetailsBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Runs retroactive integrity validation over a completed window: per-audit HMAC checks plus
 * checkpoint chain verification via {@link AuditChainVerificationService}.
 *
 * <p>Used by the nightly scheduler and by Global Admin {@code POST …/integrity-validation/run}.
 * Both paths fail closed when {@code ezkey.audit.integrity.nightly.enabled} is false.
 *
 * @since 2026
 */
@Service
public class RetroactiveIntegrityValidationService {

  private static final Logger logger =
      LoggerFactory.getLogger(RetroactiveIntegrityValidationService.class);

  private final NightlyIntegrityProperties nightlyProperties;
  private final IntegrityWindowCapProperties windowCapProperties;
  private final AuditChainVerificationService chainVerificationService;
  private final AuditHmacService auditHmacService;
  private final AuditLogRepository auditLogRepository;
  private final AlertService alertService;
  private final AlertRepository alertRepository;
  private final AuditLogService auditLogService;
  private final EntryIntegrityViolationClassifier entryIntegrityViolationClassifier;

  /**
   * Constructs the service.
   *
   * @param nightlyProperties nightly batch window configuration
   * @param windowCapProperties shared days-based window cap for operator runs
   * @param chainVerificationService checkpoint chain verification
   * @param auditHmacService per-entry HMAC verification
   * @param auditLogRepository audit log access
   * @param alertService alert raise/touch
   * @param alertRepository alert existence checks
   * @param auditLogService audit log for batch completion events
   * @param entryIntegrityViolationClassifier reporting vs alert-eligible entry classifier
   */
  public RetroactiveIntegrityValidationService(
      NightlyIntegrityProperties nightlyProperties,
      IntegrityWindowCapProperties windowCapProperties,
      AuditChainVerificationService chainVerificationService,
      AuditHmacService auditHmacService,
      AuditLogRepository auditLogRepository,
      AlertService alertService,
      AlertRepository alertRepository,
      AuditLogService auditLogService,
      EntryIntegrityViolationClassifier entryIntegrityViolationClassifier) {
    this.nightlyProperties = nightlyProperties;
    this.windowCapProperties = windowCapProperties;
    this.chainVerificationService = chainVerificationService;
    this.auditHmacService = auditHmacService;
    this.auditLogRepository = auditLogRepository;
    this.alertService = alertService;
    this.alertRepository = alertRepository;
    this.auditLogService = auditLogService;
    this.entryIntegrityViolationClassifier = entryIntegrityViolationClassifier;
  }

  /**
   * Validates the retroactive window ending at {@code windowEndExclusive} using the configured
   * nightly window length.
   *
   * @param windowEndExclusive end of the validation window (exclusive), typically batch start time
   * @return structured result for registry and audit logging
   */
  @Transactional
  public RetroactiveIntegrityValidationResult validateWindow(OffsetDateTime windowEndExclusive) {
    OffsetDateTime windowStart = windowEndExclusive.minusHours(nightlyProperties.getWindowHours());
    return runValidation(
        windowStart, windowEndExclusive, RetroactiveIntegrityValidationOptions.scheduled());
  }

  /**
   * Validates audit integrity over {@code [from, to)} with explicit bounds and run options.
   *
   * @param from inclusive window start
   * @param to exclusive window end
   * @param options per-run alert and trigger metadata
   * @return structured result for API, registry, and audit logging
   * @throws IntegrityValidationDisabledException if {@code ezkey.audit.integrity.nightly.enabled}
   *     is false
   */
  @Transactional
  public RetroactiveIntegrityValidationResult runValidation(
      OffsetDateTime from, OffsetDateTime to, RetroactiveIntegrityValidationOptions options) {
    return runValidation(from, to, options, null);
  }

  /**
   * Validates audit integrity over {@code [from, to)} with an optional async-job heartbeat.
   *
   * <p>The heartbeat is forwarded to the entry HMAC scan (per page) and to {@link
   * AuditChainVerificationService#verifyChain} (every 10 checkpoints) so long RUN_VALIDATION jobs
   * stay under the TTL.
   *
   * @param from inclusive window start
   * @param to exclusive window end
   * @param options per-run alert and trigger metadata
   * @param onChunkHeartbeat optional async job heartbeat callback
   * @return structured result for API, registry, and audit logging
   * @throws IntegrityValidationDisabledException if {@code ezkey.audit.integrity.nightly.enabled}
   *     is false
   */
  @Transactional
  public RetroactiveIntegrityValidationResult runValidation(
      OffsetDateTime from,
      OffsetDateTime to,
      RetroactiveIntegrityValidationOptions options,
      Runnable onChunkHeartbeat) {
    if (!nightlyProperties.isEnabled()) {
      throw new IntegrityValidationDisabledException();
    }
    String scope = formatScope(from, to);

    if (!auditHmacService.isActive()) {
      return RetroactiveIntegrityValidationResult.skipped(
          scope, "HMAC signing is not active", options.triggerSource());
    }

    EntryIntegrityViolationClassifier.ViolationCollection entryViolationCollection =
        entryIntegrityViolationClassifier.collectRangeViolations(
            auditLogRepository, from, to, onChunkHeartbeat);
    List<EntryIntegrityViolation> entryViolations = entryViolationCollection.reportingViolations();
    List<EntryIntegrityViolation> alertEligibleEntryViolations =
        entryViolationCollection.alertEligibleViolations();
    // Operator bounds are often off the 5-minute grid (#1617). Nightly stays on verifyChain.
    AuditChainVerificationService.ChainVerificationReport chainReport =
        options.triggerSource() == RetroactiveIntegrityValidationTriggerSource.OPERATOR
            ? chainVerificationService.verifyOperatorChain(from, to, onChunkHeartbeat)
            : chainVerificationService.verifyChain(from, to, onChunkHeartbeat);

    boolean entryHmacIntact = entryViolations.isEmpty();
    boolean chainIntact = chainReport.intact();
    boolean integrityFailure = !entryHmacIntact || !chainIntact;
    boolean hasOpenHeartbeatStale = hasOpenHeartbeatStaleAlert();

    boolean alertRaised = false;
    Long alertId = null;
    if (options.raiseAlert()
        && integrityFailure
        && shouldRaiseIntegrityAlert(
            chainReport, alertEligibleEntryViolations, hasOpenHeartbeatStale)) {
      alertId =
          raiseIntegrityRuptureAlert(
              from,
              to,
              chainReport,
              entryViolations,
              alertEligibleEntryViolations,
              hasOpenHeartbeatStale,
              options.triggerSource());
      alertRaised = true;
    }

    emitCompletionAudit(
        from,
        to,
        chainReport,
        entryViolations,
        integrityFailure,
        options.triggerSource(),
        options.requestedByAdminId());

    logger.info(
        "Retroactive integrity validation completed: trigger={}, window=[{} to {}), intact={},"
            + " alertRaised={}, chainStatus={}, entryViolations={}",
        options.triggerSource(),
        from,
        to,
        !integrityFailure,
        alertRaised,
        chainReport.status(),
        entryViolations.size());

    return new RetroactiveIntegrityValidationResult(
        from,
        to,
        scope,
        false,
        null,
        !integrityFailure,
        alertRaised,
        alertId,
        chainReport.status(),
        entryViolations.size(),
        alertEligibleEntryViolations.size(),
        chainReport.violations().size(),
        options.triggerSource(),
        chainReport.totalCheckpoints(),
        chainReport.validCheckpoints(),
        chainReport.invalidCheckpoints(),
        chainReport.archivedCheckpoints(),
        chainReport.undeclaredGaps().size());
  }

  /**
   * Validates bounds against the <em>async</em> days cap ({@code max-window-days}) before async
   * {@code RUN_VALIDATION} job start. Synchronous operator {@code POST …/integrity-validation/run}
   * uses {@link IntegrityWindowCapProperties#validateSyncWindow} in the Admin API controller
   * instead (Christophe B1).
   *
   * @param from inclusive window start
   * @param to exclusive window end
   * @throws IllegalArgumentException when bounds are missing or inverted
   * @throws IntegrityWindowOverCapException when the window exceeds the async days cap
   */
  public void validateOperatorWindow(OffsetDateTime from, OffsetDateTime to) {
    windowCapProperties.validateWindow(from, to);
  }

  private Long raiseIntegrityRuptureAlert(
      OffsetDateTime windowStart,
      OffsetDateTime windowEnd,
      AuditChainVerificationService.ChainVerificationReport chainReport,
      List<EntryIntegrityViolation> entryViolations,
      List<EntryIntegrityViolation> alertEligibleEntryViolations,
      boolean hasOpenHeartbeatStale,
      RetroactiveIntegrityValidationTriggerSource triggerSource) {
    IntegrityViolationCappedList<EntryIntegrityViolation> cappedEntries =
        IntegrityViolationCappedList.of(
            entryViolations, IntegrityViolationCappedList.ALERT_ENTRY_CAP);
    boolean chainAlertEligible =
        IntegrityRuptureIncidentFingerprint.isChainAlertEligible(
            chainReport, hasOpenHeartbeatStale);
    List<ChainIntegrityViolation> alertEligibleChains =
        IntegrityRuptureIncidentFingerprint.alertEligibleChainViolations(
            chainReport, chainAlertEligible);
    IntegrityRuptureIncidentFingerprint.BoundaryPair boundaries =
        IntegrityRuptureIncidentFingerprint.fingerprintBoundaries(chainReport, chainAlertEligible);
    IntegrityViolationCappedList<ChainIntegrityViolation> cappedChains =
        IntegrityViolationCappedList.of(
            chainReport.chainViolations(), IntegrityViolationCappedList.ALERT_CHAIN_CAP);

    String dedupeKey =
        IntegrityRuptureIncidentFingerprint.computeDedupeKey(
            boundaries.failBoundary(),
            boundaries.resumeBoundary(),
            alertEligibleEntryViolations,
            alertEligibleChains);
    String message =
        triggerSource == RetroactiveIntegrityValidationTriggerSource.OPERATOR
            ? "Operator retroactive integrity validation detected a rupture in the window"
            : "Retroactive integrity validation detected a rupture in the window";
    String payload =
        AuditDetailsBuilder.builder()
            .custom("windowStart", windowStart.toString())
            .custom("windowEnd", windowEnd.toString())
            .custom("chainStatus", chainReport.status())
            .custom("violationCount", chainReport.violations().size())
            .custom("undeclaredGapCount", chainReport.undeclaredGaps().size())
            .custom("entryHmacViolationCount", entryViolations.size())
            .custom("entryViolations", cappedListToMap(cappedEntries))
            .custom("chainViolations", cappedListToMap(cappedChains))
            .custom(
                "failBoundary",
                boundaries.failBoundary() != null ? boundaries.failBoundary().toString() : null)
            .custom(
                "resumeBoundary",
                boundaries.resumeBoundary() != null ? boundaries.resumeBoundary().toString() : null)
            .custom("message", message)
            .toJson();

    Alert alert =
        alertService.raiseOrTouch(
            AlertType.AUDIT_INTEGRITY_RUPTURE, AlertSeverity.CRITICAL, dedupeKey, payload);
    logger.warn(
        "Raised/touched AUDIT_INTEGRITY_RUPTURE alert id={} for window [{} to {})",
        alert.getAlertId(),
        windowStart,
        windowEnd);
    return alert.getAlertId();
  }

  private void emitCompletionAudit(
      OffsetDateTime windowStart,
      OffsetDateTime windowEnd,
      AuditChainVerificationService.ChainVerificationReport chainReport,
      List<EntryIntegrityViolation> entryViolations,
      boolean integrityFailure,
      RetroactiveIntegrityValidationTriggerSource triggerSource,
      Integer requestedByAdminId) {
    IntegrityViolationCappedList<EntryIntegrityViolation> cappedEntries =
        IntegrityViolationCappedList.of(
            entryViolations, IntegrityViolationCappedList.EVENT_ENTRY_CAP);
    IntegrityViolationCappedList<ChainIntegrityViolation> cappedChains =
        IntegrityViolationCappedList.of(
            chainReport.chainViolations(), IntegrityViolationCappedList.EVENT_CHAIN_CAP);

    AuditDetailsBuilder builder =
        AuditDetailsBuilder.builder()
            .custom("windowStart", windowStart.toString())
            .custom("windowEnd", windowEnd.toString())
            .custom("intact", !integrityFailure)
            .custom("chainStatus", chainReport.status())
            .custom("entryHmacViolationCount", entryViolations.size())
            .custom("chainViolationCount", chainReport.violations().size())
            .custom("undeclaredGapCount", chainReport.undeclaredGaps().size())
            .custom("entryViolations", cappedListToMap(cappedEntries))
            .custom("chainViolations", cappedListToMap(cappedChains))
            .custom("triggerSource", triggerSource.name());
    if (requestedByAdminId != null) {
      builder.custom("requestedByAdminId", requestedByAdminId);
    }
    String details = builder.toJson();

    AuditLog entry =
        AuditLog.builder()
            .eventType(EventType.NIGHTLY_INTEGRITY_VALIDATION_COMPLETED)
            .eventAction("retroactive-integrity-validation")
            .eventStatus(integrityFailure ? EventStatus.FAILURE : EventStatus.SUCCESS)
            .apiName(ApiName.ADMIN_API)
            .eventDetails(details)
            .build();
    auditLogService.log(entry);
  }

  private String formatScope(OffsetDateTime start, OffsetDateTime end) {
    long hours = Duration.between(start, end).toHours();
    return "Validated " + hours + " h ending " + end.withOffsetSameInstant(ZoneOffset.UTC);
  }

  /**
   * C8-6: when the only chain finding is undeclared gaps and heartbeat is already surfaced, defer
   * duplicate integrity alert.
   */
  private boolean shouldRaiseIntegrityAlert(
      AuditChainVerificationService.ChainVerificationReport chainReport,
      List<EntryIntegrityViolation> alertEligibleEntryViolations,
      boolean hasOpenHeartbeatStale) {
    if (!alertEligibleEntryViolations.isEmpty()) {
      return true;
    }
    return IntegrityRuptureIncidentFingerprint.isChainAlertEligible(
        chainReport, hasOpenHeartbeatStale);
  }

  private boolean hasOpenHeartbeatStaleAlert() {
    return alertRepository
        .findByDedupeKeyAndStatus(
            AuditChainHeartbeatGuardService.HEARTBEAT_STALE_ALERT_DEDUPE_KEY, AlertStatus.OPEN)
        .isPresent();
  }

  private static Map<String, Object> cappedListToMap(IntegrityViolationCappedList<?> capped) {
    Map<String, Object> map = new HashMap<>();
    map.put("items", capped.items());
    map.put("totalCount", capped.totalCount());
    map.put("returnedCount", capped.returnedCount());
    map.put("truncated", capped.truncated());
    return map;
  }

  /**
   * Result of a retroactive integrity validation run.
   *
   * @param windowStart inclusive start of validated window
   * @param windowEnd exclusive end of validated window
   * @param scope human-readable scope for registry
   * @param skipped true when validation did not run
   * @param skipReason reason when skipped
   * @param intact true when no integrity failures were detected
   * @param alertRaised true when an integrity rupture alert was raised/touched
   * @param alertId alert id when raised/touched
   * @param chainStatus status string from chain verification
   * @param entryHmacViolationCount count of per-entry HMAC failures (reporting set)
   * @param entryAlertEligibleCount count of alert-eligible entry violations
   * @param chainViolationCount count of chain-level violation messages
   * @param triggerSource scheduled or operator origin
   * @param totalCheckpoints chain report total (0 when skipped)
   * @param validCheckpoints chain report valid count
   * @param invalidCheckpoints chain report invalid count
   * @param archivedCheckpoints chain report archived count
   * @param undeclaredGaps undeclared gap count
   */
  public record RetroactiveIntegrityValidationResult(
      OffsetDateTime windowStart,
      OffsetDateTime windowEnd,
      String scope,
      boolean skipped,
      String skipReason,
      boolean intact,
      boolean alertRaised,
      Long alertId,
      String chainStatus,
      int entryHmacViolationCount,
      int entryAlertEligibleCount,
      int chainViolationCount,
      RetroactiveIntegrityValidationTriggerSource triggerSource,
      int totalCheckpoints,
      int validCheckpoints,
      int invalidCheckpoints,
      int archivedCheckpoints,
      int undeclaredGaps) {

    /**
     * Builds the operator / nightly job {@code resultSummary} line (shared wording).
     *
     * @param prefix e.g. {@code Validation} or {@code Nightly validation}
     * @return safe summary without secrets
     */
    public String outcomeSummary(String prefix) {
      return prefix
          + ": intact="
          + intact
          + ", entryViolations="
          + entryHmacViolationCount
          + ", chainViolations="
          + chainViolationCount
          + (alertRaised ? ", alertId=" + alertId : "");
    }

    /**
     * Builds a skipped-result row (HMAC inactive / early exit).
     *
     * @param scope operator-visible scope line
     * @param reason skip reason
     * @param triggerSource nightly or operator
     * @return skipped result
     */
    public static RetroactiveIntegrityValidationResult skipped(
        String scope, String reason, RetroactiveIntegrityValidationTriggerSource triggerSource) {
      return new RetroactiveIntegrityValidationResult(
          null,
          null,
          scope,
          true,
          reason,
          true,
          false,
          null,
          reason,
          0,
          0,
          0,
          triggerSource,
          0,
          0,
          0,
          0,
          0);
    }
  }
}
