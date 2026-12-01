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
Product intentions: let the public alpha withstand a supervised security review;
make joining plainer (email invitation, reference login, no self-registration).
Still in motion at the window end, kept because an outside reader would remember it:
release-identity proof for the phone app was not merged (landed later on 1 Dec, outside
this commit window); a proportionate redesign of login waits is only a study;
what must freeze before a first public version, including a public Play listing, is open.
Left out of that block: backlog re-triage (internal), a research note closed without
merge (not this month's reader-facing intention), Dependabot, and routine hygiene.
Word count on the published article: see the HTML. No issue or PR numbers in the public copy.
ezkey-org:exclude-end -->

<!-- Meta line: "Monthly digest · November 2026" -->
<!-- Eyebrow label: "November 2026 in review" -->

# A supervised review, and a plainer way in

November put the public alpha through a supervised security review and made it plainer to invite someone in.

## In short

November served two intentions. The first was to let the public alpha withstand a supervised security review. The second was a plainer way in: someone can be invited by email, and a reference login replaced the earlier demo app.

## Still in motion

Three things were unfinished when November ended. The proof that a release build of the phone app is the genuine app, not a debug build with the same name, had not been merged. A calmer redesign of login waits was only a study and was not adopted, and what must be frozen before a first public version, including a Google Play listing, was still open.

## Documentation & methodology

The written security posture was brought in line with what the review found and what was actually fixed. The community instance's move to PostgreSQL 19 was recorded as done, and development builds use that version too.

## Code hygiene

Dependency updates continued in the background, mostly small patches in short passes. Automated checks treat a long login wait as slow on purpose, so a healthy wait is not marked as a failure.

## Admin UI

Administrators and enrollments now open on their own page, and creating one lands there. Global Admins can step through alerts without losing the link to the audit record.

## Mobile app

A development install of the Android app now looks different from a release, and the enrollment screen names the server you are about to trust. The app gained a light theme and its own language, and an iOS line began with those choices, secrets in the Keychain, and the same cryptographic role as Android.

## Backend & API contracts

Login waits let go of their database connection while they pause, and too many at once are turned away so one client cannot exhaust the pool. A login for an unknown name is paced and shaped like a real one, and a request now has a hard ceiling on its size and on how many rows it may ask for. Evaluators no longer create their own tenant; an operator invites them. A promise that every audit record arrives is not made.

## The rest worth mentioning

Demo Login is that reference sign-in, on the TypeScript SDK. An experimental Linux login module gained a portable build. The public site now tells the browser to run only the site's own code, with a Content-Security-Policy.

<!-- ezkey-org:exclude-start
Index excerpt — draft only; published into monthly-digest.html / RSS, NOT into the detail page HTML.
ezkey-org:exclude-end -->

## Index excerpt (draft only)

A supervised security review of the alpha, login waits that release the database, and a plainer way in by email and a reference login.

## Index excerpt FR (draft only)

Une revue de sécurité supervisée de l'alpha, des attentes de connexion qui libèrent la base, et une entrée plus simple par courriel et une connexion de référence.
