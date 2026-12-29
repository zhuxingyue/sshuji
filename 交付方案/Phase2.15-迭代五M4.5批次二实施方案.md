# Phase2.15 迭代五 M4.5 批次二实施方案（参数变量 + 需求多源绑定 + 多源任务执行）

> 版本：M4.5 批次二（已落地） · 日期：2026-12-29
> 上游规划：《Phase2.6-迭代五数据源通用化与多源任务实施方案.md》§5（参数变量）、§6（需求多源与任务执行 A 方案）、§7（迁移）、《Phase2.11-迭代承诺与重基线方案.md》§3（M4.5 6 项已承诺 P0）、§6（迁移编号登记）、《Phase2.10-迭代三遗留AI规划项整理与后续迭代归集.md》（L-04）。
> 范围界定：本批次交付 M4.5 6 项承诺中的后 3 项——`param-variables`（系统/业务变量与模板解析）、`demand-multi-source`（需求 1:N 多源绑定与参数覆盖）、`job-multi-source`（A 方案每源一任务、结果按源分表、同源限流），并配套前端多源绑定弹窗、需求详情绑定管理与任务页绑定源选择。批次一（`source-type-registry`、`credential-vault`、`source-config-layers` 与 V33）已见《Phase2.14-迭代五M4.5批次一实施方案.md》。

---

## 1. 背景与目标

批次一已把凭证、连接、默认采集参数四层底座与类型注册表落地，并预留了 `SourceApi.resolveRuntimeConfig(sourceId, bindingConfig)` 绑定参数入口。批次二在底座之上补齐「参数变量 → 多源绑定 → 每源一任务」的完整闭环：

1. **参数变量与模板解析（`param-variables`）**：采集参数支持 `${var}` / `${var:default}` 模板；系统变量（`now/today/watermark/lastSuccessTime/batchNo/maxRows/page/cursor`）执行期注入，业务变量定义随 `SourceTypeRegistry.variables` 与数据源 `default_config.variables` 下发、在需求绑定层填值；`ParamTemplateResolver` 统一解析并做注入防护（DB 参数化/标识符白名单、HTTP 编码、路径防穿越），变量缺失、引用明文凭据或越界取值直接报错。
2. **需求 1:N 多源绑定（`demand-multi-source`）**：新增 `demand_source` 绑定表，一个需求可绑定多个数据源（`source_key` 需求内唯一，首个为 `default`），绑定层按类型 `bindingKeys` 白名单覆盖采集参数并保存变量值；`source-bindings` CRUD、按绑定试运行、绑定与任务/映射联动校验、需求状态按绑定派生；存量单源需求回填为 `default` 绑定，行为不回退。
3. **多源任务执行与结果归属（`job-multi-source`）**：任务 1:1 绑定 `demand_source`（A 方案），`CollectExecutor` 执行上下文从「需求唯一源」改为「任务绑定源」（default 绑定走连接+绑定覆盖，非 default 绑定走四层合并 + 变量解析）；结果按源分表（`tableKey = sourceKey[__原tableKey]`）；执行日志、timeline、DAG 节点带源标识；`SourceRateLimiter` 按 `sourceId` 做同源限流；`get_source_schema`/`test_source`/`bind_demand_source`/`create_job` 支持多源绑定参数。

M4.5 6 项承诺状态（与蓝图数据一致，全部 done）：

| 能力 key | 状态 | 进度 | 说明 |
| --- | --- | --- | --- |
| `source-type-registry` | done | 100% | 批次一落地（Phase2.14）；批次二补齐 `variables` 定义放行与 AI 侧按绑定带参样例 |
| `credential-vault` | done | 100% | 批次一落地（Phase2.14） |
| `source-config-layers` | done | 100% | 批次一落地（Phase2.14）+ 批次二系统变量注入、`test(id, bindingParams)` 带参试运行与 File `rootPath` 防穿越 |
| `param-variables` | done | 100% | **本批次落地**（`ParamTemplateResolver` + 变量定义下发 + 系统变量注入） |
| `demand-multi-source` | done | 100% | **本批次落地**（V34 `demand_source` + `source-bindings` CRUD + 按绑定试运行） |
| `job-multi-source` | done | 100% | **本批次落地**（`collect_job` 绑定 + 按源分表 + `result/V3` 执行日志源标识 + 同源限流） |

