# ezkey.org public site (static)

This folder is the **source of truth** for the static public site served at **ezkey.org** (and related Cloudflare deployments).

## Contents

| Path | Purpose |
|------|---------|
| `index.html` | English (`lang="en"`): compact landing — hero, pillars, evaluation CTAs (run locally, docs, trust), secondary links to monthly digests/articles. Inline CSS. |
| `fr/index.html` | French (`lang="fr"`): same structure, translated copy. Served at **`/fr/`** when deployed. |
| `source-and-evaluation.html` / `fr/source-and-evaluation.html` | Public MIT repository, alpha status, docs and **Run locally** (clean-start); nav anchors `#documentation`, `#run-locally`. |
| `api-docs.html` | English-first public API portal landing page. |
| `admin-api-reference.html` | English-first Admin API public reference page powered by ReDoc CE. |
| `auth-api-reference.html` | English-first Auth API public reference page powered by ReDoc CE. |
| `integration-api-reference.html` | English-first Integration API public reference page powered by ReDoc CE. |
| `fr/api-docs.html` | French API portal landing page. |
| `fr/admin-api-reference.html` | French Admin API public reference page powered by ReDoc CE. |
| `fr/auth-api-reference.html` | French Auth API public reference page powered by ReDoc CE. |
| `fr/integration-api-reference.html` | French Integration API public reference page powered by ReDoc CE. |
| `trust.html` / `fr/trust.html` | Short trust / security diligence (links to public GitHub + on-site evaluation). |
| `monthly-digest.html` / `fr/monthly-digest.html` | Monthly digests: reverse-chronological index (commits at the center, plus a short note when something important is still in motion; legacy entries index-only). |
| `articles.html` / `fr/articles.html` | About Ezkey + Craft & engineering + Lab papers pointer (cards link to standalone HTML pages). |
| `lab.html` / `fr/labo.html` | Lab Papers / Cahiers du labo hub (no primary-nav tab yet). Method docs live in `sites/ezkey-org-editorial/`. |
| `lab-paper-template-example.html` / `fr/lab-paper-template-example.html` | Sample Lab Paper reading layout (template/example only). |
| `changelog.html` / `fr/changelog.html` | Placeholder for future technical release notes; linked from Monthly digests; omitted from primary nav until filled. |
| `*.html` under root / `fr/` | Article bodies and other standalone pages (each includes Open Graph + Twitter Card meta for sharing). |

| File | Purpose |
|------|---------|
| `sitemap.xml` | Sitemap; URL listed in `robots.txt`. |
| `robots.txt` | `Allow: /` and `Sitemap:` pointer. |
| `monthly-digest.rss` / `fr/monthly-digest.rss` | RSS feeds for **Monthly digests**; keep in sync when adding entries (see **AGENTS.md**). |
| `api-specs/` | Committed OpenAPI JSON copies (from `specs/`) consumed by the public API portal pages; refresh with `./scripts/sync-ezkey-org-api-specs.sh`. |
| `_headers` | Cloudflare Pages response headers (CSP and related). Deployed with this folder. Zone HSTS still overrides `Strict-Transport-Security` on `ezkey.org`; see [../../docs/cloudflare/ezkey-org-site.md](../../docs/cloudflare/ezkey-org-site.md). |
| `404.html` | Custom not-found page. Required so Cloudflare Pages returns HTTP 404 for unknown URLs instead of SPA-falling back to the English home (`index.html`). Not listed in `sitemap.xml`. |
| `api-reference.js` | Shared ReDoc CE bootstrap for the six API reference pages (no inline script, so CSP can omit `script-src 'unsafe-inline'`). |

**Locales:** Default URL `/` is English; `/fr/` is French. Hub pages expose `hreflang` alternates; in-page language switches link between paired locales.

## Build

No build step. Deploy as **static files** (e.g. Cloudflare Pages with publish directory = this folder).

## Documentation

- Agent-specific notes (IA, bilingual paths, draft workflow): **[AGENTS.md](AGENTS.md)**
- Cloudflare workflow, preview vs production: **[../../docs/cloudflare/ezkey-org-site.md](../../docs/cloudflare/ezkey-org-site.md)**
