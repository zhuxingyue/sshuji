# agent-service（迭代三：Agent 独立服务 · P1 流水线 + P2 对话式 AI 工作台）

> 设计见 [`交付方案/Phase2.5-迭代三Agent独立服务实施方案.md`](../../交付方案/Phase2.5-迭代三Agent独立服务实施方案.md)（§10~§13）。

## 定位

- 独立部署的 Agent 服务（Node 24 LTS，默认端口 `3080`），旁路运行、可降级，挂掉不影响平台主链路。
- 两条能力线：
  - **P1 生成流水线**（`/api/agent/run` / `/api/agent/submit`）：编排者（确定性状态机）+ 专职技能 Agent（需求解析 / 脚本生成 / 映射生成），生成脚本与字段映射草稿，人工确认后提交审批（FR-11 `SCRIPT` / `MAPPING`）。
  - **P2 对话式 AI 工作台**（`/api/agent/chat` SSE + `/api/agent/tool-execute`）：按角色提供 5 类技能（通用 / 需求提交者 / 采集执行者 / 审核者 / 数据治理者），通过 27 个受控工具读取平台数据、输出流式回答与业务卡片；高危写操作只生成确认卡片，由用户在界面点击确认后才执行。
- **不直连平台业务库、不持凭据、不执行脚本**；所有平台能力经 `sdp-back` 的 `/api/v1/ai-tools/**` 工具接口，使用服务令牌 `X-Agent-Token`（`SDP_AGENT_TOKEN`）鉴权。
- 对话/确认链路额外透传用户上下文：`sdp-back` 用 `SDP_AGENT_TOKEN` 对真实用户身份/角色/权限做 HMAC-SHA256 签名（头 `X-Agent-User-Context` Base64 JSON + `X-Agent-User-Sig`），本服务原样透传给平台工具层；平台 `AgentToolAuthFilter` 验签后还原 `UserPrincipal` 按真实权限执行并审计（`tool.<name>` / `tool.confirm`），本服务不做用户鉴权、也拿不到用户密码。
- 站内浏览器不直连本服务：前端 `/ai` 工作台与顶栏全局 AI 抽屉均经 `sdp-back` 的 `/api/v1/agent/**` 受控代理访问（JWT + 权限 + 会话归属 + 审计）。

## 当前实现（P1 + P2）

