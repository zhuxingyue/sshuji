# 数据采集平台 — 未来演进规划（Phase 2.7：迭代六至迭代十）

> 定位：承接《Phase2.5-迭代三Agent独立服务实施方案》（迭代三、M3/M4 演进）、《Phase2.6-迭代五数据源通用化与多源任务实施方案》（迭代五、M4.5）与上线阶段 M5，按现有迭代**往后顺延**形成的持续演进规划。
> 状态：**规划中（未开始实施）**；本文定义各迭代目标、能力拆分、数据模型 / 接口 / 前端改造方向与验收口径。
> 关联蓝图阶段：`M6`（迭代六）~ `M10`（迭代十）；`FUTURE` 中的 `multi-tenant`、`lakehouse`、`kafka-stream`、`asset-catalog` 已由《Phase2.8-容量与高性能演进规划.md》细化并前移为 `M11`~`M13`（迭代十一~十三），其余远期项（`cdc` 实时采集、`ai-autonomous-pipeline`、`ai-capability-ecosystem`）保持不变。
> 后续专项：非结构化数据采集另立《Phase2.9-非结构化数据采集演进规划.md》（蓝图 `M5.5` / 迭代六前置专项，排在 M6 数据消费与运营闭环之前）；其 P0/P1 基础能力随 M4/M4.5 先行，P2/P3 增强承接本规划的 `sensitive-discovery` / `data-lifecycle`（M8）、`connector-plugin-sdk`（M9）、`ai-multimodal-ingest`（M10），并与 M4/M4.5/M12 协同。
> 关联迁移：规划 `biz/V31~V35`（尚未创建；全部前向兼容、expand-contract，不使用破坏性删列）；容量与高性能演进另规划 `biz/V36~V38`（Phase2.8，同样尚未创建）。
> 总原则：不重写采集主链路；复用既有权限（`data-perm`/`rbac`）、脱敏分级、审批、审计、沙箱与唯一受控入库约束链；外部能力无旁路，AI 产出一律落草稿、人工确认后生效。
> 迭代三遗留归集：本规划承接《Phase2.10-迭代三遗留AI规划项整理与后续迭代归集.md》中的遗留项——M7 `trigger-center` 承接 L-08（MQ 事件异步触发 Agent 流水线）；M8 `quality-rule-dsl` 承接 L-05（异常行字段级下钻与治理规则批量应用）；M10 `ai-governance-console` 承接 L-07（按 `source_type` 专精路由）/L-09（Token 用量明细与成本分摊）/L-10（对话治理深化）/L-03（评测报告），`ai-multimodal-ingest` 协同 L-01（需求附件解析），`ai-ops-runbook` 协同 L-06，新增 `ai-knowledge-hub` 承接 L-06（知识库管理与混合检索）。
> 承诺层级与重基线（Phase2.11）：按《Phase2.11-迭代承诺与重基线方案.md》三层承诺制——M6 承诺 P0 为 `data-service-publish`/`data-subscription`/`result-sink`/`data-reconciliation`（语义层/NL2SQL/消费度量入候选池）；M7 承诺 P0 为 `trigger-center`/`backfill-replay`/`ops-kill-switch`/`alert-escalation`；M8 承诺 P0 为 `sensitive-discovery`/`quality-rule-dsl`/`data-lifecycle`/`audit-integrity`/`kms-key-rotation`/`crypto-sm-compat`；M10 承诺 P0 为 `ai-knowledge-hub`/`ai-governance-console`/`ai-multimodal-ingest`；M9 整体改为条件启动（触发式：≥3 个外部连接器/插件化诉求或客户合同）；其余能力入候选池。

---

## 0. 规划总览

| 迭代 | 阶段 key | 主题 | 周期 | 主要依赖 | 核心能力 key |
| --- | --- | --- | --- | --- | --- |
| 迭代六 | `M6` | 数据消费与运营闭环 | 4-6 周 | M4.5、开放 API、数据权限与脱敏 | `data-service-publish`、`data-subscription`、`result-sink`、`semantic-layer`、`ai-data-qa`、`data-reconciliation`、`consumption-insight` |
| 迭代七 | `M7` | 采集规模化与运行可靠性 | 4-6 周 | M4.5 多源任务、M8 调度、M5 告警与通知 | `trigger-center`、`backfill-replay`、`executor-scaling`、`sla-priority`、`ops-kill-switch`、`alert-escalation`、`notify-hub`、`observe-otel` |
| 迭代八 | `M8` | 治理智能与合规深化 | 5-7 周 | M2 合规与凭证、M4 质量与血缘 | `sensitive-discovery`、`quality-rule-dsl`、`schema-drift-insight`、`data-standard`、`data-lifecycle`、`audit-integrity`、`kms-key-rotation`、`crypto-sm-compat` |
| 迭代九 | `M9` | 生态扩展与平台化 | 5-7 周 | M4.5 类型注册表与凭证、M3 审批、M4 沙箱任务协议 | `connector-plugin-sdk`、`edge-collector`、`dataops-config-as-code`、`approval-workflow-config`、`collaboration-hub`、`metering-billing`、`template-market`（扩展） |
| 迭代十 | `M10` | AI 治理与智能深化 | 4-6 周 | M4 AI 能力底座与沙箱、M6/M7/M8 | `ai-governance-console`、`ai-multimodal-ingest`、`ai-data-synthesis`、`ai-recommendation`、`ai-reconcile-copilot`、`ai-ops-runbook`、`ai-knowledge-hub` |

**排期与剪裁原则**

1. **价值优先**：M6 直接放大采集结果价值，建议最早启动；M7（规模化）与 M8（治理合规）可并行；M9 依赖 M4.5 注册表/凭证与 M6/M7 的计量与运维能力；M10 排在 M4 沙箱与能力底座落地之后。
2. **可裁剪**：各能力按 P0（本迭代必须）/ P1（可随迭代后补）/ P2（视资源顺延）标注，评审后可按人力裁剪，不改变主链路与红线。
3. **双读兼容**：每项新增表/列都先只增不减、兼容旧数据，稳定一个版本后再清理旧字段。

---

## 1. 迭代六（M6）数据消费与运营闭环

### 1.1 目标与边界

把结果表从“能查、能导出、能 Webhook 推送”升级为**可发布、可订阅、可对账、可度量**的数据产品，形成「采集 → 结果 → 消费 → 度量」的价值闭环。消费侧沿用既有行级/字段级数据权限、四级分级与脱敏规则、开放 API 签名与配额、审批与审计，不引入新的权限体系。

### 1.2 能力与详细设计

