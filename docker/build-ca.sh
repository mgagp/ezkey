#!/bin/sh
# Runs one image-build command trusting extra CA certificates from the BuildKit secret `build_ca`.
#
# Why: some build hosts reach the internet through a TLS-intercepting egress (Claude Code cloud
# sessions; some corporate networks). apk, curl, npm and Maven inside the build container then
# reject the certificates unless they trust the interception CA (#1569).
#
# How: compose passes the PEM text of EZKEY_BUILD_CA_PEM as the secret (empty when unset).
# Dockerfile RUN steps that download mount it with `--mount=type=secret,id=build_ca` and
# mount this script with `--mount=type=bind` (never COPY), then call `build-ca <command…>`. The
# secret and this script exist only while that RUN executes; the combined bundle and truststore
# are written to a temporary directory removed on exit, so no CA lands in an image layer.
# Without the secret (Mac, Rootbeer, CI, plain `docker build`) this is exactly `exec "$@"`.
# Canon: docker/README.md § Building behind a TLS-intercepting egress.
set -eu

ca=/run/secrets/build_ca
if [ ! -s "$ca" ]; then
  exec "$@"
fi

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

# One certificate boundary per line, even when two PEM files were joined without a final newline.
extra="$tmp/extra.pem"
sed 's/-----END CERTIFICATE-----/&\n/g' "$ca" > "$extra"

# OpenSSL clients (apk, curl, wget) replace their trust with SSL_CERT_FILE: system bundle + extra.
bundle="$tmp/ca-bundle.pem"
if [ -f /etc/ssl/certs/ca-certificates.crt ]; then
  cat /etc/ssl/certs/ca-certificates.crt "$extra" > "$bundle"
else
  cat "$extra" > "$bundle"
fi
export SSL_CERT_FILE="$bundle" CURL_CA_BUNDLE="$bundle"
# Node (npm) appends to its built-in roots.
export NODE_EXTRA_CA_CERTS="$extra"

# JVM (Maven): a throwaway copy of the JDK truststore with each extra certificate imported.
if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/keytool" ] && [ -f "$JAVA_HOME/lib/security/cacerts" ]; then
  store="$tmp/cacerts"
  cp "$JAVA_HOME/lib/security/cacerts" "$store"
  awk -v dir="$tmp" '/-----BEGIN CERTIFICATE-----/ { n++; f = dir "/extra-" n ".pem" } f { print > f } /-----END CERTIFICATE-----/ { close(f); f = "" }' "$extra"
  for cert in "$tmp"/extra-*.pem; do
    [ -f "$cert" ] || continue
    "$JAVA_HOME/bin/keytool" -importcert -noprompt -storepass changeit -keystore "$store" \
      -alias "build-ca-$(basename "$cert" .pem)" -file "$cert" >/dev/null
  done
  export MAVEN_OPTS="${MAVEN_OPTS:-} -Djavax.net.ssl.trustStore=$store -Djavax.net.ssl.trustStorePassword=changeit"
fi

"$@"
