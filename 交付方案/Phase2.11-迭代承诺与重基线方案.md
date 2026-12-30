# Phase2.11 · 迭代承诺与重基线方案（M3 收口后正式实施）

> 状态：**已落地到蓝图数据与前端展示**（`blueprintData.ts` 三层承诺制字段 + 未来蓝图页承诺层级展示与筛选）；**流程规则自迭代四（M4）起生效**；本文不新增数据库迁移、不新增业务接口、不改变既有红线。M2 / M3 / M4 / M4.5 已按本文 §1.4 规则完成阶段收口（M4 收口见《Phase2.16-迭代四M4.1批次三实施方案.md》）。
> 定位：M3 收口窗口对后续路线（M4~M13 与 FUTURE）做一次「重基线」——把蓝图从「全量必达承诺的路线图」调整为「能力地图 + 三层承诺制」，并拆短关键路径、提前埋好底座接缝。
> 关联：蓝图 `platform/sdp-front/src/views/blueprint/blueprintData.ts`（`Commitment` / `COMMITMENT_META` / 文件末尾 `COMMITTED_BY_STAGE`、`FROZEN_BY_STAGE`、`CLOSURE_RESIDUAL_KEYS`）；`Phase2.10`（迭代三遗留 L-01~L-13 归集）；`Phase2.7`（M6~M10）；`Phase2.8`（M11~M13）；`Phase2.9`（M5.5）；`Phase2.6`（M4.5）。
> 红线：不影响既有主链路与合规门禁；不降低沙箱隔离 / 凭据不落明文 / 审计 / 高危人工确认 / 唯一受控入库入口 / AI 不可用不影响主链路等红线；私有化交付硬指标（国密信创、KMS、审计防篡改、合规删除）不降级。

---

## 0. 结论与落地范围

### 0.1 一句话结论

M3 是最后一次可以低成本重基线的窗口（M4 未开工、Phase2.10 刚完成遗留归集）。本次把 100 个规划能力分成**已承诺 38 / 候选池 34 / 触发式 32** 三层，M2/M3 正式收口，M4 拆为 M4.1（11 项 P0 承诺）与 M4.2（14 项候选），M5.5 改为「P0 最小集 4 项与 M6 并行」，M9 改为条件启动，M11~M13 与 FUTURE 改为业务量触发器驱动；同时定下 5 条流程规则、5 个底座接缝与 4 个度量指标。

### 0.2 本次已落地动作

| 动作 | 落点 | 说明 |
| --- | --- | --- |
| 蓝图三层承诺制 | `blueprintData.ts` | 新增 `commitment?: 'commit' \| 'candidate' \| 'frozen'`、`trigger?: string` 与 `COMMITMENT_META`；文件末尾 `COMMITTED_BY_STAGE` / `FROZEN_BY_STAGE` / `CLOSURE_RESIDUAL_KEYS` 统一赋值，改承诺层级只改该区块 |
| 阶段收口 | `STAGES` M2 / M3 | `status` 由 `doing` 改为 `done`；criteria 标注 `[P0]` / `[P1 候选池]`；M2 的 3 项 doing 遗留（SAML、外部指标/日志、开放 API 多语言 SDK）降为候选池 |
| 逐迭代分层与 criteria 标注 | `STAGES` M4 / M4.5 / M5.5 / M7 / M8 / M10 | goal 写入 P0/候选划分；criteria 加 `[P0]` / `[P1 候选池]` / `[触发式]` 前缀 |
| 条件启动与触发式 | `STAGES` M9 / M11 / M12 / M13 / FUTURE | goal 写明触发式口径与首个启动集 |
| 蓝图页展示与筛选 | `BlueprintView.vue` | 总览图例与筛选栏新增「已承诺 P0 / 候选池 / 触发式」计数与筛选；阶段头部显示承诺/候选/触发数；能力卡与详情抽屉显示承诺层级徽标、抽屉显示触发条件 |
| 校验 | esbuild + node + `vue-tsc --noEmit` | 157 项能力、0 重复 key / 0 越界 / 0 悬空依赖 / 0 自依赖；全部 planned 能力均有合法 commitment，frozen 均有 trigger；`vue-tsc` EXIT=0 |

> 统计（本次赋值后）：**commit 38 / candidate 34 / frozen 32**（其余 53 项为已落地或 M3 演进中已收口能力，不参与承诺分层）。分布：M0 候选 1；M2 候选 3；M4 承诺 11 + 候选 14；M4.5 承诺 6；M5.5 承诺 4 + 候选 3；M6 承诺 4 + 候选 3；M7 承诺 4 + 候选 4；M8 承诺 6 + 候选 2；M9 触发 7；M10 承诺 3 + 候选 4；M11 触发 8；M12 触发 8；M13 触发 6；FUTURE 触发 3。

---

## 1. 三层承诺制

### 1.1 定义

