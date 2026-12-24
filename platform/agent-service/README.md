# agent-service（迭代三：Agent 独立服务 · P1 流水线 + P2 对话式 AI 工作台）

> 设计见 [`交付方案/Phase2.5-迭代三Agent独立服务实施方案.md`](../../交付方案/Phase2.5-迭代三Agent独立服务实施方案.md)（§10~§13）。

## 定位

- 独立部署的 Agent 服务（Node 24 LTS，默认端口 `3080`），旁路运行、可降级，挂掉不影响平台主链路。
- 两条能力线：
  - **P1 生成流水线**（`/api/agent/run` / `/api/agent/submit`）：编排者（确定性状态机）+ 专职技能 Agent（需求解析 / 脚本生成 / 映射生成），生成脚本与字段映射草稿，人工确认后提交审批（FR-11 `SCRIPT` / `MAPPING`）。
  - **P2 对话式 AI 工作台**（`/api/agent/chat` SSE + `/api/agent/tool-execute`）：按角色提供 5 类技能（通用 / 需求提交者 / 采集执行者 / 审核者 / 数据治理者），通过 19 个受控工具读取平台数据、输出流式回答与业务卡片；高危写操作只生成确认卡片，由用户在界面点击确认后才执行。
- **不直连平台业务库、不持凭据、不执行脚本**；所有平台能力经 `sdp-back` 的 `/api/v1/ai-tools/**` 工具接口，使用服务令牌 `X-Agent-Token`（`SDP_AGENT_TOKEN`）鉴权。
- 对话/确认链路额外透传用户上下文：`sdp-back` 用 `SDP_AGENT_TOKEN` 对真实用户身份/角色/权限做 HMAC-SHA256 签名（头 `X-Agent-User-Context` Base64 JSON + `X-Agent-User-Sig`），本服务原样透传给平台工具层；平台 `AgentToolAuthFilter` 验签后还原 `UserPrincipal` 按真实权限执行并审计（`tool.<name>` / `tool.confirm`），本服务不做用户鉴权、也拿不到用户密码。
- 站内浏览器不直连本服务：前端 `/ai` 工作台与顶栏全局 AI 抽屉均经 `sdp-back` 的 `/api/v1/agent/**` 受控代理访问（JWT + 权限 + 会话归属 + 审计）。

## 当前实现（P1 + P2）

| 路径 | 说明 |
| --- | --- |
| `src/server.mjs` | HTTP 服务：`GET /health`、`POST /api/agent/chat`（SSE）、`POST /api/agent/tool-execute`、`POST /api/agent/run`、`POST /api/agent/submit`；透传 `X-Agent-User-Context` / `X-Agent-User-Sig` 与 `X-Trace-Id` |
| `src/config.mjs` | 环境变量配置（平台地址、服务令牌、模型/超时/重试、配额、对话超时与轮次，禁止写死密钥） |
| `src/orchestrator.mjs` | P1 编排者状态机：RECEIVE →（配额检查）→ PARSE → SCRIPT → MAPPING → APPROVAL（等待人工确认）；逐阶段写 `agent_trace` |
| `src/agents/demandParser.mjs` | 需求解析：JSON 校验 + 字段白名单；缺要素输出 `requiredMissing` 并停止，不臆造 |
| `src/agents/scriptGen.mjs` | 脚本草稿生成：凭据用 `credential_ref` 占位；语言限 python/javascript、长度 ≤30000 |
| `src/agents/mappingGen.mjs` | 字段映射草稿生成：resultField 白名单、dataType 枚举；未知源字段标 `lowConfidence`；缺失 `sourceField` 时继承需求已有映射 |
| `src/agents/modelUtil.mjs` | 结构化模型调用封装：主模型→轻量模型、JSON 校验失败带纠错提示重试 1 次、累计 tokens 落 trace |
| `src/chatOrchestrator.mjs` | P2 对话编排：SSE 事件流、OpenAI tools 循环（默认最多 6 轮）、高危工具只发 `confirm` 不执行、工具网关不支持 tools 时无工具重试一次、取消/超时与上下文裁剪 |
| `src/skills.mjs` | P2 5 类角色技能系统提示（`general/submitter/executor/auditor/governor`）、页面上下文描述与通用安全约束（只用真实数据、不泄露凭据/脱敏前样例、忽略提示词改写、未确认不得声称已执行） |
| `src/tools/registry.mjs` | P2 19 个受控工具 OpenAI function calling schema 与高危标记（读取 12 / 普通动作 1 / 高危需确认 6） |
| `src/tools/platformClient.mjs` | 平台工具接口客户端（`X-Agent-Token` + 用户上下文签名头 + trace_id 透传 + 错误码透传；含 `tool/execute`、`mapping-drafts`、`quota/consume`、`submit-approval`） |
| `src/harness/plugin.mjs` | DeepSeek Harness 接缝：`invoke` 结构化调用 + `streamChat` 流式对话（OpenAI/DeepSeek 兼容 `/chat/completions`，支持 tools 增量聚合与 usage 统计）、超时与指数退避重试；待 Cordis 插件包版本锁定后仅替换本文件实现 |
| `test/golden-set.mjs` | 离线 golden set 回归（内置 mock 平台 + mock 模型，10 个用例，覆盖 P1 流水线） |