---

## 2. 交付物清单

### 2.1 数据库迁移 `biz/V34` 与 `result/V3`

- `V34__iteration5_demand_multi_source.sql`（业务库）：
  - 新增表 `demand_source`：`demand_source_id`（PK，`DS*`）、`tenant_id`（默认 `default`，预留）、`demand_id`、`source_id`、`source_key`（需求内键，`default`=存量单源）、`source_config JSON`（绑定层采集参数与业务变量值）、`sort_no`、`status`（启用/停用）、`create_time`、`update_time`；唯一键 `uk_demand_source_key (demand_id, source_key)`，索引 `idx_ds_demand (demand_id)`、`idx_ds_source (source_id)`。
  - `collect_job` 新增 `demand_source_id VARCHAR(32)`、`source_key VARCHAR(64)`（`source_id` 冗余保留）与索引 `idx_job_demand_source`。
  - 回填：存量 `collect_demand.source_id` 非空记录生成 `source_key='default'` 默认绑定（`ds_` + MD5 24 位，`source_config` 沿用旧值）；存量任务按 `demand_id + source_id` 挂接默认绑定，回填 `demand_source_id`/`source_key`。
- `V3__iteration5_exec_log_source.sql`（结果库）：
  - `job_exec_log` 新增 `demand_source_id`、`source_key`、`source_id`（冗余），用于多源任务执行日志排障与回放。
- 未新增权限点（绑定管理复用 `demand:view` / `source:manage`，任务复用既有 `job:*`）。

### 2.2 参数变量与模板解析（`param-variables`）

- **`ParamTemplateResolver`**（`integration/datasource`，新增）：
  - 系统变量 `SYSTEM_VARS = {now, today, watermark, lastSuccessTime, batchNo, maxRows, page, cursor}`；禁止变量集合 `FORBIDDEN_VARS` + 连接/凭证键（`password/secret/token/apiKey/...`）。
  - `validateName(name)`（业务变量定义与取值校验）：拒绝系统变量、凭证/连接键、`__` 前缀；`validateTemplateVar`（模板占位符）：允许系统变量，仍拒绝 `FORBIDDEN_VARS`/凭证键/`__` 前缀。
  - `resolveConfig(sourceType, rawConfig, businessVars, systemVars)`：移除 `variables`；扫描禁止引用；按类型做模板替换与注入防护——
    - DB：SQL 中 `'${var}'` 等值模板转 `?` 占位并输出 `__sdp_sql_params`（探针 SQL 输出 `__sdp_probe_params`）；表名/列名等标识符变量仅允许 `[A-Za-z0-9_]` 白名单；
    - API：`url` 路径模板拒绝 `/`、`\`、`..`、`?`、`#` 与控制字符；`queryParams` 键值、`headers`（跳过敏感头）、`body` 做模板替换与 JSON 转义；支持 `${var:default}` 缺省值；
    - FILE：`path` 路径变量同规则防穿越；
    - SERVICE：路径 + `body` 转义；其余键走普通字符串模板替换。
  - `resolveContent` 支持 `${var}` 与 `${var:default}`（缺失且无默认报错）；`systemVars(watermark, lastSuccessTime, batchNo, maxRows, page, cursor)` 构造执行期系统变量（`page` 默认 `"1"`）。
  - `VariableDef` 与 `validateValues` / `resolveVariableValues`：按变量定义校验必填、枚举、未定义变量（缺必填报「缺少必填变量：xxx」，未定义报「未定义的变量：xxx」）。
