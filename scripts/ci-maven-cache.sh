#!/usr/bin/env bash
#
# Runner Maven repository contract (#1829).
#
# One writer per family: a successful job on trusted main, and only on an exact
# miss. Readers restore the same key and the same path and never save.
# The key is frozen before resolution. ezkey-jenkins POMs are omitted from the
# backend and docker keys: that lab uses JDK 21 and has its own family.
# scripts/lib/fixtures is omitted: those
# POMs are cookie-name samples, not dependencies, and they are outside the
# backend path filter, so hashing them would rotate the key with no save.
# MAVEN_CACHE_FAMILY=docker is the image-build repository. Its key also covers
# docker/Dockerfile, both connector Dockerfiles and the warm script.
# MAVEN_CACHE_FAMILY=jenkins is the ezkey-jenkins plugin-test repository. Its key
# covers every pom.xml (ezkey-jenkins included: the test builds the SDK through
# the reactor), the lab settings, the standalone SDK POM, the pinned Maven image
# and the test script (#1874).
# Bump v1 to v2 in that family's prefix and in every restore that uses it when
# a bad fill must be dropped, or the archive passes 1.2 GiB.
#
# Usage:
#   ci-maven-cache.sh key
#   ci-maven-cache.sh report-restore
#   ci-maven-cache.sh writer-decision
#   ci-maven-cache.sh clean-archive
#   ci-maven-cache.sh run <label> -- <command...>
#   ci-maven-cache.sh prepare-save
#   ci-maven-cache.sh report-outcome <saved|skipped>
#
# Environment:
#   MAVEN_REPO         local repository (default: $HOME/.m2/repository)
#   MAVEN_KEY_ROOT     tree whose pom.xml files form the key (default: repo root)
#   MAVEN_CACHE_FAMILY backend (default), docker or jenkins
#   MAVEN_CACHE_SCOPE  evidence label (default: runner)
#   RUNNER_OS          GitHub runner OS (Linux on ubuntu-24.04)
#   ROLE               writer (default) or reader
#   EVENT_NAME REF REPOSITORY CACHE_HIT CACHE_PROOF HEAD_SHA PUSH_AFTER
#   MAVEN_CACHE_KEY MAVEN_CACHE_PREFIX MAVEN_CACHE_HIT MAVEN_CACHE_MATCHED
#   SAVE_REASON GH_TOKEN GITHUB_STEP_SUMMARY RUNNER_TEMP
#
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
REPO_DIR="${MAVEN_REPO:-${HOME}/.m2/repository}"
KEY_ROOT="${MAVEN_KEY_ROOT:-${ROOT}}"
OS_NAME="${RUNNER_OS:-Linux}"
FAMILY="${MAVEN_CACHE_FAMILY:-backend}"
case "${FAMILY}" in
  backend) PREFIX="maven-backend-${OS_NAME}-v1-" ;;
  docker) PREFIX="maven-docker-${OS_NAME}-v1-" ;;
  jenkins) PREFIX="maven-jenkins-${OS_NAME}-v1-" ;;
  *)
    echo "unknown MAVEN_CACHE_FAMILY ${FAMILY}" >&2
    exit 2
    ;;
esac

usage() {
  echo "usage: $0 key|report-restore|writer-decision|clean-archive|run|prepare-save|report-outcome" >&2
  exit 2
}

note() {
  printf '%s\n' "$*"
  if [[ -n "${GITHUB_STEP_SUMMARY:-}" ]]; then
    printf '%s\n' "$*" >>"${GITHUB_STEP_SUMMARY}"
  fi
}

repo_bytes() {
  if [[ -d "${REPO_DIR}" ]]; then
    du -sb "${REPO_DIR}" | awk '{print $1}'
  else
    echo 0
  fi
}

