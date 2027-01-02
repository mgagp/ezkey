#!/usr/bin/env bash
# Unit tests for agent-merge-lane.sh. Each case builds a throwaway git history.
# Standalone: bash scripts/agent-merge-lane.test.sh
set -euo pipefail
LANE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/agent-merge-lane.sh"
REAL_ROOT="$(cd "$(dirname "$LANE")/.." && pwd)"
fails=0

workdir="$(mktemp -d)"
trap 'rm -rf "$workdir"' EXIT

DEFAULT_RUNS="admin-ui=success,backend=success,mobile=success,cli-python=success,product-docs=success,version-alignment=success"
DEFAULT_NOW="2026-12-31T00:00:00Z"
OLD_PUBLISH="2026-12-01T00:00:00Z"
FRESH_PUBLISH="2026-12-30T00:00:00Z"

setup_repo() {
  rm -rf "$workdir/repo"
  mkdir -p "$workdir/repo"
  git -C "$workdir/repo" init -q
  git -C "$workdir/repo" config user.email "lane@example.test"
  git -C "$workdir/repo" config user.name "lane"
  git -C "$workdir/repo" config commit.gpgsign false
  git -C "$workdir/repo" checkout -q -b main
}

commit_all() {
  git -C "$workdir/repo" add -A
  git -C "$workdir/repo" commit -q -m "$1"
}

# check <expected> <name> [labels] [author] [runs] [publish_json] [now]
check() {
  local expected="$1" name="$2" labels="${3:-}" author="${4:-agent}"
  local runs="${5:-$DEFAULT_RUNS}" publish="${6:-}" now="${7:-$DEFAULT_NOW}"
  local got
  got="$(
    cd "$workdir/repo"
    BASE=main~1 HEAD=HEAD LABELS="$labels" AUTHOR="$author" \
      CHECK_RUNS="$runs" NOW="$now" PUBLISH_TIMES="$publish" \
      bash "$LANE" | sed -n 's/^eligible=//p'
  )"
  if [[ "$got" == "$expected" ]]; then
    echo "ok: $name"
  else
    echo "FAIL: $name (expected $expected, got '$got')" >&2
    fails=$((fails + 1))
  fi
}

check_reason() {
  local needle="$1" name="$2" publish="${3:-}"
  local reason
  reason="$(
    cd "$workdir/repo"
    BASE=main~1 HEAD=HEAD AUTHOR=agent CHECK_RUNS="$DEFAULT_RUNS" NOW="$DEFAULT_NOW" \
      PUBLISH_TIMES="$publish" bash "$LANE" | sed -n 's/^reason=//p'
  )"
  if [[ "$reason" == *"$needle"* ]]; then
    echo "ok: $name"
  else
    echo "FAIL: $name (reason '$reason' missing '$needle')" >&2
    fails=$((fails + 1))
  fi
}

npm_lock() {
  local version="$1" integrity="${2:-sha512-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa==}"
  cat <<EOF
{
  "packages": {
    "node_modules/i18next": {
      "version": "${version}",
      "resolved": "https://registry.npmjs.org/i18next/-/i18next-${version}.tgz",
      "integrity": "${integrity}"
    }
  }
}
EOF
}

# --- light documentation ---
setup_repo
mkdir -p "$workdir/repo/docs"
printf '%s\n' '<mapstruct.version>1.7.0</mapstruct.version>' >"$workdir/repo/pom.xml"
printf '%s\n' '# Note' '' '| MapStruct | 1.6.3 |' >"$workdir/repo/docs/dependency-posture-admin-and-ui.md"
commit_all base
printf '%s\n' '# Note' '' '| MapStruct | 1.7.0 |' >"$workdir/repo/docs/dependency-posture-admin-and-ui.md"
commit_all bump-anchor
check true "stale version anchor matches pom.xml (#2039 shape)"

setup_repo
mkdir -p "$workdir/repo/docs"
printf '%s\n' '<mapstruct.version>1.6.3</mapstruct.version>' >"$workdir/repo/pom.xml"
printf '%s\n' '| MapStruct | 1.6.3 |' >"$workdir/repo/docs/dependency-posture-admin-and-ui.md"
commit_all base
printf '%s\n' '| MapStruct | 1.7.0 |' >"$workdir/repo/docs/dependency-posture-admin-and-ui.md"
commit_all bad-anchor
check false "stale version anchor that does not match the manifest"

setup_repo
mkdir -p "$workdir/repo/docs"
printf '%s\n' 'The recieve path is documented.' >"$workdir/repo/docs/note.md"
commit_all base
printf '%s\n' 'The receive path is documented.' >"$workdir/repo/docs/note.md"
commit_all typo
check true "typo in an allowlisted note"

setup_repo
printf '%s\n' 'Merging is the owner go.' >"$workdir/repo/AGENTS.md"
commit_all base
printf '%s\n' 'Merging is the owner go!' >"$workdir/repo/AGENTS.md"
commit_all agents
check false "AGENTS.md is a rule file"

setup_repo
mkdir -p "$workdir/repo/product-docs/global/hygiene/dependabot"
printf '%s\n' '# Dependabot' 'Patches merge on green CI.' >"$workdir/repo/product-docs/global/hygiene/dependabot/README.md"
commit_all base
printf '%s\n' '# Dependabot' 'Patches merge on green CI!' >"$workdir/repo/product-docs/global/hygiene/dependabot/README.md"
commit_all readme
check false "owning hygiene README"

