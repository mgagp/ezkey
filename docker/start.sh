#!/bin/bash

# Ezkey Docker Start Script
# This script builds Docker images and starts the EZ Key stack
# Usage: start.sh [--parallel] [--no-cache] [--debug-cache] [--with-proxy | --lab-https]
#   --parallel: Build images in parallel (default: sequential for easier log examination)
#   --no-cache: Force rebuild without using cache (default: uses BuildKit cache for optimization)
#   --debug-cache: Build only the first service (migration) and stop - for cache validation
#   --with-proxy: Add Caddy reverse proxy; APIs use EZKEY_TRUSTED_PROXIES_CIDRS for client IP (ports 19080, 18080, 17080)
#   --lab-https: Opt-in lab stack on https://*.ezkey.test:8443, no direct business port (docs/LAB_HTTPS.md)

set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BUILD_PARALLEL=""
BUILD_NO_CACHE=""
DEBUG_CACHE=""
WITH_PROXY=""
LAB_HTTPS=""

# Parse flags (all parameters are optional)
for arg in "$@"; do
    case "$arg" in
        --parallel)
            BUILD_PARALLEL="--parallel"
            ;;
        --no-cache)
            BUILD_NO_CACHE="--no-cache"
            ;;
        --debug-cache)
            DEBUG_CACHE="1"
            ;;
        --with-proxy)
            WITH_PROXY="1"
            ;;
        --lab-https)
            LAB_HTTPS="1"
            ;;
    esac
done

if [ -n "$LAB_HTTPS" ]; then
    if [ -n "$WITH_PROXY" ]; then
        echo "❌ Error: --lab-https cannot be combined with --with-proxy"
        exit 1
    fi
    "${SCRIPT_DIR}/lab-https.sh" preflight || exit 1
    EZKEY_LAB_HTTPS_DIR="${EZKEY_LAB_HTTPS_DIR:-${HOME}/.ezkey-lab-https}"
    # Docker on Windows needs a drive path, not the Git Bash form.
    # On Linux, Caddy runs as the operator: mkcert writes the leaf key with mode 0600.
    if command -v cygpath > /dev/null 2>&1; then
        EZKEY_LAB_HTTPS_DIR="$(cygpath -m "${EZKEY_LAB_HTTPS_DIR}")"
    else
        export EZKEY_LAB_HTTPS_USER="$(id -u):$(id -g)"
    fi
    export EZKEY_LAB_HTTPS_DIR
fi

function contains_profile() {
    local profiles="$1"
    local profile="$2"
    [[ ",${profiles}," == *",${profile},"* ]]
}

# Ensure docker base profile is active when using docker-dev or docker-test.
# Rationale: docker-dev and docker-test are intended to override docker defaults, not replace them.
if contains_profile "${SPRING_PROFILES_ACTIVE:-}" "docker-dev" && ! contains_profile "${SPRING_PROFILES_ACTIVE:-}" "docker"; then
    export SPRING_PROFILES_ACTIVE="docker,${SPRING_PROFILES_ACTIVE}"
fi
if contains_profile "${SPRING_PROFILES_ACTIVE:-}" "docker-test" && ! contains_profile "${SPRING_PROFILES_ACTIVE:-}" "docker"; then
    export SPRING_PROFILES_ACTIVE="docker,${SPRING_PROFILES_ACTIVE}"
fi

# Product runtime profile (integrity default / base opt-in). See docker/runtime-profile.sh.
# shellcheck source=runtime-profile.sh
source "${SCRIPT_DIR}/runtime-profile.sh"
resolve_ezkey_runtime_profile || exit 1

BASE_COMPOSE_FILE="${SCRIPT_DIR}/docker-compose.yml"
ENV_FILE="${SCRIPT_DIR}/.env"

COMPOSE_ARGS="-f ${BASE_COMPOSE_FILE}"
if [ -f "${ENV_FILE}" ]; then
  COMPOSE_ARGS="--env-file ${ENV_FILE} ${COMPOSE_ARGS}"
fi

