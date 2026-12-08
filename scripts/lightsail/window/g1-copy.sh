#!/usr/bin/env bash
# Operator machine: copy Guard 1 dump + key archive off the VM and verify SHA-256.
# usage: g1-copy.sh --sha <sha> --ts <YYYYMMDD-HHMM> --backup-local <dir> [--ssh-host <alias>]
# Never places backups inside the git worktree.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=common.sh
. "$HERE/common.sh"
window_parse_args "$@" || { window_usage_common; exit 0; }
window_require_ts
[ -n "$BACKUP_LOCAL" ] || window_die "missing --backup-local (or EZKEY_WINDOW_BACKUP_DIR)"

L="$BACKUP_LOCAL"
mkdir -p "$L/pre-${WINDOW_SHORT}-${WINDOW_TS}" "$L/keys-pre-${WINDOW_SHORT}-${WINDOW_TS}"
scp -q -r \
  "${SSH_HOST}:~/ezkey-backups/pre-${WINDOW_SHORT}-${WINDOW_TS}/db" \
  "${SSH_HOST}:~/ezkey-backups/pre-${WINDOW_SHORT}-${WINDOW_TS}/SHA256SUMS.db" \
  "$L/pre-${WINDOW_SHORT}-${WINDOW_TS}/"
scp -q \
  "${SSH_HOST}:~/ezkey-backups/keys-pre-${WINDOW_SHORT}-${WINDOW_TS}/encryption-secrets.tar" \
  "${SSH_HOST}:~/ezkey-backups/keys-pre-${WINDOW_SHORT}-${WINDOW_TS}/SHA256SUMS" \
  "$L/keys-pre-${WINDOW_SHORT}-${WINDOW_TS}/"
( cd "$L/pre-${WINDOW_SHORT}-${WINDOW_TS}" && sha256sum -c SHA256SUMS.db )
( cd "$L/keys-pre-${WINDOW_SHORT}-${WINDOW_TS}" && sha256sum -c SHA256SUMS )
echo "off-VM copy OK under $L (outside git)"
