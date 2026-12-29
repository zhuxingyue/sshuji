# Phase2.12 迭代四 M4.1 批次一实施方案（脚本工作台 + 双运行时沙箱 + AI_SCRIPT 真实执行）

> 版本：M4.1 批次一（已落地） · 日期：2026-12-25
> 上游规划：《Phase2.11-迭代承诺与重基线方案.md》§3.1（M4.1 承诺 11 项 P0）、《Phase2.5-迭代三Agent独立服务实施方案.md》§13.5/§13.6（结果包、受控入库与沙箱独立服务接缝）、《Phase2.10-迭代三遗留AI规划项整理与后续迭代归集.md》（L-03/L-13）。
> 范围界定：本批次交付「双运行时沙箱最小闭环 + 脚本工作台/静态检查/试运行/版本 + AI_SCRIPT 审批生效后真实执行并受控落表 + 审批中心与 Agent 衔接」；M4.1 承诺中的 `ai-result-ingest`（IngestService 公共抽取）、`ai-eval-scale`（评测扩容与准确率门禁）、`sandbox-credential-vault`（短期凭据注入）与 `ai-script-studio` 的 AI 改稿 diff 采纳列入批次二，不改变本批次准出口径。

---

## 1. 背景与目标

Phase2.11 将 M4 拆为 M4.1（11 项 P0 承诺）与 M4.2（候选池）。M4.1 批次一聚焦「让 AI 脚本与人工脚本在受控沙箱中真正跑通并落表」这条核心闭环，按 8 个里程碑推进：

| 里程碑 | 内容 | 状态 |
| --- | --- | --- |
| m1 | 新建 `sandbox-service`：双运行时执行、白名单/危险调用防护、任务协议、产物区与自测 | 已完成 |
| m2 | 新增 `biz/V31` 迁移：脚本工作台/检查报告/试运行/沙箱任务/版本表 + 脚本权限 | 已完成 |
| m3 | `sdp-back` 脚本模块：静态检查器 + 脚本服务 + `ScriptController` | 已完成 |
| m4 | `sdp-back` 沙箱客户端 + `AI_SCRIPT` 适配器真实执行 + 审批联动 | 已完成 |
| m5 | `sdp-front` 脚本工作台（Monaco 编辑、检查/试运行/版本/提交审批）与路由菜单 | 已完成 |
| m6 | 审批中心脚本检查状态展示 + `agent-service` 工具/技能衔接 | 已完成 |
| m7 | 构建、迁移、服务重启与端到端验证（正常/拦截/越权用例） | 已完成（51/51 通过） |
| m8 | 蓝图进度与文档同步（Phase2.12、Phase2.11 编号登记、README/发布文档） | 已完成 |

对比 Phase2.11 §3.1 的 11 项 M4.1 承诺：

| 能力 key | 批次一进展 | 说明 |
| --- | --- | --- |
| `sandbox-runtime` | 演进中（doing，70） | 双运行时、并发/超时/输出/行数限额、产物回收已落地；容器级隔离待 M4.2 |
| `sandbox-network` | 演进中（doing，60） | 出网白名单 + 内网/元数据地址（SSRF）拦截 + 运行期 socket/net/dns 拦截；NetworkPolicy/iptables 待 M4.2 |
| `sandbox-dependency-policy` | 演进中（doing，70） | 依赖白名单、危险 API/凭据/路径穿越/内网地址/输出契约静态扫描 + 运行期子进程/网络拦截；镜像依赖版本锁定待 M4.2 |
| `sandbox-credential-vault` | 规划中（批次二） | 依赖 M4.5 `credential-vault`；当前脚本凭据由平台经 `SDP_PARAMS` 注入，不落脚本与日志 |
| `sandbox-task-protocol` | 演进中（doing，75） | 异步提交/状态/结果/产物下载/取消、超时、并发上限、TTL、结果包与 `sandbox_task` 台账；对象存储临时区待后续 |
| `ai-script-sandbox` | 已落地（done，100） | `AI_SCRIPT` 占位替换为真实沙箱执行（三重红线），结果经 `CollectExecutor` 受控链落表 |
| `ai-result-ingest` | 规划中（批次二） | 批次一 AI_SCRIPT 已复用 `CollectExecutor` 受控链（无旁路）；`IngestService` 公共抽取与结果包正式契约留批次二 |
| `script-editor` | 演进中（doing，85） | `/scripts` 脚本工作台（Monaco 懒加载、参数/依赖/白名单、检查、试运行、版本、提交审批）；AI 改稿 diff 采纳待批次二 |
| `script-test-harness` | 演进中（doing，75） | `ScriptStaticChecker` + 沙箱试运行 + 检查报告回显工作台/审批中心；与 `ai-eval-scale` 协同的评测门禁待批次二 |
| `ai-script-studio` | 演进中（doing，60） | 脚本草稿生成落库 + 自动快照与静态检查 + 工作台快捷技能；自然语言改稿 diff 采纳待批次二 |
| `ai-eval-scale` | 规划中（批次二） | 每类 `source_type` ≥20 样本、脚本语法 ≥95% / 映射准确率 ≥90% 门禁留批次二 |

