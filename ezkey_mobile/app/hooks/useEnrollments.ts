/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Module: useEnrollments Hook Suite
 * Description: Centralized React Query hooks that coordinate secure enrollment persistence and retrieval.
 * Security Context: Adheres to local storage handling guidelines in docs/CRYPTO.md and docs/features/AUTH_SECURITY.md
 *                   by treating proof tokens as read-once artifacts and avoiding data exposure during hydration.
 * @since 2025
 */

import {useMutation, useQuery, useQueryClient} from '@tanstack/react-query';
import {fetchVerifiedInstanceInfo} from '../services/api/instanceInfo';
import type {Installation} from '../services/api/types';
import {
  enrollmentStorage,
  EnrollmentListResult,
  StoredEnrollment,
} from '../services/storage/enrollmentStorage';
import {
  buildInstallation,
  isInstallationMetadataStale,
  needsInstallationMetadataRefresh,
  resolveEnrollmentAuthUrl,
} from '../utils/installationMetadata';

/**
 * Fetches enrollments from local metadata storage plus secure proof-token rehydration.
 *
 * Returns the discriminated MOB-015 result so storage/crypto failure is never presented to the
 * UI as a healthy empty list: unusable rows arrive as broken descriptors, and a corrupt
 * collection arrives as a collection-level error.
 *
 * @return Healthy enrollments, broken descriptors, and the collection-level error flag.
 * @since 2025
 */
const fetchEnrollments = async (): Promise<EnrollmentListResult> => {
  return enrollmentStorage.listEnrollmentsDetailed();
};

const refreshInstallationMetadata = async (
  enrollments: StoredEnrollment[],
): Promise<boolean> => {
  if (enrollments.length === 0) {
    return false;
  }

  const staleByInstallation = new Map<
    string,
    {authUrl: string; indices: number[]; proofToken?: string; integrationPublicKey?: string}
  >();

  enrollments.forEach((enrollment, index) => {
    if (!isInstallationMetadataStale(enrollment) && !needsInstallationMetadataRefresh(enrollment)) {
      return;
    }

    const authUrl = resolveEnrollmentAuthUrl(enrollment.installation?.authUrl);
    const installationId = enrollment.installation?.id ?? authUrl;
    if (!authUrl || !installationId) {
      return;
    }

    const existing = staleByInstallation.get(installationId);
    if (existing) {
      existing.indices.push(index);
      if (!existing.proofToken && enrollment.enrollmentProofToken) {
        existing.proofToken = enrollment.enrollmentProofToken;
        existing.integrationPublicKey = enrollment.integrationPublicKey;
      }
      return;
    }

    staleByInstallation.set(installationId, {
      authUrl,
      indices: [index],
      proofToken: enrollment.enrollmentProofToken,
      integrationPublicKey: enrollment.integrationPublicKey,
    });
  });

  if (staleByInstallation.size === 0) {
    return false;
  }

  const updates: Array<{id: string; installation: Installation}> = [];

  for (const installation of staleByInstallation.values()) {
    if (!installation.proofToken || !installation.integrationPublicKey) {
      console.warn(
        '[useEnrollments] Skipping installation metadata refresh: missing proof material',
      );
      continue;
    }

    const instanceInfo = await fetchVerifiedInstanceInfo({
      authUrl: installation.authUrl,
      enrollmentProofToken: installation.proofToken,
      integrationPublicKey: installation.integrationPublicKey,
    });
    if (!instanceInfo) {
      // Fail-open on transport / fail-closed on bad signature: keep last good branding.
      continue;
    }

    const refreshedAt = new Date().toISOString();
    const nextInstallation = buildInstallation(
      installation.authUrl,
      instanceInfo,
      refreshedAt,
    );

    installation.indices.forEach(index => {
      updates.push({id: enrollments[index].id, installation: nextInstallation});
    });
  }

  if (updates.length === 0) {
    return false;
  }

  // Targeted metadata update (not a full replace) so rows whose secrets are currently
  // unusable are not dropped from the persisted collection (MOB-015).
  return enrollmentStorage.updateInstallationMetadata(updates);
};

/**
 * Retrieves all enrollments using React Query.
 *
 * @return Query result containing enrollment data and loading state.
 * @since 2025
 */
