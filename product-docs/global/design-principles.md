# Design Principles

## Purpose

This document captures the principles that guide architectural and design trade-offs in Ezkey. They are deliberately short and pragmatic. When a decision is hard, these principles help break the tie; when a decision is easy, these principles explain why.

The principles are product-wide. Components may add their own local principles in `design-decisions.md`, but those must not contradict what is here.

This file remains the Ezkey source-project canon. The generic, publishable subset of these
principles is condensed into the values compass in
[`product-docs/methodology/README.md`](../methodology/README.md).

## Core Principles

### 1. Simplicity and pragmatism

Prefer the simplest solution that meets the need. Target roughly 80% of the value with 20% of the complexity. Add accidental complexity only when it buys something observable.

### 2. Essential over accidental complexity

Essential complexity (what the feature genuinely needs) is acceptable. Accidental complexity (extra abstraction, indirection, ceremony) must be minimized. If an abstraction does not change outcomes, it does not belong.

**No compatibility path for the past while no adopter runs Ezkey in production** (lab, alpha, no
SLA). A change removes what it replaces in the same PR: no redirect for old links, no guard for old
configuration keys, no deprecated method kept "for compatibility", no "Removed:" note left in
examples. A step a live host needs (delete an env var, fix a row) goes in the deploy issue and the
ledger, not in code. Two exceptions, because they are data or devices we do not control: what must
stay readable (ciphertext under older keys, audit rows) and the mobile app already installed on
testers' phones. Revisit this rule when a first adopter runs in production. (Marc, 2026-11-20;
cleanup after #1365.)

### 3. Backend-first integrity

Durable state, verification, and policy decisions live on the backend. Clients observe and request; they do not mutate state on their own. This keeps the trust model explicit and auditable.

### 4. Explicit trust boundaries

Every boundary between components is named and documented. For each boundary, the document answers: who is trusted for what, what is verified, and what happens on failure.

#### Where to stop

