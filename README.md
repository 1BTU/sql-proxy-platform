# SQL Proxy Platform · 数据库安全代理平台

**把数据库的只读查询能力，变成一个通过 Token 调用的 HTTP 接口。**

在网页中配置数据库、测试连接并发布代理，即可获得 Bearer Token 和可复制的 curl 示例。业务系统、报表脚本或 AI 工具只需提交 SQL，不必保存数据库账号、密码和连接地址，也不必安装对应的数据库驱动。

支持 **MySQL / PostgreSQL / 达梦 DM / Oracle**，提供中文管理界面，可通过单个 Docker 容器部署。

```text
业务系统 / 报表脚本 / AI 工具
           │  HTTP 请求：Token + SQL
           ▼
    SQL Proxy Platform
    认证 · 只读校验 · 超时与行数限制
           │  数据库连接仅由平台管理
           ▼
    MySQL / PostgreSQL / 达梦 / Oracle
```

> 这是数据库查询代理，不是数据库管理工具或任意 SQL 执行平台。目标数据库账号仍须配置为只读；平台检查不能替代数据库自身的权限控制。

## 界面预览

### 配置、测试和发布数据库代理

在同一页面管理数据库连接、发布状态、返回行数和超时；每个代理可以分配多个带备注的 Token。

![数据库代理管理页面](docs/images/proxy-dashboard.png)

### 复制调用示例，直接接入应用

发布后可查看调用凭据，复制 curl，并按页面说明在 Postman 中测试；支持四种查询输出格式。

![Token、curl 与 Postman 调用说明](docs/images/query-example.png)

*截图来自本机独立演示环境，使用虚构数据；演示 Token 已撤销，不能用于访问服务。*

## 能做什么

- **隐藏数据库凭据**：调用方只持有 Token，不接触目标数据库密码。
- **可视化发布流程**：配置 → 测试连接 → 发布；修改配置后需重新测试和发布。
- **多个 Token、独立备注**：可按应用或用途分发，分别查看、轮换和撤销。
- **调用统计仪表盘**：查看各 Token 的累计、今日、成功、失败和最后调用时间，按日期筛选并查看每日趋势。
- **只读查询与元数据**：支持 SELECT、只读 CTE、查 Schema/表/列，以及部分数据库的查询计划；限制多语句、写入、DDL 和加锁查询。
- **查询保护**：每个代理独立设置最大返回行数和超时，默认 1000 行、30 秒。
- **多种输出**：JSON 用于程序调用，CSV 用于导出，Markdown 用于文档，HTML 用于浏览器展示。
- **Schema 范围**：PostgreSQL、Oracle 可设置默认且允许直接查询的单个 Schema。
- **持久化与部署**：SQLite 保存配置，AES-GCM 加密数据库密码及可查看 Token；单容器运行，支持离线镜像包。

当前面向**单管理员、单实例**使用，不包含多用户/RBAC、计费或集群共享会话。

## Token IP 白名单

在“Token 管理”中点击“白名单”，每行填写一个 IPv4、IPv6 或 CIDR 网段，最多 100 条。输入框有浅色示例，示例不会自动保存。

- **默认留空，允许所有来源 IP，但仍须有效 Token。**已有 Token 升级后保持不限 IP。
- 填写后只允许匹配的 IP 或网段，其他来源返回 403，不执行查询。保存立即生效，无需重新发布、生成 Token 或修改 curl。
- 当前按直接访问平台端口部署，使用实际连接来源，不信任 `Forwarded`、`X-Forwarded-For`、`X-Real-IP`。保持 `server.forward-headers-strategy: none`；若以后引入网关，需另行配置可信代理识别，不能直接信任任意转发头。
- 共用 NAT 出口的调用方显示相同的出口 IP，可先在仪表盘的“来源 IP 调用统计”中核对实际地址。
- 轮换 Token 保留白名单；清空白名单恢复不限 IP，删除 Token 不删除历史调用统计。

仪表盘新增来源 IP 统计，支持 Token、日期和具体 IP 筛选、分页及每日数值，显示成功、失败、白名单拒绝和最后调用时间。拒绝属于失败的子集，不重复计入总数。只有有效且已发布 Token 的请求归入统计；旧记录没有 IP，不补算来源。IP 统计和白名单均存入现有 SQLite，重建后保留。

管理接口：`PUT /api/admin/proxies/{id}/tokens/{tokenId}/ip-whitelist`，Body 为 `{"allowedIps":["192.168.1.10","192.168.1.0/24"]}`；空数组取消限制。查询 IP 统计使用 `GET /api/admin/usage/ips`，支持 `start`、`end`、`tokenId`、`ip`、`page`、`pageSize`，须管理员登录，修改接口同时校验 CSRF。

