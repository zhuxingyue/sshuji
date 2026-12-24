# 数据采集平台 — 容量与高性能演进规划（Phase 2.8：迭代十一至迭代十三）

> 定位：面向「千亿级结果行 + 千万级平台业务数据 + 千万级 QPS 峰值 + 多租户同步 + 长期保留秒级可查 + 毫秒级读写延迟」的**容量与性能专项演进方案**。
> 关系：承接《Phase2.7-未来演进规划-迭代六至迭代十》，把 FUTURE 中 `multi-tenant`、`lakehouse`、`kafka-stream`、`asset-catalog` 具体化并前移为 M11~M13；不推翻 M4.5/M6~M10 的能力边界与红线，**不重写采集主链路**，唯一受控入库入口（`IngestService`）保持不变。
> 状态：**规划中（未开始实施）**；本文定义容量口径、目标态架构、分阶段能力设计、迁移规划、验收与红线。
> 后续专项：非结构化数据采集另立《Phase2.9-非结构化数据采集演进规划.md》（蓝图 `M5.5` / 迭代六前置专项，排在 M6 数据消费与运营闭环之前），其大文本/切片/向量承载与只读检索复用本规划的 `lakehouse`、`columnar-mpp`、`query-gateway`（M12）。
> 关联蓝图阶段：**M11 容量底座与多租户（迭代十一）**、**M12 千亿湖仓与极速访问服务（迭代十二）**、**M13 云上托管与单元化弹性（迭代十三）**。
> 关联迁移：规划 `biz/V36__capacity_and_tenant_base.sql`、`biz/V37__lakehouse_and_query_service.sql`、`biz/V38__cloud_and_cell.sql`（均未创建）。

---

## 0. 容量口径与目标（已确认）

| 口径 | 确认值 | 工程换算 |
| --- | --- | --- |
| 结果行数 | 千亿级（10¹¹ 行），长期保留 | 按 0.5~2KB/行、列存压缩 5~10× ≈ 20~200TB 有效存储，含副本约百 TB 级；长期 5 年摊平写入约 600~1000 行/秒，峰值 1 万~10 万行/秒 |
| 平台业务数据 | 千万级（10⁷ 需求/字段/映射/任务等元数据行） | 分布式 MySQL（或云托管分布式 MySQL）+ 分片路由 + 读写分离 + 缓存可承载 |
| 访问峰值 | 千万级 QPS 峰值（10⁷ 次/秒） | 单次响应按 1KB 计出口即 10GB/s；必须边缘缓存 + 推送优先，**源站回源 ≤1 万 QPS（命中/推送分流 ≥99.9%）** |
| 多租户 | 与容量底座同步 | `tenant_id` 全链路；租户分级（池化/专属单元）、分片路由、配额限流、每租户 KMS 密钥 |
| 保留期与冷热 | 无固定保留期/冷热比例；长期保留且秒级可查 | 冷热统一查询平面：对象存储湖表 + 列存/MPP + 物化缓存；不依赖"先恢复再查" |
| 延迟 | 读写延迟降到毫秒级 | 分层 SLO（见下表）：点查/快照/物化结果毫秒级；复杂分析保底秒级；写入单跳 ack 毫秒级、端到端可见 <1s |

**SLO 分层（物理约束下的可达成口径）**

| 场景 | 目标 | 实现路径 |
| --- | --- | --- |
| 热点点查 / 最新快照 / 物化结果 | p99 毫秒级（缓存命中 <10ms，同可用区源站 <50ms） | 边缘/本地缓存 → Redis 集群 → 物化视图命中 |
| 选择性历史查询（时间窗 + 主键/分区键条件） | 秒级（P95 <1~2s，可裁剪分区） | 列存/MPP 或湖表分区裁剪 + 索引/布隆 |
| 复杂聚合/跨期分析 | P95 秒级 | 预聚合/物化优先，未命中走 MPP 并受查询预算约束 |
| 写入落库 ack（热窗口） | 毫秒级（p99 <10ms） | Kafka 缓冲 + 批量写热表 |
| 端到端可见（采集→可查） | <1s | 流式写入 + 快照/物化近实时刷新 |

> **约束结论**：千亿行 × 任意查询 × 毫秒级不可同时成立。毫秒级通过"把查询收敛为点查/快照/预聚合/缓存命中"达成；任意复杂查询以秒级为 SLO，并由查询预算与异步导出兜底。

---

## 1. 现状差距（代码事实）

