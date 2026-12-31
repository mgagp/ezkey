#!/usr/bin/env bash
# Unit checks for scripts/check-doc-version-anchors.sh
#   ./scripts/check-doc-version-anchors.test.sh
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
CHECK="${ROOT}/scripts/check-doc-version-anchors.sh"
POSTURE="${ROOT}/docs/dependency-posture-admin-and-ui.md"
POM="${ROOT}/pom.xml"
failures=0

pass() { echo "PASS: $1"; }
fail_case() {
  echo "FAIL: $1" >&2
  failures=$((failures + 1))
}

if ! bash "$CHECK" >/tmp/ezkey-doc-anchors-pass.out 2>&1; then
  fail_case "check-doc-version-anchors.sh on current tree"
  cat /tmp/ezkey-doc-anchors-pass.out >&2
else
  pass "check-doc-version-anchors.sh on current tree"
fi

posture_backup="$(mktemp)"
pom_backup="$(mktemp)"
cp "$POSTURE" "$posture_backup"
cp "$POM" "$pom_backup"
restore() {
  cp "$posture_backup" "$POSTURE"
  cp "$pom_backup" "$POM"
}
trap 'restore; rm -f "$posture_backup" "$pom_backup"' EXIT

replace_once() {
  local file="$1"
  local old="$2"
  local new="$3"
  python3 - "$file" "$old" "$new" <<'PY'
from pathlib import Path
import sys
path = Path(sys.argv[1])
old, new = sys.argv[2], sys.argv[3]
text = path.read_text(encoding="utf-8")
if old not in text:
    raise SystemExit(f"fixture setup failed: {old!r} not found in {path}")
path.write_text(text.replace(old, new, 1), encoding="utf-8")
PY
}

# Stale major.minor in the posture table must fail.
replace_once "$POSTURE" \
  "| Spring Boot (Java reactor) | \`spring-boot.version\` in root [\`pom.xml\`](../pom.xml) | 4.2 |" \
  "| Spring Boot (Java reactor) | \`spring-boot.version\` in root [\`pom.xml\`](../pom.xml) | 4.1 |"
if bash "$CHECK" >/tmp/ezkey-doc-anchors-stale.out 2>&1; then
  fail_case "stale Spring Boot line should fail the check"
  cat /tmp/ezkey-doc-anchors-stale.out >&2
else
  pass "stale Spring Boot line fails the check"
fi
restore

# Token boundary: 1.7.0.99 must not satisfy MapStruct 1.7.
replace_once "$POSTURE" \
  "| MapStruct | \`mapstruct.version\` in root \`pom.xml\` | 1.7 |" \
  "| MapStruct | \`mapstruct.version\` in root \`pom.xml\` | 1.7.0.99 |"
if bash "$CHECK" >/tmp/ezkey-doc-anchors-token.out 2>&1; then
  fail_case "MapStruct 1.7.0.99 should fail token-boundary matching"
  cat /tmp/ezkey-doc-anchors-token.out >&2
else
  pass "MapStruct 1.7.0.99 fails token-boundary matching"
fi
restore

# Token boundary: 1.70 must not satisfy MapStruct 1.7.
replace_once "$POSTURE" \
  "| MapStruct | \`mapstruct.version\` in root \`pom.xml\` | 1.7 |" \
  "| MapStruct | \`mapstruct.version\` in root \`pom.xml\` | 1.70 |"
if bash "$CHECK" >/tmp/ezkey-doc-anchors-170.out 2>&1; then
  fail_case "MapStruct 1.70 should fail token-boundary matching"
  cat /tmp/ezkey-doc-anchors-170.out >&2
else
  pass "MapStruct 1.70 fails token-boundary matching"
fi
restore

# Patch bump on a simulated dependabot/* branch must pass: docs stay unchanged.
replace_once "$POM" \
  "<mapstruct.version>1.7.0</mapstruct.version>" \
  "<mapstruct.version>1.7.1</mapstruct.version>"
if ! GITHUB_HEAD_REF="dependabot/maven/com.puppycrawl.tools-mapstruct-1.7.1" \
  bash "$CHECK" >/tmp/ezkey-doc-anchors-patch.out 2>&1; then
  fail_case "MapStruct 1.7.0 to 1.7.1 patch bump on dependabot/* should pass"
  cat /tmp/ezkey-doc-anchors-patch.out >&2
else
  pass "MapStruct patch bump on dependabot/* passes without a doc edit"
fi
restore

if ! bash "$CHECK" >/tmp/ezkey-doc-anchors-restored.out 2>&1; then
  fail_case "check did not pass after restoring fixtures"
  cat /tmp/ezkey-doc-anchors-restored.out >&2
else
  pass "check passes after restoring fixtures"
fi

if [[ "$failures" -ne 0 ]]; then
  echo "check-doc-version-anchors.test.sh FAILED (${failures})" >&2
  exit 1
fi
echo "check-doc-version-anchors.test.sh passed"
