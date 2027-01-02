#!/bin/bash
# Ezkey Tests - Clean Start Script
#
# Performs a clean startup of the Docker stack for testing:
# 1. Stops Docker Compose stack including volumes
# 2. Cleans test state files in .ezkey-test directory
# 3. Generates master encryption key
# 4. Starts Docker Compose stack with test profiles (relaxed HTTP/API-key rate limits; audit-chain heartbeat supervision matches docker defaults)
# 5. Extracts bootstrap credentials
# 6. Initializes admin token
#
# Usage: ./clean-start.sh [--ha] [--mvn-bootstrap] [--no-proxy] [--with-proxy] [--lab-https] [--jmx] [--with-java-melody] [--prod-safe] [--runtime=integrity|base]
#   --ha: Use HA stack with 2 instances of each API behind HAProxy load balancers
#   --mvn-bootstrap: Enable Maven-based bootstrap steps (default: disabled, Docker bootstrap-init handles this)
#   --no-proxy: Do not start Caddy in front of APIs (default: Caddy is enabled for prod-like security headers on the proxy path)
#   --with-proxy: Same as default — Caddy reverse proxy; EZKEY_TRUSTED_PROXIES set so tests can use ports 19080/18080/17080 (trusted proxy path)
#   --lab-https: Opt-in lab stack on https://*.ezkey.test:8443, no direct business port (docs/LAB_HTTPS.md)
#   --jmx: Enable JMX port publishing for VisualVM (DEV ONLY; unauthenticated, non-SSL)
#   --with-java-melody: Enable JavaMelody collector (DEV / troubleshooting; UI on http://localhost:8088)
#   --prod-safe: Start using production-safe Spring profile only (docker). Disables docker-dev and docker-test.
#   --runtime=integrity|base: Product runtime profile (default integrity). base = MFA crypto on, audit-integrity monitoring off.
#                             Same as EZKEY_RUNTIME_PROFILE=base (also usable on Lightsail .env).
#
# Prerequisites:
#   - Docker and Docker Compose installed and running
#   - Maven installed (only if --mvn-bootstrap is used)
#   - Scripts must be run from ezkey-tests directory
#   - If using --ha: HA stack will be started (for testing ShedLock distributed locking)

set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
DOCKER_DIR="${PROJECT_ROOT}/docker"
TEST_STATE_DIR="${SCRIPT_DIR}/.ezkey-test"
HA_MODE=""
MVN_BOOTSTRAP=""
# Default: include Caddy (docker-compose.with-proxy.yml) so the dev stack matches security-hardened proxy behavior.
WITH_PROXY="--with-proxy"
LAB_HTTPS=""
ENABLE_JMX=""
ENABLE_JAVA_MELODY=""
PROD_SAFE=""
SPRING_PROFILES=""
# Product runtime profile: integrity (default) or base (opt-in). Flag overrides env when set.
RUNTIME_PROFILE_FLAG=""

# Parse flags
for arg in "$@"; do
    case "$arg" in
        --ha)
            HA_MODE="--ha"
            ;;
        --mvn-bootstrap)
            MVN_BOOTSTRAP="true"
            ;;
        --with-proxy)
            WITH_PROXY="--with-proxy"
            ;;
        --no-proxy)
            WITH_PROXY=""
            ;;
        --lab-https)
            LAB_HTTPS="true"
            WITH_PROXY="--lab-https"
            ;;
        --jmx)
            ENABLE_JMX="true"
            ;;
        --with-java-melody)
            ENABLE_JAVA_MELODY="true"
            ;;
        --prod-safe)
            PROD_SAFE="true"
            ;;
        --runtime=*)
            RUNTIME_PROFILE_FLAG="${arg#--runtime=}"
            ;;
        --runtime)
            echo "Use --runtime=base or --runtime=integrity (equals form required)"
            exit 1
            ;;
        *)
            echo "Unknown option: $arg"
            echo "Usage: ./clean-start.sh [--ha] [--mvn-bootstrap] [--no-proxy] [--with-proxy] [--lab-https] [--jmx] [--with-java-melody] [--prod-safe] [--runtime=integrity|base]"
            exit 1
            ;;
    esac
done

if [ -n "$LAB_HTTPS" ]; then
    if [ "$WITH_PROXY" != "--lab-https" ] || [ -n "${HA_MODE}${MVN_BOOTSTRAP}${ENABLE_JMX}${ENABLE_JAVA_MELODY}" ]; then
        echo "--lab-https only combines with --prod-safe and --runtime"
        exit 1
    fi
    # Before step 1 removes any volume.
    "${DOCKER_DIR}/lab-https.sh" preflight || exit 1