| 现状事实 | 在目标量级下的问题 |
| --- | --- |
| `ResultTableService.createTable` 按需求建物理表 `r_<demandId>[_<tableKey>]`，按月 RANGE 分区 | 千万级需求 → 千万级物理表，MySQL 元数据、DDL、备份与连接池均不可维护 |
| `ResultRepository` 结果查询使用 `OFFSET` 分页与实时 `COUNT(1)`，表上仅 `idx_batch`/`idx_md5` 与分区键 | 亿级分区表深分页与 COUNT 秒级起步；按业务字段查询无索引，无法支撑毫秒查询 |
| `result_dedup`（biz 库）主键 `(demand_id, data_md5)`，与结果行 1:1 增长 | 千亿结果 → 千亿去重记录，业务库先被写满；去重查询本身成为写入瓶颈 |
| 行级数据权限、字段级脱敏、审计逐请求在应用层执行 | 千万 QPS 下鉴权/脱敏/审计写入成为延迟与成本瓶颈；数据面审计无法逐条落 MySQL |
| Quartz JDBC 单集群、RabbitMQ 单队列、Redis 单实例锁/限流 | M7 可扩到数百~千级任务；万级高频触发器与 10 万行/秒流式写入需分片调度与 Kafka 缓冲 |
| `multi-tenant`、`lakehouse`、`kafka-stream`、`asset-catalog` 仍在 FUTURE 占位 | 缺少租户分片、湖仓、流式与资产目录设计，无法承载多租户与千亿访问 |

**可复用的既有接缝（不重写主链路）**：`IngestService` 唯一受控入库入口与结果包；按月 RANGE 分区；M6 数据服务/订阅/Sink/语义层；M7 `trigger-center`/`executor-scaling`/`backfill-replay`/`observe-otel`；M8 `data-lifecycle`/`kms-key-rotation`/`audit-integrity`；M9 `metering-billing`/`tenant` 相关权限；M10 AI 统一走查询/工具层。

---

## 2. 目标态架构与设计原则

```
下游/消费方 ──► CDN/边缘缓存（签名快照、租户级边缘键）
                     │ 未命中（受管控，源站回源 ≤1万 QPS）
                     ▼
              API 网关集群（租户路由/限流配额/验签决策缓存/防重放）
                ├── 读服务（无状态多副本、多可用区）
                │     ├── 本地缓存 + Redis 集群（租户/角色/权限版本作用域键）
                │     ├── 物化/预聚合（列存 MPP：Doris/StarRocks/ClickHouse 或云托管）
                │     ├── 湖仓查询（Iceberg/Paimon + 对象存储，冷热统一、秒级）
                │     └── 统一查询网关（查询预算、keyset 分页、缓存、防大查询、异步导出）
                └── 推送通道（订阅/Sink/Webhook/Kafka 事件流）——替代高频拉取

写侧：采集执行器（M7 水平扩展）→ IngestService（唯一受控入库入口，红线不变）
        → Kafka 写入缓冲（峰值 1万~10万行/秒，按 tenant/demand 分区、批次幂等）
        → 热窗口 MySQL 统一分区大表（近期可查）
        → 湖表批量落盘（千亿存量、长期保留）
        → 快照/物化刷新（端到端 <1s 可见）

控制面：需求/任务/审批/凭证/租户元数据 → 分布式 MySQL（租户+哈希分片）+ 读写分离 + 缓存
安全：每租户 KMS 密钥；写侧预计算脱敏投影 + 读侧决策缓存；控制面全量哈希链审计 + 数据面流式聚合
```

**七条设计原则**

1. **读侧 CQRS**：数据服务、订阅、语义层、NL2SQL 只读缓存/物化/列存/湖仓，与采集写入物理隔离。
2. **逻辑表与物理存储解耦**：`result_table_meta` 保持逻辑表映射，物理上收敛为统一分区大表与湖表；超大热需求保留独立热分区。
3. **唯一入口不变**：所有数据进入平台仍经 `IngestService`（映射/去重/质量/加密/水位/审计约束链），Kafka 缓冲与双写发生在入库链路内部，不构成旁路。
4. **多租户分级**：小租户池化（共享分片 + 配额），大租户专属单元（独立库/列存/密钥）；隔离下沉到分片与缓存命名空间。
5. **权限脱敏前移**：行级/字段级权限决策结果缓存，脱敏投影写侧预计算，读侧按投影访问；权限变更事件驱动失效，越权 0 放行。
6. **推送优先、拉取兜底**：订阅/Sink/Webhook/Kafka 流覆盖高频消费；拉取 API 经查询网关受预算与配额约束。
7. **双档交付与云上托管**：同一代码支持私有化轻量档（MySQL+Redis+RabbitMQ+MinIO 单套降级运行）与云上集群档（托管对象存储/消息/OLAP/分布式 MySQL/网关/CDN/KMS）；通过对象存储、消息、查询、KMS 抽象隔离厂商与部署差异。

