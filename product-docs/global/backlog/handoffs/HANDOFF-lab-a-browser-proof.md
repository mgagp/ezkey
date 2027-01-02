# Handoff · Resume Lab A and prepare the first browser proof experiment

**Status:** open · 2027-01-02 · [#2005](https://github.com/mgagp/ezkey/issues/2005)
· documentation branch `docs/lab-a-browser-proof` · design checkpoint `1f11c9b54`

## Start a fresh session with this prompt

Work in French with Marc. Write repository and GitHub material in English.
Start in Plan mode with a read-only check. Explain browser extension trade-offs
to an experienced backend developer. Apply [§4](../../design-principles.md#where-to-stop)
to each simplification. Which guarantee must survive, and how will we observe it?

**Question.** Alice approves a genuine code or QR on her enrolled phone.
Can we deny a session to the unpaired profile that initiated that attempt
elsewhere while allowing Alice to complete her own login in her paired profile?

Check the current documentation branch, remote main, issue comments, related
PRs and worktrees. Read missing documents with `git show` from the documentation
branch. Preserve the branch, private material, local overrides and concurrent work.
Read the applicable AGENTS.md and [methodology](../../../methodology/README.md),
then use these entry points.

1. [Review summary](../../hygiene/critical-review/2026-12-28-issue2005-browser-proof.md#review-summary)
   and [product decision frame](../ideas/I-2026-12-25-browser-proof-lab.md#decision-frame).
   The initial review is closed. Reopen F1–F10 only on new evidence.
2. [Decision trace](../TB-2026-12-28-central-browser-proof.md#vision-lock-trace)
   and [remaining G1 questions](../TB-2026-12-28-central-browser-proof.md#remaining-review).
   Check what has changed since the recorded design. The review did not validate B2.
3. [Extension runbook](../ideas/browser-proof-lab/extension-runbook.md),
   [first pairing](../ideas/browser-proof-lab/first-pairing.md) and
   [phone replacement](../ideas/browser-proof-lab/phone-replacement.md).

## Coordinate with the H1 agent

Marc assigned the [HTTPS foundation](HANDOFF-clean-start-local-https.md)
to another agent. Check its branch or PR, effective origins, evidence and
stack availability. If results are unavailable, mark H1 unverified and continue
the independent design work below. The proposed names and port 8443 still
need confirmation from the actual setup.

Rootbeer has one fixed-port stack. Coordinate access and obtain authorization
before running Clean Start, which destroys volumes. Leave certificates, host
trust and the other agent's work untouched. The dedicated mkcert CA outside
Docker and single Caddy are settled. H1 enables browser trials. H2 must
cover every sensitive HTTP hop before drawing end-to-end conclusions.
H3 remains independent.

## Prepare G1 while H1 advances

Compare the current code with the [proposed B2 contract](../TB-2026-12-28-central-browser-proof.md#proposed-recurring-contract).
The extension starts its own flow in the trusted top-level document and signs
once per attempt. The application carries the proof on every protected wait.
Core checks the proof and mobile approval against the same attempt. The issuer
atomically decides between cancellation and one local consumption. Preserve
the existing mobile exchange and fail closed on missing proof.

Check supervised key import, account lifetime and first Global Admin access.
Confirm the B2 routes and fields, the Admin cancellation outcome and the
window between Core's decision and Demo Login's local commit. Prepare tests
that can run independently of the stack. Bring unresolved decisions to Marc
one at a time with a recommendation and its practical consequence.

**First response.** Separate decisions, observations and unverified assumptions.
Report H1 and G1 status and the work possible immediately. Propose four lines
for the first slice covering objective, quality criteria, done and constraints.
End with the first decision that genuinely requires Marc.

## Proposed experiment after the proceed decision

Once Marc agrees the frame and the decision to proceed is recorded in
[#2005](https://github.com/mgagp/ezkey/issues/2005), use a dedicated implementation
branch. Begin with a minimal local Chromium extension on a verified H1 origin.
Use a disposable profile key and an extension-initiated challenge. Check that
a page, another document or a different origin cannot select what gets signed.
Confirm which component owns the wait and how it handles navigation.

Keep this feasibility result separate from the subsequent Demo Login, Demo
Device and Admin UI [integrated walk](../ideas/browser-proof-lab/extension-runbook.md#evidence-to-collect).
Inspect new sessions at the issuer and both profiles' identities.

| Case | Expected result |
|---|---|
| Paired initiator and phone approve the same flow | Exactly one session for that initiator. |
| Unpaired initiator receives genuine phone approval | Zero sessions for that attempt in either profile. Exercise the issuer even when the extension refuses locally. |
| Second unpaired profile on the same healthy workstation | Test key isolation separately from the remote relay. No session without the paired key. |
| Concurrent waits or cancellation | At most one session. Zero if cancellation wins. Preserve uncertainty after a lost reply. |

Run the relevant repository checks. Record evidence without secrets and link
the work to #2005. Return to Marc if the agreed guarantee fails or the trust
boundary changes. Marc owns merge and deployment. Follow the
[handoff lifecycle](README.md) at closeout.