# Hash pom contents with repo-relative paths so the key does not depend on the
# checkout directory. target/ is excluded so a local build cannot move the key.
# Docker and Jenkins family files, in a fixed order, on top of the POM hash. A
# missing file fails the key: the build and the script that fills it move together.
DOCKER_KEY_FILES=(
  docker/Dockerfile
  ezkey-connectors/ezkey-connector-mock/Dockerfile
  ezkey-connectors/ezkey-connector-smtp/Dockerfile
  scripts/ci-warm-docker-maven-repo.sh
)
JENKINS_KEY_FILES=(
  ezkey-jenkins/maven-settings.xml
  ezkey-jenkins/maven/ezkey-sdk-standalone.pom
  ezkey-jenkins/docker/Dockerfile.plugin-build
  ezkey-jenkins/scripts/ci-plugin-test.sh
)

freeze_hash() {
  local hash
  local -a extras=() skip_jenkins=(-not -path '*/ezkey-jenkins/*')
  case "${FAMILY}" in
    backend) extras=(scripts/ci-maven-settings.xml) ;;
    docker) extras=(scripts/ci-maven-settings.xml "${DOCKER_KEY_FILES[@]}") ;;
    jenkins)
      extras=("${JENKINS_KEY_FILES[@]}")
      skip_jenkins=()
      ;;
  esac
  hash="$(
    cd "${KEY_ROOT}"
    {
      find . -name pom.xml \
        ${skip_jenkins[@]+"${skip_jenkins[@]}"} \
        -not -path '*/scripts/lib/fixtures/*' \
        -not -path '*/target/*' \
        -not -path '*/.git/*' \
        -print0 |
        sort -z |
        xargs -0 -r sha256sum
      for extra in ${extras[@]+"${extras[@]}"}; do
        if [[ ! -f "${extra}" ]]; then
          echo "${FAMILY} cache key is missing ${extra}" >&2
          exit 1
        fi
        sha256sum "${extra}"
      done
    } |
      sha256sum |
      awk '{print $1}'
  )"
  if [[ -z "${hash}" ]]; then
    echo "no pom.xml files under ${KEY_ROOT}" >&2
    exit 1
  fi
  printf '%s\n' "${hash}"
}

cmd_key() {
  local hash key
  hash="$(freeze_hash)"
  # Keep the family prefix for online fallback. Only a toolchain match can go offline.
  local toolchain="" version java info
  case "$FAMILY" in
    backend)
      info="$(mvn -B -v)"
      version="$(awk '/^Apache Maven / {print $3}' <<<"$info")"
      java="$(awk -F '[ .,]' '/^Java version: / {print $3}' <<<"$info")"
      ;;
    docker)
      # The warm runs in the pinned build image, not the runner's JVM.
      info="$(awk '/^FROM .* AS build$/ {print $2}' "$KEY_ROOT/docker/Dockerfile")"
      [[ "$info" =~ ^maven:([0-9.]+)-eclipse-temurin-([0-9]+)@sha256: ]] || {
        echo "Cannot identify Maven and JDK in the build image" >&2
        exit 1
      }
      version="${BASH_REMATCH[1]}"
      java="${BASH_REMATCH[2]}"
      ;;
  esac
  if [[ "$FAMILY" != jenkins ]]; then
    [[ "$version" =~ ^[0-9]+[.][0-9]+[.][0-9]+$ && "$java" =~ ^[0-9]+$ ]] || {
      echo "Cannot determine Maven version and JDK major" >&2
      exit 1
    }
    toolchain="mvn${version}-jdk${java}-"
  fi
  key="${PREFIX}${toolchain}${hash}"
  echo "hash=${hash}"
  echo "key=${key}"
  echo "prefix=${PREFIX}"
  echo "Runner Maven cache key ${key}" >&2
}

