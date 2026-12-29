# 数据采集平台 — 迭代五 数据源通用化与多源任务实施方案（Phase 2.6）

> 定位：迭代五（数据源模型升级，对应未来蓝图 **M4.5**）的规划实施方案；细化《Phase2.5-迭代三Agent独立服务实施方案》§13.4「数据源模块配套改造与 AI 联动」。
> 状态：**全部已落地（批次一 Phase2.14、批次二 Phase2.15）**；本文定义目标模型、迁移路径、接口/前端改动与验收口径，落地细节与验证结果见 Phase2.14 / Phase2.15。
> 方案基线：数据源改造采用「凭证 / 连接 / 采集参数 / 参数变量」四层拆分；需求多源与任务执行采用 **A 方案**（需求 1:N 绑定数据源，**1 个任务 = 1 个数据源绑定 = 1 次执行**）。
> 关联蓝图能力 key：`source-type-registry`、`credential-vault`、`source-config-layers`、`param-variables`、`demand-multi-source`、`job-multi-source`；衔接 `sandbox-credential-vault`、`ai-external-connectors`。
> 关联迁移：批次一 `biz/V33__iteration5_credential_vault.sql` 已创建（`credential` 表 + `data_source.default_config`/`config_version`/`idx_credential_ref` + `credential:view`/`credential:manage`）；批次二 `biz/V34__iteration5_demand_multi_source.sql`（`demand_source` + `collect_job.demand_source_id`/`source_key` + 存量默认绑定回填）与 `result/V3__iteration5_exec_log_source.sql`（`job_exec_log` 源标识）已创建（原规划 `biz/V30` 已被迭代三对话治理占用；占位顺延见 Phase2.11 §6）。
> 后续演进：迭代六~迭代十（蓝图 M6~M10）见《Phase2.7-未来演进规划-迭代六至迭代十.md》；本方案的类型注册表、凭证中心与每源一任务是 M6 消费/对账、M8 KMS 轮换与 M9 连接器插件/边缘探针的前置基座。迭代十一~迭代十三（容量与高性能，蓝图 M11~M13）见《Phase2.8-容量与高性能演进规划.md》，其中 M11 容量底座与 M12 湖仓/统一查询网关关联本方案的按源分表与水位。迭代三遗留项 L-04（FILE/API 样例 schema 稳定性与凭据安全表单）归入本迭代，见《Phase2.10-迭代三遗留AI规划项整理与后续迭代归集.md》。
> 承诺层级与重基线（Phase2.11）：按《Phase2.11-迭代承诺与重基线方案.md》三层承诺制，本迭代 6 项能力（`source-type-registry` / `credential-vault` / `source-config-layers` / `param-variables` / `demand-multi-source` / `job-multi-source`）全部为已承诺 P0，无候选池项；L-04（FILE/API 样例 schema 稳定性与凭据安全表单）随本迭代 P0 一并交付，不额外占名额；凭证中心/四层拆分/多源任务为 M6 消费对账、M8 密钥轮换、M9 连接器插件与 M11 容量底座的先决基座，不得裁剪。
> 落地进展：**批次一已落地（Phase2.14）**——`credential-vault` / `source-type-registry` / `source-config-layers`（`biz/V33`、`m2credential` + `/api/v1/credentials`、`/api/v1/source-types`、`/api/v1/sources/{id}/schema`、四层运行时合并与 `AuthInjector` 认证注入、前端凭证中心页 `/credentials` 与数据源表单凭证选择/默认采集参数），验证 49/49 端到端通过，详见《Phase2.14-迭代五M4.5批次一实施方案.md》；**批次二已落地（Phase2.15）**——`param-variables` / `demand-multi-source` / `job-multi-source`（`biz/V34` `demand_source` 与 `collect_job` 绑定、`result/V3` 执行日志源标识、`ParamTemplateResolver` 模板解析与注入防护、`source-bindings` CRUD 与按绑定试运行、按绑定建任务与四层合并+变量解析、按源分表 `tableKey=sourceKey[__tableKey]`、`SourceRateLimiter` 同源限流、timeline/DAG/执行日志带源标识、AI 工具按绑定带参采样与试运行），验证 72/72 端到端通过与 20 项单测通过，详见《Phase2.15-迭代五M4.5批次二实施方案.md》。

---

## 0. 一句话定位与目标

**一句话**：把数据源从「一类型一整套 JSON 配置（连接+账号+采集参数混存）」升级为**四层可复用模型**——凭证独立维护、连接可复用、采集参数随需求关联填写并支持参数变量、一个需求可绑定多个数据源且每个源对应一个独立采集任务；为此让同一数据库/接口/文件/数据服务只需注册一次连接与凭证，不同需求在关联时改参数即可，不再复制新建数据源。

