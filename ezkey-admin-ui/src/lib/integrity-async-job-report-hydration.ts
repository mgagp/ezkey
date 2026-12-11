/**
 * After an Integrity async VERIFY_* job SUCCEEDS, the job DTO only carries a
 * resultSummary — not the full report the Remediate UI needs (undeclared gaps,
 * entry violations). Hydrate from the job's own capped report
 * (GET /integrity/jobs/{jobId}/report, #784), once per jobId.
 *
 * @since 2026
 */

import type {
  ChainVerificationReport,
  IntegrityReport,
} from '@/generated/admin-api/model';
import { ApiError } from '@/lib/api-client';
import type { IntegrityAsyncJobResponse } from '@/lib/integrity-async-jobs';

/** RFC 9457 type for Integrity async slot / heavy-crypto gate busy (HTTP 409). */
export const INTEGRITY_ASYNC_JOB_BUSY_TYPE =
  'https://ezkey.io/problems/domain/integrity-async-job-busy';

/** RFC 9457 type for Integrity window over the shared hour cap (HTTP 400). */
export const INTEGRITY_WINDOW_OVER_CAP_TYPE =
  'https://ezkey.io/problems/domain/integrity-window-over-cap';

/**
 * Default async window cap in hours (92 days × 24 + 1h DST tolerance), the server default of
 * {@code ezkey.audit.integrity.max-window-days}. The Integrity screen uses the bootstrap value
 * when present; this is the fallback for soft client checks before a job start.
 */
export const INTEGRITY_REPORT_MAX_WINDOW_HOURS = 92 * 24 + 1;

/**
 * True when Instant bounds exceed the synchronous report / VERIFY window cap.
 *
 * @param fromIso inclusive Instant (ISO-8601)
 * @param toIso exclusive Instant (ISO-8601)
 * @param maxHours cap in hours (default shared limit)
 * @returns whether the window is over the cap
 */
export function isIntegrityReportScopeOverCap(
  fromIso: string,
  toIso: string,
  maxHours: number = INTEGRITY_REPORT_MAX_WINDOW_HOURS,
): boolean {
  const fromMs = new Date(fromIso).getTime();
  const toMs = new Date(toIso).getTime();
  if (Number.isNaN(fromMs) || Number.isNaN(toMs) || toMs <= fromMs) {
    return false;
  }
  return (toMs - fromMs) / 3_600_000 > maxHours;
}

/**
 * True when a report GET failed because the heavy-crypto gate / async slot is busy.
 * Hydration must not retry-storm; the operator reloads once the gate is free.
 *
 * @param error unknown error from the report GET
 * @returns whether this is the shared Integrity busy contract
 */
export function isIntegrityReportHydrationBusyError(error: unknown): boolean {
  if (!(error instanceof ApiError) || error.status !== 409) {
    return false;
  }
  const type = error.problemDetail?.type;
  return type === INTEGRITY_ASYNC_JOB_BUSY_TYPE;
}

/**
 * True when the job report GET answered 404: the job finished before reports were kept, or its
 * report is gone. Terminal: reloading cannot succeed, only a new verification can.
 *
 * @param error unknown error from the report GET
 * @returns whether the report is definitively unavailable
 */
export function isIntegrityReportNotKeptError(error: unknown): boolean {
  return error instanceof ApiError && error.status === 404;
}

/**
 * True when the API refused a window that exceeds the shared Integrity hour cap (HTTP 400).
 * Matches {@link INTEGRITY_WINDOW_OVER_CAP_TYPE} only (not free-text detail).
 *
 * @param error unknown error from start or report GET
 * @returns whether this is an over-cap refusal
 */
export function isIntegrityWindowOverCapError(error: unknown): boolean {
  if (!(error instanceof ApiError) || error.status !== 400) {
    return false;
  }
  return error.problemDetail?.type === INTEGRITY_WINDOW_OVER_CAP_TYPE;
}

export type IntegrityReportHydrationKind = 'chain' | 'entry';

export interface IntegrityReportHydrationRequest {
  kind: IntegrityReportHydrationKind;
  jobId: string;
  /** API Instant bounds (same as job.scopeFrom / job.scopeTo). */
  from: string;
  to: string;
}

