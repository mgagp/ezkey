#!/usr/bin/env bash
# Checks for open-ports.sh CIDR validation and world-open refusal (#1586 F5).
# Run from repo root: ./scripts/lightsail/open-ports.test.sh
#
# Safety: a fake `aws` is prepended to PATH for the whole run. It records invocations and never
# reaches AWS; every case below must leave its log empty.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
OPEN_PORTS="${ROOT}/scripts/lightsail/open-ports.sh"

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
OUT="${TMP}/out"
ERR="${TMP}/err"
FAKE_BIN="${TMP}/fake-bin"
FAKE_AWS_LOG="${TMP}/fake-aws.log"
mkdir -p "${FAKE_BIN}"
: >"${FAKE_AWS_LOG}"

# Isolate from workstation AWS config / credentials (never hit real AWS).
export AWS_PROFILE="ezkey-test-no-such-profile"
export AWS_DEFAULT_PROFILE="ezkey-test-no-such-profile"
export AWS_CONFIG_FILE="${TMP}/aws-config-empty"
export AWS_SHARED_CREDENTIALS_FILE="${TMP}/aws-credentials-empty"
: >"${AWS_CONFIG_FILE}"
: >"${AWS_SHARED_CREDENTIALS_FILE}"
unset AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY AWS_SESSION_TOKEN || true
unset LIGHTSAIL_SSH_CIDR LIGHTSAIL_HTTPS_CIDR || true
export FAKE_AWS_LOG

cat >"${FAKE_BIN}/aws" <<'FAKE_AWS'
#!/usr/bin/env bash
set -euo pipefail
printf '%s\n' "$*" >>"${FAKE_AWS_LOG:?FAKE_AWS_LOG unset}"
echo "error: FAKE aws refused live execution (test harness): $*" >&2
exit 99
FAKE_AWS
chmod +x "${FAKE_BIN}/aws"
export PATH="${FAKE_BIN}:${PATH}"

if [[ "$(command -v aws)" != "${FAKE_BIN}/aws" ]]; then
  echo "FAIL: expected fake aws at ${FAKE_BIN}/aws, got $(command -v aws)" >&2
  exit 1
fi

pass=0
fail=0

# Cloudflare IPv4 ranges (https://www.cloudflare.com/ips-v4) and IPv6 ranges (ips-v6).
CF_V4="173.245.48.0/20,103.21.244.0/22,103.22.200.0/22,103.31.4.0/22,141.101.64.0/18,108.162.192.0/18,190.93.240.0/20,188.114.96.0/20,197.234.240.0/22,198.41.128.0/17,162.158.0.0/15,104.16.0.0/13,104.24.0.0/14,172.64.0.0/13,131.0.72.0/22"
CF_V6="2400:cb00::/32,2606:4700::/32,2803:f800::/32,2405:b500::/32,2405:8100::/32,2a06:98c0::/29,2c0f:f248::/32"
SSH_OK="203.0.113.10/32"

assert_ok() {
  local name="$1"
  shift
  if "$@" >"${OUT}" 2>"${ERR}"; then
    echo "PASS: ${name}"
    pass=$((pass + 1))
  else
    echo "FAIL: ${name} (expected success)" >&2
    cat "${OUT}" "${ERR}" >&2 || true
    fail=$((fail + 1))
  fi
}

assert_fail() {
  local name="$1" needle="$2"
  shift 2
  if "$@" >"${OUT}" 2>"${ERR}"; then
    echo "FAIL: ${name} (expected failure)" >&2
    cat "${OUT}" >&2 || true
    fail=$((fail + 1))
  elif grep -qF -- "${needle}" "${ERR}"; then
    echo "PASS: ${name}"
    pass=$((pass + 1))
  else
    echo "FAIL: ${name} (stderr missing: ${needle})" >&2
    cat "${ERR}" >&2 || true
    fail=$((fail + 1))
  fi
}

assert_stdout_contains() {
  local name="$1" needle="$2"
  if grep -qF -- "${needle}" "${OUT}"; then
    echo "PASS: ${name}"
    pass=$((pass + 1))
  else
    echo "FAIL: ${name} (stdout missing: ${needle})" >&2
    cat "${OUT}" >&2 || true
    fail=$((fail + 1))
  fi
}

# --- missing CIDRs ---
assert_fail "no CIDR at all is refused (dry-run)" "--ssh-cidr requires at least one CIDR" \
  bash "${OPEN_PORTS}"
assert_fail "no CIDR at all is refused (--apply)" "--ssh-cidr requires at least one CIDR" \
  bash "${OPEN_PORTS}" --apply
assert_fail "missing --https-cidr is refused" "--https-cidr requires at least one CIDR" \
  bash "${OPEN_PORTS}" --apply --ssh-cidr "${SSH_OK}"
assert_fail "blank list is refused" "--https-cidr requires at least one CIDR" \
  bash "${OPEN_PORTS}" --ssh-cidr "${SSH_OK}" --https-cidr " , "

# --- world-open CIDRs under --apply ---
assert_fail "0.0.0.0/0 on HTTPS refused with --apply" "refuses world-open CIDR 0.0.0.0/0" \
  bash "${OPEN_PORTS}" --apply --ssh-cidr "${SSH_OK}" --https-cidr 0.0.0.0/0
assert_fail "::/0 on SSH refused with --apply" "refuses world-open CIDR ::/0" \
  bash "${OPEN_PORTS}" --apply --ssh-cidr ::/0 --https-cidr "${CF_V4}"
assert_fail "::/0 hidden in a list refused with --apply" "refuses world-open CIDR ::/0" \
  bash "${OPEN_PORTS}" --apply --ssh-cidr "${SSH_OK}" --https-cidr "${CF_V4},::/0"