cmd_report_restore() {
  local requested matched hit proof result bytes
  requested="${MAVEN_CACHE_KEY:-}"
  matched="${MAVEN_CACHE_MATCHED:-}"
  hit="${MAVEN_CACHE_HIT:-}"
  proof="${MAVEN_CACHE_PROOF:-off}"
  bytes="$(repo_bytes)"
  if [[ "${proof}" == "cold" ]]; then
    result="skipped"
  elif [[ -z "${matched}" ]]; then
    result="miss"
  elif [[ "${matched}" == "${requested}" ]]; then
    result="exact"
  else
    result="fallback"
  fi
  note "EVIDENCE kind=restore scope=${MAVEN_CACHE_SCOPE:-runner} requested=${requested} matched=${matched:-none} result=${result} cache_hit=${hit:-none} bytes=${bytes} proof=${proof}"
  echo "::notice title=Maven restore::${result} matched=${matched:-none} bytes=${bytes}"
  # Jenkins and release keep their own resolution policy.
  [[ "${GITHUB_WORKFLOW_REF:-}" != */release.yml@* ]] || return 0
  [[ "$requested" != maven-jenkins-* ]] || return 0
  if [[ ! "$requested" =~ ^maven-(backend|docker)- ]]; then
    echo "::error::Unknown Maven key"
    exit 1
  fi
  local family="${BASH_REMATCH[1]}" offline=false
  if [[ "$result" == exact || "$hit" == true ]]; then
    if [[ "$result" != exact || "$hit" != true ]]; then
      echo "::error::Inconsistent Maven restore"
      exit 1
    fi
    offline=true
  fi
  if [[ -n "$matched" && "$result" != skipped ]]; then
    check_origins "$matched" || cache_error
  fi
  if [[ -n "${GITHUB_ENV:-}" ]]; then
    echo "EZKEY_MAVEN_${family^^}_OFFLINE=$offline" >>"$GITHUB_ENV"
  fi
}

cache_error() {
  echo "::error::If the Maven cache is incomplete or has invalid provenance, recover as follows. Bump vN in scripts/ci-maven-cache.sh, then dispatch CI on main without inputs."
  exit 1
}

check_origins() {
  python3 - "$REPO_DIR" "$1" <<'PY'
import os
import pathlib
import re
import sys

def fail(error):
    raise error

files = entries = conflicts = 0
for root, dirs, names in os.walk(sys.argv[1], onerror=fail):
    if any((pathlib.Path(root) / d).is_symlink() for d in dirs):
        sys.exit("Cannot verify symlinked repository directory")
    if "_remote.repositories" not in names:
        continue
    path = pathlib.Path(root) / "_remote.repositories"
    if path.is_symlink() or not path.is_file():
        sys.exit("Invalid provenance file")
    files += 1
    records = [line for line in path.read_bytes().splitlines() if line and not line.startswith(b"#")]
    entries += len(records)
    for record in records or [b""]:
        if not re.fullmatch(rb"[^>]+>central(?:-8fac3ebd6edbaca3c794783fa38088af0aa128e7)?=", record):
            conflicts += 1
            if conflicts <= 5:
                print(f"Conflict {ascii(str(path))} {ascii(record)}")
print(f"::notice title=Maven provenance::{sys.argv[2]} files={files} entries={entries} conflicts={conflicts}")
if not files or conflicts:
    sys.exit("Unverified Maven origin (#1874 D4)")
PY
}

# Tip of main, so a re-run of an old push or dispatch cannot save an old generation.
# MAIN_TIP_SHA is the test hook; CI asks the API with GH_TOKEN.
main_tip_sha() {
  if [[ -n "${MAIN_TIP_SHA:-}" ]]; then
    printf '%s' "${MAIN_TIP_SHA}"
    return 0
  fi
  [[ -n "${GH_TOKEN:-}" && -n "${REPOSITORY:-}" ]] || return 1
  gh api "repos/${REPOSITORY}/git/ref/heads/main" --jq '.object.sha' 2>/dev/null
}

