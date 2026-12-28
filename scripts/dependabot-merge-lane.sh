#!/usr/bin/env bash
# Decide whether a Dependabot PR takes the fast lane (auto-merge once ci-gate is green) or waits
# for Marc. This script is the policy; product-docs/global/hygiene/dependabot/README.md
# § Merge lanes explains it. Tests: scripts/dependabot-merge-lane.test.sh
#
# Input (environment, from dependabot/fetch-metadata):
#   UPDATE_TYPE  version-update:semver-patch|minor|major, usually empty for a digest-only refresh
#   DEP_TYPE     direct:production|direct:development|indirect (production wins in a group)
#   ECOSYSTEM    npm_and_yarn, maven, pip, github_actions, docker, docker_compose, gradle...
#   DIRECTORY    manifest directory
#   DEPS         comma-separated dependency names
#   PREV_VERSIONS, NEW_VERSIONS
#                comma-separated versions, one per dependency, in the same order
#   LABELS       comma-separated PR labels
# Output: "eligible=true|false" and "reason=..." (GITHUB_OUTPUT format). Unknown input is held.
set -euo pipefail

UPDATE_TYPE="${UPDATE_TYPE:-}"
DEP_TYPE="${DEP_TYPE:-}"
ECOSYSTEM="${ECOSYSTEM:-}"
DIRECTORY="${DIRECTORY:-}"
DEPS="${DEPS:-}"
PREV_VERSIONS="${PREV_VERSIONS:-}"
NEW_VERSIONS="${NEW_VERSIONS:-}"
LABELS="${LABELS:-}"

decide() {
  echo "eligible=$1"
  echo "reason=$2"
  exit 0
}
deps_match() { grep -Eiq "$1" <<<"$DEPS"; }
# Shipped Admin UI libraries whose visible effect the walks prove (job admin-ui-walks): breaking any of
# them on purpose turns a walk red. Keep in step with the admin-ui-walked-minor group of dependabot.yml.
WALKED_ADMIN_UI='@hookform/resolvers @tanstack/react-query clsx i18next i18next-browser-languagedetector lucide-react react-hook-form react-i18next tailwind-merge'
# True when every dependency of the PR is in the list above.
all_walked() {
  local dep
  local -a deps
  IFS=', ' read -ra deps <<<"$DEPS"
  for dep in "${deps[@]}"; do
    [[ " $WALKED_ADMIN_UI " == *" $dep "* ]] || return 1
  done
}
# True when every dependency moves from one version to a different one.
versions_move() {
  local -a prev new
  local i
  IFS=, read -ra prev <<<"$PREV_VERSIONS"
  IFS=, read -ra new <<<"$NEW_VERSIONS"
  ((${#new[@]} > 0)) || return 1
  for i in "${!new[@]}"; do
    [[ -n "${new[i]}" && -n "${prev[i]:-}" && "${prev[i]}" != "${new[i]}" ]] || return 1
  done
}

[[ -n "$DEPS" ]] || decide false "no dependency metadata"

# Held whatever the version digit.
if grep -Eiq '(^|,)(deferred:|hitl)' <<<"$LABELS"; then
  decide false "held by label"
fi
if deps_match 'tink|bouncycastle|bcprov|bcpkix|bcutil|conscrypt|crypto|sha256|sha2|sodium|@noble/|jose|jsonwebtoken|jwt|keychain|biometric'; then
  decide false "cryptography or authentication library: security review"
fi
if [[ "$DIRECTORY" == "/bruno" ]]; then
  decide false "no CI job covers /bruno: a green ci-gate proves nothing"
fi

# An image can change digest under the same tag. Dependabot may call that a patch (#1994), but a tag
# such as 24-alpine can hide a minor: only a visible version change counts.
if [[ "$ECOSYSTEM" == docker* ]] && ! versions_move; then
  decide false "image digest refresh: no version change to judge"
fi

case "$UPDATE_TYPE" in
  version-update:semver-patch)
    decide true "patch"
    ;;
  version-update:semver-minor) ;;
  *)
    decide false "update type '${UPDATE_TYPE:-none}'"
    ;;
esac

# Minor: only what the PR's own CI exercises.
if deps_match 'openapi-generator'; then
  decide false "minor of a code generator: read the generated diff"
fi
# Mobile commits its generated client and CI regenerates it (yarn api:drift): green = no change.
if deps_match 'orval' && [[ "$DIRECTORY" != "/ezkey_mobile" ]]; then
  decide false "minor of a code generator: read the generated diff"
fi
# React Native tooling moves with the runtime, even when Dependabot proposes it alone.
if [[ "$DIRECTORY" == "/ezkey_mobile" ]] &&
  deps_match '(^|[ ,])(react|react-native|react-test-renderer|@types/react(-test-renderer)?|@react-native(-community)?/[^ ,]+)([ ,]|$)'; then
  decide false "minor of the React Native core group: moves as a whole"
fi
case "$ECOSYSTEM" in
  npm_and_yarn | pip)
    [[ "$DEP_TYPE" == "direct:development" ]] && decide true "minor, development tooling"
    if [[ "$DIRECTORY" == "/ezkey-admin-ui" ]] && all_walked; then
      decide true "minor of an Admin UI library covered by the admin-ui-walks job"
    fi
    decide false "minor of a shipped library: visible or functional effect"
    ;;
  maven)
    if deps_match 'org\.springframework|hibernate|flyway|postgresql'; then
      decide false "minor of a backend framework: posture review"
    fi
    # CI compares only the Admin API spec with the code, not the Auth and Integration ones.
    if deps_match 'springdoc'; then
      decide false "minor of the OpenAPI generator library: refresh the specs"
    fi
    decide true "minor, backend library covered by the backend and ha-smoke jobs"
    ;;
esac
decide false "minor in ecosystem '${ECOSYSTEM:-unknown}'"
