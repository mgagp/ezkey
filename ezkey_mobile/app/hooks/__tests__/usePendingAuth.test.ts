/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Module: usePendingAuth hook tests
 * Description: Unit tests covering pending-auth business logic: loading attempts,
 *              Ed25519 signature verification, approve/deny respond flow, and error states.
 * @since 2025
 */

jest.mock('../useEnrollments', () => ({
  useEnrollmentById: jest.fn(),
  useMarkEnrollmentPendingChecked: jest.fn(),
  useSetEnrollmentAutoSignIn: jest.fn(),
}));

jest.mock('../../services/api/authAttempts', () => ({
  authAttemptsApi: {
    pending: jest.fn(),
    respond: jest.fn(),
  },
}));

jest.mock('../../services/crypto', () => ({
  cryptoService: {
    requireEnrollmentKeyPair: jest.fn(),
    ensureEnrollmentKeyPair: jest.fn(),
    sign: jest.fn(),
    signForRespond: jest.fn(),
    verify: jest.fn(),
    deleteEnrollmentKeyPair: jest.fn(),
  },
}));

jest.mock('../../services/crypto/authAttemptPayload', () => ({
  buildAutoRespondPayload: jest.fn(),
  buildPendingPayload: jest.fn(),
  buildRespondPayload: jest.fn(),
  buildRespondResultPayload: jest.fn(),
}));

jest.mock('../../services/security/approvalRequirement', () => ({
  requiresProtectedApproval: jest.fn(),
}));

jest.mock('../../services/storage/securityPreferenceStorage', () => ({
  securityPreferenceStorage: {
    getSecurityLevel: jest.fn(),
  },
}));

jest.mock('../../utils/generateProofToken', () => ({
  generateProofToken: jest.fn(),
}));

jest.mock('../../utils/sha256HexUtf8', () => ({
  sha256HexUtf8: jest.fn(),
}));

jest.mock('../../state/enrollmentStore', () => ({
  useEnrollmentStore: jest.fn(),
}));

import React from 'react';
import {act, create} from 'react-test-renderer';
import {
  useEnrollmentById,
  useMarkEnrollmentPendingChecked,
  useSetEnrollmentAutoSignIn,
} from '../useEnrollments';
import {authAttemptsApi} from '../../services/api/authAttempts';
import {cryptoService} from '../../services/crypto';
import {
  buildAutoRespondPayload,
  buildPendingPayload,
  buildRespondPayload,
  buildRespondResultPayload,
} from '../../services/crypto/authAttemptPayload';
import {requiresProtectedApproval} from '../../services/security/approvalRequirement';
import {securityPreferenceStorage} from '../../services/storage/securityPreferenceStorage';
import {generateProofToken} from '../../utils/generateProofToken';
import {sha256HexUtf8} from '../../utils/sha256HexUtf8';
import {useEnrollmentStore} from '../../state/enrollmentStore';
import {usePendingAuth} from '../usePendingAuth';
import type {PendingAuthState} from '../usePendingAuth';
import type {PendingAttempt} from '../../services/pendingAuth/types';
import {enrollmentStorage, type StoredEnrollment} from '../../services/storage/enrollmentStorage';

const mockUseEnrollmentById = jest.mocked(useEnrollmentById);
const mockUseMarkEnrollmentPendingChecked = jest.mocked(useMarkEnrollmentPendingChecked);
const mockAuthAttemptsApi = jest.mocked(authAttemptsApi);
const mockCryptoService = jest.mocked(cryptoService);
const mockBuildPendingPayload = jest.mocked(buildPendingPayload);
const mockBuildRespondPayload = jest.mocked(buildRespondPayload);
const mockBuildRespondResultPayload = jest.mocked(buildRespondResultPayload);
const mockRequiresProtectedApproval = jest.mocked(requiresProtectedApproval);
const mockSecurityPreferenceStorage = jest.mocked(securityPreferenceStorage);
const mockGenerateProofToken = jest.mocked(generateProofToken);
const mockSha256HexUtf8 = jest.mocked(sha256HexUtf8);
const mockUseEnrollmentStore = jest.mocked(useEnrollmentStore);
const mockUseSetEnrollmentAutoSignIn = jest.mocked(useSetEnrollmentAutoSignIn);
const mockBuildAutoRespondPayload = jest.mocked(buildAutoRespondPayload);
const mockSetAutoSignIn = jest.fn().mockResolvedValue(undefined);