**目标**

1. 凭证（账号/密码/Token/AK-SK/认证头）从 `data_source.conn_config` 抽出，独立维护、加密、掩码、可轮换、可复用、有引用保护；修复嵌套 `headers` 敏感键明文落库与数据服务无认证注入的缺口。
2. 数据源只保留连接定位 + 凭证引用 + 限流/状态；采集参数（sql/table/path/url/endpoint/params/scriptId 等）支持数据源默认值 + 需求关联覆盖，并支持参数变量（系统变量 + 业务变量）。
3. 需求可关联多个数据源（1:N），每个数据源绑定一个任务（A 方案）；任务执行从「需求唯一源」改为「任务绑定源」，结果按源分表复用现有多结果表机制。
4. 全程兼容存量数据与现有 5 个适配器（`DB/FILE/API/SERVICE/AI_SCRIPT`），不重写采集执行主链路。

## 1. 背景、现状缺口与设计原则

### 1.1 现状缺口（代码事实）

| 现状事实 | 导致的问题 |
| --- | --- |
| `data_source.conn_config` 同时存连接与采集参数：DB `{url,username,password,sql,table,columns,where,probeSql,watermarkField}`；FILE `{path,delimiter,encoding,hasHeader}`；API `{url,baseUrl,method,headers,body,listPath}`；SERVICE `{baseUrl,platform,endpoint,statusPath,params,resultTables,incrementalColumn,...}`；AI_SCRIPT 占位 | 同一连接不同 SQL/接口/目录必须新建数据源；注册时必须填采集参数 |
| `SourceAppService.validate` 按 `sourceType` 硬编码校验；前端按类型渲染专属表单、编辑时类型禁用 | 新增类型需改多处；类型与连接强耦合 |
| `SECRET_KEYS = password/secret/secretKey/token/apiKey` 仅处理 `conn_config` 顶层键 | API `headers.Authorization`、`headers.X-Api-Key` 等嵌套凭据明文落库 |
| `DataServiceSourceAdapter.get()` 仅发 `Accept: application/json`，未注入任何认证 | 数据服务无认证能力 |
| `data_source.credential_ref` 字段已存在但未使用（`SourceAppService.mask` 置 `null`） | 凭证无独立生命周期、无法轮换与反查引用 |
| `collect_demand` 的 `source_id / source_type / source_config / job_id` 均为单值（`linkJob` 直接覆盖） | 需求无法关联多个数据源、无法绑定多个任务 |
| `CollectExecutor.execute(job)` 从 `demand.sourceId()/sourceType()/sourceConfig()` 取源；`collect_job.source_id` 建任务时取自需求 | 执行上下文隐含「需求唯一源」 |
| `watermark_store` 主键 `wm_key = jobId` 或 `jobId::tableKey`；`result_table_meta`/`field_mapping` 按 `(demand_id, table_key)`；`result_dedup` scope `demandId[:tableKey]` | 已有「多结果表」机制可复用承载多源分表，但当前并未按源隔离 |
| `rateLimit / minInterval` 仅存储字段，执行链路未见实际限流器 | 同源并发任务无法约束频率；多源后风险放大 |

### 1.2 设计原则

1. **四层解耦**：凭证（认证）｜连接（地址）｜采集参数（模板/默认/覆盖）｜参数变量（运行期输入）；任意一层变化不影响其余层。
2. **复用而非复制**：同一凭证可被多个连接引用；同一连接可被多个需求绑定；同一需求可绑定多个连接。
3. **需求 1:N 源、任务 1:1 源（A 方案）**：每个任务只绑定一条源绑定（`demand_source`），保持执行器「单源执行」语义不变；多源由多任务 + DAG/Cron 编排。
4. **敏感信息不落地到非凭证层**：凭据只存凭证中心；绑定参数/变量经白名单校验，禁止覆盖连接与凭证键；模板不得引用明文凭据。
5. **兼容演进**：兼容读取旧 `conn_config` 整包，编辑/迁移后归一为新结构；现有 `SourceAdapter.fetch(config, maxRows)` SPI 不变，凭证按 authType 展开为适配器已读取的扁平键。
6. **平台强制执行**：白名单、必填校验、注入防护、限流、引用保护、robots、审计均由平台服务端执行，不依赖前端或 AI 声明。

## 2. 总体架构

