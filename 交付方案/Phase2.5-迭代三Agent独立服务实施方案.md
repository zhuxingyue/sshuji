# 数据采集平台 — 迭代三 Agent 独立服务实施方案（Phase 2.5）

> 定位：迭代三（FR-05 AI 智能体）与迭代四（FR-12 自动化采集）的**服务化落地实施方案**。
> 关系：在《Phase2-智能体编排方案.md》的应用设计基础上，明确"Agent 独立服务 + 受约束多 Agent + 自动化执行独立服务"的架构决策与分期落地路径；总体选型沿用 Phase1/Phase2，不推翻既有结论（DeepSeek Harness、Node 24 LTS、端口 3080、一套沙箱/审批/来源标签）。
> 状态：P1 方案已定稿并落地（平台侧 `/api/v1/ai-tools/**` 含样例脱敏/映射草稿/配额、`V27`+`V28` 迁移、`agent-service` 含模型接缝与三级降级、审批中心支持 SCRIPT/MAPPING、golden set 离线回归 10/10 通过、站内 `/api/v1/agent/**` 受控代理）；**迭代三 P2「对话式 AI 工作台」已落地**（多角色技能 + SSE 流式 + 24 个受控工具（含审核上下文/版本对比/质量根因/规则阈值/治理合规只读工具）+ 高危确认卡片 + 会话持久化 `V29` + `/ai` 独立工作台与全局抽屉，详见 §12）；真实模型已接入并完成 P1 端到端联调。官方 Cordis 包锁版本替换、MQ 异步触发、对话配额/知识库增强与自动化采集独立服务见 §13；**能力边界扩展（执行/检索/编码、浏览器驱动、平台 MCP 网关与第三方技能、外部数据连接）与沙箱结果受控落库（结果包 + 平台唯一入库入口）规划见 §13.6**；**数据源通用化（凭证/连接/采集参数/参数变量四层）与需求多源、任务多源（A 方案）已立项为迭代五（蓝图 M4.5），见 §13.7 与《Phase2.6-迭代五数据源通用化与多源任务实施方案》**；**迭代六~迭代十的未来演进规划（数据消费与运营闭环、采集规模化与运行可靠性、治理智能与合规深化、生态扩展与平台化、AI 治理与智能深化）见 §13.8 与《Phase2.7-未来演进规划-迭代六至迭代十》**；**非结构化数据采集专项（原件资产/解析流水线/结果建模/切片检索/自由文本治理，蓝图 M5.5 / 迭代六前置专项，排在 M6 之前）见 §13.8 与《Phase2.9-非结构化数据采集演进规划.md》**；模型与 Token 单价、golden set 真实样本量等仍标【待确认】。

---

## 0. 一句话定位与设计原则

**一句话**：把 AI 智能体从"平台单体里的一个模块"升级为**独立部署的 Agent 服务**，内部用"编排者 + 专职技能 Agent"的**受约束多 Agent**完成"需求解析 → 脚本生成 → 字段映射 → 提交审批"；后续自动化采集的沙箱执行同样以独立服务接入，形成"平台主业务单体 + 旁路智能体服务 + 重执行服务"的边界。

**六条设计原则**：

1. **独立服务、旁路运行**：`sdp-back` 仍是业务数据唯一权威源（需求/映射/审批/审计）；Agent 服务只做理解、生成、建议，全程可降级，挂掉不影响主链路。
2. **多 Agent = 编排者 + 专职技能 Agent（分工确定）**：不做自由协商/全自治；由确定性状态机驱动，专职 Agent 只负责单一阶段，输出受 JSON Schema 约束。
3. **生成即草稿**：模型产出先落草稿态，经人工确认与审批才生效；高危动作在工具层强制二次确认。
4. **一套底座、来源标签区分**：AI 脚本与用户自写脚本共用同一草稿对象、沙箱、审批、调度、入库；仅以 `exec_type`（`collect_job.exec_type_default` / `job_exec_log.exec_type`）区分来源。
5. **先打通最小闭环，再演进治理**：先落"独立服务 + 状态机 + 三个技能 Agent"，再按 `source_type` 路由专精 Agent、灰度、配额，最后接沙箱协同。
6. **边界可扩展、数据不旁路**：`agent-service` 固定为 AI 编排与交互入口，执行/检索/编码等能力经平台动态工具目录与独立执行服务扩展；沙箱/执行服务只产出标准化结果包，进入平台的数据必须经平台唯一受控入库入口，复用同一套约束链。

---

## 1. 架构决策（相对 Phase2 的演进）

### 1.1 三项决策

| 决策 | 结论 | 理由 |
| --- | --- | --- |
| Agent 部署形态 | **独立服务**（`agent-service`，Node 24 LTS + DeepSeek Harness，Cordis 插件内核，端口 3080） | 模型 SDK/运行时与 Java 单体异构；长耗时、内存波动大，隔离后可独立限流/扩容；AI 故障不影响主链路；独立发布/灰度 |
| 多 Agent 形态 | **编排者 + 专职 Agent**（受状态机约束、按阶段/按 `source_type` 分工），非自治协商 | 领域链路天然确定；2-3 人小队需可控、可调试、成本可控；与"可控优于自治"一致 |
| 自动化采集（FR-12） | 沙箱/执行能力做成**独立服务**，AI 脚本与用户脚本**共用同一沙箱执行服务** | 脚本试运行/依赖安装/容器隔离属重执行，适合独立扩容；"只建一套沙箱"避免重复建设 |

### 1.2 与既有方案的衔接

- Phase2 2.1 节选定"单 Agent + 状态机流水线"；本方案**保留确定性状态机**，把流水线各阶段实例化为专职 Agent，作为多 Agent 的受控形态，编排决策仍由代码状态机而非模型自由路由完成。
- Phase2 9.3 节"只建一套沙箱/审批/来源标签"继续有效：Agent 服务不执行脚本、不持凭据，只调用平台工具与沙箱服务。
- 迭代二已具备可复用底座：开放 API 的 HMAC/幂等模式、Webhook 投递、RabbitMQ 任务队列、Redis 分布式锁、审计 `auditService.record`、FR-11 审批框架、`custom_script`/`approval_flow` 已建模表、`exec_type` 预留字段、`AiScriptSourceAdapter` 占位适配器。

### 1.3 被否决的替代方案

| 替代方案 | 否决原因 |
| --- | --- |
| Agent 仍留在 `sdp-back` 进程内 | 模型/Node 依赖污染单体；长耗时调用与主业务争抢线程/连接；无法独立灰度回滚，违背"旁路不阻断" |
| 全自治多 Agent（自由协商/ReAct 编排） | Token 成本与调试复杂度高、可控性差，与"生成即草稿、人工在环"要求冲突 |
| 每阶段/每能力各拆一个微服务 | 2-3 人小队运维面失控；跨服务链路治理成本过高 |
| Agent 服务直连平台业务库 | 破坏数据单一权威源，绕过 RBAC/审批/审计，权限难以收口 |
| AI 与用户脚本各建一套沙箱 | 违反"只建一套底座"，审批与执行语义会漂移 |

---

## 2. 分期路线

| 阶段 | 目标 | 核心交付 | 验收口径 | 周期 |
| --- | --- | --- | --- | --- |
| **P1 基础打通** | 独立 Agent 服务 + 最小编排闭环 | `agent-service` 起服（3080）；编排者 + 3 专职 Agent（需求解析/脚本生成/映射生成）；平台侧 `/api/v1/ai-tools/**` 工具接口；`agent_trace`（V27）；脚本草稿落 `custom_script`；提交审批（H2/H3）；审计 | 一条需求走通"解析→脚本→映射→提交审批"；草稿态生效门禁有效；AI 关闭时主链路不受影响；`agent_trace` 可回放 | 4 周 |
| **P2 治理与多 Agent 深化** | 可控性/质量/成本 | 按 `source_type` 路由 DB/API/文件专精 Agent；prompt/skill 版本 + 灰度 + golden set 回归门禁；Token 配额（Redis）与三级降级；用量看板 | golden set 回归达标才可灰度；降级阶梯每级可 trace；配额超限熔断返回降级建议 | 3-4 周 |
| **P3 自动化协同** | 对接 FR-12 | 沙箱独立服务（调试禁外网 / 运行时白名单双策略，AI 与用户脚本共用）；"采集脚本准入"审批场景；`exec_type=ai_generated` 落 `job_exec_log`；双视图/版本哈希补齐 | AI 脚本与用户脚本走同一沙箱、同一审批、同一调度，来源可追溯 | 4 周（P1 后可并行） |

> 实际落地顺序：P1 之后优先落地了**对话式 AI 工作台（本文称 P2，代码迁移 `V29__iteration4_agent_chat.sql` 注释中称「迭代四」）**，解决原「固定草稿弹窗」无法覆盖多角色、无对话、依赖需求已有关联数据源的问题；按 `source_type` 路由专精 Agent、MQ 事件异步触发、提示词灰度与对话配额治理顺延至 §13。

---

## 3. 目标架构

```mermaid
graph TB
    UI["前端：AI 助手 / 需求详情面板"]
    CORE["sdp-back 模块化单体<br/>需求/数据源/映射/审批/审计"]
    AGENT["agent-service 独立服务<br/>编排者 + 专职 Agent"]
    MQ["RabbitMQ 事件"]
    REDIS["Redis 配额/幂等/缓存"]
    SB["沙箱执行服务（P3 独立）"]
    DB["业务库：agent_trace / custom_script / approval_record"]

    UI --> CORE
    CORE -->|需求已生效/变更事件（P1 预留）| MQ
    MQ -->|异步触发| AGENT
    AGENT -->|工具调用：读需求/schema、写草稿、提交审批、写 trace<br/>X-Agent-Token + request_id 幂等| CORE
    AGENT --> REDIS
    AGENT -->|debug_script_in_sandbox（P3）| SB
    CORE --> DB
    SB -->|执行结果回调| CORE
```

**约束**：Agent 服务**不直连平台业务库**，平台能力一律经 `/api/v1/ai-tools/**` 受控接口暴露；写操作带 `request_id` 幂等；跨服务透传 `trace_id`。

---

## 4. 服务边界与契约

### 4.1 平台侧工具接口（`sdp-back`）

- 路径前缀：`/api/v1/ai-tools/**`
- 鉴权：**服务令牌** `X-Agent-Token`，与平台配置 `sdp.agent-tools.token`（环境变量 `SDP_AGENT_TOKEN`）常量时间比对；未配置时接口返回 503；不通过返回 401。与站内 JWT、开放 API HMAC 相互独立。
- 幂等：写操作校验 `request_id`（或业务天然键，如 `demand_id + content_hash`）；失败重试不产生重复草稿。
- 审计：所有写操作落 `audit_log`。