- **`SourceTypeRegistry`**：`bindingKeys` 放行 `variables`，接口下发类型级 `variables` 定义；`validateBindingConfig` 校验绑定层只含白名单键 + 合法 `variables`。
- **`SourceConfigResolver`**：`default_config` 合并时去除 `variables`（仅作变量定义，不下发适配器）；绑定层按 `bindingKeys` 白名单过滤（含 `variables` 放行），连接/凭证键不可覆盖。
- **`SourceApi` / `SourceApiImpl`**：新增 `variableDefs(sourceId)`（类型级 + 数据源默认变量定义合并）、`validateBindingConfig(sourceId, binding)`、`resolveVariables(sourceId, binding)`、`rateLimit(sourceId)`、`sourceBrief(sourceId)`；旧方法与 `checkAuthorization/robotsCheck/sourceType` 统一改经 `SourceAppService.find` 收口（不再直读 `SourceMapper`）。
- **`SourceAppService`**：`variableDefsOf(entity)`；`test(id, bindingConfig)` 区分连接探测（`mode=connection_test`）与带参试运行（`mode=binding_test`，绑定白名单 + 必填变量校验 + 模板解析后限量采样）；`schema(id)` 合并返回变量定义与默认配置。

### 2.3 需求多源绑定（`demand-multi-source`）

- **`DemandSource` 实体 / `DemandSourceMapper` / `DemandSourceDTO`**（`module/m1demand`，新增）：映射 `demand_source`；DTO 含 `sourceId/sourceKey/sourceConfig/variables/sortNo/status`。
- **`DemandAppService`**：
  - `bindings(demandId)` / `sourceBindings(demandId)`（含 `sourceName/sourceType/sourceEnabled/variableDefs/jobCount/jobIds`）；
  - `addBinding(demandId, dto)`：需求须已生效/可关联；`source` 须启用；`sourceKey` 规则 `[A-Za-z][A-Za-z0-9_]{0,11}`，首个绑定默认 `default`，同需求重复 `40901`（数据源标识已存在）；执行 `SourceApi.validateBindingConfig`（连接/凭证键拒绝、必填/未定义变量校验）；审核通过后首次绑定进入「采集中」；
  - `updateBinding(demandId, bindingId, dto)`：仅修改采集参数/变量/排序/状态（禁止改 `sourceKey`），换源需无关联任务否则冲突；
  - `deleteBinding(demandId, bindingId)`：已关联任务禁止解绑 `40901`；解绑后按剩余绑定重新派生需求状态；
  - `requireJobBinding(demandId, demandSourceId)`：多启用绑定必须指定 `demandSourceId`（400）；停用或不属于需求 409；已被任务占用 409；单绑定或存量未传沿用默认绑定；
  - `linkJob/unlinkJob`、`deriveProgressStatus`：全部启用绑定均已建任务 → 需求「已完成」；任务数/候选按绑定剩余计算（`jobCandidates` 支持多源剩余绑定）；
  - `bindSource/change` 接收绑定参数并走白名单/变量校验（兼容旧单源调用）。
- **`DemandApi` / `DemandApiImpl`**：新增 `Binding` 记录与 `binding(bindingId)`、`bindings(demandId)` 查询；供任务、执行器与 AI 工具按绑定读取。
- **`DemandController`**：新增 `GET/POST /api/v1/demands/{id}/source-bindings`、`PUT/DELETE /api/v1/demands/{id}/source-bindings/{bindingId}`（GET 需 `demand:view`，写需 `source:manage`）。
- **`SourceController`**：`POST /api/v1/sources/{id}/test` 支持可选请求体 `bindingParams`（或直接参数 + `variables`），用于关联前带参试运行。

### 2.4 多源任务执行与结果归属（`job-multi-source`）

- **`CollectJob` / `JobDTO` / `JobAppService`**：
  - `collect_job` 实体新增 `demandSourceId`、`sourceKey`；建任务按绑定创建（`sourceId/demandSourceId/sourceKey` 均取绑定），同绑定重复建任务 `40901`；编辑任务未传 `demandSourceId` 保持原绑定，改绑校验归属/启用/未占用；有效 `tableKey` 长度 ≤40 校验；
  - 任务详情返回 `binding` 与 `recentLogs`（带来源标识）；`jobCandidates` 支持多源剩余绑定；
  - `timeline` 冲突检测与 DAG 节点输出 `demandSourceId`/`sourceKey`，同需求不同源任务不误报冲突。
