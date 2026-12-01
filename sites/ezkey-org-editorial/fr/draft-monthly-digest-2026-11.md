---
status: draft
audience: "Developers and maintainers following the project's month-over-month activity and direction"
planned_slug_en: "monthly-digest-2026-11.html"
planned_slug_fr: "monthly-digest-2026-11.html"
planned_canonical_en: "https://ezkey.org/monthly-digest-2026-11.html"
planned_canonical_fr: "https://ezkey.org/fr/monthly-digest-2026-11.html"
---

<!-- ezkey-org:exclude-start
Source window: America/Toronto [2026-11-01 00:00 EDT, 2026-12-01 00:00 EST),
absolute instants 2026-11-01T04:00:00Z .. 2026-12-01T05:00:00Z.
git log --no-merges on main: 410 commits, about 105 dependency bumps.
Product intentions: put the public alpha through a supervised security review and fix
what it found; make joining plainer (email invitations, reference login, no self-registration).
Still in motion at the window end (Marc, 2026-12-01: work not merged by then counts as in
motion even when its commits are dated inside the month). The phone release-identity proof
and the login waits that release the database connection had not merged; both landed on
1 December. The wait work (#1604) merged at 07:38 ET that day and is treated as not merged
at the window end. A proportionate redesign of login waits is paused by Marc before the
study starts. An open question asks what the phone-to-server protocol must freeze before
a first numbered release.
Left out of that block: backlog re-triage (internal), a research note closed without
merge (not this month's reader-facing intention), Dependabot, and routine hygiene.
Word count on the published article: see the HTML. No issue or PR numbers in the public copy.
ezkey-org:exclude-end -->

<!-- Meta line: "Monthly digest · November 2026" -->
<!-- Eyebrow label: "November 2026 in review" -->

# A supervised review, and a plainer way in

November put the public alpha through a supervised security review and made it plainer to invite someone in.

## In short

November served two intentions. The first was to put the public alpha through a supervised security review and fix what it found. The second was a plainer way in: invitations by email, and a reference login in place of the earlier demo app.

## Still in motion

At month end, two pieces of work had not yet merged: the proof that a phone release is the genuine app rather than a debug build, and login waits that release their database connection and cap how many run at once. Both landed on 1 December. Marc has paused a study of a simpler, proportionate design for those waits, to think it through before starting it. An open question asks what the phone-to-server protocol must freeze before a first numbered release.

## Documentation & methodology

The written security posture now matches what the review found and what was actually fixed. The community instance moved to PostgreSQL 19, and development and CI builds use it too.

## Code hygiene

Dependency updates continued in the background, mostly small patches in short passes.

## Admin UI

An administrator now has a page of their own, and creating an enrollment opens its record. Global Admins can step through alerts without losing the link to the audit record.

## Mobile app

A development install of the Android app now looks different from a release, and the enrollment screen names the server you are about to trust. The app gained a light theme and its own language setting. An iOS rebuild began with the same choices, Keychain-held secrets and the same cryptographic role as Android.

## Backend & API contracts

A login for an unknown name is now paced and shaped like a real one, so the answer does not hint at which names exist. Request bodies and page sizes now have hard ceilings. Evaluators no longer create their own tenant; an operator invites them, and the enrollment QR code can be sent by email through an SMTP connector.

## The rest worth mentioning

Demo Login, the reference sign-in, is built on the TypeScript SDK. The experimental Linux login module now also builds and runs its tests on macOS. The public site now sends a Content-Security-Policy, so the browser runs only the site's own code.

<!-- ezkey-org:exclude-start
Index excerpt — draft only; published into monthly-digest.html / RSS, NOT into the detail page HTML.
ezkey-org:exclude-end -->

## Index excerpt (draft only)

A supervised security review of the public alpha, and a plainer way in: email invitations, operators inviting evaluators, and a reference login.

## Index excerpt FR (draft only)

Une revue de sécurité supervisée de l'alpha publique, et une entrée plus simple : invitations par courriel, évaluateurs invités par un opérateur et une connexion de référence.