## Token 调用统计

管理页面的“调用仪表盘”支持最近 7 天、30 天和自定义日期范围（最多 366 天），点击 Token 可查看单独趋势；“Token 管理”列表也显示累计和今日调用量。

- 一次成功认证、已发布 Token 的查询请求计一次，与结果行数无关；SQL 校验失败、数据库异常、超时、格式错误均计失败。无效或已撤销 Token、未发布代理请求不计入 Token 统计；登录和连接测试等管理操作不计数。
- 按请求开始时的北京时间（Asia/Shanghai）分日，请求处理完成后入库。点击“刷新统计”获取最新数据，进行中的请求暂不显示。
- 从升级后开始累计，旧请求无法补算。重新生成 Token 延续原记录；删除 Token 或代理后保留统计和删除时的备注，并标记“已删除”。
- 统计存入同一 SQLite 数据库，按 Token 和日期原子累加，不保存 SQL、查询结果或 Token 明文。沿用原有数据目录升级、重建容器即可保留记录。
- 适用于使用情况分析，不用于严格计费。进程突然退出或统计写盘失败时，个别请求可能未计入；写盘异常会记录服务日志，不改变查询响应。

管理统计接口为 `GET /api/admin/usage?start=2026-11-01&end=2026-11-12`，可加 `tokenId` 过滤；须管理员登录且已完成首次改密。

## 快速部署

### 1. 构建离线部署包

在具备 **Java 21、Maven 3.9+、Node.js 20+ 和 Docker** 的构建机上执行；构建阶段需要访问依赖仓库。按部署服务器架构选择脚本，跨架构构建需 Docker 构建器支持目标架构。

```bash
git clone https://github.com/1BTU/sql-proxy-platform.git
cd sql-proxy-platform
# x86_64 / AMD64 服务器
bash build_x86.sh
# ARM64 / aarch64 服务器改用以下命令
bash build_arm64.sh
```

两个脚本分别构建 `linux/amd64` 和 `linux/arm64` 镜像，部署脚本和默认端口相同。默认都写入 `release/` 并使用固定文件名、镜像标签；先后构建会替换同名产物。如需同时保留两种架构的包，可分别指定 `OUTPUT_DIR=release/amd64` 和 `OUTPUT_DIR=release/arm64`。这些包是单架构镜像，需按服务器架构选择。

产物位于 `release/`：

```text
release/
├── sql-proxy-platform.tar          # Docker 离线镜像（固定标签 stable）
├── deploy.sh                      # 共用部署脚本，默认端口 3001
├── deploy-3001.sh                 # 正式环境入口
├── deploy-3002.sh                 # 独立测试环境入口
└── sql-proxy-platform-full.tar.gz  # 新服务器完整包，包含以上文件和说明、默认配置
```

### 2. 在服务器上启动

把与服务器架构匹配的 `sql-proxy-platform.tar` 和 `deploy.sh` 放在装有 **Docker、Compose 和 curl** 的 Linux x86_64 或 ARM64 服务器的同一个目录，进入该目录执行：

```bash
bash deploy.sh
```

不用解压镜像 tar，也不用改文件名或指定镜像版本。脚本会导入同目录的镜像并生成运行配置。默认访问 **`http://服务器IP:3001`**。修改对外端口，例如使用 8080：

```bash
SERVER_PORT=8080 bash deploy.sh
```

需要同时运行正式和测试环境时，把三个脚本和镜像放在同一目录，分别执行 `bash deploy-3001.sh` 与 `bash deploy-3002.sh`。默认端口为 3001/3002；测试实例使用独立的 `data-test`、`secrets-test.env`、`config-test` 和 `docker-compose-test.yml`，不会复用正式环境数据。

对于已有的测试目录，如果 `docker-compose.yml` 中的容器名是 `sql-proxy-platform-test`，`deploy-3002.sh` 自动沿用原 `data`、`secrets.env`、`config` 和 Compose 文件。升级时保留原容器的 Compose 项目名，生成配置统一使用 `stable`，强制重建并核对实际镜像，避免导入新包后仍运行 `v1.1.1`。每次部署会重新生成 Compose 文件，端口请通过入口脚本或 `SERVER_PORT` 设置，不要只修改生成文件。

新服务器也可直接解压 `sql-proxy-platform-full.tar.gz`，进入解压目录后运行对应脚本。完整说明见 [部署说明](deploy/README.md)。升级已有服务器时只替换镜像和三个脚本，保留数据、密钥和自定义配置。

首次部署默认账号为 `admin`，初始密码为 `Admin@123456`，**首次登录必须修改密码**。也可在首次部署时指定：