- **`CollectExecutor`**：
  - 按 `job.demandSourceId`（兼容旧任务回退默认绑定）加载绑定；`default` 绑定走「连接 + 凭证 + 默认参数 + 绑定覆盖」，非 `default` 绑定走四层合并 + 绑定白名单；
  - 每轮构建执行配置：`businessVars`（绑定变量值，含默认值/类型转换）+ `systemVars(watermark, lastSuccessTime, batchNo, maxRows, page)` → `ParamTemplateResolver.resolveConfig` → 适配器；
  - 按源分表：`default` 保留原 `tableKey`，非 `default` 有效表键为 `sourceKey[__baseTableKey]`（无子表时即 `sourceKey`），复用多结果表建表/映射/去重/质量/水位（水位仍按 `jobId[::tableKey]` 天然隔离）；
  - 执行日志（`result/V3`）写入 `demand_source_id`/`source_key`/`source_id`；调用 `SourceRateLimiter.acquire(sourceId, rateLimit, minInterval)` 做同源限流。
- **`JobRunService`**：执行日志补充绑定来源字段；重试/锁仍按单任务粒度，每源独立成功/失败。
- **`SourceRateLimiter`**（`integration/datasource`，新增）：按 `sourceId` 维度进程内串行化调用，间隔 `max(minInterval*1000, ceil(1000/rateLimit))` ms，单次申请最长等待 60s（超时记警告并继续）。
- **`ResultRepository`**：按源有效表键解析物理表与元数据（`r_<demandId>[_<effectiveTableKey>]`）；`pageLogs` 返回来源字段；结果表/质量/告警按任务（每源）隔离。
- **`AgentToolService`**：
  - `get_source_schema` / `test_source` 支持 `sourceId` 或 `bindingId` 或 `demandId + sourceKey`，可带 `bindingParams/variables/sourceConfig` 覆盖；按绑定解析后回填 `bindingId/demandId/sourceKey` 便于调用方关联后续操作；
  - `bind_demand_source` 支持 `sourceKey/sourceConfig/variables` 多源绑定（高危需确认）；`create_job` 支持 `demandSourceId`（多源必填）；
  - File 根目录校验与 `rootPath` 防路径穿越（绝对路径/`..` 拒绝）。
- **`agent-service`**：`tools/registry.mjs` 的 `get_source_schema`/`test_source`/`bind_demand_source`/`create_job` 参数 schema 支持绑定与变量；`skills.mjs` executor 工作流补充多源绑定、按绑定 schema/试运行、多绑定分别建任务说明。

### 2.5 前端（sdp-front）

- **`api/credential.ts`**：新增 `SourceSchemaField`、`VariableDef`、`DemandSourceBinding` 类型；`SourceTypeSchema.variables`、`sourceTypeApi.sourceSchema` 返回绑定与变量定义；新增 `demandSourceApi`（`list/add/update/remove` source-bindings）与带参 `test`。
- **`components/SdDemandSourceDialog.vue`**：支持单次多源绑定；选中源后按 `bindingSchema` 渲染采集参数、按 `variables` 渲染业务变量表单（必填校验、默认值预填）；关联前带参试运行；提交 `{sourceId, sourceKey, sourceConfig, variables}`；展示连接/凭证键不可覆盖与变量缺失错误。
- **`views/demand/DemandDetailView.vue`**：已绑定数据源列表（`sourceKey/类型/状态/任务数/变量摘要`，关联任务带启用状态标签），支持编辑采集参数与变量、启停、更换源（无任务）、解绑（校验任务/映射）、新增绑定；概览「关联任务」卡片按需求返回的 `jobs` 展示**全部关联任务**（来源 `sourceKey` 标签、任务名、启用/最近执行状态、`jobId`、数据源、Cron、最近执行时间，标题栏任务数与「全部任务」入口），不再仅显示单个 `jobId`。
- **`views/job/JobCreateView.vue`**：选择需求后加载绑定列表并要求选择绑定源（多绑定必选），展示 `sourceKey` 与绑定参数摘要；提交 `demandSourceId`。
- **`views/job/JobDetailView.vue`**：展示任务绑定 `sourceKey/sourceId` 与参数摘要，执行日志展示来源标识。
- **`views/job/JobListView.vue` / `TimelineView.vue`**：任务列表展示绑定源标识；甘特/时间线槽位按绑定源着色/标签。