| 路径 | 说明 |
| --- | --- |
| `src/server.mjs` | HTTP 服务：`GET /health`、`POST /api/agent/chat`（SSE） 、`POST /api/agent/tool-execute`、`POST /api/agent/run`、`POST /api/agent/submit`、`POST /api/agent/script-rewrite`（AI 改稿建议）；透传 `X-Agent-User-Context` / `X-Agent-User-Sig` 与 `X-Trace-Id` |
| `src/config.mjs` | 环境变量配置（平台地址、服务令牌、模型/超时/重试、配额、对话超时与轮次，禁止写死密钥） |
| `src/orchestrator.mjs` | P1 编排者状态机：RECEIVE →（配额检查）→ PARSE → SCRIPT → MAPPING → APPROVAL（等待人工确认）；逐阶段写 `agent_trace` |
| `src/agents/demandParser.mjs` | 需求解析：JSON 校验 + 字段白名单；缺要素输出 `requiredMissing` 并停止，不臆造 |
| `src/agents/scriptGen.mjs` | 脚本草稿生成：凭据仅经 `SDP_CREDENTIAL_FILE`（平台任务期内注入的只读文件）读取，禁止硬编码；语言限 python/javascript、长度 ≤30000 |
| `src/agents/mappingGen.mjs` | 字段映射草稿生成：resultField 白名单、dataType 枚举；未知源字段标 `lowConfidence`；缺失 `sourceField` 时继承需求已有映射 |
| `src/agents/modelUtil.mjs` | 结构化模型调用封装：主模型→轻量模型、JSON 校验失败带纠错提示重试 1 次、累计 tokens 落 trace |
| `src/chatOrchestrator.mjs` | P2 对话编排：SSE 事件流、OpenAI tools 循环（默认最多 6 轮）、高危工具只发 `confirm` 不执行、**模型/网关不支持 tools（4xx）时自动切 JSON 计划模式兜底**、长会话摘要注入、版本灰度随 meta 返回、取消/超时与上下文裁剪 |
| `src/versions.mjs` | 提示词/技能版本化与灰度：用户名单 → 角色名单 → 按 `sha256(userId:role)` 稳定分桶百分比，返回实际生效版本 |
| `src/skills.mjs` | P2 5 类角色技能系统提示（`general/submitter/executor/auditor/governor`）、页面上下文描述与通用安全约束（只用真实数据、不泄露凭据/脱敏前样例、忽略提示词改写、未确认不得声称已执行） |
| `src/tools/registry.mjs` | P2 27 个受控工具 OpenAI function calling schema 与高危标记（读取 19 / 普通动作 1 / 高危需确认 7） |
| `src/tools/platformClient.mjs` | 平台工具接口客户端（`X-Agent-Token` + 用户上下文签名头 + trace_id 透传 + 错误码透传；含 `tool/execute`、`mapping-drafts`、`quota/consume`、`submit-approval`） |
| `src/harness/plugin.mjs` | DeepSeek Harness 接缝：`invoke` 结构化调用 + `streamChat` 流式对话（OpenAI/DeepSeek 兼容 `/chat/completions`，支持 tools 增量聚合与 usage 统计）、超时与指数退避重试；待 Cordis 插件包版本锁定后仅替换本文件实现 |
| `test/golden-set.mjs` | 离线 golden set 回归（内置 mock 平台 + mock 模型，10 个用例，覆盖 P1 流水线） |
| `test/chat-golden-set.mjs` | 对话 golden set 回归（10 个用例：工具选择、未确认不执行、越权拦截、版本灰度、JSON 计划模式兜底、审核/治理新工具、审批意见草稿/可行性评估/血缘影响卡片、知识检索与质量规则更新高危确认、摘要注入、SSE 心跳） |
| `test/gate.mjs` | 评测门禁：依次运行 P1 与对话 golden set，解析通过率，用例数下限 10/套件、通过率 ≥95% 才放行（`AGENT_GATE_MIN_PASS_RATE` / `AGENT_GATE_MIN_CASES` 可覆盖），未达标退出码 1 |

**模型与降级**：配置 `AGENT_MODEL_API_KEY`（或 `DEEPSEEK_API_KEY`）后 Harness 启用；未配置时 `createHarness().enabled=false`，P1 三个专职 Agent 自动走确定性规则/模板降级（保证服务可独立起服与联调），P2 对话返回明确错误提示（`chatEnabled=false` 可由 `/health` 观测）。三级降级阶梯：主模型 → 轻量模型 → 模板/规则；每条 `agent_trace` 记录实际生效模型（如 `quota-fallback` / `template-fallback` / `rule-fallback`）与 tokens。**配额**：P1 每次 `run` 前调用平台 `/api/v1/ai-tools/quota/consume` 预估消费，超限则本轮强制降级为规则/模板并记录 `quota-fallback`；P2 对话的 quota 预检（tokens=0）、按实际 tokens 消费与每用户限流由平台代理层统一执行（scope=`chat:<userId>`），超限友好提示并保留人工流程；配额服务不可用不阻断主流程。

## P2 对话式 AI 工作台

### 角色技能

| 编码 | 技能 | 服务对象 | 当前能力边界 |
| --- | --- | --- | --- |
| `general` | 通用助手 | 管理者/默认 | 平台数据查询、流程与权限解释、平台内置知识检索 |
| `submitter` | 需求提交助手 | 需求提交者 | 需求可行性评估与语义查重（`assess_demand_feasibility`：评分/阻塞项/注意事项/亮点/建议、相似需求候选 Top5、规范需求草稿与逐字段校验）、规范需求与字段清单建议、`list_demands` 查重、需求进度追踪；经高危确认卡片确认后可创建采集需求（初始「待审核」、归属当前用户、字段上限 150，校验授权依据与字段合法性；对话不支持附件；不编辑已有需求/不代审批） |
| `executor` | 采集执行助手 | 采集执行者 | 端到端采集闭环：需求 → 数据源（创建/测试/样例，支持 DB/API/FILE/SERVICE，SERVICE 只读采样结果表）→ 关联 → 补全技术映射 → 创建任务 → 触发执行 → 执行记录/结果/质量查看 |
| `auditor` | 审核助手 | 审核者 | 待办审批（DEMAND/SCRIPT/MAPPING）汇总、待审对象上下文与风险点核验（`get_approval_detail` 输出风险点/建议/`opinionDraft` 审核意见草稿）、映射完整性核验、需求版本差异对比与风险提示（`get_demand_version_diff`）、质量与审计参考、结构化审核意见草稿（卡片支持复制/回填审批弹窗）；不代为审批 |
| `governor` | 数据治理助手 | 数据治理者 | 质量概览与失败批次根因分析（`quality_root_cause` 含 `fieldClues` 字段级线索）、质量规则与阈值建议（`quality_rule_advice`）、规则更新（`update_quality_rule`，高危确认后写入并审计）、血缘影响分析（`get_lineage_impact`）、治理合规巡检（`governance_compliance_check`）、结果摘要、告警分布与优先处理建议、审计摘要与治理建议 |