#### 1.2.1 数据服务发布与查询端点（`data-service-publish`，P0）
- **功能**：将结果表发布为受控查询服务：选择表/字段白名单、筛选与排序白名单、分页与最大返回行数、QPS/日配额、返回格式（JSON/CSV）；支持 `draft → 待审批 → 已发布 → 已下线` 版本化管理；发布/下线/变更走审批并留痕。
- **衔接**：行级 owner 范围、字段级脱敏、机密字段默认全员遮蔽（`data-perm`、`desensitize`、`classify-level`）；调用方凭证复用开放 API 签名与配额（`openapi-auth`）；文档与在线调试复用 `openapi-doc`。
- **数据模型（规划 V31）**：`data_service`（service_id、demand_id、table_key、service_key、version、status、field_policy JSON、filter_policy JSON、quota JSON、owner_id、审批信息、时间字段）；`data_service_call_log`（caller、service_key、rows、latency_ms、code、trace_id）。
- **接口 / 前端**：`GET/POST /api/v1/data-services`、`PUT /api/v1/data-services/{id}`、`POST /api/v1/data-services/{id}/submit|publish|offline`、对外 `POST /data-service/v1/{serviceKey}/query`；前端新增「数据服务」页（列表、发布向导、字段策略、调用日志、调试）。
- **验收**：未授权字段/行不可见，机密字段不明文返回；超配额被限流；每次调用可按调用方与 `trace_id` 审计；下线后旧链接立即失效。

#### 1.2.2 数据订阅与授权（`data-subscription`，P0）
- **功能**：下游（人/系统/部门）按结果表或数据服务提交订阅申请，声明用途、期限、字段范围、消费方式（API/导出/推送）；审批通过后签发只读订阅令牌（支持续期、吊销、到期自动失效）；订阅方查看与用量统计。
- **数据模型（V31）**：`data_subscription`（sub_id、demand_id、service_id、applicant、dept、purpose、field_scope、expire_time、status、credential_ref、审批信息）；订阅令牌复用 `api_credential` 或独立 `subscription_token`（哈希存储）。
- **接口 / 前端**：`GET/POST /api/v1/subscriptions`、`POST /api/v1/subscriptions/{id}/approve|reject|renew|revoke`、`GET /api/v1/subscriptions/usage`；前端「我的订阅 / 订阅审批 / 订阅方管理」。
- **验收**：到期/吊销后访问立即失效；超字段范围或超用途被拒并留审计；续期/吊销全留痕。

#### 1.2.3 结果 Sink 与反向同步（`result-sink`，P1）
- **功能**：把结果表/批次变更同步到外部目标（数仓、BI、业务库、对象存储、第三方 API）：配置映射、批量/增量、幂等键、失败重试退避、死信与人工补偿；支持按源/结果表多 Sink。Sink 作为「写方向」连接复用类型注册表与凭证中心（`source-type-registry`、`credential-vault`），不落明文凭据。
- **数据模型（V31）**：`result_sink`（sink_id、demand_id、table_key、target_type、conn_config、credential_ref、mapping JSON、mode、batch_size、status）；`result_sink_delivery`（delivery_id、sink_id、batch_no、idempotent_key、status、retry_count、error_summary）。
- **接口 / 前端**：`GET/POST /api/v1/result-sinks`、`POST /api/v1/result-sinks/{id}/test|retry`、`GET /api/v1/result-sinks/deliveries`；前端在结果页/系统管理新增 Sink 配置与投递记录。
- **验收**：断点续传与幂等键保证不重复投递；失败可重试/人工补偿；Sink 不可用不影响入库主链路与质检结果。

#### 1.2.4 语义层与指标口径（`semantic-layer`，P1）
- **功能**：在结果表上维护业务语义模型：维度、指标（聚合口径/公式）、业务描述、枚举字典引用、指标可见范围；支持版本化与审核；供数据服务、对账与自然语言查询共用，避免各处重复写 SQL。
- **数据模型（V31）**：`semantic_model`（model_id、demand_id、table_key、name、version、status）；`semantic_dimension`、`semantic_metric`（metric_key、expr、unit、description、visible_roles）。
- **接口 / 前端**：`GET/POST /api/v1/semantic-models`、`POST /api/v1/semantic-models/{id}/publish`；前端治理页新增「语义建模」。
- **验收**：指标口径可版本化与审核；数据服务与 `ai-data-qa` 使用同一语义定义，回答口径一致。

#### 1.2.5 自然语言查询结果表（`ai-data-qa`，P0）
- **功能**：在 AI 工作台/角色技能中新增「问数据」：自然语言 → 基于语义层的只读查询计划 → 校验表/字段/权限/脱敏 → 受限执行 → 表格/图表与 SQL 解释；支持追问与导出（走既有导出登记）。仅只读、行数/耗时上限、全量审计。
- **衔接**：作为 `ai-capability-hub` 工具目录中的新工具（如 `query_result_data`），复用用户身份签名透传、`maskForAgent` 脱敏与 `ai-eval` 评测集；不直连业务库/结果表，只走平台查询接口。
- **接口 / 前端**：`POST /api/v1/agent/data-qa`（或并入 `/api/v1/agent/chat` 工具）；前端 `/ai` 与结果页入口。
- **验收**：越权字段/行、SQL 注入与提示词注入用例全部拦截；生成查询可追溯到语义模型；结果与人工查询一致，不臆造数字。

#### 1.2.6 跨源对账（`data-reconciliation`，P1）
- **功能**：定义对账任务（源 A vs 源 B / 结果表 vs 源系统），支持主键/指标/容差配置、抽样或全量、调度执行；输出差异汇总、差异率、差异明细（可定位到主键/字段）与趋势；对账失败/超阈值告警，支持生成补采或修复草稿。
- **数据模型（V31）**：`reconcile_task`（task_id、demand_id、left_ref、right_ref、match_keys JSON、metrics JSON、tolerance JSON、schedule、status）；`reconcile_run`（run_id、task_id、batch_no、diff_rate、status、trace_id）；`reconcile_diff`（diff_id、run_id、match_key、left_values JSON、right_values JSON、diff_type）。
- **接口 / 前端**：`GET/POST /api/v1/reconciliations`、`POST /api/v1/reconciliations/{id}/run`、`GET /api/v1/reconciliations/{id}/runs`；前端 `/governance/reconciliation`。
- **验收**：差异可定位到主键与字段；容差可配置；对账结果可复算并与告警联动。

