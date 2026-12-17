<!--
  Ezkey - Open Source Cryptographic MFA Platform
  Copyright (c) 2026 Ezkey contributors
  Licensed under the MIT License. See LICENSE file in the project root for full license information.
-->

# Ezkey Mobile — Application State Machine (canonical)

## Purpose

This document is the **canonical finite-state model** of the React Native reference app’s
decision points: enrollment (QR → bind → verify), pending-auth claim, approve/deny, leaving
`PendingAuthScreen`, errors, locks, TTL, and re-entry / duplicate-tap guards.

It is derived from **actual code** (file:line citations). It is a **descriptive** model of the
current hooks, React state, and refs — **not** an implemented FSM library or single `phase`
enum in the app (see [MOBILE_APP_STRATEGIC_ORIENTATION.md](MOBILE_APP_STRATEGIC_ORIENTATION.md)).

Protocol wire formats and Auth API contracts remain canonical in root docs (`docs/ENDPOINT.md`,
`docs/CRYPTO.md`, signature payload docs). Operational flow narration lives in
[MOBILE_FUNCTIONAL_FLOWS.md](MOBILE_FUNCTIONAL_FLOWS.md); screen inventory in
[MOBILE_SCREENS_AND_WIREFLOWS.md](MOBILE_SCREENS_AND_WIREFLOWS.md). **When behavior and those docs
disagree, this FSM + the cited code win until the owning docs are updated.**

Interactive complement (optional): [mobile-app-state-machine.html](mobile-app-state-machine.html)
(self-contained; no CDN).

## Baseline (`main` after #833)

