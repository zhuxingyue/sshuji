# 数据采集平台 V1.2 — Phase2 数据模型设计（数据建模与治理）

> 输出人：数据建模工程师 储海量 ｜ 阶段：Phase 2 专项设计
> 依据：《数据采集平台需求规格说明书 V1.2》（评审稿）第 5 章 5.2–5.18 全文、4.2.3 字段映射规则、7.7 数据保留与容量；Phase1 总体架构方案（梁承宇）第 5.1 数据流转与存储概要；Phase1 场景与 MVP 范围（许可研）
> 范围声明：本文只做数据建模与治理。不重复总体架构、不写用户故事、不做智能体编排/前后端设计。所有不确定处以【待确认】标注，容量与权重均给出假设前提，不编造。
> 硬约束沿用：Spring Boot 3 + MySQL 8；业务库与结果库物理分离；结果按时间分区；JSON 字段用 MySQL 8 JSON 类型；DB 版本化用 Flyway。

---

## 0. 一句话数据建模原则

**以 `collect_demand.demand_id` 为唯一业务主轴，主键逻辑关联而不建跨表物理外键；主数据归业务库、高并发结果数据归结果库物理分离并按时间分区；每张表自带审计字段与软删除，以"可向前演进（expand-contract）"为第一约束，宁可多一张关联表也不把多值关系硬塞进字段。**

三条落地准则：
1. **单一主轴**：`demand_id` 贯穿需求→映射→任务→执行→结果→质量→血缘→审批→审计；`job_id`/`batch_no`/`trace_id` 为次级关联键，均可反查 `demand_id`。
2. **库分离、表分区**：业务库承载低并发主数据，结果库承载高并发写入并在线只留热数据；不做跨库 JOIN，跨库关系靠 ID + 事件。
3. **演进优先**：所有变更走 Flyway 向前兼容脚本，破坏性变更走"扩展→双写→回填→切读→收缩"，禁止一次性 DROP/改语义。

---

## 1. 实体与关系（概念模型）

### 1.1 实体清单（口径澄清）

PRD 第 5 章正文按 **17 个小节（5.2–5.18）** 组织，其中 5.7（权限 5 张）、5.11（元数据/血缘 2 张）、5.12（告警 2 张）、5.13（审批 2 张）为合并小节，**实际物理表 24 张**。team-lead 任务书中的"18 张表"应为按小节口径的概数，本方案按 **24 张实际表** 全量覆盖，并在第 9 节提出若干"建议新增表"（受 MVP 范围约束，是否本期落地见【待确认】）。

| 域 | 表 | 说明 | 关键属性 |
|---|---|---|---|
| 采集主链路 | `collect_demand` | 需求主表，全平台主轴 | demand_id, source_id, field_list, status, version |
| 采集主链路 | `field_mapping` | 字段映射规则 | mapping_id, demand_id, source_field→result_field |
| 采集主链路 | `collect_result` | 采集结果（结果库） | result_id, demand_id, job_id, batch_no, data_md5 |
| 采集主链路 | `collect_job` | 定时任务配置 | job_id, demand_id, cron_expr, depends_on |
| 采集主链路 | `job_exec_log` | 执行日志（结果库） | log_id, job_id, trace_id, exec_status, exec_type |
| 权限鉴权 | `sys_user` | 账号 | user_id, username, password_hash, dept |
| 权限鉴权 | `sys_role` | 角色（内置8+自定义） | role_id, role_code |
| 权限鉴权 | `sys_user_role` | 用户-角色关联 | user_id, role_id |
| 权限鉴权 | `sys_permission` | 功能/数据权限 | perm_id, perm_code, perm_type, parent_id |
| 权限鉴权 | `api_credential` | 开放 API 密钥 | app_key, app_secret, limit_qps, quota |
| 数据源与合规 | `data_source` | 数据源注册 | source_id, conn_config, credential_ref, auth_basis |
| 数据源与合规 | `desensitize_rule` | 脱敏规则 | rule_id, field_name, mask_rule, scope |
| 数据源与合规 | `audit_log` | 操作审计 | log_id, user_id, module, action, biz_id |
| 质量治理 | `quality_rule` | 质量规则 | rule_id, demand_id, rule_type, rule_expr, action |
| 质量治理 | `quality_result` | 批次质量结果（结果库） | qr_id, demand_id, batch_no, score |
| 质量治理 | `metadata_asset` | 元数据资产 | asset_id, asset_type, security_level |
| 质量治理 | `data_lineage` | 数据血缘（字段级） | lineage_id, src_asset→dst_asset, field_name |
| 监控审批 | `alert_rule` | 告警规则 | rule_id, metric, threshold, notify_channel |
| 监控审批 | `alert_record` | 告警记录 | record_id, rule_id, handle_status |
| 监控审批 | `approval_flow` | 审批流配置 | flow_id, biz_type, node_config |
| 监控审批 | `approval_record` | 审批记录 | record_id, biz_id, approver_id, action |
| 自动化采集 | `custom_script` | 自定义脚本 | script_id, demand_id, content_hash, version |
| 自动化采集 | `api_collect_config` | 接口采集配置（双视图唯一源） | config_id, config_json, form_schema_version |
| 自动化采集 | `script_debug_log` | 调试记录（结果库） | debug_id, biz_id, result_preview, trace_id |

### 1.2 关系说明

| 关系 | 基数 | 说明 |
|---|---|---|
| data_source → collect_demand | 1:N | 一个数据源被多需求引用，逻辑外键 source_id |
| data_source → collect_job | 1:N | 任务按 source_id 施加频率/并发约束 |
| collect_demand → field_mapping | 1:N | 一需求多字段映射，按 version 多版本 |
| collect_demand → collect_job | 1:N | 一需求可建多个不同频率任务 |
| collect_job → collect_result / collect_demand → collect_result | N:1 / 1:N | 结果同时绑定 job_id 与 demand_id，双向上溯 |
| collect_job → job_exec_log | 1:N | 每次执行一条日志，trace_id 贯通 |
| collect_demand → quality_rule / quality_result | 1:N | 规则按需求配，结果按批次算 |
| collect_job → quality_result | 1:N | 质量结果绑定 job_id + batch_no |
| metadata_asset ↔ data_lineage | 1:N | 血缘边连接源/目标资产，字段级追溯 |
| sys_user ↔ sys_role | M:N | 经 sys_user_role；role↔permission 需补关联表（见 9.2） |
| alert_rule → alert_record | 1:N | 规则命中生成记录，支持收敛 |
| approval_flow → approval_record | 1:N | biz_type 决定走哪条流，biz_id 指向业务对象 |
| custom_script / api_collect_config → collect_demand | N:1 | 首次保存自动生成轻量需求，共用 demand_id |
| custom_script / api_collect_config → script_debug_log | 1:N | biz_type+biz_id 定位调试对象 |

### 1.3 ER 全景图