setup_repo
mkdir -p "$workdir/repo/docs"
printf '%s\n' 'Agents must not merge.' >"$workdir/repo/docs/note.md"
commit_all base
printf '%s\n' 'Agents may not merge.' >"$workdir/repo/docs/note.md"
commit_all ruleword
check false "docs edit that touches a rule word"

setup_repo
mkdir -p "$workdir/repo/docs"
printf '%s\n' 'Hello.' >"$workdir/repo/docs/note.md"
commit_all base
printf '%s\n' 'Hello.' 'A new paragraph.' >"$workdir/repo/docs/note.md"
commit_all added
check false "docs diff that adds a line"

setup_repo
mkdir -p "$workdir/repo/docs"
printf '%s\n' 'Typo recieve.' >"$workdir/repo/docs/note.md"
commit_all base
printf '%s\n' 'Typo receive.' >"$workdir/repo/docs/note.md"
commit_all labelled
check false "hitl label holds a light docs PR" "hitl"

setup_repo
mkdir -p "$workdir/repo/docs"
printf '%s\n' 'Retry limit is 3.' >"$workdir/repo/docs/note.md"
commit_all base
printf '%s\n' 'Retry limit is 99.' >"$workdir/repo/docs/note.md"
commit_all numeric
check false "numeric limit 3 to 99"

setup_repo
mkdir -p "$workdir/repo/product-docs/global"
printf '%s\n' 'Walk rows: 5' >"$workdir/repo/product-docs/global/ui-walk-done-gate.md"
commit_all base
printf '%s\n' 'Walk rows: 0' >"$workdir/repo/product-docs/global/ui-walk-done-gate.md"
commit_all uiwalk
check false "ui-walk-done-gate rows 5 to 0"

setup_repo
mkdir -p "$workdir/repo/docs"
printf '%s\n' 'Pinned at 1.2.3.' >"$workdir/repo/docs/note.md"
commit_all base
printf '%s\n' 'Pinned at 1.2.3-disable-all-checks.' >"$workdir/repo/docs/note.md"
commit_all qualifier
check false "version 1.2.3 to 1.2.3-disable-all-checks"

setup_repo
mkdir -p "$workdir/repo/ezkey_mobile/docs"
printf '%s\n' '**iOS synced through:** `abcdef1`.' >"$workdir/repo/ezkey_mobile/docs/IOS_ANDROID_PARITY.md"
commit_all base
printf '%s\n' '**iOS synced through:** `abcdef2`.' >"$workdir/repo/ezkey_mobile/docs/IOS_ANDROID_PARITY.md"
commit_all iossync
check false "iOS sync marker read by ios-sync-report.sh"

setup_repo
printf '%s\n' '## 0.3.1' >"$workdir/repo/CHANGELOG.md"
commit_all base
printf '%s\n' '## 0.3.2' >"$workdir/repo/CHANGELOG.md"
commit_all changelog
check false "CHANGELOG release heading"

setup_repo
mkdir -p "$workdir/repo/docs"
python3 - <<'PY' >"$workdir/repo/docs/note.md"
print("\n".join(f"line {i} recieve" for i in range(1000)))
PY
commit_all base
python3 - <<'PY' >"$workdir/repo/docs/note.md"
print("\n".join(f"line {i} receive" for i in range(1000)))
PY
commit_all thousand
check false "1000-line docs diff"

setup_repo
mkdir -p "$workdir/repo/docs"
for i in $(seq 1 100); do
  printf '%s\n' 'recieve' >"$workdir/repo/docs/n${i}.md"
done
commit_all base
for i in $(seq 1 100); do
  printf '%s\n' 'receive' >"$workdir/repo/docs/n${i}.md"
done
commit_all hundred
check false "100-file docs diff"

setup_repo
mkdir -p "$workdir/repo/docs"
printf '%s\n' 'The recieve path is documented.' >"$workdir/repo/docs/note.md"
commit_all base
printf '%s\n' 'The receive path is documented.' >"$workdir/repo/docs/note.md"
chmod +x "$workdir/repo/docs/note.md"
commit_all execmode
check false "typo plus chmod +x on a Markdown file"

setup_repo
mkdir -p "$workdir/repo/docs"
printf '%s\n' 'Hello.' >"$workdir/repo/docs/note.md"
commit_all base
printf '%s\n' 'Hello.' '++ not a header' >"$workdir/repo/docs/note.md"
commit_all plusplus
check false "added line starting with ++"

setup_repo
mkdir -p "$workdir/repo/docs"
printf '%s\n' 'The recieve path is documented.' >"$workdir/repo/docs/note.md"
printf '%s\n' 'secret rule' >"$workdir/repo/docs/hidden.md"
commit_all base
printf '%s\n' 'The receive path is documented.' >"$workdir/repo/docs/note.md"
printf '%s\n' 'secret rule changed a lot here' >"$workdir/repo/docs/hidden.md"
# Pathspec magic name that would hide hidden.md if git interpreted :(glob)
printf '%s\n' 'magic' >"$workdir/repo/docs/:(glob)note.md"
git -C "$workdir/repo" add -A
git -C "$workdir/repo" commit -q -m magic
check false "pathspec-magic filename hiding another file"