#### 1.2.7 采集价值与消费度量（`consumption-insight`，P2）
- **功能**：统计结果表/数据服务/订阅/导出/API 调用的使用度，识别高频资产与闲置需求，输出采集量/存储/调用成本与需求 ROI 参考；工作台新增「数据价值」看板，支撑需求优先级与资源回收建议。
- **接口 / 前端**：`GET /api/v1/insights/consumption`、`GET /api/v1/dashboard/value`；前端工作台/治理看板。
- **验收**：按需求/数据源/角色可查看使用度；闲置需求与资源回收建议有数据依据且不自动删除。

---

## 2. 迭代七（M7）采集规模化与运行可靠性

### 2.1 目标与边界

支撑任务量、数据量与数据源数量增长后的稳定运行：统一触发、可控回填/重放、执行器水平扩展、优先级与 SLA、全局止血、值班升级与通知偏好、外部可观测接入。延续现有 Quartz/MQ/Redis 基础设施，不替换调度内核。

### 2.2 能力与详细设计

#### 2.2.1 统一触发中心（`trigger-center`，P0）
- **功能**：在 Cron/手动/DAG 上游完成/需求生效之外补齐：文件到达（目录或对象存储轮询）、MQ/Kafka 消息、HTTP API 触发、Webhook 回调触发；统一触发幂等键、优先级、触发审计与来源追溯；触发器启停与灰度；事件驱动 Agent 流水线（承接迭代三遗留 L-08）：MQ/Kafka 事件（如 `demand.effective`、结果就绪）可幂等异步触发受控 Agent 任务（生成草稿、通知类对话任务），失败不阻塞主链路，来源与拒绝原因可追溯。
- **衔接**：与 `automation-orchestration` 的触发器规划统一；触发后仍走既有 `JobRunService` 校验（审批、映射完整、限流、暂停开关）；Agent 事件触发复用 M3 `ai-agent` 异步提交协议与配额/权限校验。
- **数据模型（规划 V32）**：`trigger_config`（trigger_id、job_id、type、config JSON、idempotent_window、status）；`trigger_event`（event_id、trigger_id、source、idempotent_key、accepted、reason）。
- **接口 / 前端**：`GET/POST /api/v1/triggers`、`POST /api/v1/triggers/{key}/fire`（签名校验）、`POST /api/v1/triggers/{key}/pause|resume`；前端任务页新增触发器配置。
- **验收**：重复触发按幂等键去重；触发来源与拒绝原因可追溯；停用后不再触发；Agent 事件触发失败/配额超限不影响采集主链路（L-08）。

#### 2.2.2 回填、重跑与重放（`backfill-replay`，P0）
- **功能**：时间区间/业务主键集合/失败批次三种回填模式；自动拆分回填分片，限并发与限速；支持独立回填水位或指定时间窗（不回退正式水位）；失败批次一键重放；进度、差异与失败明细可查。
- **数据模型（V32）**：`backfill_task`（backfill_id、job_id、mode、range_start、range_end、keys_artifact、concurrency、status）；`backfill_shard`（shard_id、backfill_id、status、rows、watermark_before、watermark_after）。
- **接口 / 前端**：`GET/POST /api/v1/backfills`、`POST /api/v1/backfills/{id}/pause|resume|cancel`、`POST /api/v1/jobs/{id}/replay`；前端 `/jobs/backfills` 与任务详情入口。
- **验收**：回填/重放不损坏增量水位、不产生重复行（复用去重与幂等）；大批量回填限速可控；失败分片可单独重跑。

#### 2.2.3 执行器水平扩展与任务分片（`executor-scaling`，P0）
- **功能**：主采集执行器多实例消费（RabbitMQ 消费组/租约/分区键），任务级优先级队列；死信消息集中管理、失败原因与人工重投；队列水位与背压监控；分布式锁/幂等扩展至多实例。
- **数据模型（V32）**：`dlq_message`（id、queue、message_id、job_id、payload_summary、error、status、replay_count）；新增执行器实例心跳与状态（可复用 Redis，不强制落表）。
- **接口 / 前端**：`GET /api/v1/ops/workers`、`GET /api/v1/ops/dlq`、`POST /api/v1/ops/dlq/{id}/replay`；前端监控页新增执行器与死信。
- **验收**：多实例下同一任务不重复执行；节点宕机任务可恢复或重派；优先级队列生效；死信可重投且审计。

#### 2.2.4 SLA 与优先级调度（`sla-priority`，P1）
- **功能**：需求/任务配置数据时效 SLA（如每日 08:00 前完成）、优先级（P0~P2）、截止时间与超时策略；调度器按优先级 + 截止时间排序；SLA 风险提前预警与达成率看板。
- **数据模型（V32）**：`demand_sla`（demand_id、target_time、timezone、priority、alert_before_minutes、status）；`job_priority`（job_id、priority、deadline_offset_minutes）。
- **接口 / 前端**：`GET/PUT /api/v1/sla/demands/{id}`、`GET /api/v1/sla/overview`；前端监控新增 SLA 看板。
- **验收**：高优先级/SLA 临近任务先执行；SLA 未达成或将超时预警并记录；达成率可统计。

#### 2.2.5 全局止血与降级开关（`ops-kill-switch`，P0）
- **功能**：一键暂停某数据源/某数据源类型/某队列/全部调度；维护窗口与计划停采（按数据源/时间段）；集中管理降级开关（AI、沙箱、MQ、MinIO、通知渠道）并提示影响面；恢复需二次确认；操作全审计。
- **接口 / 前端**：`GET/PUT /api/v1/ops/switches`、`POST /api/v1/ops/pause|resume`、`GET/POST /api/v1/ops/maintenance-windows`；前端系统运维页。
- **验收**：暂停期间不触发新执行；在途任务策略可配置（等待/取消）；所有暂停/恢复/降级操作审计并可追溯到操作人。

#### 2.2.6 值班表与告警升级（`alert-escalation`，P1）
- **功能**：按团队轮值值班表；告警未确认按升级链（间隔升级到上级/值班负责人/电话或 IM 强提醒）；与既有认领、静默窗口、收敛规则、多渠道通知联动；升级与确认全留痕。
- **数据模型（V32）**：`oncall_schedule`（schedule_id、team、rotation JSON、start/end、status）；`alert_escalation_policy`（policy_id、team、levels JSON、condition、status）；`alert_escalation_log`。
- **接口 / 前端**：`GET/POST /api/v1/oncall/schedules`、`GET/POST /api/v1/alerts/escalations`；前端监控页新增值班表与升级策略。
- **验收**：未确认告警按升级链触达；已确认/关闭不重复升级；升级路径可追溯。

