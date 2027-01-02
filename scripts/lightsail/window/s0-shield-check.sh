#!/usr/bin/env bash
# Local, NO Cloudflare token, NO Cloudflare call: package both community API Shield schemas from
# the checkout at --sha into temporary files, and compare each one with the SHA-256 of the package
# last uploaded for that API (docs/lightsail/community/DEPLOYED.md). Committed packages are never
# read: they can be stale in either direction (#1847 item 4). Advisory only: it uploads nothing.
#
# usage: s0-shield-check.sh --sha <sha> --prev <prev-sha>
#          --auth-baseline <hex> --integration-baseline <hex>
#
# A baseline is the full SHA-256 (64 hex) of the uploaded package, or a prefix of at least 8 hex.
# Verdicts: CHANGED | UNCHANGED (full match) | PREFIX-MATCH (confirm) | UNKNOWN.
# Exit: 0 both APIs were packaged (read the verdicts); 2 refused, or an API could not be packaged.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=common.sh
. "$HERE/common.sh"

usage() {
  cat <<'USAGE'
usage: s0-shield-check.sh --sha <sha> --prev <prev-sha> \
         --auth-baseline <hex> --integration-baseline <hex>

  --auth-baseline <hex>         SHA-256 (or 8+ hex prefix) of the last uploaded Auth package
  --integration-baseline <hex>  Same for the Integration package
                                Both come from docs/lightsail/community/DEPLOYED.md
USAGE
  window_usage_common
}

# Take the two baseline options out before the shared parser sees the arguments.
declare -A BASELINE=([auth]="" [integration]="") BASELINE_CONFLICT=([auth]="" [integration]="")
common_args=()
while [ $# -gt 0 ]; do
  case "$1" in
    --auth-baseline | --integration-baseline)
      api="${1#--}"
      api="${api%-baseline}"
      value=""
      if [ $# -gt 1 ] && [[ "$2" != -* ]]; then
        value="${2,,}"
        shift
      fi
      [ -n "$value" ] || value="(empty)"
      if [ -n "${BASELINE[$api]}" ] && [ "${BASELINE[$api]}" != "$value" ]; then
        BASELINE_CONFLICT[$api]=1
      fi
      BASELINE[$api]="$value"
      shift
      ;;
    *)
      common_args+=("$1")
      shift
      ;;
  esac
done

window_parse_args ${common_args[@]+"${common_args[@]}"} || { usage; exit 0; }
[ "${#WINDOW_ARGV[@]}" -eq 0 ] || window_die "unknown argument: ${WINDOW_ARGV[0]}"
[ -n "${WINDOW_PREV:-}" ] || window_die "missing --prev"

ROOT="$(git rev-parse --show-toplevel 2>/dev/null || true)"
[ -n "$ROOT" ] || window_die "run from a git worktree"
cd "$ROOT"

head_sha="$(git rev-parse HEAD)"
target_sha="$(git rev-parse --verify --quiet "${WINDOW_SHA}^{commit}" || true)"
[ -n "$target_sha" ] || window_die "--sha $WINDOW_SHA does not name one commit in this clone"
[ "$target_sha" = "$head_sha" ] ||
  window_die "checkout is at ${head_sha:0:8}, not --sha ${target_sha:0:8}: run from a worktree at the target"

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

echo "API Shield check at ${head_sha:0:8} (previous deploy ${WINDOW_PREV:0:8}; verdicts use the uploaded-package baselines, not that commit)"

failed=0
for api in auth integration; do
  packager="scripts/package-$api-api-cloudflare-schema.sh"
  canonical="specs/$api-api/openapi-spec.json"
  fresh="$TMP/$api.json"

  dirty="$(git status --porcelain -- "$packager" "$canonical")"
  if [ -n "$dirty" ]; then
    echo "$api: UNKNOWN - $canonical or $packager differs from ${head_sha:0:8}; restore it and rerun"
    failed=1
    continue
  fi
  if ! env -u "EZKEY_${api^^}_CANONICAL_SPEC" "./$packager" --community --output "$fresh" >/dev/null ||
    [ ! -s "$fresh" ]; then
    echo "$api: UNKNOWN - packaging failed (see the error above); do not treat as unchanged"
    failed=1
    continue
  fi
  hash="$(sha256sum "$fresh")"
  # Git Bash and GNU prefix the line with "\" when the file name needs escaping.
  hash="${hash#\\}"
  hash="${hash%% *}"
  base="${BASELINE[$api]}"

  if [ -n "${BASELINE_CONFLICT[$api]}" ]; then
    echo "$api: UNKNOWN - fresh=$hash; --$api-baseline given twice with different values; pass one"
  elif [ -z "$base" ]; then
    echo "$api: UNKNOWN - fresh=$hash; no baseline: pass --$api-baseline from DEPLOYED.md (last upload of this API)"
  elif ! [[ "$base" =~ ^[0-9a-f]{8,64}$ ]]; then
    echo "$api: UNKNOWN - fresh=$hash; invalid baseline '$base': expected 8 to 64 hex characters"
  elif [ "${hash:0:${#base}}" != "$base" ]; then
    echo "$api: CHANGED - fresh=$hash baseline=$base; upload this API's schema (playbook 4.6)"
  elif [ "${#base}" -eq 64 ]; then
    echo "$api: UNCHANGED - fresh=$hash equals the full baseline; no upload for this API"
  else
    echo "$api: PREFIX-MATCH - fresh=$hash starts with $base; confirm the full SHA-256 before skipping the upload (playbook 4.6)"
  fi
done

[ "$failed" -eq 0 ] || exit 2