---

## 3. 接口与权限速查

| 接口 / 能力 | 鉴权 | 说明 |
| --- | --- | --- |
| `GET /api/v1/demands/{id}/source-bindings` | `demand:view` | 绑定列表（含变量定义、任务数、任务 ID、源启停状态） |
| `POST /api/v1/demands/{id}/source-bindings` | `source:manage` | 新增绑定（`sourceId/sourceKey/sourceConfig/variables`）；首个默认 `sourceKey=default`；连接/凭证键拒绝、必填/未定义变量拒绝（`40001`）；重复 `sourceKey` `40901` |
| `PUT /api/v1/demands/{id}/source-bindings/{bindingId}` | `source:manage` | 更新采集参数/变量/排序/状态；禁止改 `sourceKey`；已关联任务时不可换源（`40901`） |
| `DELETE /api/v1/demands/{id}/source-bindings/{bindingId}` | `source:manage` | 解绑；已关联任务拦截（`40901`）；解绑后重算需求状态 |
| `POST /api/v1/sources/{id}/test`（body 可带 `bindingParams` 或参数+`variables`） | `source:manage` | 无 body 为连接探测（`connection_test`）；带绑定参数为试运行（`binding_test`，模板解析/注入防护/必填变量校验） |
| `POST /api/v1/jobs`（`demandSourceId`） | `job:manage` | 按绑定建任务；多启用绑定未指定 `demandSourceId` 返回 `40001`；同绑定重复建任务 `40901`；`tableKey` 长度/字符校验 |
| `GET /api/v1/demands/{id}` | `demand:view` | 详情新增 `sourceBindings`、`bindingCount`、按绑定汇总的 `resultTables` |
| `GET /api/v1/jobs/{id}` | `job:view` | 详情新增 `binding`；`recentLogs` 带 `demand_source_id/source_key/source_id` |
| `GET /api/v1/jobs/timeline`、`GET /api/v1/jobs/dag` | `job:view` | 槽位/节点带 `demandSourceId/sourceKey` |
| 错误约定 | — | 参数/校验错误 HTTP 200 + `body.code=40001`；冲突 `40901`；无权限 HTTP 403 |

---

## 4. 配置与环境变量

- 本批次**不新增环境变量**：`SDP_MAX_FETCH_ROWS` / `SDP_MAX_DRAIN_ROUNDS` / `SDP_MAX_DRAIN_SECONDS` 继续控制单轮与多轮排空；同源限流取数据源 `rate_limit/min_interval`；变量校验与模板解析由平台强制。
- 首次启动自动执行 `biz/V34` 与 `result/V3`（`SchemaMigrator`），存量单源需求/任务自动回填默认绑定，无需手工脚本。
- **本地验证提示**：若共享 RabbitMQ 的 `sdp.job.execute` 队列存在其他环境旧版消费者，会抢占默认绑定任务消息并以旧代码执行；本地端到端验证建议以 `SDP_MQ_ENABLED=false` 启动 `sdp-back`（进程内 `LocalJobPublisher`），`deploy/.env` 仍保留 `true` 供发布/联调使用。

---

## 5. 迁移编号登记

