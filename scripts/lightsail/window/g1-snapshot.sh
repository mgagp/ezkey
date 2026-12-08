#!/usr/bin/env bash
# Operator machine: Lightsail instance snapshot after dump copy is verified.
# usage: g1-snapshot.sh --sha <sha> --ts <YYYYMMDD-HHMM>
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=common.sh
. "$HERE/common.sh"
window_parse_args "$@" || { window_usage_common; exit 0; }
window_require_ts

N="pre-${WINDOW_SHORT}-${WINDOW_TS}"
PROFILE="${AWS_PROFILE:-ezkey-lightsail}"
REGION="${LIGHTSAIL_REGION:-ca-central-1}"
INSTANCE="${LIGHTSAIL_INSTANCE_NAME:-ezkey-online}"

aws --profile "$PROFILE" --region "$REGION" lightsail create-instance-snapshot \
  --instance-name "$INSTANCE" \
  --instance-snapshot-name "$N" \
  --query 'operations[0].[resourceName,status]' --output text

for _ in $(seq 1 40); do
  st=$(aws --profile "$PROFILE" --region "$REGION" lightsail get-instance-snapshot \
    --instance-snapshot-name "$N" --query 'instanceSnapshot.state' --output text)
  echo "snapshot $N state=$st"
  [ "$st" = available ] && exit 0
  [ "$st" = error ] && window_die "snapshot error"
  sleep 15
done
window_die "snapshot not available after ~10 min"
