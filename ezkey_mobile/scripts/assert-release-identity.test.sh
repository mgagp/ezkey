#!/usr/bin/env bash
# Fixture tests for the release identity gate (#1330). No Android SDK, no bundletool.
# Stubs aapt2 and java so a debug package or launcher label cannot pass as release.
#
# Usage (from ezkey_mobile/):
#   ./scripts/assert-release-identity.test.sh
#
# Wired into CI js-validate alongside the other mobile script self-tests.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SCRIPT="${SCRIPT_DIR}/assert-release-identity.sh"
TMP="$(mktemp -d "${TMPDIR:-/tmp}/ezkey-release-identity.XXXXXX")"
trap 'rm -rf "$TMP"' EXIT

BIN="${TMP}/bin"
mkdir -p "$BIN"
FAKE_JAVA_LOG="${TMP}/java.log"
touch "$FAKE_JAVA_LOG"

cat >"${BIN}/aapt2" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
if [[ "${1:-}" != dump || "${2:-}" != badging ]]; then
  echo "fake-aapt2: expected dump badging, got: $*" >&2
  exit 2
fi
if [[ "${FAKE_AAPT2_FAIL:-0}" == 1 ]]; then
  echo "badging failed" >&2
  exit 1
fi
printf '%s' "${FAKE_AAPT2_BADGING-}"
EOF

cat >"${BIN}/java" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
if [[ -n "${FAKE_JAVA_LOG:-}" ]]; then
  printf '%s\n' "$*" >>"${FAKE_JAVA_LOG}"
fi
if [[ "${FAKE_JAVA_FAIL:-0}" == 1 ]]; then
  echo "bundletool dump failed" >&2
  exit 1
fi
cmd=""
for arg in "$@"; do
  case "$arg" in
    manifest|resources) cmd="$arg" ;;
  esac
done
case "$cmd" in
  manifest) printf '%s\n' "${FAKE_JAVA_MANIFEST:?}" ;;
  resources) printf '%s\n' "${FAKE_JAVA_RESOURCES:?}" ;;
  *)
    echo "fake-java: no dump command in: $*" >&2
    exit 2
    ;;
esac
EOF
chmod +x "${BIN}/aapt2" "${BIN}/java"

APK="${TMP}/app-release.apk"
AAB="${TMP}/app-release.aab"
printf 'not-a-zip' >"$APK"
printf 'not-a-bundle' >"$AAB"
JAR="${TMP}/bundletool.jar"
printf 'fake-jar' >"$JAR"

pass=0
fail=0
rc=0
out=""
err=""

FAKE_AAPT2_BADGING=""
FAKE_AAPT2_FAIL=0
FAKE_JAVA_MANIFEST=""
FAKE_JAVA_RESOURCES=""
FAKE_JAVA_FAIL=0

ok() {
  echo "  OK  $1"
  pass=$((pass + 1))
}

bad() {
  echo "  FAIL $1" >&2
  if [[ -n "${2:-}" ]]; then
    echo "       $2" >&2
  fi
  fail=$((fail + 1))
}

reset_fakes() {
  FAKE_AAPT2_BADGING=""
  FAKE_AAPT2_FAIL=0
  FAKE_JAVA_MANIFEST=""
  FAKE_JAVA_RESOURCES=""
  FAKE_JAVA_FAIL=0
  unset BUNDLETOOL_JAR
  : >"$FAKE_JAVA_LOG"
}

run_gate() {
  local artifact="$1"
  rc=0
  set +e
  out="$(
    unset ANDROID_HOME ANDROID_SDK_ROOT
    export PATH="${BIN}:/usr/bin:/bin"
    export FAKE_AAPT2_BADGING FAKE_AAPT2_FAIL
    export FAKE_JAVA_MANIFEST FAKE_JAVA_RESOURCES FAKE_JAVA_FAIL FAKE_JAVA_LOG
    if [[ -v BUNDLETOOL_JAR ]]; then
      export BUNDLETOOL_JAR
    else
      unset BUNDLETOOL_JAR
    fi
    "$SCRIPT" "$artifact" 2>"$TMP/err"
  )"
  rc=$?
  set -e
  err="$(cat "$TMP/err" 2>/dev/null || true)"
}

expect_rc() {
  local label="$1"
  local expected="$2"
  if [[ "$rc" -eq "$expected" ]]; then
    ok "$label"
  else
    bad "$label" "exit ${rc}, expected ${expected}; stdout=$(printf '%s' "$out" | tr '\n' '|') stderr=$(printf '%s' "$err" | tr '\n' '|')"
  fi
}

expect_stderr() {
  local label="$1"
  local fragment="$2"
  if [[ "$err" == *"$fragment"* ]]; then
    ok "$label"
  else
    bad "$label" "stderr missing '${fragment}': $(printf '%s' "$err" | tr '\n' '|')"
  fi
}

expect_stdout() {
  local label="$1"
  local fragment="$2"
  if [[ "$out" == *"$fragment"* ]]; then
    ok "$label"
  else
    bad "$label" "stdout missing '${fragment}': $(printf '%s' "$out" | tr '\n' '|')"
  fi
}

