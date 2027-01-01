# Ezkey Protocol - Mobile Developer Implementation Guide

> Status: shared repository-level protocol guide for third-party or alternative mobile clients.
> For the Ezkey React Native reference app itself, start with `ezkey_mobile/docs/README.md` and use this guide as the
> shared protocol and cryptography companion, not as the primary product or screen-flow document.

## Executive Summary

Ezkey is a self-hosted, backend-first cryptographic MFA platform. It is not FIDO2, not WebAuthn,
and not a passkey compatibility layer. It uses its own protocol, its own trust boundaries, and a
deliberately explicit backend verification model.

This guide is for developers who want to add Ezkey protocol support to a mobile MFA application,
especially an Android application that can protect device private keys with Android Keystore.
The intended audience is not a casual integrator. It is a developer who wants to implement the
protocol correctly, validate the cryptographic chain end to end, and understand what must be
verified locally on the device.

The Ezkey model is opinionated:

- The backend remains authoritative for state and verification.
- The mobile app participates as a cryptographic device, not as an opaque push client.
- Enrollment and authentication are both cryptographic processes, not just API exchanges.
- One-time proof material and explicit signature validation protect the flow against replay,
  tampering, and accidental protocol drift.

If you are building support for Ezkey in an existing open-source authenticator application, the
main outcome of this document is simple: you should be able to implement `bind`, `verify`,
`pending`, and `respond` correctly, store the right material securely, and validate your work
against a local Docker stack.

This document is a **protocol specification** for mobile clients: HTTP endpoints, JSON field
semantics, canonical signed strings, and verification order. It does **not** prescribe screen
layouts, navigation, or general user experience beyond security-relevant behavior (for example
user-initiated polling). Product UX is intentionally out of scope here.