fi

# Compute Spring profiles for Docker startup.
# Defaults:
# - docker: base production-like docker profile (required for bootstrap export configuration)
# - docker-dev: local diagnostics (Actuator exposed on management ports)
# - docker-test: permissive test mode (rate limiting disabled)
# Base appends docker-base last via docker/runtime-profile.sh (not ops language — product key is --runtime / EZKEY_RUNTIME_PROFILE).
if [ -n "$PROD_SAFE" ]; then
    SPRING_PROFILES="docker"
    export EZKEY_RUNTIME_REQUIRE_RATE_LIMITS=true
else
    SPRING_PROFILES="docker,docker-dev,docker-test"
    export EZKEY_RUNTIME_REQUIRE_RATE_LIMITS=false
fi

if [ -n "$RUNTIME_PROFILE_FLAG" ]; then
    export EZKEY_RUNTIME_PROFILE="$RUNTIME_PROFILE_FLAG"
fi

# Resolve product runtime profile → may append docker-base to SPRING_PROFILES.
# shellcheck source=../docker/runtime-profile.sh
source "${DOCKER_DIR}/runtime-profile.sh"
export SPRING_PROFILES_ACTIVE="${SPRING_PROFILES}"
resolve_ezkey_runtime_profile || exit 1
SPRING_PROFILES="${SPRING_PROFILES_ACTIVE}"

# Export JMX flag so docker/start.sh can include JMX override.
if [ -n "$ENABLE_JMX" ]; then
    export EZKEY_ENABLE_JMX=true
fi

# Export JavaMelody flag so docker/start.sh and start-ha.sh include the collector overlay.
if [ -n "$ENABLE_JAVA_MELODY" ]; then
    export EZKEY_ENABLE_JAVA_MELODY=true
fi

echo "=========================================="
echo "  Ezkey Tests - Clean Start"
echo "=========================================="
echo ""

# Step 1: Stop Docker Compose stack including volumes
if [ -n "$HA_MODE" ]; then
    echo "Step 1/7: Stopping Docker Compose HA stack (including volumes)..."
    COMPOSE_FILE="${DOCKER_DIR}/docker-compose.ha.yml"
    COMPOSE_EXTRA=""
    if [ -f "${DOCKER_DIR}/docker-compose.ha.docker-dev.yml" ]; then
        COMPOSE_EXTRA="${COMPOSE_EXTRA} -f ${DOCKER_DIR}/docker-compose.ha.docker-dev.yml"
    fi
    if [ -f "${DOCKER_DIR}/docker-compose.ha.javamelody.yml" ]; then
        COMPOSE_EXTRA="${COMPOSE_EXTRA} -f ${DOCKER_DIR}/docker-compose.ha.javamelody.yml"
    fi
else
    echo "Step 1/7: Stopping Docker Compose stack (including volumes)..."
    COMPOSE_FILE="${DOCKER_DIR}/docker-compose.yml"
    # Include with-proxy override so Caddy is torn down if it was running
    COMPOSE_EXTRA="-f ${DOCKER_DIR}/docker-compose.with-proxy.yml"
    if [ -f "${DOCKER_DIR}/docker-compose.javamelody.yml" ]; then
        COMPOSE_EXTRA="${COMPOSE_EXTRA} -f ${DOCKER_DIR}/docker-compose.javamelody.yml"
    fi
fi
cd "${PROJECT_ROOT}"

# Determine docker compose command
if docker compose version > /dev/null 2>&1; then
    DOCKER_COMPOSE="docker compose"
else
    DOCKER_COMPOSE="docker-compose"
fi

# Stop and remove containers, networks, and volumes
# Try both compose files to ensure cleanup
if [ -f "${COMPOSE_FILE}" ]; then
    echo "  Stopping containers..."
    ${DOCKER_COMPOSE} -f "${COMPOSE_FILE}" ${COMPOSE_EXTRA} down -v --remove-orphans 2>/dev/null || {
        echo "  ⚠️  Warning: Some containers may not have been running"
    }
    echo "  ✅ Docker stack stopped and volumes removed"
else
    echo "  ⚠️  Warning: ${COMPOSE_FILE} not found"
fi

