# Critical review — 2026-12-28 — Lab A browser proof

## Metadata

- **Date:** 2026-12-28 · first decision 2026-12-30
- **Keyword:** `critical-review`
- **Target:** [Original Lab A brief](https://github.com/mgagp/ezkey/blob/789861fb77136a2345566ef61d8ed7e030b3131e/product-docs/global/backlog/TB-2026-12-28-central-browser-proof.md) @ `789861fb77136a2345566ef61d8ed7e030b3131e`
- **Extras:** [#2005](https://github.com/mgagp/ezkey/issues/2005), [idea](../../backlog/ideas/I-2026-12-25-browser-proof-lab.md), pairing and extension walk
- **Model / effort:** Claude Opus 5.5, high. Codex authored the brief.
- **Angle:** proof provenance, session recipient, integration cost and evidence before prototyping
- **Launcher:** Marc
- **Reviewer agent:** fresh read-only session on public files from the target commit
- **Verdict:** GO with amendments
- **Amend rate:** 8/8 (100%) · 0 deferred, 0 skipped
- **Status:** Closed · 2026-12-31 · [G1 remains open](../../backlog/TB-2026-12-28-central-browser-proof.md#remaining-review)

## Review summary

All eight findings changed the design. Marc also settled two follow-up
questions. The [decision trace](../../backlog/TB-2026-12-28-central-browser-proof.md#vision-lock-trace)
maps F1–F10 to the draft and its evidence plan. The independent review
examined the original direct submission proposal at `789861fb7`. Its
verdict does not establish that the revised B2 design works.

The main change is where the proof travels. The extension starts its own
flow and signs once. The issuer carries the proof on every protected wait.
Core verifies it against that same attempt and checks mobile approval.
The issuer alone may consume the local flow or cancel it. A mobile approval
can therefore remain valid for audit while the issuer grants no session.

The [format check](../../backlog/TB-2026-12-28-central-browser-proof.md#what-is-signed-and-what-is-stored)
established Node-to-Java signature compatibility for a sample. The decisive
[experiment](../../backlog/ideas/browser-proof-lab/extension-runbook.md#evidence-to-collect)
is still pending. For each application, observe exactly one session for a
paired initiator with both proofs and zero for a remote unpaired initiator
whose genuine QR or code Alice approves. Inspect the issuer and both profiles.
Record a second profile on the same workstation separately under F10.

## Decisions

| # | Finding | Severity | Decision | Notes |
|---|---|---|---|---|
| F1 | How the browser proof reaches the session issuer | S1 | amend | Marc selected [B2](../../backlog/TB-2026-12-28-central-browser-proof.md#browser-proof-transport) on 2026-12-30. B1 is reserved for a future design decision. |
| F2 | Admin recovery and first privileged session | S2 after verification | amend | Marc accepted the [protected issuance rule](../../backlog/TB-2026-12-28-central-browser-proof.md#admin-recovery-and-first-access) on 2026-12-30. Recovery stays accessible without a paired browser. New ordinary access requires a fresh B2 login. |
| F3 | Browser eligibility when the mobile credential changes | S2 | amend | Marc chose [option 3](../../backlog/ideas/browser-proof-lab/phone-replacement.md#option-3-in-lab-a) on 2026-12-30. Retain the browser key, suspend its authorization and require a separate local continuity check. Independent lifetimes remain open for study. |
| F4 | Trusted local HTTPS for Clean Start | S2 | amend | Marc chose [H1 then H2](../../backlog/TB-2026-12-28-central-browser-proof.md#trusted-local-https) on 2026-12-30. On 2026-12-31 he selected mkcert with the dedicated lab CA outside Docker and one Caddy. [H1](../../backlog/handoffs/HANDOFF-clean-start-local-https.md) still needs host trust approval and runtime evidence. H3 stays independent. |
| F5 | Owner lock trace and pre-existing conditions | S2 | amend | Marc accepted [wait renewal](../../backlog/TB-2026-12-28-central-browser-proof.md#wait-renewal) on 2026-12-30. Preserve each application's cadence, one signature per attempt, verification per protected wait and one consumption. No new renewal ceremony. |
| F6 | Useful feedback without disclosing eligibility | S2 | amend | Marc chose [option C](../../backlog/TB-2026-12-28-central-browser-proof.md#sign-in-feedback) on 2026-12-31. Explain local facts. A definitive refusal ends the attempt. Check the session on uncertainty and keep sensitive server reasons private. |
| F7 | Promotion beyond the experiment | S3 | amend | Marc confirmed [lab only](../../backlog/ideas/I-2026-12-25-browser-proof-lab.md#promotion-notes) on 2026-12-31. An optional supported mode remains open only through a separate evidence-based ADR approved by Marc. |
| F8 | Caller-supplied usernames in Admin login and recovery logs | S3 | amend | On 2026-12-31 Marc scoped [logging changes](../../backlog/TB-2026-12-28-central-browser-proof.md#logging-and-bootstrap) to affected paths. Separately, only the protected H2 stack must suppress bootstrap credentials while preserving automatic enrollment. |

## Lessons

- Decide who verifies a signature separately from who carries it. Core can
  remain the verifier while the application enforces the local flow binding.
- Check actual callers and token purposes before treating a method comment
  as evidence that a session can be issued.
- Apply [§4](../../design-principles.md#where-to-stop) to the same relay
  scenario before and after replacement. The cost of regenerating a healthy
  key and the value of checking account continuity are separate questions.

## Follow-ups

The F1 through F8 amendments update the brief, decision frame and
[extension walk](../../backlog/ideas/browser-proof-lab/extension-runbook.md)
on `docs/lab-a-browser-proof`. The review covered the original design.
The revised API remains a proposal. No prototype or G1 approval follows.

**F2 evidence.** The original S1 finding inferred a full session from a recovery
comment. At the reviewed revision, `authenticateAfterMfa` has no caller
in the Java sources. The [session validator](../../../../ezkey-admin-api/src/main/java/org/ezkey/admin/service/AdminTokenValidationService.java)
requires `SESSION`. [Recovery reset](../../../../ezkey-admin-api/src/main/java/org/ezkey/admin/controller/AdminEnrollmentController.java)
returns enrollment material. The [reset service](../../../../ezkey-admin-api/src/main/java/org/ezkey/admin/service/AdminRecoveryService.java)
revokes existing sessions. The [recovery boundary tests](../../../../ezkey-tests/src/test/java/org/ezkey/tests/security/admin/RecoveryTokenPrivilegeBoundarySecurityTest.java)
and [activation tests](../../../../ezkey-admin-api/src/test/java/org/ezkey/admin/controller/ActivationCodeBearerSecurityWebMvcTest.java)
document the distinction. [Docker enrollment](../../../../docker/bootstrap-init/bootstrap-init.sh)
ends before login. The [optional Maven helper](../../../../ezkey-tests/src/test/java/org/ezkey/tests/util/AdminBootstrapService.java)
performs a passwordless login. Source review did not establish an active bypass.
Exercise these boundaries on the protected stack before claiming F2 works.

**F5 evidence.** The [owner lock trace](../../backlog/TB-2026-12-28-central-browser-proof.md#vision-lock-trace),
[pre-existing conditions](../../backlog/TB-2026-12-28-central-browser-proof.md#pre-existing-conditions-touched)
and [renewal cases](../../backlog/ideas/browser-proof-lab/extension-runbook.md#wait-renewal-and-session-issuance)
map the decisions to source and expected outcomes.
The original review covered a separate proof submission. With B2, count
proof checks per wait request. Host and runtime evidence remains pending.

**F6 evidence to collect.** Run the [feedback walk](../../backlog/ideas/browser-proof-lab/extension-runbook.md#sign-in-feedback-walk).
The original 204 submission is gone under B2. A locally signed request can
still fail after phone approval. Distinguish a local setup problem, a
definitive refusal and an unknown session outcome without disclosing account
or browser eligibility.

**F8 evidence to collect.** The bootstrap constraint surfaced during follow-up.
The invitation closes while the token remains in use. Check actual service
output and the protected stack from startup in the [logging walk](../../backlog/ideas/browser-proof-lab/extension-runbook.md#logging-checks).
No runtime evidence has been collected.

### Maintainer follow-ups

The walkthrough added F9 and took up the reviewer's closing question on
WebAuthn as F10. Both are outside the eight ranked findings.

**F9 · Decided.** On 2026-12-31 Marc chose [option B](../../backlog/TB-2026-12-28-central-browser-proof.md#cancellation-and-session-issuance)
for #2005. Cancellation remains effective until the issuer atomically
consumes the flow. Today's Admin 204 cannot establish that cancellation won.
[Test both orderings](../../backlog/ideas/browser-proof-lab/extension-runbook.md#cancellation-walk)
and retain F6 handling for lost replies.

**F10 · Decided.** On 2026-12-31 Marc chose [option B](../../backlog/TB-2026-12-28-central-browser-proof.md#webauthn-comparison)
for #2005. Compare architectures before G1. Test only the extension in
Lab A. Revisit the choice [after H2](../../backlog/ideas/browser-proof-lab/extension-runbook.md#comparison-after-h2)
and propose a separate WebAuthn experiment only if it could change the decision.
