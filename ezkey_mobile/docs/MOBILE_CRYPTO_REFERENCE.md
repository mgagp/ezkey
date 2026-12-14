# Ezkey Mobile Crypto Reference

This document records the current mobile crypto direction for Ezkey and should be read together with [`docs/CRYPTO.md`](../../docs/CRYPTO.md), which remains the canonical source for wording and guarantees.

## Current Position

- **Device signing algorithm**: EC P-256 (`secp256r1`) with `ECDSA-SHA256`
- **Current Android implementation**: `Android Keystore`
- **ECDSA wire form**: ASN.1 DER, standard Base64, **low-S only** (Auth API SEC-012; same as Demo
  Device / `SignatureService`). Android Keystore raw `SHA256withECDSA` can emit high-S ~50% of the
  time; `EzkeyCryptoModule` normalizes before returning signatures.
- **StrongBox posture**: requested when available, not guaranteed on all devices
- **Current iOS posture**: `EzkeyCryptoModule` (Swift, CryptoKit) implements the same wire formats (SPKI, low-S DER, Ed25519
  verify, proof token) and requests a Secure Enclave key on devices. Proven on the **simulator only** (software key, tier
  `NONE`); Secure Enclave generation/signing on a physical iPhone is **not yet verified** — describe it conservatively
- **Private key wording**: private key material is not exposed to application code

## Device proof tokens (pending auth and similar)

Strings such as `deviceProofToken` sent to the Auth API must use the same **CSPRNG-backed** format as backend `SignatureService.generateProofToken()` (32 random bytes + 16-byte salt, URL-safe Base64 without padding, `randomPart.saltPart`). [`app/utils/generateProofToken.ts`](../app/utils/generateProofToken.ts) delegates to **`EzkeyCryptoModule.generateProofToken`** (Android `SecureRandom`, iOS `SecRandomCopyBytes`).

- **Not** Android Keystore–backed for the random bytes (only the signing key uses Keystore); the CSPRNG is the platform secure random API, not `react-native-get-random-values` / `RNGetRandomValues`.
- **Do not** substitute timestamps or ad hoc strings; that weakens unpredictability and drifts from `docs/CRYPTO.md`.

Device **signing** of that string (EC P-256) remains in the native module as elsewhere.

## Why EC P-256

Ezkey uses EC P-256 for device-side signing because it maps to native mobile platform APIs more naturally than Ed25519 for the current architecture.

Key reasons:

- Android supports EC P-256 through `Android Keystore`
- The wire format fits the existing backend contract for device signatures
- It keeps the mobile signing path straightforward and auditable

## Wording Guardrails

Use these phrases in mobile documentation:

- `Android Keystore`
- `StrongBox when available`
- `private key material is not exposed to application code`
- `current Android implementation`
- `iOS requests a Secure Enclave key on devices (not yet verified on hardware)`

Avoid these phrases unless a future implementation and verification justify them:

- `hardware-backed everywhere`
- `Secure Enclave parity`
- `guaranteed StrongBox`
- `server-verified StrongBox` or `backend-proven hardware tier` (tier is client-reported until attestation exists)
- `passkey-equivalent security`
- `FIDO2/WebAuthn-level guarantees`

## Export position