| 接口 | 方法 | 说明 | P1 状态 |
| --- | --- | --- | --- |
| `/api/v1/ai-tools/demands/{demandId}` | GET | 读取需求快照与字段清单（复用 `DemandApi`） | 已实现 |
| `/api/v1/ai-tools/sources/{sourceId}/schema` | GET | 读取数据源类型、schema 字段与**样例拉取强制脱敏**（DB 源 5s 超时、最多 5 行，经 `maskForAgent` 不看角色豁免）；非 DB 返回 `fieldsStatus=UNSUPPORTED`；异常消息脱敏防泄露凭据 | 已实现 |
| `/api/v1/ai-tools/trace` | POST | 写入 Agent 执行轨迹（append-only，落 `agent_trace`） | 已实现 |
| `/api/v1/ai-tools/script-drafts` | POST | 保存脚本草稿（落 `custom_script`，`status=草稿`，SHA-256 `content_hash`，`demand_id+content_hash` 天然幂等） | 已实现 |
| `/api/v1/ai-tools/mapping-drafts` | POST | 保存字段映射草稿（校验规范化后落 `agent_mapping_draft`，`demand_id+content_hash` 幂等；审批前不写 `field_mapping`） | 已实现 |
| `/api/v1/ai-tools/submit-approval` | POST | **高危**：提交审批；必须 `confirmed_by_user=true`，否则 403；`ai_script` 草稿置「待审批」进入 FR-11 `SCRIPT` 流程，`ai_mapping` 映射草稿置「待审批」进入 `MAPPING` 流程 | 已实现 |
| `/api/v1/ai-tools/quota/consume` | POST | 按自然日与 `scope`（需求）累计 Token 用量（Redis `INCRBY`；不可用时降级本地计数并标 `degraded`），超限返回 `exceeded=true` 并写审计 | 已实现 |

**站内 AI 助手受控代理（`/api/v1/agent/**`，浏览器不直连 `agent-service`）**：

- 鉴权：站内 JWT + 方法级权限（`/health` 需 `demand:view`；`/run`、`/submit` 需 `demand:edit` / `demand:create` / `demand:mapping_edit` 任一）；转发时透传 `X-Agent-Token` 与 `X-Trace-Id`，不额外暴露服务令牌给前端。
- 接口：`GET /api/v1/agent/health`、`POST /api/v1/agent/run {demandId}`、`POST /api/v1/agent/submit {bizType, bizId, confirmedByUser, traceId?}`；`submit` 在平台代理层再次强制校验 `bizType ∈ {ai_script, ai_mapping}` 且 `confirmedByUser=true`（否则 40301），与工具层形成双重门禁。
- 审计：`agent/assistant.run`、`agent/assistant.submit`（记录真实站内用户、clientIp、trace_id）。
- 配置：`SDP_AGENT_SERVICE_ENABLED`（默认 `true`）、`AGENT_SERVICE_BASE_URL`（默认 `http://127.0.0.1:3080`，容器内 `http://agent-service:3080`）、`SDP_AGENT_SERVICE_TIMEOUT_MS`（默认 `120000`，与 Nginx `/api/` 读超时对齐）。
- 降级：未启用 / 未配置 / 超时 / 连接失败统一返回 `50301` + 中文友好提示，不影响人工配置流程；`agent-service` 返回的业务错误码与中文 message 原样透传。

### 4.2 Agent 服务对外接口（`agent-service`）

| 接口 | 方法 | 说明 |
| --- | --- | --- |
| `/health` | GET | 探活（返回 `harnessEnabled`、`model`、`lightModel`、`modelBaseUrlConfigured`、`tokenConfigured`、`quotaEnabled`） |
| `/api/agent/run` | POST | 入参 `{demandId}`；配额检查后执行"解析→脚本→映射"并落草稿（`custom_script` / `agent_mapping_draft`），返回 `traceId`、草稿（`drafts.script` 含脚本预览 `name/language/content/dependencyManifest/params` 与落库字段 `scriptId/status/version` 等；`drafts.mapping` 含校验结果与 `lowConfidence`）、要素与 `degraded`；**不自动提交审批** |
| `/api/agent/submit` | POST | 入参 `{bizType: ai_script|ai_mapping, bizId, confirmedByUser}`；人工确认后调用平台提交审批接口（H2 门禁），进入 FR-11 `SCRIPT`/`MAPPING` 流程 |

### 4.3 事件触发（预留）

- P1 以**手工发起**（前端/接口调用 `/api/agent/run`）为主，避免同步强耦合；
- 需求审批通过/变更发布事件（MQ `demand.effective` 等）作为 P2 异步触发入口，Agent 消费失败不影响主链路。

---

## 5. 多 Agent 编排设计

### 5.1 角色划分

| 角色 | 职责 | 输入 | 输出 | 状态 |
| --- | --- | --- | --- | --- |
| `Orchestrator`（编排者） | 代码状态机驱动全链路，负责阶段推进、trace 落库、超时/降级、门禁校验 | `demandId` | 任务结果 + trace | P1 |
| `DemandParserAgent` | 拆解采集目标、字段清单、`source_type`；缺要素输出 `required_missing` 并停止（不臆造） | 需求快照 + schema | 要素清单 JSON + 置信度 | P1 |
| `ScriptGenAgent` | 按 `source_type` 生成脚本草稿（凭据用 `credential_ref` 占位、参数化、不硬编码 URL 鉴权） | 要素清单 | 脚本草稿 JSON | P1 |
| `MappingGenAgent` | 对齐源字段与目标字段，输出映射草稿；未知字段标 `low_confidence` | 要素 + 脚本草稿 | 映射草稿 JSON | P1 |
| `StructuringAgent` | 非结构化结果 JSON Schema/解析规则 | 映射草稿 | Schema | P2 |
| 专精 Agent（DB-SQL / API / 文件） | 按 `source_type` 路由的专项生成技能 | 要素 + schema | 脚本草稿 | P2 |

### 5.2 状态机与人工在环（HITL）

`接收需求 → 解析(PARSE) → [H1 要素确认] → 脚本生成(SCRIPT) → 映射生成(MAPPING) → [H2 人工审批] → 沙箱调试(P3) → [H3 高危确认] → 完成`

- **H1**：`confidence` 低或 `required_missing` 非空时强制人工确认；否则可自动放行。
- **H2**：脚本 + 映射准入审批为**强制**，复用 FR-11 审批框架（`biz_type` 对应"采集脚本准入"），Agent 只提交申请、等待结果，不自行放行。
- **H3**：命中外部网络访问/命令执行/文件删除等高危操作时，在**工具层**强制二次确认（`confirmed_by_user=false` 直接拒绝），不依赖模型自觉。

### 5.3 输出约束、版本化与回归

- 每个专职 Agent 输出必须通过 JSON Schema 校验；失败带纠错提示重试 1 次，仍失败自动切轻量模型或降级模板/规则并告警（`agents/modelUtil.mjs`）。
- Harness 接缝（`harness/plugin.mjs`）：调用 OpenAI 兼容 `/chat/completions`（DeepSeek 协议），模型地址/密钥/超时/重试数由环境变量注入；未配密钥时 `enabled=false`；待官方 Cordis 插件包版本锁定后仅替换 `invoke` 实现。
- prompt/skill 版本化：`prompt_version` / `skill_version` 只存版本引用，内容由 Harness 侧管理，写入 `agent_trace`。
- 灰度：按 `demand_id` 哈希分流（5% → 20% → 100%），回滚切换灰比例为 0。
- 回归门禁：prompt/skill/模型变更必须跑 golden set 回归（`agent-service/test/golden-set.mjs` 离线 mock 平台 + mock 模型，已覆盖 DB/API 闭环、缺要素、H3 门禁、幂等、配额超限、JSON 重试、主备切换、模板降级 10 个用例；`agent-service/test/chat-golden-set.mjs` 覆盖对话 10 个用例），并可通过 `npm run test:gate` 评测门禁（`test/gate.mjs`：各套件用例数下限 10、通过率 ≥95%，否则退出码 1）一次性校验，幻觉率/越权率/可执行率/P95 任一不达标禁止灰度和发布。

---

## 6. 数据模型

### 6.1 新增：`agent_trace`（V27，append-only，存业务库、不分区）

字段按 Phase2 定稿：`trace_step_id`(PK, 自增)、`trace_id`、`seq`、`stage`、`demand_id`、`input_ref`、`prompt_version`、`skill_version`、`model`、`tokens`、`output_ref`、`created_time`；索引 `idx_trace`、`idx_demand_time(demand_id, created_time)`、`idx_stage`。

### 6.2 新增：`agent_mapping_draft`（V28，映射草稿表）

字段：`draft_id`(PK)、`demand_id`、`trace_id`、`items_json`、`content_hash`、`issue_count`、`status`（草稿/待审批/已通过/已驳回）、`submit_time`、`approver_id`、`approver_name`、`approve_time`、`opinion`、`create_time`、`update_time`；唯一键 `uk_demand_hash(demand_id, content_hash)` 幂等；索引 `idx_demand_time`、`idx_status`。不在 `field_mapping` 存草稿，避免污染已生效映射与唯一键冲突；审批通过前不写 `field_mapping`。

### 6.3 复用既有表

| 数据 | 承载 | 说明 |
| --- | --- | --- |
| 脚本草稿 | `custom_script`（V1 已建模） | 复用 `status=草稿/待审批/已生效`、`content_hash`、`version`、`dependency_manifest`、`params`；`exec_type=ai_generated` 在 P3 与 FR-12 对齐 |
| 字段映射 | `field_mapping` / 需求映射快照 | 草稿态落 `agent_mapping_draft`（V28）；审批通过前不写已生效 `field_mapping` |
| 审批 | `approval_flow` / `approval_record`（FR-11） | V28 幂等补种 `SCRIPT`/`MAPPING` 审批流；审批中心待办与决策支持三类业务；`high_risk_confirm` 承载 H3 |
| 执行来源 | `collect_job.exec_type_default`、`job_exec_log.exec_type` | 既有枚举 `manual/ai_generated/custom_script/api_config` |
| 配额与缓存 | Redis | Token 硬限额计数、解析结果缓存（`hash(要素+schema版本)`）；不可用时降级 |

> 纪律：AI 侧新增表仅 `agent_trace`（V27）与 `agent_mapping_draft`（V28，映射草稿暂存与审批前隔离）两张；不新增 `ai_generation_record` / `quota_usage`。Token 用量从 `agent_trace.tokens` 汇总，实时配额计数走 Redis（不可用时降级本地计数）。

---

## 7. 安全与降级

- **输入侧**：需求文本、schema 样例视为不可信数据，system prompt 声明防注入；缺要素输出 `required_missing` 并停止。
- **生成侧/输出侧**：字段白名单、工具白名单、JSON Schema 校验、凭据不落脚本（`credential_ref` 占位）、不生成非白名单地址/绕过授权代码。
- **执行侧**：Agent 不持有数据源凭据、不直连库；高危动作工具层强制确认；全链路 `trace_id` 审计。
- **平台侧接口安全**：`/api/v1/ai-tools/**` 仅服务令牌可访问（与站内 JWT/开放 API 隔离）；令牌仅通过环境变量注入；未配置时拒绝服务而非放行。
- **降级阶梯**：主模型不可用 → 轻量模型 → 预设模板 → AI 整体旁路（人工配置仍可闭环）；每级降级记录 trace 并告警（`model` 字段实际记录 `rule-fallback` / `template-fallback` / `quota-fallback` 或实际模型名，`tokens` 记录累计用量）。
- **超时与重试**：单次模型调用超时 `AGENT_MODEL_TIMEOUT_MS`（默认 15s）；仅对 408/429/5xx/网络错误做指数退避重试（最多 `AGENT_MODEL_MAX_RETRIES`，默认 2 次），4xx 不重试；模型输出 JSON 校验失败带纠错提示重试 1 次。
- **配额**：Redis 按需求/自然日计数（`sdp:agent:quota:{scope}:{yyyyMMdd}`），Agent 每次 `run` 前向 `/api/v1/ai-tools/quota/consume` 消费预估 tokens（`AGENT_QUOTA_ESTIMATE_TOKENS`，默认 1500）；超限则本轮强制降级为规则/模板并写审计，不阻塞需求提交；Redis 不可用时平台降级本地计数（标 `degraded`），Agent 侧配额接口异常不阻断。

