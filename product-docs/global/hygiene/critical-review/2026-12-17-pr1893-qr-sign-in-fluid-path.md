# Critical review — 2026-12-17 — `pr1893-qr-sign-in-fluid-path`
> **Historical review.** The #1906 device walk superseded the F4 disposition and the
> original L5 wording. Even two accounts can spend an unrelated pull budget. The revised
> [brief](../../backlog/TB-2026-12-17-qr-sign-in-fluid-path.md) requires local key
> selection, explains repeat-lure risk and binds revocation to session issuance.
> The original findings below remain as reviewed.
## Metadata

- **Date:** 2026-12-17
- **Keyword:** `critical-review`
- **Target:** PR [#1893](https://github.com/mgagp/ezkey/pull/1893) @ `5dee1246`
  (`5dee12463434fe97666c529a05b805135968f61f`)
- **Extras:** #1892, #1877, ADR-0021, `I-2026-12-16-qr-sign-in-fluid-path`,
  `TB-2026-12-17-qr-sign-in-fluid-path`, the 2026-12-03 review on the same path
- **Model / effort:** Grok 4.7, extra high effort. Author was Claude (Opus 5.5). Different model
  family.
- **Angle:** the frozen contract, QRLjacking and residual R5 (accepted before the review; its bounds
  open to critique), honesty of claims, additivity for released apps, slicing for a smaller
  implementing model, soft cut-off against #1877
- **Launcher:** Marc
- **Reviewer agent:** read-only cloud agent (run id not recorded)
- **Verdict:** GO with amendments
- **Amend rate:** 4 / 4
- **Status:** Closed

## Decisions

Marc asked for the appropriate updates to the PR (2026-12-17). Every finding is amended inside the
frame; F1 and F2 touch R5 and the L5 claim, so Marc confirms them in the PR before merging.

| # | Finding | Severity | Tag | Decision | Notes |
| --- | --- | --- | --- | --- | --- |
| F1 | The R5 bounds were weaker or less observable than the table said | S2 | accepted risk R5, claim L5 | amend | 90 days absolute from the first `APPROVED`; `lastUsedAt` moves only on `APPROVED`; demo-login's home action is "Forget all browsers"; turning auto-accept back on re-arms browsers still in their window; the first session is any `APPROVED` on that browser (R1 remotely, or a borrowed computer); revisit on a report, since the audit cannot tell R5 from an intended sign-in |
| F2 | The idea still said a relayed QR always stays on the card | S2 | claim L5, accepted risk R5 | amend | Qualified: true while the attacker's browser never had an `APPROVED` session for that username; R5 otherwise. "Not a later sign-in" removed from the gain sentence |
| F3 | Slice 1 left rules a cold implementer would invent | S2 | none | amend | Six verification rules: one string per endpoint and no fallback; the mode is the verified string; new builders only; selector hashed as its string; malformed `EZKA1` rejected on the phone; auto branch through the protected-approval path. Typed response omits the new key (`NON_NULL`). L4 is `isSystemIntegration`, no invented admin flag |
| F4 | A multi-enrollment scan debits enrollments the QR was not for | S3 | none | amend | One sentence in pre-existing conditions; accepted under §14, no code change |

Soft cut-off (#1877): none of its ten points reopens the frame; R5 was the stop condition found at
scoping and was brought to Marc before the review.

## Lessons (1–3)

- A bound in a risk table needs its writer: an "idle limit" is only as strong as the event that
  refreshes it, and a cookie `Max-Age` slides unless the server caps the row.
- When a residual is added, grep the absolute sentences it contradicts in the same corpus ("always",
  "never") and qualify them in the same change.
- "Unchanged" for a released client includes JSON keys, not only signed strings.

## Follow-ups

- Amendments landed on PR #1893 (brief, idea, backlog index). The brief is `under-review` until the
  PR merges; slice 1 starts from it.
- Amend rate is 4/4.

— Claude Code (author), on Marc's request
