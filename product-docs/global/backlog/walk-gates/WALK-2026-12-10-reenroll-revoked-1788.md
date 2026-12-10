# UI Walk Gate — `WALK-2026-12-10-reenroll-revoked-1788`

Canon: [`../../../templates/ui-walk-gate.template.md`](../../../templates/ui-walk-gate.template.md), [`../../ui-walk-done-gate.md`](../../ui-walk-done-gate.md).

## Metadata

- **ID:** `WALK-2026-12-10-reenroll-revoked-1788`
- **Owner (intention):** Interface gate
- **Walk executor:** mocked Admin API Playwright spec in this change; the Rootbeer Demo Device walk is separate
- **Single walkable SHA / PR:** this change, #1788
- **Created:** `2026-12-10`
- **Surface(s):** Admin UI enrollment record (`/enrollments/{id}`) and the shared create dialog
- **Issue:** [#1788](https://github.com/mgagp/ezkey/issues/1788)

## Done (one line)

> One SHA where a revoked application enrollment offers Re-enroll above the Danger Zone, the dialog freezes the four identity fields, and the new record shows the replaces link and the phone reminder, in EN and FR.

## Stack

- Admin UI Playwright project `walk-mocked`. Admin API mocked. No community host.
- Re-run: `ezkey-admin-ui/e2e/walks/reenroll-1788.walk.spec.ts`, `npm run test:walk -- --grep 1788` from `ezkey-admin-ui/`.

## Checklist

| # | Assert | Must NOT | Result EN | Result FR |
|---|--------|----------|-----------|-----------|
| 1 | REVOKED application record: After revocation card at the top of the right column, above the Danger Zone, with Re-enroll | button in the Danger Zone; red border on that card | pass mocked | pass mocked |
| 2 | No card or button on CREATED, BOUND, VERIFIED, EXPIRED, INVALID | disabled button visible | pass mocked for VERIFIED only | pass mocked for VERIFIED only |
| 3 | REVOKED system enrollment: no button | button or card | pass mocked | pass mocked |
| 4 | Dialog title Re-enroll, subtitle with source id and name, integration as text | integration select; Fill demo | pass mocked | pass mocked |
| 5 | Prefill Name, User ID, email, phone; invitation expiry unchecked | source expiry carried | pass mocked (name and expiry) | pass mocked (name and expiry) |
| 6 | Empty reason disables submit; 1–9 chars shows the 10-character message; 10 enables | submit without reason | pass mocked (disabled until 10) | pass mocked (disabled until 10) |
| 7 | Cleared name errors; 65-character name and 256-character User ID refused | overflow accepted | pending Rootbeer | pending Rootbeer |
| 8 | Submit body has source path, reason, changed fields, no expiry unless ticked | token, challenge or QR in the request | pass mocked | pass mocked |
| 9 | Success closes the dialog, success toast, navigation to the new record | automatic email send | pending Rootbeer | pending Rootbeer |
| 10 | New record: Replaces link and source badge | Replaces column in the list | pending Rootbeer | pending Rootbeer |
| 11 | Reminder on the new CREATED/BOUND record, exact text; gone once VERIFIED | the word "carte" | pass mocked (reminder and link) | pass mocked (reminder and link) |
| 12 | 409 name taken keeps the dialog and the fields | dialog closed or emptied | pending Rootbeer | pending Rootbeer |
| 13 | Twin pending and source-not-revoked use their messages | generic message only | pending Rootbeer | pending Rootbeer |
| 14 | Inactive integration: warning, link, submit disabled, no request | error only after submit | pending Rootbeer | pending Rootbeer |
| 15 | Refresh while typing keeps typed values | reset | pending Rootbeer | pending Rootbeer |
| 16 | No contact: empty fields without error | contact error | pending Rootbeer | pending Rootbeer |
| 17 | List create stays blank, with select, Fill demo and the create title | prefill from a record | pending Rootbeer | pending Rootbeer |
| 18 | 1280 px and 1024 px: card above the Danger Zone, no horizontal scroll | text repeating the revoked banner | pending Rootbeer | pending Rootbeer |
| 19 | No forbidden term; no token in the DOM | | pending Rootbeer | pending Rootbeer |

The mocked spec in this change exercises the record card, the dialog and the request shape. Rows that need the Demo Device and a live stack stay pending for the Rootbeer walk (#1788).