```mermaid
erDiagram
    DATA_SOURCE ||--o{ COLLECT_DEMAND : "source_id 1:N"
    DATA_SOURCE ||--o{ COLLECT_JOB : "source_id 1:N"
    COLLECT_DEMAND ||--o{ FIELD_MAPPING : "demand_id 1:N"
    COLLECT_DEMAND ||--o{ COLLECT_JOB : "demand_id 1:N"
    COLLECT_DEMAND ||--o{ COLLECT_RESULT : "demand_id 1:N"
    COLLECT_JOB ||--o{ COLLECT_RESULT : "job_id 1:N"
    COLLECT_JOB ||--o{ JOB_EXEC_LOG : "job_id 1:N"
    COLLECT_DEMAND ||--o{ JOB_EXEC_LOG : "demand_id 1:N"
    COLLECT_DEMAND ||--o{ QUALITY_RULE : "demand_id 1:N"
    COLLECT_DEMAND ||--o{ QUALITY_RESULT : "demand_id 1:N"
    COLLECT_JOB ||--o{ QUALITY_RESULT : "job_id 1:N"
    METADATA_ASSET ||--o{ DATA_LINEAGE : "src_asset"
    METADATA_ASSET ||--o{ DATA_LINEAGE : "dst_asset"
    COLLECT_DEMAND ||--o{ DATA_LINEAGE : "demand_id"
    SYS_USER ||--o{ SYS_USER_ROLE : "user_id"
    SYS_ROLE ||--o{ SYS_USER_ROLE : "role_id"
    SYS_ROLE ||--o{ SYS_PERMISSION : "role_perm 建议补关联表"
    SYS_USER ||--o{ AUDIT_LOG : "user_id"
    ALERT_RULE ||--o{ ALERT_RECORD : "rule_id"
    COLLECT_DEMAND ||--o{ ALERT_RECORD : "demand_id"
    APPROVAL_FLOW ||--o{ APPROVAL_RECORD : "flow_id"
    CUSTOM_SCRIPT ||--o| COLLECT_DEMAND : "自动生成轻量需求"
    API_COLLECT_CONFIG ||--o| COLLECT_DEMAND : "自动生成轻量需求"
    CUSTOM_SCRIPT ||--o{ SCRIPT_DEBUG_LOG : "biz_type+biz_id"
    API_COLLECT_CONFIG ||--o{ SCRIPT_DEBUG_LOG : "biz_type+biz_id"
    DESENSITIZE_RULE }o--o{ SYS_ROLE : "scope 生效范围"
    COLLECT_DEMAND ||--o{ CUSTOM_SCRIPT : "demand_id"
    COLLECT_DEMAND ||--o{ API_COLLECT_CONFIG : "demand_id"
```

> **关联纪律（对齐架构师原则）**：ER 图表达的是**逻辑关系**。物理上除 `sys_user_role` 等极少数强约束关联外，**一律不建跨表外键**（UUID/雪花 ID 无局部性、跨库表无法建 FK、分库分表后 FK 失效），完整性与级联在应用层 + 领域事件保证。所有表统一 `utf8mb4` / `utf8mb4_0900_ai_ci`，主键用 VARCHAR(32) 业务串或 BIGINT 雪花 ID【待确认 ID 生成策略：业务串可读 vs 雪花 ID 索引局部性】。

---

## 2. 分域逻辑模型

> 说明：`create_time`/`update_time` 统一为 `DATETIME(3)` 毫秒精度（trace 排序需要），`is_deleted` 为软删除标记（默认 0）。PRD 未列的补齐字段以 **【补】** 标注。

### 2.1 采集主链路域

#### 2.1.1 collect_demand（业务库，核心主表）

| 字段 | 类型 | 必填 | 默认值 | 说明 |
|---|---|---|---|---|
| demand_id | VARCHAR(32) | 是 | — | 主键，需求编号，全平台关联主键 |
| demand_name | VARCHAR(128) | 是 | — | 需求名称 |
| source_id | VARCHAR(32) | 是 | — | 逻辑外键 → data_source |
| source_type | VARCHAR(16) | 是 | — | DB/API/FILE/WEB，字典约束 |
| source_config | JSON | 是 | — | 连接与采集参数，敏感项加密或引用 |
| field_list | JSON | 是 | — | 字段清单及业务口径 |
| priority | TINYINT | 否 | 3 | 1–5 |
| owner_id | VARCHAR(32) | 是 | — | 需求负责人 user_id |
| status | VARCHAR(16) | 是 | 待审核 | 待审核/已生效/采集中/已完成/已驳回/已归档 |
| auth_basis | VARCHAR(64) | 否【补】 | NULL | 授权依据，PRD 4.1 要求提交时登记，5.2 表缺；硬门禁字段 |
| version | INT | 是 | 1 | 当前版本号，历史版本另见 9.6 |
| create_time | DATETIME(3) | 是 | CURRENT_TIMESTAMP(3) | 【补】 |
| update_time | DATETIME(3) | 是 | CURRENT_TIMESTAMP(3) | 【补】ON UPDATE |
| is_deleted | TINYINT(1) | 是 | 0 | 【补】软删除 |

主键 `demand_id`；索引 `idx_source(source_id)`、`idx_owner_status(owner_id,status)`、`idx_status_time(status,create_time)`。

#### 2.1.2 field_mapping（业务库）

| 字段 | 类型 | 必填 | 默认值 | 说明 |
|---|---|---|---|---|
| mapping_id | VARCHAR(32) | 是 | — | 主键 |
| demand_id | VARCHAR(32) | 是 | — | 逻辑外键 → collect_demand |
| version | INT | 是 | 1 | 【补】映射版本，与 demand version 对齐 |
| result_field | VARCHAR(64) | 是 | — | 结果表目标字段 |
| source_field | VARCHAR(128) | 是 | — | 源字段名或 JSONPath/XPath |
| data_type | VARCHAR(16) | 是 | — | 字符串/整型/浮点/日期/布尔 |
| transform_rule | VARCHAR(255) | 否 | NULL | 去空格/日期格式化/单位换算，复杂规则建议 JSON【见 9.7】 |
| validate_rule | VARCHAR(255) | 否 | NULL | 非空/正则/枚举，MVP 兼作基础质量校验 |
| default_value | VARCHAR(255) | 否【补】 | NULL | PRD 4.2.3 有、5.3 表缺，补齐 |
| is_required | TINYINT(1) | 是 | 0 | 是否必填 |
| biz_meaning | VARCHAR(255) | 否【补】 | NULL | 业务含义/口径，PRD 4.2.3 有、5.3 表缺，沉淀元数据 |
| create_time / update_time | DATETIME(3) | 是 | — | 【补】 |

主键 `mapping_id`；唯一键 `uk_demand_ver_field(demand_id,version,result_field)`；索引 `idx_demand(demand_id)`。

#### 2.1.3 collect_result（结果库，分区表）

| 字段 | 类型 | 必填 | 默认值 | 说明 |
|---|---|---|---|---|
| result_id | BIGINT | 是 | AUTO | 自增；分区表需与 collect_time 组联合主键（见 3.3） |
| demand_id | VARCHAR(32) | 是 | — | 逻辑外键 → collect_demand |
| job_id | VARCHAR(32) | 是 | — | 逻辑外键 → collect_job |
| batch_no | VARCHAR(32) | 是 | — | 批次号，回溯与重跑 |
| watermark | VARCHAR(64) | 否 | NULL | 增量水位线 |
| collect_time | DATETIME(3) | 是 | — | 采集时间；**分区键** |
| result_data | JSON | 是 | — | 结构化结果（JSON 单表方案，见 9.8） |
| data_md5 | CHAR(32) | 是 | — | 数据指纹，去重（去重机制见 6.4/9.3） |
| status | VARCHAR(16) | 是 | 正常 | 正常/异常隔离/已脱敏/已归档 |
| create_time | DATETIME(3) | 是 | CURRENT_TIMESTAMP(3) | 【补】 |

