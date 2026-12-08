#!/usr/bin/env bash
# Host: shred the key archive on the VM after a verified off-VM copy.
# usage: g1-rmkeys.sh --sha <sha> --ts <YYYYMMDD-HHMM>
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=common.sh
. "$HERE/common.sh"
window_parse_args "$@" || { window_usage_common; exit 0; }
window_require_ts

K=~/ezkey-backups/keys-pre-${WINDOW_SHORT}-${WINDOW_TS}
[ -f "$K/encryption-secrets.tar" ] || window_die "key archive missing on VM: $K"
shred -u "$K/encryption-secrets.tar"
rm -f "$K/SHA256SUMS"
rmdir "$K"
echo "VM key archive removed (verified copy must already exist on the operator machine)"
ls ~/ezkey-backups/ || true
