export type PendingAttempt = {
  authAttemptId: string;
  authAttemptProofToken: string;
  authAttemptProofTokenSignedByIntegration: string;
  integrationName: string;
  tenantName?: string;
  createdAt: string;
  /** The code the person typed; it selected this attempt and is sent again with Approve. */
  challengeCode: number;
  /**
   * Scanned pull only (#1892): the eligibility the integration signed inside
   * {@code proofToken|id|code|eligible}, verified before this object exists. Absent on a typed pull,
   * which is never eligible.
   */
  autoAcceptEligible?: boolean;
  /** A later preference change must never weaken the mode shown at capture. */
  scanConsent?: boolean;
  scanProtected?: boolean;
};

/**
 * True only when the person's automatic approval may run for this attempt (brief TB-2026-12-17, L3/L4):
 * the server signed {@code eligible=true} on a scanned pull, the person turned automatic sign-in on for
 * this enrollment, and the enrollment is not an administrator's (system integration). Anything missing
 * is false, which means the card (fail-closed, §17).
 *
 * @param attempt Verified pending attempt.
 * @param enrollment The enrollment's local opt-in and system-integration markers.
 * @return Whether the automatic branch may start.
 * @since 2026
 */
export function canAutoAccept(
  attempt: Pick<PendingAttempt, 'autoAcceptEligible' | 'scanConsent'>,
  enrollment: {autoSignInEnabled?: boolean; isSystemIntegration?: boolean; adminType?: string},
): boolean {
  return (
    attempt.autoAcceptEligible === true &&
    attempt.scanConsent === true &&
    enrollment.autoSignInEnabled === true &&
    enrollment.isSystemIntegration !== true &&
    enrollment.adminType == null
  );
}

export type RecentAuthResult = {
  status: 'approved' | 'rejected' | 'failed';
  /** True when the approval was the automatic form (#1892). */
  automatic?: boolean;
  title: string;
  completedAt: string;
};