```
① 凭证中心 credential（认证/账号，独立维护、加密、轮换、可复用）
        ▲ credentialRef
② 数据源连接 data_source（连接定位 + 引用凭证 + 限流/健康/状态/owner）
        ▲ sourceId
③ 采集参数 default_config / 需求绑定 source_config（sql、path、url、endpoint、params 模板 + 变量值）
        ▲
④ 需求 demand 1:N 数据源绑定 demand_source（source_key、参数）  ──►  任务 collect_job 1:1 绑定
                                                                    └─ 执行：连接+凭证展开+默认+绑定参数+变量解析
```

运行时合并顺序（`SourceApi.resolveRuntimeConfig`，替代 `decryptConfig` 直出）：

```
connection（conn_config，无凭证）
  + credential 按 authType 展开（DB→username/password；HTTP→headers/query 认证）
  + data_source.default_config（采集默认参数模板与默认变量）
  + demand_source.source_config（关联时参数覆盖 + 变量值）
  + 系统变量注入/模板解析（${watermark}、${today}、${shopId} 等）
  → 白名单过滤（仅允许类型 bindingKeys 覆盖）→ 扁平 config 给适配器
```

## 3. 凭证中心（Credential Vault）

### 3.1 认证类型与字段（由类型注册表声明，不写死）

| authType | 字段（★=加密存储） | 适配器注入方式 |
| --- | --- | --- |
| `NONE` | 无 | 公开接口 / 公开文件 |
| `DB_PASSWORD` | `username`、`password★` | `DriverManager.getConnection(url, username, password)` |
| `BASIC` | `username`、`password★` | `Authorization: Basic ...` |
| `BEARER` | `token★` | `Authorization: Bearer ...` |
| `API_KEY` | `in(header/query)`、`name`、`value★` | 注入指定 header 或 query |
| `AK_SK` | `accessKeyId`、`secret★`、`region?` | HMAC / 云厂商签名（预留） |
| `SERVICE_TOKEN` | `headerName`、`token★` | 采集服务请求头 |
| `CUSTOM_HEADERS` | `headers` 中敏感键★ | 统一合并到请求头 |
| `OAUTH2` | `clientId`、`clientSecret★`、`tokenUrl`、`refreshToken★` | 自动刷新令牌（P2 预留） |

### 3.2 数据模型（`credential`）

| 字段 | 说明 |
| --- | --- |
| `credential_id` | 主键（`cred_xxx`） |
| `credential_name` | 凭证名称（如「CRM 只读库账号」） |
| `auth_type` | 认证类型（上表枚举） |
| `secret_config` | JSON：非敏感字段明文 + 敏感字段 `ENC(...)`（复用 `CredentialCipher` AES-256/GCM） |
| `owner_id` / `status` / `visibility` | 创建人、启用/停用、可见范围（本人/团队/全局，P1 可选） |
| `expire_time` / `last_check_time` / `last_used_time` | 过期时间、最近使用与检查时间 |
| `create_time` / `update_time` / `is_deleted` | 审计与软删除 |

- 列表/详情接口只返回摘要：`{credentialId, credentialName, authType, maskedAccount, referencedCount, status}`；敏感字段统一返回 `******`，编辑回传 `******` 保留旧密文（复用现有 `apply()` 思路）。
- `data_source.credential_ref` 启用存 `credentialId`；`get/page` 返回凭证摘要对象（不再整包 `******`）。
- 引用保护：`DELETE /credentials/{id}` 被 `data_source` 引用时拦截并提示引用方；`GET /credentials/{id}/usages` 反查。
- 轮换：`POST /credentials/{id}/rotate` 只更新凭证，所有引用数据源/需求下次执行生效；可选记录 `credential_version`。
- 权限与审计：凭证的查看/管理模式独立（新增 `credential:view` / `credential:manage`，由数据源 owner/admin 或凭证 owner 维护）；创建、更新、轮换、绑定、解绑、引用测试均审计，`detail` 只记凭证名与类型，**绝不记录明文**；凭证明文不进前端、日志、`agent_trace`、AI 对话。

### 3.3 与现有模块边界

- 开放 API 的 `api_credential` 是「调用方入站凭证」，与数据源「出站凭证」方向不同，**不复用**该表；独立 `credential` 表。
- 加密复用 `CredentialCipher`；`MaskingService`、`OpenApiCredentialService` 无需修改。
- 远期对接 `sandbox-credential-vault`：沙箱任务按 `credentialId` 签发短期只读凭据注入，凭证中心为平台统一出站凭证事实源；后续外部 MCP/连接器复用同一凭证中心。
- 凭据安全表单（承接迭代三遗留 Phase2.10 L-04）：数据源/凭证页按 `credentialSchema` + `bindingSchema` 动态渲染；凭据仅由凭证中心/数据源页面录入，AI 对话与模型只见脱敏摘要、不接触明文；`get_source_schema` 的 FILE/API 样例 schema 推断纳入注册表能力声明并保证稳定性（失败可重试并返回明确原因）。