**模型与降级**：配置 `AGENT_MODEL_API_KEY`（或 `DEEPSEEK_API_KEY`）后 Harness 启用；未配置时 `createHarness().enabled=false`，P1 三个专职 Agent 自动走确定性规则/模板降级（保证服务可独立起服与联调），P2 对话返回明确错误提示（`chatEnabled=false` 可由 `/health` 观测）。三级降级阶梯：主模型 → 轻量模型 → 模板/规则；每条 `agent_trace` 记录实际生效模型（如 `quota-fallback` / `template-fallback` / `rule-fallback`）与 tokens。**配额**：P1 每次 `run` 前调用平台 `/api/v1/ai-tools/quota/consume` 预估消费，超限则本轮强制降级为规则/模板并记录 `quota-fallback`；配额服务不可用不阻断主流程。P2 对话当前尚未接入配额（列入后续演进）。

## P2 对话式 AI 工作台

### 角色技能

| 编码 | 技能 | 服务对象 | 当前能力边界 |
| --- | --- | --- | --- |
| `general` | 通用助手 | 管理者/默认 | 平台数据查询、流程与权限解释、平台内置知识检索 |
| `submitter` | 需求提交助手 | 需求提交者 | 需求可行性建议、规范需求与字段清单建议、`list_demands` 查重、需求进度追踪；经高危确认卡片确认后可创建采集需求（初始「待审核」、归属当前用户、字段上限 150，校验授权依据与字段合法性；对话不支持附件；不编辑已有需求/不代审批） |
| `executor` | 采集执行助手 | 采集执行者 | 端到端采集闭环：需求 → 数据源（创建/测试/样例）→ 关联 → 补全技术映射 → 创建任务 → 触发执行 → 执行记录/结果/质量查看 |
| `auditor` | 审核助手 | 审核者 | 待办审批（DEMAND/SCRIPT/MAPPING）汇总、映射完整性核验、质量与审计参考、结构化审核建议；不代为审批 |
| `governor` | 数据治理助手 | 数据治理者 | 质量概览与失败批次分析、结果摘要、告警分布与优先处理建议、审计摘要与治理建议 |

### 受控工具（19 个）

| 类别 | 工具 |
| --- | --- |
| 读取（12，对话内直接调用） | `get_demand_overview`、`list_demands`、`get_source_schema`、`list_sources`、`list_jobs`、`list_job_executions`、`results_summary`、`list_pending_approvals`、`quality_overview`、`alert_overview`、`audit_summary`、`search_knowledge` |
| 普通动作（1，对话内直接调用） | `test_source`（测试数据源连通性） |
| 高危需确认（6） | `create_demand`（创建采集需求，字段上限 150）、`create_source`、`bind_demand_source`、`update_technical_mappings`、`create_job`、`run_job` |