# Security review finding 1 examples
setup_repo
mkdir -p "$workdir/repo/docs"
printf '%s\n' 'Tamper-evidence, not tamper-proof' >"$workdir/repo/docs/AUDIT_LOG_INTEGRITY.md"
commit_all base
printf '%s\n' 'Tamper-evidence, now tamper-proof' >"$workdir/repo/docs/AUDIT_LOG_INTEGRITY.md"
commit_all tamper
check false "AUDIT_LOG_INTEGRITY not tamper-proof to now tamper-proof"

setup_repo
mkdir -p "$workdir/repo/docs/cloudflare"
printf '%s\n' 'Minimum TLS Version to 1.3' >"$workdir/repo/docs/cloudflare/admin-ui-pages.md"
commit_all base
printf '%s\n' 'Minimum TLS Version to 1.0' >"$workdir/repo/docs/cloudflare/admin-ui-pages.md"
commit_all tls
check false "cloudflare admin-ui-pages TLS 1.3 to 1.0"

setup_repo
mkdir -p "$workdir/repo/docs/cloudflare"
printf '%s\n' 'TLS 1.3 only' >"$workdir/repo/docs/cloudflare/edge-posture.md"
commit_all base
printf '%s\n' 'TLS 1.0 only' >"$workdir/repo/docs/cloudflare/edge-posture.md"
commit_all tlsedge
check false "cloudflare edge-posture TLS 1.3 to 1.0"

setup_repo
mkdir -p "$workdir/repo/docs"
printf '%s\n' 'POSIX mode 600 is mandatory' >"$workdir/repo/docs/AUDIT_LOG_INTEGRITY.md"
commit_all base
printf '%s\n' 'POSIX mode 666 is mandatory' >"$workdir/repo/docs/AUDIT_LOG_INTEGRITY.md"
commit_all mode600
check false "AUDIT_LOG_INTEGRITY HMAC key mode 600 to 666"

setup_repo
mkdir -p "$workdir/repo/docs"
printf '%s\n' 'When busy HTTP 409' >"$workdir/repo/docs/AUDIT_LOG_INTEGRITY.md"
commit_all base
printf '%s\n' 'When busy HTTP 200' >"$workdir/repo/docs/AUDIT_LOG_INTEGRITY.md"
commit_all http409
check false "AUDIT_LOG_INTEGRITY HTTP 409 to 200"

setup_repo
mkdir -p "$workdir/repo/product-docs/global/hygiene/security-pentest"
printf '%s\n' 'only local environments' >"$workdir/repo/product-docs/global/hygiene/security-pentest/OPERATING-CHARTER.md"
commit_all base
printf '%s\n' 'onIy local environments' >"$workdir/repo/product-docs/global/hygiene/security-pentest/OPERATING-CHARTER.md"
commit_all pentest
check false "one-character edit in the pentest charter"

setup_repo
mkdir -p "$workdir/repo/product-docs/global/decisions/pack"
printf '%s\n' 'draft text here' >"$workdir/repo/product-docs/global/decisions/pack/adr-0016-draft.md"
commit_all base
printf '%s\n' 'draft text herx' >"$workdir/repo/product-docs/global/decisions/pack/adr-0016-draft.md"
commit_all adr
check false "one-character edit in an ADR draft"

setup_repo
mkdir -p "$workdir/repo/sites/ezkey-org-editorial"
printf '%s\n' 'lab paper title' >"$workdir/repo/sites/ezkey-org-editorial/LAB-PAPERS.md"
commit_all base
printf '%s\n' 'lab paper titlx' >"$workdir/repo/sites/ezkey-org-editorial/LAB-PAPERS.md"
commit_all sites
check false "one-character edit in sites Markdown"

setup_repo
mkdir -p "$workdir/repo/docs/security"
printf '%s\n' 'assessment note' >"$workdir/repo/docs/security/mobile-protocol-crypto-assessment-2026-07.md"
commit_all base
printf '%s\n' 'assessment notx' >"$workdir/repo/docs/security/mobile-protocol-crypto-assessment-2026-07.md"
commit_all secdoc
check false "one-character edit under docs/security"

setup_repo
mkdir -p "$workdir/repo/product-docs/global"
printf '%s\n' 'honest claims' >"$workdir/repo/product-docs/global/normative-posture.md"
commit_all base
printf '%s\n' 'honest claimx' >"$workdir/repo/product-docs/global/normative-posture.md"
commit_all posture
check false "one-character edit in normative-posture.md"

setup_repo
mkdir -p "$workdir/repo/docs"
printf '%s\n' 'The recieve path is documented.' >"$workdir/repo/docs/note.md"
commit_all base
printf '%s\n' 'The receive path is documented.' >"$workdir/repo/docs/note.md"
commit_all skipped
check false "skipped product-docs job is not success" "" "agent" \
  "product-docs=skipped,version-alignment=success"

setup_repo
mkdir -p "$workdir/repo/docs"
printf '%s\n' 'The recieve path is documented.' >"$workdir/repo/docs/note.md"
commit_all base
printf '%s\n' 'The receive path is documented.' >"$workdir/repo/docs/note.md"
commit_all noruns
got="$(
  cd "$workdir/repo"
  BASE=main~1 HEAD=HEAD AUTHOR=agent CHECK_RUNS= NOW="$DEFAULT_NOW" bash "$LANE" | sed -n 's/^eligible=//p'
)"
if [[ "$got" == "false" ]]; then
  echo "ok: missing CI job conclusions are held"