---

## 8. 部署与配置

- 目录：`platform/agent-service/`（Node 24 + DeepSeek Harness 插件；镜像按 digest 锁版本，`package.json` 依赖精确锁定，禁用 `^`/`~`）。
- 编排：`platform/deploy/docker-compose.yml` 新增 `agent-service` 服务（端口 3080），依赖 `sdp-back`；`platform/deploy/Dockerfile.agent` 负责构建。
- 新增环境变量：

| 变量 | 作用 | 默认/说明 |
| --- | --- | --- |
| `SDP_AGENT_TOKEN` | 平台侧 `/api/v1/ai-tools/**` 服务令牌 / Agent 服务调用凭证 | 空则平台拒绝 ai-tools 调用（503）；生产必须设置随机长令牌 |
| `SDP_AGENT_DAILY_TOKEN_LIMIT` | 平台侧单日单需求 Token 配额上限 | 默认 `200000`；`0` 不限；Redis 不可用降级本地计数并标 `degraded` |
| `AGENT_PORT` | Agent 服务监听端口 | 3080 |
| `SDP_PLATFORM_BASE_URL` | Agent 服务访问平台地址（容器内 `http://sdp-back:8080`） | — |
| `AGENT_MODEL` / `AGENT_LIGHT_MODEL` | 主模型 / 轻量模型标识 | 【待确认】以实测为准，按内部规范注入 |
| `AGENT_MODEL_BASE_URL` / `AGENT_MODEL_API_KEY` | Harness 模型接入地址（OpenAI 兼容 `/chat/completions`）与密钥 | 地址默认 `https://api.deepseek.com`；密钥为空则 Harness 禁用并降级 |
| `AGENT_MODEL_TIMEOUT_MS` / `AGENT_MODEL_MAX_RETRIES` | 单次模型调用超时（ms）与可重试错误最大重试次数 | 默认 `15000` / `2` |
| `AGENT_QUOTA_ENABLED` / `AGENT_QUOTA_ESTIMATE_TOKENS` | 是否在 run 前消费平台配额 / 单次预估 tokens | 默认 `true` / `1500` |
| `SDP_AGENT_SERVICE_ENABLED` | 平台侧是否启用站内 AI 助手代理（`/api/v1/agent/**`） | 默认 `true`；置 `false` 后接口返回 50301，不影响人工流程 |
| `AGENT_SERVICE_BASE_URL` | 平台侧代理访问 `agent-service` 的地址 | 本地 `http://127.0.0.1:3080`；容器内 `http://agent-service:3080` |
| `SDP_AGENT_SERVICE_TIMEOUT_MS` | 平台侧代理单次生成最长等待时间（ms） | 默认 `120000`，与 Nginx `/api/` 120s 读超时对齐 |

- 主业务镜像、前端镜像保持不变；`release.sh` 已纳管 Agent 镜像（构建与离线 tar 导出均包含 `sdp/agent-service`），镜像版本与 `APP_VERSION` 对齐。

---

## 9. P1 里程碑与验收（4 周）

| 周 | 交付 |
| --- | --- |
| W1 | `V27` 建 `agent_trace`；`/api/v1/ai-tools/**` 接口骨架 + 服务令牌鉴权；`agent-service` 起服 + 编排者状态机 + 三个专职 Agent（规则/模板降级）；compose/env 编排与 `release.sh` 纳管（已完成） |
| W2 | Harness 模型接入接缝（OpenAI 兼容协议 + 超时/重试，未配 Key 自动降级；待官方 Cordis 包锁版本替换）；`DemandParserAgent` 模型解析 + 字段白名单；解析落 trace（已实现，待真实模型 Key 联调） |
| W3 | `ScriptGenAgent` + `MappingGenAgent` 模型生成 + 草稿写入（`custom_script` / `agent_mapping_draft`）+ 白名单/JSON 校验与纠错重试 + schema 样例拉取强制脱敏（已实现） |
| W4 | 提交审批（H2/H3）接 FR-11 `SCRIPT`/`MAPPING` 审批流 + 审批中心前后端改造 + 审计 + Token 配额（Redis，降级本地计数）+ 三级降级 + golden set 离线回归 10/10 + 站内 AI 助手代理（`/api/v1/agent/**`）与需求详情页「AI 助手」入口（均已实现） |

**验收口径**：
1. 至少覆盖 DB / API 两类 `source_type` 的"生成 → 草稿 → 提交审批"闭环；
2. 缺要素负例正确返回 `required_missing` 并停止，不产出脚本；
3. 未人工确认（`confirmed_by_user=false`）提交审批被拒（403）；
4. AI 服务不可用时平台主链路不受影响；
5. `agent_trace` 可按 `trace_id`/`demand_id` 回放，`exec_type=ai_generated` 正确标记。

---

## 10. 当前已落地内容

| 位置 | 内容 |
| --- | --- |
| `sdp-back/.../db/migration/biz/V27__iteration3_agent_trace.sql` | `agent_trace` 表 |
| `sdp-back/.../db/migration/biz/V28__iteration3_mapping_draft_and_approval.sql` | `agent_mapping_draft` 表（幂等键 `demand_id+content_hash`）+ 幂等补种 `SCRIPT`/`MAPPING` 审批流 |
| `sdp-back/.../module/agent/` | `AgentTrace` 实体、`AgentTraceMapper`、`AgentToolAuthFilter`、`AiToolController`（含 `/quota/consume`）、`AgentToolService`（需求/样例 schema 脱敏/轨迹/脚本草稿/映射草稿/提交审批/配额）、`AiToolRequests`、`AgentProxyController`/`AgentProxyService`（站内 `/api/v1/agent/health|run|submit` 受控代理，JWT+权限+审计+50301 降级） |
| `sdp-back/.../module/m3auth/controller/ApprovalController.java` | 审批待办/决策支持 `DEMAND`/`SCRIPT`/`MAPPING`（映射草稿待办解析 `items_json`） |
| `sdp-back/.../module/compliance/application/MaskingService.java` | `maskForAgent`：Agent 样例字段无条件按脱敏规则处理（公开保留、机密遮蔽、其余套用规则） |
| `sdp-back/.../integration/datasource/impl/DbSourceAdapter.java` | `sample(config, maxRows)`：5s 超时、限量行样例查询 |
| `sdp-back/.../config/SecurityConfig.java`、`SdpApplication.java` | 注册 `AgentToolAuthFilter`；`@MapperScan` 增加 `module.agent.mapper` |
| `sdp-back/src/main/resources/application.yml` | `sdp.agent-tools.token`、`sdp.agent-tools.daily-token-limit`、`sdp.agent-service.{enabled,base-url,timeout-ms}` 配置 |
| `platform/agent-service/` | Node 24 服务：HTTP 服务、编排者状态机（含配额检查；`run` 回传脚本预览与映射 `lowConfidence`）、3 个专职 Agent（模型调用 + JSON 校验纠错重试 + 规则/模板降级）、`modelUtil` 三级降级封装、平台工具客户端（含配额/映射草稿）、Harness 接缝、`test/golden-set.mjs`（离线 mock 平台 + mock 模型，10 用例）、`.env.example`、`README.md` |
| `sdp-front/src/views/approval/ApprovalView.vue` | 审批中心待办/记录支持 `DEMAND`/`SCRIPT`/`MAPPING` 切换与展示/决策 |
| `sdp-front/src/components/SdAgentAssistant.vue`、`views/demand/DemandDetailView.vue`、`utils/request.ts` | 需求详情页「AI 助手」入口（按 `demand:edit`/`demand:create`/`demand:mapping_edit` 任一权限显示）：生成/重新生成草稿、缺要素/降级/配额提示、脱敏样例表、脚本代码块与映射表（低置信标记）、人工二次确认后分别提交脚本/映射审批、去审批中心；`http.post` 支持可选请求配置（120s 超时） |
| `platform/deploy/` | `docker-compose.yml`（`agent-service` 环境变量、`SDP_AGENT_DAILY_TOKEN_LIMIT`、站内代理 `SDP_AGENT_SERVICE_ENABLED`/`AGENT_SERVICE_BASE_URL`/`SDP_AGENT_SERVICE_TIMEOUT_MS`）、`Dockerfile.agent`、`.env*.example` 模型/配额/代理变量、`release.sh` 纳管 Agent 镜像、`README.md` 同步 |
| `sdp-back/.../db/migration/biz/V29__iteration4_agent_chat.sql` | 迭代三 P2 会话表 `agent_session`、消息表 `agent_message`（`meta_json` 聚合工具步骤/卡片/确认记录） |
| `sdp-back/.../module/agent/`（P2 增量） | `AgentProxyController`/`AgentChatService`/`AgentSessionService`/`AgentContextService`（流式 `/api/v1/agent/chat`、会话 CRUD、`/confirm` 高危确认、HMAC-SHA256 签名用户上下文透传、SSE 透传聚合落库与审计） |
| `sdp-back/.../module/agent/application/AgentToolService.java`（P2 增量） | 统一工具执行入口 `executeTool`：27 个工具（读取 19 / 普通动作 1 / 高危 7）、按真实用户权限断言、高危 `confirmedByUser=true` 二次校验、归属校验、样例脱敏（含 SERVICE 只读采样）、平台知识检索（分类过滤 + Redis 缓存）、可行性评估与语义查重、审核意见草稿、字段级根因线索、血缘影响分析、质量规则更新（审计 `rule_update`） |
| `platform/agent-service/`（P2 增量） | `src/chatOrchestrator.mjs`（多轮流式 + 工具循环 + 确认事件）、`src/skills.mjs`（5 类角色技能 + 页面上下文 + 系统约束）、`src/tools/registry.mjs`（27 个工具与高危标记：读取 19 / 普通 1 / 高危 7）、`src/harness/plugin.mjs#streamChat`（OpenAI 兼容流式 + tools 增量聚合）；`server.mjs` 增加 `/api/agent/chat`（SSE）与 `/api/agent/tool-execute`；`test/chat-golden-set.mjs`（10 用例）与 `test/gate.mjs`（评测门禁） |
| `sdp-front/src/`（P2 增量） | `views/ai/AiWorkbenchView.vue`（三栏工作台 `/ai`）、`components/ai/{AiChatPanel,AiCard,AiDrawer}.vue`、`stores/ai.ts`、`api/agent.ts`（SSE over fetch + 会话/确认 API）、`utils/{aiSkills,markdown}.ts`；`router/index.ts` 新增 `/ai` 菜单，`MainLayout.vue` 顶栏「AI 助手」全局抽屉，`DemandDetailView.vue` 改为打开全局抽屉并保留「AI 草稿」旧弹窗 |
| `README.md` / `完整交付方案` / 未来蓝图 | 目录结构、迁移至 V29、迭代三配置、文档索引与蓝图能力项同步（含 P2 与演进规划） |

**P1 收尾与剩余事项（非阻塞）**：
- 官方 DeepSeek Harness Cordis 插件包锁版本替换（`plugin.mjs` 接缝已预留；当前 OpenAI 兼容 `invoke` / `streamChat` 已用真实模型验证）；
- 平台侧 MQ 事件异步触发（方案 4.3 明确为 P2，P1/P2 仍为页面手工发起）；
- golden set 扩充至每类 `source_type` 真实样本（每类 ≥20 样本）与灰度门禁、CICD 挂钩；
- 对话式 AI 工作台的配额/Trace 接入、知识库 RAG、角色能力深化与自动化采集独立服务见 §12、§13。

