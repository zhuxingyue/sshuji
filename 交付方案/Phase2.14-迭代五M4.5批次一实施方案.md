# Phase2.14 迭代五 M4.5 批次一实施方案（凭证中心 + 数据源类型注册表 + 四层配置底座）

> 版本：M4.5 批次一（已落地） · 日期：2026-12-28
> 上游规划：《Phase2.6-迭代五数据源通用化与多源任务实施方案.md》§3（凭证中心）、§4（数据源通用化与类型注册表）、§5（四层运行时解析）、§6（迁移）、《Phase2.11-迭代承诺与重基线方案.md》§3（M4.5 6 项已承诺 P0）、《Phase2.10-迭代三遗留AI规划项整理与后续迭代归集.md》（L-04）。
> 范围界定：本批次交付 M4.5 6 项承诺中的前 3 项——`credential-vault`（独立凭证中心与引用保护）、`source-type-registry`（类型注册表与 `/source-types`、`/sources/{id}/schema`）、`source-config-layers`（数据源四层拆分、运行时合并与 `AuthInjector` 认证注入），并配套前端凭证中心页与数据源表单凭证选择/默认采集参数。批次二待办：`param-variables`（系统/业务变量与模板解析）、`demand-multi-source`（需求 1:N 绑定与参数覆盖）、`job-multi-source`（A 方案每源一任务与结果分表）。

---

## 1. 背景与目标

迭代五 M4.5 把数据源从「一类型一整套 JSON 配置（连接 + 账号 + 采集参数混存）」升级为四层可复用模型。批次一先落「凭证与分层底座」，解除后续参数变量、需求多源绑定、多源任务的阻塞，并修复现网缺口：

1. **独立凭证中心（`credential-vault`）**：账号、密码、Token、AK/SK、认证头从 `data_source.conn_config` 抽出，独立加密维护、掩码回显、可复用、可轮换、被引用禁止删除；修复 API 嵌套 `headers` 敏感键明文落库与数据服务无认证注入。
2. **类型注册表（`source-type-registry`）**：以 `SourceTypeRegistry` 统一声明 `DB/FILE/API/SERVICE/AI_SCRIPT` 的 `connectionSchema / credentialSchema / bindingSchema / bindingKeys / connectionKeys / variables / capabilities`，驱动后端校验、前端选择与 AI schema，新增类型不改业务主流程。
3. **四层拆分与合并（`source-config-layers`）**：`data_source` 新增 `default_config` 与 `config_version`，`credential_ref` 正式启用；运行时按「connection < credential 展开 < default_config < 绑定覆盖」合并为适配器可读的扁平配置；兼容双读旧 `conn_config` 内联凭据。

M4.5 6 项承诺当前状态（与蓝图数据一致）：

| 能力 key | 状态 | 进度 | 说明 |
| --- | --- | --- | --- |
| `source-type-registry` | done | 100% | **本批次落地**（注册表 + `/api/v1/source-types` + `/sources/{id}/schema`） |
| `credential-vault` | done | 100% | **本批次落地**（V33 `credential` 表 + `m2credential` + `AuthInjector`） |
| `source-config-layers` | done | 100% | **本批次落地**（`credentialRef` / `defaultConfig` / `configVersion` + 四层合并 + 表单） |
| `param-variables` | planned | 0% | 批次二：系统/业务变量与模板解析（`ParamTemplateResolver`） |
| `demand-multi-source` | planned | 0% | 批次二：`demand_source` 1:N 绑定与参数覆盖 |
| `job-multi-source` | planned | 0% | 批次二：任务 1:1 绑定源与结果按源分表 |

---

## 2. 交付物清单

### 2.1 数据库迁移 `biz/V33`

`V33__iteration5_credential_vault.sql`：

- 新增表 `credential`（数据源出站凭证中心）：
  - 主键 `credential_id`（`cred_*`）；`tenant_id`（默认 `default`，预留）；`credential_name`；`auth_type`（`NONE/DB_PASSWORD/BASIC/BEARER/API_KEY/AK_SK/SERVICE_TOKEN/CUSTOM_HEADERS/OAUTH2`）；
  - `secret_config MEDIUMTEXT`（JSON：非敏感字段明文 + 敏感字段 `ENC(...)` 复用 `CredentialCipher` AES-GCM）；
  - `description`、`owner_id`、`status`（默认 `启用`）、`expire_time`、`last_check_time`、`last_used_time`、`create_time`、`update_time`、`is_deleted`；
  - 索引 `idx_owner_status (owner_id, status)`、`idx_auth_type (auth_type)`。