---

## 2. 交付物清单

### 2.1 sandbox-service（新增独立进程）

- 位置：`platform/sandbox-service`（Node 24，零第三方依赖，默认 `127.0.0.1:3090`，`npm start` / `npm test`）。
- 运行隔离：
  - `python`：`python3` + 白名单三方包，运行期经 `PYTHONPATH` 注入 `sitecustomize.py` 拦截 socket 与子进程；
  - `node`：`node --permission` + `--require node_guard.cjs` 拦截 net/dns 与子进程，`--allow-fs-read/--allow-fs-write` 限定工作目录。
- 静态准入（提交即扫，失败 `422 STATIC_CHECK_FAILED`）：危险 API/系统命令/动态执行、低级网络模块、硬编码凭据、路径穿越、内网与云元数据地址、外网白名单、依赖白名单（Python：`requests/urllib3/pandas/numpy/pyyaml/dateutil/python-dateutil/beautifulsoup4/bs4/lxml/openpyxl/pytz/simplejson`；Node：`axios/lodash/dayjs/cheerio/csv-parse/jsonpath/node-fetch/uuid`）。
- 任务协议与结果包：`POST /api/v1/sandbox/tasks`（202 受理）→ `GET /api/v1/sandbox/tasks/:id`（摘要）→ `GET .../result`（Result Envelope：`rowCount/schema/previewRows/watermarkHint/warnings/rows/artifact`）→ `GET .../artifact`（JSONL 下载，超 TTL 404）→ `POST .../cancel`；`GET /health` 输出双运行时可用性与并发占用。除 `/health` 外均需 `X-Sandbox-Token`。
- 产物区与清理：`mode=execute` 或超过内联行数上限（默认 200）写 `data/artifacts/<taskId>.jsonl` 并返回 `sha256/bytes/rowCount/ttlHours/expiresAt`；任务记录保留 72h、产物 24h、工作目录任务结束即删，重启时未结束任务标记 `INTERRUPTED`。
- 配置：`sandbox-service/.env`（模板 `.env.example`），含 `SANDBOX_HOST/PORT`、`SDP_SANDBOX_TOKEN`、`SANDBOX_PYTHON_BIN`、并发/超时/输出/行数上限、产物与任务 TTL 等。
- 自测：`npm test`（`node --test test/*.test.mjs`）15 项全通过（正常/拦截/越权/超时/取消/产物/白名单域名解析 IP 放行）。

### 2.2 数据库迁移 `biz/V31`

文件：`platform/sdp-back/src/main/resources/db/migration/biz/V31__iteration4_script_sandbox.sql`（MySQL 5.7 兼容，只增不减）。

| 对象 | 内容 |
| --- | --- |
| `custom_script` 扩展 | `description`、`source_type`（manual/ai_generated/imported）、`network_whitelist`、`timeout_ms`、`last_check_status/hash/time/summary`、`approved_version/hash/time`；索引 `idx_status_time`、`idx_owner` |
| `script_check_report` | 静态检查报告（`content_hash`、`status`、`error/warning` 计数、`findings_json` 行列定位、`source`=workbench/approval/agent） |
| `script_test_run` | 试运行记录（`task_id`、`runtime/mode`、入参/样例输入、状态、错误码、行数、耗时、`schema_json/preview_json/warnings_json/artifact_json`） |
| `sandbox_task` | 平台侧沙箱任务台账（`biz_type`=SCRIPT_TEST/SCRIPT_EXEC、`trace_id`、状态、错误码、行数、耗时、产物 sha256/bytes/过期时间） |
| `script_version` | 版本快照（唯一键 `(script_id, version)`，`source`=save/submit/approve/rollback/agent，`change_note`、`operator_id`） |
| 权限点 | `script:view`、`script:manage`：`r_admin`/`r_scriptdev`/`r_executor` 可管理，`r_auditor`/`r_compliance` 只读；更新 `r_scriptdev` 角色说明 |

