/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Module: scanSignIn tests (#1892)
 * Description: Scan dispatch, enrollment matching and the pull-in-turn rule.
 * @since 2026
 */

jest.mock('../claimPendingAttempt', () => ({
  claimPendingAttempt: jest.fn(),
}));

import {AUTH_ATTEMPT_BINDING_FAILED_TYPE} from '../../api/authApiProblem';
import {claimPendingAttempt} from '../claimPendingAttempt';
import {findEnrollmentsForSignInQr, signInWithScannedText} from '../scanSignIn';
import type {StoredEnrollment} from '../../storage/enrollmentStorage';
import type {PendingAttempt} from '../types';

const mockClaim = jest.mocked(claimPendingAttempt);
const SELECTOR = 'q3JtU1b7x0V2m9aKd8s4Zw';
const QR = `EZKA1|12|57|${SELECTOR}|https://auth.example.com/`;

const make = (id: string, integrationId: string, authUrl: string): StoredEnrollment => ({
  id,
  integrationId,
  integrationName: 'Family Dashboard',
  createdAt: '2026-01-01T00:00:00.000Z',
  lastActivityAt: '2026-01-01T00:00:00.000Z',
  enrollmentProofToken: 'enrollment-token',
  integrationPublicKey: 'integration-pubkey',
  installation: {id: authUrl, authUrl, name: 'Acme'},
});

const attempt: PendingAttempt = {
  authAttemptId: '42',
  authAttemptProofToken: 'tok',
  authAttemptProofTokenSignedByIntegration: 'sig',
  integrationName: 'Family Dashboard',
  createdAt: '2026-01-01T00:00:00.000Z',
  challengeCode: 57,
  autoAcceptEligible: false,
};

const bindingFailed = () =>
  Object.assign(new Error('binding failed'), {
    response: {
      status: 403,
      data: {type: AUTH_ATTEMPT_BINDING_FAILED_TYPE},
    },
  });

describe('scanSignIn (#1892)', () => {
  beforeEach(() => jest.resetAllMocks());

  it('matches on the normalized installation only (the stored integrationId is the enrollment id)', () => {
    const a = make('a', '12', 'https://auth.example.com');
    const storedEnrollmentId = make('b', '3', 'https://auth.example.com');
    const otherHost = make('c', '12', 'https://auth.other.example');
    const sameAgain = make('d', '12', 'https://AUTH.example.com:443/');
    const result = findEnrollmentsForSignInQr([a, storedEnrollmentId, otherHost, sameAgain], {
      integrationId: '12',
      code: 57,
      selector: SELECTOR,
      authUrl: 'https://auth.example.com',
    });
    expect(result.map(e => e.id)).toEqual(['a', 'b', 'd']);
  });

  it('leaves administrator enrollments out of the candidates', () => {
    const admin = {...make('a', '1', 'https://auth.example.com'), adminType: 'GLOBAL_ADMIN'} as StoredEnrollment;
    const system = {...make('s', '1', 'https://auth.example.com'), isSystemIntegration: true};
    const user = make('u', '7', 'https://auth.example.com');
    const result = findEnrollmentsForSignInQr([admin, system, user], {
      integrationId: '12',
      code: 57,
      selector: SELECTOR,
      authUrl: 'https://auth.example.com',
    });
    expect(result.map(e => e.id)).toEqual(['u']);
  });

  it('a 429 on one candidate moves on to the next, and is reported only if nothing answers', async () => {
    const limited = Object.assign(new Error('Too many requests'), {response: {status: 429}});
    const answered = {authAttemptId: '9'} as never;
    mockClaim.mockRejectedValueOnce(limited).mockResolvedValueOnce({kind: 'attempt', attempt: answered});
    const a = make('a', '3', 'https://auth.example.com');
    const b = make('b', '4', 'https://auth.example.com');
    await expect(signInWithScannedText(QR, [a, b])).resolves.toEqual({
      kind: 'attempt',
      enrollment: b,
      attempt: answered,
    });

    mockClaim.mockReset();
    mockClaim.mockRejectedValueOnce(limited).mockResolvedValueOnce({kind: 'none'});
    await expect(signInWithScannedText(QR, [a, b])).rejects.toBe(limited);
  });

  it('an unknown QR makes no network call', async () => {
    const result = await signInWithScannedText(QR, [make('b', '13', 'https://auth.other.example')]);
    expect(result).toEqual({kind: 'no_enrollment'});
    expect(mockClaim).not.toHaveBeenCalled();
  });

  it('rule 5: a malformed EZKA1 text is refused and never pulled', async () => {
    const result = await signInWithScannedText('EZKA1|12|57|short|https://auth.example.com', [
      make('a', '12', 'https://auth.example.com'),
    ]);
    expect(result).toEqual({kind: 'invalid_qr'});
    expect(mockClaim).not.toHaveBeenCalled();
  });

  it('leaves other text to the other paths', async () => {
    const result = await signInWithScannedText('{"enrollmentProofToken":"x"}', [
      make('a', '12', 'https://auth.example.com'),
    ]);
    expect(result).toEqual({kind: 'not_sign_in'});
    expect(mockClaim).not.toHaveBeenCalled();
  });

  it('pulls matching enrollments in turn with the code and the selector until a 200', async () => {
    const first = make('a', '12', 'https://auth.example.com');
    const second = make('d', '12', 'https://auth.example.com');
    const onBeforePull = jest.fn();
    mockClaim.mockResolvedValueOnce({kind: 'none'}).mockResolvedValueOnce({kind: 'attempt', attempt});

    const result = await signInWithScannedText(QR, [first, second], {onBeforePull});

    expect(mockClaim).toHaveBeenNthCalledWith(1, first, 57, expect.objectContaining({selector: SELECTOR}));
    expect(mockClaim).toHaveBeenNthCalledWith(2, second, 57, expect.objectContaining({selector: SELECTOR}));
    expect(onBeforePull).toHaveBeenCalledTimes(2);
    expect(result).toEqual({kind: 'attempt', enrollment: second, attempt});
  });

  it('every 204 is no_match', async () => {
    mockClaim.mockResolvedValue({kind: 'none'});
    const result = await signInWithScannedText(QR, [make('a', '12', 'https://auth.example.com')]);
    expect(result).toEqual({kind: 'no_match'});
  });

  it('stops at once on a fail-closed answer', async () => {
    mockClaim.mockResolvedValueOnce({kind: 'fail_closed', reason: 'invalid_pending_signature'});
    const result = await signInWithScannedText(QR, [
      make('a', '12', 'https://auth.example.com'),
      make('d', '12', 'https://auth.example.com'),
    ]);
    expect(result).toEqual({kind: 'fail_closed', reason: 'invalid_pending_signature'});
    expect(mockClaim).toHaveBeenCalledTimes(1);
  });

  it('moves past an enrollment the server no longer accepts, and reports it if nothing else answers', async () => {
    mockClaim.mockRejectedValueOnce(bindingFailed()).mockResolvedValueOnce({kind: 'attempt', attempt});
    const two = [make('a', '12', 'https://auth.example.com'), make('d', '12', 'https://auth.example.com')];
    await expect(signInWithScannedText(QR, two)).resolves.toMatchObject({kind: 'attempt'});

    mockClaim.mockReset();
    mockClaim.mockRejectedValueOnce(bindingFailed());
    await expect(
      signInWithScannedText(QR, [make('a', '12', 'https://auth.example.com')]),
    ).rejects.toThrow('binding failed');
  });

  it('a transport error stops the scan', async () => {
    mockClaim.mockRejectedValueOnce(new Error('Network Error'));
    await expect(
      signInWithScannedText(QR, [
        make('a', '12', 'https://auth.example.com'),
        make('d', '12', 'https://auth.example.com'),
      ]),
    ).rejects.toThrow('Network Error');
    expect(mockClaim).toHaveBeenCalledTimes(1);
  });
});
