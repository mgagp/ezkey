# Handoff — Platform support floor quarterly review (template kickoff)

**Status:** `dormant` until **Next review due** on the canon (**2027-03**, then every 3 months, or earlier if operator asks; cadence set 2026-12-09, #1745)  
**Lane:** Mobile product hygiene  
**Policy canon:** [`ezkey_mobile/docs/MOBILE_ANDROID_PLATFORM_SUPPORT.md`](../../../../ezkey_mobile/docs/MOBILE_ANDROID_PLATFORM_SUPPORT.md) § Platform support floor — quarterly review

Use this prompt only when running the **quarterly** (or ad hoc) floor review — not for the initial
`minSdk` 31 bump.

---

## Operator intent

1. Refresh market + security-support inputs.
2. Re-run the inventory (what pins each floor, what a one-level raise would delete) for Android and iOS.
3. Confirm or adjust both floors; add a row to the canon's review log; update Next review due.
4. Open an issue per raise or per removal candidate; do not raise inside the review.

---

## Checklist (from canon)

1. Refresh Google Play / Android Studio distribution numbers, and Apple's iOS adoption figures.
2. Check Android Security Bulletin / EOL coverage for majors at/below the floor.
3. Re-check React Native / dependency `minSdk` constraints.
4. Decide: keep / raise / stage — update canon + Gradle in the same conversation if raising.
5. If raising: create an ephemeral implementation handoff following [`README.md`](README.md), then
   delete it after reinjecting durable decisions into the policy canon and recording PR evidence.

---

## Out of scope

- Implementing MOB-* crypto findings
- Routine Dependabot / doctor-curated passes

---

## Paste-ready starter message

```text
Platform support floor — quarterly review.

Read ezkey_mobile/docs/MOBILE_ANDROID_PLATFORM_SUPPORT.md and
product-docs/global/backlog/handoffs/HANDOFF-mobile-platform-support-quarterly-review.md.

Run the quarterly checklist. Propose keep vs raise with updated market/security notes.
Update the canon (and Next review due) only after I decide. Do not bump Gradle until I say so.
Do not create I-*/TB-* unless the change becomes a multi-sprint program.
```
