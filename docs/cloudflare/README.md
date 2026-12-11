# Cloudflare (Ezkey)

This directory holds **workflow notes, scope, and time-horizon planning** for using Cloudflare with Ezkey (DNS, static hosting, edge headers, and future controls). It complements product and stack docs elsewhere in `docs/`.

## What belongs here

- Operator and assistant-oriented runbooks for **this repository’s** Cloudflare-related work.
- Explicit separation of **current reality** vs **planned** vs **exploratory** items (see [ezkey-org-site.md](ezkey-org-site.md)).

## Canonical cross-links

| Topic | Document |
|-------|----------|
| **Edge posture: header ownership per hostname, free-plan inventory, tokens, read-only review** | **[edge-posture.md](edge-posture.md)** |
| Proxies, client IP (`CF-Connecting-IP`), rate limiting context | [OPERATIONAL.md](../OPERATIONAL.md) |
| Admin UI CSP, split UI/API deployment, mirroring headers at the edge | [admin-ui-security.md](../admin-ui-security.md) |
| Admin UI on Cloudflare Pages (build, CORS on API, Wrangler, edge headers) | [admin-ui-pages.md](admin-ui-pages.md) |
| Auth API community schema validation (package + upload; mitigation Block on ezkey.online) | [auth-api-schema-validation.md](auth-api-schema-validation.md) |
| Integration API community schema validation (package + upload; mitigation Block on ezkey.online) | [integration-api-schema-validation.md](integration-api-schema-validation.md) |

## Pages credentials (`~/.config/ezkey/cloudflare-pages.env`)

Wrangler Pages deploy/cleanup scripts load **`CLOUDFLARE_API_TOKEN`** and **`CLOUDFLARE_ACCOUNT_ID`** via [`scripts/cloudflare/load-pages-env.sh`](../../scripts/cloudflare/load-pages-env.sh) (Node cleanup mirrors the same rules):

1. Process environment (never overwritten)
2. `${EZKEY_PAGES_ENV_FILE:-$HOME/.config/ezkey/cloudflare-pages.env}` (unless `EZKEY_SKIP_PAGES_ENV=1`)
3. Deprecated: repo-root **`.env`**, those two keys only (unless `EZKEY_SKIP_DOTENV=1`)

Create `~/.config/ezkey/cloudflare-pages.env` (mode `600`) with only:

```bash
CLOUDFLARE_API_TOKEN=...
CLOUDFLARE_ACCOUNT_ID=...
```

Do **not** put `CLOUDFLARE_API_SHIELD_TOKEN`, `CLOUDFLARE_AUDIT_TOKEN`, or `VITE_*` in that file — the loader warns and refuses Shield/audit keys there. Schema upload uses a **separate** `CLOUDFLARE_API_SHIELD_TOKEN` (repo-root `.env` or export). Community Auth and Integration schema uploads must target zone **ezkey.online** (`CLOUDFLARE_ZONE_NAME=ezkey.online`). Unset `CLOUDFLARE_ZONE_ID` when the repo-root `.env` holds the **ezkey.org** zone id; the upload scripts refuse any other zone name. For Admin UI `--build`, export **`VITE_API_BASE_URL`** explicitly (not from the Pages env file; deploy scripts exit ≠ 0 if missing — no product default hostname). See [admin-ui-pages.md](admin-ui-pages.md). Template notes: **[`.env.example`](../../.env.example)**.

## Automation (`scripts/cloudflare/`)