# If docker-dev profile is active, auto-include the local diagnostics override to publish management ports.
if contains_profile "${SPRING_PROFILES_ACTIVE:-}" "docker-dev"; then
    DEV_OVERRIDE_FILE="${SCRIPT_DIR}/docker-compose.docker-dev.yml"

    if [ -f "${DEV_OVERRIDE_FILE}" ]; then
        COMPOSE_ARGS="${COMPOSE_ARGS} -f ${DEV_OVERRIDE_FILE}"
        echo "🔧 Docker diagnostics override enabled: $(basename "${DEV_OVERRIDE_FILE}")"
    else
        echo "⚠️  Warning: docker-dev profile is active but override file not found: ${DEV_OVERRIDE_FILE}"
    fi
fi

# Optional base compose marker (labels). Property matrix lives in application-docker-base.properties.
if [ "${EZKEY_RUNTIME_PROFILE:-}" = "base" ] && [ -f "${SCRIPT_DIR}/docker-compose.base.yml" ]; then
    COMPOSE_ARGS="${COMPOSE_ARGS} -f ${SCRIPT_DIR}/docker-compose.base.yml"
    echo "🔧 Base runtime overlay enabled: docker-compose.base.yml"
fi

# Optional: Caddy reverse proxy for trusted-proxy E2E (client IP from X-Forwarded-For).
if [ -n "$WITH_PROXY" ]; then
    COMPOSE_ARGS="${COMPOSE_ARGS} -f ${SCRIPT_DIR}/docker-compose.with-proxy.yml"
    echo "🔧 Trusted-proxy mode: Caddy in front of APIs (Admin: 19080, Auth: 18080, Integration API: 17080)"
    if [ -z "${EZKEY_TRUSTED_PROXIES_CIDRS:-}" ]; then
        export EZKEY_TRUSTED_PROXIES_CIDRS="172.16.0.0/12,10.0.0.0/8"
    fi
    if [ -z "${EZKEY_TRUSTED_PROXIES_REQUIRED:-}" ]; then
        export EZKEY_TRUSTED_PROXIES_REQUIRED="true"
    fi
fi

# Optional: enable JMX for VisualVM in local Docker diagnostics mode.
# Enable by setting EZKEY_ENABLE_JMX=true (or 1).
if [[ "${EZKEY_ENABLE_JMX:-}" == "1" || "${EZKEY_ENABLE_JMX:-}" == "true" ]]; then
    JMX_OVERRIDE_FILE="${SCRIPT_DIR}/docker-compose.docker-dev.jmx.yml"
    if [ -f "${JMX_OVERRIDE_FILE}" ]; then
        COMPOSE_ARGS="${COMPOSE_ARGS} -f ${JMX_OVERRIDE_FILE}"
        echo "🔧 JMX override enabled: $(basename "${JMX_OVERRIDE_FILE}")"
    else
        echo "⚠️  Warning: EZKEY_ENABLE_JMX is set but override file not found: ${JMX_OVERRIDE_FILE}"
    fi
fi

# Optional: JavaMelody collector (DEV / troubleshooting).
# Enable by setting EZKEY_ENABLE_JAVA_MELODY=true (or 1), or via clean-start --with-java-melody.
if [[ "${EZKEY_ENABLE_JAVA_MELODY:-}" == "1" || "${EZKEY_ENABLE_JAVA_MELODY:-}" == "true" ]]; then
    JAVAMELODY_OVERRIDE_FILE="${SCRIPT_DIR}/docker-compose.javamelody.yml"
    if [ -f "${JAVAMELODY_OVERRIDE_FILE}" ]; then
        COMPOSE_ARGS="${COMPOSE_ARGS} -f ${JAVAMELODY_OVERRIDE_FILE}"
        echo "🔧 JavaMelody collector enabled: $(basename "${JAVAMELODY_OVERRIDE_FILE}")"
        # Host port 8088 is shared with the HA collector container.
        docker rm -f ezkey-javamelody-collector-ha >/dev/null 2>&1 || true
    else
        echo "⚠️  Warning: EZKEY_ENABLE_JAVA_MELODY is set but override file not found: ${JAVAMELODY_OVERRIDE_FILE}"
    fi
