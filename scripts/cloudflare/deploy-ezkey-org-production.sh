#!/usr/bin/env bash
# Deploy sites/ezkey-org to Cloudflare Pages as a PRODUCTION deployment (production branch).
# No build step — static HTML/CSS as in git.
#
# Requires: npx, Wrangler, CLOUDFLARE_API_TOKEN, CLOUDFLARE_ACCOUNT_ID
#
# Usage (from repo root):
#   ./scripts/cloudflare/deploy-ezkey-org-production.sh
#
# Credentials: process env, then ~/.config/ezkey/cloudflare-pages.env
# (see scripts/cloudflare/load-pages-env.sh). Deprecated: repo-root .env.
#
# Optional:
#   CLOUDFLARE_PAGES_PROJECT=ezkey-org ./scripts/cloudflare/deploy-ezkey-org-production.sh
#   CLOUDFLARE_PAGES_PRODUCTION_BRANCH=main ./scripts/cloudflare/deploy-ezkey-org-production.sh
#
# Must match the project's "production branch" in Cloudflare Pages (often main). Traffic for
# the custom domain (e.g. ezkey.org) follows this branch's latest production deployment.

set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
# shellcheck source=scripts/cloudflare/load-pages-env.sh
source "$ROOT/scripts/cloudflare/load-pages-env.sh"

PROJECT="${CLOUDFLARE_PAGES_PROJECT:-ezkey-org}"
BRANCH="${CLOUDFLARE_PAGES_PRODUCTION_BRANCH:-main}"
SITE_DIR="$ROOT/sites/ezkey-org"

if [[ -z "${CLOUDFLARE_API_TOKEN:-}" ]]; then
  echo "error: set CLOUDFLARE_API_TOKEN" >&2
  exit 1
fi
if [[ -z "${CLOUDFLARE_ACCOUNT_ID:-}" ]]; then
  echo "error: set CLOUDFLARE_ACCOUNT_ID" >&2
  exit 1
fi

if [[ ! -d "$SITE_DIR" ]] || [[ ! -f "$SITE_DIR/index.html" ]]; then
  echo "error: $SITE_DIR missing or index.html not found" >&2
  exit 1
fi

echo "Deploying ezkey.org static site to Cloudflare Pages production (project=$PROJECT, branch=$BRANCH)..."

cd "$ROOT"
# Refresh committed portal OpenAPI copies from specs/ before Pages deploy (#833 / #977).
bash "$ROOT/scripts/sync-ezkey-org-api-specs.sh"
exec npx wrangler pages deploy sites/ezkey-org \
  --project-name="$PROJECT" \
  --branch="$BRANCH" \
  --commit-message "${DEPLOY_COMMIT_MSG:-ezkey-org production ${BRANCH}}"