## 4. 数据源通用化（连接层 + 采集参数层）

### 4.1 类型注册表元数据

在 `SourceAdapterFactory` 上扩展统一描述（`SourceTypeRegistry`），驱动后端校验、前端表单、AI schema 与文档：

```json
{
  "type": "DB",
  "label": "数据库",
  "connectionSchema": [{"key": "url", "label": "JDBC 地址", "required": true}],
  "credentialSchema": {"authTypes": ["DB_PASSWORD", "NONE"]},
  "bindingSchema": [{"key": "sql", "label": "采集 SQL", "widget": "textarea"}],
  "bindingKeys": ["sql", "table", "columns", "where", "probeSql", "watermarkField", "maxRows"],
  "variables": [{"name": "shopId", "label": "门店号", "type": "string", "required": true}],
  "capabilities": ["probe", "sample", "fetch", "watermark"],
  "robotsApplicable": false
}
```

- `bindingKeys` 同时用于三件事：需求覆盖白名单、注册校验、前端动态渲染；新增类型只需新增适配器与声明，`SourceAppService.validate` 不再写 `switch(sourceType)` 硬编码。
- 类型 API：`GET /api/v1/source-types`（全量 schema）与 `GET /api/v1/sources/{id}/schema`（按连接返回绑定表单 schema + 默认参数）。

### 4.2 各类型参数归属

| 类型 | connection（数据源注册，可复用） | credential（独立维护，见 §3） | binding（默认参数 + 关联时覆盖） |
| --- | --- | --- | --- |
| DB | `jdbcUrl`（路径约定 `url` 兼容） | `DB_PASSWORD`：`username`、`password★` | `sql` 或 `table/columns/where`、`probeSql`、`watermarkField`、`maxRows` |
| FILE | `rootPath`（兼容旧 `path` 作为根目录）、`allowSubdir` | `NONE`（可选） | 相对 `path`（子目录/文件，规范化后不得越出 rootPath）、`delimiter`、`encoding`、`hasHeader`、文件过滤 |
| API | `baseUrl` | `NONE`/`BASIC`/`BEARER`/`API_KEY`/`CUSTOM_HEADERS`/`AK_SK` | `url`（相对或绝对）、`method`、非敏感 `headers` 补充、`body`、`listPath`、分页参数 |
| SERVICE | `baseUrl`（`platform` 可归属连接侧默认） | `SERVICE_TOKEN`/`CUSTOM_HEADERS`/`NONE` | `platform`、`endpoint`、`statusPath`、`params`、`resultTable/resultTables`、`incrementalColumn`、`waitTimeoutSeconds`、`pollIntervalSeconds` |
| AI_SCRIPT | `sandboxBaseUrl`（沙箱/运行时地址） | `NONE`/`SERVICE_TOKEN`（按沙箱鉴权） | `scriptId` + `version`（或 `scriptKey`）、`params`、超时/行数上限、输出契约引用 |

> `rateLimit / minInterval` 保持在连接级（连接约束与目标配额不随需求变化），多需求共享同一数据源连接时统一受限；执行器侧补齐按 `sourceId` 的分布式限流（见 §6.5）。
> AI_SCRIPT 的脚本正文不进 `conn_config`；参数只存脚本标识与参数变量，执行走沙箱任务协议 + Result Envelope + `IngestService`（Phase2.5 §13.6）。

### 4.3 运行时合并规则与安全

- 合并优先级固定：`connection < credential 展开 < default_config < demand_source.source_config < 系统变量注入`。
- `source_config` 仅允许类型 `bindingKeys` 内的键；出现连接/凭证键（`url` 对 DB 的 jdbcUrl、`baseUrl`、`username`、`password`、`token`、`headers` 认证类等）直接拒绝并审计。
- `default_config` 中若含 `secretKeys` 声明的键按同规则加密/掩码。
- `test` 区分「连接探测（仅 connection + credential）」与「采集试运行（+ binding params + variables，样例限量）」；`checkRobots` 目标 URL 由连接 `baseUrl` + 绑定 `url` 解析，校验结果按绑定留存（不再用单一 `data_source.robots_result` 混淆多需求）。
- 适配器兼容：`SourceAdapter.fetch(config, maxRows)` / `probe(config)` 签名不变，合并解析后输出扁平 config；HTTP 适配器通过统一 `AuthInjector` 注入认证（修复数据服务无认证）；DB 适配器从展开后的 `username/password` 读取，后续可切 `AuthContext`。

## 5. 参数变量

### 5.1 两类变量