```bash
ADMIN_INITIAL_USERNAME=admin \
ADMIN_INITIAL_PASSWORD='替换为你自己的强密码' \
bash deploy.sh
```

这两个变量只控制首次初始化，不会重置已有管理员。

### 3. 发布第一个代理

1. 登录管理页面，完成初始密码修改。
2. 点击“新建代理”，填写目标数据库地址和**只读账号**，可直接点击表单内的“测试连接”。编辑时密码留空则沿用已保存密码；表单测试不会保存配置或改变已发布代理。
3. 测试成功后，在同一登录会话中 10 分钟内保存相同配置，即可点击“发布”。测试后修改字段、测试过期或配置被其他操作更新时，需重新测试；列表上的“测试”按钮仍保留。
4. 复制页面提供的 Token 和 curl 示例，交给需要查询数据的应用。

只重新测试、未修改配置时，已发布代理保持发布状态；修改连接配置后，已有 Token 暂停，重新测试并发布后恢复。

## 调用查询接口

**`POST /api/v1/query`**，使用请求头 `Authorization: Bearer <Token>` 认证。无需在请求中传数据库地址、账号或密码。

```bash
curl -X POST 'http://localhost:3001/api/v1/query' \
  -H 'Authorization: Bearer dbp_替换为后台生成的Token' \
  -H 'Content-Type: application/json' \
  -d '{"sql":"SELECT 1 AS result","format":"json"}'
```

Oracle 对应 SQL 请使用 `SELECT 1 AS RESULT FROM DUAL`。

请求 Body 只包含以下字段，不需要 `params` 或问号参数占位符：

| 字段 | 必填 | 说明 |
| --- | --- | --- |
| `sql` | 是 | 完整的单条只读 SQL，使用目标数据库支持的语法。 |
| `format` | 否 | 输出格式，默认 `json`，可选值如下。 |

| `format` | 返回内容 | 常见用途 |
| --- | --- | --- |
| `json` | 结构化 JSON，含 `data`、`columns` 等字段 | 业务系统、脚本、AI 工具 |
| `csv` | 包含表头的 CSV 文本 | 数据导出、电子表格 |
| `markdown` | 标准 Markdown 表格，无额外标题或总数 | 文档、报告、对话输出 |
| `html` | HTML 表格页面 | 浏览器展示 |

Postman 中选择 `POST`，Authorization 选择 `Bearer Token`，Body 选择 `raw / JSON`，填入：

```json
{"sql":"SELECT 1 AS result","format":"json"}
```

SQL 不会自动转换数据库方言。例如 Oracle 11g 使用 `ROWNUM`，不能照搬 MySQL 的 `LIMIT`。查询失败时，接口提供错误分类和错误编号，管理员可用编号查找服务端日志。

## 数据库与 Schema 说明

除 `SELECT` / 只读 CTE 外，查询接口支持以下单条命令：

| 数据库 | 只读命令示例 |
| --- | --- |
| MySQL / Doris | `SHOW SCHEMAS`、`SHOW TABLES FROM dianxin`、`SHOW COLUMNS FROM dianxin.report`、`DESC dianxin.report`、`EXPLAIN SELECT * FROM dianxin.report` |
| PostgreSQL | `SHOW SCHEMAS`、`SHOW TABLES FROM dianxin`、`DESCRIBE dianxin.report`、`SHOW search_path`、`TABLE dianxin.report`、`VALUES (1), (2)`、`EXPLAIN SELECT * FROM dianxin.report` |
| 达梦 | `SHOW SCHEMAS`、`SHOW TABLES FROM DIANXIN`、`DESCRIBE DIANXIN.REPORT`；`EXPLAIN SELECT ...` 的结果返回取决于 JDBC 驱动 |
| Oracle | `SHOW SCHEMAS`、`SHOW TABLES FROM HR`、`DESCRIBE HR.EMPLOYEES` |

`SHOW SCHEMAS` 不受代理默认 Schema 限制，返回账号在数据库元数据中可见的名称；Oracle / 达梦按可见对象的所属模式列出。查表、列及实际数据仍遵守 PostgreSQL / Oracle 已配置的单 Schema 范围。Oracle 的 `EXPLAIN PLAN` 会写计划表，不开放；也不开放实际执行查询的 `EXPLAIN ANALYZE`。

| 数据库 | 默认端口 | 配置提示 |
| --- | --- | --- |
| MySQL | 3306 | 填写数据库名称，使用只读账号。 |
| PostgreSQL | 5432 | Schema 可留空，或指定一个默认且允许直接查询的 Schema。 |
| 达梦 DM | 5236 | 使用达梦 JDBC 驱动，SQL 语法以目标实例为准。 |
| Oracle | 1521 | 支持 Service Name / SID，内置 JDBC Thin 驱动，无需 Oracle 客户端。 |