---

## 3. 迭代十一（M11）容量底座与多租户

### 3.1 目标与边界

把业务元数据、结果物理形态、写入链路与租户模型改造到可横向扩展的底座：千万级业务元数据、十亿级结果行、写入峰值 10 万行/秒、源站 1 万 QPS 压测通过；租户隔离、分片路由、配额与缓存/脱敏前移就位。**不改变采集执行语义与合规红线，不要求引入湖仓/列存（列存/湖仓在 M12）。**

### 3.2 能力与详细设计

#### 3.2.1 多租户隔离与租户分级（`tenant-isolation`，P0）与 `multi-tenant`（扩展）
- **功能**：租户模型与成员/角色；租户分级（池化/专属单元）与分片路由；租户维度配额、限流与缓存命名空间；每租户 KMS 密钥；跨租户共享走审批并留痕。
- **要点**：全链路 `tenant_id`（JWT 声明 + 请求头校验 + MyBatis 拦截器兜底）；存量业务表/结果表按默认租户回填；跨租户访问默认拒绝。
- **数据模型（规划 V36）**：`tenant`（tenant_id、name、tier、status、kms_key_id）、`tenant_member`、`tenant_route`（tenant_id、shard_key、cell_id、storage_tier）；业务表与 `result_table_meta` 增 `tenant_id`。
- **接口 / 前端**：`GET/POST /api/v1/tenants`、`POST /api/v1/tenants/{id}/suspend|upgrade`；系统管理页新增「租户管理」与当前租户上下文展示。
- **验收**：跨租户访问 0 放行；租户配额超限按策略拒绝/降级并审计；专属/池化路由可按租户切换；存量数据按默认租户回填且查询兼容。

#### 3.2.2 业务元数据分片与读写分离（`metadata-sharding`，P0）
- **功能**：业务库按 `tenant_id + hash(demand_id)` 分片（可选云托管分布式 MySQL：PolarDB/TiDB/OceanBase），读写分离 + 热点元数据缓存，支撑 10⁷ 级需求/字段/映射/任务元数据。
- **要点**：分片键与路由表对 MyBatis 透明；主从一致性读（写后读走主库/会话粘滞）；在线扩容迁移与双读校验。
- **数据模型（V36）**：`shard_route`（逻辑库/表 → 物理分片）、`shard_migration_task`（扩容迁移与校验状态）。
- **接口**：`GET /api/v1/system/sharding/status`；管理端只读展示分片与迁移进度。
- **验收**：10⁷ 元数据下常规 CRUD/查询 p99 < 100ms；分片后存量查询兼容；主从延迟不破坏一致性读语义。

#### 3.2.3 结果逻辑表与统一分区大表（`result-shared-table`，P0）
- **功能**：取消"一需求一物理表"硬约束：`result_table_meta` 保持逻辑表映射，物理上收敛为按 `tenant_id + demand_id + collect_time` 分区的统一热表与湖表（M12）；超大热需求保留独立热分区；老表 `r_<demandId>` 双读兼容并支持在线迁移。
- **要点**：逻辑表 → 物理表路由；分区裁剪与分区滚动；DDL 不再随需求数增长；导出/查询/API 不改变调用方式。
- **数据模型（V36）**：`result_table_meta` 增 `tenant_id`、`physical_table`、`storage_tier`、`shard_key`；`result_partition_meta`（分区范围、行数估算、最后写入时间）。
- **接口**：`GET /api/v1/result-tables/{tableKey}/storage`。
- **验收**：千万级需求下物理表数量可控（常数级/租户级）；存量结果表双读一致；分区裁剪生效且按月分区滚动不停机。