| 类别 | 说明 | 示例 | 维护方式 |
| --- | --- | --- | --- |
| 执行期系统变量 | 执行器注入，无需用户维护 | `${now}`、`${today}`、`${watermark}`、`${lastSuccessTime}`、`${batchNo}`、`${maxRows}`、`${page}`/`${cursor}` | 平台内置，衔接现有 `watermarkValue`、多轮排空、SERVICE `params` |
| 业务参数变量 | 按需求/源填写，改变采集范围而不换数据源 | `${shopId}`、`${bizDate}`、`${tenantId}`、`${region}` | 定义在数据源 `default_config.variables`（默认）与需求绑定 `source_config.variables`（关联时覆盖） |

### 5.2 变量定义（随 bindingSchema 下发，前端动态渲染）

```json
{
  "variables": [
    { "name": "shopId", "label": "门店号", "type": "string", "required": true, "default": "" },
    { "name": "bizDate", "label": "业务日期", "type": "date", "required": false, "default": "${today}" },
    { "name": "tenantId", "label": "租户", "type": "enum", "options": ["A", "B"], "default": "A" }
  ]
}
```

### 5.3 模板引用与解析

- 模板写法 `${var}` / `${var:default}`，可用于 `sql`、`table`/`where`、`path`、`url`、`body`、`params`、非敏感 `headers`。
- 解析时机：每次执行前按 §4.3 合并后解析（`ParamTemplateResolver`），解析结果不覆盖连接与凭证；持久化 `source_config` 存「模板 + 变量值」。
- 变量值不进日志与审计明文（脱敏摘要）；变量名禁止与连接/凭证键冲突；模板中不允许出现 `${credential.xxx}` 一类明文凭据引用。

### 5.4 注入防护

- DB：`${var}` 优先转为 `PreparedStatement` 参数占位（`?` 绑定），标识符类变量（表名/列名）仅允许 `[A-Za-z0-9_]` 白名单；禁止把变量直接字符串拼入 SQL。
- HTTP：query/body 变量统一 URL 编码；URL path 变量拒绝 `/`、`..` 等穿越字符。
- 变量解析失败或必填缺失：任务执行前失败并给出明确报错，不降级为原始 `${...}` 字符串发给目标。

## 6. 需求多源与任务执行（A 方案）

### 6.1 关系模型

- **需求 1:N 数据源绑定**：新增 `demand_source`（`demand_id, source_id, source_key, source_config, sort_no, status`）；`source_key` 为需求内别名（默认取 `sourceId` 或简短别名），用于结果表命名与告警定位。`collect_demand.source_id/source_type/source_config` 保留为默认源兼容字段或废弃（迁移回填）。
- **任务 1:1 源绑定**：`collect_job` 增加 `demand_source_id`（或 `source_key`），`source_id` 冗余保留；一个任务只绑定一条 `demand_source`，只执行一个源的采集。需求下可建多个任务（每个源至少一个），用现有 DAG `dependsOn` 与独立 Cron 编排。
- 建任务前校验：该 `demand_source` 已关联且启用、映射完整（按源结果表 `tableKey` 校验）、需求生效；`collect_demand.job_id` 改为按 `demand_id` 查询多任务，`linkJob/unlinkJob` 按多任务派生需求状态。

### 6.2 执行上下文变更

- `DemandApi` 增加 `binding(demandSourceId)` / `Snapshot.bindings`；`CollectExecutor.execute(job)` 开头按 `job.demandSourceId` 加载绑定：
  - `sourceApi.checkAuthorization(binding.sourceId)`、`robots` 按绑定目标校验；
  - `buildFetchConfig(binding)` 走 §4.3 四层合并 + 变量解析；
  - `adapterFactory.get(binding.sourceType)`；
  - 不再读取 `demand.sourceId()/sourceType()/sourceConfig()` 的唯一源假设。
- 采集循环（多轮排空、字段映射、去重、落库、水位）主体不变；`AI_SCRIPT` 走沙箱异步任务时按任务绑定 `taskRef/traceId` 关联。

### 6.3 结果表与字段映射（按源分表）

- 复用现有多结果表机制：`result_table_meta.table_key` 按源维度命名（如 `source_key`；单源含多结果表时为 `source_key__原table_key`），物理表仍为 `r_<demandId>[_<tableKey>]`。
- `field_mapping` 唯一键 `(demand_id, version, table_key, result_field)` 天然按源隔离；校验 `table_key` 长度（`VARCHAR(64)`）与字符（`[A-Za-z0-9_]`），`ResultTableService` 建表/显示名按源生成，避免复合 key 超长或非法。
- 多源**不合并同一张结果表**（A 方案既定）；若业务后续要求合并（union），需另案处理字段冲突、跨源去重与水位口径。