| Script | Purpose |
|--------|---------|
| [deploy-ezkey-org-preview.sh](../../scripts/cloudflare/deploy-ezkey-org-preview.sh) | Deploy `sites/ezkey-org/` to Pages as a **preview** (requires `CLOUDFLARE_API_TOKEN` and `CLOUDFLARE_ACCOUNT_ID` on your machine). |
| [deploy-ezkey-org-production.sh](../../scripts/cloudflare/deploy-ezkey-org-production.sh) | Deploy `sites/ezkey-org/` to the Pages **production** branch (default `main` via `CLOUDFLARE_PAGES_PRODUCTION_BRANCH`); same credentials as preview. Serves the custom domain (e.g. `ezkey.org`) when the project is configured for it. |
| [deploy-admin-ui-preview.sh](../../scripts/cloudflare/deploy-admin-ui-preview.sh) | Deploy `ezkey-admin-ui/dist` to Pages as a **preview** after `npm run build:cloudflare`. **Requires** `CLOUDFLARE_PAGES_PROJECT` (no silent EXP1 default — #863). Optional `--build` also requires `VITE_API_BASE_URL`. |
| [deploy-admin-ui-production.sh](../../scripts/cloudflare/deploy-admin-ui-production.sh) | Deploy `ezkey-admin-ui/dist` to the Pages **production** branch (default `main`). **Requires** `CLOUDFLARE_PAGES_PROJECT` (no silent default — #863; community: `admin-ui-ezkey-online`). Same `--build` / `VITE_API_BASE_URL` and Pages-env loader (`EZKEY_SKIP_DOTENV=1` for community). |
| [load-pages-env.sh](../../scripts/cloudflare/load-pages-env.sh) | Shared safe loader for Pages credentials (sourced by deploy/cleanup scripts). |
| [cleanup-pages-deployments.sh](../../scripts/cloudflare/cleanup-pages-deployments.sh) | **Age-aware** cleanup of Pages **preview** deployments (default dry-run, >24h, both `ezkey-org` and `methodology-ezkey-org`). Use `--profile prudent` for 7d, `--apply` to delete, `--env production` for production history (with safeguards). |
| [cleanup-ezkey-org-previews.sh](../../scripts/cloudflare/cleanup-ezkey-org-previews.sh) | Legacy: list/delete **all** preview deployments for `ezkey-org` (no age filter). Prefer `cleanup-pages-deployments.sh`. |
| [cleanup-methodology-previews.sh](../../scripts/cloudflare/cleanup-methodology-previews.sh) | Legacy: same as above for `methodology-ezkey-org`. Prefer `cleanup-pages-deployments.sh`. |
| [audit-readonly.sh](../../scripts/cloudflare/audit-readonly.sh) | Read-only review of both zones and the live headers against [edge-posture.md](edge-posture.md) (PASS / DRIFT / INFO / SKIP). GET only, `CLOUDFLARE_AUDIT_TOKEN`; `--headers-only` needs no token. |
| [upload-auth-api-schema.sh](../../scripts/cloudflare/upload-auth-api-schema.sh) | List, upload, or delete Auth API schemas on `ezkey.online` (`--list` / `--upload` / `--delete <id>`). Requires `CLOUDFLARE_API_SHIELD_TOKEN`. Defaults: community artifact, schema `ezkey-auth-api-community`. Does not use Wrangler or the Pages token. |
| [upload-auth-api-schema-community.sh](../../scripts/cloudflare/upload-auth-api-schema-community.sh) | Thin alias of `upload-auth-api-schema.sh` (same community defaults). Upload does not change mitigation; zone posture on `ezkey.online` is **Block**. |
| [upload-integration-api-schema.sh](../../scripts/cloudflare/upload-integration-api-schema.sh) | List, upload, or delete Integration API schemas on `ezkey.online` (`--list` / `--upload` / `--delete <id>`). Same shield token. Refuses to delete the Auth schema. |
| [upload-integration-api-schema-community.sh](../../scripts/cloudflare/upload-integration-api-schema-community.sh) | Thin alias of `upload-integration-api-schema.sh` (same community defaults). Upload does not change mitigation; zone posture on `ezkey.online` is **Block**. |

Add more scripts here only when a **repeated** automation need appears (e.g. standardized production promotion, DNS verification).

Schema packaging (local, no Cloudflare call):
[`scripts/package-auth-api-cloudflare-schema.sh`](../../scripts/package-auth-api-cloudflare-schema.sh)
and
[`scripts/package-integration-api-cloudflare-schema.sh`](../../scripts/package-integration-api-cloudflare-schema.sh)
(default community / `ezkey.online`; `--server` to override) — see
[auth-api-schema-validation.md](auth-api-schema-validation.md) and
[integration-api-schema-validation.md](integration-api-schema-validation.md).

## Site source

The public static site for ezkey.org lives at **[sites/ezkey-org/](../../sites/ezkey-org/)**. Details: [ezkey-org-site.md](ezkey-org-site.md) (includes why preview URLs may still show **`ezkey-teaser.pages.dev`** — legacy hostname, same project as **`ezkey-org`**). Agent notes: **[sites/ezkey-org/AGENTS.md](../../sites/ezkey-org/AGENTS.md)**.
