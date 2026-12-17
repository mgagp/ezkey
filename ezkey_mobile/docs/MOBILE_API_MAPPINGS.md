# Ezkey Mobile API Mappings

## Purpose and Reading Scope

This document maps the Auth API contract onto the React Native reference app in `ezkey_mobile/`.
It explains which screens, services, and local concepts own the four mobile operations: enrollment `bind`,
enrollment `verify`, authentication `pending`, and authentication `respond`.

Root-level protocol documents remain canonical for exact wire semantics, signed payload formats, and broader
security guarantees. This document is the mobile interpretation layer that answers: which field comes from where,
which field is persisted, which field is displayed, and which screen or service is responsible for it.

## Mapping Principles and Canonical Sources

Rules:

- [../../docs/ENDPOINT.md](../../docs/ENDPOINT.md) remains canonical for endpoint semantics and HTTP outcomes.
- [../../docs/CRYPTO.md](../../docs/CRYPTO.md) remains canonical for algorithm choices and trust boundaries.
- [../../docs/AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md](../../docs/AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md) and [../../docs/ENROLLMENT_SIGNATURE_PAYLOAD.md](../../docs/ENROLLMENT_SIGNATURE_PAYLOAD.md) remain canonical for exact signed payload definitions.
- `app/services/api/types.ts` is the thin mobile contract layer; generated models remain the DTO source of truth.
- Screen ownership matters: the mobile app does not expose `pending` directly from Home. The user navigates into Enrollment Detail first, then to Pending Authentication.
- Storage wording must stay explicit: the current app keeps per-enrollment private keys on the native keystore path, while `enrollmentProofToken` and `integrationPublicKey` are rehydrated from the secure secret delegate rather than being unsealed by the enrollment private key itself.

| Canonical document | Scope | How this document depends on it |
| --- | --- | --- |
| [../../docs/ENDPOINT.md](../../docs/ENDPOINT.md) | Endpoint semantics and statuses | Used to explain expected outcomes, especially `204 No Content` on `pending` and business-level failures on `respond`. |
| [../../docs/CRYPTO.md](../../docs/CRYPTO.md) | Algorithms and trust boundaries | Used to interpret device ECDSA signing and integration Ed25519 verification. |
| [../../docs/ENROLLMENT_SIGNATURE_PAYLOAD.md](../../docs/ENROLLMENT_SIGNATURE_PAYLOAD.md) | Bind and verify signed payloads | Used to describe the bind-result and verify-result trust checks. |
| [../../docs/AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md](../../docs/AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md) | Pending and respond signed payloads | Used to describe the pending-result and respond-result trust checks. |

## API Surface Summary

| Operation | Endpoint | Request DTO | Response DTO | Primary screen owner |
| --- | --- | --- | --- | --- |
| Enrollment bind | `POST /api/v1/enrollments/bind` | `EnrollmentBindRequestDto` | `EnrollmentBindResponseDto` | Enrollment Wizard |
| Enrollment verify | `POST /api/v1/enrollments/verify` | `EnrollmentVerifyRequestDto` | `EnrollmentVerifyResponseDto` | Enrollment Wizard |
| Auth attempt pending | `POST /api/v1/auth-attempts/pending` | `AuthAttemptPendingRequestDto` | `AuthAttemptPendingResponseDto` or `204 No Content` | Pending Authentication |
| Auth attempt respond | `POST /api/v1/auth-attempts/respond` | `AuthAttemptRespondRequestDto` | `AuthAttemptRespondResponseDto` | Pending Authentication |
| Installation branding (enrolled) | `POST /api/v1/enrollments/instance-info` | `EnrollmentInstanceInfoRequestDto` | `EnrollmentInstanceInfoResponseDto` | Enrollment Wizard (post-verify) and Home installation metadata refresh |

Unsigned Auth `GET /api/v1/public/instance-info` is **not** used by this app. It remains an operator /
probe surface. Canon: [../../docs/ENDPOINT.md](../../docs/ENDPOINT.md) § Public instance metadata.