### 受控工具（27 个）

| 类别 | 工具 |
| --- | --- |
| 读取（19，对话内直接调用） | `get_demand_overview`、`list_demands`、`assess_demand_feasibility`、`get_source_schema`、`list_sources`、`list_jobs`、`list_job_executions`、`results_summary`、`list_pending_approvals`、`get_approval_detail`、`get_demand_version_diff`、`quality_overview`、`quality_root_cause`、`quality_rule_advice`、`get_lineage_impact`、`alert_overview`、`audit_summary`、`governance_compliance_check`、`search_knowledge` |
| 普通动作（1，对话内直接调用） | `test_source`（测试数据源连通性） |
| 高危需确认（7） | `create_demand`（创建采集需求，字段上限 150）、`create_source`、`bind_demand_source`、`update_technical_mappings`、`create_job`、`run_job`、`update_quality_rule`（更新质量规则） |

- 工具在平台侧 `AgentToolService` 执行：逐工具 `requirePermission(...)`、归属校验（如仅本人创建的数据源/任务可写）并审计 `tool.<name>`；高危工具额外校验 `confirmedByUser=true`；模型本身无直连数据库能力。
- 审核/治理只读工具：`get_approval_detail`（DEMAND/SCRIPT/MAPPING 审核上下文、风险点、建议与 `opinionDraft` 审核意见草稿）、`get_demand_version_diff`（`collect_demand_history` 快照属性/字段差异与风险点）、`quality_root_cause`（失败批次 `rule_detail`、执行错误、规则与告警聚合 + `fieldClues` 字段级线索：validateRule/transformRule/缺失源字段/字段级规则）、`quality_rule_advice`（近 N 批统计与规则/阈值建议）、`get_lineage_impact`（按 assetId/demandId/field/direction 汇总节点/边、受影响需求与启用任务、风险与建议）、`governance_compliance_check`（出境/对外共享/授权依据/停用规则/未关闭 P0-P1 告警/高危 AI 操作巡检）；`update_quality_rule` 经高危确认后用 `quality:manage` 写入字段级规则并审计 `rule_update`，不代写审批与批次隔离。
- 需求提交工具：`assess_demand_feasibility` 输出可行性结论（可行/有条件可行/不可行）、评分 0~100、阻塞项/注意事项/亮点/建议，语义查重候选 Top5（名称 bigram Dice + 字段重合度 + 结果表名加权，输出 `similarity%` 与 `reasons`），字段规范校验与可直接作为 `create_demand` 参数的 `draft`。
- `get_source_schema`：DB 源限时限量样例（5s / 5 行）、FILE/API 通过适配器拉样，SERVICE 只读采样采集服务结果表（不触发采集）推断字段；样例值经 `maskForAgent` 强制脱敏（不因角色豁免）。`search_knowledge` 为内置知识条目（16 条，支持 `category`/`sourceType` 过滤、bigram/关键词打分、topK≤5、Redis 热点缓存 600s、`matched` 命中词）。
- `update_technical_mappings` 支持只提交需修改字段，平台与现有映射合并后全量提交；`dataType` 归一为 `字符串/整型/浮点/日期/布尔`。
- `create_demand` 复用 `DemandAppService.create`：初始「待审核」、归属当前用户，校验需求名称≤100、授权依据≤64、字段 1~150、字段重复与多结果表 `tableKey` 一致性，说明 HTML 转义后入库；对话不支持上传附件。