// ---------------------------------------------------------------------------
// Fixtures
// ---------------------------------------------------------------------------

const sampleEnrollment: StoredEnrollment = {
  id: 'enr-1',
  integrationId: 'int-1',
  integrationName: 'Acme',
  tenantName: 'ACME Corp',
  enrollmentName: 'Marie Dupont',
  createdAt: '2026-01-01T00:00:00.000Z',
  lastActivityAt: '2026-01-01T00:00:00.000Z',
  enrollmentProofToken: 'enrollment-token',
  integrationPublicKey: 'integration-pubkey',
  installation: {
    id: 'https://auth.example.com',
    authUrl: 'https://auth.example.com',
    host: 'auth.example.com',
    name: 'Acme EU',
    lastRefreshedAt: '2026-05-08T00:00:00.000Z',
  },
};

const sampleAttempt: PendingAttempt = {
  authAttemptId: 'attempt-1',
  authAttemptProofToken: 'attempt-token',
  authAttemptProofTokenSignedByIntegration: 'attempt-sig',
  challengeCode: 42,
  integrationName: 'Acme',
  tenantName: 'ACME Corp',
  createdAt: '2026-05-08T10:00:00.000Z',
};

const defaultNav = {
  canGoBack: jest.fn().mockReturnValue(true),
  goBack: jest.fn(),
  navigateToEnrollmentDetail: jest.fn(),
};

const mockMarkPendingChecked = jest.fn().mockResolvedValue(undefined);
const mockSetRecentAuthResult = jest.fn();

// ---------------------------------------------------------------------------
// Helpers
// ---------------------------------------------------------------------------

type RenderedHook = {
  result: {current: PendingAuthState};
  unmount: () => void;
};

const mountedHooks: Array<() => void> = [];

afterEach(() => {
  while (mountedHooks.length > 0) {
    const unmount = mountedHooks.pop();
    unmount?.();
  }
});

function renderHook(
  enrollmentId = 'enr-1',
  initialAttempt: PendingAttempt = sampleAttempt,
  nav = defaultNav,
): RenderedHook {
  const result = {current: null as unknown as PendingAuthState};

  function Probe() {
    result.current = usePendingAuth(enrollmentId, initialAttempt, nav);
    return null;
  }

  let tree: ReturnType<typeof create> | undefined;
  act(() => {
    tree = create(React.createElement(Probe));
  });

  const unmount = () => {
    act(() => {
      tree?.unmount();
    });
  };
  mountedHooks.push(unmount);

  return {result, unmount};
}

// ---------------------------------------------------------------------------
// Setup
// ---------------------------------------------------------------------------

beforeEach(() => {
  jest.clearAllMocks();

  mockUseEnrollmentById.mockReturnValue({
    data: sampleEnrollment,
    isLoading: false,
  } as unknown as ReturnType<typeof useEnrollmentById>);

  mockUseMarkEnrollmentPendingChecked.mockReturnValue({
    mutateAsync: mockMarkPendingChecked,
  } as unknown as ReturnType<typeof useMarkEnrollmentPendingChecked>);

  mockUseSetEnrollmentAutoSignIn.mockReturnValue({
    mutateAsync: mockSetAutoSignIn,
  } as unknown as ReturnType<typeof useSetEnrollmentAutoSignIn>);
  mockBuildAutoRespondPayload.mockReturnValue('auto-respond-payload');

  mockUseEnrollmentStore.mockImplementation((selector: (store: any) => any) =>
    selector({setRecentAuthResult: mockSetRecentAuthResult}),
  );

  // Default: no pending attempt
  mockAuthAttemptsApi.pending.mockResolvedValue(undefined);
  mockAuthAttemptsApi.respond.mockResolvedValue({
    authAttemptId: 1,
    authAttemptResult: 'APPROVED',
    authAttemptMessage: 'Approved',
    authAttemptProofTokenResultSignedByIntegration: 'respond-result-sig',
  });

  mockCryptoService.requireEnrollmentKeyPair.mockResolvedValue(undefined);
  mockCryptoService.ensureEnrollmentKeyPair.mockResolvedValue(true);
  mockCryptoService.sign.mockResolvedValue('device-sig');
  mockCryptoService.signForRespond.mockResolvedValue('respond-sig');
  mockCryptoService.verify.mockResolvedValue(true);

  mockGenerateProofToken.mockResolvedValue('device-proof-token');
  mockSha256HexUtf8.mockReturnValue('sha256hex');
  mockBuildPendingPayload.mockReturnValue('pending-payload');
  mockBuildRespondPayload.mockReturnValue('respond-payload');
  mockBuildRespondResultPayload.mockReturnValue('respond-result-payload');

  mockRequiresProtectedApproval.mockReturnValue(false);
  mockSecurityPreferenceStorage.getSecurityLevel.mockResolvedValue('standard');

  defaultNav.canGoBack.mockReturnValue(true);
  defaultNav.goBack.mockReset();
  defaultNav.navigateToEnrollmentDetail.mockReset();
});