# stdout is GitHub output (save=, reason=). The decision is the gate; the
# outcome line is report-outcome, after the save step has run or been skipped.
cmd_writer_decision() {
  local save reason proof event ref repo hit sha pushed role tip
  save="false"
  reason=""
  proof="${CACHE_PROOF:-off}"
  event="${EVENT_NAME:-}"
  ref="${REF:-}"
  repo="${REPOSITORY:-}"
  hit="${CACHE_HIT:-}"
  sha="${HEAD_SHA:-}"
  pushed="${PUSH_AFTER:-}"
  role="${ROLE:-writer}"

  if [[ "${proof}" != "off" ]]; then
    reason="proof mode ${proof} never saves"
  elif [[ "${role}" == "reader" ]]; then
    reason="reader restores only"
  elif [[ "${event}" == "pull_request" ]]; then
    reason="pull_request is read-only"
  elif [[ "${ref}" != "refs/heads/main" ]]; then
    reason="ref is not refs/heads/main"
  elif [[ "${repo}" != "mgagp/ezkey" ]]; then
    reason="repository is not mgagp/ezkey"
  elif [[ "${event}" != "push" && "${event}" != "schedule" && "${event}" != "workflow_dispatch" ]]; then
    reason="event ${event} is not a trusted writer"
  elif [[ "${event}" == "push" && -n "${pushed}" && "${pushed}" != "${sha}" ]]; then
    reason="checked-out SHA does not match the pushed commit"
  elif [[ "${hit}" == "true" ]]; then
    reason="exact hit; keep the existing entry"
  elif ! tip="$(main_tip_sha)" || [[ -z "${tip}" ]]; then
    # Fail closed: a lost save is cured by one dispatch on main, a stale save is not.
    reason="tip of main unknown"
  elif [[ "${tip}" != "${sha}" ]]; then
    reason="checked-out SHA is no longer the tip of main"
  else
    save="true"
    reason="trusted main exact miss"
  fi

  warn_cache_budget
  echo "save gate: save=${save} reason=${reason}" >&2
  echo "save=${save}"
  echo "reason=${reason}"
}

# A restored archive must not carry reactor artifacts or partial downloads.
# A missing directory is a miss: count 0, and the caller decides what a miss means.
cmd_clean_archive() {
  local count
  if [[ ! -d "${REPO_DIR}" ]]; then
    echo "clean-archive count=0 (no repository directory)"
    return 0
  fi
  count="$(find "${REPO_DIR}" \( -path '*/org/ezkey/*' -o -name '*.lastUpdated' -o -name '*.part' \) | wc -l)"
  count="${count//[[:space:]]/}"
  echo "clean-archive count=${count}"
  if [[ "${count}" != "0" ]]; then
    echo "::error::restored ${FAMILY} archive is not clean (org/ezkey, *.lastUpdated, or *.part): ${count} (#1829)." >&2
    exit 1
  fi
}

warn_cache_budget() {
  local usage limit pct free
  if [[ -z "${GH_TOKEN:-}" || -z "${REPOSITORY:-}" ]]; then
    return 0
  fi
  usage="$(gh api "repos/${REPOSITORY}/actions/cache/usage" --jq '.active_caches_size_in_bytes' 2>/dev/null || true)"
  if [[ ! "${usage}" =~ ^[0-9]+$ ]]; then
    echo "Actions cache usage API did not return a byte count; continuing" >&2
    return 0
  fi
  # GitHub's repository cache limit is 10 GiB (least-recently-used eviction).
  limit=$((10 * 1024 * 1024 * 1024))
  free=$((limit - usage))
  pct="$(awk -v u="${usage}" -v l="${limit}" 'BEGIN { printf "%.1f", (u / l) * 100 }')"
  echo "Actions cache usage ${usage} bytes (${pct}% of 10 GiB, free ${free})" >&2
  if awk -v u="${usage}" -v l="${limit}" 'BEGIN { exit !(u / l >= 0.9) }'; then
    echo "::warning title=Maven cache budget::ACT at ${pct}% of 10 GiB (${usage} bytes, free ${free}). Do not add proof caches. A main save still proceeds; GitHub evicts the least recently used entries (#1829)." >&2
  elif awk -v u="${usage}" -v l="${limit}" 'BEGIN { exit !(u / l >= 0.8) }'; then
    echo "::warning title=Maven cache budget::WARN at ${pct}% of 10 GiB (${usage} bytes, free ${free}). Thresholds: warn 80%, act 90% (#1829)." >&2
  fi
}

