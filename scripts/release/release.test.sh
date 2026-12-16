#!/usr/bin/env bash
# Unit tests for the release helpers (#1211): tag grammar vs parent POM, and notes extraction.
# Stack-free; runs in the CI version-alignment job.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
VERSION_SH="${ROOT}/scripts/release/release-version.sh"
NOTES_SH="${ROOT}/scripts/release/release-notes.sh"
# shellcheck source=../lib/product-version.sh
source "${ROOT}/scripts/lib/product-version.sh"

tmp="$(mktemp -d)"
trap 'rm -rf "${tmp}"' EXIT
fails=0
pass() { echo "PASS: $1"; }
fail() { echo "FAIL: $1" >&2; fails=$((fails + 1)); }

expect_ok() {
  local name="$1"; shift
  if out="$("$@" 2>"${tmp}/err")"; then pass "${name}"; else fail "${name}: $(cat "${tmp}/err")"; fi
}
expect_ko() {
  local name="$1"; shift
  if "$@" >/dev/null 2>"${tmp}/err"; then fail "${name}: expected a failure"; else pass "${name}"; fi
}

rev="$(ezkey_read_pom_ci_versions "${ROOT}/pom.xml" | cut -f1)"

# --- release-version.sh ---
expect_ok "plain tag on the POM train" "${VERSION_SH}" "v${rev}"
[[ "${out}" == $'version='"${rev}"$'\nchangelist=' ]] && pass "plain tag outputs" || fail "plain tag outputs: ${out}"
expect_ok "alpha pre-release tag" "${VERSION_SH}" "v${rev}-alpha.2"
[[ "${out}" == $'version='"${rev}"$'-alpha.2\nchangelist=-alpha.2' ]] && pass "alpha outputs" || fail "alpha outputs: ${out}"
expect_ko "other train" "${VERSION_SH}" "v9.9.9"
expect_ko "no leading v" "${VERSION_SH}" "${rev}"
expect_ko "methodology namespace" "${VERSION_SH}" "methodology/v1.2.0"
expect_ko "deploy pointer" "${VERSION_SH}" "deploy/community"
expect_ko "unsupported pre-release" "${VERSION_SH}" "v${rev}-rc.1"
expect_ko "leading zero" "${VERSION_SH}" "v0.02.0"
expect_ko "SNAPSHOT" "${VERSION_SH}" "v${rev}-SNAPSHOT"

# --- release-notes.sh ---
cat > "${tmp}/ok.md" <<'MD'
# Changelog

## [Unreleased]

### Added

- Next thing.

## [1.2.0] - 2026-12-20

### Added

- A feature (#1).

### Security fixes

- None.

## [1.1.0] - 2026-11-01

### Security fixes

- Old fix (#2).
MD
expect_ok "section with security fixes" "${NOTES_SH}" 1.2.0 "${tmp}/ok.md"
grep -q "A feature (#1)" <<<"${out}" && pass "section body included" || fail "section body missing"
grep -q "Old fix" <<<"${out}" && fail "next section leaked" || pass "stops at next section"
grep -q "Public alpha" <<<"${out}" && pass "posture preamble" || fail "preamble missing"
grep -q "contains no Admin UI" <<<"${out}" && pass "no-Admin-UI sentence" || fail "no-Admin-UI sentence missing"
grep -q "blob/v1.2.0/docs/RUN_RELEASE_JARS.md" <<<"${out}" && pass "run guide pinned to tag" || fail "run guide link"
expect_ko "missing section" "${NOTES_SH}" 1.3.0 "${tmp}/ok.md"
expect_ko "prefix is not a match" "${NOTES_SH}" 1.2 "${tmp}/ok.md"

cat > "${tmp}/nosec.md" <<'MD'
## [1.2.0] - 2026-12-20

### Added

- A feature.
MD
expect_ko "no security heading" "${NOTES_SH}" 1.2.0 "${tmp}/nosec.md"

cat > "${tmp}/empty.md" <<'MD'
## [1.2.0] - 2026-12-20

### Security fixes

### Added

- A feature.
MD
expect_ko "empty security heading" "${NOTES_SH}" 1.2.0 "${tmp}/empty.md"

printf '## [1.2.0] - 2026-12-20\r\n\r\n### Security fixes   \r\n\r\n- None.\r\n' > "${tmp}/crlf.md"
expect_ok "CRLF and trailing blanks" "${NOTES_SH}" 1.2.0 "${tmp}/crlf.md"
grep -q $'\r' <<<"${out}" && fail "CR leaked into notes" || pass "no CR in notes"

# Release-prep leaves [Unreleased] empty (RELEASING.md) and the tag cuts the first
# versioned section. That section must pass release-notes.sh, including Security fixes.
if grep -q '^## \[Unreleased\]' "${ROOT}/CHANGELOG.md"; then
  pass "CHANGELOG keeps [Unreleased]"
else
  fail "CHANGELOG missing [Unreleased]"
fi
released="$(awk '
  /^## \[/ && index($0, "## [Unreleased]") != 1 {
    s = $0
    sub(/^## \[/, "", s)
    sub(/\].*/, "", s)
    print s
    exit
  }
' "${ROOT}/CHANGELOG.md")"
if [[ -z "${released}" ]]; then
  fail "CHANGELOG has no versioned section"
else
  expect_ok "CHANGELOG [${released}] has Security fixes" "${NOTES_SH}" "${released}"
fi

# --- image-context.sh (#1853) ---
IMG_SH="${ROOT}/scripts/release/image-context.sh"
mkdir -p "${tmp}/dist"
for m in ezkey-migration ezkey-admin-api ezkey-auth-api ezkey-integration-api; do
  echo jar > "${tmp}/dist/${m}-1.2.3.jar"
done
expect_ok "image context from complete dist" "${IMG_SH}" 1.2.3 "${tmp}/dist" "${tmp}/ctx"
[[ -f "${tmp}/ctx/jars/ezkey-auth-api-1.2.3.jar" && -d "${tmp}/ctx/ezkey-admin-api/config" \
  && -f "${tmp}/ctx/docker/build-ca.sh" && ! -e "${tmp}/ctx/ezkey-migration/config" ]] \
  && pass "image context layout" || fail "image context layout"
expect_ko "image context refuses a non-empty directory" "${IMG_SH}" 1.2.3 "${tmp}/dist" "${tmp}/ctx"
rm "${tmp}/dist/ezkey-integration-api-1.2.3.jar"
expect_ko "image context refuses a missing JAR" "${IMG_SH}" 1.2.3 "${tmp}/dist" "${tmp}/ctx2"
expect_ko "image context needs three arguments" "${IMG_SH}" 1.2.3

if [[ "${fails}" -gt 0 ]]; then
  echo "${fails} release helper test(s) failed" >&2
  exit 1
fi
echo "All release helper tests passed"