// ---------------------------------------------------------------------------
// Initial state
// ---------------------------------------------------------------------------

describe('initial state', () => {
  it('exposes the initialAttempt when one is provided', () => {
    // Pass initialAttempt to suppress auto-load
    const {result} = renderHook('enr-1', sampleAttempt);

    expect(result.current.attempt).toEqual(sampleAttempt);
    expect(result.current.globalError).toBeUndefined();
    expect(result.current.isProcessing).toBe(false);
  });
});

describe('handleRespond', () => {
  it('calls the respond API and navigates away on a successful approval', async () => {
    const {result} = renderHook('enr-1', sampleAttempt);

    await act(async () => {
      await result.current.handleRespond(true);
    });

    expect(mockAuthAttemptsApi.respond).toHaveBeenCalledTimes(1);
    const call = mockAuthAttemptsApi.respond.mock.calls[0][0];
    expect(call.authAttemptAccepted).toBe(true);
    expect(mockSetRecentAuthResult).toHaveBeenCalledWith(
      'enr-1',
      expect.objectContaining({status: 'approved'}),
    );
    expect(defaultNav.goBack).toHaveBeenCalledTimes(1);
  });

  it('calls the respond API with accepted=false on denial', async () => {
    mockAuthAttemptsApi.respond.mockResolvedValue({
      authAttemptId: 1,
      authAttemptResult: 'DENIED',
      authAttemptMessage: 'Denied',
      authAttemptProofTokenResultSignedByIntegration: 'respond-result-sig',
    });
    const {result} = renderHook('enr-1', sampleAttempt);

    expect(result.current.hasSubmittedServerDecision()).toBe(false);

    await act(async () => {
      await result.current.handleRespond(false);
    });

    expect(mockAuthAttemptsApi.respond).toHaveBeenCalledTimes(1);
    const call = mockAuthAttemptsApi.respond.mock.calls[0][0];
    expect(call.authAttemptAccepted).toBe(false);
    expect(result.current.hasSubmittedServerDecision()).toBe(true);
    expect(mockSetRecentAuthResult).toHaveBeenCalledWith(
      'enr-1',
      expect.objectContaining({status: 'rejected'}),
    );

    // Second deny (e.g. leave-as-cancel after Deny) must not call Auth API again (#831).
    await act(async () => {
      await result.current.handleRespond(false);
    });
    expect(mockAuthAttemptsApi.respond).toHaveBeenCalledTimes(1);
  });

  it('records a verified FAILED result without the server message (#1685)', async () => {
    const serverMessage = 'The response could not be processed.';
    mockAuthAttemptsApi.respond.mockResolvedValue({
      authAttemptId: 1,
      authAttemptResult: 'FAILED',
      authAttemptMessage: serverMessage,
      authAttemptProofTokenResultSignedByIntegration: 'respond-result-sig',
    });
    const {result} = renderHook('enr-1', sampleAttempt);

    await act(async () => {
      await result.current.handleRespond(true);
    });

    // The signature is still verified over the server message as received.
    expect(mockBuildRespondResultPayload).toHaveBeenCalledWith(
      'attempt-token',
      1,
      'FAILED',
      serverMessage,
    );
    expect(mockSetRecentAuthResult).toHaveBeenCalledWith('enr-1', {
      status: 'failed',
      title: 'Acme',
      completedAt: expect.any(String),
    });
  });

  it('sends the typed code with an approval and none with a denial (#1466, #1651)', async () => {
    const approve = renderHook('enr-1', sampleAttempt);
    await act(async () => {
      await approve.result.current.handleRespond(true);
    });
    expect(mockAuthAttemptsApi.respond.mock.calls[0][0].authAttemptChallengeResponse).toBe(42);
    approve.unmount();

    mockAuthAttemptsApi.respond.mockClear();
    const deny = renderHook('enr-1', sampleAttempt);
    await act(async () => {
      await deny.result.current.handleRespond(false);
    });
    expect(
      mockAuthAttemptsApi.respond.mock.calls[0][0].authAttemptChallengeResponse,
    ).toBeUndefined();
  });

  it('sets globalError when the respond result signature is invalid', async () => {
    mockCryptoService.verify.mockResolvedValue(false);

    const {result} = renderHook('enr-1', sampleAttempt);

    await act(async () => {
      await result.current.handleRespond(true);
    });

    expect(result.current.globalError).toBeDefined();
    expect(mockSetRecentAuthResult).not.toHaveBeenCalled();
  });

  const RESULT_NOT_CONFIRMED_Q9 =
    'The response was sent, but its confirmation could not be verified. Check the sign-in where it was started.';
  const UNCERTAIN_DECISION_Q10 =
    'The result of this request is uncertain. Check the sign-in where it was started. This is not a failure — do not send another decision from this device.';

  it('transport error after respond started → UncertainDecision, lock, no leave-deny (#833 Q10)', async () => {
    mockAuthAttemptsApi.respond.mockRejectedValue(new Error('Network Error'));

    const {result} = renderHook('enr-1', sampleAttempt);

    await act(async () => {
      await result.current.handleRespond(true);
    });

    expect(result.current.globalError).toBe(UNCERTAIN_DECISION_Q10);
    expect(result.current.globalErrorRetryable).toBe(false);
    expect(result.current.hasSubmittedServerDecision()).toBe(true);
    expect(mockSetRecentAuthResult).not.toHaveBeenCalled();

    await act(async () => {
      await result.current.handleRespond(false);
    });
    expect(mockAuthAttemptsApi.respond).toHaveBeenCalledTimes(1);
  });

  it('axios timeout after respond started → UncertainDecision + lock (#833 Q10)', async () => {
    mockAuthAttemptsApi.respond.mockRejectedValue({
      code: 'ECONNABORTED',
      message: 'timeout of 10000ms exceeded',
    });

    const {result} = renderHook('enr-1', sampleAttempt);

    await act(async () => {
      await result.current.handleRespond(true);
    });

    expect(result.current.globalError).toBe(UNCERTAIN_DECISION_Q10);
    expect(result.current.globalErrorRetryable).toBe(false);
    expect(result.current.hasSubmittedServerDecision()).toBe(true);

    await act(async () => {
      await result.current.handleRespond(true);
    });
    expect(mockAuthAttemptsApi.respond).toHaveBeenCalledTimes(1);
  });

  it('503 integration-signing-unavailable stays retryable without decision lock (#844)', async () => {
    mockAuthAttemptsApi.respond.mockRejectedValue({
      response: {
        status: 503,
        data: {
          type: 'https://ezkey.io/problems/auth/integration-signing-unavailable',
          title: 'Service unavailable',
          status: 503,
          detail: 'Authentication signing is temporarily unavailable. Retry later.',
        },
      },
    });

    const {result} = renderHook('enr-1', sampleAttempt);

    await act(async () => {
      await result.current.handleRespond(true);
    });

    expect(result.current.globalError).toBe(
      'Authentication signing is temporarily unavailable. Try again later.',
    );
    expect(result.current.globalErrorRetryable).toBe(true);
    expect(result.current.hasSubmittedServerDecision()).toBe(false);
    expect(result.current.attempt?.authAttemptId).toBe('attempt-1');

    await act(async () => {
      result.current.dismissRetryableErrorKeepAttempt();
    });
    expect(result.current.globalError).toBeUndefined();
    expect(result.current.attempt?.authAttemptId).toBe('attempt-1');

    mockAuthAttemptsApi.respond.mockResolvedValue({
      authAttemptId: 1,
      authAttemptResult: 'APPROVED',
      authAttemptMessage: 'Approved',
      authAttemptProofTokenResultSignedByIntegration: 'respond-result-sig',
    });
    await act(async () => {
      await result.current.handleRespond(true);
    });
    expect(mockAuthAttemptsApi.respond).toHaveBeenCalledTimes(2);
  });

  it('HTTP 503 without catalog type still treated as signing-unavailable (#833 Patrick)', async () => {
    mockAuthAttemptsApi.respond.mockRejectedValue({
      response: {status: 503, data: {title: 'Service Unavailable'}},
    });

    const {result} = renderHook('enr-1', sampleAttempt);

    await act(async () => {
      await result.current.handleRespond(true);
    });

    expect(result.current.globalErrorRetryable).toBe(true);
    expect(result.current.hasSubmittedServerDecision()).toBe(false);
  });

  it('HTTP 429 after respond started stays retryable (not UncertainDecision) (#833 Patrick)', async () => {
    mockAuthAttemptsApi.respond.mockRejectedValue({
      response: {
        status: 429,
        data: {
          type: 'https://ezkey.io/problems/auth/rate-limited',
          title: 'Too Many Requests',
          status: 429,
        },
      },
    });

    const {result} = renderHook('enr-1', sampleAttempt);

    await act(async () => {
      await result.current.handleRespond(true);
    });

    expect(result.current.globalError).not.toBe(UNCERTAIN_DECISION_Q10);
    expect(result.current.globalErrorRetryable).toBe(true);
    expect(result.current.hasSubmittedServerDecision()).toBe(false);
  });

  it('pre-send biometric cancel stays retryable and does not lock (#833 Q10 boundary)', async () => {
    mockCryptoService.signForRespond.mockRejectedValue({
      code: 'EZK_AUTH_CANCELLED',
      message: 'cancelled',
    });

    const {result} = renderHook('enr-1', sampleAttempt);

    await act(async () => {
      await result.current.handleRespond(true);
    });

    // #1927: no error panel; the card stays with an inline "not sent" note.
    expect(result.current.globalError).toBeUndefined();
    expect(result.current.cancelNotice).toBeTruthy();
    expect(result.current.hasSubmittedServerDecision()).toBe(false);
    expect(mockAuthAttemptsApi.respond).not.toHaveBeenCalled();

    // A new attempt clears the note.
    mockCryptoService.signForRespond.mockRejectedValue(new Error('x'));
    await act(async () => {
      await result.current.handleRespond(true);
    });
    expect(result.current.cancelNotice).toBeUndefined();
  });

  it('unsigned 200 respond → non-retryable result-not-confirmed; no enrollment/key wipe (#844 Q9)', async () => {
    mockAuthAttemptsApi.respond.mockResolvedValue({
      authAttemptId: 1,
      authAttemptResult: 'APPROVED',
      authAttemptMessage: 'Approved',
      authAttemptProofTokenResultSignedByIntegration: '   ', // blank
    });

    const {result} = renderHook('enr-1', sampleAttempt);

    await act(async () => {
      await result.current.handleRespond(true);
    });

    expect(result.current.globalError).toBe(RESULT_NOT_CONFIRMED_Q9);
    expect(result.current.globalErrorRetryable).toBe(false);
    expect(result.current.hasSubmittedServerDecision()).toBe(true);
    expect(mockCryptoService.deleteEnrollmentKeyPair).not.toHaveBeenCalled();
    expect(mockSetRecentAuthResult).not.toHaveBeenCalled();
  });

  it('badly signed 200 respond → non-retryable result-not-confirmed (#844 Q9)', async () => {
    mockCryptoService.verify.mockResolvedValueOnce(false);

    const {result} = renderHook('enr-1', sampleAttempt);

    await act(async () => {
      await result.current.handleRespond(true);
    });

    expect(result.current.globalError).toBe(RESULT_NOT_CONFIRMED_Q9);
    expect(result.current.globalErrorRetryable).toBe(false);
    expect(result.current.hasSubmittedServerDecision()).toBe(true);
    expect(mockCryptoService.deleteEnrollmentKeyPair).not.toHaveBeenCalled();
  });

  it('locks the attempt after a server decision so Approve cannot respond twice (#833 Patrick)', async () => {
    // HTTP OK then invalid result signature → lock is set for attempt-1.
    mockCryptoService.verify.mockResolvedValueOnce(false);

    const {result} = renderHook('enr-1', sampleAttempt);

    await act(async () => {
      await result.current.handleRespond(true);
    });

    expect(result.current.hasSubmittedServerDecision()).toBe(true);
    expect(result.current.globalError).toBeDefined();
    expect(result.current.globalErrorRetryable).toBe(false);
    expect(mockAuthAttemptsApi.respond).toHaveBeenCalledTimes(1);

    // Same attempt still locked — Approve must not call the API again.
    mockCryptoService.verify.mockResolvedValue(true);
    await act(async () => {
      await result.current.handleRespond(true);
    });
    expect(mockAuthAttemptsApi.respond).toHaveBeenCalledTimes(1);
  });

  it('does not goBack again when the screen unmounts during an in-flight respond (#833 Patrick)', async () => {
    let resolveRespond!: (value: {
      authAttemptId: number;
      authAttemptResult: 'APPROVED';
      authAttemptMessage: string;
      authAttemptProofTokenResultSignedByIntegration: string;
    }) => void;
    mockAuthAttemptsApi.respond.mockImplementation(
      () =>
        new Promise(resolve => {
          resolveRespond = resolve as typeof resolveRespond;
        }),
    );

    const {result, unmount} = renderHook('enr-1', sampleAttempt);

    let respondPromise!: Promise<void>;
    await act(async () => {
      respondPromise = result.current.handleRespond(true);
      await Promise.resolve();
      await Promise.resolve();
    });

    expect(result.current.isRespondInFlight()).toBe(true);
    expect(defaultNav.goBack).not.toHaveBeenCalled();

    // Leave while respond is in flight (beforeRemove lets navigation through).
    unmount();

    await act(async () => {
      resolveRespond({
        authAttemptId: 1,
        authAttemptResult: 'APPROVED',
        authAttemptMessage: 'Approved',
        authAttemptProofTokenResultSignedByIntegration: 'respond-result-sig',
      });
      await respondPromise;
    });

    // Completion must not pop EnrollmentDetail a second time; zustand recent result is still set.
    expect(defaultNav.goBack).not.toHaveBeenCalled();
    expect(mockSetRecentAuthResult).toHaveBeenCalledWith(
      'enr-1',
      expect.objectContaining({status: 'approved'}),
    );
  });

  it('maps auth-attempt state conflict to a non-retryable inactive outcome (#833 Patrick)', async () => {
    mockAuthAttemptsApi.respond.mockRejectedValue({
      response: {
        status: 409,
        data: {
          type: 'https://ezkey.io/problems/auth/auth-attempt-state-conflict',
          title: 'Authentication attempt state conflict',
          status: 409,
          detail: 'Cannot respond: status is no longer READ',
        },
      },
    });

    const {result} = renderHook('enr-1', sampleAttempt);

    await act(async () => {
      await result.current.handleRespond(true);
    });

    expect(result.current.globalError).toBe(
      'This request is no longer active. No action is required.',
    );
    expect(result.current.globalErrorRetryable).toBe(false);
    expect(result.current.hasSubmittedServerDecision()).toBe(true);

    // Locked for this attempt — leave-deny / Approve must not hit the API again.
    await act(async () => {
      await result.current.handleRespond(false);
    });
    expect(mockAuthAttemptsApi.respond).toHaveBeenCalledTimes(1);
  });

  it('asks for an app update, with no retry, when the generation is refused (#2036)', async () => {
    mockAuthAttemptsApi.respond.mockRejectedValue({
      response: {
        status: 400,
        data: {
          type: 'https://ezkey.io/problems/auth/unsupported-protocol-generation',
          title: 'Protocol generation not supported',
          status: 400,
          supportedGenerations: [2],
        },
      },
    });

    const {result} = renderHook('enr-1', sampleAttempt);

    await act(async () => {
      await result.current.handleRespond(true);
    });

    expect(result.current.globalError).toBe(
      'This version of the app is too old for this server. Update Ezkey Mobile, then try again.',
    );
    expect(result.current.globalErrorRetryable).toBe(false);
  });
});