主键 `(result_id,collect_time)`；索引 `idx_demand_time(demand_id,collect_time)`、`idx_job_batch(job_id,batch_no)`、`idx_md5(demand_id,data_md5)`。

#### 2.1.4 collect_job（业务库）

| 字段 | 类型 | 必填 | 默认值 | 说明 |
|---|---|---|---|---|
| job_id | VARCHAR(32) | 是 | — | 主键 |
| demand_id | VARCHAR(32) | 是 | — | 逻辑外键 → collect_demand |
| source_id | VARCHAR(32) | 是 | — | 逻辑外键 → data_source |
| cron_expr | VARCHAR(64) | 是 | — | 调度表达式 |
| depends_on | JSON | 否【补】 | NULL | PRD 为 VARCHAR(255)，改 JSON 支持多前驱 DAG（见 9.9） |
| concurrency | INT | 是 | 1 | 并发上限 |
| job_status | VARCHAR(16) | 是 | 启用 | 启用/停用 |
| retry_times | TINYINT | 是 | 3 | 重试次数 |
| retry_interval | INT | 是 | 60 | 重试间隔（秒） |
| timeout | INT | 是 | 300 | 执行超时（秒） |
| notify_url | VARCHAR(255) | 否 | NULL | Webhook 回调 |
| exec_type_default | VARCHAR(16) | 否【补】 | manual | 任务执行类型默认值：manual/ai_generated/custom_script/api_config |
| create_time / update_time | DATETIME(3) | 是 | — | 【补】 |
| is_deleted | TINYINT(1) | 是 | 0 | 【补】 |

主键 `job_id`；索引 `idx_demand(demand_id)`、`idx_source_status(source_id,job_status)`。

#### 2.1.5 job_exec_log（结果库，分区表）

| 字段 | 类型 | 必填 | 默认值 | 说明 |
|---|---|---|---|---|
| log_id | BIGINT | 是 | AUTO | 主键（联合，见 3.3） |
| job_id | VARCHAR(32) | 是 | — | 逻辑外键 → collect_job |
| demand_id | VARCHAR(32) | 是 | — | 冗余，便于按需求直查 |
| trace_id | VARCHAR(64) | 是 | — | 全链路追踪标识 |
| start_time | DATETIME(3) | 是 | — | 开始时间；**实际分区键**（PRD/架构师称 collect_time，本表无此字段，见 9.4） |
| end_time | DATETIME(3) | 否 | NULL | 结束时间 |
| duration | INT | 否 | NULL | 耗时（毫秒） |
| row_count | INT | 是 | 0 | 采集条数 |
| exec_status | VARCHAR(16) | 是 | — | 运行中/成功/失败/超时 |
| exec_type | VARCHAR(16) | 是 | manual | ai_generated/custom_script/api_config/manual |
| error_msg | TEXT | 否 | NULL | 异常信息 |

主键 `(log_id,start_time)`；索引 `idx_job_time(job_id,start_time)`、`idx_demand_time(demand_id,start_time)`、`idx_trace(trace_id)`。

### 2.2 权限鉴权域（业务库）

| 表 | 关键字段 | 主键 / 关系 |
|---|---|---|
| `sys_user` | user_id, username, password_hash, dept, status, sso_subject【补】, last_login_time【补】, pwd_fail_count【补】 | PK(user_id)；username 唯一；sso_subject 支撑 SSO 对接 |
| `sys_role` | role_id, role_name, role_code, built_in【补】, description【补】 | PK(role_id)；role_code 唯一；内置 8 角色 built_in=1 禁删 |
| `sys_user_role` | user_id, role_id, grant_time【补】 | 联合 PK(user_id,role_id)；唯一 M:N 关联 |
| `sys_permission` | perm_id, perm_code, perm_type, parent_id, perm_name【补】, data_scope【补】 | PK(perm_id)；perm_type=菜单/按钮/数据；parent_id 自关联树；**缺 role_perm 关联表，见 9.2** |
| `api_credential` | app_key, app_secret, limit_qps, quota, quota_used【补】, status, expire_time【补】 | PK(app_key)；app_secret 加密存储；配额与限流由 api_credential 驱动 |

> 字段级权限与数据权限：由 `sys_permission.data_scope` + `desensitize_rule.scope` 共同决定，运行时经 AOP 注入过滤条件，不在业务表冗余权限列。

### 2.3 数据源与合规域（业务库）

#### 2.3.1 data_source

| 字段 | 类型 | 说明 |
|---|---|---|
| source_id | VARCHAR(32) | 主键 |
| source_name | VARCHAR(128) | 名称 |
| source_type | VARCHAR(16) | DB/API/FILE/WEB |
| conn_config | JSON | 连接配置，敏感项加密/引用 |
| credential_ref | VARCHAR(64) | 凭据引用，不存明文（Jasypt 密文 + 环境变量注入） |
| auth_basis | VARCHAR(64) | 授权方式：自有系统/官方API/公开数据/授权协议 |
| rate_limit | INT | 每秒最大请求数 |
| min_interval | INT | 最小访问间隔（秒），默认 3 |
| health_status | VARCHAR(16) | 正常/异常/未知（当前态，历史见 9.11 建议） |
| owner_id | VARCHAR(32) | 责任人 |
| status | VARCHAR(16) | 启用/停用 |
| create_time/update_time | DATETIME(3) | 【补】 |

主键 `source_id`；索引 `idx_type_status(source_type,status)`、`idx_owner(owner_id)`。

#### 2.3.2 desensitize_rule

| 字段 | 类型 | 说明 |
|---|---|---|
| rule_id | VARCHAR(32) | 主键 |
| field_name | VARCHAR(64) | 目标字段（全局字段名或 asset.field 限定名） |
| sensitive_type | VARCHAR(32) | 身份证/手机号/姓名/地址/银行卡等 |
| mask_rule | VARCHAR(128) | 脱敏表达式，如 `keep(3,4)` / `hash(SHA256)` |
| scope | JSON【改】 | PRD 为 VARCHAR(32)，改 JSON 表达角色/数据范围，如 `{"roles":["data_viewer"],"level":">=敏感"}`（见 9.10） |
| priority | INT【补】 | 多规则命中时的优先级 |
| status | VARCHAR(16) | 启用/停用 |
| create_time/update_time | DATETIME(3) | 【补】 |

主键 `rule_id`；索引 `idx_field(field_name)`。

#### 2.3.3 audit_log（合规关键，见 7 节归档策略）

| 字段 | 类型 | 说明 |
|---|---|---|
| log_id | BIGINT | 主键 AUTO |
| user_id | VARCHAR(32) | 操作人 |
| module | VARCHAR(32) | 操作模块 |
| action | VARCHAR(32) | 操作类型 |
| biz_id | VARCHAR(64) | 业务对象编号（demand_id/job_id/…） |
| detail | TEXT | 变更内容（脱敏后摘要，禁止记明文凭据） |
| ip | VARCHAR(64) | 来源地址 |
| op_time | DATETIME(3) | 操作时间；分区键 |
| trace_id | VARCHAR(64)【补】 | 关联全链路 |

主键 `(log_id,op_time)`；索引 `idx_biz(biz_id,op_time)`、`idx_user_time(user_id,op_time)`、`idx_trace(trace_id)`。按 `op_time` 月分区，≥6 个月归档 MinIO 独立备份，不随业务清理。

### 2.4 质量治理域