- `data_source` 扩展：`ADD COLUMN default_config JSON`、`ADD COLUMN config_version INT NOT NULL DEFAULT 1`、`ADD KEY idx_credential_ref (credential_ref)`（`credential_ref` 字段沿用既有列，正式启用存 `credentialId`）。
- 新增权限点并授权：`credential:view`（凭证查看）与 `credential:manage`（凭证管理）；`r_admin` / `r_executor` 同时具备查看与管理，`r_scriptdev` / `r_auditor` / `r_governor` / `r_compliance` 仅查看。
- `SdpApplication` 的 `@MapperScan` 增加 `com.company.sdp.module.m2credential.mapper`。

### 2.2 凭证中心（`credential-vault`）

- **`AuthTypeSchema`**（`module/m2credential/application`）：声明 9 种 `authType` 的字段定义（`key/label/type/required/secret/placeholder/options`，`★` 为加密字段）、必填校验、敏感字段解密（仅内存）、`mergeAndEncrypt`（编辑回传 `******` 或留空保留旧密文，新值加密，`headers` 中值统一加密）、`maskConfig`（敏感字段统一 `******`，`headers` 保留键名）、`maskedAccount`（摘要账号）。
- **`CredentialService`**（`module/m2credential/application`）：分页/详情/创建/更新/轮换/删除/引用反查/摘要/绑定前校验/运行时展开：
  - `create` 审计 `credential/create`（只记凭证名与类型，不记明文）；`update`、`rotate` 仅凭证 owner 或 admin（`SecurityUtils.assertOwnerOrAdmin`），`rotate` 更新 `lastCheckTime` 并审计 `credential/rotate`；
  - `delete` 被 `data_source.credential_ref` 引用时返回冲突 `40901` 并列出引用方名称，未引用则软删除并审计；
  - `usages(id)` 返回引用方 `{sourceId, sourceName, sourceType, status, ownerId, ownerName}`；
  - `requireBindable(id, allowedAuthTypes)` 校验存在/启用/未过期/认证类型适用于数据源类型（不满足返回 `40001`）；
  - `expandForRuntime(id, allowedAuthTypes)` 运行时再次校验启用/过期/类型白名单并解密（失败抛异常，不打印凭据）；
  - `summary(id)` 供数据源列表/详情填充 `credentialSummary`（`credentialId/credentialName/authType/authTypeLabel/status/maskedAccount`）。
- **`CredentialController`**（`/api/v1/credentials`）：`GET`（分页，`keyword/authType/status`）、`GET /types`、`GET /{id}`、`GET /{id}/usages`、`POST`、`PUT /{id}`、`POST /{id}/rotate`、`DELETE /{id}`；查询 `credential:view`，变更 `credential:manage`。列表/详情仅返回摘要与掩码 `secretConfig`，不回显明文。
- **`AuthInjector`**（`integration/datasource`）统一认证注入：`DB_PASSWORD` 展开 `username/password`；`BASIC` 展开 `username/password` 与 `Authorization: Basic ...`；`BEARER` 展开 `Authorization: Bearer ...`；`SERVICE_TOKEN` 展开指定头（默认 `X-Service-Token`）；`CUSTOM_HEADERS` 合并请求头；`API_KEY` 按 `in=header/query` 注入 `headers` 或 `queryParams` + 常量 `__sdp_auth_query`；`AK_SK` / `OAUTH2` 保留语义字段（签名/刷新能力预留）。

### 2.3 类型注册表（`source-type-registry`）

