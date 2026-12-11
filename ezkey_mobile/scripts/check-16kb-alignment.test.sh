#!/usr/bin/env bash
# Fixture tests for APK/AAB ZIP extract used by the 16 KB alignment gate.
# Covers the Python zipfile fallback when unzip is missing (Windows Git Bash).
# No Android SDK / NDK required.
#
# Usage (from ezkey_mobile/):
#   ./scripts/check-16kb-alignment.test.sh
#
# Wired into CI js-validate alongside the other mobile script self-tests.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=lib/zip-extract.sh
source "${SCRIPT_DIR}/lib/zip-extract.sh"

TMP="$(mktemp -d "${TMPDIR:-/tmp}/ezkey-16kb-zip-test.XXXXXX")"
trap 'rm -rf "$TMP"' EXIT

pass=0
fail=0

assert_eq() {
  local label="$1"
  local expected="$2"
  local actual="$3"
  if [[ "$expected" == "$actual" ]]; then
    echo "PASS  ${label}"
    pass=$((pass + 1))
  else
    echo "FAIL  ${label}: expected '${expected}', got '${actual}'" >&2
    fail=$((fail + 1))
  fi
}

assert_file() {
  local label="$1"
  local path="$2"
  if [[ -f "$path" ]]; then
    echo "PASS  ${label}"
    pass=$((pass + 1))
  else
    echo "FAIL  ${label}: missing ${path}" >&2
    fail=$((fail + 1))
  fi
}

assert_contains() {
  local label="$1"
  local haystack="$2"
  local needle="$3"
  if [[ "$haystack" == *"$needle"* ]]; then
    echo "PASS  ${label}"
    pass=$((pass + 1))
  else
    echo "FAIL  ${label}: expected to contain '${needle}', got: ${haystack}" >&2
    fail=$((fail + 1))
  fi
}

# Minimal APK-shaped + AAB-shaped members (gate looks under */lib/<abi>/*.so).
FIXTURE_ZIP="${TMP}/fixture.apk"
python3 - <<EOF
import zipfile
from pathlib import Path
zpath = Path(r"${FIXTURE_ZIP}")
with zipfile.ZipFile(zpath, "w") as zf:
    zf.writestr("lib/arm64-v8a/libsample.so", b"\x7fELFapk-arm64")
    zf.writestr("base/lib/x86_64/libsample.so", b"\x7fELFaab-x64")
    zf.writestr("META-INF/MANIFEST.MF", b"Manifest-Version: 1.0\n")
EOF

echo "==> fixture: ${FIXTURE_ZIP}"

# --- 1) Prefer unzip when available ---
if command -v unzip >/dev/null 2>&1; then
  DEST1="${TMP}/out-unzip"
  unset EZKEY_16KB_FORCE_ZIP_EXTRACTOR || true
  line1="$(extract_zip_to_dir "$FIXTURE_ZIP" "$DEST1")"
  assert_contains "auto prefers unzip" "$line1" "extract: unzip"
  assert_file "unzip extracted arm64 .so" "${DEST1}/lib/arm64-v8a/libsample.so"
  assert_file "unzip extracted x86_64 .so" "${DEST1}/base/lib/x86_64/libsample.so"
else
  echo "SKIP  unzip not on PATH (auto-prefer case)"
fi

# --- 2) Forced Python path (simulates missing unzip) ---
DEST2="${TMP}/out-python"
export EZKEY_16KB_FORCE_ZIP_EXTRACTOR=python
line2="$(extract_zip_to_dir "$FIXTURE_ZIP" "$DEST2")"
unset EZKEY_16KB_FORCE_ZIP_EXTRACTOR
assert_contains "forced python extractor" "$line2" "extract: python"
assert_file "python extracted arm64 .so" "${DEST2}/lib/arm64-v8a/libsample.so"
assert_file "python extracted x86_64 .so" "${DEST2}/base/lib/x86_64/libsample.so"
if cmp -s "${DEST2}/lib/arm64-v8a/libsample.so" <(printf '\x7fELFapk-arm64'); then
  echo "PASS  python arm64 payload"
  pass=$((pass + 1))
else
  echo "FAIL  python arm64 payload mismatch" >&2
  fail=$((fail + 1))
fi

# --- 3) PATH without unzip still succeeds via Python (real fallback) ---
# /usr/bin often has both unzip and python3. Use a shadow bin with python3 plus
# the few coreutils extract_zip_to_dir needs, and omit unzip.
DEST3="${TMP}/out-no-unzip"
SHADOW="${TMP}/shadow-bin"
mkdir -p "$SHADOW"
PY_RESOLVED="$(command -v python3 || command -v python || true)"
if [[ -z "$PY_RESOLVED" ]]; then
  echo "FAIL  no python3/python to place in shadow PATH" >&2
  fail=$((fail + 1))
else
  ln -sf "$PY_RESOLVED" "${SHADOW}/python3"
  for util in mkdir cat uname; do
    util_path="$(command -v "$util" || true)"
    if [[ -n "$util_path" ]]; then
      ln -sf "$util_path" "${SHADOW}/${util}"
    fi
  done
  unset EZKEY_16KB_FORCE_ZIP_EXTRACTOR || true
  line3="$(
    PATH="$SHADOW" extract_zip_to_dir "$FIXTURE_ZIP" "$DEST3"
  )"
  assert_contains "PATH without unzip uses python" "$line3" "extract: python"
  assert_file "fallback extracted arm64 .so" "${DEST3}/lib/arm64-v8a/libsample.so"
fi

# --- 4) Neither unzip nor a working Python → clear actionable error ---
# Keep real coreutils on PATH; prepend stubs so python3/python/py all fail.
BROKEN_BIN="${TMP}/broken-bin"
mkdir -p "$BROKEN_BIN"
for name in python3 python py; do
  cat >"${BROKEN_BIN}/${name}" <<'EOF'
#!/usr/bin/env bash
exit 1
EOF
  chmod +x "${BROKEN_BIN}/${name}"
done
err4=""
rc4=0
set +e
err4="$(
  PATH="${BROKEN_BIN}:${PATH}" \
  EZKEY_PYTHON="${BROKEN_BIN}/python3" \
  EZKEY_16KB_FORCE_ZIP_EXTRACTOR=python \
  extract_zip_to_dir "$FIXTURE_ZIP" "${TMP}/out-fail" 2>&1
)"
rc4=$?
set -e
if [[ "$rc4" -ne 0 ]]; then
  echo "PASS  missing tools exits non-zero (rc=${rc4})"
  pass=$((pass + 1))
else
  echo "FAIL  missing tools should fail" >&2
  fail=$((fail + 1))
fi
assert_contains "missing-tools message mentions unzip" "$err4" "unzip"
assert_contains "missing-tools message mentions Python" "$err4" "Python"

# --- 5) path_for_python_zip_extract is identity on Linux/macOS ---
case "$(uname -s)" in
  Linux* | Darwin*)
    sample="/tmp/ezkey-sample.apk"
    converted="$(path_for_python_zip_extract "$sample")"
    assert_eq "path_for_python identity on $(uname -s)" "$sample" "$converted"
    ;;
  *)
    echo "SKIP  path identity check on $(uname -s) (cygpath may rewrite)"
    ;;
esac

echo
echo "==> Summary: ${pass} passed, ${fail} failed"
if [[ "$fail" -gt 0 ]]; then
  echo "error: check-16kb-alignment ZIP extract self-test failed" >&2
  exit 1
fi
echo "OK: check-16kb-alignment ZIP extract self-test passed"
exit 0