#### 2.2.7 通知模板与用户偏好中心（`notify-hub`，P2）
- **功能**：统一通知模板（邮件/IM/Webhook/站内）与变量渲染；用户/角色订阅偏好与免打扰（与规则静默窗口区分优先级）；通知渠道健康与送达率看板；IM 卡片交互（审批、认领、确认执行/回填）。
- **数据模型（V32）**：`notify_template`（template_id、channel、scene、title_tpl、body_tpl、version、status）；`notify_preference`（user_id、scene、channels、muted_until）；站内消息与现有通知记录联动。
- **接口 / 前端**：`GET/POST /api/v1/notify/templates`、`GET/PUT /api/v1/notify/preferences`、`GET /api/v1/notify/health`；前端个人偏好设置。
- **验收**：偏好生效且与静默/升级优先级有明确规则；模板版本化，历史通知不被改写。

#### 2.2.8 外部可观测接入（`observe-otel`，P1）
- **功能**：补齐 `base-observe` 外部接入：Micrometer/Prometheus 指标端点、OpenTelemetry Trace（任务/批次/工具调用/沙箱阶段）导出、JSON 日志带 `trace_id`、Grafana 示例大盘与告警规则；外部 traceId 与平台 `trace` 关联。
- **配置 / 接口**：`SDP_OBSERVE_*`（metrics/trace 导出开关与端点）、`GET /actuator/prometheus`。
- **验收**：Prometheus 可采集平台核心指标并定位到 traceId；导出失败不影响主链路。

---

## 3. 迭代八（M8）治理智能与合规深化

### 3.1 目标与边界

从“人工配置规则、事后排查”走向“自动发现、智能建议、全生命周期合规”。沿用既有质量看板/血缘/脱敏/分级/审计，不降低任何红线（凭证明文、机密字段、出境与 Robots 约束不变）。

### 3.2 能力与详细设计

#### 3.2.1 敏感数据自动发现（`sensitive-discovery`，P0）
- **功能**：对数据源样例/结果表按字段类型、正则、关键字、字典与可选模型抽样识别敏感类型（手机号/身份证/银行卡/邮箱/地址/账号等）；自动建议分级与脱敏规则，人工确认后落 `desensitize_rule`/`security_level`；扫描任务可调度，报告可导出与忽略误报并留样本依据。
- **安全约束**：抽样只看样例/掩码摘要，不落明文到报告；扫描受权限与数据范围约束。
- **数据模型（规划 V33）**：`discovery_task`（task_id、target_type、target_id、rule_set、schedule、status）；`discovery_finding`（finding_id、task_id、field_name、sensitive_type、confidence、suggestion JSON、status、confirmed_by）。
- **接口 / 前端**：`GET/POST /api/v1/compliance/discovery`、`POST /api/v1/compliance/discovery/{id}/run|confirm`；前端合规页新增「敏感发现」。
- **验收**：扫描不泄露明文；确认后分级/脱敏规则生效并审计；误报可忽略并记录依据。

#### 3.2.2 质量规则 DSL 与异常检测（`quality-rule-dsl`，P0）
- **功能**：质量规则支持受控表达式 / SQL 模板（只读、行数/超时限制、参数化）；新增跨批次异常检测（同比/环比波动、新鲜度/延迟、完整性、唯一性）；规则版本化、试跑与影响评估；异常自动生成质量事件/告警并可隔离批次；异常行字段级下钻与治理规则批量应用（承接迭代三遗留 L-05）：按字段下钻异常行并引用真实批次/行证据，规则批量应用前预览影响面、人工确认后生效并审计。
- **数据模型（V33）**：`quality_rule` 扩展 `rule_expr`、`version`、`run_policy`；`quality_anomaly`（anomaly_id、demand_id、batch_no、rule_id、metric、expected、actual、level、status），含字段级下钻/批量应用扩展（L-05）。
- **接口 / 前端**：扩展 `/api/v1/quality/rules`、新增 `/api/v1/quality/anomalies`；前端质量治理页新增规则编辑/试跑/异常列表、字段级异常下钻与规则批量应用（接口命名落地评审确认，受 `quality:manage` 与数据权限约束）。
- **验收**：规则可试跑与版本化；异常检测阈值可调、误报可标记；越界触发告警/隔离且有证据；异常行可字段级下钻定位证据，批量规则应用需人工确认并审计（L-05）。

#### 3.2.3 Schema 变更影响与映射修复建议（`schema-drift-insight`，P1）
- **功能**：定时或执行前比对源 schema 指纹，识别新增/删除/类型变化；基于 `lineage` 列出受影响映射/结果表/数据服务/订阅/Sink；生成映射修复草稿与需求变更申请草稿，人工确认后走审批；结构变更自动告警。
- **数据模型（V33）**：`schema_snapshot`（snapshot_id、source_id、schema_hash、schema_json、captured_at）；`schema_drift_event`（event_id、source_id、drift_type、detail JSON、impact JSON、status）。
- **接口 / 前端**：`GET /api/v1/governance/schema-drift`、`POST /api/v1/governance/schema-drift/{id}/draft-fix`；前端治理页新增变更影响视图。
- **验收**：结构变更可发现并定位受影响对象；修复草稿不自动生效；忽略/确认有审计。

#### 3.2.4 数据标准与字典（`data-standard`，P2）
- **功能**：字段标准、数据字典/码表、单位与取值约束维护并版本化；字段映射、质量规则、语义层可引用标准；输出标准符合度评估；字典变更通知受影响对象。
- **数据模型（V33）**：`data_standard`（standard_id、code、name、type、constraint JSON、version、status）；`data_dictionary_item`（dict_id、code、label、parent、sort、status）。
- **接口 / 前端**：`GET/POST /api/v1/governance/standards`、`GET/POST /api/v1/governance/dictionaries`；前端治理页。
- **验收**：结果字段可关联标准；不符合标准能被质量规则检出；字典更新有审计与通知。

#### 3.2.5 生命周期、归档与合规删除（`data-lifecycle`，P0）
- **功能**：结果表分区归档策略（冷数据转归档存储/压缩/降表）、保留期策略（按需求/分级/租户）、到期自动清理或人工审批删除；合规删除（需求归档连带、被遗忘权申请）支持删除前导出与校验、删除后留不可篡改凭证；与外部对象存储归档联动。
- **数据模型（V33）**：`retention_policy`（policy_id、scope_type、scope_id、retention_days、archive_before_delete、approval_required）；`archive_record`（archive_id、demand_id、table_key、period、artifact_ref、sha256、status）；`deletion_request`（request_id、target、reason、status、evidence_ref、approver）。
- **接口 / 前端**：`GET/POST /api/v1/lifecycle/policies`、`POST /api/v1/lifecycle/deletions`、`GET /api/v1/lifecycle/archives`；前端治理/系统页。
- **验收**：到期数据按策略归档/删除且可追溯；删除恢复/重放路径经过审批；清理不影响未到期数据与在线查询。

