# Backlog idea — Browser proof at sign-in

## Metadata

- **ID:** `I-2026-12-25-browser-proof-lab`
- **Status:** `captured`
- **Priority:** `P3` (experimental)
- **GitHub issue:** `#2005`
- **Created at:** `2026-12-25`
- **Updated at:** `2026-12-31`
- **Last reviewed at:** `2026-12-31`
- **Captured by:** Marc
- **Component tags:** `core`, `auth-api`, `integration-api`, `demo-login`, `demo-device`, `admin-ui`, `admin-api`, `sdk`, `security`
- **Lane:** program. A new browser participant and a first-use trust decision cross application boundaries.

## Intent

Can an organization or individual that values [authentication data sovereignty](../../product-intent.md#scale-and-positioning-compass)
keep Ezkey's mobile approval and restrict a new web session to a paired browser profile?
Include the case where one person administers the instance and uses the account.
Marc wants to learn which part of that guarantee a small extension can deliver, what trust
the operator must supply and whether the resulting ceremony is worth maintaining in a
solo, AI-first project. A useful result could be a narrower claim or a reason to stop.

**Resume at the [Lab A design](../TB-2026-12-28-central-browser-proof.md).** This idea owns the lab's
intent and open questions. The [product intent](../../product-intent.md) and
[current QR guarantees](../../../../docs/QR_SIGN_IN.md#limits-and-evidence) describe Ezkey today.

## Problem and value

The code and QR select a particular attempt. A person looking at another site can approve
a genuine attempt for a different browser. The phone, server and initiating browser may
all follow their contracts. Even a healthy browser on the person's desk can be absent
from the exchange that authorizes the session.

The proposed test asks **which profile receives a session after the mobile approves**.
For a protected account, require the paired browser's participation on the expected web
origin in the very flow the application consumes. Compare the operational cost with a
WebAuthn assertion used solely as the browser proof. Evaluate both against the same
relay, first-use and fallback cases. See [NIST verifier name binding](https://pages.nist.gov/800-63-4/sp800-63b.html#phish)
and [WebAuthn assertion verification](https://www.w3.org/TR/webauthn-3/#sctn-verifying-assertion).

Two related ideas came from [QR sign-in](I-2026-12-16-qr-sign-in-fluid-path.md#deferred-opportunities).
A WebCrypto key could establish continuity of a profile. Comparing public addresses at
create and pull could limit automatic approval on differing networks. Shared egress and
cellular access make IP a poor test of origin. Keep that separate decision with
[option B in the QR brief](../TB-2026-12-17-qr-sign-in-fluid-path.md). The existing
`knownBrowser` assertion concerns automatic approval eligibility.

## Decision frame

### Owner locks

Marc wants a minimal extension and an eventual Docker Clean Start walk across Demo
Login, Demo Device and Admin UI. Document what the experiment assumes about the
first key before detailed design. Administrator involvement in subsequent experiments
is open. The [design discussion](browser-proof-lab/first-pairing.md) proposes the scope.

On 2026-12-30 Marc selected [B2 for Lab A](../TB-2026-12-28-central-browser-proof.md#browser-proof-transport)
after review F1 (#2005). The issuer carries the proof with each protected wait
and Core verifies it. This keeps verification central without adding an anonymous
submission route. B1 remains a design alternative only.

On 2026-12-30 Marc accepted [F2](../TB-2026-12-28-central-browser-proof.md#admin-recovery-and-first-access)
(#2005). Keep the lab opt-in. An admin can recover mobile enrollment without
the paired profile. In the protected run only a fresh B2 login grants ordinary
access, including for the first Global Admin.

On 2026-12-30 Marc chose [F3 option 3](browser-proof-lab/phone-replacement.md#option-3-in-lab-a)
(#2005). Keep the browser key and suspend authorization on mobile replacement.
Require independent local confirmation of continuity before another protected login.
This avoids routine key regeneration while account continuity remains unproven.

On 2026-12-30 Marc chose [H1 then H2](../TB-2026-12-28-central-browser-proof.md#trusted-local-https)
for F4 (#2005). Require trusted browser origins before testing extension behavior
and verified transport on the full protected path before drawing B2 conclusions.
Wider Clean Start adoption (H3) stays independent so unrelated clients do not
delay the lab.

On 2026-12-31 Marc selected [mkcert and one Caddy](../TB-2026-12-28-central-browser-proof.md#trusted-local-https)
for F4 (#2005). Keep the dedicated lab certificate authority (CA) outside
Docker so the operator retains the signing key across stack resets. One
Caddy serves the Admin UI and proxies all lab web origins. The host trust
scope and installation still require a decision for the chosen workstation.

On 2026-12-30 Marc chose [one authorization rule across existing wait cadences](../TB-2026-12-28-central-browser-proof.md#wait-renewal)
for F5 (#2005). Renew the wait within the same attempt, without another
signing ceremony. This keeps Demo inside its SDK budget and avoids unnecessary
Admin requests. Stop automatic renewal when the outcome is uncertain.

On 2026-12-31 Marc chose [option C for sign-in feedback](../TB-2026-12-28-central-browser-proof.md#sign-in-feedback)
for F6 (#2005). Explain observable local problems and keep sensitive server
reasons private. A confirmed refusal ends the attempt. An uncertain outcome
calls for a session check because issuance may already have succeeded.

On 2026-12-31 Marc kept browser proof [exclusive to the lab](#promotion-notes)
for F7 (#2005). An optional supported mode remains a possibility subject to
a separate architecture decision based on experimental results.

On 2026-12-31 Marc limited [F8 logging work](../TB-2026-12-28-central-browser-proof.md#logging-and-bootstrap)
to the affected paths (#2005). Keep ordinary Clean Start unchanged. Only the
protected H2 stack must automate initial enrollment without printing setup
credentials. The invitation closes after use, but the device keeps the token.

On 2026-12-31 Marc chose [option B for cancellation](../TB-2026-12-28-central-browser-proof.md#cancellation-and-session-issuance)
for F9 (#2005). The application issuing the session decides atomically between
cancellation and consumption of that flow. This lets Alice cancel after phone
approval until the issuer consumes the flow. Later she can sign out.

On 2026-12-31 Marc chose [option B for the WebAuthn comparison](../TB-2026-12-28-central-browser-proof.md#webauthn-comparison)
for F10 (#2005). Compare the two designs before G1. Build only the extension
as the browser proof in Lab A. Revisit the comparison after H2 and propose
a separate WebAuthn experiment only if its result could change the decision.

### Accepted risks

Marc allows loss of access on a lost profile in the lab. On 2026-12-28 he accepted
administrator authority as a plausible starting assumption and asked to explore
consent from the enrolled device through the Auth API. Whether either approach
should become a product policy, the trust channel and bootstrap remain open.

### Delegated decisions

Use the existing enrollment semantics as a reference, distinguish session issuance
from device approval and compare candidates by user effort and observable outcomes.
Keep mobile approval on the Authentication API. Keep the integrating application
responsible for its own session and avoid distributing browser verification keys to it.
Measure retries and issuer effort before reconsidering the transport.

### Stop and return to the owner if

The design needs a new trust anchor, wider administrator rights, an unprotected
fallback or a broader security claim. Agree the contract and evidence before coding.

### Deferred opportunities

Browser transfer, lost-profile recovery, extension distribution and hardware attestation can wait
until the controlled experiment establishes value. Revisit [independent key
lifetimes](browser-proof-lab/phone-replacement.md#evidence-that-would-change-the-decision)
when the continuity tests and operator cost are known.

## First contact to design next

The [two proposed experiments](browser-proof-lab/first-pairing.md#two-experiments-before-a-policy)
separate a supervised first key from a future self-service ceremony.
**How do the person, operator and session issuer know they are confirming the same
profile key for the same account, integration and web origin?** Distinguish learning a
key on first use (TOFU) from authenticating that first association through a separately
trusted exchange. A valid signature proves possession of the submitted key. The design
must also explain who authorized that particular key.

Use the existing [mobile bind and verify messages](../../../../docs/ENROLLMENT_SIGNATURE_PAYLOAD.md)
as a reference. Bind returns signed enrollment context. Verify binds the device public
key and challenge response to that enrollment and returns a signed outcome. A browser
profile has its own purpose and lifetime. Keep its credentials separate from the mobile
enrollment, its invitation and its proof tokens.

For detailed design, settle supervised import and session issuance first. Keep
these questions for any later remote or self-service pairing:

1. **Authority.** Who may pair an end user's profile, a Tenant Admin's profile and
   a Global Admin's profile? How does the first administrator enter a clean stack?
   Separate the console's role in granting trust from its own protected sign-in.
2. **Trust channel.** Marc envisages direct contact by email, SMS or screen sharing.
   For each candidate, name who authenticates whom, what the two people already trust,
   which minimal value travels independently and what they compare. Establish where
   the extension learns the expected service origin and where the issuer learns
   that this key belongs to the profile in front of the intended person.
3. **User gesture.** Consider a QR invitation, a six-digit challenge or a short
   comparison value. Specify which value selects a request, which proves possession
   and which confirms the key association. A copied code alone leaves the original
   relay question open. What does each person see before authorizing a durable key?
4. **Ownership and failure.** If the Admin UI authorizes pairing, how does Demo Login
   learn the result for its own local account? Compare a local verifier and shared
   Ezkey verification. Account for expiry, attempt limits, simultaneous invitations,
   cancellation, retry after lost confirmation, wrong tenant and an existing key.
   Demonstrate that a failed or ambiguous exchange leaves no new trusted association.

## Working sign-in hypothesis

Assume one active key per account and exact HTTPS application origin, a trusted
extension and browser, an intact application and a reliable initial pairing.
The extension initiates login in the top-level document and obtains the fresh challenge
directly for that flow. It signs the observed origin and challenge. In the
[central proposal](../TB-2026-12-28-central-browser-proof.md), Ezkey verifies both
proofs against one attempt. Each issuer checks the initiating flow and consumes
it once. The signed [mobile exchange](../../../../docs/AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md)
stays independent. The [extension runbook](browser-proof-lab/extension-runbook.md)
describes the proposed local installation and walk.

## Scope, risks and evidence

- **Future lab.** Docker Clean Start with a minimal extension, Demo Login, Demo Device
  as the phone simulator and Admin UI. Include the console as a protected login target
  as well as a possible pairing surface. Use separate browser profiles and HTTPS origins.
  Record what requires a physical phone, other browsers or a managed workstation later.
- **Failure boundary.** Once protection is required, absence of proof blocks session
  issuance even with a typed code or a valid mobile approval. Check cookie and bearer
  paths, recovery, decoys, cancellation and expiry. Leave self-service migration,
  reinstall and lost-profile recovery outside the first lab. Losing the key can block access.
- **Limits.** A compromised first contact can pin the wrong key. A non-exportable
  WebCrypto key gives no hardware or biometric attestation. A compromised endpoint,
  a compromised trusted origin and theft of an existing session fall outside this
  experiment. Broad phishing resistance and parity with WebAuthn remain unproven.
- **Evidence needed.** Signature interoperability alone cannot identify the session
  recipient. The extension, trusted import and Docker path need end-to-end evidence.

## Promotion notes

**F7 · Lab only. Marc, 2026-12-31, [#2005](https://github.com/mgagp/ezkey/issues/2005).**
The [backend-first requirement](../../product-intent.md#2-backend-first-integration)
rules out hidden browser dependencies. A [browser-first product](../../product-intent.md#non-goals-and-boundaries)
is outside Ezkey's scope. In Lab A the issuer and Core still decide access,
but a protected web login depends on a paired extension. An adopter must be
able to discover that requirement before enabling it.

**Decision.** Keep the experiment isolated. Offering browser proof as an
optional supported mode requires a separate [architecture decision record](../../architecture-decisions.md)
(ADR) based on the results and approved by Marc. The experiment alone
authorizes no rollout, default change or broader security claim.

For example, an organization might choose protection for its billing console
on managed workstations. Ordinary integrations must still work without the
extension. Once the console requires proof, a browser without it cannot
obtain equivalent access through a weaker login. Making the extension a default
across Ezkey would reopen product intent.

In that ADR, compare the measured relay outcome and operator cost with
the existing flow and a narrowly scoped WebAuthn assertion. Include who
maintains distribution, updates, recovery and support. Keeping the result
as a lab or stopping are both valid outcomes.

### Evidence for the experiment

Before implementation, agree the trusted setup and claim for the selected experiment.
Reopen the relay question before promoting any self-service path. For a future run, observe both the issuer's
session count and each profile's `/me` result. Require exactly one session for the
paired initiator on success. Require zero for a different profile, origin or flow,
missing proof, or a login the issuer has confirmed cancelled or expired even
when the device approved. Exercise [both cancellation orderings](browser-proof-lab/extension-runbook.md#cancellation-walk).
A concurrent wait must never yield a second session. Record the operator effort as
well as the outcome before judging [product fit](../../design-principles.md).