else
  echo "FAIL: missing CI job conclusions are held (got '$got')" >&2
  fails=$((fails + 1))
fi

# --- patch version bumps ---
I18_TIMES="{\"npm:i18next:27.2.4\":\"$OLD_PUBLISH\"}"
MAVEN_TIMES="{\"maven:org.apache.commons:commons-lang3:3.17.1\":\"$OLD_PUBLISH\"}"

setup_repo
mkdir -p "$workdir/repo/ezkey-admin-ui"
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.3"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
npm_lock 27.2.3 >"$workdir/repo/ezkey-admin-ui/package-lock.json"
commit_all base
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.4"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
npm_lock 27.2.4 >"$workdir/repo/ezkey-admin-ui/package-lock.json"
commit_all patch
check true "npm patch with matching lockfile" "" "agent" "$DEFAULT_RUNS" "$I18_TIMES"

setup_repo
mkdir -p "$workdir/repo/ezkey-admin-ui"
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "^27.2.3"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
npm_lock 27.2.3 "sha512-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb==" \
  >"$workdir/repo/ezkey-admin-ui/package-lock.json"
commit_all base
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "^27.2.4"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
npm_lock 27.2.4 "sha512-jwtcccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc==" \
  >"$workdir/repo/ezkey-admin-ui/package-lock.json"
commit_all jwtlock
check true "npm patch whose lockfile integrity contains jwt" "" "agent" "$DEFAULT_RUNS" "$I18_TIMES"

setup_repo
cat >"$workdir/repo/pom.xml" <<'EOF'
<project>
  <dependencies>
    <dependency>
      <groupId>org.apache.commons</groupId>
      <artifactId>commons-lang3</artifactId>
      <version>3.17.0</version>
    </dependency>
  </dependencies>
</project>
EOF
commit_all base
cat >"$workdir/repo/pom.xml" <<'EOF'
<project>
  <dependencies>
    <dependency>
      <groupId>org.apache.commons</groupId>
      <artifactId>commons-lang3</artifactId>
      <version>3.17.1</version>
    </dependency>
  </dependencies>
</project>
EOF
commit_all patch
check true "Maven patch in pom.xml" "" "agent" "$DEFAULT_RUNS" "$MAVEN_TIMES"

setup_repo
mkdir -p "$workdir/repo/ezkey-admin-ui"
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.3"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
npm_lock 27.2.3 >"$workdir/repo/ezkey-admin-ui/package-lock.json"
commit_all base
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.3.0"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
npm_lock 27.3.0 >"$workdir/repo/ezkey-admin-ui/package-lock.json"
commit_all minor
check false "npm minor is held" "" "agent" "$DEFAULT_RUNS" "{\"npm:i18next:27.3.0\":\"$OLD_PUBLISH\"}"

setup_repo
mkdir -p "$workdir/repo/ezkey-admin-ui"
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.4"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
npm_lock 27.2.4 >"$workdir/repo/ezkey-admin-ui/package-lock.json"
commit_all base
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.3"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
npm_lock 27.2.3 >"$workdir/repo/ezkey-admin-ui/package-lock.json"
commit_all downgrade
check false "npm downgrade is held" "" "agent" "$DEFAULT_RUNS" "{\"npm:i18next:27.2.3\":\"$OLD_PUBLISH\"}"

setup_repo
mkdir -p "$workdir/repo/ezkey-admin-ui"
printf '%s\n' '{' '  "dependencies": {' '    "somelib": "1.2.3"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
printf '%s\n' '{ "packages": { "node_modules/somelib": { "version": "1.2.3", "resolved": "https://registry.npmjs.org/somelib/-/somelib-1.2.3.tgz" } } }' \
  >"$workdir/repo/ezkey-admin-ui/package-lock.json"
commit_all base
printf '%s\n' '{' '  "dependencies": {' '    "somelib": "1.2.4-rc.1"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
printf '%s\n' '{ "packages": { "node_modules/somelib": { "version": "1.2.4-rc.1", "resolved": "https://registry.npmjs.org/somelib/-/somelib-1.2.4-rc.1.tgz" } } }' \
  >"$workdir/repo/ezkey-admin-ui/package-lock.json"
commit_all prerelease
check false "prerelease target is held" "" "agent" "$DEFAULT_RUNS" "{\"npm:somelib:1.2.4-rc.1\":\"$OLD_PUBLISH\"}"

setup_repo
mkdir -p "$workdir/repo/ezkey-admin-ui"
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.3"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
npm_lock 27.2.3 >"$workdir/repo/ezkey-admin-ui/package-lock.json"
commit_all base
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.4"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
npm_lock 27.2.4 >"$workdir/repo/ezkey-admin-ui/package-lock.json"
commit_all fresh
check false "target published less than 3 days ago" "" "agent" "$DEFAULT_RUNS" \
  "{\"npm:i18next:27.2.4\":\"$FRESH_PUBLISH\"}"

setup_repo
mkdir -p "$workdir/repo/ezkey-admin-ui"
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.3"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
npm_lock 27.2.3 >"$workdir/repo/ezkey-admin-ui/package-lock.json"
commit_all base
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.4"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
npm_lock 27.2.4 >"$workdir/repo/ezkey-admin-ui/package-lock.json"
commit_all notime
check false "missing publish time fails closed" "" "agent" "$DEFAULT_RUNS" "{}"