## Enrollment Bind Mapping

### Bind Endpoint and DTO Identity

- Service facade: `app/services/api/enrollments.ts`
- Wrapper types: `BindEnrollmentRequest`, `BindEnrollmentResponse` in `app/services/api/types.ts`
- Primary trigger: Enrollment Wizard after QR/manual enrollment payload capture
- Primary local output: enrollment draft, not yet persisted

### Bind Request Fields

| Request field | Meaning | Required? | Source in app | Security note |
| --- | --- | --- | --- | --- |
| `enrollmentId` | Enrollment identifier from QR payload | Yes | Captured in Enrollment Wizard bind form / QR scan | Serialized to JSON number before sending. |
| `enrollmentProofToken` | Enrollment proof token from QR payload | Yes | Captured in Enrollment Wizard bind form / QR scan | Anti-enumeration proof material; must not be guessed or synthesized. |

### Bind Response Fields

| Response field | Meaning | Consumed by | Persisted? | Displayed? | Security note |
| --- | --- | --- | --- | --- | --- |
| `enrollmentId` | Server-confirmed enrollment identifier | Enrollment Wizard | No | Not shown directly | Used to normalize the draft ID. |
| `enrollmentProofToken` | Proof token echoed by server | Enrollment Wizard | Later, after verify in secure storage | No | Compared/retained for the follow-up verify flow and stored securely only after successful enrollment. |
| `integrationPublicKey` | Integration verification key | Enrollment Wizard, Pending Authentication | Yes, after verify | No | Used to verify integration Ed25519 signatures later in bind, verify result, pending, and respond result flows. |
| `integrationKeyAlgorithm` | Algorithm tag for `integrationPublicKey` | Enrollment Wizard | No | No | Must be exactly `ed25519`; the app fails closed otherwise. |
| `integrationName` | Integration display name | Enrollment Wizard | Yes, after verify | Yes | Shown in the info card before enrollment is completed. |
| `integrationDescription` | Integration description | Enrollment Wizard | Yes, after verify | Yes | Optional display content in the bind result card. |
| `tenantId` | Tenant identifier | Enrollment Wizard | Yes, after verify | No | Used as local metadata. |
| `tenantName` | Tenant display name | Enrollment Wizard, later Home/Detail | Yes, after verify | Yes | Supports grouping and identity display. |
| `tenantDescription` | Tenant descriptive text | Enrollment Wizard, later Home | Yes, after verify | Sometimes | Optional supporting metadata. |
| `enrollmentName` | Account label (person for admin MFA; operator-chosen name for a regular enrollment) | Enrollment Wizard, later Home/Detail/Pending | Yes, after verify | Yes | Copied into `deviceLabel` locally. Never parse role out of this string. |
| `isSystemIntegration` | Whether the enrollment is admin MFA on the system integration | Enrollment Wizard | Yes, after verify | Indirect | When true, Purpose is localized Administration and Role is shown. Included in the signed bind payload. |
| `adminType` | `GLOBAL_ADMIN` or `TENANT_ADMIN` when the enrollment is linked to an `EzkeyAdmin` | Enrollment Wizard | Yes, after verify | Indirect | Absent for regular enrollments. Localized Role line only; never the hero. Included in the signed bind payload. |
| `enrollmentBindPayloadSignedByIntegration` | Integration signature on bind payload | Enrollment Wizard | No | No | Must verify before the bind response is trusted. |

### Bind Local Mapping Narrative

The Enrollment Wizard converts the bind response into an in-memory `EnrollmentDraft`. This draft is the staging
object for the rest of the enrollment workflow. At this stage nothing is persisted to local storage. The response is
first validated with two trust checks: `integrationKeyAlgorithm` must be `ed25519`, and the app must verify
`enrollmentBindPayloadSignedByIntegration` over the canonical bind payload. Only after both checks pass does the app
surface the bind result and allow the user to enter the six-digit challenge.

