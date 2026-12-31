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
- **Amend rate:** pending completion
- **Status:** Open · F2 next

## Decisions

| # | Finding | Severity | Decision | Notes |
|---|---|---|---|---|
| F1 | How the browser proof reaches the session issuer | S1 | amend | Marc selected [B2](../../backlog/TB-2026-12-28-central-browser-proof.md#browser-proof-transport) on 2026-12-30. B1 is reserved for a future design decision. |

## Lessons

- Decide who verifies a signature separately from who carries it. Core can
  remain the verifier while the application enforces the local flow binding.
- Check actual callers and token purposes before treating a method comment
  as evidence that a session can be issued.

## Follow-ups

The F1 amendment updates the brief, decision frame and
[extension walk](../../backlog/ideas/browser-proof-lab/extension-runbook.md)
on `docs/lab-a-browser-proof`. The review covered the original design.
The revised API remains a proposal. No prototype or G1 approval follows.

**F2 for owner review.** The reviewer flagged a possible full session after
Admin recovery. At the reviewed revision, `authenticateAfterMfa` has no caller
in the Java sources. The [session validator](../../../../ezkey-admin-api/src/main/java/org/ezkey/admin/service/AdminTokenValidationService.java)
requires `SESSION`. [Recovery reset](../../../../ezkey-admin-api/src/main/java/org/ezkey/admin/controller/AdminEnrollmentController.java)
returns enrollment material. Check the [recovery boundary tests](../../../../ezkey-tests/src/test/java/org/ezkey/tests/security/admin/RecoveryTokenPrivilegeBoundarySecurityTest.java)
and distinguish [Docker enrollment](../../../../docker/bootstrap-init/bootstrap-init.sh)
from the [optional Maven login](../../../../ezkey-tests/src/test/java/org/ezkey/tests/util/AdminBootstrapService.java).
Decide when the first protected session may be issued after setup or recovery.
Browser key continuity across a reset belongs to F3.

Remaining topics are key lifetime (F3), HTTPS setup (F4), design constraints
and timing inventory (F5), operator feedback (F6), product scope (F7) and
logging (F8). The maintainer discussion also tracks cancellation (F9) and
the timing of the WebAuthn comparison (F10). All remain open.
