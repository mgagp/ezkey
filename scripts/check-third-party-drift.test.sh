#!/usr/bin/env bash
# Unit tests for check-third-party-drift.sh, in a throwaway repository.
set -euo pipefail
SCRIPT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/check-third-party-drift.sh"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
cd "$TMP"
git init -q .
base() {
  cat <<'T'

Lists of 2 third-party dependencies.
     (Apache-2.0) Apache Commons Codec (commons-codec:commons-codec:1.22.1 - https://commons.apache.org/)
     (EDL-1.0) (EPL-2.0) Angus Mail (org.eclipse.angus:angus-mail:2.0.5 - http://example.org/mail)
T
}
base >THIRD-PARTY.txt
git add THIRD-PARTY.txt
git -c user.name=t -c user.email=t@example.org commit -qm base

# check <pass|fail> <name> <sed expression> [script option]
check() {
  base | sed -E "$3" >THIRD-PARTY.txt
  local got=pass
  bash "$SCRIPT" ${4:+"$4"} >/dev/null 2>&1 || got=fail
  [[ "$got" == "$1" ]] || { echo "FAIL: $2 (expected $1, got $got)" >&2; exit 1; }
  echo "ok: $2"
}
check pass "unchanged" ''
check pass "version only" 's/1\.22\.1/1.22.2/'
check pass "strict, unchanged" '' --strict
check fail "strict, version only" 's/1\.22\.1/1.22.2/' --strict
check fail "license changed" 's/Apache-2\.0/GPL-3.0/'
check fail "component replaced" 's/:commons-codec:/:commons-other:/'
check fail "component removed" '/Angus/d'
echo "All third-party drift tests passed."
