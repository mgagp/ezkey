#!/usr/bin/env bash
# Unit tests for dependabot-merge-lane.sh. Cases come from real pull requests where possible.
set -euo pipefail
LANE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/dependabot-merge-lane.sh"
fails=0

# check <expected> <name> <update> <dep-type> <ecosystem> <directory> <deps> [labels] [previous versions] [new versions]
check() {
  local got
  got="$(UPDATE_TYPE="${3:+version-update:semver-$3}" DEP_TYPE="${4:+direct:$4}" ECOSYSTEM="$5" \
    DIRECTORY="$6" DEPS="$7" LABELS="${8:-dependencies}" \
    PREV_VERSIONS="${9:-}" NEW_VERSIONS="${10:-}" bash "$LANE" | sed -n 's/^eligible=//p')"
  if [[ "$got" == "$1" ]]; then
    echo "ok: $2"
  else
    echo "FAIL: $2 (expected $1, got '$got')" >&2
    fails=$((fails + 1))
  fi
}

N=npm_and_yarn P=production D=development
# Third digit: fast lane.
check true "shipped npm patch (#1978)" patch $P $N /ezkey-admin-ui "i18next"
check true "Spring Boot patch (#1937)" patch $P maven / "org.springframework.boot:spring-boot-dependencies"
check true "React Native patch (#1804)" patch $P $N /ezkey_mobile "react-native"
check true "worklets patch (#1940)" patch $P $N /ezkey_mobile "react-native-worklets"
check true "compose image patch (#1957)" patch $P docker_compose /docker "axllent/mailpit" "" "v1.35.0" "v1.35.1"
check true "same image in three directories (#1959)" patch $P docker /docker "maven, maven, maven" "" "3.10.0-e,3.10.0-e,3.10.0-e" "3.10.2-e,3.10.2-e,3.10.2-e"
check true "Gradle test patch (#1613)" patch $P gradle /ezkey_mobile/android "org.junit.jupiter:junit-jupiter"
check true "Actions patch" patch $P github_actions / "github/codeql-action/init"
# Third digit, still held.
check false "crypto patch" patch $P maven / "com.google.crypto.tink:tink"
check false "crypto inside a group" patch $P $N /ezkey_mobile "zustand, react-native-keychain"
check false "Gradle biometric patch" patch $P gradle /ezkey_mobile/android "androidx.biometric:biometric"
check false "Bruno patch, no CI job" patch $D $N /bruno "@usebruno/cli"
check false "deferred label" patch $P $N /ezkey-admin-ui "i18next" "dependencies,deferred:later-train"
check false "hitl label" patch $P $N /ezkey-admin-ui "i18next" "hitl"
# Minor.
check true "npm tooling minor (#1980)" minor $D $N /ezkey-admin-ui "typescript-eslint"
check true "Maven library minor" minor $P maven / "net.javacrumbs.shedlock:shedlock-spring"
check true "mobile Orval minor (#1943)" minor $D $N /ezkey_mobile "orval"
check false "Admin UI Orval minor" minor $D $N /ezkey-admin-ui "orval"
check false "OpenAPI generator minor (#1590)" minor $D maven / "org.openapitools:openapi-generator-maven-plugin"
check true "walked Admin UI minor (#1641)" minor $P $N /ezkey-admin-ui "lucide-react"
check true "walked Admin UI minors in a group (#1953)" minor $P $N /ezkey-admin-ui "react-hook-form, @tanstack/react-query"
check false "walked minor grouped with Orval (#1993)" minor $P $N /ezkey-admin-ui "lucide-react, orval"
check false "walked minor grouped with a held library" minor $P $N /ezkey-admin-ui "i18next, zod"
check false "Admin UI router minor" minor $P $N /ezkey-admin-ui "react-router-dom"
check false "Admin UI React minor" minor $P $N /ezkey-admin-ui "react, react-dom"
check false "Admin UI QR library minor" minor $P $N /ezkey-admin-ui "qrcode"
check false "name that only starts like a walked library" minor $P $N /ezkey-admin-ui "i18next-http-backend"
check false "same library on mobile, no walk" minor $P $N /ezkey_mobile "react-i18next"
check false "walked library major" major $P $N /ezkey-admin-ui "lucide-react"
check false "walked library minor with the hitl label" minor $P $N /ezkey-admin-ui "lucide-react" "hitl"
check false "Spring minor" minor $P maven / "org.springframework.boot:spring-boot-dependencies"
check false "springdoc minor" minor $P maven / "org.springdoc:springdoc-openapi-starter-webmvc-ui"
check false "springdoc inside a group" minor $P maven / "org.mapstruct:mapstruct, org.springdoc:springdoc-openapi-starter-webmvc-ui"
check false "React Native presets alone" minor $D $N /ezkey_mobile "@react-native/metro-config, @react-native/babel-preset"
check false "React types on mobile" minor $D $N /ezkey_mobile "@types/react"
check true "React types on Admin UI" minor $D $N /ezkey-admin-ui "@types/react"
check true "mobile lint plugin minor" minor $D $N /ezkey_mobile "eslint-plugin-react-native"
check false "Actions minor (#1669)" minor $P github_actions / "ruby/setup-ruby"
check false "image minor (#1725)" minor $P docker /docker/bootstrap-init "alpine" "" "3.24" "3.25"
# Major, digest and unknown input.
check false "major (#1681)" major $D maven / "io.rest-assured:rest-assured"
check false "digest-only refresh (#1865)" "" $P docker /ezkey-admin-ui/docker "node" "" "" "24-alpine"
check false "digest labelled patch (#1994)" patch $P docker /docker/bootstrap-init "alpine" "" "" "3.25"
check false "digest labelled patch, same tag twice" patch $P docker_compose /docker "haproxy" "" "3.5-alpine" "3.5-alpine"
check false "digest behind a real patch in a group" patch $P docker /docker "maven, alpine" "" "3.10.0,3.25" "3.10.2,3.25"
check false "digest without previous version in a group" patch $P docker /docker "maven, alpine" "" "3.10.0," "3.10.2,3.25"
check false "image patch without versions" patch $P docker /docker "maven"
check false "no metadata" patch $P $N /ezkey-admin-ui ""

# A library in one list only would be held with its group, or grouped with held ones.
walked="$(sed -n "s/^WALKED_ADMIN_UI='\(.*\)'$/\1/p" "$LANE" | tr ' ' '\n' | sort)"
grouped="$(sed -n '/^      admin-ui-walked-minor:/,/update-types:/s/^ *- "\(.*\)"$/\1/p' \
  "$(dirname "$LANE")/../.github/dependabot.yml" | sort)"
if [[ -n "$walked" && "$walked" == "$grouped" ]]; then
  echo "ok: walked libraries match the dependabot.yml group"
else
  echo "FAIL: WALKED_ADMIN_UI and the admin-ui-walked-minor group differ" >&2
  fails=$((fails + 1))
fi

[[ $fails -eq 0 ]] || { echo "$fails test(s) failed" >&2; exit 1; }
echo "All merge-lane tests passed."

# ci-gate already runs this file in the version-alignment job. Until a workflow
# step names the sibling classifier, that job still has to execute its tests.
# Standalone invocation: bash scripts/agent-merge-lane.test.sh
bash "$(dirname "$LANE")/agent-merge-lane.test.sh"
