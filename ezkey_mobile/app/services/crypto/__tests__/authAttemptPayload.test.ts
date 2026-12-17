import {
  buildAutoRespondPayload,
  buildPendingPayload,
  buildPendingRequestPayload,
  buildRespondPayload,
  buildRespondResultPayload,
  buildScannedPendingPayload,
  buildScannedPendingRequestPayload,
} from '../authAttemptPayload';

/**
 * Regression guard for docs/AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md canonical strings.
 * Golden vectors that prove Ed25519 over a real integration key live in Android
 * IntegrationKeyVerifierTest + optional files under android/.../fixtures/ (see README there).
 */
describe('authAttemptPayload', () => {
  describe('buildPendingRequestPayload', () => {
    it('uses deviceProofToken|code with the decimal code, no padding', () => {
      expect(buildPendingRequestPayload('dev', 42)).toBe('dev|42');
      expect(buildPendingRequestPayload('d', 123456)).toBe('d|123456');
    });
  });

  describe('buildPendingPayload', () => {
    it('uses proofToken|authAttemptId|code', () => {
      expect(buildPendingPayload('apt', 7, 42)).toBe('apt|7|42');
      expect(buildPendingPayload('apt', '7', 42)).toBe('apt|7|42');
    });
  });

  describe('buildRespondPayload', () => {
    it('uses proofToken|accepted with lowercase true/false', () => {
      expect(buildRespondPayload('tok', true)).toBe('tok|true');
      expect(buildRespondPayload('tok', false)).toBe('tok|false');
    });
  });

  describe('buildRespondResultPayload', () => {
    it('matches proofToken|id|result|message with NFC on message', () => {
      const s = buildRespondResultPayload('pt', 42, 'APPROVED', 'caf\u0301');
      expect(s).toBe(`pt|42|APPROVED|${'caf\u0301'.normalize('NFC')}`);
    });

    it('uses empty segments for nullish proof token, id, result', () => {
      expect(buildRespondResultPayload(null, null, null, null)).toBe('|||');
    });
  });

  // Same vectors as AuthAttemptSignaturePayloadTest (Java) and payload_test.dart (#1892).
  describe('QR sign-in strings (#1892)', () => {
    const SELECTOR = 'q3JtU1b7x0V2m9aKd8s4Zw';

    it('scanned pull adds the selector as the third segment', () => {
      expect(buildScannedPendingRequestPayload('dev', 42, SELECTOR)).toBe(
        'dev|42|q3JtU1b7x0V2m9aKd8s4Zw',
      );
    });

    it('scanned pending answer adds the literal eligibility as the fourth segment', () => {
      expect(buildScannedPendingPayload('tok', 7, 42, true)).toBe('tok|7|42|true');
      expect(buildScannedPendingPayload('tok', '7', 42, false)).toBe('tok|7|42|false');
    });

    it('auto respond is distinct from the explicit form', () => {
      expect(buildAutoRespondPayload('tok')).toBe('tok|true|auto');
      expect(buildAutoRespondPayload('tok')).not.toBe(buildRespondPayload('tok', true));
    });

    it('leaves the four existing strings unchanged for a released app', () => {
      expect(buildPendingRequestPayload('dev', 42)).toBe('dev|42');
      expect(buildPendingPayload('tok', 7, 42)).toBe('tok|7|42');
      expect(buildRespondPayload('tok', true)).toBe('tok|true');
      expect(buildRespondResultPayload('tok', 7, 'APPROVED', 'ok')).toBe('tok|7|APPROVED|ok');
    });
  });
});
