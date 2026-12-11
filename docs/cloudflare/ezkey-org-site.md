# ezkey.org static site — Cloudflare workflow

This document describes the **repository location** of the public static site, the **intended assistant/operator workflow** for content updates and deployment, and **time horizons** for related work. It stays factual: nothing here claims features that are not decided or implemented.

## Current reality

- **Cloudflare Pages project name:** **`ezkey-org`**. **`ezkey.org`** is the production custom domain on that project. Repository folder: [sites/ezkey-org/](../../sites/ezkey-org/).

### Why you may still see `ezkey-teaser` in preview URLs (no functional split)

Early setup used the name **Ezkey Teaser** for the Pages project. The project was later **renamed to `ezkey-org`** (dashboard + API + this repo). That rename **does not imply two different sites**: there is a **single** Pages project and **one** production hostname (**`ezkey.org`**).

What can linger is only the **default `*.pages.dev` subdomain** Cloudflare attached when the project was **first created**. For many accounts, that default subdomain **keeps the original slug** (e.g. `ezkey-teaser.pages.dev`) even after the project **display name** becomes `ezkey-org`. Preview deployments from Wrangler then print URLs like `https://<deployment-id>.ezkey-teaser.pages.dev` — they are **the same project and the same files** as production builds, not a separate “teaser” application.

**How to think about it in this repo:** treat **`ezkey-org`** as the only project name; treat **`ezkey-teaser` in a `*.pages.dev` URL** as a **legacy hostname label** if it still appears. For humans, **`https://ezkey.org`** is the canonical public URL. To see or adjust default Pages hostnames, use the Cloudflare dashboard (**Workers & Pages → ezkey-org → Custom domains** and related settings).

- **Source:** [sites/ezkey-org/](../../sites/ezkey-org/) — includes `sitemap.xml`, `robots.txt`, and **Monthly digests** RSS (`monthly-digest.rss`, `fr/monthly-digest.rss`); compact landings: `index.html` (EN, `/`), `fr/index.html` (FR, **`/fr/`**); content hubs: `monthly-digest.html` / `fr/monthly-digest.html`, `articles.html` / `fr/articles.html`, `source-and-evaluation.html` / `fr/source-and-evaluation.html`, `trust.html` / `fr/trust.html`, `changelog.html` / `fr/changelog.html`; API portal pages: `api-docs.html`, `admin-api-reference.html`, `auth-api-reference.html`, `integration-api-reference.html`; logo asset `logo.svg` referenced from pages; top-level [`404.html`](../../sites/ezkey-org/404.html) for unmatched paths.
- **Nature:** Fully static HTML/CSS; no bundler or Maven module. Suitable for **Cloudflare Pages** (or equivalent) with **no build command** and publish directory = `sites/ezkey-org` (or the project root if the Pages project points at that folder only).
- **Not-found behaviour:** Without a top-level `404.html`, Cloudflare Pages treats the upload as an SPA and serves root `index.html` with HTTP 200 for unknown paths. **Deploy note (Deploy function, 2026-12-09):** ship `sites/ezkey-org/404.html` so unmatched URLs return HTTP 404 with that page (no SPA fallback). Do not list `404.html` in `sitemap.xml`. Existing assets, `_redirects`, and `_headers` are unchanged.
- **Deployment today:** Manual or ad hoc Cloudflare deployment is acceptable; the important part is that **git** holds the canonical content.
- **Cross-cutting product docs:** Edge IP and rate-limiting context remain in [OPERATIONAL.md](../OPERATIONAL.md). Admin UI split deployment and CSP at the edge are covered in [admin-ui-security.md](../admin-ui-security.md).
- **Edge response headers:** [`sites/ezkey-org/_headers`](../../sites/ezkey-org/_headers) is deployed with the static folder (Cloudflare Pages custom headers; no build step). It sets CSP, `X-Content-Type-Options: nosniff`, `Referrer-Policy: strict-origin-when-cross-origin`, `X-Frame-Options: DENY`, a minimal `Permissions-Policy`, and `Strict-Transport-Security: max-age=31536000` (no `includeSubDomains`, no `preload`). `script-src` allows only same-origin scripts plus the pinned ReDoc CE bundle. The API reference bootstrap is [`api-reference.js`](../../sites/ezkey-org/api-reference.js) so `script-src` does not need `'unsafe-inline'`. `style-src` keeps `'unsafe-inline'` because pages use inline `<style>` blocks and style attributes, and ReDoc CE injects styles at runtime.

