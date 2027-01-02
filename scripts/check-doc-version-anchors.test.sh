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

expect_fail() {
  local label="$1"
  local out="$2"
  if bash "$CHECK" >"$out" 2>&1; then
    fail_case "$label"
    cat "$out" >&2
  else
    pass "$label"
  fi
}

# Fail, and fail for the stated reason.
expect_fail_with() {
  local label="$1"
  local out="$2"
  local reason="$3"
  if bash "$CHECK" >"$out" 2>&1; then
    fail_case "$label (check passed)"
    cat "$out" >&2
  elif ! grep -qF -- "$reason" "$out"; then
    fail_case "$label (missing reason: $reason)"
    cat "$out" >&2
  else
    pass "$label"
  fi
}

# Stale major.minor in the posture table must fail.
replace_once "$POSTURE" \
  "| Spring Boot (Java reactor) | \`spring-boot.version\` in root [\`pom.xml\`](../pom.xml) | 4.2 |" \
  "| Spring Boot (Java reactor) | \`spring-boot.version\` in root [\`pom.xml\`](../pom.xml) | 4.1 |"
expect_fail "stale Spring Boot line fails the check" /tmp/ezkey-doc-anchors-stale.out
restore

# Token boundary: 1.7.0.99 must not satisfy MapStruct 1.7.
replace_once "$POSTURE" \
  "| MapStruct | \`mapstruct.version\` in root \`pom.xml\` | 1.7 |" \
  "| MapStruct | \`mapstruct.version\` in root \`pom.xml\` | 1.7.0.99 |"
expect_fail "MapStruct 1.7.0.99 fails token-boundary matching" /tmp/ezkey-doc-anchors-token.out
restore

# Token boundary: 1.70 must not satisfy MapStruct 1.7.
replace_once "$POSTURE" \
  "| MapStruct | \`mapstruct.version\` in root \`pom.xml\` | 1.7 |" \
  "| MapStruct | \`mapstruct.version\` in root \`pom.xml\` | 1.70 |"
expect_fail "MapStruct 1.70 fails token-boundary matching" /tmp/ezkey-doc-anchors-170.out
restore

# Swapped Spring Boot and SpringDoc anchors must fail.
python3 - "$POSTURE" <<'PY'
from pathlib import Path
import sys
path = Path(sys.argv[1])
text = path.read_text(encoding="utf-8")
text = text.replace(
    "| Spring Boot (Java reactor) | `spring-boot.version` in root [`pom.xml`](../pom.xml) | 4.2 |",
    "| Spring Boot (Java reactor) | `spring-boot.version` in root [`pom.xml`](../pom.xml) | TMP_BOOT |",
    1,
)
text = text.replace(
    "| SpringDoc OpenAPI | `springdoc.version` in root `pom.xml` | 3.3 |",
    "| SpringDoc OpenAPI | `springdoc.version` in root `pom.xml` | 4.2 |",
    1,
)
text = text.replace("TMP_BOOT", "3.3", 1)
path.write_text(text, encoding="utf-8")
PY
expect_fail "swapped rows fail" /tmp/ezkey-doc-anchors-swap.out
restore

# Cycling the three Maven rows must fail.
python3 - "$POSTURE" <<'PY'
from pathlib import Path
import sys
path = Path(sys.argv[1])
text = path.read_text(encoding="utf-8")
text = text.replace(
    "| Spring Boot (Java reactor) | `spring-boot.version` in root [`pom.xml`](../pom.xml) | 4.2 |",
    "| Spring Boot (Java reactor) | `spring-boot.version` in root [`pom.xml`](../pom.xml) | 1.7 |",
    1,
)
text = text.replace(
    "| SpringDoc OpenAPI | `springdoc.version` in root `pom.xml` | 3.3 |",
    "| SpringDoc OpenAPI | `springdoc.version` in root `pom.xml` | 4.2 |",
    1,
)
text = text.replace(
    "| MapStruct | `mapstruct.version` in root `pom.xml` | 1.7 |",
    "| MapStruct | `mapstruct.version` in root `pom.xml` | 3.3 |",
    1,
)
path.write_text(text, encoding="utf-8")
PY
expect_fail "cycled Maven rows fail" /tmp/ezkey-doc-anchors-cycle.out
restore

