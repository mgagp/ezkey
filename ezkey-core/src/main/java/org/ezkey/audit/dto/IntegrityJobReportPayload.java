/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * DTO: IntegrityJobReportPayload
 * Description: Capped detailed report kept on a SUCCEEDED VERIFY_* Integrity job (#784).
 */

package org.ezkey.audit.dto;

import java.util.List;
import org.ezkey.audit.integrity.AuditChainVerificationService.ChainVerificationReport;
import org.ezkey.audit.integrity.AuditChainVerificationService.UndeclaredGap;
import org.ezkey.audit.integrity.AuditIntegrityService.IntegrityReport;

/**
 * Detailed report of one VERIFY_* job. Same shape as the former synchronous reports, with the lists
 * capped at {@link #CAP} and their total counts, so the UI can say « first N of M ».
 *
 * <p>Exactly one of {@code entryReport} / {@code chainReport} is set, by job type.
 *
 * @param entryReport entry HMAC report; its {@code entryViolations} carries its own total and
 *     {@code truncated}
 * @param chainReport chain report with {@code violations}, {@code chainViolations} and {@code
 *     undeclaredGaps} capped
 * @param chainViolationsTotal full number of checkpoint violations (chain jobs, else 0)
 * @param undeclaredGapsTotal full number of undeclared gaps (chain jobs, else 0)
 * @param cap items kept per list
 * @param truncated true when any list was cut
 * @since 2026
 */
public record IntegrityJobReportPayload(
    IntegrityReport entryReport,
    ChainVerificationReport chainReport,
    int chainViolationsTotal,
    int undeclaredGapsTotal,
    int cap,
    boolean truncated) {

  /** Items kept per list (same cap as the alert payload). */
  public static final int CAP = IntegrityViolationCappedList.ALERT_ENTRY_CAP;

  /**
   * Caps an entry HMAC report.
   *
   * @param report full report
   * @return capped payload
   */
  public static IntegrityJobReportPayload fromEntry(IntegrityReport report) {
    IntegrityViolationCappedList<EntryIntegrityViolation> capped =
        IntegrityViolationCappedList.of(report.entryViolations().items(), CAP);
    IntegrityReport out =
        new IntegrityReport(
            report.totalEntries(),
            report.validEntries(),
            report.invalidEntries(),
            report.unsignedEntries(),
            report.intact(),
            report.status(),
            new IntegrityViolationCappedList<>(
                capped.items(),
                Math.max(report.entryViolations().totalCount(), capped.totalCount()),
                capped.returnedCount(),
                capped.truncated() || report.entryViolations().truncated()));
    return new IntegrityJobReportPayload(out, null, 0, 0, CAP, out.entryViolations().truncated());
  }

  /**
   * Caps a chain report.
   *
   * @param report full report
   * @return capped payload
   */
  public static IntegrityJobReportPayload fromChain(ChainVerificationReport report) {
    List<ChainIntegrityViolation> chainViolations = report.chainViolations();
    List<UndeclaredGap> gaps = report.undeclaredGaps();
    List<String> messages = report.violations();
    ChainVerificationReport out =
        new ChainVerificationReport(
            report.totalCheckpoints(),
            report.validCheckpoints(),
            report.invalidCheckpoints(),
            report.archivedCheckpoints(),
            report.gapDeclaredCheckpoints(),
            head(messages),
            head(chainViolations),
            head(gaps),
            report.coverageStart(),
            report.coverageEnd(),
            report.effectiveFrom(),
            report.effectiveTo(),
            report.continuousCoverage(),
            report.intact(),
            report.status());
    boolean truncated = chainViolations.size() > CAP || gaps.size() > CAP || messages.size() > CAP;
    return new IntegrityJobReportPayload(
        null, out, chainViolations.size(), gaps.size(), CAP, truncated);
  }

  private static <T> List<T> head(List<T> all) {
    return all.size() <= CAP ? List.copyOf(all) : List.copyOf(all.subList(0, CAP));
  }
}
