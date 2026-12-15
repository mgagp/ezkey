#!/usr/bin/env bash
# Move the Admin UI browser-test image to the @playwright/test release the lockfile resolves.
#
# Why: Dependabot opens the npm bump and the Docker image bump as separate PRs, npm usually
# first (daily vs weekly), so scripts/check-playwright-image.sh is red on the npm PR until the
# image follows. This is that follow-up. It rewrites the tag and the digest of the one FROM line
# together and touches nothing else; the lockfile leads, the image follows.
#
# Usage, on the PR branch, from any directory:
#   ./scripts/sync-playwright-image.sh
#   git diff                      # review: one FROM line
#   git commit -am "chore(deps-dev): move the browser-test image to the locked Playwright"
#
# Needs the network: it reads the digest of the multi-arch index from the MCR registry API with
# curl (no Docker daemon). It is a local and agent tool, not a CI step; the gate stays offline.
# Already in sync: it prints so and exits 0 without a network call. It never refreshes the digest
# of a tag that already matches: that stays with Dependabot, where the change is reviewed.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=lib/playwright-image.sh
source "${ROOT}/scripts/lib/playwright-image.sh"

# The file overrides exist for scripts/sync-playwright-image.test.sh; nothing else sets them.
DOCKERFILE="${EZKEY_PLAYWRIGHT_DOCKERFILE:-${ROOT}/ezkey-admin-ui/docker/ui-browser-tests.Dockerfile}"
LOCK="${EZKEY_PLAYWRIGHT_LOCK:-${ROOT}/ezkey-admin-ui/package-lock.json}"
# Fixed on purpose, no override: the digest pin is only as trustworthy as where the digest comes
# from. The tests stand in for the registry with a fake curl on PATH instead.
REGISTRY_URL="https://mcr.microsoft.com/v2/playwright/manifests"

die() {
  echo "sync-playwright-image: $1" >&2
  exit 1
}

[[ -f "${DOCKERFILE}" ]] || die "Dockerfile not found: ${DOCKERFILE}"
[[ -f "${LOCK}" ]] || die "lockfile not found: ${LOCK}"

# Exactly one Playwright FROM line: with several (a multi-stage file) it is unclear which to move.
from_lines="$(grep -c '^FROM mcr\.microsoft\.com/playwright:v' "${DOCKERFILE}" || true)"
[[ "${from_lines}" == "1" ]] || die "expected exactly one 'FROM mcr.microsoft.com/playwright:v...' line in ${DOCKERFILE##*/}, found ${from_lines}"

locked="$(ezkey_playwright_locked_version "${LOCK}")"
image="$(ezkey_playwright_image_version "${DOCKERFILE}")"
suffix="$(ezkey_playwright_image_suffix "${DOCKERFILE}")"

# These values go into a URL and a rewritten line: accept only plain version and tag characters.
[[ "${locked}" =~ ^[0-9]+(\.[0-9]+)*$ ]] || die "cannot read a plain @playwright/test version from ${LOCK##*/} (got '${locked}')"
[[ "${image}" =~ ^[0-9]+(\.[0-9]+)*$ ]] || die "cannot read the image version from the FROM line (got '${image}')"
[[ "${suffix}" =~ ^[A-Za-z0-9._-]+$ ]] || die "cannot read the image distro suffix from the FROM line (got '${suffix}')"

if [[ "${image}" == "${locked}" ]]; then
  echo "OK: the image already matches @playwright/test ${locked}; nothing to do."
  exit 0
fi

tag="v${locked}-${suffix}"
echo "Lockfile resolves @playwright/test ${locked}; the image is on ${image}. Looking up ${tag}..."

# HEAD the manifest. Both index and single-manifest types are accepted in the request so that a
# single-arch tag is reported as such below instead of as a bare 404.
headers="$(curl -sS -I --max-time 30 \
  -H 'Accept: application/vnd.oci.image.index.v1+json, application/vnd.docker.distribution.manifest.list.v2+json, application/vnd.oci.image.manifest.v1+json, application/vnd.docker.distribution.manifest.v2+json' \
  "${REGISTRY_URL}/${tag}" | tr -d '\r')" || die "could not reach the registry (${REGISTRY_URL})"

status="$(printf '%s\n' "${headers}" | awk 'NR == 1 { print $2 }')"
content_type="$(printf '%s\n' "${headers}" | awk 'tolower($1) == "content-type:" { print $2 }')"
digest="$(printf '%s\n' "${headers}" | awk 'tolower($1) == "docker-content-digest:" { print $2 }')"

if [[ "${status}" == "404" ]]; then
  die "the registry has no ${tag} yet (the npm release can land before the image). Retry later; the Dockerfile is unchanged."
fi
[[ "${status}" == "200" ]] || die "the registry answered '${status}' for ${tag}; the Dockerfile is unchanged."
# The Dockerfile pins the multi-arch index (amd64 and arm64 runners); a single manifest would break one.
case "${content_type}" in
  application/vnd.oci.image.index.v1+json | application/vnd.docker.distribution.manifest.list.v2+json) ;;
  *) die "${tag} is not a multi-arch index (content-type '${content_type}'); the Dockerfile is unchanged." ;;
esac
[[ "${digest}" =~ ^sha256:[0-9a-f]{64}$ ]] || die "the registry returned no valid sha256 digest for ${tag} (got '${digest}'); the Dockerfile is unchanged."

new_from="FROM mcr.microsoft.com/playwright:${tag}@${digest}"
tmp="$(mktemp)"
trap 'rm -f "${tmp}"' EXIT
awk -v new="${new_from}" '/^FROM mcr\.microsoft\.com\/playwright:v/ { print new; next } { print }' "${DOCKERFILE}" >"${tmp}"
# cat, not mv: keep the file's mode and ownership.
cat "${tmp}" >"${DOCKERFILE}"

echo "Updated ${DOCKERFILE##*/}:"
echo "  ${new_from}"
echo "Review 'git diff' (one line) and commit it on the PR branch."
