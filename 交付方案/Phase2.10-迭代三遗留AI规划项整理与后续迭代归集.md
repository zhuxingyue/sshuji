# 数据采集平台 — 迭代三遗留 AI 规划项整理与后续迭代归集（Phase 2.10）

> 定位：对《Phase2.5-迭代三Agent独立服务实施方案》§13、`platform/agent-service/README.md`「后续演进」、《发布文档》§9 与蓝图 M3 各能力「规划/待补」点中**尚未纳入具体迭代**的 AI 规划项做统一盘点，形成编号清单（L-01~L-13），并逐项归入后续迭代（**M4 / M4.5 / M5.5 / M7 / M8 / M10**）及其承载能力 key，明确协同关系。
> 状态：**规划中（未开始实施）**；本文只做归集与口径定义，详细数据模型、接口与落地步骤随所属迭代方案评审并落地。
> 关联蓝图阶段与能力 key：迭代四 `M4`（新增 `ai-requirement-intake`、`ai-batch-review`、`ai-eval-scale`；扩展 `ai-capability-hub`、`ai-script-studio`、`script-test-harness`、`ai-automation-copilot`、`ai-script-debug-loop`）；迭代五 `M4.5`（`source-type-registry`、`credential-vault`）；迭代六前置专项 `M5.5`（`unstructured-parse-pipeline`、`unstructured-chunk-index` 协同）；迭代七 `M7`（`trigger-center`）；迭代八 `M8`（`quality-rule-dsl` + `lineage`）；迭代十 `M10`（新增 `ai-knowledge-hub`；扩展 `ai-governance-console`、`ai-multimodal-ingest`、`ai-ops-runbook`）。
> 关联迁移：**不新增独立迁移编号**；各项并入所属迭代迁移。M4 / M4.5 落地时在 `biz/V30` 之后顺延分配，与 Phase2.7 规划的 `biz/V31~V35`、Phase2.8 规划的 `biz/V36~V38`、Phase2.9 规划的 `biz/V39` 存在编号冲突时，以实际落地先后重新编号并同步更新各文档与蓝图。
> 红线不变：AI 不直连业务库/结果表、不持明文凭据（凭据不经对话与模型）、生成即草稿、写操作必须人工确认、结果只经平台唯一受控入口 `IngestService` 落库、既有权限/脱敏/审批/审计/配额不被绕过。
> 承诺层级（Phase2.11 重基线）：本文遗留项按《Phase2.11-迭代承诺与重基线方案.md》三层承诺制落位——`ai-eval-scale`（L-03）为 M4 已承诺 P0；`ai-requirement-intake`（L-01）/`ai-batch-review`（L-02）入 M4.2 候选池；L-11 作为 M4 工程任务随 `ai-eval-scale`/`script-test-harness` 落地（不单独占承诺名额）；L-04 见 M4.5 承诺；L-08 见 M7 承诺；L-05 见 M8 承诺；L-06/L-07/L-09/L-10 见 M10 承诺；L-12 为 M4 既有规划不单独占承诺名额。

---

## 0. 结论与总览

**一句话结论**：迭代三 M3 AI 能力主体已落地（27 个受控工具、对话治理 V30、角色能力首轮深化、评测门禁 `npm run test:gate`），剩余事项以**周边增强 + 跨迭代协同**为主，不构成 M3 阻塞；本文统一归入：**迭代四 M4（L-01、L-02、L-03、L-11、L-13，另 L-12 为既有归入复核）**、**迭代五 M4.5（L-04）**、**迭代七 M7（L-08）**、**迭代八 M8（L-05）**、**迭代十 M10（L-06、L-07、L-09、L-10）**，并在迭代六前置专项 M5.5 标注 L-01、L-06 的协同。

### 0.1 遗留项总表