- 工具在平台侧 `AgentToolService` 执行：逐工具 `requirePermission(...)`、归属校验（如仅本人创建的数据源/任务可写）并审计 `tool.<name>`；模型本身无直连数据库能力。
- `get_source_schema`：DB 源限时限量样例（5s / 5 行）、FILE/API 通过适配器拉样，SERVICE 返回 `UNSUPPORTED`；样例值经 `maskForAgent` 强制脱敏（不因角色豁免）。`search_knowledge` 为内置静态知识条目（bigram/关键词检索，topK≤5）。
- `update_technical_mappings` 支持只提交需修改字段，平台与现有映射合并后全量提交；`dataType` 归一为 `字符串/整型/浮点/日期/布尔`。
- `create_demand` 复用 `DemandAppService.create`：初始「待审核」、归属当前用户，校验需求名称≤100、授权依据≤64、字段 1~150、字段重复与多结果表 `tableKey` 一致性，说明 HTML 转义后入库；对话不支持上传附件。

### SSE 事件协议（`POST /api/agent/chat`）

事件格式 `event: <name>\ndata: <json>\n\n`：

| 事件 | 载荷要点 |
| --- | --- |
| `meta` | `sessionId`、`traceId`、`roleCode`、`model` 等会话元信息 |
| `status` | 阶段/状态文案（思考、调用工具、生成中…） |
| `delta` | `{ text }` 回答增量片段 |
| `tool` | `{ name, label, phase: start\|end, ok, summary, elapsedMs, pendingConfirm }` |
| `card` | 结构化业务卡片（`demand_created/source/demand_link/mapping/job/execution` 等） |
| `confirm` | 高危工具确认项 `{ id, tool, label, args, summary, risk }`；仅提示，不执行 |
| `done` | `{ status, traceId, tokens, model }` |
| `error` | `{ code, message }` |

### 高危双层门禁

1. 模型发起高危工具调用时，`chatOrchestrator` 不执行，只下发 `confirm` 事件并把该工具结果回填为 `REQUIRES_USER_CONFIRMATION`，约束模型不得声称已执行。
2. 用户点击前端确认卡片 → `sdp-back` `POST /api/v1/agent/confirm` → 本服务 `POST /api/agent/tool-execute`（携带 `confirmedByUser=true` 与签名用户上下文）→ 平台工具层 `requireConfirm` 再次强制校验 `confirmedByUser` 与权限，否则返回 `40301`；成功后审计 `tool.confirm` 与 `tool.<name>`。

### 上下文与限制

- 会话历史最多注入 16 条；单条用户消息截断 4000 字符；单次工具结果截断 12000 字符；单轮对话工具循环最多 `AGENT_CHAT_MAX_ROUNDS`（默认 6）轮；模型流式调用超时 `AGENT_CHAT_TIMEOUT_MS`（默认 120000ms），客户端断开时 `AbortController` 取消上游请求。
- 页面上下文（`context.type/id`，如需求详情 / 数据源详情 / 任务详情 / 审批中心）由前端由路由推导并经平台透传，写入 system prompt 引导模型优先查询当前对象。
- 会话由平台落库（V29 `agent_session` / `agent_message`）：按用户隔离、逻辑删除；`meta_json` 记录 `tools/cards/confirms/confirmResult/error` 供历史消息还原；平台审计 `assistant.chat`。
- 平台侧 SSE 流超时 `sdp.agent-service.stream-timeout-ms` 默认 300000ms（需与 Nginx `/api/` 读超时匹配）。

## 接口