### 2.3 sdp-back 脚本模块（`module/m4script`）

- `domain/ScriptStaticChecker`：与沙箱共用准入规则，输出 `PASS/WARN/FAIL` 与行列定位——`PY-DANGER-001~010`（危险模块/系统命令/动态执行/eval/exec/compile/ctypes/pickle/os.system 等）、`JS-DANGER-001~005`、`SEC-001/002`（硬编码凭据/疑似密钥字面量）、`FS-001`（相对路径穿越）、`NET-001`（外网地址未在白名单/未配置白名单）、`NET-002`（内网或云元数据地址）、`DEP-001`（依赖不在白名单内）、`OUT-001`（未检测到结果输出，warning）。
- `domain/ScriptPolicy`：运行时与依赖白名单、语言/大小/超时上限等策略常量。
- `application/ScriptService`：脚本 CRUD 与生命周期状态机（草稿 → 已生效 → 停用），静态检查落报告并更新 `last_check_*` 快照；沙箱试运行落 `script_test_run` 并登记 `sandbox_task`；提交审批前按当前内容重检（FAIL 或过期拒绝）；版本快照 `saveVersionSnapshot` 按阶段优先级（save=1 < agent/rollback=2 < submit=3 < approve=4）推进同版本来源标记；版本查看与回滚；停用。
- `application/SandboxExecutionService` + `infrastructure/SandboxClient`：平台侧调用 `sandbox-service` 提交/轮询/取结果/取消，落 `sandbox_task` 台账（幂等 taskId、traceId、状态、错误码、行数、耗时、产物摘要），沙箱不可用时返回明确业务错误且不影响采集主链路。
- `controller/ScriptController`（`/api/v1/scripts`，`script:view` 查看 / `script:manage` 变更）：
  - `GET /runtime`（沙箱健康、双运行时可用性、令牌开关）、`POST /check`（内联检查，不落库）
  - `GET/PUT/DELETE /{scriptId}`、`POST /{scriptId}/check`、`POST /{scriptId}/dry-run`、`GET /{scriptId}/runs`、`POST /{scriptId}/runs/{runId}/cancel`
  - `POST /{scriptId}/submit-approval`（进入 FR-11 `SCRIPT` 审批）、`GET /{scriptId}/versions`、`GET /{scriptId}/versions/{versionId}`、`POST /{scriptId}/versions/{versionId}/restore`、`POST /{scriptId}/disable`
- 响应视图：`toView` 移除 `approvedHash` 原始字段，改为输出 `approvedMatches`（已生效且 `approvedHash==contentHash`）与 `checkFresh`（最近检查哈希与当前内容一致），避免接口外泄哈希细节同时保证门禁可观测。

### 2.4 AI_SCRIPT 适配器真实执行与审批联动

- `integration/datasource/impl/AiScriptSourceAdapter`（`AI_SCRIPT`）：
  - `probe`：解析可执行脚本（`sourceConfig.scriptId` 显式指定，或按需求匹配最近一次已生效脚本）并探活 `sandbox-service`，返回脚本版本与沙箱状态；
  - `fetch`：执行前红线校验——脚本必须「已生效」且 `approvedHash == contentHash == sha256(content)` 且最近静态检查哈希与内容一致，否则抛出明确原因（如「脚本当前状态为草稿，仅已生效脚本可执行」「静态安全检查记录缺失/过期」）；参数合并顺序为「脚本默认 `params` ← 数据源 `connConfig.params` ← 水位线/上下文注入（`maxRows`、`demandId`、`jobId`、`batchNo`、`traceId`）」；经 `SandboxExecutionService.submitAndWait(runtime, "execute", ...)` 执行并把结果行交给 `CollectExecutor`（字段映射/两级去重/质量评分/加密/水位/入库/审计全链路复用，无旁路）。
  - 数据源 `connConfig` 约定：`{ "scriptId": "SC...", "params": {...}, "maxRows": 500 }`；前端数据源表单已提供 AI_SCRIPT 配置说明与示例。
- 审批联动（`ApprovalController` / `ApprovalService`）：
  - `bizType=SCRIPT` 待办富信息：`checkFresh`、`lastCheckStatus`、`lastCheckSummary`、`latestCheck`（问题明细）、`dependencyManifest`、`networkWhitelist`、`params`、`approvedVersion` 等供审批中心展示检查状态与风险点；
  - 审批通过门禁：要求 `lastCheckStatus ∈ {PASS, WARN}`、`lastCheckHash == contentHash` 且 `sha256(content) == contentHash`，通过后写入 `approved_version/approved_hash/approved_time`、`status=已生效`，并推进 `script_version` 来源为 `approve`；重复审批返回 `40901`；驳回回退草稿。