badging_for() {
  local package="$1"
  local label="$2"
  printf "package: name='%s' versionCode='3' versionName='1.0.0'\napplication-label-fr:'ignored'\napplication-label:'%s'\n" \
    "$package" "$label"
}

# --- APK ---------------------------------------------------------------------

reset_fakes
FAKE_AAPT2_BADGING="$(badging_for "org.ezkey.mobile" "Ezkey")"
run_gate "$APK"
expect_rc "release apk passes" 0
expect_stdout "release apk prints package" "package: org.ezkey.mobile"
expect_stdout "release apk prints label" "label: Ezkey"

reset_fakes
FAKE_AAPT2_BADGING="$(badging_for "org.ezkey.mobile.debug" "Ezkey")"
run_gate "$APK"
expect_rc "debug package is refused" 1
expect_stderr "debug package is named" "release package is 'org.ezkey.mobile.debug', expected 'org.ezkey.mobile'"

reset_fakes
FAKE_AAPT2_BADGING="$(badging_for "org.ezkey.mobile" "Ezkey Dev")"
run_gate "$APK"
expect_rc "debug label is refused" 1
expect_stderr "debug label is named" "release label is 'Ezkey Dev', expected 'Ezkey'"

reset_fakes
FAKE_AAPT2_BADGING=$'package: name=\'org.ezkey.mobile\' versionCode=\'3\'\r\napplication-label:\'Ezkey\'\r\n'
run_gate "$APK"
expect_rc "CRLF badging still matches" 0

reset_fakes
FAKE_AAPT2_BADGING="not badging output"
run_gate "$APK"
expect_rc "unparsed badging fails closed" 1
expect_stderr "empty package is not a pass" "release package is '', expected 'org.ezkey.mobile'"

reset_fakes
FAKE_AAPT2_FAIL=1
run_gate "$APK"
expect_rc "aapt2 failure is a tool error" 2
expect_stderr "aapt2 failure is named" "aapt2 dump badging failed"

reset_fakes
saved_bin="$BIN"
BIN="${TMP}/empty-bin"
mkdir -p "$BIN"
run_gate "$APK"
expect_rc "missing aapt2 is a tool error" 2
expect_stderr "missing aapt2 is named" "aapt2 required"
BIN="$saved_bin"

# --- usage -------------------------------------------------------------------

reset_fakes
set +e
out="$(PATH="${BIN}:/usr/bin:/bin" "$SCRIPT" 2>"$TMP/err")"
rc=$?
set -e
err="$(cat "$TMP/err")"
expect_rc "missing artifact is a usage error" 2

reset_fakes
printf 'x' >"${TMP}/notes.txt"
run_gate "${TMP}/notes.txt"
expect_rc "non apk/aab is a usage error" 2
expect_stderr "extension is named" "expected an .apk or .aab"

# --- AAB ---------------------------------------------------------------------

reset_fakes
export BUNDLETOOL_JAR="$JAR"
FAKE_JAVA_MANIFEST="org.ezkey.mobile"
FAKE_JAVA_RESOURCES=$'(fr) - [STR] "Ezkey Dev"\n(default) - [STR] "Ezkey"'
run_gate "$AAB"
expect_rc "aab uses the default string, not a translation" 0
expect_stdout "aab prints label" "label: Ezkey"

reset_fakes
export BUNDLETOOL_JAR="$JAR"
FAKE_JAVA_MANIFEST="org.ezkey.mobile"
FAKE_JAVA_RESOURCES=$'(fr) - [STR] "Ezkey"\n(default) - [STR] "Ezkey Dev"'
run_gate "$AAB"
expect_rc "aab debug default label is refused" 1
expect_stderr "aab debug label is named" "release label is 'Ezkey Dev', expected 'Ezkey'"

reset_fakes
export BUNDLETOOL_JAR="$JAR"
FAKE_JAVA_MANIFEST=$'org.ezkey.mobile.debug\r'
FAKE_JAVA_RESOURCES='(default) - [STR] "Ezkey"'
run_gate "$AAB"
expect_rc "aab debug package is refused" 1
expect_stderr "aab debug package is named" "release package is 'org.ezkey.mobile.debug', expected 'org.ezkey.mobile'"

reset_fakes
export BUNDLETOOL_JAR="$JAR"
FAKE_JAVA_FAIL=1
FAKE_JAVA_MANIFEST="org.ezkey.mobile"
FAKE_JAVA_RESOURCES='(default) - [STR] "Ezkey"'
run_gate "$AAB"
expect_rc "bundletool failure is a tool error" 2
expect_stderr "bundletool failure is named" "bundletool dump failed"

reset_fakes
run_gate "$AAB"
expect_rc "aab without bundletool skips the label check" 0
expect_stdout "skip is explicit" "label NOT checked"
if [[ ! -s "$FAKE_JAVA_LOG" ]]; then
  ok "skip does not invoke bundletool"
else
  bad "skip does not invoke bundletool" "java was invoked: $(cat "$FAKE_JAVA_LOG")"
fi

echo
echo "assert-release-identity: ${pass} passed, ${fail} failed"
if [[ "$fail" -ne 0 ]]; then
  exit 1
fi
echo "assert-release-identity: OK"
