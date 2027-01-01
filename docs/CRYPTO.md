# Cryptographic guide — Ezkey

## Overview

Ezkey uses **two** distinct signing contexts:

| Role | Algorithm | Wire / storage | Backend |
|------|-----------|----------------|---------|
| **Device** (per enrollment, platform-keystore-backed) | **EC P-256 (secp256r1)**, **ECDSA-SHA256** | PKCS#8 private, X.509 SPKI public (standard Base64); signatures **ASN.1 DER** (standard Base64) | JDK `java.security` |
| **Integration** (per enrollment, server-held) | **Ed25519** | PKCS#8 private (standard Base64); public key **raw 32 bytes**; signature **raw 64 bytes**; JSON fields use **Base64URL without padding** for public key and signatures | JDK `java.security` only (no Bouncy Castle) |

The mobile app verifies **integration** signatures with **Ed25519** (`IntegrationKeyVerifier` on Android uses JCA `Signature.getInstance("Ed25519")` from the platform provider, API 37 and later, with no bundled provider, #1744). **Device** signing and verification remain **EC P-256** via Android Keystore / platform APIs.

**Decision record:** [ADR-0006](../product-docs/global/architecture-decisions.md#adr-0006-dual-signing-algorithms-device-ec-p256-integration-ed25519) (why device and integration use different algorithms).

**Post-quantum posture:** both device EC P-256 and integration Ed25519 are pre-quantum (Shor). Do not read this guide as a post-quantum resistance claim; honest-claims canon lives in [`SECURITY_POSTURE.md`](SECURITY_POSTURE.md); evolution map and watch list in [`V-2026-09-15-post-quantum-crypto-posture`](../product-docs/global/vision/V-2026-09-15-post-quantum-crypto-posture.md).

## Device: EC P-256 (secp256r1)

### Key generation

- **Curve**: NIST P-256 (`secp256r1`).
- **Private key**: PKCS#8 DER, standard Base64.
- **Public key**: X.509 SubjectPublicKeyInfo (SPKI), standard Base64.
- **Signature**: `SHA256withECDSA`, ASN.1 DER, standard Base64.
- **Mobile**: In the current Android implementation, keys live in Android Keystore with StrongBox requested when available. Private key material is not exposed to application code. On iOS, `EzkeyCryptoModule` (Swift, CryptoKit) uses the same wire formats and requests a Secure Enclave key on devices (software key, tier `NONE`, on the simulator); Secure Enclave behaviour on a physical iPhone is not yet verified, so describe iOS hardware protection conservatively.

**`devicePrivateKeyStorageTier` (enrollment verify):** The wire value `NONE` / `STANDARD` / `STRONG` is **client-reported metadata**. The Auth API does **not** validate Android Key Attestation or any hardware attestation chain; the backend stores what the app sends. A well-behaved Android client derives the tier from `KeyInfo` (and requested StrongBox at generation time) per `docs/MOBILE_DEVELOPER_GUIDE.md` — but that remains **trust in the client**, not a server-proven property. Do not describe Admin-visible tier as “verified StrongBox” unless a future protocol adds attestation or equivalent verification.

### Signing and verification (device)

- Backend verifies device material with `SignatureService.validateSignature` (JCA `SHA256withECDSA`).
- When the server signs ECDSA for diagnostics or crypto-api helpers, signatures use **low-S** normalization where applicable for **Conscrypt/Android** parity.

### Device algorithm identifier (`deviceKeyAlgorithm`, #1165)

The device algorithm is named on the wire, like the integration one. `POST /api/v1/enrollments/verify` carries a **required** `deviceKeyAlgorithm` (today only `ec-p256`, lowercase, exact match), and the token is the **last segment of the signed verify-device line** (`docs/ENROLLMENT_SIGNATURE_PAYLOAD.md`), so it cannot be downgraded in transit.

- **Fail closed:** a missing or unknown value is refused with 400 before the proof is checked and before any state change. There is no server-side default or guess.
- **Stored, then dispatched:** the value is persisted on the enrollment (`ezkey_enrollment.device_key_algorithm`, Flyway V45; rows verified before it get `ec-p256`). Pending and respond verify the device signature with the routine the stored value selects (`SignatureService#validateDeviceSignature`). An enrollment without a stored value refuses the signature.
- **Adding an algorithm** (for example a hybrid, once the platform keystores allow it): a new token and enum constant, a branch in the dispatch, a new CHECK value in a migration, and a doc row here. Mobile builds that do not send the new token keep working. An incompatible change follows [`MOBILE_PROTOCOL_TRANSITIONS.md`](MOBILE_PROTOCOL_TRANSITIONS.md).

## Integration: Ed25519 (minimal wire)

### Key generation (backend)

- `KeyPairGenerator` with `NamedParameterSpec.ED25519`.
- **Private**: PKCS#8, standard Base64 (storage).
- **Public (wire)**: last 32 bytes of SPKI / raw public key, **Base64URL without padding** (43 characters typical).

### Signing and verification (integration)

- Algorithm: `Signature.getInstance("Ed25519")` over **exact UTF-8** payload bytes (no pre-hash API; the provider hashes internally per Ed25519).
- **Wire**: raw 64-byte signature as **Base64URL without padding**; decoders also accept standard Base64 where the API emits it.
- **Normalize**: `SignatureService.normalizeIntegrationPublicKeyToBase64` canonicalizes stored keys to Base64URL (32 bytes after decode).
- **Bind response**: `integrationKeyAlgorithm` is **required** on `POST /api/v1/enrollments/bind` (see `docs/ENDPOINT.md`). Phase 1 only supports **`ed25519`** (exact string). Integrators and mobile clients should **validate** this field before interpreting `integrationPublicKey` or verifying the integration signature; if it is not exactly `ed25519`, **stop** the enrollment flow (fail closed). The reference app implements this check (see `ezkey_mobile/app/utils/integrationKeyAlgorithm.ts`).

### Pitfalls

- Do **not** use EC P-256 / ECDSA for **integration** pending/respond signatures; those are **Ed25519**.
- Do **not** use Ed25519 for **device** enrollment or auth-attempt **respond** signing; those stay **EC P-256**.
- Use **UTF-8** for payload strings; apply **NFC** to user-controlled fields per `AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md`.

## Proof tokens

- **Enrollment proof token**: URL-safe Base64 (no padding), structure `randomPart.saltPart` (see `SignatureService.generateProofToken()` in Java: 32 random bytes + 16 salt bytes, URL-safe Base64 without padding, dot-separated).
- **Device proof token** (e.g. `deviceProofToken` on `POST /api/v1/auth-attempts/pending`): **same algorithm and wire format** as enrollment proof tokens — `SignatureService.generateProofToken()` — not timestamps or other predictable strings. The device signs it joined to the typed code, `deviceProofToken|code` ([`AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md`](AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md)); the code selects the attempt.

**Mobile (reference app `ezkey_mobile`):** call [`generateProofToken()`](../ezkey_mobile/app/utils/generateProofToken.ts), which delegates to [`EzkeyCryptoModule.generateProofToken`](../ezkey_mobile/android/app/src/main/java/org/ezkey/mobile/crypto/EzkeyCryptoModule.kt) (Android `SecureRandom` / iOS `SecRandomCopyBytes`). This avoids a separate `RNGetRandomValues` native module; random bytes are not produced inside the JavaScript engine.

## Implementation references

- Backend: [`SignatureService.java`](../ezkey-core/src/main/java/org/ezkey/signature/SignatureService.java), [`Ed25519SpkiBytes.java`](../ezkey-core/src/main/java/org/ezkey/signature/Ed25519SpkiBytes.java), [`EcdsaDerCodec.java`](../ezkey-core/src/main/java/org/ezkey/signature/EcdsaDerCodec.java)
- Mobile proof token (TS): [`generateProofToken.ts`](../ezkey_mobile/app/utils/generateProofToken.ts)
- Android: [`EzkeyCryptoModule.kt`](../ezkey_mobile/android/app/src/main/java/org/ezkey/mobile/crypto/EzkeyCryptoModule.kt), [`IntegrationKeyVerifier.kt`](../ezkey_mobile/android/app/src/main/java/org/ezkey/mobile/crypto/IntegrationKeyVerifier.kt), [`EcdsaDerCodec.kt`](../ezkey_mobile/android/app/src/main/java/org/ezkey/mobile/crypto/EcdsaDerCodec.kt) (mirror of the core DER decoder, including the 72-byte P-256 cap)
- Demo Device: [`EcdsaDerCodec.java`](../ezkey-demo-device/src/main/java/org/ezkey/demo/device/service/EcdsaDerCodec.java) (same mirror)
- Payload format: [`AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md`](AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md)

## Compatibility tests

- Java: `SignatureServiceTest`, `EcdsaDerCodecTest` (P-256 DER length cap, F-6cced8319c), auth/enrollment service tests; `ezkey-demo-device` `SignatureCompatibilityTest` and its mirrored `EcdsaDerCodecTest`.
- Android JVM: `IntegrationKeyVerifierTest`, `EcdsaDerCodecTest` (same DER length cap as core), `EcdsaLowSTest` (optional golden files under `ezkey_mobile/android/app/src/test/resources/fixtures/`).

## Validation and debugging (mobile)

1. Open **Diagnostics** from the home header; run **Run self-test** to sign a diagnostic string with the **device** key and inspect Base64 SPKI public key and DER signature.
2. For **integration** signature issues, compare canonical payload strings and Ed25519 wire lengths (32 / 64 bytes after decode) with `docs/AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md`.

---

This document should be updated when cryptographic contracts or wire formats change.