| 编号 | 遗留项 | 来源 | 优先级 | 归入迭代 / 阶段 | 承载能力 key 与协同 |
| --- | --- | --- | --- | --- | --- |
| L-01 | 需求附件解析（PRD/截图/清单）与草稿一键回填需求登记页表单 | Phase2.5 §13.2、M3 `ai-requirement-assist` 规划点、发布文档 §9 当前限制 | P1 | 迭代四 `M4`（深度解析协同 `M5.5`/`M10`） | 新增 `ai-requirement-intake`；协同 `unstructured-parse-pipeline`、`ai-multimodal-ingest`、`demand-rich` |
| L-02 | 批量审核视图与需求版本关系图 | Phase2.5 §13.2、M3 `ai-review-assist` 规划点、发布文档 §9 | P1 | 迭代四 `M4` | 新增 `ai-batch-review`；复用 `approval`、`demand-version`、`lineage` |
| L-03 | 评测样本扩容（每类 `source_type` ≥20）与准确率门禁（脚本语法 ≥95% / 映射准确率 ≥90%，不达标阻断灰度） | Phase2.5 §13.1、M3 `ai-eval` 规划点、`agent-service/README.md` 后续演进 | P0 | 迭代四 `M4` | 新增 `ai-eval-scale`；扩展 `script-test-harness`，复用 `ai-eval` 与 `npm run test:gate` |
| L-04 | FILE/API 样例 schema 稳定性与凭据安全表单（凭据不经对话/模型） | Phase2.5 §13.2/§13.4、M3 `ai-executor-loop` 待补点、发布文档 §9 | P0 | 迭代五 `M4.5` | `source-type-registry`（既有规划点）、`credential-vault` 扩展；`get_source_schema` 对齐 |
| L-05 | 异常行字段级下钻与治理规则批量应用 | Phase2.5 §13.2、M3 `ai-governance-assist` 规划点、发布文档 §9 | P1 | 迭代八 `M8` | `quality-rule-dsl` 扩展 + `lineage`；复用 `quality_root_cause`（`fieldClues`） |
| L-06 | 知识库升级 RAG/混合检索（全文+向量、`source_type` 精确匹配加权、回答给来源）与知识库管理界面/向量化入库 | Phase2.5 §13.3、M3 `ai-rag` 规划点、发布文档 §9 | P1 | 迭代十 `M10`（切片检索协同 `M5.5`） | 新增 `ai-knowledge-hub`；协同 `ai-governance-console`、`unstructured-chunk-index` |
| L-07 | 按 `source_type`（DB/API/FILE/SERVICE）专精 Agent（技能/模型路由） | Phase2.5 §13.3/§13.5、发布文档 §9 | P2 | 迭代十 `M10` | `ai-governance-console` 扩展（路由策略）；远期 `ai-autonomous-pipeline` 复用 |
| L-08 | MQ 事件异步触发 Agent 流水线/对话任务（如 `demand.effective`） | Phase2.5 §13.3、M4 `automation-orchestration` 触发器规划 | P1 | 迭代七 `M7` | `trigger-center` 扩展（MQ/Kafka 事件触发）；与 M4 `automation-orchestration` 统一 |
| L-09 | 管理端按用户/需求/部门维度查看 Token 用量明细与成本分摊 | Phase2.5 §13.1、M3 `ai-quota` 规划点、发布文档 §9 | P1 | 迭代十 `M10` | `ai-governance-console` 扩展（`ai_cost_allocation`）；协同 M9 `metering-billing` |
| L-10 | 对话治理深化：配额按会话/角色/需求维度、多级递归摘要、长期偏好记忆显式可控 | 发布文档 §9 当前限制、Phase2.5 §13.1/§13.3 | P2 | 迭代十 `M10` | `ai-governance-console` 扩展；联动 M3 `ai-chat-governance`/`ai-quota` |
| L-11 | 工程接缝：官方 DeepSeek Harness Cordis 插件包锁版本替换 `plugin.mjs`；内置知识条目内容维护流程 | `agent-service/README.md` 后续演进与 Harness 接缝说明 | P2 | 迭代四 `M4`（工程任务）+ 迭代十 `M10`（知识维护并入 `ai-knowledge-hub`） | 不单列蓝图能力 |
| L-12 | 沙箱独立服务与 AI 脚本审批后自动执行（`AI_SCRIPT` 占位→真实执行、`exec_type=ai_generated`、凭据短期注入、自动化编排与自愈） | Phase2.5 §13.5/§13.6、M4 既有规划 | P0 | 迭代四 `M4`（**既有归入，不重复立项**） | 既有 `ai-script-studio`、`ai-script-debug-loop`、`ai-script-sandbox`、`automation-orchestration`、`automation-self-healing`、`sandbox-*` |
| L-13 | 执行者能力延伸：数据源配置草稿、技术映射建议表批量确认、失败批次根因与重试建议、Cron/DAG 依赖与并发建议、P1 脚本草稿并入工作台「快捷技能」 | Phase2.5 §13.2、§13.5/§13.6 | P2 | 迭代四 `M4` | `ai-capability-hub`、`ai-script-studio`、`ai-automation-copilot`、`ai-script-debug-loop` 扩展 |

### 0.2 已落地、不属遗留（对照口径）

以下能力已在迭代三落地，不在本文归集范围：独立 `agent-service` 与受约束多 Agent 流水线；对话式 AI 工作台（`/ai` 三栏页 + 全局抽屉、SSE、5 类角色技能、27 个受控工具〔读取 19 / 普通动作 1 / 高危 7〕）；`assess_demand_feasibility`、`get_approval_detail`（`opinionDraft`）、`get_demand_version_diff`、`update_quality_rule`（高危确认与 `rule_update` 审计）、`get_lineage_impact`、`quality_root_cause`（`fieldClues`）、`search_knowledge` 分类过滤与 Redis 缓存、`get_source_schema` SERVICE 只读采样；审批弹窗「AI 审核建议」与意见回填；对话治理 V30（配额/限流/会话治理/SSE 心跳/会话摘要/保留期/版本灰度/JSON 计划兜底）；对话 golden set（10 用例）与评测门禁 `npm run test:gate`。

