/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Hook: usePendingAuth
 * Description: Encapsulates all business logic for the pending authentication screen
 *              (load, verify, approve/deny). Exposes only the state and callbacks needed by the
 *              screen to render and react to user input.
 * Security Context: Drives the polling model, proof token usage, Ed25519 signature verification,
 *                   and read-once semantics described in docs/features/AUTH_SECURITY.md and
 *                   docs/CRYPTO.md. All cryptographic operations are executed here and results
 *                   are surfaced as plain state values to the screen.
 * @since 2025
 */

import {useCallback, useEffect, useRef, useState} from 'react';
import {AppState, Keyboard} from 'react-native';
import {useTranslation} from 'react-i18next';
import {useEnrollmentById, useSetEnrollmentAutoSignIn} from './useEnrollments';
import {
  INTEGRATION_SIGNING_UNAVAILABLE_TYPE,
  outdatedSideFromError,
  parseAuthApiProblemDetail,
  resolveAuthApiUserFacingOutcome,
  type AuthApiUserFacingOutcome,
} from '../services/api/authApiProblem';
import {authAttemptsApi} from '../services/api/authAttempts';
import {
  buildAutoRespondPayload,
  buildRespondPayload,
  buildRespondResultPayload,
} from '../services/crypto/authAttemptPayload';
import {cryptoService} from '../services/crypto';
import {requiresProtectedApproval} from '../services/security/approvalRequirement';
import {canAutoAccept, PendingAttempt} from '../services/pendingAuth/types';
import {securityPreferenceStorage} from '../services/storage/securityPreferenceStorage';
import {enrollmentStorage, type StoredEnrollment} from '../services/storage/enrollmentStorage';
import {useEnrollmentStore} from '../state/enrollmentStore';
import {env} from '../config/env';
import {
  buildEnrollmentIdentityDisplay,
  buildPendingRequestTitles,
  identityDisplayCopy,
  resolveEnrollmentPurpose,
} from '../utils/enrollmentDisplay';

// ---------------------------------------------------------------------------
// Constants
// ---------------------------------------------------------------------------

/**
 * Optional respond-path tracing for device / Maestro timing (guarded by {@link env.pendingAuthFlowTrace}).
 * Never logs challenge digits, proof tokens, or signatures — only step names, ids, lengths, and outcomes.
 * <p><b>Hypothesis-validation strip:</b> delete this function and every {@code tracePendingAuthRespond} call
 * in {@code handleRespond} and {@code PendingAuthScreen} respond buttons when pilot logging is no longer needed
 * (also remove {@code env.pendingAuthFlowTrace}).
 *
 * @param step stable machine-readable step id
 * @param detail optional small JSON-serializable fields
 */
export function tracePendingAuthRespond(
  step: string,
  detail?: Readonly<Record<string, string | number | boolean | undefined>>,
): void {
  if (!env.pendingAuthFlowTrace) {
    return;
  }
  const suffix = detail && Object.keys(detail).length > 0 ? ` ${JSON.stringify(detail)}` : '';
  console.log(`[PendingAuthRespond] ${new Date().toISOString()} ${step}${suffix}`);
}

// ---------------------------------------------------------------------------
// Types
// ---------------------------------------------------------------------------

/**
 * Navigation callbacks required by the hook, passed from the screen to keep
 * the hook navigation-agnostic.
 *
 * @since 2025
 */
type PendingAuthNav = {
  /** Returns true if the navigation stack can go back. */
  canGoBack: () => boolean;
  isFocused?: () => boolean;
  /** Pops the current screen off the stack. */
  goBack: () => void;
  /** Navigates to the EnrollmentDetail screen for the current enrollment. */
  navigateToEnrollmentDetail: () => void;
};

/**
 * All state and callbacks exposed by {@link usePendingAuth}.
 *
 * @since 2025
 */