| 表 | 关键字段 | 主键 / 关系 |
|---|---|---|
| `quality_rule` | rule_id, demand_id, field_name, rule_type, rule_expr【JSON 改】, action, status, weight【补】 | PK(rule_id)；idx(demand_id,rule_type)；rule_type 六类；weight 用于评分 |
| `quality_result` | qr_id, demand_id, job_id, batch_no, total_count, pass_count, fail_count, score DECIMAL(5,2), check_time | PK(qr_id,check_time)；idx(demand_id,batch_no)；结果库分区表 |
| `metadata_asset` | asset_id, asset_type, asset_name, biz_desc, owner_id, security_level, technical_meta【JSON 补】, create_time/update_time【补】 | PK(asset_id)；asset_type=表/字段/结果集；security_level=公开/内部/敏感/机密 |
| `data_lineage` | lineage_id, line_type【补】, src_asset, src_field【补】, dst_asset, dst_field【补】, field_name(兼容), demand_id, job_id, transform_ref【补】, create_time【补】 | PK(lineage_id)；idx(src_asset)、idx(dst_asset)、idx(demand_id)；字段级见 6.2 |

### 2.5 监控审批域（业务库）

| 表 | 关键字段 | 主键 / 关系 |
|---|---|---|
| `alert_rule` | rule_id, metric, threshold【JSON 改】, level, notify_channel【JSON 改】, repeat_interval【补】, status | PK(rule_id)；metric=失败率/调度延迟/数据量波动/数据源失联/质量评分/存储水位 |
| `alert_record` | record_id, rule_id, demand_id, alert_time, level, content, handle_status, claimer_id【补】, claim_time【补】, close_time【补】 | PK(record_id)；idx(rule_id,alert_time)；idx(handle_status)；收敛靠 rule_id+时间窗判重 |
| `approval_flow` | flow_id, biz_type, node_config【JSON】, version【补】, status, create_time/update_time【补】 | PK(flow_id)；biz_type=需求生效/脚本准入/数据导出/权限申请/数据出境/接口配置等 |
| `approval_record` | record_id, flow_id, biz_id, node, approver_id, action, opinion, op_time, high_risk_confirm【补】 | PK(record_id)；idx(flow_id,biz_id)；idx(approver_id,op_time)；高危操作二次确认留痕 |

### 2.6 自动化采集域

| 表 | 关键字段 | 主键 / 关系 |
|---|---|---|
| `custom_script`（业务库） | script_id, demand_id, name, language, content_hash CHAR(64), version, owner_id, dependency_manifest TEXT, params JSON, status, create_time/update_time | PK(script_id)；idx(demand_id)；uk(script_id,version)；status=草稿/调试中/待审批/已生效/停用 |
| `api_collect_config`（业务库） | config_id, demand_id, source_id, name, config_json JSON, form_schema_version, version, status, create_time/update_time | PK(config_id)；idx(demand_id)；**config_json 为双视图唯一数据源**（PRD 4.12.3） |
| `script_debug_log`（结果库，分区表） | debug_id, biz_type, biz_id, trace_id, input_params JSON, result_preview JSON, duration, exec_status, error_msg, debug_time；partition key | PK(debug_id,debug_time)；idx(biz_type,biz_id)；idx(trace_id)；**result_preview 仅预览不入库** |

---

## 3. 库表拆分与分区策略

### 3.1 分库边界（沿用架构师 5.1）

| 库 | 表 | 特征 | 存储引擎/要点 |
|---|---|---|---|
| **业务库 sdp_biz** | collect_demand, field_mapping, collect_job, data_source, 权限5张, desensitize_rule, audit_log, quality_rule, metadata_asset, data_lineage, alert_rule, alert_record, approval_flow, approval_record, custom_script, api_collect_config（共 20 张） | 低并发写、强一致性、主从读写分离 | InnoDB；demand_id/source_id/job_id 建索引；JSON 用 MySQL 8 JSON |
| **结果库 sdp_result** | collect_result, job_exec_log, quality_result, script_debug_log（共 4 张） | 高并发批量写、 append-only、量大、生命周期短 | InnoDB；按时间分区；data_md5 去重；在线 12 个月后归档 MinIO |

**跨库纪律**：禁止跨库 JOIN 与分布式事务。业务库写需求/任务，结果库写结果/日志；关联靠 `demand_id`/`job_id`；质量评分等跨库计算采用"事件驱动 + 异步汇总表"（结果写入后发领域事件，消费端把聚合结果写回业务库的汇总表）。

### 3.2 分区表清单（修正架构师口径）

架构师原文要求"按 collect_time 时间分区"，但四张结果表中**仅 collect_result 有 collect_time 字段**。按各表实际时间列落分区：

| 表 | 分区键 | 分区粒度 | 在线保留 | 归档去向 |
|---|---|---|---|---|
| collect_result | `collect_time` | 按月 RANGE COLUMNS | 12 个月（可按 demand 覆盖，见【待确认】） | MinIO（Parquet/压缩 JSON） |
| job_exec_log | `start_time`【修】 | 按月 | 12 个月 | MinIO |
| quality_result | `check_time`【修】 | 按月 | 12 个月 | MinIO |
| script_debug_log | `debug_time`【修】 | 按月 | 3 个月（调试数据价值低）【待确认】 | MinIO 或直接过期删除 |

> 【待确认】分区粒度：按月（约 12–13 个在线分区）适合当前 ≤200GB 假设；若单任务 10 万条×高频导致单分区过大，可改按周。以 PRD 7.1/7.7 为设计基准，上线后压测校准。

### 3.3 MySQL 8 分区的硬约束（关键设计点）

MySQL 要求：**分区表达式所用列必须出现在该表每一个主键与唯一索引中**。由此：

1. **collect_result 主键不能是 `result_id` 单列**：按 `collect_time` 分区后，主键须为 `(result_id, collect_time)`，且 AUTO_INCREMENT 列须为某索引第一列（此处满足）。
2. **data_md5 不能建成跨分区全局唯一索引**：`UNIQUE(data_md5)` 若不含 `collect_time` 则 MySQL 拒绝创建；含了则只能保证"分区内唯一"，跨分区仍可能重复。**因此去重不能只依赖 DB 唯一索引**，须用三段式方案（见 6.4）。
3. 分区表不支持外键——与本方案"不建物理外键"一致，无冲突。

### 3.4 冷热分层

```
热（0–3 月）   结果库在线分区，SSD，支撑 P95≤2s 查询
温（3–12 月）  结果库在线分区，可迁移至低速盘/只读副本，查询按需
冷（>12 月）   DROP PARTITION 前导出到 MinIO（按月目录 /demand_id/yyyyMM/），
               结果库只留元数据指针；需要时离线查询或按需回灌
```

归档动作须写 `audit_log`（记录归档批次、时间、条数、责任人），到期清理纳入审计（PRD 7.7）。归档前校验 MinIO 对象校验和，成功后才 DROP，避免丢数。

---

## 4. 索引设计

### 4.1 核心查询路径与索引

