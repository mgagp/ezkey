#!/usr/bin/env bash
# The Admin UI browser-test image ships the browsers of one Playwright release; it must be
# the release that package-lock.json resolves. Dependabot bumps the two separately, the npm
# package usually first, so this gate is red on that PR until the image follows.
# The fix is one command: ./scripts/sync-playwright-image.sh (tag and digest together).
# This compares the tag only (no registry call in CI); the digest is proven by the browser
# check in the Dockerfile itself.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=lib/playwright-image.sh
source "${ROOT}/scripts/lib/playwright-image.sh"

# The overrides exist for scripts/sync-playwright-image.test.sh; nothing else sets them.
DOCKERFILE="${EZKEY_PLAYWRIGHT_DOCKERFILE:-${ROOT}/ezkey-admin-ui/docker/ui-browser-tests.Dockerfile}"
LOCK="${EZKEY_PLAYWRIGHT_LOCK:-${ROOT}/ezkey-admin-ui/package-lock.json}"

image="$(ezkey_playwright_image_version "${DOCKERFILE}")"
locked="$(ezkey_playwright_locked_version "${LOCK}")"

if [[ -z "${image}" || -z "${locked}" ]]; then
  echo "::error::Could not read both versions: Playwright image '${image}' (FROM line of ${DOCKERFILE##*/}) and locked @playwright/test '${locked}' (${LOCK##*/}). The parsers live in scripts/lib/playwright-image.sh." >&2
  exit 1
fi

if [[ "${image}" != "${locked}" ]]; then
  echo "::error::Playwright image '${image}' and locked @playwright/test '${locked}' differ. The lockfile leads: run ./scripts/sync-playwright-image.sh and commit the Dockerfile (tag and digest change together)." >&2
  exit 1
fi
echo "OK: Playwright image matches @playwright/test ${locked}"
