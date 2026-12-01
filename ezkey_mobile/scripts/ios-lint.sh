#!/usr/bin/env bash
# ios-lint — Swift code standards gate for the iOS native layer (macOS only).
#   swift-format : Apple's formatter, Google Swift style defaults (ios/.swift-format)
#   SwiftLint    : code-smell rules on top (ios/.swiftlint.yml)
# Usage: scripts/ios-lint.sh          check only (non-zero exit on any finding)
#        scripts/ios-lint.sh --fix    format in place first, then check
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT/ios"

if ! xcrun --find swift-format >/dev/null 2>&1; then
  echo "ios-lint: swift-format not found (install Xcode 16+)" >&2
  exit 2
fi
if ! command -v jq >/dev/null 2>&1; then
  echo "ios-lint: jq not found (brew install jq); needed by the release identity guard" >&2
  exit 2
fi
if ! command -v swiftlint >/dev/null 2>&1; then
  echo "ios-lint: swiftlint not found (brew install swiftlint)" >&2
  exit 2
fi

FILES=()
while IFS= read -r file; do FILES+=("$file"); done < <(
  find EzkeyMobile EzkeyMobileTests -name '*.swift' | sort
)

if [[ "${1:-}" == "--fix" ]]; then
  xcrun swift-format format --in-place "${FILES[@]}"
fi

status=0
xcrun swift-format lint --strict "${FILES[@]}" || status=1
swiftlint lint --strict --quiet "${FILES[@]}" || status=1

# Release identity guard (#1330, iOS side of the Android Gradle guard): Debug is
# org.ezkey.mobile.debug / "Ezkey Dev" / amber AppIcon-Dev; Release must stay org.ezkey.mobile /
# "Ezkey" / AppIcon.
identity="$(plutil -convert json -o - EzkeyMobile.xcodeproj/project.pbxproj 2>&1 | jq -r '
  .objects | to_entries | map(.value)
  | map(select(.isa == "XCBuildConfiguration"
      and .buildSettings.INFOPLIST_FILE == "EzkeyMobile/Info.plist"))
  | map("\(.name)=\(.buildSettings.PRODUCT_BUNDLE_IDENTIFIER)|\(.buildSettings.EZKEY_DISPLAY_NAME)|\(.buildSettings.ASSETCATALOG_COMPILER_APPICON_NAME)")
  | sort | join(" ")' 2>/dev/null || echo "unreadable project.pbxproj (merge conflict?)")"
expected="Debug=org.ezkey.mobile.debug|Ezkey Dev|AppIcon-Dev Release=org.ezkey.mobile|Ezkey|AppIcon"
plist_name="$(plutil -extract CFBundleDisplayName raw EzkeyMobile/Info.plist)"
if [[ "$identity" != "$expected" || "$plist_name" != '$(EZKEY_DISPLAY_NAME)' ]]; then
  echo "ios-lint: app identity drift (#1330): got '$identity', CFBundleDisplayName '$plist_name'" >&2
  echo "ios-lint: expected '$expected', CFBundleDisplayName '\$(EZKEY_DISPLAY_NAME)'" >&2
  status=1
fi

if [[ $status -eq 0 ]]; then
  echo "ios-lint: ${#FILES[@]} Swift files clean (swift-format + SwiftLint, strict); Release identity org.ezkey.mobile / Ezkey / AppIcon"
fi
exit $status