fi

# Opt-in lab HTTPS. Last on purpose: it replaces the published ports of every file above.
if [ -n "$LAB_HTTPS" ]; then
    COMPOSE_ARGS="${COMPOSE_ARGS} -f ${SCRIPT_DIR}/docker-compose.lab-https.yml"
    echo "🔧 Lab HTTPS mode: single Caddy on https://*.ezkey.test:8443"
    # Left over from an ordinary stack, they would keep publishing plain HTTP ports.
    docker rm -f ezkey-caddy ezkey-javamelody-collector >/dev/null 2>&1 || true
fi

echo "=========================================="
echo "  EZ Key Docker - Starting Stack"
echo "=========================================="
echo ""

# Check if Docker is running
if ! docker info > /dev/null 2>&1; then
    echo "❌ Error: Docker is not running. Please start Docker and try again."
    exit 1
fi

# Check if Docker Compose is available
if ! command -v docker-compose > /dev/null 2>&1 && ! docker compose version > /dev/null 2>&1; then
    echo "❌ Error: Docker Compose is not installed. Please install Docker Compose and try again."
    exit 1
fi

# Determine docker compose command
if docker compose version > /dev/null 2>&1; then
    DOCKER_COMPOSE="docker compose"
else
    DOCKER_COMPOSE="docker-compose"
fi

# Enable BuildKit for Maven cache mount support
export DOCKER_BUILDKIT=1
export COMPOSE_DOCKER_CLI_BUILD=1

# Maven dependencies are cached via BuildKit (RUN --mount=type=cache in docker/Dockerfile).
# That cache is not a Docker named volume. For bind-mounted spotless:apply see scripts/build-docker.sh.

echo ""
echo "========================================"
if [ -n "$DEBUG_CACHE" ]; then
    echo "Building FIRST service only (migration) - Cache Debug Mode"
    echo "This builds only the migration service to validate BuildKit cache"
else
    echo "Building Docker images with BuildKit"
fi
echo "========================================"
if [ -n "$BUILD_NO_CACHE" ]; then
    echo "  Cache: DISABLED (--no-cache flag)"
else
    echo "  Cache: ENABLED (BuildKit cache mount)"
    echo "  Note: BuildKit cache is not visible in Docker Desktop but is functional"
fi
if [ -n "$BUILD_PARALLEL" ]; then
    echo "  Mode: Parallel build"
else
    echo "  Mode: Sequential build (easier log examination)"
fi
if [ -n "$DEBUG_CACHE" ]; then
    echo "  Debug: Building ONLY migration service (first image)"
    echo "  Services will NOT be started after build"
fi
echo "========================================"
echo ""

# Record start time
BUILD_START=$(date +%T)
echo "Build started at: $BUILD_START"
echo ""

cd "${SCRIPT_DIR}/.."
if [ -n "$DEBUG_CACHE" ]; then
    # Build only the migration service (first image to be built)
    echo "Building migration service (first image)..."
    ${DOCKER_COMPOSE} ${COMPOSE_ARGS} build ${BUILD_NO_CACHE} migration || {
        echo "❌ Error: Failed to build Docker images"
        exit 1
    }
elif [ -n "$BUILD_PARALLEL" ]; then
    ${DOCKER_COMPOSE} ${COMPOSE_ARGS} build ${BUILD_NO_CACHE} --parallel || {
        echo "❌ Error: Failed to build Docker images"
        exit 1
    }
else
    ${DOCKER_COMPOSE} ${COMPOSE_ARGS} build ${BUILD_NO_CACHE} || {
        echo "❌ Error: Failed to build Docker images"
        exit 1
    }
fi

BUILD_END=$(date +%T)
echo ""
echo "========================================"
echo "Build completed at: $BUILD_END"
echo "========================================"

