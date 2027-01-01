---
status: draft
audience: "Developers and maintainers following the project's month-over-month activity and direction"
planned_slug_en: "monthly-digest-YYYY-MM.html"
planned_slug_fr: "monthly-digest-YYYY-MM.html"
planned_canonical_en: "https://ezkey.org/monthly-digest-YYYY-MM.html"
planned_canonical_fr: "https://ezkey.org/fr/monthly-digest-YYYY-MM.html"
---

<!-- ezkey-org:exclude-start
TEMPLATE — monthly digest (distilled activity recap; commits are the central signal).

How to use this template:
- Copy it to sites/ezkey-org-editorial/fr/draft-monthly-digest-YYYY-MM.md
- Author the body in English first (canonical), then add a French reading copy at the end. The
  French page is built from that copy once the remarks are in.
- The first draft stops for the maintainer's reading. Their remarks are folded in before any HTML
  or preview (SKILL.md, "Recollection pass").
- This is a distilled SUMMARY, never a commit log, a pull-request log, or an issue catalog.
- Commits on the working branch are what landed. Significant unfinished work and issue themes
  go only in the optional "Still in motion" block (2-4 sentences), and only when an outside
  reader would remember the product intention. Omit that block when nothing qualifies.
- Omit any section that has no real content this month — never render empty sections.
- Keep the subject palette stable across months so readers can compare month over month,
  but only include the subjects that actually saw activity. "Still in motion" is not a
  palette bucket and sits after "In short", before the palette.
- Tone: sober, factual, concrete. No inflated or marketing language. Honest about scope.
- Polarity inversion: lead with architectural intent and operational guarantees rather than
  internal files or script names.
- Industry tech vs tracking jargon: drop internal codes (TB-*, SEC-*, #NNN), but explicitly
  name standard industry tools (Cloudflare Schema Validation, Bruno, Google Tink, Spring Boot).
- Discerning Git signals: do not mistake asynchronous progress states (Pending, Draining)
  for missing features.
- Pacing: 2-3 clear, readable sentences per section. Avoid packing 4+ ideas in one sentence.
- Word budget, counted as whitespace-separated words inside the published <article> (tags
  stripped, entities decoded; same method as the digests through October 2026): target about
  400 English / 480 French; hard cap 500 English / 600 French. Past months are the upper
  bound, not the target (longest: August 2026, 817 / 1008). The French room is for the same
  sentences, not new ideas. If "Still in motion" would break the cap, shorten the buckets.
- Index excerpt: one or two short sentences, typically under ~30 words.
- French mirror: avoid literal calques (e.g. blast radius -> perimetre d'exposition / moindre
  privilege); use international French (e.g. normalisation/certification, not labellisation);
  use named HTML entities (&eacute;, &egrave;, ...) in HTML outputs.
- Light section headers ARE allowed in the detailed digest HTML.

Subject palette (include only the active ones, in this order):
- Documentation & methodology
- Code hygiene (segment if useful: dependencies, React Doctor, mobile upgrades, tooling)
- Admin UI
- Mobile app
- Backend & API contracts
- The rest worth mentioning: SDK, test/Docker infrastructure, public site, security/integrity

See the procedure and distillation rules in .claude/skills/monthly-digest/SKILL.md
ezkey-org:exclude-end -->

<!-- Meta line rendered on the detail page: "Monthly digest · <Month> <Year>" -->
<!-- Eyebrow label: a 2-4 word theme for the month -->

# <Short evocative title capturing the month's dominant theme>

<One-line tagline summarizing the month in plain language.>

## In short

<2-4 sentences: the overall trend, where the energy went, the rhythm/intensity of the
month, and the one or two dominant subjects. This is the executive summary — a reader
should grasp the shape of the month from this block alone. What landed, for whom.
Unmerged work stays in the next block.>

## Still in motion

<Optional. French heading: "Encore en cours". 2-4 sentences, or omit this section.
Significant pull requests still open at month close, and — rarely — notable work opened
then closed without a merge, always qualified as work in progress or not adopted. Issue
themes opened or triaged in the month, never a catalog. Leave out Dependabot, dependency
bumps, and routine hygiene. No issue or PR numbers. Say what is unfinished, for whom, and
that it has not landed.>

## Documentation & methodology

<1-3 sentences. What moved in product-docs, methodology, design principles, or written
artifacts. Omit this section entirely if there was no meaningful activity.>

## Code hygiene

<1-3 sentences. Dependency upgrades, React Doctor passes, mobile stack upgrades, tooling
coherence across sub-projects. Segment only if the distinction adds signal. Omit if quiet.>

## Admin UI

<1-3 sentences. Operator-facing changes; keep the Global Admin vs Tenant Admin split in
mind when it matters. Omit if quiet.>

## Mobile app

<1-3 sentences. ezkey_mobile work. Omit if quiet.>

## Backend & API contracts

<1-3 sentences. Core domain, the three APIs, DTO/contract changes, generated specs,
Postman parity. Omit if quiet.>

## The rest worth mentioning

<Only if there was notable activity elsewhere: SDK, test/Docker infrastructure, public
site, security/integrity. One short line each. Omit the whole section if nothing qualifies.>

## Where this is heading

<Optional closing, 1-3 sentences. A trend you notice, an open question, or a tentative
direction for next month. Omit if the digest reads complete without it. This is a forward
look. It does not repeat "Still in motion".>

<!-- ezkey-org:exclude-start
Index excerpt — draft only; published into monthly-digest.html / RSS, NOT into the detail page HTML.
One short sentence or two, derived from "In short". Do NOT prefix with the month or "distilled digest" — the index already shows the month label.
ezkey-org:exclude-end -->

## Index excerpt (draft only)

<EN excerpt for monthly-digest.html — title link goes to detail page separately.>

## Index excerpt FR (draft only)

<FR mirror for fr/monthly-digest.html.>

## French reading copy (draft only)

<Faithful French mirror of the whole body, title included, in plain accented text. The HTML page
uses named entities.>