#### 3.2.6 审计防篡改与合规证据包（`audit-integrity`，P1）
- **功能**：审计日志哈希链/签名校验，按批次生成证据包（导出/解密/删除/发布/回填等关键操作）；可选外部 WORM/对象存储归档；提供校验接口与合规报告导出（按时间/对象/操作人）。
- **数据模型（V33）**：`audit_log` 扩展 `prev_hash`、`entry_hash`；`audit_evidence`（evidence_id、range、artifact_ref、sha256、created_by）。
- **接口 / 前端**：`GET /api/v1/audits/verify`、`POST /api/v1/audits/evidence`、`GET /api/v1/audits/report`；前端审计页新增校验与导出。
- **验收**：任何篡改可被校验发现；证据包可离线校验；报告导出有审计且不泄露明文。

#### 3.2.7 外部 KMS 与密钥轮换（`kms-key-rotation`，P0）
- **功能**：抽象 `KeyProvider`（本地 `SDP_CRYPTO_KEY` / 外部 KMS/Vault）；信封加密（数据密钥 DEK + KMS 管理 KEK）；密钥版本化、轮换与后台重加密任务（可续跑、进度可查）；兼容存量 `ENC(...)` 双读迁移，KMS 不可用按策略降级或阻断并告警。
- **数据模型（V33）**：`crypto_key_meta`（key_id、provider、algorithm、version、status、created_at、rotated_at）；`reencrypt_task`（task_id、target_type、scope、progress、status）。
- **接口 / 前端**：`GET/POST /api/v1/system/crypto-keys`、`POST /api/v1/system/crypto-keys/{id}/rotate`；前端系统管理新增密钥管理。
- **验收**：轮换期间旧数据可读、重加密可续跑；KMS 故障可观测并有处置路径；明文凭据仍零外泄。

#### 3.2.8 国密与信创适配（`crypto-sm-compat`，P1）
- **功能**：国密算法支持（SM2/SM3/SM4，可配置用于凭据加密、签名与摘要）；国产数据库（达梦/人大金仓等）方言与迁移脚本兼容、国产 OS/中间件/CPU 适配清单与验证脚本、离线安装包与部署文档。
- **配置 / 接口**：`SDP_CRYPTO_ALGO`（AES/SM4）、`SDP_SIGN_ALGO`；提供环境自检端点 `/actuator/health` 扩展组件信息。
- **验收**：信创环境跑通登录、需求→采集→入库→导出主链路与迁移；国密配置下存量数据可兼容解密或执行迁移。

#### 3.2.9 元数据血缘增量同步与自动触发（`lineage-incremental-sync`，P1）
- **现状与问题**：血缘与元数据资产当前只能由人工在治理页手动触发全量同步（`POST /api/v1/governance/lineage/sync`），同步代价与需求数线性相关（已落地批量多值写入、孤儿资产清理、影响分析改按端点索引查询；实测 11 需求约 1–2s，按当前斜率外推 1000 需求约 150s）。需求审批、字段映射保存、结果表建表/补列、数据源变更均不触发同步，血缘与资产必然滞后于真实配置；全量同步期间为长请求，失败会留下半残血缘。
- **功能**：
  - 事件驱动增量同步：需求审批通过 / 字段映射保存或变更 / 结果表建表与补列 / 数据源信息变更 / 需求归档或删除时，仅同步该需求（`demandId` 维度），不再全量重建；
  - 同步任务化：同步改为后台任务（返回 `taskId`、进度可查、失败可重试、同一需求互斥），全量同步降级为兜底与对账手段；
  - 定时对账：低频任务比对需求/映射/结果表与 `metadata_asset`/`data_lineage`，发现漂移（如漏同步、孤儿资产）自动修复或生成待办并告警；
  - 触发来源统一走同一入口，事件触发与手动触发共用幂等重建逻辑（先删该需求旧边、再按当前映射重建）。
- **数据模型（规划 V33）**：`lineage_sync_task`（task_id、scope_type、scope_id、trigger、status、progress、assets、lineages、removed_assets、error_msg、started_at、finished_at）；可选 `metadata_asset.last_sync_task_id` 便于追溯资产来源。
- **接口 / 前端**：`POST /api/v1/governance/lineage/sync` 改为异步返回 `taskId`；新增 `GET /api/v1/governance/lineage/sync/{taskId}`、`GET /api/v1/governance/lineage/sync/tasks`（分页）；前端治理血缘页新增「同步任务」列表（进度、触发来源、失败原因、重试），手动全量同步保留为兜底入口并提示耗时。
- **验收**：映射或建表变更后无需人工点击即可在约定时限内反映到血缘与资产；单需求同步互不影响其他需求；全量对账可发现并修复漂移且不产生重复边；同步失败可重试、状态与审计可追溯；大规模（≥1000 需求）下页面与同步均不出现超时。
- **依赖与衔接**：基于 M2 已实现的血缘同步与本轮已落地的批量写入 / 孤儿清理 / 影响分析索引化；与 3.2.3 `schema-drift-insight` 共享触发点与影响面计算；规模进一步增长时的元数据分片归入 Phase2.8（`metadata-sharding`）。

---

## 4. 迭代九（M9）生态扩展与平台化

### 4.1 目标与边界

以 M4.5 的 `source-type-registry` 与 `credential-vault` 为地基，扩展连接器与内网采集能力；补齐配置即代码、可配置审批流、协作订阅、计量配额与模板市场，让平台从“单团队工具”走向“可复制、可运营的平台”。

### 4.2 能力与详细设计

#### 4.2.1 连接器插件 SDK 与扩展包（`connector-plugin-sdk`，P0）
- **功能**：在类型注册表上开放连接器插件 SPI：连接器包（jar 或独立 sidecar）声明连接 schema、能力（fetch/probe/sink）、配置模板与依赖；支持签名校验、版本锁定、启停、沙箱验证与审计。内置扩展 MQ（Kafka/RabbitMQ）、对象存储（S3/OSS/MinIO）、常见 SaaS/SQL 方、NoSQL、GraphQL；OpenAPI/Swagger 契约导入生成连接配置与接口变更检测；分页/认证模板。
- **数据模型（规划 V34）**：`connector_plugin`（plugin_id、name、type、version、artifact_hash、signature、capabilities JSON、status、installed_by）；`connector_plugin_config`。
- **接口 / 前端**：`GET/POST /api/v1/connectors/plugins`、`POST /api/v1/connectors/plugins/{id}/enable|disable|upgrade`；前端系统/数据源页新增插件管理。
- **验收**：新增连接器不改业务主流程；插件签名/版本校验失败拒绝加载；卸载与升级审计且不影响存量绑定。