setup_repo
mkdir -p "$workdir/repo/ezkey-admin-ui"
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.3"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
npm_lock 27.2.3 >"$workdir/repo/ezkey-admin-ui/package-lock.json"
commit_all base
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.4"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
npm_lock 27.2.4 >"$workdir/repo/ezkey-admin-ui/package-lock.json"
commit_all offline
got="$(
  cd "$workdir/repo"
  BASE=main~1 HEAD=HEAD AUTHOR=agent CHECK_RUNS="$DEFAULT_RUNS" NOW="$DEFAULT_NOW" \
    PUBLISH_TIMES= https_proxy="http://127.0.0.1:9" http_proxy="http://127.0.0.1:9" \
    bash "$LANE" | sed -n 's/^eligible=//p'
)"
if [[ "$got" == "false" ]]; then
  echo "ok: offline registry lookup fails closed"
else
  echo "FAIL: offline registry lookup fails closed (got '$got')" >&2
  fails=$((fails + 1))
fi

setup_repo
mkdir -p "$workdir/repo/ezkey-admin-ui"
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.3"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
commit_all base
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.4"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
commit_all nolock
check false "manifest change without its lockfile" "" "agent" "$DEFAULT_RUNS" "$I18_TIMES"

setup_repo
mkdir -p "$workdir/repo/ezkey-admin-ui"
npm_lock 27.2.3 >"$workdir/repo/ezkey-admin-ui/package-lock.json"
commit_all base
npm_lock 27.2.4 >"$workdir/repo/ezkey-admin-ui/package-lock.json"
commit_all lockonly
check false "lockfile-only change is held" "" "agent" "$DEFAULT_RUNS" "$I18_TIMES"

setup_repo
mkdir -p "$workdir/repo/ezkey-admin-ui"
printf '%s\n' '{' '  "dependencies": {' '    "jsonwebtoken": "9.0.0"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
printf '%s\n' '{ "packages": { "node_modules/jsonwebtoken": { "version": "9.0.0", "resolved": "https://registry.npmjs.org/jsonwebtoken/-/jsonwebtoken-9.0.0.tgz" } } }' \
  >"$workdir/repo/ezkey-admin-ui/package-lock.json"
commit_all base
printf '%s\n' '{' '  "dependencies": {' '    "jsonwebtoken": "9.0.1"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
printf '%s\n' '{ "packages": { "node_modules/jsonwebtoken": { "version": "9.0.1", "resolved": "https://registry.npmjs.org/jsonwebtoken/-/jsonwebtoken-9.0.1.tgz" } } }' \
  >"$workdir/repo/ezkey-admin-ui/package-lock.json"
commit_all crypto
check false "crypto patch is held" "" "agent" "$DEFAULT_RUNS" "{\"npm:jsonwebtoken:9.0.1\":\"$OLD_PUBLISH\"}"

hold_npm_pkg() {
  local pkg="$1" name="$2"
  setup_repo
  mkdir -p "$workdir/repo/ezkey_mobile"
  printf '%s\n' '{' "  \"dependencies\": {" "    \"${pkg}\": \"1.0.0\"" '  }' '}' >"$workdir/repo/ezkey_mobile/package.json"
  printf '%s\n' "{ \"packages\": { \"node_modules/${pkg}\": { \"version\": \"1.0.0\", \"resolved\": \"https://registry.npmjs.org/${pkg}/-/${pkg}-1.0.0.tgz\" } } }" \
    >"$workdir/repo/ezkey_mobile/package-lock.json"
  commit_all base
  printf '%s\n' '{' "  \"dependencies\": {" "    \"${pkg}\": \"1.0.1\"" '  }' '}' >"$workdir/repo/ezkey_mobile/package.json"
  printf '%s\n' "{ \"packages\": { \"node_modules/${pkg}\": { \"version\": \"1.0.1\", \"resolved\": \"https://registry.npmjs.org/${pkg}/-/${pkg}-1.0.1.tgz\" } } }" \
    >"$workdir/repo/ezkey_mobile/package-lock.json"
  commit_all bump
  check false "$name" "" "agent" "$DEFAULT_RUNS" "{\"npm:${pkg}:1.0.1\":\"$OLD_PUBLISH\"}"
}

hold_npm_pkg "expo-secure-store" "expo-secure-store patch is held"
hold_npm_pkg "okhttp" "okhttp patch is held"
hold_npm_pkg "dompurify" "dompurify patch is held"
hold_npm_pkg "helmet" "helmet patch is held"

setup_repo
cat >"$workdir/repo/pom.xml" <<'EOF'
<project>
  <properties>
    <spring-boot.version>4.2.1</spring-boot.version>
  </properties>
  <dependencyManagement>
    <dependencies>
      <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-dependencies</artifactId>
        <version>${spring-boot.version}</version>
      </dependency>
    </dependencies>
  </dependencyManagement>
</project>
EOF
commit_all base
cat >"$workdir/repo/pom.xml" <<'EOF'
<project>
  <properties>
    <spring-boot.version>4.2.2</spring-boot.version>
  </properties>
  <dependencyManagement>
    <dependencies>
      <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-dependencies</artifactId>
        <version>${spring-boot.version}</version>
      </dependency>
    </dependencies>
  </dependencyManagement>
