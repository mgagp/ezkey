#!/usr/bin/env bash
# Unit tests for agent-merge-lane.sh. Each case builds a throwaway git history.
set -euo pipefail
LANE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/agent-merge-lane.sh"
fails=0

workdir="$(mktemp -d)"
trap 'rm -rf "$workdir"' EXIT

setup_repo() {
  rm -rf "$workdir/repo"
  mkdir -p "$workdir/repo"
  git -C "$workdir/repo" init -q
  git -C "$workdir/repo" config user.email "lane@example.test"
  git -C "$workdir/repo" config user.name "lane"
  git -C "$workdir/repo" checkout -q -b main
}

commit_all() {
  git -C "$workdir/repo" add -A
  git -C "$workdir/repo" commit -q -m "$1"
}

# check <expected> <name> [labels] [author]
check() {
  local expected="$1" name="$2" labels="${3:-}" author="${4:-agent}"
  local got
  got="$(
    cd "$workdir/repo"
    BASE=main~1 HEAD=HEAD LABELS="$labels" AUTHOR="$author" bash "$LANE" | sed -n 's/^eligible=//p'
  )"
  if [[ "$got" == "$expected" ]]; then
    echo "ok: $name"
  else
    echo "FAIL: $name (expected $expected, got '$got')" >&2
    fails=$((fails + 1))
  fi
}

# --- light documentation ---
setup_repo
mkdir -p "$workdir/repo/docs"
printf '%s\n' '# Note' '' '| MapStruct | 1.6.3 |' >"$workdir/repo/docs/dependency-posture-admin-and-ui.md"
commit_all base
printf '%s\n' '# Note' '' '| MapStruct | 1.7.0 |' >"$workdir/repo/docs/dependency-posture-admin-and-ui.md"
commit_all bump-anchor
check true "stale version anchor (#2039 shape)"

setup_repo
mkdir -p "$workdir/repo/docs"
printf '%s\n' 'The recieve path is documented.' >"$workdir/repo/docs/note.md"
commit_all base
printf '%s\n' 'The receive path is documented.' >"$workdir/repo/docs/note.md"
commit_all typo
check true "typo in a free note"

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

# --- patch version bumps ---
setup_repo
mkdir -p "$workdir/repo/ezkey-admin-ui"
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.3"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
commit_all base
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.4"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
commit_all patch
check true "npm patch in package.json"

setup_repo
printf '%s\n' '<project>' '  <version>1.2.3</version>' '</project>' >"$workdir/repo/pom.xml"
commit_all base
printf '%s\n' '<project>' '  <version>1.2.4</version>' '</project>' >"$workdir/repo/pom.xml"
commit_all patch
check true "Maven patch in pom.xml"

setup_repo
mkdir -p "$workdir/repo/ezkey-admin-ui"
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.3"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
commit_all base
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.3.0"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
commit_all minor
check false "npm minor is held"

setup_repo
mkdir -p "$workdir/repo/ezkey-admin-ui"
printf '%s\n' '{' '  "dependencies": {' '    "jsonwebtoken": "9.0.0"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
commit_all base
printf '%s\n' '{' '  "dependencies": {' '    "jsonwebtoken": "9.0.1"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
commit_all crypto
check false "crypto patch is held"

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
mkdir -p "$workdir/repo/ezkey-admin-ui"
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.3"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
commit_all base
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.4"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
commit_all patch
check false "Dependabot author is not this lane" "" "dependabot[bot]"

setup_repo
mkdir -p "$workdir/repo/ezkey-admin-ui"
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.3"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
printf '%s\n' 'console.log(1)' >"$workdir/repo/ezkey-admin-ui/app.js"
commit_all base
printf '%s\n' '{' '  "dependencies": {' '    "i18next": "27.2.4"' '  }' '}' >"$workdir/repo/ezkey-admin-ui/package.json"
printf '%s\n' 'console.log(2)' >"$workdir/repo/ezkey-admin-ui/app.js"
commit_all mixed
check false "source change next to a patch is held"

setup_repo
mkdir -p "$workdir/repo/docker"
printf '%s\n' 'FROM alpine:3.25@sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa' >"$workdir/repo/docker/Dockerfile"
commit_all base
printf '%s\n' 'FROM alpine:3.25@sha256:bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb' >"$workdir/repo/docker/Dockerfile"
commit_all digest
check false "digest-only image refresh"

[[ $fails -eq 0 ]] || { echo "$fails test(s) failed" >&2; exit 1; }
echo "All agent merge-lane tests passed."
