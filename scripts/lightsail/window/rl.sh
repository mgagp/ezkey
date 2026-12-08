#!/usr/bin/env bash
# Run a local Git Bash script, append to window.log.
# usage: rl.sh --window-dir <dir> <local-script> [script-args...]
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

{
  echo "=== $(date '+%F %T %Z') local:$s $*"
  bash "$src" "$@" 2>&1
  echo "=== exit $?"
} | tee -a "$WINDOW_DIR/window.log"
