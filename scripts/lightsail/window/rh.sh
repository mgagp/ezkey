#!/usr/bin/env bash
# Run a host script over SSH, append to window.log on the operator machine.
# usage: rh.sh --window-dir <dir> [--ssh-host <alias>] <host-script> [script-args...]
# Example: rh.sh --window-dir "$EZKEY_WINDOW_DIR" g1-backup-host.sh --sha "$SHA" --ts "$TS"
#
# Host scripts that source "$HERE/common.sh" need that file on the VM. This runner
# always ships common.sh beside the script in a remote temp dir, then executes the
# script there so HERE resolves. Args go after bash's "--" so options like --sha
# are not consumed by bash itself. The "=== exit" line is always printed.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
WINDOW_DIR="${EZKEY_WINDOW_DIR:-}"
SSH_HOST="${LIGHTSAIL_SSH_HOST:-ezkey-online}"

while [ $# -gt 0 ]; do
  case "$1" in
    --window-dir) WINDOW_DIR="${2:-}"; shift 2 ;;
    --ssh-host) SSH_HOST="${2:-}"; shift 2 ;;
    --) shift; break ;;
    -*)
      echo "unknown option: $1" >&2
      exit 2
      ;;
    *) break ;;
  esac
done

[ -n "$WINDOW_DIR" ] || { echo "missing --window-dir (or EZKEY_WINDOW_DIR)" >&2; exit 2; }
[ $# -ge 1 ] || { echo "usage: rh.sh --window-dir <dir> <host-script> [args...]" >&2; exit 2; }

s="$1"
shift
src="$WINDOW_DIR/$s"
[ -f "$src" ] || src="$HERE/$s"
[ -f "$src" ] || { echo "script not found: $s" >&2; exit 2; }

COMMON="$WINDOW_DIR/common.sh"
[ -f "$COMMON" ] || COMMON="$HERE/common.sh"
[ -f "$COMMON" ] || { echo "common.sh not found beside script or in $HERE" >&2; exit 2; }

# Build a remote bootstrap that materializes common.sh + the host script under one
# directory (so `$HERE/common.sh` works), then runs the script with the caller's args.
# Quoted heredoc markers keep local expansion out of the payload.
payload="$(mktemp)"
trap 'rm -f "$payload"' EXIT
{
  printf '%s\n' 'set -euo pipefail'
  printf '%s\n' '_ezkey_win_tmp=$(mktemp -d)'
  printf '%s\n' 'trap '\''rm -rf "$_ezkey_win_tmp"'\'' EXIT'
  printf '%s\n' 'cat >"$_ezkey_win_tmp/common.sh" <<'\''EZKEY_COMMON_EOF'\'''
  cat "$COMMON"
  printf '%s\n' 'EZKEY_COMMON_EOF'
  # shellcheck disable=SC2016
  printf 'cat >"$_ezkey_win_tmp/%s" <<'\''EZKEY_SCRIPT_EOF'\''\n' "$s"
  cat "$src"
  printf '%s\n' 'EZKEY_SCRIPT_EOF'
  # shellcheck disable=SC2016
  printf 'bash "$_ezkey_win_tmp/%s" "$@"\n' "$s"
} >"$payload"

set +e
{
  echo "=== $(date '+%F %T %Z') host:$s $*"
  # Args after remote bash's "--" so leading options (--sha, --ts, …) are not
  # treated as bash options. Stdin is the bootstrap payload (not the bare script).
  # shellcheck disable=SC2029
  ssh "$SSH_HOST" bash -s -- "$@" <"$payload"
  rc=$?
  echo "=== exit $rc"
  exit "$rc"
} | tee -a "$WINDOW_DIR/window.log"
pipe_rc=${PIPESTATUS[0]}
set -e
exit "$pipe_rc"
