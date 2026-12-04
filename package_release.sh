#!/bin/bash
set -euo pipefail
SCRIPT_DIR=$(cd "$(dirname "$0")" && pwd)
OUTPUT_DIR="${OUTPUT_DIR:-${SCRIPT_DIR}/release}"
mkdir -p "$OUTPUT_DIR"
OUTPUT_DIR=$(cd "$OUTPUT_DIR" && pwd)
[[ -f "$OUTPUT_DIR/sql-proxy-platform.tar" ]] || { echo '请先构建 sql-proxy-platform.tar' >&2; exit 1; }

# Package only explicitly selected deployment files; never include live data or keys.
stage=$(mktemp -d)
archive_tmp=$(mktemp "$OUTPUT_DIR/.sql-proxy-platform-full.XXXXXX")
trap 'rm -rf -- "$stage"; rm -f -- "$archive_tmp"' EXIT
bundle="$stage/sql-proxy-platform"
mkdir -p "$bundle/config"
for script in deploy.sh deploy-3001.sh deploy-3002.sh; do
    cp "$SCRIPT_DIR/$script" "$OUTPUT_DIR/$script"
    chmod 755 "$OUTPUT_DIR/$script"
    cp "$OUTPUT_DIR/$script" "$bundle/$script"
done
cp "$SCRIPT_DIR/deploy/README.md" "$bundle/README.md"
cp "$SCRIPT_DIR/src/main/resources/application-prod.yml" "$bundle/config/application-prod.yml"
# A symlink saves a second image copy while staging; tar dereferences it below.
ln -s "$OUTPUT_DIR/sql-proxy-platform.tar" "$bundle/sql-proxy-platform.tar"
(
    cd "$bundle"
    sha256sum sql-proxy-platform.tar deploy.sh deploy-3001.sh deploy-3002.sh README.md config/application-prod.yml > SHA256SUMS
)
tar -czhf "$archive_tmp" -C "$stage" sql-proxy-platform
chmod 644 "$archive_tmp"
mv -f -- "$archive_tmp" "$OUTPUT_DIR/sql-proxy-platform-full.tar.gz"
echo "完整部署包：$OUTPUT_DIR/sql-proxy-platform-full.tar.gz"
