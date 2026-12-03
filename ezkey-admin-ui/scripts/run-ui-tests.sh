#!/bin/bash

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"

UI_URL_EXPLICIT=0
if [ -n "${EZKEY_ADMIN_UI_URL:-}" ]; then
  UI_URL_EXPLICIT=1
fi
ADMIN_UI_URL="${EZKEY_ADMIN_UI_URL:-http://127.0.0.1:4173}"
DEMO_DEVICE_URL="${EZKEY_DEMO_DEVICE_URL:-http://127.0.0.1:8083}"
RESULTS_DIR="${EZKEY_BROWSER_TEST_RESULTS_DIR:-$ROOT_DIR/test-results/browser}"
SKIP_WEBSERVER="${PLAYWRIGHT_SKIP_WEBSERVER:-0}"
PLAYWRIGHT_ARGS=()

while [ $# -gt 0 ]; do
  case "$1" in
    --headed)
      export PLAYWRIGHT_HEADED=1
      shift
      ;;
    --capture-video)
      export PLAYWRIGHT_CAPTURE_VIDEO=1
      shift
      ;;
    --skip-webserver)
      SKIP_WEBSERVER=1
      shift
      ;;
    --ui-url)
      ADMIN_UI_URL="$2"
      UI_URL_EXPLICIT=1
      shift 2
      ;;
    --demo-device-url)
      DEMO_DEVICE_URL="$2"
      shift 2
      ;;
    --results-dir)
      RESULTS_DIR="$2"
      shift 2
      ;;
    --grep)
      PLAYWRIGHT_ARGS+=("--grep" "$2")
      shift 2
      ;;
    *)
      PLAYWRIGHT_ARGS+=("$1")
      shift
      ;;
  esac
done

# True when url is a Vite dev server (index.html references /@vite/client).
vite_dev_serves() {
  node -e '
    const url = process.argv[1];
    const ac = new AbortController();
    const timer = setTimeout(() => ac.abort(), 2000);
    fetch(url, { signal: ac.signal })
      .then(async (response) => {
        const body = await response.text();
        clearTimeout(timer);
        process.exit(body.includes("/@vite/client") ? 0 : 1);
      })
      .catch(() => {
        clearTimeout(timer);
        process.exit(1);
      });
  ' "$1" >/dev/null 2>&1
}

# Vite 8.4 refuses a second dev process for the same project even on another
# port. The quality-gate webServer uses :4173; an ambient `npm run dev` on
# :5173 aborted Playwright with 0 tests (#1644). Point the suite at that
# server and let reuseExistingServer skip starting another. Leave it running.
if [ "$UI_URL_EXPLICIT" -eq 0 ] && [ "$SKIP_WEBSERVER" != "1" ]; then
  if ! vite_dev_serves "http://127.0.0.1:4173/" && ! vite_dev_serves "http://localhost:4173/"; then
    for ambient in "http://127.0.0.1:5173/" "http://localhost:5173/"; do
      if vite_dev_serves "$ambient"; then
        ADMIN_UI_URL="${ambient%/}"
        echo "Reusing ambient Vite at ${ADMIN_UI_URL} (Vite 8.4 project lock; leaving the dev server running)."
        break
      fi
    done
  fi
fi

mkdir -p "$RESULTS_DIR"

export EZKEY_ADMIN_UI_URL="$ADMIN_UI_URL"
export EZKEY_DEMO_DEVICE_URL="$DEMO_DEVICE_URL"
export PLAYWRIGHT_SKIP_WEBSERVER="$SKIP_WEBSERVER"

cat > "$RESULTS_DIR/run-info.txt" <<EOF
Admin UI URL: $EZKEY_ADMIN_UI_URL
Demo Device URL: $EZKEY_DEMO_DEVICE_URL
Skip web server: $PLAYWRIGHT_SKIP_WEBSERVER
Headed mode: ${PLAYWRIGHT_HEADED:-0}
Capture video: ${PLAYWRIGHT_CAPTURE_VIDEO:-0}
EOF

cd "$ROOT_DIR"

# Playwright npm package does not download browser binaries on `npm install`.
# After a fresh clone or @playwright/test bump, Chromium must be installed once locally.
echo "Ensuring Playwright Chromium is installed..."
npm run test:browser:install

# Bash 3.2 (macOS /bin/bash) treats an empty array as unbound under `set -u`.
npm run test:browser -- ${PLAYWRIGHT_ARGS[@]+"${PLAYWRIGHT_ARGS[@]}"} 2>&1 | tee "$RESULTS_DIR/summary.txt"
