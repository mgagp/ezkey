/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Test: IntegrityJobReportPayloadTest
 * Description: Cap, totals and truncation flag of the stored Integrity job report (#784).
 */

package org.ezkey.audit.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.ezkey.audit.integrity.AuditChainVerificationService.ChainVerificationReport;
import org.ezkey.audit.integrity.AuditChainVerificationService.UndeclaredGap;
import org.ezkey.audit.integrity.AuditIntegrityService.IntegrityReport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("IntegrityJobReportPayload")
class IntegrityJobReportPayloadTest {

  private static final OffsetDateTime T = OffsetDateTime.parse("2026-12-01T00:00:00Z");

  @Test
  @DisplayName("entry report above the cap keeps 25 items, the total and truncated=true")
  void entryAboveCap() {
    List<EntryIntegrityViolation> all =
        IntStream.range(0, 40)
            .mapToObj(i -> new EntryIntegrityViolation((long) i, "T", T, "r", null, null))
            .toList();
    IntegrityReport full =
        new IntegrityReport(
            100, 60, 40, 0, false, "VIOLATION", IntegrityViolationCappedList.uncapped(all));

    IntegrityJobReportPayload p = IntegrityJobReportPayload.fromEntry(full);

    assertThat(p.entryReport().entryViolations().items()).hasSize(25);
    assertThat(p.entryReport().entryViolations().totalCount()).isEqualTo(40);
    assertThat(p.entryReport().invalidEntries()).isEqualTo(40);
    assertThat(p.truncated()).isTrue();
    assertThat(p.chainReport()).isNull();
  }

  @Test
  @DisplayName("entry report within the cap is not truncated")
  void entryWithinCap() {
    IntegrityReport full =
        new IntegrityReport(
            5, 5, 0, 0, true, "OK", IntegrityViolationCappedList.uncapped(List.of()));

    IntegrityJobReportPayload p = IntegrityJobReportPayload.fromEntry(full);

    assertThat(p.truncated()).isFalse();
    assertThat(p.entryReport().entryViolations().totalCount()).isZero();
  }

  @Test
  @DisplayName("chain report caps violations and gaps and keeps their totals")
  void chainAboveCap() {
    List<ChainIntegrityViolation> violations = new ArrayList<>();
    List<String> messages = new ArrayList<>();
    List<UndeclaredGap> gaps = new ArrayList<>();
    for (int i = 0; i < 30; i++) {
      violations.add(new ChainIntegrityViolation((long) i, T, T.plusHours(1), "CODE", "d" + i));
      messages.add("m" + i);
    }
    for (int i = 0; i < 27; i++) {
      gaps.add(new UndeclaredGap(T, T.plusMinutes(5), 5));
    }
    ChainVerificationReport full =
        new ChainVerificationReport(
            50, 20, 30, 0, 0, messages, violations, gaps, T, T, T, T, false, false, "VIOLATION");

    IntegrityJobReportPayload p = IntegrityJobReportPayload.fromChain(full);

    assertThat(p.chainReport().chainViolations()).hasSize(25);
    assertThat(p.chainReport().violations()).hasSize(25);
    assertThat(p.chainReport().undeclaredGaps()).hasSize(25);
    assertThat(p.chainViolationsTotal()).isEqualTo(30);
    assertThat(p.undeclaredGapsTotal()).isEqualTo(27);
    assertThat(p.chainReport().invalidCheckpoints()).isEqualTo(30);
    assertThat(p.truncated()).isTrue();
    assertThat(p.cap()).isEqualTo(25);
    assertThat(p.entryReport()).isNull();
  }
}