# Pre-release table value must fail.
replace_once "$POSTURE" \
  "| MapStruct | \`mapstruct.version\` in root \`pom.xml\` | 1.7 |" \
  "| MapStruct | \`mapstruct.version\` in root \`pom.xml\` | 1.7-RC1 |"
expect_fail "pre-release posture value 1.7-RC1 fails" /tmp/ezkey-doc-anchors-rc.out
restore

# Pre-release manifest value must fail.
replace_once "$POM" \
  "<mapstruct.version>1.7.0</mapstruct.version>" \
  "<mapstruct.version>1.7.0-RC1</mapstruct.version>"
expect_fail "pre-release mapstruct.version 1.7.0-RC1 fails" /tmp/ezkey-doc-anchors-pom-rc.out
restore

# XML comments must be ignored.
python3 - "$POM" <<'PY'
from pathlib import Path
import sys
path = Path(sys.argv[1])
text = path.read_text(encoding="utf-8")
needle = "<mapstruct.version>1.7.0</mapstruct.version>"
if needle not in text:
    raise SystemExit("fixture setup failed: mapstruct.version not found")
path.write_text(
    text.replace(needle, "<!-- <mapstruct.version>9.9.9</mapstruct.version> -->\n\t\t" + needle, 1),
    encoding="utf-8",
)
PY
if ! bash "$CHECK" >/tmp/ezkey-doc-anchors-comment.out 2>&1; then
  fail_case "commented mapstruct.version must be ignored"
  cat /tmp/ezkey-doc-anchors-comment.out >&2
else
  pass "commented mapstruct.version is ignored"
fi
restore

# Duplicate Maven properties must fail.
python3 - "$POM" <<'PY'
from pathlib import Path
import sys
path = Path(sys.argv[1])
text = path.read_text(encoding="utf-8")
needle = "<mapstruct.version>1.7.0</mapstruct.version>"
if needle not in text:
    raise SystemExit("fixture setup failed: mapstruct.version not found")
path.write_text(text.replace(needle, needle + "\n\t\t" + needle, 1), encoding="utf-8")
PY
expect_fail "duplicate mapstruct.version fails" /tmp/ezkey-doc-anchors-dup.out
restore

# An identical duplicate posture row is ambiguous.
mapstruct_row="| MapStruct | \`mapstruct.version\` in root \`pom.xml\` | 1.7 |"
replace_once "$POSTURE" "$mapstruct_row" "${mapstruct_row}"$'\n'"${mapstruct_row}"
expect_fail_with "duplicate MapStruct posture row fails" /tmp/ezkey-doc-anchors-row-dup.out \
  "posture table has 2 candidate rows for MapStruct / mapstruct.version"
restore

# One row matching by layer only and one by source only are ambiguous, even with valid anchors.
replace_once "$POSTURE" "$mapstruct_row" \
  "| MapStruct | annotation processor | 1.7 |"$'\n'"| Bean mapping | \`mapstruct.version\` in root \`pom.xml\` | 1.7 |"
expect_fail_with "layer-only and source-only MapStruct rows fail" /tmp/ezkey-doc-anchors-row-split.out \
  "posture table has 2 candidate rows for MapStruct / mapstruct.version"
restore

# A Maven value must be a whole MAJOR.MINOR.PATCH release, not just start like one.
for bad in "1.7.0.M1" "1.7.0garbage"; do
  replace_once "$POM" \
    "<mapstruct.version>1.7.0</mapstruct.version>" \
    "<mapstruct.version>${bad}</mapstruct.version>"
  expect_fail_with "mapstruct.version ${bad} fails" "/tmp/ezkey-doc-anchors-pom-${bad}.out" \
    "mapstruct.version is not a MAJOR.MINOR.PATCH release: '${bad}'"
  restore
done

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
