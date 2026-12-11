#!/usr/bin/env bash
# Load Cloudflare Pages credentials into the current shell (source this file).
#
# Precedence (never overwrites a variable already set in the process environment):
#   1. Process environment
#   2. Pages env file: ${EZKEY_PAGES_ENV_FILE:-$HOME/.config/ezkey/cloudflare-pages.env}
#      (skipped when EZKEY_SKIP_PAGES_ENV=1)
#   3. Deprecated repo-root .env (only CLOUDFLARE_API_TOKEN / CLOUDFLARE_ACCOUNT_ID)
#      when still unset, EZKEY_SKIP_DOTENV != 1, and $ROOT/.env exists
#
# Strict allowlist: only CLOUDFLARE_API_TOKEN and CLOUDFLARE_ACCOUNT_ID.
# Never loads CLOUDFLARE_API_SHIELD_TOKEN, CLOUDFLARE_AUDIT_TOKEN, VITE_*, or other keys.
# Safe line-by-line parse (no source/eval). Never prints secret values.
#
# Requires: ROOT set to the repository root (callers set it before sourcing).
# Optional: EZKEY_PAGES_ENV_FILE, EZKEY_SKIP_PAGES_ENV, EZKEY_SKIP_DOTENV
#
# Usage (from a Pages deploy/cleanup script):
#   ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
#   # shellcheck source=scripts/cloudflare/load-pages-env.sh
#   source "$ROOT/scripts/cloudflare/load-pages-env.sh"

# Do not use set -e here: this file is sourced; leave the caller's shell options alone.

_ezkey_pages_strip_cr() {
  # Tolerates CRLF: drop a trailing CR if present.
  local _line="$1"
  _line="${_line%$'\r'}"
  printf '%s' "$_line"
}

_ezkey_pages_unquote() {
  # Strip matching single or double quotes around a value (no escape expansion).
  local _val="$1"
  if [[ "${#_val}" -ge 2 ]]; then
    local _first="${_val:0:1}"
    local _last="${_val: -1}"
    if [[ "$_first" == '"' && "$_last" == '"' ]] || [[ "$_first" == "'" && "$_last" == "'" ]]; then
      _val="${_val:1:${#_val}-2}"
    fi
  fi
  printf '%s' "$_val"
}

# Parse one env file; assign only allowlisted keys that are currently unset.
# Args: $1 = path, $2 = "pages" | "dotenv" (controls shield/audit warnings).
_ezkey_pages_load_file() {
  local _path="$1"
  local _kind="$2"
  local _line _raw_key _key _val _export_prefix

  if [[ ! -f "$_path" ]]; then
    return 0
  fi

  while IFS= read -r _line || [[ -n "$_line" ]]; do
    _line="$(_ezkey_pages_strip_cr "$_line")"
    # Trim leading/trailing whitespace (spaces/tabs only).
    _line="${_line#"${_line%%[![:space:]]*}"}"
    _line="${_line%"${_line##*[![:space:]]}"}"
    [[ -z "$_line" ]] && continue
    [[ "$_line" == \#* ]] && continue

    _export_prefix=0
    if [[ "$_line" == export[[:space:]]* ]]; then
      _export_prefix=1
      _line="${_line#export}"
      _line="${_line#"${_line%%[![:space:]]*}"}"
    fi

    # Require KEY=VALUE (key: [A-Za-z_][A-Za-z0-9_]*).
    if [[ ! "$_line" =~ ^([A-Za-z_][A-Za-z0-9_]*)=(.*)$ ]]; then
      continue
    fi
    _key="${BASH_REMATCH[1]}"
    _val="${BASH_REMATCH[2]}"
    _val="$(_ezkey_pages_unquote "$_val")"

    case "$_key" in
      CLOUDFLARE_API_TOKEN | CLOUDFLARE_ACCOUNT_ID)
        # Never overwrite a variable already present in the process environment.
        if [[ ! -v "$_key" ]]; then
          printf -v "$_key" '%s' "$_val"
          export "$_key"
        fi
        ;;
      CLOUDFLARE_API_SHIELD_TOKEN | CLOUDFLARE_AUDIT_TOKEN)
        if [[ "$_kind" == "pages" ]]; then
          echo "warning: ignoring ${_key} in Pages env file (use the dedicated Shield/audit token path; never mix with Pages credentials)" >&2
        fi
        # Never load into the environment from this loader.
        ;;
      *)
        # Ignore VITE_* and every other key (no message — keep stderr quiet).
        ;;
    esac
    # export prefix is accepted on the line; assignment still goes through export above.
    : "${_export_prefix}"
  done <"$_path"
}

_ezkey_pages_env_file="${EZKEY_PAGES_ENV_FILE:-${HOME}/.config/ezkey/cloudflare-pages.env}"

if [[ "${EZKEY_SKIP_PAGES_ENV:-0}" != "1" ]]; then
  _ezkey_pages_load_file "${_ezkey_pages_env_file}" "pages"
fi

# Deprecated fallback: repo-root .env, allowlisted keys only.
if [[ ! -v CLOUDFLARE_API_TOKEN || ! -v CLOUDFLARE_ACCOUNT_ID ]]; then
  if [[ "${EZKEY_SKIP_DOTENV:-0}" != "1" ]]; then
    if [[ -n "${ROOT:-}" && -f "${ROOT}/.env" ]]; then
      _ezkey_pages_had_token=0
      _ezkey_pages_had_account=0
      [[ -v CLOUDFLARE_API_TOKEN ]] && _ezkey_pages_had_token=1
      [[ -v CLOUDFLARE_ACCOUNT_ID ]] && _ezkey_pages_had_account=1
      _ezkey_pages_load_file "${ROOT}/.env" "dotenv"
      if [[ ("${_ezkey_pages_had_token}" -eq 0 && -v CLOUDFLARE_API_TOKEN) ||
        ("${_ezkey_pages_had_account}" -eq 0 && -v CLOUDFLARE_ACCOUNT_ID) ]]; then
        echo "warning: loaded Pages credentials from deprecated ${ROOT}/.env; prefer ~/.config/ezkey/cloudflare-pages.env (see docs/cloudflare/README.md)" >&2
      fi
      unset _ezkey_pages_had_token _ezkey_pages_had_account
    fi
  fi
fi

unset -f _ezkey_pages_strip_cr _ezkey_pages_unquote _ezkey_pages_load_file 2>/dev/null || true
unset _ezkey_pages_env_file