### 6.4 水位、去重、质量

- 每源一任务时：`watermark_store` 的 `jobId` / `jobId::tableKey` 天然隔离、不改；`result_dedup` scope `demandId:tableKey` 按源独立；`quality_result (demandId, jobId, batchNo)` 每源独立评分与首空批次告警。
- 若仅做「按源分表」则不引入跨源去重；跨源同一业务主键的合并判重留作后续评估。

### 6.5 调度、锁、重试、冲突与限流

- `JobRunService` 锁 `sdp:lock:job:{jobId}`、重试/超时仍按单任务（每源独立任务），无需改为跨源事务；单源失败不影响其他源的任务。
- `JobAppService.timeline` 冲突检测：按任务绑定的 `source_id` 判定数据源冲突；同需求不同 `source_key` 的任务不报「同需求任务重叠」（或降级为提示）。
- 限流：执行链路补齐按 `sourceId` 的连接级分布式限流（Redis/信号量），配置取 `rateLimit/minInterval`；同一数据源被多任务/多需求并发时共享配额；沙箱出网目标限流与之对齐（Phase2.5 §13.6.5）。

### 6.6 状态机与变更语义

- 需求状态派生：至少关联 1 个源 → 采集中；所有必填源已建任务且映射完整 → 已完成；新增/解绑源后按剩余绑定重新派生。
- `DemandAppService.bindSource/change` 按 `demand_source` 条目操作：新增绑定、更换某源、更新某源参数（新增 `PUT /demands/{id}/source-bindings/{bindingId}` 只改参数/变量不换源）；`version+1` 与 `copyMappingsToVersion` 语义默认按需求整体版本，变更记录标注受影响源（待产品确认，见 §10）。
- 需求已关联数据源的删除保护扩展为：被任何 `demand_source` 引用的数据源/凭证禁止删除。

### 6.7 告警、Webhook、审计、结果查询

- 告警 `raiseJobFailure/raiseEmptyBatch` 增加 `sourceId/sourceKey` 参数，便于多源定位；Webhook `result.ready` 每任务执行（每源）发一次，或按批次汇总（待确认）。
- 结果查询、导出、开放 API、脱敏与数据权限仍按 `demand_id` 查询；结果元数据/接口补充 `source_key` 展示与可选筛选；执行日志/审计记录 `demand_source_id` 与源标识。
- `job_exec_log`、`agent_trace` 增加源标识；多源任务在监控看板可按源过滤。

### 6.8 AI 与沙箱衔接

- `AgentToolService` 的 `get_source_schema / test_source / loadSourceSchema` 从「需求唯一源」改为按 `sourceKey` 或绑定列表查询；只返回凭证类型与脱敏摘要，绝不返回凭证字段；支持带绑定参数与变量试运行。
- `AI_SCRIPT` 作为某个源绑定的适配器；沙箱结果包（Result Envelope）经 `IngestService` 入库时按 `demand_source` 对应结果表 `tableKey` 落表，`traceId + artifact.sha256` 幂等。

## 7. 数据模型与迁移（批次一 `biz/V33`、批次二 `biz/V34` + `result/V3` 均已落地）

| 变更 | 内容 |
| --- | --- |
| 新增 `credential` | 字段见 §3.2；索引 `(owner_id, status)`；敏感字段 `ENC(...)` |
| `data_source` | `conn_config` 瘦身为连接定位；启用已有 `credential_ref` 存 `credentialId`（加索引）；新增 `default_config JSON NULL`、`config_version INT DEFAULT 1` |
| 新增 `demand_source` | `demand_source_id`（PK）、`demand_id`、`source_id`、`source_key`、`source_config JSON`、`sort_no`、`status`、审计字段；唯一键 `(demand_id, source_key)`、索引 `(demand_id)`、`(source_id)` |
| `collect_job` | 新增 `demand_source_id VARCHAR(32)`（历史回填为需求默认绑定）、`source_key VARCHAR(64)`；`source_id` 保留 |
| 数据回填 | 按类型从旧 `data_source.conn_config` 抽取凭证建 `credential` 记录并回写 `credential_ref`；`bindingKeys` 对应键移入 `default_config`；旧 `collect_demand.source_id/source_config` 回填一条 `demand_source`；旧任务回填 `demand_source_id` |
| 兼容双读 | 迁移未完成/旧记录 `credential_ref` 为空时仍从 `conn_config` 读取并合并；编辑保存或迁移后归一；`source_config` 历史整包按白名单过滤后作为绑定参数 |
| 回滚（expand-contract） | 先只增列/增表 + 兼容读，待全部读写切新结构并稳定一个版本后再清理旧键，不做破坏性删列迁移 |

