#!/bin/bash
set -euo pipefail
SCRIPT_DIR=$(cd "$(dirname "$0")" && pwd)
TEST_COMPOSE=docker-compose-test.yml
TEST_DATA=data-test
TEST_CONFIG=config-test
TEST_SECRETS=secrets-test.env
# Compatibility with the user's existing sql-proxy-test directory: preserve its data and key.
if [[ -f "$SCRIPT_DIR/docker-compose.yml" ]] && grep -Eq "^[[:space:]]*container_name:[[:space:]]*['\"]?sql-proxy-platform-test['\"]?[[:space:]]*(#.*)?$" "$SCRIPT_DIR/docker-compose.yml"; then
  echo '>>> 识别到原测试目录，沿用 docker-compose.yml、data、config 和 secrets.env'
  TEST_COMPOSE=docker-compose.yml
  TEST_DATA=data
  TEST_CONFIG=config
  TEST_SECRETS=secrets.env
fi
exec env \
  CONTAINER_NAME="${CONTAINER_NAME:-sql-proxy-platform-test}" \
  COMPOSE_PROJECT_NAME="${COMPOSE_PROJECT_NAME:-sql-proxy-platform-test}" \
  SERVER_PORT="${SERVER_PORT:-3002}" \
  COMPOSE_FILE="${COMPOSE_FILE:-$TEST_COMPOSE}" \
  DATA_DIR="${DATA_DIR:-$TEST_DATA}" \
  CONFIG_DIR="${CONFIG_DIR:-$TEST_CONFIG}" \
  SECRETS_FILE="${SECRETS_FILE:-$TEST_SECRETS}" \
  bash "${SCRIPT_DIR}/deploy.sh"