| Baseline | Meaning |
| --- | --- |
| **Code truth for leave-as-deny / race guards** | PR [#833](https://github.com/mgagp/ezkey/pull/833) **merged 2026-10-16** onto `main`. Leave-as-deny and race guards are on `main`. |
| **Enrollment / claim / respond (shared)** | Auth API `pending` / `respond`; no mobile protocol surface change from #833. |
| **#833 mobile behavior (now on `main`)** | Leaving `PendingAuthScreen` with a loaded attempt → Auth API `respond(accepted=false)` (same as Deny). Guards: `serverDecisionAttemptIdRef` (per `authAttemptId`), `respondInFlightRef` / `isRespondInFlight`. Backend approve/deny uses conditional `UPDATE … WHERE status = READ`; cancel uses `expireIfPendingOrRead`. |

**This document describes current `main` behavior** (post-#833). Abandoned loaded attempts are
refused via leave-as-deny rather than waiting for TTL. Admin
`POST /api/v1/admin/auth/passwordless-cancel` is **not** used by mobile.

Decision (repo-as-memory): Leave-with-loaded-attempt is Deny via Auth API respond, not cancel and
not TTL-wait — reason: unblock Admin passwordless-wait when the user abandons the phone screen;
issue [#834](https://github.com/mgagp/ezkey/issues/834) / PR #833. The leave line, the single
“no longer active” sentence, and the other confirmed honesty items are locked in the orientation
note (Questions 5, 6, and 8). Application-independent rules:
[`docs/CLIENT_BEHAVIOUR_CONTRACT.md`](../../docs/CLIENT_BEHAVIOUR_CONTRACT.md).

---

## Notation

| Symbol | Meaning |
| --- | --- |
| **State** | Named UI/logic mode the user or hook is in (not necessarily a single `enum`). |
| **Event** | User action, navigation event, or async completion. |
| **Guard** | Condition that must hold for the transition (or that blocks it). |
| **Effect** | Side effect: Auth API call, crypto, local storage, navigation. |
| **TTL** | Three numbers: per-request floor **15**; hard ceiling **120** (`min(request\|default, 120)` since #895); property `ezkey.core.auth-attempt.ttl-seconds` default **120** (Bean Validation **30–600**, startup clamp **>120 → 120**, so effective configured default **30–120**). “120 seconds” means that default / ceiling. |

Server auth-attempt statuses (backend): `PENDING` → (device claims) `READ` → `ACCEPTED` |
`REJECTED` | `INVALID` | `EXPIRED`. Mobile does not model those as local enums; it holds an
in-memory `PendingAttempt` or not.

---

## 1. Enrollment wizard FSM (QR → bind → verify)

### Product intent: one bind session

Decision (Marc, 2026-11-05, [#1206](https://github.com/mgagp/ezkey/issues/1206)). This subsection
states intent, unlike the descriptive model around it, and applies to any authenticator.

**Scanning starts a sequence: scan, then enter the 6-digit challenge straight away.** The person must
have both the QR and the challenge in hand before scanning.

- **"Together" is about use, not receipt.** The QR and the challenge may arrive hours or days apart,
  through any channels, while the invitation is valid. Ezkey does not synchronize channels or connectors;
  doing so would be accidental complexity.
- **Out of scope by design:** bind now, then challenge hours later. Do not build resume or delayed
  verify flows around that scenario.
- **Two operating modes.** In *integrated delivery*, the Admin UI shows both items and the operator
  passes them on. In *connector-assisted delivery*, a connector sends some material, for example the QR
  by email, while the challenge stays on screen.
- **The operator owns what remains,** by any means they accept: in person, a phone call, or an SMS from
  their own phone. Separate channels are the ideal, not a requirement, and showing both on screen while
  reading the code aloud stays valid. Ezkey draws security boundaries without dogmatism.

**During the session:** the operator can still read the challenge while the enrollment is `BOUND`,
because verify runs at that state. Before giving it after a scan, they confirm who they are speaking
to: a device has already scanned.

**If the session is abandoned after bind:** the phone discards its in-memory draft, the server stays
`BOUND`, and a new scan is refused ("Enrollment already bound by a device"). For an end-user enrollment,
the operator deletes it and creates a new one. Reset applies only to an admin's own enrollment, with a
recovery session. The server enforces no short window after bind: a `BOUND` enrollment can be verified
until the invitation expires (`ezkey.enrollment.pending-expiration-days`, default 7).

**Owner code:** `app/hooks/useEnrollmentWizard.ts`, `app/screens/EnrollmentWizard/EnrollmentWizardScreen.tsx`.

### States

| State | How recognized in code | User sees |
| --- | --- | --- |
| `ScanIdle` | `!draft`, `!isBinding`, `!scannerVisible` | Scan CTA; "Can't scan?" paste field (every build, #1185); optional F2a bypass in debug |
| `ScannerOpen` | `scannerVisible === true` | Camera modal |
| `Binding` | `isBinding === true` | Primary CTA “Binding…”; draft cleared for this attempt |
| `BindError` | `bindError` or `cameraError` set, still `!draft` | Error banner on scan stage |
| `DraftReady` | `draft` set, `!isSubmitting` | Verify stage: 6-digit challenge, then Cancel / Complete enrollment directly under the boxes (Complete disabled until 6 digits; #1082), then info card |
| `Verifying` | `isSubmitting === true` | Primary “Finishing…” |
| `ChallengeError` | `challengeError` set while draft may still exist | Inline challenge error |
| `Done` | Success path calls `popToTop()` after persist | Returns to Home |

### Events, guards, effects

| Event | From | To | Guard | Effect / API |
| --- | --- | --- | --- | --- |
| Tap primary (no draft) | `ScanIdle` / `BindError` | `ScannerOpen` | Camera permission granted (else `cameraError`) | Opens scanner (`handlePrimary` L452–468) |
| Paste code + Use this code | `ScanIdle` / `BindError` | `Binding` (or `BindError` / invalid-code alert) | Non-empty field, `!isBinding`; same `normalizeSeedPayload` → `parseQrPayload` as the camera | Clears the field, then `ingestSeedPayload(…, 'paste')` → `performBinding` (`handlePastedCode`, #1185). Empty field sets `bindError`; parse failure alerts and never binds |
| QR scanned / F2a seed | `ScannerOpen` | `Binding` | Parsed id + proof token; Auth URL or global base URL | `enrollmentsApi.bind` (`performBinding` L243–314) |
| Bind success + sig OK | `Binding` | `DraftReady` | `integrationKeyAlgorithm` Ed25519; bind signature verifies | In-memory `draft` only — not persisted yet (L280–308) |
| Bind fail / bad sig / algo | `Binding` | `BindError` | — | Sets `bindError`; closes scanner |
| Duplicate bind while binding | `Binding` | `Binding` | `isBinding` | Early return — no second bind (L245–247) |
| Enter 6 digits + primary | `DraftReady` | `Verifying` | Challenge length === 6 | Keystore ensure → sign → `enrollmentsApi.verify` → verify-result sig → optional signed instance-info → `saveEnrollment` → `popToTop` (L319–429) |
| Verify / persist fail | `Verifying` | `ChallengeError` | — | Deletes key pair if created; clears challenge (L420–426) |
| Secondary / cancel with draft | `DraftReady` | leave wizard | `!isBinding && !isSubmitting` | Clears draft; `popToTop` (L480–488) |
| Back with draft | `DraftReady` | `ScanIdle` | `!isBinding && !isSubmitting` | Clears draft/challenge; stays on wizard (L494–504) |
| Back without draft | `ScanIdle` | previous screen | `!isBinding && !isSubmitting` | `goBack()` (L505–506) |
| Back while binding/verifying | any | same | `isSubmitting \|\| isBinding` | **No-op** — cannot leave mid-flight (L496–498) |

### User stories (enrollment)

1. **Happy path:** As a user, I scan the Admin QR, see who I’m enrolling for, enter the 6-digit code, and land on Home with a new enrollment card.
2. **Wrong camera / missing URL:** As a user, if the QR has no Auth URL and the app has no global base URL, bind fails with a clear error and I can re-scan.
3. **Abandon after bind:** As a user, I can tap Back after a successful bind to discard the draft without persisting keys. My phone is not left half-enrolled, but the server stays `BOUND`, so I need a new invitation from the operator (see *Product intent: one bind session*).

```mermaid
stateDiagram-v2
  [*] --> ScanIdle
  ScanIdle --> ScannerOpen: primary / camera OK
  ScanIdle --> BindError: camera denied
  ScanIdle --> Binding: paste code parsed
  ScannerOpen --> Binding: QR / seed parsed
  Binding --> DraftReady: bind + sig OK
  Binding --> BindError: bind/sig/algo fail
  BindError --> ScannerOpen: primary retry
  DraftReady --> Verifying: primary + 6 digits
  Verifying --> Done: verify + persist OK
  Verifying --> ChallengeError: verify/persist fail
  ChallengeError --> Verifying: primary retry
  DraftReady --> ScanIdle: back (clear draft)
  DraftReady --> [*]: secondary cancel → Home
  Done --> [*]
  note right of Binding
    Guard: isBinding blocks re-entry
  end note
  note right of DraftReady
    Guard: isBinding/isSubmitting block back
  end note
```

---

## 2. Enrollment Detail → enter code → claim pending

**Owner code:** `EnrollmentDetailScreen.tsx` (`handleOpenCodeEntry`, `handleCheckPending(code)`), shared
`claimPendingAttempt.ts`.

Pull model: **no background polling**. The code the person reads on the initiating screen selects the
attempt (ADR-0021, #1651): the user taps **Check pending**, types the code (2 to 6 digits), and
**Continue** pulls the attempt of this enrollment that carries it. There is no code-less pull.

### States (Detail)

| State | Recognition | Notes |
| --- | --- | --- |
| `DetailIdle` | Enrollment loaded, not checking, not entering | Shows identity + Check pending |
| `EnterCode` | `isEnteringCode` | Continue (enabled for 2 to 6 digits) above the code field (number pad), Cancel; the screen scrolls them above the keyboard |
| `DetailChecking` | `isCheckingPending` | Continue busy |
| `DetailFeedback` | `inlineFeedback` set | No sign-in request matches this code / fail-closed / network message |
| `DetailUnusable` | Broken enrollment (MOB-015) | No Check pending |

### Transitions

| Event | From | To | Guard | Effect |
| --- | --- | --- | --- | --- |
| Check pending | `DetailIdle` | `EnterCode` | Enrollment present | Show the code step; clears feedback |
| Cancel | `EnterCode` | `DetailIdle` | `!isCheckingPending` | Clears the typed code |
| Continue | `EnterCode` | `DetailChecking` | Code is 2 to 6 digits, no leading zero; `!isCheckingPending` | Persist last-checked timestamp (best-effort); `claimPendingAttempt(enrollment, code)` |
| Claim `none` | `DetailChecking` | `DetailFeedback` | HTTP empty / 204: no live attempt of this enrollment carries the code | Stay on Detail; “No sign-in request matches this code” (wrong code and no attempt look the same on purpose) |
| Claim `fail_closed` | `DetailChecking` | `DetailFeedback` | Missing key / bad sig / malformed | **Decided ([#834](https://github.com/mgagp/ezkey/issues/834) Question 4):** stay; do not show the request. Row may stay `READ` until server expiry. No unsigned refusal, no release protocol, no audit event until a real incident. Calm copy, no signature jargon. |
| Claim `attempt` | `DetailChecking` | navigate `PendingAuth` | Signature verified | Pass `initialAttempt` (it carries the typed code) in route params; the typed code is cleared from the Detail state |
| Network/crypto throw | `DetailChecking` | `DetailFeedback` | — | `extractErrorMessage` |
| Double tap Continue | `DetailChecking` | same | `isCheckingPending` | Early return |

### Claim sub-machine (`claimPendingAttempt`)

| Step | Effect |
| --- | --- |
| `start` → `after_ensure` | `requireEnrollmentKeyPair` |
| Mint + sign proof | Fresh `deviceProofToken`; the device signs `deviceProofToken|code` |
| `POST …/auth-attempts/pending` | Auth API claim (server `PENDING`→`READ` on success) |
| Empty body | `{ kind: 'none' }` |
| Verify integration sig | Over `proofToken|authAttemptId|code`; fail-closed on missing key / invalid sig / malformed |
| Success | `{ kind: 'attempt', attempt }` — **no `expiresAt` stored locally** (decided: countdown stays on the integrating application; [#834](https://github.com/mgagp/ezkey/issues/834) Question 1) |

```mermaid
stateDiagram-v2
  [*] --> DetailIdle
  DetailIdle --> EnterCode: Check pending
  EnterCode --> DetailIdle: Cancel
  EnterCode --> DetailChecking: Continue (code typed)
  DetailChecking --> DetailFeedback: none / fail_closed / error
  DetailChecking --> PendingAuthScreen: attempt selected by the code
  DetailFeedback --> EnterCode: Check pending again
  DetailUnusable --> [*]: remove / back
```

### 2b. Scan to sign in (`ScanSignIn`, #1892)

**Owner code:** `useScanSignIn.ts` (entry, scanner, copy), `scanSignIn.ts` (parse, match, pull in turn),
`signInQr.ts` (parser), `claimPendingAttempt.ts` with `selector`. Design and frozen strings:
[`TB-2026-12-17-qr-sign-in-fluid-path`](../../product-docs/global/backlog/TB-2026-12-17-qr-sign-in-fluid-path.md),
ADR-0021 § Amendment 2026-12-17.

Two entries reach the same path: **Scan to sign in** on Home (shown when at least one healthy
enrollment exists) and **Scan the QR instead** on the `EnterCode` step. The typed code keeps working
everywhere; a typed pull is unchanged on the wire.

| Event | From | To | Guard | Effect |
| --- | --- | --- | --- | --- |
| Scan to sign in / Scan the QR instead | Home / `EnterCode` | `ScanSignIn` (scanner open) | Camera granted (or the F2a debug paste field, test harness only) | No network |
| Scanned text without `EZKA1` | `ScanSignIn` | feedback | — | An enrollment invitation → "This QR adds an account…"; anything else → "not an Ezkey sign-in code". No network |
| `EZKA1` text that does not parse | `ScanSignIn` | feedback | Rule 5 | "This QR is not a valid sign-in code". Never turned into a typed pull. No network |
| No local non-administrator enrollment on the QR's normalized `authUrl` (installation) | `ScanSignIn` | feedback | — | "No enrollment on this phone for this sign-in". **No network call**; the QR's URL is never called. The QR's `integrationId` is validated but not matched: the bind response carries no integration id, so the stored `integrationId` holds the server enrollment id. Administrator enrollments are never candidates (no QR selects an administrator attempt in v0.3.0) |
| Matching enrollments | `ScanSignIn` | `ScanPulling` | One scan at a time (`workingRef`) | For each match, in list order: last-checked timestamp (best-effort), then `claimPendingAttempt(enrollment, code, {selector})` against the enrollment's own `authUrl` |
| `none` (204) | `ScanPulling` | next match / feedback | — | All `204` → "No sign-in request matches this QR…" (expired, already scanned, wrong selector look alike) |
| Binding failed or key missing on one match | `ScanPulling` | next match | Enrollment-local failure | If no match yields an attempt, the first such error is shown |
| `fail_closed` / transport error | `ScanPulling` | feedback | — | Stop at once |
| `attempt` | `ScanPulling` | `PendingAuth` | Four-segment signature verified | From Home: push Detail, then PendingAuth (Back lands on the enrollment). From Detail: push PendingAuth (Detail of the other enrollment first when the QR is for another one) |

Scanned claim (`claimPendingAttempt` with `selector`): the device signs `deviceProofToken|code|selector`
and sends `authAttemptSelector`; the app verifies **only** `proofToken|authAttemptId|code|eligible`,
with `eligible` from `authAttemptAutoAcceptEligible`. A missing or non-boolean flag is a failed
verification (`invalid_pending_signature`); there is no fallback to the typed string (rule 1). The
verified flag is kept on the attempt (`autoAcceptEligible`); the selector is not kept.

The enrollment wizard dispatches on the same prefix: an `EZKA1` text scanned or pasted there shows
"This is a sign-in code" and stops before any seed logging.

```mermaid
stateDiagram-v2
  [*] --> ScanSignIn: Scan to sign in / Scan the QR instead
  ScanSignIn --> Feedback: not EZKA1 / invalid EZKA1 / no enrollment (no network)
  ScanSignIn --> ScanPulling: matching enrollments
  ScanPulling --> ScanPulling: 204 or enrollment-local failure, next match
  ScanPulling --> Feedback: all 204 / fail_closed / error
  ScanPulling --> PendingAuthScreen: attempt (eligible signed)
```

---

## 3. Pending Auth FSM (decide → leave)

**Owner code:** `usePendingAuth.ts`, `PendingAuthScreen.tsx` (post-#833 leave listener).

### UI / hook states (descriptive)

Implementation today is scattered React state + refs (`attempt`, `isProcessing`,
`globalError`, `respondInFlightRef`, `serverDecisionAttemptIdRef`) — not a single FSM object.

| State | Recognition | User sees |
| --- | --- | --- |
| `EnrollmentLoading` | `isEnrollmentLoading` | Spinner |
| `GlobalError` | `globalError` set; retryable | Error + Try again (keeps the loaded attempt) |
| `NoLongerActive` | **Decided** ([#834](https://github.com/mgagp/ezkey/issues/834) Question 8; wire [#844](https://github.com/mgagp/ezkey/issues/844) m1 / #833; amended #895) | One sentence: the request is no longer active (or distinct “expired” copy). **Back only**, not Try again. **409** `auth-attempt-state-conflict` covers not-found, still `PENDING`, cancelled, already decided, superseded. **409** `auth-attempt-expired` covers wall-clock expiry after ownership proof (#895). |
| `Ready` | `attempt` set, `!isProcessing` | Request card with `Code N` echo; Approve / Deny; leave-declines hint (Q5). The screen is entered only with the attempt the typed code selected; Approve sends that code, Deny none |
| `Responding` | `isProcessing` / `respondInFlightRef` | Buttons disabled; “Sending…” on approve |
| `UncertainDecision` | **Decided** ([#834](https://github.com/mgagp/ezkey/issues/834) Question 10); **delivered on #833** | After `respond` HTTP was sent: timeout / transport / undecidable. Catalog: result uncertain; check the sign-in where it was started; not a failure; Back only; lock `authAttemptId` (blocks leave-as-deny and a second decision). No idempotent respond. |
| `ResultNotConfirmed` | HTTP 200 but no integration public key, no result signature, or an invalid one ([#834](https://github.com/mgagp/ezkey/issues/834) Questions 2 and 9) | Response sent, confirmation could not be verified; **Back only**; the attempt id stays locked |
| `SigningUnavailable` | HTTP **503** `integration-signing-unavailable` (#844) | Local catalog; **retryable**. A retry **may** then return terminal **409** (for example wrong challenge already committed `INVALID` before signing failed). Not a Q8/Q10 Back-only state by itself. |
| `AutoSigningIn` | `isAutoSigningIn` (#1892) | Spinner "Signing in to {integration}…" instead of the card while the automatic branch runs |
| `AutoSignedIn` | `autoSignInCompleted` (#1892) | Result screen: "Signed in to {integration} automatically", **Turn off automatic sign-in**, Done (R5 bound) |
| `Completed` | After verified respond result + `setRecentAuthResult` | Navigates back to Detail |

Internal refs (#833):

| Ref | Set when | Purpose |
| --- | --- | --- |
| `serverDecisionAttemptIdRef` | After Auth API `respond` returns HTTP 200 (before local result-signature checks); also on non-retryable 409 and on Q10 UncertainDecision after HTTP started | Skip leave-as-deny and further respond (`hasSubmittedServerDecision`) when the stored id equals the current attempt. Means a respond exchange **completed or became undecidable at HTTP layer**; outcome may be `APPROVED`, `DENIED`, business **`FAILED`**, conflict, or uncertain — not “APPROVED committed.” **Delivered** per `authAttemptId` (Q13 / #833). |
| `respondInFlightRef` | Synchronously at start of `handleRespond`, cleared in `finally` | Block leave-as-deny racing an in-flight approve (`isRespondInFlight`) |

### Entry

`initialAttempt` is required in the route params: the screen never pulls by itself (it has no code to
send). There is no self-load, empty state or debug panel.

### Approve / Deny (`handleRespond`)

| Event | Guard | Effect |
| --- | --- | --- |
| Approve / Deny press | `enrollment`, `attempt`, `!hasSubmittedServerDecision()`, `!respondInFlightRef` | Else skip (duplicate / in-flight / locked id). Buttons also `disabled={isProcessing}` (UI only). |
| Approve | The code that selected the attempt (`attempt.challengeCode`) goes in `authAttemptChallengeResponse` | No second entry |
| Deny | No code sent (#1466) | Same `respond` path with `accepted=false` |
| Protected mode | `requiresProtectedApproval` (enrollment policy **or** device preference) | **Decided ([#834](https://github.com/mgagp/ezkey/issues/834) Question 11):** biometric or device credential on **Approve only**, then `signForRespond`. Deny and leave-as-deny **SHOULD** sign without that prompt (**not yet shipped in the app code** — Deny may still prompt). **Placement re-asked and kept (2026-12-09, Marc):** the prompt stays on Approve, not on the code-selected `pending` read. Attacker at the same moment: a remote attacker cannot call `pending` (it needs the enrollment key); someone holding the unlocked phone can already Deny without a prompt (this decision), which arms the creation cooldown, so a prompt on the read would not close that path; bombing by attempts is bounded at creation ([#1652](https://github.com/mgagp/ezkey/issues/1652)), not on the phone. Adopter cost: a prompt before the person has seen the request also fires on a wrong code or a Deny and no longer confirms an informed decision (design principle §18). Revisit only with MOB-001 Track B ([assessment](../../docs/security/mobile-protocol-crypto-assessment-2026-07.md)). |
| HTTP `respond` 200 | — | Set `serverDecisionAttemptIdRef` **before** the result-signature check (**decided**, [#834](https://github.com/mgagp/ezkey/issues/834) Question 2); on success `setRecentAuthResult` + navigate. Body outcome may be `APPROVED` / `DENIED` / **`FAILED`**. A verified `FAILED` shows local EN/FR copy on Detail, translated at render (response refused, start again from the sign-in screen, no cause claimed), never the English `authAttemptMessage`, which is only an input to the signature check ([#1685](https://github.com/mgagp/ezkey/issues/1685)). |
| Timeout / transport cut after send (no HTTP response) | — | **`UncertainDecision` (Q10):** lock id; Back only; no leave-as-deny. HTTP **400**/**429** with a body keep catalog retryability (not UncertainDecision). Pre-send failures (e.g. biometric cancel) stay retryable without lock. **503** `integration-signing-unavailable` stays catalog-retryable (#844); a retry may return terminal **409**. Try again dismisses error and keeps the loaded attempt (does not re-claim pending → empty). Ambiguous other **5xx** after send: contract **SHOULD** treat as UNKNOWN (extension of Q10; not yet locked in app/SDK). |
| Result sig fail after HTTP 200 | — | **Decided (Questions 2 and 9):** stay; do not display approved or denied; hide Approve/Deny; leave will **not** re-deny. Sentence: response sent, confirmation could not be verified, check the sign-in where it was started. No tenant name. Back only. |
| Buttons while processing | `disabled={isProcessing}` | UI lock; refs close the sync gap before re-render |

API: `POST /api/v1/auth-attempts/respond` (Auth API). **Not** Admin cancel / passwordless-cancel.
Problem types: `…/auth-attempt-state-conflict` (**409**) for not-found / PENDING / terminal /
cancelled / non-owner signature; `…/auth-attempt-expired` (**409**) for wall-clock
expiry after ownership proof (#895). **Decided (Question 8 + #844 m1; amended #895):** mobile shows
“no longer active” (and **MAY** use distinct expired copy for `auth-attempt-expired`) and Back only.
It does not split `auth-attempt-state-conflict` into multiple causes. **503**
`integration-signing-unavailable` is a separate retryable catalog path (retry may then hit
terminal 409).

### Automatic branch (#1892)

Phone-side conditions (`canAutoAccept`), all required, anything missing is the card (fail-closed):
the attempt came from a scanned pull whose verified answer signed `eligible=true`; the person turned
**Automatic sign-in from known browsers** on for this enrollment (`autoSignInEnabled`, off by
default, turning it on asks for local authentication like lowering the security preference); the
enrollment is not an administrator's (`isSystemIntegration` / `adminType`, where the setting is not
shown either). The server already refuses eligibility for the system integration (L4).

| Event | Guard | Effect |
| --- | --- | --- |
| Screen opens with `canAutoAccept` | Once per mount (`autoStartedRef`) | `handleRespond(true, 'auto')`: same path as Approve, including `requiresProtectedApproval` before `signForRespond` (rule 6); the device signs `proofToken|true|auto` and sends `authAttemptAutoAccepted: true` with the code |
| Leave (back) while the automatic respond runs | Held (`autoInFlightRef`; `beforeRemove` prevented, no deny) | Stay until the respond settles, so the result screen and its Turn off action always show (R5 bound). The hold ends on every outcome before any navigation (result, signed refusal, unconfirmed result, error); the HTTP client times out |
| Protected prompt cancelled | Nothing sent | Card shows, no error (rule 6); Approve then sends the explicit string |
| Other failure | — | Branch ends (`autoFallback`); the usual error states apply, then the card |
| Verified `APPROVED` | — | `AutoSignedIn`; recent result recorded as automatic; leave does not deny (decision locked) |
| Verified `FAILED` (server refused the automatic form) | — | Same as any `FAILED`: back to Detail with the local refusal copy |
| Turn off automatic sign-in | — | Writes `autoSignInEnabled=false` for this enrollment; next scan shows the card. Forgetting browsers is the integrating application's control (R5 bound 3) |

Never auto-deny: the automatic form exists for an approval only (§18).

### Leave screen (post-#833 on `main`) — critical

`navigation.addListener('beforeRemove')` on `PendingAuthScreen`:

| Condition | Behavior |
| --- | --- |
| No `attempt` (empty / error / still loading / fail-closed) | Allow leave; **no** respond — server may still be `READ` until TTL |
| `isProcessing` or `isRespondInFlight()` or `hasSubmittedServerDecision()` | Allow leave; **no** second deny (in-flight success may still `goBack` → double pop risk) |
| Else (`Ready` with loaded attempt) | `preventDefault` → `handleRespond(false)` (identical Deny). **Decided (Question 11):** no biometric prompt (**not yet shipped in the app code**). |
| Deny succeeds | Hook already navigates via `handleReturnToEnrollmentDetail` |
| Deny fails (network) | **Decided ([#834](https://github.com/mgagp/ezkey/issues/834) Question 3):** still leave (do not trap). One short message. No automatic retry. The person checks the integrating application: refusal arrived, or the countdown is still running and they let it finish or cancel there. |
| Deny HTTP 200 then result-sig fail | User **stays** on screen (leave is not dispatched) |

**Historical:** before #833 merged (2026-10-16), leave did not call respond; attempt stayed
`READ`/`PENDING` until TTL.

**Decided ([#834](https://github.com/mgagp/ezkey/issues/834) Question 5):** while a request is
loaded, a permanent line under Approve and Deny says that leaving this screen declines the request.
No confirmation dialog. Marc confirmed on a live approval screen that the layout has room and the
line stays readable.

### Missing / edge transitions (document as limits)

| Edge | Behavior today |
| --- | --- |
| New attempt on same screen after lock | **Decided ([#834](https://github.com/mgagp/ezkey/issues/834) Question 13); delivered on #833:** `serverDecisionAttemptIdRef` stores the attempt id. A new pending attempt with a different id is not locked. A later 409 uses the Question 8 sentence, not a new “already decided” line. |
| Lost response after server processed | **Decided (Question 10); delivered on #833:** uncertain sentence pointing at the sign-in screen. Not a failure. No retry that sends another decision. Lock blocks leave-as-deny. Idempotent `respond` deferred, not specified. |
| App killed / background during respond or Approve biometric | **Decided ([#834](https://github.com/mgagp/ezkey/issues/834) Question 12):** `beforeRemove` may not run → no leave-deny → `READ` until applied lifetime (per-request **15–120**; configured default effective **30–120**; ceiling **120**). Accepted limit. No release protocol unless a real incident requires it. |
| Lifetime ends during Approve biometric | Later respond → **409**, Question 8 sentence. Same accepted limit. |

### Timers / TTL

| Layer | Behavior |
| --- | --- |
| Server | Attempt `expiresAt` from applied TTL (per-request floor **15**, ceiling **120** since #895; property default **120**, Bean Validation **30–600**, startup clamp to 120 → effective configured default **30–120**). Scheduler marks `EXPIRED`. Cloudflare Free on the public hosts cuts the origin at **100 s** (HTTP 524); a blocking wait can end at the proxy while a 120 s attempt is still valid. Deployment note for the community instance (Question 12). Not changed here. |
| Mobile pending wire | **No** `expiresAt`, `expiresInSeconds`, or `serverNow` on the pending body. **Decided ([#834](https://github.com/mgagp/ezkey/issues/834) Questions 1 and 14):** do not add them, unsigned or inside the signed payload. |
| Mobile UI | **No countdown, by design.** The person watches remaining time on the integrating application (create/wait `expiresAt`). A second timer on the phone would duplicate that clock and drift. No countdown on mobile: the initiator watches the integrating app's login dialog, which owns the timer; a second timer would be redundant and drift (team retro 2026-10-19). |
| Respond after server expiry | **Decided (Question 8 + #844 m1; amended #895):** **409** `auth-attempt-expired` after ownership proof. Other inactive causes stay **409** `auth-attempt-state-conflict`. Back only; **MAY** use distinct expired copy. |

### Backend race (#833, context for mobile)

| Path | Mechanism | Mobile impact |
| --- | --- | --- |
| Approve/deny | `updateStatusIfCurrent(id, READ → ACCEPTED\|REJECTED)`; 0 rows → `AuthAttemptStateConflictException` → HTTP **409** + problem type above | **Decided (Question 8):** one “no longer active” sentence, Back only. Do not split types. |
| Admin / Integration cancel | `expireIfPendingOrRead(PENDING\|READ → EXPIRED)` | Mobile respond gets 409 / conflict |
| Admin passwordless-cancel | Admin API only | Not used by mobile |

```mermaid
stateDiagram-v2
  [*] --> EnrollmentLoading
  EnrollmentLoading --> Ready: initialAttempt (selected by the typed code)
  GlobalError --> Ready: Try again (retryable respond error)
  Ready --> Responding: Approve / Deny / Leave-as-deny
  Responding --> Completed: result sig OK (APPROVED/DENIED/FAILED)
  Responding --> GlobalError: retryable (503, 400/429, pre-send failure)
  Responding --> ResultNotConfirmed: HTTP 200, result not verifiable
  ResultNotConfirmed --> [*]: Back only
  Responding --> UncertainDecision: transport lost after process
  UncertainDecision --> NoLongerActive: 409 / already decided
  Responding --> NoLongerActive: 409 cancel/expiry/conflict
  NoLongerActive --> [*]: Back only
  Completed --> [*]
  note right of Responding
    respondInFlightRef sync
    serverDecisionAttemptIdRef after HTTP 200 / Q10 / 409
    outcome may be FAILED
  end note
```

### User stories (pending auth)

1. **Approve:** As a user, I open Check pending, type the code shown on the sign-in screen, see the request context with that code, approve (with biometric if protected), and return to Detail with an “approved” summary.
2. **Deny button:** As a user, I tap Deny and the waiting Admin login unblocks as rejected without needing TTL.
3. **Leave as deny (post-#833):** As a user, I swipe back / hardware back with a loaded request; the app sends the same Deny respond so I do not leave the server waiting until TTL.
4. **Double tap:** As a user, rapid Approve taps do not send two responds (`respondInFlightRef` / `isProcessing` / `serverDecisionAttemptIdRef`).
5. **Leave during approve:** As a user, if I leave while approve is in flight, the app does **not** send a competing deny; the in-flight respond continues.

---

## 4. Cross-cutting locks and re-entry

| Concern | Mechanism | Location |
| --- | --- | --- |
| Enrollment bind re-entry | `isBinding` early return | useEnrollmentWizard `performBinding` |
| Enrollment verify re-entry | `isSubmitting`; back no-op | `finalizeEnrollment` / `handleBack` |
| Detail check re-entry | `isCheckingPending` | EnrollmentDetailScreen |
| Scan re-entry (#1892) | `workingRef` / `isWorking` | `useScanSignIn` |
| Automatic branch runs once (#1892) | `autoStartedRef` | `usePendingAuth` |
| Respond re-entry | `isProcessing` + refs (#833) | `handleRespond` |
| Leave vs approve race | `respondInFlightRef` set before any `await` | #833 m2 |
| Second deny after respond HTTP 200 | `serverDecisionAttemptIdRef` (per `authAttemptId`, **delivered** Q13 / #833) | #833 / #831 |
| Uncertain after timeout / disconnect | Lock id + Q10 catalog; leave-as-deny skipped | #833 / #844 |
| Unusable enrollment | No Check pending | MOB-015 Detail / Home |
| Protected approve **only** (**Q11** decided; **not yet shipped in the app code**) | Local biometric / device-credential before `signForRespond` on **Approve** when policy/preference requires; Deny and leave-as-deny **SHOULD** sign without that prompt (app may still prompt on Deny — code follow-up). | `requiresProtectedApproval` |

---

## 5. API side-effect map (mobile)

| Mobile action | HTTP | Notes |
| --- | --- | --- |
| Bind | `POST /api/v1/enrollments/bind` | Per-enrollment or QR `authUrl` |
| Verify | `POST /api/v1/enrollments/verify` | Then optional signed `instance-info` |
| Claim pending | `POST /api/v1/auth-attempts/pending` | Pull selected by the typed code; read-once claim |
| Claim pending, scanned (#1892) | Same, with `authAttemptSelector` | Device signs `token|code|selector`; answer signs `…|eligible` |
| Approve | `POST /api/v1/auth-attempts/respond` `accepted=true` | Challenge when required |
| Automatic approval (#1892) | Same, with `authAttemptAutoAccepted: true` | Device signs `proofToken|true|auto`; only after a signed `eligible=true` and the person's opt-in |
| Deny / leave-as-deny | Same respond `accepted=false` | Post-#833 leave path |
| — | **Not called:** `…/auth-attempts/{id}/cancel` | Admin/Integration cancel |
| — | **Not called:** `POST /api/v1/admin/auth/passwordless-cancel` | Admin UI only (#833) |

---

## 6. Open questions (code vs intent)

Full analysis, phased roadmap, collaborator reviews, and the consolidated **Questions for Marc**
list: [MOBILE_APP_STRATEGIC_ORIENTATION.md](MOBILE_APP_STRATEGIC_ORIENTATION.md).

Do **not** treat orientation proposals as locked behavior here until Marc decides; then record
one-line decisions in this FSM / `MOBILE_FUNCTIONAL_FLOWS.md`, and 409 / pending-expiry wire
semantics in `docs/ENDPOINT.md`.

---

## Related documents

| Doc | Role |
| --- | --- |
| [MOBILE_APP_STRATEGIC_ORIENTATION.md](MOBILE_APP_STRATEGIC_ORIENTATION.md) | Intent + phased backlog from §6 open questions |
| [MOBILE_FUNCTIONAL_FLOWS.md](MOBILE_FUNCTIONAL_FLOWS.md) | End-to-end nominal/exception narration |
| [MOBILE_SCREENS_AND_WIREFLOWS.md](MOBILE_SCREENS_AND_WIREFLOWS.md) | Screen inventory and wireflows |
| [MOBILE_API_MAPPINGS.md](MOBILE_API_MAPPINGS.md) | Field-level Auth API mapping |
| [../../docs/ENDPOINT.md](../../docs/ENDPOINT.md) | Auth attempt TTL, cancel, wait |
| [../../docs/features/AUTH_SECURITY.md](../../docs/features/AUTH_SECURITY.md) | Pull model / read-once |
| [mobile-app-state-machine.html](mobile-app-state-machine.html) | Clickable visual complement |

## Provenance

- GitHub issue: [#834](https://github.com/mgagp/ezkey/issues/834)
- Leave-as-deny / race guards: PR [#833](https://github.com/mgagp/ezkey/pull/833) **merged 2026-10-16**
- Applied TTL floor/ceiling: #895 (15–120 s clamp)
- Client behaviour contract: [`docs/CLIENT_BEHAVIOUR_CONTRACT.md`](../../docs/CLIENT_BEHAVIOUR_CONTRACT.md)
- Corpus consistency: [#1052](https://github.com/mgagp/ezkey/issues/1052)
- Line citations for leave/respond guards refer to `main` `usePendingAuth.ts` /
  `PendingAuthScreen.tsx` and `AuthAttemptRespondService.java` / `AuthAttemptService.cancel`