| 层级 | 字段值 | 含义 | 计入准出 | 排期方式 | 蓝图展示 |
| --- | --- | --- | --- | --- | --- |
| 已承诺 P0 | `commit` | 当前/顺序承诺迭代的 P0 准出项，迭代内冻结 | 是（准出必须全过） | 按迭代冻结排期 | 蓝色「已承诺」徽标 |
| 候选池 | `candidate` | 蓝图可见但不计准出，按容量排队；溢出项回登记 | 否 | 按容量与优先级排队 | 灰色「候选池」徽标 |
| 触发式 | `frozen` | 附业务量/事件触发器，触发后才排期 | 否 | 不按周计划推进，触发评审后启动 | 琥珀「触发式」徽标 + 抽屉「触发条件」 |

- 未加 `commitment` 的能力：已落地（`done`）或 M3 演进中已收口、不再占承诺分层的能力（如 `ai-executor-loop` 等）。
- 三期层的赋值统一由 `blueprintData.ts` 末尾 `COMMITMENT` 区块计算（已承诺集合 `COMMITTED_BY_STAGE`、触发阶段 `FROZEN_BY_STAGE`、收口遗留 `CLOSURE_RESIDUAL_KEYS`、其余 planned 默认 `candidate`）。

### 1.2 判定与调整规则

1. 只有 **P0 准出项**才可以进 `commit`，且必须能在该迭代内闭实验收（可测、可演示、有验收判据）。
2. 不能在一句话内说清验收判据的、依赖跨系统强联调的、属于「生态/可选增强」的，一律先落 `candidate`。
3. 连续 2 个迭代溢出率 > 20% 时自动触发裁剪评审：从 `commit` 中挑出最大的 1~2 项移入 `candidate`。
4. `frozen` 只有在触发器满足、并完成立项评审后才可升级为 `commit`；升级同时必须挂到具体迭代并写明 P0 验收判据。
5. 候选池每迭代启动前做一次 Grooming（合并相邻能力、降级非阻塞项、补触发器）；归集口径沿用 Phase2.10 的做法（L-01~L-13 的整理方式）。

### 1.3 迭代容量红线（自 M4 起生效）

- 单个迭代 **commit ≤ 12 项**（M4.1 现为 11 项，留 1 项余量）。
- 同一时间只允许 **1 个「承诺进行中」迭代 + 1 个「准备中」迭代**；其余工作只能以候选池 / 触发式存在。
- M4 现有候选池 14 项（其中 2 项 L-01/L-02 与遗留相关，1 项 Harness 接缝 L-11 为工程任务）在 M4.1 结束前不排期。M4.1 已于 Phase2.16 准出，候选池可按容量启动，并已补登 §3.1 所列余项。

### 1.4 准出分层

- 每个阶段 criteria 用前缀区分：`[P0]` 准出阻塞项、`[P1 候选池]` 非阻塞项（顺延到候选池不计失败）、`[触发式]` 触发后才需满足项。
- 阶段收口规则：**P0 全过 + 候选池遗留已登记** 即可置 `done`；剩余 P1 不再挂 `doing`。

---

## 2. 阶段收口：M2 / M3

| 阶段 | 原状态 | 现状态 | 遗留去向 | 口径 |
| --- | --- | --- | --- | --- |
| M2 可观测与质量 | doing | **done** | `base-observe`、`sso`、`openapi-doc` 三项 doing 残余 → 承诺层 `candidate`（候选池） | SAML 适配、外部指标/日志聚合、开放 API 多语言 SDK 不再阻塞 M2 收口 |
| M3 AI 与沙箱底座 | doing | **done** | 13 项遗留 L-01~L-13 已在 Phase2.10 登记承载能力；按本文承诺分层落位 | M3 收口条件：`golden set` 门禁通过、采集闭环与高危确认可用、对话可控可审计、AI 不可用不影响主链路、遗留已登记 |
| M4 自动化采集（迭代四） | doing | **done**（Phase2.16） | M4.1 承诺 11 项 P0 全部落地（交付率 11/11、溢出 0）；`sandbox-service` doing 残余降为 `candidate`；Phase3 验收项 AU-02 容器级隔离 / AU-04 双视图 / AU-05 轻量需求未完成，回登记 M4.2 候选池 | 按 §1.4「M4.1 P0 全过 + 候选池遗留已登记」收口；M4.2 候选池在 M4.1 准出后按容量启动 |
| M4.5 数据源通用化与多源任务（迭代五） | doing | **done**（Phase2.15） | 6 项承诺全部落地；L-04 的 FILE/API 样例 schema 稳定性为 P1 候选 | 批次一（Phase2.14）+ 批次二（Phase2.15） |

> 收口后阶段状态：`M0/M1/M2/M3/M4/M4.5 = done`；`M5 / M5.5 / M6 / M7 / M8 / M9 / M10 / M11 / M12 / M13 / FUTURE = planned`。

---

## 3. 逐迭代承诺清单（与 `blueprintData.ts` 完全一致）

### 3.1 M4 迭代四：拆 M4.1（承诺 11 项）/ M4.2（候选 14 项）

**M4.1 P0 承诺（沙箱最小闭环 + 脚本质量门，11 项）**