#### 3.2.4 写入缓冲与异步双写（`ingest-buffer`，P0）
- **功能**：`IngestService` 唯一受控入库入口前置 Kafka 写入缓冲：按 `tenant/demand` 分区、批次幂等（`traceId + batchNo`）、批量落库、背压与死信；异步双写热 MySQL 与湖表，位点与积压可观测。下游故障不阻塞采集主链路。
- **数据模型（V36）**：`ingest_buffer_offset`（topic/partition/offset、tenant_id、状态、更新时间）、`ingest_buffer_metric`（速率、积压、重试）。
- **接口 / 前端**：`GET /api/v1/monitor/ingest-buffer`；监控页新增写入缓冲水位与积压。
- **验收**：峰值 10 万行/秒持续写入不阻塞主链路；重复投递不重复落库；湖表/热表任一故障可恢复且不丢数据；端到端可见 <1s（热表+快照）。

#### 3.2.5 去重分层与幂等下沉（`dedup-tiering`，P1）
- **功能**：去重从 biz 库单表 1:1 登记升级为分层：批次幂等优先；去重表按时间分区 + TTL 清理；可选布隆过滤/唯一约束下沉到目标存储；清理不影响幂等正确性。
- **数据模型（V36）**：`dedup_partition_meta`（分区、保留策略、清理记录）；`result_dedup` 按 `create_time` 分区（expand-contract 迁移）。
- **接口**：`GET /api/v1/system/dedup/stats`。
- **验收**：千亿结果不产生等量业务库去重记录；重复数据仍被拦截；清理与分区滚动不阻塞写入。

#### 3.2.6 权限决策缓存与脱敏投影（`policy-decision-cache`，P0）
- **功能**：行级/字段级数据权限与脱敏决策结果缓存（租户/角色/用户/资源作用域键，含权限版本），写侧预计算多套脱敏投影，读侧按投影访问；权限/脱敏变更事件广播失效；越权与绕过行为检测审计。
- **数据模型（V36）**：`policy_decision_version`（资源、版本号、生效时间）、`desensitize_projection`（逻辑表、角色/分级、字段投影定义、状态）。
- **接口**：`GET /api/v1/data-perm/decisions/cache-stats`。
- **验收**：高 QPS 下鉴权/脱敏不逐行回退数据库；权限变更后缓存及时失效；跨租户/跨角色缓存不可复用；越权 0 放行。

#### 3.2.7 审计流式化与分层留存（`audit-streaming`，P1）
- **功能**：控制面（审批/权限/配置/凭证/租户变更）保留全量哈希链审计；数据面访问审计走流式写入 + 聚合/采样与指标化，避免 10⁷ QPS 下逐条落 MySQL；支持按租户/用户检索与证据导出。
- **数据模型（V36）**：`audit_stream_cursor`（流位点）；`audit_log` 保留控制面全量，数据面新增聚合指标表 `audit_access_stat`。
- **接口**：`GET /api/v1/audit/stream-stats`。
- **验收**：控制面审计 100% 可验证防篡改（衔接 M8 `audit-integrity`）；数据面审计不影响查询/写入延迟；可按租户/用户检索并满足审计留存要求。

### 3.3 M11 验收基线

- 10⁹ 结果行、10⁷ 业务元数据下功能与查询回归通过；
- 热点/点查 p99 < 50ms（缓存命中 < 10ms）；写入 ack p99 < 10ms；端到端可见 < 1s；
- 源站 1 万 QPS 混合压测（读多写少 + 元数据查询）通过，无越权与数据串租户；
- 既有单租户与存量 `r_<demandId>` 结果表双读兼容不回退。

---

## 4. 迭代十二（M12）千亿湖仓与极速访问服务

### 4.1 目标与边界

在 M11 底座上引入湖仓与列存 MPP，落地物化/缓存/查询网关/推送分流，达成 10¹¹ 行长期保留、冷热统一秒级查询、热点毫秒级响应、可推送场景 90%+ 走推送。**不改变采集主链路与唯一入库入口；引擎不可用时回退热表与既有查询路径。**

### 4.2 能力与详细设计

#### 4.2.1 湖仓统一存储与查询（`lakehouse`，扩展，P0）
- **功能**：基于对象存储（S3/MinIO 兼容）+ 开放表格式（Iceberg/Paimon）的统一湖仓：长期保留全部历史结果、冷热统一查询、分区/列统计/压缩、快照与时间旅行；隐私计算预留。
- **数据模型（规划 V37）**：`lake_table_meta`（逻辑表、湖表位置、格式、分区、状态）、`lake_partition_stat`（分区、行数、大小、最后提交）。
- **接口**：`GET /api/v1/lakehouse/tables`。
- **验收**：10¹¹ 行长期保留可查；冷热统一查询无需恢复等待；对象存储/湖仓故障不影响热链路与采集。

