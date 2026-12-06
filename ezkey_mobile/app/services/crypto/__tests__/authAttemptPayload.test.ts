import {
  buildPendingPayload,
  buildRespondPayload,
  buildRespondResultPayload,
} from '../authAttemptPayload';

/**
 * Regression guard for docs/AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md canonical strings.
 * Golden vectors that prove Ed25519 over a real integration key live in Android
 * IntegrationKeyVerifierTest + optional files under android/.../fixtures/ (see README there).
 */
describe('authAttemptPayload', () => {
  describe('buildPendingPayload', () => {
    it('uses proofToken|challengeRequired with two reserved empty segments', () => {
      expect(buildPendingPayload('apt', true)).toBe('apt|true||');
      expect(buildPendingPayload('x', false)).toBe('x|false||');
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
