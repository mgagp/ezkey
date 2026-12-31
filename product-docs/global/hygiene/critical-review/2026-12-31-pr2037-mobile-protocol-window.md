# Critical review — 2026-12-31 — PR #2037 mobile protocol window

## Metadata

- **Date:** 2026-12-31
- **Keyword:** `critical-review`
- **Target:** [PR #2037](https://github.com/mgagp/ezkey/pull/2037) @ `39542a69a`
- **Extras:** #1966, #2036,
  [ADR-0023](../../architecture-decisions.md#adr-0023--one-previous-protocol-generation-stays-supported-for-mobile-clients),
  [transition method](../../../../docs/MOBILE_PROTOCOL_TRANSITIONS.md)
- **Model / effort:** `gpt-6.3-astra`, high, through the Codex CLI, read-only. The author is Claude, so
  the different-family criterion is met.
- **Angle:** general
- **Launcher:** Marc (run by the authoring session at his request)
- **Reviewer agent:** local Codex run, no cloud run id. A first run was discarded: its sandbox refused
  every file read.
- **Verdict:** GO with amendments
- **Amend rate:** 6/6
- **Status:** Closed for the review. Merge remains a separate decision.

## Decisions

| # | Finding | Severity | Decision | Change in #2037 |
| --- | --- | --- | --- | --- |
| 1 | A server older than the marker cannot refuse before it changes state | S1 | amend | Clean refusal promised from server 0.4.0 only. Marc accepted the remaining risk on 0.3.x. |
| 2 | The signature rule covered device-signed strings only | S1 | amend | A change to a server-signed string also changes the device-signed string of the same operation. |
| 3 | A QR code is read before any header can be sent | S2 | amend | The newer app reads both formats. The server issues the older one until retirement. |
| 4 | The edge schema can block a generation before the server answers | S2 | amend | One schema for both generations, alone in place and tested before publication. The method follows the playbook order. |
| 5 | No rollback rule once a store has distributed the newer app | S2 | amend | Roll back only to a server that speaks both generations, or fix forward. |
| 6 | The proof could test the wrong client and misread failures | S2 | amend | Pinned clients per generation, protocol results reported apart, negative cases. |

The review also noted that `AGENTS.md` omitted the installed-app exception and that the method did not
name v0.4.0 for the marker. Both are corrected.

## Lessons (1–3)

- A compatibility promise must name the oldest server that can keep it. Servers already released do not
  know a marker introduced later.
- Follow the whole path of a request, not only its body: the QR code before it, the edge in front of the
  server, and the signed answer after the write.

## Follow-ups

- Amendments landed on the branch of #2037.
- #2036 implements the marker and chooses the pinned automated client of generation 1.
- No 0.3.x iOS build is in the TestFlight ledger. One is needed before generation 1 can be proven on iOS.
- Not verified by the review or by this PR: live edge behavior, device runs, the Dart suite rehearsal.
