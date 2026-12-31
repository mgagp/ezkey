#!/usr/bin/env bash
# Unit checks for scripts/check-doc-version-anchors.sh
#   ./scripts/check-doc-version-anchors.test.sh
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
CHECK="${ROOT}/scripts/check-doc-version-anchors.sh"
POSTURE="${ROOT}/docs/dependency-posture-admin-and-ui.md"
failures=0

if ! bash "$CHECK" >/tmp/ezkey-doc-anchors-pass.out 2>&1; then
  echo "FAIL: check-doc-version-anchors.sh on current tree" >&2
  cat /tmp/ezkey-doc-anchors-pass.out >&2
  failures=$((failures + 1))
else
  echo "PASS: check-doc-version-anchors.sh on current tree"
fi

backup="$(mktemp)"
cp "$POSTURE" "$backup"
restore() {
  cp "$backup" "$POSTURE"
  rm -f "$backup"
}
trap restore EXIT

# Deliberately stale Spring Boot cell; restored before exit. Not committed.
python3 - "$POSTURE" <<'PY'
from pathlib import Path
import sys
path = Path(sys.argv[1])
text = path.read_text(encoding="utf-8")
old = "| Spring Boot (Java reactor) | `spring-boot.version` in root [`pom.xml`](../pom.xml) | 4.2.1 |"
new = "| Spring Boot (Java reactor) | `spring-boot.version` in root [`pom.xml`](../pom.xml) | 4.1.1 |"
if old not in text:
    raise SystemExit("fixture setup failed: current Spring Boot anchor not found")
path.write_text(text.replace(old, new, 1), encoding="utf-8")
PY

if bash "$CHECK" >/tmp/ezkey-doc-anchors-stale.out 2>&1; then
  echo "FAIL: stale Spring Boot anchor should fail the check" >&2
  cat /tmp/ezkey-doc-anchors-stale.out >&2
  failures=$((failures + 1))
else
  echo "PASS: stale Spring Boot anchor fails the check"
fi

restore
trap - EXIT

if ! bash "$CHECK" >/tmp/ezkey-doc-anchors-restored.out 2>&1; then
  echo "FAIL: check did not pass after restoring the living anchor" >&2
  cat /tmp/ezkey-doc-anchors-restored.out >&2
  failures=$((failures + 1))
else
  echo "PASS: check passes after restoring the living anchor"
fi

if [[ "$failures" -ne 0 ]]; then
  echo "check-doc-version-anchors.test.sh FAILED (${failures})" >&2
  exit 1
fi
echo "check-doc-version-anchors.test.sh passed"