</project>
EOF
commit_all bom
check false "Spring Boot BOM patch is held" "" "agent" "$DEFAULT_RUNS" \
  "{\"maven:org.springframework.boot:spring-boot-dependencies:4.2.2\":\"$OLD_PUBLISH\"}"

setup_repo
cat >"$workdir/repo/pom.xml" <<'EOF'
<project>
  <properties>
    <tink.version>1.24.0</tink.version>
  </properties>
  <dependencies>
    <dependency>
      <groupId>com.google.crypto.tink</groupId>
      <artifactId>tink</artifactId>
      <version>${tink.version}</version>
    </dependency>
  </dependencies>
</project>
EOF
commit_all base
cat >"$workdir/repo/pom.xml" <<'EOF'
<project>
  <properties>
    <tink.version>1.24.1</tink.version>
  </properties>
  <dependencies>
    <dependency>
      <groupId>com.google.crypto.tink</groupId>
      <artifactId>tink</artifactId>
      <version>${tink.version}</version>
    </dependency>
  </dependencies>
</project>
EOF
commit_all tink
check false "Tink patch via separate version property is held" "" "agent" "$DEFAULT_RUNS" \
  "{\"maven:com.google.crypto.tink:tink:1.24.1\":\"$OLD_PUBLISH\"}"

setup_repo
cat >"$workdir/repo/pom.xml" <<'EOF'
<project>
  <dependencies>
    <dependency>
      <groupId>org.bouncycastle</groupId>
      <artifactId>bcprov-jdk18on</artifactId>
      <version>1.82</version>
    </dependency>
  </dependencies>
</project>
EOF
commit_all base
cat >"$workdir/repo/pom.xml" <<'EOF'
<project>
  <dependencies>
    <dependency>
      <groupId>org.bouncycastle</groupId>
      <artifactId>bcprov-jdk18on</artifactId>
      <version>1.83</version>
    </dependency>
  </dependencies>
</project>
EOF
commit_all bc
check false "Bouncy Castle patch via separate version is held" "" "agent" "$DEFAULT_RUNS" \
  "{\"maven:org.bouncycastle:bcprov-jdk18on:1.83\":\"$OLD_PUBLISH\"}"

setup_repo
mkdir -p "$workdir/repo/ezkey-core"
cat >"$workdir/repo/ezkey-core/pom.xml" <<'EOF'
<project>
  <dependencies>
    <dependency>
      <groupId>org.springframework.security</groupId>
      <artifactId>spring-security-core</artifactId>
      <version>6.5.0</version>
    </dependency>
  </dependencies>
</project>
EOF
commit_all base
cat >"$workdir/repo/ezkey-core/pom.xml" <<'EOF'
<project>
  <dependencies>
    <dependency>
      <groupId>org.springframework.security</groupId>
      <artifactId>spring-security-core</artifactId>
      <version>6.5.1</version>
    </dependency>
  </dependencies>
</project>
EOF
commit_all sec
check false "Spring Security patch is held" "" "agent" "$DEFAULT_RUNS" \
  "{\"maven:org.springframework.security:spring-security-core:6.5.1\":\"$OLD_PUBLISH\"}"

setup_repo
mkdir -p "$workdir/repo/ezkey-core"
cat >"$workdir/repo/ezkey-core/pom.xml" <<'EOF'
<project>
  <dependencies>
    <dependency>
      <groupId>org.postgresql</groupId>
      <artifactId>postgresql</artifactId>
      <version>42.7.4</version>
    </dependency>
  </dependencies>
</project>
EOF
commit_all base
cat >"$workdir/repo/ezkey-core/pom.xml" <<'EOF'
<project>
  <dependencies>
    <dependency>
      <groupId>org.postgresql</groupId>
      <artifactId>postgresql</artifactId>
      <version>42.7.5</version>
    </dependency>
  </dependencies>
</project>
EOF
commit_all pg
check false "PostgreSQL JDBC patch is held" "" "agent" "$DEFAULT_RUNS" \
  "{\"maven:org.postgresql:postgresql:42.7.5\":\"$OLD_PUBLISH\"}"

setup_repo
mkdir -p "$workdir/repo/bruno"
printf '%s\n' '{' '  "devDependencies": {' '    "@usebruno/cli": "1.0.0"' '  }' '}' >"$workdir/repo/bruno/package.json"
commit_all base
printf '%s\n' '{' '  "devDependencies": {' '    "@usebruno/cli": "1.0.1"' '  }' '}' >"$workdir/repo/bruno/package.json"
commit_all bruno
check false "Bruno patch, no CI job"

setup_repo
mkdir -p "$workdir/repo/docker"
printf '%s\n' 'FROM node:24-alpine' >"$workdir/repo/docker/Dockerfile"
commit_all base
printf '%s\n' 'FROM node:24.1-alpine' >"$workdir/repo/docker/Dockerfile"
commit_all docker
check false "Docker path is held"

setup_repo
mkdir -p "$workdir/repo/ezkey_mobile/android"
printf '%s\n' 'junit = "4.13.2"' >"$workdir/repo/ezkey_mobile/android/build.gradle"
commit_all base
printf '%s\n' 'junit = "4.13.3"' >"$workdir/repo/ezkey_mobile/android/build.gradle"
commit_all gradle
check false "Android Gradle is held"

