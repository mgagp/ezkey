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
| 2 | No card or button on CREATED, BOUND, VERIFIED, EXPIRED, INVALID | disabled button visible | pass mocked | pass mocked |
| 3 | REVOKED system enrollment: no button | button or card | pass mocked | pass mocked |
| 4 | Dialog title Re-enroll, subtitle with source id and name, integration as text from the record even when the list omits it | integration select; Fill demo | pass mocked | pass mocked |
| 5 | Prefill Name, User ID, email, phone; name extra under the Name field and before User ID; invitation expiry unchecked | source expiry carried; name extra under User ID | pass mocked (`walk-1788-*-dialog-1280.png`) | pass mocked (`walk-1788-*-dialog-1280.png`) |
| 6 | Empty reason disables submit; 1–9 chars shows the 10-character message; 10 enables | submit without reason | pass mocked (disabled until 10) | pass mocked (disabled until 10) |
| 7 | Cleared name errors; name maxlength 64 and User ID maxlength 255 | overflow accepted | pass mocked | pass mocked |
| 8 | Submit body has source path, reason, changed fields, no expiry unless ticked; a double click sends one request | token, challenge or QR in the request; a second POST | pass mocked | pass mocked |
| 9 | Success closes the dialog, success toast, navigation to the new record | automatic email send | pass mocked | pass mocked |
| 10 | New record: Replaces link with the source name and the status badge | Replaces column in the list; the verb repeated in the value | pass mocked (`walk-1788-*-replaces-row.png`) | pass mocked (`walk-1788-*-replaces-row.png`) |
| 11 | Reminder on the new CREATED/BOUND record, exact text; gone once VERIFIED | the word "carte" | pass mocked | pass mocked |
| 12 | 409 name taken keeps the dialog and the fields | dialog closed or emptied | pass mocked | pass mocked |
| 13 | Twin pending and source-not-revoked use the curated messages, including FR, with no raw status | generic message only; English detail in FR | pass mocked | pass mocked |
| 14 | An integration missing from the list is loaded by id. Active: name, no warning, submit enabled. Inactive: warning, link, submit disabled. The enrollment's own operational flag is ignored. A failed load shows a distinct message and blocks submit (dialog unit test) | reading enrollment.operational; a false inactive warning on an active integration | pass mocked | pass mocked |
| 15 | A new source object while typing keeps the typed name (dialog unit U3); the walk keeps the typed name across the same-user lookup | reset | pass mocked | pass mocked |
| 16 | No contact: empty fields without error | contact error | pass mocked | pass mocked |
| 17 | List create stays blank, with select, Fill demo and the create title. A double click on list create sends one POST (`enrollment-user-id-940.walk.spec.ts`) | prefill from a record; a second POST | pass mocked | pass mocked |
| 18 | 1280×900 and 1024×768: card above the Danger Zone, no horizontal scroll. The reason stays above the optional deadline, and Cancel and Re-enroll are fully inside the viewport (`walk-1788-*-dialog-1280.png`, `walk-1788-*-dialog-1024.png`) | buttons below the fold; reason below the deadline | pass mocked | pass mocked |
| 19 | No forbidden term; no token in the DOM | the word "carte"; `enrollmentProofToken` | pass mocked | pass mocked |

## Composition

1280×900 and 1024×768, EN and FR: the card stays above the Danger Zone, the page does not scroll horizontally, and the re-enroll reason stays above the optional invitation deadline. Cancel and Re-enroll sit in the dialog footer, fully inside the viewport, while the identity fields scroll. Captures: `walk-1788-en-dialog-1280.png`, `walk-1788-fr-dialog-1280.png`, `walk-1788-en-dialog-1024.png`, `walk-1788-fr-dialog-1024.png`, `walk-1788-en-replaces-row.png`, `walk-1788-fr-replaces-row.png`.

## Content re-evaluation

Kept: the After revocation card text, Name, User ID and contacts. Adapted: the integration is read-only and, when the list does not contain it, loaded by id so its operational state and system flag come from that integration; the invitation deadline is not carried; the reason sits before that optional deadline, both in the dialog footer with the actions so they stay on screen at 1280×900 and 1024×768. Hidden: "Fill demo", and reason presets are the re-enroll set only in this mode. A warning shows when another active enrollment already uses the same User ID (#1788).

The mocked spec exercises the record card, the dialog, the request shape and the mocked error paths. Rows that need the phone (the reminder acted on a device) and a live stack (persistence of `replaces_enrollment_id`, Demo Login by User ID) stay for the Rootbeer walk (#1788).
