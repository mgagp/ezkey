/**
 * Hydrates chain / entry integrity reports when an async VERIFY_* job SUCCEEDS.
 *
 * @since 2026
 */

import { useEffect, useRef } from 'react';
import { getIntegrityJobReport } from '@/generated/admin-api/integrity-async-jobs/integrity-async-jobs';
import type {
  ChainVerificationReport,
  IntegrityJobReportResponse,
  IntegrityReport,
} from '@/generated/admin-api/model';
import {
  executeIntegrityAsyncJobReportHydration,
  type IntegrityReportCapInfo,
  resolveIntegrityAsyncJobReportHydration,
} from '@/lib/integrity-async-job-report-hydration';
import type { IntegrityAsyncJobResponse } from '@/lib/integrity-async-jobs';
import { hasJobBackedChainGlance } from '@/lib/integrity-micro-dashboard';

export interface UseIntegrityAsyncJobReportHydrationOptions {
  job: IntegrityAsyncJobResponse | null;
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
  /** Optional loading flags while the follow-up report fetch is in flight. */
  onChainHydratingChange?: (loading: boolean) => void;
  onEntryHydratingChange?: (loading: boolean) => void;
  onError?: (kind: 'chain' | 'entry', error: unknown) => void;
  /** Convert job Instant scope to UI date-range display values (YYYY-MM-DD). */
  toDisplayRange: (fromIso: string, toIso: string) => { from: string; to: string };
  /**
   * Bump to clear the in-session hydrated mark and re-fetch for the current
   * SUCCEEDED job (operator “Reload report”).
   */
  reloadNonce?: number;
  /**
   * Cut 3: when the job DTO already carries {@code chainStatus}, skip the
   * automatic report GET on open (job-backed glance). Reload still fetches.
   */
  skipAutoHydrateWhenJobBacked?: boolean;
  /** Test seams — default to the job report endpoint of the generated Admin API client. */
  fetchChainReport?: (
    jobId: string,
  ) => Promise<{ report: ChainVerificationReport; cap: IntegrityReportCapInfo }>;
  fetchEntryReport?: (
    jobId: string,
  ) => Promise<{ report: IntegrityReport; cap: IntegrityReportCapInfo }>;
}

async function fetchJobReport(jobId: string): Promise<IntegrityJobReportResponse> {
  // The Orval mutator (fetchApi) resolves with the response body itself, not the generated
  // {data, status, headers} wrapper the type declares, so the DTO is the result.
  const response = await getIntegrityJobReport(jobId);
  return response as unknown as IntegrityJobReportResponse;
}

async function fetchChainFromJob(
  jobId: string,
): Promise<{ report: ChainVerificationReport; cap: IntegrityReportCapInfo }> {
  const data = await fetchJobReport(jobId);
  const payload = data.report;
  const report = payload?.chainReport as ChainVerificationReport | undefined;
  if (report == null) {
    throw new Error('Integrity job report has no chain report');
  }
  return {
    report,
    cap: {
      truncated: payload?.truncated === true,
      cap: payload?.cap ?? 0,
      violationsTotal: payload?.chainViolationsTotal ?? 0,
      undeclaredGapsTotal: payload?.undeclaredGapsTotal ?? 0,
    },
  };
}

async function fetchEntryFromJob(
  jobId: string,
): Promise<{ report: IntegrityReport; cap: IntegrityReportCapInfo }> {
  const data = await fetchJobReport(jobId);
  const payload = data.report;
  const report = payload?.entryReport as IntegrityReport | undefined;
  if (report == null) {
    throw new Error('Integrity job report has no entry report');
  }
  return {
    report,
    cap: {
      truncated: payload?.truncated === true,
      cap: payload?.cap ?? 0,
      violationsTotal: report.entryViolations?.totalCount ?? 0,
      undeclaredGapsTotal: 0,
    },
  };
}

/**
 * When {@code job} is SUCCEEDED VERIFY_CHAIN_RANGE / VERIFY_ENTRY_HMAC_RANGE,
 * fetch the full report once per jobId and push it into page state.
 *
 * Effect deps are {@code jobId} + {@code status} (not the job object) so banner
 * and auto-run setting distinct object copies do not double-fetch.
 *
 * @param options job + setters / error handlers
 */
