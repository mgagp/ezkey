# Milestone capacity

## v0.4.0 opening budget

Marc selected five issues for [v0.4.0](https://github.com/mgagp/ezkey/milestone/3) on
2026-12-23. The budget is **seven working days** of the maintainer's time with AI agents.
The release date is open. Keep this opening estimate for comparison when scope changes.

| Selected outcome | Days |
|---|---:|
| [#1966](https://github.com/mgagp/ezkey/issues/1966) — Decide the mobile compatibility window and document mixed-version evidence. Header selection remains open. | 1 |
| [#1965](https://github.com/mgagp/ezkey/issues/1965) — Decide how a user with an existing enrollment can find their login ID and verify feasibility on iOS and Android. If a signed contract change is needed, bring its implementation estimate back to triage. | 1.5 |
| [#1944](https://github.com/mgagp/ezkey/issues/1944) — Settle CSRF protection for Demo Device forms and verify the normal workflow. | 1 |
| [#1967](https://github.com/mgagp/ezkey/issues/1967) — Align the Android and Demo Device decoder checks with the server fix and run targeted tests. | 0.5 |
| [#1927](https://github.com/mgagp/ezkey/issues/1927) — Return to the pending card when the user cancels device confirmation. | 0.5 |
| Integrated tests, community deployment and verification on each required mobile distribution channel | 1.5 |
| Contingency for field findings, regressions or security work | 1 |
| **Total** | **7** |

[#1931](https://github.com/mgagp/ezkey/issues/1931) is the first reserve item. It stays outside
the milestone until Marc selects it.

## Monthly capacity review

Use one row per selected outcome. At the monthly digest, reuse its Git window and group the
related commits and PRs under the same issue. Update the internal rows here with dated evidence.
For a decision or documentation item, the accepted decision or merged document can be the delivery.
For a product change, record availability separately on each applicable channel (community,
TestFlight, Play). Mark missing evidence as unknown and unused channels as inapplicable.

| Issue / intended outcome | Scope (local, multi-module or contract) | Selection date | Functional or decision evidence and date | Availability by channel and date | Delivered / carried / replaced, with reason |
|---|---|---|---|---|---|

At milestone close, compare the opening budget with Marc's estimate of actual working days
(nearest half-day, once for the milestone). Count delivered outcomes by scope and record the
main reason for any change from plan. Calendar days from selection to availability show lead time,
including distribution waits. Use the delivered mix and actual working days to size the next
milestone. A milestone spanning two monthly reviews keeps the same rows.