| 查询场景 | SQL 要点 | 使用索引 | 理由 |
|---|---|---|---|
| 按需求查详情 | `WHERE demand_id=?` | collect_demand PK(demand_id) | 主键直达 |
| 按数据源查需求列表 | `WHERE source_id=? AND status=?` | idx_source(source_id) | 高选择性前导列 |
| 按需求+时间查结果（最高频） | `WHERE demand_id=? AND collect_time BETWEEN ? AND ?` | idx_demand_time(demand_id,collect_time) + 分区裁剪 | 联合索引覆盖 + 只扫相关分区 |
| 按批次回溯/重跑 | `WHERE job_id=? AND batch_no=?` | idx_job_batch(job_id,batch_no) | 批次维度聚合 |
| 数据去重判重 | `WHERE demand_id=? AND data_md5=?` | idx_md5(demand_id,data_md5) + 去重表 | 见 6.4 |
| 查任务执行日志 | `WHERE job_id=? ORDER BY start_time DESC` | idx_job_time(job_id,start_time) | 避免 filesort |
| 全链路追踪 | `WHERE trace_id=?` | idx_trace(trace_id) | trace 高选择性 |
| 质量分查询 | `WHERE demand_id=? AND batch_no=?` | quality_result idx(demand_id,batch_no) | 覆盖评分所需列 |
| 审批待办 | `WHERE approver_id=? AND op_time>=?` | approval_record idx(approver_id,op_time) | 待办列表 |
| 审计按对象下钻 | `WHERE biz_id=? AND op_time>=?` | audit_log idx_biz(biz_id,op_time) | 合规举证 |

### 4.2 覆盖索引与去重索引

- **覆盖索引**：`idx_demand_time(demand_id,collect_time)` 对"计数/时间范围"类查询可覆盖；若查询常取 `status`、`data_md5`，可评估扩展为 `(demand_id,collect_time,status)`，**但索引不宜过宽**（写放大）。MySQL 8 无 `INCLUDE`，只能并入联合索引，需权衡。
- **去重索引**：如 3.3 所述，分区表上 `data_md5` 无法做全局唯一索引；采用"业务库去重表 `result_dedup` 建 `UNIQUE(demand_id,data_md5)` + 结果库 `idx_md5` 普通索引"组合，详见 6.4 与 9.3。
- **最左前缀**：所有联合索引按"等值列在前、范围列在后"设计（如 `demand_id` 等值、`collect_time` 范围）；禁止在索引列上做函数运算导致失效。

### 4.3 分页与深翻页

结果查询禁用 `LIMIT 100000, 20` 式深分页。采用 **keyset（游标）分页**：

```sql
SELECT ... FROM collect_result
WHERE demand_id = ? AND collect_time < :last_time
  AND (result_id < :last_id)          -- 同一毫秒内用 result_id 打破并列
ORDER BY collect_time DESC, result_id DESC
LIMIT 20;
```

配合 `idx_demand_time` 与稳定排序键，规避深翻页性能塌陷。百万级导出走异步任务 + MinIO 文件 + 下载链接（不分页拉取）。

---

## 5. 数据迁移与版本化（Flyway）

### 5.1 迁移策略

| 项 | 约定 |
|---|---|
| 工具 | Flyway（Spring Boot 3 原生集成），业务库、结果库各配独立 `flyway` 数据源与 `flyway_schema_history` 表 |
| 命名 | `V{major}.{minor}.{patch}__{描述}.sql`，如 `V1.0.0__init_biz_schema.sql`、`V1.2.0__add_exec_type.sql`；只读幂等脚本用 `R__` |
| 目录 | `db/migration/biz/` 与 `db/migration/result/` 分库隔离，避免误执行到对端库 |
| 校验 | 启动期 `validate` 校验 checksum；生产禁 `outOfOrder=true`；已应用脚本禁止修改 |
| 流程 | 开发→测试→预发→生产逐级执行；生产执行前自动备份；分区预创建脚本纳入版本或定时任务 |

### 5.2 Schema 变更流程（向前兼容）

```
扩展(expand)  →  双写/回填  →  切读  →  收缩(contract)
加新列/新表     新老同写      读新列     下版本删旧列
   V1.x            V1.x+1       V1.x+2      V2.0
```

- **兼容变更**（加列、加索引、建表、加分区）：单版本直接执行，应用先兼容后使用。
- **破坏性变更**（改类型、删列、改语义、非空约束）：必须走上述多阶段，禁止一步到位。
- **回滚**：Flyway 社区版**不支持 undo 自动回滚**，回滚策略为——① 优先"向前修复"：写一个反向补偿迁移脚本把数据/结构改回；② 结构无法向前修复时用发布前备份点做时间点恢复（PITR），配合 RPO≤15min；③ 应用灰度发布时保持新旧版本应用对新旧 schema 双向兼容，先回滚应用再决定 schema。

### 5.3 数据回填策略

- 新增列/新表需回填历史数据时，**回填脚本与 DDL 拆成两个 Flyway 版本**：先 `Vn` 加列（可空），再用独立受控任务分批回填（避免大事务锁表），回填完成后 `Vn+1` 加约束。
- 大表回填采用"按主键/时间分批，每批提交 + 限流"，可中断续跑；回填进度记入日志表。
- 回填不得改变历史语义（如质量评分口径变更须保留旧分数字段，新口径另起字段）。

---

## 6. 数据治理

### 6.1 元数据管理

- `metadata_asset` 统一登记 表/字段/结果集 的技术元数据（类型、长度、来源）与业务元数据（biz_desc、owner_id、security_level）。
- 结果字段的 `biz_meaning` 从 `field_mapping` 同步到 `metadata_asset`，作为口径唯一来源，避免两处维护漂移（同步时机：需求生效/映射版本发布时）。
- `security_level` 驱动存储加密与展示脱敏策略：机密级字段在 `result_data` 中加密存储或仅存密文引用。

### 6.2 字段级血缘（data_lineage 实现）

**设计要点**：PRD 的 `data_lineage`（src_asset, dst_asset, field_name）是表级/混合级，无法精确表达"源字段→目标字段"。改造为字段级边表：

| 字段 | 含义 |
|---|---|
| line_type | TABLE / FIELD |
| src_asset, src_field | 源资产 + 源字段（FIELD 时有值，支持 JSONPath） |
| dst_asset, dst_field | 目标资产 + 目标字段 |
| demand_id, job_id, batch_no | 归属链路（batch_no 可选，用于运行态血缘） |
| transform_ref | 指向 field_mapping.mapping_id（复用转换规则，不重复存） |

**双来源生成**：
1. **静态血缘（配置态）**：由 `field_mapping`（source_field→result_field + transform_rule）+ `metadata_asset` 自动推导生成，需求/映射版本发布时刷新。**这是字段级血缘的主要来源，避免人工维护第二份映射**。
2. **运行态血缘**：任务执行时由 Worker 上报 `demand_id/job_id/batch_no`，确认"本批次实际产出了哪些字段"，补充静态血缘未覆盖的动态字段（如脚本临时字段）。

**追溯查询示例**：
- 正向影响分析：`WHERE src_asset=? AND src_field=?` → 列出所有下游目标字段与需求。
- 反向根因分析：`WHERE dst_asset=? AND dst_field=?` → 回到源字段与 demand_id/job_id/batch_no，再关联 `collect_result.result_data` 定位具体记录。

### 6.3 数据保留与归档策略

| 数据 | 在线保留 | 归档/清理 | 审计 |
|---|---|---|---|
| collect_result 等 4 张结果表 | 12 个月（可 demand 覆盖【待确认粒度】） | 按月 DROP PARTITION 前导出 MinIO | 归档/清理写 audit_log |
| audit_log | ≥6 个月在线 | MinIO 独立备份，保留期【待确认】具体月数，不随业务清理 | — |
| 审批记录 approval_record | 长期（合规凭证） | 随业务库备份，不清理 | — |
| 调试日志 script_debug_log | 3 个月【待确认】 | 过期直接清理 | 清理写 audit_log |

