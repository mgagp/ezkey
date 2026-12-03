#!/usr/bin/env bash
# The Admin UI browser-test image ships the browsers of one Playwright release; it must be
# the release that package-lock.json resolves. Dependabot bumps the two separately.
# This compares the tag only (no registry call in CI); the digest is proven by the browser
# check in the Dockerfile itself.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DOCKERFILE="${ROOT}/ezkey-admin-ui/docker/ui-browser-tests.Dockerfile"
LOCK="${ROOT}/ezkey-admin-ui/package-lock.json"

image="$(sed -n 's|^FROM mcr\.microsoft\.com/playwright:v\([0-9][0-9.]*\)-.*|\1|p' "${DOCKERFILE}")"
locked="$(awk '/"node_modules\/@playwright\/test": \{/ { found = 1; next }
  found && /"version":/ { gsub(/[",\r]/, ""); print $2; exit }' "${LOCK}")"

if [[ -z "${image}" || -z "${locked}" || "${image}" != "${locked}" ]]; then
  echo "::error::Playwright image '${image}' and locked @playwright/test '${locked}' differ. Move both in the same PR, and the image digest with its tag." >&2
  exit 1
fi
echo "OK: Playwright image matches @playwright/test ${locked}"
