#!/usr/bin/env bash
# Release identity guard (#1330): a release APK or AAB must carry the Play package
# org.ezkey.mobile and the launcher label "Ezkey". The debug build type is
# org.ezkey.mobile.debug / "Ezkey Dev"; this catches a debug identity leaking into release.
#
# Usage: ./scripts/assert-release-identity.sh <app-release.apk|app-release.aab>
# Self-test (no Android SDK): ./scripts/assert-release-identity.test.sh
#   APK: aapt2 from the Android SDK build-tools (required; same SDK as zipalign).
#   AAB: bundletool when BUNDLETOOL_JAR is set (same variable as play-upload-internal.sh).
#        Without it, the package is still enforced by the Gradle guard in
#        android/app/build.gradle (finalizeDsl); the label check is skipped with a note.
# Exit: 0 ok, 1 mismatch, 2 tool or usage error.
set -euo pipefail

EXPECTED_PACKAGE="org.ezkey.mobile"
EXPECTED_LABEL="Ezkey"

ARTIFACT="${1:-}"
if [[ -z "$ARTIFACT" || ! -f "$ARTIFACT" ]]; then
  echo "usage: $0 <app-release.apk|app-release.aab>" >&2
  exit 2
fi

android_sdk_root() {
  local root="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
  if [[ -n "$root" && -d "$root" ]]; then
    printf '%s\n' "$root"
    return 0
  fi
  local local_app="${LOCALAPPDATA:-}"
  if [[ -n "$local_app" ]] && command -v cygpath >/dev/null 2>&1; then
    local_app="$(cygpath -u "$local_app" 2>/dev/null || true)"
  fi
  local candidate
  for candidate in "${local_app:+${local_app}/Android/Sdk}" "${HOME}/Library/Android/sdk" "${HOME}/Android/Sdk"; do
    if [[ -n "$candidate" && -d "$candidate" ]]; then
      printf '%s\n' "$candidate"
      return 0
    fi
  done
  return 1
}

find_aapt2() {
  local resolved name
  for name in aapt2 aapt2.exe; do
    resolved="$(command -v "$name" 2>/dev/null || true)"
    if [[ -n "$resolved" ]]; then
      printf '%s\n' "$resolved"
      return 0
    fi
  done
  local sdk_root
  sdk_root="$(android_sdk_root)" || return 1
  resolved="$(
    find "${sdk_root}/build-tools" -type f \( -name aapt2 -o -name aapt2.exe \) 2>/dev/null \
      | sort -V | tail -1 || true
  )"
  [[ -n "$resolved" ]] || return 1
  printf '%s\n' "$resolved"
}

check() {
  local what="$1" got="$2" want="$3"
  if [[ "$got" != "$want" ]]; then
    echo "error: release ${what} is '${got}', expected '${want}' (#1330)" >&2
    exit 1
  fi
  echo "    ${what}: ${got}"
}

echo "==> Release identity gate: ${ARTIFACT}"
case "$ARTIFACT" in
  *.apk)
    AAPT2="$(find_aapt2)" || {
      echo "error: aapt2 required (Android SDK build-tools; set ANDROID_HOME)" >&2
      exit 2
    }
    badging="$("$AAPT2" dump badging "$ARTIFACT")" || {
      echo "error: aapt2 dump badging failed on ${ARTIFACT}" >&2
      exit 2
    }
    badging="$(printf '%s\n' "$badging" | tr -d '\r')"
    package="$(printf '%s\n' "$badging" | sed -n "s/^package: name='\([^']*\)'.*/\1/p" | head -1)"
    label="$(printf '%s\n' "$badging" | sed -n "s/^application-label:'\(.*\)'$/\1/p" | head -1)"
    check "package" "$package" "$EXPECTED_PACKAGE"
    check "label" "$label" "$EXPECTED_LABEL"
    ;;
  *.aab)
    jar="${BUNDLETOOL_JAR:-}"
    if [[ -z "$jar" || ! -f "$jar" ]]; then
      echo "    WARNING: BUNDLETOOL_JAR not set: package enforced by the Gradle guard only, label NOT checked"
      exit 0
    fi
    command -v java >/dev/null 2>&1 || {
      echo "error: java required to run bundletool" >&2
      exit 2
    }
    manifest_out="$(java -jar "$jar" dump manifest --bundle="$ARTIFACT" --xpath=/manifest/@package)" \
      && resources_out="$(java -jar "$jar" dump resources --bundle="$ARTIFACT" --resource=string/app_name --values)" \
      || {
        echo "error: bundletool dump failed on ${ARTIFACT}" >&2
        exit 2
      }
    package="$(printf '%s\n' "$manifest_out" | tr -d '\r' | head -1)"
    # Prints e.g. `(default) - [STR] "Ezkey"`; keep the quoted value of the default config.
    label="$(printf '%s\n' "$resources_out" | tr -d '\r' | sed -n 's/^.*(default) - \[STR\] "\(.*\)"$/\1/p' | head -1)"
    check "package" "$package" "$EXPECTED_PACKAGE"
    check "label" "$label" "$EXPECTED_LABEL"
    ;;
  *)
    echo "error: expected an .apk or .aab, got ${ARTIFACT}" >&2
    exit 2
    ;;
esac
echo "    ok"
