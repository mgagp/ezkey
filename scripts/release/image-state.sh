#!/usr/bin/env bash
# Tell whether a release image tag may be pushed (#1853). A version tag is never overwritten.
#
# Usage: ./scripts/release/image-state.sh <image:tag> <revision>
#   <revision>  the tag commit SHA the image must carry in org.opencontainers.image.revision
#
# Prints, and exits 0:
#   absent             the registry says the tag does not exist: build and push it
#   same <sha256:...>  the tag exists and was built from <revision>: reuse it (a re-run of a
#                      partly failed job), do not push again
# Exits 1 on anything else: the tag exists with another revision, or the registry answered
# with an error other than "not found" (an outage must not read as "absent").
set -euo pipefail

if [[ $# -ne 2 ]]; then
  echo "usage: $0 <image:tag> <revision>" >&2
  exit 2
fi
ref="$1"
revision="$2"

if ! err="$(docker buildx imagetools inspect "$ref" --raw 2>&1 >/dev/null)"; then
  if grep -qi "not found" <<<"$err"; then
    echo absent
    exit 0
  fi
  echo "error: cannot tell whether ${ref} exists: ${err}" >&2
  exit 1
fi

found="$(docker buildx imagetools inspect "$ref" --format '{{json .Image}}' \
  | jq -r '.config.Labels["org.opencontainers.image.revision"] // ""')"
if [[ "$found" != "$revision" ]]; then
  echo "error: ${ref} exists and carries revision '${found}', not ${revision}; it is never overwritten" >&2
  exit 1
fi
digest="$(docker buildx imagetools inspect "$ref" --format '{{.Manifest.Digest}}')"
echo "same ${digest}"
