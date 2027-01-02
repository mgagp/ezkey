#!/bin/bash
# Checks for the opt-in lab HTTPS stack (#2005, milestone H1). Guide: docs/LAB_HTTPS.md.
#
# Usage: lab-https.sh preflight | verify
#   preflight: the operator's CA and leaf are usable and unchanged. Changes nothing.
#              clean-start.sh and start.sh run it with --lab-https, before they touch the stack.
#   verify:    the running stack answers on the four origins with TLS 1.3 only, and no direct
#              business port is left open.
#
# EZKEY_LAB_HTTPS_DIR (default ~/.ezkey-lab-https), outside any Git repository:
#   ca/rootCA.pem, ca/rootCA-key.pem   mkcert CAROOT. Never mounted in a container.
#   root.sha256                        fingerprint the operator approved
#   leaf/leaf.pem, leaf/leaf-key.pem   the only files Caddy receives

set -euo pipefail

NAMES=(admin login device auth)
DOMAIN="ezkey.test"
PORT=8443
LAB_DIR="${EZKEY_LAB_HTTPS_DIR:-${HOME}/.ezkey-lab-https}"
ROOT="${LAB_DIR}/ca/rootCA.pem"
LEAF="${LAB_DIR}/leaf/leaf.pem"
KEY="${LAB_DIR}/leaf/leaf-key.pem"
PIN="${LAB_DIR}/root.sha256"
FAILED=0

ok() { echo "  ✅ $1"; }
bad() {
    echo "  ❌ $1" >&2
    FAILED=1
}

fingerprint() { openssl x509 -in "$1" -noout -fingerprint -sha256 | sed 's/.*=//' | tr -d ':\r' | tr 'A-F' 'a-f'; }

preflight() {
    local f name pinned actual
    echo "Lab HTTPS preflight: ${LAB_DIR}"
    # Both would be found out after clean-start.sh has removed the volumes.
    [[ "${LAB_DIR}" =~ ^(/|[A-Za-z]:) ]] || bad "EZKEY_LAB_HTTPS_DIR must be an absolute path"
    if [[ "${EZKEY_ENABLE_JMX:-}" =~ ^(1|true)$ ]] || [[ "${EZKEY_ENABLE_JAVA_MELODY:-}" =~ ^(1|true)$ ]]; then
        bad "JMX and JavaMelody publish direct ports: unset EZKEY_ENABLE_JMX and EZKEY_ENABLE_JAVA_MELODY"
    fi
    for f in "${ROOT}" "${PIN}" "${LEAF}" "${KEY}"; do
        [ -f "${f}" ] || bad "missing ${f}"
    done
    [ "${FAILED}" -eq 0 ] || return 0

    if git -C "${LAB_DIR}" rev-parse --is-inside-work-tree >/dev/null 2>&1; then
        bad "the lab directory is inside a Git repository: move it out"
    fi
    if [ -n "$(find "${LAB_DIR}/leaf" -iname '*rootCA*' -print -quit)" ]; then
        bad "CA material found in leaf/: keep it in ca/ only"
    fi

    pinned="$(tr -d ': \r\n' <"${PIN}" | tr 'A-F' 'a-f')"
    actual="$(fingerprint "${ROOT}")"
    if [[ "${pinned}" =~ ^[0-9a-f]{64}$ ]] && [ "${pinned}" = "${actual}" ]; then
        ok "CA is the approved one (${actual})"
    else
        bad "CA fingerprint is ${actual}, root.sha256 says '${pinned}': stop and find out why"
    fi

    # Purpose, chain, validity and name in one check, against this root only.
    for name in "${NAMES[@]}"; do
        if openssl verify -no-CAfile -no-CApath -no-CAstore -CAfile "${ROOT}" -purpose sslserver \
            -verify_hostname "${name}.${DOMAIN}" "${LEAF}" >/dev/null 2>&1; then
            ok "leaf valid for ${name}.${DOMAIN}"
        else
            bad "leaf not valid for ${name}.${DOMAIN} (name, issuer or dates): issue a new leaf"
        fi
    done
    openssl x509 -in "${LEAF}" -noout -checkend 172800 >/dev/null || bad "leaf expires within two days: issue a new leaf"

    if [ "$(openssl x509 -in "${LEAF}" -noout -pubkey)" = "$(openssl pkey -in "${KEY}" -pubout 2>/dev/null)" ]; then
        ok "leaf key matches"
    else
        bad "leaf-key.pem does not match leaf.pem"
    fi
}

