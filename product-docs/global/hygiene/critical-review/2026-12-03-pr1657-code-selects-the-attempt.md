# Critical review — 2026-12-03 — `pr1657-code-selects-the-attempt`

## Metadata

- **Date:** 2026-12-03 (decisions closed the same day)
- **Keyword:** `critical-review`
- **Target:** PR [#1657](https://github.com/mgagp/ezkey/pull/1657) @ `aa746a6d`
  (`aa746a6d7ba51c9fb528d1a43333c4add91980f3`)
- **Extras:** #1647, #1646, ADR-0021,
  `TB-2026-12-02-code-selected-pull-and-coexistence`
- **Model / effort:** Grok, high effort. Author was Claude. Different model family.
- **Angle:** claims against the live instance, residual honesty, and the questions the brief left
  open
- **Launcher:** Coordination
- **Reviewer agent:** read-only cloud agent (run id not recorded in the handoff)
- **Verdict:** GO with amendments
- **Amend rate:** 5 / 5
- **Status:** Closed

## Decisions

Marc decided each finding on 2026-12-03. Severity was not ranked in the handoff; F4 was marked
LIGHT.

| # | Finding | Severity | Decision | Notes |
| --- | --- | --- | --- | --- |
| 1 | `challengeRequired=true` claimed on every ezkey.online admin | — | amend | Deploy set `admin.community`, `reine` and `marcgadmin1` on 2026-12-02, and six active QA tenant admins on 2026-12-03 at 08:25 ET. Still `false`: `demo-login-admin-marc`, and deactivated accounts |
| 2 | Filling the cap was cited as rare because of #1605 or the per-IP limit | — | amend | With today's limits one IP can hold a public admin enrollment at the cap (k=3, 120 s TTL, 15 req/min/IP; a pending create is not a failure; `EXPIRED` does not arm the cooldown). Indefinite denial, never takeover. Accepted, no new control. Presence signal at k−1 remains |
| 3 | "Impossible by construction" and "the swap is impossible" were wider than the proof | — | amend | Scoped to blind substitution of a still-live attempt. Residuals kept: typo onto a live attacker code, same code drawn again after expiry, real-time proxy. 1-in-90 interim kept, with the watch-and-redraw caveat |
| 4 | A per-phone gate, a migration ceremony, or a kept code-less pull for transition | LIGHT | amend | ezkey.online holds test data only. Phase 5 makes old apps fail closed. Safety net: re-enrolment, and the recovery code on `admin.community`. No gate, no ceremony, no legacy pull kept for transition |
| 5 | v2 `createdAt` and the HA decoy counter were still open | — | amend | No `createdAt`: countdown stays on the initiating screen (§18); expiry is checked at respond; #834 and the mobile state machine keep created time and expiry out of the pending payload. HA residual accepted: per-replica in-memory decoy counts can reach 2k while real accounts cap at k; the community host is a single machine; no database counter |

The activity oracle and targeted denial do not disappear. The presence signal and fill-denial
remain, and the docs now say so.

## Lessons (1–3)

- A claim about who has a flag on the live instance has to name the accounts. Rows left at the
  default, including deactivated ones, stay false.
- "Impossible" and "the oracle is gone" are false unless the same sentence keeps the residuals:
  presence signal, fill-denial, a typo onto a live code, the same code after expiry, and a
  real-time proxy.
- A limit that counts failures does not make a success-path flood rare. State the arithmetic and
  accept it, or add a control. Do not cite the limit as if it already did the work.

## Follow-ups

- Amendments landed on `docs/1647-record-decisions` (PR #1657), in ADR-0021, the TB brief,
  `docs/SECURITY_POSTURE.md` and the backlog index.
- The brief is `under-review`. TB statuses are `draft`, `under-review`, `promoted` and `archived`.
- Amend rate is 5/5, so the lane survival metric (retire the method if the rate stays under 30%
  across 3 reviews) is unchanged.

— Coordination