### 2.5 sdp-front 脚本工作台与审批中心

- 脚本工作台（`ScriptWorkbenchView.vue`，路由 `/scripts`、`/scripts/:id`，懒加载 Monaco 编辑器）：脚本列表与筛选、创建/编辑（语言、说明、参数 JSON、依赖清单、网络白名单、超时）、保存、静态检查（PASS/WARN/FAIL + 行列问题列表）、沙箱试运行（参数与样例输入、预览行与执行日志）、运行记录与取消、版本列表/查看/回滚、提交审批、停用；页面内 AI 助手快捷技能按上下文注入 `scriptId`。
- 审批中心（`ApprovalView.vue`）：`SCRIPT` 待办展示脚本检查状态（`PASS/WARN/FAIL`、是否新鲜、问题摘要、依赖与网络白名单），未检查/过期/FAIL 时给出明确提示与处理指引。
- 路由菜单（`router/index.ts`、`MainLayout.vue`）、状态标签（`SdStatusTag.vue` 增加脚本状态）、数据源列表/表单（`SourceListView.vue` 增加 `AI_SCRIPT` 数据源类型与 `connConfig` 说明）、AI 技能（`utils/aiSkills.ts` 脚本上下文）。

### 2.6 Agent 衔接（sdp-back `AgentToolService` + agent-service）

- `AgentToolService`：`save_script_draft` 保存草稿后写入 `script_version` 快照（`source=agent`）并自动执行静态检查、回显检查结果；`submit-approval` 对 `ai_script` 走 `ScriptService.submitApproval`（复用 FAIL/过期门禁）；审批详情（`get_approval_detail`，`bizType=SCRIPT`）返回 `checkFresh/checkStatus/latestCheck/dependencyManifest/networkWhitelist` 等；脚本相关工具继续按真实用户权限校验并审计。
- `agent-service`：`agents/scriptGen.mjs` 与 `skills.mjs` 补齐脚本工作台上下文与指引（`/scripts` 页面上下文注入 `scriptId`；执行者技能说明 AI_SCRIPT 契约、沙箱限制与「检查 → 试运行 → 提交审批 → 生效」门禁链路）。

---

## 3. 接口与权限速查

| 接口 / 能力 | 权限 | 说明 |
| --- | --- | --- |
| `GET /api/v1/scripts/**`、`GET /api/v1/scripts/runtime`、`GET /{id}/runs`、`GET /{id}/versions` | `script:view` | `r_admin`/`r_scriptdev`/`r_executor`/`r_auditor`/`r_compliance` |
| `POST/PUT/DELETE /api/v1/scripts/**`、`POST /{id}/check|dry-run|submit-approval|disable`、版本回滚、取消运行 | `script:manage` | `r_admin`/`r_scriptdev`/`r_executor`；无权限返回 HTTP 403 + `40301` |
| `POST /api/v1/approvals/SCRIPT/{id}` | 既有审批权限 | 门禁见 §2.4；重复审批 `40901` |
| `POST /api/v1/sources`（`sourceType=AI_SCRIPT`）/`POST /sources/{id}/test` | `source:manage` | 探活解析脚本 + 沙箱健康，不满足红线返回 `ok=false` 与原因 |
| `POST /api/v1/jobs/{id}/run`（AI_SCRIPT 数据源） | 任务执行权限 + 归属 | 走 `CollectExecutor` 受控链，执行记录与结果表可查 |
| `sandbox-service /health`、`/api/v1/sandbox/tasks**` | `X-Sandbox-Token`（`/health` 免鉴权） | 仅内部调用，不暴露到前端 |

---

## 4. 配置与环境变量

- `sdp-back`（`application.yml` `sdp.sandbox.*`）：
  - `SDP_SANDBOX_ENABLED`（默认 `true`，置 `false` 时脚本试运行与 AI_SCRIPT 执行返回沙箱未启用）
  - `SANDBOX_SERVICE_BASE_URL`（本地默认 `http://127.0.0.1:3090`，容器内 `http://sandbox-service:3090`）
  - `SDP_SANDBOX_TOKEN`（必须与 `sandbox-service` 的 `SDP_SANDBOX_TOKEN` 一致）
  - `SDP_SANDBOX_CONNECT_TIMEOUT_MS`（默认 3000）、`SDP_SANDBOX_REQUEST_TIMEOUT_MS`（默认 15000）、`SDP_SANDBOX_POLL_INTERVAL_MS`（默认 300）、`SDP_SANDBOX_MAX_WAIT_MS`（默认 150000）