// ---------------------------------------------------------------------------
// Derived state — primaryTitle and secondaryTitle
// ---------------------------------------------------------------------------

// ---------------------------------------------------------------------------
// Automatic branch (#1892)
// ---------------------------------------------------------------------------

describe('automatic sign-in (#1892)', () => {
  const eligibleAttempt: PendingAttempt = {...sampleAttempt, autoAcceptEligible: true, scanConsent: true};
  const optedIn: StoredEnrollment = {...sampleEnrollment, autoSignInEnabled: true};

  const useEnrollment = (enrollment: StoredEnrollment) =>
    mockUseEnrollmentById.mockReturnValue({
      data: enrollment,
      isLoading: false,
    } as unknown as ReturnType<typeof useEnrollmentById>);

  const flush = async () => {
    await act(async () => {
      await Promise.resolve();
      await new Promise(resolve => setTimeout(resolve, 0));
    });
  };

  it('runs on mount with the auto string and flag, then shows the result screen', async () => {
    jest.spyOn(enrollmentStorage, 'getEnrollmentById').mockResolvedValue(optedIn);
    useEnrollment(optedIn);
    const {result} = renderHook('enr-1', eligibleAttempt);
    await flush();

    expect(mockBuildAutoRespondPayload).toHaveBeenCalledWith('attempt-token');
    expect(mockBuildRespondPayload).not.toHaveBeenCalled();
    expect(mockCryptoService.signForRespond).toHaveBeenCalledWith(
      'enr-1',
      'auto-respond-payload',
      false,
    );
    expect(mockAuthAttemptsApi.respond.mock.calls[0][0]).toMatchObject({
      authAttemptAccepted: true,
      authAttemptAutoAccepted: true,
      authAttemptChallengeResponse: 42,
    });
    expect(result.current.autoSignInCompleted).toBe(true);
    expect(result.current.autoSignInTarget).toBe('Marie Dupont · Acme');
    expect(defaultNav.goBack).not.toHaveBeenCalled();
    expect(mockSetRecentAuthResult).toHaveBeenCalledWith(
      'enr-1',
      expect.objectContaining({status: 'approved', automatic: true}),
    );
    expect(result.current.hasSubmittedServerDecision()).toBe(true);
  });

  it.each([
    ['not eligible', sampleAttempt, optedIn],
    ['signed eligible=false', {...sampleAttempt, autoAcceptEligible: false}, optedIn],
    ['person did not opt in', eligibleAttempt, sampleEnrollment],
    ['system integration (L4)', eligibleAttempt, {...optedIn, isSystemIntegration: true}],
    ['administrator enrollment (L4)', eligibleAttempt, {...optedIn, adminType: 'TENANT_ADMIN' as const}],
  ])('shows the card and sends nothing when %s', async (_label, attempt, enrollment) => {
    useEnrollment(enrollment);
    const {result} = renderHook('enr-1', attempt);
    await flush();

    expect(result.current.isAutoSigningIn).toBe(false);
    expect(mockAuthAttemptsApi.respond).not.toHaveBeenCalled();
  });

  it('respects the captured confirmation even when the preference has changed', async () => {
    useEnrollment(optedIn);
    jest.spyOn(enrollmentStorage, 'getEnrollmentById').mockResolvedValue(optedIn);
    renderHook('enr-1', {...eligibleAttempt, scanProtected: true});
    await flush();
    expect(mockCryptoService.signForRespond).toHaveBeenCalledWith('enr-1', 'auto-respond-payload', true);
  });

  it('honors a turn-off stored between the scan and automatic signing', async () => {
    useEnrollment(optedIn);
    jest.spyOn(enrollmentStorage, 'getEnrollmentById').mockResolvedValue(sampleEnrollment);
    const {result} = renderHook('enr-1', eligibleAttempt);
    await flush();
    expect(result.current.isAutoSigningIn).toBe(false);
    expect(mockCryptoService.signForRespond).not.toHaveBeenCalled();
    expect(mockAuthAttemptsApi.respond).not.toHaveBeenCalled();
  });

  it('drops a signature when the decision screen has lost focus', async () => {
    useEnrollment(optedIn);
    const nav = {...defaultNav, isFocused: jest.fn().mockReturnValue(true)};
    jest.spyOn(enrollmentStorage, 'getEnrollmentById').mockResolvedValue(optedIn);
    mockCryptoService.signForRespond.mockImplementationOnce(async () => {
      nav.isFocused.mockReturnValue(false);
      return 'sig';
    });
    renderHook('enr-1', eligibleAttempt, nav);
    await flush();
    expect(mockCryptoService.signForRespond).toHaveBeenCalledTimes(1);
    expect(mockAuthAttemptsApi.respond).not.toHaveBeenCalled();
  });

  it('offers turn-off after a lost automatic response', async () => {
    useEnrollment(optedIn);
    jest.spyOn(enrollmentStorage, 'getEnrollmentById').mockResolvedValue(optedIn);
    mockAuthAttemptsApi.respond.mockRejectedValueOnce(new Error('Network Error'));
    const {result} = renderHook('enr-1', eligibleAttempt);
    await flush();
    expect(result.current.autoSignInUncertain).toBe(true);
    expect(result.current.autoSignInCompleted).toBe(false);
    expect(result.current.hasSubmittedServerDecision()).toBe(true);
    expect(result.current.autoSignInTarget).toContain('Marie Dupont');
  });

  it('rule 6: goes through the protected prompt, and cancelling it shows the card', async () => {
    jest.spyOn(enrollmentStorage, 'getEnrollmentById').mockResolvedValue(optedIn);
    useEnrollment(optedIn);
    mockRequiresProtectedApproval.mockReturnValue(true);
    mockCryptoService.signForRespond.mockRejectedValueOnce({code: 'EZK_AUTH_CANCELLED'});
    const {result} = renderHook('enr-1', eligibleAttempt);
    await flush();

    expect(mockCryptoService.signForRespond).toHaveBeenCalledWith('enr-1', 'auto-respond-payload', true);
    expect(mockAuthAttemptsApi.respond).not.toHaveBeenCalled();
    expect(result.current.isAutoSigningIn).toBe(false);
    expect(result.current.globalError).toBeUndefined();
    expect(result.current.hasSubmittedServerDecision()).toBe(false);

    // The card's Approve then sends the explicit string.
    await act(async () => {
      await result.current.handleRespond(true);
    });
    expect(mockBuildRespondPayload).toHaveBeenCalledWith('attempt-token', true);
    expect(mockAuthAttemptsApi.respond.mock.calls[0][0]).not.toHaveProperty('authAttemptAutoAccepted');
  });

  it('a refused automatic approval (signed FAILED) goes back like any failure', async () => {
    jest.spyOn(enrollmentStorage, 'getEnrollmentById').mockResolvedValue(optedIn);
    useEnrollment(optedIn);
    mockAuthAttemptsApi.respond.mockResolvedValueOnce({
      authAttemptId: 1,
      authAttemptResult: 'FAILED',
      authAttemptMessage: 'Refused',
      authAttemptProofTokenResultSignedByIntegration: 'respond-result-sig',
    });
    const {result} = renderHook('enr-1', eligibleAttempt);
    await flush();

    expect(result.current.autoSignInCompleted).toBe(false);
    expect(mockSetRecentAuthResult).toHaveBeenCalledWith(
      'enr-1',
      expect.not.objectContaining({automatic: true}),
    );
    expect(defaultNav.goBack).toHaveBeenCalledTimes(1);
  });

  it('the result screen turns automatic sign-in off for this enrollment', async () => {
    jest.spyOn(enrollmentStorage, 'getEnrollmentById').mockResolvedValue(optedIn);
    useEnrollment(optedIn);
    const {result} = renderHook('enr-1', eligibleAttempt);
    await flush();

    await act(async () => {
      await result.current.turnOffAutoSignIn();
    });
    expect(mockSetAutoSignIn).toHaveBeenCalledWith({id: 'enr-1', enabled: false});
    expect(result.current.autoSignInTurnedOff).toBe(true);
  });
});

describe('derived state', () => {
  it('uses enrollmentName as primaryTitle and the integration as secondary', () => {
    const {result} = renderHook('enr-1', sampleAttempt);

    expect(result.current.primaryTitle).toBe('Marie Dupont');
    expect(result.current.secondaryTitle).toBe('Acme');
  });

  it('hides a duplicate integration when it matches the installation', () => {
    mockUseEnrollmentById.mockReturnValue({
      data: {
        ...sampleEnrollment,
        enrollmentName: undefined,
        integrationName: 'Acme EU',
        installation: {
          ...sampleEnrollment.installation,
          name: 'Acme EU',
        },
      },
      isLoading: false,
    } as unknown as ReturnType<typeof useEnrollmentById>);
    const duplicateIntegrationAttempt: PendingAttempt = {
      ...sampleAttempt,
      integrationName: 'Acme EU',
    };
    const {result} = renderHook('enr-1', duplicateIntegrationAttempt);

    expect(result.current.primaryTitle).toBe('Acme EU');
    expect(result.current.secondaryTitle).toBeUndefined();
  });
});