---

## 1. 整理口径与归集原则

1. **来源范围**：Phase2.5 §13.1~§13.8；`agent-service/README.md`「后续演进」；`发布文档.md` §9「已知限制与后续规划」；蓝图 `blueprintData.ts` 中 M3 各能力带「规划/待补/仍在演进」的 points；M4 既有能力中与遗留项相关的触发器/沙箱规划。
2. **优先复用既有能力 key**：能由后续迭代既有能力扩展承接的，不新增 key；确无承载才新增蓝图能力（本文新增 4 个：M4 `ai-requirement-intake`、`ai-batch-review`、`ai-eval-scale`；M10 `ai-knowledge-hub`）。
3. **不重复立项**：已在 M4（Phase2.5 §13.5/§13.6）规划内的沙箱与 AI 脚本自动执行（L-12）仅做复核与衔接标注。
4. **不重写采集主链路**：全部为 AI 侧/治理侧增强或数据源、触发、质量能力扩展，采集主链路、唯一受控入库入口 `IngestService`、审批门禁不变。
5. **红线不降级**：凭据不进对话/模型/日志/知识库；所有 AI 产出为草稿或建议，写操作走确认卡片 + 权限 + 审计；知识库/文档检索受权限与数据范围约束。
6. **迁移与兼容**：不新增独立迁移编号，随所属迭代迁移 expand-contract 落地；跨文档引用双向同步（Phase2.5/2.6/2.7/2.9、README、发布文档、蓝图）。

---

## 2. 逐项归集（按后续迭代）

### 2.1 迭代四 M4（自动化采集 × AI 能力深化）

#### L-01 需求附件解析与草稿回填（`ai-requirement-intake`，P1）

- **现状与缺口**：`assess_demand_feasibility` 已输出规范需求草稿与逐项校验，`create_demand` 已支持确认卡片创建（初始「待审核」、字段上限 150），但对话不支持附件，需求登记页需人工从 PRD/截图/字段清单逐项填写，草稿只能复制。
- **目标能力**：需求提交者上传 PRD、截图、Excel/CSV 字段清单、文本说明等附件，解析出结构化需求要素（需求名称、授权依据、用途/共享范围/出境、结果字段与类型、多结果表 `tableKey`、更新策略与质量要求），生成规范需求草稿并**一键回填需求登记页表单**，人工逐项复核后按既有流程提交；`create_demand` 仍走高危确认卡片，字段上限与校验不变。
- **技术落点**：
  - `sdp-back`：新增受控读取/解析工具（附件解析、字段清单抽取），复用需求附件存储与 `demand-rich` 权限校验；解析结果以草稿 DTO 返回，不直接写业务表；附件类型/大小/页数限制与不可信内容隔离（防提示词注入）。
  - `agent-service`：需求提交技能新增「解析附件 → 规范草稿 → 回填指引」流程，卡片展示解析置信度与来源片段。
  - `sdp-front`：需求登记页支持「AI 草稿回填」（逐字段差异确认，人工可改）；对话/登记页附件上传入口在权限内开放。
- **协同**：深度版面/OCR/表格解析由 M5.5 `unstructured-parse-pipeline`、M10 `ai-multimodal-ingest` 供给；原件登记、授权与保留期沿用 M5.5 `unstructured-asset-store` 口径。M4 阶段先实现轻量解析（文本/表格/清单 + 基础图片 OCR 或人工校对）。
- **验收**：解析结果仅生成草稿、可由人工逐项修正回填；恶意附件与注入内容被隔离；不自动创建/修改需求；凭据不出现在附件、对话与模型上下文；未授权附件不可解析。

#### L-02 批量审核视图与需求版本关系图（`ai-batch-review`，P1）

- **现状与缺口**：审核者已可逐项查看 `get_approval_detail`（风险点 + `opinionDraft`）、需求版本差异与审批弹窗「AI 审核建议」，但待办缺少批量视图，需求版本、字段变更、映射与审批之间的关系缺少可视化。
- **目标能力**：待办按风险等级/对象类型（`DEMAND`/`SCRIPT`/`MAPPING`）/需求分组，支持 AI 批量生成风险摘要与审核意见草稿（批量预填，**不代审批**）；需求版本关系图展示版本→字段新增/删除/修改→映射→审批/变更申请的因果与继承关系，可定位差异来源。
- **技术落点**：
  - `sdp-back`：新增批量审核摘要聚合接口/工具（只读 `approval`、`demand-version`、`lineage`、`audit_log` 等已有数据）；版本关系图数据由现有版本记录、字段变更与血缘组装，不新增第二套事实源。
  - `agent-service`：审核助手支持批量摘要与意见草稿生成卡片。
  - `sdp-front`：审批中心新增批量视图（勾选多个待审项生成摘要/意见草稿）；需求详情新增「版本关系图」视图（仅展示，不编辑）。