- `sandbox-service`（`platform/sandbox-service/.env`，模板 `.env.example`）：`SANDBOX_HOST`、`SANDBOX_PORT`、`SDP_SANDBOX_TOKEN`、`SANDBOX_DATA_DIR`、`SANDBOX_PYTHON_BIN`、`SANDBOX_NODE_BIN`、`SANDBOX_MAX_CONCURRENT`、`SANDBOX_DEFAULT_TIMEOUT_MS`、`SANDBOX_MAX_TIMEOUT_MS`、`SANDBOX_MAX_SCRIPT_BYTES`、`SANDBOX_MAX_OUTPUT_BYTES`、`SANDBOX_MAX_ROWS`、`SANDBOX_INLINE_ROW_LIMIT`、`SANDBOX_PREVIEW_ROWS`、`SANDBOX_MAX_NETWORK_WHITELIST`、`SANDBOX_ARTIFACT_TTL_HOURS`、`SANDBOX_TASK_TTL_HOURS`、`SANDBOX_CLEANUP_INTERVAL_MS`。
- `deploy/`：`.env.example` / `.env.production.example` 增加「迭代四 M4.1 脚本沙箱」段（`SDP_SANDBOX_ENABLED`、`SANDBOX_SERVICE_BASE_URL`、`SDP_SANDBOX_TOKEN`）；`docker-compose.yml` 增加 `sandbox-service`（`Dockerfile.sandbox`，仅 `expose: 3090` 不映射宿主端口，数据卷 `sdp-sandbox-data`）并为 `sdp-back` 注入上述变量；`release.sh` 同步构建/导出 `sdp/sandbox-service:${VERSION}`。
- 本地端到端验证提示（环境现象）：`deploy/.env` 中 `SDP_MQ_ENABLED=true` 指向共享 RabbitMQ 时，队列中可能存在其他环境的旧版消费者抢占 `sdp.job.execute` 消息（表现为任务执行走了旧占位逻辑）。本地验证建议以 `SDP_MQ_ENABLED=false` 启动 `sdp-back`（走进程内 `LocalJobPublisher`，确定性最高）；`deploy/.env` 仍保留 `true` 供发布/联调环境使用。

---

## 5. 迁移编号登记

按《Phase2.11》§6「先登记后创建」规则：`biz/V31` 已被本批次实际占用（原表 V31 为 M6 数据服务占位），M6~M13/M5.5 占位统一顺延为 `V32~V40`（批次二占用 `V32` 后再顺延为 `V33~V41`，见 Phase2.13），详见 Phase2.11 §6 已更新登记表。后续 M4.1 批次二 / M4.2 / M4.5 迁移在 `V31` 后顺延分配并回填。

---

## 6. 验证与验收结果

| 验证项 | 方法 | 结果 |
| --- | --- | --- |
| sandbox-service 自测 | `cd platform/sandbox-service && npm test` | 15/15 通过（正常双运行时、危险调用拦截、白名单/内网拦截、依赖白名单、超时、取消、产物、令牌/越权、白名单域名解析 IP 放行） |
| 后端构建 | `mvn -q -DskipTests package` | 成功（`target/sdp-back-1.0.0.jar`） |
| 前端类型检查/构建 | `npm run typecheck` / `npm run build` | 通过 |
| 端到端接口验证 | `.tmp/e2e-m41.py`（本地 `sdp-back` + `sandbox-service`，admin/analyst/auditor 多角色） | **51/51 PASS** |

端到端用例覆盖：