---

## 11. 风险与【待确认】

| 风险 | 影响 | 应对 |
| --- | --- | --- |
| Harness 预览版不兼容 | 返工/故障 | 锁版本 + 镜像 digest + 升级走 golden set 回归 |
| 多 Agent 成本/调试复杂度上升 | 超预算、难定位 | 确定性状态机 + 专职 Agent 单一职责；`agent_trace` 全量留痕；Token 配额与缓存 |
| Agent 生成越权/恶意脚本 | 合规事故 | 不执行（P1）、P3 沙箱隔离 + 白名单 + 高危工具层确认 + 审计 |
| 服务间令牌泄露 | 越权调用 ai-tools | 仅环境变量注入、仅内网可达、令牌轮换（P2 支持） |
| 映射草稿污染已生效映射 | 脏映射 | 草稿仅落 `agent_mapping_draft`，审批通过前不写 `field_mapping` |
| `SDP_AGENT_TOKEN` 未配置即上线 | 接口 503（安全但不便） | 部署检查单强制项；compose/env 模板已含占位 |
| 对话工具循环导致长耗时/SSE 超时 | 回复中断、体验下降 | 单轮最多 6 轮（`AGENT_CHAT_MAX_ROUNDS`）、历史裁剪 16 条、工具结果截断 12000 字符；SSE 关闭代理缓冲并设置流超时（默认 300s）；前端支持停止生成与错误重试 |
| 模型误调用高危写工具或越权 | 越权变更/脏数据 | 模型只产出确认卡片，不直接执行；`/api/agent/tool-execute` 强制 `confirmedByUser=true`，工具层按签名用户上下文再次校验功能权限与归属并审计 |
| 会话内容留存敏感信息 | 合规风险 | 凭据不进入对话提示与脚本；样例强制脱敏；会话按用户隔离，后续补充保留期/清理策略（见 §13） |

**【待确认】清单**：主模型/轻量模型组合与 Token 单价（以实测为准）；golden set 样本量与目标阈值；草稿对象是否 P1 直接以 `custom_script` 为最小草稿表；是否开放"AI 自动创建任务"（当前仍为确认后创建，默认不自动执行）；对话链路的 Token 配额口径与知识库内容维护责任方（见 §13）。

---

## 12. 迭代三 P2：对话式 AI 工作台（已落地）

> 代码迁移与部分源码注释称其为「迭代四」（`V29__iteration4_agent_chat.sql`）；在实施路线中它是 Agent 独立服务的能力升级阶段（P2），FR-12 自动化采集仍对应 P3/M4。

### 12.1 从「固定草稿弹窗」到「按角色工作的 AI 工作台」

P1 的 `/api/v1/agent/run` 是固定流水线，强依赖需求已关联数据源与结果表，只能在需求详情页生成脚本/映射草稿，无法回答“没有数据源、没有任务”等实际问题。P2 新增对话式编排与工具调用，把 AI 能力按角色开放：

| 角色技能（`roleCode`） | 面向角色 | 已落地能力 |
| --- | --- | --- |
| `general` 通用助手 | 全部 | 查询需求/数据源/任务/结果/质量/告警/审批/审计，解释平台流程与权限 |
| `submitter` 需求提交助手 | 需求提交者 | 需求可行性评估与语义查重（`assess_demand_feasibility`：可行性结论/评分 0~100/阻塞项/注意事项/亮点/建议，bigram Dice + 字段重合度查重候选 Top5 与 `similarity%`/`reasons`，字段逐项规范校验与可直接作为 `create_demand` 参数的规范需求草稿）、规范描述与字段清单建议、按列表/关键词查重、需求进度与映射完整度追踪、平台知识问答；经高危确认卡片确认后可创建采集需求（初始「待审核」、归属当前用户、字段上限 150，校验授权依据/字段类型/重复与多结果表 `tableKey`，对话不支持附件；不编辑已有需求、不代审批） |
| `executor` 采集执行助手 | 采集执行者（重点） | 端到端引导：定位需求 → 检索/创建数据源 → 测试连通性 → 读取脱敏样例字段（DB/API/FILE/SERVICE，SERVICE 只读采样结果表不触发采集）→ 关联需求 → 补全技术映射 → 创建任务 → 触发执行 → 查看执行/结果/质量；5 个写操作均需确认卡片 |
| `auditor` 审核助手 | 审核者 | 汇总 DEMAND/SCRIPT/MAPPING 待办、待审对象上下文与风险点核验（`get_approval_detail` 输出风险点/建议/`opinionDraft` 审核意见草稿）、需求版本差异对比（`get_demand_version_diff`）、核验需求映射完整度、参考历史质量与审计输出风险提示与可复制审核意见草稿（卡片支持复制/回填审批弹窗，不代为审批） |
| `governor` 数据治理助手 | 数据治理者 | 质量概览与失败批次根因分析（`quality_root_cause` 含 `fieldClues` 字段级线索）、质量规则与阈值建议（`quality_rule_advice`）、规则更新（`update_quality_rule`，高危确认后写入并审计 `rule_update`）、血缘影响分析（`get_lineage_impact`）、治理合规巡检（`governance_compliance_check`）、告警分布与待处理项、审计摘要与治理建议 |

角色推断规则：前端 `inferRoleCode` 与 `agent-service/src/skills.mjs#normalizeRoleCode` 保持一致（管理员→general，执行者→executor，审核者→auditor，治理者→governor，提交者→submitter），用户可在工作台/抽屉切换技能；真实权限始终由平台工具层二次校验，不因切换技能放大。

### 12.2 前端形态：`/ai` 工作台 + 全局右侧抽屉

- **AI 工作台 `/ai`**（侧栏「工作台 → AI 工作台」）：三栏布局——左栏会话记录（切换/删除/时间与角色）、中栏对话面板（流式消息、工具步骤、Markdown/表格、结构化卡片、高危确认卡片、停止生成与重试）、右栏角色技能切换、快捷提问、使用说明与 AI 服务状态。
- **全局抽屉**：`MainLayout` 顶栏「AI 助手」按钮打开 `AiDrawer`（挂在布局根级、`append-to-body`），自动按当前路由注入页面上下文；页面上下文支持 `demand` / `demand_audit` / `source` / `job` / `result` / `approvals` / `quality` / `alerts` / `audit` / `knowledge`，可手动移除。
- **需求详情页**：「AI 助手」改为打开全局抽屉并带入 `demandId`；原 `SdAgentAssistant` 弹窗保留为「AI 草稿」按钮（继续调用 P1 `/api/v1/agent/run|submit`，兼容已生成脚本/映射草稿流程）。
- **交互细节**：`Enter` 发送 / `Shift+Enter` 换行；发送中可停止（`AbortController`）；历史消息从 `meta_json` 还原工具步骤、卡片、确认卡片与确认结果；AI 服务不可用/模型鉴权失败给出中文提示且不影响人工配置流程。

### 12.3 服务接口与 SSE 事件协议

**平台受控代理（`sdp-back` `/api/v1/agent/**`，浏览器不直连 agent-service）**：

| 接口 | 方法 | 说明 |
| --- | --- | --- |
| `/api/v1/agent/chat` | POST | 流式对话（SSE，`text/event-stream`，`X-Accel-Buffering: no`）；入参 `{sessionId?, message, roleCode?, context?}`；缺少 `sessionId` 时自动建会话，消息超过 4000 字符截断；平台转发 `agent-service` 并边转发边聚合落库 |
| `/api/v1/agent/sessions` | GET | 当前登录用户会话列表（最多 50 条） |
| `/api/v1/agent/sessions/{id}` | GET | 会话详情 + 消息列表（含 `meta_json` 还原的工具/卡片/确认） |
| `/api/v1/agent/sessions/{id}` | DELETE | 逻辑删除本人会话 |
| `/api/v1/agent/confirm` | POST | 用户点击确认卡片后执行高危工具：`{sessionId, tool, args}`；平台校验会话归属，带 `confirmedByUser=true` 调用 `agent-service /api/agent/tool-execute`，结果追加到会话并审计 |
| `/api/v1/agent/health` | GET | 代理 health（P1 保留） |
| `/api/v1/agent/run` / `/submit` | POST | P1 旧弹窗接口保留兼容 |

**`agent-service` 对外接口**：

| 接口 | 方法 | 说明 |
| --- | --- | --- |
| `/api/agent/chat` | POST | SSE 流式对话；请求含 `sessionId/message/roleCode/context/history/user/traceId`，回传 `meta/status/delta/tool/card/confirm/done/error` 事件；单轮最多 6 轮工具循环，历史最多 16 条，工具结果截断 12000 字符 |
| `/api/agent/tool-execute` | POST | 单次工具执行；高危工具必须 `confirmedByUser=true`（否则 40301）；后端服务令牌 + 签名用户上下文原样传给平台 `/api/v1/ai-tools/**` |
| `/api/agent/run`、`/api/agent/submit` | POST | P1 固定流水线与提交审批（保留兼容） |
| `/health` | GET | 新增返回 `chatEnabled`、`toolCount`（当前 27） |

**SSE 事件**：

| 事件 | 载荷要点 |
| --- | --- |
| `meta` | `sessionId`、`traceId`、`model`、`roleCode`、`context`、`toolsEnabled`、`toolCount` |
| `status` | 阶段提示（正在思考… / 正在调用工具：xxx…） |
| `delta` | 助手文本增量 |
| `tool` | 工具步骤 `{name,label,phase,ok,summary,elapsedMs,pendingConfirm}` |
| `card` | 结构化摘要卡片（需求概览/需求列表/需求已创建/数据源列表/数据源/映射/任务/任务列表/执行/结果与执行摘要/质量/告警/待办审批/版本对比/质量根因/规则阈值建议/规则已更新/合规检查/审批上下文/可行性评估/血缘影响/知识检索） |
| `confirm` | 高危操作确认卡片 `{id,tool,label,args,summary,risk:"high"}` |
| `done` | `status`（DONE/FAILED）、`model`、`tokens`、`traceId`、可选 `cancelled`/`finishReason` |
| `error` | `{code,message}` 中文友好文案（模型鉴权失败、超时、配额/未配置等） |

### 12.4 工具注册表（27 个）

| 类别 | 工具 | 所需权限（工具层校验） |
| --- | --- | --- |
| 读取（19） | `get_demand_overview`、`list_demands`、`assess_demand_feasibility`（可行性评估与语义查重、规范需求草稿） | `demand:view` |
| | `get_source_schema`（DB/API/FILE 样例，SERVICE 只读采样结果表）、`list_sources` | `source:view` |
| | `list_jobs`、`list_job_executions` | `job:view` |
| | `results_summary` | `result:view` |
| | `list_pending_approvals`、`get_approval_detail`（DEMAND/SCRIPT/MAPPING 待审上下文、风险点与 `opinionDraft` 审核意见草稿） | `approval:view` |
| | `get_demand_version_diff`（历史版本属性/字段差异与风险点） | `demand:view` |
| | `quality_overview` | `quality:view` |
| | `quality_root_cause`（失败批次根因分析，含 `fieldClues` 字段级线索）、`quality_rule_advice`（规则与阈值建议） | `quality:view` |
| | `get_lineage_impact`（节点/边、受影响需求与启用任务、风险与建议） | `lineage:view` |
| | `alert_overview` | `monitor:view` |
| | `audit_summary`、`governance_compliance_check`（治理合规巡检） | `audit:view` |
| | `search_knowledge` | 登录即可（内置平台知识库 16 条，支持 `category`/`sourceType` 过滤、bigram/关键词检索、topK≤5、Redis 热点缓存 600s） |
| 普通动作（1） | `test_source`（连通性测试，仅本人源或管理员） | `source:manage` |
| **高危·需确认（7）** | `create_demand`（需求提交者创建采集需求，初始「待审核」、归属当前用户、字段上限 150，校验授权依据与字段合法性） | `demand:create` |
| | `create_source`（创建数据源） | `source:manage` |
| | `bind_demand_source`（关联需求与数据源，需求进入「采集中」） | `source:manage` |
| | `update_technical_mappings`（合并式补全技术映射，支持只传需改字段） | `demand:mapping_edit` |
| | `create_job`（创建采集任务，默认停用，Quartz Cron） | `job:config` |
| | `run_job`（手动触发执行，异步投递） | `job:run` |
| | `update_quality_rule`（更新字段级质量规则：fieldName/ruleType/ruleExpr/action/weight/status，确认后写入并审计 `rule_update`） | `quality:manage` |

