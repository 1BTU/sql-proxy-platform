#!/bin/bash

set -euo pipefail

SCRIPT_DIR=$(cd "$(dirname "$0")" && pwd)
IMAGE_NAME="sql-proxy-platform:stable"
TAR_NAME="sql-proxy-platform.tar"
OUTPUT_DIR="${OUTPUT_DIR:-${SCRIPT_DIR}/release}"
FRONTEND_DIR="${SCRIPT_DIR}/frontend"
STATIC_DIR="${SCRIPT_DIR}/src/main/resources/static"

echo "=== 1. 构建 React 管理端 ==="
cd "${FRONTEND_DIR}"
npm ci
npm run build

echo "=== 2. 合入后端静态资源 ==="
mkdir -p "${STATIC_DIR}"
rm -rf "${STATIC_DIR:?}/"*
cp -r "${FRONTEND_DIR}/dist/." "${STATIC_DIR}/"

echo "=== 3. 运行测试并打包 Spring Boot ==="
cd "${SCRIPT_DIR}"
mvn -s settings.xml clean test package

echo "=== 4. 构建 linux/arm64 镜像 ==="
DOCKER_DEFAULT_PLATFORM=linux/arm64 docker build --pull=false -t "${IMAGE_NAME}" "${SCRIPT_DIR}"

echo "=== 5. 导出离线部署包 ==="
mkdir -p "${OUTPUT_DIR}"
archive_tmp=$(mktemp "${OUTPUT_DIR}/.${TAR_NAME}.XXXXXX")
trap 'rm -f -- "${archive_tmp}"' EXIT
docker save -o "${archive_tmp}" "${IMAGE_NAME}"
chmod 644 "${archive_tmp}"
mv -f -- "${archive_tmp}" "${OUTPUT_DIR}/${TAR_NAME}"
OUTPUT_DIR="${OUTPUT_DIR}" bash "${SCRIPT_DIR}/package_release.sh"

echo "================================================================================"
echo "构建完成 (linux/arm64)"
echo "镜像文件: ${OUTPUT_DIR}/${TAR_NAME}"
echo "部署脚本: ${OUTPUT_DIR}/deploy.sh"
echo "正式环境: bash deploy-3001.sh；独立测试: bash deploy-3002.sh"
echo "完整包: ${OUTPUT_DIR}/sql-proxy-platform-full.tar.gz"
echo "默认部署仅需镜像和 deploy.sh；多实例部署请同时复制两个端口入口脚本。"
echo "注意: 此镜像仅适用于 arm64 架构的服务器 (如 Apple Silicon、树莓派、华为鲲鹏等)。"
echo "================================================================================"
