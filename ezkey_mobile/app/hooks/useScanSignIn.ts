/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Hook: useScanSignIn
 * Description: Scan-to-sign-in entry (#1892) shared by Home ("Scan to sign in") and Enrollment Detail
 *              ("Scan the QR instead"): camera permission, the scanner modal, the scan outcome copy, and the
 *              hand-off of a verified attempt to the caller's navigation.
 * Security Context: User-initiated only (no polling). The scanned text, code and selector stay in memory for
 *                   the scan and are never logged. The paste field is a test seam behind the F2a gate (native
 *                   debug build + explicit flag + acknowledgement), never present in a release build.
 * @since 2026
 */

import {useCallback, useEffect, useRef, useState} from 'react';
import {AppState} from 'react-native';
import {useTranslation} from 'react-i18next';
import {useCameraPermission} from 'react-native-vision-camera';
import {readIsDebugBuild} from '../config/buildFlavor';
import {env} from '../config/env';
import {
  isAuthAttemptBindingFailed,
  outdatedSideFromError,
  userFacingAuthApiError,
} from '../services/api/authApiProblem';
import {isScanCandidate, signInWithScannedText} from '../services/pendingAuth/scanSignIn';
import type {PendingAttempt} from '../services/pendingAuth/types';
import type {StoredEnrollment} from '../services/storage/enrollmentStorage';
import {isControlledEnrollmentBypassAvailable} from '../utils/controlledEnrollmentBypass';
import {parseQrPayload} from '../utils/qrPayload';
import {securityPreferenceStorage} from '../services/storage/securityPreferenceStorage';
import {requiresProtectedApproval} from '../services/security/approvalRequirement';
import {useMarkEnrollmentPendingChecked} from './useEnrollments';

/**
 * State and actions for one scan-to-sign-in entry point.
 *
 * @since 2026
 */
export type ScanSignInState = {
  scannerVisible: boolean;
  sessionId: number | undefined;
  deviceConfirmation: boolean;
  mode: string;
  handleAmbiguous: () => void;
  openScanner: () => Promise<void>;
  closeScanner: () => void;
  handleScanned: (value: string) => void;
  isWorking: boolean;
  /** Localized outcome to show when the scan did not lead to an attempt. */
  feedback: string | undefined;
  clearFeedback: () => void;
  /** F2a-gated paste field in the scanner (Maestro and the camera-less iOS simulator). */
  debugPasteAvailable: boolean;
};

const isEnrollmentInvitation = (value: string): boolean => {
  try {
    parseQrPayload(value);
    return true;
  } catch {
    return false;
  }
};

/**
 * Drives the scan-to-sign-in entry.
 *
 * @param onAttempt Called with the enrollment and the verified attempt; the caller navigates.
 * @return State and actions for the scanner and its feedback.
 * @since 2026
 */
export function useScanSignIn(
  onAttempt: (enrollment: StoredEnrollment, attempt: PendingAttempt) => void,
  enrollments: readonly StoredEnrollment[],
  navigation: {
    addListener?: (event: 'blur' | 'focus', fn: () => void) => () => void;
    isFocused?: () => boolean;
  },
  scoped = false,
): ScanSignInState {
  const {t} = useTranslation();

  const markEnrollmentPendingChecked = useMarkEnrollmentPendingChecked();
  const {hasPermission, requestPermission} = useCameraPermission();
  // Capture the promise made on the button, even across a camera permission dialog.
  const [session, setSession] = useState<{
    id: number;
    candidates: readonly StoredEnrollment[];
    mode: string;
    protectedOnly: boolean;
  }>();
  const epoch = useRef(0);
  const active = useRef<number | undefined>(undefined);
  const [protectedMode, setProtectedMode] = useState(false);
  const [isWorking, setIsWorking] = useState(false);
  const optedIn = enrollments.filter(e => isScanCandidate(e) && e.autoSignInEnabled === true);
  const protectedOnly =
    protectedMode ||
    (optedIn.length > 0 &&
      optedIn.every(e => requiresProtectedApproval({enrollmentApprovalPolicy: e.approvalPolicy})));
  const mode = !optedIn.length
    ? t('scanSignIn.review')
    : protectedOnly
      ? t('scanSignIn.protected')
      : t('scanSignIn.immediate');
  const invalidate = useCallback(() => {
    ++epoch.current;
    active.current = undefined;
  }, []);
  const closeScanner = useCallback(() => {
    invalidate();
    setSession(undefined);
    setIsWorking(false);
  }, [invalidate]);
  useEffect(() => {
    const refresh = () => {
      const current = epoch.current;
      securityPreferenceStorage.getSecurityLevel().then(level => {
        if (current === epoch.current) {
          setProtectedMode(level === 'confirm-before-approvals');
        }
      });
    };
    refresh();
    const focus = navigation.addListener?.('focus', refresh);
    const blur = navigation.addListener?.('blur', closeScanner);
    const state = AppState.addEventListener('change', next => {
      if (next === 'background') {
        closeScanner();
      }
    });
    return () => {
      invalidate();
      state?.remove();
      focus?.();
      blur?.();
    };
  }, [navigation, closeScanner, invalidate]);
  const handleAmbiguous = useCallback(() => {
    if (session != null && active.current === session.id) {
      closeScanner();
      setFeedback(t('scanSignIn.multiple'));
    }
  }, [closeScanner, session, t]);
  const [feedback, setFeedback] = useState<string | undefined>();

  const debugPasteAvailable = isControlledEnrollmentBypassAvailable({
    enrollmentSeedBypassEnabled: env.enrollmentSeedBypassEnabled,
    enrollmentSeedBypassAck: env.enrollmentSeedBypassAck,
    isDebugBuild: readIsDebugBuild(),
  });

  const openScanner = useCallback(async () => {
    setFeedback(undefined);
    const current = ++epoch.current;
    const granted = hasPermission || (await requestPermission());
    if (epoch.current !== current || navigation.isFocused?.() === false) {
      return;
    }
    if (!granted && !debugPasteAvailable) {
      setFeedback(t('scanSignIn.cameraRequired'));
      return;
    }
    active.current = current;
    setSession({id: current, candidates: enrollments, mode, protectedOnly});
  }, [
    navigation,
    debugPasteAvailable,
    hasPermission,
    requestPermission,
    t,
    enrollments,
    mode,
    protectedOnly,
  ]);

  const clearFeedback = useCallback(() => setFeedback(undefined), []);

  const handleScanned = useCallback(
    (value: string) => {
      if (session == null || active.current !== session.id) {
        return;
      }
      active.current = undefined;
      setSession(undefined);
      const isCurrent = () =>
        epoch.current === session.id &&
        navigation.isFocused?.() !== false &&
        AppState.currentState !== 'background';
      setIsWorking(true);
      setFeedback(undefined);
      (async () => {
        try {
          const result = await signInWithScannedText(value, session.candidates, {
            isCurrent,
            onBeforePull: async (enrollment, checkedAt) => {
              try {
                await markEnrollmentPendingChecked.mutateAsync({id: enrollment.id, checkedAt});
              } catch (storageError) {
                console.warn(
                  '[ScanSignIn] Failed to persist last verification timestamp:',
                  storageError,
                );
              }
            },
          });
          if (!isCurrent()) {
            return;
          }
          switch (result.kind) {
            case 'attempt':
              onAttempt(result.enrollment, {
                ...result.attempt,
                scanConsent: result.enrollment.autoSignInEnabled === true,
                scanProtected:
                  session.protectedOnly || result.enrollment.approvalPolicy === 'required',
              });
              return;
            case 'not_sign_in':
              setFeedback(
                isEnrollmentInvitation(value)
                  ? t('scanSignIn.enrollmentQr')
                  : t('scanSignIn.notSignIn'),
              );
              return;
            case 'invalid_qr':
              setFeedback(t('scanSignIn.invalidQr'));
              return;
            case 'no_enrollment':
              setFeedback(scoped ? t('scanSignIn.wrongAccount') : t('scanSignIn.noEnrollment'));
              return;
            case 'no_match':
              setFeedback(t('scanSignIn.noMatch'));
              return;
            case 'fail_closed':
              setFeedback(
                result.reason === 'missing_integration_public_key'
                  ? t('pendingAuth.missingPendingPublicKey')
                  : result.reason === 'malformed_pending_response'
                    ? t('pendingAuth.malformedPendingResponse')
                    : t('pendingAuth.invalidPendingSignature'),
              );
              return;
          }
        } catch (error) {
          if (!isCurrent()) {
            return;
          }
          const outdatedSide = outdatedSideFromError(error);
          if (outdatedSide) {
            setFeedback(t(`protocol.${outdatedSide}`));
          } else if (isAuthAttemptBindingFailed(error)) {
            setFeedback(t('enrollmentDetail.noLongerActiveTitle'));
          } else {
            const fallback =
              error instanceof Error
                ? t('pendingAuth.requestFailed')
                : t('pendingAuth.unexpectedError');
            setFeedback(userFacingAuthApiError(error, fallback));
          }
        } finally {
          if (isCurrent()) {
            setIsWorking(false);
          }
        }
      })();
    },
    [navigation, scoped, session, markEnrollmentPendingChecked, onAttempt, t],
  );

  return {
    scannerVisible: session != null,
    mode: session?.mode ?? mode,
    sessionId: session?.id,
    deviceConfirmation: protectedMode,
    handleAmbiguous,
    openScanner,
    closeScanner,
    handleScanned,
    isWorking,
    feedback,
    clearFeedback,
    debugPasteAvailable,
  };
}
