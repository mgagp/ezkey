import { describe, expect, it } from 'vitest';
import { buildEnrollmentQrPayloadJson } from './enrollment-qr-payload';

describe('buildEnrollmentQrPayloadJson', () => {
  it('carries the proof token and authUrl, and omits enrollmentId (same fields as API QR payload)', () => {
    const json = buildEnrollmentQrPayloadJson('EZK-test-token', ' https://auth.example.test ');
    const parsed = JSON.parse(json) as Record<string, string>;
    expect(parsed.enrollmentProofToken).toBe('EZK-test-token');
    expect(parsed.authUrl).toBe('https://auth.example.test');
    expect(parsed.enrollmentId).toBeUndefined();
  });

  it('refuses to build an invitation without an Auth API address (#1300)', () => {
    expect(() => buildEnrollmentQrPayloadJson('EZK-test-token', undefined)).toThrow();
    expect(() => buildEnrollmentQrPayloadJson('EZK-test-token', null)).toThrow();
    expect(() => buildEnrollmentQrPayloadJson('EZK-test-token', '  ')).toThrow();
  });
});