## 8. 接口与前端改造清单

**后端**

| 位置 | 改动 |
| --- | --- |
| 新增 `module/m2credential` | `CredentialEntity/Mapper/Service/Controller`：列表/详情/创建/更新/删除（引用拦截）/`rotate`/`usages`/`types`；按 authType schema 识别 secret 字段并加密；审计不记明文 |
| `SourceTypeRegistry`（扩 `SourceAdapterFactory`） | 类型描述：connectionSchema/credentialSchema/bindingSchema/bindingKeys/variables/capabilities；`GET /api/v1/source-types`、`GET /api/v1/sources/{id}/schema` |
| `SourceDTO` / `SourceAppService` | `connConfig` 仅连接；新增 `credentialRef`、`defaultConfig`；`validate` 按注册表 schema；`apply`/`mask` 覆盖两处敏感键；`test(id, bindingParams)` 支持试运行；`checkRobots` 按绑定目标；`delete` 检查 `demand_source`/凭证引用 |
| `SourceApiImpl` / `SourceApi` | 新增 `resolveRuntimeConfig(sourceId, bindingId?)`（四层合并 + 凭证展开 + 变量解析 + 白名单）；`loadConnConfig` 内部改为合并解析保持调用方兼容 |
| `ParamTemplateResolver`（新增） | 系统变量注入、业务变量解析、SQL 参数化/标识符白名单、HTTP 编码、失败即报错 |
| `AuthInjector`（新增） | 按 authType 将凭证展开为适配器/HTTP 请求需要的字段（Basic/Bearer/API_KEY/自定义头/Service Token） |
| `DemandAppService` / `DemandController` | `bindSource`/`change` 接收 `{sourceId, sourceConfig}` 或绑定列表；新增 `GET/POST /demands/{id}/source-bindings`、`PUT/DELETE /demands/{id}/source-bindings/{bindingId}` 更新参数变量；按绑定校验映射完整与状态派生；拒绝连接/凭证键与必填变量缺失（已落地 Phase2.15） |
| `JobAppService` / `JobDTO` / `CollectJob` | 建任务/更新要求指定 `demandSourceId`（单源）；按绑定校验；`timeline` 冲突检测按绑定源；`unlinkJob` 支持多任务（已落地 Phase2.15） |
| `CollectExecutor` / `JobRunService` | 执行上下文改读任务绑定 + 四层合并 + 变量解析；多轮排空/水位/去重/质量/告警按源绑定执行；执行日志带源标识；新增 `SourceRateLimiter` 同源限流（进程内，已落地 Phase2.15） |
| `CollectExecutor.buildFetchConfig` | 改为按绑定调用 `SourceApi.resolveRuntimeConfig`/变量解析；`SKIP_TRIGGER`/`applyWatermarks` 按绑定任务传递（单源任务自然隔离）（已落地 Phase2.15） |
| 适配器 | `ApiSourceAdapter` / `DataServiceSourceAdapter` 经 `AuthInjector` 注入认证；`DbSourceAdapter` 字段归属调整保持 `username/password` 展开兼容；`FileSourceAdapter` rootPath 规范化与防路径穿越；`AiScriptSourceAdapter` 占位按 Phase2.5 §13.6 接沙箱（前四项已落地 Phase2.14/2.15，AI_SCRIPT 沙箱执行见 Phase2.12） |
| 迁移 | 批次一 `V33__iteration5_credential_vault.sql` 已落地（`credential` 表、`data_source.default_config`/`config_version`/`idx_credential_ref`、权限点 `credential:view`/`credential:manage`）；批次二 `V34__iteration5_demand_multi_source.sql`（`demand_source`、`collect_job.demand_source_id`/`source_key`、存量默认绑定与任务回填）与 `result/V3__iteration5_exec_log_source.sql`（`job_exec_log` 源标识）已落地（Phase2.15）；旧 `conn_config` 抽取由凭证中心绑定与双读兼容承接 |

**前端**

1. 新增「凭证管理」页面（菜单 + 权限）：按 `authType` 动态表单（DB 账号密码、Bearer Token、API Key、自定义 Header、AK/SK）；列表显示脱敏账号/引用数/状态/过期；编辑 `******` 回填；查看引用方；支持行内新建供数据源表单选择。
2. `SourceListView.vue`：连接表单拆为「连接定位（按 connectionSchema 动态渲染）+ 选择凭证（下拉/行内新建）+ 默认采集参数（bindingSchema + 变量默认值，可留空）」；类型创建后只读；保留高级 JSON 只读参考。
3. 需求数据源关联：`SdDemandSourceDialog.vue` 支持单次添加多个源绑定，选中源后按 `bindingSchema` 渲染参数与变量表单（必填校验、默认值预填），提交 `{sourceId, sourceConfig}`；已绑定列表支持「编辑采集参数」「更换源」「解绑（校验任务/映射）」；关联前可试运行。
4. 任务页：新建任务需选择「需求 + 数据源绑定（sourceKey）」，显示绑定源与参数摘要；任务详情展示源标识、按源水位与告警。
5. 蓝图页：新增 M4.5 / 迭代五阶段与能力条目（见 §9）。