Application-independent **client behaviour** (decision lock, unknown `respond` outcome, leave-as-deny,
approve-only local confirmation, error presentation) lives in
[`CLIENT_BEHAVIOUR_CONTRACT.md`](CLIENT_BEHAVIOUR_CONTRACT.md) (RFC 2119 MUST/SHOULD/MAY, citing the
mobile state machine and #834 Q-numbers). Read that contract alongside this guide when building a
third-party client.

## Audience And Scope

This guide targets:

- Developers of mobile MFA applications who want to support the Ezkey protocol.
- Android-first implementations that can rely on Android Keystore.
- Implementers who need a concrete protocol guide rather than a product overview.

The Ezkey **reference** app’s product Android OS floor is Android **17+** (API **37**). See
[`ezkey_mobile/docs/MOBILE_ANDROID_PLATFORM_SUPPORT.md`](../ezkey_mobile/docs/MOBILE_ANDROID_PLATFORM_SUPPORT.md).
Third-party clients may choose a different floor; the protocol does not require API 37, but the
reference app’s security posture does.

This guide does not focus on:

- Admin API provisioning workflows.
- iOS secure enclave implementation details.
- Browser-centric or WebAuthn-style models.

### Example wire values: Crypto API (local stack)

JSON examples in this guide sometimes use **short illustrative** strings so the document stays
readable. For **real** Base64 material that matches the same algorithms and wire formats as the
production `SignatureService` paths, use the **Crypto API** shipped with the standard Ezkey
installation (`http://localhost:9090` when using the default local stack). It is a **testing and
diagnostics** surface only (no authentication); see [ENDPOINT.md](ENDPOINT.md) and
[`ezkey-crypto-api/AGENTS.md`](../ezkey-crypto-api/AGENTS.md).

| Need | HTTP | Notes |
|---|---|---|
| Proof token (`randomPart.saltPart`, same as `deviceProofToken`) | `GET /api/v1/crypto/prooftoken` | Response field `proofToken` |
| EC P-256 key pair (PKCS#8 private + SPKI public) | `GET /api/v1/crypto/keypair` | `publicKey` → `devicePublicKey` on verify; `privateKey` for signing |
| ECDSA-SHA256 over UTF-8 (DER, standard Base64) | `POST /api/v1/crypto/sign` | Body `{"data":"<exact string>","privateKey":"<PKCS#8>"}` → response `signature` (use for signing `deviceProofToken|code` on pull, and for the canonical enrollment verify payload) |
| Ed25519 integration key pair | `GET /api/v1/crypto/integration-keypair` | Raw `publicKey` (Base64URL) matches integration wire shape |
| Ed25519 over UTF-8 (signature Base64URL) | `POST /api/v1/crypto/sign-ed25519` | For oracle checks against integration-signed payloads |

**Example: sign `deviceProofToken|code` for `POST .../auth-attempts/pending`** (`CODE` is what the person typed from the initiating screen; requires `curl`, `jq`; stack must be up):

```bash
CRYPTO=http://localhost:9090
CODE=57
TOKEN=$(curl -s "$CRYPTO/api/v1/crypto/prooftoken" | jq -r .proofToken)
KEYS=$(curl -s "$CRYPTO/api/v1/crypto/keypair")
PRIV=$(echo "$KEYS" | jq -r .privateKey)
curl -s -X POST "$CRYPTO/api/v1/crypto/sign" \
  -H "Content-Type: application/json" \
  -d "$(jq -n --arg t "$TOKEN|$CODE" --arg k "$PRIV" '{data:$t,privateKey:$k}')"
```

Use the response `signature` field as `deviceProofTokenSigned` (ECDSA DER, standard Base64). **Do
not** confuse this with JWT: a misleading `eyJ...` prefix is not ECDSA DER.

## Product Positioning In One Page

Ezkey exists for teams that want strong MFA with direct backend control, explicit cryptographic
verification, and self-hosted operational visibility. Its trust anchor is the trusted backend
installation. Its protocol strength comes from cryptographic continuity across enrollment and
authentication.

That continuity matters:

- During enrollment, the device proves possession of the private key corresponding to the public
  key it is binding.
- During authentication, the device does not sign an arbitrary decision. It signs a one-time proof
  token that was delivered in a prior signed pending response.
- The mobile app must verify server-originated integration signatures before trusting what it shows
  to the user.

This is one of the core distinctions from looser push-MFA patterns. The device is not just asked
to approve. It is asked to approve a specific cryptographic flow.

## System Context

This section is intentionally split into two views.

- The first view shows the functional zones of the Ezkey system.
- The second view shows only the primary interaction paths relevant to a mobile implementer.

### View 1 - Functional Zones

```mermaid
flowchart TB
    user[End User]

    subgraph mobile_zone[Mobile Device Zone]
        mobile[Mobile App]
        device_crypto[Device key material\nEC P-256 in Android Keystore]
    end

    subgraph ezkey_zone[Ezkey Backend Zone]
        auth[Auth API\nMobile protocol surface\n:8080]
        integration[Integration API\nBackend integration surface\n:7080]
        core[Ezkey backend state\nand verification]
    end

    subgraph integrator_zone[Integrator Zone]
        backend[Protected backend system]
    end

    subgraph local_validation_zone[Local Validation Zone]
        crypto[Crypto API\nTesting and diagnostics only\n:9090]
    end

    user --> mobile
    mobile --> auth
    mobile --- device_crypto
    auth --> core
    integration --> core
    backend --> integration
    crypto -. local validation .- mobile
```

What this view is meant to clarify:

- The mobile app and its device key material belong to the same functional zone, but they should
  be thought of separately.
- The mobile implementer talks to the Auth API, not directly to the Integration API.
- The integrating backend system talks to the Integration API, which is how auth attempts enter the
  flow.
- The Ezkey backend remains the authoritative holder of state and verification.
- The Crypto API is outside the production trust path and exists only to help local testing and
  diagnostics.

### View 2 - Primary Interaction Paths

```mermaid
flowchart TD
    backend[Protected backend system]
    integration[Integration API]
    auth[Auth API]
    mobile[Mobile app]

    backend -->|create auth attempt| integration
    integration -->|store and manage attempt| auth
    mobile -->|bind / verify / pending / respond| auth
```

What this second view is meant to clarify:

- `bind`, `verify`, `pending`, and `respond` are all implemented against the Auth API.
- The Integration API matters because it creates the authentication attempt consumed later by the
  mobile app.
- The mobile app is not a peer of the integrating backend. Each side uses a different Ezkey API
  surface.

### Roles And Trust Boundaries

- The protected backend system creates authentication attempts through the Integration API.
- The mobile app talks to the Auth API for enrollment and authentication.
- The Auth API is the protocol surface the mobile client must implement.
- The Integration API is conceptually important because it is where the protected backend injects
  the business request that later appears in `pending`.
- The Crypto API is a local validation aid. It is useful for testing and debugging, not as a
  production dependency.

## Protocol Model At A Glance

There are two cryptographic actors in the protocol:

| Actor | Algorithm | Public Key Format | Signature Format | Usage |
|---|---|---|---|---|
| Device | EC P-256 + ECDSA-SHA256 | X.509 SPKI, standard Base64 | ASN.1 DER, standard Base64 | Enrollment verify, authentication respond |
| Integration | Ed25519 | Raw 32 bytes, Base64URL without padding | Raw 64 bytes, Base64URL without padding | Pending signature, respond-result signature |

There are three proof token concepts you must distinguish clearly:

| Token | Lifetime | Produced By | Used In | Purpose |
|---|---|---|---|---|
| `enrollmentProofToken` | Stable for the enrollment flow | Backend | `bind`, enrollment association | Secure enrollment identification, anti-enumeration |
| `deviceProofToken` | Client-generated per pull | Mobile app | `pending` request, signed as `deviceProofToken|code` | Proves freshness and device participation on pull |
| `authAttemptProofToken` | One-time per auth attempt | Backend | `pending` response, `respond` request | Cryptographically binds pending to respond |

## Cryptographic Foundation

### Device-Side Cryptography

The device uses EC P-256 (`secp256r1`) and signs with `SHA256withECDSA`.

- Private key storage: platform keystore.
- Public key wire format: X.509 SubjectPublicKeyInfo, standard Base64.
- Signature wire format: ASN.1 DER, standard Base64.

On Android, the reference implementation uses Android Keystore and requests StrongBox when the
device supports it.

Reference behavior from the Ezkey mobile implementation:

```kotlin
val builder = KeyGenParameterSpec.Builder(
    alias,
    KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
)
  .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
  .setDigests(KeyProperties.DIGEST_SHA256)
  .setUserAuthenticationRequired(false)

if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
  builder.setUnlockedDeviceRequired(true)
}

if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
  builder.setIsStrongBoxBacked(true)
}
```

The reference app's optional protected-approval mode is separate from these key-generation
parameters. It shows a `BiometricPrompt` for strong biometric or device-credential confirmation,
then signs with the enrollment key. Because the key is generated with
`setUserAuthenticationRequired(false)` and signing does not use a
`BiometricPrompt.CryptoObject`, this is app-enforced confirmation on an honest client, not
Keystore-bound biometric signing. The backend receives no cryptographic proof of the local
confirmation step.

Important properties:

- The private key is never exported to JavaScript or application storage.
- The mobile app signs UTF-8 payload bytes.
- The public key exported during enrollment verify is the Base64-encoded SPKI representation.

#### Local secret persistence boundary — current reference app

For third-party mobile clients, this guide does **not** mandate a specific local-secret storage backend beyond the
security properties required by the protocol. However, the current Ezkey React Native reference app is explicit about
its present model:

- the **per-enrollment EC P-256 private key** lives in `Android Keystore`, with `StrongBox` requested when available
- the **`enrollmentProofToken`** and **`integrationPublicKey`** are persisted through the app's secure secret path
- the current implementation does **not** use the enrollment private key itself as a wrapping or unsealing key for
  all other application secrets

This distinction matters. `Android Keystore` / `StrongBox` primarily protect **keys** and key operations. In the
current Android reference app, a separate app-level AES key from `Android Keystore` seals long-lived application
secrets into versioned ciphertext envelopes at rest. That is still a local storage hardening layer, not a claim that
the per-enrollment signing key unwraps all other app secrets or that the backend can attest this protection today.

#### Device private key storage tier — trust model and proof boundary

The optional `devicePrivateKeyStorageTier` field on `POST /api/v1/enrollments/verify` exists so operators can see a **coarse, client-reported** label (`NONE`, `STANDARD`, `STRONG`) in Admin tooling. **The current protocol does not give the backend any independent way to prove that label.**

| Layer | What is true today |
| --- | --- |
| **Server** | Persists and exposes exactly the string the client sends. There is **no** Key Attestation chain validation, no challenge–response attestation, and no cryptographic binding between the tier value and hardware. |
| **Honest mobile client** | Should derive the tier from platform APIs (see below) and send a value consistent with local key creation. |
| **Malicious or compromised client** | Could send an arbitrary `NONE` / `STANDARD` / `STRONG` string; the server would still store it. |

So **`STRONG` means “the client asserted StrongBox-class storage according to its own implementation,” not “the Ezkey backend cryptographically verified StrongBox.”** Align documentation, sales, and pilot expectations with that boundary until a future protocol adds verifiable attestation.

**Reference Android behavior (honest client):** At key generation, the app requests StrongBox when the API allows (`setIsStrongBoxBacked(true)`), catching `StrongBoxUnavailableException` and continuing without StrongBox when the device cannot satisfy the request. For reporting, the tier is derived from `KeyInfo` after the key exists: treat as StrongBox-tier when Android reports StrongBox via `isStrongBoxBacked` **or** (API 31+) `getSecurityLevel()` equals `SECURITY_LEVEL_STRONG_BOX`; otherwise map secure hardware to `STANDARD`, else `NONE`. That follows the platform’s own descriptors; it still does not create server-side proof.

**Reference iOS behavior (honest client):** a Secure Enclave key reports `STRONG` (dedicated coprocessor, the counterpart of StrongBox); the simulator always uses a software key and reports `NONE`. The tier is derived from a kind tag stored with the key, never guessed. If Secure Enclave generation fails on a device, key generation fails (no silent software downgrade). Still client-reported, like Android.

**Future hardening (not implemented):** [Android Key Attestation](https://developer.android.com/privacy-and-security/security-key-attestation) (or an equivalent verified signal) could allow the backend to validate hardware claims. Until then, treat tier as **informational client telemetry**, not a server-audited security property.

#### Trust model boundary — no end-to-end PKI/CA chain

Ezkey does not provide an end-to-end PKI/CA certificate chain. The self-hosted backend is the
trust anchor by design. There is no independent certificate authority that validates the identity
of the Ezkey server to the mobile device via a verifiable chain of certificates.

Trust in the backend rests on the fact that it is *your* backend — installed, operated, and
controlled by your organization. This is a deliberate design choice, consistent with the
self-hosting model, and a known limitation:

- A malicious or compromised backend could present a valid integration key without the mobile
  client having an independent way to verify the server's organizational identity beyond TLS.
- Operators should ensure standard TLS certificate hygiene for the Auth API endpoint.
- Future protocol evolution may add a verifiable attestation path (e.g., Key Attestation chain
  validated server-side), but this is not part of the current protocol.

**Signature scope (verify):** `devicePrivateKeyStorageTier` is **not** included in the ECDSA payload. The server validates `enrollmentProofTokenSigned` against the **canonical verify device payload** (UTF-8 bytes): `{enrollmentProofToken}|{enrollmentId}|{challengeResponse}|{devicePublicKey}|{deviceKeyAlgorithm}`. The tier is sent in the same JSON body but is **outside** that signed message, so its integrity is **not** cryptographically bound to the device signature. See [ENROLLMENT_SIGNATURE_PAYLOAD.md](ENROLLMENT_SIGNATURE_PAYLOAD.md).

### Integration-Side Cryptography

The integration side uses Ed25519.

- Public key wire format: raw 32 bytes, Base64URL without padding.
- Signature wire format: raw 64 bytes, Base64URL without padding.
- Payload signing uses exact UTF-8 bytes.

The Android reference implementation reconstructs an RFC 8410-style SPKI wrapper from the raw
32-byte public key before verifying with JCA Ed25519.

Reference behavior:

```kotlin
val pubRaw = decodeFlexibleBase64ToBytes(publicKeyBase64) ?: return false
val sigRaw = decodeFlexibleBase64ToBytes(signatureBase64) ?: return false
if (pubRaw.size != 32 || sigRaw.size != 64) {
  return false
}
val spki = rawPublicKeyToSpki(pubRaw)
val publicKey = KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(spki))
val signature = Signature.getInstance("Ed25519")
signature.initVerify(publicKey)
signature.update(data.toByteArray(StandardCharsets.UTF_8))
return signature.verify(sigRaw)
```

### Canonical Payload Rules

Ezkey depends on exact payload construction. If your payload builder differs from the server, your
signatures will not verify.

General rules:

- Use UTF-8 for all payload bytes.
- Use the separator `|` exactly, with no surrounding spaces.
- Use lowercase literals `true` and `false`.
- Apply Unicode NFC normalization only to user-facing text fields that can contain accents (the
  result `message`).
- Do not normalize proof tokens.

## Enrollment Workflow

Enrollment is a two-phase flow:

1. `bind`
2. `verify`

State model:

```mermaid
stateDiagram-v2
    [*] --> CREATED
    CREATED --> BOUND: bind
    BOUND --> VERIFIED: verify
```

### Sequence Overview

```mermaid
sequenceDiagram
    participant Mobile as Mobile App
    participant Auth as Auth API

    Mobile->>Auth: POST /api/v1/enrollments/bind\n(enrollmentProofToken)
    Auth-->>Mobile: enrollment metadata + integrationPublicKey
    Mobile->>Mobile: Generate EC P-256 key pair in Android Keystore
    Mobile->>Mobile: Sign canonical verify payload with device private key
    Mobile->>Auth: POST /api/v1/enrollments/verify\n(enrollmentId, challengeResponse, devicePublicKey, deviceKeyAlgorithm, enrollmentProofTokenSigned, devicePrivateKeyStorageTier?)
    Auth-->>Mobile: { active: true }
```

### Phase 1 - Bind

Endpoint:

```http
POST /api/v1/enrollments/bind
```

Request body:

```json
{
  "enrollmentProofToken": "abc123-def456-ghi789"
}
```

Primary request fields:

| Field | Type | Required | Meaning |
|---|---|---|---|
| `enrollmentProofToken` | string | Yes | Permanent proof token associated with the enrollment |

The bind request is the proof token. The response returns `enrollmentId`, which later verify, pending, and signed payloads use (ADR-0019). Integration display names in the response come from the single name and description stored on the integration record (no bind-time locale negotiation). A future product iteration could introduce locale-aware integration copy and API support; that is not part of the current protocol.

Successful response:

```json
{
  "enrollmentId": 456,
  "enrollmentProofToken": "abc123-def456-ghi789",
  "integrationPublicKey": "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
  "integrationKeyAlgorithm": "ed25519",
  "integrationName": "Acme Bank",
  "integrationDescription": "Acme Bank provides secure online banking services.",
  "enrollmentName": "John's Android",
  "enrollmentBindPayloadSignedByIntegration": "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
}
```

The integration signs `enrollmentBindPayloadSignedByIntegration` over the canonical bind payload (see [ENROLLMENT_SIGNATURE_PAYLOAD.md](ENROLLMENT_SIGNATURE_PAYLOAD.md)). After confirming `integrationKeyAlgorithm` is `ed25519`, the mobile app **must** verify this Ed25519 signature with `integrationPublicKey` before trusting the bind response or storing the integration key for pending/respond verification.

Critical response fields:

| Field | Meaning | Device handling |
|---|---|---|
| `integrationPublicKey` | Ed25519 public key, raw 32 bytes, Base64URL without padding | Store for later verification of pending and result signatures; verify `enrollmentBindPayloadSignedByIntegration` against this key first |
| `integrationKeyAlgorithm` | Required string; phase 1 is exactly `ed25519` (lowercase) | **Validate** before decoding `integrationPublicKey` or verifying the bind signature. If the value is missing or not `ed25519`, **abort enrollment** (fail closed). See [CRYPTO.md](CRYPTO.md) and [ENDPOINT.md](ENDPOINT.md). Reference implementation: [`ezkey_mobile/app/utils/integrationKeyAlgorithm.ts`](../ezkey_mobile/app/utils/integrationKeyAlgorithm.ts) |
| `enrollmentProofToken` | Enrollment proof token | Store in secure storage |
| `enrollmentName` | Human label for the enrollment | Optional display metadata |

Implementation note:

The reference React Native app (`ezkey_mobile`) models `integrationKeyAlgorithm` on the bind
response type (`integrationKeyAlgorithm: 'ed25519'`) and runs a fail-closed check immediately after
`POST .../bind`, before building the canonical bind payload or verifying
`enrollmentBindPayloadSignedByIntegration`. Third-party clients should follow the same order:
validate algorithm, then verify the integration signature. Other Ezkey mobile codebases may lag;
do not treat omission of this check elsewhere as a protocol relaxation.

What the mobile app should store after `bind`:

- `enrollmentId`
- `enrollmentProofToken`
- `integrationPublicKey`
- integration display metadata if useful in UI

After `verify`, also persist the `devicePrivateKeyStorageTier` value you sent (if any) so the app can show consistent local posture and support future UX.

Recommended storage split:

- Secure storage: `enrollmentProofToken`, integration verification material if your threat model
  treats it as sensitive, device-local aliases.
- App metadata storage: `enrollmentName`, `integrationName`, non-sensitive labels.

### Phase 2 - Verify

Endpoint:

```http
POST /api/v1/enrollments/verify
```

Before this call, the mobile app must:

1. Generate a device key pair in Android Keystore.
2. Export the device public key as SPKI Base64.
3. Build the canonical verify device payload (see [ENROLLMENT_SIGNATURE_PAYLOAD.md](ENROLLMENT_SIGNATURE_PAYLOAD.md)): `{enrollmentProofToken}|{enrollmentId}|{challengeResponse}|{devicePublicKey}|{deviceKeyAlgorithm}` (UTF-8), then sign that string with the device private key. Optional `devicePrivateKeyStorageTier` is **not** part of the signed message — see **Device private key storage tier — trust model and proof boundary**.

Request body:

```json
{
  "enrollmentId": 456,
  "challengeResponse": 987654,
  "devicePublicKey": "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
  "enrollmentProofTokenSigned": "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
  "devicePrivateKeyStorageTier": "STANDARD"
}
```

`devicePrivateKeyStorageTier` is optional. When sent, it must be exactly `NONE`, `STANDARD`, or `STRONG`. The server persists it and exposes it in the Admin API for operators. **The backend relies entirely on the mobile client for this value** — there is no Key Attestation or other server-side verification in the current protocol; see **Device private key storage tier — trust model and proof boundary** above. Typical mapping on Android (honest client): `NONE` when the key is not in hardware-backed Keystore (e.g. emulators or software-only paths); `STANDARD` for Android Keystore secure hardware without StrongBox-tier classification; `STRONG` when the platform reports StrongBox via `KeyInfo` as described there. Future iOS clients can map Keychain and Secure Enclave into `STANDARD` / `STRONG` without renaming the wire values.

Field semantics:

| Field | Type | Required | Notes |
|---|---|---|---|
| `enrollmentId` | number | Yes | Enrollment identifier |
| `challengeResponse` | number | Yes | Mandatory six-digit numeric challenge shown during enrollment setup |
| `devicePublicKey` | string | Yes | SPKI Base64 for the generated EC P-256 public key |
| `deviceKeyAlgorithm` | string | Yes | Device key algorithm token; only `ec-p256`. Signed as the last segment of the verify payload; a missing or unknown value is refused with 400 (#1165) |
| `enrollmentProofTokenSigned` | string | Yes | ECDSA DER Base64 signature over the canonical verify payload (UTF-8): `{enrollmentProofToken}\|{enrollmentId}\|{challengeResponse}\|{devicePublicKey}\|{deviceKeyAlgorithm}`; does **not** cover `devicePrivateKeyStorageTier` or other JSON fields |
| `devicePrivateKeyStorageTier` | string | No | `NONE`, `STANDARD`, or `STRONG` — client-reported tier; **not** included in the proof-token signature; omit for legacy clients |

Successful response:

```json
{
  "active": true,
  "enrollmentVerifyMessage": "Enrollment verified successfully",
  "enrollmentVerifyPayloadSignedByIntegration": "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
}
```

The integration signs `enrollmentVerifyPayloadSignedByIntegration` over the canonical verify-result payload (see [ENROLLMENT_SIGNATURE_PAYLOAD.md](ENROLLMENT_SIGNATURE_PAYLOAD.md)). The mobile app **must** verify this Ed25519 signature with the integration public key from bind before treating enrollment as complete.

At this point, the enrollment is cryptographically bound to the device key pair.

The `challengeResponse` is not optional in the current Ezkey enrollment protocol. A correct mobile
implementation must collect the six-digit challenge shown during setup and send it on every
`verify` request.

### Enrollment Implementation Notes

- Do not invent your own key format for `devicePublicKey`. It must be the standard Base64-encoded
  X.509 SPKI bytes of the EC P-256 public key.
- Do not sign JSON. Sign the canonical verify device UTF-8 string (see [ENROLLMENT_SIGNATURE_PAYLOAD.md](ENROLLMENT_SIGNATURE_PAYLOAD.md)), not the HTTP body.
- Do not assume `devicePrivateKeyStorageTier` is integrity-protected by `enrollmentProofTokenSigned`; it is a separate JSON field. To bind tier to the device key cryptographically would require a protocol change (e.g. extended signed payload).
- Treat a verify failure as terminal for that enrollment flow unless the server explicitly supports
  recovery for the specific error.

## Authentication Workflow

Authentication is a chained flow across two backend surfaces:

1. The protected backend creates an auth attempt through the Integration API.
2. The person reads the attempt's code on the initiating screen and types it into the mobile app, which retrieves that attempt through the Auth API.
3. The mobile app responds through the Auth API.

The mobile client implements only steps 2 and 3 directly, but must understand step 1 because the
pending response originates from that backend-created attempt.

### High-Level Sequence

```mermaid
sequenceDiagram
    participant Backend as Protected Backend
    participant Integration as Integration API
    participant Mobile as Mobile App
    participant Auth as Auth API

    Backend->>Integration: POST /api/v1/auth-attempts
    Integration-->>Backend: authAttemptId, expiresAt, challenge info
    Mobile->>Auth: POST /api/v1/auth-attempts/pending\n(enrollmentProofToken, deviceProofToken, deviceProofTokenSigned over token|code, code)
    Auth-->>Mobile: 204 No Content (no live attempt carries the code) OR pending response with integration signature
    Mobile->>Mobile: Verify integration signature over canonical pending payload
    Mobile->>Mobile: Show approval UI
    Mobile->>Mobile: Sign canonical respond payload with device private key
    Mobile->>Auth: POST /api/v1/auth-attempts/respond
    Auth-->>Mobile: result + integration signature
    Mobile->>Mobile: Verify integration signature over returned result payload
```

### User-Initiated Pull Model

Ezkey's `pending` flow is intentionally user-initiated, and the code selects the attempt.

- The mobile app pulls only when the person types the code shown on the initiating screen. There
  is no code-less pull.
- The mobile app should not background-poll every few seconds as a default behavior.
- This is not just a UX preference. It is part of the product posture against blind push-approval
  patterns and push fatigue.

### Step 1 - Pending

Endpoint:

```http
POST /api/v1/auth-attempts/pending
```

Request body:

```json
{
  "enrollmentId": 456,
  "enrollmentProofToken": "EZK-ABC123-DEF456",
  "deviceProofToken": "abc123-def456-ghi789",
  "deviceProofTokenSigned": "<ECDSA-SHA256 DER signature over deviceProofToken|code, standard Base64 — see Crypto API example above>",
  "authAttemptChallengeResponse": 57
}
```

Field semantics:

| Field | Type | Required | Notes |
|---|---|---|---|
| `enrollmentId` | number | Yes in current API contract | Enrollment identifier |
| `enrollmentProofToken` | string | Yes | Permanent token for secure enrollment association |
| `deviceProofToken` | string | Yes | Client-generated proof token for this poll cycle, using the same wire format as the backend proof-token generator |
| `deviceProofTokenSigned` | string | Yes | ECDSA-SHA256 over `deviceProofToken|code` (UTF-8, code in decimal), ASN.1 DER, standard Base64 — generate a real value with `POST /api/v1/crypto/sign` on the local Crypto API |
| `authAttemptChallengeResponse` | number | Yes | The code the person typed (2 to 6 digits). It selects the live `PENDING` attempt of the enrollment that holds it |

#### Generating `deviceProofToken`

The current reference mobile implementation now aligns with the backend proof-token generator.
Build `deviceProofToken` as:

- 32 random bytes for the main token body
- 16 random bytes for the salt
- URL-safe Base64 without padding for each part
- final wire format: `randomPart.saltPart`

This matches the backend proof-token structure and is generated from the platform CSPRNG in the
native mobile layer. Sign `deviceProofToken|code` with the device private key.

A client that scans the sign-in QR (#1892) sends `authAttemptSelector` and signs
`deviceProofToken|code|selector` instead; the answer is then signed as
`proofToken|authAttemptId|code|eligible`. Strings and verification rules:
[`AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md`](AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md); a client that never scans
is unaffected.

You may reuse the same signed `deviceProofToken|code` on subsequent pulls if the server returned
`204 No Content`. Once a pending request is claimed with `200 OK`, treat that proof token as consumed and
generate a new one for future polls.

Possible responses:

- `204 No Content`: no live attempt of this enrollment carries the code.
- `200 OK`: the attempt that carries the code exists and must be processed.

Example `200 OK` response:

```json
{
  "authAttemptId": 123,
  "authAttemptProofToken": "abc123-def456-ghi789",
  "authAttemptProofTokenSignedByIntegration": "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
}
```

Critical response fields:

| Field | Meaning | Mandatory client action |
|---|---|---|
| `authAttemptId` | Attempt identifier | Persist until respond completes |
| `authAttemptProofToken` | One-time attempt token | Use later when building the respond payload |
| `authAttemptProofTokenSignedByIntegration` | Integration signature over the pending payload | Verify before trusting the response |

### Canonical Pending Payload

The mobile app must verify this exact payload:

```text
{proofToken}|{authAttemptId}|{code}
```

Rules:

- `authAttemptId` is the decimal id of the response; `code` is the decimal code the device sent.
- One format only: no version tag, no reserved segments.

Example:

```text
abc123token|42|57
```

The device signs the request side as `{deviceProofToken}|{code}`. Both strings are specified in
[`AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md`](AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md).

Pending verification flow:

```mermaid
flowchart TD
  response[Pending response received]
  build[Build canonical pending payload]
  decode[Decode integration public key and signature]
  verify[Verify Ed25519 signature]
  trust[Display approval screen]
  reject[Reject pending response]

    response --> build --> decode --> verify
    verify -->|valid| trust
    verify -->|invalid| reject
```

If verification fails, reject the pending response. Do not show it as trustworthy approval content.

### Step 2 - Respond

Endpoint:

```http
POST /api/v1/auth-attempts/respond
```

The device does not sign the enrollment proof token here. It signs the one-time
`authAttemptProofToken` received during `pending`.

> **Cryptographic chain — pending → respond.** The `authAttemptProofToken` is not a generic
> session identifier. It is the exact material signed in `respond`. A valid `respond` can only be
> constructed by a client that genuinely received this token in the `pending` response: the two
> steps are cryptographically linked, not just sequentially ordered. A device that never called
> `pending` — or whose `pending` call was rejected — cannot produce a signature that the backend
> will accept.

Canonical respond payload:

```text
{proofToken}|{accepted}
```

Examples:

```text
abc123token|true
abc123token|false
```

Request body:

```json
{
  "authAttemptId": 123,
  "authAttemptAccepted": true,
  "authAttemptProofTokenSignedByDevice": "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
  "authAttemptChallengeResponse": 57
}
```

Field semantics:

| Field | Type | Required | Notes |
|---|---|---|---|
| `authAttemptId` | number | Yes | Attempt being answered |
| `authAttemptAccepted` | boolean | Yes | User decision |
| `authAttemptProofTokenSignedByDevice` | string | Yes | Device ECDSA signature over `{proofToken}|{accepted}` |
| `authAttemptChallengeResponse` | number | On approval | Every approval sends the code that selected the attempt; a denial needs none |

Successful response:

```json
{
  "authAttemptId": 123,
  "authAttemptResult": "APPROVED",
  "authAttemptMessage": "Auth attempt completed",
  "authAttemptProofTokenResultSignedByIntegration": "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
}
```

### Canonical Respond-Result Payload

The Auth API signs the result so the mobile app can detect tampering of the displayed outcome.

Canonical result payload:

```text
{proofToken}|{authAttemptId}|{result}|{message}
```

Example:

```text
abc123token|456|APPROVED|Auth attempt completed
```

Rules:

- `proofToken` is the same `authAttemptProofToken` obtained during `pending`.
- `authAttemptId` is the decimal attempt identifier.
- `result` is one of `APPROVED`, `DENIED`, `FAILED`, `EXPIRED`.
- `message` becomes an empty string if null and is NFC-normalized.

This verification is mandatory for a correct high-security Ezkey client.

### Failure Semantics

Ezkey treats failed validation strictly.

- If the device signature is invalid before ownership proof, the backend returns **409**
  `auth-attempt-state-conflict` with **no** status transition (#912).
- If the challenge response is wrong **after** a valid device signature on accept, the attempt may
  become `INVALID` and the signed body result is `FAILED`.
- There is no optimistic retry assumption for the same attempt once a decision was sent or the
  outcome became unknown.

Client implication (see also [`CLIENT_BEHAVIOUR_CONTRACT.md`](CLIENT_BEHAVIOUR_CONTRACT.md) §2 / **Q10**):

- Do **not** build UX that assumes the user can retry `respond` on the same attempt after the HTTP
  call was sent.
- A `respond` with **no HTTP response** (timeout / transport cut) is an **UNKNOWN** outcome: lock
  the `authAttemptId`, never send a second decision, point the user at the integrating application
  (**Q10**).
- Ambiguous **5xx** after `respond` was sent **SHOULD** use the same UNKNOWN posture (**extension
  of Q10**). **503** `integration-signing-unavailable` remains **retryable**, but a retry **may**
  return terminal **409** (for example wrong challenge already committed `INVALID` before signing
  failed). Do not treat 503 as proof that nothing was committed.
- After send, classified **4xx** / **429** with a body keep catalog retryability (not UNKNOWN).
- **Known gap:** the React Native reference app does not lock on ambiguous 5xx after `respond`
  was sent (#1052 plan). The Dart SDK (`ezkey_dart` 0.3.0, #1068) does: lost transport and
  ambiguous 5xx become `EzkeyRespondOutcomeUnknownException` with the attempt locked.
- Surface final failures clearly and let the integrating system initiate a new auth attempt.

## Request And Response Canonicalization Checklist

Use this checklist during implementation:

- UTF-8 everywhere for signed payload bytes.
- `|` as the only separator.
- Lowercase `true` and `false`.
- NFC normalization only for the result `message`.
- ECDSA signatures are DER + standard Base64.
- Ed25519 signatures are raw 64-byte values + Base64URL without padding on the wire.
- Integration public keys are raw 32-byte values + Base64URL without padding on the wire.

## Android Implementation Guidance

### Key Alias Strategy

Use a stable per-enrollment alias, for example:

```text
ezkey_enrollment_{enrollmentId}
```

This matches the reference implementation and keeps the device keystore model easy to reason about.

### Minimal Android Signing Flow

```kotlin
val signature = Signature.getInstance("SHA256withECDSA")
signature.initSign(privateKey)
signature.update(payload.toByteArray(StandardCharsets.UTF_8))
val signatureBytes = signature.sign()
val base64Der = Base64.encodeToString(signatureBytes, Base64.NO_WRAP)
```

### Storage Guidance

Recommended secure storage split for Android:

| Material | Recommended Storage |
|---|---|
| Device private key | Android Keystore only |
| `enrollmentProofToken` | Secure storage |
| `integrationPublicKey` | Secure or app storage depending on threat model |
| Enrollment metadata | App storage |
| Temporary `authAttemptProofToken` | In-memory or encrypted local state until respond completes |

## Error Handling Expectations

Auth API error responses use RFC 9457 Problem Details for HTTP `4xx` and `5xx` failures.

Stable `type` URIs for origin errors are under **`https://ezkey.io/problems/`** (Auth catalog
`https://ezkey.io/problems/auth/…`, plus
`https://ezkey.io/problems/system/audit-chain-heartbeat-degraded`).

**One rule for end-user presentation:** branch on HTTP **status** and problem **`type`**. **Never
display** `detail` or `title` verbatim to end users — map `type` to local / localized copy. Use
`detail` only in logs or diagnostics. See [`CLIENT_BEHAVIOUR_CONTRACT.md`](CLIENT_BEHAVIOUR_CONTRACT.md)
§7.

When Auth is reached through an edge/WAF that returns Problem Details **before** origin, that is
an **edge** contract, not Auth API. Do not show edge `detail` as a protocol error. Do not retry
schema-block responses that advertise non-retryable. A well-formed client must not send a
schema-invalid body.

Client guidance:

- Treat `204 No Content` from `pending` as a success case with no pending attempt.
- Treat `200 OK` from `respond` as transport success, then inspect `authAttemptResult` and verify
  `authAttemptProofTokenResultSignedByIntegration`.
- Branch primarily on HTTP status and stable **Ezkey** problem `type` (`https://ezkey.io/problems/…`),
  not on free-form human message text.
- If `type` is missing or is not under `https://ezkey.io/problems/`, use a generic local
  “request failed / installation unreachable” string. Operator reading of origin vs edge shapes:
  [`docs/cloudflare/auth-api-schema-validation.md`](cloudflare/auth-api-schema-validation.md)
  § Reading responses.

### Auth API problem types (full catalog)

Twenty stable types from `AuthApiProblemCatalog` (Auth API). Client action is behavioural
guidance for authenticator UIs; always prefer local copy keyed by `type`.

| `type` suffix (under `https://ezkey.io/problems/` unless noted) | HTTP | Client action | SDK (`EzkeyProblemKind`) |
| --- | --- | --- | --- |
| `auth/resource-not-found` | 404 | Generic not-found / unreachable; do not enumerate | `resourceNotFound` |
| `auth/method-not-allowed` | 405 | Treat as client bug / unreachable; respect `Allow` if present | `methodNotAllowed` |
| `auth/enrollment-already-bound` | 409 | Invitation consumed; stop bind | `enrollmentAlreadyBound` |
| `auth/enrollment-binding-failed` | 400 | Bad invitation; allow re-scan | `enrollmentBindingFailed` |
| `auth/enrollment-invitation-expired` | 400 | Invitation expired; new QR required | `enrollmentInvitationExpired` |
| `auth/enrollment-not-available` | 400 | Invitation unusable | `enrollmentNotAvailable` |
| `auth/enrollment-integration-not-found` | 404 | Configuration issue; do not retry blindly | `enrollmentIntegrationNotFound` |
| `auth/enrollment-verify-failed` | 400 | Verify rejected; invitation may be dead | `enrollmentVerifyFailed` |
| `auth/enrollment-instance-info-failed` | 400 | Branding fetch failed; enrollment may still be valid | `enrollmentInstanceInfoFailed` |
| `auth/enrollment-state-conflict` | 409 | Enrollment lifecycle forbids operation | `enrollmentStateConflict` |
| `auth/auth-attempt-binding-failed` | 400 | Pending/respond proof rejected | `authAttemptBindingFailed` |
| `auth/auth-attempt-state-conflict` | 409 | Attempt no longer actionable; Back only (**Q8**) | `authAttemptStateConflict` |
| `auth/auth-attempt-expired` | 409 | Expired; Back only (**Q8** / #895) | `authAttemptExpired` |
| `auth/auth-attempt-respond-failed` | 400† | Respond could not be processed; do not assume retry | `authAttemptRespondFailed` |
| `auth/integration-signing-unavailable` | 503 | Retryable (#844); a retry may return terminal **409** (e.g. `INVALID` already committed) | `integrationSigningUnavailable` |
| `auth/validation-failed` | 400 | Fix request fields | `validationFailed` |
| `auth/invalid-request-body` | 400 | Fix JSON body | `validationFailed` |
| `auth/unsupported-protocol-generation` | 400 | Nothing was recorded; do not retry. Compare `supportedGenerations` with your own generation: all lower, the server must be updated; all higher, the app must be updated ([`ENDPOINT.md`](ENDPOINT.md#protocol-generation)) | `unsupportedProtocolGeneration` |
| `auth/internal-error` | 500 | Generic failure; after `respond` was sent, treat as UNKNOWN (extension of Q10). `EzkeyAuthenticator` locks and throws `EzkeyRespondOutcomeUnknownException`. `EzkeyApiException.retryable` stays true for callers that handle the HTTP error themselves | `internalError` |
| `system/audit-chain-heartbeat-degraded` | 503 | Retry later (`Retry-After`); new pending claims blocked | `auditChainDegraded` |

† `auth-attempt-respond-failed` is in the catalog; no dedicated handler emits it on current `main` —
if observed, treat as a non-retryable respond failure.

**HTTP 429** on Auth device POSTs uses an **empty body** (filter), not a catalog `type`. Clients
**SHOULD** honour `Retry-After` and use generic rate-limit copy.

All 20 catalog types map to an `EzkeyProblemKind` in `ezkey_dart` (#1068, #2036), including
`resourceNotFound` and `methodNotAllowed`.

## Local Validation With Docker

### Recommended Local Setup

Start the standard local stack from the repository root:

```bash
./ezkey-tests/clean-start.sh
```

Recommended direct ports for protocol validation:

| Surface | Direct Local URL |
|---|---|
| Auth API | `http://localhost:8080` |
| Integration API | `http://localhost:7080` |
| Admin API | `http://localhost:9080` |
| Crypto API | `http://localhost:9090` |

Swagger and OpenAPI references:

- Auth API: `http://localhost:8080/swagger-ui/index.html`
- Integration API: `http://localhost:7080/swagger-ui/index.html`
- Admin API: `http://localhost:9080/swagger-ui/index.html`
- Crypto API: `http://localhost:9090/swagger-ui/index.html`

The stack may also expose Caddy proxy ports (`18080`, `17080`, `19080`), but direct ports are the
default choice for day-to-day protocol testing.

### Crypto API Usage For Validation

The Crypto API is useful for fixture generation and debugging. For **curl workflows** that produce
real `deviceProofToken` / `deviceProofTokenSigned` and related wire values, see **Example wire
values: Crypto API** at the top of this guide.

Helpful endpoints:

| Endpoint | Purpose |
|---|---|
| `GET /api/v1/crypto/prooftoken` | Generate test proof tokens |
| `GET /api/v1/crypto/keypair` | Generate EC P-256 test key pairs |
| `GET /api/v1/crypto/integration-keypair` | Generate Ed25519 integration test keys |
| `POST /api/v1/crypto/sign` | Sign a payload for diagnostics |
| `POST /api/v1/crypto/validate` | Validate a signature |

### Step-By-Step Manual Validation

Use the Bruno collection under `bruno/` (see [`bruno/README.md`](../bruno/README.md)).

Minimum useful sequence:

1. Create or retrieve an enrollment through the admin flow so you have `enrollmentId` and
   `enrollmentProofToken`.
2. Call `POST /api/v1/enrollments/bind`.
3. Generate a device key pair and sign the canonical enrollment verify device payload (see [ENROLLMENT_SIGNATURE_PAYLOAD.md](ENROLLMENT_SIGNATURE_PAYLOAD.md)).
4. Call `POST /api/v1/enrollments/verify`.
5. Create an auth attempt from the backend side through the Integration API.
6. Call `POST /api/v1/auth-attempts/pending` from the mobile side.
7. Verify the returned Ed25519 integration signature locally.
8. Call `POST /api/v1/auth-attempts/respond` using the device signature over the one-time auth
   attempt proof token.
9. Verify the integration signature in the response result payload.

Relevant Bruno folders:

- `bruno/enrollments-auth/`
- `bruno/auth-attempts-auth/`
- `bruno/auth-attempts-integration-api/`
- `bruno/crypto/`

## Reference Implementation Pointers

Use these repository files as the normative implementation references alongside this guide:

- `docs/CLIENT_BEHAVIOUR_CONTRACT.md` (MUST/SHOULD/MAY client behaviour)
- `docs/CRYPTO.md`
- `docs/AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md`
- `docs/ENDPOINT.md`
- `ezkey_mobile/docs/MOBILE_APP_STATE_MACHINE.md` (reference-app FSM)
- `ezkey_mobile/android/app/src/main/java/org/ezkey/mobile/crypto/EzkeyCryptoModule.kt`
- `ezkey_mobile/android/app/src/main/java/org/ezkey/mobile/crypto/IntegrationKeyVerifier.kt`
- `ezkey-demo-device/src/main/java/org/ezkey/demo/device/service/DeviceCryptoService.java`

## Common Implementation Mistakes

Avoid these mistakes:

- Signing `enrollmentProofToken` during `respond`. The correct token is `authAttemptProofToken`.
- Treating the integration public key as an EC public key. It is Ed25519 raw 32-byte material.
- Treating the integration signature as DER. It is raw 64-byte Ed25519 output.
- Building UI around `integrationLogo` or other legacy logo fields. Integration branding in the
  current product is **name and description** only; logo-style fields are not part of the minimal
  protocol and should be ignored in new clients (see [`ezkey_mobile/AGENTS.md`](../ezkey_mobile/AGENTS.md)).
- Forgetting NFC normalization on the respond-result message before verifying its signature.
- Normalizing proof tokens. Do not normalize them.
- Assuming `pending` should run as aggressive background polling.
- Displaying the result of `respond` without verifying the returned integration signature.

## Implementation Checklist

Before calling your implementation complete, verify all of the following:

- You generate and store the device private key in Android Keystore.
- You export the device public key as SPKI Base64.
- You sign the canonical enrollment verify device payload for enrollment verify (not the raw proof token alone).
- You generate and sign a `deviceProofToken` for pending.
- You verify `authAttemptProofTokenSignedByIntegration` before trusting pending content.
- You build the canonical respond payload as `{proofToken}|{accepted}`.
- You verify `authAttemptProofTokenResultSignedByIntegration` before trusting the returned result.
- You handle `204 No Content` on pending as a valid no-work state.
- You do not assume retries on the same failed auth attempt.

## Final Notes

Ezkey is intentionally narrow and explicit. That is a feature, not a limitation. A correct client
implementation should favor protocol fidelity over clever abstraction.

If you are implementing Ezkey support in an existing mobile authenticator, the fastest route to
confidence is:

1. Implement the canonical payload builders first.
2. Implement Ed25519 verification and ECDSA signing exactly once and test them thoroughly.
3. Validate the whole flow against the local Docker stack before optimizing UX.

That order keeps the protocol correct before it becomes polished.
