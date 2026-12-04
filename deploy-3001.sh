#!/bin/bash
set -euo pipefail
SCRIPT_DIR=$(cd "$(dirname "$0")" && pwd)
exec env \
  CONTAINER_NAME="${CONTAINER_NAME:-sql-proxy-platform}" \
  COMPOSE_PROJECT_NAME="${COMPOSE_PROJECT_NAME:-sql-proxy-platform}" \
  SERVER_PORT="${SERVER_PORT:-3001}" \
  COMPOSE_FILE="${COMPOSE_FILE:-docker-compose.yml}" \
  DATA_DIR="${DATA_DIR:-data}" \
  CONFIG_DIR="${CONFIG_DIR:-config}" \
  SECRETS_FILE="${SECRETS_FILE:-secrets.env}" \
  bash "${SCRIPT_DIR}/deploy.sh"
