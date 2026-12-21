# Tracer Bullet Brief — `TB-2026-12-17-qr-sign-in-fluid-path` QR sign-in with an opt-in fluid path

## Metadata

- **ID:** `TB-2026-12-17-qr-sign-in-fluid-path`
- **Status:** `done` (#1892, slices 1 to 4). Design accepted on 2026-12-17, revised in #1906 after the device walk. See [QR sign-in](../../../docs/QR_SIGN_IN.md) for the current operator and device contract.
- **Related idea:** [`I-2026-12-16-qr-sign-in-fluid-path`](ideas/I-2026-12-16-qr-sign-in-fluid-path.md)
  (the decision frame: locks L1 to L5, risks R1 to R4, delegated decisions, stop conditions)
- **Decision:** [ADR-0021](../architecture-decisions.md#adr-0021--the-challenge-code-selects-the-attempt-attempts-coexist)
  § Amendment 2026-12-17 (accepted, revised by #1906)
- **Lane:** `A`
- **GitHub issue:** [`#1892`](https://github.com/mgagp/ezkey/issues/1892) (P1, milestone v0.3.0)
- **Created at:** `2026-12-17`
- **Updated at:** `2026-12-18`
- **Captured by:** Marc (frame and locks), Claude Code (brief)

## Objective

An ordinary person signs in to an integrating application by scanning a QR with the Ezkey app:

1. **QR + Approve** on every integration that shows the QR. The scan replaces typing the code; the
   card, Approve and Deny stay.
2. **Automatic approval** can skip the card when L3 holds. The scan itself can approve only
   when no local confirmation is required. A phone prompt remains mandatory when required.

Keep the code on every login screen. Explain the action before the camera can read it. The
service decides whether to issue the browser session. L5 describes relay and repeat-lure risk.

The typed contract is **additive**. The prototype QR format is replaced. A released app that never scans keeps working against the new server.
The typed pull, its signed strings and its responses do not change.

## Decision lock trace

The locks are the owner's, in the idea. Each one maps to a section of this brief.

| Lock | Brief section | Or deferral + reason |
|------|---------------|----------------------|
| L1. The QR is a selector in the ADR-0021 model, started by the person, no push; the typed code stays on every QR screen | § Contract (QR payload, pull), § Slice 2 (demo-login shows both), § Slice 3 (scan and type both reach the pull) | — |
| L2. The username stays; remembering it is the application's choice | § Contract (create is unchanged for the username), § Slice 2 | — |
| L3. Skipping the card requires a known browser, server opt-in and local enrollment opt-in. The pending signature covers eligibility. Local confirmation is independent. | § Contract, § Slice 3 | A remotely enforced biometric minimum is separate work under I-2026-0001 |
| L4. Never auto-accept for Global Admin or Tenant Admin sign-in | § Contract (eligibility is `false` for the system integration and admin enrollments, server-side), § Slice 3 (toggle hidden), § Slice 4 (toggle absent on the system integration) | Admin UI sign-in by QR is deferred (idea § Deferred opportunities) |
| L5. Explain faster entry, possible immediate approval and residual relay risk without claiming equal phishing exposure | § Claims, § Owner decisions (R5) | Revised with the owner after the device walk (#1906) |

## Decision frame

The frame is in the idea and is not copied here. Scoping added:

- **One finding beyond R1 to R4** (stop condition): a browser that wins one session by R1 also
  becomes "known" for that username. Marc accepted it as R5 with three bounds (§ Owner decisions).
- **Delegated decisions taken here** are listed in § Delegated decisions taken, with their rule.

## Pre-existing conditions touched

- **Pull:** `AuthAttemptPendingService` (`claimPendingAttempt`) selects with
  `AuthAttemptRepository.findAndLockLiveByEnrollmentIdAndStatusAndChallenge` (`FOR NO KEY UPDATE`)
  and moves the row to `READ`. A `204` stores nothing. Search by method name; line numbers drift.
- **Signed strings:** `AuthAttemptSignaturePayload` (`buildPendingRequestPayload`,
  `buildPendingPayload`, `buildRespondPayload`, `buildRespondResultPayload`) in `ezkey-core`, mirrored
  by the mobile app, the Demo Device, the Dart SDK and the Crypto API `payload-helper`.
- **Integration-signed means server-signed:** the Auth API holds each enrollment's integration
  private key and signs the pending and respond-result strings itself
  ([`AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md`](../../../docs/AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md)). The
  known-browser fact comes from the integration's API-key-authenticated create call; the signature
  protects it on the way to the phone, not at its source (R2).
- **Create:** `AuthAttemptService.create` under `AuthAttemptCreateLock`; k = 3 live attempts, unique
  codes. Integration API create DTO `AuthAttemptCreateRequestDto` (strict integer for `ttlSeconds`);
  response `AuthAttemptCreateResponseDto` masks the challenge in `toString()` (#756).
- **Rate limits on pull:** IP ceiling 60/min refunded after proof, per-enrollment budget 10/min
  charged after proof (#918, #1124). A valid miss still consumes budget. The device walk
  invalidated the assumption behind F4. Guessing across accounts would spend other users'
  quota and write unrelated activity. One scan permits at most one authenticated pull.
- **Waits:** the integrating application long-polls `wait` in slices capped by the request budget
  (80 s, `REQUEST_BUDGET.md`); demo-login uses 25 s slices. Nothing changes on that path.
- **Never logged:** the code (`AuthAttemptServiceChallengeLoggingTest`, demo-login rule). The
  selector, the QR payload and the known-browser cookie join that list.
- **Integration settings:** the Admin API has no generic integration update; settings are
  per-action endpoints (the removed `pending-attempt-policy` endpoint was one, #1652).
- **QR in Java:** ZXing is already a dependency of `ezkey-core` and `ezkey-admin-api` (enrollment
  QR PNG). No JavaScript QR library exists outside the Admin UI (`qrcode`).
- **`ezkey.qr.auth-base-url`** (`EZKEY_QR_AUTH_BASE_URL`) is an Admin API property today (#1300).
- **Mobile:** the barcode scanner is in the app (`react-native-vision-camera-barcode-scanner`) for
  enrollment invitations (`parseQrPayload`, JSON with `enrollmentProofToken` and `authUrl`).
  Older records put a server enrollment ID in a field called `integrationId`. The device walk
  exposed different IDs where a simulator had coincidentally equal values. Never route on
  this legacy field. Bind and existing device keys remain valid (#1908).
- **demo-login:** `src/server/http.ts` sets the session cookie (`cookieSecure` is configurable for
  local HTTP), CSP `img-src 'self' data:`, no new runtime dependency allowed (module `AGENTS.md`).

## Host

- `[repo]` The Cloudflare API Shield schemas for the Auth API (`pending`, `respond`) and the
  Integration API (create) gain optional fields. They do not set `additionalProperties:false`, so the
  new fields pass before the schema refresh; refresh them in slice 1 anyway (one owner per contract).
- `[live]` "Never logged" for the selector, the QR payload and the cookie: grep the runtime output
  of every container on the clean-start stack after a scripted scan sign-in.
- `[repo]` The Integration API needs `ezkey.qr.auth-base-url`. The community VM `.env` already sets
  `EZKEY_QR_AUTH_BASE_URL` for the Admin API; the Integration API service must receive it too.

## Contract (frozen by this brief)

### QR payload

```text
EZKA2|<routeHint>|<code>|<selector>|<authUrl>
```

The [wire definition and test vector](../../../docs/QR_SIGN_IN.md#wire-format-and-cross-reader-fixture)
are normative for all readers and issuers. The fresh 128-bit selector and a digest of the
enrolled device public key, code and exact URL give the phone a temporary local hint.
The hint identifies no account by a stable field. A party with a candidate key can recompute it.
It conveys no authority. Ignore the prototype integration number. Reject the old format.

At Home, compare eligible public keys at the normalized installation. On Detail restrict the
comparison to the current account. Only one match permits a pull, to the enrolled URL alone.
No trial signatures or network probes. Refuse multiple codes in view. Recheck the scan
after signing and immediately before dispatch. Ignore late callbacks and stop after every
response or error. Missing key material at create leaves manual entry.

**What the selector is for.** The code already selects among at most k live attempts. The selector
binds the scan to **one exact attempt**. That removes, on the scan path, two of the three ADR-0021
residuals (a typo onto a live attacker code, the same code drawn again after expiry), and it is the
precondition for auto-accept: an attempt is never auto-accepted on a code match alone. It is not a
secret from anyone who sees the screen; approving still needs the enrolled device key.

### Create (Integration API only)

- **Request:** new optional field `knownBrowser` (JSON boolean, strict: a non-boolean is the same
  generic `400` as `ttlSeconds`). Absent means `false`. Stored on the attempt. The Admin API create
  does not accept it.
- **Response:** two optional fields, returned once when the server can build the QR.
  - `authAttemptQrPayload`: the string above;
  - `authAttemptQrSvg`: the same payload rendered as an SVG document by ZXing on the server, so an
    integrator needs no QR library (demo-login shows it as `data:image/svg+xml`).
  Both are masked in `toString()` like the challenge.
- Every attempt created in core gets a selector; only its SHA-256 is stored
  (`auth_attempt_selector_hash`, nullable for rows created before the migration). The plaintext
  leaves the server only in this response.

### Pending request (device signs)

- New optional field `authAttemptSelector` (22 characters of `[A-Za-z0-9_-]`; any other shape is
  the validation `400`, before any proof or database read).
- **Typed pull (no selector): unchanged.** `{deviceProofToken}|{code}`.
- **Scanned pull:** the device signs

  ```text
  {deviceProofToken}|{code}|{selector}
  ```

- Selection adds `AND auth_attempt_selector_hash = :hash` to the code query. No match, including a
  live attempt that holds the code with another selector, is the same `204`, with no state change.
- A QR scanned a second time answers `204`: the attempt is already `READ`.

### Pending response (integration key signs)

- **Typed pull: unchanged.** Three segments, `{proofToken}|{authAttemptId}|{code}`, and no new JSON
  key: `authAttemptAutoAcceptEligible` is omitted, not `null` (`AuthAttemptPendingResponse` has no
  `@JsonInclude(NON_NULL)` today, so the field needs it). A released app sees exactly today's
  response.
- **Scanned pull:** one more JSON field, `authAttemptAutoAcceptEligible` (boolean), and the signed
  string

  ```text
  {proofToken}|{authAttemptId}|{code}|{eligible}
  ```

  with `eligible` the literal `true` or `false`. The format is chosen by the request (a selector was
  sent), never by the server's whim, so a client always knows which string to verify.

**Eligibility, computed at pull, fail-closed (§17).** `true` only when all of these hold; anything
missing, unknown or erroring is `false`, and `false` only means the explicit path:

1. the pull was scanned and the selector matched;
2. the attempt was created with `knownBrowser = true`;
3. the integration's `autoAcceptEnabled` is `true` when the pull runs (so turning it off applies to
   attempts already shown);
4. the integration is not the system integration (`integration.isSystemIntegration`), which is where
   every administrator enrollment lives (L4, enforced server-side, whatever the phone does). No second
   "admin" flag is invented: there is none on the enrollment.

When it signs `true`, the claim transaction also sets `auth_attempt_auto_accept_offered = true` on
the row (same transaction, no extra connection).

The person's opt-in on the enrollment is the third condition of L3. It lives on the phone and the
phone checks it; the server cannot see it and does not need to.

### Respond (device signs)

- **Explicit approve or deny: unchanged.** `{proofToken}|{accepted}`.
- **Auto-accept:** new optional JSON field `authAttemptAutoAccepted: true` (only with
  `authAttemptAccepted: true`), and the device signs

  ```text
  {proofToken}|true|auto
  ```

- The server accepts the auto form only after offering it and rechecking that the integration
  still allows it. A valid signature on a disallowed auto form yields `INVALID` and an
  `auth_attempt_auto_accept_refused` audit event, including a switch disabled after the pull.
- The approval mode is stored (`auth_attempt_auto_accepted`) and written to the respond audit row, so
  a Tenant Admin sees which sign-ins were automatic.
- Respond result string: unchanged.

**The strings stay distinct.** Device-signed: typed pull `tok|57`, scanned pull `tok|57|<22 chars>`,
respond `tok|true`, auto respond `tok|true|auto` (the second segment is numeric for pulls and a
literal for responds). Integration-signed: typed pending `tok|42|57`, scanned pending
`tok|42|57|true` (third segment numeric), respond result `tok|42|APPROVED|msg` (third segment an
enum).

**Verification rules (no implicit choice is left to an implementer).**

1. Each endpoint verifies **exactly one** string, chosen by the fields present: no selector → the
   typed pull string; selector → the scanned one; `authAttemptAutoAccepted: true` → the auto respond
   string; otherwise the explicit respond string. Never fall back to the other form when the first
   fails.
2. The stored approval mode is the string that verified. A JSON flag that disagrees with it (for
   example the explicit signature `proofToken|true` sent with `authAttemptAutoAccepted: true`) cannot
   verify under rule 1 and ends like any respond signature that fails.
3. `AuthAttemptSignaturePayload` gains new builders; the four existing ones are not edited.
4. The selector is hashed as its 22-character ASCII string (SHA-256 of the UTF-8 bytes), not as a
   decoded byte array.
5. Reserve the `EZKA` family. Reject unsupported versions and malformed content. Never convert
   scanned digits into a typed pull. Enrollment JSON keeps its own path.
6. Honor both the confirmation shown at capture and any stricter requirement at signing.
   Re-read consent. Cancellation returns to the card without sending a decision. An unreadable
   preference requires protection. A missing or invalid eligibility signature stops the flow.

### Integration setting (Admin API)

- `integration.auto_accept_enabled` (boolean, default `false`), returned in the integration DTO as
  `autoAcceptEnabled`.
- `POST /api/v1/integrations/{id}/auto-accept` with `{"enabled": true|false}`: Tenant Admin of the
  integration's tenant, or Global Admin. On the system integration it is refused with a `409` and a new problem type
  `https://ezkey.io/problems/integration/system-integration-auto-accept` (named like the existing
  `system-integration-*` problems). Audit `INTEGRATION_AUTO_ACCEPT_CHANGED` (actor, integration,
  old and new value).
- Off is the kill switch: the server signs `false` from the next pull on.

### Known-browser cookie (integration side, TypeScript SDK helper)

The properties are fixed by the idea; this section fixes how.

- Name `__Host-ezkey_known_browser`. The `__Host-` prefix makes the browser enforce `Secure`,
  `Path=/` and no `Domain`, so a subdomain cannot plant it. `HttpOnly`, `SameSite=Strict`,
  `Max-Age` 90 days.
- Value: 256 random bits, Base64URL. The integration stores only its SHA-256, with the username it
  was set for, `createdAt` and `lastUsedAt`. One browser may be bound to several usernames (a shared
  household computer): one row per (hash, username).
- Read the account's Ezkey identity and generation together. Match that generation with
  the one captured by `beginBrowserLogin` before asking Ezkey to create the attempt.
  A browser association lookup error permits only explicit sign-in without new trust.
  Missing account generation blocks the login. Without secure cookies the browser stays unknown.
- Bind each attempt to a separate flow nonce even without a known-browser cookie. Check it on
  wait and cancel. `ACCEPTED` alone says nothing about the final approval mode.
- After approval, await `prepareBrowserLogin`. In one synchronous transaction serialized with
  revocation, consume the pending login, recheck account, binding and generation, run the
  prepared check and create the session. Require the original sign-in window to still
  be open at consumption. Send cookies only after commit. Roll back on error. See the
  [slice 3 review](../hygiene/critical-review/2026-12-18-pr1906-qr-sign-in.md).
- Both at start and finish require less than 30 days since last use and less than 90 since
  creation. Known starts can touch only the same live association. If it disappeared or
  expired, require a new sign-in. Only a fresh explicit path can begin a new period.
  Merely presenting a cookie advances neither clock.
- `forgetAllBrowsers` removes the account's associations and rotates its generation even
  when empty. Demo Login closes its other sessions in the same transaction and preserves
  other accounts on a shared browser. See the [SDK example](../../../ezkey-sdk/javascript/README.md#sign-in-by-qr-and-the-known-browser-signal).

## Claims

- **L5, revised in #1906.** A scan saves typing and selects an exact live attempt. A relay can
  still present someone else's sign-in. A recognized browser may need only a scan when both
  parties have opted in and the phone requires no confirmation.
- Do not claim equal phishing exposure, phishing resistance, passkey equivalence, proximity,
  origin binding or proof of human intent. The audit records the signed response mode.

## Owner decisions (2026-12-17)

### R5 accepted: a browser that wins one session by R1 becomes "known" (D1, option A)

Scoping found this residual beyond R1 to R4 (a stop condition). Marc accepted it as **R5**, named
and bounded on 2026-12-17. See [security posture](../../../docs/SECURITY_POSTURE.md).

**What happens.** In QRLjacking on the explicit path (R1), the victim approves and the attacker's
browser receives the session. The cookie rule then marks that browser as known for the victim's
username. A later lure may then bypass the card if the other eligibility and consent
conditions still hold. Device confirmation may still be required.

**Why L5 changed.** A review card gives the person a chance to refuse. That opportunity
disappears for an eligible automatic scan. The earlier comparison with manual entry could
not justify a general claim about exposure. Explain the difference wherever consent is given.

**What already limits it** (by construction, no extra work):
- it needs one `APPROVED` sign-in on the attacker's browser first. Remotely, that is a successful
  real-time phish (R1). It is also any time the person once signed in on a computer someone else
  controls (a borrowed or shared machine): R3 covers holding both devices at the same moment, not
  that later remote lure;
- each later session still needs a fresh lure and the victim's own scan, with the victim's phone;
- it stays on one integration and one username;
- the attacker never gains the factor or the device key; each session is revocable.

**The three bounds this brief adds, and their limits:**

| Bound | What it does | What it does not do |
|-------|--------------|---------------------|
| **Idle limit and absolute cap:** known status ends 30 days after the last `APPROVED` sign-in from that browser, and 90 days after the first, whatever happens in between | A browser won once and left unused loses its status; even an active attacker loses it at 90 days and has to win a new explicit approval | An attacker whose lures keep succeeding keeps the status until the 90-day cap. Presenting the cookie without an approval refreshes nothing |
| **Result screen** after automatic approval or an uncertain response, with a turn-off control | Restores the card for this enrollment once saved | The phone cannot attest session issuance or revoke an existing session. Re-enabling can reactivate still-live associations |
| **Forget all browsers** in the service | Rotate the generation, remove this user's associations and close other sessions together. Old waits cannot restore trust | The application must implement this. Forgetting the current browser alone misses a remote one |

**Options set aside, kept visible:**
- **B. Network co-location now** (browser IP at create compared with the phone's IP at pull, as a
  fourth condition). It would close most remote relays and fall back to the card on cellular or
  carrier NAT. Set aside for v0.3.0: a contract field, personal-data handling (Loi 25) and an extra
  slice, for a residual that already needs a prior successful phish. It stays in the idea's
  deferred opportunities.
- **C. QR + Approve only in v0.3.0.** Set aside: it drops the adopter's "one gesture" expectation,
  which is the point of the feature.

**Revisit when:** a person or an adopter reports an R5 case, an adopter with higher stakes asks for
auto-accept, or B's cost drops (for example, the integration already sends the browser IP for another
reason). The audit cannot raise this signal: it tells automatic from explicit, not an intended fluid
sign-in from R5. Then B is the next step, not a new design.

### Enrollment status in the Admin UI (D2)

The idea let the brief choose read-only status or a Tenant Admin "off" on the enrollment. The opt-in
lives on the phone, so the server has no enrollment status to show. This brief takes the lighter
reading: the Admin UI shows **which sign-ins were automatic** (attempt list and detail), and the
Tenant Admin's control is the integration toggle. No enrollment-level field. A per-enrollment "off"
would add a column and a phone check at pull; it stays inside L3 (only the person turns it on) and
can come later. Agent recommendation, kept unless Marc says otherwise (2026-12-17).

## Delegated decisions taken

| Decision | Taken here | Rule |
|----------|------------|------|
| QR content and encoding | `EZKA2`, temporary hint, code, independent 128-bit selector and Auth base URL | ADR-0021, #1906 |
| Code inside the QR | Yes: respond and the card echo stay unchanged, codes still travel screen to phone only | ADR-0021 §4 |
| How the app finds the enrollment | A unique local device-key match at the enrolled installation, scoped on Detail. Zero or one pull | §12, L1, F4 revised |
| QR lifetime | The attempt TTL; a second scan answers `204` | §14 |
| Format chosen by the request | Scanned pull gets the four-segment pending string; typed pull unchanged | Additive contract, released apps keep working |
| QR rendering | Server-side SVG in the create response (ZXing is already a dependency) | No new dependency (stop condition) |
| Integration setting | Per-action endpoint, off by default, refused on the system integration | Existing pattern, L4 |
| Approval mode recorded | Signed auto form at respond, stored and audited | Honest audit, §17 (fail-closed if not offered) |
| Cookie | `__Host-` prefix, `SameSite=Strict`, 90-day max, 30-day idle, set only after `APPROVED` for that browser and username | Idea § Delegated decisions, §12 |
| Mobile entry | A "Scan to sign in" action on the home screen, and "Scan the QR instead" on the Enter code step | 3-second rule |
| Mobile opt-in | Off per enrollment, hidden for administrators. Authenticate to enable. Explicit separate warning only on confirmed absence of a screen lock with no requirement. Disable immediately | L3, L4 |
| Protected approval with auto-accept | Auto-accept removes the Approve tap, never the protected prompt; cancelling the prompt falls back to the card | R3, #834 Q11 |
| Never auto-deny | A scan never denies anything by itself | §18 |
| Global switch for the instance | Not in this slice; the integration toggle is the kill switch | §14 |

## Boundaries in scope

- Integrating application (TypeScript SDK, demo-login) ↔ Integration API create.
- Mobile app, Demo Device, Dart SDK, Crypto API `payload-helper` ↔ Auth API `pending` and
  `respond`.
- Admin UI ↔ Admin API integration setting, attempt list and detail.
- `bruno/`, generated specs, Cloudflare schemas.

## Out of scope

- Admin UI sign-in by QR (deferred; never auto-accept, L4).
- Push, WebSocket, deep links from the system camera, username-less sign-in.
- Origin binding, proximity proofs, network co-location (set aside for R5, see § Owner decisions),
  WebCrypto browser keys.
- The Java and Python SDKs (they create attempts; they can pass `knownBrowser` later), PAM, Jenkins.

## Slices

Slices 1 and 2 established the initial protocol and reference app. Slice 3 reopens the QR
envelope and known-browser lifecycle together in #1906. Keep their readers, examples,
tests and risk wording consistent in that PR. Slice 4 owns the Admin UI workflow.

### Slice 1 — contract and core (cloud)

- Migration: `auth_attempt_selector_hash`, `auth_attempt_known_browser`,
  `auth_attempt_auto_accept_offered`, `auth_attempt_auto_accepted`, `integration.auto_accept_enabled`.
- Core: selector at create, scanned selection, eligibility, signed strings
  (`AuthAttemptSignaturePayload` gains the three new builders), the auto respond check.
- Integration API: `knownBrowser`, QR payload and SVG in the response, `ezkey.qr.auth-base-url`
  (`CONFIGURATION.md`).
- Admin API: the auto-accept endpoint, DTO field, audit, approval mode on the attempt DTO.
- Device-side mirrors: Demo Device (paste the QR payload, both respond forms), Dart SDK, Crypto API
  `payload-helper` types `pending-request-scanned`, `pending-scanned`, `respond-auto`.
- `bruno/`: scanned pull, eligible and not eligible, auto respond, toggle. Specs refreshed;
  Cloudflare schemas.
- Docs: `ENDPOINT.md`, `AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md`, ADR-0021 implementation line.
- Dart tests run on the Mac if the cloud cannot run them (state it in the PR).

### Slice 2 — TypeScript SDK and demo-login (cloud)

- SDK: `knownBrowser` on create, the cookie helpers and the store interface, the QR fields in the
  create result.
- demo-login: SQLite `known_browsers`, QR next to the code (the code stays, L1), cookie set after
  `APPROVED`, "Forget all browsers" on the home page (the R5 bound; a "forget this browser" control is
  optional and does not replace it), EN and FR copy, e2e matrix and screenshots.

### Slice 3 — mobile, local selection and revocation

- `EZKA2` issuer and readers, single local selection, enrollment JSON dispatch, scanned
  pull, four-segment verification, card, auto path, result screen, per-enrollment toggle.
- `MOBILE_APP_STATE_MACHINE.md` (a `ScanSignIn` entry and the auto branch), `MOBILE_FUNCTIONAL_FLOWS.md`,
  i18n EN and FR, unit tests, Maestro flow on Android.
- R5 transaction, rollback and timing tests in the SDK and Demo Login. Record Android camera
  evidence separately from Maestro, iOS simulator and physical iPhone. Track the button's
  visual hierarchy separately in [#1910](https://github.com/mgagp/ezkey/issues/1910).
### Slice 4 — Admin UI and closing docs (cloud)

- Integration detail: "Automatic sign-in from known browsers" toggle (Tenant Admin copy, off by
  default, absent on the system integration); attempt list and detail: "Approved automatically".
- Playwright walk EN and FR.
- Check the Admin help against L5 and the published security posture, then close the idea after the walk.

## First executable slice

On the clean-start stack, with the Demo Device: create an attempt through the Integration API with
`knownBrowser = true` on an integration with the toggle on, paste the QR payload into the Demo
Device, pull, verify `eligible = true`, respond with the auto form, and see `ACCEPTED` with the
automatic mode in the audit. The same flow with `knownBrowser = false` gets `eligible = false`, and
the auto form is refused.

## Rollback or fallback posture

- Manual entry remains available across versions. Never silently retry a scan as a typed pull.
- Turning the integration toggle off prevents new offers and rejects outstanding auto responses.
- A valid `false` shows the card. Invalid signatures stop. Lost browser trust at completion
  blocks the application session even when Ezkey approved the attempt.

## Critical flows

- **Nominal fluid:** known browser, both switches on. Scan, confirm if required and see the
  signed approval on the phone. The browser must independently finish session issuance.
- **Nominal explicit:** a new browser: scan, card "Sign in to Family Dashboard, code 42", Approve.
- **QRLjacking:** the attacker's browser has no cookie: the victim's scan lands on the card (R1).
- **R5:** the attacker's browser won one session by R1 and is now known: a later lure needs only a
  scan; the phone shows the result screen, and the person can turn auto-accept off or forget
  browsers (accepted, bounded).
- **Admin:** a scan of an admin sign-in attempt is never eligible (no QR is shown there in this
  slice; a forged payload still gets `false`).
- **Typed code on a QR screen:** unchanged path, never eligible.
- **Unknown or ambiguous QR:** wrong installation, missing or duplicate hint, wrong account
  on Detail, admin-only keys or multiple symbols in frame. Zero pulls and zero activity writes.
- **Released app:** typed pull against the new server; same strings, same responses.

## Evidence plan

PostgreSQL (Testcontainers) unless stated.

1. **RED first:** a test that a scanned pull with a matching code but another attempt's selector
   answers `204`; a test that the eligibility matrix has exactly one `true` row.
2. **Positive:** scanned pull returns the exact attempt; four-segment signature verifies on Java,
   Dart, mobile and `payload-helper` (shared fixtures); auto respond accepted when offered.
3. **Negative:** malformed selector `400` before any read; second scan `204`; auto respond on a row
   not offered → `INVALID` and audit; system integration and admin enrollment always `false`; toggle
   turned off between create and pull → `false`.
   The explicit signature sent with `authAttemptAutoAccepted: true` fails and is never recorded as
   automatic; no endpoint falls back to the other string.
4. **Compatibility:** a typed pull returns today's three-segment string and no new JSON key
   (byte-for-byte fixture). Reject old `EZKA1` or malformed `EZKA2` without pulling.
5. **Logging:** log-capture proof that the selector, the QR payload and the SVG are never logged
   (core, Integration API); demo-login never logs the cookie value.
6. **Integration side (slice 2):** cookie attributes, binding to the exact username, set only after
   `APPROVED`, absent when `cookieSecure = false`, `knownBrowser = false` from a browser without the
   cookie (the QRLjacking guard). The 90-day cap holds after later approvals; presenting the cookie
   without an approval does not move `lastUsedAt`. Test 30/90-day boundaries, revocation
   during a wait, cancellation, two users on one browser, concurrent completions and rollback.
7. **Live:** clean-start stack: `bruno/` flows; demo-login e2e (QR shown with the code, explicit and
   fluid); Admin UI walk EN and FR; Maestro scan flow on Android; grep of every container's output
   for the selector.

## Quality gates

- **Analysis gate:** critical review by a different model family, closed 2026-12-17 (Grok 4.7, extra
  high effort; author Claude; head `5dee1246`; GO with amendments, 4/4 amended). Note:
  [`2026-12-17-pr1893-qr-sign-in-fluid-path`](../hygiene/critical-review/2026-12-17-pr1893-qr-sign-in-fluid-path.md).
- **Design gate:** R5 accepted and D2 kept (2026-12-17); after the critical review, Marc accepts the
  frozen strings and any amendment to R5's bounds.
- **Implementation gate, per slice:** `/code-review`; a security review with this mandate: the
  selector and cookie are never logged or returned twice, eligibility is fail-closed and enforced
  server-side for admins, the auto respond cannot pass on a row not offered, claims stay inside L5;
  `./scripts/build.sh`, specs refresh, Bruno smoke, mobile and Admin UI checks, the walk.

## Exit criteria

- Demo-login signs a person in by scan on both levels; the typed code still works everywhere.
- The eligibility matrix and the auto respond guard are proven on PostgreSQL.
- A released app works unchanged against the new server.
- `ENDPOINT.md`, `AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md`, the mobile state machine, `SECURITY_POSTURE.md`
  and ADR-0021 describe the shipped behaviour; the idea is `done`.
- Anything left goes to one follow-up issue.

## Retrospective 2026-12-21: the Demo Device walk (PR #1934)

A functional walk of the phone simulator on the clean-start stack found eight gaps after the slices
had merged. They share four causes. Each names the signal that was missing and where the fix now
lives, so a cold agent finds it before the next flow ships.

| Cause | Gaps | Missing signal | Fix, and where it lives |
|---|---|---|---|
| The Demo Device was treated as a test tool, but it is the evaluator's phone | no image drop, no top-level scan, card instead of the automatic path | the brief never asked which clients carry the flow | [principle 19](../design-principles.md#19-every-reference-client-carries-the-fundamental-flows) and the keep / adapt / gap line in [`AGENTS.md`](../../../AGENTS.md) |
| A configuration contract changed without a walk on the evaluator's stack (#1300) | public `authUrl` refused by the allowlist, `localhost` unreachable from the container, demo-login rate limit | tests ran on the host, not through the container's view of the network | the *Evidence* row for URL and configuration contracts in `AGENTS.md` |
| A feature gated by several switches had no "how to see it work" | two switches (integration, device), selector versus code | each condition was documented, none was shown together | the "Demo Device" section of [`QR_SIGN_IN.md`](../../../docs/QR_SIGN_IN.md) and principle 19 |
| A contract detail and a happy path were missed | the automatic approval left out the challenge code | the e2e covered the hand-sent form, never the opted-in no-card path | [`ENDPOINT.md`](../../../docs/ENDPOINT.md) says every approval carries the code; Demo Login e2e `22b` runs the no-card path |

Not a cause: the routing. One local hint comparison and one pull is the contract
([`QR_SIGN_IN.md`](../../../docs/QR_SIGN_IN.md#why-keep-the-short-code)), and the mobile app and the
Demo Device now do the same. Remaining, by design: the simulator has no device authentication, so
turning the option on is confirmed by its warning.