实现：定时归档任务（Spring `@Scheduled` 仅做轻量调度，重活交给 Worker/MQ）扫描到期分区→导出 MinIO→校验→DROP PARTITION→写审计。容量水位由 Prometheus 采集，≥80% 告警（PRD 7.7/10.3）。

### 6.4 脱敏规则落地

- **执行时点**：读时脱敏（查询/导出/Api 返回），**不在采集入库时改写 result_data**（保留原始数据用于重算与审计）；机密级字段按分类分级在入库时加密存储。
- **执行位置**：统一由 M3 权限模块提供脱敏服务（AOP + 结果后处理），M6 开放 API / 前端展示 / 导出三条出口共用，保证口径一致。
- **规则匹配**：按 `field_name`（可限定 `asset.field`）+ 用户角色 + security_level 命中 `desensitize_rule.scope`，`priority` 决定多规则优先级。
- **审计留痕**：敏感字段访问/导出命中脱敏规则时写 `audit_log`（脱敏命中事件），支撑"非授权用户可见明文数=0"验收。
- **导出审批**：批量导出触发 `approval_flow`（biz_type=数据导出），记录范围/用途/操作人（PRD 4.4/4.11）。

### 6.5 data_md5 去重三段式方案

1. **写入前判重（快路径）**：Redis 存 `dedup:{demand_id}:{data_md5}` 布隆过滤器/Set（设 TTL 或按批次淘汰），命中即丢弃，避免无效入库。
2. **强一致兜底（业务库去重表）**：`result_dedup(demand_id, data_md5, result_id, create_time)`，`UNIQUE(demand_id,data_md5)` 保证绝不重复；写入事务中先插去重表成功再写结果表（跨库用本地消息表/事件保证最终一致）。
3. **追溯索引（结果库）**：`collect_result.idx_md5(demand_id,data_md5)` 供事后核查与重跑对账。

> 该表为新增表，见 9.3。

### 6.6 AI 执行轨迹存储（agent_trace，与智能体编排方案对齐）

FR-05 4.5.2 要求"执行轨迹与回放、技能/提示词版本化、Token 配额"。与 agent-app-engineer 对齐后裁定：**建单表 `agent_trace`，不复用 audit_log + job_exec_log，也不另建 ai_generation_record / quota_usage**。理由：

- `audit_log` 为通用审计（detail 为 TEXT，无 version/model/tokens 结构化列，且 ≥6 个月后归档 MinIO），无法支撑版本回归与 token 统计；把结构化信息塞进 detail 违背"多值关系不硬塞字段"的建模准则。
- `job_exec_log` 粒度是"单次任务执行"，AI 轨迹是"一次需求下多阶段生成调用"，粒度不同；且 AI 调用常发生在 job 创建之前，无法用 `exec_type=ai_generated` 一行表达多阶段。

表设计（业务库，append-only，不分区；AI 为旁路轻负载）：

| 字段 | 类型 | 说明 |
|---|---|---|
| trace_step_id | BIGINT | PK AUTO；一次 trace 含多阶段，**不能只用 trace_id 作主键** |
| trace_id | VARCHAR(64) | 关联全链路，逻辑关联 → job_exec_log.trace_id（跨库不建 FK） |
| demand_id | VARCHAR(32) | 关联需求 |
| stage | VARCHAR(32) | 需求解析/脚本生成/映射生成/结果结构化/异常识别 |
| seq | TINYINT | 阶段序号，保证回放顺序 |
| prompt_version / skill_version | VARCHAR(32) | **版本引用而非内容**；技能与提示词内容由编排侧 Harness 管理 |
| model | VARCHAR(64) | 实际路由模型 |
| tokens | INT | 本步消耗 Token；实时配额计数走 Redis，本列用于事后汇总 |
| output_ref | VARCHAR(255) | 生成物引用（脚本/映射/结构化结果，内容存对应业务表或 MinIO） |
| input_ref | VARCHAR(255)【建议】 | 入参快照引用；需求可被编辑（有 version），仅凭 demand_id 无法精确回放当时输入 |
| error_msg | TEXT | 失败回放 |
| created_time | DATETIME(3) | 字段名沿用编排方案命名 |

索引：PK(trace_step_id)；`idx_trace(trace_id)`；`idx_demand_time(demand_id,created_time)`；`idx_stage(stage)`。

**启用节奏**：V1.2 完成建模与 DDL，MVP 不写入；迭代三 FR-05 落地后启用。`exec_type` 沿用 PRD 既有值（ai_generated/custom_script/api_config/manual）**不新增字段**；草稿态脚本/映射复用 `custom_script` 与 `field_mapping.status`，**不建 AI 专用表**。

---

## 7. 数据质量：六类规则落表与评分口径

### 7.1 六类规则落表（quality_rule.rule_type + rule_expr）

`rule_expr` 建议由 VARCHAR(255) 改为 **JSON**，按类型给结构化表达式：

| 类型 | rule_expr 示例 | action |
|---|---|---|
| 完整性 completeness | `{"op":"not_null","fields":["id","name"]}` | 告警/隔离/阻断 |
| 唯一性 uniqueness | `{"op":"unique","keys":["biz_key"]}` | 隔离/阻断 |
| 有效性 validity | `{"op":"regex","field":"phone","pattern":"^1[3-9]\\d{9}$"}` | 隔离/告警 |
| 一致性 consistency | `{"op":"cross_field","expr":"order_time <= pay_time"}` | 告警/阻断 |
| 及时性 timeliness | `{"op":"max_delay_sec","value":300}` | 告警 |
| 波动性 volatility | `{"op":"ratio_vs_last","low":0.7,"high":1.3}` | 告警 |

`weight`【补】字段用于评分加权；`action` 决定命中后处理：告警（记录+通知）、隔离（结果 status='异常隔离'，进暂存不计入正常）、阻断（整批失败）。

### 7.2 评分计算口径（可执行定义）

设批次内启用 N 类规则，第 i 类权重 `w_i`（默认建议：完整性 0.25、唯一性 0.20、有效性 0.20、一致性 0.15、及时性 0.10、波动性 0.10，Σ=1）【待确认 权重需业务方确认】；该类通过率 `p_i = pass_count_i / total_count_i`。

```
score = 100 × Σ( w_i × p_i ) / Σ( w_i )      // 未启用的维度不计入，权重归一化
```

- `score` 存 `DECIMAL(5,2)`，范围 0.00–100.00。
- **一票否决**：任一 `action='阻断'` 的规则命中（fail_count>0），整批 `quality_result` 标记 fail（可加 `batch_passed TINYINT`【补】），不论 score 高低。
- **异常隔离数据**：命中"隔离"的记录从正常结果剔除（`collect_result.status='异常隔离'`），其 pass/fail 仍计入质量统计，保证评分可复算。
- **可复算**：`quality_result` 按 `demand_id+job_id+batch_no` 唯一存一份评分，重算时覆盖并记 `check_time`；评分口径（权重/规则版本）变更需版本化，历史分数不回改（见 5.3）。

---

## 8. 关键 DDL 示例

> 均为 MySQL 8 语法；示例分区日期仅为占位，实际由 Flyway/定时任务预创建。

### 8.1 collect_demand（业务库）