/**
 * Cap information that comes with a job report: lists are cut at {@code cap} items and the
 * totals say how many exist, so the UI can show « N first of M ».
 */
export interface IntegrityReportCapInfo {
  truncated: boolean;
  cap: number;
  /** Full number of checkpoint violations (chain) or entry violations (entry). */
  violationsTotal: number;
  /** Full number of undeclared gaps (chain only, else 0). */
  undeclaredGapsTotal: number;
}

/**
 * True when the current job is a finished verify that should hydrate a full report
 * (and should not trigger Integrity page auto-run of a new chain job).
 *
 * @param job current Integrity async job
 * @returns whether the job is a succeeded chain/entry verify still owning the slot
 */
export function isSucceededVerifyJobForReportHydration(
  job: IntegrityAsyncJobResponse | null | undefined,
): boolean {
  if (job == null || job.abandonedAt != null) {
    return false;
  }
  if (job.status !== 'SUCCEEDED') {
    return false;
  }
  return (
    job.type === 'VERIFY_CHAIN_RANGE' || job.type === 'VERIFY_ENTRY_HMAC_RANGE'
  );
}

/**
 * Decide whether the current async job should trigger a one-shot report fetch.
 *
 * @param job current Integrity async job (from banner poll or page load)
 * @param lastHydratedJobId jobId already hydrated (or claimed in-flight) in this session
 * @returns request to fetch, or null when no hydration is needed
 */
export function resolveIntegrityAsyncJobReportHydration(
  job: IntegrityAsyncJobResponse | null | undefined,
  lastHydratedJobId: string | null,
): IntegrityReportHydrationRequest | null {
  if (!isSucceededVerifyJobForReportHydration(job)) {
    return null;
  }
  // Narrowed by the predicate above.
  const succeeded = job as IntegrityAsyncJobResponse;
  if (succeeded.jobId === lastHydratedJobId) {
    return null;
  }
  if (!succeeded.scopeFrom || !succeeded.scopeTo) {
    return null;
  }
  if (succeeded.type === 'VERIFY_CHAIN_RANGE') {
    return {
      kind: 'chain',
      jobId: succeeded.jobId,
      from: succeeded.scopeFrom,
      to: succeeded.scopeTo,
    };
  }
  return {
    kind: 'entry',
    jobId: succeeded.jobId,
    from: succeeded.scopeFrom,
    to: succeeded.scopeTo,
  };
}

export interface IntegrityReportHydrationDeps {
  /** Reads the capped chain report of the job (GET …/jobs/{jobId}/report). */
  fetchChainReport: (
    jobId: string,
  ) => Promise<{ report: ChainVerificationReport; cap: IntegrityReportCapInfo }>;
  /** Reads the capped entry report of the job (GET …/jobs/{jobId}/report). */
  fetchEntryReport: (
    jobId: string,
  ) => Promise<{ report: IntegrityReport; cap: IntegrityReportCapInfo }>;
  /** Convert job Instant scope to UI date-range display values (YYYY-MM-DD). */
  toDisplayRange: (fromIso: string, toIso: string) => { from: string; to: string };
  onChainReport: (
    report: ChainVerificationReport,
    range: { from: string; to: string },
    cap: IntegrityReportCapInfo,
  ) => void;
  onEntryReport: (
    report: IntegrityReport,
    range: { from: string; to: string },
    cap: IntegrityReportCapInfo,
  ) => void;
}

/**
 * Execute a resolved hydration request. Returns the jobId on success so callers
 * can mark it hydrated even if a later poll repeats the same SUCCEEDED job.
 *
 * @param request hydration request from {@link resolveIntegrityAsyncJobReportHydration}
 * @param deps fetchers and report setters
 * @returns hydrated jobId
 */
export async function executeIntegrityAsyncJobReportHydration(
  request: IntegrityReportHydrationRequest,
  deps: IntegrityReportHydrationDeps,
): Promise<string> {
  const range = deps.toDisplayRange(request.from, request.to);
  if (request.kind === 'chain') {
    const { report, cap } = await deps.fetchChainReport(request.jobId);
    deps.onChainReport(report, range, cap);
  } else {
    const { report, cap } = await deps.fetchEntryReport(request.jobId);
    deps.onEntryReport(report, range, cap);
  }
  return request.jobId;
}