1. 运行时探活：`GET /scripts/runtime`（沙箱可用、python/node 双运行时可执行）；analyst（`r_submitter`，无 `script:view`）访问 `/scripts` 与 `/scripts/{id}` 返回 403。
2. 脚本 A 完整生命周期（Python）：创建 → 静态检查 PASS → 沙箱 `dry-run`（参数 `{keyword,count}` 输出 2 行）→ 提交审批 → 审批待办富信息校验（`checkFresh`/`lastCheckStatus`/`lastCheckSummary`/`latestCheck`/`dependencyManifest`/`networkWhitelist`/`params`）→ 审批通过 → 详情校验（`status=已生效`、`approvedMatches=true`、`approvedVersion=1`）→ 重复审批拦截（`40901`）→ 版本含 `approve` 且版本内容非空。
3. 危险脚本 B（`import os; os.system('id')`）：静态检查 FAIL（含 `PY-DANGER-001`）→ 试运行拒绝 → 提交审批拦截；内联检查：内网 URL 命中 `NET-002`、非白名单依赖 `paramiko` 命中 `DEP-001`。
4. 脚本 C 提交后驳回 → 回退草稿。
5. 脚本 D（JavaScript）：静态检查 PASS + 沙箱试运行成功（node 运行时）。
6. AI_SCRIPT 端到端：创建需求（字段 `k/n`）→ 审批通过（`开发中`）→ 登记 AI_SCRIPT 数据源（指向草稿 B）→ 测试连接 `ok=false` → 绑定需求 → 保存技术映射 → 建任务 → 执行草稿 B 被红线拒绝并记录原因 → 改指已生效脚本 A（`params {keyword:"AI",count:3}`）→ 测试连接 `ok=true` → 执行成功（`row_count=3`）→ 结果 3 行、映射字段 `k=AI-1/2/3`、`n=1/2/3` 正确落表 → 停用脚本 A 后探测拒绝 → 清理脚本 B。

验证过程中修复的真实缺陷：

- `ScriptService.saveVersionSnapshot` 原逻辑对已存在 `(script_id, version)` 直接返回，导致同版本在提交/审批后 `source` 仍停留在 `save`，生命周期来源无法追溯。修复为「同版本同内容按阶段优先级（save < agent/rollback < submit < approve）推进 `source/change_note/operator_id`，不覆盖历史内容」，并新增 `stagePriority` 方法。

---

## 7. 已知限制与批次二待办

| 项 | 当前状态 | 后续安排 |
| --- | --- | --- |
| `ai-result-ingest`（IngestService 公共抽取 + 结果包正式契约） | 批次一 AI_SCRIPT 已复用 `CollectExecutor` 受控链落表（映射/去重/质量/加密/水位/入库/审计无旁路）；尚无独立 `IngestService` 接口与 artifact 幂等键 | M4.1 批次二抽取 `IngestPipeline`，统一结果包（schema/rows/preview/watermarkHint/artifact sha256/TTL）与 `traceId + artifact sha256` 幂等键 |
| `ai-eval-scale`（L-03） | 未开始 | 批次二：按 `source_type` 每类 ≥20 样本，脚本语法 ≥95% / 映射准确率 ≥90% 门禁接入 `test:gate` |
| `sandbox-credential-vault` | 未开始（依赖 M4.5 `credential-vault`） | 凭据中心落地后按 `credentialId` 签发短期只读凭据注入沙箱，任务结束回收 |
| `ai-script-studio` AI 改稿 diff 采纳 | 未开始 | 批次二：自然语言改稿、diff 对比采纳、保留人工编辑优先 |
| `ai-script-debug-loop` 自修复 | 未开始（M4.2 候选池） | 沙箱错误回传模型限定轮次自修复与回退 |
| 容器级隔离与集群化 | 当前为无容器本地最小闭环（子进程 + 权限模型 + 运行时钩子） | M4.2 `sandbox-cluster`/`sandbox-scheduler`：独立镜像、seccomp/只读根文件系统/NetworkPolicy、Worker 池与租约恢复 |
| 对象存储临时产物区 | 当前为本地 `data/artifacts` + TTL | 随 M4.2/M6 对象存储接入迁移，入库后清理与幂等校验 |

---

## 8. 同步清单

- 蓝图数据：`platform/sdp-front/src/views/blueprint/blueprintData.ts`（文件头校准说明、STAGES.M4 `doing` 与 goal/criteria、M4.1 相关能力状态/进度/说明/接口、COMMITMENT 注释）
- 规划文档：`交付方案/Phase2.11-迭代承诺与重基线方案.md`（§6 迁移编号登记表顺延与 V31 登记）
- 入口文档：`采集平台/README.md`（版本说明、目录结构、核心功能、快速开始、文档索引、迁移与配置说明、V31 占用顺延注记）、`发布文档.md`（发布版本、交付物清单、数据库变更、验证清单、已知限制与后续演进）、`platform/deploy/README.md`（sandbox-service 部署与配置）
- 部署产物：`platform/deploy/Dockerfile.sandbox`、`docker-compose.yml`、`.env.example`、`.env.production.example`、`release.sh`
- 服务说明：`platform/sandbox-service/README.md`（协议、契约、配置与边界）