### SSE 事件协议（`POST /api/agent/chat`）

事件格式 `event: <name>\ndata: <json>\n\n`：

| 事件 | 载荷要点 |
| --- | --- |
| `meta` | `sessionId`、`traceId`、`roleCode`、`model`、`promptVersion`、`skillVersion`、`promptGray`、`planFallbackEnabled` 等会话元信息 |
| `status` | 阶段/状态文案（思考、调用工具、生成中…） |
| `delta` | `{ text }` 回答增量片段 |
| `tool` | `{ name, label, phase: start\|end, ok, summary, elapsedMs, pendingConfirm }` |
| `card` | 结构化业务卡片（`demand/demand_created/demand_link/demand_list/source/source_list/mapping/job/job_list/execution/result/quality/alerts/approvals/version_diff/quality_root/quality_rule_advice/quality_rule_updated/compliance/approval_detail/feasibility/lineage/knowledge`） |
| `confirm` | 高危工具确认项 `{ id, tool, label, args, summary, risk }`；仅提示，不执行 |
| `done` | `{ status, traceId, tokens, model }`；平台代理层回填 `quota` / `promptVersion` / `skillVersion` 后下发 |
| `error` | `{ code, message }` |

### 高危双层门禁

1. 模型发起高危工具调用时，`chatOrchestrator` 不执行，只下发 `confirm` 事件并把该工具结果回填为 `REQUIRES_USER_CONFIRMATION`，约束模型不得声称已执行。
2. 用户点击前端确认卡片 → `sdp-back` `POST /api/v1/agent/confirm` → 本服务 `POST /api/agent/tool-execute`（携带 `confirmedByUser=true` 与签名用户上下文）→ 平台工具层 `requireConfirm` 再次强制校验 `confirmedByUser` 与权限，否则返回 `40301`；成功后审计 `tool.confirm` 与 `tool.<name>`。

### 上下文与限制

- 会话历史最多注入 16 条；单条用户消息截断 4000 字符；单次工具结果截断 12000 字符；单轮对话工具循环最多 `AGENT_CHAT_MAX_ROUNDS`（默认 6）轮；模型流式调用超时 `AGENT_CHAT_TIMEOUT_MS`（默认 120000ms），客户端断开时 `AbortController` 取消上游请求。
- **长会话摘要**：平台代理层对较早轮次生成摘要并随请求下发 `summary`，服务端作为独立 system 消息注入（截断 2000 字符），原始消息仍完整保留。
- **SSE 心跳**：`AGENT_CHAT_HEARTBEAT_MS`（默认 15000，≤1000 不启用）定时输出 `: ping` 注释帧，避免长工具链/慢模型期间空闲超时断开。
- **JSON 计划模式兜底**：模型/网关不支持 `tools` 参数（返回 4xx，非 401/403/429）时，自动切换为 JSON 计划模式（无 tools 参数，要求模型输出 `{"toolCalls":[...]}` 或 `{"reply":"..."}`），仍走同一套权限/确认/审计链路；`AGENT_PLAN_FALLBACK_ENABLED=false` 可关闭。
- 页面上下文（`context.type/id`，如需求详情 / 数据源详情 / 任务详情 / 审批中心）由前端由路由推导并经平台透传，写入 system prompt 引导模型优先查询当前对象。
- 会话由平台落库（V29 `agent_session` / `agent_message`，V30 增加 `pinned/summary/summary_upto_id`）：按用户隔离、逻辑删除、支持搜索/重命名/置顶/导出/保留期清理；`meta_json` 记录 `tools/cards/confirms/confirmResult/error/versions` 供历史消息还原；平台审计 `assistant.chat`。
- 平台侧 SSE 流超时 `sdp.agent-service.stream-timeout-ms` 默认 300000ms（需与 Nginx `/api/` 读超时匹配）；平台代理层也会按 `SDP_AGENT_CHAT_HEARTBEAT_MS` 写 `: ping` 注释帧。

## 接口