PostgreSQL 配置 Schema 为 `reports` 后，`FROM sales` 默认解析为 `reports.sales`，`FROM reports.sales` 也可使用；直接引用其他 Schema 返回 403。留空时由数据库账号权限和默认搜索路径决定。

Oracle 同样支持配置单 Schema；普通名称按大写规则处理，双引号名称保留大小写，允许内置测试对象 `DUAL` / `SYS.DUAL`。禁止数据库链接。

Schema 限制针对 SQL **直接引用**的对象。视图、同义词、函数内部访问仍由数据库权限决定，不保证底层数据的完全隔离。

> Oracle 11.2.0.1.0 不在当前 JDBC 驱动认证矩阵内，仍需在该版本实库验证连接和认证。项目不会自动降低数据库认证配置。Oracle JDBC 及字符集扩展版本为 `19.32.0.0`。

### MySQL / Doris 的 TLS 连接

MySQL 代理可单独配置 TLS 模式，已有代理升级后保持原行为。若连接测试提示 `mysql_clear_password` 需要加密，请编辑对应的 MySQL 代理，选择 **强制 TLS（不校验证书）**，然后保存、测试并重新发布。不必修改其他代理或关闭数据库的加密要求。

| TLS 模式 | 行为 |
| --- | --- |
| `DISABLED` | 不使用 TLS，兼容已有代理的默认设置。 |
| `REQUIRED` | 强制加密，不回退到明文；不验证服务端身份，适用于可信环境内验证连通性。 |
| `VERIFY_CA` | 强制加密，验证服务端证书的信任链。 |
| `VERIFY_IDENTITY` | 强制加密，验证信任链和主机名；生产环境优先使用。 |

证书验证模式使用 JVM 信任库。私有 CA 需由管理员导入运行环境的信任库；验证主机名时，应使用证书覆盖的 DNS 名称或 IP 地址。连接测试中的错误编号可用于定位服务端日志。

## 数据持久化与升级

部署目录中的以下内容必须保留，并**一起备份**：

- `data/`：SQLite 数据，包含管理员、代理及 Token 配置。
- `secrets.env`：AES 主密钥和首次初始化变量。丢失原主密钥后，历史数据库密码和 Token 无法解密。
- `config/`：自定义运行配置。

升级时用同名的新 tar 和部署脚本替换原文件，在原目录重新运行 `bash deploy.sh`。脚本会用新镜像重建容器，保留 `data/`、`secrets.env` 和 `config/`；不要删除或重新生成原来的 `secrets.env`。

```bash
docker logs -f sql-proxy-platform          # 查看日志
docker stop sql-proxy-platform           # 停止正式环境，不删除宿主机数据
curl http://localhost:3001/api/health      # 健康检查
```

## 安全使用边界

- **必须使用数据库只读账号**，不要配置 DBA 或高权限账号；数据库权限是最终防线。
- Token 等同查询密码，应按应用分别分发；泄露时立即撤销或重新生成。
- 生产环境通过反向代理提供 **HTTPS**，并在 `config/application-prod.yml` 中开启安全 Cookie；不要直接把管理页面暴露到不可信网络。
- 密码在管理 API 中不回显；不要公开数据目录、主密钥或服务日志。
- SQL 防护不是任意数据库函数的沙箱。允许执行的函数及其副作用仍需由数据库权限限制。
- 使用或分发第三方 JDBC 驱动时，请遵守各厂商许可；仓库公开不代表第三方组件许可发生改变。

## 本地开发

技术栈：Spring Boot / Spring Security / Java 21 / SQLite，React / TypeScript / Vite / Ant Design。

后端默认监听 `3000`，部署脚本默认映射到宿主机 `3001`。

```bash
export APP_ENCRYPTION_KEY="$(openssl rand -base64 32 | tr -d '\n')"

cd frontend
npm ci
npm run build
cd ..

mkdir -p src/main/resources/static
cp -r frontend/dist/. src/main/resources/static/
mvn test package
java -jar target/dm-database-api-1.0.0.jar
```

开发时也可单独运行 `frontend` 中的 `npm run dev`，Vite 会把 `/api` 请求代理到本机 `3000`。

后端测试使用 `mvn test`；打包静态资源回归测试要求先构建并合入前端。可选 Oracle 实库测试使用 `SQL_PROXY_ORACLE_TEST_URL`、`SQL_PROXY_ORACLE_TEST_USERNAME`、`SQL_PROXY_ORACLE_TEST_PASSWORD` 环境变量，未提供实库时跳过。

离线镜像使用固定标签 `sql-proxy-platform:stable`。
