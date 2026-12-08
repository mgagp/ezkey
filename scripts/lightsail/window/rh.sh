#!/usr/bin/env bash
# Run a host script over SSH, append to window.log on the operator machine.
# usage: rh.sh --window-dir <dir> [--ssh-host <alias>] <host-script> [script-args...]
# Example: rh.sh --window-dir "$EZKEY_WINDOW_DIR" g1-backup-host.sh --sha "$SHA" --ts "$TS"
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

{
  echo "=== $(date '+%F %T %Z') host:$s $*"
  # shellcheck disable=SC2029
  ssh "$SSH_HOST" "bash -s $*" <"$src" 2>&1
  echo "=== exit $?"
} | tee -a "$WINDOW_DIR/window.log"