#### 4.2.2 列存 MPP 与物化引擎（`columnar-mpp`，P0）
- **功能**：列存 MPP（Doris/StarRocks/ClickHouse 或云托管）承载高选择性查询与聚合，向量化执行、分区裁剪、查询下推；与湖仓/热 MySQL 路由协同，不可用自动回退并告警。
- **接口**：`GET /api/v1/analytics/health`。
- **验收**：常见聚合 P95 秒级、热点物化毫秒级；引擎故障回退可用；查询下推/分区裁剪生效。

#### 4.2.3 物化视图与预聚合（`materialized-view`，P0）
- **功能**：基于语义层指标定义物化视图/预聚合，增量或定时刷新，发布为数据服务与快照；刷新失败回退最近快照；支持租户隔离视图。
- **数据模型（V37）**：`materialized_view_def`（定义、指标引用、刷新策略、租户范围）、`materialized_view_snapshot`（快照、版本、行数、状态）。
- **接口**：`GET/POST /api/v1/materialized-views`、`POST /api/v1/materialized-views/{id}/refresh`。
- **验收**：物化结果与明细口径一致；刷新不影响查询可用性；热点指标 p99 毫秒级。

#### 4.2.4 统一查询网关与查询预算（`query-gateway`，P0）
- **功能**：所有结果查询/数据服务/订阅/NL2SQL 经统一查询网关：查询预算（扫描行数、时限、并发、超时）、keyset 分页替代 OFFSET、COUNT 预计算/缓存、慢查询熔断、防大查询与异步导出、查询路由（缓存 → 列存/物化 → 湖仓 → MySQL）。
- **数据模型（V37）**：`query_budget_policy`（场景/租户/角色的行数、时限、并发、超时）、`query_audit_stat`（聚合统计）。
- **接口 / 前端**：`POST /api/v1/query-gateway/query`、`GET /api/v1/query-gateway/budgets`；前端查询页展示预算与异步导出入口。
- **验收**：超预算查询被拦截或转异步；深分页无 OFFSET 退化；查询延迟与回源符合 SLO；NL2SQL 只经网关只读访问。

#### 4.2.5 多级结果缓存与租户作用域键（`result-cache`，P0）
- **功能**：本地缓存 + Redis 集群 + 结果快照多级缓存；缓存键纳入租户/角色/权限版本/脱敏投影；热点快照与物化结果常驻；变更事件精准失效与击穿/雪崩防护。
- **数据模型（V37）**：`query_cache_rule`（缓存对象、TTL、失效事件、作用域）。
- **接口**：`GET /api/v1/cache/stats`、`POST /api/v1/cache/invalidate`。
- **验收**：热点查询 p99 毫秒级；跨租户/角色缓存不可复用；失效后一致性可验证。

#### 4.2.6 推送优先消费分流（`push-channel`，P0）与 `kafka-stream`（扩展）
- **功能**：订阅/Sink/Webhook/Kafka 事件流主动投递替代高频拉取；按租户/订阅/数据类型分 Topic 与分区，至少一次、有序、位点监控与重放；受订阅授权与数据范围约束。
- **数据模型（V37）**：`push_subscription_cursor`（订阅位点）、`stream_topic_meta`（主题、分区、保留策略）。
- **接口**：`GET /api/v1/push/subscriptions/status`、`GET /api/v1/streams/topics`、`GET /api/v1/streams/consumer-offsets`。
- **验收**：可推送场景 90%+ 走推送；推送故障可回补；越权主题不可消费；不重复/不丢关键事件。

#### 4.2.7 数据资产目录（`asset-catalog`，扩展，P1）
- **功能**：以逻辑结果表/湖表为资产单元编目，挂接语义层、血缘、质量与分级，支撑检索、申请、服务化、资产健康评分与租户可见范围。
- **数据模型（V37）**：`asset_catalog`（资产、类型、所属租户、分级、健康分、状态）、`asset_apply`（申请与授权）。
- **接口 / 前端**：`GET /api/v1/assets`、`POST /api/v1/assets/{id}/apply`；资产目录页与检索。
- **验收**：资产可检索、可申请、可追溯血缘；租户仅见授权资产。

### 4.3 M12 验收基线

- 10¹¹ 行长期保留数据集（可构造压缩/仿真数据集）上，时间窗/主键选择性查询 P95 秒级、热点/物化 p99 毫秒级；
- 推送分流 90%+，源站回源受控；
- 多租户并发隔离压测：单租户压满不影响其他租户 p99 劣化 >20%；
- 列存/湖仓/缓存故障自动回退，采集主链路与既有查询不中断。

