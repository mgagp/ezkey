export type PendingAttempt = {
  authAttemptId: string;
  authAttemptProofToken: string;
  authAttemptProofTokenSignedByIntegration: string;
  integrationName: string;
  tenantName?: string;
  createdAt: string;
  /** The code the person typed; it selected this attempt and is sent again with Approve. */
  challengeCode: number;
};

export type RecentAuthResult = {
  status: 'approved' | 'rejected' | 'failed';
  title: string;
  message?: string;
  completedAt: string;
};