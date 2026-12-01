# UI Walk Gate — `WALK-2026-11-30-enrollment-buckets-cap-1586`

Canon: [`../../../templates/ui-walk-gate.template.md`](../../../templates/ui-walk-gate.template.md), [`../../ui-walk-done-gate.md`](../../ui-walk-done-gate.md).

## Metadata

- **ID:** `WALK-2026-11-30-enrollment-buckets-cap-1586`
- **Interface gate filled by:** Coordination — Marc confirms
- **Walk executor:** scripted walk (`ezkey-admin-ui/e2e/walks/enrollment-buckets-cap-1586.walk.spec.ts`), run by a human; not run by the authoring session
- **Single walkable SHA / PR:** [#1586](https://github.com/mgagp/ezkey/pull/1586) (SHA recorded in the PR)
- **Created:** `2026-11-30`
- **Surface(s):** Admin UI: enrollment list status buckets (`/enrollments?bucket=…`, reached from the dashboard drill-down)

## Done (one line)

> Each enrollment status bucket reads at most 100 rows per status (the Admin API maximum), never asks for more, and warns in EN and FR when a status holds more rows than it shows.

## Stack

- Vite dev server, Admin API mocked with Playwright routes that serve at most 100 rows per page and the real `totalElements`.
- Session: Global Admin injected into `sessionStorage`.
- Re-run: `npm run test:walk -- --grep 1586` from `ezkey-admin-ui/`.

## Checklist

| # | Assert | Must NOT | Result EN | Result FR |
|---|--------|----------|-----------|-----------|
| 1 | Bucket with 0 rows: empty list | Truncation banner | | |
| 2 | Bucket with exactly 100 rows: rows listed | Truncation banner | | |
| 3 | Bucket with 101 rows: banner naming 100 | Silent truncation | | |
| 4 | Bucket with 650 rows (above the former 500 cap): banner, rows listed | Error page or 400 | | |
| 5 | Combined bucket (CREATED 40 + BOUND 101): banner | Silent truncation | | |
| 6 | Network: every enrollment list request has `size` ≤ 100 | A `size=500` request | | |

## Locales

- [ ] EN
- [ ] FR

## Out of scope (one line)

> Server-side pagination per bucket (P2 issue to come); the other list screens already use `size` ≤ 100.

## Verdict

- [ ] Pending the human run; Marc confirms.
