# 数据采集平台 部署说明（V1.3 / 应用 1.0.0）

模块化单体 `sdp-back`（Spring Boot 3.2.5 / JDK 17+，镜像运行 JDK 21）+ `sdp-front`（Vue 3 + Vite 5 + Element Plus）+
迭代三 Agent 独立服务 `agent-service`（Node 24 LTS，旁路可降级；P1 生成流水线 + P2 对话式 AI 工作台）+
迭代四 沙箱独立服务 `sandbox-service`（Node 24 + python3，旁路可降级；Python/Node 双运行时受控沙箱，端口 3090），
中间件复用现网 MySQL 5.7 / Redis / RabbitMQ / MinIO；数据服务（SERVICE）来源额外对接采集执行服务。
本文覆盖部署产物、本地开发、容器部署、环境变量与验收自检；完整发布与回滚流程见仓库根目录 `发布文档.md`。

## 1. 目录与产物

```
采集平台/platform
├── sdp-back                      # 后端（M1~M8 模块化单体 + Worker 执行链路）
├── sdp-front                     # 前端（Vite 构建产物 dist/）
├── agent-service                 # 迭代三：Agent 独立服务（Node 24，P1 多 Agent 流水线 + P2 对话式 AI 工作台，端口 3080）
├── sandbox-service               # 迭代四 M4.1：沙箱独立服务（Node 24 + python3，Python/Node 双运行时受控沙箱，端口 3090）
└── deploy
    ├── Dockerfile.backend         # 多阶段：maven:3.9-temurin-21 -> temurin-21-jre
    ├── Dockerfile.frontend        # 多阶段：node:20-alpine -> nginx:1.27-alpine
    ├── Dockerfile.agent           # 迭代三：node:24-alpine（Agent 独立服务）
    ├── Dockerfile.sandbox         # 迭代四 M4.1：node:24-alpine + python3（沙箱独立服务）
    ├── nginx.conf                 # SPA 回退 + /api 反代 + gzip + 静态缓存 + 安全响应头 + SSE 长超时（300s）
    ├── docker-compose.yml         # 仅应用层，中间件为外部实例；必填变量做 compose 校验
    ├── .env.example               # 开发/联调环境变量模板（占位符，无真实地址/凭据）
    ├── .env.production.example    # 生产环境变量模板（无真实密钥，需替换全部 CHANGE_ME，含组件准备清单）
    └── release.sh                 # 镜像构建 / 离线导出脚本
```

构建上下文固定为 `platform/` 目录，`Dockerfile.*` 中均以 `sdp-back/`、`sdp-front/`、`agent-service/` 相对路径 COPY。

## 2. 依赖的基础设施与组件准备

应用层容器不包含中间件，部署前请按 `.env.production.example` 顶部清单准备以下外部组件（所有地址/账号/密钥均由环境变量注入，仓库与模板中不包含真实凭据）：

| 组件 | 连接配置 | 用途与准备要点 |
| --- | --- | --- |
| MySQL 5.7.33 | `MYSQL_HOST/PORT/USER/PASSWORD` | 业务库 `sdp_biz`（业务 + Quartz）、结果库 `sdp_result`（采集结果，按需求独立表 + 按月分区）；账号需具备建库/建表/ALTER/INDEX/REFERENCES/TRIGGER 权限 |
| Redis 6.x+（可选降级） | `REDIS_HOST/PORT/USERNAME/PASSWORD` | 分布式锁 / 幂等 / Agent Token 配额计数；支持 ACL 账号，无认证实例留空；不可达时 `SDP_REDIS_ENABLED=false` 降级为进程内锁 |
| RabbitMQ 3.x+（可选降级） | `MQ_HOST/PORT/USER/PASSWORD/VHOST` | 任务投递 + TTL 重试队列；交换机 `sdp.job.exchange` 与队列 `sdp.job.execute` / `sdp.job.retry` 由应用启动时自动声明，账号需具备对应 vhost 的 configure/write/read 权限；`SDP_MQ_ENABLED=false` 回退进程内异步 |
| MinIO | `MINIO_ENDPOINT/ACCESS_KEY/SECRET_KEY` | 结果 CSV 导出（`sdp-export`）、归档（`sdp-archive`）、需求附件（`sdp-attachment`）；桶不存在时首次使用自动创建，建议提前创建并配置保留/备份策略；可用 `SDP_MINIO_ENABLED=false` 降级本地存储 |
| 采集执行服务（可选） | `COLLECTION_SERVICE_BASE_URL`、`COLLECTION_DB_*` | 数据服务（SERVICE）来源触发采集与状态查询，默认端口 5600；结果库 `data_center` 建议单独分配只读账号（勿给写权限） |
| 模型网关（可选，启用 Agent 时） | `AGENT_MODEL*`、`AGENT_MODEL_API_KEY` | OpenAI/DeepSeek 兼容 `/chat/completions`；未配置 Key 时 P1 走规则/模板降级、P2 对话禁用，不影响主链路 |
| 沙箱服务（内置，可选） | `sandbox-service`（compose 内置，镜像 `node:24-alpine` + `python3`） | 迭代四 M4.1：Python/Node 双运行时受控沙箱，脚本试运行与 `AI_SCRIPT` 执行依赖；不映射宿主端口；`SDP_SANDBOX_TOKEN` 与 `sdp-back` 一致；不启用时置 `SDP_SANDBOX_ENABLED=false` |
| 主机/Docker | Docker + Docker Compose v2 | 主机架构与镜像一致；仅对外暴露前端 `FRONT_PORT`，后端默认仅绑定 `127.0.0.1:${BACKEND_PORT}`，`agent-service` 与 `sandbox-service` 不映射宿主端口 |

数据库首次启动自动建库建表：`jdbc:...createDatabaseIfNotExist=true` + 内置 `SchemaMigrator`
按 `db/migration/{biz,result}/V{n}__*.sql` 顺序执行，并写入 `schema_history_biz` / `schema_history_result`。
**不使用 Flyway**（Community 版 9.x 起不再支持 MySQL 5.7），迁移脚本兼容 5.7 语法，账号需具备建库/建表/ALTER 权限。

## 3. 本地开发

