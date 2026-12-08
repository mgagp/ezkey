#!/usr/bin/env bash
# Shared helpers for community window scripts.
# No secrets. Never print .env values, origin IPs, or PEM contents.
#
# Required: --sha <full-or-short>  (or WINDOW_SHA)
# Optional: --prev <sha>, --ts <YYYYMMDD-HHMM>, --compose-dir <path>,
#           --ssh-host <Host alias>, --backup-local <dir>, --window-dir <dir>
#
# Environment overrides (gitignored operator machine):
#   WINDOW_SHA, WINDOW_PREV, WINDOW_TS
#   EZKEY_COMPOSE_DIR, LIGHTSAIL_SSH_HOST
#   EZKEY_WINDOW_BACKUP_DIR, EZKEY_WINDOW_DIR

set -euo pipefail

window_usage_common() {
  cat <<'EOF'
Common options:
  --sha <sha>              Target full git SHA (or 7–12 char prefix used as short)
  --prev <sha>             Previous deployed SHA (for labels / shield diffs)
  --ts <YYYYMMDD-HHMM>     Backup / snapshot timestamp stamp
  --compose-dir <path>     Host compose directory (default: ~/ezkey/experimental-hybrid/lightsail)
  --ssh-host <alias>       SSH Host alias (default: LIGHTSAIL_SSH_HOST or ezkey-online)
  --backup-local <dir>     Operator-machine backup root (outside the repo)
  --window-dir <dir>       Local directory holding this window's scripts / log
EOF
}

window_die() {
  echo "STOP: $*" >&2
  exit 2
}

window_short_sha() {
  local s="$1"
  printf '%s' "${s:0:8}"
}

window_parse_args() {
  WINDOW_SHA="${WINDOW_SHA:-}"
  WINDOW_PREV="${WINDOW_PREV:-}"
  WINDOW_TS="${WINDOW_TS:-}"
  COMPOSE_DIR="${EZKEY_COMPOSE_DIR:-${HOME}/ezkey/experimental-hybrid/lightsail}"
  SSH_HOST="${LIGHTSAIL_SSH_HOST:-ezkey-online}"
  BACKUP_LOCAL="${EZKEY_WINDOW_BACKUP_DIR:-}"
  WINDOW_DIR="${EZKEY_WINDOW_DIR:-}"

  while [ $# -gt 0 ]; do
    case "$1" in
      --sha) WINDOW_SHA="${2:-}"; shift 2 ;;
      --prev) WINDOW_PREV="${2:-}"; shift 2 ;;
      --ts) WINDOW_TS="${2:-}"; shift 2 ;;
      --compose-dir) COMPOSE_DIR="${2:-}"; shift 2 ;;
      --ssh-host) SSH_HOST="${2:-}"; shift 2 ;;
      --backup-local) BACKUP_LOCAL="${2:-}"; shift 2 ;;
      --window-dir) WINDOW_DIR="${2:-}"; shift 2 ;;
      -h|--help)
        return 100
        ;;
      --)
        shift
        break
        ;;
      *)
        # Leave remaining args for the caller (positional after options).
        break
        ;;
    esac
  done

  # Remaining positional args stay in "$@" for the caller via WINDOW_ARGV.
  WINDOW_ARGV=("$@")

  [ -n "$WINDOW_SHA" ] || window_die "missing --sha (or WINDOW_SHA)"
  WINDOW_SHORT="$(window_short_sha "$WINDOW_SHA")"
  export WINDOW_SHA WINDOW_SHORT WINDOW_PREV WINDOW_TS COMPOSE_DIR SSH_HOST BACKUP_LOCAL WINDOW_DIR
}

window_require_ts() {
  [ -n "${WINDOW_TS:-}" ] || window_die "missing --ts (or WINDOW_TS)"
}

window_compose() {
  # shellcheck disable=SC2086
  docker compose \
    -f docker-compose.yml \
    -f docker-compose.javamelody.yml \
    -f docker-compose.connector-smtp.yml \
    "$@"
}

window_psql() {
  docker exec ezkey-exp-postgres psql -U postgres -d ezkey_db -Atc "$1" </dev/null
}

window_waith() {
  local c=$1 t=0 s
  while :; do
    s=$(docker inspect --format '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$c" 2>/dev/null || true)
    [ "$s" = healthy ] && { echo "$c healthy after ${t}s"; return 0; }
    [ "$t" -ge 180 ] && { echo "$c NOT healthy after ${t}s ($s)"; return 1; }
    sleep 3
    t=$((t + 3))
  done
}