assert_fail "world-open refused in put mode too" "refuses world-open CIDR 0.0.0.0/0" \
  bash "${OPEN_PORTS}" --apply --mode put --ssh-cidr 0.0.0.0/0 --https-cidr "${CF_V4}"
for world in "1.2.3.4/0" "0.0.0.0/00" "::0/0" "2001:db8::/0" "::/000" "0::/0" \
  "0:0:0:0:0:0:0:0/0"; do
  assert_fail "any /0 prefix refused with --apply: ${world}" "refuses world-open CIDR ${world}" \
    bash "${OPEN_PORTS}" --apply --ssh-cidr "${SSH_OK}" --https-cidr "${CF_V4},${world}"
done
assert_ok "a non-zero prefix written with zeros is not world-open" \
  bash "${OPEN_PORTS}" --ssh-cidr "10.0.0.0/10" --https-cidr "2001:db8::/32"
if grep -qF "world-open" "${OUT}"; then
  echo "FAIL: /10 and /32 must not be reported as world-open" >&2
  fail=$((fail + 1))
else
  echo "PASS: no world-open warning for /10 and /32"
  pass=$((pass + 1))
fi
assert_ok "0.0.0.0/0 dry-run shows the plan with a warning" \
  bash "${OPEN_PORTS}" --ssh-cidr "${SSH_OK}" --https-cidr 0.0.0.0/0
assert_stdout_contains "dry-run world-open warning" "--apply will refuse it"

# --- invalid CIDRs ---
for bad in "300.1.1.1/32" "10.0.0.0/33" "10.0.0/24" "not-a-cidr" "2001:db8::/129" \
  "2001:db8:::1/64" "1:2:3:4:5:6:7:8:9/64" "2001:db8::g/64" "10.0.0.1/" "10.0.0.1,"; do
  assert_fail "invalid CIDR '${bad}' refused" "--https-cidr" \
    bash "${OPEN_PORTS}" --ssh-cidr "${SSH_OK}" --https-cidr "${bad}"
done
assert_fail "invalid entry inside a valid list refused" "'999.0.0.0/8' is not a valid" \
  bash "${OPEN_PORTS}" --ssh-cidr "${SSH_OK}" --https-cidr "173.245.48.0/20,999.0.0.0/8"

# --- valid Cloudflare lists: plan shown, no AWS call ---
assert_ok "Cloudflare IPv4 list dry-run" \
  bash "${OPEN_PORTS}" --name ezkey-online --ssh-cidr "${SSH_OK}" --https-cidr "${CF_V4}"
assert_stdout_contains "plan names the instance" "Plan: firewall ports on 'ezkey-online' (mode=open)"
assert_stdout_contains "plan lists the 443 IPv4 ranges" "HTTPS TCP/443 ipv4=${CF_V4} ipv6=none"
assert_stdout_contains "dry-run 443 port-info uses cidrs list" "cidrs=\[${CF_V4//,/\\,}\]"
assert_stdout_contains "dry-run only" "Dry-run only. Re-run with --apply to apply."

assert_ok "Cloudflare IPv4 + IPv6 lists with spaces dry-run" \
  bash "${OPEN_PORTS}" --ssh-cidr "${SSH_OK}" --https-cidr "${CF_V4//,/, }, ${CF_V6}"
assert_stdout_contains "IPv6 ranges go to ipv6Cidrs" "HTTPS TCP/443 ipv4=${CF_V4} ipv6=${CF_V6}"

assert_ok "bare IPv4 and IPv6 addresses accepted" \
  bash "${OPEN_PORTS}" --ssh-cidr "203.0.113.10,2001:db8::1" --https-cidr "${CF_V4}"
assert_stdout_contains "bare addresses split by family" "SSH   TCP/22  ipv4=203.0.113.10 ipv6=2001:db8::1"

assert_ok "full-form IPv6 accepted" \
  bash "${OPEN_PORTS}" --ssh-cidr "2001:0db8:0000:0000:0000:0000:0000:0001/128" --https-cidr "${CF_V4}"

# --- put mode warning ---
assert_ok "put mode dry-run" \
  bash "${OPEN_PORTS}" --mode put --ssh-cidr "${SSH_OK}" --https-cidr "${CF_V4}"
assert_stdout_contains "put mode warns it replaces ALL rules" \
  "replaces ALL public port rules on 'ezkey-online', including the Lightsail Connect aliases"
assert_stdout_contains "put mode dry-run uses put-instance-public-ports" "put-instance-public-ports"

assert_ok "open mode does not print the put warning" \
  bash "${OPEN_PORTS}" --ssh-cidr "${SSH_OK}" --https-cidr "${CF_V4}"
if grep -qF "replaces ALL" "${OUT}"; then
  echo "FAIL: open mode must not print the put warning" >&2
  fail=$((fail + 1))
else
  echo "PASS: open mode has no put warning"
  pass=$((pass + 1))
fi

# --- environment overrides are validated the same way ---
assert_fail "invalid LIGHTSAIL_HTTPS_CIDR refused" "is not a valid IPv4 or IPv6 CIDR" \
  env LIGHTSAIL_SSH_CIDR="${SSH_OK}" LIGHTSAIL_HTTPS_CIDR="1.2.3.4/40" bash "${OPEN_PORTS}"

if [[ ! -s "${FAKE_AWS_LOG}" ]]; then
  echo "PASS: no case reached aws"
  pass=$((pass + 1))
else
  echo "FAIL: aws was invoked:" >&2
  cat "${FAKE_AWS_LOG}" >&2
  fail=$((fail + 1))
fi

echo
echo "Results: ${pass} passed, ${fail} failed"
if [[ "${fail}" -ne 0 ]]; then
  exit 1
fi