#### 4.2.2 边缘采集探针（`edge-collector`，P1）
- **功能**：面向平台无法直达的内网数据源：轻量探针以一次性注册令牌 + 双向认证注册；平台受控下发任务（poll/长轮询），探针本地执行 DB/文件/API 适配并回传标准化结果包（复用 `sandbox-task-protocol` 与 `ai-result-ingest` 的幂等与约束链）；探针心跳、健康、版本、升级与吊销；不持有平台业务库凭据、不直连结果库。
- **数据模型（V34）**：`edge_probe`（probe_id、name、network_zone、token_hash、version、last_heartbeat、status）；`edge_probe_task`（task_id、probe_id、job_id、lease_expire、status）。
- **接口 / 前端**：`GET/POST /api/v1/edge-probes`、`POST /api/v1/edge-probes/{id}/revoke`、探针侧 `POST /api/v1/edge-probes/{id}/poll|result`；前端监控/数据源页探针状态。
- **验收**：内网数据源可采集且结果只经平台入库；探针失联/越权/篡改任务被拒并告警；吊销立即失效。

#### 4.2.3 配置即代码与环境发布（`dataops-config-as-code`，P1）
- **功能**：需求/数据源/任务/映射/质量规则/数据服务等导出为版本化配置包（YAML/JSON）；CLI/API 做静态校验（映射完整性、审批状态、合规与迁移兼容）；Git 仓库同步、环境间发布单、差异对比与回滚；配置包不包含凭证明文（仅引用 `credentialId` 或占位符，导入时人工补录/选择）。
- **数据模型（V34）**：`config_package`（package_id、type、version、content_hash、status）；`config_release`（release_id、package_id、source_env、target_env、status、validation_report）。
- **接口 / 前端**：`POST /api/v1/config-packages/validate|import|export`、`GET/POST /api/v1/config-releases`；前端系统管理新增「环境发布」。
- **验收**：导出包无明文凭据；校验拦截缺映射/越权引用；发布失败可回滚且审计。

#### 4.2.4 可配置审批流（`approval-workflow-config`，P0）
- **功能**：审批流程模板与节点配置：多级审批、会签/或签、条件路由（敏感级别/用途/数据量/类型）、加签/转交/委托、超时提醒与自动流转（高敏不自动通过）、代理审批；需求/脚本/数据服务/订阅/合规删除复用统一流程引擎；流程版本化，旧实例按旧版本流转。
- **数据模型（V34）**：`approval_flow`（flow_id、scene、version、status、definition JSON）；`approval_flow_node`；`approval_task`（扩展支持多级/会签与 flow 版本）。
- **接口 / 前端**：`GET/POST /api/v1/approval-flows`、`POST /api/v1/approval-flows/{id}/publish`；前端审批中心新增流程配置。
- **验收**：条件路由正确；多级/会签/委托可流转；审批全过程留痕且与既有审批记录兼容。

#### 4.2.5 协作与订阅（`collaboration-hub`，P2）
- **功能**：需求评论/@提醒、关注与动态订阅、变更通知；收藏/模板/批量 Excel 导入；需求间依赖关系（结果引用/前置需求）；站内消息中心与未读提醒。
- **数据模型（V34）**：`demand_comment`（comment_id、demand_id、user_id、content、mentions JSON）；`demand_subscription`（user_id、demand_id、scene）；`station_message`（message_id、user_id、type、ref_id、read_status）。
- **接口 / 前端**：`GET/POST /api/v1/demands/{id}/comments`、`POST /api/v1/demands/{id}/subscribe`、`GET /api/v1/messages`；前端需求详情页与顶栏消息中心。
- **验收**：@ 与关注触发通知；评论与依赖变更留审计；用户可关闭不关心的通知。

#### 4.2.6 计量、配额与成本分摊（`metering-billing`，P1）
- **功能**：统一计量任务执行次数、拉取行数、存储占用、API 调用、Token 消耗与沙箱时长；租户/部门/需求维度配额与超限策略（拒绝/降级/审批扩容）；成本看板与分摊报表；对接 `multi-tenant` 与既有 `ai-quota`。
- **数据模型（V34）**：`usage_meter`（meter_id、scope_type、scope_id、metric、value、period、updated_at）；`quota_policy`（policy_id、scope_type、scope_id、metric、limit、action、status）。
- **接口 / 前端**：`GET /api/v1/metering/usage`、`GET /api/v1/metering/cost`、`GET/POST /api/v1/quotas`；前端运营看板。
- **验收**：用量可按执行日志/存储/调用记录核对；超限策略生效；报表可导出。

#### 4.2.7 采集模板与行业方案市场（`template-market`，P1，扩展既有 FUTURE 项）
- **功能**：沉淀常用采集模板与行业/场景方案包（连接注释 + 需求模板 + 脚本/映射草稿 + 质量规则 + 数据服务），版本与兼容性声明；一键安装到指定环境/租户并自动生成草稿，需人工确认后生效；使用度量与上架审核；与 `ai-capability-ecosystem` 能力目录互通。
- **数据模型（V34）**：`template_package`（package_id、name、category、version、content_ref、status、install_count）；`template_install`。
- **接口 / 前端**：`GET/POST /api/v1/template-packages`、`POST /api/v1/template-packages/{id}/install`；前端 `/templates` 或系统页。
- **验收**：安装只生成草稿不直接发布/执行；升级/卸载可回滚；模板不携带明文凭据。

---

## 5. 迭代十（M10）AI 治理与智能深化

### 5.1 目标与边界

在 M4 的沙箱、动态工具目录、结果受控落库与能力生态基础上，把 AI 从“助手能力”提升为**可控、可审计、可成本运营的组织级智能**，并补齐多模态、数据合成与建议类能力。红线不变：AI 不直连业务库/结果表、不持明文凭据、产出仅草稿、写操作必须人工确认。

### 5.2 能力与详细设计

