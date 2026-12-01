#!/usr/bin/env bash
#
# Open Lightsail firewall ports for the community / ezkey.online host (SSH 22 + HTTPS 443).
# Default: dry-run. Pass --apply to call Lightsail APIs.
#
# Every run requires explicit CIDRs, each one validated; --apply refuses any /0 prefix (IPv4 or IPv6).
# This prevents an operator environment from accidentally widening the live community firewall
# to the public Internet (#1586 F5).
#
# Usage (from repository root, Git Bash):
#   ./scripts/lightsail/open-ports.sh --ssh-cidr 203.0.113.10/32 --https-cidr "$(curl -fsS https://www.cloudflare.com/ips-v4 | paste -sd, -)"
#   ./scripts/lightsail/open-ports.sh --apply --name ezkey-online --ssh-cidr 203.0.113.10/32 --https-cidr 173.245.48.0/20,103.21.244.0/22
#
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=common.sh
source "${SCRIPT_DIR}/common.sh"

APPLY=""
INSTANCE_NAME="${LIGHTSAIL_INSTANCE_NAME}"
SSH_CIDR="${LIGHTSAIL_SSH_CIDR:-}"
HTTPS_CIDR="${LIGHTSAIL_HTTPS_CIDR:-}"
MODE="open" # open = additive open-instance-public-ports; put = replace-all put-instance-public-ports

usage() {
  cat <<'EOF'
Open Lightsail instance public ports (SSH 22 + HTTPS 443) for the community host.

Usage (from repository root, Git Bash):
  ./scripts/lightsail/open-ports.sh --ssh-cidr CIDRS --https-cidr CIDRS [options]

Safety:
  Default is dry-run. Pass --apply to mutate the instance firewall.
  Both CIDR lists are required. Each entry must be an IPv4 or IPv6 CIDR (or a bare address).
  --apply refuses any CIDR with a /0 prefix, whatever its address (0.0.0.0/0, 1.2.3.4/0, ::/0, ...).
  Does not allocate static IPs, change DNS, or touch certificates.

Options:
  --name NAME           Instance name (default: ezkey-online / LIGHTSAIL_INSTANCE_NAME)
  --ssh-cidr CIDRS      Source CIDRs for TCP/22, comma-separated (required)
  --https-cidr CIDRS    Source CIDRs for TCP/443, comma-separated (required); on ezkey-online,
                        the Cloudflare ranges from https://www.cloudflare.com/ips-v4
  --mode open|put       open = additive OpenInstancePublicPorts (default);
                        put  = PutInstancePublicPorts: replaces ALL rules, including the
                               Lightsail Connect aliases, with 22+443 only
  --apply               Actually open/replace ports
  -h, --help            Show this help

Environment: AWS_PROFILE, LIGHTSAIL_REGION, LIGHTSAIL_INSTANCE_NAME,
  LIGHTSAIL_SSH_CIDR, LIGHTSAIL_HTTPS_CIDR
EOF
  echo
  lightsail_print_defaults
}