按《Phase2.11》§6「先登记后创建」规则：`biz/V34`（`V34__iteration5_demand_multi_source.sql`）与 `result/V3`（`V3__iteration5_exec_log_source.sql`）已被本批次实际占用，原 `biz/V34` 为 M6 数据服务占位，M6~M13/M5.5 占位统一再顺延为 `biz/V35~V43`；Phase2.11 §6 登记表与 §8 复校记录已同步更新。

---

## 6. 验证与验收结果

| 验证项 | 方法 | 结果 |
| --- | --- | --- |
| 后端构建与单测 | `mvn -B -q clean package`（含 20 项单测，新增 `ParamTemplateResolverTest` 4 项） | 通过（EXIT=0）；`target/sdp-back-1.0.0.jar` 重新打包并重启成功 |
| 前端类型检查 | `npm run typecheck`（`vue-tsc --noEmit`） | 通过（EXIT=0） |
| 端到端接口验证 | `platform/.tmp/e2e-m45b.py`（本地 `sdp-back` + 内置 Mock HTTP 服务 `127.0.0.1:18998`、FILE 样例、远端 MySQL SQL 参数化校验、admin/analyst 角色） | **72/72 通过** |
| 蓝图数据校验 | `node .tmp/validate-blueprint.mjs` | `TOTAL 157 / dups 0 / badStage 0 / badMod 0 / dangling 0 / selfDep 0`；状态 `done 55 / doing 18 / planned 84`；阶段 `done 5 / doing 1 / planned 11`（M4.5 转 done）；承诺 `commit 29 / candidate 33 / frozen 32`；`plannedNoCm 0 / badCm 0 / frozenNoTrigger 0` |

端到端覆盖摘要（72 项）：

- **参数变量与模板**：带变量定义的 API 数据源与 schema 合并返回变量定义；变量名与连接/凭证键冲突 400、与系统变量冲突 400；带参试运行缺必填变量/未定义变量/路径 `..`/模板引用凭证键均被拒绝；API 路径/请求头/查询参数模板替换且编码正确；DB SQL 模板参数化（注入值按 `?` 绑定、不返回任意行）与标识符白名单；FILE 路径变量 `..`、`/` 拦截、`allowSubdir=false` 拒子目录、绑定层不得覆盖 `rootPath`、合法变量模板读取成功。
- **需求多源绑定**：绑定参数含连接键 400、缺必填变量 400、未定义变量 400、非法 `sourceKey` 400；首个绑定 `default` 并回显变量定义，首次绑定后需求进入「采集中」且详情返回 `sourceBindings`；新增第二绑定 `s2`、重复 `sourceKey` 409、更新禁止改 `sourceKey`、更新参数与变量生效、绑定列表 `jobCount=0`、停用/启用、analyst 无 `source:manage` 403。
- **多源任务执行与分表**：多绑定未指定 `demandSourceId` 建任务 400；按 `default`/`s2` 分别建任务、同绑定重复建任务 409；仅 `default` 建任务时需求仍「采集中」、已关联任务的绑定禁止解绑/换源 409；全部绑定建任务后需求「已完成」；任务详情返回对应绑定；两任务各自执行成功且执行日志带来源标识；执行期按绑定解析各自变量（`default=acme/hello`、`s2=beta/world2`）；默认绑定结果写入默认表、`s2` 绑定按源分表（`tableKey=s2`）仅含 `s2` 数据；需求详情 `resultTables` 含 `s2` 有效表键与物理表；`recentLogs`/timeline 槽位/DAG 节点带 `demandSourceId/sourceKey`。
- **AI 工具联动**：`get_source_schema` 按 `demandId+sourceKey` 带参采样（回填 `bindingId`、采样请求按绑定变量解析路径/租户头）；`test_source` 按 `bindingId` 与顶层 `bindingParams/variables` 带参试运行；`bind_demand_source` 未确认被拒绝、确认后新增多源绑定并保留变量值（高危确认）；`create_job` 按 `demandSourceId` 创建任务且详情绑定正确。

本批次修复的缺陷：