| 能力 key | 名称 | 说明 |
| --- | --- | --- |
| `sandbox-runtime` | 双运行时沙箱 | Python3 与 Node 隔离执行、最小权限与资源上限 |
| `sandbox-network` | 网络白名单与隔离 | 出网仅允许数据源白名单 |
| `sandbox-dependency-policy` | 脚本依赖与安全准入 | 镜像依赖锁定版本、危险 API 静态扫描 |
| `sandbox-credential-vault` | 沙箱凭据托管与短期注入 | 短期凭据只读注入，脚本/模型/日志不碰明文（与 M4.5 `credential-vault` 协同） |
| `sandbox-task-protocol` | 沙箱任务协议与结果产物区 | 最小异步协议 + 结果包（大结果落对象存储临时区） |
| `ai-script-sandbox` | AI 脚本审批与沙箱执行 | `AI_SCRIPT` 占位 → 真实执行、`exec_type=ai_generated` |
| `ai-result-ingest` | AI 与沙箱结果受控落库 | 经 `IngestService` 唯一入库入口落表 |
| `script-editor` | 脚本编辑与调试预览 | Monaco 路由懒加载、参数/依赖声明、AI diff 采纳 |
| `script-test-harness` | 脚本静态检查与样例测试 | 语法/AST/危险 API/依赖白名单 + 样例断言 |
| `ai-script-studio` | AI 脚本开发工作台 | 自然语言改稿与 diff、生成草稿 + 人工确认 |
| `ai-eval-scale` | 评测样本扩容与准确率门禁 | Phase2.10 L-03：每类 `source_type` ≥20 样本、脚本语法 ≥95% / 映射准确率 ≥90% |

**M4.2 候选池（14 项，不阻塞 M4.1 准出）**

`sandbox-service`（独立服务接入/多实例）、`sandbox-cluster`（集群化与多实例弹性）、`sandbox-scheduler`（分布式调度与租约恢复）、`sandbox-browser`（浏览器驱动与受控网页检索）、`automation-orchestration`（自动化执行编排）、`dual-view`（双视图配置器）、`ai-script-debug-loop`（沙箱试运行与自修复）、`ai-automation-copilot`（AI 自动化编排助手）、`automation-self-healing`（自动化执行自愈建议）、`ai-capability-hub`（能力编排入口与动态工具目录）、`ai-mcp-skill-gateway`（MCP 网关与第三方技能注册表）、`ai-external-connectors`（外部数据连接器与 AI 只读检索）、`ai-requirement-intake`（需求附件解析与草稿回填，Phase2.10 L-01）、`ai-batch-review`（批量审核视图与需求版本关系图，Phase2.10 L-02）。

> 说明：多实例 Worker 池 / 分布式队列 / 浏览器 / MCP / 外部连接器属「基建先行项」，不影响「AI 脚本审批后在沙箱真跑通并受控落表」这条核心闭环，M4.1 跑通后再按容量决定是否启动；Harness 接缝工程项（Phase2.10 L-11）作为 M4 工程任务随 `ai-eval-scale` / `script-test-harness` 落地，不单独占承诺名额。
>
> **M4.1 收口结果（Phase2.16）**：上表 11 项 P0 承诺全部落地（承诺交付率 11/11 = 100%、溢出项 0、溢出率 0%），`sandbox-credential-vault` 随批次三落地（见《Phase2.16-迭代四M4.1批次三实施方案.md》）。M4.2 候选池在 M4.1 准出后按容量启动，并新增登记以下余项：AU-02 容器级隔离（承载 `sandbox-cluster`）、AU-04 双视图同步（承载 `dual-view`，本文 §9 建议留 M4.2）、AU-05 轻量需求自动生成（未立项，M4.2 启动前 Grooming 立项或裁剪）、NetworkPolicy/iptables 兜底与 Robots 校验、镜像依赖版本锁定与制品缓存、对象存储临时产物区、输出字段与技术映射一致性自动校验、脚本模板片段复用，以及 `AgentToolService` / `DemandDetailView` 热点文件拆分（§7.2）。

### 3.2 M4.5 迭代五（承诺 6 项）

`source-type-registry`、`credential-vault`、`source-config-layers`、`param-variables`、`demand-multi-source`、`job-multi-source` —— 范围小而内聚，保持整体承诺；其中 L-04 的「FILE/API 样例 schema 稳定性」为 P1 候选，凭据安全表单为 P0（criteria 已标注）。

### 3.3 M5.5 迭代六前置专项：P0 最小集 4 项并行、不阻塞 M6

| 层级 | 能力 |
| --- | --- |
| P0 承诺（4） | `unstructured-asset-store`（原件台账，复用现有附件/对象存储）、`unstructured-parse-pipeline`（单格式解析结果包，走 Result Envelope + `IngestService`）、`unstructured-result-model`（解析型结果引用建模）、`unstructured-quality-evidence`（解析质量与人工校对最小闭环） |
| 候选池（3） | `unstructured-source-connectors`（多源连接器）、`unstructured-chunk-index`（切片与语义检索，并入 M10 `ai-knowledge-hub`）、`unstructured-governance`（自由文本敏感发现与生命周期，并入 M8） |

> 关键路径变化：M5.5 从「M6 前独占 8~10 周」改为「P0 最小集与 M6 并行」，关键路径缩短 8~10 周。

### 3.4 M6 数据消费与运营闭环（承诺 4 / 候选 3）

| 层级 | 能力 |
| --- | --- |
| P0 承诺（4） | `data-service-publish`、`data-subscription`、`result-sink`、`data-reconciliation` |
| 候选池（3） | `semantic-layer`、`ai-data-qa`（NL2SQL）、`consumption-insight`（触发器：出现真实数据消费方） |