snapshot_repo() {
  local dest="$1"
  if [[ ! -d "${REPO_DIR}" ]]; then
    : >"${dest}"
    return 0
  fi
  (
    cd "${REPO_DIR}"
    find . -type f \( -name '*.jar' -o -name '*.pom' \) \
      -not -path './org/ezkey/*' \
      -printf '%P\t%s\n' |
      LC_ALL=C sort
  ) >"${dest}"
}

# Prints COUNTS and one add/change line per path difference, excluding org/ezkey.
# FILENAME, not NR==FNR: an empty "before" snapshot must not swallow the "after" file.
diff_snapshots() {
  local before="$1"
  local after="$2"
  awk -F '\t' -v before_file="${before}" '
    FILENAME == before_file { old[$1] = $2; next }
    { new[$1] = $2 }
    END {
      jar_added = pom_added = jar_changed = pom_changed = cyclonedx = 0
      for (p in new) {
        if (!(p in old)) {
          if (p ~ /\.jar$/) jar_added++
          else if (p ~ /\.pom$/) pom_added++
          if (p ~ /(^|\/)org\/cyclonedx\//) cyclonedx++
          print "add\t" p
        } else if (old[p] != new[p]) {
          if (p ~ /\.jar$/) jar_changed++
          else if (p ~ /\.pom$/) pom_changed++
          print "change\t" p
        }
      }
      printf "COUNTS jar_added=%d pom_added=%d jar_changed=%d pom_changed=%d cyclonedx_added=%d\n",
        jar_added, pom_added, jar_changed, pom_changed, cyclonedx
    }
  ' "${before}" "${after}"
}

# downloading, downloaded, and the *_get counters are "Downloading/Downloaded
# from central:" lines only. jvnet, flyway and MavenFeed do not increment them.
# downloading_other counts "Downloading from <other id>:" lines, such as the
# Jenkins lab's repo.jenkins-ci.org (#1874).
# could_not_transfer, http_429 and retries are whatever the log says, any host.
classify_log() {
  local log="$1"
  local downloading=0 downloaded=0 jar_get=0 pom_get=0 metadata_get=0 prefixes_get=0 other_get=0
  local downloading_other=0
  local could_not=0 http_429=0 retries=0
  local line url
  local central_fields="central_only=downloading,downloaded,jar_get,pom_get,metadata_get,prefixes_get,other_get"
  if [[ ! -f "${log}" ]]; then
    echo "downloading=0 downloaded=0 jar_get=0 pom_get=0 metadata_get=0 prefixes_get=0 other_get=0 downloading_other=0 could_not_transfer=0 http_429=0 retries=0 ${central_fields}"
    return 0
  fi
  downloaded="$(grep -c 'Downloaded from central:' "${log}" || true)"
  could_not="$(grep -c 'Could not transfer' "${log}" || true)"
  # Resolver warnings say "status 429" and "Retrying in 5000 ms". The older
  # wagon line says "status code: 429" and "waiting 5000 ms". Count lines.
  http_429="$(grep -Ec 'status code: 429|status 429|Too Many Requests \(429\)|HTTP Status: 429' "${log}" || true)"
  retries="$(grep -Ec 'Retrying request|Retrying in [0-9]+ ms|waiting [0-9]+ ms' "${log}" || true)"
  while IFS= read -r line; do
    case "${line}" in
      *"Downloading from central:"*) ;;
      *"Downloading from "*)
        downloading_other=$((downloading_other + 1))
        continue
        ;;
      *) continue ;;
    esac
    downloading=$((downloading + 1))
    url="${line#*Downloading from central: }"
    url="${url%%[[:space:]]*}"
    url="${url%%\?*}"
    case "${url}" in
      *prefixes.txt) prefixes_get=$((prefixes_get + 1)) ;;
      *maven-metadata*.xml) metadata_get=$((metadata_get + 1)) ;;
      *.jar) jar_get=$((jar_get + 1)) ;;
      *.pom) pom_get=$((pom_get + 1)) ;;
      *) other_get=$((other_get + 1)) ;;
    esac
  done <"${log}"
  echo "downloading=${downloading} downloaded=${downloaded} jar_get=${jar_get} pom_get=${pom_get} metadata_get=${metadata_get} prefixes_get=${prefixes_get} other_get=${other_get} downloading_other=${downloading_other} could_not_transfer=${could_not} http_429=${http_429} retries=${retries} ${central_fields}"
}