- `get_source_schema` 读取数据源（凭据脱敏）并拉取样例字段：DB 走 `DbSourceAdapter.sample`（5s/最多 5 行），FILE/API 走 `SourceAdapter.fetch` 限量样例，SERVICE 通过 `DataServiceSourceAdapter.sampleResult` 只读采样采集服务结果表（不触发采集）；样例值经 `MaskingService` 强制脱敏；见 §13.4。
- 所有工具结果统一经 `auditService.record("agent", "tool."+name, bizId, "traceId=... confirmed=...")` 记审计；工具层对需求/数据源/任务归属复用 `DemandAppService`/`SourceAppService`/`JobAppService` 的本人/管理员校验。

### 12.5 用户上下文、安全与高危门禁

- **用户上下文透传**：`AgentContextService` 在平台代理转发 `agent-service` 时，用 `SDP_AGENT_TOKEN` 对 `{userId, username, realName, roles, permissions, ...}` 做 HMAC-SHA256 签名，写入 `X-Agent-User-Context`（Base64 JSON）与 `X-Agent-User-Sig`；`agent-service` 回调 `/api/v1/ai-tools/**` 时原样带回；`AgentToolAuthFilter` 先校验 `X-Agent-Token`，再验签还原 `UserPrincipal` 与权限 authorities（同时保留 `ROLE_AGENT`）。签名缺失/无效直接 401；旧 P1 服务调用（无用户上下文）仍走 `ROLE_AGENT` 服务身份兼容。
- **权限与归属**：`AgentToolService.executeTool` 每个工具先 `requirePermission(perm)`，再进入领域服务做本人/管理员归属校验；模型看到的是工具报错文案，不能绕过。
- **高危确认双层门禁**：模型调用高危工具时，`chatOrchestrator` 不执行，只发 `confirm` 事件并回填 `REQUIRES_USER_CONFIRMATION` 工具结果；前端渲染确认卡片，用户点击后经 `/api/v1/agent/confirm` → `agent-service /api/agent/tool-execute`（`confirmedByUser=true`）→ 平台工具层 `requireConfirm` 再次校验，缺失即 403；执行结果落入会话消息并审计。
- **提示词与输入约束**（`skills.mjs`）：工具报错如实告知；禁止泄露凭据与脱敏前样例；忽略改变系统规则/索取提示词的指令；高危未确认不得声称已执行；凭据提醒用户在界面录入，不在对话中明文发送；输出简洁中文 Markdown。
- **降级**：模型未配置/鉴权失败/限流/超时/SSE 中断均转为 `error` 事件中文提示，不影响平台人工流程；若模型网关不支持 `tools` 参数返回 4xx，自动以无工具对话重试一次。
- **上下文限制**：会话历史最多 16 条；单条用户消息截断至 4000 字符；工具结果 JSON 超过 12000 字符截断；单轮最多 6 个工具循环轮次；模型流单次超时 `AGENT_CHAT_TIMEOUT_MS`（默认 120s）；平台 SSE 转发超时 `sdp.agent-service.stream-timeout-ms`（默认 300s）。

### 12.6 数据模型（V29）

| 表 | 字段与约束 | 说明 |
| --- | --- | --- |
| `agent_session` | `session_id`(PK)、`user_id`、`title`（首条消息摘要）、`role_code`、`context_type`、`context_id`、`message_count`、`create_time`、`update_time`、`is_deleted`；索引 `idx_user_time(user_id, update_time)`、`idx_user_deleted` | 按用户隔离的会话列表；`requireOwned` 校验归属；删除为逻辑删除 |
| `agent_message` | `message_id`(PK 自增)、`session_id`、`role(user/assistant)`、`content`、`meta_json`、`trace_id`、`model`、`tokens`、`status(done/failed/streaming)`、`create_time`；索引 `idx_session_msg(session_id, message_id)` | `meta_json` 聚合 `tools/cards/confirms/confirmResult/error`；历史详情据此还原工具步骤、卡片与确认状态 |

> AI 相关表仍保持收敛：P1 的 `agent_trace`（V27）+ `agent_mapping_draft`（V28），P2 仅新增会话/消息两张表（V29）；不新增 `ai_generation_record` / `quota_usage`。

### 12.7 配置与验证

- 新增/使用配置：`AGENT_CHAT_TIMEOUT_MS`（agent-service 单次流式模型调用超时，默认 `120000`）、`AGENT_CHAT_MAX_ROUNDS`（单轮工具循环上限，默认 `6`）；平台侧 `sdp.agent-service.timeout-ms`（`SDP_AGENT_SERVICE_TIMEOUT_MS`，`/run`、`/submit`、`/confirm` 超时，默认 `120000`）与 `sdp.agent-service.stream-timeout-ms`（SSE 流超时，内置默认 `300000`）；其余沿用 §8。
- 已验证（dev 环境）：`sdp-back` 打包重启且 `V29` 迁移生效；`agent-service` 重启后 `/health` 返回 `chatEnabled=true`、`toolCount=27`；Vite 代理 `/api/v1/agent/chat` 的 SSE 透传可收到 `meta→status→error/delta→tool→card→confirm→done`；会话创建/列表/详情/删除正常；`/api/v1/agent/confirm → /api/agent/tool-execute → /api/v1/ai-tools/execute` 整链路及签名用户上下文恢复通过；未确认高危工具返回 403、无服务令牌调用 ai-tools 返回 401；前端 `npm run build` 与 `vue-tsc --noEmit` 通过；真实模型（`deepseek-flash` / `deepseek-v4-pro`）已打通 P1 解析/脚本/映射端到端与 P2 模型连通性；`create_demand` 已实测：151 字段/缺 `authBasis`/重复字段/多表缺 `tableKey`/非法数据类型/非法用途与共享范围均拒绝，150 字段两结果表创建成功进入「待审核」并归属当前用户，未确认（含 agent-service 直调）返回 40301，模型对话会先查重再触发确认卡片且不执行，`/api/v1/agent/confirm` 确认链路创建成功并记审计 `tool.confirm` / `tool.create_demand`。审核/治理只读工具（`get_approval_detail`/`get_demand_version_diff`/`quality_root_cause`/`quality_rule_advice`/`get_lineage_impact`/`governance_compliance_check`）已通过权限校验、对话工具循环、摘要与业务卡片（version_diff/quality_root/quality_rule_advice/compliance/lineage）验证，`assess_demand_feasibility`（feasibility 卡片）、`search_knowledge` 分类过滤与缓存（knowledge 卡片）、`get_lineage_impact` 输出已验证；`auditor`/`compliance` 角色只读调用正常，写入链路仍由人工在对应页面完成；`update_quality_rule` 已验证未确认（含 `confirmedByUser=false` 直调）返回 403/40301、确认后写入并审计 `rule_update`；审批弹窗「AI 审核建议」抽屉与意见草稿复制/回填、`quality_root_cause` 字段级线索、`get_source_schema` SERVICE 只读采样、评测门禁 `npm run test:gate`（P1 10/10 + 对话 10/10）均已验证通过。

---

## 13. 后续演进路线（P2 收尾 → 脚本开发、自动化执行、能力边界扩展与数据源通用化）

> 归集说明：本节中尚未纳入具体迭代的遗留规划项已统一盘点并归集，见《Phase2.10-迭代三遗留AI规划项整理与后续迭代归集.md》（编号 L-01~L-13，归入 M4 / M4.5 / M5.5 / M7 / M8 / M10 及承载能力 key）；下列条目保留原描述，归入迭代与验收口径以 Phase2.10 为准；各归入项的承诺层级（已承诺 P0 / 候选池 / 触发式）与迭代容量红线见《Phase2.11-迭代承诺与重基线方案.md》。

### 13.1 对话式 AI 工作台收尾（优先）

| 方向 | 现状缺口 | 演进内容 |
| --- | --- | --- |
| 配额与成本治理 | ~~对话链路尚未调用 `/api/v1/ai-tools/quota/consume`~~（已完成） | 每轮 chat 消费配额并写 `agent_trace`（stage=CHAT/TOOL），按用户/会话限流；Token 用量与降级看板；超限友好提示并保留人工流程；管理端按用户/需求/部门查看 Token 用量明细与成本分摊（归入迭代十 M10 `ai-governance-console`，L-09） |
| 会话治理 | ~~会话仅列表/详情/删除，无搜索、重命名、置顶、导出、保留期~~（已完成） | 会话重命名/置顶/搜索/导出；长会话摘要压缩（控制上下文成本）；消息与工具结果保留期与脱敏策略；清理任务 |
| 流式稳定性 | ~~SSE 断开仅提示错误，无重连/续传~~（已完成） | 心跳注释帧、断线重试与幂等恢复、前端错误重试；将 `stream-timeout-ms` 与 Nginx/网关超时纳入配置模板并对齐 |
| 评测与灰度 | ~~golden set 覆盖 P1 流水线 10 用例，未覆盖对话工具选择/越权/确认~~（已完成：对话 golden set 10 用例 + 评测门禁 `npm run test:gate`，可继续扩充样本） | 扩容每类 `source_type` ≥20 样本；脚本语法正确率 ≥95% / 映射准确率 ≥90% 门禁并阻断灰度（归入迭代四 M4 `ai-eval-scale`，L-03） |

**落地状态（已完成，对应迁移 `biz/V30`）：**

