#!/usr/bin/env bash
# Local, NO Cloudflare token, NO Cloudflare call: regenerate both community schemas
# from the current worktree and show whether they differ from --prev.
# usage: s0-shield-check.sh --sha <sha> --prev <prev-sha>   (run from a clean worktree at --sha)
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=common.sh
. "$HERE/common.sh"
window_parse_args "$@" || { window_usage_common; exit 0; }
[ -n "${WINDOW_PREV:-}" ] || window_die "missing --prev"

ROOT="$(git rev-parse --show-toplevel 2>/dev/null || true)"
[ -n "$ROOT" ] || window_die "run from a git worktree"
cd "$ROOT"

./scripts/package-auth-api-cloudflare-schema.sh >/dev/null
./scripts/package-integration-api-cloudflare-schema.sh >/dev/null
echo "git status specs (empty = packaged artifacts identical to commit):"
git status --short specs || true
if git diff --quiet "$WINDOW_PREV" "$WINDOW_SHA" -- \
  specs/auth-api/deployments/community-cloudflare-openapi.json \
  specs/integration-api/deployments/community-cloudflare-openapi.json
then
  echo "diff ${WINDOW_PREV:0:8}..${WINDOW_SHORT} on both community specs: none"
else
  echo "diff ${WINDOW_PREV:0:8}..${WINDOW_SHORT} on both community specs: CHANGED"
fi