# Also try to stop the other compose files if they exist (for cleanup).
# Include JavaMelody overlays so host port 8088 is released when switching stacks.
if [ -n "$HA_MODE" ]; then
    # Stop standard stack (and with-proxy + JavaMelody collector) if running
    if [ -f "${DOCKER_DIR}/docker-compose.yml" ]; then
        STANDARD_DOWN_ARGS="-f ${DOCKER_DIR}/docker-compose.yml -f ${DOCKER_DIR}/docker-compose.with-proxy.yml"
        if [ -f "${DOCKER_DIR}/docker-compose.javamelody.yml" ]; then
            STANDARD_DOWN_ARGS="${STANDARD_DOWN_ARGS} -f ${DOCKER_DIR}/docker-compose.javamelody.yml"
        fi
        ${DOCKER_COMPOSE} ${STANDARD_DOWN_ARGS} down -v --remove-orphans 2>/dev/null || true
    fi
else
    # Stop HA stack (and HA JavaMelody collector) if running
    HA_COMPOSE_FILE="${DOCKER_DIR}/docker-compose.ha.yml"
    if [ -f "${HA_COMPOSE_FILE}" ] && [ "${COMPOSE_FILE}" != "${HA_COMPOSE_FILE}" ]; then
        HA_DOWN_ARGS="-f ${HA_COMPOSE_FILE}"
        if [ -f "${DOCKER_DIR}/docker-compose.ha.javamelody.yml" ]; then
            HA_DOWN_ARGS="${HA_DOWN_ARGS} -f ${DOCKER_DIR}/docker-compose.ha.javamelody.yml"
        fi
        ${DOCKER_COMPOSE} ${HA_DOWN_ARGS} down -v --remove-orphans 2>/dev/null || true
    fi
fi
# Shared host port 8088: drop either collector name if a previous project left it running.
docker rm -f ezkey-javamelody-collector ezkey-javamelody-collector-ha >/dev/null 2>&1 || true

echo ""

# Step 2: Clean test state files
echo "Step 2/7: Cleaning test state files..."
cd "${SCRIPT_DIR}"

if [ -d "${TEST_STATE_DIR}" ]; then
    echo "  Removing files in ${TEST_STATE_DIR}..."
    rm -f "${TEST_STATE_DIR}/admin-token.json" 2>/dev/null || true
    rm -f "${TEST_STATE_DIR}/bootstrap-credentials.json" 2>/dev/null || true
    rm -f "${TEST_STATE_DIR}/device-credentials.json" 2>/dev/null || true
    rm -f "${TEST_STATE_DIR}"/tenant-admin-*-device-credentials.json 2>/dev/null || true
    rm -f "${TEST_STATE_DIR}"/tenant-admin-*-token.json 2>/dev/null || true
    echo "  ✅ Test state files cleaned (including tenant admin credentials)"
else
    echo "  Creating test state directory..."
    mkdir -p "${TEST_STATE_DIR}"
    echo "  ✅ Test state directory created"
fi

echo ""

# Step 3: Generate master encryption key
if [ -n "$HA_MODE" ]; then
    echo "Step 3/7: Generating master encryption key (HA mode)..."
else
    echo "Step 3/7: Generating master encryption key..."
fi
cd "${PROJECT_ROOT}"

if [ -f "${DOCKER_DIR}/generate-encryption-keys.sh" ]; then
    if [ -n "$HA_MODE" ]; then
        # For HA mode, use HA volume name (shared between instances)
        bash "${DOCKER_DIR}/generate-encryption-keys.sh" --ha --force
    else
        bash "${DOCKER_DIR}/generate-encryption-keys.sh" --force
    fi
    echo "  ✅ Master key generated"
else
    echo "  ❌ Error: generate-encryption-keys.sh not found at ${DOCKER_DIR}/generate-encryption-keys.sh"
    exit 1
fi

echo ""

# Claude Code cloud sessions: seed the image build's Maven cache (BuildKit id=maven-cache) from the
# host repository that ./scripts/build.sh filled, as CI ha-smoke does (#1475, #1569). The image then
# downloads only what the host build never needed instead of the whole tree. Same script as CI;
# fail-open (no host repository: notice, then the build downloads as before).
if [ "${CLAUDE_CODE_REMOTE:-}" = "true" ]; then
    echo "Cloud session: seeding the image build's Maven cache from the host repository..."
    bash "${PROJECT_ROOT}/scripts/ci-seed-docker-maven-cache.sh" \
        || echo "  ⚠️  Seeding failed; the image build will download from Maven Central."
    echo ""
fi