### 3.5 M7 采集规模化与运行可靠性（承诺 4 / 候选 4）

| 层级 | 能力 |
| --- | --- |
| P0 承诺（4） | `trigger-center`（统一触发中心，含 Phase2.10 L-08 MQ 事件触发 Agent）、`backfill-replay`、`ops-kill-switch`、`alert-escalation` |
| 候选池（4） | `executor-scaling`、`sla-priority`、`notify-hub`、`observe-otel`（触发器：任务数达数百级） |

### 3.6 M8 治理智能与合规深化（承诺 6 / 候选 2）

| 层级 | 能力 |
| --- | --- |
| P0 承诺（6） | `sensitive-discovery`、`quality-rule-dsl`（含 Phase2.10 L-05）、`data-lifecycle`、`audit-integrity`、`kms-key-rotation`、`crypto-sm-compat`（国密信创为私有化交付硬指标，保留 P0） |
| 候选池（2） | `schema-drift-insight`、`data-standard` |

### 3.7 M9 生态扩展与平台化（触发式 7 项，整体条件启动）

`connector-plugin-sdk`、`dataops-config-as-code`（启动后第一批）、`template-market`、`edge-collector`、`approval-workflow-config`、`collaboration-hub`、`metering-billing` —— 全部 `frozen`，触发器见 §4。

### 3.8 M10 AI 治理与智能深化（承诺 3 / 候选 4）

| 层级 | 能力 |
| --- | --- |
| P0 承诺（3） | `ai-knowledge-hub`（知识库管理与混合检索，含 Phase2.10 L-06）、`ai-governance-console`（含 Phase2.10 L-07 路由、L-09 Token 成本明细）、`ai-multimodal-ingest`（最小，复用 M5.5 解析） |
| 候选池（4） | `ai-data-synthesis`、`ai-recommendation`、`ai-reconcile-copilot`、`ai-ops-runbook` |

### 3.9 M11~M13 与 FUTURE（触发式，共 25 项）

- **M11（8，触发式）**：`multi-tenant`、`tenant-isolation`、`metadata-sharding`、`result-shared-table`、`ingest-buffer`、`dedup-tiering`、`policy-decision-cache`、`audit-streaming`
- **M12（8，触发式）**：`kafka-stream`、`asset-catalog`、`lakehouse`、`columnar-mpp`、`materialized-view`、`query-gateway`、`result-cache`、`push-channel`
- **M13（6，触发式）**：`cloud-managed`、`cell-multi-region`、`edge-cache`、`elastic-scaling`、`finops-metering`、`priv-degrade-tier`
- **FUTURE（3，触发式）**：`ai-autonomous-pipeline`、`ai-capability-ecosystem`、`cdc`

---

## 4. 触发阈值表（`trigger` 字段原文）

| 里程碑 / 条款 | 触发器（业务量 / 事件） | 最小启动集 |
| --- | --- | --- |
| M9 生态扩展 | ≥3 个外部连接器/插件化诉求，或客户合同要求 | 启动后第一批：`connector-plugin-sdk`、`dataops-config-as-code` |
| M11 容量底座 | 单租户结果行数 > 5 亿，或业务元数据 > 100 万，或明确多租户合同 | **M11.1 最小底座**：`tenant_id` 全链路预留、结果逻辑表抽象、权限决策缓存、统一查询网关最小 |
| M12 湖仓与极速访问 | 单表 > 20 亿行，或复杂分析查询 P95 > 5s 持续出现，或冷热统一秒级查询成为交付硬要求 | 先列存 MPP 最小 + 查询网关预算，其余按触发分批 |
| M13 云上与单元化 | 并发访问峰值 > 5 万 QPS，或多可用区容灾/单元化为合同要求 | 先私有化轻量降级档与云组件抽象，其余按合同触发 |
| FUTURE | 按需评估 | 端到端自动采集流水线、受控能力生态、CDC 实时采集需单独立项评审 |
| M6 候选池（语义层/NL2SQL/消费度量） | 出现真实数据消费方 | 语义层最小 + 只读 NL2SQL |
| M7 候选池（执行器扩展/OTel 等） | 任务数达数百级 | `executor-scaling` + `observe-otel` |
| M10 候选池（合成数据/推荐/归因/运维助手） | 由 M10 P0 落地后的真实使用反馈评估 | 按单项评审 |

> 阈值是**建议初值**，需业务确认（见 §9）；触发器一旦满足，由评审会决定是否升为 `commit` 并挂入具体迭代。

---

## 5. 底座接缝清单（M4/M4.5 顺手埋，不实现远期功能）

