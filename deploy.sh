#!/bin/bash

set -euo pipefail

SCRIPT_DIR=$(cd "$(dirname "$0")" && pwd)
# Always use the tag delivered by this platform, even if an old shell exported IMAGE_NAME.
IMAGE_NAME="sql-proxy-platform:stable"
TAR_NAME="sql-proxy-platform.tar"
CONTAINER_NAME="${CONTAINER_NAME:-sql-proxy-platform}"
SERVER_PORT="${SERVER_PORT:-3001}"
resolve_path() {
    if [[ "$1" = /* ]]; then readlink -m -- "$1"; else readlink -m -- "${SCRIPT_DIR}/$1"; fi
}
DATA_DIR=$(resolve_path "${DATA_DIR:-data}")
CONFIG_DIR=$(resolve_path "${CONFIG_DIR:-config}")
SECRETS_FILE=$(resolve_path "${SECRETS_FILE:-secrets.env}")
COMPOSE_FILE=$(resolve_path "${COMPOSE_FILE:-docker-compose.yml}")
PROJECT_NAME="${COMPOSE_PROJECT_NAME:-sql-proxy-platform}"
COMPOSE=()

fail() { echo "错误：$*" >&2; exit 1; }

preflight() {
    command -v docker >/dev/null || fail "请先安装 Docker"
    command -v curl >/dev/null || fail "请先安装 curl"
    docker info >/dev/null 2>&1 || fail "Docker 未运行或当前账号无权访问"
    if docker compose version >/dev/null 2>&1; then COMPOSE=(docker compose)
    elif command -v docker-compose >/dev/null 2>&1; then COMPOSE=(docker-compose)
    else fail "请先安装 Docker Compose"; fi
    [[ "$SERVER_PORT" =~ ^[1-9][0-9]{0,4}$ ]] && (( SERVER_PORT <= 65535 )) || fail "SERVER_PORT 必须为 1 到 65535"
    [[ "$CONTAINER_NAME" =~ ^[a-zA-Z0-9][a-zA-Z0-9_.-]*$ ]] || fail "容器名无效"
    # Do not overwrite the other instance's Compose file.
    if [[ -f "$COMPOSE_FILE" ]]; then
        local declared
        declared=$(sed -nE "s/^[[:space:]]*container_name:[[:space:]]*['\"]?([^'\"[:space:]#]+)['\"]?[[:space:]]*(#.*)?$/\1/p" "$COMPOSE_FILE")
        [[ -z "$declared" || "$declared" = "$CONTAINER_NAME" ]] || fail "${COMPOSE_FILE} 属于容器 ${declared}；请使用对应部署脚本，或指定独立的 COMPOSE_FILE"
    fi
    if docker container inspect "$CONTAINER_NAME" >/dev/null 2>&1; then
        local image service project data config
        image=$(docker inspect "$CONTAINER_NAME" --format '{{.Config.Image}}')
        service=$(docker inspect "$CONTAINER_NAME" --format '{{index .Config.Labels "com.docker.compose.service"}}')
        project=$(docker inspect "$CONTAINER_NAME" --format '{{index .Config.Labels "com.docker.compose.project"}}')
        [[ "$image" = sql-proxy-platform:* && "$service" = sql-proxy && -n "$project" ]] || fail "同名容器不是可识别的 SQL 平台 Compose 实例，未修改容器"
        data=$(docker inspect "$CONTAINER_NAME" --format '{{range .Mounts}}{{if eq .Destination "/app/data"}}{{.Source}}{{end}}{{end}}')
        config=$(docker inspect "$CONTAINER_NAME" --format '{{range .Mounts}}{{if eq .Destination "/app/config"}}{{.Source}}{{end}}{{end}}')
        [[ "$data" = "$DATA_DIR" && "$config" = "$CONFIG_DIR" ]] || fail "同名容器使用其他目录（data=${data}，config=${config}），请在原目录升级或设置对应 DATA_DIR、CONFIG_DIR；未修改容器"
        # Keep the old Compose project name when upgrading an existing container.
        PROJECT_NAME="$project"
    fi
    [[ "$PROJECT_NAME" =~ ^[a-z0-9][a-z0-9_-]*$ ]] || fail "Compose 项目名无效"
    local owned
    owned=$(docker ps -a --filter "label=com.docker.compose.project=${PROJECT_NAME}" --filter label=com.docker.compose.service=sql-proxy --format '{{.Names}}')
    [[ -z "$owned" || "$owned" = "$CONTAINER_NAME" ]] || fail "项目 ${PROJECT_NAME} 已被 ${owned} 使用，请设置不同的 COMPOSE_PROJECT_NAME"
    [[ ! -f "$DATA_DIR/sql-proxy.db" || -f "$SECRETS_FILE" ]] || fail "检测到已有数据库但缺少 ${SECRETS_FILE}，请恢复原密钥，不能生成新密钥覆盖历史数据"
}

compose() { "${COMPOSE[@]}" -p "$PROJECT_NAME" -f "$COMPOSE_FILE" "$@"; }

yaml_quote() {
    local value="$1"
    value=${value//\'/\'\'}
    printf "'%s'" "$value"
}

ensure_image() {
    local archive="${SCRIPT_DIR}/${TAR_NAME}"
    local loaded
    if [ ! -f "${archive}" ]; then
        echo "错误：未找到 ${archive}，请把离线镜像与 deploy.sh 放在同一目录。" >&2
        exit 1
    fi
    echo ">>> 导入离线镜像 ${TAR_NAME}"
    loaded=$(docker load -i "${archive}")
    printf '%s\n' "${loaded}"
    if ! grep -Fxq "Loaded image: ${IMAGE_NAME}" <<< "${loaded}" ||
        ! docker image inspect "${IMAGE_NAME}" >/dev/null 2>&1; then
        echo "错误：镜像包未导入 ${IMAGE_NAME}，请使用配套的 tar 和 deploy.sh。现有容器未更改。" >&2
        exit 1
    fi
    EXPECTED_IMAGE_ID=$(docker image inspect "$IMAGE_NAME" --format '{{.Id}}')
}

generate_key() {
    if command -v openssl >/dev/null 2>&1; then
        openssl rand -base64 32 | tr -d '\n'
    else
        dd if=/dev/urandom bs=32 count=1 2>/dev/null | base64 | tr -d '\n'
    fi
}

ensure_secrets() {
    if [ -f "${SECRETS_FILE}" ]; then
        echo ">>> 保留现有 ${SECRETS_FILE}（切勿丢失，否则历史密码和 Token 无法解密）"
        return
    fi
    echo ">>> 首次部署，生成平台主密钥"
    (
      umask 077
      {
        echo "APP_ENCRYPTION_KEY=$(generate_key)"
        echo "ADMIN_INITIAL_USERNAME=${ADMIN_INITIAL_USERNAME:-admin}"
        echo "ADMIN_INITIAL_PASSWORD=${ADMIN_INITIAL_PASSWORD:-Admin@123456}"
      } > "${SECRETS_FILE}"
      chmod 600 "${SECRETS_FILE}"
    )
}

write_compose() {
    local host_uid
    local host_gid
    host_uid=$(id -u)
    host_gid=$(id -g)
    cat > "${COMPOSE_FILE}" <<EOF
services:
  sql-proxy:
    image: ${IMAGE_NAME}
    container_name: ${CONTAINER_NAME}
    user: "${host_uid}:${host_gid}"
    env_file:
      - $(yaml_quote "$SECRETS_FILE")
    environment:
      SERVER_PORT: "3000"
      APP_DATA_DIR: "/app/data"
    ports:
      - "${SERVER_PORT}:3000"
    volumes:
      - type: bind
        source: $(yaml_quote "$DATA_DIR")
        target: /app/data
      - type: bind
        source: $(yaml_quote "$CONFIG_DIR")
        target: /app/config
        read_only: true
    restart: always
EOF
}

compose_up() {
    compose config --quiet
    local pull_args=()
    if [[ "${COMPOSE[0]}" = docker ]]; then pull_args=(--pull never); fi
    compose up -d --no-deps --no-build "${pull_args[@]}" --force-recreate sql-proxy
    local actual
    actual=$(docker inspect "$CONTAINER_NAME" --format '{{.Image}}')
    [[ "$actual" = "$EXPECTED_IMAGE_ID" ]] || fail "容器镜像不匹配：期望 ${EXPECTED_IMAGE_ID}，实际 ${actual}"
    echo ">>> 已核对运行镜像：${actual}"
}

wait_for_health() {
    local url="http://127.0.0.1:${SERVER_PORT}/api/health"
    echo ">>> 等待服务健康检查 ${url}"
    for _ in $(seq 1 30); do
        if curl --noproxy '*' --connect-timeout 2 --max-time 3 --fail --silent "${url}" >/dev/null; then
            echo ">>> 服务已就绪"
            return
        fi
        sleep 2
    done
    echo "错误：服务健康检查等待超时，请运行 docker logs ${CONTAINER_NAME}"
    exit 1
}

preflight
ensure_image
mkdir -p "${DATA_DIR}" "${CONFIG_DIR}" "$(dirname "$SECRETS_FILE")" "$(dirname "$COMPOSE_FILE")"
ensure_secrets
write_compose
compose_up
wait_for_health

echo "================================================================================"
echo "部署完成: http://<服务器IP>:${SERVER_PORT}"
echo "首次部署默认管理员为 admin，默认初始密码见 README；已有账号密码不会重置。"
echo "查看日志: docker logs -f ${CONTAINER_NAME}"
printf '停止服务: '
printf '%q ' "${COMPOSE[@]}" -p "$PROJECT_NAME" -f "$COMPOSE_FILE" stop sql-proxy
printf '\n'
echo "Compose 文件: ${COMPOSE_FILE}（每次部署自动写入 stable 并重建，不需手动修改）"
echo "重要备份: ${DATA_DIR} 和 ${SECRETS_FILE} 必须一起备份"
echo "================================================================================"