```bash
# 后端（8080；JDK 17+、Maven 3.9+）
# application.yml 不内置真实地址/凭据，本地运行前请准备连接配置（二选一）：
#   a) 复制 deploy/.env.example 为 deploy/.env 并按本机/联调环境填写，再加载为环境变量：
#      set -a; source ../deploy/.env; set +a
#   b) 或在 IDE 运行配置中直接设置 MYSQL_* / REDIS_* / MQ_* / MINIO_* / COLLECTION_DB_* 等环境变量
cd sdp-back
mvn -DskipTests package
java -jar target/sdp-back-1.0.0.jar
# 开发环境 profile（采集服务结果库默认库名为 rpa，连接信息仍由环境变量注入）：
# java -jar target/sdp-back-1.0.0.jar --spring.profiles.active=dev

# 前端（5173，/api 代理到 127.0.0.1:8080；Node 20+）
cd sdp-front
npm ci
npm run dev
npm run typecheck   # vue-tsc 类型检查
npm run build       # 生产构建

# 迭代三：Agent 独立服务（3080；Node 24+，零第三方依赖；P1 生成流水线 + P2 对话式 AI 工作台）
cd agent-service
cp .env.example .env   # 填 SDP_AGENT_TOKEN（与 sdp-back 一致）与 SDP_PLATFORM_BASE_URL；需模型生成/对话时再填 AGENT_MODEL_API_KEY
npm run check           # 源码语法检查
npm run test:golden     # P1 离线 golden set 回归（mock 平台 + mock 模型，10 用例）
npm run test:chat       # 对话 golden set 回归（7 用例：工具选择/未确认不执行/越权拦截/版本灰度/JSON 计划兜底/摘要注入/SSE 心跳）
# 或一次跑完：npm test
npm start               # 等价 node --env-file-if-exists=.env src/server.mjs
curl -s http://127.0.0.1:3080/health | jq .   # 关注 chatEnabled=true / toolCount=19 / planFallbackEnabled / chatHeartbeatMs

# 迭代四：沙箱独立服务（3090；Node 24+，零第三方依赖；需要 python3）
cd ../sandbox-service
cp .env.example .env    # 本地可按需留空 SDP_SANDBOX_TOKEN（启动打印 token=open(dev)），否则与 sdp-back 的 SDP_SANDBOX_TOKEN 一致
npm test                # 15 项自测（正常/拦截/越权/超时/取消/产物/域名解析 IP 放行）
npm start               # 默认 127.0.0.1:3090（SANDBOX_HOST/SANDBOX_PORT）
curl -s http://127.0.0.1:3090/health | jq .   # 关注 status=ok / tokenRequired / runtimes.python / runtimes.node
```

后端需设置 `SDP_AGENT_TOKEN`（与 agent-service 一致）后 `/api/v1/ai-tools/**` 才能通过服务令牌鉴权；未设置时该前缀返回 503。未配置 `AGENT_MODEL_API_KEY` 时 Harness 禁用，P1 自动走规则/模板降级（`model=rule-fallback/template-fallback`），P2 对话返回明确提示（`chatEnabled=false`），不影响联调。对话可选变量：`AGENT_CHAT_TIMEOUT_MS`（模型流式超时，默认 120000）、`AGENT_CHAT_MAX_ROUNDS`（单轮工具循环轮数，默认 6）；平台代理侧 SSE 流超时 `SDP_AGENT_STREAM_TIMEOUT_MS`（映射 `sdp.agent-service.stream-timeout-ms`）默认 300000，与 Nginx `/api/` 已配置的 `proxy_read_timeout` / `proxy_send_timeout` 300s 对齐，调整时需同步。

迭代三 P2 收尾（对话治理）变量：平台侧 `SDP_AGENT_CHAT_QUOTA_ENABLED`（对话配额消费开关，默认 `true`）、`SDP_AGENT_CHAT_RATE_LIMIT`（每用户每分钟对话次数上限，默认 `20`）、`SDP_AGENT_CHAT_HEARTBEAT_MS`（平台 SSE 心跳注释帧间隔，默认 `15000`）、`SDP_AGENT_CHAT_RETENTION_DAYS` / `SDP_AGENT_CHAT_RETENTION_CRON`（会话保留期与清理任务，默认 `90` 天 / `0 30 3 * * ?`）；agent-service 侧 `AGENT_CHAT_HEARTBEAT_MS`（默认 `15000`，≤1000 不启用）、`AGENT_PLAN_FALLBACK_ENABLED`（模型不支持 tools 时切 JSON 计划模式兜底，默认 `true`）、`AGENT_PROMPT_VERSION` / `AGENT_SKILL_VERSION`（基线版本）与 `AGENT_PROMPT_GRAY_VERSION` / `AGENT_SKILL_GRAY_VERSION` / `AGENT_GRAY_PERCENT` / `AGENT_GRAY_ROLES` / `AGENT_GRAY_USERS`（提示词/技能灰度，生效版本随 `meta` 返回并在 `/health` 可观测）。

站内用户（前端 `/ai` 对话式 AI 工作台、顶栏全局「AI 助手」抽屉、需求详情页「AI 助手 / AI 草稿」）不直连 `agent-service`，而是经 `sdp-back` 的 `/api/v1/agent/**` 受控代理（JWT + 权限 + 会话归属 + 审计）：本地开发后端默认转发到 `http://127.0.0.1:3080`，可用环境变量 `AGENT_SERVICE_BASE_URL` 覆盖；`SDP_AGENT_SERVICE_ENABLED=false` 可关闭入口（接口返回 50301，不影响人工配置流程）；`SDP_AGENT_SERVICE_TIMEOUT_MS` 控制单次生成/对话请求最长等待（默认 `120000`），SSE 流式对话由 `SDP_AGENT_STREAM_TIMEOUT_MS`（默认 `300000`）控制并与 Nginx `/api/` 读超时 300s 对齐。对话/确认请求由平台对真实用户身份、角色、权限做 HMAC-SHA256 签名后经 `X-Agent-User-Context` / `X-Agent-User-Sig` 透传，工具层按真实用户权限执行并审计；`POST /api/v1/agent/chat` 为 SSE 流式输出（`X-Accel-Buffering: no`），会话落 V29 表 `agent_session` / `agent_message`。

迭代四 M4.1（脚本工作台与沙箱）变量：平台侧 `SDP_SANDBOX_ENABLED`（默认 `true`）、`SANDBOX_SERVICE_BASE_URL`（容器内 `http://sandbox-service:3090`，本地 `http://127.0.0.1:3090`）、`SDP_SANDBOX_TOKEN`（请求头 `X-Sandbox-Token`，与沙箱一致）；sandbox-service 侧 `SANDBOX_HOST`/`SANDBOX_PORT`、`SANDBOX_DATA_DIR`、`SANDBOX_PYTHON_BIN`、`SANDBOX_MAX_CONCURRENT`、`SANDBOX_DEFAULT_TIMEOUT_MS`/`SANDBOX_MAX_TIMEOUT_MS`、`SANDBOX_MAX_SCRIPT_BYTES`/`SANDBOX_MAX_OUTPUT_BYTES`/`SANDBOX_MAX_ROWS`、`SANDBOX_ARTIFACT_TTL_HOURS`/`SANDBOX_TASK_TTL_HOURS` 等（完整见 `sandbox-service/.env.example`）。脚本工作台页面 `/scripts`：静态检查 → 沙箱试运行 → 版本/回滚 → 提交审批；审批通过后 `AI_SCRIPT` 数据源才可执行脚本，执行结果经 `IngestService`/`IngestPipeline` 受控链落表。`sandbox-service` 不可用时试运行会给出中文提示，不影响脚本编辑保存与其余主链路。