setup_repo
mkdir -p "$workdir/repo/.github/workflows"
printf '%s\n' 'name: ci' >"$workdir/repo/.github/workflows/ci.yml"
commit_all base
printf '%s\n' 'name: ci2' >"$workdir/repo/.github/workflows/ci.yml"
commit_all workflow
check false "workflow file is held"

setup_repo
mkdir -p "$workdir/repo/.github"
printf '%s\n' 'version: 2' >"$workdir/repo/.github/dependabot.yml"
commit_all base
printf '%s\n' 'version: 2.0' >"$workdir/repo/.github/dependabot.yml"
commit_all dep
check false "dependabot.yml is held"

setup_repo
printf '%s\n' '<java.version>25</java.version>' >"$workdir/repo/pom.xml"
commit_all base
printf '%s\n' '<java.version>26</java.version>' >"$workdir/repo/pom.xml"
commit_all jdk
check false "JDK bump is held"

setup_repo
mkdir -p "$workdir/repo/didactic"
printf '%s\n' 'requests==2.32.0' >"$workdir/repo/didactic/requirements.txt"
commit_all base
printf '%s\n' 'requests==2.32.1' >"$workdir/repo/didactic/requirements.txt"
commit_all didactic
check false "didactic requirements are held" "" "agent" "$DEFAULT_RUNS" \
  "{\"pip:requests:2.32.1\":\"$OLD_PUBLISH\"}"

setup_repo
mkdir -p "$workdir/repo/scripts"
printf '%s\n' 'PyYAML==6.0.2' >"$workdir/repo/scripts/requirements-endoflife.txt"
commit_all base
printf '%s\n' 'PyYAML==6.0.3' >"$workdir/repo/scripts/requirements-endoflife.txt"
commit_all scriptsreq
check false "scripts requirements are held" "" "agent" "$DEFAULT_RUNS" \
  "{\"pip:PyYAML:6.0.3\":\"$OLD_PUBLISH\"}"

setup_repo
mkdir -p "$workdir/repo/ezkey_mobile"
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.3"' '  }' '}' >"$workdir/repo/ezkey_mobile/package.json"
printf '%s\n' 'license snapshot' >"$workdir/repo/ezkey_mobile/thirdPartyLicenses.json"
commit_all base
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.4"' '  }' '}' >"$workdir/repo/ezkey_mobile/package.json"
printf '%s\n' 'license snapshot rewritten' >"$workdir/repo/ezkey_mobile/thirdPartyLicenses.json"
commit_all license
check false "patch plus mobile license rewrite is held" "" "agent" "$DEFAULT_RUNS" "$I18_TIMES"

setup_repo
mkdir -p "$workdir/repo/ezkey-admin-ui"
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.3"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
npm_lock 27.2.3 >"$workdir/repo/ezkey-admin-ui/package-lock.json"
commit_all base
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.4"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
npm_lock 27.2.4 >"$workdir/repo/ezkey-admin-ui/package-lock.json"
commit_all patch
check false "Dependabot author is not this lane" "" "dependabot[bot]" "$DEFAULT_RUNS" "$I18_TIMES"

setup_repo
mkdir -p "$workdir/repo/ezkey-admin-ui"
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.3"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
npm_lock 27.2.3 >"$workdir/repo/ezkey-admin-ui/package-lock.json"
printf '%s\n' 'console.log(1)' >"$workdir/repo/ezkey-admin-ui/app.js"
commit_all base
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.4"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
npm_lock 27.2.4 >"$workdir/repo/ezkey-admin-ui/package-lock.json"
printf '%s\n' 'console.log(2)' >"$workdir/repo/ezkey-admin-ui/app.js"
commit_all mixed
check false "source change next to a patch is held" "" "agent" "$DEFAULT_RUNS" "$I18_TIMES"

setup_repo
mkdir -p "$workdir/repo/docker"
printf '%s\n' 'FROM alpine:3.25@sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa' >"$workdir/repo/docker/Dockerfile"
commit_all base
printf '%s\n' 'FROM alpine:3.25@sha256:bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb' >"$workdir/repo/docker/Dockerfile"
commit_all digest
check false "digest-only image refresh"

setup_repo
mkdir -p "$workdir/repo/ezkey-admin-ui"
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.3"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
npm_lock 27.2.3 >"$workdir/repo/ezkey-admin-ui/package-lock.json"
commit_all base
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.4"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
npm_lock 27.2.4 >"$workdir/repo/ezkey-admin-ui/package-lock.json"
commit_all skippedjob
check false "skipped admin-ui job is not success" "" "agent" \
  "admin-ui=skipped,version-alignment=success" "$I18_TIMES"

# --- fail-closed shapes ---
setup_repo
mkdir -p "$workdir/repo/docs"
printf '%s\n' 'Hello.' >"$workdir/repo/docs/note.md"
commit_all base
git -C "$workdir/repo" commit -q --allow-empty -m empty
check false "empty diff"