# Step 4: Start Docker Compose stack with test profiles
if [ -n "$HA_MODE" ]; then
    echo "Step 4/7: Starting Docker Compose HA stack with profiles (${SPRING_PROFILES})..."
    echo "  HA mode: 2x admin-api, 2x auth-api, 2x integration-api behind HAProxy"
elif [ -n "$LAB_HTTPS" ]; then
    echo "Step 4/7: Starting Docker Compose stack with profiles (${SPRING_PROFILES}) - lab HTTPS..."
elif [ -n "$WITH_PROXY" ]; then
    echo "Step 4/7: Starting Docker Compose stack with profiles (${SPRING_PROFILES}) - Caddy reverse proxy..."
else
    echo "Step 4/7: Starting Docker Compose stack with profiles (${SPRING_PROFILES})..."
fi
cd "${PROJECT_ROOT}"

if [ -n "$HA_MODE" ]; then
    # Use HA start script
    if [ -f "${DOCKER_DIR}/start-ha.sh" ]; then
        echo "  Starting HA stack with SPRING_PROFILES_ACTIVE=${SPRING_PROFILES}..."
        SPRING_PROFILES_ACTIVE="${SPRING_PROFILES}" bash "${DOCKER_DIR}/start-ha.sh"
        echo "  ✅ Docker HA stack started"
    else
        echo "  ❌ Error: start-ha.sh not found at ${DOCKER_DIR}/start-ha.sh"
        exit 1
    fi
elif [ -f "${DOCKER_DIR}/start.sh" ]; then
    echo "  Starting stack with SPRING_PROFILES_ACTIVE=${SPRING_PROFILES}..."
    SPRING_PROFILES_ACTIVE="${SPRING_PROFILES}" bash "${DOCKER_DIR}/start.sh" ${WITH_PROXY}
    echo "  ✅ Docker stack started"
else
    echo "  ❌ Error: start.sh not found at ${DOCKER_DIR}/start.sh"
    exit 1
fi

echo ""

# Step 5-7: Maven-based bootstrap (optional, disabled by default)
if [ -n "$MVN_BOOTSTRAP" ]; then
    echo "Step 5/7: Installing project and dependencies..."
    cd "${PROJECT_ROOT}"

    echo "  Installing ezkey-admin-api and ezkey-auth-api (required for original classifier JARs)..."
    if mvn clean install -pl ezkey-admin-api,ezkey-auth-api -am -DskipTests -q; then
        echo "  ✅ Admin API and Auth API installed successfully"
    else
        echo "  ❌ Error: Failed to install Admin API and Auth API"
        echo "  Check logs above for details"
        exit 1
    fi

    echo "  Compiling ezkey-tests module..."
    if mvn clean compile test-compile -pl ezkey-tests -am -q; then
        echo "  ✅ Project compiled successfully"
    else
        echo "  ❌ Error: Failed to compile project"
        echo "  Check logs above for details"
        exit 1
    fi

    echo ""

    echo "Step 6/7: Extracting bootstrap credentials..."
    cd "${PROJECT_ROOT}"

    echo "  Running BootstrapCredentialsExtractionTest..."
    if mvn test -pl ezkey-tests -Dtest=BootstrapCredentialsExtractionTest -q; then
        echo "  ✅ Bootstrap credentials extracted"
    else
        echo "  ❌ Error: Failed to extract bootstrap credentials"
        echo "  Check logs above for details"
        exit 1
    fi

    echo ""

    echo "Step 7/7: Initializing admin token..."
    cd "${PROJECT_ROOT}"

    echo "  Running AdminTokenCreationTest..."
    if mvn test -pl ezkey-tests -Dtest=AdminTokenCreationTest -q; then
        echo "  ✅ Admin token initialized"
    else
        echo "  ❌ Error: Failed to initialize admin token"
        echo "  Check logs above for details"
        exit 1
    fi

    echo ""
else
    echo "Step 5/7: Skipping Maven-based bootstrap (Docker bootstrap-init handles this)"
    echo "  ✅ Bootstrap handled by Docker bootstrap-init container"
    echo ""
fi

