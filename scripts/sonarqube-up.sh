#!/usr/bin/env bash
# Start, stop, or inspect the local SonarQube Compose project.
# Volumes are kept. This script never passes -v.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
COMPOSE_FILE="${ROOT}/docker/sonarqube/docker-compose.yml"

if ! command -v docker >/dev/null 2>&1; then
  echo "sonarqube-up.sh: docker is not on PATH" >&2
  exit 1
fi

usage() {
  echo "Usage: ./scripts/sonarqube-up.sh {up|stop|status|logs}" >&2
  exit 2
}

cmd="${1:-up}"

case "${cmd}" in
  up)
    docker compose -f "${COMPOSE_FILE}" up -d
    echo "SonarQube: http://127.0.0.1:9000"
    echo "Next, once the UI answers: ./scripts/sonarqube-bootstrap.sh"
    ;;
  stop)
    docker compose -f "${COMPOSE_FILE}" stop
    echo "Stopped. Volumes kept."
    ;;
  status)
    docker compose -f "${COMPOSE_FILE}" ps
    ;;
  logs)
    docker compose -f "${COMPOSE_FILE}" logs -f --tail=80 sonarqube
    ;;
  *)
    usage
    ;;
esac