# Count a GET naming a prefix once. Include failures and all repository IDs.
request_lines() {
  awk '/(GET|HEAD) request to https?:|Downloading from |\/\.meta\/prefixes\.txt/ && !/Downloaded from / {n++} END {print n+0}'
}

cmd_run() {
  local label="${1:-}"
  shift || true
  if [[ -z "${label}" || "${1:-}" != "--" ]]; then
    echo "usage: $0 run <label> -- <command...>" >&2
    exit 2
  fi
  shift
  if [[ "$#" -eq 0 ]]; then
    echo "run ${label}: missing command" >&2
    exit 2
  fi
  # setup-java exports MAVEN_ARGS=-ntp unless show-download-progress is true.
  # -ntp removes the transfer lines this counter is here to read (#1829).
  if [[ "${MAVEN_ARGS:-} ${MAVEN_OPTS:-}" == *-ntp* || "${MAVEN_ARGS:-} ${MAVEN_OPTS:-}" == *--no-transfer-progress* ]]; then
    echo "::error::MAVEN_ARGS or MAVEN_OPTS hides transfer progress, so Central lines cannot be counted (#1829)." >&2
    exit 1
  fi
  local offline=false
  if [[ "$label" == docker-warm ]]; then
    offline="${EZKEY_MAVEN_DOCKER_OFFLINE:-false}"
  elif [[ -v EZKEY_MAVEN_BACKEND_OFFLINE && ( "$1" == mvn || "$label" == connectors-host ) ]]; then
    offline="$EZKEY_MAVEN_BACKEND_OFFLINE"
    export MAVEN_ARGS="${MAVEN_ARGS:+$MAVEN_ARGS }-s $ROOT/scripts/ci-maven-settings.xml"
    if [[ "$offline" == true ]]; then export MAVEN_ARGS="$MAVEN_ARGS -o"; fi
  fi
  local tmp before after log start end elapsed status diff_out counts traffic listed
  tmp="${RUNNER_TEMP:-/tmp}"
  mkdir -p "${tmp}"
  before="${tmp}/m2-before-${label}"
  after="${tmp}/m2-after-${label}"
  log="${tmp}/mvn-${label}.log"
  snapshot_repo "${before}"
  start="$(date +%s)"
  set +e
  "$@" 2>&1 | tee "${log}"
  status=$?
  set -e
  end="$(date +%s)"
  elapsed="$((end - start))"
  snapshot_repo "${after}"
  diff_out="$(diff_snapshots "${before}" "${after}")"
  counts="$(printf '%s\n' "${diff_out}" | awk '/^COUNTS / { sub(/^COUNTS /, ""); print; exit }')"
  # Compose interleaves BuildKit output with connector host tests. Image Maven
  # has a separate policy until slice 5. Keep both counts and the unfiltered log.
  local runner_log="$log" image_requests=0 requests total
  if [[ "$label" == connectors-host ]]; then
    runner_log="$log.runner"
    awk '!/^#[0-9]+ /' "$log" >"$runner_log"
    image_requests="$(awk '/^#[0-9]+ /' "$log" | request_lines)"
  fi
  traffic="$(classify_log "$runner_log")"
  requests="$(request_lines <"$runner_log")"
  total="$requests"
  if [[ -n "${GITHUB_ENV:-}" ]]; then
    [[ "${EZKEY_MAVEN_REQUESTS:-0}" =~ ^[0-9]+$ ]] || exit 1
    total=$((10#${EZKEY_MAVEN_REQUESTS:-0} + requests))
    echo "EZKEY_MAVEN_REQUESTS=$total" >>"$GITHUB_ENV"
  fi
  if [[ "$offline" == true && ( "$requests" != 0 || "$traffic" != *"http_429=0 "* ) ]]; then
    echo "::error::Unexpected Maven traffic on an exact hit"
    status=1
  fi
  note "EVIDENCE kind=step scope=${MAVEN_CACHE_SCOPE:-runner} step=${label} elapsed_s=${elapsed} status=${status} offline=$offline requests=$requests job_requests=$total image_requests=$image_requests ${counts} ${traffic} log=${log}"
  listed=0
  while IFS= read -r line; do
    case "${line}" in
      add$'\t'* | change$'\t'*)
        case "${line}" in
          *"org/cyclonedx/"*)
            echo "EVIDENCE path ${line}"
            ;;
          *)
            if [[ "${listed}" -lt 15 ]]; then
              echo "EVIDENCE path ${line}"
              listed=$((listed + 1))
            fi
            ;;
        esac
        ;;
    esac
  done <<<"${diff_out}"
  if [[ "$offline" == true && "$status" != 0 ]]; then
    cache_error
  fi
  return "${status}"
}