#### 5.2.1 AI 治理控制台（`ai-governance-console`，P0）
- **功能**：模型清单与路由策略（按数据敏感级/成本/任务类型选择模型或私有化模型）；调用与 Token 成本按部门/需求分摊；红线策略（禁输出内容/禁工具/数据范围）；提示词/技能版本发布与回滚；评测报告与灰度门禁看板；按 `source_type`（DB/API/FILE/SERVICE）与任务类型配置专精技能/模型路由（承接迭代三遗留 L-07）；Token 用量明细按用户/需求/部门/角色维度查看与成本分摊（L-09，与 M9 `metering-billing` 共用计量口径）；对话配额/限流按会话/角色/需求维度细化、多级递归摘要、长期偏好记忆显式可控（L-10）；评测报告纳入每类 `source_type` ≥20 样本与脚本语法/映射准确率门禁（协同 M4 `ai-eval-scale`，L-03）。
- **数据模型（规划 V35）**：`ai_model_registry`、`ai_routing_policy`、`ai_cost_allocation`、`ai_policy_rule`（含对话配额维度/偏好记忆策略字段，落地评审确认）；与 `agent_trace`、`ai-eval` 数据联动。
- **接口 / 前端**：`GET/POST /api/v1/ai-governance/models|policies`、`GET /api/v1/ai-governance/cost`、`GET /api/v1/ai-governance/eval-reports`；前端 `/ai/governance`。
- **验收**：路由策略与红线可审计；敏感数据不发给未批准模型；成本报表可核对；提示词/技能可版本回滚；按 `source_type` 路由与多维度配额策略可审计（L-07/L-10）。

#### 5.2.2 多模态采集辅助（`ai-multimodal-ingest`，P1）
- **功能**：在沙箱内提供 OCR/PDF/表格/图片解析工具与网页截图/样式变化检测（复用 `sandbox-browser`）；解析结果为结构化行 + 字段映射草稿；不可信文件/页面内容隔离与防提示词注入；产物转结果包经 `IngestService` 入库；协同 M4 `ai-requirement-intake` 解析需求附件（PRD/截图/清单）供给规范需求草稿（承接迭代三遗留 L-01）。
- **接口 / 工具**：`ai-capability-hub` 新增 `parse_document`、`extract_table`、`vision_crawl` 等工具；沙箱任务协议复用 `sandbox-task-protocol`。
- **验收**：恶意文件/注入内容被隔离；OCR/表格结果可人工校对；持久化只经结果包与唯一入库入口；需求附件解析产物仅草稿、可人工校对（L-01）。

#### 5.2.3 测试数据合成与演练数据集（`ai-data-synthesis`，P2）
- **功能**：基于结果表 schema、脱敏规则与样本分布生成仿真数据（保留分布但不可还原真实个体），用于脚本 dry-run、沙箱演练、联调与演示；合成数据标记来源、带保留期与自动清理。
- **数据模型（V35）**：`synth_dataset`（dataset_id、source_demand_id、schema_ref、rows、expire_time、status）。
- **接口 / 前端**：`POST /api/v1/ai/synth-datasets`、`GET /api/v1/ai/synth-datasets`；前端 AI 工作台/脚本页入口。
- **验收**：合成数据不还原真实个体、不越权引用敏感原值；到期自动清理；仅用于测试/演练环境。

#### 5.2.4 需求/映射/规则智能推荐（`ai-recommendation`，P2）
- **功能**：基于历史需求、模板市场、血缘与质量记录，推荐可复用数据源/采集参数/映射/质量规则/语义指标；语义相似需求检索（升级关键词查重）；自动生成需求规范草稿与测试用例草稿（人工确认）。
- **接口 / 工具**：AI 工作台与需求登记页/映射页建议条；后端新增推荐接口与依据引用。
- **验收**：推荐可溯源到历史依据与置信度；不自动写入任何业务对象。

#### 5.2.5 对账与异常归因助手（`ai-reconcile-copilot`，P1）
- **功能**：在 `data-reconciliation` 基础上自动解释差异（字段映射/时区/去重/源系统延迟/脚本逻辑），给出补采、修复、质量规则建议草稿；引用真实行/批次/日志证据，人工确认后执行。
- **依赖**：`data-reconciliation`、`trace`、`ai-assistant`；写操作走确认卡片与审计。
- **验收**：归因必须有证据引用、不臆造；建议均为草稿；执行后回溯可关联原对账批次。

#### 5.2.6 智能运维助手与 Runbook（`ai-ops-runbook`，P1）
- **功能**：对话式只读运维查询（任务健康、SLA、队列、告警、死信）与受控操作草稿（暂停/恢复/重试/回填/切换模型路由）；运维 Runbook 知识库并入 M10 `ai-knowledge-hub`（兼容 `ai-rag`，承接迭代三遗留 L-06）；高危运维动作需二次确认与双人复核。
- **依赖**：`ai-capability-hub`、`ops-kill-switch`、`alert-escalation`、`backfill-replay`（M7）、`ai-knowledge-hub`。
- **验收**：高危动作双人确认并全量审计；AI 不可用不影响运维手工操作；无自动生产变更。

#### 5.2.7 知识库管理与混合检索（`ai-knowledge-hub`，P1，承接迭代三遗留 L-06）
- **功能**：把内置静态知识（16 条）升级为企业知识库——PRD/交付方案/操作手册/历史案例/schema/运维 Runbook 版本化入库；检索升级为 MySQL 全文索引 + 向量混合检索并按 `source_type` 精确匹配加权，回答给出文档来源与版本片段；提供知识库管理界面（分类/来源类型/版本/启停/灰度/入库审核）与入库解析→切片→向量化→索引流水线；复用 M3 `ai-rag` 的 `search_knowledge` 工具与提示词/技能版本灰度。
- **协同**：切片与证据索引协同 M5.5 `unstructured-chunk-index`；知识版本发布/回滚与评测看板协同 `ai-governance-console`；Runbook 知识并入（`ai-ops-runbook`）；长期向量承载随 M12 `lakehouse`。
- **数据模型（规划 V35 扩展）**：建议新增 `kb_document`、`kb_chunk`、`kb_version`（字段与索引落地评审确认）；敏感内容不入索引，凭证明文永不入知识库。
- **接口 / 前端**：复用 `POST /api/v1/ai-tools/execute`（`search_knowledge`）；新增 `GET/POST /api/v1/ai-governance/knowledge`；前端 AI 工作台/治理页新增「知识库管理」。
- **验收**：知识命中可溯源到文档/版本/片段；管理端可审校启停并回滚版本；向量不可用时回退关键词/元数据检索；越权与敏感内容 0 放行。

---

## 6. 与现有规划及 FUTURE 的衔接

