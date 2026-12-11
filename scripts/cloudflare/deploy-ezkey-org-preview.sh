#!/usr/bin/env bash
# Deploy sites/ezkey-org to Cloudflare Pages as a PREVIEW deployment (not production branch).
# Requires: npx (Node), Wrangler (installed via npx), and a Cloudflare API token with Pages write.
#
# Usage (from repo root):
#   export CLOUDFLARE_API_TOKEN="..."   # Account API token with Pages:Edit (or Workers + Pages as per your template)
#   export CLOUDFLARE_ACCOUNT_ID="..."  # Dashboard → account overview
#   ./scripts/cloudflare/deploy-ezkey-org-preview.sh
#
# Credentials (prefer process env, then ~/.config/ezkey/cloudflare-pages.env):
#   CLOUDFLARE_API_TOKEN, CLOUDFLARE_ACCOUNT_ID — see scripts/cloudflare/load-pages-env.sh
#   and docs/cloudflare/README.md. Deprecated: repo-root .env (allowlisted keys only).
#   Shield/audit tokens stay out of the Pages env file.
#
# Optional:
#   PREVIEW_BRANCH=my-feature ./scripts/cloudflare/deploy-ezkey-org-preview.sh
#   CLOUDFLARE_PAGES_PROJECT=ezkey-org ./scripts/cloudflare/deploy-ezkey-org-preview.sh
#
# Production (after preview approval): deploy-ezkey-org-production.sh (same directory)
# Bulk cleanup of old preview deployments: cleanup-ezkey-org-previews.sh (same directory)
#
# Preview vs production: Wrangler uses --branch. A branch name other than the project's
# production branch (e.g. main) creates a preview deployment with its own *.pages.dev URL.

set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
# shellcheck source=scripts/cloudflare/load-pages-env.sh
source "$ROOT/scripts/cloudflare/load-pages-env.sh"

PROJECT="${CLOUDFLARE_PAGES_PROJECT:-ezkey-org}"
BRANCH="${PREVIEW_BRANCH:-preview-$(date -u +%Y%m%d-%H%M%S)}"

if [[ -z "${CLOUDFLARE_API_TOKEN:-}" ]]; then
  echo "error: set CLOUDFLARE_API_TOKEN (see scripts/cloudflare/deploy-ezkey-org-preview.sh header)" >&2
  exit 1
fi
if [[ -z "${CLOUDFLARE_ACCOUNT_ID:-}" ]]; then
  echo "error: set CLOUDFLARE_ACCOUNT_ID" >&2
  exit 1
fi

cd "$ROOT"
# Refresh committed portal OpenAPI copies from specs/ before Pages deploy (#833 / #977).
bash "$ROOT/scripts/sync-ezkey-org-api-specs.sh"
exec npx wrangler pages deploy sites/ezkey-org \
  --project-name="$PROJECT" \
  --branch="$BRANCH" \
  --commit-message "${DEPLOY_COMMIT_MSG:-preview deploy ${BRANCH}}"
