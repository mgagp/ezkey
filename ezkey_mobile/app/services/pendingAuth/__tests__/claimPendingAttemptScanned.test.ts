/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Module: claimPendingAttempt scanned-pull tests (#1892)
 * Description: Real payload builders, mocked network and native crypto: proves which exact strings the
 *              device signs and verifies on the typed and scanned pulls (brief TB-2026-12-17, rule 1).
 * @since 2026
 */

jest.mock('../../api/authAttempts', () => ({
  MALFORMED_PENDING_RESPONSE: 'MALFORMED_PENDING_RESPONSE',
  authAttemptsApi: {pending: jest.fn()},
}));

jest.mock('../../crypto', () => ({
  cryptoService: {
    getPublicKey: jest.fn(),
    requireEnrollmentKeyPair: jest.fn(),
    sign: jest.fn(),
    verify: jest.fn(),
  },
}));

jest.mock('../../../utils/generateProofToken', () => ({
  generateProofToken: jest.fn(),
}));

import {authAttemptsApi} from '../../api/authAttempts';
import {cryptoService} from '../../crypto';
import {generateProofToken} from '../../../utils/generateProofToken';
import {claimPendingAttempt} from '../claimPendingAttempt';
import {canAutoAccept} from '../types';
import {signInWithScannedText} from '../scanSignIn';
import type {StoredEnrollment} from '../../storage/enrollmentStorage';

const mockPending = jest.mocked(authAttemptsApi.pending);
const mockCrypto = jest.mocked(cryptoService);

const CODE = 57;
const SELECTOR = 'q3JtU1b7x0V2m9aKd8s4Zw';

const enrollment: StoredEnrollment = {
  id: 'iaaaaaaaaaaaaaaaa_e1',
  integrationId: '12',
  integrationName: 'Family Dashboard',
  createdAt: '2026-01-01T00:00:00.000Z',
  lastActivityAt: '2026-01-01T00:00:00.000Z',
  enrollmentProofToken: 'enrollment-token',
  enrollmentId: '1',
  integrationPublicKey: 'integration-pubkey',
  installation: {id: 'https://auth.example.com', authUrl: 'https://auth.example.com', name: 'Acme'},
};

const answer = (extra?: Record<string, unknown>) =>
  ({
    authAttemptId: 42,
    authAttemptProofToken: 'tok',
    authAttemptProofTokenSignedByIntegration: 'integration-sig',
    ...extra,
  }) as never;

describe('claimPendingAttempt, typed and scanned (#1892)', () => {
  beforeEach(() => {
    jest.clearAllMocks();
    mockCrypto.requireEnrollmentKeyPair.mockResolvedValue(undefined);
    jest.mocked(generateProofToken).mockResolvedValue('dev');
    mockCrypto.sign.mockResolvedValue('device-sig');
    mockCrypto.verify.mockResolvedValue(true);
  });

  it.each(['signing', 'activity write'] as const)(
    'does not claim an abandoned scan during %s, and a fresh scan can still claim it',
    async phase => {
      const qr = `EZKA2|vNVjF8BJa3Ys4iwiRy__Dg|57|${SELECTOR}|https://auth.example.com/`;
      mockCrypto.getPublicKey.mockResolvedValue('key-b');
      mockPending.mockResolvedValue(answer({authAttemptAutoAcceptEligible: true}));
      let current = true;
      const onBeforePull = jest.fn(async () => {
        if (phase === 'activity write') current = false;
      });
      mockCrypto.sign.mockImplementationOnce(async () => {
        if (phase === 'signing') current = false;
        return 'device-sig';
      });

      await signInWithScannedText(qr, [enrollment], {isCurrent: () => current, onBeforePull});
      expect(mockCrypto.sign).toHaveBeenCalledTimes(1);
      expect(mockPending).not.toHaveBeenCalled();
      expect(mockCrypto.verify).not.toHaveBeenCalled();
      expect(onBeforePull).toHaveBeenCalledTimes(phase === 'signing' ? 0 : 1);

      const record = jest.fn();
      const next = await signInWithScannedText(qr, [enrollment], {
        isCurrent: () => true,
        onBeforePull: record,
      });
      expect(next.kind).toBe('attempt');
      expect(record).toHaveBeenCalledTimes(1);
      expect(record).toHaveBeenCalledWith(enrollment, expect.any(String));
      expect(mockPending).toHaveBeenCalledTimes(1);
    },
  );

  it('typed pull: unchanged strings, no selector, never eligible', async () => {
    // Even if a server wrongly sent the flag on a typed answer, the typed string is the one verified.
    mockPending.mockResolvedValue(answer({authAttemptAutoAcceptEligible: true}));

    const result = await claimPendingAttempt(enrollment, CODE);

    expect(mockCrypto.sign).toHaveBeenCalledWith(enrollment.id, 'dev|57');
    expect(mockPending.mock.calls[0][0]).not.toHaveProperty('authAttemptSelector');
    expect(mockCrypto.verify).toHaveBeenCalledTimes(1);
    expect(mockCrypto.verify).toHaveBeenCalledWith('tok|42|57', 'integration-sig', 'integration-pubkey');
    expect(result.kind).toBe('attempt');
    expect(result.kind === 'attempt' && result.attempt).not.toHaveProperty('autoAcceptEligible');
  });

  it.each([true, false])('scanned pull: signs the selector and verifies eligible=%s', async eligible => {
    mockPending.mockResolvedValue(answer({authAttemptAutoAcceptEligible: eligible}));

    const result = await claimPendingAttempt(enrollment, CODE, {selector: SELECTOR});

    expect(mockCrypto.sign).toHaveBeenCalledWith(enrollment.id, `dev|57|${SELECTOR}`);
    expect(mockPending.mock.calls[0][0]).toMatchObject({
      authAttemptChallengeResponse: CODE,
      authAttemptSelector: SELECTOR,
    });
    expect(mockCrypto.verify).toHaveBeenCalledTimes(1);
    expect(mockCrypto.verify).toHaveBeenCalledWith(
      `tok|42|57|${eligible}`,
      'integration-sig',
      'integration-pubkey',
    );
    expect(result).toMatchObject({kind: 'attempt', attempt: {autoAcceptEligible: eligible}});
  });

  it.each([
    ['missing', undefined],
    ['null', null],
    ['a string', 'true'],
  ])('scanned pull: a %s flag is a failed verification', async (_label, flag) => {
    mockPending.mockResolvedValue(
      answer(flag === undefined ? {} : {authAttemptAutoAcceptEligible: flag}),
    );

    const result = await claimPendingAttempt(enrollment, CODE, {selector: SELECTOR});

    expect(result).toEqual({kind: 'fail_closed', reason: 'invalid_pending_signature'});
    expect(mockCrypto.verify).not.toHaveBeenCalled();
  });

  it('scanned pull: a bad signature fails closed with no fallback to the typed string', async () => {
    mockPending.mockResolvedValue(answer({authAttemptAutoAcceptEligible: true}));
    mockCrypto.verify.mockResolvedValue(false);

    const result = await claimPendingAttempt(enrollment, CODE, {selector: SELECTOR});

    expect(result).toMatchObject({kind: 'fail_closed', reason: 'invalid_pending_signature'});
    expect(mockCrypto.verify).toHaveBeenCalledTimes(1);
    expect(mockCrypto.verify).not.toHaveBeenCalledWith('tok|42|57', expect.anything(), expect.anything());
  });
});

describe('canAutoAccept (#1892, L3 and L4)', () => {
  it('is true only for signed eligible=true, the opt-in, and a non-administrator enrollment', () => {
    const trueRows: unknown[] = [];
    for (const eligible of [true, false, undefined]) {
      for (const optIn of [true, false, undefined]) {
        for (const system of [true, false, undefined]) {
          for (const adminType of [undefined, 'TENANT_ADMIN', 'GLOBAL_ADMIN'] as const) {
            if (
              canAutoAccept(
                {autoAcceptEligible: eligible, scanConsent: optIn},
                {autoSignInEnabled: optIn, isSystemIntegration: system, adminType},
              )
            ) {
              trueRows.push({eligible, optIn, system, adminType});
            }
          }
        }
      }
    }
    // isSystemIntegration may be absent on older rows: absent is "not system" (the server still
    // refuses eligibility for the system integration, L4).
    expect(trueRows).toEqual([
      {eligible: true, optIn: true, system: false, adminType: undefined},
      {eligible: true, optIn: true, system: undefined, adminType: undefined},
    ]);
  });
});
