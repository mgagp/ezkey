# Tracer Bullet Brief — `TB-2026-12-02-code-selected-pull-and-coexistence` Code-selected pull and coexistence

## Metadata

- **ID:** `TB-2026-12-02-code-selected-pull-and-coexistence`
- **Status:** `under-review` (critical review closed 2026-12-03; findings folded. TB statuses are
  `draft`, `under-review`, `promoted` and `archived`.)
- **Related idea:** none. Program [#1646](https://github.com/mgagp/ezkey/issues/1646), decision
  [ADR-0021](../architecture-decisions.md#adr-0021--the-challenge-code-selects-the-attempt-attempts-coexist).
- **Lane:** `D`
- **GitHub issues:** `#1651` (phase 4, the flip of the pull), `#1652` (phase 5, create side)
- **Created at:** `2026-12-02`
- **Updated at:** `2026-12-06` (phase 4 re-cut, see § Variations considered)
- **Captured by:** Marc (decisions), Claude Code (brief)

## Objective

Blind substitution of a still-live attempt is impossible:

1. The code the person reads on the initiating screen selects the attempt on the phone.
2. Live attempts of an enrollment coexist with unique codes.

Three residuals stay possible: a typo onto a live attacker code, the same code drawn again after
the person's attempt has expired, and a real-time proxy that shows the attacker's code. Until
phase 5, the interim is 1 in 90 per sign-in, and an attacker who watches the screen and draws
again can do better.

Phase 4 flips the pull: the code is required, there is no code-less pull and no v1, and old apps fail
closed. Phase 5 is the create side: coexistence, the cap, unique codes, and `PendingAttemptPolicy`
removed. Re-enrolment and recovery codes are the safety net.

Preconditions, from earlier phases of #1646:
- every attempt carries a code (phases 1 and 2);
- the code flags are gone (phase 2);
- contextual fields are gone, and the v1 pending payload always carries two reserved empty slots
  (phase 3).

## Decision lock trace

There is no vision note; the locks are the owner's decisions in #1646 and ADR-0021.

| Lock | Brief section | Or deferral + reason |
|------|---------------|----------------------|
| Every attempt carries a code | Preconditions (phases 1 and 2) | Delivered before this brief runs |
| Attempts coexist, cap k = 3, unique codes | Phase 5 § Create | — |
| Code typed before the pull, inside device-signed data | Phase 4 § Wire contract | — |
| Free-length entry, no length in any payload | Phase 4 § Mobile | — |
| Respond reuses the code, card echoes it | Phase 4 § Mobile, § Respond | — |
| `PendingAttemptPolicy` removed | Phase 5 § Removals | — |
| Old clients fail closed after the flip | Phase 4 § Wire contract | — |
| One direction for codes | Whole brief (no code ever shown on the phone) | — |
| No second JDBC connection on anonymous paths (#1603) | Pre-existing conditions; Phase 5 § Alert | — |

## Pre-existing conditions touched

- **Pull:** `AuthAttemptPendingService.java`:
  - `validateDeviceSignature` (L247-272) verifies the device signature over the bare
    `deviceProofToken`, then `existsByDeviceProofTokenHash` rejects a reused token;
  - `claimPendingAttempt` (L285-314) takes `findAndLockMostRecentValidByEnrollmentIdAndStatus`
    (`AuthAttemptRepository.java` L153-166, `FOR NO KEY UPDATE`) and moves the attempt to `READ`.
- **Rate limits on pull:** an IP ceiling of 60/min, refunded after proof, and a per-enrollment
  budget of 10/min, charged after proof (`RateLimitProperties`, key strategy `enrollment-id` in the
  docker profiles). They bound how many codes even the legitimate device can try.
- **Create:** `AuthAttemptService.create` (L426-549) runs under `AuthAttemptCreateLock`
  (`pg_advisory_xact_lock(992_001, enrollmentId)`), splits live and stale `PENDING`/`READ` rows,
  and applies `REPLACE` or `REFUSE`. The code is drawn by `generateChallenge` (L850-866) from
  [10^(d−1), 10^d − 1], with `d` = `ezkey.core.auth-attempt.challenge-digits` (default 2, so 90
  values) and no leading zero. It is stored as plain `INT` (`auth_attempt_challenge`), with no
  index.
- **Supersession reads:** `AuthAttemptWaitService.poll` and
  `AuthAttemptRespondService.validateAndGetAttempt` call `findNewerAttemptByEnrollmentId`, which has
  no status filter (line numbers drift, so search for the method name).
- **Cooldown:** 3 `REJECTED`/`INVALID` in 600 s suspend creation for 300 s. `EXPIRED` never counts.
- **Admin decoy:** `AdminLoginDecoy` keeps an HMAC-keyed username map (10,000 names) and supersedes
  the previous decoy (`supersede` L228-244). The decoy key is shared across replicas, but the map
  is per replica (#1586 R8, R11).
- **Connections:** the #1603 rules apply. No sleep inside a transaction, and no `REQUIRES_NEW` (no
  second connection) while an outer transaction holds one on an anonymous path. `AdminLoginBurstPostgresTest`
  records any second-connection request. Open issue F6 (#1622): `AuthAttemptEnrollmentAlert` takes
  an extra connection in `afterCommit`. **The new cap alert must not copy that pattern.**
- **Logging:** the code must never be logged (`AuthAttemptServiceChallengeLoggingTest`,
  `AdminAuthServiceChallengeLoggingTest`). The pending request now carries a code, so the same rule
  extends to the pull path, with a log-capture proof.
- **Edge:** `specs/auth-api/deployments/community-cloudflare-openapi.json` requires exactly the four
  current pending fields and does not set `additionalProperties:false`, so an extra field passes.
  The field becomes required at phase 5. [repo]
- **Copy:** mobile i18n strings say "2-digit" (`app/i18n/resources.ts`). The Demo Device message
  `MSG_ENTER_CHALLENGE` says "2-digit".

## Host

- Cloudflare schema validation applies to the Auth API on ezkey.online. The phase 5 schema must
  ship with or before the server (the pull's `authAttemptChallengeResponse` is required from phase 4), or
  code-less pulls hit the server's 400 rather than the edge.
  Either outcome fails closed. [repo]
- The code must never be logged: check the runtime output of every container on the clean-start
  stack (a grep for the typed code after a scripted sign-in). [live, at phase 4 and phase 5]

## Boundaries in scope

- **Mobile app and Demo Device ↔ Auth API `POST /pending`:** request shape, device signature,
  response signature.
- **Mobile app and Demo Device ↔ Auth API `POST /respond`:** unchanged on the wire; same code.
- **Admin API, Integration API ↔ core `AuthAttemptService.create`:** cap, unique codes, 409.
- **Admin API ↔ `AdminLoginDecoy`:** parity with the cap.
- **Dart SDK, JS SDK, Crypto API `payload-helper`, `bruno/`:** client mirrors of the canonical
  strings.

## Out of scope

- The Python CLI (lab issue #1655).
- The admin wait cap. Re-basing the flood study (#1605) waits until after this program. This
  program adds no control against filling the cap.
- Any change to the approve/deny device signature (`proofToken|accepted`) or to the respond result
  payload.

## Phase 4 — code-selected pull (the flip of the pull)

### Wire contract

**Pending request.**
- A new **required** field `authAttemptChallengeResponse` (JSON integer, the digits the person typed),
  named like the respond field. A request without it is a validation `400`, a shape check made
  before any proof or database read.
- `deviceProofTokenSigned` is the device signature (EC P-256,
  SHA256withECDSA, low-S, standard Base64 DER, as today) over the UTF-8 canonical string:

  ```text
  <deviceProofToken>|<code>
  ```

  `<code>` is the decimal form of the integer, without leading zeros or padding. There is one
  canonical form: no version field, no bare-token form.

**Selection.**
- A new repository method,
  `findAndLockLiveByEnrollmentIdAndStatusAndChallenge(enrollmentId, 'PENDING', code, now)`:
  the live-attempt native query (`FOR NO KEY UPDATE`) plus `AND auth_attempt_challenge = :code`.
- No match answers `204`, exactly like "no pending attempt", and changes no state.
- On a match, the flow is unchanged: the device proof token hash is stored and the status moves to
  `READ`.
- No new index unless `EXPLAIN` on a populated table shows a sequential scan.
  `idx_auth_attempt_enrollment_created` already narrows to the enrollment.
- **Between phase 4 and phase 5,** `REPLACE` still runs. A blind substitution then makes the
  victim's code-carrying pull answer `204`: their attempt was replaced, and the attacker's attempt
  holds another code. The phone never serves the attacker's attempt. An attacker who watches the
  screen and draws again until the codes match still wins against a live attempt. Phase 5 removes
  that redraw for a still-live attempt, because live codes stay unique. A real-time proxy that
  shows the attacker's code remains.

**Pending response signature.**
- The integration signs one format:

  ```text
  <authAttemptProofToken>|<authAttemptId>|<code>
  ```

- There is no version tag, no `challengeRequired` and no reserved empty slot. The id binds the
  attempt the device will answer to the proof token it will sign. The code (decimal, as sent) lets
  the device check that the server selected by *its* code: the card's echo is then confirmed by the
  integration, not only repeated from input. The string cannot be mistaken for the respond-result
  string (`proofToken|id|result|message`, four segments, non-numeric third) or the respond payload
  (`proofToken|accepted`). Echoing the code the device sent does not break "one direction for
  codes": the phone never shows a code it did not receive from the person.
- **No `createdAt`** (decided 2026-12-03). The countdown stays on the initiating screen
  ([design principle §18](../design-principles.md), #834). Expiry is a server check at respond.
  #834 and the mobile state machine keep created time and expiry out of the pending payload.

**Respond.**
- Unchanged. The client sends the same code in `authAttemptChallengeResponse`, and the server
  keeps validating it.
- A mismatch (only possible through a client bug or tampering) still marks the attempt `INVALID`.

### Code length

- `ezkey.core.auth-attempt.challenge-digits` gets `@Min(2)` (it accepts 1 today), so every code can
  be typed into the free-length entry, which starts at 2 digits. A value below 2 fails startup.

### Mobile

- **New "Enter code" step. "Check pending" on Enrollment Detail opens it.
  - Free-length numeric entry, Continue enabled from 2 digits, at most 6.
  - Copy: "Enter the code shown on the sign-in screen".
- **The pull carries the code.**
  - A `204` reads "No sign-in request matches this code. Check the code on the sign-in screen."
  - The code is kept in navigation params, not in storage.
- **Pending Auth.**
  - The card echoes the code ("Code 42").
  - The code input on this screen goes away: the code was typed on Enrollment Detail.
  - Approve sends the kept code. Deny sends none, as today (#1466).
- **Docs and tests.**
  - `MOBILE_APP_STATE_MACHINE.md` gains the `EnterCode` state before the claim sub-machine, and
    its rendered html is regenerated.
  - i18n loses "2-digit".
  - Unit tests and Maestro flows follow.
- **No legacy code-less path.** The new app has no code-less pull. Every attempt already carries a
  code after phase 2. Released apps fail closed against the phase 4 server (ADR-0021 §7): there is
  no adopter and no history to carry.
- **No self-load.** The pending screen no longer pulls by itself (it has no code to send): its
  empty state, the "Check again" path and the on-device debug panel are removed with it.

### Other device-side clients

- **Demo Device:** the auth page asks for the code first, and the POST triggers the pull.
- **Dart SDK:** `checkPending(enrollment, code)` builds the new canonical string and verifies the
  response string.
- **JS SDK:** the wrapper docs show the new string.
- **Crypto API `payload-helper`:**
  - a new type `pending-request` builds `<deviceProofToken>|<code>`;
  - the existing `pending` type signs `proofToken|authAttemptId|code`, without `challengeRequired`.
- **`bruno/auth-attempts-auth`:** a new signing step, and a pull with the code.
- **Playwright and demo-login e2e:** Admin UI `e2e/support/auth-flow.ts` and
  `ezkey-demo-login/e2e/support.ts` read the code from the sign-in screen and enter it first.

## Phase 5 — the flip

### Create

Under the existing `AuthAttemptCreateLock`:

1. Expire stale `PENDING`/`READ` rows, as today.
2. Count live rows. If the count is k or more, throw the existing `AuthAttemptPendingExistsException`
   (`409`, type `.../auth-attempt-pending-exists`). `Retry-After` is the seconds until the
   **earliest** live attempt expires (minimum 1). The problem description changes to "too many
   live attempts".
3. Draw the code among the values no live attempt holds. With M(d) = 9·10^(d−1) values and
   k < M(d), build the free set and pick uniformly with `SecureRandom`; there is no rejection loop.
   Startup fails closed if k ≥ M(d).

The new property is `ezkey.core.auth-attempt.max-live-per-enrollment`: default 3, `@Min(1)`,
`@Max(10)`, documented in `ezkey-core/CONFIGURATION.md`. With `challenge-digits` at least 2 (90
codes), the upper bound makes k < M(d) hold by construction, so there is no separate startup check
(2026-12-07, #1652).

Named residuals of the cap, which land in `SECURITY_POSTURE` with this phase. Neither goes away:
- **Filling (targeted denial):** with today's limits a single IP can hold a public admin enrollment
  at the cap. k = 3, the attempt TTL is 120 s, and admin login allows 15 requests per minute per
  IP. A create that returns a pending attempt is not a failure, so the failure block does not trip,
  and `EXPIRED` does not arm the cooldown. The hold is indefinite denial of the person's sign-in,
  never a takeover. It is accepted, with no new control in this program.
- **Presence signal (activity oracle):** an attacker who holds k−1 live attempts learns from `409`
  or `201` whether the person has a live attempt. The signal remains. It reveals timing, and it
  does not by itself take over the session.

### Removals

- **`PendingAttemptPolicy`:**
  - the enum and the `Integration.pendingAttemptPolicy` field;
  - a migration that drops `pending_attempt_policy` and its check;
  - `IntegrationService.updatePendingAttemptPolicy` and the system-integration lock;
  - the Admin API endpoint `POST /integrations/{id}/pending-attempt-policy` and the DTO fields;
  - the Admin UI `pending-attempt-policy-field` and its locales;
  - the `bruno/` REFUSE scenario.
- **Supersession:**
  - the checks in `AuthAttemptWaitService` and `AuthAttemptRespondService`;
  - `findNewerAttemptByEnrollmentId` and its tests (#727);
  - the `ezkey-tests` `AuthAttemptSupersessionTest`;
  - the "superseded" wording in `EXPIRED` descriptions (`AuthAttemptStatus`, wait DTO, Admin API
    controllers, `AuthApiProblemCatalog`).
The code-less pull and the v1 pending payload are not removed here: they left at phase 4.

### Decoy parity

- `AdminLoginDecoy` keeps, per HMAC'd username, the live decoy ids with their expiry. It no longer
  supersedes. At k live decoys, a login gets the same `409`, body and floor as a real account at
  the cap.
- **Accepted residual (HA), 2026-12-03:** the decoy map is per replica, while the real cap is
  global through the database. Per-replica in-memory decoy counts can reach 2k while real accounts
  cap at k. The community host is a single machine. There is no database counter. The same class
  as #1586 R11: an enumeration signal that needs repeated logins across replicas.

### Alert at the cap

- Raised when a create is refused at the cap: `AlertService.raiseOrTouch`, a new type, one key per
  enrollment.
- It is written **after** the create transaction has ended (rolled back), from the caller, with no
  outer transaction open. That means no nested connection, unlike F6.
- It is throttled in memory to once per enrollment per 60 s per replica, so a flood does not write
  one row per refusal.
- Fail-open: an alert failure never changes the 409.
- `AlertService.raiseOrTouch` audits a new alert in its own transaction while the upsert still holds
  a connection. The cap alert uses `raiseOrTouchUnannounced`, then `announceRaised` after the commit
  (2026-12-07, #1652).

## First executable slice

- **Phase 4:** an admin sign-in on the clean-start stack through the Demo Device. The code is read
  on the Admin UI, typed first, and the attempt is selected and approved. Bruno's device flow with
  the code passes. A pull without the code is refused.
- **Phase 5:** the two-actor test passes as "blind substitution of a still-live attempt is
  impossible", on PostgreSQL. The three residuals named in the objective stay outside that claim.

## Rollback or fallback posture

- **Phase 4** is a breaking wire change by decision: revert the PR to return to the code-less pull.
  Apps of the phase 4 release then fail against the reverted server; ship the server and edge
  schema before the new app, and revert them together.
- **Phase 5:** the rollback target is the phase 4 server, which already has the code-selected
  pull. Down-migrations are not used. If the policy column must
  return, a forward migration re-adds it with `REPLACE`.
- **Failure posture (§17):**
  - The cap and the code-less refusal (phase 4) are fail-closed (sign-in stops, visibly).
  - The cap alert is fail-open (observable through logs).

## Critical flows

- **Nominal:** the person starts a sign-in, the screen shows code 42, they type 42 on the phone,
  the pull returns their attempt, the card shows "Code 42", they approve, and the session goes to
  their browser.
- **Substitution attempt:** an attacker creates attempts for the same username while 42 is still
  live. Their codes differ, because live codes are unique. The person's pull with 42 returns the
  person's attempt. The attacker's attempts stay `PENDING` and expire.
- **Typo:** the person types 24. If no live attempt holds 24, the pull answers `204` and the person
  retries. If an attacker holds 24, the card shows "Code 24", which differs from the screen. This
  is the named residual.
- **Same code after expiry:** the person's attempt has expired, and a live attempt (theirs or an
  attacker's) holds that code again. The pull selects the live one. Named residual.
- **Real-time proxy:** the person is shown the attacker's code and types it. Named residual, out of
  scope for this program.
- **Cap full:** the person's create gets `409` with `Retry-After`. The Admin UI and demo-login show
  a clear message. An alert is raised.
- **Old app after the flip:** its pull has no code and gets a validation `400`, and the app shows a
  generic error. The person re-enrols; `admin.community` uses its recovery code. Accepted.

## Evidence plan

The proof ladder runs on PostgreSQL (Testcontainers) unless stated.

1. **RED baseline (phase 4, before any create change).** A test asserts the target property "the
   victim's live attempt survives an attacker's create for the same enrollment". It is red under
   `REPLACE` and turns green at phase 5. A second test asserts "a pull with the victim's code
   returns the victim's attempt": red before the phase 4 selection, green after.
2. **Positive.**
   - The code-selected pull returns the attempt that holds the code and moves it to `READ`.
   - Respond with the same code accepts.
   - The pending signatures verify on the mobile, Dart and Demo Device mirrors (shared fixtures).
3. **Negative.**
   - A pull with a code no live attempt holds answers `204` and changes no row.
   - A pull whose signature covers another code is rejected.
   - At phase 4, a code-less pull answers `400` before any database read.
   - A create at the cap answers `409` with `Retry-After` equal to the earliest expiry.
4. **Collateral invariance.**
   - Attacker creates never change the victim's attempt, whether by status, code or expiry.
   - Collisions are impossible: k attempts always hold k distinct codes.
   - A refused create at the cap leaves every live attempt intact.
   - A typo pull touches nothing.
5. **Concurrency.** N concurrent creates on one enrollment through a barrier leave exactly k live
   attempts with distinct codes; the others get `409`. The pattern is
   `AuthAttemptCreateConcurrencyPostgresTest`.
6. **Decoy parity.** Status, body and floor are equal for a decoy and a real account at the cap,
   extending `AdminAuthServiceLoginAntiEnumerationTest`.
7. **Connections.** `AdminLoginBurstPostgresTest` is extended with cap refusals and the alert path.
   It must record no request for a second connection.
8. **Logging.** A log-capture test proves the pending path never logs the code.
9. **Live.**
   - On the clean-start stack: Admin UI sign-in through the Demo Device, EN and FR walk, the
     `bruno/` device flow and the demo-login e2e matrix.
   - Maestro pending flows on Android.
   - After phase 5 is deployed, a manual check on ezkey.online with the released app.

Documentation updates are listed in #1651 and #1652.

**Recorded 2026-12-07 (#1694, Rootbeer, clean-start stack from `dd1daf6fe`):**

- **Bruno device flow:** admin login, `bruno/auth-attempts-auth` (pull with the code, approve, both
  integration signatures verified), then `passwordless-wait`: 11/11 requests, 26/26 checks
  (CLI 4.4.0).
- **`EXPLAIN (ANALYZE)` of the pull query:** 250 000 synthetic rows (rolled back), including one
  enrollment with 50 000 attempts. Custom plan: index scan on `expires_at`, 0.2 ms or less. Generic
  plan, wrong code on the loaded enrollment: enrollment and status indexes, 0.9 ms. Sequential scans
  only on the empty future partitions. **No index on `auth_attempt_challenge`.**

## Quality gates

- **Analysis gate:** critical review by a different model family, closed 2026-12-03 (Grok; author
  Claude; head `aa746a6d`; GO with amendments). Note:
  [`2026-12-03-pr1657-code-selects-the-attempt`](../hygiene/critical-review/2026-12-03-pr1657-code-selects-the-attempt.md).
  Findings are folded in here, before phase 4 starts.
- **Design gate:** the owner accepted, on 2026-12-03, the canonical strings, the pending payload with no
  `createdAt`, and the HA decoy residual (per-replica in-memory counts, no database counter).
- **Implementation gate:**
  - `/code-review` on each PR;
  - a security review with the mandate in #1646;
  - `./scripts/build.sh`, specs refresh, Bruno smoke, mobile and Admin UI checks, the Playwright
    walk.

## Exit criteria

- The two-actor test proves on PostgreSQL that blind substitution of a still-live attempt is
  impossible: an attacker's attempt is not selected with the victim's code while the victim's
  attempt is live. The three residuals named in the objective stay outside that proof.
- The cap and unique codes hold under concurrency.
- The decoy and real accounts are indistinguishable at the cap on one replica. The HA residual is
  accepted: per-replica in-memory decoy counts can reach 2k while real accounts cap at k, and there
  is no database counter.
- Mobile and Demo Device sign in end to end with the code typed first, and the released app works
  against the flipped ezkey.online.
- `SECURITY_POSTURE`, ENDPOINT, the signature-payload doc, the mobile state machine and ADR-0021's
  implementation status describe the shipped behaviour.

## Variations considered

Decided 2026-12-06, on the owner's request to weigh plausible variations before fixing the phase 4
design (lab posture, no adopter, ADR-0021 §7).

- **Phase 4 additive (v1 and v2 together) vs the flip.** The additive phase existed only to keep
  released apps working. That reason is gone: no adopter, no history to carry. Kept: the flip in
  phase 4; phase 5 is the create side only. Rejected: a transition period, a version tag, a
  dual-shape server.
- **Version tag on the response string.** Dropped with v1. The string is distinct from the other
  canonical strings by segment count and by the numeric third segment (security review confirms).
- **Code at respond.** Kept (defence in depth, decoy parity #1586), though the code already selected
  the attempt at pull. Rejected: dropping it, which would make decoy parity depend on a different
  respond shape.
- **A control against code guesses on the pull.** None added: the device key is needed, and the
  existing pull limits bound it (per IP by default; per enrollment only with
  `key-strategy=enrollment-id`). A wrong code answers `204` and spends nothing. Deferred to real use (design principles §14).
- **An index on `auth_attempt_challenge`.** Only if `EXPLAIN` shows a sequential scan;
  `idx_auth_attempt_enrollment_created` already narrows to the enrollment.
- **Self-load on the pending screen.** Removed with its debug panel: without a code it cannot pull,
  and only Enrollment Detail navigates there.
- **The unknown old fields** (for example `contextTitle`): not recognised, not rejected, not
  documented (phase 3 posture). No `FAIL_ON_UNKNOWN_PROPERTIES` change.