- **`SourceTypeRegistry`**（`integration/datasource`）：内置 5 类类型定义（`DB / FILE / API / SERVICE / AI_SCRIPT`），每类声明 `connectionSchema`、`bindingSchema`、`credentialAuthTypes`（接口返回为 `credentialSchema.authTypes`）、`connectionKeys`、`bindingKeys`、`variables`、`capabilities`、`robotsApplicable`；提供 `require / supports / bindingKeys / credentialAuthTypes / validateBindingConfig / toView`。`validateBindingConfig` 只允许类型 `bindingKeys` 内的键，连接与凭证键一律拒绝（`40001`）。
- **`SourceTypeController`**（`/api/v1/source-types`）：`GET`（全类型视图）与 `GET /{type}`（单类型视图），权限 `source:view`。
- **`SourceController`** 新增 `GET /api/v1/sources/{id}/schema`（`source:view`）：返回类型契约 + `sourceId/sourceName/sourceType/credentialRef/credentialSummary/defaultConfig`（掩码）+ `configVersion`。
- **`SourceAppService`** 改造：
  - `validate`：先经 `adapterFactory.supports` + `typeRegistry.require`；`defaultConfig` 走 `validateBindingConfig`；绑定 `credentialRef` 经 `requireBindable`；FILE 用 `rootPath`（兼容旧 `path`）校验目录存在/可读；SERVICE 用合并后的 `baseUrl/endpoint/resultTable/incrementalColumn/resultTables` 校验。
  - `apply`：写 `credentialRef`；绑定凭证时剥离 `connConfig` 顶层敏感键（`password/secret/secretKey/token/apiKey`）与 `headers` 中敏感键（`SourceConfigCodec.isSensitiveHeader`），普通请求头保留；`connConfig`/`defaultConfig` 经 `SourceConfigCodec.encryptMerging` 合并密文保留；每次保存 `configVersion` 递增。
  - `mask`：改用 `SourceConfigCodec` 掩码 `connConfig` 与 `defaultConfig`，填充 `credentialSummary`（保留 `credentialRef`）。
  - `test` / `checkRobots`：改用 `SourceConfigResolver.resolve(entity)` 取运行时配置（旧内联凭据兼容）；`schema(id)` 新增。
  - `decryptConfig` 委托 `SourceConfigCodec`。
- **`AgentToolService`**：注入 `SourceConfigResolver`；`loadSourceSchema` 三处改用 `resolver.resolve(raw)`，返回新增 `credentialRef/credentialSummary/defaultConfig`（掩码），AI 工具只见脱敏摘要（承接 L-04）。

### 2.4 四层运行时解析与适配器注入（`source-config-layers`）

- **`SourceConfigCodec`**（`module/m2source/infrastructure`）：负责 `parse / write / decrypt / encryptMerging / mask`，敏感字段判定与掩码统一由此收口（替代 `SourceAppService` 内联 `SECRET_KEYS` 处理）。
- **`SourceConfigResolver`**（`module/m2source/application`）：运行时四层合并
  ```
  connection（conn_config 解密）
    < credential 展开（credential_ref -> CredentialService.expandForRuntime -> AuthInjector.expand）
    < default_config（数据源默认采集参数，解密）
    < 绑定参数覆盖（bindingConfig；仅白名单键生效，过滤 __ 内部键）
  ```
  `headers / queryParams / params` 等 Map 字段按键浅合并（覆盖优先），返回适配器可读扁平配置。
- **`SourceApi`** 新增 `resolveRuntimeConfig(sourceId, bindingConfig)`（`SourceApiImpl` 委托 `SourceConfigResolver`），`loadConnConfig` 同步走 resolver；为批次二绑定层参数覆盖预留唯一入口。
- **`ApiSourceAdapter`**：支持 `queryParams`（Map 或 JSON 字符串）与 `__sdp_auth_query` 注入（URL 编码拼接），`headers` 兼容 JSON 字符串。
- **`DataServiceSourceAdapter`**：`get(...)` 与 `readStatus(...)` 注入 `config.headers`（默认 `Accept: application/json`，叠加凭证/手写请求头），修复数据服务无认证注入。
- **`FileSourceAdapter`**：新增 `resolveTarget(config)`——`rootPath` 优先，相对 `path` 拼接根目录、绝对路径直用，兼容旧 `path` 直指目录。

### 2.5 前端（sdp-front）

- **`api/credential.ts`**（新建）：`credentialApi`（`types/page/detail/usages/create/update/rotate/remove`）与 `sourceTypeApi`（`list/detail/sourceSchema`）及类型 `CredentialView/CredentialPayload/AuthTypeDef/SourceTypeSchema/CredentialUsage`。
- **`views/credential/CredentialListView.vue`**（新建，`/credentials`）：筛选（认证类型/状态/关键字）、列表（凭证 ID/名称/认证类型/掩码账号/状态/引用数/过期时间/创建人/操作）；新建/编辑/轮换共用弹窗，按 `AuthTypeDef.fields` 动态渲染（`headers` 键值对编辑、`select` 下拉、`password` 密码框）；编辑回显 `******`，留空或回传 `******` 保留旧密文；引用弹窗可跳转数据源详情；删除与操作受 `canOperateOwner` 控制；过期时间使用 `YYYY-MM-DD HH:mm:ss` 与后端日期格式一致。
- **`router/index.ts`**：新增 `/credentials` 路由（`perm: credential:view`、`menu: true`、`group: 业务主线`、`icon: Key`）。
- **`views/source/SourceListView.vue`**：表单新增「凭证」下拉（按类型 `credentialSchema.authTypes` 过滤可用凭证、提示四层合并与前往凭证中心）与「默认采集参数」JSON 文本框（提示可覆盖键 `bindingKeys`），保存载荷增加 `credentialRef/defaultConfig`。
- **`views/source/SourceDetailView.vue`**：基础信息新增「凭证」（`credentialSummary` 或内联提示）与「配置版本 vN」；新增「默认采集参数」卡片。