```sql
CREATE TABLE collect_demand (
  demand_id    VARCHAR(32)   NOT NULL COMMENT '需求编号，全平台关联主键',
  demand_name  VARCHAR(128)  NOT NULL COMMENT '需求名称',
  source_id    VARCHAR(32)   NOT NULL COMMENT '关联数据源',
  source_type  VARCHAR(16)   NOT NULL COMMENT 'DB/API/FILE/WEB',
  source_config JSON         NOT NULL COMMENT '连接与采集参数，敏感项加密/引用',
  field_list   JSON          NOT NULL COMMENT '字段清单及业务口径',
  priority     TINYINT       NOT NULL DEFAULT 3 COMMENT '优先级1-5',
  owner_id     VARCHAR(32)   NOT NULL COMMENT '需求负责人',
  status       VARCHAR(16)   NOT NULL DEFAULT '待审核' COMMENT '需求状态',
  auth_basis   VARCHAR(64)   DEFAULT NULL COMMENT '授权依据，硬门禁',
  version      INT           NOT NULL DEFAULT 1 COMMENT '当前版本',
  create_time  DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  update_time  DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  is_deleted   TINYINT(1)    NOT NULL DEFAULT 0 COMMENT '软删除',
  PRIMARY KEY (demand_id),
  KEY idx_source (source_id),
  KEY idx_owner_status (owner_id, status),
  KEY idx_status_time (status, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='采集需求主表';
```

### 8.2 field_mapping（业务库）

```sql
CREATE TABLE field_mapping (
  mapping_id     VARCHAR(32)  NOT NULL COMMENT '主键',
  demand_id      VARCHAR(32)  NOT NULL COMMENT '关联需求',
  version        INT          NOT NULL DEFAULT 1 COMMENT '映射版本',
  result_field   VARCHAR(64)  NOT NULL COMMENT '目标字段',
  source_field   VARCHAR(128) NOT NULL COMMENT '源字段或路径表达式',
  data_type      VARCHAR(16)  NOT NULL COMMENT '目标类型',
  transform_rule VARCHAR(255) DEFAULT NULL COMMENT '转换规则',
  validate_rule  VARCHAR(255) DEFAULT NULL COMMENT '校验规则',
  default_value  VARCHAR(255) DEFAULT NULL COMMENT '空值默认填充',
  is_required    TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否必填',
  biz_meaning    VARCHAR(255) DEFAULT NULL COMMENT '业务口径，沉淀元数据',
  create_time    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (mapping_id),
  UNIQUE KEY uk_demand_ver_field (demand_id, version, result_field),
  KEY idx_demand (demand_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='字段映射规则表';
```

### 8.3 collect_result（结果库，分区，联合主键）

```sql
CREATE TABLE collect_result (
  result_id    BIGINT       NOT NULL AUTO_INCREMENT COMMENT '结果ID',
  demand_id    VARCHAR(32)  NOT NULL COMMENT '关联需求',
  job_id       VARCHAR(32)  NOT NULL COMMENT '关联任务',
  batch_no     VARCHAR(32)  NOT NULL COMMENT '批次号',
  watermark    VARCHAR(64)  DEFAULT NULL COMMENT '增量水位线',
  collect_time DATETIME(3)  NOT NULL COMMENT '采集时间，分区键',
  result_data  JSON         NOT NULL COMMENT '结构化结果',
  data_md5     CHAR(32)     NOT NULL COMMENT '数据指纹',
  status       VARCHAR(16)  NOT NULL DEFAULT '正常' COMMENT '正常/异常隔离/已脱敏/已归档',
  create_time  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (result_id, collect_time),
  KEY idx_demand_time (demand_id, collect_time),
  KEY idx_job_batch (job_id, batch_no),
  KEY idx_md5 (demand_id, data_md5)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='采集结果表（结果库）'
PARTITION BY RANGE COLUMNS(collect_time) (
  PARTITION p202601 VALUES LESS THAN ('2026-02-01'),
  PARTITION p202602 VALUES LESS THAN ('2026-03-01'),
  PARTITION pmax    VALUES LESS THAN (MAXVALUE)
);
-- 注：data_md5 不做 UNIQUE（分区约束），全局去重靠 result_dedup 表（见 6.5/9.3）
```

### 8.4 collect_job（业务库）

```sql
CREATE TABLE collect_job (
  job_id           VARCHAR(32)  NOT NULL COMMENT '任务编号',
  demand_id        VARCHAR(32)  NOT NULL COMMENT '关联需求',
  source_id        VARCHAR(32)  NOT NULL COMMENT '关联数据源',
  cron_expr        VARCHAR(64)  NOT NULL COMMENT '调度表达式',
  depends_on       JSON         DEFAULT NULL COMMENT '前置任务列表，DAG 依赖',
  concurrency      INT          NOT NULL DEFAULT 1 COMMENT '并发上限',
  job_status       VARCHAR(16)  NOT NULL DEFAULT '启用' COMMENT '启用/停用',
  retry_times      TINYINT      NOT NULL DEFAULT 3 COMMENT '重试次数',
  retry_interval   INT          NOT NULL DEFAULT 60 COMMENT '重试间隔(秒)',
  timeout          INT          NOT NULL DEFAULT 300 COMMENT '执行超时(秒)',
  notify_url       VARCHAR(255) DEFAULT NULL COMMENT 'Webhook 回调',
  exec_type_default VARCHAR(16) NOT NULL DEFAULT 'manual' COMMENT '执行类型默认',
  create_time      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  is_deleted       TINYINT(1)   NOT NULL DEFAULT 0,
  PRIMARY KEY (job_id),
  KEY idx_demand (demand_id),
  KEY idx_source_status (source_id, job_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='定时任务配置表';
```

### 8.5 job_exec_log（结果库，分区）

```sql
CREATE TABLE job_exec_log (
  log_id      BIGINT       NOT NULL AUTO_INCREMENT COMMENT '日志ID',
  job_id      VARCHAR(32)  NOT NULL COMMENT '关联任务',
  demand_id   VARCHAR(32)  NOT NULL COMMENT '关联需求',
  trace_id    VARCHAR(64)  NOT NULL COMMENT '全链路追踪ID',
  start_time  DATETIME(3)  NOT NULL COMMENT '开始时间，分区键',
  end_time    DATETIME(3)  DEFAULT NULL COMMENT '结束时间',
  duration    INT          DEFAULT NULL COMMENT '耗时(毫秒)',
  row_count   INT          NOT NULL DEFAULT 0 COMMENT '采集条数',
  exec_status VARCHAR(16)  NOT NULL COMMENT '运行中/成功/失败/超时',
  exec_type   VARCHAR(16)  NOT NULL DEFAULT 'manual' COMMENT 'ai_generated/custom_script/api_config/manual',
  error_msg   TEXT         DEFAULT NULL COMMENT '异常信息',
  PRIMARY KEY (log_id, start_time),
  KEY idx_job_time (job_id, start_time),
  KEY idx_demand_time (demand_id, start_time),
  KEY idx_trace (trace_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='任务执行日志表（结果库）'
PARTITION BY RANGE COLUMNS(start_time) (
  PARTITION p202601 VALUES LESS THAN ('2026-02-01'),
  PARTITION p202602 VALUES LESS THAN ('2026-03-01'),
  PARTITION pmax    VALUES LESS THAN (MAXVALUE)
);
```

### 8.6 quality_result（结果库，分区）