export type PendingAuthState = {
  enrollment: StoredEnrollment | undefined;
  isEnrollmentLoading: boolean;
  attempt: PendingAttempt | undefined;
  globalError: string | undefined;
  /**
   * When false with {@link globalError}, the request is no longer actionable (e.g. 409 state
   * conflict after a lost response) — UI must show Back only, not Try again (#833 Patrick).
   */
  globalErrorRetryable: boolean;
  /**
   * Inline "not sent" note on the card after the person cancelled the protected confirmation
   * (#1927). Not an error: the attempt is still valid and the card stays on screen.
   */
  cancelNotice: string | undefined;
  isProcessing: boolean;
  /** Primary card title: enrollment name, else integration. */
  primaryTitle: string | undefined;
  /** Secondary: distinct purpose. */
  secondaryTitle: string | undefined;
  /** Localized Role for admin MFA; hidden for regular enrollments. */
  roleLabel: string | undefined;
  handleRespond: (accepted: boolean) => Promise<void>;
  /**
   * True while the automatic branch runs (#1892): the screen shows "Signing in" instead of the card.
   * It becomes false, and the card shows, when the protected prompt is cancelled or the branch fails.
   */
  isAutoSigningIn: boolean;
  /** True after a signed APPROVED result from the Auth API. Session issuance belongs to the service. */
  autoSignInCompleted: boolean;
  autoSignInUncertain: boolean;
  autoSignInSaving: boolean;
  /** Service name shown on the automatic approval result screen. */
  autoSignInTarget: string | undefined;
  /** Result-screen bound (R5): turns automatic sign-in off for this enrollment. */
  turnOffAutoSignIn: () => Promise<void>;
  autoSignInTurnedOff: boolean;
  autoSignInTurnOffFailed: boolean;
  /** Leaves the result screen. */
  finishAutoSignIn: () => void;
  /**
   * True after a respond decision was accepted by the Auth API for the *current*
   * {@link attempt} id (approve, deny, or non-retryable 409 state conflict).
   * Keyed to authAttemptId so Try again on a new attempt is not locked (#833 Patrick).
   */
  hasSubmittedServerDecision: () => boolean;
  /**
   * True while {@link handleRespond} is in flight (set synchronously before any await).
   * Used so leave-as-deny cannot race an in-flight approve (#833 m2).
   */
  isRespondInFlight: () => boolean;
  /** True only while the automatic respond runs (#1892); the screen holds a leave meanwhile. */
  isAutoInFlight: () => boolean;
  /**
   * Clears a retryable global error while keeping the loaded {@link attempt} (e.g. after 503
   * respond). Avoids Try again → pending re-claim landing on empty while the attempt is still READ.
   */
  dismissRetryableErrorKeepAttempt: () => void;
};

// ---------------------------------------------------------------------------
// Hook
// ---------------------------------------------------------------------------

/**
 * Manages all business logic for the pending authentication screen.
 *
 * Handles the approve/deny respond flow for the attempt the typed code selected (sign, submit,
 * verify respond result), error surfacing and auto-navigation on completion. The attempt is
 * claimed by Enrollment Detail before this screen opens; the code stays in the attempt.
 *
 * @param enrollmentId  Identifier of the enrollment being checked.
 * @param initialAttempt Attempt claimed with the typed code, passed via navigation params.
 * @param nav Navigation callbacks from the host screen.
 * @returns All state and action callbacks needed by {@link PendingAuthScreen}.
 * @since 2025
 */
