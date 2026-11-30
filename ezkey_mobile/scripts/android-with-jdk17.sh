#!/usr/bin/env bash
# Run React Native Android with project JDK 17 (resolve-android-jdk.sh; never JDK 25).
MOBILE_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
# shellcheck source=resolve-android-jdk.sh
source "${MOBILE_ROOT}/scripts/resolve-android-jdk.sh"
# Debug builds are org.ezkey.mobile.debug (#1330): add the suffix so the CLI launches the app it
# installed, unless the caller picks a mode or suffix (e.g. --mode release).
case " $* " in
  *" --mode"*|*" --appIdSuffix"*) exec npx react-native run-android "$@" ;;
  *) exec npx react-native run-android --appIdSuffix debug "$@" ;;
esac
