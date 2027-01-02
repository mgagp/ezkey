#!/bin/bash
# The lab HTTPS preflight must stop on a bad CA, leaf or key (#2005). Throwaway certificates, no Docker.
# Usage: ./docker/lab-https.test.sh
set -euo pipefail
export MSYS_NO_PATHCONV=1

SCRIPT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/lab-https.sh"
WORK="$(mktemp -d)"
trap 'rm -rf "${WORK}"' EXIT
# Windows programs (openssl) need a drive path once path conversion is off.
if command -v cygpath >/dev/null 2>&1; then WORK="$(cygpath -m "${WORK}")"; fi
NAMES="DNS:admin.ezkey.test,DNS:login.ezkey.test,DNS:device.ezkey.test,DNS:auth.ezkey.test"
FAILED=0

make_ca() {
    openssl req -x509 -newkey rsa:2048 -nodes -days 30 -subj "/O=lab-https test" \
        -addext "keyUsage=critical,keyCertSign" -keyout "$1/rootCA-key.pem" -out "$1/rootCA.pem" 2>/dev/null
}
# make_leaf <ca dir> <SANs> <days>
make_leaf() {
    printf 'subjectAltName=%s\nextendedKeyUsage=serverAuth\n' "$2" >"${WORK}/ext"
    openssl req -newkey rsa:2048 -nodes -subj "/O=lab-https leaf" \
        -keyout "${LAB}/leaf/leaf-key.pem" -out "${WORK}/csr" 2>/dev/null
    openssl x509 -req -in "${WORK}/csr" -CA "$1/rootCA.pem" -CAkey "$1/rootCA-key.pem" -days "$3" \
        -extfile "${WORK}/ext" -out "${LAB}/leaf/leaf.pem" 2>/dev/null
}
fresh() {
    LAB="${WORK}/lab"
    rm -rf "${LAB}"
    mkdir -p "${LAB}/ca" "${LAB}/leaf"
    cp "${WORK}/ca/"* "${LAB}/ca/"
    openssl x509 -in "${LAB}/ca/rootCA.pem" -noout -fingerprint -sha256 | sed 's/.*=//' >"${LAB}/root.sha256"
    make_leaf "${LAB}/ca" "${NAMES}" 10
}
# expect <description> <expected exit code> <text the output must contain>
expect() {
    local out rc=0
    out="$(EZKEY_LAB_HTTPS_DIR="${LAB}" bash "${SCRIPT}" preflight 2>&1)" || rc=$?
    if [ "${rc}" -eq "$2" ] && grep -qF "$3" <<<"${out}"; then
        echo "PASS: $1"
    else
        echo "FAIL: $1 (exit ${rc})" >&2
        echo "${out}" >&2
        FAILED=1
    fi
}

mkdir -p "${WORK}/ca" "${WORK}/other"
make_ca "${WORK}/ca"
make_ca "${WORK}/other"

fresh
expect "valid CA and leaf" 0 "preflight passed"
EZKEY_ENABLE_JMX=true expect "JMX left in the environment" 1 "publish direct ports"
LAB="relative/lab" expect "relative directory" 1 "must be an absolute path"
rm "${LAB}/leaf/leaf.pem"
expect "missing leaf" 1 "missing"
fresh
cp "${WORK}/other/"* "${LAB}/ca/"
expect "CA replaced" 1 "stop and find out why"
fresh
make_leaf "${WORK}/other" "${NAMES}" 10
expect "leaf from another CA" 1 "leaf not valid for admin.ezkey.test"
make_leaf "${LAB}/ca" "${NAMES%,*}" 10
expect "leaf without one of the names" 1 "leaf not valid for auth.ezkey.test"
make_leaf "${LAB}/ca" "${NAMES}" 1
expect "leaf about to expire" 1 "leaf expires within two days"
fresh
cp "${WORK}/other/rootCA-key.pem" "${LAB}/leaf/leaf-key.pem"
expect "key of another certificate" 1 "does not match"
fresh
cp "${LAB}/ca/rootCA-key.pem" "${LAB}/leaf/"
expect "CA key next to the leaf" 1 "CA material found"

exit "${FAILED}"
