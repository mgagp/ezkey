---
name: monthly-digest
description: Distills a calendar month of Git activity into a structured monthly digest published in the ezkey.org monthly-digests lane (index excerpt + detailed page). Commits are the central signal; a short optional note may cover significant unfinished work and issue themes. Use when the operator asks for the monthly digest / monthly activity recap.
disable-model-invocation: true
---
# Monthly Digest

## Purpose

Turn one calendar month of repository Git history into a short, distilled activity digest —
an executive summary plus a breakdown by subject — and publish it on ezkey.org in the unified
**Monthly digests** lane. The value is comparable month-over-month signal, not an exhaustive
changelog. Commits on the working branch stay the central signal (*work done*). A short optional
note may also name significant unfinished work and the themes of issues opened or triaged that
month, when an outside reader would remember the product intention. That note stays inside the
same digest and inside the word budget below.

## Boundary contract

- **Enter when:** the operator asks for the monthly digest / monthly activity recap, or a
  calendar month has closed and a recap is wanted.
- **Exit when:** the maintainer's recollection pass is folded into the draft, the bilingual pages
  and the index, RSS, and sitemap edits are in the digest PR, and the word count is at or under
  the cap.
- **Call next:** Communication / editorial review of the public copy, then the Cloudflare
  preview for the maintainer's final reading. Production waits for the maintainer's explicit go.
- **Not needed when:** the operator wants a product-facing **versioned** release note (use
  `changelog.html` when that lane carries real content).

## Input

- The target month (default: the most recently completed calendar month).
- Repository Git history for that window on the working branch — the central signal.
- Pull requests and issues in the same window, used only for the optional **Still in motion**
  note. Leave Dependabot and routine hygiene out of that note.
- Optional enrichment: `I-*` / `TB-*` artifacts closed during the month, for naming a program
  in plain language. Those codes never appear in the public copy.
- Template: `sites/ezkey-org-editorial/templates/monthly-digest.template.md`.
- The word budget and the unfinished-work rules below.
- The maintainer's remarks on the first draft, given in conversation (see **Recollection pass**).

## Output

- A draft at `sites/ezkey-org-editorial/fr/draft-monthly-digest-YYYY-MM.md`
  (body authored in English first, with a French reading copy at the end, draft only).
- Published bilingual HTML detail pages: `sites/ezkey-org/monthly-digest-YYYY-MM.html` (EN) and
  `sites/ezkey-org/fr/monthly-digest-YYYY-MM.html` (FR).
- **Index excerpt** (draft section in the markdown file; published into the matching
  `<li class="digest-entry" id="digest-YYYY-MM">` on `monthly-digest.html` and
  `fr/monthly-digest.html`, plus RSS mirrors).
- One new digest entry at the **top** of the index lists (newest first).
- Detail page URLs added to `sitemap.xml`.

## Procedure