| 接缝 | 落点迭代 | 做什么（最小改动） | 验收 |
| --- | --- | --- | --- |
| 唯一入库入口收口 | M4.1 | 所有 AI / 沙箱 / 解析 / 多模态产物一律经 `IngestService`；封死直写结果表旁路 | 沙箱结果落表路径经 `IngestService`，审计可追溯 |
| 结果表访问抽象 | M4.1 | `ResultRepository` 层封装物理表名解析，业务代码不直接拼 `r_<demandId>` | 改动集中在访问层，业务层无需拼表名 |
| `tenant_id` 预留 | M4.1/M4.5 | 新增表与新增接口统一带 `tenant_id`（当前默认租户），旧表分批补列 | 新表均含 `tenant_id` 列且默认值生效 |
| 统一查询接口预留 | M6 | 数据服务/订阅不直接触底层查询，走内部 Query 接口 | M6 数据服务、M11 查询网关、M12 缓存/物化均接同一层 |
| 权限/脱敏判定集中 | M4.1 起沿用 | 延续 `MaskingService` 单点判定，新页面/新服务不重写规则 | 新能力权限与脱敏判定均复用集中层 |

> 接缝只做接口与字段预留，不引入新功能、不改采集执行语义；代价为每项 1~3 人日，收益是 M11 从「重构数据模型」变为「切换实现」。

---

## 6. 迁移编号登记表

> 规则：迁移编号按**实际落地先后**顺延分配，先登记后创建；原规划占位编号被占用时以本表重编号并同步全部引用；迁移沿用 MySQL 5.7 兼容、只增不减与 expand-contract。

| 编号 | 状态 | 归属 / 规划内容 | 备注 |
| --- | --- | --- | --- |
| `biz/V1~V30`、`result/V1~V2` | **已创建** | 迭代一~迭代三（含 V27 agent_trace、V28 映射草稿与审批、V29 会话、V30 对话治理） | 已落地，勿改历史脚本 |
| `biz/V31` | **已创建** | M4.1 迭代四批次一脚本工作台与沙箱（`V31__iteration4_script_sandbox.sql`：`custom_script` 扩展、`script_check_report`、`script_test_run`、`script_version`、`sandbox_task`、`script:view`/`script:manage`） | 2026-12 落地（Phase2.12）；占用原 M6 占位 `V31`（后续 V32 亦被批次二占用，最终占位顺延为 `V33~V41`，见下行） |
| `biz/V32` | **已创建** | M4.1 批次二结果包受控入库（`V32__iteration4_ingest_result_envelope.sql`：`result_ingest_record` 入库台账，幂等键 `trace_id + artifact_sha256 + table_key`） | 2026-12 落地（Phase2.13）；占用原 M6 占位 `V32`，M6~M13/M5.5 占位再顺延为 `V33~V41` |
| `biz/V33` | **已创建** | M4.5 批次一凭证中心与数据源四层底座（`V33__iteration5_credential_vault.sql`：`credential` 凭证表、`data_source.default_config`/`config_version`/`idx_credential_ref`、`credential:view`/`credential:manage`） | 2026-12 落地（Phase2.14）；占用原 M6 占位 `V33`，M6~M13/M5.5 占位再顺延为 `V34~V42` |
| `biz/V34` | **已创建** | M4.5 批次二参数变量与需求多源绑定（`V34__iteration5_demand_multi_source.sql`：`demand_source` 需求-数据源绑定表、`collect_job.demand_source_id`/`source_key`、存量单源需求回填为默认绑定） | 2026-12 落地（Phase2.15）；占用原 M6 占位 `V34`，M6~M13/M5.5 占位再顺延为 `V35~V43` |
| `result/V3` | **已创建** | M4.5 批次二多源任务执行日志源标识（`V3__iteration5_exec_log_source.sql`：`job_exec_log` 增 `demand_source_id`/`source_key`/`source_id`） | 2026-12 落地（Phase2.15）；与 `biz/V34` 同批次 |
| `biz/V35` | **已创建** | 数据服务目录可配置化（`V35__collection_service_catalog.sql`：`collection_service` 数据服务表、`collection_service_action` 服务功能表（含请求方式/参数位置/参数定义/结果表定义）、权限 `collection-service:view`/`collection-service:manage`、原硬编码 9 个服务与 25 个功能初始化入库） | 2026-12 落地；占用原 M6 占位 `V35`，M6~M13/M5.5 占位再顺延为 `V36~V44`；接口 `/api/v1/collection-services`，页面「工具与资源 → 数据服务管理」（管理员维护、其他角色只读） |
| `biz/V36` | **已创建** | 采集服务节点池（`V36__collection_service_node_pool.sql`：`collection_service_node` 节点池表（`base_url` / 权重 / 启停 / 排序 / 最近探测时间·结果·耗时·错误），权限复用 `collection-service:view`/`collection-service:manage`） | 2026-12 落地（方案 B）；占用原 M6 占位 `V36`，M6~M13/M5.5 占位再顺延为 `V37~V45`；接口 `/api/v1/collection-services/nodes`，页面「数据服务管理 → 采集服务节点池」，数据源 SERVICE 配置支持 `nodeMode=AUTO/FIXED` |
| `V37`（规划占位） | 未创建 | M6 数据服务 / 订阅 / Sink / 语义层 / 对账（约 11 张表） | 原占位 V36 顺延；以 M6 P0 实际范围为准，可能拆表（数据服务发布订阅表名为 `data_service`，与采集服务目录 `collection_service` 区分） |
| `V38`（规划占位） | 未创建 | M7 触发中心（含 L-08）/ 回填重放 / 值守升级 / 通知 | 原占位 V37 顺延；实际编号落地时顺延 |
| `V39`（规划占位） | 未创建 | M8 敏感发现 / 质量 DSL（L-05）/ 生命周期 / 审计防篡改 / KMS | 原占位 V38 顺延；实际编号落地时顺延 |
| `V40`（规划占位） | 未创建 | M9 插件 SDK / 配置即代码 / 审批流 / 计量配额（触发式） | 原占位 V39 顺延；触发后才分配 |
| `V41`（规划占位） | 未创建 | M10 AI 治理控制台 / 知识库 `kb_document`/`kb_chunk`/`kb_version` 等 | 原占位 V40 顺延；实际编号落地时顺延 |
| `V42`（规划占位） | 未创建 | M11 容量底座（触发式） | 原占位 V41 顺延；触发后才分配 |
| `V43`（规划占位） | 未创建 | M12 湖仓与极速访问（触发式） | 原占位 V42 顺延；触发后才分配 |
| `V44`（规划占位） | 未创建 | M13 云上与单元化（触发式） | 原占位 V43 顺延；触发后才分配 |
| `V45`（规划占位） | 未创建 | M5.5 非结构化采集（P0 最小集） | 原占位 V44 顺延；与 M6 并行，编号按落地先后分配，不锁定 V45 |
| M4.2 / 后续迁移 | 未分配 | 沙箱凭据托管已于 Phase2.16 落地且**未新增迁移**（绑定载体为 `custom_script.params.credential_ref`，租约仅内存存活不入库）；非结构化（M5.5）仍待分配 | 落地时在已有占用编号（V36）之后、与占位按实际先后顺延分配并回填本表 |