---

## 3. 接口与权限速查

| 接口 / 能力 | 鉴权 | 说明 |
| --- | --- | --- |
| `GET /api/v1/credentials/types` | `credential:view` | 9 种认证类型及字段定义（含 `secret` 标记） |
| `GET /api/v1/credentials?page&pageSize&keyword&authType&status` | `credential:view` | 分页列表，仅摘要与掩码 `secretConfig`、`maskedAccount`、`referencedCount` |
| `GET /api/v1/credentials/{id}` / `GET /{id}/usages` | `credential:view` | 凭证详情；引用方数据源列表 |
| `POST /api/v1/credentials`、`PUT/{id}`、`POST/{id}/rotate`、`DELETE/{id}` | `credential:manage` | 创建/更新/轮换/删除；编辑回传 `******` 保留旧密文；被引用删除返回 `40901`；均审计不记明文 |
| `GET /api/v1/source-types`、`GET /api/v1/source-types/{type}` | `source:view` | 全类型/单类型契约（`connectionSchema/credentialSchema/bindingSchema/bindingKeys/variables/capabilities`）；未知类型 `40001` |
| `GET /api/v1/sources/{id}/schema` | `source:view` | 类型契约 + 当前默认采集参数/凭证摘要/配置版本 |
| `GET/POST/PUT/DELETE /api/v1/sources...`、`POST /{id}/test`、`POST /{id}/robots-check` | `source:view` / `source:manage` | 校验接入类型注册表与绑定白名单；`POST/PUT` 载荷新增 `credentialRef/defaultConfig`，响应新增 `credentialSummary/configVersion` |

错误约定沿用全局处理：参数/校验错误 HTTP 200 + `body.code=40001`；引用冲突 `40901`；无权限 HTTP 403。

---

## 4. 配置与环境变量

- 本批次**不新增环境变量与部署配置**，沿用既有 `SDP_CRYPTO_KEY`（`CredentialCipher` AES-GCM 加密密钥）加密凭证与连接配置敏感字段。`SDP_CRYPTO_KEY` 变更后历史凭证/密文无法解密，上线后不可随意变更。
- 首次启动自动执行 `biz/V33` 迁移（`SchemaMigrator`），无需手工建表。

---

## 5. 迁移编号登记

按《Phase2.11》§6「先登记后创建」规则：`biz/V33` 已被本批次实际占用（`V33__iteration5_credential_vault.sql`，原表 `V33` 为 M6 数据服务占位），M6~M13/M5.5 占位统一再顺延为 `V34~V42`；Phase2.11 §6 登记表与 §8 复校记录已同步更新。M4.2（`sandbox-credential-vault`）与 M4.5 批次二（`param-variables`/`demand-multi-source`/`job-multi-source`）迁移在 `V33` 后顺延分配并回填登记表。

---

## 6. 验证与验收结果

| 验证项 | 方法 | 结果 |
| --- | --- | --- |
| 后端测试/构建 | `mvn -B package`（含 16 项既有单测） | 通过；`target/sdp-back-1.0.0.jar` 重新打包并重启成功（`Started SdpApplication`） |
| 前端类型检查/构建 | `npm run typecheck` / `npm run build` | 通过（仅 chunk 体积提示） |
| 端到端接口验证 | `.tmp/e2e-m45.py`（本地 `sdp-back` + 内置模拟 HTTP 服务 `127.0.0.1:18999` 观测实际注入请求，admin/analyst 角色） | **49/49 通过** |
| 蓝图数据校验 | esbuild bundle + node 校验 + `vue-tsc --noEmit` | 见 Phase2.11 §8 批次一复校记录 |

端到端覆盖摘要（49 项）：