迭代四 M4.1 批次二变量：平台侧 `SDP_INGEST_MAX_ENVELOPE_ROWS`（单个结果包最大行数，默认 `5000`，超限拒绝 `40001`）、`SDP_AI_EVAL_REPORTS_DIR`（AI 评测报告归档目录，留空自动探测 `../agent-service/.tmp/eval-reports`；容器部署需将报告目录挂载进 `sdp-back` 并显式设置）；agent-service 评测阈值 `AGENT_EVAL_MIN_SCRIPT_SYNTAX`（默认 `0.95`）、`AGENT_EVAL_MIN_MAPPING_ACCURACY`（默认 `0.90`）、`AGENT_EVAL_MIN_SAMPLES_PER_TYPE`（默认 `20`）；评测报告可由 `GET /api/v1/ai-governance/eval-reports`（需 `script:view`）查询；脚本工作台 AI 改稿经平台 `POST /api/v1/scripts/{id}/ai-rewrite`（需 `script:manage`）转发 `agent-service /api/agent/script-rewrite`，仅返回建议不落库。

也可用 `VITE_API_TARGET=http://<host>:8080 npm run dev` 指向远端后端。

## 4. 容器部署

```bash
cd deploy
cp .env.production.example .env    # 生产环境：替换全部 CHANGE_ME 为实际可达地址与强密钥
chmod 600 .env                     # 限制本地 .env 文件权限
# 开发/联调可使用 cp .env.example .env
docker compose build
docker compose up -d
docker compose ps                  # sdp-back / sdp-agent-service / sdp-sandbox-service / sdp-front 均为 healthy
```

compose 对 `MYSQL_HOST/USER/PASSWORD`、`REDIS_HOST`、`MQ_HOST`、`MINIO_ENDPOINT/ACCESS_KEY/SECRET_KEY`、`JWT_SECRET`、`SDP_CRYPTO_KEY` 等必填项做了 `${VAR:?}` 校验，未配置时会直接报错退出，避免误用默认凭据启动。

访问 `http://<宿主机>:${FRONT_PORT}`，前端所有 `/api/**` 由 Nginx 反代到 `sdp-back:8080`，
浏览器侧同源，无需额外 CORS 配置。镜像版本由 `.env` 中 `APP_VERSION` 控制；`sdp-back` 默认仅绑定宿主机 `127.0.0.1:${BACKEND_PORT}`（供本机自检/运维），
如需内网直连可设置 `BACKEND_BIND` 并配置防火墙；生产建议前置 HTTPS 网关/TLS 终止。
`agent-service` 为迭代三旁路服务（容器内端口 `3080`，访问平台用 `http://sdp-back:8080`），提供 P1 生成流水线与 P2 对话式 AI 工作台；
不启用 Agent 能力时可单独不启动该服务，不影响主链路；若启用则 `.env` 中 `SDP_AGENT_TOKEN` 必须设置为相同的随机长令牌（同时作为用户上下文签名密钥）。
浏览器侧一律经 Nginx `/api/` → `sdp-back` 的 `/api/v1/agent/**` 代理访问，compose 仅 `expose: 3080`，不映射宿主机端口；compose 已为 `sdp-back` 注入 `SDP_AGENT_SERVICE_ENABLED`、`AGENT_SERVICE_BASE_URL`（默认 `http://agent-service:3080`）、`SDP_AGENT_SERVICE_TIMEOUT_MS`（默认 `120000`）、`SDP_AGENT_STREAM_TIMEOUT_MS`（默认 `300000`）。Nginx `/api/` 已配置 `proxy_buffering off`（SSE 必需）与 `proxy_read_timeout` / `proxy_send_timeout` 300s，与 `SDP_AGENT_STREAM_TIMEOUT_MS` 对齐；若调大平台流超时需同步调整 `nginx.conf` 并重建前端镜像。

迭代四 M4.1 `sandbox-service`（容器内端口 `3090`，镜像 `node:24-alpine` + `python3`，不映射宿主端口）提供脚本试运行与 `AI_SCRIPT` 执行；compose 已为 `sdp-back` 注入 `SDP_SANDBOX_ENABLED`、`SANDBOX_SERVICE_BASE_URL`（默认 `http://sandbox-service:3090`）、`SDP_SANDBOX_TOKEN`（与沙箱一致），沙箱产物/任务记录落 `sdp-sandbox-data` 卷。不启用脚本沙箱时置 `SDP_SANDBOX_ENABLED=false` 并可停止该服务，不影响其余主链路。迭代四 M4.1 批次二 compose 已为 `sdp-back` 注入 `SDP_INGEST_MAX_ENVELOPE_ROWS`（默认 `5000`）与 `SDP_AI_EVAL_REPORTS_DIR`（默认空）；如需查询评测报告，请将 `agent-service/.tmp/eval-reports` 挂载到 `sdp-back` 容器并设置该变量。

### 单独构建（离线交付）

```bash
cd deploy
./release.sh 1.0.0 --platform linux/amd64 --save ./sdp-images-1.0.0.tar
# 等价手工命令（构建上下文为 platform/ 目录）：
# docker build -f deploy/Dockerfile.backend  -t sdp/sdp-back:1.0.0  ..
# docker build -f deploy/Dockerfile.frontend -t sdp/sdp-front:1.0.0 ..
# docker build -f deploy/Dockerfile.agent    -t sdp/agent-service:1.0.0 ..
# docker build -f deploy/Dockerfile.sandbox  -t sdp/sandbox-service:1.0.0 ..
# docker save sdp/sdp-back:1.0.0 sdp/sdp-front:1.0.0 sdp/agent-service:1.0.0 sdp/sandbox-service:1.0.0 -o sdp-images-1.0.0.tar
```

目标机导入：`docker load -i sdp-images-1.0.0.tar`，并确保 `.env` 中 `APP_VERSION=1.0.0`。
目标机为 Linux amd64 时建议在 amd64 架构下构建（或在 Apple Silicon 上追加 `--platform linux/amd64`）。

## 5. 验收自检