> 已发生过的编号冲突：① 原 Phase2.6 规划的 `biz/V30` 被迭代三对话治理占用；② 原本表 `V31`（M6 占位）被 M4.1 批次一实际迁移占用（`V31__iteration4_script_sandbox.sql`），M6~M13/M5.5 占位统一顺延为 `V32~V40`；③ `biz/V32` 被 M4.1 批次二实际迁移占用（`V32__iteration4_ingest_result_envelope.sql`），M6~M13/M5.5 占位再顺延为 `V33~V41`；④ `biz/V33` 被迭代五 M4.5 批次一实际迁移占用（`V33__iteration5_credential_vault.sql`），M6~M13/M5.5 占位再顺延为 `V34~V42`，Phase2.7/2.8/2.9 文档中的旧占位编号以本表为准；⑤ `biz/V34` 被迭代五 M4.5 批次二实际迁移占用（`V34__iteration5_demand_multi_source.sql`）并新增 `result/V3` 执行日志源标识，M6~M13/M5.5 占位再顺延为 `V35~V43`；⑥ `biz/V35` 被数据服务目录可配置化实际迁移占用（`V35__collection_service_catalog.sql`），M6~M13/M5.5 占位再顺延为 `V36~V44`；⑦ `biz/V36` 被采集服务节点池实际迁移占用（`V36__collection_service_node_pool.sql`），M6~M13/M5.5 占位再顺延为 `V37~V45`。本表生效后，新迁移先在本表登记再创建，避免再次冲突。

---

## 7. 度量与门禁

### 7.1 每迭代必记 4 个指标

| 指标 | 定义 | 目标 / 触发动作 |
| --- | --- | --- |
| 承诺交付率 | 本迭代 `commit` 项按期准出数 / 承诺总数 | ≥ 85%；低于 70% 时下迭代承诺上限下调 |
| 溢出项数 | `commit` 中未完成项数 | 0 为佳；溢出项回登记候选池并写原因 |
| 遗留消化率 | 上迭代溢出/候选池项在本迭代被消化数 / 登记总数 | 每迭代至少推进 1~2 项 |
| 溢出率 | 溢出项数 / 承诺总数 | **连续 2 个迭代 > 20% 自动触发裁剪评审** |

### 7.2 门禁与工程纪律

- **主链路冒烟门禁**：在 M4.1 落地时补一份主链路接口冒烟（需求 → 数据源 → 映射 → 任务 → 执行 → 结果 + 越权用例），之后每迭代必跑；AI 侧沿用 `npm run test:gate`（P1 golden 10 + 对话 10 + AI 改稿 14 + ai-eval-scale 80 = 114 用例 + 通过率 ≥95%，并校验脚本语法正确率 ≥95%、映射准确率 ≥90%、每类样本 ≥20）。**M4.1 已落地**：`platform/scripts/smoke-main-link.py`（23 项全通过：主链路 6 步 + 越权 3 项 + AU-05 调试不入库 + AU-08 exec_type 记录）。
- **热点文件拆分**：`AgentToolService`（约 3953 行）按领域拆工具组、`DemandDetailView` / `BlueprintView` 按区块拆组件——放入 M4.1 / M4.2 各做一次，不单独立项。**M4.1 已做一次**：`BlueprintView.vue` 1432 → 1172 行，能力详情抽屉拆为 `BlueprintCapabilityDrawer.vue`；`AgentToolService`（4252 行）与 `DemandDetailView`（1719 行）留 M4.2。
- **单一事实源**：蓝图数据 + 每迭代 1 份实施文档 + 发布文档摘要；其余规划文档只保留设计与决策，不再全量双向同步。
- **每迭代启动前 30 分钟 Grooming**：合并相邻能力、降级非阻塞项、补触发器、刷新承诺清单。

