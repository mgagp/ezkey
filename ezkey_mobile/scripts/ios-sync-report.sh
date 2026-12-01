#!/usr/bin/env bash
# ios-sync-report — what changed in ezkey_mobile since the last iOS sync, sorted by iOS impact.
#
# The last synced commit is the "iOS synced through" line of docs/IOS_ANDROID_PARITY.md. A sync PR
# moves that line to the main commit it started from, so the next sync starts here, not from a guess.
#
# Usage: scripts/ios-sync-report.sh [--since <sha>] [<target-ref>]   (default target: origin/main)
# Tags per commit (a commit can carry several):
#   ANDROID-NATIVE  android/**                        → port or record why iOS needs nothing
#   IOS             ios/** except Podfile.lock        → iOS native change in the same commit
#   SHARED-TS       app/**, App.tsx, index.js, app.json, RN/Babel/Metro config
#                                                     → runs on iOS as is: test it on the simulator
#   DEPS            package.json, yarn.lock, Pods     → yarn install, pod install, rebuild
#   E2E             maestro/**                        → check appId / platform branches on iOS
#   OTHER           tests, docs, scripts, licenses    → read only if the subject suggests it
# Exit: 0 report printed, 2 usage or missing marker.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PARITY_DOC="$ROOT/docs/IOS_ANDROID_PARITY.md"
SINCE=""
TARGET="origin/main"

while [[ $# -gt 0 ]]; do
  case "$1" in
    --since) SINCE="${2:?--since needs a sha}"; shift 2 ;;
    -h|--help) sed -n '2,16p' "${BASH_SOURCE[0]}"; exit 0 ;;
    *) TARGET="$1"; shift ;;
  esac
done

if [[ -z "$SINCE" ]]; then
  SINCE="$(sed -nE 's/^\*\*iOS synced through:\*\* `([0-9a-f]{7,40})`.*/\1/p' "$PARITY_DOC" | head -1)"
  if [[ -z "$SINCE" ]]; then
    echo "ios-sync-report: no 'iOS synced through' line in $PARITY_DOC" >&2
    exit 2
  fi
fi

cd "$ROOT"
for ref in "$SINCE" "$TARGET"; do
  git rev-parse --verify --quiet "$ref^{commit}" >/dev/null || {
    echo "ios-sync-report: unknown commit or ref $ref (git fetch?)" >&2; exit 2; }
done

echo "iOS sync report: $(git rev-parse --short "$SINCE")..$TARGET ($(git rev-list --count "$SINCE..$TARGET") commits on the branch)"
echo

count=0
port=0
while IFS= read -r sha; do
  files="$(git diff-tree --no-commit-id --name-only -r "$sha" -- . | sed 's#^ezkey_mobile/##')"
  tags=""
  grep -q '^android/' <<<"$files" && tags+=" ANDROID-NATIVE"
  grep -v '^ios/Podfile\.lock$' <<<"$files" | grep -q '^ios/' && tags+=" IOS"
  grep -qE '^(app/|App\.tsx$|index\.js$|app\.json$|(babel|metro|react-native)\.config\.js$)' <<<"$files" \
    && tags+=" SHARED-TS"
  grep -qE '^(package\.json|yarn\.lock|ios/Podfile(\.lock)?|Gemfile(\.lock)?)$' <<<"$files" && tags+=" DEPS"
  grep -q '^maestro/' <<<"$files" && tags+=" E2E"
  [[ -z "$tags" ]] && tags=" OTHER"
  flag="  "
  if [[ "$tags" == *ANDROID-NATIVE* && "$tags" != *IOS* ]]; then
    flag="⚠ "
    port=$((port + 1))
  fi
  printf '%s%s %s [%s]\n' "$flag" "$(git log -1 --format='%h %ad' --date=short "$sha")" \
    "$(git log -1 --format=%s "$sha")" "${tags# }"
  count=$((count + 1))
done < <(git rev-list --reverse "$SINCE..$TARGET" -- .)

echo
echo "$count commits touch ezkey_mobile; $port marked ⚠ (Android native without an iOS change)."
echo "Next: follow docs/IOS_ANDROID_PARITY.md § Sync with Android."
