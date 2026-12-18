# Ezkey.org static site — Agent notes

For agents working in **`sites/ezkey-org/`** (public landing page, mini blog copy, static assets) and for **Cloudflare Pages** operations that serve this content at **ezkey.org**.

For repo-wide rules (Maven, Java, etc.), see **[../../AGENTS.md](../../AGENTS.md)**. For Cloudflare workflow and time horizons, see **[../../docs/cloudflare/ezkey-org-site.md](../../docs/cloudflare/ezkey-org-site.md)** and **[../../docs/cloudflare/README.md](../../docs/cloudflare/README.md)**.

---

## What this folder is

- **Source of truth in git:** static HTML/CSS under this directory — no bundler. **English** default locale; **French** under `fr/`.
- **API portal (first cut):** public API portal under [`api-docs.html`](api-docs.html) / [`fr/api-docs.html`](fr/api-docs.html) with per-API pages [`admin-api-reference.html`](admin-api-reference.html), [`auth-api-reference.html`](auth-api-reference.html), [`integration-api-reference.html`](integration-api-reference.html) and their French mirrors under `fr/`. Static OpenAPI JSON assets live under [`api-specs/`](api-specs/) as **committed physical copies** of `specs/` (refresh with `./scripts/sync-ezkey-org-api-specs.sh`; CI drift gate `./scripts/check-ezkey-org-api-specs.sh` — see [#977](https://github.com/mgagp/ezkey/issues/977)).
- **ReDoc CE dependency posture:** use the official Redocly standalone bundle with an **explicit pinned version**, not the floating `latest` alias. Current pinned version: **`v2.5.2`**.
- **ReDoc CE re-evaluation rule:** do **not** rotate versions on a calendar just to stay “current”. Re-evaluate only on one of three triggers: (1) security / availability / CDN-trust issue, (2) rendering or compatibility problem that affects the portal, or (3) explicit decision to revisit renderer posture (for example self-hosting or replacement). When triggered: pin explicit version -> preview -> human visual validation -> production.
- **French API portal posture:** localize the **portal shell** (navigation, summary, guidance) in French. Do **not** hand-translate generated OpenAPI annotation text in the site pages; the detailed spec content may remain in the source-language generated artifacts unless a dedicated contract-localization effort is explicitly approved.
- **Landing pages (compact):** [`index.html`](index.html) (en), [`fr/index.html`](fr/index.html) (fr) — hero, pillars, primary navigation, evaluation CTAs (run locally, docs, trust), and secondary links into product writing. They are **not** the archive for updates or articles.
- **Trust / diligence (short):** [`trust.html`](trust.html) / [`fr/trust.html`](fr/trust.html) — plain-language trust model, disclosure posture, security reporting (`security@ezkey.org`), and pointers to the **public** GitHub repository plus on-site evaluation pages.
- **Source & evaluation hub:** [`source-and-evaluation.html`](source-and-evaluation.html) / [`fr/source-and-evaluation.html`](fr/source-and-evaluation.html) — public MIT repo (`https://github.com/mgagp/ezkey`), alpha status, docs and **Run locally** (clean-start); anchors `#documentation` and `#run-locally` are the nav targets for **Docs** / **Run locally**.
- **Monthly digests (reverse chronological):** [`monthly-digest.html`](monthly-digest.html) / [`fr/monthly-digest.html`](fr/monthly-digest.html) — distilled month-by-month activity. Commits on the working branch are the central signal; from the November 2026 digest on, a short optional note may name significant unfinished work and issue themes. Still a distilled summary, not a log. Optional type pill on legacy index-only entries. Full months link to detail pages (`monthly-digest-YYYY-MM.html`). Cross-links to the changelog page, which points at `CHANGELOG.md` and GitHub Releases.
- **Guides & walkthroughs hub:** [`guides.html`](guides.html) / [`fr/guides.html`](fr/guides.html) — dedicated hub for evaluator-oriented step-by-step content (community guided tour, upcoming guides). Linked from the primary nav as **Guides**.
- **Articles & notes index:** [`articles.html`](articles.html) / [`fr/articles.html`](fr/articles.html) — three labeled sections: **About Ezkey** (product-explaining content, newest first), **Craft & engineering** (independent essays, newest first), and **Lab papers** (pointer card into `/lab.html` / `/fr/labo.html`). No longer contains a guides lane.
- **Changelog pointer:** [`changelog.html`](changelog.html) / [`fr/changelog.html`](fr/changelog.html) — points at the repository [`CHANGELOG.md`](../../CHANGELOG.md) and at GitHub Releases. It does not host a second copy of the notes. **Not** listed on the primary navigation of the landing page or content hubs; the changelog page itself repeats full nav **plus** a contextual “Changelog” / “Notes de version” item with `aria-current="page"`. Discoverable by URL and from copy on **Monthly digests**.
- **Discovery & sharing (static):** [`sitemap.xml`](sitemap.xml) and [`robots.txt`](robots.txt) at the site root; [`monthly-digest.rss`](monthly-digest.rss) / [`fr/monthly-digest.rss`](fr/monthly-digest.rss) mirror the monthly digest entries (newest items first in the feed). All published `*.html` pages include **Open Graph** and **Twitter Card** meta tags (`og:*`, `twitter:*`), using `https://ezkey.org/social-preview.png` (1280×640) as the share image; its source and regeneration steps are in [`docs/branding/README.md`](../../docs/branding/README.md).
- **Logo / hero signature:** landing and inner hub pages reuse the same gradient, floating logo treatment, and particle background as before (`<img src="/logo.svg">` on published pages).
- **Response headers:** [`_headers`](_headers) is part of the Wrangler upload (CSP, `nosniff`, referrer policy, `X-Frame-Options`, `Permissions-Policy`, HSTS). Do not hand-edit a second copy elsewhere. `style-src` allows `'unsafe-inline'` because pages keep inline CSS and ReDoc CE injects styles. Scripts do not: the API reference bootstrap is [`api-reference.js`](api-reference.js). On `ezkey.org`, zone HSTS still sends `max-age=0` until the dashboard Max Age changes — see [docs/cloudflare/ezkey-org-site.md](../../docs/cloudflare/ezkey-org-site.md).
- **Public hostname:** **`ezkey.org`** (canonical production URL for this site).
- **Community runtime hostname:** **`ezkey.online`** (alpha community instance; service hosts such as `admin-ui.ezkey.online`, `admin-api.ezkey.online`, `demo-login.ezkey.online`). Spelling is always **ezkey.online** (never “easykey”). Public posture is **product in alpha**; Ezkey remains a lab project (experiments documented under `/lab.html`).
- **Lab Papers collection:** [`lab.html`](lab.html) / [`fr/labo.html`](fr/labo.html) — accounts of experimental sub-projects (what happened / what was measured). Page title **Lab Papers** / **Cahiers du labo**; nav label when promoted **Lab** / **Labo**. **Do not** add a primary-nav tab until roughly three published papers. Method canon and templates live under [`../ezkey-org-editorial/LAB-PAPERS.md`](../ezkey-org-editorial/LAB-PAPERS.md) (not deployed). Sample layout only: [`lab-paper-template-example.html`](lab-paper-template-example.html).
- **Cloudflare:** The live site is deployed via **Cloudflare Pages** (project `ezkey-org`, domain `ezkey.org`). **Always use the dedicated scripts** — never invoke Wrangler ad hoc:
  - Preview: `scripts/cloudflare/deploy-ezkey-org-preview.sh` (loads Pages credentials from `~/.config/ezkey/cloudflare-pages.env`, no git push required)
  - Production: `scripts/cloudflare/deploy-ezkey-org-production.sh` (same credentials, `--branch=main`)
  - Cleanup: `scripts/cloudflare/cleanup-ezkey-org-previews.sh`
  - On Windows without Git Bash, run the equivalent `npx wrangler pages deploy sites/ezkey-org --project-name=ezkey-org` after exporting `CLOUDFLARE_API_TOKEN` / `CLOUDFLARE_ACCOUNT_ID` (or loading `~/.config/ezkey/cloudflare-pages.env`). Preview URLs from Wrangler may show a `*.ezkey-teaser.pages.dev` subdomain — that is a **legacy hostname** for the same project, not a second app. Details: **[docs/cloudflare/ezkey-org-site.md](../../docs/cloudflare/ezkey-org-site.md)**. When an agent reads or updates Cloudflare state, treat **what is configured in Cloudflare** as the operational source of truth for hosting; treat **this folder** as the source of truth for **content and markup** to deploy.

---

## Primary navigation (evaluation-first)

Hub pages (`index`, `monthly-digest`, `articles`, `trust`) share a consistent **primary** nav (EN/FR labels):

| English | French | Target |
| ------ | ------ | ------ |
| Home | Accueil | `/` / `/fr/` |
| Docs | Documentation | `/source-and-evaluation.html#documentation` / `/fr/source-and-evaluation.html#documentation` |
| API Docs | Documentation API | `/api-docs.html` / `/fr/api-docs.html` |
| Run locally | Exécuter en local | `/source-and-evaluation.html#run-locally` / `/fr/source-and-evaluation.html#run-locally` |
| Trust | Confiance | `/trust.html` / `/fr/trust.html` |
| Monthly digests | Sommaires mensuels | `/monthly-digest.html` / `/fr/monthly-digest.html` |
| Guides | Guides | `/guides.html` / `/fr/guides.html` |
| Articles | Articles | `/articles.html` / `/fr/articles.html` |
| Methodology | Méthodologie | `/methodology.html` / `/fr/methodologie.html` |

**Changelog** stays **omitted** from that primary strip: the canonical notes are `CHANGELOG.md` and the GitHub Release, and the site page only points there. **Methodology** (`/methodology.html` / `/fr/methodologie.html`) is a short hand-written pointer to the canonical explorer at **`https://methodology.ezkey.org`** (v2.0.0+ after the 2026-08 ablation). Do **not** regenerate a rich view or revive `scripts/publish-methodology-view.ps1` — that pipeline was retired with the ablation. Update the explorer via `product-docs/site` and `scripts/cloudflare/deploy-methodology-*.sh`. On **changelog** pages only, append the changelog item with `aria-current="page"`.

**Public site and public repository:** The main monorepo is **public** under MIT at
[`https://github.com/mgagp/ezkey`](https://github.com/mgagp/ezkey). Hub pages (**Docs** /
**Run locally** / **Trust**) may link to that repository, the README Quick Start
(`./ezkey-tests/clean-start.sh`), in-repo `docs/`, and `SECURITY.md`. Keep product copy
**alpha-honest**: releases with JARs, SBOMs, SHA256SUMS and attestations are published on
GitHub Releases (`v0.2.0` is a pre-release; the Admin UI is not included yet); never claim
Duo/Okta/Keycloak parity or production-ready status.

When editing evaluation CTAs, keep **Source & evaluation** as the on-site hub and point
evaluators at the public README / clean-start path rather than inventing parallel setup docs
on ezkey.org.

---

## Voice input and the “easy” / “Ezkey” confusion

Operators may use **Wispr Flow** or other dictation tools. Speech recognition often transcribes the product name as **“easy”**, **“ez key”**, or similar, because it sounds like the English word *easy*.

**Agent guidance:**

- In **copy, titles, and technical references** for this project, the product name is **Ezkey** (see [PRD.md](../../PRD.md)). Do **not** replace it with “easy” or “EZ Key” unless the user explicitly asks for a specific spelling in that instance.
- The **canonical public site domain** is **`ezkey.org`** (lowercase in URLs; “EZKEY” may appear in branding). If a transcript or instruction says “easykey.org” or “easy” in place of the product name, **normalize to Ezkey / ezkey.org** when editing site content or deployment notes, unless the user corrects you.
- If ambiguity remains, prefer **`ezkey.org`** and the on-disk paths under **`sites/ezkey-org/`** over guessed homophones.

---

## Deployment and agent behaviour (high level)

**Deploy reflex: always reach for the scripts in `scripts/cloudflare/` first — never invoke Wrangler ad hoc.**

- Preferred workflow: edit content → `deploy-ezkey-org-preview.sh` → human visual validation → `deploy-ezkey-org-production.sh`. See [ezkey-org-site.md](../../docs/cloudflare/ezkey-org-site.md) for the full flow.
- **Preview deploy:** `scripts/cloudflare/deploy-ezkey-org-preview.sh` — loads `CLOUDFLARE_API_TOKEN` / `CLOUDFLARE_ACCOUNT_ID` from process env or `~/.config/ezkey/cloudflare-pages.env` (see `scripts/cloudflare/load-pages-env.sh`). On Windows without Git Bash, run the equivalent `npx wrangler pages deploy sites/ezkey-org --project-name=ezkey-org --branch=<preview-branch>` after exporting those vars.
- **Production deploy** (after preview approval): `scripts/cloudflare/deploy-ezkey-org-production.sh` — same credentials; deploys to the Cloudflare production branch (`main` by default).
- Do **not** assume DNS or edge rules are writable via every API token; some operations require specific Cloudflare permissions or dashboard steps.
- See [docs/cloudflare/README.md](../../docs/cloudflare/README.md) for the `scripts/cloudflare/` index.

---

## Draft Markdown (`draft-*.md`) — location and lifecycle

### Physical location — critical rule

**Draft files MUST live in `sites/ezkey-org-editorial/fr/`, never in `sites/ezkey-org/`.** Wrangler deploys everything under `sites/ezkey-org/` to ezkey.org with no filtering. Any `draft-*.md` left inside the deploy folder is publicly accessible in plain text.

```
sites/
  ezkey-org/            ← Wrangler deploys all of this — NO drafts here
  ezkey-org-editorial/  ← never touched by Wrangler
    fr/
      draft-*.md        ← all drafts live here
```

### YAML front matter — lifecycle metadata

Every draft carries a YAML front matter block. Standard fields:

```yaml
---
status: draft              # draft | published | archived
audience: "..."            # target reader, tone guidance — NOT published in HTML
# --- Fields added at publication time ---
published_html_en: /some-slug.html
published_html_fr: /fr/some-slug.html
published_date: 2026-05-13
html_amended_post_publish: false   # true if HTML was edited directly after publication
source_of_truth: html              # draft | html — which file is authoritative if they diverge
# --- Optional planning fields (pre-publication) ---
planned_slug_fr: "some-slug.html"
planned_canonical: "https://ezkey.org/fr/some-slug.html"
---
```

**`source_of_truth` semantics:**
- `draft` — the markdown is the master; HTML was generated from it and not since amended.
- `html` — the published HTML has been edited directly after generation; the markdown may be outdated. Treat the HTML as authoritative. The draft is an archived working document only.

### Article lifecycle states

| State | `status` value | `source_of_truth` | Location |
|-------|---------------|-------------------|----------|
| Work in progress | `draft` | `draft` | `ezkey-org-editorial/fr/` |
| Just published, HTML not yet amended | `published` | `html` | `ezkey-org-editorial/fr/` |
| Published, HTML amended post-publish | `published` | `html` | `ezkey-org-editorial/fr/` |
| No longer relevant | `archived` | — | `ezkey-org-editorial/fr/` |

### Publication checklist (when a draft is ready)

1. Generate the French HTML under `sites/ezkey-org/fr/<slug>.html`.
2. Generate or translate the English HTML under `sites/ezkey-org/<slug>.html`.
3. Add article cards to both `articles.html` and `fr/articles.html` (newest first within the correct section).
4. Add both URLs to `sitemap.xml`.
5. Update the draft front matter: set `status: published`, add `published_html_en`, `published_html_fr`, `published_date`, `html_amended_post_publish: false`, `source_of_truth: html`.
6. The draft stays in `ezkey-org-editorial/fr/` — do **not** move it to the deploy folder.
7. Deploy to production.

### Workflow flexibility

There is no requirement to route every HTML amendment through the draft. Editing the HTML directly is often the most efficient path. When that happens, set `html_amended_post_publish: true` and `source_of_truth: html` in the draft front matter. The draft then serves as an archived working document; it may eventually be deleted if it no longer adds value.

### Draft file conventions (two-layer structure)

1. **YAML front matter** at the very top — lifecycle metadata and editorial context; never copied into published HTML.
2. **HTML comment exclude blocks** for internal notes that must not publish:

   ```text
   <!-- ezkey-org:exclude-start
   Internal notes only. Not publishable.
   ezkey-org:exclude-end -->
   ```

   Do **not** use an empty `<!-- ezkey-org:exclude-start -->` immediately closed with `-->` — text after it would not be inside the comment and would still be treated as publishable.

   Use exclude blocks for: editorial objectives, internal working titles, scratch notes, illustration captions, duplicate context kept for drafting. **Headings and paragraphs outside these blocks** are the publishable article body.

When generating HTML from a draft, **omit** the YAML front matter and **omit** every `<!-- ezkey-org:exclude-start … ezkey-org:exclude-end -->` block entirely.

---

## Guides & community evaluator content (alpha)

- **Purpose:** Step-by-step evaluator flows (e.g. mobile preview) live in the **Guides & walkthroughs** lane on [`articles.html`](articles.html) / [`fr/articles.html`](fr/articles.html), not mixed with generic essay cards without labeling.
- **Published (bilingual):** [`community-guided-tour.html`](community-guided-tour.html) and [`fr/community-guided-tour.html`](fr/community-guided-tour.html) — canonical `hreflang` pair with `x-default` on the English URL. Screenshots and other assets: **ASCII kebab-case** filenames under [`community-guided-tour/`](community-guided-tour/) (e.g. `community-tour-04-enrollment-qr-challenge.webp`); both locale pages reference the same paths. Public titles use **community / alpha**. Retired lab URL paths 301 via [`_redirects`](_redirects).
- **Working drafts (French, not linked from indexes):** drafts live under `sites/ezkey-org-editorial/fr/`. Do **not** link `draft-*.md` from live navigation or the article index.
- **Checklist when adding or changing a guide page:** update the `guides.html` / `fr/guides.html` hub, add or bump URLs in [`sitemap.xml`](sitemap.xml), and mirror Open Graph / Twitter / `hreflang` like other standalone articles.

---

## Information architecture and bilingual mirroring

| English path | French path | Purpose |
| ------------ | ----------- | ------- |
| `/` → `index.html` | `/fr/` → `fr/index.html` | Compact landing; evaluation CTAs |
| `/source-and-evaluation.html` | `/fr/source-and-evaluation.html` | Public MIT repo; docs/run-local explanation |
| `/api-docs.html` | `/fr/api-docs.html` | API portal landing page |
| `/trust.html` | `/fr/trust.html` | Trust, reporting, on-site pointers |
| `/monthly-digest.html` | `/fr/monthly-digest.html` | Monthly digests index (newest first) |
| `/monthly-digest-YYYY-MM.html` | `/fr/monthly-digest-YYYY-MM.html` | Full monthly digest detail (when published) |
| `/guides.html` | `/fr/guides.html` | Evaluator guides & walkthroughs hub |
| `/articles.html` | `/fr/articles.html` | About Ezkey + Craft & engineering + Lab papers pointer |
| `/lab.html` | `/fr/labo.html` | Lab Papers / Cahiers du labo hub (no primary-nav tab yet) |
| `/lab-paper-template-example.html` | `/fr/lab-paper-template-example.html` | Lab Paper reading-layout sample (template/example only) |
| `/admin-api-reference.html` | `/fr/admin-api-reference.html` | Admin API public reference |
| `/auth-api-reference.html` | `/fr/auth-api-reference.html` | Auth API public reference |
| `/integration-api-reference.html` | `/fr/integration-api-reference.html` | Integration API public reference |
| `/community-guided-tour.html` | `/fr/community-guided-tour.html` | Community guided tour (bilingual)
| `/community-instance.html` | `/fr/community-instance.html` | Alpha community instance overview (ezkey.online)
| `/changelog.html` | `/fr/changelog.html` | Pointer to `CHANGELOG.md` and GitHub Releases |

**Rules:**

1. **Parallel URLs:** use the **same filename** under `fr/` as under the site root for hub pages (`monthly-digest.html`, `articles.html`, `changelog.html`, `trust.html`, `source-and-evaluation.html`).
2. **Pair every hub page with `hreflang`:** each of these files includes `link rel="alternate" hreflang="en"`, `hreflang="fr"`, and `hreflang="x-default"` (x-default follows the English canonical for the site).
3. **Pair article slugs:** English articles live at `/some-slug.html`; French translations at `/fr/some-slug.html` when both exist (same slug, `fr/` prefix).
4. **Navigation:** use the **Primary navigation** table above for hub pages; do not add **Changelog** to that strip. The notes live in `CHANGELOG.md` and on GitHub Releases; the site page points there (changelog HTML pages may still list the item for `aria-current` on that route only).
5. **New monthly digests:** add a `<li class="digest-entry" id="digest-YYYY-MM">` at the **top** of the list on **both** `monthly-digest.html` and `fr/monthly-digest.html`; keep wording aligned across locales. Publish bilingual detail pages at `monthly-digest-YYYY-MM.html`. Add a matching **RSS `<item>`** at the **top** of [`monthly-digest.rss`](monthly-digest.rss) and [`fr/monthly-digest.rss`](fr/monthly-digest.rss). Bump `lastmod` for the index, detail pages, and RSS URLs in [`sitemap.xml`](sitemap.xml) when you publish.
6. **New standalone HTML pages:** copy the Open Graph / Twitter block from an existing hub page and set `og:url`, `og:title`, `og:description`, and `og:locale` (`en_US` vs `fr_FR`) to match; add the page URL to [`sitemap.xml`](sitemap.xml).

---

## Positioning and editorial principles

- **Lead with the problem shape, not founder mythology:** explain the backend-first gap Ezkey addresses before talking about the builder or the workflow.
- **Experimental does not mean casual:** when copy mentions that the project is opinionated, AI-first, or exploratory, pair that with signals of discipline, seriousness, and care.
- **Keep the homepage short:** the landing page may contain a compact positioning block, but longer arguments belong in standalone article pages linked from the home or `articles.html`.
- **Use the founder article as the canonical long explanation:** the current anchor text is [`why-ezkey-exists.html`](why-ezkey-exists.html) / [`fr/why-ezkey-exists.html`](fr/why-ezkey-exists.html); reuse and refine that narrative instead of re-explaining it differently on every page.
- **Distinguish content lanes clearly:** month-over-month activity belongs on `monthly-digest.html`; evaluator walkthroughs belong on `guides.html`; product-explaining writing belongs in the **About Ezkey** section on `articles.html`; engineering craft essays belong in the **Craft & engineering** section on `articles.html`; experimental sub-project accounts (what happened / what was measured) belong on `lab.html` / `fr/labo.html` (Lab Papers), with a pointer group on Articles.
- **Write for a serious technical audience:** sober tone, concrete claims, explicit constraints, and no inflated startup-style language.
- **Avoid defensive wording:** do not over-explain that the project is solo, AI-assisted, or unconventional; present those facts plainly and move quickly to architecture, trust boundaries, APIs, and operator value.
- **Do not overstate security assurance:** describe Ezkey as a pragmatic, opinionated middle ground: for your own applications, aim higher than TOTP. TOTP is today's common baseline, not a foil; do not lump it with passwords (canon: `product-intent.md` § *How Ezkey speaks about TOTP*); do not imply formal attestation chains, standards equivalence, complete certificate validation, or full-strength certificate pinning unless those capabilities truly exist.
- **Treat complexity judgments as subjective:** when copy says Ezkey is simpler, lower-ceremony, or easier to operate, frame that as the project's perception or hope, not as an objective claim about WebAuthn, FIDO2, or what every team experiences.
- **When publishing new flagship articles, add visible date metadata:** long-form essays should read like dated notes in the open, not anonymous evergreen marketing copy.

---

## Monthly digests

The **Monthly digests** nav lane (`/monthly-digest.html`, `/fr/monthly-digest.html`) is the unified
home for **monthly distilled activity recaps** — index excerpt plus optional detail page. It
replaces the former separate Updates and Field notes lanes. Commits on the working branch remain
the central signal. From the November 2026 digest onward, a short optional note may also name
significant unfinished work and the themes of issues opened or triaged that month, and the public
index lede must stop describing the lane as Git history alone — the lane stays a distilled summary,
not a log of commits, pull requests, or issues.

- **Trigger phrase:** *"time for the monthly digest"* or *"do the monthly activity recap"*.
  A cold agent should run [`.claude/skills/monthly-digest/SKILL.md`](../../.claude/skills/monthly-digest/SKILL.md).
- **Template:** [`../ezkey-org-editorial/templates/monthly-digest.template.md`](../ezkey-org-editorial/templates/monthly-digest.template.md)
- **Detail slug:** `monthly-digest-YYYY-MM.html`; meta line:
  `Monthly digest · <Month> <Year>` (FR: `Sommaire mensuel · <Month> <Year>`).
- **Index:** single page (`monthly-digest.html` / `fr/monthly-digest.html`), newest month first.
  Months with a full digest show title + excerpt linking to the detail page. Legacy hand-written
  months (Feb–Apr 2026) remain index-only until retrofilled by the skill.
- **Tone:** sober, factual, structured summary — never a commit log. Author in English first,
  then French mirror at publish time.

**Distinction from other lanes:**

| Lane | Role |
| ---- | ---- |
| **Monthly digests** | Month-over-month activity signal (index + detail when published) |
| **Articles** | Long-form essays and craft writing (reflection / meaning) |
| **Lab Papers** | Experimental sub-project accounts (what happened / what was measured) |
| **Changelog** | Pointer to `CHANGELOG.md` and GitHub Releases (the site does not copy the notes) |

---

## Lab Papers

Lab Papers are a third publication type. Full method: [`../ezkey-org-editorial/LAB-PAPERS.md`](../ezkey-org-editorial/LAB-PAPERS.md).

**Agent rules:**

- English first; French only after Marc’s explicit go.
- Drafts and templates stay under `sites/ezkey-org-editorial/` (never in the Wrangler deploy folder).
- Use [`templates/lab-paper.en.template.md`](../ezkey-org-editorial/templates/lab-paper.en.template.md) then the FR template; pass [`templates/lab-paper-review-checklist.md`](../ezkey-org-editorial/templates/lab-paper-review-checklist.md) before publish.
- Sharing rule: Lab Paper = what happened and what was measured; Article / experience report = what it taught and what it means. Keep reciprocal **Distinct from…** sentences on both hubs.
- Do **not** add **Lab** / **Labo** to the primary nav until roughly three real papers are published (promotion threshold). Hub remains discoverable via Articles, sitemap, and direct URL.
- Reading layout: Key findings before abstract; side TOC (collapsible on mobile); horizontally scrollable tables; no appendix by default; **no PDF export**. Light format, 1,500–2,500 words (see `LAB-PAPERS.md`, reframe of 2026-11-01).
- Co-authors: only names from [`product-docs/global/team-roles.md`](../../product-docs/global/team-roles.md) with evidence; “K” is excluded. Affiliation is **Ezkey Lab**. Disclose AI co-authors; Marc holds editorial responsibility.
- Security: no secrets, tokens, internal hosts, real IPs, or exploitable configuration. Nothing here is a security guarantee — Trust page states Lab Papers sit outside its claims perimeter.
- Do **not** invent the first real paper (e.g. PAM) under this method setup; that is a separate issue.
- On publish: card on `lab.html` / `fr/labo.html`, monthly-digest mention for that month, sitemap bump, draft front matter update.

---

## Visual design identity and patterns

This section records the design decisions made during active development, in reverse chronological order. Use it as a reference when evolving the site to ensure new work stays coherent with established patterns.

### November 2026 — Entry pages vs document pages (`community-instance.html`)

**Decision ([#1115](https://github.com/mgagp/ezkey/issues/1115), 2026-11-01, Marc):** `community-instance.html` /
`fr/community-instance.html` (target of the home **Alpha · Community instance** badge) moved from a
Markdown-style dump to an **entry-page** layout: static amber badge, lede, one primary CTA, access
paths as cards, services as tiles, one "Before you start" box, three numbered next steps.

**Editorial principles (apply when creating or challenging any page):**

1. **Name the page's job first.** A *document page* is read (articles, digests, Lab Papers). An *entry
   page* is acted on (community instance, guides hub). Entry pages lead with what the visitor
   can do; document pages lead with what there is to read.
2. **One primary action per entry page** (gradient button), at most one secondary (outlined button);
   everything else stays an inline link. If two actions look equally primary, the page has two jobs.
3. **Match the shape to the content:** choices → cards; inventories (hosts, services) → tiles;
   sequences → numbered steps; caveats → one scope box, said **once** (same rule as Lab Papers).
4. **Markdown-dump smell test:** a page that is only `h2` + `p` + `ul` *and* asks the reader to act is
   under-using HTML. Prose stays prose on document pages; do not card-ify essays.
5. **Bold is a signal, not a texture.** A handful of bold phrases per page at most (the old community
   page had 38, which cancels emphasis).
6. **Honest up front, detailed once.** Keep a one-line honesty note near the CTA (e.g. "Alpha, no
   production SLA"); the full limits live in the scope box, not repeated across sections.
7. **Reuse before inventing.** Amber badge vocabulary for alpha status (static off the home page:
   motion stays on the home hero), brand gradient for primary buttons and step numbers, existing
   `.callout` amber for caveats. No new hue, no library.
8. **Language links live in `nav-top`**, not repeated in the body.

**Pass 2 ([#1119](https://github.com/mgagp/ezkey/issues/1119), 2026-11-01):** applied to
`source-and-evaluation.html` (entry page: two sibling evaluation cards, numbered run-locally steps,
documentation tiles) and `community-guided-tour.html` (sequence page: "Before you begin" checklist,
linked overview stepper, numbered step headings). Four more principles:

9. **First screen answers three questions:** what is this, what do I need, what do I do next. On a
   guide, "what do I need" is a short checklist before the first step.
10. **In guides, bold means "find this on screen"** (a button, field, menu label, matching the Admin UI
    locale) plus at most one critical warning. The tour went from 87 bold phrases to 8.
11. **Evaluation paths are siblings.** Run locally and the community instance point to each other with
    the same card pattern, so a visitor who picks the wrong door finds the other in one click.
12. **Overview once, and linked.** A sequence page has a single overview that links to its steps; no
    closing recap table repeating it.

### May 2026 — Amber pill section dividers on `articles.html`

**Decision:** Section headings on `articles.html` / `fr/articles.html` use an **amber pill divider** style (Direction B, chosen over a plain rule and an architectural band after A/B/C preview comparison).

**Implementation (`.page-subheading` CSS + `<span>` wrapper in HTML):**
- Container: `display: flex; align-items: center; gap: 16px;` — traits grow from each side of the pill via `::before` / `::after` pseudo-elements.
- Left trait: `linear-gradient(90deg, transparent → rgba(251,191,36,0.62))`, right trait: inverse direction.
- Pill (`span`): `font-size: 0.78rem`, `font-weight: 700`, `letter-spacing: 0.14em`, `text-transform: uppercase`, `color: #fef3c7` (warm cream), `padding: 5px 15px`, `border-radius: 20px`, `background: rgba(251,191,36,0.13)`, `border: 1px solid rgba(251,191,36,0.48)`, `box-shadow: 0 0 14px rgba(251,191,36,0.2)`.
- HTML pattern: `<p class="page-subheading"><span>Section title</span></p>`.

**Rationale:** The pill is immediately recognisable during fast scroll; it creates a visual pause without being aggressive. It borrows directly from the amber Alpha / community badge color vocabulary on the homepage, creating site-wide coherence without introducing a new palette.

**Sections using this pattern:** "About Ezkey" / "À propos d'Ezkey", "Craft & engineering" / "Craft & ingénierie", and "Lab papers" on `articles.html` / `fr/articles.html`.

---

### April–May 2026 — Article card pattern (`pub-card`)

**Decision:** Long-form article cards on `articles.html` / `fr/articles.html` always include a **dated meta line** above the title (e.g. `Essay · May 13, 2026`). Cards are sorted **newest first** within each section.

**Implementation (`.pub-card`):**
- `background: rgba(255,255,255,0.08)`, `border: 1px solid rgba(255,255,255,0.2)`, `border-radius: 16px`, `padding: 22px 22px 20px`.
- Hover: `translateY(-4px)` lift + `box-shadow`.
- Elements in order: `.pub-card-meta` (date + type, uppercase, 0.76rem, muted), `.pub-card-title` (1.08rem, white, 600), `.pub-card-desc` (0.92rem, white 78%, flex:1), `.pub-card-cta` (underline bottom border, 0.88rem).
- Grid: `repeat(auto-fit, minmax(260px, 1fr))`, gap 18px.

**Rationale:** Dates visible on cards reinforce the "dated notes in the open" editorial principle. Two sections ("About Ezkey" product content vs. "Craft & engineering" independent essays) separate product-explaining articles from methodology writing.

---

### Design palette summary

The site uses a **single coherent palette** derived from the background gradient:

| Role | Color / value | Usage |
| ---- | ------------- | ----- |
| Background gradient | `#667eea → #764ba2` (135°) | `body` on all pages |
| Brand amber (primary accent) | `#f59e0b` / `#ea580c` / `#fde68a` gradient | Alpha / community badge, pill dividers, amber glow effects |
| Pill accent | `rgba(251, 191, 36, …)` at various opacities | Section divider pills, divider lines |
| Warm cream text | `#fef3c7` | Pill label text, accent headings |
| White primary | `#ffffff` | Card titles, nav links |
| White muted | `rgba(255,255,255, 0.62–0.82)` | Meta, descriptions, secondary text |
| Panel background | `rgba(255,255,255, 0.08–0.15)` | Cards, page-panel |

**Rule for new visual elements:** before introducing a new color, check whether the amber family or the existing white-on-gradient treatments already cover the need. Prefer extending the amber vocabulary over introducing new hues.

---

## Related paths

| Path | Role |
| ---- | ---- |
| [README.md](README.md) | Short description of folder contents |
| [../../sites/ezkey-org-editorial/fr/](../../sites/ezkey-org-editorial/fr/) | Editorial drafts — NOT deployed by Wrangler |
| [index.html](index.html) | English landing page |
| [fr/index.html](fr/index.html) | French landing page |
| [source-and-evaluation.html](source-and-evaluation.html) / [fr/source-and-evaluation.html](fr/source-and-evaluation.html) | Public MIT repo; docs/run-local framing |
| [trust.html](trust.html) / [fr/trust.html](fr/trust.html) | Trust & security diligence |
| [monthly-digest.html](monthly-digest.html) / [fr/monthly-digest.html](fr/monthly-digest.html) | Monthly digests index |
| [monthly-digest-YYYY-MM.html](monthly-digest-2026-06.html) / [fr/monthly-digest-YYYY-MM.html](fr/monthly-digest-2026-06.html) | Full monthly digest detail pages |
| [guides.html](guides.html) / [fr/guides.html](fr/guides.html) | Evaluator guides & walkthroughs hub |
| [articles.html](articles.html) / [fr/articles.html](fr/articles.html) | About Ezkey + Craft & engineering + Lab papers pointer |
| [lab.html](lab.html) / [fr/labo.html](fr/labo.html) | Lab Papers / Cahiers du labo hub |
| [lab-paper-template-example.html](lab-paper-template-example.html) / [fr/lab-paper-template-example.html](fr/lab-paper-template-example.html) | Lab Paper layout sample |
| [../ezkey-org-editorial/LAB-PAPERS.md](../ezkey-org-editorial/LAB-PAPERS.md) | Lab Papers method canon (not deployed) |
| [community-guided-tour.html](community-guided-tour.html) / [fr/community-guided-tour.html](fr/community-guided-tour.html) | Community guided tour (EN/FR)
| [community-instance.html](community-instance.html) / [fr/community-instance.html](fr/community-instance.html) | Alpha community instance (EN/FR)
| [changelog.html](changelog.html) / [fr/changelog.html](fr/changelog.html) | Pointer to CHANGELOG.md and GitHub Releases |
| [sitemap.xml](sitemap.xml) | Sitemap for crawlers |
| [robots.txt](robots.txt) | Robots + sitemap URL |
| [monthly-digest.rss](monthly-digest.rss) / [fr/monthly-digest.rss](fr/monthly-digest.rss) | Monthly digests RSS |
| [../../docs/cloudflare/README.md](../../docs/cloudflare/README.md) | Cloudflare docs index |