- `GET /health`：探活，返回 `harnessEnabled`、`model`、`lightModel`、`modelBaseUrlConfigured`、`tokenConfigured`、`quotaEnabled`、`chatEnabled`、`toolCount`（27）、`promptVersion`、`skillVersion`、`promptGrayVersion`、`skillGrayVersion`、`grayPercent`、`grayRoles`、`grayUsersCount`、`planFallbackEnabled`、`chatHeartbeatMs` 等。
- `POST /api/agent/chat`：SSE 流式对话。入参 `{ sessionId, message, roleCode, context: { type, id }, history: [{role, content}], summary, traceId, user: { userId, name, roles } }`（由平台代理组装）；返回上表 SSE 事件流。
- `POST /api/agent/tool-execute`：执行单个工具（高危工具要求 `confirmedByUser=true`，否则 403 `40301`）。入参 `{ tool, args, traceId, confirmedByUser }`；经平台 `/api/v1/ai-tools/execute` 执行并返回结果。
- `POST /api/agent/run`：P1 入参 `{ "demandId": "D..." }`；执行"解析→脚本草稿→映射草稿"并落草稿（`custom_script` / `agent_mapping_draft`），写 `agent_trace`，返回 `traceId`、要素、草稿与 `degraded`；**不自动提交审批**。`drafts.script` 含脚本预览（`name`、`language`、`content`、`dependencyManifest`、`params`）与落库结果（`scriptId`、`status`、`version`、`contentHash`、`deduplicated`）；`drafts.mapping` 含校验结果（`valid`、`issues`、`normalized`）与 `lowConfidence`。
- `POST /api/agent/submit`：P1 入参 `{ "bizType": "ai_script|ai_mapping", "bizId": "SC...|MD...", "confirmedByUser": true }`；人工确认后调用平台提交审批接口（平台工具层再次强制校验 `confirmedByUser`，false 返回 403），通过后进入 FR-11 审批流（`SCRIPT` / `MAPPING`）。
- `POST /api/agent/script-rewrite`：迭代四 M4.1 批次二 AI 改稿建议。入参 `{ content, language, instruction, scriptName? }`；返回原文/建议稿/变更说明与 `changed`、`degraded`、模型标识；仅生成建议，不落库、不自动保存/试运行/提交；由平台 `POST /api/v1/scripts/{id}/ai-rewrite` 代理转发。
- 站内浏览器不直连本服务：前端经 `sdp-back` 的 `/api/v1/agent/**` 受控代理访问，包括 `GET /health`、`POST /run`、`POST /submit`、`POST /chat`（SSE）、`GET /sessions`（支持 `keyword` 搜索）、`GET /sessions/{id}`、`PATCH /sessions/{id}`（重命名）、`POST /sessions/{id}/pin`（置顶）、`GET /sessions/{id}/export`（导出 Markdown）、`DELETE /sessions/{id}`、`GET /usage`（用量看板）、`POST /confirm`（JWT + 权限 + 会话归属 + 审计，`SDP_AGENT_SERVICE_ENABLED` / `AGENT_SERVICE_BASE_URL` / `SDP_AGENT_SERVICE_TIMEOUT_MS`）；本服务不可用时平台返回 50301 并降级为人工配置流程。

## 环境变量

见 [`.env.example`](./.env.example)。核心：