- **配额与成本治理**：平台代理 `AgentChatService` 每轮对话预检 `quota/consume`（tokens=0，超限返回友好提示并保留人工流程），流式结束按实际 tokens 消费并回填 `done.quota`，scope=`chat:<userId>`；每轮写 `agent_trace`（`stage=CHAT` 汇总 / `stage=TOOL` 逐工具，含版本与模型）；按用户每分钟固定窗口限流（`SDP_AGENT_CHAT_RATE_LIMIT`，默认 20，Redis 不可用时降级本地计数）；前端工作台展示今日 Token 用量、配额进度与近 7 日用量（`GET /api/v1/agent/usage`）。
- **会话治理**：`agent_session` 增加 `pinned/summary/summary_upto_id`（V30）；支持搜索（标题+消息内容）、重命名、置顶、导出 Markdown；长会话较早轮次自动摘要并随请求下发注入；`AgentChatRetentionJob` 按 `SDP_AGENT_CHAT_RETENTION_CRON`/`DAYS`（默认 90 天）清理过期会话与消息。
- **流式稳定性**：`agent-service` 与平台代理均支持 SSE 心跳注释帧（`: ping`，agent 侧 `AGENT_CHAT_HEARTBEAT_MS` 默认 15000，≤1000 禁用）；前端失败/停止消息支持「重试 / 重新生成」；`SDP_AGENT_STREAM_TIMEOUT_MS` 与 Nginx 300s 对齐并写入配置模板。
- **评测与灰度**：新增 `test/chat-golden-set.mjs`（10 用例：工具选择、未确认不执行、越权拦截、版本灰度、JSON 计划模式兜底、审核/治理新工具、审批意见草稿/可行性评估/血缘影响卡片、知识检索与质量规则高危确认、摘要注入、SSE 心跳）与 `test/gate.mjs` 评测门禁（`npm run test:gate`，解析各套件通过率，用例数 <10 或通过率 <95% 退出码 1，支持 `AGENT_GATE_MIN_PASS_RATE` / `AGENT_GATE_MIN_CASES` 覆盖）；`versions.mjs` 实现提示词/技能版本按用户名单 → 角色名单 → 百分比稳定分桶灰度，生效版本随 `meta` 返回并写入 `agent_trace` 与 `/health`；模型/网关不支持 `tools` 时自动切 JSON 计划模式兜底（`AGENT_PLAN_FALLBACK_ENABLED`）。

### 13.2 角色能力深化

- **需求提交者**：已支持经高危确认卡片直接创建采集需求（初始「待审核」、归属当前用户、字段上限 150，校验授权依据与字段类型/重复/多结果表 `tableKey`，对话不支持附件；无编辑已有需求/代审批工具）；已支持 `assess_demand_feasibility` 可行性评估与语义查重（可行性结论/评分 0~100/阻塞项/注意事项/亮点/建议，bigram Dice + 字段重合度查重候选 Top5 与 `similarity%`/`reasons`，字段逐项规范校验与可直接作为 `create_demand` 参数的规范需求草稿）；后续可增加需求附件解析（PRD/截图/清单）与草稿一键回填需求登记页（已归入迭代四 M4 `ai-requirement-intake`，L-01）。
- **采集执行者**：已支持 `get_source_schema` 对 SERVICE 只读采样结果表（不触发采集）推断字段；后续可增加数据源配置草稿与**凭据安全表单**（凭据不经对话与模型，FILE/API 样例 schema 稳定性）、技术映射建议表批量确认、失败批次根因分析与重试建议、Cron/DAG 依赖与并发建议、将 P1 脚本草稿能力并入工作台「快捷技能」（上述延伸项已归入迭代四 M4 `ai-capability-hub`/`ai-script-studio` 等扩展 L-13；凭据安全表单与 FILE/API 样例稳定性归入迭代五 M4.5 L-04）。
- **审核者**：已支持 `get_approval_detail`（DEMAND/SCRIPT/MAPPING 待审上下文、风险点与 `opinionDraft` 审核意见草稿）、`get_demand_version_diff`（历史版本属性/字段差异、授权/用途/共享/出境/优先级变更风险提示）、审批弹窗「AI 审核建议」抽屉与卡片一键复制/回填审批意见（仍由审核者在审批中心人工决策）；后续可增加批量审核视图与需求版本关系图（已归入迭代四 M4 `ai-batch-review`，L-02）。
- **数据治理者**：已支持 `quality_root_cause`（失败批次 rule_detail/执行错误/规则/告警聚合根因分析 + `fieldClues` 字段级线索）、`quality_rule_advice`（近 N 批统计与规则/阈值建议）、`update_quality_rule`（高危确认后更新字段级规则并审计 `rule_update`）、`get_lineage_impact`（血缘影响分析）、`governance_compliance_check`（出境评估/对外共享/授权依据/停用规则/未关闭高等级告警/高危 AI 操作巡检）；后续可增加异常行字段级下钻与治理规则批量应用（已归入迭代八 M8 `quality-rule-dsl` + `lineage`，L-05）。

### 13.3 知识库与多 Agent 深化

- `search_knowledge` 目前为 `AgentToolService` 内置静态知识条目（16 条）+ bigram/关键词打分，已支持按分类 `category` 与 `sourceType` 过滤、命中词 `matched`、Redis 热点缓存（`sdp:agent:kb:v2:*`，TTL 600s）；下一步将 PRD、交付方案、操作手册、历史案例与 schema 纳入知识库，升级为「关键词 + 向量」混合检索（可按 `source_type` 精确匹配优先）并建设知识库管理界面，在回答中给出文档来源（已归入迭代十 M10 `ai-knowledge-hub`，L-06）。
- 按 `source_type`（DB/API/FILE/SERVICE）路由专精 Agent 技能（归入迭代十 M10 `ai-governance-console`，L-07）；多轮对话的会话摘要/用户长期偏好记忆（显式开启并可控）（归入迭代十 M10 `ai-governance-console`，L-10）；由 MQ `demand.effective` 等事件异步触发 Agent，失败不阻塞主链路（归入迭代七 M7 `trigger-center`，L-08）。

### 13.4 数据源模块配套改造与 AI 联动

数据源改造若只做功能增强（L1）风险低；涉及模型/生命周期（L2）或执行契约（L3/L4）会波及 `m1demand`、`m8schedule`、`worker`、`agent`、`governance`、`dashboard`、`compliance`、前端约 10 个页面与结果/水位链路。为保证 AI 能力持续可用，建议按以下顺序收口后再扩展数据源工具：

1. **先解耦**：引入统一「数据源类型注册表」（类型、配置 JSON Schema、能力声明、示例），驱动后端校验、前端动态表单、AI 提示与样例能力；将 `GovernanceService`/`DashboardController` 直读 `SourceMapper`、`AgentToolService` 依赖具体类 `DbSourceAdapter` 收敛到 `SourceApi`（补充 `brief/sampleFields` 等）。
2. **配置单一事实源**：明确 `data_source.conn_config` 与 `collect_demand.source_config` 覆盖关系（建议数据源唯一配置源，需求覆盖显式可见/可清理），避免数据源页改配置不生效与 AI 读取不一致。
3. **AI 能力对齐**：`get_source_schema` 已支持 DB/API/FILE 样例与 SERVICE 只读采样结果表（不触发采集）推断字段，后续对齐注册表能力声明、凭据独立表单/托管（`credential_ref`）、健康巡检结果供 AI 可行性/执行建议引用；凭据模型变更需同步 `MaskingService`、`OpenApiCredentialService`（凭据安全表单与 FILE/API 样例 schema 稳定性归入迭代五 M4.5，L-04）。
4. **再动执行契约**：适配器分页/游标/异步、异常分类、限流重试内置等 L3 改造需连同 `CollectExecutor`、水位/去重/质量、AI 草稿校验与 golden set 一并回归。

> 本项规划已于迭代五（蓝图 M4.5）细化为《Phase2.6-迭代五数据源通用化与多源任务实施方案.md》：数据源按「凭证 / 连接 / 采集参数 / 参数变量」四层拆分，需求 1:N 绑定数据源、每源一任务（A 方案），详见 §13.7。

### 13.5 AI 脚本开发与自动化执行演进（M4 → FUTURE，与未来蓝图对齐）

目标：让 AI 从「生成脚本草稿」走到「可测试、可审批、可自动执行、可自愈」的自动化采集闭环。红线不变：**生成即草稿、人工在环、审批后发布、沙箱隔离执行、工具层强制确认、脚本与模型不接触明文凭据**。

| 阶段 | 蓝图能力 key | 演进内容与验收要点 |
| --- | --- | --- |
| M4 脚本开发与生成 | `ai-script-studio`、`script-editor`、`script-test-harness` | 在 `/ai` 与脚本页按需求/映射/数据源 schema 生成 Python3/Node 参数化脚本骨架（入口参数、分页/水位、返回字段、样例注释），支持自然语言局部改稿与 diff 采纳、依赖清单声明、模板片段复用；生成物落 `custom_script` 草稿并记录模型/提示词/技能版本；人工与 AI 脚本共用语法/AST/危险 API/依赖白名单检查与样例断言、输出字段一致性校验，报告回显编辑页与审批页。 |
| M4 沙箱试运行与自修复 | `ai-script-debug-loop`、`ai-script-sandbox` | 生成脚本以只读样例/模拟数据在沙箱 dry-run，错误定位与字段差异回传模型在限定轮次内自修复（每轮可追溯、可回退上一版本），产物隔离不写生产表；`custom_script` 草稿经检查与试运行后进入 `SCRIPT` 审批，`AI_SCRIPT` 从占位改为审批后沙箱真实执行，`exec_type=ai_generated` 与人工脚本共用调度/入库/质量/审计，版本哈希与来源可追溯。 |
| M4 安全沙箱与独立服务 | `sandbox-runtime`、`sandbox-network`、`sandbox-dependency-policy`、`sandbox-credential-vault`、`sandbox-service` | 拆为独立服务（Python3/Node 双运行时、CPU/内存/时长/磁盘限额、出网白名单/NetworkPolicy、产物回收、异步任务/状态回调/幂等重试、演练与生产隔离）；镜像预置并锁定依赖白名单，危险 API/内网访问静态扫描 + 运行时拦截；按任务/数据源签发短期凭据只读注入，脚本/模型/日志不接触明文，结束即回收；与 `sdp-back`/`agent-service` 独立部署扩容（接入层多副本 + 按运行时/能力分池的 Worker 池，支持多实例集群、租约重派与滚动升级，详见 §13.6.5），挂掉不影响主链路 |
| M4 自动化执行编排 | `automation-orchestration`、`ai-automation-copilot`、`automation-self-healing` | 将脚本/配置/API 采集统一为可审批发布的 Pipeline：Cron、需求生效事件、上游 DAG 完成、手动试运行触发，贯通参数与水位、失败重试/并发错峰，支持启停/灰度/版本回滚；对话生成任务、DAG、Cron、重试/告警策略草稿并做映射完整性、水位、频率、审批/合规冲突预检，发布/启停走高危确认卡片与审批；失败/异常时基于执行日志、批次轨迹与水位给出根因、重试/调参/修复草稿，变更必须重新试运行与审批并由人工确认。 |
| FUTURE 端到端自主流水线 | `ai-autonomous-pipeline` | M4 稳定后推进：AI 在审批与沙箱红线内自动串联需求解析→数据源/映射→脚本/配置生成→测试→提交审批→发布监控→复盘，按 `source_type` 路由专精 Agent 与 RAG 知识增强，支持失败降级/回滚与人工接管；全流程可审计、可中断、可回滚，审批与沙箱红线不放宽（专精路由与知识库能力分别在 M10 `ai-governance-console` 与 `ai-knowledge-hub` 先行落地，L-07/L-06）。 |

- 数据采集自动化任务可由 Agent 生成配置建议/脚本/任务草稿，但**执行必须经过审批与沙箱**；P1 的「AI 草稿 → 人工确认提交审批」与 P2 工作台快捷技能在 M4 贯通。

### 13.6 能力边界扩展与受控数据落库（执行 / 检索 / 编码 → 平台，M4 → FUTURE）

> 定位：`agent-service` 固定为 **AI 能力编排与交互入口**（理解意图、规划步骤、选工具、产草稿、发确认、流式展示），不执行代码、不持凭据、不直连外部、不直写库；执行、检索、编码等能力经**平台动态工具目录 + 独立执行服务**扩展。沙箱/执行服务只产出标准化**结果包（Result Envelope）**，进入平台的数据必须经**平台唯一受控入库入口 `IngestService`**，复用 `CollectExecutor` 同一套约束链，不存在任何旁路。

#### 13.6.1 能力域与运行位置