---

## 8. 蓝图数据结构变更（已实施）

| 变更 | 内容 |
| --- | --- |
| 类型 | `export type Commitment = 'commit' \| 'candidate' \| 'frozen'`；`COMMITMENT_META`（label / tone / hint） |
| `Capability` 字段 | 新增 `commitment?: Commitment`、`trigger?: string`（原字段不变） |
| 赋值区块 | 文件末尾 `COMMITTED_BY_STAGE`（M4 11 / M4.5 6 / M5.5 4 / M6 4 / M7 4 / M8 6 / M10 3）、`FROZEN_BY_STAGE`（M9 / M11 / M12 / M13 / FUTURE）、`CLOSURE_RESIDUAL_KEYS`（M2 遗留 3 + M4 遗留 `sandbox-service`，共 4）、其余 planned 默认 `candidate` |
| 校验规则 | 所有 `planned` 必须带合法 `commitment`；`frozen` 必须带 `trigger`；不得重复 key / 越界 stageKey / 悬空 dep / 自依赖（沿用原引用完整性校验并追加承诺校验） |
| 视图 | 总览图例计数、筛选栏承诺层级下拉、阶段头部承诺/候选/触发计数、能力卡徽标与底栏文案、抽屉承诺层级说明与触发条件 |

本次校验结果（esbuild + node）：`TOTAL 157 / dups 0 / badStage 0 / dangling 0 / selfDep 0`；`commitment {commit:38, candidate:34, frozen:32}`；`plannedNoCm 0 / badCm 0 / frozenNoTrigger 0`；`vue-tsc --noEmit` EXIT=0。

M4.1 批次一落地后复校（Phase2.12）：`TOTAL 157 / dups 0 / badStage 0 / dangling 0 / selfDep 0`，状态 `done 47 / doing 18 / planned 92`，`commitment {commit:37, candidate:33, frozen:32}`（`ai-script-sandbox` 转 done、`sandbox-service` 转 doing 后自动脱离候选池计数），`plannedNoCm 0 / frozenNoTrigger 0`；`vue-tsc --noEmit` EXIT=0。

M4.1 批次二落地后复校（Phase2.13）：`TOTAL 157 / dups 0 / badStage 0 / badMod 0 / dangling 0 / selfDep 0`，状态 `done 49 / doing 18 / planned 90`，`commitment {commit:35, candidate:33, frozen:32}`（`ai-result-ingest`、`ai-eval-scale` 转 done 后自动脱离承诺计数），`plannedNoCm 0 / frozenNoTrigger 0`；`vue-tsc --noEmit` EXIT=0。M4.1 仅余 `sandbox-credential-vault` 待 M4.5 `credential-vault` 落地后收口（后于批次三 Phase2.16 落地并完成 M4 收口）。

M4.5 批次一落地后复校（Phase2.14）：`TOTAL 157 / dups 0 / badStage 0 / badMod 0 / dangling 0 / selfDep 0`，状态 `done 52 / doing 18 / planned 87`，阶段状态 `done 4 / doing 2 / planned 11`（M4.5 转 doing），`commitment {commit:32, candidate:33, frozen:32}`（`source-type-registry`、`credential-vault`、`source-config-layers` 转 done 后自动脱离承诺计数），`plannedNoCm 0 / badCm 0 / frozenNoTrigger 0`；`vue-tsc --noEmit` EXIT=0。M4.5 余 `param-variables` / `demand-multi-source` / `job-multi-source` 待批次二；M4.1 `sandbox-credential-vault` 依赖已解除（后于批次三 Phase2.16 落地）。

M4.5 批次二落地后复校（Phase2.15）：`TOTAL 157 / dups 0 / badStage 0 / badMod 0 / dangling 0 / selfDep 0`，状态 `done 55 / doing 18 / planned 84`，阶段状态 `done 5 / doing 1 / planned 11`（M4.5 6 项承诺全部转 done，阶段 M4.5 由 doing 转 done），`commitment {commit:29, candidate:33, frozen:32}`（`param-variables`、`demand-multi-source`、`job-multi-source` 转 done 后自动脱离承诺计数），`plannedNoCm 0 / badCm 0 / frozenNoTrigger 0`；`vue-tsc --noEmit` EXIT=0。M4.5 6 项已承诺能力全部落地（`sandbox-credential-vault` 依赖已解除，后于 M4.1 批次三 Phase2.16 落地）；本批次实际占用 `biz/V34` 与新增 `result/V3`，占位已顺延为 `biz/V35~V43`（见 §6）。

M4.1 批次三落地与 M4 收口后复校（Phase2.16）：`TOTAL 157 / dups 0 / badStage 0 / badMod 0 / dangling 0 / selfDep 0`，状态 `done 63 / doing 11 / planned 83`，阶段状态 `done 6 / planned 11`（M4 由 doing 转 done），`commitment {commit:21, candidate:34, frozen:32}`（M4.1 承诺 11 项全部转 done 后脱离承诺计数；`sandbox-service` 由无承诺层级显式登记为 `candidate`），`plannedNoCm 0 / badCm 0 / frozenNoTrigger 0`；`vue-tsc --noEmit` EXIT=0。本批次**未新增迁移**；M4.1 承诺交付率 11/11、溢出 0，Phase3 验收项 AU-02 / AU-04 / AU-05 未完成并已回登记 M4.2 候选池（见 §3.1）。

