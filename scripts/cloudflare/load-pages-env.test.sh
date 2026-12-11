#!/usr/bin/env bash
# Unit tests for load-pages-env.sh (no network).
#
#   ./scripts/cloudflare/load-pages-env.test.sh
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
LOADER="${ROOT}/scripts/cloudflare/load-pages-env.sh"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

fail() {
  echo "FAIL: $*" >&2
  exit 1
}

# Run the loader in a clean env; print allowlisted vars and capture stderr.
# Args after the fixed ones are KEY=value pairs for the child environment.
run_loader() {
  local pages_file="$1"
  local dotenv_file="$2"
  local out="$3"
  local err="$4"
  shift 4
  local -a env_args=(
    "HOME=${TMP}/home"
    "ROOT=${TMP}/repo"
    "PATH=${PATH}"
  )
  if [[ -n "${pages_file}" ]]; then
    env_args+=("EZKEY_PAGES_ENV_FILE=${pages_file}")
  fi
  mkdir -p "${TMP}/home" "${TMP}/repo"
  if [[ -n "${dotenv_file}" ]]; then
    cp "${dotenv_file}" "${TMP}/repo/.env"
  else
    rm -f "${TMP}/repo/.env"
  fi
  set +e
  env -i "${env_args[@]}" "$@" \
    bash -c '
      set -euo pipefail
      # shellcheck source=/dev/null
      source "'"${LOADER}"'"
      printf "TOKEN=%s\n" "${CLOUDFLARE_API_TOKEN-<unset>}"
      printf "ACCOUNT=%s\n" "${CLOUDFLARE_ACCOUNT_ID-<unset>}"
      printf "SHIELD=%s\n" "${CLOUDFLARE_API_SHIELD_TOKEN-<unset>}"
      printf "AUDIT=%s\n" "${CLOUDFLARE_AUDIT_TOKEN-<unset>}"
      printf "VITE=%s\n" "${VITE_API_BASE_URL-<unset>}"
    ' >"${out}" 2>"${err}"
  local rc=$?
  set -e
  return "${rc}"
}

echo "== loads from EZKEY_PAGES_ENV_FILE (CRLF, comments, quotes, export) =="
PAGES="${TMP}/pages.env"
# Mix of CRLF, comments, export, single/double quotes, blank lines.
printf '%s\r\n' \
  '# comment' \
  '' \
  'export CLOUDFLARE_API_TOKEN="tok-from-pages"' \
  "CLOUDFLARE_ACCOUNT_ID='acct-from-pages'" \
  'VITE_API_BASE_URL=https://should-not-load.example' \
  'OTHER_KEY=nope' \
  >"${PAGES}"
out="${TMP}/1.out"
err="${TMP}/1.err"
if ! run_loader "${PAGES}" "" "${out}" "${err}"; then
  cat "${out}" >&2 || true
  cat "${err}" >&2 || true
  fail "loader exited non-zero for a valid Pages env file"
fi
grep -F -q 'TOKEN=tok-from-pages' "${out}" || fail "token not loaded from Pages file"
grep -F -q 'ACCOUNT=acct-from-pages' "${out}" || fail "account id not loaded from Pages file"
grep -F -q 'VITE=<unset>' "${out}" || fail "VITE_* must not be loaded from Pages file"
grep -F -q 'SHIELD=<unset>' "${out}" || fail "shield must not be loaded"
# No secret values on stderr
if grep -E -q 'tok-from-pages|acct-from-pages' "${err}"; then
  cat "${err}" >&2 || true
  fail "stderr leaked a secret value"
fi

echo "== warns and refuses CLOUDFLARE_API_SHIELD_TOKEN in Pages file =="
printf '%s\n' \
  'CLOUDFLARE_API_TOKEN=tok-ok' \
  'CLOUDFLARE_ACCOUNT_ID=acct-ok' \
  'CLOUDFLARE_API_SHIELD_TOKEN=shield-must-not-load' \
  'CLOUDFLARE_AUDIT_TOKEN=audit-must-not-load' \
  >"${PAGES}"
out="${TMP}/2.out"
err="${TMP}/2.err"
if ! run_loader "${PAGES}" "" "${out}" "${err}"; then
  fail "loader exited non-zero when Shield/audit keys were present"
fi
grep -F -q 'TOKEN=tok-ok' "${out}" || fail "token missing after shield warning case"
grep -F -q 'SHIELD=<unset>' "${out}" || fail "shield token was loaded from Pages file"
grep -F -q 'AUDIT=<unset>' "${out}" || fail "audit token was loaded from Pages file"
grep -F -q 'CLOUDFLARE_API_SHIELD_TOKEN' "${err}" || fail "expected shield key name on stderr"
grep -F -q 'CLOUDFLARE_AUDIT_TOKEN' "${err}" || fail "expected audit key name on stderr"
if grep -E -q 'shield-must-not-load|audit-must-not-load' "${err}"; then
  cat "${err}" >&2 || true
  fail "stderr leaked shield/audit values"
fi