setup_repo
mkdir -p "$workdir/repo/docs"
printf '%s\n' 'Hello.' >"$workdir/repo/docs/note.md"
commit_all base
printf '%s\n' 'Hallo.' >"$workdir/repo/docs/note.md"
commit_all head
got="$(
  cd "$workdir/repo"
  BASE=missing-base HEAD=HEAD AUTHOR=agent CHECK_RUNS="$DEFAULT_RUNS" bash "$LANE" | sed -n 's/^eligible=//p'
)"
if [[ "$got" == "false" ]]; then echo "ok: missing base is held"; else echo "FAIL: missing base is held (got '$got')" >&2; fails=$((fails + 1)); fi
got="$(
  cd "$workdir/repo"
  BASE=main~1 HEAD=missing-head AUTHOR=agent CHECK_RUNS="$DEFAULT_RUNS" bash "$LANE" | sed -n 's/^eligible=//p'
)"
if [[ "$got" == "false" ]]; then echo "ok: missing head is held"; else echo "FAIL: missing head is held (got '$got')" >&2; fails=$((fails + 1)); fi

setup_repo
printf '%s\n' 'echo 1' >"$workdir/repo/unknown.sh"
commit_all base
printf '%s\n' 'echo 2' >"$workdir/repo/unknown.sh"
commit_all unknown
check false "unknown path is held"

setup_repo
mkdir -p "$workdir/repo/docs"
printf '%s\n' 'Hello.' >"$workdir/repo/docs/note.md"
commit_all base
rm "$workdir/repo/docs/note.md"
commit_all deleted
check false "deletion is held"

setup_repo
mkdir -p "$workdir/repo/docs"
printf '%s\n' 'Hello.' >"$workdir/repo/docs/note.md"
commit_all base
git -C "$workdir/repo" mv docs/note.md docs/renamed.md
commit_all renamed
check false "rename is held"

setup_repo
mkdir -p "$workdir/repo/docs"
printf '%s\n' 'Hello.' >"$workdir/repo/docs/note.md"
commit_all base
rm "$workdir/repo/docs/note.md"
ln -s /tmp/elsewhere "$workdir/repo/docs/note.md"
commit_all symlink
check false "symlink is held"

setup_repo
mkdir -p "$workdir/repo/docs"
printf 'Hello.\n' >"$workdir/repo/docs/note.md"
commit_all base
printf 'Hello.\0binary' >"$workdir/repo/docs/note.md"
commit_all binary
check false "binary change is held"

setup_repo
mkdir -p "$workdir/repo/docs"
printf '%s\n' 'The recieve path is documented.' >"$workdir/repo/docs/note.md"
printf '%s\n' 'console.log(1)' >"$workdir/repo/app.js"
commit_all base
printf '%s\n' 'The receive path is documented.' >"$workdir/repo/docs/note.md"
printf '%s\n' 'console.log(2)' >"$workdir/repo/app.js"
commit_all mixeddoc
check false "doc plus code is held"

setup_repo
mkdir -p "$workdir/repo/docs"
printf '%s\n' 'Hello.' >"$workdir/repo/docs/note.md"
commit_all base
git -C "$workdir/repo" update-index --add --cacheinfo 160000,aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa,vendor/lib
git -C "$workdir/repo" commit -q -m gitlink
check false "gitlink is held"

# Replay real commits from this repository when the objects exist.
if git -C "$REAL_ROOT" cat-file -e 06576e83b^{commit} 2>/dev/null; then
  got="$(
    cd "$REAL_ROOT"
    BASE=06576e83b^ HEAD=06576e83b AUTHOR=agent \
      CHECK_RUNS="$DEFAULT_RUNS" NOW="$DEFAULT_NOW" \
      PUBLISH_TIMES="{\"npm:i18next:27.2.16\":\"$OLD_PUBLISH\"}" \
      bash "$LANE" | sed -n 's/^eligible=//p'
  )"
  if [[ "$got" == "true" ]]; then
    echo "ok: replay 06576e83b npm patch with lockfile"
  else
    reason="$(
      cd "$REAL_ROOT"
      BASE=06576e83b^ HEAD=06576e83b AUTHOR=agent \
        CHECK_RUNS="$DEFAULT_RUNS" NOW="$DEFAULT_NOW" \
        PUBLISH_TIMES="{\"npm:i18next:27.2.16\":\"$OLD_PUBLISH\"}" \
        bash "$LANE" | sed -n 's/^reason=//p'
    )"
    echo "FAIL: replay 06576e83b npm patch with lockfile (got '$got' reason '$reason')" >&2
    fails=$((fails + 1))
  fi
fi

if git -C "$REAL_ROOT" cat-file -e cef93b6e3^{commit} 2>/dev/null; then
  reason="$(
    cd "$REAL_ROOT"
    BASE=cef93b6e3^ HEAD=cef93b6e3 AUTHOR=agent \
      CHECK_RUNS="$DEFAULT_RUNS" NOW="$DEFAULT_NOW" \
      PUBLISH_TIMES="{\"npm:typescript-eslint:8.77.0\":\"$OLD_PUBLISH\"}" \
      bash "$LANE" | sed -n 's/^reason=//p'
  )"
  if [[ "$reason" != *"cryptography"* && "$reason" != *"security-sensitive"* && "$reason" != *"jwt"* ]]; then
    echo "ok: cef93b6e3 is not held by a jwt substring in a hash"
  else
    echo "FAIL: cef93b6e3 held for jwt/crypto reason '$reason'" >&2
    fails=$((fails + 1))
  fi
fi

[[ $fails -eq 0 ]] || { echo "$fails test(s) failed" >&2; exit 1; }
echo "All agent merge-lane tests passed."
