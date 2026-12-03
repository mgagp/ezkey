#!/usr/bin/env bash
# Shared Docker builder for lab .hpi plugins (JDK 21 image).
# Prefers BuildKit cache mount (id=ezkey-jenkins-m2); falls back to a named volume
# when buildx is unavailable — host still needs only Docker (no local JDK).
# Never writes a root-of-repo .dockerignore. BuildKit context filtering is
# Dockerfile.plugin-build.dockerignore beside the Dockerfile (docker build has
# no --ignorefile flag).
# The Maven image is the pinned FROM in docker/Dockerfile.plugin-build. CI and
# this fallback both read that line; there is no second tag.
# EZKEY_JENKINS_M2_VOLUME applies to the docker-run paths only; BuildKit uses its
# own cache (id=ezkey-jenkins-m2).
# shellcheck shell=bash

# Prints maven:tag@sha256 from the first Maven FROM. Fails when the pin is absent.
ezkey_jenkins_pinned_maven_image() {
  local dockerfile="$1"
  local line image
  if [[ ! -f "${dockerfile}" ]]; then
    echo "Missing Dockerfile: ${dockerfile}" >&2
    return 1
  fi
  line="$(grep -E '^FROM[[:space:]]+maven:' "${dockerfile}" | head -n 1 || true)"
  image="$(printf '%s\n' "${line}" | sed -E 's/^FROM[[:space:]]+//; s/[[:space:]]+[Aa][Ss][[:space:]].*$//; s/[[:space:]]+$//')"
  if [[ ! "${image}" =~ ^maven:[^[:space:]]+@sha256:[0-9a-f]{64}$ ]]; then
    echo "Pinned Maven FROM (maven:tag@sha256) not found in ${dockerfile}" >&2
    return 1
  fi
  if [[ -n "${EZKEY_JENKINS_MAVEN_IMAGE:-}" ]]; then
    echo "Note: EZKEY_JENKINS_MAVEN_IMAGE is ignored. The image is the pinned FROM in ${dockerfile}." >&2
  fi
  printf '%s\n' "${image}"
}

ezkey_jenkins_docker_build_plugin() {
  local root="$1"
  local module="$2"
  local repo_root
  repo_root="$(cd "${root}/.." && pwd)"
  local dockerfile="${root}/docker/Dockerfile.plugin-build"
  local dockerignore="${dockerfile}.dockerignore"
  local out_dir="${root}/${module}/target"
  local image
  image="$(ezkey_jenkins_pinned_maven_image "${dockerfile}")"
  local volume="${EZKEY_JENKINS_M2_VOLUME:-ezkey-jenkins-m2}"

  if ! command -v docker >/dev/null 2>&1; then
    echo "Docker is required to build ${module} (no local JDK needed)." >&2
    exit 1
  fi

  mkdir -p "${out_dir}"
  rm -f "${out_dir}/${module}.hpi"

  # BuildKit path when buildx is present. The CLI applies ${dockerfile}.dockerignore
  # by name; do not pass --ignorefile (docker build does not have that flag).
  if _ezkey_jenkins_buildx_ok && [[ -f "${dockerignore}" ]]; then
    echo "Building ${module}.hpi from the pinned Dockerfile (BuildKit cache id=ezkey-jenkins-m2) ..."
    DOCKER_BUILDKIT=1 docker build \
      -f "${dockerfile}" \
      --build-arg "PLUGIN_MODULE=${module}" \
      --target export \
      -o "type=local,dest=${out_dir}" \
      "${repo_root}"
  else
    if [[ ! -f "${dockerignore}" ]]; then
      echo "Note: ${dockerignore} is missing; using docker run so the context is not sent unfiltered." >&2
    fi
    echo "Building ${module}.hpi with ${image} (docker run + volume ${volume}) ..."
    docker volume create "${volume}" >/dev/null
    # Same Git Bash guard as ci-plugin-test.sh: do not let MSYS rewrite /src.
    local host_src="${repo_root}"
    if command -v cygpath >/dev/null 2>&1; then
      host_src="$(cygpath -w "${repo_root}")"
    fi
    MSYS_NO_PATHCONV=1 docker run --rm \
      -v "${host_src}:/src" \
      -v "${volume}:/root/.m2" \
      -w /src \
      -e "PLUGIN_MODULE=${module}" \
      "${image}" \
      bash -lc '
        set -euo pipefail
        mvn -pl ezkey-sdk/java -am package -DskipTests -q \
          -Dlicense.skipAggregateAddThirdParty=true \
          -Dlicense.skipAddThirdParty=true \
          -Dspotless.check.skip=true \
          -Dcheckstyle.skip=true
        test -f ezkey-sdk/java/target/ezkey-sdk-0.2.0-SNAPSHOT.jar
        mvn install:install-file \
          -DgroupId=org.ezkey \
          -DartifactId=ezkey-sdk \
          -Dversion=0.2.0-SNAPSHOT \
          -Dpackaging=jar \
          -Dfile=ezkey-sdk/java/target/ezkey-sdk-0.2.0-SNAPSHOT.jar \
          -DpomFile=ezkey-jenkins/maven/ezkey-sdk-standalone.pom \
          -q
        if [ "${PLUGIN_MODULE}" = "ezkey-lab-auth" ]; then
          mvn -f ezkey-jenkins/ezkey-lab-auth/pom.xml -s ezkey-jenkins/maven-settings.xml clean test package
        else
          mvn -f ezkey-jenkins/ezkey-lab-hello/pom.xml -s ezkey-jenkins/maven-settings.xml clean -DskipTests package
        fi
        test -f "ezkey-jenkins/${PLUGIN_MODULE}/target/${PLUGIN_MODULE}.hpi"
      '
  fi

  local hpi="${out_dir}/${module}.hpi"
  if [[ ! -f "${hpi}" ]]; then
    echo "Docker build did not produce ${hpi}" >&2
    exit 1
  fi
  echo "Built: ${hpi}"
  ls -la "${hpi}"
}

_ezkey_jenkins_buildx_ok() {
  if ! docker buildx version >/dev/null 2>&1; then
    return 1
  fi
  return 0
}
