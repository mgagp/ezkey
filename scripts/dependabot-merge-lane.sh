#!/usr/bin/env bash
# Decide whether a Dependabot PR takes the fast lane (auto-merge once ci-gate is green) or waits
# for Marc. This script is the policy; product-docs/global/hygiene/dependabot/README.md
# § Merge lanes explains it. Tests: scripts/dependabot-merge-lane.test.sh
#
# Input (environment, from dependabot/fetch-metadata):
#   UPDATE_TYPE  version-update:semver-patch|minor|major, empty for a digest-only refresh
#   DEP_TYPE     direct:production|direct:development|indirect (production wins in a group)
#   ECOSYSTEM    npm_and_yarn, maven, pip, github_actions, docker, docker_compose, gradle...
#   DIRECTORY    manifest directory
#   DEPS         comma-separated dependency names
#   LABELS       comma-separated PR labels
# Output: "eligible=true|false" and "reason=..." (GITHUB_OUTPUT format). Unknown input is held.
set -euo pipefail

UPDATE_TYPE="${UPDATE_TYPE:-}"
DEP_TYPE="${DEP_TYPE:-}"
ECOSYSTEM="${ECOSYSTEM:-}"
DIRECTORY="${DIRECTORY:-}"
DEPS="${DEPS:-}"
LABELS="${LABELS:-}"

decide() {
  echo "eligible=$1"
  echo "reason=$2"
  exit 0
}
deps_match() { grep -Eiq "$1" <<<"$DEPS"; }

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

case "$UPDATE_TYPE" in
  version-update:semver-patch)
    decide true "patch"
    ;;
  version-update:semver-minor) ;;
  *)
    decide false "update type '${UPDATE_TYPE:-none}'"
    ;;
esac

# Minor: only what the PR's own CI exercises and nobody sees on a screen.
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
