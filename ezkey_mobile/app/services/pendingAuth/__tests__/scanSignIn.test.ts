/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Module: scanSignIn tests (#1892)
 * Description: Scan dispatch, enrollment matching and single pull.
 * @since 2026
 */

jest.mock('../claimPendingAttempt', () => ({
  claimPendingAttempt: jest.fn(),
}));

import {cryptoService} from '../../crypto';
import {claimPendingAttempt} from '../claimPendingAttempt';
import {signInWithScannedText} from '../scanSignIn';
import type {StoredEnrollment} from '../../storage/enrollmentStorage';
import type {PendingAttempt} from '../types';

const mockClaim = jest.mocked(claimPendingAttempt);
const SELECTOR = 'q3JtU1b7x0V2m9aKd8s4Zw';
const QR = `EZKA2|vNVjF8BJa3Ys4iwiRy__Dg|57|${SELECTOR}|https://auth.example.com/`;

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

const a = make('a', '3', 'https://auth.example.com');
const b = make('b', '7', 'https://AUTH.example.com:443/');
const onBeforePull = jest.fn();

describe('local sign-in routing', () => {
  beforeEach(() => {
    jest.resetAllMocks();
    jest.spyOn(cryptoService, 'getPublicKey').mockImplementation(async id => 'key-' + id);
    mockClaim.mockResolvedValue({kind: 'attempt', attempt});
  });

  it.each([1, 5, 20])(
    'selects only the target among %i accounts without signing probes',
    async count => {
      const others = Array.from({length: count - 1}, (_, i) => ({...a, id: String(i)}));
      const result = await signInWithScannedText(QR, [...others, b], {onBeforePull});
      expect(result).toEqual({kind: 'attempt', enrollment: b, attempt});
      expect(onBeforePull).toHaveBeenCalledTimes(1);
      expect(mockClaim).toHaveBeenCalledTimes(1);
      expect(mockClaim).toHaveBeenCalledWith(b, 57, expect.objectContaining({selector: SELECTOR}));
    },
  );

  it('rejects an unknown, ambiguous, admin or inconsistent route without activity', async () => {
    for (const records of [
      [a],
      [b, b],
      [{...b, isSystemIntegration: true}],
      [{...b, adminType: 'TENANT_ADMIN' as const}],
      [{...b, installation: {...b.installation!, authUrl: 'https://other.example'}}],
    ]) {
      await expect(signInWithScannedText(QR, records, {onBeforePull})).resolves.toEqual({
        kind: 'no_enrollment',
      });
    }
    await signInWithScannedText(QR.replace('|57|', '|58|'), [b], {onBeforePull});
    await signInWithScannedText(QR, [b], {isCurrent: () => false, onBeforePull});
    jest.mocked(cryptoService.getPublicKey).mockRejectedValue({code: 'EZK_KEY_NOT_FOUND'});
    await signInWithScannedText(QR, [b], {onBeforePull});
    expect(mockClaim).not.toHaveBeenCalled();
    expect(onBeforePull).not.toHaveBeenCalled();
  });

  it('never treats an old or malformed QR as typed input', async () => {
    for (const bad of [
      QR.replace('EZKA2', 'EZKA1'),
      QR + '|extra',
      QR.replace(SELECTOR, 'short'),
    ]) {
      await expect(signInWithScannedText(bad, [b])).resolves.toEqual({kind: 'invalid_qr'});
    }
    await expect(signInWithScannedText('{}', [b])).resolves.toEqual({kind: 'not_sign_in'});
    expect(mockClaim).not.toHaveBeenCalled();
  });

  it('never retries on a different account after 204, 429, bad signature or network error', async () => {
    mockClaim.mockResolvedValueOnce({kind: 'none'});
    await expect(signInWithScannedText(QR, [b, a])).resolves.toEqual({kind: 'no_match'});
    mockClaim.mockResolvedValueOnce({kind: 'fail_closed', reason: 'invalid_pending_signature'});
    await expect(signInWithScannedText(QR, [b, a])).resolves.toMatchObject({kind: 'fail_closed'});
    for (const error of [{response: {status: 429}}, new Error('network')]) {
      mockClaim.mockRejectedValueOnce(error);
      await expect(signInWithScannedText(QR, [b, a])).rejects.toBe(error);
    }
    expect(mockClaim).toHaveBeenCalledTimes(4);
  });
});