# handshake <server name> <s_client options...>: succeeds only on a verified handshake.
handshake() {
    local name="$1"
    shift
    openssl s_client -connect "127.0.0.1:${PORT}" -servername "${name}" -verify_hostname "${name}" \
        -verify_return_error -no-CAfile -no-CApath -no-CAstore -CAfile "${ROOT}" "$@" </dev/null 2>&1
}

# status <name> <path>: HTTP status over a verified TLS 1.3 connection (independent of curl's backend).
status() {
    printf 'GET %s HTTP/1.1\r\nHost: %s:%s\r\nConnection: close\r\n\r\n' "$2" "$1.${DOMAIN}" "${PORT}" |
        openssl s_client -connect "127.0.0.1:${PORT}" -servername "$1.${DOMAIN}" \
            -verify_hostname "$1.${DOMAIN}" -verify_return_error -no-CAfile -no-CApath -no-CAstore \
            -CAfile "${ROOT}" -tls1_3 -quiet -ign_eof 2>/dev/null |
        sed -n '1s/^HTTP\/1\.1 \([0-9]*\).*/\1/p'
}

expect_status() {
    local got
    got="$(status "$1" "$2" || true)"
    if [ "${got}" = "$3" ]; then
        ok "https://$1.${DOMAIN}:${PORT}$2 → $3"
    else
        bad "https://$1.${DOMAIN}:${PORT}$2 → '${got}', expected $3"
    fi
}

verify() {
    local name port out
    echo "Lab HTTPS verification: 127.0.0.1:${PORT}"
    for name in "${NAMES[@]}"; do
        out="$(handshake "${name}.${DOMAIN}" -tls1_3 || true)"
        if grep -q 'Verify return code: 0 (ok)' <<<"${out}" && grep -q 'TLSv1.3' <<<"${out}"; then
            ok "${name}: TLS 1.3, verified"
        else
            bad "${name}: no verified TLS 1.3 connection"
        fi
        # The server must send the refusal: a local client error is not evidence.
        out="$(handshake "${name}.${DOMAIN}" -tls1_2 || true)"
        if grep -qi 'alert protocol version' <<<"${out}"; then
            ok "${name}: TLS 1.2 refused by the server"
        else
            bad "${name}: no TLS 1.2 refusal seen from the server"
        fi
    done

    expect_status admin / 200
    expect_status admin /api/v1/public/instance-info 200
    expect_status auth /api/v1/public/instance-info 200
    expect_status login /healthz 200
    expect_status device /phone 200
    for name in "${NAMES[@]}"; do
        expect_status "${name}" /actuator/health 404
        expect_status "${name}" /api-docs 404
    done

    # Business ports of the ordinary stack, direct and through its API proxy.
    # Probed together: a refused connection takes about two seconds on Windows.
    local open
    open="$(
        for port in 5432 7080 8080 8082 8083 9080 9090 17080 18080 19080; do
            (if (exec 3<>"/dev/tcp/127.0.0.1/${port}") 2>/dev/null; then echo "${port}"; fi) &
        done
        wait
    )"
    if [ -z "${open}" ]; then
        ok "no direct business port open"
    else
        bad "open, a direct way around Caddy: $(tr '\n' ' ' <<<"${open}")"
    fi
}

[[ "$(openssl version 2>/dev/null)" =~ ^OpenSSL\ [3-9] ]] || {
    echo "❌ OpenSSL 3 or later is required (found: $(openssl version 2>/dev/null || echo none))" >&2
    exit 1
}
case "${1:-}" in
    preflight) preflight ;;
    verify) verify ;;
    *)
        echo "Usage: $0 preflight | verify" >&2
        exit 2
        ;;
esac
if [ "${FAILED}" -ne 0 ]; then
    echo "❌ Lab HTTPS $1 failed. See docs/LAB_HTTPS.md." >&2
    exit 1
fi
echo "✅ Lab HTTPS $1 passed"