## 9. 分期落地与验收

| 阶段 | 蓝图能力 key | 交付内容 | 验收要点 |
| --- | --- | --- | --- |
| P0 凭证与分层底座（已落地 Phase2.14） | `source-type-registry`、`credential-vault`、`source-config-layers` | `credential` 表与模块、`credential_ref` 启用、四层合并解析、注册表 schema、旧数据迁移与双读兼容、凭证管理页、数据源表单凭证选择；修复 API 嵌套 `headers` 明文与数据服务无认证；承接迭代三遗留 L-04（FILE/API 样例 schema 稳定性与凭据安全表单） | 同一凭证可被多个数据源引用；删除被引用凭证被拦截；更新凭证后无需改数据源即可生效；旧数据无需停机迁移即可运行；`headers` 敏感键落库为 `ENC(...)`；明文凭据不出现在接口/日志/审计；FILE/API 样例 schema 稳定可推断，凭据仅由安全表单录入且不经对话/模型 |
| P1 参数变量与多源绑定（已落地 Phase2.15） | `param-variables`、`demand-multi-source` | 参数变量定义与模板解析（SQL 参数化/HTTP 编码）、数据源默认参数、需求绑定多源与参数/变量编辑、按绑定试运行、状态派生与变更语义 | 同一 DB/API/SERVICE/FILE 连接可在不同需求填不同 sql/path/url/endpoint/params 正常采集；绑定参数不能覆盖连接/凭证键；必填变量缺失被拦截；注入字符不生效 |
| P2 多源任务执行与治理（已落地 Phase2.15） | `job-multi-source` | `collect_job` 绑定 `demand_source`、执行上下文改读绑定、结果表按源 `table_key`、`timeline` 冲突按源、告警/Webhook/审计带源标识、同源并发分布式限流、AI 工具按绑定查询 | 同一需求绑定 2+ 数据源后各自任务独立成功/失败/重试/水位/告警；结果按源分表且映射不串；同需求不同源任务不被误报冲突；同源并发受限流约束；单源失败不影响其他源；存量单源需求行为不回退 |

**回归范围**：`CollectExecutorDrainTest`、`CollectExecutorWatermarkTest`、多结果表（`V11`）、`SERVICE` 采集目录与触发、`Robots` 校验、`AgentToolService` 的 source schema/test、`MaskingService` 机密字段链路、前端 `vue-tsc` 类型检查。

## 10. 关键决策与待确认

**已定（A 方案）**

| 决策 | 结论 |
| --- | --- |
| 需求与数据源关系 | 需求 1:N 绑定（`demand_source`） |
| 任务与数据源关系 | 任务 1:1 绑定单源（每源一任务，DAG/Cron 编排） |
| 多源结果存放 | 按源分表（复用多结果表 `table_key`），不合并同表 |
| 失败语义 | 源级独立成功/失败/重试/告警，单源失败不影响其他源 |
| 凭证边界 | 独立 `credential` 表；与 `api_credential`（入站）不复用 |

**待确认**

| 事项 | 影响 |
| --- | --- |
| 需求多源变更时的 `version` 与映射复制口径（需求整体版本 vs 按绑定条目） | `DemandAppService.change` / `copyMappingsToVersion` |
| Webhook `result.ready` 粒度（每源一次 vs 按批次汇总） | `WebhookService.publishResultReady` 调用点 |
| 凭证可见范围（本人/团队/全局）与权限点命名 | 前端凭证管理页与 `force` 权限配置 |
| 是否要求多源结果合并同一结果表（union） | 后续需要跨源映射/去重/水位扩展 |

## 11. 约束与红线

- 凭证明文永不落盘、不进日志/审计/前端/AI 对话；`SECRET_KEYS` 之外由 `authType` schema 声明加密字段。
- 绑定参数与变量绝不能覆盖连接与凭证键；白名单由平台服务端强制执行。
- 每任务单源执行、按源分表、水位只进不退、去重与质量口径按源独立（合并同表另案）。
- 同一数据源连接级限流对多需求/多任务共享，不允许通过新建需求绕过配额。
- 存量旧数据兼容双读、无破坏性迁移；所有变更留审计，删除被引用凭证/数据源一律拦截。