- **约束**：高风险项强制单独确认；批量结论仅供参考，最终审批写入仍由审核者在审批中心人工确认，不绕过既有审批门禁与权限；所有批量建议与采纳留审计。
- **验收**：批量视图不改变审批权限与门禁；高风险项需单独确认；结论可回溯到版本/字段/审批数据、不臆造；批量预填意见可逐项编辑。

#### L-03 评测样本扩容与准确率门禁（`ai-eval-scale`，P0）

- **现状与缺口**：`npm run test:golden`（P1 10 用例）、`npm run test:chat`（对话 10 用例）与 `npm run test:gate`（用例数 ≥10/套件、通过率 ≥95%）已落地，但样本量按 `source_type` 未达规模，缺少脚本语法正确率与映射准确率的量化门禁。
- **目标能力**：按 `source_type`（DB/API/FILE/SERVICE）每类建立 ≥20 个脱敏真实样本（样例数据 + 期望脚本/映射断言）；建立脚本语法正确率 ≥95%、映射准确率 ≥90% 门禁并接入 `test:gate`，不达标阻断提示词/技能/模型灰度与发布；评测结果按模型/提示词版本/技能版本/样本批次归档。
- **技术落点**：
  - `agent-service`：扩充离线 golden set 与对话 golden set 样本库与评分脚本，`test/gate.mjs` 增加分类型样本量与准确率阈值判定（可用环境变量覆盖，与现有 `AGENT_GATE_MIN_PASS_RATE` / `AGENT_GATE_MIN_CASES` 口径一致）。
  - `sdp-back`：如需管理端评测报告持久化，可在迭代四迁移中新增 `ai_eval_case` / `ai_eval_run`（字段与索引落地评审确认），并与 M10 `ai-governance-console` 的评测报告看板联动。
  - `sdp-front`：暂不做独立页面，评测结果随 M10 治理控制台呈现。
- **约束**：评测样本脱敏保存，不含凭证明文与未脱敏业务原值；样本来源与版本可追溯；与 `script-test-harness`（M4）共用静态检查与样例断言口径。
- **验收**：每类 `source_type` ≥20 样本；脚本语法正确率 ≥95% 与映射准确率 ≥90% 阈值纳入门禁并可阻断灰度；样本与报告可追溯、脱敏合规。

#### L-11 工程接缝（M4 工程任务 + M10 知识维护，P2）

- **现状与缺口**：`agent-service/src/harness/plugin.mjs` 为 DeepSeek Harness 接缝的临时实现；内置知识条目（16 条）为代码内静态维护，缺少内容维护流程。
- **归集**：Harness 插件包锁版本后仅替换 `plugin.mjs`（`invoke` / `streamChat` 实现），业务 Agent、工具层与评测用例不变——作为**迭代四 M4 工程任务**，随 M4 一并回归 `test:golden`/`test:chat`/`test:gate`，不单列蓝图能力；内置知识条目版本化维护流程并入**迭代十 M10 `ai-knowledge-hub`**（管理界面入库审核/启停/回滚）。
- **验收**：替换后 `npm run check`/`npm test`/`npm run test:gate` 全通过，模型调用与降级行为不回退；知识条目维护不再依赖代码改动。

#### L-12 既有归入复核：沙箱与 AI 脚本自动执行（M4，P0，不重复立项）

- **口径**：Phase2.5 §13.5/§13.6 已完整规划并落入 M4 能力：`ai-script-studio`、`ai-script-debug-loop`、`ai-script-sandbox`、`sandbox-runtime`/`sandbox-network`/`sandbox-dependency-policy`/`sandbox-credential-vault`/`sandbox-task-protocol`/`sandbox-cluster`/`sandbox-scheduler`/`sandbox-browser`、`automation-orchestration`、`automation-self-healing`、`ai-capability-hub`、`ai-result-ingest`、`automation-orchestration`。本文仅确认其归属仍为 M4，不新增能力与迁移。
- **衔接**：L-03 准确率门禁是 AI 脚本进入试运行/审批的前置条件；L-04 凭据安全表单与 `sandbox-credential-vault` 共享凭证中心事实源；L-13 执行者延伸能力落于 `ai-capability-hub` 动态工具目录。

#### L-13 执行者能力延伸（M4 扩展，P2）

- **现状与缺口**：执行者已跑通需求→数据源→映射→任务→执行→结果/质量闭环（27 工具中的读取与高危写工具），但数据源配置草稿、技术映射建议表批量确认、失败批次重试建议、Cron/DAG 并发建议尚待补齐，P1 脚本草稿能力未并入工作台快捷技能。
- **归集落点**：
  - `ai-capability-hub`：新增执行者延伸工具（数据源配置草稿、技术映射建议表批量确认、失败批次重试建议、Cron/DAG 依赖与并发建议、脚本草稿快捷技能入口），经平台动态工具目录声明风险等级/白名单/确认策略，均产出草稿或确认后生效。
  - `ai-script-studio` / `ai-script-debug-loop` / `ai-automation-copilot`：复用已有 M4 规划，不另起能力 key。