| Local concept | Mapped from | Used by | Notes |
| --- | --- | --- | --- |
| `EnrollmentDraft.id` | `enrollmentId` | Enrollment Wizard | Normalized as string. |
| `EnrollmentDraft.integrationName` | `integrationName` | Enrollment Wizard UI, later persisted record | Raw integration name. Card title uses Purpose (Administration when `isSystemIntegration`). |
| `EnrollmentDraft.tenantName` | `tenantName` | Enrollment Wizard UI, later grouping | Hidden when it equals the installation or when the enrollment is admin MFA. Home section uses the same rule via `shouldShowHomeTenantSection`. |
| `EnrollmentDraft.tenantDescription` | `tenantDescription` | Enrollment Wizard UI, Home tenant section, Detail | Shown only when the tenant name itself is shown. |
| `EnrollmentDraft.isSystemIntegration` | `isSystemIntegration` | Enrollment Wizard UI, later persisted record | Selects Administration purpose and Role visibility. |
| `EnrollmentDraft.adminType` | `adminType` | Enrollment Wizard UI, later persisted record | `GLOBAL_ADMIN` or `TENANT_ADMIN`; localized Role line. |
| `EnrollmentDraft.enrollmentProofToken` | `enrollmentProofToken` | Verify flow | Retained in memory until enrollment completes. |
| `EnrollmentDraft.integrationPublicKey` | `integrationPublicKey` | Verify-result trust check and later auth flows | Long-lived persisted crypto material. |

### Bind Trigger and Ownership

| Trigger point | Screen/hook/service | Preconditions | Notes |
| --- | --- | --- | --- |
| Tap scanner / submit bind payload | Enrollment Wizard | Enrollment ID and proof token available; Auth API URL resolved | The wizard owns camera permission and initial QR handling. |
| `enrollmentsApi.bind(...)` | `app/services/api/enrollments.ts` | Wrapper converts ID to number | Optional per-enrollment `authUrl` overrides the global base URL. |

### Bind Outcomes and Error Categories

| Condition | Technical outcome | User-visible outcome | Persistence impact |
| --- | --- | --- | --- |
| Valid response and signature | Draft created in memory | Enrollment info card shown | None yet |
| Missing/invalid `integrationKeyAlgorithm` | Flow fails closed | Bind error shown | None |
| Invalid bind signature | Flow fails closed | "Could not verify server identity" | None |
| Request failure / transport failure | Axios error surfaced | Bind error shown | None |

## Enrollment Verify Mapping

### Verify Endpoint and DTO Identity

- Service facade: `app/services/api/enrollments.ts`
- Wrapper types: `VerifyEnrollmentRequest`, `VerifyEnrollmentResponse`
- Primary trigger: Enrollment Wizard after user enters the six-digit challenge
- Primary local output: persisted `StoredEnrollment`

### Verify Request Fields

