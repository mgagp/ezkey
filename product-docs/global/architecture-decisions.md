# Architecture Decisions

## Purpose

This document is the canonical log of architecture and design decisions at the **global** scope for Ezkey. Component-scoped decisions live in each component's `design-decisions.md`.

Each decision is recorded with enough context to be understood years later: why it was taken, what was considered, and what consequences it has. Superseded decisions stay in place with a pointer to the newer ADR; they are not deleted.

## How to Add an ADR

1. Copy [`../templates/architecture-decision.template.md`](../templates/architecture-decision.template.md).
2. Assign the next sequential identifier (`ADR-XXXX`). Identifiers are stable and never reused.
3. Append the instantiated ADR as a new `##` section in this document.
4. Cross-reference it from the affected component packs and from [`features-and-phases.md`](features-and-phases.md) when relevant.

## Index

| ID | Title | Status | Date |
|----|-------|--------|------|
| [ADR-0001](#adr-0001-backend-first-cryptographic-protocol) | Backend-first cryptographic protocol identity | accepted | 2025-06-01 |
| [ADR-0002](#adr-0002-user-initiated-mobile-polling) | User-initiated mobile polling | accepted | 2025-06-01 |
| [ADR-0003](#adr-0003-rfc9457-as-external-error-contract) | RFC 9457 Problem Details as external error contract | accepted | 2025-09-01 |
| [ADR-0004](#adr-0004-lifecycle-without-persistent-cascade) | Lifecycle without persistent downstream cascade | accepted | 2026-01-15 |
| [ADR-0005](#adr-0005-audit-log-hmac-badge-detail-session-sync) | Audit log HMAC badge — detail verify seeds list session | accepted | 2026-07-03 |
| [ADR-0006](#adr-0006-dual-signing-algorithms-device-ec-p256-integration-ed25519) | Dual signing algorithms: EC P-256 device, Ed25519 integration | accepted | 2025-07-20 |
| [ADR-0007](#adr-0007-proof-token-storage-hash-only-where-protocol-allows) | Proof token storage: hash-only where protocol allows | accepted | 2026-07-06 |
| [ADR-0008](#adr-0008-tink-keyset-sync-concurrent-read-path) | Tink keyset sync: concurrent read path for at-rest encryption | accepted | 2026-07-09 |
| [ADR-0009](#adr-0009-detective-integrity-windows-align-to-checkpoint-grid) | Detective integrity windows align to checkpoint grid | accepted | 2026-07-10 |
| [ADR-0010](#adr-0010-rate-limiting-scoped-by-actor-identity-not-by-ip) | Rate limiting scoped by actor identity, not by IP, across device and M2M surfaces | accepted | 2026-05-08 |
| [ADR-0011](#adr-0011-tink-native-database-keyset-envelope) | Tink-native database keyset envelope | accepted | 2026-08-02 |
| [ADR-0012](#adr-0012-admin-owned-keyset-materialization) | Admin-owned keyset materialization | accepted | 2026-08-28 |
| [ADR-0013](#adr-0013-admin-role-admin-umbrella-keep-vs-split) | Admin `ROLE_ADMIN` umbrella — keep vs split | proposed | 2026-09-16 |
| [ADR-0014](#adr-0014-qa-sphere-for-test-execution-tracking) | QA Sphere for test execution tracking | accepted | 2026-10-13 |
| [ADR-0015](#adr-0015-management-port-separation-actuator-javamelody) | Management port separation (Actuator / JavaMelody) | accepted | 2026-10-19 |
| [ADR-0016](#adr-0016-keyset-blob-single-source-of-truth) | Keyset blob as single source of truth | accepted | 2026-10-21 |
| [ADR-0017](#adr-0017-product-versioning-one-semver-for-the-monorepo) | Product versioning — one SemVer for the monorepo | accepted | 2026-11-04 |
| [ADR-0018](#adr-0018--connector-spi-for-external-services) | Connector SPI for external services | accepted | 2026-11-05 |
| [ADR-0019](#adr-0019--enrollment-invitation-is-the-proof-token) | Enrollment invitation is the proof token | accepted | 2026-11-08 |
| [ADR-0020](#adr-0020--database-errors-reach-the-api-through-three-paths-not-a-code-table) | Database errors reach the API through three paths, not a code table | accepted | 2026-11-26 |
| [ADR-0021](#adr-0021--the-challenge-code-selects-the-attempt-attempts-coexist) | The challenge code selects the attempt; attempts coexist | accepted | 2026-12-02 |
| [ADR-0022](#adr-0022--mobile-encryption-export-position-no-own-confidentiality-cryptography-in-the-apps) | Mobile encryption export position: no own confidentiality cryptography in the apps | final | 2026-12-09 |
| [ADR-0023](#adr-0023--one-previous-protocol-generation-stays-supported-for-mobile-clients) | One previous protocol generation stays supported for mobile clients | accepted | 2026-12-31 |

## ADR-0001 — Backend-first cryptographic protocol

### Metadata

- **ID:** ADR-0001.
- **Date:** 2025-06-01.
- **Status:** accepted.
- **Scope:** global.
- **Owners:** Platform architecture.

### Context

Several established MFA models are deeply coupled to browser-centric standards (FIDO2, WebAuthn, passkeys) with their own ecosystems, assumptions, and integration overhead. Ezkey is aimed at teams that want explicit backend control over authentication state and cryptographic verification, without inheriting ecosystem complexity they do not need.

### Decision

Ezkey defines and documents its own cryptographic MFA protocol, with the backend as the authoritative source of state and verification, and a mobile app participating as a secure device. No claim of passkey or WebAuthn equivalence is made.

### Alternatives Considered

- **Build as a WebAuthn-compatible layer.** Rejected — introduces browser-centric assumptions and ecosystem coupling that work against the product thesis.
- **Adopt an existing open-source MFA stack.** Rejected — none offered the backend-first, explicitly self-hostable, cryptographically transparent posture required.

### Consequences

- **Positive.** Clear trust model, simpler to document and reason about, stays inspectable and self-hostable.
- **Negative.** No out-of-the-box interoperability with browser-based passkey ecosystems.
- **Neutral.** Mobile secure storage may still be leveraged as a building block.

### Impact

- All components.
- [`F-enrollment-bind-verify`](features-and-phases.md#f-enrollment-bind-verify), [`F-auth-pending-respond`](features-and-phases.md#f-auth-pending-respond).

### Related Decisions

- Complements [ADR-0002](#adr-0002-user-initiated-mobile-polling).

## ADR-0002 — User-initiated mobile polling

### Metadata

- **ID:** ADR-0002.
- **Date:** 2025-06-01.
- **Status:** accepted.
- **Scope:** global.
- **Owners:** Mobile + Auth API.

### Context

Push-based MFA flows are vulnerable to push fatigue attacks and introduce complexity in mobile background behavior. The product thesis is to keep the mobile app simple and the protocol explicit.

### Decision

The mobile application polls for pending authentication attempts only on explicit user actions. No background polling is performed. The `pending` endpoint enforces rate limits and requires a signed request body.

### Alternatives Considered

- **Automatic periodic polling.** Rejected — creates push-fatigue equivalents, battery cost, and unnecessary complexity.
- **Server push through platform push services.** Rejected — re-introduces dependency on opaque third-party platform services.

### Consequences

- **Positive.** Prevents push fatigue, simplifies the mobile architecture, keeps the protocol explicit.
- **Negative.** Users must explicitly trigger the check; this is an acceptable trade-off for the product's audience.

### Impact

- [components/mobile](../components/mobile/README.md).
- [`F-auth-pending-respond`](features-and-phases.md#f-auth-pending-respond).

## ADR-0003 — RFC 9457 as external error contract

### Metadata

- **ID:** ADR-0003.
- **Date:** 2025-09-01.
- **Status:** accepted.
- **Scope:** global.
- **Owners:** Admin API + Auth API.

### Context

Error contracts were drifting across Admin API and Auth API, mixing free-text messages with ad hoc JSON payloads. Clients (Admin UI, Mobile) had to translate and localize without a stable branching key.

### Decision

All 4xx and 5xx responses from Admin API and Auth API use **RFC 9457 Problem Details** (`application/problem+json`) with `type`, `title`, `status`, `detail`, and optional extensions `path`, `parameters`. Clients branch on `type` and HTTP status; dynamic localization uses `parameters`.

### Alternatives Considered

- **Keep free-form JSON error payloads.** Rejected — no stable branching surface for clients.
- **Adopt a custom error envelope.** Rejected — reinvents a standard.

### Consequences

- **Positive.** Uniform error model, stable client branching, clean localization story.
- **Negative.** Migration work to convert legacy error paths.
- **Neutral.** A few endpoints still return business-level outcomes in a 200 body (e.g. `respond` with `FAILED`).

### Impact

- [components/admin-api](../components/admin-api/README.md), [components/admin-ui](../components/admin-ui/README.md), [components/mobile](../components/mobile/README.md).
- [`F-rfc9457-errors`](features-and-phases.md#f-rfc9457-errors).

## ADR-0004 — Lifecycle without persistent downstream cascade

### Metadata

- **ID:** ADR-0004.
- **Date:** 2026-01-15.
- **Status:** accepted.
- **Scope:** global.
- **Owners:** Platform architecture.

### Context

The product handles hierarchical entities (tenants, integrations, enrollments, API keys, admins) with operator-facing actions that can be reversible or irreversible. A naive cascade model (deactivating a tenant flips child entities to inactive in storage) creates reconciliation problems on reactivation and breaks audit truthfulness.

### Decision

Lifecycle state changes on a parent entity do **not** cascade into child entity storage. Instead, the system evaluates an **eligibility chain** at runtime that blocks operations when any ancestor is non-operational. Reactivating a parent immediately restores all locally healthy descendants without reconciliation.

### Alternatives Considered

- **Cascade state changes on deactivation.** Rejected — creates reconciliation cost on reactivation and muddies the audit story.
- **Mixed cascade with rollback tables.** Rejected — unnecessary complexity, poor operator clarity.

### Consequences

- **Positive.** Clean reversibility, truthful audit, no reconciliation debt.
- **Negative.** Operators must understand that local state and effective operational state can differ; UI must surface that clearly.

### Impact

- All components involved in lifecycle operations.
- [`lifecycle-model.md`](lifecycle-model.md).
- [`F-tenant-lifecycle`](features-and-phases.md#f-tenant-lifecycle), [`F-admin-lifecycle`](features-and-phases.md#f-admin-lifecycle).

### Related Decisions

- Further detail in the legacy [`../../docs/LIFECYCLE_GOVERNANCE.md`](../../docs/LIFECYCLE_GOVERNANCE.md).

## ADR-0005 — Audit log HMAC badge — detail verify seeds list session

### Metadata

- **ID:** ADR-0005.
- **Date:** 2026-07-03.
- **Status:** accepted.
- **Scope:** Admin UI — audit log integrity investigation.
- **Owners:** Integrity cluster (B2.5 / B2.6).

### Context

After entry-integrity conciliation, the investigation session is cleared on reconcile success (honest
reset). The paginated audit list then shows a neutral gray **Signed** badge until a full-range Verify
pass repopulates the session. Operators who open **Detail** see a live single-entry integrity check,
but closing Detail left the list unchanged — implying the row was never verified or that conciliation
had no effect. In a PME posture Ezkey must make security decisions obvious without requiring a
second full-range action for every row.

### Decision

1. **Detail dialog** uses the shared `EntryHmacBadge` states (`violation`, `violationExplained`,
   `violationRetamper`, `verified`) driven by `GET …/audit-logs/{id}/integrity-check` including
   `conciliationStatus` — not a binary intact / violation label.
2. **On successful single-entry verify**, merge the result into `IntegrityInvestigationSession`
   (`mergeSingleEntryVerificationIntoSession`) so the list column updates immediately when Detail
   closes (React state + `sessionStorage`).
3. **Reconcile still clears** the full session; detail-seeded sessions are **manual** scope and do
   not replace panel Verify for range-wide investigation.
4. **No false Explained badge** without a verify response: gray **Signed** remains the default when
   neither session nor detail check has run.

### Alternatives Considered

- **Require panel Verify only after reconcile.** Rejected — high friction; contradicts operator
  mental model after viewing Detail.
- **Persist conciliation posture in list API DTOs.** Rejected for R1 — verify-time lookup keeps
  crypto truth on the integrity endpoints; session cache is the UI bridge.

### Consequences

- **Positive.** List and Detail stay aligned; conciliated rows show amber **Explained** after one
  Detail open; security posture is visible without memorizing session-cache rules.
- **Negative.** Session may contain entry-scoped data without a formal range window until the next
  panel Verify; acceptable for operator UX.
- **Neutral.** Logout and reconcile success still clear the session.

### Impact

- `ezkey-admin-ui`: `integrity-investigation-session.ts`, `audit-logs.tsx`, `entry-hmac-badge.tsx`.
- [`TB-2026-07-02-entry-integrity-conciliation-and-alert-coherence.md`](backlog/TB-2026-07-02-entry-integrity-conciliation-and-alert-coherence.md) D5 UI.

### Related Decisions

- Extends B2.5 investigation session cache; refines post-reconcile UX from B2.6 D5.

## ADR-0006 — Dual signing algorithms: EC P-256 device, Ed25519 integration

### Metadata

- **ID:** ADR-0006.
- **Date:** 2025-07-20.
- **Status:** accepted.
- **Scope:** global.
- **Owners:** Platform architecture.

### Context

Early Ezkey enrollment used RSA-2048, then Ed25519 for both integration and device keys. Mobile clients initially signed with Ed25519 in software, which did not map cleanly to platform keystore best practices (Android Keystore / StrongBox, iOS Keychain). Device signing was moved to **EC P-256 (secp256r1) with ECDSA-SHA256** for hardware-backed key isolation.

Integration keys are **server-held** (encrypted at rest on the backend). They sign bind, pending, and respond-result payloads that the mobile **verifies** but does not generate. Uniformly adopting EC P-256 for integration would add ECDSA wire complexity (DER signatures, low-S normalization) without keystore benefit.

### Decision

The protocol uses **two signing contexts**:

- **Device** (per enrollment, platform keystore): **EC P-256 / ECDSA-SHA256** — SPKI public key, DER signatures (standard Base64 on the wire).
- **Integration** (per enrollment, server-held): **Ed25519** — raw 32-byte public key and raw 64-byte signatures (**Base64URL without padding** on the wire). Phase 1 requires `integrationKeyAlgorithm: "ed25519"`.

Canonical wire formats and payload rules live in [`../../docs/CRYPTO.md`](../../docs/CRYPTO.md), [`../../docs/ENROLLMENT_SIGNATURE_PAYLOAD.md`](../../docs/ENROLLMENT_SIGNATURE_PAYLOAD.md), and [`../../docs/AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md`](../../docs/AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md).

### Alternatives Considered

- **Ed25519 for both device and integration.** Rejected for device — poor fit with native mobile keystore signing paths at the time of the decision; device keys must stay non-exportable in platform secure storage.
- **EC P-256 for both device and integration.** Rejected for integration — no keystore gain on the server; loses compact Ed25519 wire format and reintroduces ECDSA interoperability concerns on every integration-signed JSON field.
- **Single algorithm everywhere for narrative simplicity.** Rejected — conflates two trust boundaries (device participant vs integrating backend) and optimizes the wrong layer.

### Consequences

- **Positive.** Device keys align with platform secure storage; integration signatures stay compact, deterministic, and JDK-native; mobile verifies integration Ed25519 without holding integration private keys.
- **Negative.** Operators and integrators must understand two algorithm columns in protocol docs; SDKs and tests must implement both paths.
- **Neutral.** Both families are pre-quantum elliptic-curve schemes; post-quantum migration would be a separate, protocol-wide effort. Orientation map:
  [`V-2026-09-15-post-quantum-crypto-posture`](vision/V-2026-09-15-post-quantum-crypto-posture.md).

### Impact

- All components involved in enrollment and authentication.
- [`F-enrollment-bind-verify`](features-and-phases.md#f-enrollment-bind-verify), [`F-auth-pending-respond`](features-and-phases.md#f-auth-pending-respond).
- Component: [mobile ADR-MOB-0002](../components/mobile/design-decisions.md#adr-mob-0002-ec-p256-keys-on-native-keystore), [mobile ADR-MOB-0003](../components/mobile/design-decisions.md#adr-mob-0003-fail-closed-on-signature-checks).

### Related Decisions

- Refines [ADR-0001](#adr-0001-backend-first-cryptographic-protocol) with concrete algorithm choices.
- Device keystore detail: [ADR-MOB-0002](../components/mobile/design-decisions.md#adr-mob-0002-ec-p256-keys-on-native-keystore).
- Fail-closed integration algorithm check: [ADR-MOB-0003](../components/mobile/design-decisions.md#adr-mob-0003-fail-closed-on-signature-checks).

## ADR-0007 — Proof token storage: hash-only where protocol allows

### Metadata

- **ID:** ADR-0007.
- **Date:** 2026-07-06.
- **Status:** accepted (Tier 0 execution via `TB-2026-07-06-device-proof-token-hash-only`).
- **Scope:** global (persistence + protocol).
- **Owners:** Platform architecture / security.

### Context

Proof tokens on `ezkey_enrollment` and `ezkey_auth_attempt` are stored as **Tink-encrypted ciphertext
plus SHA-256 hash**. Lookups and uniqueness checks already use hashes. A 2026 security protocol
audit questioned whether recoverable storage is necessary for all token types, especially after
encryption was found disabled in one environment. Admin bearer sessions already use **hash-only**
storage (`bearer_token_hash`), matching the pattern: the server verifies `hash(incoming)` without
ever storing recoverable secrets.

The session-token analogy applies only when the server **never re-issues** the secret and does not
need plaintext to rebuild canonical signature strings. Auth attempt **pending** must return
`authAttemptProofToken` to the device (pull model); **respond** verifies `{proofToken}|{accepted}`
using the stored server-side token because the device sends only a signature, not the plaintext token.

### Decision

Adopt a **tiered storage policy**:

| Column | Storage | Rationale |
| --- | --- | --- |
| `device_proof_token` | **Hash only** (`device_proof_token_hash`) | Client-generated; server never reads stored plaintext; replay via hash uniqueness only |
| `enrollment_proof_token` | **Encrypted + hash** (unchanged for now) | Admin re-read (QR, GET), verify/respond integration signing still decrypt from DB; Tier 1 optional program |
| `auth_attempt_proof_token` | **Encrypted + hash** (unchanged) | Server must deliver token on pending and rebuild respond payloads without client echo |

Execute Tier 0 immediately pre-production. Defer Tier 1 (enrollment show-once + verify request field)
and Tier 2 (auth attempt protocol v2) to separate backlog slices under `I-2026-0032`.

Use **SHA-256 hex** (via `SensitiveDataHasher`) for proof-token hashes — same as bearer tokens —
not bcrypt, because lookup is by the token value itself.

### Alternatives Considered

- **Hash-only for all proof tokens now.** Rejected — breaks pending delivery and respond verification
  for `auth_attempt_proof_token`; breaks Admin QR/GET for enrollment without product/protocol changes.
- **Keep dual storage for device proof token.** Rejected for Tier 0 — no read path exists; SEC-007
  already recommends hash-only; zero client impact.
- **Deterministic token derivation instead of storage.** Rejected for auth attempt tokens — server
  secret compromise exposes all attempts; random per-attempt tokens remain preferred.

### Consequences

- **Positive.** Tier 0 removes one encryptable column from breach and re-encryption scope; aligns
  device proof token with bearer-token security posture; documents explicit limits of hash-only pattern.
- **Negative.** Asymmetric storage rules require operator/docs clarity; `I-2026-0029` must drop
  `device_proof_token` from indexed key-id targets.
- **Neutral.** Enrollment and auth attempt proof tokens remain in Tink rotation until Tier 1/2.

### Impact

- **Affected components:** `core`, re-encryption subsystem, `auth-api` (behavior unchanged).
- **Affected features:** [`F-auth-pending-respond`](features-and-phases.md#f-auth-pending-respond).
- **Backlog:** [`I-2026-0032`](backlog/ideas/I-2026-0032-proof-token-hash-only-storage.md),
  [`TB-2026-07-06`](backlog/TB-2026-07-06-device-proof-token-hash-only.md).

### Validation

- Tier 0: **executed** 2026-07-07 (PR `#297` / issue `#296`); see
  [`TSP-2026-07-06-device-proof-token-hash-only.md`](backlog/test-plans/TSP-2026-07-06-device-proof-token-hash-only.md)
  and TB closeout on [`TB-2026-07-06-device-proof-token-hash-only.md`](backlog/TB-2026-07-06-device-proof-token-hash-only.md).
- Manual: clean-start → pending claim → respond; DB hash present, no `device_proof_token` column.

### Related Decisions

- Admin bearer hash-only precedent: shipped `bearer_token_hash` (Flyway V7), `AdminToken` lookup by
  SHA-256; Crypto API `POST /api/v1/crypto/hash-token` — see § Context above.
- Dual signing payloads: [ADR-0006](#adr-0006-dual-signing-algorithms-device-ec-p256-integration-ed25519).
- Incubation materialized (deleted Cursor plan): [`I-2026-0032`](backlog/ideas/I-2026-0032-proof-token-hash-only-storage.md),
  [`TB-2026-07-06`](backlog/TB-2026-07-06-device-proof-token-hash-only.md).
- Concurrent Tink keyset access: [ADR-0008](#adr-0008-tink-keyset-sync-concurrent-read-path).
- Detective integrity windows: [ADR-0009](#adr-0009-detective-integrity-windows-align-to-checkpoint-grid).

## ADR-0008 — Tink keyset sync: concurrent read path for at-rest encryption

### Metadata

- **ID:** ADR-0008.
- **Date:** 2026-07-09.
- **Status:** accepted.
- **Scope:** global (core encryption / `TinkKeyManager`).
- **Owners:** Platform architecture / security.

### Context

Every at-rest encrypt/decrypt path goes through `TinkKeyManager.getAeadPrimitive()` (via
`EncryptionEntityListener` → `EncryptionService`). In `DATABASE` / `HYBRID` storage modes the
manager also periodically checks whether the keyset version changed (rotation or multi-instance
sync) and may reload the in-memory keyset.

A 2026 security challenge (findings F-07-B / F-10-B, backlog **SEC-009**) observed that
`getAeadPrimitive()` was **method-level `synchronized`**, and that the throttled DB version check
ran **inside** that exclusive lock. Under concurrent entity access — especially during background
re-encryption — all encrypt/decrypt threads serialized on one mutex, including while waiting on a
DB round-trip. This is an **Insecure Design / concurrency** issue (OWASP A04): keyset sync was
coupled to the hot path, degrading latency under load without changing cryptographic correctness.

### Decision

Decouple keyset synchronization from the encrypt/decrypt hot path:

1. Protect `keysetHandle` with a **`ReentrantReadWriteLock`**: concurrent **read** locks for
   `getAeadPrimitive()` / read-only keyset queries; exclusive **write** locks for reload, rotation,
   and keyset mutation.
2. Schedule throttled keyset version checks (default interval 5 s) on a **daemon background
   thread**, outside the read lock. Acquire the write lock only when a newer version is confirmed
   (double-check under write lock before reload).
3. Keep the existing **`CHECKING_DATABASE` ThreadLocal** guard to prevent JPA listener recursion
   during version checks.
4. Allow re-entrant use when the calling thread already holds the write lock (rotation that
   triggers entity listeners must not deadlock).

Cryptographic formats, storage modes (`FILE` / `DATABASE` / `HYBRID`), and
Tink fail-fast (SEC-002) are unchanged. **Amended #942:** at-rest encryption is always on; the
`enabled` / `required` switches are removed.

### Alternatives Considered

- **Keep method-level `synchronized`.** Rejected — serializes all encrypt/decrypt on periodic DB
  checks; root cause of SEC-009.
- **Synchronous version check under the read lock.** Rejected — still blocks concurrent readers
  during DB I/O; only slightly better than a full mutex.
- **External scheduler / separate sync component outside `TinkKeyManager`.** Rejected for this
  slice — adds accidental complexity; the manager already owns keyset lifecycle and the ThreadLocal
  recursion guard.

### Consequences

- **Positive.** Encrypt/decrypt threads proceed concurrently; DB version checks no longer sit on
  the hot-path critical section; reload briefly pauses readers only when the keyset actually
  changes.
- **Negative.** Slightly more locking surface to reason about (read vs write, async check,
  re-entrance); operators must not assume "every `getAeadPrimitive()` call synchronously refreshes
  the keyset."
- **Neutral.** Throttle interval and storage-mode semantics remain as configured; no ciphertext or
  Flyway change.

### Impact

- **Affected components:** `ezkey-core-security` (`TinkKeyManager`), all APIs that encrypt at rest.
- **Affected features:** [`F-encryption-key-rotation`](features-and-phases.md#f-encryption-key-rotation).
- **Security audit:** SEC-009 / F-07-B / F-10-B in
  [`../../docs/SECURITY_CHALLENGE_REPORT_2026-06.md`](../../docs/SECURITY_CHALLENGE_REPORT_2026-06.md);
  GitHub issue `#316`.
- **Config pointer:** [`../../ezkey-core/CONFIGURATION.md`](../../ezkey-core/CONFIGURATION.md)
  (Encryption at Rest).

### Validation

- Unit: `TinkKeyManagerConcurrencyTest` (concurrent readers with slow `findVersion`; DB version
  bump reload; concurrent readers during `addKeyWithoutPromotion`).
- Elective E2E spot-check: `ReencryptionFullTriggerConcurrentActivityElectiveTest` (re-encryption
  under enrollment churn) via `ezkey-tests` profile `elective-tests`.

### Related Decisions

- Proof-token storage tiers (related Tink surface): [ADR-0007](#adr-0007-proof-token-storage-hash-only-where-protocol-allows).
- Read-path fail-closed (orthogonal follow-up; unconditional since #942):
  [`I-2026-07-09`](backlog/ideas/I-2026-07-09-encryption-required-read-path-parity.md).
- Detective integrity windows: [ADR-0009](#adr-0009-detective-integrity-windows-align-to-checkpoint-grid).
- **Supersession (storage modes):** dual-authority / `FILE`/`HYBRID` runtime cache statements in this
  ADR are superseded by [ADR-0016](#adr-0016-keyset-blob-single-source-of-truth) (RW lock + 5 s tick
  remain).

## ADR-0009 — Detective integrity windows align to checkpoint grid

### Metadata

- **ID:** ADR-0009.
- **Date:** 2026-07-10.
- **Status:** accepted.
- **Scope:** global (audit integrity / detective layer).
- **Owners:** Platform architecture / integrity cluster.

### Context

Wave B shipped a two-layer integrity model: rolling **attach** (5-minute checkpoints) and nightly
**detect** (retroactive HMAC + chain verification). On the community host, the nightly batch raised daily CRITICAL
`AUDIT_INTEGRITY_RUPTURE` alerts with zero entry and zero chain crypto violations. Investigation
showed the detective window used wall-clock `now()` (sub-second precision) while checkpoints sit on
exact grid boundaries, so `findByWindowRange` excluded the first aligned checkpoint and reported a
leading undeclared gap. The alert payload and Admin UI summarized only crypto violation counts,
producing a CRITICAL "0 + 0" signal that operators correctly treated as unfounded.

The original design was right to treat undeclared gaps as integrity failures for forensic honesty.
It under-specified that **scheduled detective windows must share the checkpoint time base**, and
that **operator-facing rupture alerts must distinguish coverage findings from crypto violations**.

### Decision

1. **Grid alignment:** Scheduled retroactive integrity validation computes
   `[windowStart, windowEnd)` from a `windowEnd` rounded down to the configured checkpoint window
   boundary (reuse `AuditChainScheduler.roundDownToWindow` / same `windowMinutes`). Only completed
   grid windows are in scope for the default nightly pass.
2. **Alert honesty:** `AUDIT_INTEGRITY_RUPTURE` payloads and list summaries must not imply "no
   findings" when `chainStatus` is `UNDECLARED_GAP_DETECTED` (or equivalent). Undeclared-gap signal
   is first-class in operator-facing text, separate from entry/chain crypto counts.
3. **Taxonomy guard:** Do not raise manipulation-family CRITICAL alerts solely for **boundary
   artifacts** of the scheduled scan (misaligned `now()`, or "last sealed window not yet persisted"
   at the exact cron instant). Interior undeclared gaps and crypto failures remain alert-eligible.
4. **Scheduler contract:** Document that chain attach (`1 */5 …`) and nightly detect (`0 0 2 …`)
   are coupled; prefer validating sealed windows and/or a small cron margin after the hour.

### Alternatives Considered

- **Config-only cron shift (e.g. 02:10).** Rejected as sole fix — reduces race odds but leaves
  sub-second exclusion and "0 + 0" CRITICAL UX intact.
- **Never alert on undeclared gaps.** Rejected — weakens detective honesty for real interior gaps.
- **New alert type for boundary gaps.** Deferred — alignment + payload honesty is enough for R1;
  a separate type can be revisited if operators still need a distinct queue lane.

### Consequences

- **Positive.** Healthy instances stay quiet; CRITICAL integrity alerts regain trust; future
  integrity jobs inherit an explicit time-base rule.
- **Negative.** Slightly less "up to the millisecond" coverage at the trailing edge of the nightly
  window (by design — that edge is not yet a sealed checkpoint).
- **Neutral.** Historical false-positive OPEN alerts on the community host may need manual resolve.

### Impact

- **Affected components:** `core` (schedulers, verification orchestration), `admin-api`,
  `admin-ui` (alert summary), docs.
- **Affected features:** [`F-audit-chain`](features-and-phases.md#f-audit-chain).
- **Backlog:** [`I-2026-07-10-nightly-integrity-boundary-false-positives`](backlog/ideas/I-2026-07-10-nightly-integrity-boundary-false-positives.md),
  method log [`ML-2026-07-09`](backlog/method-logs/ML-2026-07-09-exp1-nightly-integrity-boundary-false-positives.md).
- **Design pack:** [`integrity-cluster-design-pack.md`](integrity-cluster-design-pack.md) pitfall note.

### Validation

- Unit: sub-second window end does not produce leading undeclared gap on a contiguous checkpoint grid.
- Regression: real interior gap and digest mismatch still raise/touch `AUDIT_INTEGRITY_RUPTURE`.
- community host: after deploy, next nightly run leaves no new zero-violation rupture alert.
- **Execution:** PR `#318` / issue `#315` merged and closed 2026-07-11; backlog idea
  `I-2026-07-10-nightly-integrity-boundary-false-positives` marked `done` (canon synced 2026-08-02).

### Related Decisions

- Integrity cluster design: [`integrity-cluster-design-pack.md`](integrity-cluster-design-pack.md).
- Vision: [`V-2026-0004`](vision/V-2026-0004-integrity-validation-strategy.md).
- Parent delivery: `I-2026-0006` / nightly batch B1.
- Tink keyset concurrent read path: [ADR-0008](#adr-0008-tink-keyset-sync-concurrent-read-path).

## ADR-0010 — Rate limiting scoped by actor identity, not by IP

### Metadata

- **ID:** ADR-0010.
- **Date:** 2026-05-08.
- **Status:** accepted.
- **Scope:** global (Auth API, Admin API, Integration API rate-limit surfaces).
- **Owners:** Platform architecture.

### Context

Ezkey exposes rate-limited surfaces to three distinct kinds of caller: a mobile device polling and
responding to its own auth attempts, an integration (M2M) using an API key that is shared across many
end users, and an admin session performing sensitive mutations or logging in. A single client IP is
not a safe key for two of these three: an integration's API key is used by a backend server on behalf
of many different end users, so every one of those users' auth-attempt creations shares the same
egress IP — an IP-keyed bucket would throttle unrelated users together, or (behind shared NAT/load
balancers) throttle unrelated integrations together. Grill session
[`blitz-2026-05-08-2-D1`](backlog/grill-sessions/blitz-2026-05-08-2-D1-rate-limit-registry-grill-me.md)
and backlog analysis [`I-2026-0008`](backlog/ideas/I-2026-0008-rate-limit-baseline-analysis.md) also
found no single numeric baseline that fits device polling, integration throughput, and admin
mutations at once — forcing one band would misrepresent product semantics.

### Decision

Rate limiting is organized into four policy families, each keyed by the identity that actually
identifies the abusive actor for that surface, not by client IP alone:

| Family | Audience | Key dimension |
| --- | --- | --- |
| **D — Device auth** | Mobile / device | `enrollment-id`, `auth-attempt-id`, or `client-ip` for anonymous pre-enrollment calls |
| **I — Integration throughput** | API key (M2M) | Per API key id |
| **A — Admin sensitive ops** | Admin session | Per admin id or recovery token |
| **L — Admin login** | Public admin auth | Client IP (no authenticated identity exists yet at this surface) |

No single global numeric baseline is defined. Each new public or high-abuse endpoint is assigned one
of these four families and its own `CONFIGURATION.md`-documented property prefix instead of a shared
constant. The full inventory of current surfaces, defaults, and per-profile overrides is maintained
in [`rate-limit-baseline-policy.md`](rate-limit-baseline-policy.md) — that document is the living
inventory; this ADR records why IP is deliberately not the default key and why no single baseline was
adopted.

### Alternatives Considered

- **One global numeric baseline (e.g. N requests / window per IP) applied everywhere.** Rejected —
  misrepresents product semantics; would either be too loose for `respond` (critical, 1/5 min) or too
  strict for legitimate integration throughput.
- **Key every surface by client IP for simplicity.** Rejected — breaks for API key (M2M) traffic,
  where many end users share one integration's egress path; also fragile behind shared NAT.
- **Unify `RateLimitService` implementations across Admin API and Integration API into one shared
  module.** Deferred, not rejected — the known duplication (both non-distributed, Caffeine-backed) is
  documented, but no measurable simplification was found to justify the refactor at R1 (`#1`
  pragmatism — no refactor for refactor's sake).

### Consequences

- **Positive.** Each surface's abuse-resistance key matches who can actually abuse it; integration
  traffic scales per key, not per shared IP; admin login retains IP-based brute-force resistance where
  no authenticated identity exists yet.
- **Negative.** Four families plus per-surface property prefixes are more surface area than one
  constant; operators must consult `rate-limit-baseline-policy.md` or module `CONFIGURATION.md` rather
  than a single number.
- **Neutral.** Rate-limit buckets remain per-instance (Caffeine, via Bucket4j); not distributed. Noted
  as acceptable at current scale; Redis-backed distribution is called out in Integration service
  Javadoc as a future option if scale warrants it.

### Impact

- **Affected components:** `auth-api` (`RateLimitFilter`), `admin-api` (`AdminRateLimitFilter`,
  `AdminOperationsRateLimitService`, API-key auth-attempt paths), `integration-api`
  (`RateLimitService`).
- **Affected features:** enrollment bind/verify, auth-attempt pending/respond, API key create/wait,
  admin login, admin sensitive operations (API key create/revoke/update, enrollment reset).
- **Backlog:** [`I-2026-0008`](backlog/ideas/I-2026-0008-rate-limit-baseline-analysis.md) (closed).

### Validation

- Inventory-level validation only (no code unification): the mapping of surface → family → key
  strategy is kept current in [`rate-limit-baseline-policy.md`](rate-limit-baseline-policy.md) and
  cross-checked against each module's `CONFIGURATION.md` and filter/service implementation.
- Historical incident: an unrelated, never-implemented `ezkey.admin.rate-limit.api-key.*` property
  family was found disabled/inconsistent across profiles during a later documentation-triage pass —
  see [`../../ezkey-admin-api/API_KEY_RATE_LIMIT_NOTE.md`](../../ezkey-admin-api/API_KEY_RATE_LIMIT_NOTE.md).
  That incident does not change this decision; it is a config-naming collision on top of the policy
  described here.

### Related Decisions

- None yet at component scope; component packs for Auth API and Integration API do not exist yet
  (see [`../components/README.md`](../components/README.md)).

## ADR-0011 — Tink-native database keyset envelope

### Metadata

- **ID:** ADR-0011.
- **Date:** 2026-08-02.
- **Status:** accepted.
- **Scope:** global (core encryption / `TinkKeyManager` / `ezkey_keyset_blob`).
- **Owners:** Platform architecture / security.

### Context

Ezkey uses Google Tink for at-rest encryption. A file-based 256-bit master key creates the master
AEAD; the active Tink keyset produces the data-encryption AEAD used by encrypted entity fields.
After the 2026-07 Tink deprecation migration, file keysets used Tink's encrypted-keyset JSON
envelope through `TinkJsonProtoKeysetFormat`, but the database synchronization blob still used an
Ezkey-specific wrapper: serialize the cleartext keyset JSON, encrypt those bytes with the master
AEAD, and store the resulting opaque ciphertext in `ezkey_keyset_blob.keyset_data`.

That historical wrapper was cryptographically sound, but it created two persisted keyset envelope
models and made the database representation less aligned with Tink's public keyset-format facade.
Its extra opacity also risked being over-valued as a security property. The relevant security line is
that key material is secret and must remain encrypted; keyset metadata such as key IDs, primary-key
status, and output-prefix information is operational metadata and is not treated as secret in Ezkey's
threat model.

### Decision

Store `ezkey_keyset_blob.keyset_data` as Tink's encrypted-keyset JSON envelope directly, using the
existing master AEAD, empty associated data, and `RegistryConfiguration.get()` overloads. Keep the
database column as `BYTEA`, keep the file keyset format unchanged, and do not change data ciphertexts,
algorithms, master-key source, rotation ownership, or `DATABASE` / `HYBRID` reload semantics.

This is a clean-start pre-production cutover. Existing production deployments do not need a legacy
dual-read migration because there are no production installations to preserve at this point.

### Alternatives Considered

- **Keep the outer Ezkey wrapper.** Rejected for the current release line. It remained viable crypto,
  but it preserved custom envelope semantics after Tink provided a public encrypted-keyset format
  facade and left future readers to reconcile two keyset persistence models.
- **Add a second custom encryption layer around the Tink envelope.** Rejected. Hiding non-secret
  metadata would mostly move the trust problem to another wrapping key and risk security theater.
- **Add dual-read legacy compatibility.** Rejected for this pre-production cutover. Clean-start is
  acceptable, while dual-read logic would add format ambiguity and migration surface before any
  production installation exists.
- **Use contextual associated data for the DB blob.** Deferred. Empty associated data preserves the
  prior Tink file semantics and avoids backup / restore / environment-cloning brittleness. Contextual
  AD can be revisited only if a concrete binding requirement appears.

### Consequences

- **Positive.** File and database keyset persistence now use the same Tink encrypted-keyset concept;
  keyset serialization no longer carries an Ezkey-specific outer envelope; future Tink evolution is
  easier to follow; cold readers can inspect the database blob shape without inferring custom crypto
  semantics.
- **Negative.** Tink envelope metadata such as key IDs and primary-key status is visible to a reader
  with database access. Ezkey treats that as non-secret operational metadata, not as key material.
- **Neutral.** The database schema remains unchanged; application ciphertexts and re-encryption
  posture are unchanged; old outer-encrypted DB blobs are not a supported current representation.

### Impact

- **Affected components:** `ezkey-core-security` (`TinkKeyManager`), `ezkey-core`
  (`KeysetBlob`), Admin API / Auth API / Integration API in `DATABASE` or `HYBRID` storage modes.
- **Affected features:** [`F-encryption-key-rotation`](features-and-phases.md#f-encryption-key-rotation).
- **Backlog:** [`I-2026-07-26-tink-native-keyset-blob-envelope`](backlog/ideas/I-2026-07-26-tink-native-keyset-blob-envelope.md).
- **Configuration pointer:** [`../../ezkey-core/CONFIGURATION.md`](../../ezkey-core/CONFIGURATION.md)
  (Encryption at Rest / Keyset Storage).

### Validation

- Unit: `TinkKeyManagerConcurrencyTest` characterizes the Tink-native DB blob shape, visible
  envelope metadata, Tink parse round-trip, tamper rejection, legacy DB blob clean-start posture,
  and DB reload after rotation.
- Build: `mvn spotless:apply`, `mvn checkstyle:check`, `mvn clean`, and
  `mvn install -DskipTests` passed from the repository root.
- Operational smoke: `ezkey-tests/clean-start.sh --no-proxy` produced a healthy Docker stack;
  PostgreSQL inspection confirmed `encryptedKeyset` and `keysetInfo` in `ezkey_keyset_blob`; live
  smoke tests passed with `mvn test -pl ezkey-tests -P smoke-tests`.

### Related Decisions

- Tink keyset concurrent read / reload path: [ADR-0008](#adr-0008-tink-keyset-sync-concurrent-read-path).
- Proof-token storage tiers on related encrypted data surfaces: [ADR-0007](#adr-0007-proof-token-storage-hash-only-where-protocol-allows).
- Admin-owned keyset materialization: [ADR-0012](#adr-0012-admin-owned-keyset-materialization).
- **Supersession (storage modes):** `DATABASE`/`HYBRID` dual-path and file-cache implications are
  superseded by [ADR-0016](#adr-0016-keyset-blob-single-source-of-truth) (Tink-native envelope format
  remains).

## ADR-0012 — Admin-owned keyset materialization

### Metadata

- **ID:** ADR-0012.
- **Date:** 2026-08-28.
- **Status:** accepted.
- **Scope:** global (core encryption / `TinkKeyManager` / `KeyRotationService` / DB roles).
- **Owners:** Platform architecture / security.

### Context

`TB-2026-07-16` split runtime PostgreSQL roles. `ezkey_encryption_key` is Admin-write /
peripheral-SELECT. Shared `KeyRotationService.initializeKeysetSync()` still attempted
`STARTUP_SYNC` inserts on Auth and Integration. `TinkKeyManager` could upsert `ezkey_keyset_blob`
from any boot API. After TX-002 moved empty-table sync onto a transactional
`ApplicationReadyEvent` listener, a denied INSERT left the transaction rollback-only and Spring
failed Auth startup with `UnexpectedRollbackException`. The July 17 observation was the same
denied INSERT with Auth still up. The crash is therefore ownership plus a transactional boundary,
not a missing grant.

### Decision

Admin API is the sole writer of `ezkey_keyset_blob` and `ezkey_encryption_key` metadata. Encode
that with `ezkey.encryption.keyset.writer=true` on Admin only (default `false`). Do not reuse
`rotation.enabled`. In DATABASE/HYBRID mode, non-writer processes poll for the blob up to
`bootstrap-wait` (default 90s) and never generate or upsert a keyset. If the blob is still missing
fail closed (unconditional since #942). After the Java gate, peripheral roles are
SELECT-only on `ezkey_keyset_blob`. Compose `depends_on: admin-api: service_healthy` is
acceleration for clean-start, not the HA contract.

### Alternatives Considered

- **Reuse `rotation.enabled` as the writer flag.** Rejected. Admin must still seed metadata when
  scheduled rotation is off.
- **Infer writer from the JDBC role name.** Rejected. Fragile and hard to unit-test.
- **ShedLock or audit-chain heartbeat as readiness.** Rejected. Overkill or the wrong table and
  grace window.
- **Compose-only start order.** Rejected as the sole contract. Manual or HA restart of Auth must
  wait in-process.

### Consequences

- **Positive.** Grants match the trust boundary; Auth-first empty-blob boot no longer attempts
  INSERT; TX-002 fail-open catch cannot kill a peripheral; operators get a loud not-ready signal.
- **Negative.** Auth/Integration delay or fail if Admin never materializes the blob (intentional
  fail-closed when encryption is required).
- **Neutral.** ADR-0008 reload and ADR-0011 envelope shape are unchanged. FILE mode still loads an
  existing file; non-writers must not generate a missing file.

### Impact

- **Affected components:** `ezkey-core` (`TinkProperties`, `KeyRotationService`),
  `ezkey-core-security` (`TinkKeyManager`), Admin / Auth / Integration APIs, `scripts/db` grants.
- **Affected features:** [`F-encryption-key-rotation`](features-and-phases.md#f-encryption-key-rotation).
- **Backlog:** [`I-2026-07-17-keyset-blob-admin-first-bootstrap`](backlog/ideas/I-2026-07-17-keyset-blob-admin-first-bootstrap.md),
  [`TB-2026-08-28-admin-first-keyset-bootstrap`](backlog/TB-2026-08-28-admin-first-keyset-bootstrap.md).
- **Configuration pointer:** [`../../ezkey-core/CONFIGURATION.md`](../../ezkey-core/CONFIGURATION.md)
  (Encryption at Rest / Keyset Storage).

### Validation

- Unit locks: non-writer never saves encryption-key rows; Tink non-writer never upserts or
  generates; wait-then-load with a stub that appears on the second poll.
- Forced Docker: [`scripts/repro-auth-keyset-readiness.sh`](../../scripts/repro-auth-keyset-readiness.sh)
  Auth-first negative and positive (not a lucky full-stack clean-start).
- `scripts/db/verify-grants.sh` asserts SELECT-only blob and encryption-key for Auth/Integration.

### Related Decisions

- Tink keyset concurrent read / reload path: [ADR-0008](#adr-0008-tink-keyset-sync-concurrent-read-path).
- Tink-native database keyset envelope: [ADR-0011](#adr-0011-tink-native-database-keyset-envelope).
- **Supersession (storage modes):** FILE peripheral load and DATABASE/HYBRID file materialization are
  superseded by [ADR-0016](#adr-0016-keyset-blob-single-source-of-truth) (Admin-as-sole-writer and
  non-writer bootstrap-wait remain).

## ADR-0013 — Admin `ROLE_ADMIN` umbrella — keep vs split

### Metadata

- **ID:** ADR-0013.
- **Date:** 2026-09-16.
- **Status:** proposed.
- **Scope:** global (Admin API human authorization; Admin UI role chrome).
- **Owners:** Marc / Patrick (decision); platform architecture.
- **Decision pack:** [`decisions/2026-09-16-admin-role-umbrella/`](decisions/2026-09-16-admin-role-umbrella/README.md)
  (inventory, options A/B/C, test preamble, phasing, verdict draft).
- **Prior hygiene:** Path A keep-umbrella settled 2026-08-20 in
  [`hygiene/java-controller-role-validation/2026-08-16-pass-1.md`](hygiene/java-controller-role-validation/2026-08-16-pass-1.md)
  (`CTRL-ROLE-002` / `002b`). This ADR elevates that call to the global decision log for
  confirm / challenge.

### Context

Every authenticated human admin JWT-equivalent session receives Spring authority `ROLE_ADMIN`,
then `ROLE_GLOBAL_ADMIN` or `ROLE_TENANT_ADMIN`
(`AdminTokenAuthenticationFilter`). Shared operator controllers commonly use
`@PreAuthorize("hasRole('ADMIN')")`. Tenant isolation and Global-only privilege are **not**
implied by that umbrella; they require a second check (`AccessControlService.canAccess*`,
principal tenant scope, or an explicit `GLOBAL_ADMIN` gate). SEC-017 and CTRL-ROLE-001 showed
the fail-open class when the second check is missing. Service-level `@PreAuthorize("hasRole('ADMIN')")`
would not fix isolation either — Admin API services today do not use method-security annotations
for that reason.

The product still wants a sober model for a solo-maintained lab: either keep the umbrella and
make agent discoverability fail-closed in process, or split authorities greenfield-style and
estimate the cutover.

### Decision

**Proposed (draft for Patrick):** Option C executing Option A — **keep issuing `ROLE_ADMIN`**;
do **not** remodel filter assignment in application code in this decision cycle. Harden
discoverability and characterization tests. Treat dropping the umbrella as an optional later
atomic peel only if isolation defects recur after that hardening, or if a new role model is
funded as an explicit program. See the decision pack verdict for the full rationale.

Until status becomes `accepted`, treat Admin API `AGENTS.md` § Authorization at controllers as
the living operational canon (including the 2026-08-20 Path A sentence).

### Alternatives Considered

- **A — Keep umbrella + harden discoverability.** Preferred near-term execution path. Isolation
  remains object/list scoped; docs/rules/tests carry the load.
- **B — Split authorities greenfield-style.** Issue only type roles; annotate
  `hasAnyRole(GLOBAL,TENANT)` vs `hasRole(GLOBAL)`. Honesty gain for Global-only gates; does
  **not** replace `canAccess*`. Requires coordinated filter + ~36 annotation migration.
- **C — Hybrid / phased.** Accept A now; independent peels for 403→404 / dialects; optional
  annotation honesty; stop issuing `ROLE_ADMIN` only in an atomic final step. **Draft
  recommendation.**

### Consequences

- **Positive (if accepted as drafted).** No risky authz cutover; elevates prior hygiene to ADR;
  clear reopen criteria for B; separates deny-shape debt from role remodel.
- **Negative (if accepted as drafted).** Isolation stays opt-in per endpoint; agents that skip
  AGENTS can still ship umbrella-only get-by-id.
- **Neutral.** Admin UI continues to branch on `adminType`. Hide-existence and SQL-isolation
  workstreams remain separate.

### Impact

- **Affected components:** `ezkey-admin-api` (authz model), `ezkey-admin-ui` (role chrome only),
  `ezkey-tests` (isolation characterization).
- **Affected boundaries:** Admin human session authorities; not Auth API device protocol; not
  Integration API `ROLE_API_KEY`.
- **Living canon until accepted:** [`../../ezkey-admin-api/AGENTS.md`](../../ezkey-admin-api/AGENTS.md)
  § Authorization at controllers; [`../../docs/API_SECURITY_MATRIX.md`](../../docs/API_SECURITY_MATRIX.md)
  role story.

### Validation

- Decision acceptance is documentary (Patrick edits status).
- If accepted as drafted: optional root/agent pointer; fund ACS Tenant Admin unit matrix and
  keep `TenantCrossIsolationSecurityTest` + `EncryptionKeyControllerSecurityWebMvcTest` green on
  authz-touching changes.
- If B is later funded: characterization suite green before removing `ROLE_ADMIN` from the
  filter (see decision pack test preamble).

### Related Decisions

- None superseded yet. Hygiene Path A is provenance, not an ADR.
- Orthogonal: encryption key Global-only (SEC-017) remains; keyset writer ownership is
  [ADR-0012](#adr-0012-admin-owned-keyset-materialization).

## ADR-0014 — QA Sphere for test execution tracking

### Metadata

- **ID:** ADR-0014.
- **Date:** 2026-10-13.
- **Status:** accepted.
- **Scope:** global (test strategy, execution tracking, security-case sourcing).
- **Owners:** Marc.

### Context

Ezkey needs a durable place to track **manual**, **exploratory**, and **campaign** test execution
(Play closed testing, public-alpha rehearsals, operator charters) without turning the git corpus
into a run log or inventing a second compliance program. Automated unit, integration, and E2E
proof already lives in the repository and in
[`spec-test-traceability.md`](spec-test-traceability.md). Agents and humans also need a shared
taxonomy so case titles remain joinable across tools.

### Decision

Adopt **QA Sphere** (workspace `https://isd.eu1.qasphere.com`, project code `EZK`) as the
execution-tracking surface for manual, exploratory, and campaign runs. The **repository remains
the source of truth** for specifications, acceptance criteria, and automated evidence. Living
canon for taxonomy, nomenclature, pyramid split, and cold-agent MCP usage is
[`test-strategy.md`](test-strategy.md).

Standards posture for that canon:

- **ISO/IEC/IEEE 29119** — vocabulary and test levels (inspiration, not certification).
- **OWASP ASVS** (web/API) and **OWASP MASVS** (mobile) — sources of security cases, cited by
  code via norm tags.
- Complements [`normative-posture.md`](normative-posture.md); creates **no** parallel SOC 2 /
  attestation program.

### Alternatives Considered

- **Git-only issue/checklists for every manual run.** Rejected — noisy in the product-docs and
  PR board; poor campaign/session model for multi-tester passes.
- **Spreadsheet or ad-hoc Notion board.** Rejected — weak MCP/agent integration and weak
  durable join to repo case codes.
- **Full test-management suite with compliance workflow.** Rejected — accidental complexity and
  conflicts with the normative-posture “no parallel compliance program” lock.

### Consequences

- **Positive.** Clear split: repo = truth, QA Sphere = pointers + execution; shared `CODE` /
  case-title nomenclature; cold agents can use hosted MCP with env-var API keys.
- **Negative.** Humans must keep case bodies thin (links, not pasted specs) or the two systems
  drift.
- **Neutral.** MCP cannot delete and cannot edit custom fields; automated MCP results are
  flagged as such — web UI remains required for some admin actions.

### Impact

- **Affected components.** All taxonomy codes in [`test-strategy.md`](test-strategy.md)
  (Admin UI, APIs, mobile, demos, CLI, experimental PAM, core black-box, ops, docs).
- **Affected features.** None changed in product behavior; traceability matrices gain an
  optional pointer to QA Sphere campaigns when useful.
- **Affected boundaries.** Documentation and QA process only — no API contract change.

### Validation

- Taxonomy codes match existing module paths (verified at authorship).
- Cold-agent section stays free of secrets and tester personal data.
- Future campaign notes link milestones/runs in QA Sphere rather than duplicating run logs in
  git.

### Related Decisions

- Complements normative posture (SOC 2 vocabulary only): [`normative-posture.md`](normative-posture.md).
- Traceability home for automated proof remains [`spec-test-traceability.md`](spec-test-traceability.md).

## ADR-0015 — Management port separation (Actuator / JavaMelody)

### Metadata

- **ID:** ADR-0015.
- **Date:** 2026-10-19.
- **Status:** accepted.
- **Note 2026-11-21 (#1430):** `demo-app-acme` is removed. Its replacement, Demo Login, is a Node
  app without Actuator or JavaMelody, and Caddy no longer depends on the demo. The text below about
  Acme is historical.
- **Scope:** global (community host + Docker management surface).
- **Owners:** Platform / ops.

### Context

Actuator and JavaMelody reports must not share the public business HTTP port. The three core APIs
already used a separate management port; demo-app-acme still served Actuator on 8082. JavaMelody
without `management-endpoint-monitoring-enabled` would serve `/monitoring` on the business port.
Community management listeners defaulted to `0.0.0.0` inside the container (reachable from any
Docker peer).

### Decision

- **Management port = internal.** Never routed by Caddy. Community base compose binds
  `management.server.address=127.0.0.1`; healthchecks use `127.0.0.1`.
- **JavaMelody collection** stays on the business-port filter; **reports** are only
  `/actuator/monitoring` on the management port. Enabling JavaMelody without
  `management-endpoint-monitoring-enabled=true` fails startup. Enabling JavaMelody without
  `management.server.port` also fails (report would mount on the business port). Equal
  business/management ports fail startup. JavaMelody off + unset management port remains OK
  (local / IDE).
- **JM overlay** reopens management to `0.0.0.0` so the collector can scrape; verify/export fail
  if the overlay omits that reopen.
- **demo-app-acme** uses management port **8086**. Caddy observability deny remains defense in
  depth (unchanged).

### Alternatives Considered

- **Rely on Caddy deny alone for Acme Actuator.** Rejected — peer containers on the Docker network
  could still reach 8082 `/actuator`.
- **Bind community management to 127.0.0.1 even with JavaMelody.** Rejected — collector in another
  container would see an empty surface.
- **Bind local compose JVM management to 127.0.0.1.** Rejected for local Docker — peers such as
  `ezkey-pam/test/test_pam.sh` call `integration-api:7081` on the Docker network. Local harden instead
  publishes management host ports as `127.0.0.1:port:port` while the in-container bind stays
  `0.0.0.0` (PR B). **Decision (2026-10-19, #905):** after PR #889 set IDE defaults to
  `management.server.address=127.0.0.1`, Docker profiles must **explicitly** set `0.0.0.0` —
  leaving the key unset inherits the IDE default and breaks HAProxy healthchecks (backends DOWN,
  LB 503).

### Consequences

- **Positive.** Actuator off business ports for Acme; fail-closed JM misconfig; smaller residual
  SSRF surface when JM is off. Local host cannot reach management from non-loopback interfaces;
  IDE defaults bind management to `127.0.0.1`.
- **Negative.** The dangerous rolling pair is **new Acme image + old compose** (healthcheck still
  on `8082/actuator/health` → Acme unhealthy → Caddy `depends_on` blocks public APIs). Export
  refuses `--include-demo-acme --remote-up` without `--sync-operator-files` and checks remote
  compose for `8086/actuator/health`. Old image + new compose is usually OK (env vars move the
  port).
- **Neutral.** Spring Security `permitAll` `/actuator/**` on the management context is required for
  anonymous health and JM monitoring endpoint access.

### Impact

- Admin / Auth / Integration APIs, demo-app-acme, community compose, JM overlay, verify/export
  scripts, operator docs.

### Validation

- Unit tests for startup validator; dual-port `@SpringBootTest` (management health **200**,
  business `/actuator/health` exact **404**; Auth with JM: business `/monitoring` **403**;
  Admin/Integration minimal chains: business `/monitoring` **401** matching production LIVE;
  management `/actuator/monitoring` **200**).
- `verify-javamelody-non-exposure.sh --business-ports` expects native 404 on `/actuator/health`.

### Follow-up

- **N5:** `--check-jm-overlay-bind` is a static grep; a live `docker exec`/`ss` check when JM is on
  would be stronger (#866).
- **N6:** Closed by #905 — Docker profiles + compose set management bind `0.0.0.0`; HA API replicas
  keep management on `expose` only; CI `ha-smoke` probes each LB.
- **N7:** `JavaMelodyStartupValidator` is duplicated in acme (no ezkey-core dependency) — keep
  rules aligned until a shared module is justified.

### Related Decisions

- Observability locks in [`docs/SECURITY_POSTURE.md`](../../docs/SECURITY_POSTURE.md) § Observability.
- Community runbook: [`docs/lightsail/community-host.md`](../../docs/lightsail/community-host.md).

## ADR-0016 — Keyset blob as single source of truth

### Metadata

- **ID:** ADR-0016.
- **Date:** 2026-10-21.
- **Status:** accepted (direction adopted on GitHub
  [#952](https://github.com/mgagp/ezkey/issues/952); blob-only CAS cutover in progress on the
  implementation PR).
- **Scope:** global.
- **Owners:** Platform architecture / security.
- **Decision pack:**
  [`decisions/2026-10-21-keyset-storage-strategy/`](decisions/2026-10-21-keyset-storage-strategy/README.md).

### Context

At-rest encryption uses a Tink keyset wrapped by a file-based master key. ADR-0008, ADR-0011, and
ADR-0012 retained three storage modes (`FILE`, `DATABASE`, `HYBRID`) and, in `DATABASE`/`HYBRID`, a
keyset **file cache** beside `ezkey_keyset_blob`. Multi-instance hardening (#936) repeatedly hit
divergence between file and blob (blockers B2, B5, B6). Real deployments already run `DATABASE`;
`HYBRID` has no production user. Keeping dual authority is accidental complexity.

### Decision

1. **`ezkey_keyset_blob` is the only runtime source of truth** for the Tink keyset. API processes do
   not read, write, or delete a keyset file.
2. **Remove `FILE` and `HYBRID`** modes and related flags. Windows and crypto-api align on
   database-backed load. `master.key` remains a file/secret.
3. **crypto-api** runs **only** in the disposable local clean-start stack (Marc deployment models,
   2026-10-21: local clean-start · Lightsail VMs · future AWS/#953; no hybrid laptop+remote-DB). It
   uses a read-only DataSource and a SELECT-only DB role on `ezkey_keyset_blob` (no
   `ezkey_encryption_key`); AEAD recovery reloads the blob; split health; never
   a degraded start (the `required` switch itself is gone since
   [#942](https://github.com/mgagp/ezkey/issues/942)). JPA for the blob is registered via Boot
   `AutoConfiguration` after `DataSourceAutoConfiguration` (not component-scanned
   `@ConditionalOnBean` alone — that ordered before the pool and yielded 0 repositories).
4. **Online rotation** remains, **DB-CAS-first** and fail closed. Invariants 1–3 are a **new CAS
   protocol** inspired by #936 (install only after successful CAS). Invariants 4–8 carry from that
   line (short tick; unknown kid fail closed; DB errors never generate; no DELETE/TRUNCATE of the
   blob / no API unlink of key material / disable-kid does not delete the envelope; legacy blob
   fails startup without overwrite).
5. **Decrypt paths fail closed** (fix `EncryptionService.decrypt` returning ciphertext as
   plaintext) in the cutover PR. Logs carry **kids** (and versions) only. `audit-hmac.key` is mode
   `600` on POSIX. Secrets volumes keep **master + audit keys only**.
6. Supersedes storage-mode dual-authority statements in ADR-0008, ADR-0011, and ADR-0012. Encrypted
   off-host backup, KMS, and production HA remain [#953](https://github.com/mgagp/ezkey/issues/953).
   CLI import/export is an adjacent thin PR. `KEY_ROTATION_PROCEDURES.md` updates in the cutover PR.

### Alternatives Considered

- **Keep three modes with stricter file rules (finish #936 as-is).** Rejected — recurring review
  cost; HYBRID unused; blockers are conceptual.
- **File-only + orchestrator secrets.** Rejected — loses hot rotation and Admin promote without a
  large ops rewrite.
- **KMS envelope now.** Deferred — extension of blob-only once #953 funds it; self-host needs a
  local fallback anyway.
- **D′ keep exclusive FILE for single-instance.** Rejected unless a real offline-without-Postgres
  need appears; Windows already needs Postgres for the app.

### Consequences

- **Positive.** Single authority; B2/B5/B6-class bugs disappear by construction; backup mental model
  is DB + master key; crypto-api shares the same load path.
- **Negative.** No keyset-file cache as informal backup; crypto-api requires Postgres even in lab;
  community leftover file must be handled deliberately on upgrade.
- **Neutral.** Master key remains on disk/volume until a future KMS ADR.

### Impact

- `ezkey-core-security` (`TinkKeyManager`, `EncryptionService`), Admin/Auth/Integration/crypto-api
  config, Docker HA volume story, Windows profiles, grants matrix, operational and security docs.
- Issues: [#952](https://github.com/mgagp/ezkey/issues/952), related
  [#942](https://github.com/mgagp/ezkey/issues/942), [#953](https://github.com/mgagp/ezkey/issues/953);
  supersedes [#936](https://github.com/mgagp/ezkey/pull/936).

### Validation

- Characterization suite flipped to post-cutover assertions (`KeysetStorageCharacterizationTest`).
- Mutation-probed tests for all eight invariants (`KeysetBlobOnlyInvariantTest`).
- Real-Postgres CAS (`KeysetBlobCasPostgresTest`, retargets [#938](https://github.com/mgagp/ezkey/issues/938):
  Hibernate `@Version` + app pre-check, not `updateKeysetIfVersionMatches`).
- Transactional install boundary (`KeyRotationTransactionalInstallPostgresTest`): live handle
  installs only afterCommit when `KeyRotationService` `@Transactional` is active.
- Host ladder: Mac → Windows → community in-place upgrade
  ([`community-upgrade-impact.md`](decisions/2026-10-21-keyset-storage-strategy/community-upgrade-impact.md)).

### Related Decisions

- Supersedes dual-authority / FILE-cache implications in
  [ADR-0008](#adr-0008-tink-keyset-sync-concurrent-read-path),
  [ADR-0011](#adr-0011-tink-native-database-keyset-envelope),
  [ADR-0012](#adr-0012-admin-owned-keyset-materialization).
- Complements always-on encryption work in [#942](https://github.com/mgagp/ezkey/issues/942).

## ADR-0017 — Product versioning — one SemVer for the monorepo

### Metadata

- **ID:** ADR-0017.
- **Date:** 2026-11-04.
- **Status:** accepted.
- **Scope:** global.
- **Owners:** Product / release (Marc).
- **Trace:** [#1211](https://github.com/mgagp/ezkey/issues/1211) step 1.

### Context

Ezkey is a monorepo (backends, Admin UI, demo surfaces, CLI, PAM, mobile) with no product
releases yet. Deploy identity today is the git SHA
([`docs/VERSIONING_AND_DEPLOY_TRACEABILITY.md`](../../docs/VERSIONING_AND_DEPLOY_TRACEABILITY.md)).
Existing tags such as `methodology/*` and `deploy/*` are not product versions. OpenSSF Best
Practices asks for SemVer and unique version tags; the project needs a minimal solo-maintainer
scheme before tooling or the first tag.

### Decision

Ezkey uses **Semantic Versioning** with **one product version for the whole monorepo**
(backends, Admin UI, demo, CLI, PAM, mobile). The product starts at **`0.2.0`**. While the line
is **`0.x`**, there is **no stability promise** (lab / public-alpha posture).

**Trace:** One SemVer for the whole monorepo starting at `0.2.0` (0.x = no stability) —
a tag must name everything shipped together; per-module versions are too costly for a solo
maintainer — Marc, 2026-11-04, [#1211](https://github.com/mgagp/ezkey/issues/1211).

**Trace:** First product version is `0.2.0`, not `0.1.0` — Play already shipped
`versionName` `0.1.2-alpha`, and the mobile version must not go backwards —
Marc, 2026-11-04, [#1211](https://github.com/mgagp/ezkey/issues/1211).

Operational detail for tags, non-product namespaces, mobile `versionName` / `versionCode`, and
SHA complementarity lives in
[`docs/VERSIONING_AND_DEPLOY_TRACEABILITY.md`](../../docs/VERSIONING_AND_DEPLOY_TRACEABILITY.md).
POM / npm / SDK / Android / CLI alignment tooling is implemented in
[#1211](https://github.com/mgagp/ezkey/issues/1211) step 2 (`scripts/sync-version.sh`,
`scripts/check-version-alignment.sh`); see
[`docs/VERSIONING_AND_DEPLOY_TRACEABILITY.md`](../../docs/VERSIONING_AND_DEPLOY_TRACEABILITY.md)
§ Alignment mechanisms.

**Exception — Jenkins lab plugin SemVer.** The experimental Jenkins lab plugins under
`ezkey-jenkins/` (`ezkey-lab-auth`, `ezkey-lab-hello`) keep their **own** plugin SemVer
(e.g. `0.1.0-SNAPSHOT` on the HPI artifact). They are lab-only Jenkins artifacts **outside** the
product ship set; forcing them onto the monorepo product line would couple an experimental
SecurityRealm to every product cut. They **do** consume the Java SDK at the product Maven
coordinate (`ezkey.sdk.version` / install-file pins), which the version-alignment gate checks.
**Trace:** Jenkins lab plugin SemVer stays independent; SDK consume pins follow the product line —
[#1211](https://github.com/mgagp/ezkey/issues/1211) step 2.

### Alternatives Considered

- **Per-module / per-surface SemVer.** Rejected — a single ship event would need many tags and
  constant alignment work; too expensive for a solo maintainer.
- **Start at `0.1.0`.** Rejected — Play already shipped `versionName` `0.1.2-alpha`; the mobile
  (and therefore monorepo) product line must not go backwards.
- **Start at `1.0.0`.** Rejected — would imply a stability promise Ezkey does not make in lab /
  public-alpha posture.
- **Defer any product version until registries publish.** Rejected — OpenSSF and operator clarity
  need a named product version before the first annotated tag; SHA remains the live deploy SOOT.
- **Fold Jenkins lab HPI SemVer into the product line.** Rejected for now — lab SecurityRealm
  outside the product ship set; SDK pins still follow the product coordinate (#1211 step 2).

### Consequences

- **Positive.** One tag can name everything that ships together; docs and OpenSSF answers stay
  simple; SHA ledger remains valid until and after the first product tag.
- **Negative.** Surfaces that historically drifted (e.g. mobile Play uploads) must eventually
  follow the shared product line; independent cadence requires an explicit later decision.
- **Neutral.** `methodology/*` and `deploy/*` tags continue unchanged and are not product versions.
  Jenkins lab plugin SemVer remains an explicit exception (see Decision).

### Impact

- All shippable surfaces in the monorepo.
- [`docs/VERSIONING_AND_DEPLOY_TRACEABILITY.md`](../../docs/VERSIONING_AND_DEPLOY_TRACEABILITY.md),
  release checklist work under [#1211](https://github.com/mgagp/ezkey/issues/1211), mobile Play
  version policy docs.

### Validation

- Docs-only for step 1 (this ADR + versioning doc). No tag and no release in this change.
- Later steps of [#1211](https://github.com/mgagp/ezkey/issues/1211) prove alignment tooling and
  the first annotated `v*` tag.
- Steps 3 and 4: [`RELEASING.md`](../../RELEASING.md), [`CHANGELOG.md`](../../CHANGELOG.md) and
  `.github/workflows/release.yml` (a `v*` tag builds the JARs from the tag and opens a draft
  pre-release); the first tag is cut on the maintainer's go.

### Related Decisions

- Complements deploy SHA ledger conventions in
  [`docs/VERSIONING_AND_DEPLOY_TRACEABILITY.md`](../../docs/VERSIONING_AND_DEPLOY_TRACEABILITY.md).

## ADR-0018 — Connector SPI for external services

### Metadata

- **ID:** ADR-0018.
- **Date:** 2026-11-05 (proposed 2026-11-04).
- **Status:** accepted by Marc after
  [critical review](hygiene/critical-review/2026-11-05-pr1209-connector-spi.md)
  (GitHub [#1206](https://github.com/mgagp/ezkey/issues/1206)).
- **Scope:** global.
- **Owners:** Platform architecture / security.
- **Decision pack:** [`decisions/2026-11-04-connector-spi/`](decisions/2026-11-04-connector-spi/README.md).

### Context

Design principle #16 sends optional third-party capabilities through an SPI, but `V-2026-0005` kept
email in the core with Java Mail, and `V-2026-0007` defined an HTTP adapter for SMS only. Directory
sync (Active Directory, LDAP) had no model, and its data flows the opposite way from delivery. The
Admin API machine-to-machine hatch was removed on purpose (`I-2026-08-29`).

### Decision

1. **Connectors are separate processes reached over versioned HTTP contracts.** Ezkey remains fully
   operational with none configured.
2. **Email is a connector, like SMS.** There is one principle, and no email library in the core.
3. **Direction follows the family.** Ezkey calls delivery connectors, synchronously and on operator
   action. Directory connectors call Ezkey, with outbound connections only.
4. **Provider credentials stay on the connector side.** Ezkey holds only what it needs to reach or
   authenticate a connector.
5. **One message never carries both factors.** Email carries the QR; the challenge stays on screen or
   goes by SMS later. An admin activation code alone yields both factors (`POST /activate`), so it
   never goes through a connector, by email or SMS. The core enforces this.
6. **Connector code incubates in the monorepo** under `ezkey-connectors/`. Extraction is a later question.
7. **Families share conventions, not a framework.** Each family has its own small contract.
8. **Connectors are never synchronized with each other.** Scanning starts a sequence and the person
   needs both items in hand first, however far apart they arrived. The operator passes on whatever no
   connector sends, by any means they accept.

### Alternatives Considered

- **Email in the core.** Simpler to deploy, but leaves two models and would not test the SPI on a real
  case. Rejected by Marc on 2026-11-04.
- **Shared application schema.** Couples connectors to the schema. Rejected.
- **Dedicated exchange table with a restricted role.** Removes the outbound client and survives a connector
  outage, but a job the connector can read needs the QR's bearer secret in a readable form, and the state
  to manage grows. Not retained on 2026-11-06. Reopen on automatic sending, starting from an outbox inside
  the core that keeps the REST contract (decision pack).
- **Message queue.** New infrastructure for an SME, against principle #7. Rejected; reopen on real volume.
- **In-process plugins.** Brings vendor SDKs and secrets into the API process. Rejected.
- **Connector polling Ezkey for delivery jobs.** Requires stored jobs holding secret material. Rejected for now.
- **Secrets stored in Ezkey.** Allows configuration in the Admin UI, but requires a vault and enlarges
  the impact of a compromised database. Rejected.

### Consequences

- **Positive.** The core stays vendor-free, a compromised Ezkey database reveals no provider credential,
  and a mock connector gives CI, QA and prototypes one fixture.
- **Negative.** One more container for an operator who wants email, two places to configure, and a new
  contract to version. A stolen connector credential reveals no provider secret but can still send as
  the organisation. A send path can be abused as a mail relay, so it needs a fixed template and daily
  caps (decision pack). The denial for evaluator sessions and self-registered community tenants left
  with self-registration (2026-11-18, #1365): no tenant is created anonymously any more.
- **Neutral.** Integrated delivery stays first-class. `V-2026-0007` keeps its HTTP adapter decision.
  Automatic sending remains out of scope until a dedicated decision.

### Impact

- **Affected components.** `admin-api`, `admin-ui`, `infra`, `docs`, new `ezkey-connectors/`; later a new
  inbound surface and enrollment schema changes for directories.
- **Affected boundaries.** A new outbound trust boundary (delivery) now; a new inbound machine boundary later.

### Validation

- Mock connector scenarios run as a CI gate: send, provider error, unknown outcome, slow connector,
  rejected credential, no connector.
- A canary test on the real output of all containers looks for bearer material on the send path, including
  base64 and PNG shapes. It shows known shapes are absent in the scenarios played, not that no path leaks.
- Real proof: a QR received by email enrolls a phone, locally and then on the community instance.

### Related Decisions

- Refines design principle #16; supersedes the email transport in `V-2026-0005`; keeps `V-2026-0007`.
- Related: ADR-0016 (existing at-rest encryption, reused for any connector credential Ezkey stores).

## ADR-0019 — Enrollment invitation is the proof token

### Metadata

- **ID:** ADR-0019.
- **Date:** 2026-11-08.
- **Status:** accepted by Marc in the enrollment-id study (this change).
- **Scope:** global (Auth API bind, Admin QR, mobile, Demo Device, Dart SDK).
- **Owners:** Platform architecture / security.

### Context

The enrollment invitation (QR JSON, and the same payload used for paste and future deep links)
carried `enrollmentId`, `enrollmentProofToken`, and optional `authUrl`. `enrollment_id` is an
identity column. It is the primary key, the operator handle, and a field inside signed payloads.
It is not a secret. Putting it in the invitation made a sequential id look like part of the
credential, and it was the only reason the legacy `id|token` paste existed.

The device does not need the id before bind. `POST /api/v1/enrollments/bind` already returned
`enrollmentId`. The proof-token hash is unique (`uq_enrollment_proof_token_hash`), so the server
can resolve the row from the token alone.

Read-once binding stays. A matching token moves `CREATED` to `BOUND`. The id alone never did that.
Unauthenticated `POST /verify` can still mark a `CREATED` row `INVALID` from a guessed id before
any proof check. That burn is a separate issue. Dropping the id from the QR does not fix it and
must not weaken one-shot invalidation after a real bind.

`authUrl` stayed optional in this decision. Making it required touched the mobile
`EZKEY_API_BASE_URL` fallback and local stacks, so it was a successor change: see *Successor:
`authUrl` required* below (#1300).

### Decision

1. The invitation is `enrollmentProofToken` and `authUrl` (`authUrl` required since #1300).
   `enrollmentId` is not an invitation field. A leftover `enrollmentId` key is ignored. It is not
   documented and it is not sent to the server.
2. `POST /api/v1/enrollments/bind` accepts the proof token only. The server loads the row with
   `findByEnrollmentProofTokenHash` (not the active-only finder: a `CREATED` enrollment is
   inactive). The response still returns `enrollmentId`.
3. Clients store that returned id and use it for verify, pending, respond, signatures, local ids,
   and keystore aliases. Signature canonical forms do not change.
4. The legacy `id|token` paste leaves with the id. A controlled bypass may paste `proofToken|authUrl`.
5. No new database index. The existing unique hash constraint is the lookup.

### Consequences

- An already-printed QR that still contains `enrollmentId` still binds, because parsers ignore that
  key. An old client that requires the id inside the QR must take it from the bind response.
- Copy-token in Admin UI was already the proof token alone. That clipboard value is enough to bind.
  That was true before this decision as well, once the id was known or omitted by a client that
  only sent the token.
- `authUrl` optionality was unchanged here; #1300 changed it (below).

### Successor: `authUrl` required (#1300)

1. `authUrl` is a required field of the invitation. An invitation without a server address cannot
   say which Auth API to call, and a real install, a desktop authenticator or a third-party
   authenticator has no `EZKEY_API_BASE_URL` fallback. Lab posture: fail closed over reach.
2. The Admin API refuses to start without a valid `ezkey.qr.auth-base-url` (absolute `http` or
   `https` URL with a host, no user info, query or fragment). The check is the shape only; whether
   plain `http` is acceptable stays the authenticator's rule (the mobile app: loopback hosts only).
   Failing at startup keeps the failure with the operator, not with the first enrollment.
3. Authenticators refuse an invitation without `authUrl` (mobile, `ezkey_dart`, Demo Device QR
   import) and the mobile app drops the `EZKEY_API_BASE_URL` fallback for enrollment. A stored
   enrollment keeps the `authUrl` it was bound with.
4. Local Docker defaults the property to `http://localhost:8080` (this machine only). Phones and
   real installs set the public URL. The Auth API keeps its property optional: it composes no
   invitation.
5. Rollout: an old mobile build still binds a new invitation (it ignores nothing it needs), but a
   new mobile build refuses an old invitation printed without `authUrl`. No wire change on bind.

### Related Decisions

- ADR-0007 (proof tokens stored as hashes).
- `docs/SECURITY_POSTURE.md` (sequential ids are not a secret once known).
- `I-2026-11-03-enrollment-invitation-links` (links use this invitation, without `enrollmentId`).

## ADR-0020 — Database errors reach the API through three paths, not a code table

### Metadata

- **ID:** ADR-0020.
- **Date:** 2026-11-26.
- **Status:** accepted by Marc in #1267 (this change).
- **Scope:** global (all Spring services on PostgreSQL: Admin, Auth, Integration APIs, core).
- **Owners:** Platform architecture.

### Context

#1267 reproduced on PostgreSQL two recoveries that could not work. `AlertService.raiseOrTouch`
and `IntegrityAsyncJobService.start` caught a unique violation, then read the winning row in the
same transaction. PostgreSQL had already aborted that transaction, so the read failed: a first
alert raised twice at once crashed the second producer, and a second concurrent Start of an
Integrity job returned an unlogged 500 instead of the intended 409 busy. H2 and mocks hid both.

The question behind it: how should PostgreSQL errors become functional responses? A table that
maps each SQLSTATE or constraint name to a business code is the usual first idea. It has to be
kept in step with every migration, and it mostly duplicates what Spring already does.

### Decision

A database error takes one of three paths.

1. **An expected race is settled in SQL.** When a concurrent insert is a normal outcome and the
   caller must go on (get-or-create, raise-or-touch), write it as `INSERT … ON CONFLICT … DO
   NOTHING` (or `DO UPDATE`) and branch on the result. The transaction stays healthy.
2. **A refusal is a business exception.** When the race only means "no" (slot busy, name taken),
   let the violation end the transaction and throw the business exception the API already maps
   (for example `IntegrityAsyncJobBusyException` → 409). Any read needed for the message runs in
   a fresh transaction (`REQUIRES_NEW` on a separate bean), never in the failed one. Recognise
   the case from Spring's translated exception type, and from the constraint name only when one
   table has several unique constraints.
3. **Everything else goes to the global handlers.** Spring already translates SQLSTATEs into
   `DataAccessException` types (`DataIntegrityViolationException`, `DuplicateKeyException`,
   optimistic-lock failures). The existing handlers map those few types; anything unexpected is
   a 500 with a generic body and an ERROR log carrying the cause.

Never catch a `DataAccessException` and keep using the same transaction. Apply this rule to new
code and to each case observed in the field, one at a time. Existing code is not swept.

### Alternatives Considered

- **SQLSTATE or constraint-name → business-code table.** Rejected: every migration must update
  it, and Spring's exception translation already covers the generic part.
- **Catch, then re-read in the same transaction.** Rejected: works on H2, fails on PostgreSQL.
- **Retry the whole transaction on any integrity error.** Rejected: hides real bugs and
  multiplies side effects such as audit entries.

### Consequences

- **Positive.** No mapping to maintain. Races resolve without errors where they are expected;
  refusals keep their typed 409; unknown failures are visible in the logs.
- **Negative.** `ON CONFLICT` is PostgreSQL SQL in a native query. Tests for these paths must
  run on PostgreSQL (Testcontainers tier, `docs/DEVELOPMENT.md` § CI), not H2.
- **Neutral.** The Admin API keeps its existing `DataIntegrityViolationException` → 400
  `data-constraint-violation` safety net. Where a duplicate is an expected outcome, path 2 gives
  the 409.

### Validation

- `AlertServiceConcurrentRaisePostgresTest` and
  `IntegrityAsyncJobPostgresTest#start_losingInsertRace_refusedAsBusy` hold a competing insert
  open on a second connection, let the service block on the unique index, then commit. Both were
  red before the fix for the reason above.
- Startup keyset sync on an empty table (#747, 2026-11-29): two HA Admin API nodes syncing at
  once logged Hibernate `SQLState 23505` on `ezkey_encryption_key_pkey` even though startup
  survived; `EncryptionKeyRepository.insertIfAbsent` (`ON CONFLICT (key_id) DO NOTHING`) settles
  it. `KeyRotationServiceConcurrentSyncPostgresTest` (moved off H2) was red on the old code.
- `GlobalExceptionHandlerLoggingTest` proves both Admin API 500 handlers (`RuntimeException`, which
  catches `DataAccessException`, and `Exception`) log at ERROR with the cause.

### Related Decisions

- ADR-0003 (RFC 9457 error contract).
- [Stabilization lesson 7](hygiene/stabilization-lessons/README.md#design) (a caught database error
  does not recover the transaction).

## ADR-0021 — The challenge code selects the attempt; attempts coexist

### Metadata

- **ID:** ADR-0021.
- **Date:** 2026-12-02.
- **Status:** accepted by Marc in #1646.
- **Scope:** global (Auth API pending and respond, attempt creation in core, Admin API sign-in,
  Integration API create, mobile app, Demo Device, SDKs, connectors).
- **Owners:** Platform architecture, Mobile, Auth API.
- **Implementation status:** phase 1 (#1648, mandatory code on admin sign-in, blocking login
  removed), phase 2 (#1649, every attempt carries a code, optional flags removed) and phase 3
  (#1650, contextual authentication retired: fields, columns, DTOs, SDKs and documents; the v1
  pending payload keeps two empty slots) implemented; phase 4 (#1651, re-cut 2026-12-06: the
  flip of the pull, required code, one pending signature format, no v1) implemented; phase 5 (#1652,
  create side only: coexistence, cap, unique codes, `PendingAttemptPolicy` and supersession removed)
  implemented (each phase PR updates this line).

### Context

#1642 showed that a third party who knows a username can create an authentication attempt that
silently replaces the live one. Under the `REPLACE` policy (the default, and the only policy of the
system integration that carries admin sign-in), the newer attempt expires the older, and the phone
serves the most recent attempt. The person who has just clicked "Sign in" approves, and the
session goes to the attacker. The device signature is valid throughout: the gap is the binding
between the person and the attempt. The `waiterSecret` binds an attempt to the browser that
created it, which may be the attacker's.

The challenge code (#960) blocked this only when requested, and it was optional. Making it
mandatory still leaves a 1-in-90 chance per sign-in, and an attacker who watches the victim's
screen can draw again until his code matches, because a new attempt replaces the old one at no
cost (the probability model is in #1642). Every remedy explored in #1642 kept one premise: the
server picks one attempt, and the code checks it afterwards.

### Decision

The code the person reads on the initiating screen **selects** the attempt.

1. **Every attempt carries a code.** The flags that made it optional are removed:
   `challengeRequested` (attempt create, admin sign-in), `authAttemptChallengeRequired`
   (enrollment) and `challengeRequired` (admin).
2. **Attempts coexist.** No attempt replaces another. An enrollment holds at most k live
   (`PENDING` or `READ`) attempts, k = 3 by default; a create beyond the cap is refused with `409`
   and `Retry-After`. A new attempt's code is drawn among the values no live attempt of the
   enrollment holds, under the existing per-enrollment create lock. `PendingAttemptPolicy`
   (`REPLACE` and `REFUSE`) is removed.
3. **Code-selected pull.** The person types the code on the phone before the pull. `POST /pending`
   carries it inside the device-signed data, and the server returns the live attempt that holds
   it, or `204` when none does. Respond reuses the code. The entry is free-length (2 to 6 digits),
   so the code length is not announced in any payload; `ezkey.core.auth-attempt.challenge-digits`
   therefore gets a minimum of 2, validated at startup.
4. **One direction for codes.** Codes travel from the initiating screen to the phone, never the
   other way.
5. **Interaction invariant.** The person who initiates is the person who approves, in the same
   breath ([`design-principles.md`](design-principles.md) §18). Approval by a third party is outside
   the model.
6. **Contextual authentication is retired** (`contextTitle`, `contextMessage`): its only
   non-redundant use is a third-party approver, which the invariant excludes.
7. **Old clients fail closed** once the flip ships: a pull without a code is refused. There is no
   adopter and no SLA, so the breaking change is accepted. ezkey.online is a community instance
   holding test data only; the worst case is re-enrolment, and `admin.community` has a recovery
   code. There is no per-phone gate, no migration ceremony, and the legacy code-less pull is not
   kept for transition.

### Amendment 2026-12-06 (phase 4 re-cut)

The additive phase 4 (both pull shapes, a version tag on the response string) existed only to keep
released apps working. With no adopter and no history to carry (§7), it is replaced by the flip of
the pull: `authAttemptChallengeResponse` is required on `POST /pending`, the device signs
`<deviceProofToken>|<code>`, the integration signs one format,
`<authAttemptProofToken>|<authAttemptId>|<code>` (no version tag, no `challengeRequired`, no reserved
slots), and a request without the code is a validation `400`. `REPLACE` still runs until phase 5: a
replaced victim's pull answers `204`, so the phone never serves the attacker's attempt. Phase 5 is
the create side only. Variations weighed: [`TB-2026-12-02-code-selected-pull-and-coexistence`](backlog/TB-2026-12-02-code-selected-pull-and-coexistence.md) § Variations considered.

### Amendment 2026-12-17 (QR as a second carrier of the selection)

**Accepted for #1892, revised after the #1906 device walk.** The
[brief](backlog/TB-2026-12-17-qr-sign-in-fluid-path.md) records the signed strings and the
[idea](backlog/ideas/I-2026-12-16-qr-sign-in-fluid-path.md) records the owner's choices.
The [QR guide](../../docs/QR_SIGN_IN.md) holds the wire fixture, operating rules and limits.

**Implementation status:** slice 1 (contract and core, #1892) implemented: migration V46, the scanned
pull and the automatic respond on the Auth API, `knownBrowser` and the QR fields on the Integration
API create, the `auto-accept` switch on the Admin API, Demo Device, Dart SDK, Crypto API helper
types and `bruno/` (`auth-attempts-scanned/`). Slice 2 (TypeScript SDK and demo-login, #1902)
implemented. Slice 3 (#1906) covers mobile, the revised QR envelope, browser trust and
the security wording. Slice 4 owns the Admin UI controls and walkthrough.

1. **The QR is a second way to carry the selection,** for fluidity. The integrating screen shows the
   code and a QR holding the code plus a 128-bit attempt selector. The person scans instead of typing;
   the device signs `<deviceProofToken>|<code>|<selector>`, and the server selects the live attempt
   that holds both. The typed code stays available on every QR screen and its strings do not change.
2. **The rejected alternative below still stands:** the QR is not a binding of the screen to the
   phone, and it is not offered as hardening. It does not stop real-time proxy phishing (R1 of the
   idea). On the scan path it removes two residuals of this ADR (a typo onto a live attacker code,
   the same code drawn again after expiry), because it selects one exact attempt.
3. **Signed eligibility for auto-accept.** A scanned pull gets the pending string
   `<proofToken>|<authAttemptId>|<code>|<eligible>`. The server signs `true` only for a scanned
   match, an attempt the integration created as coming from a known browser, an integration whose
   Tenant Admin enabled auto-accept, and never for the system integration or an administrator's
   enrollment. The phone also requires opt-in for the selected account. A valid `false`
   leads to the card. An unverifiable flag stops the scan.
4. **The scan can be the approval gesture.** Explain that before aiming the camera. Retain
   any required phone confirmation. A cancellation sends nothing. The app can enforce its
   own preference independently. A fresh server-mandated biometric policy and attestation
   are separate work. Automatic mode in the audit identifies the signed response only.
5. **Preserve short codes.** They select within an enrollment already chosen by the person.
   Home still needs to choose a key. The original `EZKA1` assumed the phone had an
   integration ID. It had an enrollment ID, and several accounts can share an integration
   anyway (#1908). `EZKA2` uses the existing device public key to recompute a per-attempt
   hint locally. No stable ID, bind change or trial requests. A party with the key or its
   hash can correlate a QR. Only one match permits one pull to the stored URL. A typed
   client remains compatible. Old scan formats are rejected.
6. **Relay remains possible (L5, R5).** The scan can remove an opportunity to refuse.
   Retire the earlier comparison with typed-code phishing exposure. A previously approved
   browser, including one used in a phish, may be recognized. Show the result and a way
   to disable future automatic approvals. The service must bound recognition to 30 days
   idle and 90 absolute, bind completion to the starting browser and serialize revocation
   with session issuance. A stale approval cannot restore a forgotten association.

### Alternatives Considered

- **Mandatory code, replacement kept.** Rejected as the end state: 1 in 90 per sign-in, and
  re-drawing defeats it when the screen is visible. Kept only as the interim mitigation
  (phase 1).
- **Per-enrollment create limit, or counting a replacement as a failure.** Rejected: an
  anonymous caller could exhaust the quota or arm the victim's cooldown, the reason supersession
  never counted (#992, #1311).
- **Longer codes (4 to 6 digits).** Rejected: they divide the odds but keep the premise, and need a
  mobile release per change.
- **A QR code that binds the screen to the phone.** Rejected: it adds camera, accessibility and
  fallback work (the fallback must match its entropy) and does not stop real-time proxy phishing
  either; selection by code already removes substitution.
- **Showing context (IP, browser, location) on the phone.** Rejected: nobody judges an IP in three
  seconds, and it does not bind anything.
- **`REFUSE` (one live attempt).** Rejected: one anonymous create blocks the person for the whole
  TTL, and their own retry is refused too. Coexistence does not remove that denial (see
  Consequences): it raises its price from one create to k per TTL and tolerates a retry.
- **Push or WebSocket delivery.** Rejected: it reverses ADR-0002, brings back prompt fatigue, and
  still needs a code.
- **Any code travelling the other way** (the inverted mode of
  `I-2026-10-21-inverted-challenge-code-mode`, the presence-code idea recorded in #1605).
  Rejected: two directions confuse the person, and the code already does the binding.

### Consequences

- **Positive.**
  - While the person's attempt is live, blind substitution is impossible rather than improbable:
    only that attempt holds that code. Drawing again cannot obtain that live code.
  - The early-expiry signal of #1642 goes away, because an attacker's attempt no longer expires
    when the person signs in. The activity oracle does not go away, and targeted denial does not
    go away: the presence signal at k−1 remains, and filling the cap still denies the sign-in
    (see residual risks). Neither is a takeover.
  - Two digits remain defensible for this threat.
  - The protocol surface shrinks: no policy field, no code flags, no context fields, and no
    single-call blocking admin login.
- **Negative.**
  - Every client changes:
    - the device side signs a new pending request;
    - the relying-party side must always display the code;
    - an older mobile app stops working at the flip.
  - Named residual risks, which land in `docs/SECURITY_POSTURE.md` when phase 5 ships:
    - **A typo that lands on an attacker's live code:** about P(typo) × (k−1)/89 per sign-in. The
      card echoes the typed code so the person checks the screen once more.
    - **Filling the k slots (targeted denial):** with today's limits a single IP can hold a public
      admin enrollment at the cap. k = 3, the attempt TTL is 120 s, and admin login allows 15
      requests per minute per IP. A create that returns a pending attempt is not a failure, so the
      failure block (10 failures, then 30 minutes) does not trip, and `EXPIRED` does not arm the
      cooldown. The hold is indefinite denial of the person's sign-in, never a takeover. It is
      accepted, with no new control in this program. An alert is still raised.
    - **Presence signal at the cap (activity oracle):** an attacker who holds k−1 live attempts
      for a username learns whether the person has a live attempt (`409`) or not (`201`). The
      signal remains. It reveals timing, and it does not by itself take over the session.
    - **A code typed after the person's own attempt expired**, while an attacker's attempt holds
      the same code.
    - **Real-time proxy phishing:** out of scope.
- **Neutral.** The pull model (ADR-0002) is unchanged. The device's approve/deny signature is
  unchanged. Wrong codes at respond still mark the attempt `INVALID` and arm the cooldown; a code
  that matches nothing at pull touches no attempt.

### Validation

- **A two-actor test** (victim and attacker on the same username). It is red at phase 1, where
  the substituted attempt fails as `INVALID` (1 in 90 per sign-in, and an attacker who watches the
  screen and draws again can do better). At phase 5 it passes as "blind substitution of a
  still-live attempt is impossible". That claim leaves three residuals: a typo onto a live
  attacker code, the same code drawn again after expiry, and a real-time proxy that shows the
  attacker's code.
- **A PostgreSQL concurrency test:** concurrent creates on one enrollment leave exactly k live
  attempts with distinct codes.
- **Decoy parity at the cap** on admin sign-in.
- **No second JDBC connection on the anonymous paths** (#1603 rules).
- **The proof ladder** is in
  [`TB-2026-12-02-code-selected-pull-and-coexistence`](backlog/TB-2026-12-02-code-selected-pull-and-coexistence.md).

### Related Decisions

- ADR-0002 (user-initiated mobile polling; unchanged).
- ADR-0006 (device EC P-256 signatures; the pending request gains a canonical string).
- `docs/SECURITY_POSTURE.md` § Challenge-code direction (Decision #960), amended by this ADR.
- #1642 (finding), #1646 (program), #992 and #1311 (pending-attempt policy, removed), #834
  (countdown on the initiating screen, an earlier application of the invariant).

## ADR-0022 — Mobile encryption export position: no own confidentiality cryptography in the apps

### Metadata

- **ID:** ADR-0022.
- **Date:** 2026-12-09.
- **Status:** final (2026-12-14). Accepted by the owner in #1260 on the strength of the analysis in
  [`docs/security/mobile-encryption-export-position-2026-12.md`](../../docs/security/mobile-encryption-export-position-2026-12.md)
  (an engineering reading, not legal advice). It was provisional until the pre-upload check below
  passed and the Android work in #1744 landed. Both conditions are met: the pre-upload `.ipa`
  check passed on 2026-12-09, and #1744 is closed. Owner decisions the same day:
  [comment on #1260](https://github.com/mgagp/ezkey/issues/1260#issuecomment-7701461836).
- **Scope:** global (iOS app, Android app, App Store Connect and Play Console answers, public source).
- **Owners:** Mobile, Platform architecture.

### Context

Apple asks the export-compliance question for every TestFlight and App Store build; Google and the
US rules put the same duties on the publisher without a form. The publisher is an individual in
Canada, running a solo lab project with no market, no adopter and no certification sponsor
([product-intent.md](product-intent.md#nature-and-ambition), [Reach and platform floor](product-intent.md#reach-and-platform-floor)).
The analysis finds that the rules look
at what the app itself provides: authentication, signature and integrity are largely carved out;
transport and data confidentiality are not. The iOS app calls only operating-system cryptography.
The Android app also ships Conscrypt, a general-purpose TLS and AES library, as the first
provider, which is the one Android-only trigger.

### Decision

1. **Posture.** The apps provide authentication, signature and integrity cryptography only, and
   rely on the operating system for everything else. We do not add our own confidentiality
   cryptography (for example end-to-end encrypted sync) to the apps without reopening this ADR.
2. **iOS.** The `ITSAppUsesNonExemptEncryption` key stays **absent** from `Info.plist` (a durable
   declaration baked into each build must not be set ahead of this decision). The answer in App
   Store Connect is given per build: encryption limited to the Apple operating system, no
   documentation, no French declaration.
3. **Android.** The one trigger is the bundled Conscrypt. The first plan (raise `minSdk` to 33 and
   delete it) **failed validation on 2026-12-09**: the platform has no usable Ed25519 `KeyFactory`
   below API 37 (absent on 33 and 34; Keystore-only on 35 and 36), so the app cannot read an
   integration key without a bundled provider. **Decided by Marc the same day: raise `minSdk` to 37
   (Android 17) and delete Conscrypt (#1744)**, accepting about 0.9% device coverage (Google data
   2026-10-01): no Android adopter is expected in the coming months, reverting is a small change
   (restore Conscrypt, scoped to Ed25519), and adoption of API 37 is expected to grow. The quarterly
   floor review tracks the API 37 share; about 25% is the soft signal that the floor suits a wider
   audience. The AES/GCM seal of the stored secrets stays; the cipher is the platform's and the
   secret it protects is a credential. Implementation: #1744. No move past Play closed testing before it lands.
   It has landed (#1744 closed). Distribution on 2026-12-14 is the Play **internal** test track,
   not a closed test and not a public listing.
4. **Distribution reach.** Availability of our own store listings is limited, in App Store Connect
   and Play, to the countries the maintainer lists: initially Canada, the United States, the
   European Union and the United Kingdom, extended case by case. The stores can enforce it. It does
   not limit self-hosting by an adopter and is not a licence restriction on the MIT source.
5. **No counsel until a re-check trigger fires** (Q5, confirmed 2026-12-14). The bounded questions
   in section 8 of the analysis are kept and are asked only when a trigger fires.

### Recorded 2026-12-14 (#1260)

- **Q3 (a).** No annual 740.17(e)(3) self-classification report, relying on the "outside 5D002"
  reading. Revisit it when a re-check trigger fires.
- **Q5.** No counsel until a re-check trigger fires.
- **Q6.** The store-country reference list is Canada, the United States, the European Union (France
  included) and the United Kingdom, extended case by case and set in the consoles at public listing.
- **Q7.** v0.2.0 publishes four compiled JARs (migration, Admin API, Auth API, Integration API) on
  GitHub Releases, with GHCR images later. They use standard cryptography only, and the source is
  public (MIT). Publishing new compiled artifacts is a re-check trigger.
- **Q2** is overtaken by events.
- Play distribution is the **internal** test track, not a closed test. Remaining legal doubts are
  accepted and deferred to the triggers.

### Pre-upload check (condition for the first TestFlight upload)

Inventory the archived `.ipa`: no third-party cryptography library is linked (the analysis did not
inspect the binary). If one is found, stop and reopen this ADR.

### Re-check triggers

A first adopter; a public store listing; commercial use; any new confidentiality cryptography in an
app; a new availability country outside the chosen list; a change in the rules or in Apple's or
Google's questionnaire; publishing new compiled artifacts (Q7, 2026-12-14).

### Alternatives Considered

- **Set the plist key to `false` now.** Rejected: it is a durable declaration embedded in each
  build, and #1640 had set it against the #1260 lock (removed in #1740).
- **Raise to 33 and delete Conscrypt.** Failed validation (above).
- **Keep Conscrypt and scope it to Ed25519 (option a on #1744).** The recommended fallback and the
  way back if the floor is lowered; costs some code and tests and keeps the library in the build.
- **Raise the floor until the platform has a usable key factory (chosen).** Measured: first usable
  at API 37 (35 and 36 expose only the Keystore factory); 0.9% of devices today.
- **Single-purpose Ed25519 verifier (option c on #1744).** Not investigated beyond naming it.
- **Remove the AES/GCM seal.** Rejected: weakens protection at rest without simplifying the position.
- **Pay for legal advice now.** Rejected: disproportionate for a lab with no market; reconsidered at
  the triggers above.

### Consequences

- **Positive.** The iOS and Android positions match and are simple to state; a hostile reader finds
  one owner document and a list of what was not verified.
- **Negative.** About 99% of Android devices cannot install the app until API 37 spreads; accepted while there is no Android adopter. Unverified: Canadian rules,
  LCEN text, ANSSI live pages, Apple's questionnaire wording. The `.ipa` inventory passed on 2026-12-09
  (see Validation).
- **Neutral.** The public source stays MIT and open; distribution reach is the lever.

### Validation

- Pre-upload `.ipa` inventory above (iOS). **Passed 2026-12-09** on build 0.2.0 (202612091600), archived
  from `main` at `c0be4baf6`, signed export: `ITSAppUsesNonExemptEncryption` absent; no `.dylib` or `.a`;
  three frameworks only (`hermesvm`, `React`, `ReactNativeDependencies`); no OpenSSL, BoringSSL, mbedTLS,
  wolfSSL, libsodium or libgcrypt symbol in any Mach-O; the only OS cryptography imports are
  `SecItem*` and `SecRandomCopyBytes` (app) and `CC_SHA1`, `SecRandomCopyBytes` (React Native
  dependencies); the app's own cryptography is CryptoKit and Security. Repeatable with
  `ezkey_mobile/scripts/ios-ipa-crypto-inventory.sh <ipa>` (ADR-0022 is final as of 2026-12-14; repeat
  the inventory when a re-check trigger fires).
  Limit: the JavaScript bundle is Hermes bytecode, so it was checked by dependency list (no
  cryptography package in `package.json`) and string markers, not by decompilation.
- Ed25519 with no bundled provider: **failed on API 33 and 34, failed on 35 and 36 (Keystore-only factory), passed on 37** (instrumented test, RFC 8032 vectors, emulators, 2026-12-09, #1744). The implementation adds that test permanently and an APK/AAB inventory with no Conscrypt `.so`.

### Related Decisions

- #1260 (owner issue), #1740 (plist key removed), #1741 (analysis), #1744 (Android floor and
  Conscrypt), #1745 (quarterly API-floor review), #1724 (compileSdk and biometric).
- [`design-principles.md`](design-principles.md) §1 simplicity, §12 modern baseline.

## ADR-0023 — One previous protocol generation stays supported for mobile clients

### Metadata

- **ID:** ADR-0023.
- **Date:** 2026-12-31.
- **Status:** accepted (Marc, #1966).
- **Scope:** global (Auth API, Ezkey Mobile, device-side reference clients).
- **Owners:** Platform architecture, Mobile.

### Context

The server is updated in minutes. The mobile apps reach people later, through two stores and at each
person's pace. Until now the backend and the app moved together, so an incompatible change stopped the
installed apps until their next build. That was acceptable with no adopter. It is not a way to work
once people depend on the phone to sign in.

Owner direction (2026-12-31): the past is not repaired. What matters is a method that moves the
protocol cleanly and progressively at the next incompatible change.

### Decision

1. **Baseline.** The 0.3.x wire contract is generation 1. A generation counts incompatible wire
   contracts, not releases.
2. **Window.** The Auth API supports the current generation and the one before it, never more.
3. **Order.** The server is deployed first. Android and iOS builds then ship independently. Once one of
   them is distributed, a rollback keeps every generation still supported, or the fix goes forward.
   Returning to a server without the newer generation is an owner decision. A generation withdrawn for
   security never comes back.
4. **Sunset.** The previous generation is retired after an announcement and at least 30 days after its
   successor is available to both mobile audiences. Its code is then deleted. The window covers changes
   that keep existing enrollments. A change that forces re-enrollment is a separate owner decision.
5. **Security exception.** An unsafe contract can be withdrawn early, by owner decision, with the
   reason and the instructions published.
6. **Marker.** The request names its generation in an HTTP header on the existing `/api/v1` routes. An
   absent header means generation 1. An unsupported generation gets an RFC 9457 problem before any
   state change. Implemented by #2036 in v0.4.0, before the first generation 2. The
   refusal holds from the first server that reads the header. 0.3.x servers ignore it. It also covers
   only requests that reach the Auth API, so one edge schema accepts both generations during a window.
7. **One signed contract per request.** The generation selects it, and a failed verification is final.
   Signed strings that change meaning differ between generations, because the header is not signed. A
   change to a server-signed string also changes the device-signed string of the same operation, so a
   lost header fails before the decision is recorded.
8. **One generation per app build.** A newer app against an older server that reads the header shows a
   clear message instead of falling back. Reading QR codes is the exception, because a QR code is read
   before any header is sent: the newer app reads both formats, and the server issues the older one
   until the previous generation is retired.

The working method is owned by [`MOBILE_PROTOCOL_TRANSITIONS.md`](../../docs/MOBILE_PROTOCOL_TRANSITIONS.md).

### Alternatives Considered

- **Keep moving the server and the app together.** Rejected: store delivery makes it impossible to do
  at the same moment on two platforms.
- **A new major URL path (`/api/v2`).** Rejected: it duplicates every route for a change that usually
  touches one or two operations. The 2026-05-19 grilling (D7-1) had already set it aside.
- **A generation field in each payload.** Rejected: the generation decides how the body is read, so it
  belongs outside the body.
- **Infer the generation from the app version.** Rejected: store build numbers differ by platform, and
  other clients have none.
- **Apps that speak both generations.** Deferred to the first adopter: it covers self-hosters who
  update late, at the cost of two protocol paths in each app.
- **An open-ended window.** Rejected: every retained generation is a contract to test and secure.

### Consequences

- **Positive.** A person with an installed app keeps signing in while the next build reaches them.
- **Negative.** During a window the server carries two paths and their tests. A second incompatible
  change waits for the first retirement, so incompatible changes are better grouped.
- **Negative.** A phone updated by its store before a self-hosted server is updated cannot sign in
  there until the server is.
- **Negative, accepted (Marc, #1966).** A 0.3.x server processes a generation 2 request as generation 1
  and can change state before the app rejects the answer, for example by consuming an enrollment
  invitation. No adopter runs 0.3.x, so newer apps do not check for it first.
- **Neutral.** `0.x` still makes no general API stability promise. This covers the device protocol only.

### Validation

- #2036 pinned the automated client of generation 1 (`ezkey_dart` at `v0.3.1`) and ran it against the
  server that reads the marker: 22 of 22 cases passed.
- The first generation 2 fills the matrix in the method. Review this ADR after it.

### Related Decisions

- #1966 (this decision), #2036 (marker), #1582 (earlier exploration).
- [`V-2026-0008`](vision/V-2026-0008-auth-api-protocol-versioning.md): the direction this ADR settles.
- [ADR-0003](#adr-0003--rfc-9457-as-external-error-contract), [ADR-0017](#adr-0017--product-versioning--one-semver-for-the-monorepo).
- [`design-principles.md`](design-principles.md) §2 (exception for apps already installed), §6, §17.