cmd_prepare_save() {
  local bytes
  if [[ ! -d "${REPO_DIR}" ]]; then
    echo "refusing to save: ${REPO_DIR} does not exist" >&2
    exit 1
  fi
  rm -rf "${REPO_DIR}/org/ezkey"
  find "${REPO_DIR}" \( -name '*.lastUpdated' -o -name '*.part' \) -delete
  if [[ -e "${REPO_DIR}/org/ezkey" ]]; then
    echo "refusing to save: org/ezkey is still present" >&2
    exit 1
  fi
  if find "${REPO_DIR}" \( -name '*.lastUpdated' -o -name '*.part' \) -print -quit | grep -q .; then
    echo "refusing to save: failed-transfer markers remain" >&2
    exit 1
  fi
  if ! find "${REPO_DIR}" -name '_remote.repositories' -print -quit | grep -q .; then
    echo "refusing to save: no _remote.repositories provenance files" >&2
    exit 1
  fi
  bytes="$(repo_bytes)"
  # 1.2 GiB. Nothing prunes an old generation before v2, so a larger archive is
  # the signal to bump the prefix rather than to keep saving (#1829).
  limit="${MAVEN_ARCHIVE_LIMIT:-1288490188}"
  if [[ "${bytes}" -gt "${limit}" ]]; then
    echo "::warning title=Maven archive size::${bytes} bytes is above 1.2 GiB. Bump ${FAMILY} cache v1 to v2 in scripts/ci-maven-cache.sh (#1829)." >&2
  fi
  if [[ "$FAMILY" != jenkins ]]; then check_origins "$FAMILY" || cache_error; fi
  note "EVIDENCE kind=prepare scope=${MAVEN_CACHE_SCOPE:-runner} bytes=${bytes} stripped=org/ezkey,lastUpdated,part kept=_remote.repositories"
  echo "::notice title=Maven save prepare::bytes=${bytes} org/ezkey and failed-transfer markers removed"
}

cmd_report_outcome() {
  local outcome="${1:-}"
  local bytes
  if [[ "${outcome}" != "saved" && "${outcome}" != "skipped" ]]; then
    echo "usage: $0 report-outcome saved|skipped" >&2
    exit 2
  fi
  bytes="$(repo_bytes)"
  note "EVIDENCE kind=save scope=${MAVEN_CACHE_SCOPE:-runner} save=${outcome} reason=${SAVE_REASON:-unspecified} bytes=${bytes}"
  echo "::notice title=Maven save::${outcome} reason=${SAVE_REASON:-unspecified} bytes=${bytes}"
}

main() {
  local cmd="${1:-}"
  if [[ -z "${cmd}" ]]; then
    usage
  fi
  shift
  case "${cmd}" in
    key) cmd_key "$@" ;;
    report-restore) cmd_report_restore "$@" ;;
    writer-decision) cmd_writer_decision "$@" ;;
    clean-archive) cmd_clean_archive "$@" ;;
    run) cmd_run "$@" ;;
    prepare-save) cmd_prepare_save "$@" ;;
    report-outcome) cmd_report_outcome "$@" ;;
    *) usage ;;
  esac
}

main "$@"