- **约束**：草稿写入仍走既有高危确认卡片与权限校验；数据源配置草稿不含凭据明文（凭据由 L-04 凭证中心/安全表单录入）；建议引用真实批次/日志/水位数据。
- **验收**：延伸工具均须权限与确认门禁（高危写操作二次确认）；草稿可由人工修改并走既有表单/审批；不新增业务库直写通道。

### 2.2 迭代五 M4.5（数据源通用化与多源任务）

#### L-04 FILE/API 样例 schema 稳定性与凭据安全表单（`source-type-registry` + `credential-vault`，P0）

- **现状与缺口**：`get_source_schema` 已支持 DB/API/FILE/SERVICE（SERVICE 只读采样结果表），但 FILE/API 样例字段推断依赖外部连通性、稳定性待提升；数据源/凭据录入缺少「凭据不经对话/模型」的明确安全表单与托管边界。
- **目标能力**：类型注册表驱动的全类型 schema 推断（含 FILE 目录/文件清单与 API 样例响应 schema 缓存与稳定化），数据源与凭证表单按 `connectionSchema`/`credentialSchema`/`bindingSchema` 动态渲染；凭据仅由凭证中心/数据源页面录入，对话与模型只读取脱敏摘要。
- **归集落点**：直接复用《Phase2.6》§3 凭证中心（`credential` 表、按 `authType` 加密/掩码/轮换/引用保护）与 §4 类型注册表（`GET /api/v1/source-types`、`GET /api/v1/sources/{id}/schema`）；`get_source_schema` 对齐注册表能力声明与 `credentialRef`，凭据永不进入工具返回与 `agent_trace`。
- **验收**：FILE/API 样例 schema 在连通性波动下结果稳定（失败可重试并返回明确原因）；凭据不出现在对话/模型/日志/审计；数据源表单可动态渲染并选择凭证。

### 2.3 迭代七 M7（采集规模化与运行可靠性）

#### L-08 MQ 事件异步触发 Agent 流水线/对话任务（`trigger-center`，P1）

- **现状与缺口**：P1 流水线与对话目前由用户请求同步触发；`demand.effective` 等事件仅用于任务调度（M4 `automation-orchestration` 规划），Agent 流水线缺少事件异步触发（失败不阻塞主链路）。
- **目标能力**：统一触发中心支持 MQ/Kafka 消息事件（含 `demand.effective`、结果就绪等）触发受控 Agent 任务（如生成脚本/映射草稿、通知类对话任务），统一幂等键、优先级、来源追溯与启停灰度；触发后仍走平台校验（权限、配额、审批/合规状态、暂停开关），失败不影响采集主链路。
- **归集落点**：扩展 M7 `trigger-center`（`trigger_config`/`trigger_event` 增加事件来源类型与 Agent 任务目标）；与 M4 `automation-orchestration` 的「需求生效事件（MQ 异步）」触发器统一实现；M3 `ai-agent` 的异步提交协议（`/api/agent/run`）复用。
- **验收**：重复事件按幂等键去重；Agent 触发记录可追溯（触发来源/拒绝原因/模型与版本）；AI 不可用或配额超限时降级/跳过且不影响主链路；停用后不再触发。

### 2.4 迭代八 M8（治理智能与合规深化）

#### L-05 异常行字段级下钻与治理规则批量应用（`quality-rule-dsl` + `lineage`，P1）

- **现状与缺口**：`quality_root_cause` 已输出规则明细、执行错误与 `fieldClues` 字段级线索，`update_quality_rule` 可单项更新字段级规则；但异常行无法在对话/治理页按字段下钻查看，治理规则缺少批量应用（多字段/多需求）。
- **目标能力**：异常行按字段下钻（规则命中明细、脱敏样例行、异常类型分布，引用真实批次/行证据）；治理规则批量应用（同字段跨需求或同需求多字段批量更新/停用/新增），批量变更须人工确认、可预览影响面并全量审计；联动 `quality-rule-dsl` 规则版本化与试跑。
- **归集落点**：扩展 `quality-rule-dsl`（规则批量应用、异常证据面与 `lineage` 影响分析）；M3 `ai-governance-assist` 复用 `quality_root_cause`/`quality_rule_advice`/`update_quality_rule` 工具口径；`quality_result`/`quality_rule` 复用 V33 规划扩展。
- **约束**：异常行下钻受数据权限与脱敏约束；批量规则应用不自动生效、不自动隔离批次（隔离仍需人工确认）；不代审批。
- **验收**：可按字段定位异常行与命中规则（引用真实数据）；批量应用前可预览影响范围，确认后写入并审计；越权与跨范围访问被拦截。