---

## 5. 迭代十三（M13）云上托管与单元化弹性

### 5.1 目标与边界

面向云上规模化与千万 QPS 峰值：云托管组件切换、单元化与多可用区多活、边缘缓存与快照静态化、弹性扩缩与容量门禁、租户成本分摊；保留私有化轻量降级档，与集群档共用代码与 schema。

### 5.2 能力与详细设计

#### 5.2.1 云上托管与组件抽象（`cloud-managed`，P0）
- **功能**：切换云托管组件——对象存储（S3/OSS）、托管 Kafka、托管 OLAP/湖仓、托管分布式 MySQL、API 网关、CDN 与 KMS；保留存储/消息/查询/KMS 抽象与私有化实现；迁移双跑与配置切换可回退。
- **数据模型（V38）**：`cloud_component_binding`（组件类型、托管地址、凭据引用、主备/双跑状态、切换记录）。
- **接口**：`GET /api/v1/system/runtime-profile`。
- **验收**：同一版本可在云托管与私有化形态运行；迁移过程业务不中断；组件切换可回退。

#### 5.2.2 单元化与多可用区多活（`cell-multi-region`，P0）
- **功能**：按租户/地域单元化部署（每单元独立服务、缓存、消息、数据分片）；同城多可用区多活、单元故障隔离、租户专属单元、跨单元路由与数据驻留策略；容灾演练与切换。
- **数据模型（V38）**：`cell_route`（单元、地域、接入地址、状态）、`tenant_cell_binding`（租户→单元/驻留策略）。
- **接口**：`GET /api/v1/system/cells/status`。
- **验收**：单单元故障不影响其他租户；租户可指定单元；同城多活 RPO≈0、RTO 分钟级。

#### 5.2.3 边缘缓存与快照静态化（`edge-cache`，P0）
- **功能**：热点查询结果/快照生成签名化静态视图经 CDN/边缘缓存；边缘校验租户与授权签名与短 TTL；未命中回源到查询网关且回源受限流与合并保护。
- **数据模型（V38）**：`edge_cache_rule`（对象、TTL、签名策略、回源上限、租户范围）。
- **接口**：`GET /api/v1/edge/cache/rules`。
- **验收**：千万 QPS 峰值模拟下 ≥99.9% 命中边缘/缓存/推送，源站回源 ≤1 万 QPS；越权/过期快照不可访问。

#### 5.2.4 弹性扩缩与容量门禁（`elastic-scaling`，P0）
- **功能**：基于队列积压、QPS、延迟、CPU、缓存命中的自动扩缩（服务/执行器/查询层副本）；容量基线与压测门禁纳入流水线；热点自动隔离与限流；容量报告与水位预测。
- **数据模型（V38）**：`capacity_baseline`（场景、目标值、实测值、版本、结论）、`scaling_event`（扩缩事件、触发指标、结果）。
- **接口**：`GET /api/v1/capacity/baselines`、`GET /api/v1/capacity/scaling-events`。
- **验收**：压测门禁不达标阻断发布；指标触发扩缩生效；容量基线可追溯。

#### 5.2.5 租户成本分摊与 FinOps（`finops-metering`，P1）
- **功能**：在 M9 计量基础上按租户/部门/需求分摊存储、计算、查询、Token 与出口成本，支持预算告警、超额策略与优化建议；作为云上托管与多租户定价依据。
- **数据模型（V38）**：`finops_budget`（范围、周期、预算、告警阈值、超额策略）、`finops_cost_report`（周期、范围、成本项、金额/用量）。
- **接口**：`GET /api/v1/finops/cost`、`GET/POST /api/v1/finops/budgets`。
- **验收**：成本可按租户核对与导出；预算超限告警/限流生效；计费口径可审计。

#### 5.2.6 私有化轻量降级交付档（`priv-degrade-tier`，P1）
- **功能**：面向中小规模的私有化轻量档：仅 MySQL+Redis+RabbitMQ+MinIO 单套即可运行（无 Kafka/列存/湖仓/边缘），自动降级为 M6~M11 能力并保留主链路与合规红线；与集群档共用 schema、接口与权限模型。
- **数据模型（V38）**：`runtime_profile`（部署档位、组件探测结果、启用/降级能力）。
- **接口**：`GET /api/v1/system/profile`。
- **验收**：轻量档完整跑通需求→采集→入库→查询主链路；降级不绕过权限/脱敏/审计；与集群档可升级迁移。