export const useEnrollments = () =>
  useQuery({
    queryKey: ['enrollments'],
    queryFn: fetchEnrollments,
  });

/**
 * Retrieves a single enrollment by identifier while propagating React Query cache updates.
 *
 * @param id Enrollment identifier (string form to align with Admin API DTOs).
 * @return Query result containing the matched enrollment if present.
 * @since 2025
 */
export const useEnrollmentById = (id: string) =>
  useQuery({
    queryKey: ['enrollments', id],
    queryFn: async () => {
      const result = await fetchEnrollments();
      // Healthy rows only: enrollments with unusable secrets stay fail-closed for auth flows.
      return result.enrollments.find(item => item.id === id);
    },
  });

/**
 * Persists an enrollment using the split metadata plus secure proof-token storage model.
 *
 * @return React Query mutation handler that invalidates enrollment caches on success.
 * @since 2025
 */
export const useSaveEnrollment = () => {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (record: StoredEnrollment) => enrollmentStorage.saveEnrollment(record),
    onSuccess: () => queryClient.invalidateQueries({queryKey: ['enrollments']}),
  });
};

/**
 * Removes an enrollment record from local metadata storage and secure proof-token storage.
 *
 * @return React Query mutation handler that invalidates enrollment caches on success.
 * @since 2025
 */
export const useDeleteEnrollment = () => {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => enrollmentStorage.deleteEnrollment(id),
    onSuccess: () => queryClient.invalidateQueries({queryKey: ['enrollments']}),
  });
};

/**
 * Persists the timestamp of the last user-initiated pending check for an enrollment.
 *
 * @return React Query mutation handler that keeps enrollment caches synchronized locally.
 * @since 2025
 */
export const useMarkEnrollmentPendingChecked = () => {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({id, checkedAt}: {id: string; checkedAt: string}) =>
      enrollmentStorage.updateEnrollmentLastActivity(id, checkedAt),
    onSuccess: (updatedRecord, variables) => {
      if (!updatedRecord) {
        return;
      }

      queryClient.setQueryData<EnrollmentListResult | undefined>(['enrollments'], current => {
        if (!current) {
          return current;
        }
        return {
          ...current,
          enrollments: current.enrollments.map(item =>
            item.id === variables.id ? {...item, lastActivityAt: variables.checkedAt} : item,
          ),
        };
      });
      queryClient.setQueryData<StoredEnrollment | undefined>(['enrollments', variables.id], current => {
        if (!current) {
          return current;
        }
        return {...current, lastActivityAt: variables.checkedAt};
      });
    },
  });
};

/**
 * Turns the person's automatic sign-in opt-in on or off for one enrollment (#1892) and updates the
 * cached list and row. Local authentication before turning it on is the caller's job.
 *
 * @return React Query mutation handler.
 * @since 2026
 */
export const useSetEnrollmentAutoSignIn = () => {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({id, enabled}: {id: string; enabled: boolean}) => {
      const written = await enrollmentStorage.updateEnrollmentAutoSignIn(id, enabled);
      if (!written) {
        throw new Error('Enrollment not found');
      }
    },
    onSuccess: (_result, variables) => {
      queryClient.setQueryData<EnrollmentListResult | undefined>(['enrollments'], current => {
        if (!current) {
          return current;
        }
        return {
          ...current,
          enrollments: current.enrollments.map(item =>
            item.id === variables.id ? {...item, autoSignInEnabled: variables.enabled} : item,
          ),
        };
      });
      queryClient.setQueryData<StoredEnrollment | undefined>(['enrollments', variables.id], current => {
        if (!current) {
          return current;
        }
        return {...current, autoSignInEnabled: variables.enabled};
      });
    },
  });
};

/**
 * Opportunistically refreshes stale Ezkey installation metadata via signed enrolled instance-info.
 *
 * @return React Query mutation handler for silent installation metadata refresh.
 * @since 2025
 */
export const useRefreshInstallationMetadata = () => {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (records: StoredEnrollment[]) => refreshInstallationMetadata(records),
    onSuccess: didUpdate => {
      if (didUpdate) {
        queryClient.invalidateQueries({queryKey: ['enrollments']});
      }
    },
  });
};

