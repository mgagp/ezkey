#!/usr/bin/env bash
# Fixture tests for s0-shield-check.sh: the real helper and packaging scripts run inside a
# throwaway git repository with minimal specs. No network, no Cloudflare, no app stack.
set -euo pipefail
SRC="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
REPO="$TMP/repo"
fail=0

unset WINDOW_SHA WINDOW_PREV EZKEY_AUTH_CLOUDFLARE_SERVER_URL EZKEY_INTEGRATION_CLOUDFLARE_SERVER_URL

mkdir -p "$REPO/scripts/lightsail/window"
cp "$SRC/scripts/lightsail/window/s0-shield-check.sh" "$SRC/scripts/lightsail/window/common.sh" \
  "$REPO/scripts/lightsail/window/"
for a in auth integration; do
  cp "$SRC/scripts/package-$a-api-cloudflare-schema.sh" "$REPO/scripts/"
  mkdir -p "$REPO/specs/$a-api/deployments"
done

write_spec() { # <api> <version>
  local paths
  if [ "$1" = auth ]; then
    paths='"/api/v1/public/instance-info":{},"/api/v1/enrollments/bind":{},"/api/v1/enrollments/verify":{},"/api/v1/enrollments/instance-info":{},"/api/v1/auth-attempts/pending":{},"/api/v1/auth-attempts/respond":{}'
  else
    paths='"/api/v1/auth-attempts":{},"/api/v1/auth-attempts/{id}/wait":{},"/api/v1/auth-attempts/{id}/cancel":{}'
  fi
  printf '{"openapi":"3.1.0","info":{"title":"f","version":"%s"},"paths":{%s}}\n' "$2" "$paths" \
    >"$REPO/specs/$1-api/openapi-spec.json"
}
g() { git -C "$REPO" -c user.name=t -c user.email=t@example.invalid -c commit.gpgsign=false "$@"; }
commit() { g add -A && g commit -q --allow-empty -m "$1" && SHA="$(g rev-parse HEAD)"; }
package() { # <api>: refresh the committed community package
  "$REPO/scripts/package-$1-api-cloudflare-schema.sh" >/dev/null
}
full_hash() { sha256sum "$REPO/specs/$1-api/deployments/community-cloudflare-openapi.json" | cut -c1-64; }

run() { # [extra args]; sets OUT and RC
  set +e
  OUT="$(cd "$REPO" && ./scripts/lightsail/window/s0-shield-check.sh --sha "$SHA" --prev "$BASE_SHA" "$@" 2>&1)"
  RC=$?
  set -e
}
check() { # <name> <expected rc> <auth verdict> <integration verdict>
  local ok=1
  [ "$RC" = "$2" ] || ok=0
  grep -q "^auth: $3 - " <<<"$OUT" || ok=0
  grep -q "^integration: $4 - " <<<"$OUT" || ok=0
  report "$1" "$ok"
}
report() { # <name> <ok>
  if [ "$2" = 1 ]; then
    echo "ok   $1"
  else
    echo "FAIL $1 (rc=${RC:-?})"
    printf '%s\n' "${OUT:-}"
    fail=1
  fi
}

g init -q
for a in auth integration; do write_spec "$a" 1; package "$a"; done
commit baseline
BASE_SHA="$SHA"
AUTH="$(full_hash auth)"
INTEG="$(full_hash integration)"
both=(--auth-baseline "$AUTH" --integration-baseline "$INTEG")

run "${both[@]}"
check "neither changed" 0 UNCHANGED UNCHANGED
report "worktree untouched" "$([ -z "$(g status --porcelain)" ] && echo 1 || echo 0)"

run
check "both baselines missing" 0 UNKNOWN UNKNOWN
run --auth-baseline "$AUTH"
check "one baseline missing" 0 UNCHANGED UNKNOWN
run --auth-baseline "${AUTH:0:8}" --integration-baseline "$INTEG"
check "partial evidence is not a full match" 0 PREFIX-MATCH UNCHANGED
run --auth-baseline "${AUTH:0:7}" --integration-baseline 'not-a-hash'
check "too short or non-hex baseline" 0 UNKNOWN UNKNOWN
run --integration-baseline "$INTEG" --auth-baseline
check "baseline flag without value" 0 UNKNOWN UNCHANGED
run "${both[@]}" --auth-baseline "$INTEG"
check "ambiguous baseline" 0 UNKNOWN UNCHANGED
run --auth-baseline "$(printf '%s' "$AUTH" | tr 'a-f' 'A-F')" --integration-baseline "$INTEG"
check "upper-case baseline" 0 UNCHANGED UNCHANGED
run --auth-basline "$AUTH"
report "typo in an option is refused" "$([ "$RC" = 2 ] && grep -q 'unknown argument' <<<"$OUT" && echo 1 || echo 0)"

# Stale committed package: the source contract moves, the committed package does not.
write_spec auth 2
commit "auth contract only"
run "${both[@]}"
check "Auth only, stale committed package" 0 CHANGED UNCHANGED
run --auth-baseline "${AUTH:0:8}" --integration-baseline "${INTEG:0:8}"
check "Auth only, prefix evidence" 0 CHANGED PREFIX-MATCH

write_spec auth 1
write_spec integration 2
commit "integration contract only"
run "${both[@]}"
check "Integration only" 0 UNCHANGED CHANGED

write_spec auth 2
commit "both contracts"
run "${both[@]}"
check "both changed" 0 CHANGED CHANGED

# Only the committed package changes; the fresh output still equals the uploaded one.
write_spec auth 1
write_spec integration 1
echo '{}' >"$REPO/specs/auth-api/deployments/community-cloudflare-openapi.json"
commit "committed package only"
run "${both[@]}"
check "committed file differs, fresh output matches" 0 UNCHANGED UNCHANGED

sha_now="$SHA"
SHA="$BASE_SHA"
run "${both[@]}"
report "mismatched target is refused" "$([ "$RC" = 2 ] && grep -q 'not --sha' <<<"$OUT" && ! grep -q UNCHANGED <<<"$OUT" && echo 1 || echo 0)"
SHA="$sha_now"

write_spec auth 9
run "${both[@]}"
check "uncommitted contract edit" 2 UNKNOWN UNCHANGED
write_spec auth 1

echo 'not json' >"$REPO/specs/auth-api/openapi-spec.json"
commit "broken auth spec"
run "${both[@]}"
check "Auth packaging failure" 2 UNKNOWN UNCHANGED
write_spec auth 1
echo 'not json' >"$REPO/specs/integration-api/openapi-spec.json"
commit "broken integration spec"
run "${both[@]}"
check "Integration packaging failure" 2 UNCHANGED UNKNOWN

[ "$fail" = 0 ] && echo "all tests passed"
exit "$fail"