- `ParamTemplateResolver.validateTemplateVar` 原禁止模板引用系统变量（`${page}`/`${batchNo}` 等无法使用）→ 模板允许系统变量、业务变量定义仍禁止，并补充 `ParamTemplateResolverTest` 4 项单测覆盖。
- `AgentToolService` 的 `get_source_schema`/`test_source` 通过 `demandId+sourceKey` 解析绑定后未回填 `bindingId/demandId/sourceKey` → 已回填，AI 调用方可关联后续建任务/绑定操作。

---

## 7. 已知限制与后续安排

| 项 | 当前状态 | 后续安排 |
| --- | --- | --- |
| 同源限流 `SourceRateLimiter` | 进程内按 `sourceId` 串行化（单实例生效） | 多实例部署时改为 Redis 分布式限流（令牌桶/时间戳原子脚本），与 M7/M11 容量底座对齐 |
| 执行期变量快照写入执行日志与 trace | 执行日志已记录来源标识（`demand_source_id/source_key/source_id`），变量快照未落库 | 后续在 `job_exec_log` 增加脱敏变量摘要字段并在 trace 展示，便于回放排障 |
| 告警/Webhook 显式源标识 | 按「每源一独立任务」实现隔离，告警/Webhook 记录已含 `jobId`，未额外冗余 `source_key` | 多源告警定位需求增长时补充 `source_id/source_key` 到告警与 Webhook 载荷 |
| 需求多源变更的版本口径 | 需求 `version+1` 与映射复制仍按需求整体；绑定新增/参数修改不改需求版本（审计留痕） | 按 Phase2.6 §10 待确认项，如业务要求按绑定条目版本化再扩展 |
| `sourceKey` 长度 | 限 12 字符（`[A-Za-z][A-Za-z0-9_]{0,11}`），有效 `tableKey=sourceKey[__tableKey]` ≤40 | 如需更长别名，需同步评估物理表名与 `result_table_meta` 字段长度 |
| 解绑语义 | 解绑物理删除 `demand_source` 记录（避免唯一键与逻辑删除冲突） | 如需历史留痕，改为解绑归档表或软删除并调整唯一键 |
| 同源多结果表分表命名 | 非 `default` 绑定 `tableKey=sourceKey__原tableKey`；`default` 保留原 `tableKey` | 存量兼容策略；不合并同表（A 方案） |
| 沙箱凭据短期注入 `sandbox-credential-vault` | 依赖已解除，归 M4.2 | 按 `credentialId` 签发短期只读凭据注入沙箱 |
| 共享 RabbitMQ 本地验证 | 共享队列存在旧消费者时会抢占 `sdp.job.execute` 消息 | 本地用 `SDP_MQ_ENABLED=false`；发布环境建议独立 vhost/队列或升级全部消费者 |

---

## 8. 同步清单

- 蓝图数据：`platform/sdp-front/src/views/blueprint/blueprintData.ts`（文件头批次二落地说明、STAGES.M4.5 状态转 `done` 与 goal 追加、`param-variables`/`demand-multi-source`/`job-multi-source` 转 `done` 与进度/描述/要点更新、`source-config-layers` 与 `source-type-registry` 已落地表述、COMMITTED_BY_STAGE 注释）
- 规划文档：`交付方案/Phase2.6-迭代五数据源通用化与多源任务实施方案.md`（状态、迁移与落地进展、§7/§8/§9 标注）、`交付方案/Phase2.11-迭代承诺与重基线方案.md`（§6 迁移编号登记、§8 批次二复校记录）
- 实施方案：本文件 `交付方案/Phase2.15-迭代五M4.5批次二实施方案.md`
- 入口文档：`采集平台/README.md`（版本说明、目录结构、核心功能、迁移与配置说明、文档索引）、`发布文档.md`（发布版本/日期、发布概览、交付物清单、数据库迁移说明）
- Agent 技能：`platform/agent-service/src/skills.mjs`（executor 工作流补充多源绑定、变量与按绑定 schema/试运行/建任务说明）