What this app provides itself versus what the OS provides decides its encryption export position (US, France, stores). Owner and sources: [`docs/security/mobile-encryption-export-position-2026-12.md`](../../docs/security/mobile-encryption-export-position-2026-12.md). Decision: ADR-0022 (final, 2026-12-14, #1260). Reopen it when a re-check trigger fires (a crypto dependency, the at-rest model, or publishing new compiled artifacts).

## Android Summary

The current Android implementation:

- generates one EC P-256 key pair per enrollment
- uses `Android Keystore`
- requests `StrongBox` on supported devices
- exports only the public key material needed by the protocol

This is a useful platform security benefit, but it should not be described as full attestation or FIDO2/WebAuthn equivalence.

## Local device confirmation posture

The current Android reference app uses Android local-auth prompts for two distinct cases:

- approving or denying an authentication request when local protected confirmation is active
- downgrading the local security preference from protected mode back to standard mode

For both cases, the current posture is:

- `BIOMETRIC_STRONG | DEVICE_CREDENTIAL`
- meaning Android may accept either a strong biometric or the device credential (PIN, pattern, or password)

Why this posture is used now:

- it is stronger and more realistic than relying on weak biometrics
- it avoids making the feature unavailable on phones where strong biometric is not configured but a device credential is present
- it keeps the UX practical for early adopters while still treating both approval confirmation and security-setting downgrade as security-sensitive actions

Documentation must therefore avoid claiming `biometric-only` behavior unless a future implementation explicitly removes the device-credential fallback.

## App-enforced guarantee boundary

The current local confirmation posture must be described honestly as app-enforced at the protocol
boundary.

What is true today:

- the Android app can require local device confirmation before `respond`
- the app then signs with the enrollment key from `Android Keystore`
- this provides meaningful local UX protection on an honest client

What is not yet true today:

- the enrollment key does not require user authentication for each use
- the confirmation prompt and signing operation are sequential app actions, not one
  `BiometricPrompt.CryptoObject` operation
- the backend does not receive a cryptographic proof that the local authentication step was inseparably bound to the signature operation itself
- the current `respond` contract does not provide server-verified attestation of that local-auth condition

That means the current feature should be described as:

- meaningful honest-client UX protection
- honest client-enforced behavior
- useful future audit context candidate

and not as:

- a server-verified local-auth proof
- an attested assurance level for the response signature
- an end-to-end cryptographic guarantee equivalent to FIDO2/WebAuthn ceremony semantics

This wording boundary is intentional and should remain explicit in both product copy and technical documentation until a future protocol and attestation design changes that fact.

## Secure Storage vs `Android Keystore` / StrongBox

This distinction is easy to blur, so document it explicitly:

- `Android Keystore` / `StrongBox` primarily protect **cryptographic keys** and key operations
- on Android, the app uses a dedicated per-installation AES key from `Android Keystore` to seal small persisted secret values before storing ciphertext envelopes in AsyncStorage
- on other platforms, the secure-storage delegate still protects those small persisted secret values directly
- these are complementary layers, not the same thing

In the current Ezkey Android reference app:

- each enrollment has its own EC P-256 private signing key in `Android Keystore`
- `StrongBox` is requested when the device can satisfy it
- the app also provisions one AES seal key per installation trust zone in `Android Keystore` (alias
  `ezkey_seal_{installationScopeId}`, MOB-017) for long-lived local secrets such as `enrollmentProofToken` and
  `integrationPublicKey`; two installations on the same phone use two independent seal keys
- AsyncStorage stores only sealed envelopes for those Android secrets; plaintext is rehydrated on demand
- the current implementation does **not** use the enrollment private key itself as a master unsealing key for all
  other mobile secrets

This sealed-secrets model is scoped to the Android reference path. It should still be described conservatively: it is a
local at-rest hardening layer, not server-side attestation or FIDO2/WebAuthn equivalence. Installation-scoped seal keys
give defense-in-depth against an in-process bug or partial compromise reaching across trust zones; the existing
enrollment-scoped AAD (`logicalKey` includes the installation-scoped local enrollment id) already provided fail-closed
authentication per enrollment even under the previous single app-wide seal key, so this is an incremental hardening,
not a claim of new adversarial isolation.

## Device private key storage tier (`verify`)

The Auth API accepts optional `devicePrivateKeyStorageTier` on enrollment verify. **Semantics for operators and documentation:**

- The **backend does not prove** StrongBox or any tier; it persists the string the mobile app sends. There is **no** Key Attestation validation on the server in the current product.
- The **reference Android app** derives `NONE` / `STANDARD` / `STRONG` from `KeyInfo` after key creation (StrongBox signaled via `isStrongBoxBacked` and/or API 31+ `getSecurityLevel()` as StrongBox), and requests StrongBox at generation when supported. That is honest **client-side** classification using Android APIs; it does **not** create cryptographic proof to Ezkey servers.
- Do **not** market or document Admin-visible tier as “server-verified hardware” or “cryptographically attested” until a future protocol adds verification (e.g. Key Attestation with server-side chain validation).

See **`docs/MOBILE_DEVELOPER_GUIDE.md`** (Device private key storage tier — trust model and proof boundary) and **`docs/CRYPTO.md`**.

## Integration signature verification note

When the mobile app verifies integration-signed bind, verify-result, pending, or respond-result payloads, the
stored `integrationPublicKey` should be treated as canonical verification input. Avoid verification paths that
parse a key and then re-serialize it into a different byte representation before verification. The practical rule is
simple: validate the algorithm tag, store the canonical key material received from the trusted flow, and verify later
signatures against that canonical material rather than against a transformed encoding.

## iOS Summary

iOS (`ios/EzkeyMobile/Crypto/`, issue #152) mirrors the Android module: same method names, wire formats and `EZK_*`
error codes. On a device the enrollment key is a Secure Enclave P-256 key (reported tier `STRONG`, client-reported like
Android); on the **simulator** the app always uses a software key (tier `NONE`), even though the iOS 27 simulator on
Apple Silicon exposes a working Secure Enclave, so a simulator never claims `STRONG`. Wire parity is proven by XCTest and
by the server's own verifier (`POST /api/v1/crypto/validate`: iOS low-S signature accepted, high-S twin rejected).
Not yet proven: Secure Enclave keys and real Face ID / passcode prompts on a physical iPhone, and end-to-end enrollment
against the Auth API (step 5). Sealed secrets (`sealSecret` / `unsealSecret`) are Android-only; iOS stores local secrets
in the Keychain through `react-native-keychain`.

## References

- [`docs/CRYPTO.md`](../../docs/CRYPTO.md)
- [`docs/NATIVE_MODULES.md`](NATIVE_MODULES.md)
- [Android Keystore](https://developer.android.com/privacy-and-security/keystore)
- [Android Key Attestation](https://developer.android.com/privacy-and-security/security-key-attestation)