export function useIntegrityAsyncJobReportHydration(
  options: UseIntegrityAsyncJobReportHydrationOptions,
): void {
  const {
    job,
    onChainReport,
    onEntryReport,
    onChainHydratingChange,
    onEntryHydratingChange,
    onError,
    toDisplayRange,
    reloadNonce = 0,
    skipAutoHydrateWhenJobBacked = false,
    fetchChainReport,
    fetchEntryReport,
  } = options;

  const jobId = job?.jobId;
  const jobStatus = job?.status;

  const lastHydratedJobIdRef = useRef<string | null>(null);
  const completedJobIdRef = useRef<string | null>(null);
  // Keep latest callbacks / job snapshot without re-firing on identity churn.
  const callbacksRef = useRef({
    job,
    onChainReport,
    onEntryReport,
    onChainHydratingChange,
    onEntryHydratingChange,
    onError,
    toDisplayRange,
    fetchChainReport,
    fetchEntryReport,
  });
  callbacksRef.current = {
    job,
    onChainReport,
    onEntryReport,
    onChainHydratingChange,
    onEntryHydratingChange,
    onError,
    toDisplayRange,
    fetchChainReport,
    fetchEntryReport,
  };

  useEffect(() => {
    if (reloadNonce > 0) {
      lastHydratedJobIdRef.current = null;
      completedJobIdRef.current = null;
    }

    // Cut 3 job-backed glance: no automatic chain re-verification on open.
    if (
      skipAutoHydrateWhenJobBacked
      && reloadNonce === 0
      && hasJobBackedChainGlance(callbacksRef.current.job)
    ) {
      return;
    }

    const request = resolveIntegrityAsyncJobReportHydration(
      callbacksRef.current.job,
      lastHydratedJobIdRef.current,
    );
    if (request == null) {
      return;
    }

    // Claim before the async fetch so a concurrent resolve (or Strict Mode) cannot
    // start a second GET for the same jobId.
    lastHydratedJobIdRef.current = request.jobId;

    let cancelled = false;
    const setLoading =
      request.kind === 'chain'
        ? callbacksRef.current.onChainHydratingChange
        : callbacksRef.current.onEntryHydratingChange;

    setLoading?.(true);

    const fetchChain = callbacksRef.current.fetchChainReport ?? fetchChainFromJob;
    const fetchEntry = callbacksRef.current.fetchEntryReport ?? fetchEntryFromJob;

    void (async () => {
      try {
        await executeIntegrityAsyncJobReportHydration(request, {
          fetchChainReport: fetchChain,
          fetchEntryReport: fetchEntry,
          toDisplayRange: callbacksRef.current.toDisplayRange,
          onChainReport: (report, range, cap) => {
            if (!cancelled) {
              callbacksRef.current.onChainReport(report, range, cap);
            }
          },
          onEntryReport: (report, range, cap) => {
            if (!cancelled) {
              callbacksRef.current.onEntryReport(report, range, cap);
            }
          },
        });
        if (!cancelled) {
          completedJobIdRef.current = request.jobId;
        }
      } catch (error) {
        if (!cancelled) {
          // Release the claim so the operator can Reload.
          if (lastHydratedJobIdRef.current === request.jobId) {
            lastHydratedJobIdRef.current = null;
          }
          callbacksRef.current.onError?.(request.kind, error);
        }
      } finally {
        if (!cancelled) {
          setLoading?.(false);
        }
      }
    })();

    return () => {
      cancelled = true;
      // Cancelled mid-flight (new job / unmount): clear loading so Verify buttons
      // are not stuck disabled. Do not rely on the async finally — it skips when cancelled.
      setLoading?.(false);
      // Dev Strict Mode remounts this effect: release an incomplete in-flight claim
      // so the remount can start its own fetch (two GETs in development Strict Mode).
      // Production sees a single mount / single GET for a given jobId+status.
      if (
        lastHydratedJobIdRef.current === request.jobId
        && completedJobIdRef.current !== request.jobId
      ) {
        lastHydratedJobIdRef.current = null;
      }
    };
  }, [jobId, jobStatus, reloadNonce, skipAutoHydrateWhenJobBacked]);
}