```bash
# 后端健康（双数据源 + Redis/RabbitMQ 组件状态）
curl -s http://127.0.0.1:8080/actuator/health | jq .

# 登录并取 token
TOKEN=$(curl -s -X POST http://127.0.0.1:8080/api/v1/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"admin123"}' | jq -r .data.token)

# 工作台 / 需求 / 数据服务目录 / 结果表 / 脱敏规则 / 审计
curl -s -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8080/api/v1/dashboard/summary | jq .
curl -s -H "Authorization: Bearer $TOKEN" 'http://127.0.0.1:8080/api/v1/demands?page=1&pageSize=5' | jq .
curl -s -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8080/api/v1/sources/service-catalog | jq .
curl -s -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8080/api/v1/results/tables | jq .
curl -s -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8080/api/v1/compliance/desensitize | jq .
curl -s -H "Authorization: Bearer $TOKEN" 'http://127.0.0.1:8080/api/v1/audits?page=1&pageSize=5' | jq .

# 迭代二：质量治理 / 血缘 / 运行看板 / 链路 / DAG / 甘特 / 告警渠道与静默窗口 / 开放 API / Webhook / SSO / 脱敏生效角色 / 分类分级与用途限制
curl -s -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8080/api/v1/quality/overview | jq .
curl -s -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8080/api/v1/governance/overview | jq .
curl -s -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8080/api/v1/monitor/overview | jq .
curl -s -H "Authorization: Bearer $TOKEN" 'http://127.0.0.1:8080/api/v1/monitor/traces?page=1&pageSize=5' | jq .
curl -s -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8080/api/v1/jobs/dag | jq .
curl -s -H "Authorization: Bearer $TOKEN" 'http://127.0.0.1:8080/api/v1/jobs/timeline?hours=12' | jq .
curl -s -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8080/api/v1/alerts/channels | jq .
curl -s -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8080/api/v1/openapi/docs | jq .
curl -s -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8080/api/v1/webhooks/subscriptions | jq .
curl -s -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8080/api/v1/sso/providers | jq .
curl -s -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8080/api/v1/alerts/silences | jq .
curl -s -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8080/api/v1/compliance/desensitize/roles | jq .
curl -s -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8080/api/v1/compliance/usage | jq .
curl -s -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8080/api/v1/compliance/usage/options | jq .
curl -s -X POST -H "Authorization: Bearer $TOKEN" \
  http://127.0.0.1:8080/api/v1/sources/SRC_DEMO_DB01/robots-check | jq .

# 迭代三：Agent 独立服务探活与平台工具接口鉴权自检（无令牌应返回 503/401，不会放行）
# agent-service 不映射宿主端口，容器部署时在容器内探活（本地开发直接 curl http://127.0.0.1:3080/health）
docker compose exec -T sdp-agent-service node -e "fetch('http://127.0.0.1:3080/health').then(r=>r.text()).then(console.log)"
curl -s http://127.0.0.1:8080/api/v1/ai-tools/demands/DM_DEMO_DB01 | jq .
# 带服务令牌调用（需与 SDP_AGENT_TOKEN 一致）：
# curl -s -H "X-Agent-Token: $SDP_AGENT_TOKEN" http://127.0.0.1:8080/api/v1/ai-tools/demands/DM_DEMO_DB01 | jq .
# 站内 AI 助手代理探活（需登录 JWT，且具备 demand:view 权限；服务未就绪应返回 50301 而非 500）：
curl -s -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8080/api/v1/agent/health | jq .
# 站内代理发起一次生成（推荐；前端「需求详情页 → AI 草稿」即调用此接口，需 demand:edit/create/mapping_edit 任一权限；
# 需求快照→样例 schema 脱敏→脚本草稿→映射草稿落库，不自动提交审批；agent-service 的 /api/agent/run 未在宿主机暴露）：
# curl -s -X POST http://127.0.0.1:8080/api/v1/agent/run -H "Authorization: Bearer $TOKEN" \
#   -H 'Content-Type: application/json' -d '{"demandId":"DM_DEMO_DB01"}' | jq .

# 迭代四 M4.1：sandbox-service 探活（不映射宿主端口，容器内探活；本地开发直接 curl http://127.0.0.1:3090/health）
docker compose exec -T sdp-sandbox-service node -e "fetch('http://127.0.0.1:3090/health').then(r=>r.text()).then(console.log)"
# 脚本工作台运行时信息（需 script:view；analyst 无该权限应返回 403）
curl -s -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8080/api/v1/scripts/runtime | jq .
# 迭代四 M4.1 批次二：AI 评测报告查询（需先在 agent-service 执行 npm run test:eval 或 test:gate 生成报告；需 script:view）
curl -s -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8080/api/v1/ai-governance/eval-reports | jq .
# 结果包受控入库（服务令牌；重复 traceId+artifactSha256+tableKey 返回 duplicate=true）
# curl -s -X POST -H "X-Agent-Token: $SDP_AGENT_TOKEN" -H 'Content-Type: application/json' \
#   -d '{"demandId":"<demand-id>","traceId":"trace-smoke-001","rows":[{"k":"v"}],"artifact":{"sha256":"<64位hex>","bytes":128,"expiresAt":"<ISO时间>"}}' \
#   http://127.0.0.1:8080/api/v1/ai-tools/result-envelopes | jq .

# 迭代三 P2：对话式 AI 工作台（/ai）会话与 SSE 对话自检
# 会话列表（按当前用户隔离）：
curl -s -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8080/api/v1/agent/sessions | jq .
# 流式对话（SSE，逐帧 event: meta/status/delta/tool/card/confirm/done/error；-N 关闭 curl 缓冲）：
# curl -N -X POST http://127.0.0.1:8080/api/v1/agent/chat -H "Authorization: Bearer $TOKEN" \
#   -H 'Content-Type: application/json' \
#   -d '{"message":"查看我的待办审批数量和明细","roleCode":"auditor"}'
# 高危工具确认（前端确认卡片调用；工具层再次校验 confirmedByUser=true 与真实用户权限，未确认返回 40301）：
# curl -s -X POST http://127.0.0.1:8080/api/v1/agent/confirm -H "Authorization: Bearer $TOKEN" \
#   -H 'Content-Type: application/json' -d '{"sessionId":"<sessionId>","tool":"run_job","args":{"jobId":"JB_DEMO_DB01"}}' | jq .
```

默认账号（首次启动由 `BootstrapRunner` 幂等创建，生产上线后请立即修改密码；前端登录页不展示内置账号快捷入口也不预填账号密码）：

| 账号 | 密码 | 角色 | 权限范围 |
| --- | --- | --- | --- |
| admin | admin123 | 管理者（`r_admin`） | 全部模块与操作权限 |
| analyst | analyst123 | 需求提交者（`r_submitter`） | 登记/编辑本人需求、结果查看导出、审批查看 |
| auditor | auditor123 | 审核者（`r_auditor`） | 需求审核、审批中心、结果只读、审计查看 |
| executor | executor123 | 采集执行者（`r_executor`） | 关联数据源、配置/执行本人任务、需求变更、字段新增、技术映射补全、结果查看导出、告警查看与认领/关闭、质量与血缘查看、Webhook 订阅管理 |
| compliance | compliance123 | 数据治理者（`r_compliance`） | 需求只读、结果查看导出、脱敏规则维护、质量规则与批次治理、元数据血缘、审计查看 |

演示数据：数据源 `SRC_DEMO_DB01`、需求 `DM_DEMO_DB01`（已完成）/`DM_DEMO_PENDING`（待审核）、任务 `JB_DEMO_DB01`（每 5 分钟，可手工触发）；
由 `SDP_SEED_DEMO` 控制（本地/联调默认 `true`，生产模板与容器编排默认 `false`，关闭时不写入演示数据，`SRC_DEMO_DB01` 相关自检项可跳过）。内置账号首次创建时日志不输出明文密码，上线后请立即修改初始密码并停用不必要账号。

## 6. 运行要点

