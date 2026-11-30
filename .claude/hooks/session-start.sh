#!/bin/bash
# Claude Code cloud sessions only: per-session runtime for the Ezkey stack.
#
# Does nothing outside a Claude Code cloud container (CLAUDE_CODE_REMOTE != true): local Claude Code
# on the Mac or Rootbeer, Cursor (local or Cursor Cloud, which has its own .cursor/setup/), and every
# other tool are unaffected.
#
# In a cloud container it:
#   1. installs JDK 25 if the environment's setup script did not (fallback only);
#   2. starts dockerd (the container has no init system; without it the Testcontainers unit tests
#      are silently skipped and the clean-start stack cannot run), pulling Docker Hub images
#      through mirror.gcr.io;
#   3. exports JAVA_HOME (JDK 25), PATH and EZKEY_BUILD_CA_PEM for the session.
#
# Image builds go straight out through the container's TLS-intercepting egress gateway and trust its
# CA through EZKEY_BUILD_CA_PEM (the host's locally added CAs, handed to builds as a BuildKit secret).
# They no longer use the session HTTPS proxy: on 2026-11-29 about half of its connections to Maven
# Central answered 404 for every request, while the direct path answered 200 every time (#1569).
# docker/README.md § Building behind a TLS-intercepting egress.
#
# Idempotent and quick when everything already runs. A container restart mid-session kills dockerd,
# and no SessionStart fires then: rerun this script by hand (`bash .claude/hooks/session-start.sh`)
# and use the exports it prints.
# Canon: docs/CLAUDE_CODE_CLOUD.md.
set -euo pipefail

if [ "${CLAUDE_CODE_REMOTE:-}" != "true" ]; then
  exit 0
fi

log() { echo "[ezkey cloud] $*" >&2; }
SUDO=""
[ "$(id -u)" -ne 0 ] && SUDO="sudo"

jdk=/usr/lib/jvm/java-25-openjdk-amd64
missing=()
[ -x "$jdk/bin/java" ] || missing+=(openjdk-25-jdk-headless)
if [ "${#missing[@]}" -gt 0 ]; then
  log "installing ${missing[*]} (prefer the cloud environment setup script for this)"
  $SUDO env DEBIAN_FRONTEND=noninteractive apt-get update -qq >/dev/null
  $SUDO env DEBIAN_FRONTEND=noninteractive apt-get install -y -qq "${missing[@]}" >/dev/null
fi

if command -v dockerd >/dev/null && ! docker info >/dev/null 2>&1; then
  # Docker Hub answers 429 to anonymous pulls from the shared egress (seen on #1457 and #1569): pull
  # through Google's Docker Hub mirror, which falls back to Docker Hub for what it lacks. Only when
  # no daemon configuration exists yet.
  if [ ! -e /etc/docker/daemon.json ]; then
    $SUDO mkdir -p /etc/docker
    echo '{"registry-mirrors":["https://mirror.gcr.io"]}' | $SUDO tee /etc/docker/daemon.json >/dev/null
  fi
  log "starting dockerd"
  $SUDO setsid nohup dockerd >/tmp/dockerd.log 2>&1 < /dev/null &
  for _ in $(seq 1 60); do docker info >/dev/null 2>&1 && break; sleep 1; done
  docker info >/dev/null 2>&1 || log "dockerd did not start; see /tmp/dockerd.log"
fi

# An older hook exported EZKEY_BUILD_HTTPS_PROXY (a relay it no longer starts): clear it (#1569).
exports=("unset EZKEY_BUILD_HTTPS_PROXY" "export JAVA_HOME=$jdk")
if [ -x /opt/node24/bin/node ]; then
  exports+=("export PATH=/opt/node24/bin:$jdk/bin:\$PATH")
else
  exports+=("export PATH=$jdk/bin:\$PATH")
fi
# Locally added CAs (the egress gateway and agent-proxy CAs in this container). Single quotes: the
# command substitution runs when the export line is sourced, which keeps the PEM out of this file.
if ls /usr/local/share/ca-certificates/*.crt >/dev/null 2>&1; then
  # awk 1: a newline after each file, so two PEM blocks never share a line.
  exports+=('export EZKEY_BUILD_CA_PEM="$(awk 1 /usr/local/share/ca-certificates/*.crt)"')
fi

if [ -n "${CLAUDE_ENV_FILE:-}" ]; then
  printf '%s\n' "${exports[@]}" >> "$CLAUDE_ENV_FILE"
else
  printf '%s\n' "${exports[@]}"
fi