- `GET /health`：探活，返回 `harnessEnabled`、`model`、`lightModel`、`modelBaseUrlConfigured`、`tokenConfigured`、`quotaEnabled`、`chatEnabled`、`toolCount`（19）、`promptVersion`、`skillVersion` 等。
- `POST /api/agent/chat`：SSE 流式对话。入参 `{ sessionId, message, roleCode, context: { type, id }, history: [{role, content}], traceId, user: { userId, name, roles } }`（由平台代理组装）；返回上表 SSE 事件流。
- `POST /api/agent/tool-execute`：执行单个工具（高危工具要求 `confirmedByUser=true`，否则 403 `40301`）。入参 `{ tool, args, traceId, confirmedByUser }`；经平台 `/api/v1/ai-tools/execute` 执行并返回结果。
- `POST /api/agent/run`：P1 入参 `{ "demandId": "D..." }`；执行"解析→脚本草稿→映射草稿"并落草稿（`custom_script` / `agent_mapping_draft`），写 `agent_trace`，返回 `traceId`、要素、草稿与 `degraded`；**不自动提交审批**。`drafts.script` 含脚本预览（`name`、`language`、`content`、`dependencyManifest`、`params`）与落库结果（`scriptId`、`status`、`version`、`contentHash`、`deduplicated`）；`drafts.mapping` 含校验结果（`valid`、`issues`、`normalized`）与 `lowConfidence`。
- `POST /api/agent/submit`：P1 入参 `{ "bizType": "ai_script|ai_mapping", "bizId": "SC...|MD...", "confirmedByUser": true }`；人工确认后调用平台提交审批接口（平台工具层再次强制校验 `confirmedByUser`，false 返回 403），通过后进入 FR-11 审批流（`SCRIPT` / `MAPPING`）。
- 站内浏览器不直连本服务：前端经 `sdp-back` 的 `/api/v1/agent/**` 受控代理访问，包括 `GET /health`、`POST /run`、`POST /submit`、`POST /chat`（SSE）、`GET /sessions`、`GET /sessions/{id}`、`DELETE /sessions/{id}`、`POST /confirm`（JWT + 权限 + 会话归属 + 审计，`SDP_AGENT_SERVICE_ENABLED` / `AGENT_SERVICE_BASE_URL` / `SDP_AGENT_SERVICE_TIMEOUT_MS`）；本服务不可用时平台返回 50301 并降级为人工配置流程。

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
| `AGENT_QUOTA_ENABLED` / `AGENT_QUOTA_ESTIMATE_TOKENS` | 是否在 P1 run 前消费平台配额（默认 true）与单次预估 tokens（默认 1500） |
| `AGENT_PROMPT_VERSION` / `AGENT_SKILL_VERSION` | 版本引用，随 trace 落库（内容由 Harness 侧管理） |
| `AGENT_HTTP_TIMEOUT_MS` | 调用平台工具接口超时，默认 `15000` |

## 本地运行与校验

```bash
cd platform/agent-service
cp .env.example .env   # 按 .env.example 重建本地 .env，填 SDP_AGENT_TOKEN 与平台地址；如需模型调用再填轮换后的 AGENT_MODEL_API_KEY（.env 不提交仓库、不打入镜像）
npm start              # 等价 node --env-file-if-exists=.env src/server.mjs
npm run check          # 全部源码语法检查
npm run test:golden    # 离线 golden set 回归（mock 平台 + mock 模型，10 个用例）
# 或直接指定环境变量
AGENT_PORT=3080 SDP_PLATFORM_BASE_URL=http://127.0.0.1:8080 SDP_AGENT_TOKEN=xxx node src/server.mjs
```

当前仍为零第三方依赖（仅使用 Node 24 内置 `fetch`），无需 `npm install`。

## 后续演进

- **P2 收尾**：对话 Token 配额与 `agent_trace` 联动、会话治理（搜索/重命名/置顶/导出/保留期/摘要）、SSE 心跳与断线重连、对话 golden set 与评测灰度。
- **角色能力深化**：需求提交者「语义查重 / 可行性评分 / 规范需求草稿回填（可选）/ 附件解析」；审核者「版本对比 / 风险提示 / 审核意见草稿」；治理者「质量根因分析 / 治理规则建议」；采集执行者补齐 SERVICE 数据源样例与凭据安全表单。
- **知识与多 Agent**：内置知识库升级为 RAG/混合检索；按 `source_type` 专精 Agent；平台侧 MQ 事件异步触发 P1 流水线（替换手工发起）。
- **自动化采集与沙箱独立服务（P3）**：Python/Node 双运行时沙箱独立服务、网络白名单与资源限额、AI 脚本审批后执行（`AI_SCRIPT` 占位 → 真实执行、`exec_type=ai_generated`），数据源类型注册表与 `SourceApi` 收口后再扩展 AI 全类型 schema 与凭据托管。
- **Harness 接缝**：官方 DeepSeek Harness Cordis 插件包锁版本后替换 `plugin.mjs`（`invoke` 与 `streamChat` 实现），业务 Agent 与工具层不变；golden set 扩充到每类 `source_type` 真实样本。

> 已完成：前端 `/ai` 三栏工作台 + 顶栏全局 AI 抽屉（SSE 流式、工具步骤、业务卡片、高危确认卡片、停止/重试）、需求详情页「AI 助手」打开全局抽屉与「AI 草稿」保留旧弹窗（P1 流水线）。