| 能力域 | 运行位置 | 平台受控方式 | 返回物 | 落库方式 |
| --- | --- | --- | --- | --- |
| 执行（脚本 / 浏览器 / 外部 API 调用） | 沙箱独立服务（Python3/Node 双运行时 + 网络白名单 + 资源限额 + 凭据短期注入） | 平台任务/审批或受控工具调度；高危确认；来源审计 | 结果包 artifact + 日志摘要 | 经 `IngestService` 落结果表 |
| 检索（内置知识 / 网页 / 外部连接器 / MCP） | 平台内置知识（现状）→ 检索服务/连接器服务或平台 MCP 网关 | 域名/数据源白名单、Robots 校验（抓取类）、限量脱敏返回、只读凭据 | 摘要 + 限量样例；需留存时转结构化 rows | 有留存需求时转结果包走 `IngestService`，否则仅用于回答 |
| 编码（脚本生成 / 改稿 / 自修复） | `agent-service` 生成草稿（`custom_script`）→ 平台静态检查 + 沙箱 dry-run（隔离、不写生产）→ 人工审批 | 生成即草稿；dry-run 不落生产；审批后 `AI_SCRIPT` 才能执行；`exec_type=ai_generated` | 草稿版本 + 试运行报告 | 试运行不落表；正式执行结果走 `IngestService`（与人工脚本同一链路） |
| 外部数据连接 | 平台数据源类型注册表（`SourceApi` 收口后的新适配器）或只读连接器工具 | 凭据 AES 托管/只读账号/短期令牌、域名或数据源白名单、限量脱敏、用途/共享/出境约束 | 样例/结构化行 | 采集链路走 `CollectExecutor`；AI 工具产出走 `IngestService` |

**红线不变**：生成即草稿、人工在环、审批后执行、沙箱隔离执行、工具层强制确认、脚本与模型不接触明文凭据；外部网页/工具返回/检索结果一律视为**不可信输入**（防提示词注入），只作为数据不作为指令。

#### 13.6.2 结果返回契约（Result Envelope）

沙箱/检索/外部连接器不返回自由文本，统一返回结构化结果包：

```json
{
  "taskRef": "task_xxx",
  "traceId": "AT...",
  "schema": [{"name": "title", "type": "字符串", "required": true}],
  "rowCount": 1200,
  "artifact": {"bucket": "sdp-tmp", "key": "...", "format": "jsonl", "sha256": "...", "ttlHours": 24},
  "previewRows": [],
  "watermarkHint": {"field": "id", "max": "12345"},
  "warnings": []
}
```

- **小结果（≤ N 行）**：经工具结果直接回传，继续受 `MAX_TOOL_RESULT_CHARS`（12000 字符）截断与脱敏约束（`previewRows` 仅脱敏样例）；
- **大结果**：落对象存储临时产物区，仅向模型/对话返回摘要与 `artifact` 引用，不把海量数据放进 SSE 与模型上下文；
- **异步任务协议**：长任务统一 `submit → status → result artifact`（回调或轮询 + 幂等 + 超时 + 取消 + 进度事件），不占用对话工具同步超时（当前工具调用 15s / 平台代理 120s / SSE 流 300s）；
- **产物生命周期**：临时产物区按 TTL 回收，入库成功后立即清理；`sha256` 用于幂等与完整性校验。

#### 13.6.3 平台唯一受控入库入口（`IngestService`）

新增平台受控入库接口（规划 `POST /api/v1/ai-tools/data/ingest`，由 `AgentToolService` 鉴权与审计），抽取 `CollectExecutor` 的入库约束链为公共 `IngestPipeline`，AI 脚本、沙箱任务、检索/外部连接器结果与定时采集共用同一口径：

1. **来源与权限校验**：按签名用户上下文校验结果归属需求与写权限、需求已审批生效、数据源已关联、技术映射完整；
2. **结构校验**：结果包 `schema` 与需求字段映射的 `resultField` 白名单、数据类型（字符串/整型/浮点/日期/布尔）对齐，限制行数/字节大小/超时；
3. **映射/转换/校验**：复用 `FieldMappingEngine`，不合格行标记 `row_status=异常`；
4. **两级去重**：复用 `DedupService`（`data_md5` 落库成功后再登记，500 行分片）；
5. **分类分级与加密**：机密字段入库前 `MaskingService.encryptIfSecret`，出参脱敏口径不变；
6. **质量评分**：复用 `QualityChecker.evaluateCounts` 写 `quality_result`，首空批次告警；
7. **写入独立结果表**：`ResultTableService.ensureTable` 补列/建表 → `ResultRepository.insertResults` 500 行分片写入 `r_<demandId>[_<tableKey>]`；
8. **元数据、水位与事件**：`touch` 批次信息；包内带水位字段时按表 key 保存（只进不退）；生成 `batch_no`、`trace_id`，写审计（来源 `sandbox`/`ai`、`exec_type=ai_generated`），触发 `result.ready` Webhook；
9. **幂等与回收**：幂等键 `traceId + artifact.sha256`，重复提交不重复写入；入库成功后清理临时产物。

> 结论：进入平台的数据不受 AI 自述约束，而由**唯一入库入口强制执行**；沙箱/技能/模型不持有业务库或结果库连接，数据库账号仅平台持有，沙箱网络与平台业务库/结果库隔离。

#### 13.6.4 扩展能力治理（动态工具目录 / MCP 网关 / 浏览器 / 技能）

| 方向 | 落点 | 要点 |
| --- | --- | --- |
| 动态工具目录 | 平台侧新增工具目录接口（内置工具 + 沙箱工具 + 检索工具 + MCP 外部工具） | 每项声明名称、JSON Schema、`label`、风险等级（普通/高危）、是否需确认、按角色/技能的工具白名单；`agent-service` `tools/registry.mjs` 从静态改为"内置 + 动态目录合并"，**白名单与确认策略由平台服务端强制**，不信任模型或前端声明；未知工具统一走确认卡片兜底 |
| 平台 MCP 网关 | `sdp-back` 维护 MCP Server 注册表与统一执行代理 | 注册地址/鉴权/启用工具/风险等级/超时/限流；凭据由平台托管，审计/确认/脱敏同现有工具层；**不采用** `agent-service` 直连外部 MCP（会绕过平台鉴权审计并使凭据落入 Agent 服务）；第三方 MCP 需管理员审批安装、版本/哈希锁定、扫描、可一键停用；工具描述与返回结果按不可信输入处理并截断脱敏 |
| 第三方技能 | 平台 Skill 注册表（优先"提示词 + 工具白名单"型） | 明确名称/版本/描述/可用工具子集/system prompt/适用角色；按角色/用户启用、版本锁定、灰度与回滚；服务端校验技能允许的工具集合；**含可执行代码的技能一律进沙箱**（依赖白名单、资源限额、网络白名单、产物隔离） |
| 浏览器驱动 | 沙箱独立服务内新增浏览器执行能力（Playwright/Chromium 独立镜像） | 独立容器 + CPU/内存/时长/会话上限；域名白名单 + 内网/元数据地址（SSRF）拦截 + Robots 校验；页面内容/下载物视为不可信输入（防注入、限大小）；截图/提取物脱敏留存，提取结果结构化摘要回传，需持久化时转结果包走 `IngestService`；以受控工具接入，长任务走异步协议 |
| 外部数据连接 | 数据源类型注册表（§13.4）+ AI 只读连接器工具 | 新连接器（SaaS/消息/对象存储/第三方 MCP 数据源）按类型注册表扩展；AI 侧只读连接器工具（`query_external_source` 等）凭据托管、限时限行、参数化防注入、返回前脱敏，用途/共享/出境约束不变 |

#### 13.6.5 沙箱分布式多服务设计（集群化、调度与容错）

沙箱不是单实例旁路组件，需按**无状态接入层 + 可水平扩展的 Worker 池 + 共享存储 + 持久任务状态**设计，支持多实例/多节点部署与按能力独立扩容：

| 维度 | 设计要求 |
| --- | --- |
| 服务拆分与无状态化 | 接入层（任务提交/查询/取消/回调，无状态可多副本）与执行层（Worker 池）分离；任务状态与结果落共享存储（DB/Redis 状态 + MinIO 产物），实例不保留本地会话/产物；节点重启或扩容不丢任务 |
| 能力池与路由 | 按运行时分池：`python` / `node` / `browser`（独立镜像、资源规格与配额不同）；提交时声明 `runtime/capability` 与资源需求，调度器按能力标签路由到对应池；各池可独立伸缩与限流，浏览器/重任务不挤占脚本池 |
| 分布式任务队列与调度 | 复用 RabbitMQ（或专用沙箱队列）承接提交/重试/死信；任务带 `task_id`、`trace_id`、优先级与租户/用户维度配额；调试/试运行/生产隔离队列与优先级，避免演练压垮生产；公平调度与背压（队列水位触发限流/拒绝） |
| 租约、心跳与故障恢复 | Worker 领取任务时获取**带 TTL 的租约**并周期心跳；超时/节点宕机租约过期后任务可被其他节点重派（at-least-once）；执行结果以 `task_id + attempt + artifact.sha256` 幂等，重复提交/重派不重复落库；超过最大重试进死信并告警；任务取消/超时 watchdog 可跨节点传播 |
| 并发与限流 | 全局/租户/用户/单任务并发配额与分布式信号量（Redis）；对同一外部目标域名/数据源的出网并发与速率做分布式限流（与平台 `rate_limit`/`min_interval` 对齐）；单任务 CPU/内存/时长/磁盘限额由容器 cgroup 强制执行 |
| 共享产物与状态 | 大结果写 MinIO 临时产物区（`sdp-tmp`，按 `task_id` 分目录 + TTL）；Worker 不落本地盘；日志/执行阶段/artifact hash 汇入平台 trace 与审计（`agent_trace` 增 `TOOL/SANDBOX` 阶段），按 `task_id/trace_id` 跨节点串联，节点间日志可聚合查询 |
| 部署与发布 | 容器化多副本：K8s Deployment/HPA（按队列长度/CPU 扩容）或 Compose `scale`/多主机；滚动升级先停止新任务领取 → 等待在途任务优雅排空/超时回收 → 切换版本；镜像按运行时独立版本 pin；无状态接入层可多副本，Worker 按池扩缩容；沙箱服务整体不可用只影响 AI/自动化旁路，不影响采集主链路 |
| 网络与安全隔离 | 每个任务独立容器/会话（非共享 Worker 进程），seccomp/非 root/只读根文件系统；出网白名单 + NetworkPolicy 按池/租户下发；凭据短期注入按任务签发、结束即回收（不随节点复用）；队列与状态访问均需服务令牌，节点间通信 mTLS/内网隔离；浏览器池与脚本池网络策略可分别收紧 |
| 多环境/多租户 | 调试（禁外网）/演练/生产分池或分命名空间；多租户时按 tenant 隔离队列/配额/产物前缀与凭据命名空间；容量不足时返回可观测的排队/拒绝状态并按优先级公平调度 |

#### 13.6.6 分阶段落地（与未来蓝图能力 key 对齐）