- **凭证中心**：`/credentials/types` 9 种且 `DB_PASSWORD.password` 标记敏感；未知认证类型 `40001`；创建后明文不回显（敏感字段 `******`、`maskedAccount` 正确）；列表/详情摘要；编辑回传 `******` 保存后旧密文保留；轮换后新密文生效；`usages` 返回引用方；被引用删除返回 `40901`；停用/过期凭证不可绑定（`40001`）；`analyst` 无 `credential:manage` 返回 HTTP 403。
- **类型注册表**：`/source-types` 返回 5 类及契约字段；`/sources/{id}/schema` 返回类型契约 + `credentialRef/credentialSummary/defaultConfig/configVersion`。
- **四层配置与注入**：绑定凭证创建数据源时剥离内联 `password` 与 `Authorization` 头、保留普通请求头、返回 `credentialSummary` 且 `configVersion=1`；API 探活观测到 `API_KEY(query)` 注入（轮换后新值生效）与 `defaultConfig` 合并（`path`/`X-Default` 生效、被剥离的 `Authorization` 不再出现）；非法采集参数键 `40001`；认证类型不匹配 `40001`；更新数据源 `configVersion=2`；`BEARER` / `CUSTOM_HEADERS` 请求头注入正确；旧内联凭据（含嵌套 `Authorization`、明文 `password` 落库为 `ENC(...)`）列表掩码且探活解密可用，回传 `******` 保存后仍保留旧密文。

---

## 7. 已知限制与后续安排

| 项 | 当前状态 | 后续安排 |
| --- | --- | --- |
| `param-variables`／`demand-multi-source`／`job-multi-source` | 规划中（M4.5 批次二） | 新增 `demand_source` 与 `collect_job.demand_source_id`；绑定参数按 `bindingKeys` 白名单覆盖并经 `SourceApi.resolveRuntimeConfig` 解析；系统/业务变量模板解析；A 方案每源一任务与按源分表 |
| 带参试运行 `test(id, bindingParams)` | `SourceApi.resolveRuntimeConfig(sourceId, bindingConfig)` 已就绪，`POST /sources/{id}/test` 目前仅按数据源默认配置探测 | 批次二绑定层落地时扩展试运行入口区分连接探测与带参试运行 |
| `SourceMapper` 直读收口 | `SourceApi.resolveRuntimeConfig` 与 `AgentToolService` 已统一走 `SourceConfigResolver`；`SourceApiImpl` 旧方法与 `SourceAppService` 仍直接使用 `SourceMapper` | 批次二绑定层改造时随 `SourceApi` 收口一并处理 |
| File `rootPath` 路径穿越防护 | 已支持 `rootPath` + 相对 `path` 拼接与旧配置兼容 | 防路径穿越（拒绝 `..` 与越界绝对路径）随批次二绑定参数覆盖一起纳入白名单校验 |
| `AK_SK` / `OAUTH2` 认证 | 凭证可存储/掩码/轮换/建模，`AuthInjector` 已展开语义字段 | 签名注入（AK/SK）与令牌自动刷新（OAuth2）归 M6/M9 连接器与凭据出站能力 |
| `sandbox-credential-vault` | 依赖 `credential-vault` 已解除阻塞，尚未开始 | 归 M4.2：按 `credentialId` 签发短期只读凭据注入沙箱，任务结束回收 |
| 外部连接器（SaaS/消息/对象存储/第三方 MCP 数据源） | 注册表已支持按类型扩展 | 按 M4.2/M9 规划扩展，AI 只读连接器沿用同一能力声明 |
| 旧数据归一 | 兼容双读旧 `conn_config` 整包，编辑保存后归一 | 旧数据不强制迁移；后续可按需提供离线归一脚本 |

---

## 8. 同步清单

- 蓝图数据：`platform/sdp-front/src/views/blueprint/blueprintData.ts`（文件头 M4.5 批次一校准说明、STAGES.M4.5 状态 `doing` 与 goal 追加、`source-type-registry` / `credential-vault` / `source-config-layers` 状态 `done` 与进度/描述更新、COMMITTED_BY_STAGE 注释）
- 规划文档：`交付方案/Phase2.6-迭代五数据源通用化与多源任务实施方案.md`（状态与批次一落地注记）、`交付方案/Phase2.11-迭代承诺与重基线方案.md`（§6 迁移编号登记 `biz/V33` 与 `V34~V42` 顺延、§8 批次一复校记录）
- 入口文档：`采集平台/README.md`（版本说明、目录结构、核心功能、迁移与配置说明、文档索引）、`发布文档.md`（发布版本、发布概览、交付物清单、数据库迁移说明）