- **双数据源**：`bizDataSource`（@Primary）与 `resultDataSource` 均用 Hikari 显式配置，避免属性二次绑定。
- **Quartz 集群**：`QRTZ_*` 表由迁移脚本 V2 创建，`LocalDataSourceJobStore` 绑定业务库；多副本部署时 `org.quartz.scheduler.instanceId=AUTO` 自动组集群。
- **执行链**：需求映射完整性校验（源字段或默认值）→ 拉取（DB 直连 / SERVICE 触发采集服务并增量读取结果库）→ 字段映射/校验/清洗 → 两级去重 → 质量评分 → 写入需求独立结果表（默认表 + 子表，按月分区）→ 更新水位线；全重复批次不落结果，首次空批次触发告警。单次执行按轮次多轮排空：首轮触发采集，后续轮次带 `__sdp_skip_trigger` 标记仅按新水位增量读取（不重复触发采集服务）；每轮最多 `SDP_MAX_FETCH_ROWS`（默认 1000）行，上限 `SDP_MAX_DRAIN_ROUNDS`（默认 50 轮）与 `SDP_MAX_DRAIN_SECONDS`（默认 240 秒），达到上限后剩余数据留待下次调度继续消费；本批不足满批、水位未推进（防无水位字段时死循环）或到达上限时终止。去重 MD5 改为写入结果表成功后再登记（避免写入失败重试时整批被判重丢数据），结果写入与去重登记均按 500 行分片批量提交；质量评分按本次执行累计落库行数/通过行数计算，质量结果与 Webhook 通知每次执行只落一次。任务分布式锁 TTL 覆盖「等待采集完成 + 多轮排空」总时长（`max(job.timeout, 采集等待超时 + maxDrainSeconds) + 120s`）。
- **采集服务接口目录**（`GET /api/v1/sources/service-catalog`）：与采集执行服务路由对齐，覆盖飞瓜智投、抖店、精选联盟、抖音罗盘、飞瓜数据、京东直播、拼多多、淘宝直播 8 个采集平台，共 23 个采集触发接口及 `collectionService` 平台 2 个服务状态接口（`/service/status/is/running` 存活检查、`/service/status/data/status` 运行状态）。精选联盟新增「联盟订单补采」（`/collection/jxlm/order/data/supplement`，参数 `shops` 店铺白名单逗号分隔，结果表 `dd_order_data_shop` / `dd_order_data_server`）；京东直播补采新增 `users` 店铺名称关键词参数；`/service/status/**` 状态类接口不产出结果表，前端保存与后端探测/执行均无需配置结果表。
- **任务状态**：新建任务默认「停用」（仅不注册 Quartz 定时调度）；手动执行不受启停限制；仅「启用」任务参与定时调度。技术映射保存仅在源字段/tableKey 变化时重置关联任务水位。
- **结果存储**：物理表名 `r_<demandId>`（默认表）或 `r_<demandId>_<tableKey>`（数据服务子表），旧宽表 `collect_result` 仅保留只读用于历史回填。
- **合规**：需求须审批生效后才能关联数据源/建任务；结果查询与导出统一实时脱敏；导出不再走审批（仅校验 `result:export`），但必须登记用途与共享范围并受需求声明约束（见下文 FR-08 要点）；写操作 100% 落 `audit_log` 并携带 trace_id。
- **附件与富文本**：需求说明富文本服务端按白名单清洗（防 XSS）；附件与内嵌图片存 MinIO 或本地 `/app/data`，内嵌图片通过 `/api/v1/public/attachments/**` 签名访问。
- **降级**：中间件连接全部由环境变量注入（无内置内网地址）；任一中间件不可达时分别置 `SDP_REDIS_ENABLED=false` / `SDP_MQ_ENABLED=false` 即可回退（锁改进程内、任务改进程内线程池）；MinIO 不可达时置 `SDP_MINIO_ENABLED=false` 改为本地目录存储。
- **安全**：生产必须覆盖 `JWT_SECRET`、`SDP_CRYPTO_KEY`、`SDP_AGENT_TOKEN`、`REDIS_PASSWORD`、数据库/MinIO/采集库凭据，并执行 `chmod 600 .env`；`JWT_SECRET` / `SDP_CRYPTO_KEY` 无内置默认值，未配置时后端启动失败；`SDP_CRYPTO_KEY` 变更会导致历史加密凭据无法解密；生产模板默认 `SDP_SEED_DEMO=false`、`SDP_LOG_LEVEL=info`；前端登录页不展示或预填任何演示账号。
- **启动初始化**：内置账号由 `BootstrapRunner` 首次启动幂等创建（日志不输出明文密码，上线后立即修改初始密码）；演示数据由 `SDP_SEED_DEMO` 控制；初始化失败仅记日志不阻断启动。
- **SSE 流式与超时**：平台代理侧 `SDP_AGENT_STREAM_TIMEOUT_MS`（映射 `sdp.agent-service.stream-timeout-ms`）默认 `300000`，Nginx `/api/` 的 `proxy_read_timeout` / `proxy_send_timeout` 已同步为 `300s` 且 `proxy_buffering off`；调整任一值需保持 Nginx 读超时 ≥ 平台流超时。
- **迭代二·链路追踪**：`job_exec_log` 记录 `fetch_ms / transform_ms / write_ms / quality_ms`，`GET /api/v1/monitor/traces/{traceId}` 返回阶段耗时分解、失败环节、质量分与关联告警/通知；迁移前的历史批次阶段耗时为空。
- **迭代二·告警通知**：规则 `notify_channel` 为渠道数组（`LOG/WEBHOOK/EMAIL/IM/TICKET`），HTTP 类渠道读取 `SDP_ALERT_*_URL`，未配置记为「未配置」；失败按退避重试，超限转「待人工处理」并可在页面手动补发；同一规则+任务在 `repeat_interval` 内收敛不重复轰炸。
- **迭代二·静默窗口**（`alert_silence`，V25）：按「规则 / 任务 / 级别」三维匹配（留空表示不限），仅在「监控告警 → 静默窗口」维护（`monitor:view` 查看 / `monitor:manage` 维护）。窗口内命中的通知记为「已静默」且不外发、不计尝试次数，窗口结束后不补发；告警记录本身照常落库并可在告警列表认领/关闭；人工补发（通知记录「补发」）忽略静默窗口强制送达。
- **迭代二·开放 API**：`/open-api/v1/**` 需 `X-App-Key / X-Timestamp / X-Nonce / X-Signature / X-Request-Id`（HMAC-SHA256），时间戳偏移、nonce 与幂等 TTL 由 `SDP_OPENAPI_*` 控制；管理端在「系统 → 开放 API」维护凭据、查看文档与在线调试。
- **迭代二·Webhook**：订阅 `events` 为事件数组（如 `["result.ready"]`），投递带 `X-SDP-Event / X-SDP-Delivery / X-SDP-Timestamp / X-SDP-Signature`；失败退避重试，超限转「待人工处理」并触发 `ar_webhook_fail` 告警。
- **迭代二·数据权限**：结果表清单/分页/详情/字段映射/质量/导出/导出记录均受行级范围限制——仅具备需求提交者角色的账号只能访问本人创建的需求结果（管理者/执行者/审核者/治理者跨需求可见）；字段级脱敏对管理者与数据治理者回明文，其余角色按脱敏规则处理。
- **迭代二·脱敏生效角色**（`desensitize_rule.role_scope`，V25）：规则可配置生效角色编码数组（JSON，角色清单来自 `GET /api/v1/compliance/desensitize/roles`，非法角色编码返回 40001）。为空时沿用「除管理者/数据治理者外一律脱敏」的默认行为；非空时仅对声明角色脱敏且不再受内置明文角色限制（可对管理者/数据治理者脱敏）；结果列表、行详情与 CSV 导出统一经 `maskData` 生效。
- **迭代二·字段分类分级**（`desensitize_rule.security_level`，V26）：四级口径——公开=不脱敏；内部=默认行为（非明文角色脱敏，可用 `role_scope` 收窄）；敏感=未声明 `role_scope` 时全员脱敏（含管理者/数据治理者）；机密=入库前 AES-256/GCM 加密（`ENC(...)`）且出参默认全员 `***`，仅 `role_scope` 显式授权角色可解密看明文（未填分级按「内部」，历史规则行为不变）。字段映射接口 `GET /api/v1/results/mapping` 返回 `securityLevel / sensitiveType` 供前端打标；分级按字段名全局生效。
- **迭代二·用途与出境**（`collect_demand` / `export_record`，V26）：需求登记可声明允许用途（`usage_limit`，多选，空=不限制）、共享上限（`share_scope`：仅本人<部门内<跨部门<对外共享，默认部门内）与是否涉及出境（`cross_border`）；数据治理者在「合规 → 用途与出境」维护出境评估结论（`PUT /api/v1/compliance/usage/{demandId}/cross-border`，`compliance:manage`）。导出必须登记 `purpose` + `shareScope`（可选 `crossBorder`），超出需求声明返回 40001、出境评估未通过返回 40301；导出记录留存 `purpose / share_scope / cross_border / max_level`（本次涉及最高分级）。
- **迭代二·Robots 遵从**（`data_source.robots_*`，V26）：仅网页/API 类数据源适用，在数据源列表/详情点击「Robots 校验」（`POST /api/v1/sources/{id}/robots-check`，`source:manage` 且仅限创建人/管理员）以平台 UA `sdp-collector` 拉取目标站 `robots.txt`（超时 3 秒、正文≤ 64KB），结果分为允许/禁止/不适用/未校验并留存命中规则摘要与校验时间；采集执行仅在「禁止」时拦截（报 40301 并记执行失败），未校验不阻断存量作业。
- **迭代三·Agent 独立服务**（`agent-service` + `agent_trace` V27 + `agent_mapping_draft` V28 + `agent_session`/`agent_message` V29）：独立 Node 24 服务（默认 3080），旁路可降级。Agent 不直连业务库、不持凭据，全部能力经 `/api/v1/ai-tools/**` 受控调用，鉴权为服务令牌 `X-Agent-Token`（两边 `SDP_AGENT_TOKEN` 必须一致；未配置时接口返回 503，令牌无效 401，与站内 JWT / 开放 API HMAC 隔离）。
  - **P1 生成流水线**：内部为编排者 + 三个专职 Agent（需求解析/脚本生成/映射生成），按 `RECEIVE→（配额检查）→PARSE→SCRIPT→MAPPING→APPROVAL` 状态机执行并逐阶段写 `agent_trace`。数据源 schema 对 DB 源做限量样例拉取（5s 超时、最多 5 行）并强制脱敏（`maskForAgent` 不看角色豁免），FILE/API 走适配器拉样，SERVICE 返回 `fieldsStatus=UNSUPPORTED`；脚本草稿落 `custom_script`（`status=草稿`，`demand_id+content_hash` 幂等）；映射草稿落 `agent_mapping_draft`（幂等，审批前不写 `field_mapping`）；提交审批（`/api/agent/submit` → `/api/v1/ai-tools/submit-approval`）为高危操作，工具层强制校验 `confirmed_by_user=true` 否则 403，`ai_script`→FR-11 `SCRIPT` 流程、`ai_mapping`→`MAPPING` 流程，审批中心待办/决策/记录支持 `DEMAND/SCRIPT/MAPPING`。Harness 接缝调用 OpenAI 兼容 `/chat/completions`（`AGENT_MODEL_*` 环境变量，未配 Key 禁用并降级）；三级降级（主模型→轻量模型→模板/规则）+ JSON 校验失败纠错重试 1 次；`/api/v1/ai-tools/quota/consume` 按自然日+需求累计 Token（Redis，不可用降级本地计数），超限本轮降级为 `quota-fallback`。
  - **P2 对话式 AI 工作台**：前端 `/ai` 三栏工作台 + 顶栏全局「AI 助手」抽屉（需求详情页「AI 助手」打开全局抽屉、「AI 草稿」保留旧弹窗）。`POST /api/v1/agent/chat` 为 SSE 流式（事件 `meta/status/delta/tool/card/confirm/done/error`，`X-Accel-Buffering: no`）；平台代理 `GET /api/v1/agent/sessions`、`GET/DELETE /api/v1/agent/sessions/{id}`、`POST /api/v1/agent/confirm`，会话落 V29 `agent_session` / `agent_message`（按用户隔离、逻辑删除，`meta_json` 保存 tools/cards/confirms/confirmResult/error），审计 `assistant.chat`。agent-service 侧 `skills.mjs` 提供 5 类角色技能（`general/submitter/executor/auditor/governor`），`tools/registry.mjs` 注册 18 个受控工具（读取 12 / 普通动作 1 / 高危需确认 5：`create_source`、`bind_demand_source`、`update_technical_mappings`、`create_job`、`run_job`）；平台 `AgentToolService` 按真实用户权限执行并审计 `tool.<name>`，`search_knowledge` 为内置静态知识条目（topK≤5）。高危双层门禁：模型只发确认卡片不执行，用户确认后经 `/api/v1/agent/confirm` → agent-service `/api/agent/tool-execute`（`confirmedByUser=true`）→ 平台 `/api/v1/ai-tools/execute`（`requireConfirm` 再校验，否则 40301）。用户上下文由平台 `AgentContextService` 以 `SDP_AGENT_TOKEN` 做 HMAC-SHA256 签名（头 `X-Agent-User-Context` + `X-Agent-User-Sig`），平台 `AgentToolAuthFilter` 验签还原真实用户身份/权限。上下文限制：历史 ≤16 条、用户消息 ≤4000 字符、工具结果 ≤12000 字符、单轮工具循环 ≤6 轮；`AGENT_CHAT_TIMEOUT_MS` 默认 120000、`AGENT_CHAT_MAX_ROUNDS` 默认 6、平台 SSE 流超时 `sdp.agent-service.stream-timeout-ms` 默认 300000。对话当前未接入配额；提交者/审核者/治理者角色以只读分析与建议为主，不提供代提交/代审批写入工具。
  - **运维与验收**：站内入口经 `sdp-back` 的 `/api/v1/agent/**` 受控代理（站内 JWT + 权限 + 会话归属 + 审计，代理层对 `submit` 再次强制 `confirmedByUser=true`；`SDP_AGENT_SERVICE_ENABLED`/`AGENT_SERVICE_BASE_URL`/`SDP_AGENT_SERVICE_TIMEOUT_MS` 控制，不可用时返回 50301 不影响人工流程）；`agent-service` 内置 `npm run check` 与 `npm run test:golden`（离线 mock 平台 + mock 模型，10 用例）；P2 收尾与 P3 自动化采集/沙箱独立服务见 `agent-service/README.md` 与 `交付方案/Phase2.5-迭代三Agent独立服务实施方案.md` §12~§13。

