#!/usr/bin/env bash
#
# Proxy harness for the request budget (#793, umbrella #789): proves, without Cloudflare,
# the ordering in docs/REQUEST_BUDGET.md at 1/5 scale so it runs in about a minute:
#
#   wait slice 16 s  <  proxy response_header_timeout 19 s  <  emulated Cloudflare cut 20 s
#   (real values:   80  <  95  <  100)
#
# Three checks against a stub upstream behind the pinned Caddy image:
#   1. a slice-length wait answers 200 through the proxy (what GET .../wait does at 80 s);
#   2. a stuck upstream is cut by Caddy with 504 BEFORE the emulated Cloudflare cut (not 524);
#   3. negative control: with the proxy timeout above the cut, the same stuck request exceeds
#      the cut, so the harness fails when the ordering is broken.
# The stub stands for an API: the real slice length is covered by unit tests
# (HttpRequestBudgetPropertiesTest, IntegrationApiAuthAttemptControllerTest). It also asserts that the
# reference Caddyfiles still carry response_header_timeout 95s, the value this scale mirrors.
#
# Usage (repo root, Docker + python3 + curl required): ./scripts/ops/check-request-budget-proxy.sh
#
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
COMPOSE="${REPO_ROOT}/experimental-hybrid/lightsail/docker-compose.yml"
CADDY_IMAGE="$(sed -n 's/^[[:space:]]*image:[[:space:]]*\(caddy:[^[:space:]]*\).*/\1/p' "${COMPOSE}" | head -n 1)"
[[ -n "${CADDY_IMAGE}" ]] || { echo "FAIL: no caddy image in ${COMPOSE}" >&2; exit 1; }

SLICE=16; PROXY=19; CUT=20; STUCK=30
STUB_PORT="${STUB_PORT:-18793}"; PROXY_PORT="${PROXY_PORT:-18794}"; PROXY2_PORT="${PROXY2_PORT:-18795}"

for f in experimental-hybrid/lightsail/Caddyfile.ezkey-online docker/caddy/Caddyfile ezkey-admin-ui/docker/Caddyfile; do
  grep -q 'response_header_timeout 95s' "${REPO_ROOT}/${f}" \
    || { echo "FAIL: ${f} lost response_header_timeout 95s (rescale this harness with docs/REQUEST_BUDGET.md)" >&2; exit 1; }
done

WORK="$(mktemp -d "${TMPDIR:-/tmp}/ezkey-budget-proxy.XXXXXX")"
STUB_PID=""; C1="ezkey-budget-proxy-$$-a"; C2="ezkey-budget-proxy-$$-b"
cleanup() {
  [[ -n "${STUB_PID}" ]] && kill "${STUB_PID}" 2>/dev/null || true
  docker rm -f "${C1}" "${C2}" >/dev/null 2>&1 || true
  rm -rf "${WORK}"
}
trap cleanup EXIT

cat > "${WORK}/stub.py" <<PY
import sys, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
class H(BaseHTTPRequestHandler):
    def do_GET(self):
        time.sleep(${SLICE} if self.path == "/wait" else ${STUCK})
        try:
            self.send_response(200); self.send_header("Content-Length", "2"); self.end_headers(); self.wfile.write(b"{}")
        except OSError:
            pass
    def log_message(self, *a): pass
ThreadingHTTPServer(("127.0.0.1", ${STUB_PORT}), H).serve_forever()
PY
python3 -I "${WORK}/stub.py" & STUB_PID=$!

caddyfile() { # port timeout
  cat > "${WORK}/Caddyfile.$2" <<CF
{
	admin off
	auto_https off
}
:$1 {
	reverse_proxy 127.0.0.1:${STUB_PORT} {
		transport http {
			response_header_timeout $2s
		}
	}
}
CF
}
caddyfile "${PROXY_PORT}" "${PROXY}"
caddyfile "${PROXY2_PORT}" "$((CUT + 5))"
docker run -d --rm --name "${C1}" --network host -v "${WORK}/Caddyfile.${PROXY}:/etc/caddy/Caddyfile:ro" "${CADDY_IMAGE}" >/dev/null
docker run -d --rm --name "${C2}" --network host -v "${WORK}/Caddyfile.$((CUT + 5)):/etc/caddy/Caddyfile:ro" "${CADDY_IMAGE}" >/dev/null
for p in "${PROXY_PORT}" "${PROXY2_PORT}"; do
  for _ in $(seq 1 30); do (echo > "/dev/tcp/127.0.0.1/${p}") 2>/dev/null && break; sleep 0.5; done
done

probe() { # port path -> "status seconds"
  curl -s -o /dev/null -w '%{http_code} %{time_total}' --max-time 40 "http://127.0.0.1:$1$2" || true
}
fail=0
read -r s1 t1 <<<"$(probe "${PROXY_PORT}" /wait)"
read -r s2 t2 <<<"$(probe "${PROXY_PORT}" /stuck)"
read -r s3 t3 <<<"$(probe "${PROXY2_PORT}" /stuck)"
echo "1 slice-length wait      : ${s1} in ${t1}s (expect 200)"
echo "2 stuck, proxy ${PROXY}s      : ${s2} in ${t2}s (expect 504 before ${CUT}s)"
echo "3 control, proxy $((CUT + 5))s    : ${s3} in ${t3}s (expect a response only after ${CUT}s)"

[[ "${s1}" == 200 ]] || { echo "FAIL 1: slice-length wait did not answer 200" >&2; fail=1; }
{ [[ "${s2}" == 504 ]] && awk -v t="${t2}" -v c="${CUT}" 'BEGIN{exit !(t<c)}'; } \
  || { echo "FAIL 2: stuck request was not cut by the proxy (504) before the ${CUT}s edge cut" >&2; fail=1; }
awk -v t="${t3}" -v c="${CUT}" 'BEGIN{exit !(t>=c)}' \
  || { echo "FAIL 3: control finished before the edge cut: the harness cannot detect a broken ordering" >&2; fail=1; }
[[ ${fail} -eq 0 ]] && echo "PASS: ordering slice < proxy < edge holds (scaled 1/5)"
exit ${fail}