| 变量 | 说明 |
| --- | --- |
| `AGENT_PORT` | 监听端口，默认 `3080`；容器内固定 `3080`，compose 不映射宿主机端口，仅由 `sdp-back` 经内部网络访问 |
| `SDP_PLATFORM_BASE_URL` | 平台地址；容器内 `http://sdp-back:8080` |
| `SDP_AGENT_TOKEN` | 服务令牌，必须与 `sdp-back` 的 `SDP_AGENT_TOKEN` 一致；同时作为用户上下文签名密钥 |
| `AGENT_MODEL` / `AGENT_LIGHT_MODEL` | 主模型 / 轻量模型标识（按实际网关可用模型配置） |
| `AGENT_MODEL_BASE_URL` / `AGENT_MODEL_API_KEY` | 模型接入地址（OpenAI/DeepSeek 兼容，默认 `https://api.deepseek.com`）与密钥；密钥为空则 Harness 禁用并降级 |
| `AGENT_MODEL_TIMEOUT_MS` / `AGENT_MODEL_MAX_RETRIES` | P1 单次模型调用超时（默认 15000）与可重试错误最大重试次数（默认 2） |
| `AGENT_CHAT_TIMEOUT_MS` | P2 流式对话模型调用超时（毫秒，默认 `120000`） |
| `AGENT_CHAT_MAX_ROUNDS` | P2 单轮对话最多工具循环轮次（默认 `6`） |
| `AGENT_CHAT_HEARTBEAT_MS` | SSE 心跳注释帧间隔（毫秒，默认 `15000`；≤`1000` 不启用） |
| `AGENT_PLAN_FALLBACK_ENABLED` | 模型/网关不支持 `tools` 时是否启用 JSON 计划模式兜底（默认 `true`） |
| `AGENT_QUOTA_ENABLED` / `AGENT_QUOTA_ESTIMATE_TOKENS` | 是否在 P1 run 前消费平台配额（默认 true）与单次预估 tokens（默认 1500） |
| `AGENT_PROMPT_VERSION` / `AGENT_SKILL_VERSION` | 基线提示词/技能版本，随 meta 返回并落库 `agent_trace`（内容由 Harness 侧管理） |
| `AGENT_PROMPT_GRAY_VERSION` / `AGENT_SKILL_GRAY_VERSION` | 灰度版本（留空不灰度）；命中后覆盖基线版本 |
| `AGENT_GRAY_USERS` / `AGENT_GRAY_ROLES` / `AGENT_GRAY_PERCENT` | 灰度命中规则：用户ID 名单（逗号分隔）→ 角色名单 → 按 `sha256(userId:role)` 稳定分桶百分比（0~100） |
| `AGENT_HTTP_TIMEOUT_MS` | 调用平台工具接口超时，默认 `15000` |

## 本地运行与校验

```bash
cd platform/agent-service
cp .env.example .env   # 按 .env.example 重建本地 .env，填 SDP_AGENT_TOKEN 与平台地址；如需模型调用再填轮换后的 AGENT_MODEL_API_KEY（.env 不提交仓库、不打入镜像）
npm start              # 等价 node --env-file-if-exists=.env src/server.mjs
npm run check          # 全部源码语法检查
npm run test:golden    # 离线 golden set 回归（mock 平台 + mock 模型，10 个用例，P1 流水线）
npm run test:chat      # 对话 golden set 回归（10 个用例：工具选择/未确认不执行/越权拦截/灰度/计划模式/审核治理新工具/审批意见草稿与可行性评估与血缘影响/知识检索与质量规则高危确认/摘要/心跳）
npm run test:rewrite   # AI 改稿 golden set 回归（14 个用例：自然语言局部改稿/diff/降级/越权等）
npm run test:eval      # ai-eval-scale 分类型评测（DB/API/FILE/SERVICE 每类 20 共 80 条；语法≥95%/映射≥90%，报告归档 .tmp/eval-reports）
npm test               # 以上四个测试全部运行
npm run test:gate      # 评测门禁（四套件共 114 用例：P1/对话/改稿/ai-eval-scale，用例数 ≥10、通过率 ≥95% 与评测阈值达标才放行，否则退出码 1）
# 或直接指定环境变量
AGENT_PORT=3080 SDP_PLATFORM_BASE_URL=http://127.0.0.1:8080 SDP_AGENT_TOKEN=xxx node src/server.mjs
```

当前仍为零第三方依赖（仅使用 Node 24 内置 `fetch`），无需 `npm install`。

## 后续演进

