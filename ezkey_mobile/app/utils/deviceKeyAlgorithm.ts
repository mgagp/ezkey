/**
 * Device key algorithm sent on enrollment verify and signed inside the verify-device line (#1165).
 * The device key is EC P-256 (ECDSA SHA-256). The Auth API refuses a missing or unknown token.
 * See docs/CRYPTO.md and docs/ENROLLMENT_SIGNATURE_PAYLOAD.md.
 */

export const DEVICE_KEY_ALGORITHM = 'ec-p256' as const;