### HSTS on ezkey.org is a zone setting

Header ownership and the current state live in [edge-posture.md](edge-posture.md); confirmed by the read-only review of 2026-11-26 (zone HSTS enabled with max-age 0, managed transform *Add security headers* on).

Observed 2026-11-23: `https://ezkey.org/logo.svg` (and `www.ezkey.org`, `methodology.ezkey.org`) respond with `Strict-Transport-Security: max-age=0`. The same Pages project on `https://ezkey-teaser.pages.dev/` does **not** send that header. `max-age=0` is what Cloudflare emits when **SSL/TLS → Edge Certificates → HTTP Strict Transport Security (HSTS)** is enabled with **Max Age Header = 0 (Disable)**. That zone setting replaces an origin or `_headers` HSTS value on hostnames in the zone, so changing `_headers` alone does not change what `ezkey.org` sends.

Recommended dashboard value when an operator is ready to turn HSTS on (do not enable `includeSubDomains` or `preload` in the same step; other services live on `ezkey.org` subdomains):

| Setting | Value |
| --- | --- |
| Enable HSTS | On |
| Max Age Header | 12 months (`31536000`) |
| Apply HSTS policy to subdomains (`includeSubDomains`) | Off |
| Preload | Off |

The same custom-domain responses also carry the Cloudflare managed transform **Add security headers** (`x-content-type-options: nosniff`, `x-xss-protection: 1; mode=block`, `x-frame-options: SAMEORIGIN`, `referrer-policy: same-origin`, `expect-ct`). Those are zone rules, not files in this repo. `Content-Security-Policy` `frame-ancestors 'none'` is what stops framing in current browsers if `X-Frame-Options: SAMEORIGIN` is still added beside `DENY`.

## Short term — intended workflow (preview then production)

Goal: support a repeatable dialogue between operator and assistant:

1. **Edit content** — Update the relevant static HTML under [sites/ezkey-org/](../../sites/ezkey-org/) (landing, [`monthly-digest.html`](../../sites/ezkey-org/monthly-digest.html) / [`fr/monthly-digest.html`](../../sites/ezkey-org/fr/monthly-digest.html), [`articles.html`](../../sites/ezkey-org/articles.html) index, article pages, etc.) and commit. See [sites/ezkey-org/AGENTS.md](../../sites/ezkey-org/AGENTS.md) for IA and bilingual rules.
2. **Deploy to a test/preview URL** — Publish the same static output to a **non-production** URL (e.g. Cloudflare Pages preview deployment or a dedicated preview hostname).
3. **Human validation** — Operator opens the preview URL, checks layout and copy.
4. **Promote to production** — After approval, deploy the same artifact to the **production** hostname (ezkey.org).

**Guardrails:**

- Treat preview and production as **separate promotion steps**; do not skip human review for public-facing copy unless policy changes.
- Keep costs and complexity aligned with **free tier** where possible; document any paid capability only when actually adopted.

### Deploy a preview (Wrangler CLI)