| Request field | Meaning | Required? | Source in app | Security note |
| --- | --- | --- | --- | --- |
| `enrollmentId` | Enrollment identifier | Yes | From `EnrollmentDraft.id` | Serialized to JSON number before sending. |
| `challengeResponse` | User-entered enrollment challenge | Yes | Enrollment Wizard challenge input | Locally validated for length before submission. |
| `devicePublicKey` | Device EC P-256 public key | Yes | `cryptoService.getPublicKey(enrollmentId)` | Must match the private key used to sign the verify payload. |
| `deviceKeyAlgorithm` | Device key algorithm token (`ec-p256`) | Yes | `DEVICE_KEY_ALGORITHM` (`utils/deviceKeyAlgorithm.ts`) | Also the last segment of the signed verify payload (#1165); the backend refuses a missing or unknown value. |
| `enrollmentProofTokenSigned` | Device signature on canonical verify payload | Yes | `cryptoService.sign(...)` over `buildVerifyDevicePayload(...)` | Critical device proof that binds proof token, challenge, public key, and algorithm token. |
| `devicePrivateKeyStorageTier` | Client-reported storage tier | Optional | `cryptoService.getEnrollmentPrivateKeyStorageTier(...)` | Informational only; not independently verified by the backend. |

### Verify Response Fields

| Response field | Meaning | Consumed by | Persisted? | Displayed? | Security note |
| --- | --- | --- | --- | --- | --- |
| `active` | Enrollment activation state | Enrollment Wizard | Indirectly, via successful completion | No | The mobile app also verifies the signed result before trusting completion. |
| `enrollmentVerifyMessage` | Result message | Enrollment Wizard | No | Not currently surfaced prominently | Part of the signed result payload. |
| `enrollmentVerifyPayloadSignedByIntegration` | Integration signature on verify result | Enrollment Wizard | No | No | Must verify before the app persists the enrollment and exits the wizard. |

### Verify Local Mapping Narrative

The verify step finalizes the enrollment. The app generates or ensures the device EC P-256 key pair, derives the
public key, signs the canonical verify payload, submits the request, and then verifies the integration-signed result.
Only after the verify-result signature passes does the wizard persist a `StoredEnrollment` record. Persistence also
hydrates local installation metadata when an Auth API base URL is known.

That persistence boundary is intentionally split: the private signing key remains in `Android Keystore`, while
`enrollmentProofToken` and `integrationPublicKey` go through the platform secure secret delegate. On Android that
delegate now writes sealed-secret envelopes to AsyncStorage using an app-level Keystore AES key; the rest of the local
metadata continues through the AsyncStorage-backed enrollment collection.

| Local concept | Mapped from | Used by | Notes |
| --- | --- | --- | --- |
| `StoredEnrollment.id` | Draft ID | Home, Detail, Pending | Primary local identifier. |
| `StoredEnrollment.integrationPublicKey` | Bind response | Pending and respond verification | Securely rehydrated for future integration-signature checks. |
| `StoredEnrollment.enrollmentProofToken` | Draft proof token | Pending flow | Sensitive enrollment token rehydrated from secure storage into the runtime local record. |
| `StoredEnrollment.installation.authUrl` | QR or resolved installation URL | All subsequent API calls | Allows per-installation server targeting. |
| `StoredEnrollment.installation` | `fetchVerifiedInstanceInfo(...)` plus URL derivation | Home and Detail | Trust zone the enrollment belongs to; supports grouping and display. |

### Installation Association and Refresh Mapping

The mobile app does not wait for the backend to send a dedicated installation DTO during bind or verify. Instead it
builds the local `Installation` trust zone from the enrollment context. Each enrollment **belongs to** that trust
zone; nested persistence is packaging. Identity is the normalized Auth URL (no installation UUID). Hydration must
never invent a trust-zone id from the local enrollment id alone.

| Local installation field | Derived from | Stage | Notes |
| --- | --- | --- | --- |
| `installation.id` | Normalized effective `authUrl` | Enrollment verify and later hydration | Canonical trust-zone identity used for grouping and ownership. |
| `installation.authUrl` | QR payload override or configured base URL | Enrollment verify and later hydration | Canonical routing base URL for later Auth API calls. |
| `installation.host` | Normalized effective `authUrl` | Enrollment verify and later hydration | Used for fallback display and ambiguity hints. |
| `installation.name` | `instanceInfo.instanceName` or host fallback | Enrollment verify and background refresh | Display-layer metadata only, not a cryptographic anchor. |
| `installation.description` | `instanceInfo.instanceDescription` | Enrollment verify and background refresh | Optional supporting text. |
| `installation.aboutUrl` | `instanceInfo.aboutUrl` | Enrollment verify and background refresh | Reserved for low-prominence informational affordances. |
| `installation.lastRefreshedAt` | Local refresh timestamp | Enrollment verify and background refresh | Drives stale-while-revalidate behavior. |

Association pipeline:

1. Resolve the effective `authUrl` from QR or environment fallback.
2. Normalize it into the canonical installation trust-zone identity.
3. Build `installation` immediately, even if only host fallback metadata is available.
4. Enrich it with signed `POST /api/v1/enrollments/instance-info` when the response signature verifies.
   Do not fall back to unsigned `GET /api/v1/public/instance-info` on this path.
5. Refresh stale installations opportunistically by installation ID so all enrollments sharing the same
	installation receive the same updated metadata.

Refresh cadence (#1436): Home attempts the refresh at most once per mount, once per change of the
enrollment set, and once per app resume when at least 5 minutes have passed since the last attempt.
A failure is never retried immediately, whatever the cause (4xx, 429, 5xx / 530, transport error or
bad signature): the HTTP status does not reach the caller (`fetchVerifiedInstanceInfo` returns
`null`), so one cooldown covers every case instead of per-status rules. Transport failure is
fail-open (host fallback or last good branding stays on screen); a bad signature is fail-closed (the
response is discarded and the last good branding is kept).

### Verify Trigger and Ownership

| Trigger point | Screen/hook/service | Preconditions | Notes |
| --- | --- | --- | --- |
| Tap "Complete enrollment" | Enrollment Wizard | Valid draft exists; six-digit challenge present | Wizard owns input validation and persistence orchestration. |
| `enrollmentsApi.verify(...)` | `app/services/api/enrollments.ts` | Public key and device signature prepared | Wrapper converts numeric fields to JSON numbers. |
| `useSaveEnrollment().mutateAsync(...)` | Enrollment hook / storage layer | Verify-result signature already accepted | This is the first durable write of the enrollment. |

### Verify Outcomes and Error Categories

| Condition | Technical outcome | User-visible outcome | Persistence impact |
| --- | --- | --- | --- |
| Valid verify response and result signature | Record persisted; wizard exits to Home | Enrollment completed | Enrollment saved |
| Invalid challenge length locally | Request not sent | Challenge error shown | None |
| Invalid verify-result signature | Flow fails closed | Challenge error shown | None |
| Request failure / backend rejection | Error surfaced | Challenge error shown | None |
| Persistence failure | Enrollment not completed locally | Error surfaced | No durable record |

## Auth Attempt Pending Mapping

### Pending Endpoint and DTO Identity

- Service facade: `app/services/api/authAttempts.ts`
- Wrapper types: `PendingAuthRequest`, `PendingAuthResponse`
- Primary trigger: the code step on Enrollment Detail, after the person types the code
- Primary local output: in-memory `PendingAttempt`

### Pending Request Fields

| Request field | Meaning | Required? | Source in app | Security note |
| --- | --- | --- | --- | --- |
| `enrollmentId` | Enrollment identifier | Yes | Persisted enrollment record | Serialized to JSON number before sending. |
| `enrollmentProofToken` | Enrollment proof token | Yes | Securely rehydrated enrollment record | Stable enrollment-side proof material. |
| `deviceProofToken` | Fresh client-generated proof token | Yes | `generateProofToken()` | Intended to prove fresh device participation on each pull. |
| `deviceProofTokenSigned` | Device signature on `deviceProofToken|code` | Yes | `cryptoService.sign(...)` over `buildPendingRequestPayload(...)` | Prevents unauthenticated enumeration of pending attempts and binds the selection to the device. |
| `authAttemptChallengeResponse` | The code the person typed from the initiating screen (2 to 6 digits) | Yes | Enrollment Detail code step, or the sign-in QR (#1892) | Selects the live attempt of this enrollment that holds it. Never logged or stored. |
| `authAttemptSelector` | The 22-character selector from the sign-in QR | Scanned pull only (#1892) | `parseSignInQr` | Present only after a scan; the device then signs `deviceProofToken|code|selector` (`buildScannedPendingRequestPayload`). Absent on a typed pull, which is unchanged. Never logged or stored. |

### Pending Response Fields

| Response field | Meaning | Consumed by | Persisted? | Displayed? | Security note |
| --- | --- | --- | --- | --- | --- |
| `authAttemptId` | Authentication attempt identifier | Pending Authentication | No | No | Used for the follow-up respond call. |
| `authAttemptProofToken` | One-time proof token for respond | Pending Authentication | No | No | Must be signed later for `respond`. |
| `authAttemptProofTokenSignedByIntegration` | Integration signature on `proofToken|authAttemptId|code`, or on `proofToken|authAttemptId|code|eligible` for a scanned pull (#1892) | Pending Authentication | No | No | Must verify before displaying request context. The request chose the string; no fallback. |
| `authAttemptAutoAcceptEligible` | Whether the server offers the automatic approval | Scanned pull only (#1892) | In memory (`PendingAttempt.autoAcceptEligible`) | No | Signed inside the four-segment string; a missing or non-boolean flag on a scanned answer fails verification. Ignored on a typed answer. |

### Pending Local Mapping Narrative

The Enrollment Detail code step owns the `pending` call (`claimPendingAttempt`). It first ensures the enrollment key pair exists,
generates a fresh `deviceProofToken`, signs `deviceProofToken|code`, then calls the Auth API. On a successful pending response, it
rebuilds the canonical pending payload and verifies the integration Ed25519 signature with the stored
`integrationPublicKey`. Only then does it create an in-memory `PendingAttempt` object and render the request.

The important security nuance is that the screen receives `enrollmentProofToken` from the already rehydrated runtime
record. The current app does not ask the enrollment private key to decrypt or unwrap that token on demand.

| Local concept | Mapped from | Used by | Notes |
| --- | --- | --- | --- |
| `PendingAttempt.authAttemptId` | `authAttemptId` | Respond flow | Stored only in component state. |
| `PendingAttempt.authAttemptProofToken` | `authAttemptProofToken` | Respond signature creation | Never displayed. |
| `PendingAttempt.challengeCode` | The typed code (verified by the integration signature) | Pending screen card and respond | Echoed as `Code N`; sent back with an approval. |

### Pending Trigger and Ownership

| Trigger point | Screen/hook/service | Preconditions | Notes |
| --- | --- | --- | --- |
| Tap `Continue` on the code step | Enrollment Detail | Enrollment exists locally; the code has 2 to 6 digits | The only pull trigger: a person typed the code. Pending Authentication opens only with the attempt the code selected. |
| `authAttemptsApi.pending(...)` | `app/services/api/authAttempts.ts` | Proof token and signature already prepared | Optional `authUrl` routes to the correct Auth API base URL. |

### Pending Outcomes and Error Categories

| Condition | Technical outcome | User-visible outcome | Persistence impact |
| --- | --- | --- | --- |
| `200 OK` with valid signature | `PendingAttempt` created in memory | Request details shown | None |
| `204 No Content` / no body | No local attempt created | "No sign-in request matches this code" on Enrollment Detail | None |
| Missing integration public key | Flow blocked locally | Global error shown | None |
| Invalid pending signature | Flow fails closed | Global error shown | None |
| Request failure / transport failure | Error surfaced | Global error shown | None |

## Auth Attempt Respond Mapping

### Respond Endpoint and DTO Identity

- Service facade: `app/services/api/authAttempts.ts`
- Wrapper types: `RespondAuthRequest`, `RespondAuthResponse`
- Primary trigger: Pending Authentication screen after explicit user approve or deny action
- Primary local output: volatile latest-response summary on Enrollment Detail

### Respond Request Fields

| Request field | Meaning | Required? | Source in app | Security note |
| --- | --- | --- | --- | --- |
| `authAttemptId` | Authentication attempt identifier | Yes | Current `PendingAttempt` | Serialized to JSON number before sending. |
| `authAttemptAccepted` | User decision | Yes | Approve or deny action | Encodes the human decision. |
| `authAttemptProofTokenSignedByDevice` | Device signature on canonical respond payload | Yes | `cryptoService.sign(...)` over `buildRespondPayload(...)` | Cryptographically binds the decision to the one-time proof token. |
| `authAttemptChallengeResponse` | The code that selected the attempt | Approve only | `PendingAttempt.challengeCode` | Sent with an approval; a denial sends none (#1466). |
| `authAttemptAutoAccepted` | `true` for the automatic approval | Automatic approval only (#1892) | Automatic branch of `usePendingAuth` | The device then signs `proofToken|true|auto` (`buildAutoRespondPayload`); an explicit Approve or Deny never sends it. |

### Respond Response Fields

| Response field | Meaning | Consumed by | Persisted? | Displayed? | Security note |
| --- | --- | --- | --- | --- | --- |
| `authAttemptId` | Attempt identifier echoed by server | Pending Authentication | No | No | Used to rebuild the signed result payload. |
| `authAttemptResult` | Outcome enum | Pending Authentication | No | Yes | Drives accepted, rejected, or failed state. |
| `authAttemptMessage` | Human-readable result message (English) | Pending Authentication | No | No | Input to the result-signature check. A failed outcome shows local EN/FR copy instead (#1685). |
| `authAttemptProofTokenResultSignedByIntegration` | Integration signature on result payload | Pending Authentication | No | No | Must verify before the app trusts and displays the result. |

### Respond Local Mapping Narrative

The Pending Authentication screen signs the canonical respond payload with the enrollment device key and sends the
decision. It then verifies the integration-signed result with the stored `integrationPublicKey`. A verified
response updates a volatile latest-response summary for the enrollment and returns immediately to Enrollment Detail.
`APPROVED`, `DENIED`, and other verified outcomes are summarized there without creating a durable local history.

| Local concept | Mapped from | Used by | Notes |
| --- | --- | --- | --- |
| Accept / deny decision | User action | Respond request body | Chosen explicitly on the pending screen. |
| Code | Typed on Enrollment Detail | Respond field on approve | Selected the attempt; echoed on the card. |
| Latest response summary | `authAttemptResult` | Enrollment Detail UI | Volatile only; not persisted. |
| Failure message | Local catalog, not `authAttemptMessage` | Enrollment Detail summary or Pending screen error UI | Failed summaries use `pendingAuth.respondRefused` (#1685). |

### Respond Trigger and Ownership

| Trigger point | Screen/hook/service | Preconditions | Notes |
| --- | --- | --- | --- |
| Tap approve | Pending Authentication | Attempt selected by the typed code | User-driven action only. |
| Tap deny | Pending Authentication | Pending attempt loaded | Deny path does not require a challenge. |
| `authAttemptsApi.respond(...)` | `app/services/api/authAttempts.ts` | Device signature already created | Wrapper serializes numeric fields and includes challenge only when present. |

### Respond Outcomes and Error Categories

| Condition | Technical outcome | User-visible outcome | Persistence impact |
| --- | --- | --- | --- |
| Verified `APPROVED` | Latest response summary updated | Approved summary shown on Enrollment Detail | None |
| Verified `DENIED` | Latest response summary updated | Rejected summary shown on Enrollment Detail | None |
| Verified non-success result | Latest response summary updated | Failed summary shown on Enrollment Detail | None |
| Missing result signature | Flow blocked locally | Global error shown | None |
| Invalid result signature | Flow fails closed | Global error shown | None |
| Request failure / transport failure | Error surfaced | Global error shown | None |

## Screen-to-Field Matrix

| Field | Bind | Verify | Pending | Respond | Home | Wizard | Detail | Pending screen | Persisted local model |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `enrollmentId` | request + response | request | request | no | hidden | hidden | indirect via route | hidden | `id`, `enrollmentId` |
| `enrollmentProofToken` | request + response | signed input | request | no | hidden | hidden | hidden | hidden | `enrollmentProofToken` |
| `integrationPublicKey` | response | verify-result trust check | trust check | result trust check | hidden | hidden | hidden | hidden | `integrationPublicKey` |
| `integrationKeyAlgorithm` | response | no | no | no | hidden | hidden | hidden | hidden | not persisted |
| `integrationName` | response | no | enrollment context only | enrollment context only | shown | shown | shown | shown | `integrationName` |
| `tenantName` | response | no | enrollment context only | enrollment context only | shown | shown | shown | shown | `tenantName` |
| `tenantDescription` | response | no | no | no | shown in grouped list headers | shown | no | no | `tenantDescription` |
| `enrollmentName` | response | no | enrollment context only | enrollment context only | not shown on Home card today | shown | shown | shown in result fallback | `enrollmentName`, `deviceLabel` |
| `devicePublicKey` | no | request | no | no | hidden | hidden | hidden | hidden | not in `StoredEnrollment` |
| `devicePrivateKeyStorageTier` | no | request | no | no | hidden | hidden | hidden | hidden | not persisted locally |
| `authAttemptId` | no | no | response | request + response | hidden | hidden | hidden | hidden | not persisted |
| `authAttemptProofToken` | no | no | response | signed input | hidden | hidden | hidden | hidden | not persisted |
| `authAttemptChallengeResponse` (the typed code) | typed on Detail | request | pending request + approve | carried in the attempt | hidden | hidden | hidden | shown as `Code N` | not persisted |
| `authUrl` | QR-derived precondition | request routing | request routing | request routing | hidden | optional server info | shown when custom | hidden | `authUrl` |

## Error and Outcome Mapping Summary

| Operation | Error/Outcome | Technical meaning | UX handling |
| --- | --- | --- | --- |
| Bind | Invalid algorithm or invalid signature | Cannot trust integration identity | Bind error and flow stop |
| Bind | Transport/backend error | Request failed before draft creation | Bind error |
| Verify | Invalid challenge locally | Submission blocked in UI | Challenge error |
| Verify | Invalid signed result | Cannot trust enrollment completion | Challenge error and no persistence |
| Verify | Request/persistence error | Enrollment not completed | Challenge error |
| Pending | `204 No Content` | No available auth attempt | Empty state with manual re-check |
| Pending | Invalid integration signature | Cannot trust request context | Global error |
| Pending | Request failure | Loading failed | Global error with retry |
| Respond | Verified approved/denied result | Final trusted outcome received | Latest response summary shown on Enrollment Detail |
| Respond | Verified failed result | Attempt ended unsuccessfully | Failed summary shown on Enrollment Detail |
| Respond | Missing/invalid result signature | Cannot trust outcome payload | Global error |
| Respond | Request failure | Response submission failed | Global error |

## Notes on Contract Drift and Verification Rules

- User-visible Auth API HTTP errors **MUST** branch on HTTP status and RFC 9457 `type` and
  **MUST NOT** display `detail` (or `title`) verbatim. Map Ezkey `type` URIs under
  `https://ezkey.io/problems/` to local / localized copy. Other Problem Details (including edge/WAF
  JSON), HTML, or transport failures use the generic localized fallback. Structural parsing may
  stay in `parseAuthApiProblemDetail`; production UI must not render raw `detail`. Canon:
  [`docs/CLIENT_BEHAVIOUR_CONTRACT.md`](../../docs/CLIENT_BEHAVIOUR_CONTRACT.md) §7 and
  [`docs/MOBILE_DEVELOPER_GUIDE.md`](../../docs/MOBILE_DEVELOPER_GUIDE.md) § Error Handling
  Expectations (full type table).
- The app intentionally validates `integrationKeyAlgorithm` during bind before trusting `integrationPublicKey`.
- Home does not trigger `pending`; the explicit user path is Home -> Enrollment Detail -> Pending Authentication.
- The current implementation persists `enrollmentProofToken` and `integrationPublicKey` through the secure secret delegate so later pending/respond trust checks can run without refetching bind state or leaving those values in AsyncStorage cleartext.
- The current mobile documentation should explicitly note that some PRD expectations remain ahead of the implementation, especially around activity history and certain placeholder states.
