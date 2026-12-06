export type PendingAttempt = {
  authAttemptId: string;
  authAttemptProofToken: string;
  authAttemptProofTokenSignedByIntegration: string;
  integrationName: string;
  tenantName?: string;
  createdAt: string;
  challengeRequired: boolean;
};

export type RecentAuthResult = {
  status: 'approved' | 'rejected' | 'failed';
  title: string;
  message?: string;
  completedAt: string;
};