# UI Walk Gate — `WALK-2026-12-10-reenroll-revoked-1788`

Canon: [`../../../templates/ui-walk-gate.template.md`](../../../templates/ui-walk-gate.template.md), [`../../ui-walk-done-gate.md`](../../ui-walk-done-gate.md).

## Metadata

- **ID:** `WALK-2026-12-10-reenroll-revoked-1788`
- **Owner (intention):** Interface gate
- **Walk executor:** Playwright with the mocked Admin API and a live Rootbeer HA run with Demo Device and Demo Login
- **Current walkable SHA / PR:** `5c9707b26`, PR #1789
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
| 8 | Submit body has source path, reason, changed fields, no expiry unless ticked; repeated Enter while pending sends one request | token, challenge or QR in the request; a second POST | pass mocked | pass mocked |
| 9 | Success closes the dialog, success toast, navigation to the new record | automatic email send | pass mocked | pass mocked |
| 10 | New record: Replaces link with the source name and the status badge | Replaces column in the list; the verb repeated in the value | pass mocked (`walk-1788-*-replaces-row.png`) | pass mocked (`walk-1788-*-replaces-row.png`) |
| 11 | Reminder on the new CREATED/BOUND record, exact text; gone once VERIFIED | the word "carte" | pass mocked | pass mocked |
| 12 | 409 name taken keeps the dialog and the fields | dialog closed or emptied | pass mocked | pass mocked |
| 13 | Twin pending and source-not-revoked use the curated messages, including FR, with no raw status | generic message only; English detail in FR | pass mocked | pass mocked |
| 14 | An integration missing from the list is loaded by id. Active: name, no warning, submit enabled. Inactive: warning, link, submit disabled. The enrollment's own operational flag is ignored. A failed load shows a distinct message and blocks submit (dialog unit test) | reading enrollment.operational; a false inactive warning on an active integration | pass mocked | pass mocked |
| 15 | A new source object while typing keeps the typed name (dialog unit U3); the walk keeps the typed name across the same-user lookup | reset | pass mocked | pass mocked |
| 16 | No contact: empty fields without error | contact error | pass mocked | pass mocked |
| 17 | List create stays blank, with select, Fill demo and the create title. A double click on list create sends one POST (`enrollment-user-id-940.walk.spec.ts`) | prefill from a record; a second POST | pass mocked | pass mocked |
| 18 | 1280×900 and 1024×768: card above the Danger Zone, no horizontal scroll. The reason stays above the optional deadline in the form. The short footer keeps Cancel and Re-enroll inside the viewport (`walk-1788-*-dialog-1280.png`, `walk-1788-*-dialog-1024.png`) | buttons below the fold; fields in the fixed footer | pass mocked | pass mocked |
| 19 | No forbidden term; no token in the DOM | the word "carte"; `enrollmentProofToken` | pass mocked | pass mocked |

## Composition

1280×900 and 1024×768, EN and FR: the card stays above the Danger Zone and the page does not scroll horizontally. The reason and optional deadline are in the form. Cancel and Re-enroll sit in the dialog footer, fully inside the viewport, and the submit button is associated with the form. Captures: `walk-1788-en-dialog-1280.png`, `walk-1788-fr-dialog-1280.png`, `walk-1788-en-dialog-1024.png`, `walk-1788-fr-dialog-1024.png`, `walk-1788-en-replaces-row.png`, `walk-1788-fr-replaces-row.png`.

## Content re-evaluation

Kept: the After revocation card text, Name, User ID and contacts. Adapted: the integration is read-only and, when the list does not contain it, loaded by id so its operational state and system flag come from that integration. The invitation deadline is not carried. The reason sits before the optional deadline in the form. The shared User ID warning renders the authorized server advisory. Hidden: "Fill demo", and reason presets are the re-enroll set only in this mode (#1788). Follow-up inventory for other business rules: #1800.

## Rootbeer results

- The HA Clean Start built and started the services from `5c3220bbd`. The mocked Playwright walk passed in EN and FR on that SHA.
- `EnrollmentRevocationSecurityTest` passed all three re-enrollment scenarios with zero skips. The source was revoked from CREATED, BOUND, and VERIFIED. The old bind token was refused before and after replacement. Concurrent replacement requests for one source returned one 201 and one 409. The audit points to the replacement and records the submitted reason.
- The live browser run signed in as `admin.docker` through Demo Device. It created, bound and verified a test enrollment, revoked it, then used **Re-enroll** on the Admin UI record. The new record retained the User ID, displayed the source link and reminder, and had a different QR and proof token. The reason ending with a tab returned 400. The replacement bound and verified on Demo Device. The reminder disappeared, and the reason and source ID were present in the new record's audit event.
- A dedicated Demo Login container used a test integration key and the same User ID. The pending request reached the replacement on Demo Device, approval succeeded, and Demo Login established the session. The test removed the dedicated container.
- `TenantCrossIsolationSecurityTest` passed T22 and T23 with zero skips. A different tenant and an unknown source got the same 404 after normalizing the echoed request ID. No replacement or source-linked failure audit row was created. The revoked system enrollment returned 403.
## Server and dialog follow-up

- Rootbeer HA was rebuilt with `5c9707b26`. The live browser displayed the server advisory for a User ID in use by another active, VERIFIED enrollment, then cleared it when the proposed User ID changed. Enter submitted the form. At 1024×768 the footer was 66 px high and the form viewport was 571 px high. Demo Device verification and Demo Login approval passed again on this build.
- The EN and FR mocked walks passed on the updated interface. Repeated Enter while the request is pending sends one request.

## Pixel via Maestro

- On the Pixel 7 Pro with Ezkey Debug, the disposable original enrollment verified through the JSON entry and the Rootbeer HTTPS ngrok tunnel. The operator revoked that source and submitted a replacement from Admin UI with Enter. The replacement verified through the same JSON path and retained its link to the source.
- With the Rootbeer trust zone expanded, Maestro saw the inactive notice after **Check pending**, confirmed removal of the original test row, and verified that it was gone. The replacement approved a challenge started by User ID. The Rootbeer database recorded `ACCEPTED` on the replacement.
- The three device steps were checked across separate runs. The first enrollment had already reached VERIFIED when Maestro could not find its row under the collapsed trust zone. The final acceptance was checked independently because the Windows launcher did not preserve the overall Playwright summary. This exercise used the QR payload as JSON. Optical camera scanning was outside the run. The new Maestro flows affect Android tests only.
