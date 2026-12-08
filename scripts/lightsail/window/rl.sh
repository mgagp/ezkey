#!/usr/bin/env bash
# Run a local Git Bash script, append to window.log.
# usage: rl.sh --window-dir <dir> <local-script> [script-args...]
# The "=== exit" line is always printed, including when the script fails.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
WINDOW_DIR="${EZKEY_WINDOW_DIR:-}"

while [ $# -gt 0 ]; do
  case "$1" in
    --window-dir) WINDOW_DIR="${2:-}"; shift 2 ;;
    --) shift; break ;;
    -*)
      echo "unknown option: $1" >&2
      exit 2
      ;;
    *) break ;;
  esac
done

[ -n "$WINDOW_DIR" ] || { echo "missing --window-dir (or EZKEY_WINDOW_DIR)" >&2; exit 2; }
[ $# -ge 1 ] || { echo "usage: rl.sh --window-dir <dir> <local-script> [args...]" >&2; exit 2; }

s="$1"
shift
src="$WINDOW_DIR/$s"
[ -f "$src" ] || src="$HERE/$s"
[ -f "$src" ] || { echo "script not found: $s" >&2; exit 2; }

set +e
{
  echo "=== $(date '+%F %T %Z') local:$s $*"
  bash "$src" "$@" 2>&1
  rc=$?
  echo "=== exit $rc"
  exit "$rc"
} | tee -a "$WINDOW_DIR/window.log"
pipe_rc=${PIPESTATUS[0]}
set -e
exit "$pipe_rc"