**Cut options first. Keep the guarantee.** In design and review ask *if we remove this
step, who can now do what, under the same assumptions?* (Marc, 2026-12-30,
[#2005](https://github.com/mgagp/ezkey/issues/2005).)

1. Name the outcome, the person it protects and a credible way it could fail. Separate what
   the verifier checks from what a client reports and what the operator must get right at
   setup. Say how to establish that trust, detect a relevant change and stop safely.
2. Compare the simplest supported path with and without the step. Name one success and one
   refusal an observer can check at the point that grants access. Compare alternatives,
   including TOTP where relevant, against that same scenario. The 80/20 rule budgets
   complexity. It gives no percentage of attacks prevented or security multiplier.
3. If the promise fails inside the agreed boundary, keep the control or find a simpler one
   that passes the same test. If extra ceremony only covers another device family or a
   different threat model, record the limit, the cost to users and operators, and what
   evidence would reopen it. Prefer one defensible path over a switch for every alternative.

An ordinary hostile site in a neighboring tab still acts from outside the trusted origin.
Test that case even on a healthy computer. A compromised browser or extension breaks a
different assumption. State what fails then. An agent may simplify within the agreed
frame (§20). Moving the boundary, weakening a promise or accepting a new gap goes back
to the owner. [Honesty and security come first](#when-two-principles-conflict).

**When considering a retry, ask what the person gets to do twice.** In
[enrollment](../../ezkey_mobile/docs/MOBILE_APP_STATE_MACHINE.md#product-intent-one-bind-session)
we accept the cost of a fresh invitation after an incorrect six-digit answer
from a device that proved it holds the token. This avoids another guess, a
shared retry counter and more recovery states. Renewing a
login wait can be simpler when it grants no new attempt, time or authority.
An unknown outcome calls for checking what committed before repeating an action
(Marc, 2026-12-30, #2005).

### 5. Developer-first and operator-first

The product is designed from the perspective of the engineer integrating it and the operator running it. Interfaces, documentation, and error messages are written for those audiences first, not for marketing or certification narratives.

### 6. Stable external contracts

External contracts (API responses, error model, signed payload formats) follow widely understood standards (REST, RFC 9457, canonical string serialization) and change with discipline. Generated artifacts (OpenAPI specs, clients) are never hand-edited.

### 7. Stay within the chosen stack

Prefer what developers expect for the chosen stack over novel frameworks. New dependencies require explicit justification in an architecture decision. This keeps long-term maintenance predictable.

### 8. Spec-first, test-driven

Behavior is specified before it is implemented. Specs, mappings, workflows, and error models are documented using this system. Acceptance criteria are observable and mapped to tests through the [traceability matrix](spec-test-traceability.md).

### 9. One canonical place per concept

Every product concept has one canonical home in the documentation. When a concept is referenced elsewhere, a link replaces a duplicate. This is how documents stay truthful over time.

### 10. Admin UI sobriety

The Admin UI is a sober, pragmatic operator tool. It avoids decorative clutter and respects the clear role split: **Global Admin** handles IT-level concerns; **Tenant Admin** handles business-level concerns. Visual identity supports that intent; it does not compete with it.

A creation ends on the object's canonical record; a confirmation dialog does not repeat the record's actions. A second copy is justified only when it saves the operator a real step, and it is re-checked whenever the flow changes. Example: once the record could send the enrollment QR by email (#1206 step 5), the create dialog's QR and challenge became a detour, so creating an enrollment now opens its record.

Administrators follow the same rule (#1313). One source per piece of information:
- Creating an administrator lands on the administrator record (`/admins/N`, a page since #1399). With an activation code, the one-time code step comes first, behind its saved-confirmation gate.
- The administrator record is the only screen that reveals an administrator's bind material: a bind card, shown while the enrollment is `CREATED` or `BOUND`, that loads nothing secret until the operator clicks "Show QR" (each reveal is audited). A pending administrator shows the activation code's expiry instead, with no enrollment link and no bind card.
- The link to the administrator's enrollment is shown to Global Admins only, from the session role. This is a display rule, not a protection: the id is not a secret, and `/enrollments/{id}` answers 403 to a Tenant Admin.
- The administrator's enrollment record links back to the administrator by name and shows no QR, challenge, contact email or send action.
- Under the administrator's email: "Identifies the administrator in the audit trail. Ezkey sends nothing to it." No copy suggests it serves recovery or notification.

### 11. Lifecycle without surprise

Lifecycle rules prefer reversible actions first. Irreversible actions (revoke, retire, delete) require a reason and strong guards. No persistent downstream cascade; reactivation restores healthy state cleanly. See [ADR-0004](architecture-decisions.md#adr-0004--lifecycle-without-persistent-downstream-cascade) and [`lifecycle-model.md`](lifecycle-model.md).

### 12. Security is not a feature, it is a posture

Security posture is continuous: signed payloads, one-time proof tokens, encryption at rest with rotatable keys, audit chain integrity, and explicit error behavior. There is no "security module" to bolt on; security shows up in every component pack. Mapping vocabulary for that discipline lives in [`normative-posture.md`](normative-posture.md); it is not a certification target.

**Modern baseline only.** Ezkey is a lab project: requested by no one, done seriously, solo and
AI-first. Where security or modernity conflicts with reach to old clients or loose setups, take the
stricter option and record it as deliberate, not as a gap to close: TLS 1.3 only (edge and origin),
HTTPS-only on ezkey.online assumed to be irreversible, hybrid post-quantum key exchange where the
stack offers it. A client that cannot follow fails, knowingly; this pairs with the no-compatibility
rule in § 2. Do not propose a downgrade (TLS 1.2 fallback, plain HTTP) for compatibility.
([`edge-posture.md`](../../docs/cloudflare/edge-posture.md) § Posture; Marc, 2026-11-26, #1553.)

### 13. Open-source transparency

Trust is strengthened by inspectable code and documentation. The documentation system exists so every meaningful decision, mapping, and flow is discoverable without re-reading the code.

### 14. Beautiful problems (defer sophistication until earned)

When judging pragmatism and complexity for a feature, ask whether a future problem appears **for the right reasons** — for example, integrity validation becoming slow because the platform handles very high audit volume after real adoption.

- If yes: treat it as a **beautiful problem**. Let it manifest in production evidence before adding sophistication (adaptive windows, record caps, sharded validators, and similar). Document the cut line explicitly.
- If no: limit accidental complexity now. Accept a simpler cut line even if a hypothetical edge case remains unoptimized.

**A feature without a lived, written use case is a liability** when it sits on the protocol surface:
it must still be signed, displayed, tested and defended. Retire it, and let it come back with its use
case. Contextual authentication was retired for this reason (#1650).

This principle pairs with **#1** (simplicity) and **#2** (essential vs accidental complexity). It does not justify deferring security holes or undefined behavior; it governs **performance and scale refinements** that would otherwise be speculative.

### 15. Simple cases stay simple

Methodology adds traceability and quality — it must not add ceremony for its own sake. When a
topic is well-understood, bounded, and low-risk, the path from ideation to implementation must be
short. Iteration is a tool for managing uncertainty, not a mandatory workflow stage. When
uncertainty is low, move to action.

This applies to the methodology process itself: a simple idea should pass through ideation, scoping,
and a single implementation pass without forced intermediary artifacts or staged planning loops.
The fast path must remain genuinely fast.

### 16. External capabilities via SPI; no vendor lock-in in the core

Core function never depends on a specific external vendor. Optional capabilities that require a
third party — SMS, email, immutable archival storage — arrive through a **Service Provider
Interface (SPI)** implemented by **connectors outside the core**, in this repository or their own (for example an SMS adapter, an
S3 / object-lock adapter, a Cloudflare R2 adapter). Ezkey must remain **fully operational,
self-contained**, with none of them configured; an operator who declines an SPI simply accepts the
documented limit of doing without it.

This preserves the project's **conceptual integrity and autonomy**: the core stays lean and
provider-neutral, and no single vendor (AWS, Cloudflare, Twilio, …) can become a hard dependency.
When a capability genuinely belongs outside the core, the right answer is an SPI boundary plus a
peripheral implementation — not core code that imports a vendor SDK.

This principle pairs with **#4** (explicit trust boundaries), **#7** (stay within the chosen
stack), and **#13** (open-source transparency). Applied instances:
[`V-2026-0007`](vision/V-2026-0007-sms-integration-spi.md) (SMS),
[`V-2026-0005`](vision/V-2026-0005-email-integration-strategy.md) (email),
[`V-2026-06-28`](vision/V-2026-06-28-audit-archive-export-spi.md) (audit archive export), and
[`V-2026-11-04-connector-spi`](vision/V-2026-11-04-connector-spi.md) with
[ADR-0018](architecture-decisions.md#adr-0018--connector-spi-for-external-services) (the common
connector approach, including directories). The
trade-off discussion that distilled this principle is recorded in
[`integrity-assurance-honest-line.md`](integrity-assurance-honest-line.md) and method log
[`backlog/method-logs/ML-2026-06-28-integrity-honesty-and-export-spi.md`](backlog/method-logs/ML-2026-06-28-integrity-honesty-and-export-spi.md).

### 17. Name fail-open vs fail-closed at critical boundaries

When a component, side effect, or control can fail, name the **failure posture** explicitly:

- **Fail-closed:** the primary operation or path stops (or refuses new work) when the control
  fails. Prefer this when continuing would silently weaken a security, integrity, or trust
  guarantee the product claims.
- **Fail-open:** the primary operation continues when the control fails. Prefer this when
  blocking would harm availability more than the control protects, and when the failure remains
  **observable** (log, metric, alert) rather than silent to operators.

Ask, for each critical boundary: *if this step fails, does the user-visible or security-relevant
path continue or stop — and how do we know?* Record the choice in the brief, TB, ADR, or posture
doc when the trade-off is non-obvious. Do **not** invent a control matrix for every call site;
apply the vocabulary where availability, integrity, or honesty of claims are in tension.

This principle pairs with **#4** (explicit trust boundaries), **#12** (security as posture), and
**#1** / **#2** (keep the analysis light). First product capture that elevated the vocabulary:
[`backlog/ideas/I-2026-07-18-audit-log-fail-open-exception-swallow.md`](backlog/ideas/I-2026-07-18-audit-log-fail-open-exception-swallow.md).
Honesty surface: [`../../docs/SECURITY_POSTURE.md`](../../docs/SECURITY_POSTURE.md).

### 18. The person who initiates approves, in the same breath

Ezkey's interaction rests on one invariant: the person who starts a sign-in on a screen is the
person who approves it on the phone, a few seconds later. They clicked, they turn to the phone, they
come back. Design every surface for that person in that moment:

- Information lives where their attention already is. The countdown stays on the initiating
  screen, not on the phone (#834).
- What they carry from one surface to the other is the binding. The code read on the screen and
  typed on the phone selects the attempt, so an attempt someone else started cannot be approved by
  mistake ([ADR-0021](architecture-decisions.md#adr-0021--the-challenge-code-selects-the-attempt-attempts-coexist)).
  So let such a short secret route the request, not only confirm it afterwards.
- Codes travel in one direction only: never ask the person to carry codes both ways (this rejected
  the inverted mode and the presence-code idea, #1605).
- Approval by someone who did not initiate (a manager approving a colleague's request) is outside
  the model. It would need its own interaction design and threat model, not a flag on a sign-in
  ([`I-2026-12-02-third-party-approval`](backlog/ideas/I-2026-12-02-third-party-approval.md)).

When a gap appears, ask what that person sees, holds and does at that moment, and what an attacker
can do at the same moment on the same surfaces. This principle pairs with **#12** (security as a
posture) and **#15** (simple cases stay simple).

### 19. Every reference client carries the fundamental flows

The Demo Device is the evaluator's phone while the mobile app is not public, and Demo Login, the
SDK and the PAM module are how an adopter meets a flow first. A flow that ships on one client
ships on each of them, or the gap is named in the brief and the PR with its reason (keep, adapt,
or assumed gap). Judge parity on what the person does, not on the screens: the same conditions,
the same result, the same way to turn it off.

- A feature gated by several switches documents all of them, where each lives and which side
  owns it (service or device), with one path that shows it working end to end.
- A change to a URL or configuration contract is walked on the evaluator's stack, as the container
  sees the network, not only on the host.
- A test that sends a protocol form by hand does not prove the path a person takes; keep one
  scenario that follows that path.

Origin: the 2026-12-21 Demo Device walk
([retrospective](backlog/TB-2026-12-17-qr-sign-in-fluid-path.md#retrospective-2026-12-21-the-demo-device-walk-pr-1934)).

### 20. Autonomy follows alignment

Ezkey is built solo and AI-first, and agents carry more of the work as they improve. Watching every
step is not what keeps that safe; a written compass shared by Marc and the agents is.

- **The agent decides alone** when the intent, a principle or an agreed frame settles the question, and
  names in the pull request what settled it.
- **It returns to Marc** when a change would bend the intent or a principle, revise the functional
  behaviour or the security posture beyond the frame, or strengthen a public claim.
- **The repository is the memory.** Decisions, discussions and reasons live in the documents, the
  issues and the Git history. When Marc settles a point the text left open or got wrong, the owning
  text is corrected in the same change, so the next agent finds the answer.
- **Autonomy widens through proof, not trust:** add the test that would catch the mistake, then drop
  the approval step ([merge lanes](hygiene/dependabot/README.md#merge-lanes) are the first instance).

The working rules are in [Autonomy within a frame](../methodology/README.md#autonomy-within-a-frame).
This principle pairs with **#9** (one canonical place), **#13** (transparency) and **#15** (simple cases
stay simple). (Marc, 2026-12-25.)

### 21. Interface craft is the agent's job

Marc is a back-end developer, and so are the reflexes the agents pick up from this repository. Marc says
what a person must be able to do and understand; the agent brings the interface knowledge without being
asked for it.

- **Follow the platform's published practice by default:** WCAG and ARIA patterns on the web, Material
  Design on Android, the Human Interface Guidelines on iPhone. A departure is named in the pull request,
  like any trade-off.
- **A screen is judged by looking at it,** not by its passing tests. In about 3 seconds a person sees
  where to act and what that action authorizes.
- **Craft serves clarity.** It does not add decoration, options or screens (#1, #10), and it never hides
  a security fact to look cleaner (#12).

Origin: QR sign-in (#1906). The flow was right from the database to the end-to-end tests, but the sign-in
button was a box holding a title, a warning and advice: a clickable paragraph. The button and its
explanation were separated afterwards, on the device walk (#1910). Marc's account:
[My agent is a little too much like me](https://ezkey.org/my-agent-is-a-little-too-much-like-me.html).

The working checklist is [`.claude/rules/ui.md`](../../.claude/rules/ui.md). This principle pairs with
**#5**, **#10**, **#18** and **#20**. (Marc, 2026-12-25.)

## How Principles Apply

When designing or reviewing a change:

- Restate the change intent in one line.
- Identify which principles apply.
- If two principles conflict, apply the order below. If the change bends a principle, document it as an
  ADR and explain the trade-off explicitly.
- Keep the change proportional to the intent — do not over-engineer, do not under-specify.
- When a side effect or control can fail, name **fail-open** vs **fail-closed** (principle **#17**)
  if availability and integrity/honesty pull in different directions.

### When two principles conflict

The higher line wins (Marc, 2026-12-25):

1. **Honesty and security:** no claim beyond what can be verified, no weakened guarantee (#4, #12, #17).
2. **Data and devices we do not control:** what must stay readable, and apps already installed (#2).
3. **Clarity for the person** who signs in, operates or integrates (#5, #10, #18, #21).
4. **Simplicity:** the smaller solution (#1, #2, #15).
5. **Reach and scale:** more clients, more volume (#14).

The order settles a real conflict; it does not justify more than the need. A stronger security option
that protects nothing Ezkey claims still loses to simplicity. Name the line that settled it in the pull
request. An ADR is still required when the change bends a principle rather than ranking two.

## Related Documents

- [`product-intent.md`](product-intent.md)
- [`architecture-overview.md`](architecture-overview.md)
- [`architecture-decisions.md`](architecture-decisions.md)
- [`lifecycle-model.md`](lifecycle-model.md)
- [`admin-ui-list-quick-security-actions.md`](admin-ui-list-quick-security-actions.md)