数据服务目录可配置化落地：`biz/V35`（`V35__collection_service_catalog.sql`）新增 `collection_service` / `collection_service_action` 两表与 `collection-service:view` / `collection-service:manage` 权限，将原 `CollectionServiceCatalog` / `CollectionResultTables` 硬编码 9 个采集平台与 25 个功能接口初始化入库（含请求方式 `httpMethod`、参数位置 `paramLocation`、参数定义、结果表定义）；后端新增 `/api/v1/collection-services` 管理接口与 `CollectionServiceCatalogService`，`DataServiceSourceAdapter` 运行时按数据源引用的 `actionId` 读取最新配置并支持 GET/POST/PUT/PATCH/DELETE 与 QUERY/BODY 参数位置（旧数据源按 `endpoint` 回退兼容）；前端新增「工具与资源 → 数据服务管理」页面（仅管理员可维护，其他角色只读），数据源 SERVICE 表单改为「数据服务 → 服务功能 → 动态参数/结果表」选择。

采集服务节点池落地（方案 B）：`biz/V36`（`V36__collection_service_node_pool.sql`）新增 `collection_service_node` 全局节点池表（地址、权重、启停、排序、最近探测结果），权限复用 `collection-service:view`/`collection-service:manage`；后端新增 `CollectionServiceNodeService`（节点 CRUD、启动初始化默认节点、定时/手动健康探测 `/service/status/data/status`、健康优先+权重加权轮询候选与故障转移顺序）与 `/api/v1/collection-services/nodes` 接口；`DataServiceSourceAdapter` 触发按候选节点依次重试（连接异常/5xx failover）、`code=1` 且为「任务进行中」时视为沿用现有任务继续等待完成、状态轮询走候选列表且结果表读取不依赖节点；`SourceAppService` 校验与 `SourceListView` 表单改为「采集服务节点：自动（节点池）/ 指定固定节点」（`nodeMode=AUTO/FIXED`，存量无 `nodeMode` 数据源：地址在节点池内走自动、池外保持固定）；「数据服务管理」页新增「采集服务节点池」区域（管理员维护与探测，其他角色只读）。

---

## 9. 待确认与剪裁建议

| 事项 | 影响 | 建议 |
| --- | --- | --- |
| 触发阈值初值（5 亿行 / 100 万元数据 / 20 亿行 / 5 万 QPS / 3 个外部连接器） | 决定 M9/M11~M13 何时启动 | 需业务负责人确认；可按实际客户规模调整后再改 `FROZEN_BY_STAGE` |
| M4.1 承诺集是否纳入 `dual-view` | M4.1 已 11 项（上限 12），仅剩 1 个余量 | 建议 `dual-view` 留在 M4.2，先保证沙箱闭环 + 质量门（**已确认**：M4.1 以 11 项收口，`dual-view` 留 M4.2 候选池，见 Phase2.16 §7.4） |
| M2 收口遗留（SAML / 外部指标日志 / 多语言 SDK） | 客户是否有 SSO 合规硬要求 | 若合同要求，单项升回 `commit`，其余留候选池 |
| M8 国密信创确认 | 私有化交付验收 | 保留 P0；若首个交付环境不要求，可临时降为 P1 并写明触发条件 |
| 主链路冒烟门禁排期 | 后续回归成本 | 放进 M4.1，不单独立项（**已落地**：`platform/scripts/smoke-main-link.py`，23 项全通过，见 Phase2.16 §2.4） |

---

## 10. 同步清单

- 蓝图：`platform/sdp-front/src/views/blueprint/blueprintData.ts`（字段、meta、区块赋值、STAGES M2/M3 收口与 M4~FUTURE goal/criteria 标注）
- 蓝图页：`platform/sdp-front/src/views/blueprint/BlueprintView.vue`（承诺层级图例、筛选、阶段计数、能力徽标、抽屉说明与触发条件）
- 规划文档：`Phase2.10`（加承诺层级说明 blockquote）、`Phase2.7`（承诺层级与 M9/M10 重基线说明）、`Phase2.8`（M11~M13 触发式说明）、`Phase2.9`（M5.5 P0 最小集并行说明）、`Phase2.5` §13（重基线指针）
- 入口文档：`采集平台/README.md`（文档索引与配置说明新增 Phase2.11）、`发布文档.md`（头部版本说明、交付物清单、未来蓝图验收与后续演进）、`platform/agent-service/README.md`（后续演进补充承诺层级指针）
- M4.1 批次三与 M4 收口（Phase2.16）：`交付方案/Phase2.16-迭代四M4.1批次三实施方案.md`；蓝图 `blueprintData.ts`（M4 转 done、11 项承诺转 done、`sandbox-service` 入 `CLOSURE_RESIDUAL_KEYS`）；`BlueprintCapabilityDrawer.vue`（热点拆分）；`platform/scripts/smoke-main-link.py`（主链路冒烟门禁）；`platform/sandbox-service/README.md`（凭据短期注入协议）
