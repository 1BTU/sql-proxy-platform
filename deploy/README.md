# SQL 数据库代理平台：离线部署

支持 MySQL、PostgreSQL、达梦、Oracle。通过网页配置数据库、测试和发布后，调用方使用 Token 查询，无需持有数据库密码。

## 新服务器

要求 Linux x86_64 或 ARM64、Docker、Docker Compose、curl。镜像必须与服务器架构匹配：源码中的 `build_x86.sh` 构建 AMD64 包，`build_arm64.sh` 构建 ARM64 包；两者使用相同文件名，不是同时支持两种架构的通用镜像。完整包解压后执行：

```bash
tar -xzf sql-proxy-platform-full.tar.gz
cd sql-proxy-platform
bash deploy-3001.sh
```

访问 `http://服务器IP:3001`，初始账号 `admin / Admin@123456`，首次登录必须改密。

`sql-proxy-platform.tar` 是 Docker 镜像，不需要手工解压。镜像固定为 `sql-proxy-platform:stable`，不必指定版本或改文件名。每次部署会重新生成对应 Compose 文件并强制重建目标容器，核对其运行镜像。

## 正式环境和测试环境

三个脚本放在同一目录，两个入口共用 `deploy.sh` 和同一份镜像：

| 入口 | 默认端口 | 容器 | Compose 文件 | 数据 / 密钥 / 配置 |
| --- | --- | --- | --- | --- |
| `bash deploy-3001.sh` | 3001 | sql-proxy-platform | docker-compose.yml | data / secrets.env / config |
| `bash deploy-3002.sh` | 3002 | sql-proxy-platform-test | docker-compose-test.yml | data-test / secrets-test.env / config-test |

两个入口可以在同一目录先后执行，实例数据、密钥独立。新测试环境需单独初始化账号和配置代理，不会自动复制正式环境数据。单独运行 `bash deploy.sh` 等同默认正式环境部署。

**已有测试目录兼容：**如果原 `docker-compose.yml` 声明了 `container_name: sql-proxy-platform-test`，运行 `bash deploy-3002.sh` 会自动沿用该文件以及原 `data`、`secrets.env`、`config`，保留数据并将镜像改为 `stable`。适用于原来的 `/root/app/sql-proxy-test`。在这种旧测试目录内不要运行正式环境脚本；正式环境请另建目录。

如果原容器仍存在，脚本沿用它的 Compose 项目名。目录与容器挂载不一致时会停止并提示，不会自动删除冲突容器。服务器上已经存在另一个同名实例时，必须在其原目录升级，或使用独立的容器名、项目名和目录。

## 升级

先一起备份原数据目录、密钥文件和配置目录，然后仅替换镜像和三个脚本，在原目录运行对应入口：

```bash
# 正式环境
bash deploy-3001.sh
# 测试环境
bash deploy-3002.sh
```

已有管理员、代理、Token、白名单和统计数据保留。不要删除或重新生成原密钥；不要把完整包的默认配置覆盖已有自定义配置。

脚本不读取旧 Compose 文件中的 image 或端口作为部署参数，也不接受旧 `IMAGE_NAME` 覆盖固定标签。端口通过入口脚本或环境变量指定：

```bash
SERVER_PORT=8085 bash deploy-3002.sh
```

可覆盖 `CONTAINER_NAME`、`COMPOSE_PROJECT_NAME`、`COMPOSE_FILE`、`DATA_DIR`、`CONFIG_DIR`、`SECRETS_FILE`。相对路径均相对于脚本目录。自定义参数在每次部署时保持一致；不要只修改生成的 Compose 文件。

## 日志和停止

```bash
docker logs -f sql-proxy-platform
docker logs -f sql-proxy-platform-test
docker stop sql-proxy-platform-test
```

部署结束也会显示本实例的 Compose 文件、停止命令和备份位置。停止命令不会删除持久化文件。

需要修改应用配置时，编辑对应配置目录中的 `application-prod.yml`；测试实例默认可以新建 `config-test/application-prod.yml`。修改后重新运行对应部署脚本。直连访问保持 `server.forward-headers-strategy: none`；通过 HTTPS 网关提供服务时将 Cookie `secure` 配置为 `true`。目标数据库账号应只授予所需的只读权限。
