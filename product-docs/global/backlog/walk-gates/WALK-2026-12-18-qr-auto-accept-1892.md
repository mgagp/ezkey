# UI Walk Gate — `WALK-2026-12-18-qr-auto-accept-1892`

Canon: [`../../../templates/ui-walk-gate.template.md`](../../../templates/ui-walk-gate.template.md), [`../../ui-walk-done-gate.md`](../../ui-walk-done-gate.md).

## Metadata

- **ID:** `WALK-2026-12-18-qr-auto-accept-1892`
- **Owner (intention):** Interface gate
- **Walk executor:** Playwright with the mocked Admin API (`auto-accept-1892.walk.spec.ts`)
- **Current walkable SHA / PR:** PR #1921, SHA recorded at the last walk run below
- **Surface(s):** Admin UI integration record (`/integrations/{id}`), attempt list and detail dialog (`/auth-attempts`)
- **Issue:** [#1892](https://github.com/mgagp/ezkey/issues/1892)

## Done (one line)

> One SHA where a Tenant Admin can turn automatic sign-in on (after a warning that names the residual risk) and off (at once) for an application integration, and where an automatic approval reads "Approved automatically" in the attempt list and detail, in EN and FR.

## Stack

- Admin UI Playwright project `walk-mocked`. Admin API mocked. The phone, Demo Login and the real approval are covered by the slice 2 and 3 records, not here.
- Re-run: `npm run test:walk -- --grep 1892` from `ezkey-admin-ui/`.

## Checklist

| # | Assert | Must NOT | Result EN | Result FR |
|---|--------|----------|-----------|-----------|
| 1 | Application integration: card "Automatic sign-in from known browsers", state Off by default, Turn on, the application-side bounds (30 days idle, 90 days absolute) | enabled by default | pass mocked | pass mocked |
| 2 | Turn on opens a confirmation that states relay and borrowed-computer risk and makes no phishing-resistance claim; Cancel sends nothing | a request before confirmation | pass mocked | pass mocked |
| 3 | Confirm sends one `{enabled:true}` and shows On | a second request | pass mocked | pass mocked |
| 4 | Turn off is immediate: no dialog, one `{enabled:false}`, Off | a confirmation on the safe direction | pass mocked | pass mocked |
| 5 | System integration and a retired integration with the flag off: no card (L4). A retired one with the flag still on keeps the card with Turn off only (#5b) | the toggle on the system integration | pass mocked | pass mocked |
| 6 | Attempt list and detail: "Approved automatically" for an automatic approval, the plain status for an explicit one and for a denial | the label on an explicit approval | pass mocked | pass mocked |
| 7 | 1024×768: no horizontal scroll; no equal-exposure or phishing-resistance wording in the card | "as safe as", "phishing-resistant" | pass mocked | pass mocked |

## Content re-evaluation

Kept: the existing status badge, the integration record layout. Added: one card between the details and the enrollments, one badge label. Hidden: the card on the system integration (L4) and on a retired integration. Per D2 of the brief there is no enrollment-level status: the opt-in lives on the phone. The off direction needs no confirmation (kill switch, §17). The "forget all browsers" control belongs to the integrating application; the card says so and does not pretend to check it.

## Verdict

Mocked walk run locally on the PR head: EN and FR pass. Marc confirms the verdict.