- **迭代四·脚本工作台与沙箱**（`sandbox-service` + `biz/V31`）：静态准入（危险 API/系统命令/动态执行/硬编码凭据/路径穿越/内网与云元数据地址/外网白名单/依赖白名单）→ 沙箱试运行 → 版本快照 → 提交审批（按当前内容重检）→ 审批通过（检查结论 PASS/WARN 且检查哈希与内容哈希一致）→ 已生效；`AI_SCRIPT` 数据源执行前三重红线（已生效 + 审批哈希=内容哈希=sha256(内容) + 检查新鲜且非 FAIL）。`sandbox-service` 提供任务协议 `/api/v1/sandbox/tasks`（除 `/health` 外均校验 `X-Sandbox-Token`）与结果产物区 `data/artifacts`（TTL 24h、任务记录 72h、工作目录任务结束即删）；`SDP_SANDBOX_ENABLED=false` 或沙箱不可用时脚本试运行与 `AI_SCRIPT` 执行不可用，不影响其余主链路。本地联调若共享 RabbitMQ 存在其他环境消费者抢占 `sdp.job.execute`，可临时 `SDP_MQ_ENABLED=false`（`deploy/.env` 发布配置保持 `true`）。
- **迭代四·批次二结果包受控入库与 AI 评测**（`biz/V32` + `ai-eval-scale` + AI 改稿）：`result_ingest_record` 入库台账（唯一键 `trace_id + artifact_sha256 + table_key`）；`IngestService.ingestTable` 统一 `CollectExecutor` 与结果包入库，`POST /api/v1/ai-tools/result-envelopes`（服务令牌）受控接收 AI/沙箱结果包（校验需求状态/归属/映射/行数上限/artifact TTL，返回脱敏预览 ≤5 行）；`AI_SCRIPT` 执行日志 `exec_type=ai_generated`；`ai-eval-scale` 80 条分类型样本离线评测（模拟模型 `eval-sim-llm`，`simulated=true`）与 `test:gate` 四套件 114 用例门禁，报告归档 `agent-service/.tmp/eval-reports` 并可经 `GET /api/v1/ai-governance/eval-reports`（`script:view`）查询；脚本工作台 AI 改稿 `POST /api/v1/scripts/{id}/ai-rewrite`（`script:manage`）仅返回建议与变更说明，人工确认采纳仅回填编辑器。

