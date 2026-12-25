#!/usr/bin/env bash
# Archive the Release app and upload it to App Store Connect for TestFlight.
# iOS counterpart of play-upload-internal.sh. Run from ezkey_mobile/ on a Mac whose Xcode is
# signed in to the Apple Developer team (Xcode > Settings > Accounts).
#
#   ./scripts/ios-testflight-upload.sh --dry-run   # archive + export a local .ipa, no upload
#   ./scripts/ios-testflight-upload.sh             # archive + upload to App Store Connect
#
# Options:
#   --dry-run              Export the signed .ipa under build/testflight/ instead of uploading.
#   --build-number <n>     CFBundleVersion override. Default: UTC timestamp YYYYMMDDHHMM, which
#                          always increases, so no lookup in App Store Connect is needed.
#
# The build is made with an empty env file: no test-only flag (QR bypass, debug panel) and no
# localhost API URL can reach a TestFlight build. The enrollment QR carries the Auth API URL.
# Promotion to testers stays a human action in App Store Connect > TestFlight.
# Doc: docs/IOS_TESTFLIGHT.md
set -euo pipefail

MOBILE_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TEAM_ID="YZZ2XK2NPR"
SCHEME="EzkeyMobile"
DRY_RUN=0
BUILD_NUMBER="$(date -u +%Y%m%d%H%M)"

while [[ $# -gt 0 ]]; do
  case "$1" in
    --dry-run) DRY_RUN=1; shift ;;
    --build-number) BUILD_NUMBER="${2:?--build-number needs a value}"; shift 2 ;;
    -h|--help) sed -n '2,17p' "$0"; exit 0 ;;
    *) echo "Unknown option: $1" >&2; exit 2 ;;
  esac
done

if ! [[ "$BUILD_NUMBER" =~ ^[0-9]+$ ]]; then
  echo "ERROR: build number must be an integer (got '$BUILD_NUMBER')." >&2
  exit 2
fi

# Pull requests may carry version-only drift; a shipped app may not.
(cd "$MOBILE_ROOT" && node scripts/check-third-party-licenses-freshness.mjs)

OUT_DIR="${MOBILE_ROOT}/build/testflight/${BUILD_NUMBER}"
ARCHIVE="${OUT_DIR}/EzkeyMobile.xcarchive"
mkdir -p "$OUT_DIR"

# Release-clean env: an empty file, checked by the same guard as Android release builds.
CLEAN_ENV="${OUT_DIR}/release.env"
: > "$CLEAN_ENV"
ENVFILE="$CLEAN_ENV" bash "${MOBILE_ROOT}/scripts/assert-release-production-clean-env.sh"
export ENVFILE="$CLEAN_ENV"

MARKETING_VERSION="$(node -p "require('${MOBILE_ROOT}/package.json').version")"
echo "Ezkey iOS ${MARKETING_VERSION} (${BUILD_NUMBER}) -> ${OUT_DIR}"

FORMATTER=(cat)
command -v xcbeautify >/dev/null && FORMATTER=(xcbeautify --quiet)

xcodebuild \
  -workspace "${MOBILE_ROOT}/ios/EzkeyMobile.xcworkspace" \
  -scheme "$SCHEME" \
  -configuration Release \
  -destination 'generic/platform=iOS' \
  -archivePath "$ARCHIVE" \
  MARKETING_VERSION="$MARKETING_VERSION" \
  CURRENT_PROJECT_VERSION="$BUILD_NUMBER" \
  CODE_SIGNING_ALLOWED=NO \
  archive | "${FORMATTER[@]}"
# The archive is left unsigned on purpose: automatic signing would first sign it for development,
# which needs a registered device. The export below signs it for App Store distribution (Apple
# Distribution certificate + App Store profile), which needs no device.

DESTINATION="upload"
[[ $DRY_RUN -eq 1 ]] && DESTINATION="export"

EXPORT_OPTIONS="${OUT_DIR}/ExportOptions.plist"
cat > "$EXPORT_OPTIONS" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>method</key><string>app-store-connect</string>
  <key>destination</key><string>${DESTINATION}</string>
  <key>teamID</key><string>${TEAM_ID}</string>
  <key>signingStyle</key><string>automatic</string>
  <key>uploadSymbols</key><true/>
  <key>manageAppVersionAndBuildNumber</key><false/>
  <key>testFlightInternalTestingOnly</key><false/>
</dict>
</plist>
PLIST

xcodebuild -exportArchive \
  -archivePath "$ARCHIVE" \
  -exportPath "${OUT_DIR}/export" \
  -exportOptionsPlist "$EXPORT_OPTIONS" \
  -allowProvisioningUpdates | "${FORMATTER[@]}"

if [[ $DRY_RUN -eq 1 ]]; then
  echo "Dry run: signed .ipa in ${OUT_DIR}/export (not uploaded)."
else
  echo "Uploaded ${MARKETING_VERSION} (${BUILD_NUMBER}). App Store Connect processes it in ~5-30 min;"
  echo "then add it to a TestFlight group (App Store Connect > Ezkey Authenticator > TestFlight)."
fi