### 2.5 迭代十 M10（AI 治理与智能深化）

#### L-06 知识库管理与混合检索（`ai-knowledge-hub`，P1）

- **现状与缺口**：`search_knowledge` 为内置 16 条静态知识 + bigram/关键词打分，支持 `category`/`sourceType` 过滤与 Redis 缓存；缺少全文/向量混合检索、管理界面、文档入库审核与版本化，回答无法给出文档来源。
- **目标能力**：企业知识库（PRD、交付方案、操作手册、历史案例、schema、运维 Runbook）版本化入库；检索升级为 MySQL 全文索引 + 向量混合检索并按 `source_type` 精确匹配加权；返回命中词、文档来源与版本片段（可溯源）；提供知识库管理界面（分类/来源/版本/启停/灰度/入库审核）与向量化流水线。
- **归集落点**：新增 M10 `ai-knowledge-hub`；协同 `ai-governance-console`（提示词/技能/知识版本发布与回滚、评测看板）；切片与向量索引复用/协同 M5.5 `unstructured-chunk-index`（段落/页/时间戳切片、证据定位、向量不可用回退关键词）；`ai-ops-runbook` 的 Runbook 知识库并入本能力。
- **约束**：知识检索受权限与数据范围约束，敏感内容不入索引/不进模型上下文；凭证明文永不入知识库；越权 0 放行；向量不可用时回退关键词/元数据检索。
- **验收**：命中可溯源到文档/版本/片段；管理端可审校、启停、回滚版本；混合检索不可用时回退正常；越权与敏感内容 0 放行。

#### L-07 按 `source_type` 专精 Agent（`ai-governance-console`，P2）

- **现状与缺口**：5 类角色技能（general/submitter/executor/auditor/governor）已落地并按登录角色推断默认技能，但未按 `source_type`（DB/API/FILE/SERVICE）细化专精技能与模型路由；模型路由策略在 M10 `ai-governance-console` 已有规划但未含此维度。
- **目标能力**：在执行者/配置场景按数据源类型（DB/API/FILE/SERVICE）路由专精技能与提示词/模型策略（如 FILE 侧重分隔/编码/样例稳定性，API 侧重分页/认证/限流，SERVICE 侧重接口目录/结果表映射），版本可灰度可回滚；技能与模型路由策略由服务端强制，不信任模型或前端声明。
- **归集落点**：扩展 `ai-governance-console`（`ai_routing_policy` 增加 `source_type`/任务类型维度；技能版本发布与回滚）；远期 `ai-autonomous-pipeline`（FUTURE）复用该路由。
- **验收**：按 `source_type` 路由生效可审计、可灰度回滚；越权工具调用与未批准模型 100% 拦截；路由变更写入 `agent_trace`。

#### L-09 管理端 Token 用量明细与成本分摊（`ai-governance-console`，P1）

- **现状与缺口**：对话已有按日用量（`GET /api/v1/agent/usage`）与配额，`agent_trace` 记录模型/tokens，但管理端缺少按用户/需求/部门维度的明细与成本分摊。
- **目标能力**：管理端按用户/需求/部门/角色维度查看 Token 用量明细（模型、提示词/技能版本、调用场景、降级标记），支持导出与成本分摊报表（按部门/需求分摊，口径可核对）；与 M9 `metering-billing` 共用计量口径（`usage_meter`/`quota_policy`）。
- **归集落点**：M10 `ai-governance-console`（`ai_cost_allocation` 表，V35 规划）承载；数据来源复用 `agent_trace` 与 M9 `usage_meter`；不新增独立迁移（并入 V35）。
- **验收**：用量明细可核对到 `agent_trace`/计费记录；报表可导出并可按部门/需求分摊；敏感信息不进入报表。

#### L-10 对话治理深化（`ai-governance-console`，P2）

- **现状与缺口**：对话配额按用户维度（`chat:<userId>`）消费，限流按用户每分钟固定窗口；长会话为单段较早轮次摘要；暂无长期偏好记忆（显式可控）。
- **目标能力**：配额与限流支持按会话/角色/需求维度细化（策略可配置，超限友好提示并保留人工流程）；长会话支持多级递归摘要（控制上下文成本且不丢失原消息）；长期偏好记忆显式开启/可查看/可清除，默认关闭，敏感信息不入记忆。
- **归集落点**：M10 `ai-governance-console`（红线/配额策略）扩展；具体消费/摘要实现扩展 M3 `ai-chat-governance`/`ai-quota`（不改既有表结构可先加策略字段/配置，迁移并入 V35 或落地评审确认）；M9 `quota_policy` 提供统一配额策略模型。
- **验收**：多维度配额策略生效可审计；多级摘要不丢失原消息且可关闭/回退；偏好记忆默认关闭、可查看可清除、受权限与脱敏约束。

