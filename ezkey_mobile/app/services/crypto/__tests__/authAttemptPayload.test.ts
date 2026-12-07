import {
  buildPendingPayload,
  buildPendingRequestPayload,
  buildRespondPayload,
  buildRespondResultPayload,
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
});