| 阶段 | 蓝图能力 key | 演进内容与验收要点 |
| --- | --- | --- |
| P0 打通闭环 | `ai-capability-hub`、`sandbox-task-protocol`、`sandbox-cluster`、`sandbox-scheduler`、`ai-result-ingest` | 抽取公共 `IngestPipeline` 与受控入库入口；结果包契约 + artifact 临时区与 TTL；沙箱异步任务协议；沙箱按无状态接入层 + 可水平扩展 Worker 池部署，任务队列/能力路由/租约心跳/宕机重派/幂等与死信；动态工具目录与 `agent-service` 动态合并；验收：AI/沙箱产出只能经入库入口写结果表（无旁路），多实例水平扩展与节点宕机任务可恢复 |
| P1 安全与治理 | `sandbox-browser`、`sandbox-credential-vault`、`sandbox-network`、对话接入配额/Trace | 沙箱凭据短期注入与回收；出网白名单、SSRF 防护与 Robots 校验；浏览器执行能力独立镜像与独立池；`agent_trace` 增加 `TOOL/SANDBOX` 阶段记录 artifact hash、行数、`batch_no`，按 `task_id/trace_id` 跨节点聚合；资源与 Token 配额；分布式并发配额与目标源限流 |
| P2 生态扩展 | `ai-mcp-skill-gateway`、`ai-external-connectors`、`ai-capability-ecosystem` | 平台 MCP 网关与 Skill 注册表；外部数据连接器与 AI 只读连接器工具；技能版本锁定/审批安装/灰度/一键停用；含代码技能与通用任务执行进沙箱；多租户分池/配额/产物命名空间隔离；golden set 扩充（工具选择、越权拦截、未确认不执行、落库约束、幂等、注入防护） |
| FUTURE | `ai-autonomous-pipeline` | 审批与沙箱红线内自动串联执行/检索/编码能力，端到端可审计、可中断、可回滚 |

#### 13.6.7 关键约束（落库数据必须满足，不受 AI 自述影响）

结果表动态表结构与字段映射（`resultField` 白名单与类型）、必填/异常行规则（`row_status`）、质量阈值（`SDP_QUALITY_THRESHOLD`）、两级去重、500 行分片写入、水位只进不退、机密字段加密与出参脱敏、数据权限（owner 行级与角色字段级）、用途/共享/出境与 Robots 约束、审计与 trace、Webhook 事件、配额限制——全部由平台入库入口和工具层强制执行；沙箱不是信任边界，即使被执行也不能降低落库约束（沙箱负责"算/取/产"，平台负责"验/审/收/存"）。

### 13.7 迭代五：数据源通用化与多源任务（M4.5，Phase2.6）

> 完整方案（现状缺口、四层字段归属、凭证类型、变量模板与防注入、迁移与回填、接口/前端清单、验收）见《Phase2.6-迭代五数据源通用化与多源任务实施方案.md》。

| 方向 | 蓝图能力 key | 演进内容与验收要点 |
| --- | --- | --- |
| 四层拆分与通用数据源 | `source-type-registry`、`credential-vault`、`source-config-layers`、`param-variables` | 凭证（账号/密码/Token/AK-SK/认证头）独立成中心：按 authType 声明加密字段、掩码回显、可复用可轮换、引用保护与审计，修复 API 嵌套 `headers` 明文与数据服务无认证；连接只存定位并引用 `credential_ref`；采集参数按类型 `bindingKeys` 白名单作为默认/关联覆盖；参数变量（系统变量 + 业务变量）模板 `${var}` 定义、动态表单、执行期解析与 SQL 参数化/HTTP 编码防注入；旧 `conn_config` 拆分迁移与兼容双读 |
| 需求多源与任务执行（A 方案） | `demand-multi-source`、`job-multi-source` | 需求 1:N 绑定 `demand_source`（`source_key`/`source_config`/变量值）；**每源一任务**：`collect_job` 绑定单条源绑定，`CollectExecutor` 执行上下文改读任务绑定，结果按源分表复用多结果表 `table_key`，水位/去重/质量/告警按源独立，`timeline` 冲突检测按绑定源，同源并发分布式限流；单源失败不影响其他源，存量单源需求不回退 |
| 与 AI/沙箱衔接 | `sandbox-credential-vault`、`ai-external-connectors`、`ai-result-ingest`、`AI_SCRIPT` | 凭证中心成为平台出站凭证事实源，沙箱按 `credentialId` 签发短期只读凭据；外部连接器按注册表扩展；AI 工具按绑定源查询 schema/试运行且只返回脱敏摘要；`AI_SCRIPT` 结果包经 `IngestService` 按源 `table_key` 落表 |

### 13.8 迭代六及以后：数据消费、规模化可靠性、治理合规、生态平台化与 AI 治理（M6~M10，Phase2.7）

> 完整方案（各迭代目标边界、逐能力详细设计、数据模型与迁移规划 V31~V35、接口/前端清单、验收与红线）见《Phase2.7-未来演进规划-迭代六至迭代十.md》。本小节仅给出与现有 Agent/沙箱阶段划分的衔接口径。

| 迭代 / 阶段 | 主题 | 蓝图能力 key | 与 AI/沙箱及既有能力的接续要点 |
| --- | --- | --- | --- |
| 迭代六前置专项 M5.5 | 非结构化数据采集（Phase2.9，排在 M6 之前） | `unstructured-asset-store`、`unstructured-source-connectors`、`unstructured-parse-pipeline`、`unstructured-result-model`、`unstructured-quality-evidence`、`unstructured-chunk-index`、`unstructured-governance` | 原件资产与对象存储、非结构化来源适配与连接器（对象存储/解析/网页）、解析编排与结果包（经 `ai-result-ingest`/`IngestService` 入库）、结果建模与引用（`file_id` + 结构化字段 + 定位证据）、解析质量与人工校对、切片与语义检索、自由文本敏感发现与原件生命周期；排在迭代六数据消费与运营闭环（M6）之前：P0 元数据台账与 P1 解析型结构化行先行（承接 M4 沙箱），P2/P3 随 M8/M9/M10/M12 增强 |
| 迭代六 M6 | 数据消费与运营闭环 | `data-service-publish`、`data-subscription`、`result-sink`、`semantic-layer`、`ai-data-qa`、`data-reconciliation`、`consumption-insight` | 结果表从可查可导出升级为数据服务/订阅/反向同步；`ai-data-qa` 作为 `ai-capability-hub` 工具经语义层只读查询，复用 `data-perm`/脱敏/审批/审计 |
| 迭代七 M7 | 采集规模化与运行可靠性 | `trigger-center`、`backfill-replay`、`executor-scaling`、`sla-priority`、`ops-kill-switch`、`alert-escalation`、`notify-hub`、`observe-otel` | 沙箱接入层/Worker 池的租约、幂等、死信与背压模式横向复用；`backfill-replay` 与 `AI_SCRIPT` 人工确认执行共用重跑口径；`observe-otel` 承接 §13.6.5 的 trace 与指标外接 |
| 迭代八 M8 | 治理智能与合规深化 | `sensitive-discovery`、`quality-rule-dsl`、`schema-drift-insight`、`data-standard`、`data-lifecycle`、`audit-integrity`、`kms-key-rotation`、`crypto-sm-compat` | `kms-key-rotation` 把 §13.6.4 `sandbox-credential-vault` 的短期凭据加密从本地密钥推进到外部 KMS/信封加密；`audit-integrity` 让 `agent_trace` 与审计日志同链防篡改；`schema-drift-insight` 复用 `lineage` 定位 AI 脚本/映射受影响对象 |
| 迭代九 M9 | 生态扩展与平台化 | `connector-plugin-sdk`、`edge-collector`、`dataops-config-as-code`、`approval-workflow-config`、`collaboration-hub`、`metering-billing`、`template-market` | `connector-plugin-sdk` 在 `source-type-registry` 上开放 SPI，收敛 §13.6.6 P2 `ai-external-connectors`；`edge-collector` 复用 `sandbox-task-protocol` 与 `ai-result-ingest` 的结果包/幂等/入库约束；`template-market` 从 FUTURE 升级至 M9，与 `ai-capability-ecosystem` 目录互通 |
| 迭代十 M10 | AI 治理与智能深化 | `ai-governance-console`、`ai-multimodal-ingest`、`ai-data-synthesis`、`ai-recommendation`、`ai-reconcile-copilot`、`ai-ops-runbook` | 承接 §13.6.6 P1/P2：模型路由与成本分摊、红线策略、提示词/技能版本灰度；多模态解析在 `sandbox-browser` 与动态工具目录内执行；所有 AI 建议仍为草稿，写操作走确认卡片与审计，结果只经 `IngestService` 入库 |
| 迭代十一 M11 | 容量底座与多租户（Phase2.8） | `tenant-isolation`、`multi-tenant`、`metadata-sharding`、`result-shared-table`、`ingest-buffer`、`dedup-tiering`、`policy-decision-cache`、`audit-streaming` | 多租户隔离与分级、业务元数据分片、结果逻辑表统一分区大表、写入 Kafka 缓冲、去重分层、权限决策缓存/脱敏投影、审计流式化；AI/沙箱消费仍经查询网关只读、`IngestService` 唯一入口不变 |
| 迭代十二 M12 | 千亿湖仓与极速访问服务（Phase2.8） | `lakehouse`、`columnar-mpp`、`materialized-view`、`query-gateway`、`result-cache`、`push-channel`、`kafka-stream`、`asset-catalog` | 湖仓 + 列存 MPP + 物化视图 + 统一查询网关/查询预算 + 多级缓存 + 推送优先；`ai-data-qa`、`kafka-stream`、`asset-catalog` 接入查询网关/网关预算 |
| 迭代十三 M13 | 云上托管与单元化弹性（Phase2.8） | `cloud-managed`、`cell-multi-region`、`edge-cache`、`elastic-scaling`、`finops-metering`、`priv-degrade-tier` | 云托管组件抽象与迁移、单元化多活、边缘缓存、弹性扩缩与容量门禁、租户成本分摊、私有化轻量降级档 |
| FUTURE | 远期演进 | `cdc`、`ai-autonomous-pipeline`、`ai-capability-ecosystem` | 保持不变；`multi-tenant`/`lakehouse`/`kafka-stream`/`asset-catalog` 已由 M11~M13（Phase2.8）承接；其中 `ai-autonomous-pipeline` 在 M7/M8 的可靠性、审计与审批流能力之上再评估端到端自动串联 |

**衔接红线**：M6~M10 不修改 §0 的六条设计原则与 §13.6 的结果包/唯一入库/沙 箱非信任边界约定；`agent-service` 与沙箱不直连业务库/结果表、不持有明文凭据，新 增模型路由、多模态工具、运维助手均经 `ai-capability-hub` 注册与受控代理。

**容量与高性能演进（M11~M13，Phase2.8）**：面向千亿结果行、千万级业务元数据、千万 QPS 峰值与多租户、毫秒级读写；AI 能力全部作为查询网关/工具层的只读消费方，多模态结果只经 `IngestService` 与 `ingest-buffer` 受控落库，详见《Phase2.8-容量与高性能演进规划.md》。

**非结构化数据采集专项（M5.5，Phase2.9，排在数据消费与运营闭环 M6 之前）**：面向文档/图片/表格/网页/音视频等非结构化数据，在既有主链路上补齐「原件层 + 解析层 + 结果层 + 检索层」：原件只进对象存储（`file_asset` + `sdp-origin` 桶）、解析产物只以 Result Envelope 经 `IngestService` 入库、结果表只存结构化字段与 `file_id` 引用、切片/向量仅服务检索；分 P0（元数据台账，可立即落地）→ P1（解析型结构化行）→ P2（多模态与合规深化）→ P3（语义检索与规模化承载）；不改变 §13.6 的结果包/唯一入库/沙箱非信任边界，详见《Phase2.9-非结构化数据采集演进规划.md》。
