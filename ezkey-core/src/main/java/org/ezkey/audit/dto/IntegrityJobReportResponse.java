/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * DTO: IntegrityJobReportResponse
 * Description: Response of GET /api/v1/audit-logs/integrity/jobs/{jobId}/report (#784).
 */

package org.ezkey.audit.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Detailed report of a finished VERIFY_* Integrity job.
 *
 * @param jobId job id
 * @param jobType VERIFY_CHAIN_RANGE or VERIFY_ENTRY_HMAC_RANGE
 * @param finishedAt job end time
 * @param report capped detailed report
 * @since 2026
 */
public record IntegrityJobReportResponse(
    UUID jobId, String jobType, OffsetDateTime finishedAt, IntegrityJobReportPayload report) {}