# If debug mode, stop here
if [ -n "$DEBUG_CACHE" ]; then
    echo ""
    echo "========================================"
    echo "Cache Debug Mode - Build stopped"
    echo "========================================"
    echo "The migration service has been built successfully."
    echo ""
    echo "To validate cache optimization:"
    echo "  1. Run again: docker/start.sh --debug-cache"
    echo "  2. Compare build times - second build should be MUCH faster"
    echo "  3. Check logs for 'using cached dependencies' messages"
    echo ""
    echo "To build and start all services:"
    echo "  docker/start.sh"
    echo ""
    exit 0
fi

echo ""
echo "🚀 Starting services..."
${DOCKER_COMPOSE} ${COMPOSE_ARGS} up -d || {
    echo "❌ Error: Failed to start services"
    exit 1
}

echo ""
echo "⏳ Waiting for services to be healthy..."

# Wait for PostgreSQL to be ready
echo "  - Waiting for PostgreSQL..."
timeout=60
elapsed=0
while ! ${DOCKER_COMPOSE} ${COMPOSE_ARGS} exec -T postgres pg_isready -U postgres > /dev/null 2>&1; do
    if [ $elapsed -ge $timeout ]; then
        echo "❌ Error: PostgreSQL did not become ready within ${timeout} seconds"
        ${DOCKER_COMPOSE} ${COMPOSE_ARGS} logs postgres
        exit 1
    fi
    sleep 2
    elapsed=$((elapsed + 2))
done
echo "  ✅ PostgreSQL is ready"

# Wait for migration to complete
echo "  - Waiting for database migrations..."
timeout=120
elapsed=0
while ${DOCKER_COMPOSE} ${COMPOSE_ARGS} ps migration | grep -q "Up\|running"; do
    if [ $elapsed -ge $timeout ]; then
        echo "❌ Error: Migration did not complete within ${timeout} seconds"
        ${DOCKER_COMPOSE} ${COMPOSE_ARGS} logs migration
        exit 1
    fi
    sleep 2
    elapsed=$((elapsed + 2))
done
echo "  ✅ Database migrations completed"

# Wait for APIs to be healthy
echo "  - Waiting for Admin API..."
timeout=120
elapsed=0
while ! ${DOCKER_COMPOSE} ${COMPOSE_ARGS} exec -T admin-api curl -sf http://localhost:9081/actuator/health > /dev/null 2>&1; do
    if [ $elapsed -ge $timeout ]; then
        echo "❌ Error: Admin API did not become healthy within ${timeout} seconds"
        ${DOCKER_COMPOSE} ${COMPOSE_ARGS} logs admin-api
        exit 1
    fi
    sleep 2
    elapsed=$((elapsed + 2))
done
echo "  ✅ Admin API is healthy"

echo "  - Waiting for Auth API..."
timeout=120
elapsed=0
while ! ${DOCKER_COMPOSE} ${COMPOSE_ARGS} exec -T auth-api curl -sf http://localhost:8085/actuator/health > /dev/null 2>&1; do
    if [ $elapsed -ge $timeout ]; then
        echo "❌ Error: Auth API did not become healthy within ${timeout} seconds"
        ${DOCKER_COMPOSE} ${COMPOSE_ARGS} logs auth-api
        exit 1
    fi
    sleep 2
    elapsed=$((elapsed + 2))
done
echo "  ✅ Auth API is healthy"

echo "  - Waiting for Crypto API..."
timeout=120
elapsed=0
while ! curl -sf http://localhost:9091/actuator/health/liveness > /dev/null 2>&1; do
    if [ $elapsed -ge $timeout ]; then
        echo "❌ Error: Crypto API did not become healthy within ${timeout} seconds"
        ${DOCKER_COMPOSE} -f "${COMPOSE_FILE}" logs crypto-api
        exit 1
    fi
    sleep 2
    elapsed=$((elapsed + 2))
done
echo "  ✅ Crypto API is healthy"

if [[ "${EZKEY_ENABLE_JAVA_MELODY:-}" == "1" || "${EZKEY_ENABLE_JAVA_MELODY:-}" == "true" ]]; then
    echo "  - Waiting for JavaMelody collector..."
    timeout=120
    elapsed=0
    while ! curl -sf http://localhost:8088/ > /dev/null 2>&1; do
        if [ $elapsed -ge $timeout ]; then
            echo "❌ Error: JavaMelody collector did not become ready within ${timeout} seconds"
            ${DOCKER_COMPOSE} ${COMPOSE_ARGS} logs javamelody-collector
            exit 1
        fi
        sleep 2
        elapsed=$((elapsed + 2))
    done
    echo "  ✅ JavaMelody collector is ready"
