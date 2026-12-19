#!/usr/bin/env bash
# Print the GitHub Release notes for one version (#1211 step 4).
#
# Usage: ./scripts/release/release-notes.sh <version> [changelog]
#   <version>    X.Y.Z or X.Y.Z-alpha.N (no leading v)
#   [changelog]  defaults to CHANGELOG.md at the repository root
#
# The notes are a fixed posture preamble followed by the CHANGELOG section `## [<version>]`.
# Fails closed when the section is missing, when it has no `### Security fixes` heading, or when
# that heading has no entry: every release states its security fixes, or says "None" (OpenSSF
# release_notes_vulns).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
version="${1:-}"
changelog="${2:-${ROOT}/CHANGELOG.md}"

if [[ -z "${version}" ]]; then
  echo "usage: $0 <version> [changelog]" >&2
  exit 2
fi
if [[ ! -f "${changelog}" ]]; then
  echo "error: ${changelog} not found" >&2
  exit 1
fi

# CRLF and trailing blanks are ignored (a CHANGELOG saved on Windows must not fail the release).
section="$(awk -v want="## [${version}]" '
  { sub(/[ \t\r]+$/, "") }
  index($0, "## [") == 1 {
    if (found) exit
    if (index($0, want) == 1) { found = 1; next }
  }
  found { print }
' "${changelog}")"

if [[ -z "${section//[[:space:]]/}" ]]; then
  echo "error: no '## [${version}]' section in ${changelog} (rename [Unreleased] in the release-prep PR)" >&2
  exit 1
fi

security="$(printf '%s\n' "${section}" | awk '
  /^### / { inside = ($0 == "### Security fixes"); seen = seen || inside; next }
  inside && NF { print }
  END { if (!seen) exit 3 }
')" || {
  echo "error: section [${version}] has no '### Security fixes' heading" >&2
  exit 1
}
if [[ -z "${security}" ]]; then
  echo "error: '### Security fixes' in [${version}] is empty; list the fixes or write 'None'" >&2
  exit 1
fi

cat <<PREAMBLE
**Public alpha.** Ezkey is a laboratory project: \`0.x\` makes no stability promise, there is no SLA, and this is not a production release.

**Container images.** The Admin UI and the four services are also published as images on GHCR, built from these same JARs (no demo image). To try them, follow [Evaluate with the published images](https://github.com/mgagp/ezkey/blob/v${version}/docs/EVALUATION_WITH_IMAGES.md).

**Assets.** Four Spring Boot JARs built by CI from tag \`v${version}\`: database migration, Admin API, Auth API and Integration API, with one CycloneDX SBOM each (\`*.cdx.json\`), plus \`SHA256SUMS\`. Every file carries a GitHub build provenance attestation (bundle: \`ezkey-${version}.sigstore.json\`): check the checksums and the attestation as in [Run the release JARs § 0](https://github.com/mgagp/ezkey/blob/v${version}/docs/RUN_RELEASE_JARS.md#0-verify-the-download). They need Java 25 and PostgreSQL. To run them on an empty database, follow [Run the release JARs](https://github.com/mgagp/ezkey/blob/v${version}/docs/RUN_RELEASE_JARS.md). The Android and iOS apps for this version ship through the store test tracks, not as assets here.

PREAMBLE
printf '%s\n' "${section}"