- ~~**P2 收尾**~~（已完成）：对话 Token 配额与 `agent_trace` 联动、会话治理（搜索/重命名/置顶/导出/保留期/摘要）、SSE 心跳与前端错误重试、对话 golden set 与版本灰度、JSON 计划模式兜底。
- ~~**角色能力深化（首轮）**~~（已完成）：需求提交者可行性评估与语义查重（`assess_demand_feasibility`）；审核者审核意见草稿与审批弹窗「AI 审核建议」抽屉/一键回填；治理者 `update_quality_rule` 高危确认写入、`quality_root_cause` 字段级线索与 `get_lineage_impact` 血缘影响；采集执行者 SERVICE 只读样例采样；`search_knowledge` 分类过滤与 Redis 缓存；评测门禁 `npm run test:gate`。
- ~~**迭代四 M4.1 批次二相关**~~（已完成）：自然语言局部改稿 `POST /api/agent/script-rewrite`（供平台 `POST /api/v1/scripts/{id}/ai-rewrite` 代理，仅返回建议与变更说明，降级标记 `degraded`，不落库）；`ai-eval-scale`（L-03）80 条分类型脱敏样本（DB/API/FILE/SERVICE 每类 20）离线评测与门禁接入 `npm run test:gate`（四套件 114 用例：P1 10 + 对话 10 + AI 改稿 14 + ai-eval-scale 80），报告归档 `.tmp/eval-reports`。
- **角色能力深化（后续，已归入后续迭代，见 Phase2.10）**：需求提交者「需求附件解析与草稿一键回填表单」→ M4 `ai-requirement-intake`（L-01）；审核者「批量审核视图与需求版本关系图」→ M4 `ai-batch-review`（L-02）；治理者「异常行字段级下钻与治理规则批量应用」→ M8 `quality-rule-dsl`（L-05）；采集执行者「FILE/API 样例 schema 稳定性与凭据安全表单」→ M4.5 `source-type-registry`/`credential-vault`（L-04）；~~评测样本扩容与准确率门禁 → M4 `ai-eval-scale`（L-03）~~（已完成，见上条）。
- **知识与多 Agent（已归入后续迭代，见 Phase2.10）**：内置知识库升级为 RAG/混合检索与知识库管理 → M10 `ai-knowledge-hub`（L-06）；按 `source_type` 专精 Agent → M10 `ai-governance-console`（L-07）；平台侧 MQ 事件异步触发 P1 流水线（替换手工发起）→ M7 `trigger-center`（L-08）。
- **自动化采集与沙箱独立服务（P3，均在 M4/M4.5 既有规划内，不重复立项，见 Phase2.10）**：Python/Node 双运行时沙箱独立服务、网络白名单与资源限额、AI 脚本审批后执行（`AI_SCRIPT` 占位 → 真实执行、`exec_type=ai_generated`）为 M4 既有归入（L-12）；数据源类型注册表与 `SourceApi` 收口后再扩展 AI 全类型 schema 与凭据托管为 M4.5 `source-type-registry`/`credential-vault`（L-04）。
- **Harness 接缝（已归入 M4 工程任务，见 Phase2.10）**：官方 DeepSeek Harness Cordis 插件包锁版本后替换 `plugin.mjs`（`invoke` 与 `streamChat` 实现），业务 Agent 与工具层不变（L-11）；~~golden set 扩充到每类 `source_type` 真实样本并入 M4 `ai-eval-scale`（L-03）~~（已完成 80 条分类型脱敏样本的离线评测与门禁；如需切换真实模型评测可在评测脚本中调整）。

> 以上遗留规划项的完整口径、归入迭代与验收门禁见 `交付方案/Phase2.10-迭代三遗留AI规划项整理与后续迭代归集.md`。

> 承诺层级（Phase2.11 重基线）：上述归入项的承诺层级按《Phase2.11-迭代承诺与重基线方案.md》三层承诺制执行——M4 已承诺 P0 为沙箱最小闭环（`sandbox-runtime`/`sandbox-network`/`sandbox-dependency-policy`/`sandbox-credential-vault`/`sandbox-task-protocol`/`ai-script-sandbox`/`ai-result-ingest`）+ 脚本工作台（`script-editor`/`script-test-harness`/`ai-script-studio`）+ `ai-eval-scale`（L-03）；L-01（`ai-requirement-intake`）/L-02（`ai-batch-review`）与多实例/分布式/浏览器/MCP/外部连接器等入 M4.2 候选池；L-04（`source-type-registry`/`credential-vault`）为 M4.5 承诺 P0；L-05 为 M8 承诺 P0；L-08 为 M7 承诺 P0；L-06/L-07/L-09/L-10 为 M10 承诺 P0（`ai-knowledge-hub`/`ai-governance-console`/`ai-multimodal-ingest`）；L-11 为 M4 工程任务，不占承诺名额。

> 已完成：前端 `/ai` 三栏工作台 + 顶栏全局 AI 抽屉（SSE 流式、工具步骤、业务卡片、高危确认卡片、停止/重试）、需求详情页「AI 助手」打开全局抽屉与「AI 草稿」保留旧弹窗（P1 流水线）。
