# Auth attempt signature payload (canonical format)

This document defines the canonical payload format used when signing or verifying auth attempt Pending (request and response) and Respond messages. Backend (ezkey-core), demo device (ezkey-demo-device), and the mobile app (ezkey_mobile) must all build and verify payloads identically.

Enrollment bind and verify use a separate spec: [ENROLLMENT_SIGNATURE_PAYLOAD.md](ENROLLMENT_SIGNATURE_PAYLOAD.md).

## Encoding

- **Character encoding**: UTF-8. The payload string is encoded as UTF-8 bytes for hashing/signing.
- **Text normalization**: Unicode NFC (Canonical Composition), per Unicode Standard Annex #15 (UAX #15). Applied to user-facing text fields that can contain accents: the Respond **result** `message` (`authAttemptMessage`). The proof tokens, the code and the literals `"true"`/`"false"` are ASCII and are not normalized.

## Typed and scanned strings (#1892)

Four of the strings below exist in a typed form and a scanned form. **One string is verified per request, chosen by the fields present, and there is no fallback:** a request that carries the scanned field is verified against the scanned string only, and a typed request against the typed string only. The mode of an approval is the mode of the string that verified, never a field read separately. The four typed strings and their builders are unchanged; the scanned and automatic strings have their own builders (`buildScannedPendingRequestPayload`, `buildScannedPendingPayload`, `buildAutoRespondPayload`). The selector is hashed as its 22-character ASCII string, never decoded, so every client hashes the same bytes.

## Pending request (device signs)

**Payload to sign:** `{deviceProofToken}|{code}`

- **Separator**: Single character `|` (U+007C). No spaces.
- **deviceProofToken**: The fresh random token the device generated for this pull (unchanged).
- **code**: The challenge code the person typed from the initiating screen (2 to 6 digits), as a decimal integer with no padding or sign. It is the JSON field `authAttemptChallengeResponse` of the same request, which the server checks against the signed value.

**Example:** `devTok9f2|57`.

The device signs with its EC P-256 key (ECDSA-SHA256, DER, Base64). The server selects the live `PENDING` attempt of the enrollment that holds this code, or answers `204`.

### Scanned pending request (device signs)

**Payload to sign:** `{deviceProofToken}|{code}|{selector}`, sent with the JSON field `authAttemptSelector`.

