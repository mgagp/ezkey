# Ezkey Security Posture — What It Does, What It Doesn't, What It Aims To Do

## Why this document exists

Ezkey is an opinionated, self-hosted cryptographic MFA platform. Trust in such a system depends on
**honest claims**, not aspirational ones. This document states plainly what the current release line
guarantees, where its limits are, and what is deliberately planned for later. It is written for a
technical evaluator deciding whether Ezkey's posture fits their context.

It is the **discoverable, plain-language bridge** between:

- the product identity in [`PROJECT_POSITIONING.md`](PROJECT_POSITIONING.md),
- the internal design analysis in
  [`../product-docs/global/integrity-assurance-honest-line.md`](../product-docs/global/integrity-assurance-honest-line.md)
  (the integrity complexity compass), and
- the Phase-2 orientation in
  [`../product-docs/global/vision/V-2026-06-28-audit-archive-export-spi.md`](../product-docs/global/vision/V-2026-06-28-audit-archive-export-spi.md).

This document intentionally does **not** live in the README or PRD: it is a focused honesty surface,
meant to be linked from trust-facing material without inflating the top-level pitch.

## Guiding stance

- **Tamper-evident, not tamper-proof.** Ezkey aims to *detect* integrity problems honestly, not to
  claim they are impossible.
- **Self-contained by design.** Core function requires **no external vendor** — no SMS provider, no
  email provider, no cloud storage provider. External capabilities arrive through optional Service
  Provider Interfaces (SPIs) implemented by connectors outside the core, whether they live in this
  repository or their own.
- **Pragmatic for SMEs.** The target operator adopts Ezkey for the security service it renders and
  does not want to spend their working life inside it. Controls are sized for that reality.

## What Ezkey does (current release line)

- **Backend-first cryptographic chain.** Enrollment (`bind`/`verify`) and authentication
  (`pending`/`respond`) are cryptographically linked; the backend is the authoritative verifier;
  one-time proof tokens and signatures bind requests to flows.