### 2.6 跨迭代协同（M5.5 非结构化专项）

- **L-01 协同**：需求附件（PRD/截图/清单）的深度版面/OCR/表格解析由 M5.5 `unstructured-parse-pipeline` 与 M10 `ai-multimodal-ingest` 供给；原件登记、授权访问与保留期沿用 `unstructured-asset-store`/`unstructured-governance`，不另建附件通道。
- **L-06 协同**：平台知识库的切片与向量检索复用/协同 M5.5 `unstructured-chunk-index`（`content_chunk`、证据定位、回退关键词），长期向量承载随 M12 `lakehouse`；M5.5 切片能力不等于平台知识库管理，二者共享检索与权限脱敏口径。

---

## 3. 蓝图能力承接清单（与 `blueprintData.ts` 同步）

| 阶段 | 能力 key | 类型 | 承接遗留项与补充点 |
| --- | --- | --- | --- |
| M4 | `ai-requirement-intake` | 新增能力 | L-01 需求附件解析与草稿回填（草稿 + 人工复核；深度解析协同 M5.5/M10） |
| M4 | `ai-batch-review` | 新增能力 | L-02 批量审核视图与需求版本关系图（批量预填意见，不代审批） |
| M4 | `ai-eval-scale` | 新增能力 | L-03 每类 `source_type` ≥20 样本、脚本语法 ≥95% / 映射准确率 ≥90% 门禁并阻断灰度 |
| M4 | `ai-capability-hub` | 扩展 | L-13 执行者延伸工具（数据源配置草稿、映射建议批量确认、失败重试建议、Cron/DAG 建议、脚本草稿快捷技能） |
| M4 | `ai-script-studio` | 扩展 | L-13 P1 脚本草稿并入工作台快捷技能 |
| M4 | `script-test-harness` | 扩展 | L-03 与 `ai-eval-scale` 共用静态检查/样例断言与准确率门禁 |
| M4 | `ai-automation-copilot` / `ai-script-debug-loop` | 扩展 | L-12/L-13 复用既有规划（不新增 key） |
| M4.5 | `source-type-registry` | 扩展 | L-04 全类型 schema 推断与凭据安全表单/托管（凭据不经对话/模型） |
| M4.5 | `credential-vault` | 扩展 | L-04 凭据安全表单与引用保护为唯一凭据录入/事实源 |
| M5.5 | `unstructured-parse-pipeline` | 协同 | L-01 需求附件深度解析供给 |
| M5.5 | `unstructured-chunk-index` | 协同 | L-06 平台知识库切片/证据检索协同 |
| M7 | `trigger-center` | 扩展 | L-08 MQ/Kafka 事件异步触发 Agent 流水线/对话任务（幂等、来源追溯、失败不阻塞主链路） |
| M8 | `quality-rule-dsl` | 扩展 | L-05 异常行字段级下钻与治理规则批量应用（人工确认、影响面预览、审计） |
| M10 | `ai-knowledge-hub` | 新增能力 | L-06 知识库管理界面、全文+向量混合检索、`source_type` 加权、来源溯源、向量化入库 |
| M10 | `ai-governance-console` | 扩展 | L-07 按 `source_type` 专精路由；L-09 Token 用量明细与成本分摊；L-10 对话治理深化；L-03 评测报告看板 |
| M10 | `ai-multimodal-ingest` | 协同 | L-01 需求附件（截图/PDF/表格）解析 |
| M10 | `ai-ops-runbook` | 协同 | L-06 Runbook 知识库并入 `ai-knowledge-hub` |

---

## 4. 数据模型、迁移与权限配置影响

| 迭代 | 迁移与表（复用/新增，编号落地分配） | 权限点与配置 |
| --- | --- | --- |
| M4 | 优先复用现有表（`custom_script`、`agent_trace`、`agent_mapping_draft`、需求附件存储）；如评测报告需持久化，新增 `ai_eval_case` / `ai_eval_run`（并入迭代四迁移） | 复用既有权限（`demand:create`、`approval:view`、`quality:manage` 等）；评测变量沿用 `AGENT_GATE_MIN_PASS_RATE` 等口径，新增 `AGENT_EVAL_*` 命名落地评审确认 |
| M4.5 | 复用《Phase2.6》规划的 `credential`、`data_source`（`credential_ref`/`default_config`）、`demand_source`、`collect_job` 扩展 | `credential:view`/`credential:manage`（Phase2.6 已规划） |
| M7 | 复用/扩展《Phase2.7》规划的 `trigger_config`、`trigger_event`（增加事件来源类型与 Agent 任务目标，V32 规划） | 复用 `trigger:manage`（命名落地确认） |
| M8 | 复用/扩展 `quality_rule`、`quality_anomaly`（V33 规划） | 复用 `quality:manage`、`lineage:view` |
| M10 | 复用 V35 规划的 `ai_model_registry`、`ai_routing_policy`、`ai_cost_allocation`、`ai_policy_rule`；建议新增知识库表 `kb_document` / `kb_chunk` / `kb_version`（并入 V35 或落地评审确认） | 建议新增 `ai_knowledge:view`/`ai_knowledge:manage`、`ai_eval:view`（命名落地评审确认，不改既有主业务线角色矩阵） |

