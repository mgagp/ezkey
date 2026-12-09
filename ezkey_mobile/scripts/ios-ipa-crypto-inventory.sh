#!/usr/bin/env bash
# Pre-upload check for the encryption export position (ADR-0022, #1260).
# Inspects an exported .ipa (from `ios-testflight-upload.sh --dry-run`) and fails if the app links
# its own cryptography library or declares ITSAppUsesNonExemptEncryption before the decision allows it.
#
#   ./scripts/ios-ipa-crypto-inventory.sh build/testflight/<build>/export/EzkeyMobile.ipa
#
# Checks (exit 1 on any failure):
#   1. Info.plist has no ITSAppUsesNonExemptEncryption key (ADR-0022 decision 2).
#   2. No .dylib or .a is bundled.
#   3. No Mach-O defines or imports OpenSSL/BoringSSL/mbedTLS/wolfSSL/libsodium/libgcrypt symbols.
# Prints what the app does import from the OS (Security, CommonCrypto) for the record.
set -euo pipefail

IPA="${1:?usage: ios-ipa-crypto-inventory.sh <path-to-.ipa>}"
[[ -f "$IPA" ]] || { echo "ERROR: not a file: $IPA" >&2; exit 2; }

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
unzip -q "$IPA" -d "$WORK"
APP="$(ls -d "$WORK"/Payload/*.app | head -1)"
PB=/usr/libexec/PlistBuddy
FAIL=0

echo "App: $(basename "$APP")  $($PB -c 'Print :CFBundleShortVersionString' "$APP/Info.plist") ($($PB -c 'Print :CFBundleVersion' "$APP/Info.plist"))  min iOS $($PB -c 'Print :MinimumOSVersion' "$APP/Info.plist")"
echo "Frameworks: $(ls "$APP/Frameworks" 2>/dev/null | tr '\n' ' ')"

if $PB -c 'Print :ITSAppUsesNonExemptEncryption' "$APP/Info.plist" >/dev/null 2>&1; then
  echo "FAIL: ITSAppUsesNonExemptEncryption is present in Info.plist (ADR-0022: keep it absent)"; FAIL=1
else
  echo "ok   ITSAppUsesNonExemptEncryption absent"
fi

if find "$APP" \( -name '*.dylib' -o -name '*.a' \) | grep -q .; then
  echo "FAIL: bundled .dylib/.a found:"; find "$APP" \( -name '*.dylib' -o -name '*.a' \); FAIL=1
else
  echo "ok   no bundled .dylib or .a"
fi

SYM='_EVP_|_SSL_|_AES_|_RSA_|_EC_KEY|_BIO_|_OPENSSL|_mbedtls|_wolfSSL|_sodium_|_gcry_'
OS_SYM='_CCCrypt|_CCHmac|_CC_SHA|_SecKey|_SecRandom|_SecItem|_CCKeyDerivation'
while IFS= read -r -d '' f; do
  file "$f" | grep -q Mach-O || continue
  rel="${f#"$APP"/}"
  hits="$( { nm -u "$f" 2>/dev/null; nm -gU "$f" 2>/dev/null; } | grep -E -c "(^|[[:space:]])($SYM)" || true)"
  if [[ "$hits" -gt 0 ]]; then
    echo "FAIL: $rel references crypto-library symbols ($hits)"; FAIL=1
  else
    echo "ok   $rel: no crypto-library symbols; OS imports: $(nm -u "$f" 2>/dev/null | grep -E -o "($OS_SYM)[A-Za-z0-9_]*" | sort -u | tr '\n' ' ')"
  fi
done < <(find "$APP" -type f -print0)

[[ $FAIL -eq 0 ]] && echo "RESULT: pass" || { echo "RESULT: FAIL (reopen ADR-0022)"; exit 1; }