Alongside the public digest, update the [internal milestone capacity review](../../../product-docs/global/backlog/milestone-capacity.md#monthly-capacity-review)
using the same Toronto window and the delivery evidence for each selected outcome.

1. **Fix the window.** Determine `YYYY-MM`. The range is the calendar month in
   **America/Toronto**: from 00:00 on the 1st through 00:00 on the 1st of the next month. Pass
   absolute instants to `git` and to the GitHub API. GitHub day qualifiers such as
   `created:YYYY-MM-DD` are UTC dates and drop the last evening of the month in Toronto; bound
   the search with `created:>=START created:<END`, where START and END are those midnights in
   UTC. Toronto is UTC-5 on standard time and UTC-4 on daylight time (a November midnight is
   05:00Z; a July midnight is 04:00Z). Compute the offset at each midnight.
2. **Pull the raw commit signal** (central), always with `--no-merges`, using the instants from
   step 1:
   - Subjects/volume: `git log --no-merges --since="START" --until="END" --pretty="%h %s"`
   - Per-path footprint: `git log --no-merges --since="START" --until="END" --pretty="%s" -- <path>`
   - Optional shape: `git shortlog -sn --no-merges --since="START" --until="END"`
   - Path-scoped counts still overlap when one commit touches several areas; read them as a
     qualitative footprint for the trend sentence, not exact totals.
   - A pull request merged before the window end is already in this signal. Leave it out of
     any second list.
   - `--since` / `--until` filter by commit date. A commit dated inside the window can still
     be absent from the working branch at the window end, when the merge lands later. That
     work has not landed for the month. See **Ongoing work**.
3. **Pull the secondary signals** only for the optional **Still in motion** block. Same Toronto
   instants. List pull requests and issues created in the window; for triage, also look at
   issues closed in the window. Classify open, merged, and closed as of the window end, not as
   of the day you write, and not by commit date alone. Recompute the figures at writing time.
   Details under **Ongoing work**.
4. **Map commits to subject buckets by path** (see palette below) and gauge where the energy went.
   The proportion across buckets drives the "In short" trend sentence. **Still in motion** is
   not a palette bucket.
5. **Distill, do not dump.** Write the executive summary, then 1-3 sentences per *active* bucket.
   The optional block is at most 2-4 sentences. Cite at most a few concrete milestones. Never
   list commits, pull requests, or issues line by line. Stay inside the **word budget**.
6. **Write the index excerpt** (see rules below) — a tighter version of "In short" for the hub page.
7. **Instantiate the template** into the draft path above; author in English first. Place
   **Still in motion** after "In short" and before the subject palette.
8. **Omit empty sections** — only render buckets that saw real activity, and omit **Still in
   motion** when nothing qualifies. Keep the palette order so months stay comparable.
9. **Stop for the first reading.** Give the maintainer the first draft as text, in the language
   they work in. No HTML, no index edit, and no preview yet. Wait for their remarks.
10. **Fold the remarks in** as described under **Recollection pass**. If the first draft was written
    before the month closed, rerun steps 2 and 3 now and correct what changed.
11. **Build the pages bilingually:** create EN + FR HTML for the detailed digest; prepend the
    index entry on `monthly-digest.html` and `fr/monthly-digest.html`; add matching RSS `<item>` at the top of
    [`monthly-digest.rss`](../../../sites/ezkey-org/monthly-digest.rss) and
    [`fr/monthly-digest.rss`](../../../sites/ezkey-org/fr/monthly-digest.rss); add detail URLs to
    `sitemap.xml`. On the first digest published under the ongoing-work rule, update the index
    lede (EN and FR) as described under **Monthly digests index**, and align the one-line
    description in `sites/ezkey-org/README.md` (it still says the months are Git-distilled only).
    Leave already published detail pages as they are.
12. **Hand off.** Stop once the pages are in the digest PR. Coordination routes Communication /
    editorial review of the public copy, then a Cloudflare preview
    (`scripts/cloudflare/deploy-ezkey-org-preview.sh`) for the maintainer's final reading.
    Production (`scripts/cloudflare/deploy-ezkey-org-production.sh`) waits for the maintainer's
    explicit go. This ritual publishes ezkey.org only.

## Index excerpt rules

- **Length:** one short sentence or two (typically under ~30 words). No bullet lists.
- **Source:** derived from the detailed digest's "In short" block — same facts, tighter prose.
- **No month prefix:** do **not** open with "A distilled digest of [Month]:" (EN) or
  "Un sommaire distillé de [month]:" (FR). The month already appears in `.digest-date`; go
  straight to the substance (e.g. *"A more useful admin console, …"* not *"A distilled digest of
  June: a more useful admin console, …"*).
- **Tone:** sober, outward-facing, momentum and context.
- **Unfinished work:** mention it in the excerpt only when it is the month's main point.
  Otherwise the excerpt stays a tighter "In short".
- **Index HTML pattern** (months with a full digest):
  - Month label in `.digest-date`
  - Title as link (`.digest-title`) → `/monthly-digest-YYYY-MM.html` (EN) /
    `/fr/monthly-digest-YYYY-MM.html` (FR)
  - Excerpt in `.digest-text`
- **RSS:** mirror the excerpt in the matching `<item>` description; link to the detail page URL.
- **Legacy index-only months:** older hand-written entries (Feb–Apr 2026 and earlier without a
  digest page) keep their paragraph on the index with an optional type pill; do not rewrite unless
  the operator asks. Retrofill later by running this skill for those months.

## Monthly digests index (single page)

- **One index only:** `/monthly-digest.html` and `/fr/monthly-digest.html` — no monthly archive
  pages under `monthly-digest/YYYY-MM/`.
- **Content:** monthly distilled activity digests (detail pages when published) plus legacy
  index-only milestone paragraphs for months not yet retrofilled. Commits on the working branch
  are the center. From the November 2026 digest on, the optional **Still in motion** note may
  add significant unfinished work and issue themes. Leave already published months unchanged.
- **Ordering:** newest month first.
- **Page intro:** state that these are monthly distilled looks at project activity — not
  day-by-day reflections. When the first digest under the ongoing-work rule is published,
  replace the "from Git history" claim in the EN and FR index ledes. Keep the existing link to
  long-form articles. Proposed EN lede, unless the operator adjusts it: "Newest first. Each
  month, a distilled look at where the work went — what landed in Git, by subject, and a short
  note when something important is still in motion. Kept separate from long-form articles."
  French mirror, with named HTML entities in the page: "Les plus r&eacute;cents en premier.
  Chaque mois, un regard distill&eacute; sur o&ugrave; le travail est all&eacute; — ce qui a
  atterri dans Git, par sujet, et une note br&egrave;ve quand quelque chose d'important est
  encore en cours. &Agrave; part des articles longs."

## Subject palette (path -> bucket)

| Bucket | Typical paths |
| --- | --- |
| Documentation & methodology | `product-docs/`, `docs/` |
| Code hygiene | dependency bumps, `.cursor/`, `.github/`, tooling configs, React Doctor, mobile upgrades |
| Admin UI | `ezkey-admin-ui/` |
| Mobile app | `ezkey_mobile/` |
| Backend & API contracts | `ezkey-core*/`, `ezkey-*-api/`, `specs/`, `bruno/` |
| The rest | `ezkey-sdk/`, `ezkey-tests/`, `docker/`, `sites/ezkey-org/`, audit/integrity code |

## Product-intention pass

Applied since the September 2026 digest (#635); recorded here on 2026-11-01 (Marc) because dense,
technical months drowned the reader.

- **Tell the month as product progression.** Before writing sections, name the one or two product
  intentions the month served (e.g. "make the alpha safe to try", "get testers onto the app") and
  let "In short" and the title carry them. Buckets then show how each area served those intentions.
- **Ask "what changed for whom?"** for every sentence: an operator, a tester, an integrator, an
  evaluator reading the site. If no reader is affected, it is maintenance — fold it into one
  clause or drop it.
- **Fewer, clearer items.** At most three ideas per section; pick the ones a reader would remember.
  Volume (dozens of log-hardening or dependency PRs) becomes one sentence about the guarantee.
- **Readable by a curious non-specialist.** Name industry tools as landmarks, but explain the
  benefit in plain words; no protocol field names, config keys or class names.
- **Unfinished work stays in its block.** "In short" and the buckets still answer what merged
  before the window end, for whom. Work not merged by then, and issue themes, go only in
  **Still in motion**, and only when they serve the same one or two product intentions.

## Recollection pass

Recorded 2026-12-31 (Marc). Applies from the December 2026 digest onward. Git shows what landed.
It does not show what the maintainer weighed, noticed, or read that month. Reading the first draft
brings those thoughts back, and this pass puts them into the text.

1. **Collect.** The remarks come from the maintainer only, after they read the first draft. Do not
   guess them, and do not write a memory or an opinion they did not give.
2. **Check each remark by its nature.**
   - *A decision or a fact about the project:* check it against the repository. If they disagree,
     tell the maintainer before writing. A decision the repository does not record yet also goes
     to its owning document.
   - *An impression:* keep it as the maintainer's view, never as a measured result.
   - *Something from the wider field:* confirm it with a public source and its date. One clause is
     usually enough, tied to what it changed for Ezkey.
3. **Place it.** Put the remark in the section it explains, in the digest's own voice. Do not add a
   section for remarks, except the signed note in step 5. Use only what helps an outside reader; not every remark has to appear.
4. **Keep the proportion.** The word cap still holds. When a remark needs room, cut the weakest
   sentence of the first draft. Keep the English and French versions in step.
5. **Signed note, only on request.** When the maintainer dictates a personal text and asks for it
   as its own section, place it before "In short", in the first person and signed. Keep their
   words, order the ideas, cut repetition, and link an article that already makes the point. It
   sits outside the word cap; the digest itself stays under it. First used for December 2026, as a
   year-end note.
6. **Name the gaps.** Compare the remarks with the product intent, the design principles and the
   agent rules. Report any difference to the maintainer; do not change those documents or soften
   the text to hide it.
7. **Report back.** Tell the maintainer, in conversation, where each remark went and which ones
   were left out, with the reason. The repository is public: a remark left out because it is
   private is not written in the draft, its source note, or the PR.

## Word budget

Recorded 2026-12-01 (Marc). Past published months are the upper bound, not the target.

Count whitespace-separated words in the text inside the published `<article>`, after stripping
tags and decoding HTML entities. That is the count behind the figures below: meta line, eyebrow,
title, tagline, sections, closing, and the short sibling links at the bottom of `<article>`.
Page navigation and the footer sit outside `<article>` and do not count. The index excerpt has
its own rule (typically under ~30 words) and is not part of this count.

Through the October 2026 digest, English runs from 420 words (February) to 817 (August); the
median is 635.5. French runs from 520 to 1008; the median is 755. October 2026 is 641 English /
778 French, already close to three minutes at about 220 words a minute. The two-minute read
sits under that median.

- **Target:** about **400** English words / **480** French words (about two minutes).
- **Hard cap:** **500** English / **600** French. Stay at or under the cap.
- **First draft:** stay near the target. The room up to the cap is for the recollection pass.
- The higher French budget is room for the same sentences, not for new ideas.
- If **Still in motion** would push the digest over the cap, shorten the subject buckets.
  Keep that note to 2-4 sentences. Do not open a second, longer section to make room.

## Ongoing work (WIP and issues)

Recorded 2026-12-01 (Marc). Applies from the November 2026 digest onward. The product-intention
pass above stays the tone compass.

Ezkey is a solo, AI-first lab, and product intention lives in the repository and in GitHub
issues, so the digest may briefly show intention that has not landed yet. The public page
states that intention. It does not argue the point.

Two secondary signals, and only when an outside reader would remember the product intention:

1. **Unmerged work**, judged at the window end. Significant pull requests opened in the window
   that are still open when it closes, including drafts. Also notable work opened in the window
   and closed without a merge before the window ends (for example a research draft that was
   not adopted). Use the closed-without-merge case rarely: one clause, and only when leaving
   it out would hide a product intention. Always say that it is work in progress, or that it
   was not merged and not adopted.
2. **Issue themes.** Issues created in the window, and issues triaged in the window when the
   triage is itself a product decision (taken up, deferred, or dropped). A few themes, in
   prose. A theme whose work merged before the window end belongs in the matching subject
   bucket, not again here.

**Not merged at the window end.** Recorded 2026-12-01 (Marc). Work that was not on the working
branch when the window closed is in motion, even when its commits are dated inside the window.
`git log --since` / `--until` will still list those commits. Put that work in **Still in
motion**, including when it merged the next day, and say when it landed if that day is known.
Do not also tell it as done in a subject bucket, the index excerpt, or the page description.

Leave Dependabot, dependency bumps, and routine hygiene out of this note. Pull requests merged
before the window end stay in the commit signal; do not narrate them a second time.

**Where it goes.** One optional block titled **Still in motion** (French heading **Encore en
cours**), after "In short" and before the subject palette. Two to four sentences. Omit the
block when nothing qualifies — the same rule as an empty bucket. **Where this is heading**
stays a forward look and does not repeat this block. The block is not a palette bucket and
does not change palette order.

Issue numbers, pull-request numbers, and internal codes stay out of the public copy
(Distillation rules).

## Distillation rules

- One executive paragraph that states the dominant theme(s) and the month's rhythm.
- Aggregate by subject; translate volume into a qualitative trend, not raw counts.
- **State architectural intent and operational guarantees before internal mechanics (Polarity Inversion).**
  - Lead with the operator benefit, security boundary, or system guarantee rather than the modified file, script, or config flag.
  - *Avoid:* "Broad exceptions were banned and script wrappers were deleted."
  - *Prefer:* "To improve failure transparency and contract resilience, broad exception catching was prohibited across modules, backed by dedicated error-boundary tests."
- **Summarize the nature and intent of the work, not internal tracking notations.** The activity
  narrative (what changed and why it matters to a reader) wins over internal milestone bookkeeping.
  Translate or drop notations that do not communicate on their own:
  - **Strictly drop internal tokens:** Drop tier labels (`Tier A/B`), wave/cluster codenames (`Wave B`),
    security-finding IDs (`SEC-001`), methodology codes (`TB-*`, `I-*`, `ADR-*`), issue/PR numbers (`#251`),
    and HTTP status codes (`202 Accepted`).
  - **Explicitly name recognized industry technologies & features:** Do not confuse internal tracking
    jargon with industry-standard tooling. Explicitly naming established frameworks, tools, and platform
    features (**Cloudflare Schema Validation**, **Bruno**, **Google Tink**, **Spring Boot**, **Checkstyle**,
    **React Native**) provides credible, concrete landmarks for technical readers.
  - **Restate internal motion as plain meaning:** e.g. `Tier A/B list enrichment` →
    *"lists and detail screens now show meaningful names and context instead of bare identifiers"*;
    `Wave B integrity cluster` → *"work began on letting operators verify the audit trail has not
    been tampered with"*.
- **Accurately interpret UI commits and asynchronous workflows:**
  - Do not mistake an in-progress or pending status label change for a missing or non-existent feature.
  - When commits adjust button labels or status indicators (e.g. *Pending*, *Draining*, *In progress*), verify
    whether the UI is reflecting an active asynchronous background process before concluding a capability is
    unreleased.
- **Sober, precise framing on compliance & governance:**
  - Frame compliance/governance refactorings (such as SOC 2 posture) as grounding aspirational planning into
    sober statements of real operational discipline—never as correcting an untrue past claim or attestation.
- **Sentence rhythm and pacing:**
  - Avoid dense run-on sentences packing 4+ disparate ideas. Limit sentences to 1-2 subordinate clauses.
  - Aim for 2-3 clear sentences per active section: (1) core theme/intent, (2) concrete architectural guarantee/impact,
    (3) secondary maintenance or stabilization.
- Sober, factual tone; no inflated or marketing language; honest about scope and quiet months.
- English canonical, then a faithful French mirror — do not invent content in either locale.
- **Natural French & international technical vocabulary:**
  - Avoid awkward calques of English idioms (*blast radius* → *périmètre d'exposition* / *moindre privilège*;
    *subtraction* → *épuration* / *simplification radicale*).
  - Use natural, international French phrasing; avoid Franco-French administrative terms not universally
    used across the Francophonie (e.g. use *démarche de normalisation* or *certification*, not *labellisation*).
  - Use **`framework`** (not *cadriciel* or *cadre applicatif*).
- **French HTML accents use named HTML entities** (`&eacute;`, `&egrave;`, `&agrave;`, `&ccedil;`,
  `&ocirc;`, ...), never raw accented characters. This is a deliberate convention adopted after
  repeated UTF-8 handling problems: verbose but infallible across the toolchain. Match the existing
  published French digests.

## Detail page conventions

- **Slug:** `monthly-digest-YYYY-MM.html` (same filename under `fr/`).
- **Meta line:** `Monthly digest · <Month> <Year>` (FR: `Sommaire mensuel · <Month> <Year>`).
- **Nav back-link:** `/monthly-digest.html` (EN) / `/fr/monthly-digest.html` (FR).

## Rule

This is a distilled digest, never a commit log, a pull-request log, or an issue catalog. If a
month was quiet, say so plainly and keep it short; do not pad with empty sections to look
productive. Unmerged work and issue themes, when they appear, stay inside the word budget and
inside **Still in motion**.

## Related documents

- `sites/ezkey-org/AGENTS.md` § *Monthly digests*
- `sites/ezkey-org-editorial/templates/monthly-digest.template.md`