- **Respond/pending :** seules les décisions et statuts finaux sont signés par l'intégration (un 200
  non signé est refusé, le serveur ne l'émet jamais). **Decision (#844 / #833, lived loop):**
  **409** `auth-attempt-state-conflict` et **200** dont la signature résultat n'est pas vérifiable
  → état neutre Back-only (catalogue local ; pas d'effacement, deny ni retry d'approbation) ;
  **503** `integration-signing-unavailable` (clé manquante, transaction annulée — sauf FAILED
  sur un mauvais challenge : INVALID est déjà commité, un nouvel essai reçoit un 409 ; **pas de
  corps signé**) → **retryable** (exception au chemin neutre Back-only) ;
  coupure / timeout **après** que le `respond` HTTP a été envoyé → `UncertainDecision` (Q10 :
  résultat incertain, pas un échec, regarder l'écran de connexion d'origine, verrou
  `authAttemptId`, pas de leave-as-deny ni seconde décision — pas d'idempotent respond). Un MITM
  qui forge ou coupe le trafic n'obtient qu'un DoS déjà possible en coupant le réseau. Clé
  d'intégration **par enrollment** : pas de refus de démarrage JVM (#844, revue Christophe m2).
- **Decision (#844 Marc m1):** On `POST /api/v1/auth-attempts/respond`, attempt not found,
  still `PENDING`, and terminal / cancelled all map to a single client **409**
  `auth-attempt-state-conflict` so sequential auth-attempt ids do not reveal existence or state
  before the caller is verified; distinction stays in server logs only. Missing integration key
  remains **503** `integration-signing-unavailable`.
- **Decision (#912, Christophe):** Before proof of possession (invalid device signature or missing
  device public key), **no** attempt status transition and the same generic **409**
  `auth-attempt-state-conflict`. Invalid signature also emits audit
  `AUTH_ATTEMPT_RESPOND_SIGNATURE_REJECTED` (attempt id, enrollment id, IP/UA via `LogSanitizer` —
  never the signature). `markAsInvalid` remains only for post-ownership failures (e.g. wrong
  challenge) and is conditional on status still `READ` (atomic `updateStatusIfCurrent`). Sequential
  ids aggravate enumeration but are not required once an id is known.
- **Decision (#1314):** The `AUTH_ATTEMPT_RESPOND` audit row follows the result the server
  computed, not the decision the device sent: `APPROVED` → `auth_attempt_approved`, `DENIED` →
  `auth_attempt_denied` (both SUCCESS), `FAILED` on a wrong or missing challenge after
  accept → `auth_attempt_challenge_failed` / FAILURE; an unexpected result (`EXPIRED`, none) →
  `auth_attempt_respond_unexpected_result`. The detail is a fixed sentence and never carries the
  code entered on the device. Same intent as the admin sign-in action `login_mfa_challenge_mismatch`
  (#1465). The signed response (#844) is unchanged.
- **Decision (ADR-0019):** The enrollment invitation (QR, deep link, paste) carries `enrollmentProofToken` and optional `authUrl`. It does not carry `enrollmentId`. Bind resolves the row by the unique proof-token hash and returns the id. A leftover `enrollmentId` key in an already-printed QR is ignored. Read-once `CREATED` to `BOUND` still requires the token.
- **Decision (#1024):** `POST /api/v1/enrollments/verify` does not invalidate, expire, or otherwise change the enrollment until the device signature verifies over the server-built payload (`enrollmentProofToken|enrollmentId|challengeResponse|devicePublicKey|deviceKeyAlgorithm`, #1165: the algorithm token is signed, required and fail closed, and the stored value selects the device-signature routine on pending and respond). Security rests on the secrecy of the proof token stored on the enrollment (encrypted at rest), not on the device public key. That key is still supplied in the request and is the verification key, because this call is where the device introduces it. A keypair the caller generates produces a verifying signature only when they already know the stored token, which is part of the server-built payload. Unknown id, a non-`BOUND` row, and a signature that does not verify share one refusal and leave the row unchanged. After that proof, a wrong challenge or a device key already used on a verified enrollment still invalidates (one-shot). Verify is rate-limited per client IP only. The previous unkeyed verify backstop (docker 50 requests / 5 minutes, beside 5 requests / 5 minutes per IP) could be filled by about ten source addresses and then reject every verify on the instance. Bind and enrolled instance-info keep their per-instance backstop.
- **Decision (#912 C1):** The respond per-`authAttemptId` budget (default 1 / 5 min) is consumed
  **only after** a valid device signature. The filter applies an IP ceiling on **all** respond
  requests (not failures only); a third-party invalid respond must not starve the owner into HTTP
  429 past the attempt TTL. `Retry-After` uses Bucket4j refill delay (also for pending / verify /
  bind keyed denials).
- **Decision (#912 C2, accepted):** Timing differences between not-found and invalid-signature
  respond paths can hint that an id is a live `READ` attempt. That gap is **not** equalized: the
  same existence signal is already available from sequential auth-attempt ids. Documented; no
  latency padding.
- **Decision (#1465, security review):** On admin sign-in, `/passwordless-wait` reports an
  `INVALID` attempt as 400 `authentication/challenge-mismatch` ("the code entered on the device did
  not match"), not `invalid-signature`. `INVALID` exists only after a valid device signature, the
  reader is the initiator holding the waiter secret (who displays the code), and the outcome type
  was already distinct, so naming it adds no disclosure and no enumeration oracle. The detail never
  carries digits; audit action `login_mfa_challenge_mismatch`. Device-side and pre-ownership
  minimal disclosure above is unchanged.
- **Decision (#895, Christophe + Patrick M1/M2):** Wall-clock expiry after `expiresAt` maps to
  **409** `auth-attempt-expired` so Demo Device / PAM / mobile can show a clear expired message.
  That typed problem is emitted **only after** enrollment load and device-signature (ownership)
  verification succeed, and **before** challenge validation (owner + valid signature + wrong
  challenge on an expired attempt → typed expiry, not `INVALID`/`FAILED`). An unauthenticated or
  non-owner caller, a missing device public key, an unknown attempt, or a still-`PENDING` /
  terminal attempt keeps the generic **409** `auth-attempt-state-conflict` (no `INVALID` flip) so
  sequential ids do not reveal expiry or READ state before the caller is verified.
  **Amended #1706:** past `expiresAt`, an attempt already stored `EXPIRED` by the expiry job (or
  cancelled earlier) answers the verified device the same way. A caller without a valid signature
  still gets the generic conflict, with no signature-rejected audit row. That path takes no row lock
  and refunds no rate-limit token, so the IP ceiling still bounds replays on old attempts.
### Challenge-code direction (Decision #960)

- **2026-12-09 (Marc): where the local biometric prompt sits.** Kept on Approve, not on the `pending` read: it confirms a decision the person has seen, and a prompt on the read would not stop someone holding the unlocked phone from denying. Reasons and the attacker walk-through: [`MOBILE_APP_STATE_MACHINE.md`](../ezkey_mobile/docs/MOBILE_APP_STATE_MACHINE.md) (Protected mode row); the revisit trigger is MOB-001 Track B ([assessment](security/mobile-protocol-crypto-assessment-2026-07.md)).

- **Decision (#960, extended by #1649):** every authentication attempt carries a challenge code. The
  initiating screen shows a two-digit code; the person enters it in the mobile app to approve.
  Approving without a code no longer exists: no enrollment setting, create request, admin setting or
  connector option turns the code off. Refusing needs no code. An attempt created before the upgrade
  without one can still be answered until it expires. Same principle as CISA number matching
  ([Implementing Number Matching in MFA Applications](https://www.cisa.gov/sites/default/files/publications/fact-sheet-implement-number-matching-in-mfa-applications-508c.pdf),
  Oct 2022): approving requires access to the login screen, so prompt spam (MFA fatigue) does not
  work; no vendor implementation equivalence is implied. Honest entropy: a two-digit code takes one
  of 90 values (10 to 99, `SignatureService.generateSecureChallenge`), so a blind guess is 1 in 90;
  the code counters reflex approval, nothing more. The approve/deny decision is signed by the device
  key within the signed protocol (explicit deny remains an audit/alert signal). This does **not**
  resist real-time proxy phishing and is **not** WebAuthn/FIDO2/passkey-equivalent. The inverted mode
  (mobile shows the code; integration enters it) is archived: codes travel in one direction only
  ([`I-2026-10-21-inverted-challenge-code-mode`](../product-docs/global/backlog/ideas/I-2026-10-21-inverted-challenge-code-mode.md),
  [ADR-0021](../product-docs/global/architecture-decisions.md#adr-0021--the-challenge-code-selects-the-attempt-attempts-coexist)).
- **Integrating applications must show the code.** An application that ignores
  `authAttemptChallenge` cannot get an approval any more.
- **Interaction invariant (#1646):** the person who initiates a sign-in is the person who approves
  it, in the same breath. Ezkey does not support approval by a third party who is not looking at
  the initiating screen
  ([`design-principles.md`](../product-docs/global/design-principles.md) §18).
- **Attempts coexist; the typed code selects one (ADR-0021, #1652).** No create ends another
  attempt, and the live attempts of an enrollment hold distinct codes. So a third party who knows a
  username can no longer put their own attempt in place of one that is still waiting (#1642): the
  phone serves the attempt that holds the code on the person's own screen. At most 3 attempts are
  live per enrollment (`ezkey.core.auth-attempt.max-live-per-enrollment`); beyond that a create is
  refused with `409` and `Retry-After`, and the `AUTH_ATTEMPT_CAP_REACHED` alert is raised
  (fail-open: an alert failure never changes the `409`).
- **What this does not stop. Residuals, accepted:**
  - **A wrong or stale code:** a typo, or a code reused after the person's own attempt expired, can
    select an attacker's live attempt. The card then shows a code that is not on the person's screen.
  - **Real-time proxy:** a person shown the attacker's code types it. The code is not origin binding.
  - **Filling (targeted denial):** a single IP can keep a public admin enrollment at the cap (3 live
    attempts of 120 s, 15 admin logins per minute per IP; an unanswered attempt does not arm the
    cooldown). The person's sign-in is then denied for as long as the attacker keeps at it. It is
    never a takeover. This program adds no control against it.
  - **Presence signal, which also confirms the account exists:** someone holding 2 live attempts
    learns from `409` or `200` whether the person has one waiting. An unknown name never holds an
    attempt it did not create, so this tells a real administrator apart while they sign in. Over many
    draws, the code never handed out is also the person's live one.
  - **Cooldown:** a real administrator in creation cooldown answers `409`
    `auth-attempt-creation-cooldown`; an unknown name never does. Arming it takes device-signed
    outcomes, which a third party cannot produce.
  - **HA:** decoy counts are kept in memory per replica while the real cap is shared through the
    database, so on several replicas an unknown name can reach more live decoys than a real one
    (same class as #1586 R11).
  - **Decoy memory:** it is lost on restart, and past 10,000 names with a live decoy a new name is
    not capped. A real account keeps its cap in the database.
- **Proven property: a code held by another enrollment gives nothing on the pull (#1692).** The pull
  selects by enrollment, status, expiry and code. A real-PostgreSQL test
  (`AuthAttemptRepositoryCodeSelectionPostgresTest`) proves that an enrollment gets only the attempt
  that holds its own code, that "no attempt", "wrong code" and "another enrollment's code" are all
  empty, that expired, read and finished attempts are not delivered, and that concurrent pulls claim
  an attempt exactly once. Its mutation check runs five weakened copies of the query (no enrollment
  filter, no status filter, no expiry filter, no code filter, oldest first) and requires the
  scenario matrix to catch each. The live Dart end-to-end suite repeats the cross-enrollment case
  with two real enrolled devices on a clean-start stack. What this does not prove: a typo onto a
  live attacker code, a code drawn again after expiry, and a real-time proxy (see ADR-0021).

- **Audit log integrity (tamper-evident).** Every audit entry is signed with **HMAC-SHA256** using a
  key held in a **file separate from the database** (and separate from the encryption master key).
  Periodic **checkpoints** chain windows together for a completeness proof.
- **Honest two-layer detection.** A **rolling** checkpoint layer *attaches* what it observes; a
  **nightly retroactive batch** *detects* per-entry HMAC and chain-continuity anomalies and raises
  operator alerts.
- **Degraded-mode honesty.** A checkpoint **heartbeat** guard drives peripheral APIs to fail closed
  (HTTP 503) and raises an alert rather than presenting a false "all healthy" state.
- **Operator-actionable signals.** Integrity problems surface as alerts a Global Admin can triage;
  declared gaps and recovered outages are reconciled in the chain rather than hidden.
- **Encryption at rest with rotatable keys**, self-hosted control, and inspectable open-source code.
  Ezkey uses Google Tink for the at-rest keyset and data-encryption primitives. The runtime source of
  truth for the platform keyset is the `ezkey_keyset_blob` database row (Tink encrypted-keyset JSON
  envelope; ADR-0016). A file-based **master key** wraps that envelope; API processes do not treat a
  keyset file as authority. Tink envelope metadata such as key IDs (**kids**) and primary-key status
  is treated as non-secret operational metadata, not as a security layer. **PII and most operator
  contact fields remain cleartext in the database** — the keyset protects selected at-rest secrets
  (for example enrollment private keys, proof tokens, API key material), not general PII
  confidentiality.

### QR sign-in and automatic approvals (#1892, #1906)

Keep the short code visible. A scan selects one exact attempt and avoids typing. The phone
can skip the card only with verified signed eligibility and per-account opt-in. Any required
local confirmation remains in force. Administrators are excluded. The server can disable
automatic approval. The current contract provides no proof of biometric authentication.

- **Relay (R1).** Anyone can relay a displayed QR. The signature does not establish the
  domain the person visited, physical proximity or intent. Removing a review step can make
  a later lure easier. We claim neither phishing resistance nor equal exposure with typing.
- **Application trust (R2).** The integrator asserts browser recognition. A false assertion
  can remove the card for an opted-in phone. Bind wait and cancel to the initiating browser
  and recheck trust atomically with session issuance. An Ezkey approval can still end
  without an application session.
- **Possession and compromise (R3, R4).** Access to an unlocked phone and a recognized
  computer can suffice. A stolen browser cookie can also supply recognition. Keep phone
  confirmation on where this matters. Do not count a cookie as an independent factor.
- **Repeat lure (R5).** A successful phish or an approved login on a borrowed computer can
  leave the browser known. A subsequent scan may approve immediately. The reference app
  enforces 30 days idle, 90 days absolute, and account-wide revocation that invalidates
  pending logins (the reference app also ends other sessions; another application must do so itself). The phone offers immediate opt-out for future
  scans. Re-enabling can reactivate live associations until the service forgets them.
  The bounds belong to the integrating application, not to Ezkey: the server cannot see a
  browser association and cannot check them. Marc accepted R5 with these three bounds on
  2026-12-17 (30 days idle, 90 days absolute, Forget all browsers). The Admin UI integration
  toggle is the operator's kill switch: off applies from the next pull or response, also to a QR already
  scanned, and ends no session already issued. The respond re-check takes no lock on the
  integration row, so a response that passed the check just before the switch went off can still
  commit `ACCEPTED`. The server refuses the setting on the system integration only. Retiring an
  integration clears its flag (#1922); enabling it on an already retired integration stays accepted
  and is inert, since a retired integration creates no attempt. The previous value in the audit row
  is read under a row lock, so two concurrent toggles report what each replaced. Any refused
  request on the system integration (L4) is audited as `integration_auto_accept_refused`, status
  `FAILURE`, with the requested value; retirement records `auto_accept_cleared` in its audit row.
  Integrations retired before #1922 may keep the flag until someone turns it off (the Admin UI
  keeps that control); they cannot create attempts.
- **Linkability (#1908).** The phone matches a scan on the installation alone and pulls once
  for each non-administrator enrollment it holds there. The server operator can see one
  device pull several enrollments, possibly of different tenants, within milliseconds.
  Each such pull spends that enrollment's rate budget, even on a `204`. Accepted for
  v0.3.0; the fix (the integration id in the bind response) stays P3.
- **Relayed scan.** A scan approves one exact attempt; it does not show which site the
  person was looking at. A relayed QR can obtain a session on the explicit path (R1), and
  on a recognized browser without the card when both parties opted in (R5).
- **Operator view.** The audit and the Admin UI attempt list show whether a response was
  automatic (the signed response mode). They cannot tell an intended fluid sign-in from an
  R5 case, and they do not prove presence, intent or the application session.

The temporary hint removes a stable ID from the QR. A holder of a candidate public key
can still test that association offline. See [routing, evidence and recovery](QR_SIGN_IN.md)
and the [original decision](../product-docs/global/architecture-decisions.md#adr-0021--the-challenge-code-selects-the-attempt-attempts-coexist).

### At-rest encryption always on (#942)

- **No off-switch.** `ezkey.encryption.enabled` and `ezkey.encryption.required` are removed: every
  API fails startup when Tink cannot initialize (missing master key, keyset blob unloadable or not
  published within `bootstrap-wait`, database error on find), whatever the storage mode. Binding
  either property, or `EZKEY_ENCRYPTION_REQUIRED`, to `false` stops startup with an error naming
  #942; `true` is accepted and ignored. A local clean-start stack is no exception.
- **Fail-closed paths.** `EncryptionService.encrypt` / `decrypt` throw when Tink is not
  initialized; `EncryptionEntityListener` refuses to flush a protected column without encryption
  (including when no `EncryptionOperations` is wired); `AtRestEncryptionAccess` refuses plaintext or
  undecryptable values on read. Health reports no `DISABLED_BY_CONFIG` state any more.
- **Protected columns:** `ezkey_enrollment.integration_private_key`,
  `ezkey_enrollment.enrollment_proof_token`, `ezkey_auth_attempt.auth_attempt_proof_token`,
  `ezkey_api_key.secret_key_hash`.
- **Migration.** An install that ran with the default or `docker` profile since #961 already
  behaves this way: nothing changes. An install that set `required=false` or `enabled=false` must
  remove the setting and provide the master key before upgrading. Rows written in plaintext under
  that mode are refused on read (the API key, enrollment or attempt fails rather than using the
  plaintext). Detect them before upgrading and revoke or re-create the affected API keys and
  enrollments (pending auth attempts simply expire):

  ```sql
  SELECT 'enrollment.integration_private_key', count(*) FROM ezkey_enrollment
    WHERE integration_private_key IS NOT NULL AND integration_private_key NOT LIKE 'ENC:%'
  UNION ALL SELECT 'enrollment.enrollment_proof_token', count(*) FROM ezkey_enrollment
    WHERE enrollment_proof_token IS NOT NULL AND enrollment_proof_token NOT LIKE 'ENC:%'
  UNION ALL SELECT 'auth_attempt.auth_attempt_proof_token', count(*) FROM ezkey_auth_attempt
    WHERE auth_attempt_proof_token IS NOT NULL AND auth_attempt_proof_token NOT LIKE 'ENC:%'
  UNION ALL SELECT 'api_key.secret_key_hash', count(*) FROM ezkey_api_key
    WHERE secret_key_hash IS NOT NULL AND secret_key_hash NOT LIKE 'ENC:%';
  ```

### Sending the enrollment QR by email (#1206 step 5)

Sending is optional. With no connector, the QR and the challenge stay on screen and Ezkey is complete.

- **The proof token leaves Ezkey.** The QR encodes the enrollment proof token, a bearer secret until
  bind. A send passes it to the delivery connector and then to the email provider, and it sits in the
  person's mailbox. Whoever scans the QR first can bind, so the challenge stays out of the email and
  goes through another channel, and an email sent to a wrong address means revoke and recreate.
- **The provider is the operator's processor.** Choosing and contracting it, and what it keeps, belong
  to the operator. Ezkey sends only the fixed template, the recipient, the organisation name, the
  expected server and the QR.
- **Controls:** the core sends only to the enrollment's `contactEmail`, only at `CREATED`, and caps
  sends per tenant and per instance each day. The connector authenticates the core with its own token,
  keeps its own daily cap against a stolen token, uses STARTTLS or TLS towards the provider by default,
  and logs no recipient, token or QR (checked by a log canary in CI). Plain SMTP is refused unless a
  private network is declared, which the local Mailpit setup does.
- **Audit:** each send records the recipient, the outcome and the operator, never the QR or the token.

### Administrator onboarding material (#1313)

**Ezkey never sends an administrator's QR or activation code. Passing them on is the operator's
act.** Admin sign-in is passwordless, so an administrator's enrollment QR (or proof token and
challenge) and an activation code are each enough to become that administrator.

- **One email per administrator.** `ezkey_admin.email` identifies the administrator in the audit
  trail; Ezkey sends nothing to it. An administrator's MFA enrollment carries no contact email: the
  Admin API refuses to set one (`409 admin-enrollment`), and V30 cleared any left over.
- **One source for the bind material.** Only `/admins/{id}/onboarding*` returns an administrator's
  proof token, challenge and QR. The `/enrollments` endpoints return the record with those fields
  null and refuse the QR, and QR delivery refuses administrator enrollments. In the Admin UI, the
  administrator record is the only screen that shows it, and only after an explicit "Show QR".
- **One enrollment per administrator.** An enrollment is never shared between administrators
  (unique index on `ezkey_admin.enrollment_id`, V30). Sign-in finds the approving administrator by
  enrollment, so the rule is load-bearing.
- **Each reveal is audited, and that is all it does.** Every response that shows an administrator's
  bind material writes one `ADMIN_BIND_MATERIAL_REVEALED` row (caller, target administrator,
  enrollment, time, client IP; never the material). It answers one question after an unexpected
  bind: who saw this material? It **detects; it does not prevent**: no alert, no block, and the
  write is fail-open like every audit write. Ordinary enrollments are not audited on reveal: their
  QR is one factor of two and showing it is routine work.
- **Person present or not.** Have a teammate scan the QR on the operator's screen. For someone who
  is not present, create the administrator with an activation code: text, single use, and a reissue
  revokes the previous code. It is not cryptographically stronger than the QR; it is made to be
  passed on.
- **Activation code lifetime.** **7 days** from issue (a constant, not a setting), single use; a
  successful activation revokes the other codes of that administrator. After expiry, only a Global
  Admin can issue a new one. Long enough to cover a weekend or a few days away; the risk stays
  bounded, and an intercepted code shows up when the real person finds it already used.

### Release provenance (SLSA)

**Level: SLSA Build L2, self-assessed** against the
[SLSA v1.2 Build track](https://slsa.dev/spec/v1.2/build-track-basics) on 2026-12-18. No third
party assessed it, and GitHub's documentation does not give a level for artifact attestations
used alone.

- **Why L2.** The `Release` workflow ([`release.yml`](../.github/workflows/release.yml)) runs on
  GitHub-hosted runners, a hosted build platform. Every release file (the four JARs, their
  CycloneDX SBOMs, `SHA256SUMS`) and every GHCR image digest carries a build provenance
  attestation in the SLSA provenance format. Sigstore signs it keyless, with a certificate bound
  to the workflow's GitHub OIDC identity; there is no long-lived project key
  ([#1220](https://github.com/mgagp/ezkey/issues/1220), [#1853](https://github.com/mgagp/ezkey/issues/1853)).
  The images are pushed before they are signed: when an image attestation does not verify, the run
  fails but the image stays in the registry. The guard is the runbook: a new GHCR package is
  private, and the draft is not published until every job of the run passed
  ([`RELEASING.md`](../RELEASING.md)). Consumers verify with
  `gh attestation verify`, pinned to the signer workflow and the tag
  ([`RUN_RELEASE_JARS.md`](RUN_RELEASE_JARS.md) § 0).
- **Why not L3 (not claimed).** Two gaps. (a) The build does not run in a reusable workflow, which
  is the route GitHub documents for Build L3. The signing jobs (`draft`, `images-attest`) are the
  only ones with `id-token: write` and run no build code, but they are steps of the same workflow.
  (b) The release build restores the Maven repository cache saved by CI runs on `main` (#1829),
  so one run can influence another, which L3 isolation excludes. Pull requests cannot write that
  cache; poisoning it takes a compromised run on `main`.
- **Source track: not assessed.** Its L4 requires review by two trusted persons, which a solo
  maintainer cannot meet honestly; a review by an AI agent is not one of them.
- **L3 is deferred, not refused.** Revisit when an adopter's admission policy asks for L3, or when
  a release ships to a public package registry
  ([`ci-cd-best-practices-plan.md`](engineering/ci-cd-best-practices-plan.md) § Diminishing returns).

## What Ezkey does not do (current limits, stated honestly)

- **It does not defend against a host-rooted adversary in-database.** Because the HMAC key lives on
  the host, an attacker who controls **both** the database **and** the host filesystem could rewrite
  history *and* recompute the chain. No in-database mechanism detects that. The current integrity
  ceiling is the **host trust boundary**.
- **It does not yet export audit data to an external immutable store.** The seal / archive-eligibility
  state machine exists, but the actual external export (and DB purge) is **deliberately deferred** —
  see "What it aims to do." Until then, integrity evidence lives on the same host as the data.
- **It does not claim standards equivalence or certification.** Ezkey is not WebAuthn/FIDO2, not a
  passkey compatibility layer, and makes no SOC 2 / formal-attestation equivalence claim.
- **It does not claim post-quantum resistance.** Device signatures (EC P-256) and integration
  signatures (Ed25519) are pre-quantum: a future quantum computer able to run Shor's algorithm
  could forge them from the public keys. Proof tokens, AES-256-GCM at rest, and HMAC-SHA256 are
  symmetric and do not rely on elliptic-curve hardness. Hybrid post-quantum TLS key exchange
  depends on the deployment: the community instance negotiates X25519MLKEM768 at the Cloudflare
  edge and its Caddy origin accepts it (probe 2026-11-03,
  [`lightsail/community/DEPLOYED.md`](lightsail/community/DEPLOYED.md) § Transport TLS); no claim
  is made for self-hosted edges or for every client stack. Recovery-code length
  (106 bits) is classical hardening, not a post-quantum property. Algorithms:
  [`CRYPTO.md`](CRYPTO.md). Map, decisions and watch list:
  [`V-2026-09-15-post-quantum-crypto-posture`](../product-docs/global/vision/V-2026-09-15-post-quantum-crypto-posture.md).
  - **PQ is lab exploration driven by technology availability (#2033).** It belongs to Ezkey's
    AI-first lab strand; the path is chosen mainly when platforms and libraries are ready, not when
    an adopter asks.
  - **Complexity line (#2033):** the backend records the device hardware key tier as
    client-reported, not attested (#1634); Ezkey builds no key-to-key transition procedures (an
    algorithm change stays a flag day); it makes no WebAuthn-grade wall-to-wall guarantees.
- **It does not depend on, or guarantee, any third-party channel.** SMS and email are optional,
  operator-triggered, peripheral capabilities; Ezkey is fully operational without them.
- **It does not claim guaranteed delivery of every audit event.** Audit writes use a dedicated
  transaction and are sealed when persisted, but write/seal failures are absorbed so business
  operations are not blocked (**fail-open**, for every event class). Tamper-evidence applies to rows
  that were stored; it cannot show that an operation left a row. An absorbed write is logged at
  ERROR (event type, exception class, SQLSTATE; no row content; the full exception only at DEBUG)
  and raises the Global Admin alert
  `AUDIT_WRITE_FAILED` ([`ALERTS.md`](ALERTS.md)). When the database itself is unreachable the alert
  cannot be stored either, and the log line is the only signal
  ([#1581](https://github.com/mgagp/ezkey/issues/1581)).
- **Re-enroll from a revoked enrollment does not make the reason durable, and its same-name check is best-effort.** (2026-12-10, #1788.) (a) The same-name pending check on `POST /enrollments/{id}/reenroll` is bypassable via `POST /enrollments` or a second revoked source; the unique VERIFIED name index refuses a second active enrollment. The signal that moves the deferred advisory lock on (integration, name) out of Later is a count of `enrollment/reenroll-pending-name-conflict` 409s plus `enrollment_verify_failed` rows whose detail says a VERIFIED enrollment already exists. (b) The re-enroll reason is best-effort at rest, because `AuditLogService.log` absorbs a failed write. (c) The link is durable in `replaces_enrollment_id` (V43) and does not depend on the audit row. See [`ENDPOINT.md`](ENDPOINT.md) (re-enroll) and [`LIFECYCLE_GOVERNANCE.md`](LIFECYCLE_GOVERNANCE.md) § 3.3.
- **It does not rely on hiding Tink keyset metadata.** Key material is secret; key IDs (**kids**),
  primary-key status, and similar Tink envelope metadata are not treated as secrets. Ezkey
  deliberately avoids a second custom envelope whose only purpose would be to hide non-secret
  metadata.
- **It does not encrypt general PII under the platform keyset.** Contacts, admin names/emails, audit
  IP/UA, and free-text auth context are stored in cleartext. Keyset loss is an availability /
  re-enrollment problem for encrypted columns, not a PII confidentiality guarantee.
- **Demo Device is a demo tool with no request-forgery protection, by decision (#1944).** It has no
  login, no device lock and no CSRF token on its `POST` forms (bind, verify, scan, automatic
  sign-in, respond), and its enrollment ids are sequential integers. A web page opened in the
  browser of someone who runs the simulator can submit those forms to it. What that can do is
  bounded: it can enroll the simulator into the page author's tenant, turn on the per-account
  automatic sign-in option, or open a sign-in the evaluator then still sees; an automatic approval
  also needs the integration switch, a recognized browser and a scanned QR (see
  [QR sign-in](#qr-sign-in-and-automatic-approvals-1892-1906)), and carries the attempt's code. The
  simulator is not published as an image and runs on the evaluator's machine; every page says so.
  The compose files publish its port (`8083`, `3080`) on `127.0.0.1` only, so another device on the
  network cannot reach it; an operator who publishes it wider owns that choice. Reopen with a
  per-session token if it is ever published or run for real users. Accepted by Marc on 2026-12-30 (#1944).
- **Demo Login's API key is a plain environment variable.** The integration key and secret of the
  demo tenant's integration live in the community `.env` and the container environment (#1430).
  Its users and session-token hashes live in a SQLite file on the `demo-login-data` volume. There
  is **no** encryption-at-rest guarantee for that demo data; it is test data only.

## What Ezkey aims to do (planned, if adoption justifies)

- **Vendor-neutral immutable audit export (SPI).** When a sealed, cryptographically-linked audit
  batch becomes archive-eligible, an optional **Service Provider Interface** — implemented by a
  separate peripheral project (e.g. an S3 / object-lock adapter, a Cloudflare R2 adapter) — exports
  the detached batch to a **WORM / append-only** store, then the core purges the exported range from
  the database. This bounds even a host-rooted adversary **for already-exported windows** and keeps
  the database lean via retention. Reference adapter repositories are currently placeholders
  announcing this direction.
- **Off-box verification.** A tool to re-verify a published export bundle digest against the chain
  **without** the live database.

These are **Phase 2** by deliberate choice: Phase 1 ships on empty systems with months of runway
before audit volume forces external retention, and the project will not couple its core to any single
storage vendor. A **self-contained operator who never enables export is fully supported** and simply
accepts the host-boundary limit described above.

## Threat model at a glance

| Adversary / fault | Detected by current release? |
|---|---|
| Accidental corruption (bug, disk, replication) | **Yes** |
| DB-only adversary (SQL injection, stolen DB credentials, rogue DBA without host access) | **Yes** (nightly batch) |
| Host-rooted adversary (reads HMAC key file + DB) | **No** today; bounded for exported windows once the Phase-2 export SPI is enabled |

## Honest claims we make (and avoid)

| We may say | We do not say |
|---|---|
| "Tamper-**evident** audit chain with a planned off-box verifiable export." | "Tamper-proof" / "immutable" (while export is unbuilt). |
| "Detects accidental corruption and DB-level tampering via nightly cryptographic validation." | "Detects any tampering, including by a compromised host." |
| "Audit rows that were stored are sealed and tamper-evident; write failures do not block business operations, and are logged and raised as an operator alert." | "Guaranteed audit delivery for every security-relevant operation" / "comprehensive audit trail with no omissions." |
| "Self-hosted, opinionated; for your own backend-oriented applications, aims higher than TOTP (today's common baseline)." | Formal attestation chains, SOC 2 equivalence, or certification-grade assurance. |
| "Proof tokens and at-rest AES-256/HMAC-SHA256 are symmetric and do not rely on elliptic-curve hardness." | "Post-quantum MFA" / "quantum-resistant" signatures, recovery codes, or protocol (device P-256 and integration Ed25519 are pre-quantum). |
| "Release files and container images carry signed SLSA build provenance: Build L2, self-assessed." | "SLSA L3", "SLSA compliant" or "certified", "hardened" or "isolated" builds, or any Source track level. |
| "The mobile apps sign and verify; see the export analysis for what they ship." | Any export-compliance, encryption-law or ANSSI claim in public copy (the position is [ADR-0022](../product-docs/global/architecture-decisions.md#adr-0022--mobile-encryption-export-position-no-own-confidentiality-cryptography-in-the-apps), final 2026-12-14, [#1260](https://github.com/mgagp/ezkey/issues/1260); [analysis](security/mobile-encryption-export-position-2026-12.md)). |

SOC 2 remains a **reference vocabulary** for operational discipline, not a certification target.
See [`../product-docs/global/normative-posture.md`](../product-docs/global/normative-posture.md).

## Observability

- **2026-10-16:** Community host (`ezkey.online`) may enable an opt-in JavaMelody collector bound
  to `127.0.0.1:8088` and reached only over an SSH local forward (`Host ezkey-online-metrics`).
  Reason: runtime visibility for the lab without a public metrics surface — Caddy returns 404 for
  `/monitoring`, `/actuator`, and nested paths under those segments (case-insensitive; also
  `//…` and `;…` variants); monitoring reports stay on management ports inside the Docker
  network; system actions off; CSRF on; update check disabled; no HTTP request logging; URL id
  normalization; no secrets in JVM `-D` flags
  ([#846](https://github.com/mgagp/ezkey/issues/846)). Operator runbook:
  [`lightsail/community-host.md`](lightsail/community-host.md) § Observability. Companion memory
  cgroup / heap ceilings: [#749](https://github.com/mgagp/ezkey/issues/749).
- **2026-10-19:** Management ports are internal-only (community: `MANAGEMENT_SERVER_ADDRESS=127.0.0.1`
  unless the JavaMelody overlay reopens `0.0.0.0` for the collector). Startup fails closed if JavaMelody is enabled
  without management-endpoint monitoring, or if management port equals business port. Spring
  Security `permitAll` on `/actuator/**` applies on the management context (health and
  `/actuator/monitoring` need no auth). Caddy deny remains defense in depth. ADR-0015.
- **2026-12-10 ([#1581](https://github.com/mgagp/ezkey/issues/1581)):** Audit delivery stays
  fail-open for every event class; no class fails closed (default kept, revisit when an adopter
  needs a compliance guarantee). Reason: availability of MFA and admin paths outweighs a lost
  entry, provided the loss is visible. `AuditLogService` reports each absorbed write to
  `AuditWriteFailureAlert`, which raises or touches `AUDIT_WRITE_FAILED` in its own transaction, at
  most once per 60 s per replica, skips the write when no connection can be had (no second pool
  wait while the caller holds a connection, #1603), and absorbs its own failure. The ERROR line no
  longer carries the exception message (a PostgreSQL message can quote the failing row); the full
  exception, which can quote it, is logged at DEBUG only.
- **2026-12-17 ([#1767](https://github.com/mgagp/ezkey/issues/1767)):** The audit write
  (`REQUIRES_NEW`, second connection) waits at most `ezkey.audit.write.lock-timeout` (default 2 s)
  for a row lock, per statement (valid range 1 ms to 2147483647 ms), set as `lock_timeout` local to that transaction. Reproduced on PostgreSQL: the
  foreign-key check of the insert takes a key-share lock on the referenced row, so a caller that
  holds `SELECT ... FOR UPDATE` (or has deleted or re-keyed it) on that row and then audits it
  waits on its own audit call; PostgreSQL sees two sessions, never a cycle, so no `40P01` and no
  end. Now the wait ends with SQLSTATE `55P03` and the entry is lost like any absorbed failure:
  **fail-open, same as #1581** (ERROR line with `sqlState=55P03`, alert `AUDIT_WRITE_FAILED`). No
  retry (the caller still holds the lock) and no durable fallback (a second store would be a
  second delivery guarantee we do not claim). The caller loses about 2 s per blocked statement on that call. The bound also applies to a wait on a lock held by another replica or writer: a legitimate wait over 2 s now loses the entry (fail-open, alert) instead of succeeding, which the audit write's short insert path makes unlikely. Test:
  `AuditWriteLockTimeoutPostgresTest`.
- **2026-10-19 (#905):** Local/HA Docker profiles set `management.server.address=0.0.0.0` so
  HAProxy and peers can health-check management ports; IDE defaults stay `127.0.0.1`. Host
  exposure remains `127.0.0.1:port:port` (non-HA) or `expose` only (HA API replicas).
- **2026-11-02 (#1140):** Client IP trust order behind a reverse proxy: when `remoteAddr` is
  outside `ezkey.trusted-proxies.cidrs`, headers are ignored (fail-closed). When trusted, walk
  `X-Forwarded-For` **right-to-left** (skip trusted hops; never prefer the leftmost entry);
  `X-Real-IP` is never used; `CF-Connecting-IP` only when
  `ezkey.trusted-proxies.trust-cloudflare-connecting-ip=true` (OFF by default).
- **2026-11-02 (#1142):** In-memory rate limits are **per replica**. Behind HAProxy round-robin
  with *N* API replicas and no shared store, the effective allowance is approximately
  **configured limit × N**. Operators sizing limits for HA must account for that multiplier
  until a shared rate-limit store exists.
- **2026-11-29 (#1361):** IPv6 key scope differs per Auth API endpoint, on purpose.
  - **`pending` and `respond`** charge their unproven-call IP ceilings (60 / 1 min and 30 / 1 min
    in the Docker profiles) per **IPv6 /64** under the Docker key strategies
    (`pending.key-strategy=enrollment-id`, `respond.key-strategy=auth-attempt-id`; with
    `client-ip` they fall back to the generic per-address bucket, without /64 grouping or the
    counters below): one host usually controls its whole /64 and could
    otherwise rotate addresses inside it to reset a per-address budget. Proven calls refund the
    token, so a shared prefix (office, carrier) is charged only for unproven calls. IPv4 and
    IPv4-mapped IPv6 stay whole.
  - **`verify` and `bind`** keep the full address (**/128**). Both succeed only with a secret the
    caller must already hold (the enrollment proof token, the invitation), are low-volume, and
    `bind` has a per-instance backstop. Grouping them by /64 would throttle a whole office or
    carrier prefix during an onboarding wave for no security gain. Stated honestly: an IPv6 host
    can rotate inside its /64 to get a fresh per-address budget on these two; the control there is
    the secret, not the rate limit.
  - **Calibration:** the 60 / 1 min pending ceiling per /64 is kept until evidence says otherwise.
    Evidence comes from the counters `ezkey.rate_limit.fail_ip.charged` and
    `ezkey.rate_limit.fail_ip.rejected` (tags `endpoint`, `key=ipv6-64|ipv4|other`; never an
    address). With 2 API nodes each node keeps its own buckets, so the effective ceiling is up to
    2× (see #1142 above); accepted for the 1-node and 2-node HA adopters Ezkey targets.
  - **Overflow:** each IP cache holds at most 100 000 resident keys. At capacity a new key shares
    one overflow bucket with the same ceiling, so overflow is never a free pass, and a refund
    cannot refill it. Filling 100 000 live /64 prefixes needs a /47-scale attacker, outside the SME
    threat model; the memory bound is the control. Each overflow hit increments
    `ezkey.rate_limit.cache.overflow` (tags `endpoint`, `cache`) and logs one WARN at most per
    minute per node, without any address.

## Waits and database connections

Several paths wait: a long poll for a device answer (up to the auth-attempt TTL, at most 300 s)
or a fixed response floor (250 ms, #1586 R4/R10). **Rule:** a wait runs with no transaction, no
transaction synchronization and no bound EntityManager (no open-in-view), so it holds no JDBC
connection and no row lock. The database work around it runs in short transactions that commit
before the pause. How many waits run at once is bounded separately, without the database
(#1603).

| Path | Short transaction (why) | Outside any transaction | OSIV | Proof |
| --- | --- | --- | --- | --- |
| Admin `POST /login` (real or decoy) | Username lookup, eligibility, then the pending attempt (committed by `AdminAuthAttemptTxHelper`) or, for a decoy, the attempt id reserved from the sequence (`nextval` needs a read-write transaction). The blocking login shape was removed (#1648) | Login floor (no device wait) | Excluded | `AdminOpenInViewConfigPoolTest` |
| Admin `POST /login`, the writes after the decision | The lookup transaction only decides and commits; then, with no transaction open, the decoy's refusal audit (`AuditLogService`, its own `REQUIRES_NEW`) and attempt id, or the real account's `createAuthAttempt` (`REQUIRES_NEW`) and, in the controller, the `LOGIN_MFA_REQUESTED` audit. Each holds one connection at a time, except the keyset freshness check (#1551), which may wait up to 2 s for a second connection and then falls back to the cached keyset; follow-up pending | Login floor | Excluded | `AdminLoginBurstPostgresTest` (a multiple of the pool through a barrier, decoy and real mixed; a per-thread recorder fails on any request for a second connection). `AnonymousAdminAuthTransactionGuardTest` reads `@Transactional` only |
| Admin `POST /passwordless-wait` | Audit-context read; then one transaction for the attempt row, waiter secret, challenge, admin and tenant reads (one consistent snapshot for the checks); issuance as for login | Device wait (real) or decoy timer (no stored row); after `ACCEPTED`, a **new** issuance transaction: `requireCurrentlyOperationalAdmin` re-reads admin → enrollment → tenant with `PESSIMISTIC_WRITE` (C07, same lock order), then the `session_issued_at` compare-and-set and the token rows | Excluded | `AdminAuthServiceSessionIssuancePostgresTest` (C1–C5), `AdminWaitSleepsOutsideTransactionPostgresTest`, `AdminWaitConnectionHoldingPostgresTest` (decoy, real, mixed 3× pool), spy `Sleeper` test, `AdminLoginBurstPostgresTest` (3× the pool through a barrier; the recorder fails if the check transaction asks for a second connection) |
| Admin `POST /passwordless-cancel` | Two in sequence: the attempt lookup, then the conditional `EXPIRED` update (a decoy cancel checks the HMAC only, no database) | Login floor | Excluded | `AdminOpenInViewConfigPoolTest`, `AnonymousAdminAuthTransactionGuardTest` |
| Admin `GET /api/v1/auth-attempts/{id}/wait` (authenticated) | Access check; each poll a read-only transaction | Pause between polls | Excluded | `AdminOpenInViewConfigPoolTest`, spy `Sleeper` test (core wait) |
| Integration `GET /api/v1/auth-attempts/{id}/wait` (API key) | Access check (`canAccessAuthAttempt`); each poll a read-only transaction | Pause between polls | Excluded (`IntegrationOpenInViewConfig`; kept on every other route) | `IntegrationWaitConnectionPoolTest` (12 waits on a pool of 10, with the spy `Sleeper`) |

**Wait cap:** `AdminWaitLimiter` counts the `passwordless-wait` calls in
flight, per process: `ezkey.security.admin.max-concurrent-waits` (default 100, a third of
`server.tomcat.threads.max=300`) and `max-concurrent-waits-per-ip` (default 10). The decision uses
the request shape and the resolved client IP, before any username or attempt lookup, so a decoy
and a real account get the same refusal (429 `rate-limit-exceeded`, fixed detail, `Retry-After:
5`, login floor applied); the slot is released on every ending (`AdminWaitCapMockMvcTest`). Not
capped, deliberately: login and cancel (no device wait, only the 250 ms floor), the
admin auth-attempt wait (authenticated administrator), and the Integration `/wait`, which needs an
API key, is rate-limited per key (`ezkey.api-key.rate-limit.wait-auth-attempt.*`), checks
ownership before waiting, runs on virtual threads (a wait parks no platform thread) and now holds
no connection. A per-key concurrency cap is the next lever if a key is abused.

**Residual: wait-cap exhaustion.** The cap protects threads and the pool, not admin logins: about
10 client IPs at 10 waits each fill the global cap of 100. It applies per replica, so in HA the
effective cap is replicas × 100, and the counters live in memory, unshared between replicas. The
per-IP cap is shared by every user behind one proxy or NAT. While the cap is full, an admin gets
an immediate 429 (`rate-limit-exceeded`, `Retry-After: 5`); existing sessions and health are
unaffected (measured 13–30 ms per authenticated request, health 200). The Admin UI's sign-in
gets 200 on login, then 429 on its wait, which is a dead end for the user (Interface follow-up).
Accepted for the public alpha: bounding the waits keeps the API and its pool alive, and an
exhausted cap fails closed only for new logins, visibly (#1603). A deeper redesign of the wait
mechanism is tracked separately (study to come, see
[`I-2026-07-18-authentication-wait-evolution.md`](../product-docs/global/backlog/ideas/I-2026-07-18-authentication-wait-evolution.md)).

**Observations, and why each did not hold** (the connection was held on `8878112a`; the spy
`Sleeper` recorded `tx=true sync=true resources=[ConnectionHolder, EntityManagerHolder]` and
`tx=false sync=true resources=[EntityManagerHolder]` on every pause):

1. `90977441` (2025-09-22): `AuthAttemptWaitService` got a class-level
   `@Transactional(NOT_SUPPORTED)` so its polls would run outside a transaction. With the JPA
   transaction manager's default (synchronization always), `NOT_SUPPORTED` still opens a
   synchronization scope; the first non-transactional repository call binds a shared
   EntityManager to it for the whole method.
2. `0a923c8b` (#727): the supersession check `findNewerAttemptByEnrollmentId` is a `default`
   repository method over a declared query. Spring Data applies no transaction to either, so the
   call used, and bound, that scope's EntityManager on every poll.
3. Hibernate `DELAYED_ACQUISITION_AND_HOLD`, the connection handling Spring's
   `HibernateJpaVendorAdapter` sets: once the session acquires a connection it keeps it until the
   session closes. Short polls therefore did not mean short connection use: the bound session held
   one connection for the whole wait (framework default, no Ezkey commit).
4. Open-in-view, Spring Boot's default: one EntityManager per request. `58badec7` (#1206) turned
   the Admin API's off and re-registered it with only the QR-delivery send excluded; waits and
   floors stayed under it, and the Integration API kept Boot's default. Any read before the wait
   (an access check, a username lookup) kept its connection until the response.
5. The #1586 floors, `b3732deb` (R4) and `ac088860` (R10): the pause runs in the controller,
   outside any transaction, as intended, but under open-in-view the request's session still held
   the connection the login work had acquired, for 250 ms per request.
6. `c3b9b8e0` (2025-09-29): a class-level `@Transactional` on `AdminAuthService` wrapped the
   whole login, wait included. `NOT_SUPPORTED` suspended that transaction, but a suspended
   transaction keeps its connection. `5259b2ed` (#1586 A) then put the decoy wait, a pure timer,
   inside it: twelve anonymous decoy logins held the ten-connection pool for about 120 s (security
   review: High 7.5, #1603).
7. Nested transactions on the anonymous login: since `94bf2da6` (2025-10-12) the real account's
   pending attempt is written by `createAuthAttempt` (`REQUIRES_NEW`) inside the login
   transaction, and since `5259b2ed` (#1586 A) the decoy's refusal audit (`AuditLogService`,
   `REQUIRES_NEW`) runs from a listener inside it too. Each login held one connection while it
   asked for a second: ten simultaneous logins took the ten connections, every one waited for a
   second until Hikari's 30 s connection timeout, then answered 500 and lost the refusal audit
   (security review N3, #1603). `AdminLoginBurstPostgresTest` at `fffe0e96`: 26 of 30 two-call
   logins answered 500 with no audit row, 13 of 30 blocking logins answered 500; after the fix,
   none, and one audit row per login.

**Guard rule:** no sleep or wait inside a transaction, a synchronization scope or an open-in-view
request. Database work around a wait goes in short transactions (`TransactionTemplate` or a
`@Transactional` method) that return before the pause; a route that waits or pads is excluded from
open-in-view (`AdminOpenInViewConfig.WAITING_PATTERNS`, `IntegrationOpenInViewConfig`). The spy
`Sleeper` (`AdminWaitSleepsOutsideTransactionPostgresTest`, `IntegrationWaitConnectionPoolTest`)
fails on any pause taken with a transaction, a synchronization or a bound resource; a new wait path
that sleeps joins one of them.

On an anonymous path, no `REQUIRES_NEW` (or any second connection) is acquired while an outer
transaction holds one, except the keyset freshness check (#1551), which may wait up to 2 s for
a second connection and then falls back to the cached keyset (bounded: no 500, no lost audit;
follow-up pending). A burst of anonymous requests would otherwise take the whole pool and wait
on itself. Writes that need their own transaction (audit, a new attempt) run after the outer
one commits, never inside it. `AnonymousAdminAuthTransactionGuardTest` reads
`@Transactional` only: it fails when an anonymous entry point or its class is annotated while it
reaches a `REQUIRES_NEW` bean, and a call nested inside `inTransaction` or a `TransactionTemplate`
is invisible to it. That nesting is the barrier of `AdminLoginBurstPostgresTest`: a multiple of the
pool through a barrier, on login and `passwordless-wait`, with a recorder
that fails on any request for a second connection (#1603 N3).

Auth API `POST /api/v1/auth-attempts/respond` (#1620): the request transaction decides and
commits. The bad-signature audit (`AuditLogService.log`, its own `REQUIRES_NEW`) and a
wrong-challenge `markAsInvalid` (`REQUIRES_NEW`) run after that commit, so neither asks for a
connection while the request transaction holds one. A bad signature still leaves the attempt
`READ` and writes `AUTH_ATTEMPT_RESPOND_SIGNATURE_REJECTED`. A wrong challenge still commits
`INVALID` before the signed `FAILED` body, including when signing then fails. Open-in-view stays
on for the Auth API. Proof: `AuthAttemptRespondBurstPostgresTest` (30 responds, three times the
pool of 10, through a barrier; the recorder fails if a thread asks for a second connection, which
is what putting a `REQUIRES_NEW` back inside the request transaction does).
`AuthApiAllowlistGuardTest` compares the Auth API permit-all list with the controllers and the
OpenAPI spec: a mapped route the mobile app uses that is not allowlisted fails, an allowlisted
route that no longer exists fails, and any other route, including `/error`, is 403.

## Session and cookies

- **2026-10-14:** Stateless APIs — no servlet session cookie emitted, 401 included
  ([#816](https://github.com/mgagp/ezkey/issues/816)). Reason: `ExceptionTranslationFilter`'s
  `HttpSessionRequestCache` was creating `EZKEY_*_API_SESSION` cookies on anonymous 401s with
  only `HttpOnly` (no `Secure` / `SameSite`). Auth uses Bearer, API key, or Mode B
  `EZKEY_ADMIN_SESSION`; servlet sessions are unused. Fix: `SessionCreationPolicy.STATELESS` +
  `NullRequestCache` on Admin/Integration/Auth/Crypto APIs, plus defense-in-depth
  `Secure`/`SameSite=Strict` on servlet cookie properties when a session is ever created.
- **2026-11-03:** Deferred-onboarding activation codes (`ezkey_activation_…`) are invite
  material, never an Admin API session
  ([#1122](https://github.com/mgagp/ezkey/issues/1122)). Reason: codes were stored with the
  default `SESSION` purpose and a pending admin has no enrollment, so the code authenticated as a
  full session (no `/activate`, device bind, MFA or Mode C) and its expiry slid like a session.
  Fix, fail closed at three layers: codes persist as purpose `ACTIVATION` (absolute TTL, consumed
  only by `POST /api/v1/admin/auth/activate`); session validation accepts only `SESSION` and
  `EVALUATOR_TEMP`, rejects any token of a `PENDING_ACTIVATION` admin, and requires a
  `VERIFIED` enrollment for `SESSION`; the bearer filter refuses the `ezkey_activation_` prefix
  from header or cookie. `AdminToken` has no default purpose: every mint states one, a null
  purpose fails fast. A successful `/activate` revokes every other outstanding activation code of
  that admin. Flyway V26 converts unused active legacy codes to `ACTIVATION` and revokes codes
  already presented as a bearer; its header documents the manual rollback and an
  `ezkey_audit_log` query to review what each revoked code was used for.
- **2026-11-13 (#1123):** An `EVALUATOR_TEMP` session cannot call administrator credential
  sub-resources. Reason: the Mode C deny-list matched onboarding and QR only, so
  `POST /api/v1/admins/{id}/recovery-codes/regenerate` and `…/issue-initial` stayed open. In a
  multi-admin tenant a temporary session could replace a peer's unused recovery codes with a
  plaintext set and then take over that peer through `/auth/recover`. A decimal-only match on the
  raw URI also failed open: Spring binds `@PathVariable Integer` with `NumberUtils.parseNumber`,
  which accepts hex (`0x63`) and a leading `+`. Fix, fail closed: an id segment is allowed only
  when it is the canonical decimal form of the caller's own id (no sign, no hex, no leading
  zeros, no trailing slash). That caller may open only their own profile and onboarding
  (including QR). Every other suffix is denied, including activation-code reissue and
  deactivate/activate, and any non-canonical spelling is denied even for profile and onboarding.
  The same five mutations are refused again in `AdminProvisioningService`. The rest of the
  console stays a deny-list so the evaluator can still navigate. Enrollment QR delivery is denied
  for any id spelling. Encryption keys, enrollment reset, recover, and passwordless session mint
  were already denied.
- **2026-11-18 (#1365, #1368):** Anonymous evaluator self-registration and the temporary
  evaluator console are retired. One onboarding path remains, the adopter's: a Global Admin
  creates the tenant and the Tenant Admin and hands over an activation code. Reason:
  self-registration handed a Tenant Admin identity to anyone on the internet, so any defect that
  needs an authenticated Tenant Admin became reachable anonymously (#1122), and the temporary
  console was a session without MFA authorized by a deny-list (#1123). Removed:
  `POST /api/v1/public/evaluator-signup`, `POST /api/v1/admin/auth/evaluator-temp`, the
  `EVALUATOR_TEMP` purpose, the `ezkey.evaluator.self-registration.*` settings and the
  self-registered-tenant marker. Session validation now accepts `SESSION` only, always with a
  `VERIFIED` enrollment: between `/activate` and the device bind, no token authenticates. Every
  unauthenticated `/api/v1/public/` route is `GET` only (pinned by
  `PublicSurfaceNoSelfServiceTest`). Flyway V31 deletes `EVALUATOR_TEMP` rows and drops the
  marker; it stops with an error while an active tenant still carries it, so the open-relay
  guard on QR delivery is never lifted silently. The two entries above stay as the record of
  that period.

## Traceability

- Internal analysis & decision compass:
  [`../product-docs/global/integrity-assurance-honest-line.md`](../product-docs/global/integrity-assurance-honest-line.md)
- Integrity strategy vision: `product-docs/global/vision/V-2026-0004-integrity-validation-strategy.md`
- Export SPI vision (Phase 2): `product-docs/global/vision/V-2026-06-28-audit-archive-export-spi.md`
- Export SPI backlog idea: `product-docs/global/backlog/ideas/I-2026-06-28-audit-archive-export-spi.md`
- Audit write fail-open / delivery honesty:
  [`../product-docs/global/backlog/ideas/I-2026-07-18-audit-log-fail-open-exception-swallow.md`](../product-docs/global/backlog/ideas/I-2026-07-18-audit-log-fail-open-exception-swallow.md)
- Runtime alert reference: [`ALERTS.md`](ALERTS.md)
- Product identity: [`PROJECT_POSITIONING.md`](PROJECT_POSITIONING.md)

## Code scanning policy

CodeQL runs on PRs and on `main`, analyzing only the languages whose files changed; the weekly
schedule, `workflow_dispatch` and any change to the CodeQL setup analyze every language (advanced setup:
[`.github/workflows/codeql.yml`](../.github/workflows/codeql.yml), config
[`.github/codeql/codeql-config.yml`](../.github/codeql/codeql-config.yml) with
`queries: security-extended`). Open alerts follow the cadence and SLAs below.

### Triage cadence

- **Weekly** triage at **Monday 10:15 ET**: **Fred proposes, Christophe decides and
  executes**. (**2026-10-19:** moved from 09:17 ET so the pass does not collide with
  Dependabot curated at 09:14 ET — see
  [`../product-docs/global/hygiene/README.md`](../product-docs/global/hygiene/README.md)
  § *Cadence & automation*.)
- **Same Monday slot — remediation budget:** remediate **up to 3 real alerts per week**
  (severity first, then nearest SLA deadline); **one fix PR per alert** via cloud agent.
  Security/crypto fixes need **Christophe's** review; behavior changes need **Marc's** go;
  **no deploy**. (**2026-10-19**, Marc — triage without a bounded fix budget leaves the open
  stock growing.)
- **Weekday light:** check for **new high/critical** alerts without waiting for Monday
  (same immediate-trigger table below).
- Fred (hygiene bot) runs the weekly pass and proposes dispositions; Christophe
  (security bot) decides and executes dismissals with the read-write code-scanning
  token. Each dismissal carries a GitHub reason (false positive, used in tests,
  won't fix), a one-line technical justification, and a triage reference (campaign
  note under
  [`../product-docs/global/hygiene/code-scanning/`](../product-docs/global/hygiene/code-scanning/)).
- **High-impact** = critical or high alert on **deployed, exposed** code (see
  immediate-trigger table). Dismissing a high-impact alert requires **Marc's
  explicit go**. For all other alerts, Fred proposes and Christophe decides and
  executes alone (one-line reason; no Marc gate).

**Immediate triggers** (do not wait for the weekly pass):

| Trigger | Action |
|---|---|
| New **critical/high** on **deployed, exposed** code (`admin-api`, `auth-api`, `integration-api`, `admin-ui`, `crypto-api`, `demo-login`, Caddy) | Triage within **24 h**; alert Marc; fix or mitigate within **14 days** |
| Dependency CVE in **CISA KEV** on deployed code | **3 days** |
| Abnormal jump in alert count (e.g. suite change as in [#805](https://github.com/mgagp/ezkey/pull/805)/[#809](https://github.com/mgagp/ezkey/pull/809)) or upcoming **ezkey.online** upgrade | Triage **before deploy** |

### Remediation SLAs

| Class | SLA |
|---|---|
| Critical/high on **non-deployed** code (CLI, PAM) | **30 days**, or mark experimental only if paired with a dated hardening issue (CLI [#802](https://github.com/mgagp/ezkey/issues/802); PAM [#818](https://github.com/mgagp/ezkey/issues/818), target 2026-11-13) |
| Medium | **60 days** ([OpenSSF `vulnerabilities_fixed_60_days`](https://www.bestpractices.dev/en/criteria/0#vulnerabilities_fixed_60_days)) |
| Low | **180 days** |
| Dev / build tooling | **30 / 60 / 180 days** (critical or high / medium / low). Wait for the parent release. No override, except a CI job that holds secrets and processes untrusted input. At the deadline, `tolerable_risk` dated at most **90 days**. If the only fix is a major, `tolerable_risk` immediately, still dated |
| False positive / won't-fix | Motivated dismissal at the **next triage** |

### Dependency alerts

Dependabot alerts are triaged by what ships. The inventory of open and dismissed groups,
deadlines and upstream triggers is
[`vulnerability-register.yaml`](../product-docs/global/hygiene/vulnerability-register.yaml).
Before dismissing or accepting a third-party vulnerability, check upstream, because the
fix may already be on its way: see
[`hygiene/dependabot/README.md`](../product-docs/global/hygiene/dependabot/README.md)
§ *Check upstream before dismissing a vulnerability*. A dismissal is blocked when that
group's trigger is already realized. Transitive overrides, the dev-tooling row above, and
the dismissal line follow § *Transitive dependency overrides*. Weekday recheck:
[`.github/workflows/vuln-recheck.yml`](../.github/workflows/vuln-recheck.yml).

### Transitive dependency overrides

**Principle (2026-11-13, Marc).** Rely on the upstream fix process and on a normal Dependabot
parent bump. An override (`package.json` `overrides`, a parent `dependencyManagement` pin
ahead of an imported BOM, or the same shape in another manifest) is a dated, temporary
exception. It is never a permanent habit: a standing override becomes maintenance debt and
drifts from upstream.

**D** is first detection on `main` (same clock as rule 1 in this policy). Deployed,
exposed code is the set in the immediate-trigger table (`admin-api`, `auth-api`,
`integration-api`, `admin-ui`, `crypto-api`, `demo-login`, Caddy).

#### Decision matrix

| Situation | Action | Override |
|---|---|---|
| Parent range already allows the fixed version | Refresh the lockfile or bump the parent | Never |
| Deployed, advisory on the **CISA KEV** list | Override or mitigate now. Deadline **3 days** | Immediate |
| Deployed critical or high, parent blocks the fix | Wait **7 days** for upstream, then meet the **14 day** SLA | Patch or minor, from **D+7** |
| Deployed medium, parent blocks the fix | Wait **30 days**, then meet the **60 day** SLA | Patch or minor, from **D+30** |
| Deployed low, parent blocks the fix | Wait **90 days**, then meet the **180 day** SLA | Patch or minor, from **D+90** |
| Shipped, and the vulnerable path is shown to be unreachable | Dismiss `not_used`, plus an [osv-scanner](https://google.github.io/osv-scanner/configuration/) exception with `effectiveUntil` | No |
| Dev or build tooling | Wait for the parent release until the dev-tooling SLA (**30 / 60 / 180 days**) | No, except a CI job that holds secrets and processes untrusted input. At the deadline, `tolerable_risk` for at most **90 days**. If the only fix is a major, `tolerable_risk` immediately, still dated |

Medium and low findings on non-deployed product code (CLI, PAM) keep the **60 day** and
**180 day** SLAs. No separate override window was set for them.

Critical or high on non-deployed code (CLI, PAM) waits **21 days**. A patch or minor override
is allowed from **D+21** when the path is reachable. Deadline **30 days**. An unreachable path
uses the `not_used` row.

#### Timeline

| Class | Upstream wait | Override allowed | Deadline |
|---|---|---|---|
| KEV, deployed | 0 | Immediate | 3 days |
| Critical or high, deployed and exposed | 7 days | From D+7 | 14 days |
| Medium, deployed | 30 days | From D+30 | 60 days |
| Low, deployed | 90 days | From D+90 | 180 days |
| Critical or high, non-deployed (CLI, PAM) | 21 days | From D+21, when the path is reachable | 30 days |
| Dev / build tooling | Until the deadline | No, except a CI job that holds secrets and processes untrusted input | 30 / 60 / 180 days |

#### Override guardrails

- Patch or minor only. A major is held for Marc ([merge lanes](../product-docs/global/hygiene/dependabot/README.md#merge-lanes)). Dev tooling
  whose only fix is a major takes dated `tolerable_risk`, as in the matrix.
- Every live override is one row under **Active overrides** in
  [`../product-docs/global/hygiene/dependabot/README.md`](../product-docs/global/hygiene/dependabot/README.md).
  Columns: GHSA, manifest, blocking parent, removal condition, expiry (at most **90 days**),
  owner.
- At most **5** overrides per manifest and **10** in the repo. Above either cap, Marc decides.
  Pins that are not security pins (ahead of Boot, or a compatibility pin) sit **outside the cap**.
- **2026-11-13 (Marc):** #1348 removed the 6 obsolete Admin UI overrides. That manifest has
  **0** active overrides. SEC-019 (logback, Jackson 3, Jackson 2) was removed on 2026-11-13
  (#1349): Boot 4.1.2 covers the original CVEs, and no active GHSA or OSV advisory applies to
  the Boot-managed versions. `caffeine.version` was dropped on 2026-11-30: Spring Boot 4.2.0 manages 3.3.1, so the compatibility pin was redundant.
- A CI warning when a row has no expiry, is past expiry, or crosses a cap is a follow-up.
  This change does not add that check.
- The repo has no osv-scanner config yet. The `not_used` row is the rule for the exception
  file when that config is added. Adding the scanner is a follow-up.

#### Dismissal reason

Validated by Security review 2026-12-10. One line:

```text
<Reason>: <fact path:line>; <why not exploitable or not shipped>; proof <sha256 sourcemap/bundle | commit | n/a>; revisit <YYYY-MM-DD>[ or <machine-observable condition>]; ref <triage YYYY-MM-DD / #NNN>
```

`Reason` is the GitHub dismissal (`not_used`, `tolerable_risk`, false positive, won't fix).
The fact is a path and line a reviewer can open. The `revisit` date is always present and
is the deadline. A condition, when one is added, is machine-observable (for example:
node-gyp publishes a version accepting tar>=8). For `not_used`, `proof` is the sha256 of
the release bundle or sourcemap plus the commit. When the comment would pass GitHub's
280-character limit, the condition moves to the register and the date stays in the comment.
The ref is the campaign-note date or the issue number. `scripts/vuln-recheck.py` treats a
dismissal as dated only when the comment matches `revisit YYYY-MM-DD`.

**Sources:** [OWASP Top 10 2025 A03](https://owasp.org/Top10/2025/A03_2025-Software_Supply_Chain_Failures/)
(software supply chain failures);
[OpenSSF Concise Guide for Developing More Secure Software](https://best.openssf.org/Concise-Guide-for-Developing-More-Secure-Software);
[About Dependabot security updates](https://docs.github.com/en/code-security/dependabot/dependabot-security-updates/about-dependabot-security-updates);
[osv-scanner configuration](https://google.github.io/osv-scanner/configuration/);
[Backstage `SECURITY.md`](https://github.com/backstage/backstage/blob/master/SECURITY.md).

### PAM / experimental components

Non-deployed lab surfaces (personal-host PAM, Python CLI) stay out of the operable-release path.
Experimental marking alone is not enough for critical/high alerts: pair with a **dated hardening
issue** (table above). Decision records for those components land in this subsection only.

- **2026-10-14:** PAM debug file logs leave `/tmp` — directory via `open(O_DIRECTORY|O_NOFOLLOW)`, files via `openat(…, O_WRONLY|O_CREAT|O_APPEND|O_NOFOLLOW|O_CLOEXEC|O_NONBLOCK, 0600)` then `fstat` (regular, uid 0, `nlink==1`) + `fchmod 0600`, under root-owned `/var/log/ezkey-pam/` (mode `0700`), gated by conf/PAM `debug` (sample default `false`; Docker lab entrypoint may set `true`). Log lines neutralize CR/LF/controls before syslog/file. Closes CodeQL **123** / **124** ([#818](https://github.com/mgagp/ezkey/issues/818); idea `I-2026-10-13-pam-tmp-log-hardening`). Reason: `fopen("/tmp/…","a")` in a root-loaded PAM `.so` is a classic symlink / TOCTOU race on multi-user hosts.
- **2026-10-14:** CodeQL `paths-ignore: ezkey-pam/test/**` — test harness only, not shipped; product path is `ezkey-pam/src/` ([#818](https://github.com/mgagp/ezkey/issues/818)).
- **2026-10-22, updated 2026-11-09 (#992, residual risk #1311):** A per-integration pending-attempt policy now exists (default **REPLACE**). **REFUSE** returns HTTP 409 `auth-attempt-pending-exists` with `Retry-After`. A global cooldown suspends creates after 3 device-signed outcomes in 10 minutes (5 minutes, HTTP 409 `auth-attempt-creation-cooldown`). The counted set is `REJECTED` and `INVALID` (wrong challenge digits) on every integration. `EXPIRED` is not counted: supersession, cancel, and timeout must not let an unauthenticated caller, such as `ssh user@host` with PAM, suspend the user. Supersession and cancel write `EXPIRED` only from `PENDING` or `READ`, so those attempts do not arm the cooldown and do not raise the enrollment alert, whatever status they carry. A device `REJECTED` or a challenge-mismatch `INVALID` raises the same deduplicated operator alert. The per-API-key create bucket remains the only **429**. Residual risk, stated honestly: the challenge code prevents reflex approval; it does not bound prompt volume. Under **REPLACE**, prompt volume is bounded only by rate limits (the per-API-key create bucket). Under **REFUSE**, one live attempt at a time also limits how many requests are waiting. A per-enrollment create rate was **not** delivered. Under **REFUSE** the attacker's attempt blocks the legitimate user for the attempt's whole TTL. The connector still does not parse the problem type (lot 3b, after this platform change). Connector-side mitigation remains: `ezkey-pam` requests the two-digit challenge code by default (`challenge_requested=true`, [#995](https://github.com/mgagp/ezkey/issues/995)). The code is shown when the enrollment requires it (`authAttemptChallengeRequired`, enforced server-side regardless of the connector) **or** the request asks for it; connector `false` only means "not requested by the connector". Because the code appears on the requester's terminal, a victim cannot approve an attacker's login by reflex; this does not resist real-time phishing relay. The pre-create `ok` prompt is an anti-accident filter for honest batch clients, **not a defense**. Experimental module, never released.
- **2026-11-09 (#1311):** The system integration (administrator sign-in) is fixed to **REPLACE**. Its cooldown uses the same device-signed set as every other integration (`REJECTED` and `INVALID` only). Admin login is passwordless (`AdminAuthService`): no password step precedes the MFA attempt. Until #1586, a login by username allowed admin-name enumeration (generic 401 when the name was unknown, 200 with a pending attempt when it existed); see the 2026-11-30 entry for the decoy that replaced it. A prompt flood on admin login remains a residual risk that predates #1311. It is bounded only by the per-IP limit in `AdminRateLimitFilter` (15 per minute, and a 30 minute block after 10 failures). Multiple IPs can bypass that limit, and there is no per-account limit. A cooldown block, once armed by signed outcomes, clears itself after 5 minutes without another administrator's action.
- **2026-11-30 (#1586 A, campaign 02 SEC-006):** An admin login refused before MFA (unknown name, inactive or pending-activation admin, deactivated tenant, no bound device) gets a **decoy** that follows the real path: same 200 pending body built by the same code, a challenge code from the real generator, an `authAttemptId` reserved from the auth-attempt sequence (no row written), the real TTL, and a waiter secret that seals expiry and challenge under an HMAC key. `passwordless-wait` on a decoy waits until expiry and ends like an unanswered real attempt (`400 auth-expired`); cancel behaves like a real cancel; a wrong secret, id or code gets the same immediate 401 as for a real attempt. The audit records `login_refused_before_mfa` (FAILURE) with the internal reason. **Residual oracles:** the HMAC key lives in one process, so a decoy issued by one replica answers 401 on another and a restart invalidates outstanding decoys (a real attempt survives both; closed by R8 below when the key is shared); the decoy followed only the client's challenge flag, not a stored per-admin challenge policy, so an admin whose policy forced a challenge differed when the client did not ask for one (closed by #1648: every sign-in, real or decoy, carries a code); a cancelled decoy is remembered in memory only, until it expires; a real attempt reaches the device and a decoy does not, which the account owner can notice. The per-IP limit above still bounds probing. Severity of the original finding: Medium, CVSS 5.3 (`AV:N/AC:L/PR:N/UI:N/S:U/C:L/I:N/A:N`).
- **2026-11-30 (#1586 R1–R3, security review of the decoy):** Three more oracles closed. A wrong, missing or unexpected challenge code on a decoy gets the body a real attempt gets (`401`, `Invalid challenge code - authentication failed`), no longer the unknown-attempt one (R1). A second cancel of a real attempt answers `204` like a decoy instead of `500`: `AuthAttemptService.cancel` no longer marks the caller's transaction rollback-only when the attempt is already final (R2). A new login for the same username supersedes the live decoy, as REPLACE supersedes a real attempt: the waiting client gets `400 auth-expired` at its next poll (R3). **Residual:** the decoy keeps the usernames with a live decoy (as an HMAC) in process memory only, up to 10,000 names; past that, a new name is not superseded. — Coordination
- **2026-12-07 (#1652, ADR-0021 phase 5):** The pending-attempt policy (`REPLACE` / `REFUSE`) and supersession are removed: the 2026-10-22 (#992) and 2026-11-09 (#1311) entries above describe the former model, and the R3 entry's "a new login supersedes the live decoy" is replaced by decoys that coexist up to the same cap, with the same `409` body, `Retry-After` and response floor as a real account. The device-signed creation cooldown is unchanged.
- **2026-11-30 (#1586 R4, first-response timing):** The campaign 02 re-measure found the first `POST /login` response faster on the decoy (median 8 ms) than on a real pending login (19 ms: the real path creates an auth attempt). Equal work would mean writing rows for unknown names, so both paths wait out a common floor instead: `AdminLoginResponseFloor` holds every login response until `ezkey.security.admin.login-response-floor-ms` (default 250 ms) has elapsed since the controller received it, on success and on error, outside any transaction (no database connection held; in fact open-in-view still held one until #1603, see the 2026-11-30 #1603 entry). In-process measurement (Testcontainers PostgreSQL, interleaved, after warm-up): without the floor, median 7.9 ms real and 1.6 ms decoy; with it, 250.1 ms on both. **Cancel (R10):** QA measured `passwordless-cancel` at 5.0 ms real and 2.8 ms decoy (a real cancel reads and writes the attempt, a decoy cancel only checks the HMAC); cancel now waits out the same floor, on success and on error. In process, N=60 interleaved: without the floor, median 3.76 ms real and 1.04 ms decoy; with it, 250.23 ms real and 250.13 ms decoy (p90 250.83 and 250.72). **Full wait (R9):** QA measured a full `passwordless-wait` at 120.26 to 121.20 s on a real attempt and 120.02 to 120.04 s on a decoy: the real loop queried the attempt before each fixed pause, so the query time added up over about 60 polls. Both loops now pace their polls on ticks fixed from the start of the wait (`WaitPacing`), and the last pause ends at the first millisecond past expiry, so both end at expiry whatever the query costs (fake-clock test: 25 ms per query, both within 50 ms of expiry; before, the real wait ended 1550 ms late). This pacing is in `AuthAttemptWaitService`, so the Integration API and Admin API auth-attempt waits get it too. **Residual:** a request whose work exceeds the floor is not padded, so under load the real path's tail can still show; the pause adds scheduler jitter to both paths; the immediate answers of `passwordless-wait` (unknown id, wrong secret) do the same lookup on both paths and are not floored. These are in-process measurements; the stack re-measure (N≥10 full waits on each side, cancel and first response) belongs to the next QA pass. — Coordination
- **2026-11-30 (#1586 R8, decoy key shared across replicas):** QA on the HA stack found `TenantDeactivationSecurityTest.test04` getting `401` in 0.11 s instead of `400 auth-expired`: login and wait reached two admin-api replicas, and the decoy key was per process. The key is now shared, with no session affinity: `AdminLoginDecoyKey` derives it with HKDF-SHA256 and the label `ezkey-admin-login-decoy/v1` from `EZKEY_ADMIN_LOGIN_DECOY_KEY` (`ezkey.security.admin.login-decoy-key`, Base64 of at least 32 bytes, the same on every replica) or, when that is blank, from the audit HMAC key that the replicas already share through the secrets volume (`AuditHmacService.deriveKey`; the audit key itself never leaves that service). Neither the key nor its source is logged. Fail-open: without either source the key stays per process and startup logs a `WARN`; login keeps working. A configured value that does not decode to 32 bytes stops startup. `docker-compose.ha.yml` passes the variable to both admin replicas ([`docker/README-HA.md`](../docker/README-HA.md)). A shared key also lets a decoy survive a restart. **Residual:** the cancel and supersede memory of a decoy (R3) stays in the replica that saw the cancel or the new login; a wait reaching another replica runs to the decoy's expiry, where a real attempt ends at its next poll. **Coupling with the audit key:** when `EZKEY_ADMIN_LOGIN_DECOY_KEY` is blank, the decoy key follows `audit-hmac.key`. Replacing that file (rotation after a suspected compromise, a recreated secrets volume), or setting, changing or clearing the variable, changes the decoy key: decoys issued before the change (at most one auth-attempt TTL old) answer `401` instead of waiting, a one-off oracle, and replicas restarted at different times disagree until all run the same key. Change the key on every admin-api replica together. A compromised audit key also exposes a decoy key derived from it (whoever holds it can tell a decoy waiter secret from a real one), so rotating the audit key after a compromise rotates the decoy key with it, as intended; a configured variable keeps the two independent. — Coordination
- **2026-11-30 (#1603, waits held database connections):** Security review rated High 7.5 that twelve anonymous decoy logins followed by `passwordless-wait` kept the Admin API's ten-connection pool busy for about 120 s; engineering review confirmed three causes on PostgreSQL: the class-level `@Transactional` on `AdminAuthService`, `NOT_SUPPORTED` on `AuthAttemptWaitService` (a synchronization scope whose bound session holds its connection), and open-in-view on the routes that wait or pad. Now every poll is its own short read-only transaction and every pause runs outside any transaction; admin login work runs in a short transaction before the wait and session issuance in a new one where the C07 `PESSIMISTIC_WRITE` revalidation runs, lock order unchanged; login, `passwordless-wait`, `passwordless-cancel` and `/auth-attempts/*/wait` leave open-in-view on the Admin API, and the Integration API's `/wait` leaves it too. A wait cap independent of the database (`ezkey.security.admin.max-concurrent-waits`, default 100; `...-per-ip`, default 10) bounds the request threads waits can take, with the same refusal for a decoy and a real account. Proven red on `8878112a` and green after by a Hikari pool test, a spy `Sleeper` test and open-in-view pool tests; detail, the full path table and the guard rule in § *Waits and database connections*. — Coordination

**Rules (Christophe):**

1. The clock starts at **first detection on `main`**.
2. For the **existing stock**, the clock starts at the **2026-10-14 baseline**
   (`115dde38`) — e.g. the 22 log-injection alerts of
   [#801](https://github.com/mgagp/ezkey/issues/801) are due ~**2026-12-13**.
3. An alert that becomes `fixed` **without a real fix** (suite/config change)
   **keeps its original clock**; weekly triage compares `fixed` alerts against
   the diff.

The **24 h** and **14 d** windows are Ezkey's adaptation of CISA guidance for
this lab posture — **not** a claimed industry norm.

**Sources:** [OpenSSF Best Practices](https://www.bestpractices.dev/en/criteria/0)
([silver](https://www.bestpractices.dev/en/criteria/1));
[CISA BOD 26-04](https://www.cisa.gov/news-events/directives/bod-26-04-prioritizing-security-updates-based-risk)
(supersedes BOD 19-02 and 22-01; timelines 3D/3DF/14D/60D/fix-on-upgrade — see
[SSVC / CISA response](https://certcc.github.io/SSVC/howto/cisa_response/));
FedRAMP POA&M conventional windows (30/90/180) via
[FedRAMP Rev5 legacy docs](https://www.fedramp.gov/rev5/) (POA&M template listed
there; direct XLSX URL 404 as of 2026-10-14);
[PCI DSS](https://www.pcisecuritystandards.org/standards/pci-dss/) 4.0.1 req 6.3.3;
[NIST SSDF SP 800-218](https://csrc.nist.gov/pubs/sp/800/218/final) RV.1 / RV.2.

- **2026-10-14:** weekly triage cadence and remediation SLAs adopted as above
  ([#815](https://github.com/mgagp/ezkey/issues/815)). Reason: replace the interim
  critical-7 / high-30 / medium-90 shorthand with exposure-aware SLAs aligned to
  CISA BOD 26-04 / SSVC risk factors while keeping lab-proportionate windows.
- **2026-11-13 (Marc):** transitive fixes default to upstream and to a Dependabot parent bump.
  An override is a dated exception (patch or minor, expiry at most 90 days) listed under
  **Active overrides** in the Dependabot hygiene README. Matrix and timeline:
  § *Transitive dependency overrides*. #1348 removed the 6 obsolete Admin UI overrides
  (0 active overrides on that manifest). SEC-019 (logback, Jackson 3, Jackson 2) was removed
  on 2026-11-13 (#1349): Boot 4.1.2 covers the original CVEs, and no active GHSA or OSV
  advisory applies to the Boot-managed versions. Caffeine stays, outside the cap.
- **2026-11-13, proposed, not adopted:** extend Monday 10:15 from CodeQL to Scorecard SARIF
  and Dependabot alerts, one grouped issue per rule (one Scorecard check, or one GHSA).
  Monday 10:15 stays CodeQL, one fix PR per alert.
- **2026-12-10 (owner):** Scorecard code-scanning alert 218 (the Vulnerabilities check) may
  be proposed for a `won't fix` dismissal only when every GHSA that check cites meets both
  conditions. (a) Each Dependabot alert for that GHSA is fixed, or dismissed with a
  template-compliant `revisit` date, or open with a deadline recorded in
  [`vulnerability-register.yaml`](../product-docs/global/hygiene/vulnerability-register.yaml)
  that has not passed. An `auto_dismissed` alert does not satisfy (a). (b) No cited GHSA
  touches a shipped artifact. That is proven by the release sourcemap or bundle, the
  production image, or the backend Maven artifact. The GitHub `scope` label is not that
  proof. The dismissal comment cites the GHSA count and the Scorecard SHA. Any new GHSA,
  or any GHSA that touches a shipped artifact, reopens the question. The closure itself
  always needs the owner's go. `scripts/vuln-recheck.py` prints `BLOCKING GHSA: n / total`;
  a positive count is informational and the job fails only when another finding exists.
  Reason: a won't-fix on the rollup would hide a GHSA that is still open without a recorded
  deadline, dismissed without a revisit date, only auto-dismissed, or present in a shipped
  artifact. Ref: #1770.
- **2026-10-14 13:16 ET (Marc):** high-impact dismissals require Marc's explicit go;
  high-impact = critical/high on deployed exposed code. All other alerts: Fred
  proposes, Christophe decides and executes alone with a one-line reason
  ([#815](https://github.com/mgagp/ezkey/issues/815)).
- **2026-10-14:** pin advanced CodeQL to `security-extended` (not the default suite) so log-injection / sensitive-log and related queries keep running after the #805 default→advanced switch — those alerts had been marked fixed without code fixes when the advanced workflow briefly used the default suite ([#809](https://github.com/mgagp/ezkey/pull/809)).
- Every security review of a PR includes the code-scanning alerts raised on that PR; a PR does not merge with a new unresolved high/critical alert.
- Test-only code (`ezkey-tests/**`) is excluded via the CodeQL config, not by mass dismissal. A local model pack under `.github/codeql/extensions/ezkey-java-models/` declares `org.ezkey.util.LogSanitizer#sanitizeForLog` (and its demo-device mirror) as a `log-injection` barrier and `AuthApiUrlValidator#validate(String,Set)` ReturnValue as a `request-forgery` barrier (not `validate(String)`); advanced setup loads it explicitly via `CODEQL_ACTION_EXTRA_OPTIONS` on the java-kotlin analyze step (`--additional-packs` + `--extension-packs=ezkey/java-models`) — not via default-setup auto-detection. Proven on PR #805 (Actions run [`38488035924`](https://github.com/mgagp/ezkey/actions/runs/38488035924) java-kotlin analyze: `run-queries` CLI includes `--extension-packs=ezkey/java-models`). Five language analyses uploaded on `main` at merge commit `f26cbe55` (#805); query suite restored to `security-extended` in [#809](https://github.com/mgagp/ezkey/pull/809).
- **2026-10-14:** code-scanning alert #9 (`java/ssrf` at demo-device `AuthApiService`) is a false positive after Lot A allowlist — input reaches `WebClient.baseUrl` only via `AuthApiUrlValidator.validate(String,Set)`; modeled as a `request-forgery` barrier so CodeQL recognizes the sanitizer (defense in depth: `EnrollmentAuthApiUrlResolver.resolveForStoredEnrollment` also revalidates persisted URLs) ([#810](https://github.com/mgagp/ezkey/pull/810)). With [#809](https://github.com/mgagp/ezkey/pull/809) `security-extended` on `main`, confirm alert closure; dismiss only after Marc's go if still open.
- **2026-10-14:** code-scanning alert #16 (`java/sensitive-log` at `AdminOperationsRateLimitService.recordResetEnrollment`) — never log the raw recovery token; log `RecoveryAuditDetails.recoveryTokenFingerprint` (and wrap caller-supplied log values with `LogSanitizer`) ([#810](https://github.com/mgagp/ezkey/pull/810)). Confirm closure under `security-extended` after #809.
- Any caller-controlled value written to logs goes through `org.ezkey.util.LogSanitizer.sanitizeForLog`; secrets are never logged, at any level. Production call sites that still need wrapping are tracked in [#801](https://github.com/mgagp/ezkey/issues/801).
- **2026-10-26 (#801, [#1040](https://github.com/mgagp/ezkey/pull/1040)):** Auth API `GlobalExceptionHandler` routes caller-controlled log args through `LogSanitizer.sanitizeForLog`, which neutralizes CR/LF only (not U+0085, U+2028/2029, or ESC). Exception messages logged with stack traces (`LOG.error("Unexpected runtime error", ex)`, `"Unhandled exception"`) are not sanitized and are not flagged by CodeQL.
- **2026-11-24 ([#951](https://github.com/mgagp/ezkey/issues/951)):** `LogSanitizer.sanitizeForLog` (core and the demo-device mirror) now replaces every `Character.isISOControl` character (C0 including TAB and ESC, DEL, C1 including NEL U+0085) U+2028 / U+2029 and every `Character.FORMAT` character (bidi overrides and isolates, zero-width, BOM) with `_`, not just CR/LF; supersedes the "CR/LF only" note above. Reason: ESC/ANSI sequences, Unicode line separators and bidi overrides could still forge, recolour or visually reorder log lines (Christophe follow-up on #801). The experimental Jenkins lab plugin keeps its own CR/LF-only helper.
- **2026-12-08 ([#1722](https://github.com/mgagp/ezkey/issues/1722)):** Backend application log lines never carry a full client IP: pass it through `org.ezkey.util.LogIpTruncator.truncateForLog` (IPv4 /24, IPv6 /48; no switch, no pseudonymization). Reason: a full IP is personal data that application logs do not need, and the network of an abusive source stays visible. The audit log, the Caddy access log, rate-limit keys and stored or returned values keep the full address.
- In `credentials-output-mode=full` (default), first-start logs print the single-use bootstrap enrollment proof token, challenge and QR — by design (#750, maintainer 2026-10-09); token valid 24 h and only while CREATED; `recovery_primary` omits them (`docs/OPERATIONAL.md:547`).
- Triage campaign notes: [`../product-docs/global/hygiene/code-scanning/`](../product-docs/global/hygiene/code-scanning/). Prior triage plan approved by Marc 2026-10-13 19:40; cadence/SLA decision [#815](https://github.com/mgagp/ezkey/issues/815).
- CI/CD and repository-settings parity inventory (evaluator-facing): [`engineering/ci-cd-best-practices-plan.md`](engineering/ci-cd-best-practices-plan.md).

## Review note

Keep this document aligned with the current release line. **Supersede, do not silently inflate**, if
the threat model or target market changes (e.g. a move toward regulated/enterprise customers with a
dedicated security team). When the export SPI ships, move its rows from "aims to do" to "does."