echo "== does not overwrite pre-set env vars =="
printf '%s\n' \
  'CLOUDFLARE_API_TOKEN=from-file' \
  'CLOUDFLARE_ACCOUNT_ID=from-file' \
  >"${PAGES}"
out="${TMP}/3.out"
err="${TMP}/3.err"
if ! run_loader "${PAGES}" "" "${out}" "${err}" \
  CLOUDFLARE_API_TOKEN=from-process \
  CLOUDFLARE_ACCOUNT_ID=from-process; then
  fail "loader exited non-zero when process env was pre-set"
fi
grep -F -q 'TOKEN=from-process' "${out}" || fail "process token was overwritten"
grep -F -q 'ACCOUNT=from-process' "${out}" || fail "process account was overwritten"

echo "== deprecated fallback to repo-root .env with warning =="
rm -f "${PAGES}"
DOTENV="${TMP}/dotenv.env"
printf '%s\n' \
  'CLOUDFLARE_API_TOKEN=tok-from-dotenv' \
  'CLOUDFLARE_ACCOUNT_ID=acct-from-dotenv' \
  'VITE_API_BASE_URL=https://dotenv-vite.example' \
  'CLOUDFLARE_API_SHIELD_TOKEN=shield-in-dotenv' \
  >"${DOTENV}"
out="${TMP}/4.out"
err="${TMP}/4.err"
# Point EZKEY_PAGES_ENV_FILE at a missing path so Pages file is a no-op.
if ! run_loader "${TMP}/missing-pages.env" "${DOTENV}" "${out}" "${err}"; then
  cat "${out}" >&2 || true
  cat "${err}" >&2 || true
  fail "loader exited non-zero for deprecated .env fallback"
fi
grep -F -q 'TOKEN=tok-from-dotenv' "${out}" || fail "token not loaded from deprecated .env"
grep -F -q 'ACCOUNT=acct-from-dotenv' "${out}" || fail "account not loaded from deprecated .env"
grep -F -q 'VITE=<unset>' "${out}" || fail "VITE_* must not load from deprecated .env via Pages loader"
grep -F -q 'SHIELD=<unset>' "${out}" || fail "shield must not load from deprecated .env via Pages loader"
grep -F -q 'deprecated' "${err}" || fail "expected deprecation warning on stderr"
grep -F -q 'cloudflare-pages.env' "${err}" || fail "deprecation warning should name cloudflare-pages.env"
if grep -E -q 'tok-from-dotenv|acct-from-dotenv|shield-in-dotenv' "${err}"; then
  cat "${err}" >&2 || true
  fail "stderr leaked a secret from deprecated .env"
fi

echo "== EZKEY_SKIP_DOTENV=1 skips repo-root .env =="
out="${TMP}/5.out"
err="${TMP}/5.err"
if ! run_loader "${TMP}/missing-pages.env" "${DOTENV}" "${out}" "${err}" EZKEY_SKIP_DOTENV=1; then
  fail "loader exited non-zero with EZKEY_SKIP_DOTENV=1"
fi
grep -F -q 'TOKEN=<unset>' "${out}" || fail "token should stay unset when skipping dotenv"
grep -F -q 'ACCOUNT=<unset>' "${out}" || fail "account should stay unset when skipping dotenv"
if grep -F -q 'deprecated' "${err}"; then
  cat "${err}" >&2 || true
  fail "should not warn about deprecated .env when EZKEY_SKIP_DOTENV=1"
fi

echo "== EZKEY_SKIP_PAGES_ENV=1 skips Pages file but still allows deprecated .env =="
printf '%s\n' \
  'CLOUDFLARE_API_TOKEN=tok-pages-skipped' \
  'CLOUDFLARE_ACCOUNT_ID=acct-pages-skipped' \
  >"${PAGES}"
out="${TMP}/6.out"
err="${TMP}/6.err"
if ! run_loader "${PAGES}" "${DOTENV}" "${out}" "${err}" EZKEY_SKIP_PAGES_ENV=1; then
  fail "loader exited non-zero with EZKEY_SKIP_PAGES_ENV=1"
fi
grep -F -q 'TOKEN=tok-from-dotenv' "${out}" || fail "expected deprecated .env when Pages file skipped"
grep -F -q 'deprecated' "${err}" || fail "expected deprecation warning when falling back after skip pages"

echo "== EZKEY_SKIP_PAGES_ENV=1 and EZKEY_SKIP_DOTENV=1 load nothing from files =="
out="${TMP}/7.out"
err="${TMP}/7.err"
if ! run_loader "${PAGES}" "${DOTENV}" "${out}" "${err}" \
  EZKEY_SKIP_PAGES_ENV=1 EZKEY_SKIP_DOTENV=1; then
  fail "loader exited non-zero with both skips"
fi
grep -F -q 'TOKEN=<unset>' "${out}" || fail "token should be unset with both skips"
grep -F -q 'ACCOUNT=<unset>' "${out}" || fail "account should be unset with both skips"

echo "load-pages-env tests passed."