## 7. 常见问题

| 现象 | 处理 |
| --- | --- |
| 启动报 `pool is sealed` | 不要给数据源 Bean 挂 `@ConfigurationProperties`，参数用 `@Value` 注入后 set |
| Quartz `DataSource name not set` | 双数据源下需 `QuartzConfig` 注入 `bizDataSource` 且 jobStore 用 `LocalDataSourceJobStore` |
| `Invalid bound statement (not found)` | `@MapperScan` 只能精确到 `**.mapper`，不能扫到含业务接口的父包 |
| 导出下载 403 | 预签名链接默认 30 分钟有效，过期重新调用 `/results/exports/{id}/url` |
| 迁移失败 | 检查账号是否有建库/建表/ALTER 权限；脚本为 MySQL 5.7 兼容语法，勿引入 8.0 特性 |
| 建任务/执行被拒绝（映射不完整） | 由采集执行者/管理者在需求详情「补全技术映射」补齐缺失的源字段或默认值 |
| 采集结果无新数据 | 检查采集执行服务（SERVICE 来源）是否在 5600 端口可用、任务是否被触发、增量基线是否已到源表最大值 |
| 单次执行未消费完全部新增数据 | 单次执行最多排空 `SDP_MAX_DRAIN_ROUNDS` 轮（默认 50，每轮最多 `SDP_MAX_FETCH_ROWS` 默认 1000 行）且受 `SDP_MAX_DRAIN_SECONDS`（默认 240 秒）约束，超出部分留待下次调度继续消费；若日志提示「水位未推进」需检查字段映射是否配置了水位字段且源数据水位递增；也可调大 `SDP_MAX_DRAIN_ROUNDS` / `SDP_MAX_DRAIN_SECONDS` 后重启服务 |
| 数据源凭据解密失败 | 确认 `SDP_CRYPTO_KEY` 与加密时一致（未在升级时误改） |
| 告警通知记录为「未配置」 | 对应渠道端点未配置，填写 `SDP_ALERT_WEBHOOK_URL` / `SDP_ALERT_EMAIL_URL` / `SDP_ALERT_IM_URL` / `SDP_ALERT_TICKET_URL` 后重新触发 |
| 告警通知记录为「已静默」 | 命中了生效中的静默窗口（错误信息含窗口名称）；如需立即送达可在通知记录手动「补发」，或在「监控告警 → 静默窗口」停用/删除对应窗口 |
| 脱敏规则对某角色不生效 | 检查规则「生效角色」是否为空：为空时管理者/数据治理者默认明文；需对指定角色（含管理者）遮蔽时请显式配置生效角色 |
| 结果字段全部显示 `***` | 该字段命中了「机密」分级且当前角色不在规则的生效角色名单内；在「合规 → 脱敏规则」将需授权角色加入生效角色 |
| 导出被提示用途/共享范围不合规 | 导出前在需求登记中声明允许用途与共享上限（共享范围只能收窄不能放宽）；出境导出需需求声明涉及出境且评估为「已通过」 |
| 任务执行报「Robots 校验未通过」 | 目标站点 `robots.txt` 禁止平台 UA 采集该路径；更换采集路径/数据源，或在获得站点授权后由数据源负责人重新校验（仅「禁止」会阻断） |
| Robots 校验结果一直为「未校验」 | 后端无法访问目标站 `robots.txt`（出网限制/DNS/超时 3 秒）；详情会记录失败原因，确认部署环境可访问该站点后重试 |
| 链路详情阶段耗时为空 | 迁移（`result/V2`）之前的历史批次未记录阶段耗时，新执行批次会正常回写 |
| 开放 API 报签名/重放错误 | 核对 `X-Timestamp` 与服务器时间差（`SDP_OPENAPI_SKEW_SECONDS`）、`X-Nonce` 是否复用、签名串与文档一致 |
| Webhook 投递失败/待人工处理 | 检查订阅地址可达性与返回码；在「系统 → Webhook 推送 → 投递记录」查看 payload 与错误并手动重试 |
| `/api/v1/ai-tools/**` 返回 503 | 平台未配置 `SDP_AGENT_TOKEN`（安全默认拒绝服务）；为 `sdp-back` 与 `agent-service` 配置相同随机令牌后重启 |
| `/api/v1/ai-tools/**` 返回 401 | 请求头 `X-Agent-Token` 与平台 `SDP_AGENT_TOKEN` 不一致；核对两边 `.env` |
| `agent-service` 报调用平台失败（50301） | 检查容器内 `SDP_PLATFORM_BASE_URL` 是否可达（容器内应为 `http://sdp-back:8080`）与 `sdp-back` 健康状态 |
| Agent 生成结果为模板占位（`template-fallback`/`rule-fallback`） | 未配置 `AGENT_MODEL_API_KEY`（Harness 禁用），或模型调用失败已按三级降级回退到确定性模板/规则；配置模型 Key 并确认模型地址可达后重试（见 `agent-service/README.md`） |
| Agent 本轮全部走 `quota-fallback` | 当日该需求累计 Token 已达 `SDP_AGENT_DAILY_TOKEN_LIMIT`（默认 200000）；调大限额或等次日重置，或在 `agent-service` 设置 `AGENT_QUOTA_ENABLED=false` 临时跳过配额 |
| Agent 生成脚本/映射后审批中心待办无记录 | 草稿需经人工确认后调用 `/api/v1/agent/submit`（或前端「AI 助手」中的「确认提交…审批」，`confirmedByUser=true`）才进入「待审批」；审批中心待办页可按业务类型切换 `需求/采集脚本/字段映射` |
| 前端 AI 助手提示「AI 智能体服务未启用/不可用/超时」（50301） | 站内代理转发失败：确认 `agent-service` 已启动健康（容器部署在容器内探活：`docker compose exec -T sdp-agent-service node -e "fetch('http://127.0.0.1:3080/health').then(r=>r.text()).then(console.log)"`，关注 `status=UP`、`chatEnabled`、`toolCount`；本地开发 `curl http://127.0.0.1:3080/health`）、`sdp-back` 的 `AGENT_SERVICE_BASE_URL` 可达（容器内应为 `http://agent-service:3080`）、`SDP_AGENT_SERVICE_ENABLED` 未置 `false`；长耗时生成/对话可调大 `SDP_AGENT_SERVICE_TIMEOUT_MS` / `SDP_AGENT_STREAM_TIMEOUT_MS`（与 Nginx `/api/` 读超时对齐）。此降级不影响人工配置与审批流程 |
| `/ai` 对话返回模型 401 或提示模型不可用 | 核对 `agent-service` 的 `AGENT_MODEL_BASE_URL` / `AGENT_MODEL_API_KEY` / `AGENT_MODEL` / `AGENT_LIGHT_MODEL`（本地开发看 `agent-service/.env`，容器部署看 `deploy/.env` 并传入容器）是否与模型网关一致（模型名需网关实际可用，部分网关使用自定义模型名）；修改后重启并查看日志（容器部署 `docker compose logs -f sdp-agent-service`，本地开发看进程输出）。`/health` 中 `chatEnabled=false` 表示未配置 API Key |
| SSE 对话卡住或中途被截断 | 确认 Nginx `/api/` 已设置 `proxy_buffering off` 与 `X-Accel-Buffering: no`；Nginx `/api/` 已默认 `proxy_read_timeout`/`proxy_send_timeout` 300s 并与 `SDP_AGENT_STREAM_TIMEOUT_MS`（映射 `sdp.agent-service.stream-timeout-ms`，默认 300000）对齐，若调整任一侧需同步且保持 Nginx 读超时 ≥ 平台流超时；同时核对 `AGENT_CHAT_TIMEOUT_MS`（默认 120000） |
| 对话中高危操作未执行或报 40301 | 高危工具（`create_source`/`bind_demand_source`/`update_technical_mappings`/`create_job`/`run_job`）必须由用户在界面确认卡片点击确认，经 `/api/v1/agent/confirm` 携带 `confirmedByUser=true` 执行；直接调用或绕过确认会被工具层 `requireConfirm` 拒绝（40301）；同时需确认当前用户对该业务对象有对应权限与归属 |
| `/ai` 或顶栏「AI 助手」入口不可见/报「请重新登录」 | 对话接口要求已登录 JWT（`isAuthenticated()`）；菜单入口按路由 meta 与角色动态生成，退出重新登录并确认 Token 有效；若后端 `SDP_AGENT_SERVICE_ENABLED=false` 仅关闭转发，不影响菜单展示 |
| 对话会话列表为空或提示会话不存在 | 会话按登录用户隔离（`agent_session.user_id`），逻辑删除后不再返回；确认 V29 迁移已执行（`agent_session` / `agent_message` 表存在）且使用本人账号查看 |
| 需求详情页看不到「AI 助手」/「AI 草稿」按钮 | 「AI 草稿」按 `demand:edit` / `demand:create` / `demand:mapping_edit` 任一权限显示（如 `admin`、`analyst`、`executor`）；`auditor`/`compliance` 等只读角色不显示。顶栏「AI 助手」抽屉面向所有已登录用户，按角色提供只读分析技能 |
| 脚本试运行提示沙箱不可用/超时 | 确认 `sandbox-service` 已启动且 `/health` 正常（容器部署 `docker compose exec -T sdp-sandbox-service node -e "fetch('http://127.0.0.1:3090/health').then(r=>r.text()).then(console.log)"`，本地 `curl http://127.0.0.1:3090/health`，关注 `status=ok`、`runtimes.python/node`）；核对 `sdp-back` 的 `SANDBOX_SERVICE_BASE_URL`（容器内应为 `http://sandbox-service:3090`）、`SDP_SANDBOX_ENABLED` 未置 `false` 与 `SDP_SANDBOX_TOKEN` 一致 |
| 沙箱任务返回 401 或脚本接口返回 403 | `sandbox-service` 返回 401 表示 `X-Sandbox-Token` 与 `SDP_SANDBOX_TOKEN` 不一致（核对两边 `.env`）；平台 `/api/v1/scripts/**` 返回 403 表示当前账号缺少 `script:view`/`script:manage`（`analyst` 无权限，使用 `admin`/`executor`） |
| 脚本无法试运行或提交审批/执行被拒 | 静态检查存在 error 级规则（`PY-DANGER-*`/`JS-DANGER-*`/`SEC-*`/`FS-*`/`NET-*`/`DEP-*` 等）时阻断试运行与提交，按检查报告规则码修正后重新检查；`AI_SCRIPT` 执行被拒需确认脚本为「已生效」、内容与审批哈希一致且检查未过期（修改内容后需重新检查并提交审批） |
| `eval-reports` 返回 `count=0` | 先在 `agent-service` 执行 `npm run test:eval`（或 `test:gate`）生成报告到 `.tmp/eval-reports`；容器部署需将该目录挂载进 `sdp-back` 并设置 `SDP_AI_EVAL_REPORTS_DIR`（本地默认探测 `../agent-service/.tmp/eval-reports`） |
| AI 改稿返回降级或提示不可用 | 确认 `agent-service` 健康且 `AGENT_MODEL_API_KEY` 已配置（未配置时走降级并标 `degraded=true`）；无 `script:manage` 时平台接口返回 403；AI 改稿不会自动保存/试运行/提交，需人工确认采纳后手动操作 |