The supported way to upload a **prebuilt** static folder is **[Wrangler](https://developers.cloudflare.com/pages/how-to/use-direct-upload-with-continuous-integration/)** (`npx wrangler`). The agent environment does not have your API token; run these commands **on your machine** after exporting credentials.

**Required environment variables**

| Variable | Purpose |
|----------|---------|
| `CLOUDFLARE_API_TOKEN` | API token with **Account → Cloudflare Pages → Edit** (or a template that includes Pages deploy). [Create token](https://developers.cloudflare.com/fundamentals/api/get-started/create-token/). |
| `CLOUDFLARE_ACCOUNT_ID` | Account ID (dashboard → account home). |

Preferred store (outside the worktree): `~/.config/ezkey/cloudflare-pages.env` with those two keys only. Deploy scripts load it via [`load-pages-env.sh`](../../scripts/cloudflare/load-pages-env.sh) (see [README.md](README.md)). Process env wins; repo-root `.env` is a deprecated fallback for the same two keys.

**Preview deployment** (branch ≠ production branch, e.g. `main`)

From the **repository root**, using Git Bash on Windows or any Unix shell (after creating `~/.config/ezkey/cloudflare-pages.env`, or exporting the variables):

```bash
# Optional if ~/.config/ezkey/cloudflare-pages.env is already populated:
# export CLOUDFLARE_API_TOKEN="your_token_here"
# export CLOUDFLARE_ACCOUNT_ID="your_account_id_here"
./scripts/cloudflare/deploy-ezkey-org-preview.sh
```

The script deploys `sites/ezkey-org/` to the Pages project **`ezkey-org`** (override with `CLOUDFLARE_PAGES_PROJECT`) and passes `--branch` with a unique preview branch name. Wrangler prints a **deployment URL** such as `https://<short-id>.<pages-subdomain>.pages.dev`. The `<pages-subdomain>` may still be the **legacy** name from project creation (e.g. `ezkey-teaser`); that is **normal** and does not mean a different project — see [Current reality](#current-reality) above.

**PowerShell (Windows)**

```powershell
$env:CLOUDFLARE_API_TOKEN = "your_token_here"
$env:CLOUDFLARE_ACCOUNT_ID = "your_account_id_here"
cd C:\github\ezkey
npx wrangler pages deploy sites/ezkey-org --project-name=ezkey-org --branch=preview-manual-1
```

**Production deployment** (after you approve a preview) uses the same Wrangler direct upload, targeting the project’s **production branch** (usually `main`):

```bash
./scripts/cloudflare/deploy-ezkey-org-production.sh
```

The script is **[scripts/cloudflare/deploy-ezkey-org-production.sh](../../scripts/cloudflare/deploy-ezkey-org-production.sh)**. Override the branch with `CLOUDFLARE_PAGES_PRODUCTION_BRANCH` if your Pages project uses something other than `main`. The live public URL is **`https://ezkey.org`** (custom domain on the `ezkey-org` project), not the `*.pages.dev` link Wrangler may print.

## Medium term — repository and assistant conventions

When Cloudflare usage grows, document (in this folder or short linked notes):

- **Where plans live** — e.g. `docs/plan/` for product/engineering plans; `docs/cloudflare/` for edge and hosting runbooks.
- **What the assistant may change automatically** — e.g. file edits in `sites/ezkey-org/` with review; **not** destructive DNS changes without explicit approval.
- **What always needs human validation** — production deploy, DNS cutover, WAF or security rule changes affecting traffic.

**Possible topics** (only expand when decisions are real):

- DNS for public API hostnames (e.g. `api.ezkey.org`) pointing to origins **outside** Cloudflare (e.g. AWS).
- Aligning **edge response headers** (CSP, etc.) with [admin-ui-security.md](../admin-ui-security.md) when Admin UI or static assets are served from Cloudflare.
- **Rate limiting** and **WAF**-style controls at the edge as a complement to application-level limits described in [OPERATIONAL.md](../OPERATIONAL.md) and [ENDPOINT.md](../ENDPOINT.md).

## Longer term — possibilities (not commitments)

These are **directional** only; validate against product roadmap and budget before treating as roadmap items:

- Host **Admin UI** static build on Cloudflare while **Admin API / Auth API** run on another cloud.
- **JSON schema validation** — Auth / Integration API community slices are documented in
  [auth-api-schema-validation.md](auth-api-schema-validation.md) and
  [integration-api-schema-validation.md](integration-api-schema-validation.md)
  (manual upload; mitigation **Block** on zone `ezkey.online`). Broader edge filtering still belongs here
  only where it matches threat model and cost.
- Deeper **WAF** posture — may intersect paid tiers; document facts when evaluated.

## Related

- [README.md](README.md) — Index for this Cloudflare docs area.
- [sites/ezkey-org/README.md](../../sites/ezkey-org/README.md) — Short pointer from the site folder back here.