# True when $1 is an IPv4 address with an optional /0-32 prefix.
is_ipv4_cidr() {
  local value="$1" addr prefix octet
  local -a octets
  [[ "${value}" =~ ^([0-9]{1,3}(\.[0-9]{1,3}){3})(/([0-9]{1,2}))?$ ]] || return 1
  addr="${BASH_REMATCH[1]}"
  prefix="${BASH_REMATCH[4]}"
  if [[ -n "${prefix}" ]] && (( 10#${prefix} > 32 )); then
    return 1
  fi
  IFS=. read -r -a octets <<<"${addr}"
  for octet in "${octets[@]}"; do
    (( 10#${octet} <= 255 )) || return 1
  done
}

# Prints the number of ':'-separated hex groups in $1 (may be empty); fails on a malformed group.
ipv6_group_count() {
  local part="$1" group
  local -a groups
  [[ -z "${part}" ]] && { echo 0; return 0; }
  [[ "${part}" != :* && "${part}" != *: && "${part}" != *::* ]] || return 1
  IFS=: read -r -a groups <<<"${part}"
  for group in "${groups[@]}"; do
    [[ "${group}" =~ ^[0-9A-Fa-f]{1,4}$ ]] || return 1
  done
  echo "${#groups[@]}"
}

# True when $1 is an IPv6 address with an optional /0-128 prefix (no embedded IPv4 form).
is_ipv6_cidr() {
  local value="$1" addr prefix head tail n_head n_tail
  [[ "${value}" =~ ^([0-9A-Fa-f:]+)(/([0-9]{1,3}))?$ ]] || return 1
  addr="${BASH_REMATCH[1]}"
  prefix="${BASH_REMATCH[3]}"
  if [[ -n "${prefix}" ]] && (( 10#${prefix} > 128 )); then
    return 1
  fi
  if [[ "${addr}" == *::* ]]; then
    head="${addr%%::*}"
    tail="${addr#*::}"
    n_head="$(ipv6_group_count "${head}")" || return 1
    n_tail="$(ipv6_group_count "${tail}")" || return 1
    (( n_head + n_tail <= 7 ))
  else
    n_head="$(ipv6_group_count "${addr}")" || return 1
    (( n_head == 8 ))
  fi
}

# Splits a comma-separated CIDR list into V4 / V6 arrays; dies on an empty or invalid entry.
split_cidrs() {
  local label="$1" list="$2" entry
  local -a entries
  V4=()
  V6=()
  [[ -n "${list//[[:space:],]/}" ]] || lightsail_die "${label} requires at least one CIDR"
  [[ ",${list//[[:space:]]/}," != *,,* ]] || lightsail_die "${label}: empty entry in '${list}'"
  IFS=, read -r -a entries <<<"${list}"
  for entry in "${entries[@]}"; do
    entry="${entry//[[:space:]]/}"
    [[ -n "${entry}" ]] || lightsail_die "${label}: empty entry in '${list}'"
    if is_ipv4_cidr "${entry}"; then
      V4+=("${entry}")
    elif is_ipv6_cidr "${entry}"; then
      V6+=("${entry}")
    else
      lightsail_die "${label}: '${entry}' is not a valid IPv4 or IPv6 CIDR"
    fi
  done
}

# True when $1 (already validated) has a prefix length of 0, however written (/0, /00, ...): it
# matches every address of its family, whatever the address part says.
is_world_open() {
  local value="$1"
  [[ "${value}" == */* ]] || return 1
  (( 10#${value##*/} == 0 ))
}

# Lightsail PortInfo shorthand for one port: IPv4 sources in cidrs, IPv6 sources in ipv6Cidrs.
port_info() {
  local port="$1" v4="$2" v6="$3" info
  info="fromPort=${port},toPort=${port},protocol=TCP"
  [[ -n "${v4}" ]] && info+=",cidrs=[${v4}]"
  [[ -n "${v6}" ]] && info+=",ipv6Cidrs=[${v6}]"
  printf '%s' "${info}"
}

join_by_comma() {
  local IFS=,
  printf '%s' "$*"
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --name)
      [[ $# -ge 2 ]] || lightsail_die "--name requires a value"
      INSTANCE_NAME="$2"
      shift 2
      ;;
    --ssh-cidr)
      [[ $# -ge 2 ]] || lightsail_die "--ssh-cidr requires a value"
      SSH_CIDR="$2"
      shift 2
      ;;
    --https-cidr)
      [[ $# -ge 2 ]] || lightsail_die "--https-cidr requires a value"
      HTTPS_CIDR="$2"
      shift 2
      ;;
    --mode)
      [[ $# -ge 2 ]] || lightsail_die "--mode requires open or put"
      MODE="$2"
      shift 2
      ;;
    --apply)
      APPLY="1"
      shift
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      echo "Unknown option: $1" >&2
      usage >&2
      exit 1
      ;;
  esac
done

case "${MODE}" in
  open|put) ;;
  *) lightsail_die "--mode must be open or put" ;;
esac

split_cidrs "--ssh-cidr" "${SSH_CIDR}"
SSH_V4="$(join_by_comma "${V4[@]+"${V4[@]}"}")"
SSH_V6="$(join_by_comma "${V6[@]+"${V6[@]}"}")"
SSH_ALL=("${V4[@]+"${V4[@]}"}" "${V6[@]+"${V6[@]}"}")
split_cidrs "--https-cidr" "${HTTPS_CIDR}"
HTTPS_V4="$(join_by_comma "${V4[@]+"${V4[@]}"}")"
HTTPS_V6="$(join_by_comma "${V6[@]+"${V6[@]}"}")"
HTTPS_ALL=("${V4[@]+"${V4[@]}"}" "${V6[@]+"${V6[@]}"}")

WORLD_OPEN=""
for cidr in "${SSH_ALL[@]}" "${HTTPS_ALL[@]}"; do
  if is_world_open "${cidr}"; then
    WORLD_OPEN="${cidr}"
  fi
done

if [[ -n "${APPLY}" ]]; then
  if [[ -n "${WORLD_OPEN}" ]]; then
    lightsail_die "--apply refuses world-open CIDR ${WORLD_OPEN} (a /0 prefix is never applied)"
  fi
  lightsail_require_aws_cli
fi

SSH_INFO="$(port_info 22 "${SSH_V4}" "${SSH_V6}")"
HTTPS_INFO="$(port_info 443 "${HTTPS_V4}" "${HTTPS_V6}")"

echo "Plan: firewall ports on '${INSTANCE_NAME}' (mode=${MODE})"
echo "  SSH   TCP/22  ipv4=${SSH_V4:-none} ipv6=${SSH_V6:-none}"
echo "  HTTPS TCP/443 ipv4=${HTTPS_V4:-none} ipv6=${HTTPS_V6:-none}"
if [[ -n "${WORLD_OPEN}" ]]; then
  echo "WARNING: world-open CIDR ${WORLD_OPEN} in the plan; --apply will refuse it."
fi

if [[ "${MODE}" == "put" ]]; then
  echo "WARNING: --mode put replaces ALL public port rules on '${INSTANCE_NAME}', including the" \
    "Lightsail Connect aliases (browser SSH). Only TCP/22 and TCP/443 from the CIDRs above remain."
  PUT_ARGS=(
    put-instance-public-ports
    --instance-name "${INSTANCE_NAME}"
    --port-infos
    "${SSH_INFO}"
    "${HTTPS_INFO}"
  )
  if [[ -z "${APPLY}" ]]; then
    echo "Dry-run only. Re-run with --apply to apply."
    lightsail_print_dry_run_aws "${PUT_ARGS[@]}"
    exit 0
  fi
  echo "Replacing public ports (put-instance-public-ports)…"
  lightsail_aws "${PUT_ARGS[@]}"
else
  SSH_ARGS=(
    open-instance-public-ports
    --instance-name "${INSTANCE_NAME}"
    --port-info "${SSH_INFO}"
  )
  HTTPS_ARGS=(
    open-instance-public-ports
    --instance-name "${INSTANCE_NAME}"
    --port-info "${HTTPS_INFO}"
  )
  if [[ -z "${APPLY}" ]]; then
    echo "Dry-run only. Re-run with --apply to apply."
    lightsail_print_dry_run_aws "${SSH_ARGS[@]}"
    lightsail_print_dry_run_aws "${HTTPS_ARGS[@]}"
    exit 0
  fi
  echo "Opening TCP/22…"
  lightsail_aws "${SSH_ARGS[@]}"
  echo "Opening TCP/443…"
  lightsail_aws "${HTTPS_ARGS[@]}"
fi

echo "Done. Verify in Lightsail console → Networking, or:"
echo "  ./scripts/lightsail/status.sh --name ${INSTANCE_NAME}"