> 迁移编号说明：M4/M4.5 落地时在 `biz/V30` 之后顺延，与既有规划 `V31~V39` 冲突时以落地先后重新编号，并同步 Phase2.6/2.7/2.9、README、发布文档与蓝图。

---

## 5. 红线、评测门禁与验收口径

- **红线**：AI/沙箱不直连业务库与结果表、不持明文凭据；凭据不经对话、模型、日志、审计、知识库；AI 产出均为草稿或建议，写操作走确认卡片 + 权限 + 审计；结果只经 `IngestService` 唯一入口落库；检索/批量操作受数据权限、分级脱敏、用途/出境与 Robots 约束；审批不代批、批次隔离不自动。
- **评测门禁**：`npm run test:gate` 保留为上线/灰度门禁；L-03 扩充后新增每类 `source_type` ≥20 样本（下限）与脚本语法正确率 ≥95% / 映射准确率 ≥90% 阈值，不达标退出码非 0 并阻断灰度；L-11 替换 Harness 插件后须全量重跑 `check`/`test:golden`/`test:chat`/`test:gate`。
- **验收总口径**：各迭代按本文逐项验收要点与所属迭代方案验收；跨迭代协同项（L-01/L-06）在 M4/M10 阶段先用轻量实现闭环，M5.5 深度解析/切片上线后切换协同能力且不回退。

---

## 6. 待确认与剪裁建议

| 事项 | 影响 | 建议 |
| --- | --- | --- |
| 需求附件解析引擎（自建轻量 vs 直接依赖 M5.5/M10） | L-01 M4 范围与工期 | M4 先做文本/表格/清单解析 + 图片基础 OCR，复杂版面解析顺延至 M5.5/M10 |
| 评测样本真实脱敏来源与标注责任方 | L-03 样本规模与门禁可信度 | 以数据源脱敏样例 + 平台演示数据起步，约定每类 `source_type` 样本清单与负责人 |
| 批量审核是否允许批量提交 | L-02 审批门禁 | 仅批量预填审核意见，逐项人工确认提交；高风险项强制单独复核 |
| 知识库向量承载方式（MySQL 向量/外部向量库/湖仓） | L-06 成本与部署 | 与 Phase2.9「向量承载方式」待确认项统一决策，先支持关键词回退 |
| 长期偏好记忆默认策略与合规边界 | L-10 | 默认关闭、显式开启、可查看可清除，敏感信息不入记忆 |
| 成本分摊口径（Token vs 含沙箱时长/外部调用） | L-09 与 M9 `metering-billing` 一致性 | 复用 `usage_meter` 统一计量口径，AI 侧只做展示与分摊 |
| Harness Cordis 插件包版本锁定与升级回归范围 | L-11 | 锁定版本后仅替换 `plugin.mjs`，以现有 `test:gate` 全量回归为准入 |
| 执行者延伸工具的高危等级划分 | L-13 | 写操作（批量应用映射/规则）按高危确认；只读建议按普通读取工具 |

---

## 7. 与既有文档及蓝图的关系（同步清单）

- **Phase2.5 §13**：§13.1~§13.3、§13.4 的「规划/待补/后续可增加」指向本文对应编号与归入迭代。
- **Phase2.6**：§3 凭证中心、§4 类型注册表与 §9 分期中标注承接 L-04（FILE/API 样例 schema 稳定性、凭据安全表单）。
- **Phase2.7**：§0 总览与 §6 衔接补充来自迭代三的遗留归集；M7 `trigger-center`（L-08）、M8 `quality-rule-dsl`（L-05）、M10 `ai-governance-console`（L-07/L-09/L-10/L-03）、`ai-multimodal-ingest`（L-01）、`ai-ops-runbook`（L-06）与新增 `ai-knowledge-hub`（L-06）承接对应项。
- **Phase2.9**：`unstructured-parse-pipeline`（L-01 协同）、`unstructured-chunk-index`（L-06 协同）。
- **蓝图 `blueprintData.ts`**：新增 M4 `ai-requirement-intake`、`ai-batch-review`、`ai-eval-scale` 与 M10 `ai-knowledge-hub`；M3 各「规划/待补」点标注归入迭代；M4/M4.5/M5.5/M7/M8/M10 承载体能力补充承接点；M3~M10 阶段目标与验收口径补充归集说明。
- **`README.md` / `发布文档.md` / `agent-service/README.md`**：文档索引与交付物清单加入本文；「后续演进」不再罗列「未纳入规划」的模糊项，改为按迭代指向本文编号。
