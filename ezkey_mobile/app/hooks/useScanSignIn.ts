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

import {useCallback, useRef, useState} from 'react';
import {useTranslation} from 'react-i18next';
import {useCameraPermission} from 'react-native-vision-camera';
import {readIsDebugBuild} from '../config/buildFlavor';
import {env} from '../config/env';
import {isAuthAttemptBindingFailed, userFacingAuthApiError} from '../services/api/authApiProblem';
import {signInWithScannedText} from '../services/pendingAuth/scanSignIn';
import type {PendingAttempt} from '../services/pendingAuth/types';
import type {StoredEnrollment} from '../services/storage/enrollmentStorage';
import {isControlledEnrollmentBypassAvailable} from '../utils/controlledEnrollmentBypass';
import {parseQrPayload} from '../utils/qrPayload';
import {useEnrollments, useMarkEnrollmentPendingChecked} from './useEnrollments';

/**
 * State and actions for one scan-to-sign-in entry point.
 *
 * @since 2026
 */
export type ScanSignInState = {
  scannerVisible: boolean;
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
): ScanSignInState {
  const {t} = useTranslation();
  const {data} = useEnrollments();
  const markEnrollmentPendingChecked = useMarkEnrollmentPendingChecked();
  const {hasPermission, requestPermission} = useCameraPermission();
  const [scannerVisible, setScannerVisible] = useState(false);
  const [isWorking, setIsWorking] = useState(false);
  // Synchronous guard: one scan at a time, even if the camera reports twice before a render.
  const workingRef = useRef(false);
  const [feedback, setFeedback] = useState<string | undefined>();

  const debugPasteAvailable = isControlledEnrollmentBypassAvailable({
    enrollmentSeedBypassEnabled: env.enrollmentSeedBypassEnabled,
    enrollmentSeedBypassAck: env.enrollmentSeedBypassAck,
    isDebugBuild: readIsDebugBuild(),
  });

  const openScanner = useCallback(async () => {
    setFeedback(undefined);
    const granted = hasPermission || (await requestPermission());
    if (!granted && !debugPasteAvailable) {
      setFeedback(t('scanSignIn.cameraRequired'));
      return;
    }
    setScannerVisible(true);
  }, [debugPasteAvailable, hasPermission, requestPermission, t]);

  const closeScanner = useCallback(() => setScannerVisible(false), []);
  const clearFeedback = useCallback(() => setFeedback(undefined), []);

  const handleScanned = useCallback(
    (value: string) => {
      setScannerVisible(false);
      if (workingRef.current) {
        return;
      }
      workingRef.current = true;
      setIsWorking(true);
      setFeedback(undefined);
      (async () => {
        try {
          const result = await signInWithScannedText(value, data?.enrollments ?? [], {
            onBeforePull: async (enrollment, checkedAt) => {
              try {
                await markEnrollmentPendingChecked.mutateAsync({id: enrollment.id, checkedAt});
              } catch (storageError) {
                console.warn('[ScanSignIn] Failed to persist last verification timestamp:', storageError);
              }
            },
          });
          switch (result.kind) {
            case 'attempt':
              onAttempt(result.enrollment, result.attempt);
              return;
            case 'not_sign_in':
              setFeedback(
                isEnrollmentInvitation(value) ? t('scanSignIn.enrollmentQr') : t('scanSignIn.notSignIn'),
              );
              return;
            case 'invalid_qr':
              setFeedback(t('scanSignIn.invalidQr'));
              return;
            case 'no_enrollment':
              setFeedback(t('scanSignIn.noEnrollment'));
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
          if (isAuthAttemptBindingFailed(error)) {
            setFeedback(t('enrollmentDetail.noLongerActiveTitle'));
          } else {
            const fallback =
              error instanceof Error ? t('pendingAuth.requestFailed') : t('pendingAuth.unexpectedError');
            setFeedback(userFacingAuthApiError(error, fallback));
          }
        } finally {
          workingRef.current = false;
          setIsWorking(false);
        }
      })();
    },
    [data?.enrollments, markEnrollmentPendingChecked, onAttempt, t],
  );

  return {
    scannerVisible,
    openScanner,
    closeScanner,
    handleScanned,
    isWorking,
    feedback,
    clearFeedback,
    debugPasteAvailable,
  };
}