### 5.3 M13 验收基线

- 千万 QPS 峰值模拟（边缘/缓存/推送命中 ≥99.9%，源站回源 ≤1 万 QPS）通过；
- 同可用区缓存 p99 毫秒级；租户级 RTO/RPO 达标；
- 弹性扩缩与容量门禁生效；成本可按租户核算；
- 私有化轻量档回归通过且与集群档数据互通可升级。

---

## 6. 对现有规划的修订（M6~M10 与 Phase2.7）

| 迭代 / 文档 | 修订点 |
| --- | --- |
| M6（Phase2.7） | `data-service-publish`、`data-subscription`、`semantic-layer`、`ai-data-qa` 的读路径统一经 M12 `query-gateway`；补"读路由（只读副本/物化/列存/湖仓）+ 查询预算 + 结果缓存"；`ai-data-qa` 只查物化/受限视图 |
| M7（Phase2.7） | Quartz 拆多集群/分片调度；RabbitMQ 分队列与消费并发；补并发任务上限与队列积压阈值指标；`executor-scaling` 接入 M13 弹性扩缩 |
| M8（Phase2.7） | `data-lifecycle` 扩展为分层生命周期（热窗口/湖表/冷归档统一可查 + 去重登记清理 + 分区滚动）；`audit-integrity` 区分控制面全量哈希链与数据面流式聚合；`kms-key-rotation` 支持租户级密钥 |
| M9（Phase2.7） | `metering-billing` 作为 M13 `finops-metering` 前置，配额/限流下沉到租户；`template-market` 安装前增加租户与容量校验 |
| M10（Phase2.7） | AI 能力全部作为消费方经查询网关/工具层访问，不直连结果库；多模态结果只经 `IngestService` 与 `ingest-buffer` 落库 |
| FUTURE | `multi-tenant`→M11、`lakehouse`→M12、`kafka-stream`→M12、`asset-catalog`→M12（本文档细化并前移）；保留 `cdc`、`ai-autonomous-pipeline`、`ai-capability-ecosystem` 为远期 |

---

## 7. 迁移与兼容性规划（均未创建）

| 迁移 | 对应迭代 | 主要变更（示意） |
| --- | --- | --- |
| `biz/V36__capacity_and_tenant_base.sql` | 迭代十一 | `tenant`、`tenant_member`、`tenant_route`、`shard_route`、`shard_migration_task`、`result_partition_meta`、`ingest_buffer_offset`、`ingest_buffer_metric`、`dedup_partition_meta`、`policy_decision_version`、`desensitize_projection`、`audit_stream_cursor`、`audit_access_stat`；业务表与 `result_table_meta` 增 `tenant_id`/`storage_tier`/`physical_table` 等列（只增不减，默认租户回填） |
| `biz/V37__lakehouse_and_query_service.sql` | 迭代十二 | `lake_table_meta`、`lake_partition_stat`、`materialized_view_def`、`materialized_view_snapshot`、`query_budget_policy`、`query_cache_rule`、`push_subscription_cursor`、`stream_topic_meta`、`asset_catalog`、`asset_apply` |
| `biz/V38__cloud_and_cell.sql` | 迭代十三 | `cloud_component_binding`、`cell_route`、`tenant_cell_binding`、`edge_cache_rule`、`capacity_baseline`、`scaling_event`、`finops_budget`、`finops_cost_report`、`runtime_profile` |

所有迁移遵循 MySQL 5.7 兼容与 expand-contract（先只增列/增表 + 双读兼容，稳定后再清理旧结构）；分区变更（`result_dedup`、统一结果热表、`result_table_meta`）采用在线迁移与双读校验，不要求停机；新增权限点（如 `tenant:manage`、`shard:manage`、`query_budget:manage`、`finops:view` 等）由权限配置增量维护，具体命名落地评审确认。

---

## 8. 容量验收与压测方法