- **M4.5（迭代五）**：`credential-vault`、`source-type-registry`、`job-multi-source` 是 M9 `connector-plugin-sdk` / `edge-collector` 与 M8 `kms-key-rotation` 的前置；M6 的消费与对账建立在按源分表、按源水位之上。
- **M4（迭代四）**：`ai-capability-hub`、`ai-result-ingest`、`sandbox-*` 是 M10 多模态、治理控制台与 M9 边缘探针结果回传的前置。
- **FUTURE 与 M11~M13 衔接**：`kafka-stream`（流式流出）、`asset-catalog`（资产目录）、`multi-tenant`（多租户）、`lakehouse`（湖仓与隐私计算）已由《Phase2.8-容量与高性能演进规划.md》细化并前移为 M11~M13（`multi-tenant`→M11，`lakehouse`/`kafka-stream`/`asset-catalog`→M12），`asset-catalog` 与 M6 数据服务/语义层融合、`multi-tenant` 与 M9 计量配额协同；`FUTURE` 只保留 `cdc`（实时采集）、`ai-autonomous-pipeline`、`ai-capability-ecosystem`。
- **迭代三遗留（Phase2.10）**：M4 新增 `ai-requirement-intake`、`ai-batch-review`、`ai-eval-scale` 并扩展 `ai-capability-hub`/`ai-script-studio`/`script-test-harness`；M4.5 承接 L-04；M5.5 协同 L-01/L-06；M7 `trigger-center` 承接 L-08；M8 `quality-rule-dsl` + `lineage` 承接 L-05；M10 新增 `ai-knowledge-hub` 并扩展 `ai-governance-console`/`ai-multimodal-ingest`/`ai-ops-runbook`（详见《Phase2.10-迭代三遗留AI规划项整理与后续迭代归集.md》）。
- **不重复建设**：现有 `template-market`、`base-observe`、`ai-chat-governance`、`ai-rag`、`ai-eval`、`ai-quota` 等已规划能力由本规划中的对应项扩展复用，不另起炉灶。

## 7. 迁移与兼容性规划（均未创建）

| 迁移 | 对应迭代 | 主要变更（示意） |
| --- | --- | --- |
| `biz/V31__data_consumption.sql` | 迭代六 | `data_service`、`data_service_call_log`、`data_subscription`、`result_sink`、`result_sink_delivery`、`semantic_model`/`semantic_dimension`/`semantic_metric`、`reconcile_task`/`reconcile_run`/`reconcile_diff` |
| `biz/V32__reliability_and_ops.sql` | 迭代七 | `trigger_config`/`trigger_event`（含 MQ 事件触发 Agent 任务，L-08）、`backfill_task`/`backfill_shard`、`dlq_message`、`demand_sla`/`job_priority`、`oncall_schedule`/`alert_escalation_policy`/`alert_escalation_log`、`notify_template`/`notify_preference` |
| `biz/V33__governance_and_compliance.sql` | 迭代八 | `discovery_task`/`discovery_finding`、`quality_rule` 扩展与 `quality_anomaly`（含字段级下钻/批量应用，L-05）、`schema_snapshot`/`schema_drift_event`、`data_standard`/`data_dictionary_item`、`retention_policy`/`archive_record`/`deletion_request`、`audit_log` 哈希列与 `audit_evidence`、`crypto_key_meta`/`reencrypt_task` |
| `biz/V34__ecosystem_and_platform.sql` | 迭代九 | `connector_plugin`、`edge_probe`/`edge_probe_task`、`config_package`/`config_release`、`approval_flow`/`approval_flow_node`、`demand_comment`/`demand_subscription`/`station_message`、`usage_meter`/`quota_policy`、`template_package`/`template_install` |
| `biz/V35__ai_governance.sql` | 迭代十 | `ai_model_registry`、`ai_routing_policy`、`ai_cost_allocation`、`ai_policy_rule`、`synth_dataset`、`kb_document`/`kb_chunk`/`kb_version`（知识库，建议，落地评审确认）及相关索引 |

所有迁移遵循 MySQL 5.7 兼容、只增不减与 expand-contract；新增权限点（如 `data_service:manage`、`subscription:manage`、`lifecycle:manage`、`metering:view`、`approval_flow:manage` 等）由权限配置增量脚本维护，具体命名在落地评审时确认。容量与高性能演进（迭代十一~十三，Phase2.8）另规划 `biz/V36__capacity_and_tenant_base.sql`、`biz/V37__lakehouse_and_query_service.sql`、`biz/V38__cloud_and_cell.sql`，同样尚未创建。

## 8. 关键决策与待确认

**已定原则**

1. 消费侧（M6）优先，不改采集主链路；数据服务/订阅/Sink/对账全部复用权限、脱敏、审批、审计与入库约束。
2. 运营与治理（M7/M8）可并行；密钥、生命周期、国密信创属于私有化交付硬指标，优先 P0/P1。
3. 生态扩展（M9）以 M4.5 类型注册表与凭证中心为唯一地基，不另建连接体系；第三方插件一律签名+版本校验。
4. AI 深化（M10）坚持“建议即草稿、写操作人工确认、结果只经唯一受控入库入口”；模型路由与成本按组织治理。

**待确认**

| 事项 | 影响 |
| --- | --- |
| 各迭代是否与上线阶段 M5 并行或串行（M6 是否提前到 M4.5 之后立即启动） | 排期与人力投入 |
| 数据服务发布是否走独立审批域还是复用需求审批域 | `approval` 与 `approval-workflow-config` |
| 国密/信创的目标数据库与操作系统范围（达梦/人大金仓/麒麟等） | `crypto-sm-compat` 适配工作量 |
| 边缘采集探针是否允许反向访问内网与升级通道（离线包/在线升级） | `edge-collector` 安全边界与部署形态 |
| 计量指标口径与是否需要计费出账 | `metering-billing` 与 `multi-tenant` |
| 多模态解析是否采购/自建模型与沙箱镜像体积限制 | `ai-multimodal-ingest` 成本与镜像策略 |
| 知识库向量承载方式与知识入库审核责任方（L-06） | `ai-knowledge-hub` 成本、运维与入库质量 |
| 长期偏好记忆默认策略与对话配额多维度取值（L-10） | 对话体验与合规边界 |
| 治理规则批量应用的确认粒度与影响面预览范围（L-05） | 批量操作风险与审批门禁 |

## 9. 红线与约束

- 凭证明文永不落库、不进日志/审计/前端/AI 上下文；外部 KMS / 国密演进不降低既有加密要求。
- 数据服务、订阅、Sink、对账、自然语言查询全部受行级/字段级数据权限、四级分级、用途/出境与 Robots 约束；未授权数据不出平台。
- 回填/重放不破坏水位单调性、不重复落库；全局暂停与降级开关必须可审计、可恢复。
- 生命周期删除与归档必须审批、可追溯、留证据；合规删除不可绕过审计。
- AI 与外部能力（MCP/连接器/探针）无旁路：产出落草稿、写操作人工确认、数据经唯一受控入库入口。