fi

echo ""
echo "=========================================="
echo "  ✅ EZ Key Stack is Ready!"
echo "=========================================="
echo ""
if [ -n "$LAB_HTTPS" ]; then
    echo "📋 Lab HTTPS URLs (this machine only, see docs/LAB_HTTPS.md):"
    echo "  - Admin UI:     https://admin.ezkey.test:8443"
    echo "  - Demo Login:   https://login.ezkey.test:8443"
    echo "  - Demo Device:  https://device.ezkey.test:8443"
    echo "  - Auth API:     https://auth.ezkey.test:8443"
    echo "  - Stop:         docker compose -p ezkey stop"
    echo ""
    elapsed=0
    until (exec 3<>/dev/tcp/127.0.0.1/8443) 2>/dev/null || [ $elapsed -ge 30 ]; do
        sleep 1
        elapsed=$((elapsed + 1))
    done
    "${SCRIPT_DIR}/lab-https.sh" verify || exit 1
    exit 0
fi
echo "📋 Service URLs:"
if [ -n "$WITH_PROXY" ]; then
    echo "  - Admin API (via Caddy): http://localhost:19080"
    echo "  - Auth API (via Caddy):  http://localhost:18080"
    echo "  - Integration API (via Caddy): http://localhost:17080"
    echo "  - Admin API (direct):    http://localhost:9080"
    echo "  - Auth API (direct):    http://localhost:8080"
else
    echo "  - Admin API:    http://localhost:9080"
    echo "  - Auth API:     http://localhost:8080"
fi
echo "  - Crypto API:   http://localhost:9090"
echo "  - Demo Device:  http://localhost:8083"
if [[ "${EZKEY_ENABLE_JAVA_MELODY:-}" == "1" || "${EZKEY_ENABLE_JAVA_MELODY:-}" == "true" ]]; then
    echo "  - JavaMelody:   http://localhost:8088"
fi
echo ""
echo "📚 API Documentation:"
echo "  - Admin API:    http://localhost:9080/swagger-ui/index.html"
echo "  - Auth API:     http://localhost:8080/swagger-ui/index.html"
echo "  - Crypto API:   http://localhost:9090/swagger-ui/index.html"
echo ""
echo "💡 Useful commands:"
echo "  - View logs:    ./docker/manage.sh logs"
echo "  - Stop stack:   ./docker/manage.sh stop"
echo "  - View status:  ./docker/manage.sh status"
echo ""
echo "🔧 Test Mode (permissive rate limiting):"
echo "  - Start in test mode: SPRING_PROFILES_ACTIVE=docker,docker-test ./docker/start.sh"
echo "  - Default mode (production): ./docker/start.sh"
echo ""
echo "🧭 Runtime profile (product key; default integrity):"
echo "  - Base (opt-in): EZKEY_RUNTIME_PROFILE=base ./docker/start.sh"
echo "  - Or: ./ezkey-tests/clean-start.sh --runtime=base"
echo "  - Claim boundary: MFA crypto on; audit-integrity monitoring off (not tamper-evident)"
echo "  - Verify: ./docker/verify-runtime-profile.sh"
echo ""
echo "🎉 Bootstrap Complete:"
echo "  - Demo-device is pre-seeded and ready for use"
echo "  - Login via POST /api/v1/admin/auth/login and approve on demo-device"
echo ""
echo "📋 Retrieve Bootstrap Artifacts (if needed):"
echo "  - Bootstrap credentials: docker run --rm -v ezkey_bootstrap-artifacts:/data alpine cat /data/bootstrap-credentials.json"
echo "  - Device credentials: docker run --rm -v ezkey_bootstrap-artifacts:/data alpine cat /data/device-credentials.json"
echo ""