| 场景 | 目标 | 方法 |
| --- | --- | --- |
| 元数据规模与并发 | 10⁷ 需求/字段/映射；1k QPS 元数据查询 p99 < 100ms；CRUD 混合不降级 | 造数 + JMeter/k6 混合场景，验证分片路由与缓存 |
| 写入吞吐 | 平均 1k 行/秒、峰值 10 万行/秒持续 30 分钟；ack p99 < 10ms；端到端可见 <1s；0 丢失/0 重复 | 多执行器 + Kafka 缓冲压测，注入下游故障验证恢复与幂等 |
| 热点查询与千万 QPS | 模拟 10⁷ QPS 峰值（≥99.9% 命中边缘/缓存/推送），源站回源 ≤1 万 QPS；缓存命中 p99 < 10ms | 边缘/缓存压测 + 回源限流验证；采样真实查询分布 |
| 物化与聚合查询 | 热点物化 p99 毫秒级；并发 100 的聚合 P95 秒级 | 语义层物化对比明细口径，压测列存/MPP |
| 千亿历史查询 | 时间窗 + 选择性条件 P95 < 1~2s；点查毫秒~百毫秒 | 构造 10¹¹ 行压缩/仿真数据集，分区裁剪与索引命中验证 |
| 多租户隔离 | 单租户压满不影响其他租户 p99 劣化 >20%；跨租户访问 0 放行 | 池化/专属两类租户混压 + 越权测试用例 |
| 故障与降级 | 列存/湖仓/缓存/边缘/Kafka 任一故障：主链路不中断、恢复无丢失、自动回退 | 混沌演练 + 组件摘除；比对 SLO 与数据一致性 |
| 容量门禁 | 每次发布前容量基线跑通，不达标阻断发布 | 流水线接入容量基线报告与对比 |

---

## 9. 关键决策与待确认

**已定原则**

1. 读侧 CQRS：数据服务/订阅/语义层/NL2SQL 不与采集写入争抢同一 MySQL 结果库。
2. 取消"一需求一物理表"硬约束，改为逻辑表映射 + 统一分区热表 + 湖表；超大热需求保留独立热分区。
3. `IngestService` 保持唯一受控入库入口；Kafka 缓冲与异步双写在其内部，无旁路。
4. 多租户与容量底座同步推进（`multi-tenant` 前移为 M11）；租户分级池化/专属单元。
5. 长期保留 + 秒级查询采用湖仓统一查询平面（对象存储 + 开放表格式 + 列存/MPP + 物化缓存），不做"先恢复再查"。
6. 毫秒级按分层 SLO 执行：点查/快照/物化毫秒级，复杂分析秒级；写入 ack 毫秒级、端到端可见 <1s。
7. 双档交付：私有化轻量降级档与云上集群托管档共用 schema/接口/权限模型。

**待确认（不阻塞 M11 启动，落地评审逐项确认）**

| 事项 | 影响 |
| --- | --- |
| 单次响应平均字节数与 payload 上限（决定出口带宽与边缘/CDN 成本） | `edge-cache`、`query-gateway` 预算与成本 |
| 查询类型占比（点查/最新快照/时间窗列表/聚合报表） | 物化、列存与缓存投入比例 |
| 毫秒 SLO 的测量点（边缘 vs 源站）与 p99/平均口径 | 验收基线与压测判定 |
| "写入延迟"口径（DB ack vs 端到端可见） | `ingest-buffer` 与快照刷新策略 |
| 云厂商/区域、数据驻留与出境要求、预算上限 | `cloud-managed`、`cell-multi-region`、`finops-metering` |
| 列存与分布式 MySQL 选型（自建/托管；Doris/StarRocks/ClickHouse；PolarDB/TiDB/OceanBase） | M11/M12 部署形态与信创适配 |
| 边缘缓存是否允许承载结果快照及其最大 TTL | `edge-cache` 安全策略 |
| 私有化轻量档的最小硬件规格与降级能力清单 | `priv-degrade-tier` 验收范围 |

---

## 10. 红线与约束

- 所有进入平台的数据仍经 `IngestService` 唯一受控入库（映射/去重/质量/加密/水位/审计约束链），缓冲、双写、湖表与缓存不构成旁路。
- 凭证明文永不落库、不进日志/审计/前端/AI，也不落入湖表/缓存/边缘快照。
- 多租户隔离：业务元数据、结果、缓存键、消息主题、KMS 密钥、审计均带 `tenant_id`；跨租户访问与缓存复用 0 放行。
- 脱敏与行级/字段级权限不得因缓存、物化、湖仓或边缘快照而降级；预计算投影必须与权限版本一致。
- 控制面审计全量、可验证、防篡改；数据面访问审计采样/聚合但不丢失合规要求的检索能力。
- 降级路径必须可用：列存、湖仓、缓存、边缘、Kafka 任一不可用，自动回退热表/既有链路，采集主链路不中断；轻量档不绕过权限/脱敏/审计。
- 迁移遵循 MySQL 5.7 兼容与 expand-contract，不做破坏性删列迁移；存量单租户与旧结果表双读兼容不回退。
