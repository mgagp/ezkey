/** Identity carried from a revoked record. Expiry is never part of this list (#1788). */
export interface ReenrollSource {
  enrollmentId: number;
  enrollmentName?: string | null;
  name?: string | null;
  userIdentifier?: string | null;
  contactEmail?: string | null;
  contactPhoneNumber?: string | null;
  integrationId?: number | null;
  /** Record label, used when the integrations list does not contain this id. */
  integrationName?: string | null;
  /** Record operational flag, used when the integrations list does not contain this id. */
  integrationOperational?: boolean | null;
}

/**
 * Re-enroll is offered only for a revoked enrollment that is not on the system integration.
 * A missing system flag fails closed.
 */
export function canReenroll(enrollment: {
  enrollmentStatus?: string | null;
  isSystemIntegration?: boolean | null;
}): boolean {
  return enrollment.enrollmentStatus === 'REVOKED' && enrollment.isSystemIntegration === false;
}

/** The four fields a re-enroll dialog may prefill. Invitation expiry is not among them. */
export function reenrollInitialValues(source: {
  enrollmentName?: string | null;
  name?: string | null;
  userIdentifier?: string | null;
  contactEmail?: string | null;
  contactPhoneNumber?: string | null;
}): {
  name: string;
  userIdentifier: string;
  contactEmail: string;
  contactPhoneNumber: string;
} {
  return {
    name: source.enrollmentName ?? source.name ?? '',
    userIdentifier: source.userIdentifier ?? '',
    contactEmail: source.contactEmail ?? '',
    contactPhoneNumber: source.contactPhoneNumber ?? '',
  };
}