export function usePendingAuth(
  enrollmentId: string,
  initialAttempt: PendingAttempt,
  nav: PendingAuthNav,
): PendingAuthState {
  const {t} = useTranslation();
  const {data: enrollment, isLoading: isEnrollmentLoading} = useEnrollmentById(enrollmentId);
  const setRecentAuthResult = useEnrollmentStore(store => store.setRecentAuthResult);
  const setEnrollmentAutoSignIn = useSetEnrollmentAutoSignIn();

  /** False after unmount — skip setState and a second goBack if leave raced an in-flight respond. */
  const isMountedRef = useRef(true);

  const attempt: PendingAttempt | undefined = initialAttempt;
  const [globalError, setGlobalError] = useState<string | undefined>();
  const [globalErrorRetryable, setGlobalErrorRetryable] = useState(true);
  const [cancelNotice, setCancelNotice] = useState<string | undefined>();
  const [isProcessing, setIsProcessing] = useState(false);
  // Automatic branch (#1892): fallback to the card, completion (result screen), turn-off bound.
  const [autoFallback, setAutoFallback] = useState(false);
  const [autoSignInCompleted, setAutoSignInCompleted] = useState(false);
  const [autoSignInUncertain, setAutoSignInUncertain] = useState(false);
  const [autoSignInSaving, setAutoSignInSaving] = useState(false);
  const [autoSignInTurnedOff, setAutoSignInTurnedOff] = useState(false);
  const [autoSignInTurnOffFailed, setAutoSignInTurnOffFailed] = useState(false);
  const autoStartedRef = useRef(false);

  useEffect(() => {
    isMountedRef.current = true;
    return () => {
      isMountedRef.current = false;
    };
  }, []);

  // -------------------------------------------------------------------------
  // Error extraction
  // -------------------------------------------------------------------------

  const extractErrorOutcome = useCallback(
    (error: unknown): AuthApiUserFacingOutcome => {
      const nativeCode =
        typeof error === 'object' &&
        error != null &&
        'code' in error &&
        typeof error.code === 'string'
          ? error.code
          : undefined;
      if (nativeCode === 'EZK_AUTH_CANCELLED') {
        return {message: t('pendingAuth.localAuthCancelled'), retryable: true};
      }
      if (nativeCode === 'EZK_AUTH_UNAVAILABLE') {
        return {message: t('pendingAuth.localAuthUnavailable'), retryable: true};
      }
      // Reserved: no native layer emits EZK_KEY_INVALIDATED yet (MQ-02, MOB-001 Track B).
      if (nativeCode === 'EZK_KEY_INVALIDATED') {
        return {message: t('pendingAuth.localAuthReenroll'), retryable: true};
      }
      const outdatedSide = outdatedSideFromError(error);
      if (outdatedSide) {
        // Trying again cannot help: one side must be updated first (#2036).
        return {message: t(`protocol.${outdatedSide}`), retryable: false};
      }
      const fallback =
        error instanceof Error ? t('pendingAuth.requestFailed') : t('pendingAuth.unexpectedError');
      return resolveAuthApiUserFacingOutcome(error, {
        fallback,
        stateConflict: t('pendingAuth.requestNoLongerActive'),
        attemptExpired: t('pendingAuth.requestExpired'),
        integrationSigningUnavailable: t('pendingAuth.integrationSigningUnavailable'),
      });
    },
    [t],
  );

  /**
   * True when Auth API reported missing integration signing key (HTTP 503; transaction rolled
   * back). Matches catalog {@code type} and/or HTTP status 503 (body may omit type).
   */
  const isIntegrationSigningUnavailable = useCallback((error: unknown): boolean => {
    if (error == null || typeof error !== 'object' || !('response' in error)) {
      return false;
    }
    const response = (error as {response?: {status?: number; data?: unknown}}).response;
    if (response?.status === 503) {
      return true;
    }
    const problem = parseAuthApiProblemDetail(response?.data);
    return problem?.type?.trim() === INTEGRATION_SIGNING_UNAVAILABLE_TYPE;
  }, []);

  /** True when the error has no HTTP response body (timeout / transport cut). */
  const isTransportWithoutHttpResponse = useCallback((error: unknown): boolean => {
    if (error == null || typeof error !== 'object') {
      return true;
    }
    if (!('response' in error)) {
      return true;
    }
    return (error as {response?: unknown}).response == null;
  }, []);

  const dismissRetryableErrorKeepAttempt = useCallback(() => {
    setGlobalError(undefined);
    setGlobalErrorRetryable(true);
  }, []);

  // -------------------------------------------------------------------------
  // Navigation helpers (internal)
  // -------------------------------------------------------------------------

  const handleReturnToEnrollmentDetail = useCallback(() => {
    // Leave during in-flight respond already popped this screen — do not goBack again (#833 Patrick).
    if (!isMountedRef.current) {
      return;
    }
    if (nav.canGoBack()) {
      nav.goBack();
      return;
    }
    nav.navigateToEnrollmentDetail();
  }, [nav]);

  // -------------------------------------------------------------------------
  // Respond (approve / deny)
  // -------------------------------------------------------------------------

  /**
   * Auth attempt id for which the Auth API already accepted a decision (or reported a
   * non-retryable state conflict). Compared to the current attempt so Try again on a new
   * attempt is not permanently locked (#833 Patrick).
   */
  const serverDecisionAttemptIdRef = useRef<string | undefined>(undefined);
  /** Sync guard: set before any await so leave-as-deny cannot race an in-flight approve (#833 m2). */
  const respondInFlightRef = useRef(false);

  const hasSubmittedServerDecision = useCallback(() => {
    return (
      attempt != null && serverDecisionAttemptIdRef.current === attempt.authAttemptId
    );
  }, [attempt]);

  const isRespondInFlight = useCallback(() => respondInFlightRef.current, []);
  /**
   * Sync guard for the automatic branch (#1892): true only while its respond runs. Cleared on every
   * exit before any navigation, so the screen holds a leave during the branch and never after it.
   */
  const autoInFlightRef = useRef(false);
  const isAutoInFlight = useCallback(() => autoInFlightRef.current, []);

  const handleRespond = useCallback(
    async (accepted: boolean, mode: 'explicit' | 'auto' = 'explicit') => {
      // Only an approval has an automatic form; never auto-deny (§18).
      const isActive = () =>
        isMountedRef.current && nav.isFocused?.() !== false && AppState.currentState !== 'background';
      const automatic = mode === 'auto' && accepted;
      if (
        !enrollment ||
        !attempt ||
        serverDecisionAttemptIdRef.current === attempt.authAttemptId ||
        respondInFlightRef.current
      ) {
        tracePendingAuthRespond('handleRespond_skipped_preconditions', {
          accepted,
          hasEnrollment: Boolean(enrollment),
          hasAttempt: Boolean(attempt),
          alreadySubmitted:
            attempt != null &&
            serverDecisionAttemptIdRef.current === attempt.authAttemptId,
          respondInFlight: respondInFlightRef.current,
        });
        return;
      }
      // Synchronous before any await — leave/beforeRemove must see this immediately.
      respondInFlightRef.current = true;
      autoInFlightRef.current = automatic;
      let autoSignedIn = false;
      setIsProcessing(true);
      setGlobalError(undefined);
      setGlobalErrorRetryable(true);
      setCancelNotice(undefined);
      Keyboard.dismiss();
      const respondAttemptId = attempt.authAttemptId;
      /** Set true immediately before the Auth HTTP call — drives Q10 UncertainDecision (#833 / #844). */
      let respondHttpStarted = false;
      tracePendingAuthRespond('handleRespond_try_begin', {
        accepted,
        authAttemptId: respondAttemptId,
      });
      try {
        const enrollmentKeyId = enrollment.id.toString();
        await cryptoService.requireEnrollmentKeyPair(enrollmentKeyId);
        const securityPreference = await securityPreferenceStorage.getSecurityLevel();
        const latest = automatic ? await enrollmentStorage.getEnrollmentById(enrollment.id) : enrollment;
        if (!latest || (automatic && (!isActive() || !canAutoAccept(attempt, latest)))) {
          setAutoFallback(true);
          return;
        }
        const shouldProtectRespond = attempt.scanProtected === true || requiresProtectedApproval({
          enrollmentApprovalPolicy: latest.approvalPolicy,
          securityPreference,
        });
        tracePendingAuthRespond('handleRespond_after_prefs', {
          protectedSigning: shouldProtectRespond,
        });
        // Rule 1/2: the automatic form is its own signed string, never the explicit one with a flag.
        const respondPayload = automatic
          ? buildAutoRespondPayload(attempt.authAttemptProofToken)
          : buildRespondPayload(attempt.authAttemptProofToken, accepted);
        const proofTokenSigned = await cryptoService.signForRespond(
          enrollmentKeyId,
          respondPayload,
          shouldProtectRespond,
        );
        tracePendingAuthRespond('handleRespond_after_device_sign', {
          signedPayloadChars: proofTokenSigned.length,
        });
        if (automatic && !isActive()) {
          return;
        }
        respondHttpStarted = true;
        const response = await authAttemptsApi.respond(
          {
            authAttemptId: attempt.authAttemptId,
            authAttemptAccepted: accepted,
            authAttemptProofTokenSignedByDevice: proofTokenSigned,
            // The code selected this attempt and goes with an approval; a denial sends none (#1466)
            authAttemptChallengeResponse: accepted ? attempt.challengeCode : undefined,
            ...(automatic ? {authAttemptAutoAccepted: true as const} : {}),
          },
          enrollment.installation?.authUrl,
        );
        // HTTP OK != decision committed / verified. Lock this attempt id so Approve/Deny
        // cannot fire again; unsigned or badly signed 200 → Back-only Q9 resultNotConfirmed
        // (server may already have recorded the decision) (#844 Patrick / #834 Q9).
        serverDecisionAttemptIdRef.current = respondAttemptId;

        const integrationPublicKey = enrollment.integrationPublicKey;
        if (!integrationPublicKey) {
          tracePendingAuthRespond('handleRespond_abort_missing_integration_public_key', {});
          if (isMountedRef.current) {
            // Back-only — no enrollment/key wipe, no auto deny/approve (#844).
            setAutoSignInUncertain(automatic);
            setGlobalError(t('pendingAuth.resultNotConfirmed'));
            setGlobalErrorRetryable(false);
          }
          return;
        }
        const respondSig =
          response.authAttemptProofTokenResultSignedByIntegration?.trim() ?? '';
        if (!respondSig) {
          tracePendingAuthRespond('handleRespond_abort_missing_respond_signature', {
            authAttemptId: response.authAttemptId,
          });
          if (isMountedRef.current) {
            setAutoSignInUncertain(automatic);
            setGlobalError(t('pendingAuth.resultNotConfirmed'));
            setGlobalErrorRetryable(false);
          }
          return;
        }
        const respondResultPayload = buildRespondResultPayload(
          attempt.authAttemptProofToken,
          response.authAttemptId,
          response.authAttemptResult,
          response.authAttemptMessage,
        );
        const respondSignatureValid = await cryptoService.verify(
          respondResultPayload,
          respondSig,
          integrationPublicKey,
        );
        if (!respondSignatureValid) {
          tracePendingAuthRespond('handleRespond_abort_invalid_respond_signature', {
            authAttemptId: response.authAttemptId,
          });
          if (isMountedRef.current) {
            setAutoSignInUncertain(automatic);
            setGlobalError(t('pendingAuth.resultNotConfirmed'));
            setGlobalErrorRetryable(false);
          }
          return;
        }

        const outcome = response.authAttemptResult;
        const title = enrollment.integrationName;
        const status =
          outcome === 'APPROVED' ? 'approved' : outcome === 'DENIED' ? 'rejected' : 'failed';

        tracePendingAuthRespond('handleRespond_http_verified', {
          authAttemptId: response.authAttemptId,
          outcome,
        });
        // Zustand store — safe after unmount so Detail can still show the result.
        setRecentAuthResult(enrollment.id, {
          status,
          title,
          completedAt: new Date().toISOString(),
          ...(automatic && status === 'approved' ? {automatic: true} : {}),
        });
        if (automatic && status === 'approved') {
          // R5 bound: every automatic sign-in is shown at once, with the button to turn it off.
          tracePendingAuthRespond('handleRespond_auto_signed_in', {authAttemptId: response.authAttemptId});
          autoSignedIn = true;
          autoInFlightRef.current = false;
          if (isMountedRef.current) {
            setAutoSignInCompleted(true);
          }
          return;
        }
        tracePendingAuthRespond('handleRespond_navigate_back', {recentAuthStatus: status});
        // Release the automatic hold before leaving: a signed FAILED (kill switch) must go back.
        autoInFlightRef.current = false;
        handleReturnToEnrollmentDetail();
      } catch (error) {
        if (automatic) {
          // Whatever happened, the automatic branch is over: the card (or the error) takes over.
          setAutoFallback(true);
          const nativeCode =
            typeof error === 'object' && error != null && 'code' in error ? error.code : undefined;
          if (nativeCode === 'EZK_AUTH_CANCELLED' && !respondHttpStarted) {
            // Rule 6: cancelling the protected prompt shows the card, with nothing sent.
            tracePendingAuthRespond('handleRespond_auto_prompt_cancelled', {});
            return;
          }
        }
        if (
          !automatic &&
          !respondHttpStarted &&
          typeof error === 'object' &&
          error != null &&
          'code' in error &&
          error.code === 'EZK_AUTH_CANCELLED'
        ) {
          // #1927: cancelling the protected prompt keeps the card; nothing was sent, no new pull.
          tracePendingAuthRespond('handleRespond_prompt_cancelled', {});
          if (isMountedRef.current) {
            setCancelNotice(t('pendingAuth.localAuthCancelled'));
          }
          return;
        }
        const errorOutcome = extractErrorOutcome(error);
        const signingUnavailable = isIntegrationSigningUnavailable(error);
        tracePendingAuthRespond('handleRespond_catch', {
          message:
            errorOutcome.message.length > 240
              ? `${errorOutcome.message.slice(0, 240)}...`
              : errorOutcome.message,
          retryable: errorOutcome.retryable,
          respondHttpStarted,
          signingUnavailable,
        });
        // 503: transaction rolled back — retryable, no decision lock (#844 / critique B).
        if (signingUnavailable) {
          if (isMountedRef.current) {
            setGlobalError(errorOutcome.message);
            setGlobalErrorRetryable(true);
          }
          return;
        }
        // 409 / other non-retryable catalog: lock + Back only (#833 Patrick, #834 Q8).
        if (!errorOutcome.retryable) {
          serverDecisionAttemptIdRef.current = respondAttemptId;
          if (isMountedRef.current) {
            setGlobalError(errorOutcome.message);
            setGlobalErrorRetryable(false);
          }
          return;
        }
        // After HTTP respond was attempted with no response (timeout / transport cut) →
        // UncertainDecision (Q10). Do not treat HTTP 400/429 bodies as uncertain — those keep
        // catalog retryability. Lock blocks leave-as-deny / second decision (#833/#844).
        if (respondHttpStarted && isTransportWithoutHttpResponse(error)) {
          serverDecisionAttemptIdRef.current = respondAttemptId;
          if (isMountedRef.current) {
            setAutoSignInUncertain(automatic);
            setGlobalError(t('pendingAuth.uncertainDecision'));
            setGlobalErrorRetryable(false);
          }
          return;
        }
        // Pre-send failure, or post-send HTTP 400/429 with a body — catalog outcome as-is.
        if (isMountedRef.current) {
          setGlobalError(errorOutcome.message);
          setGlobalErrorRetryable(errorOutcome.retryable);
        }
      } finally {
        respondInFlightRef.current = false;
        autoInFlightRef.current = false;
        if (automatic && !autoSignedIn && isMountedRef.current) {
          // Any other end of the automatic branch: the spinner gives way to the error or the card.
          setAutoFallback(true);
        }
        if (isMountedRef.current) {
          setIsProcessing(false);
        }
        tracePendingAuthRespond('handleRespond_finally');
      }
    },
    [
      attempt,
      enrollment,
      nav,
      extractErrorOutcome,
      handleReturnToEnrollmentDetail,
      isIntegrationSigningUnavailable,
      isTransportWithoutHttpResponse,
      setRecentAuthResult,
      t,
    ],
  );

  // -------------------------------------------------------------------------
  // Automatic branch (#1892)
  // -------------------------------------------------------------------------

  // Phone-side conditions: signed eligible=true on a scanned pull, the person's opt-in, and never an
  // administrator enrollment. The server already refused eligibility for the system integration (L4).
  const wantsAuto =
    attempt != null && enrollment != null && !autoFallback && canAutoAccept(attempt, enrollment);

  useEffect(() => {
    if (!wantsAuto || autoStartedRef.current) {
      return;
    }
    autoStartedRef.current = true;
    tracePendingAuthRespond('handleRespond_auto_start', {});
    handleRespond(true, 'auto');
  }, [handleRespond, wantsAuto]);

  const turnOffAutoSignIn = useCallback(async () => {
    if (!enrollment) {
      return;
    }
    setAutoSignInSaving(true);
    setAutoSignInTurnOffFailed(false);
    try {
      await setEnrollmentAutoSignIn.mutateAsync({id: enrollment.id, enabled: false});
      if (isMountedRef.current) {
        setAutoSignInTurnedOff(true);
      }
    } catch (error) {
      console.warn('[PendingAuth] Failed to turn off automatic sign-in:', error);
      if (isMountedRef.current) {
        setAutoSignInTurnOffFailed(true);
      }
    } finally {
      if (isMountedRef.current) setAutoSignInSaving(false);
    }
  }, [enrollment, setEnrollmentAutoSignIn]);

  const finishAutoSignIn = useCallback(() => {
    handleReturnToEnrollmentDetail();
  }, [handleReturnToEnrollmentDetail]);

  // -------------------------------------------------------------------------
  // Derived state
  // -------------------------------------------------------------------------

  const copy = identityDisplayCopy(t);
  const identity = enrollment
    ? buildEnrollmentIdentityDisplay(
        enrollment,
        t('enrollmentDetail.installationFallback'),
        copy,
      )
    : undefined;
  const pendingTitles = buildPendingRequestTitles({
    enrollmentName: enrollment?.enrollmentName,
    purposeLabel:
      resolveEnrollmentPurpose(enrollment ?? {}, copy) ??
      attempt?.integrationName ??
      enrollment?.integrationName,
    installationName: enrollment?.installation?.name,
  });
  const primaryTitle = pendingTitles.primaryTitle;
  const secondaryTitle = pendingTitles.secondaryTitle;
  const roleLabel = identity?.roleLabel;

  return {
    enrollment,
    isEnrollmentLoading,
    attempt,
    globalError,
    globalErrorRetryable,
    cancelNotice,
    isProcessing,
    primaryTitle,
    secondaryTitle,
    roleLabel,
    handleRespond,
    isAutoSigningIn: wantsAuto && !autoSignInCompleted,
    autoSignInCompleted,
    autoSignInUncertain,
    autoSignInSaving,
    autoSignInTarget: [enrollment?.enrollmentName, enrollment?.integrationName ?? attempt?.integrationName]
      .filter(Boolean).join(' · '),
    turnOffAutoSignIn,
    autoSignInTurnedOff,
    autoSignInTurnOffFailed,
    finishAutoSignIn,
    hasSubmittedServerDecision,
    isRespondInFlight,
    isAutoInFlight,
    dismissRetryableErrorKeepAttempt,
  };
}