echo ""
echo "=========================================="
echo "  ✅ Clean Start Complete!"
echo "=========================================="
echo ""
echo "📋 Stack Status:"
echo "  - Runtime profile: ${EZKEY_RUNTIME_PROFILE:-integrity} (product key; Spring may include docker-base under base)"
if [ -n "$HA_MODE" ]; then
    echo "  - Docker stack: Running HA mode with profiles (${SPRING_PROFILES})"
    echo "  - Instances: 2x admin-api, 2x auth-api, 2x integration-api behind HAProxy"
    echo "  - Admin API: http://localhost:9080 (via HAProxy)"
    echo "  - Auth API: http://localhost:8080 (via HAProxy)"
    echo "  - Integration API: http://localhost:7080 (via HAProxy)"
    echo "  - Crypto API: http://localhost:9090"
    echo "  - Demo Device: http://localhost:8083"
    echo "  - HAProxy Stats: http://localhost:9081/stats (Admin), http://localhost:8085/stats (Auth), http://localhost:7081/stats (Integration)"
elif [ -n "$LAB_HTTPS" ]; then
    echo "  - Docker stack: Running with profiles (${SPRING_PROFILES}), lab HTTPS only (docs/LAB_HTTPS.md)"
    echo "  - Admin UI: https://admin.ezkey.test:8443"
    echo "  - Check again: ./docker/lab-https.sh verify"
elif [ -n "$WITH_PROXY" ]; then
    echo "  - Docker stack: Running with profiles (${SPRING_PROFILES}) (Caddy reverse proxy)"
    echo "  - Admin API (via Caddy): http://localhost:19080"
    echo "  - Auth API (via Caddy):  http://localhost:18080"
    echo "  - Integration API (via Caddy): http://localhost:17080"
    echo "  - Direct ports still available: Admin 9080, Auth 8080, Integration API 7080"
else
    echo "  - Docker stack: Running with profiles (${SPRING_PROFILES})"
fi
if [ -n "$ENABLE_JAVA_MELODY" ]; then
    echo "  - JavaMelody collector: http://localhost:8088 (opt-in troubleshooting UI)"
fi
if [ -n "$MVN_BOOTSTRAP" ]; then
    echo "  - Bootstrap credentials: Extracted to .ezkey-test/bootstrap-credentials.json"
    echo "  - Admin token: Created and saved to .ezkey-test/admin-token.json"
else
    echo "  - Bootstrap: Handled automatically by Docker bootstrap-init container"
    echo "  - Demo-device: Pre-seeded and ready for use"
fi
if [ -n "$LAB_HTTPS" ]; then
    # The test suites below use the direct HTTP ports, which this stack does not publish.
    exit 0
fi
echo ""
echo "🧪 Next Steps - Running Tests:"
echo ""
echo "  Default (fast tests only - excludes slow, time-dependent):"
echo "    mvn test -pl ezkey-tests"
echo "    Use case: CI on every commit, quick local validation"
echo ""
echo "  All tests (full validation before release):"
echo "    mvn test -pl ezkey-tests -P all-tests"
echo "    Use case: Complete test suite, pre-release validation"
echo ""
echo "  Slow tests only (nightly builds):"
echo "    mvn test -pl ezkey-tests -P slow-tests"
echo "    Use case: Nightly builds, comprehensive validation"
echo ""
echo "  Smoke tests only (quick sanity check):"
echo "    mvn test -pl ezkey-tests -P smoke-tests"
echo "    Use case: Quick validation, post-deployment check"
echo ""
echo "  Specific test class:"
echo "    mvn test -pl ezkey-tests -Dtest=TestClassName"
echo ""
echo "  Ad-hoc filtering (by test groups):"
echo "    mvn test -pl ezkey-tests -Dgroups=encryption"
echo "    mvn test -pl ezkey-tests -DexcludedGroups=time-dependent"
echo ""
echo "💡 Useful Commands:"
if [ -n "$HA_MODE" ]; then
    echo "  - View logs: cd ../docker && ./manage-ha.sh logs"
    echo "  - View instance logs: cd ../docker && ./manage-ha.sh logs admin-api-1"
    echo "  - Stop stack: cd ../docker && ./manage-ha.sh stop"
    echo "  - View status: cd ../docker && ./manage-ha.sh status"
    echo "  - Check HAProxy stats: curl http://localhost:9081/stats"
    echo "  - Start standard stack: ./clean-start.sh"
else
    echo "  - View logs: cd ../docker && ./manage.sh logs"
    echo "  - Stop stack: cd ../docker && ./manage.sh stop"
    echo "  - View status: cd ../docker && ./manage.sh status"
    echo "  - Start with HA stack: ./clean-start.sh --ha"
    echo "  - Caddy in front of APIs is default (security headers on proxy); opt out: ./clean-start.sh --no-proxy"
fi
echo ""