- **routeHint** is used only for [local key selection](QR_SIGN_IN.md#wire-format-and-cross-reader-fixture). It adds no field to a signature, the pull request body or enrollment bind.
- **selector**: the 22 characters of `[A-Za-z0-9_-]` taken from the QR text `EZKA2|<routeHint>|<code>|<selector>|<authUrl>`. Any other shape is a validation 400 before any proof or database read.

**Example:** `devTok9f2|57|q3JtU1b7x0V2m9aKd8s4Zw`.

The server selects the live attempt whose code **and** selector hash match, or answers `204` (a wrong selector and a second scan of the same QR look alike).

## Pending response (integration signs)

**Payload to sign:** `{proofToken}|{authAttemptId}|{code}`

- **Separator**: Single character `|` (U+007C). No spaces.
- **proofToken**: The auth attempt proof token value (unchanged).
- **authAttemptId**: Decimal attempt id, matching the JSON field `authAttemptId`.
- **code**: The decimal code the device sent, bound back so the answer proves the integration key holder saw this exact selection.

**Example:** `abc123token|42|57`.

Clients must build this exact string, then verify the integration signature over it. If verification fails, reject the pending response. There is one format: no version tag, no reserved segments. The strings of this document cannot be mistaken for one another: the Respond result has four segments with a non-numeric third (`proofToken|id|APPROVED|message`), the Respond payload ends with `true` or `false`, and the Pending request is signed by the device, not the integration.

### Scanned pending response (integration signs)

**Payload to sign:** `{proofToken}|{authAttemptId}|{code}|{eligible}`, where `eligible` is the literal `true` or `false` and equals the JSON field `authAttemptAutoAcceptEligible` of the same answer.

**Example:** `abc123token|42|57|true`.

The answer to a **typed** pull stays the three-segment string above and carries **no** `authAttemptAutoAcceptEligible` key (the key is omitted, not null). Eligibility is fail-closed: `true` only when the pull was scanned and matched, the attempt was created with `knownBrowser=true`, the integration's switch is on at pull time, and the integration is not the system integration. A client verifies the four-segment string for a scanned pull and treats a missing flag as a failed verification.

### Ed25519 signature encoding (integration → clients)

- **Algorithm**: **Ed25519** (`Signature.getInstance("Ed25519")` on the JVM; same logical contract on mobile).
- **Public key (wire)**: **Raw 32 bytes** after Base64 decode. JSON typically uses **Base64URL without padding** (canonical on the wire). The server also accepts standard Base64 when decoding (`SignatureService.decodeFlexibleBase64ToBytes`).
- **Signature (wire)**: **Raw 64 bytes** after Base64 decode. JSON typically uses **Base64URL without padding**. Not DER / ASN.1.
- **Mobile verification (Android)**: `IntegrationKeyVerifier` decodes flexible Base64, checks lengths **32** / **64**, builds RFC 8410-style Ed25519 SPKI from the raw public key, and verifies with the platform's JCA **Ed25519** (API 37 and later; no bundled provider, Bouncy Castle is not used, #1744).

## Respond (device signs)

**Payload to sign:** `{proofToken}|{accepted}`

- **proofToken**: The auth attempt proof token received in the Pending response.
- **accepted**: Literal string `"true"` or `"false"` (lowercase), matching the JSON field `authAttemptAccepted`.

**Example:** `abc123token|true`

The backend rebuilds this payload from the stored proof token and the request’s `authAttemptAccepted`, then verifies the device signature. If verification fails, the respond request is rejected.

### Automatic respond (device signs)

**Payload to sign:** `{proofToken}|true|auto`, sent with `authAttemptAccepted: true` and `authAttemptAutoAccepted: true`. Only an approval has an automatic form; the flag with `authAttemptAccepted: false` cannot verify.

**Example:** `abc123token|true|auto`.

The server verifies this string only (the explicit `proofToken|true` signature sent with the flag fails). It accepts the approval only for an attempt it offered the automatic form for (the pull answered `eligible=true`). Otherwise, after a valid signature, the attempt becomes `INVALID`, the audit action is `auth_attempt_auto_accept_refused`, and the answer is a signed `FAILED`. An accepted automatic approval is stored and audited as automatic.

## Respond HTTP response (integration signs)

After processing the respond request, the Auth API returns a JSON body that includes an **integration** signature so the mobile can detect MITM tampering on the result shown to the user.

**Payload to sign:** `{proofToken}|{authAttemptId}|{result}|{message}`

- **proofToken**: The same `authAttemptProofToken` from Pending (empty string `""` if the server could not associate a token, e.g. some error paths).
- **authAttemptId**: Decimal string of the attempt id (empty string if null).
- **result**: The authentication outcome enum name: `APPROVED`, `DENIED`, `FAILED`, or `EXPIRED` (same as JSON `authAttemptResult`).
- **message**: User-facing text; NFC-normalized; null becomes `""`.

**Example:** `abc123token|456|APPROVED|Auth attempt completed`

The backend signs this string with the enrollment’s integration private key. The JSON field `authAttemptProofTokenResultSignedByIntegration` carries the Base64 signature. Clients verify using the integration public key (same as for Pending). If verification fails, do not trust the displayed outcome.

## Implementation references

- **Java (backend, demo device)**: `org.ezkey.authattempt.service.AuthAttemptSignaturePayload` (ezkey-core). Use `Normalizer.normalize(s, Normalizer.Form.NFC)` for the respond-result `message`.
- **JavaScript/TypeScript (mobile)**: `string.normalize('NFC')` for the respond-result `message` before building the payload.
- **Kotlin (mobile native)**: `java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFC)` when building payloads in native code; otherwise the JS layer builds the payload with NFC and passes it to native for sign/verify.