```sql
CREATE TABLE quality_result (
  qr_id       BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
  demand_id   VARCHAR(32)   NOT NULL COMMENT '关联需求',
  job_id      VARCHAR(32)   NOT NULL COMMENT '关联任务',
  batch_no    VARCHAR(32)   NOT NULL COMMENT '批次号',
  total_count INT           NOT NULL DEFAULT 0 COMMENT '校验总条数',
  pass_count  INT           NOT NULL DEFAULT 0 COMMENT '通过条数',
  fail_count  INT           NOT NULL DEFAULT 0 COMMENT '未通过条数',
  score       DECIMAL(5,2)  NOT NULL DEFAULT 0.00 COMMENT '质量评分0-100',
  batch_passed TINYINT(1)   NOT NULL DEFAULT 1 COMMENT '批次是否通过(阻断一票否决)',
  check_time  DATETIME(3)   NOT NULL COMMENT '校验时间，分区键',
  PRIMARY KEY (qr_id, check_time),
  KEY idx_demand_batch (demand_id, batch_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='质量结果表（结果库）'
PARTITION BY RANGE COLUMNS(check_time) (
  PARTITION p202601 VALUES LESS THAN ('2026-02-01'),
  PARTITION p202602 VALUES LESS THAN ('2026-03-01'),
  PARTITION pmax    VALUES LESS THAN (MAXVALUE)
);
```

### 8.7（补充）result_dedup 去重表（业务库，新增）

```sql
CREATE TABLE result_dedup (
  demand_id   VARCHAR(32)  NOT NULL COMMENT '关联需求',
  data_md5    CHAR(32)     NOT NULL COMMENT '数据指纹',
  result_id   BIGINT       DEFAULT NULL COMMENT '命中结果ID',
  create_time DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (demand_id, data_md5),
  KEY idx_result (result_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='结果去重登记表（业务库）';
-- 按 demand_id + 保留周期定期清理，与 collect_result 归档联动
```

---

## 9. 对 PRD 数据模型的改进建议

| # | 问题 | 影响 | 建议 |
|---|---|---|---|
| 9.1 | "18 张表"口径不明 | 交接偏差 | 明确为 17 小节 / 24 张物理表 |
| 9.2 | RBAC 缺角色-权限关联表 | 权限无法按角色分配 | 新增 `sys_role_permission(role_id,perm_id)` |
| 9.3 | data_md5 去重无落地机制，分区表无法建全局唯一索引 | 重复采集 | 新增 `result_dedup` 去重表 + Redis 判重（见 6.5） |
| 9.4 | 架构师称 4 表按 collect_time 分区，但仅 collect_result 有该字段 | 分区无法落地 | 分别用 start_time/check_time/debug_time 分区 |
| 9.5 | collect_result 主键 result_id 与分区键冲突 | DDL 无法创建 | 改联合主键 (result_id,collect_time) |
| 9.6 | 需求"历史版本保留"但无版本历史表 | 版本回溯缺失 | 新增 `collect_demand_history`（快照 + version） |
| 9.7 | field_mapping 缺 default_value、biz_meaning（4.2.3 有、5.3 无） | 口径断层 | 补齐两字段（已补） |
| 9.8 | result_data 用统一 JSON 表 vs "新建/修改结果表结构" | 方案取舍需固化 | 建议统一 JSON 方案（架构师已定），结构变更走 form_schema/version |
| 9.9 | collect_job.depends_on 用 VARCHAR(255) | 多前驱 DAG 表达弱 | 改 JSON 数组 |
| 9.10 | desensitize_rule.scope VARCHAR(32) | 角色+范围表达不足 | 改 JSON + priority |
| 9.11 | 缺数据源健康探测历史表 | 无法看健康趋势/根因 | 新增 `source_health_probe`（source_id,probe_time,status,latency） |
| 9.12 | 缺数据导出记录表 | 导出审批/审计无落点 | 新增 `export_record`（biz范围/用途/approval_id/文件地址） |
| 9.13 | 缺 AI 执行轨迹表（FR-05） | 回放/版本回归/成本失控无数据支撑 | 已与 agent-app-engineer 对齐收敛为**单表 `agent_trace`**（见 6.6）；不另建 ai_generation_record/quota_usage；配额实时计数用 Redis（架构已定），token 汇总从轨迹表统计；MVP 只建模不写入，迭代三 FR-05 落地启用【待确认 是否 V1.2 落表】 |
| 9.14 | quality_rule.rule_expr / alert threshold / notify_channel 用 VARCHAR | 结构化规则表达弱 | 改 JSON |
| 9.15 | data_lineage 为表级混合，非真字段级 | 影响/根因分析不准 | 拆 src_field/dst_field，复用 field_mapping 静态血缘（见 6.2） |
| 9.16 | 多数表无 update_time/is_deleted | 审计与软删除不一致 | 统一补齐审计字段（本文已补） |
| 9.17 | 状态字段 VARCHAR 枚举无约束 | 脏值风险 | 用字典表或应用层枚举强校验【待确认 是否建 dict 表】 |
| 9.18 | 未考虑多租户 | 未来扩展需全表改造 | 【待确认】是否多租户；若是，所有表预置 tenant_id |

---

## 10. 风险与【待确认】清单

| # | 项 | 影响 | 建议 |
|---|---|---|---|
| 1 | 真实数据量级/峰值 | 分区粒度、归档阈值、容量 | 以 PRD ≤200GB/单任务10万条/并发100 为基准，上线压测校准 |
| 2 | 结果在线保留 12 个月"可按 demand 覆盖"的粒度 | collect_result 分区策略 vs 按需求单独保留 | 【待确认】是全局 12 月还是每 demand 可配；若可配需需求级保留字段 + 归档按 demand 过滤 |
| 3 | 质量评分六类权重 | 评分口径 | 【待确认】业务方确认权重，默认建议见 7.2 |
| 4 | 脱敏规则与分类分级映射明细 | 脱敏落地 | 【待确认】敏感字段清单、各角色可见级别 |
| 5 | audit_log 在线/归档保留具体月数 | 存储成本 | 【待确认】≥6 个月基础上是否延长；是否独立归档库 |
| 6 | 向量知识库是否 V1.2 独立 | AI 元数据/向量表 | 【待确认】沿用架构师轻量方案：MySQL 存元数据，规模上来再独立 |
| 7 | SSO 协议（OAuth2/SAML） | sys_user 字段与唯一键 | 【待确认】sso_subject 设计；协议可插拔 |
| 8 | 是否多租户 | 全表结构 | 【待确认】若是，所有表加 tenant_id 并纳入主键/索引/隔离 |
| 9 | ID 生成策略（业务串 vs 雪花） | 索引局部性与可读性 | 【待确认】demand_id 用业务串（可读）、result/log 用雪花或自增 |
| 10 | result_data JSON vs 动态建表 | 查询与结构演进 | 架构师已定 JSON；若下游需强 Schema 查询再评估列存/宽表 |
| 11 | script_debug_log 保留期 | 调试数据清理 | 【待确认】建议 3 个月 |
| 12 | AI/配额/健康探测等新增表是否 V1.2 落地 | MVP 范围与表数量 | 【待确认】与产品侧迭代节奏对齐（FR-05 迭代三、FR-09/10 迭代二） |

---

*本文为 Phase2 数据建模与治理完整产出。库表拆分、分区、JSON、Flyway、Redis 幂等等选型均沿用 Phase1 架构师已定决策，未做推翻；所有新增表与字段改动均标注理由，供 team-lead 汇编与后端/QA 落地。*
