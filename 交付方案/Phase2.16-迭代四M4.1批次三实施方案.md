# Phase2.16 迭代四 M4.1 批次三实施方案（沙箱凭据短期注入 + 主链路冒烟门禁 + 热点拆分 + M4 收口）

> 版本：M4.1 批次三（已落地，M4 阶段收口） · 日期：2026-12-29
> 上游规划：《Phase2.12-迭代四M4.1批次一实施方案.md》《Phase2.13-迭代四M4.1批次二实施方案.md》（M4.1 前两批次）、《Phase2.11-迭代承诺与重基线方案.md》§1.4（阶段收口规则）、§3.1（M4.1 承诺 11 项 / M4.2 候选 14 项）、§6（迁移编号登记）、§7.1（迭代指标）、§7.2（门禁与工程纪律）、《Phase2.14-迭代五M4.5批次一实施方案.md》（`credential-vault` 依赖解除）、《Phase3-测试验收方案.md》TC-AU-01~09。
> 范围界定：本批次交付 M4.1 最后一项 P0 承诺 `sandbox-credential-vault`（沙箱凭据托管与短期注入），并落地 Phase2.11 §7.2 的两项工程纪律——主链路接口冒烟门禁（持久化脚本）与 M4.1 一次的热点文件拆分；随后按 §1.4 完成 M4 阶段收口与候选池遗留登记。**本批次不新增数据库迁移、不新增权限点、不改变既有红线**。

---

## 1. 背景与目标

M4.1 批次一/二已落地双运行时沙箱、脚本工作台、静态检查与试运行、AI_SCRIPT 审批后受控执行、结果包受控入库（IngestService）、分类型评测门禁与 AI 改稿 diff 采纳；M4.5 批次一落地凭证中心 `credential-vault` 后，`sandbox-credential-vault` 的前置依赖解除。本批次目标：

1. **沙箱凭据托管与短期注入（`sandbox-credential-vault`）**：平台按 `credentialId` 内存解密、仅下发 authType 声明字段并签发任务级租约（短 TTL）；沙箱只把秘密写入工作目录只读文件 `credentials.json`（`0400`），环境变量仅放元数据；任务结束/失败/超时/取消/中断或租约到期即时零覆盖删除并标记 `revokedAt`；stdout/stderr/error/warnings/结果行/预览行/产物 JSONL 全量脱敏（含 JSON 转义、base64、URL 编码派生值）。脚本、模型、日志、结果表与沙箱台账均不出现明文。
2. **主链路冒烟门禁持久化**：`platform/scripts/smoke-main-link.py`（仅标准库），覆盖需求 → 数据源 → 映射 → 任务 → 执行 → 结果 + 越权用例 + AU-05（调试不入库）+ AU-08（exec_type 记录），每迭代必跑、失败即阻断。
3. **热点文件拆分（M4.1 一次）**：`BlueprintView.vue` 能力详情抽屉拆为独立组件 `BlueprintCapabilityDrawer.vue`。
4. **M4 收口**：M4.1 承诺 11 项 P0 全部落地（承诺交付率 11/11、溢出 0），按 Phase2.11 §1.4 将 M4 阶段置 `done`，未完成项回登记 M4.2 候选池并写明原因。

M4.1 承诺 11 项状态（与蓝图数据一致，全部 `done`）：

| 能力 key | 状态 | 进度 | 落地批次 |
| --- | --- | --- | --- |
| `sandbox-runtime` | done | 100% | 批次一（Phase2.12）；容器级隔离归 M4.2 `sandbox-cluster` |
| `sandbox-network` | done | 100% | 批次一；NetworkPolicy/iptables 兜底与 Robots 归 M4.2 |
| `sandbox-dependency-policy` | done | 100% | 批次一；镜像依赖版本锁定与制品缓存归 M4.2 |
| `sandbox-credential-vault` | done | 100% | **本批次落地（Phase2.16）** |
| `sandbox-task-protocol` | done | 100% | 批次一 + 批次二结果包契约；对象存储临时区归 M4.2/M6 |
| `ai-script-sandbox` | done | 100% | 批次一 |
| `ai-result-ingest` | done | 100% | 批次二（Phase2.13） |
| `script-editor` | done | 100% | 批次一 + 批次二 AI 改稿 diff |
| `script-test-harness` | done | 100% | 批次一 + 批次二评测门禁；输出字段与映射一致性自动校验归 M4.2 |
| `ai-script-studio` | done | 100% | 批次一 + 批次二；模板片段复用归 M4.2 |
| `ai-eval-scale` | done | 100% | 批次二（Phase2.13） |

---

## 2. 交付物清单

### 2.1 平台侧凭据保险箱（`sandbox-credential-vault`）

- **`SandboxCredentialVault`**（`module/m2credential/application`，新增）：
  - 可注入认证类型白名单 `SCRIPT_ALLOWED_AUTH_TYPES = [DB_PASSWORD, BASIC, BEARER, API_KEY, AK_SK, SERVICE_TOKEN, CUSTOM_HEADERS]`（`NONE` 无字段、`OAUTH2` 为预留，均不参与运行时注入）。
  - `Lease` 记录（`leaseId/credentialId/authType/fields/secretKeys/scope/bizId/issuedAt/expiresAt`）：`payload()` 生成下发沙箱的 `credential` 载荷；`toString()` 对 `fields` 掩码，杜绝日志误打印。
  - `issue(credentialId, scope, bizId, ttlMs)`：`credentialService.expandForRuntime(id, 白名单)` 内存解密 → 仅按 `AuthTypeSchema.fields(authType)` 保留声明字段 → 字段为空直接 `400` → TTL 夹紧（`sdp.sandbox.credential.min-ttl-ms` 默认 5000 / `max-ttl-ms` 默认 300000）→ 生成 `clease_<uuid32>` 租约存入内存 `ConcurrentHashMap` → `markUsed` + 审计 `sandbox_issue`（仅记 `leaseId/scope/bizId/authType/ttlMs`）。
  - `revoke(leaseId, reason)`（幂等，审计 `sandbox_revoke`）、`purgeExpired()`（签发时顺带清理）、`validateBindable(credentialId)`（`require` + `assertBindable`：存在/启用/未过期/authType 在白名单）、`trySummary`、`bindableSummaries(limit)`、`meta()`、`isAllowedAuthType`。
  - 红线：租约仅存活于内存、不落库；明文不出现在接口响应、日志、审计 detail 与沙箱任务台账。
- **`ScriptService`**（`module/m4script/application`）：
  - 绑定载体 `params.credential_ref`（**仅保存凭证ID，不含明文，不新增迁移**），常量 `CREDENTIAL_TTL_MARGIN_MS = 30000`。
  - `applyCredentialRef(raw, explicitRef, existingParams)`：显式空串=解除、显式非空=绑定并 `validateBindable`；显式 `null` 且 `params` 未携带该键时**继承脚本原绑定**；随后统一校验 `params` 内的 `credential_ref`（本批次修复的缺陷，见 §6）。
  - `resolveDryRunCredentialRef`：显式 `credentialRef` 优先（空串=本次不注入 / 非空=临时指定）→ 运行参数 → 脚本自身绑定。
  - 试运行：`issue(ref, "SCRIPT_TEST", runId, timeoutMs + 30s)` → `SandboxClient` 请求体携带 `credential` → `finally revoke(leaseId, "dry_run_end")`；详情返回 `credentialRef` 与 `credentialSummary`（不含明文）；`bindableCredentials(limit)`；`/scripts/runtime` 返回 `credentialVault` 能力元信息。
  - 绑定变更计入 `materialChange`（升版本 + 清检查快照 + 已生效退回草稿）。
- **`AiScriptSourceAdapter`**：`resolveCredentialRef(script)` 读取 `params.credential_ref` → `issue(ref, "SCRIPT_EXEC", batchNo | scriptId, timeoutMs + 30s)` → 执行 → `finally revoke(leaseId, "script_exec_end")`。
- **`SandboxClient` / `SandboxExecutionService`**：任务请求体 `credential` 载荷仅经 HTTP 传输，不写日志。
- **`ScriptDtos`**：`ScriptRequest.credentialRef`（`null`=保持 / 空串=解除 / 非空=绑定）、`DryRunRequest.credentialRef`（`null`=按脚本绑定 / 空串=不注入 / 非空=临时指定）。
- **`ScriptController`**：新增 `GET /api/v1/scripts/credentials?limit=`（可绑定凭证摘要，仅摘要不含明文）。

### 2.2 沙箱侧短期注入与全量脱敏（sandbox-service）

- **`src/credential.mjs`**（新增）：`CREDENTIAL_MASK = '******'`、`CREDENTIAL_FILE_NAME = 'credentials.json'`；`validateCredentialInput(input, cfg)`（过期 `CREDENTIAL_EXPIRED`、超 TTL `CREDENTIAL_TTL_EXCEEDED`、`secretKeys` 未在 `fields` 声明 `CREDENTIAL_REJECTED`，以及字段数/单值字节/嵌套深度上限）；`credentialMeta()`（仅 `leaseId/credentialId/authType/scope/secretKeys/expiresAt/revokedAt`）；`collectSecretValues()` 与 `buildRedactor()`（明文 + JSON 转义 + base64 + URL 编码派生值，BASIC 额外含 `base64(user:pass)`）；`writeCredentialFile(workDir, credential)`（`0400` 只读）；`shredCredentialFile(file)`（零覆盖删除）。
- **`src/runner.mjs`**：凭据仅内存保留、绝不写入任务记录；`buildEnv` 只注入元数据环境变量 `SDP_CREDENTIAL_FILE / SDP_CREDENTIAL_REF / SDP_CREDENTIAL_LEASE_ID / SDP_CREDENTIAL_AUTH_TYPE / SDP_CREDENTIAL_SECRET_KEYS / SDP_CREDENTIAL_EXPIRES_AT`（**不含任何秘密取值**）；排队期间过期则不执行、运行中到期由定时器立即终止（`CREDENTIAL_EXPIRED`）；结束/失败/超时/取消/中断统一标记 `revokedAt` 并零覆盖删除；任务记录只保留 `credentialMeta`。
- **`src/server.mjs`**：`/health` 暴露 `credentialVault {enabled, maxTtlMs, maxFields, injection: 'readonly-file', mask}`；提交任务返回 `credentialInjected`；`GET /api/v1/sandbox/tasks/{taskId}` 返回凭据元数据台账。
- **`src/config.mjs` / `.env.example`**：新增 `SANDBOX_MAX_CREDENTIAL_TTL_MS=300000`、`SANDBOX_MAX_CREDENTIAL_FIELDS=32`、`SANDBOX_MAX_CREDENTIAL_VALUE_BYTES=8192`。
- **`test/sandbox.test.mjs` / `README.md`**：新增凭据校验、注入、脱敏、到期终止与回收用例（合计 21 项全通过），README 补齐协议、环境变量、错误码与红线说明。

### 2.3 脚本工作台与 Agent 衔接

- **`sdp-front/src/api/script.ts`**：新增 `BindableCredential` 类型、脚本 `credentialRef`/`credentialSummary`、`runtime.credentialVault`、`bindableCredentials(limit)` 与试运行 payload 的 `credentialRef`。
- **`sdp-front/src/views/script/ScriptWorkbenchView.vue`**：绑定凭证选择器（可绑定列表 + 已绑定摘要兜底显示）、试运行凭据三选（按脚本绑定 / 本次不注入 / 临时指定）、`SDP_CREDENTIAL_FILE` 只读读取与自动脱敏提示、绑定变更计入「未保存变更」判定。
- **`agent-service`**：`src/agents/scriptGen.mjs` 与 `src/agents/scriptRewrite.mjs` 提示词补充「凭据禁止硬编码，仅经 `SDP_CREDENTIAL_FILE` 只读读取 `fields`，禁止打印/外传/写入结果行，用户要求硬编码时必须拒绝并保持原样」；Python 骨架模板按 `SDP_CREDENTIAL_FILE` 读取 `fields`。

### 2.4 主链路冒烟门禁（Phase2.11 §7.2）

- **`platform/scripts/smoke-main-link.py`**（新增，334 行，仅依赖 Python 标准库，退出码 0/1）：自带 mock HTTP 数据服务（默认 `127.0.0.1:18999`），9 段流程——登录 → 越权 3 项（低权限访问脚本工作台/凭证中心/变更凭证均 403）→ 需求创建与审核 → API 数据源与探活 → 需求绑定数据源与技术映射 → 按绑定建任务与详情 → 触发执行与日志（含来源标识与 `exec_type` 记录，AU-08）→ 结果落库与需求详情结果表 → **调试不入库红线（AU-05：建脚本 → 静态检查 → 沙箱试运行 → 试运行记录 ≥1 → 结果表行数不变）** → 尽力清理。
- 环境变量：`SDP_SMOKE_BASE / SDP_SMOKE_ADMIN / SDP_SMOKE_ADMIN_PWD / SDP_SMOKE_ANALYST / SDP_SMOKE_ANALYST_PWD / SDP_SMOKE_MOCK_PORT / SDP_SMOKE_KEEP`。

### 2.5 热点文件拆分（Phase2.11 §7.2，M4.1 一次）

- 新增 `sdp-front/src/views/blueprint/BlueprintCapabilityDrawer.vue`（386 行）：props `visible / capabilityKey / animated`，emits `update:visible / select`，内部保留承诺徽标、触发条件、依赖列表、验收判据与「前往」跳转。
- `BlueprintView.vue` 由 1432 行降至 **1172 行**（模板 −90 / 脚本 −18 / 样式 −151，含抽屉样式块与 `.trigger-box`），仅保留筛选、路线图、能力地图、概览统计、依赖高亮与演进播放。
- 浏览器实测 7 步（登录 → /blueprint → 卡片弹抽屉 → 样式逐项确认 → 依赖切换 → 关闭 → 能力地图视图）全部通过且无控制台 error；顺带修复既有瑕疵：抽屉关闭图标被 `.el-icon` + padding + border-box 挤压为细竖线（`.close` 增加 `box-sizing: content-box`）。

---

## 3. 接口与权限速查

| 接口 / 能力 | 鉴权 | 说明 |
| --- | --- | --- |
| `GET /api/v1/scripts/credentials?limit=` | `script:view` | 可绑定凭证摘要（启用、未过期、authType 在沙箱白名单内），**不含明文** |
| `POST /api/v1/scripts` / `PUT /api/v1/scripts/{id}`（`credentialRef`） | `script:manage` | `null`=保持 / 空串=解除 / 非空=绑定（写 `params.credential_ref`，保存前 `validateBindable`）；绑定变更计入 `materialChange` |
| `POST /api/v1/scripts/{id}/dry-run`（`credentialRef`） | `script:manage` | `null`=按脚本绑定 / 空串=本次不注入 / 非空=临时指定；签发 `SCRIPT_TEST` 租约，结束即回收 |
| `GET /api/v1/scripts/{id}` | `script:view` | 返回 `credentialRef` 与 `credentialSummary`（不含明文） |
| `GET /api/v1/scripts/runtime` | `script:view` | 返回 `credentialVault` 能力元信息（注入方式 / 掩码 / TTL 上下限 / 可注入认证类型） |
| `POST http://127.0.0.1:3090/api/v1/sandbox/tasks`（`X-Sandbox-Token`） | 服务令牌 | 可选 `credential` 租约载荷；过期 / 超 TTL / `secretKeys` 未声明均 `400` |
| `GET http://127.0.0.1:3090/api/v1/sandbox/tasks/{taskId}` | 服务令牌 | 凭据元数据台账（`leaseId/credentialId/authType/scope/secretKeys/expiresAt/revokedAt`），**永不返回字段取值** |
| 错误约定 | — | 参数/校验错误 HTTP 200 + `body.code=40001`；凭证不存在 `40401`；冲突 `40901`；无权限 HTTP 403；沙箱侧 `CREDENTIAL_EXPIRED` / `CREDENTIAL_TTL_EXCEEDED` / `CREDENTIAL_REJECTED` |

---

## 4. 配置与环境变量

- 平台：`sdp.sandbox.credential.max-ttl-ms`（默认 300000）、`sdp.sandbox.credential.min-ttl-ms`（默认 5000）；租约 TTL = 任务超时 + 30s 余量并夹紧到上述区间。
- 沙箱：`SANDBOX_MAX_CREDENTIAL_TTL_MS=300000`、`SANDBOX_MAX_CREDENTIAL_FIELDS=32`、`SANDBOX_MAX_CREDENTIAL_VALUE_BYTES=8192`。
- 脚本侧环境变量：仅 `SDP_CREDENTIAL_FILE`（只读 `credentials.json`，含 `fields/secretKeys/authType/expiresAt`）与 `SDP_CREDENTIAL_REF / LEASE_ID / AUTH_TYPE / SECRET_KEYS / EXPIRES_AT` 元数据。
- 本批次不新增权限点（复用 `script:view` / `script:manage`），不新增数据库迁移。

---

## 5. 迁移编号登记

按《Phase2.11》§6「先登记后创建」规则：**本批次不新增迁移**——凭据绑定复用 `custom_script.params` 内的 `credential_ref` 键（仅存凭证ID），租约仅内存存活不入库。Phase2.11 §6 中「M4.2 / 后续迁移 | 未分配 | 沙箱凭据托管（依赖已解除）」一行已同步更新为「已随 Phase2.16 落地且未新增迁移」。

---

## 6. 验证与验收结果

| 验证项 | 方法 | 结果 |
| --- | --- | --- |
| 后端构建 | `mvn -B -q -DskipTests package`（JDK21） | EXIT=0；`target/sdp-back-1.0.0.jar`（62294552 字节）重启后 `/actuator/health` = 200 |
| 沙箱单测 | `cd platform/sandbox-service && npm test` | **21/21 通过**（含凭据校验、只读注入、全量脱敏、租约到期终止、回收） |
| 前端类型检查 | `npm run typecheck`（`vue-tsc --noEmit`） | EXIT=0 |
| 蓝图数据校验 | `node platform/.tmp/validate-blueprint.mjs` | `TOTAL 157 / dups 0 / badStage 0 / badMod 0 / dangling 0 / selfDep 0`；状态 `done 63 / doing 11 / planned 83`；阶段 `done 6 / planned 11`（M4 转 done）；承诺 `commit 21 / candidate 34 / frozen 32`；`plannedNoCm 0 / badCm 0 / frozenNoTrigger 0` |
| 凭据保险箱端到端 | `platform/.tmp/e2e-m41-vault.py` | **52/52 通过** |
| M4.1 全量回归 | `platform/.tmp/e2e-m41.py` | **76/76 通过**（无回归） |
| 主链路冒烟门禁 | `python3 platform/scripts/smoke-main-link.py` | **23/23 通过**（含越权 3 项、AU-05、AU-08） |
| Agent 门禁 | `npm run check` + `npm run test:gate` | `check` EXIT=0；门禁 **114/114 通过（100%，阈值 95%）**，脚本语法 100% / 映射准确率 100% / 每类样本 20 |
| 浏览器实测 | 蓝图抽屉（拆分后） | 7 步全过，无控制台 error |

凭据保险箱端到端覆盖摘要（52 项）：运行时能力与白名单暴露、analyst 越权读取可绑定凭证被拒、凭证创建与回显无明文、可绑定列表（`NONE` 类型排除）、保存时绑定与版本推进、绑定不存在凭证被拒（`40001`/`40401`）、绑定不支持注入的认证类型被拒、试运行注入与非敏感字段保留、秘密字段与 base64 派生值脱敏、注入长度特征匹配、试运行响应/试运行记录/沙箱台账（含日志）全无明文、台账仅保留元数据且已标记回收、任务结束后 `activeLeases=0`、运行参数覆盖时仍注入脚本绑定凭证、显式 `credentialRef=''` 本次不注入、未绑定脚本不注入任何凭据、凭证停用后试运行与保存均被拒（`40001`）且拒跑不落记录、轮换后新值生效且仍脱敏、审批后 AI_SCRIPT 任务执行成功、落库结果秘密值已脱敏且凭据确已注入、全部任务结束后无残留租约。

本批次修复的缺陷：

1. **绑定被静默丢弃（真实缺陷）**：脚本更新时若未显式传 `credentialRef` 且 `params` 不含 `credential_ref`，原实现会丢掉原绑定 → `applyCredentialRef` 增加 `existingParams` 继承分支；重编译重启后「凭证停用期间保存脚本被拒」「轮换后新值生效且仍脱敏」「落库结果脱敏/注入」全部通过。
2. e2e 断言口径修正：绑定不存在凭证实际返回 `40401`（原断言只接受 `40001`）；沙箱台账路径应为 `/api/v1/sandbox/tasks/{taskId}`；台账断言由「不含字段名」改为「元数据键白名单 + 无明文」（`secretKeys` 为字段名元数据，设计如此）。
3. 蓝图抽屉关闭图标被挤压（既有瑕疵，见 §2.5）。

> 说明：端到端脚本目前位于 `platform/.tmp/`（已被 `.gitignore` 忽略，不入库）；门禁脚本已持久化到 `platform/scripts/smoke-main-link.py`。后续建议把 `e2e-m41*.py` 一并迁入 `platform/scripts/` 作为回归套件。

---

## 7. M4 收口结论与候选池登记

### 7.1 迭代指标（Phase2.11 §7.1）

| 指标 | 本迭代取值 |
| --- | --- |
| 承诺交付率 | **11/11 = 100%**（目标 ≥85%） |
| 溢出项数 | **0** |
| 溢出率 | **0%**（未触发裁剪评审） |
| 遗留消化率 | M4.1 消化 Phase2.10 遗留 L-03（`ai-eval-scale`）与 L-13（脚本草稿并入工作台快捷技能）；M4.5 批次一消化 L-04 |

### 7.2 阶段收口（Phase2.11 §1.4）

M4.1 承诺 11 项 P0 全部落地 + 候选池遗留已登记 → `STAGES.M4.status` 由 `doing` 置 `done`；`sandbox-service`（独立服务已落地、多副本/环境隔离未做）保持 `doing 65` 并按 M2 先例加入 `CLOSURE_RESIDUAL_KEYS` 显式降级为 `candidate`，不再阻塞阶段收口。

### 7.3 Phase3 迭代四验收项对照（TC-AU-01~09）

| 用例 | 验收项 | 状态 | 证据 / 去向 |
| --- | --- | --- | --- |
| TC-AU-01 | AU-01 Python 全链路 | 已验证 | `e2e-m41.py` 76/76：脚本 A 编写 → 静态检查 → 沙箱试运行 → 提交审批 → 审批通过 → AI_SCRIPT 任务执行 → 结果落库 3 行 |
| TC-AU-02 | AU-01 JavaScript 全链路 | 部分验证 | 脚本 D（Node）静态检查 PASS + 沙箱试运行成功；审批后任务执行链路由 Python 脚本 A 覆盖同一实现 |
| TC-AU-03 | AU-02 双运行时隔离（独立容器/非 root/限额） | **未完成** | 当前为进程级隔离 + 运行期防护；容器级隔离（seccomp/只读根文件系统/cgroup）归 M4.2 `sandbox-cluster` |
| TC-AU-04 | AU-02 白名单拦截 | 已验证 | 静态 `NET-002` / `DEP-001` / `PY-DANGER-001` + 运行期 socket/net/dns/子进程拦截（沙箱单测 21/21） |
| TC-AU-05 | AU-03 调试不入库 | 已验证 | 主链路冒烟门禁：试运行仅落试运行记录、结果表行数不变 |
| TC-AU-06 | AU-04 双视图同步 | **未完成** | 归 M4.2 `dual-view`（Phase2.11 §9 建议留 M4.2） |
| TC-AU-07 | AU-04 审批门禁 | 已验证 | 未生效/停用脚本不可执行、重复审批拦截、提交审批门禁（`e2e-m41.py`） |
| TC-AU-08 | AU-04 exec_type 记录 | 已验证 | 冒烟门禁校验执行日志 `exec_type`；结果包入库 `exec_type=ai_generated`；AI_SCRIPT 任务 `resolveExecType → ai_generated` |
| TC-AU-09 | AU-05 轻量需求 | **未实现** | 后端无实现（`轻量需求` 无命中）；登记为 M4.2 候选池遗留，M4.2 启动前 Grooming 立项 |

> 结论：Phase3「迭代四 FR-12 专项全通过（AU-01~09）」中 **AU-02 容器级隔离、AU-04 双视图、AU-05 轻量需求** 三项未在 M4.1 完成，已按 Phase2.11 §7.1「溢出项回登记候选池并写原因」登记，不阻塞 M4.1 承诺准出与 M4 阶段收口，但**在 M4.2 收口前必须完成或重新裁剪**。

### 7.4 登记到 M4.2 候选池的余项

| 余项 | 承载能力 | 原因 |
| --- | --- | --- |
| 容器级隔离（seccomp / 只读根文件系统 / cgroup 限额） | `sandbox-cluster` | 需容器化与集群部署底座 |
| NetworkPolicy / iptables 兜底、浏览器 Robots 校验 | `sandbox-cluster` / `sandbox-browser` | 依赖集群网络策略与浏览器能力 |
| 沙箱多副本 + Worker 池水平扩展、演练/生产环境隔离 | `sandbox-service`（候选池遗留）/ `sandbox-cluster` / `sandbox-scheduler` | 分布式队列与租约恢复未启动 |
| 镜像预置依赖版本锁定与制品缓存、违规告警联动 | `sandbox-dependency-policy` 余项 | 需制品仓库与告警通道 |
| 对象存储临时产物区 | `sandbox-task-protocol` 余项（M4.2/M6） | 依赖 M6 对象存储接入 |
| 输出字段与需求技术映射一致性自动校验 | `script-test-harness` 余项 | 需与映射引擎联动设计 |
| 脚本模板片段复用 | `ai-script-studio` 余项 | 非 P0 阻塞项 |
| 双视图配置器双向同步（AU-06） | `dual-view` | Phase2.11 §9 建议留 M4.2 |
| 轻量需求自动生成（AU-09） | 未立项 | 需先明确轻量需求与授权依据继承口径 |
| 热点文件剩余拆分（`AgentToolService` 4252 行、`DemandDetailView` 1719 行） | 工程任务 | Phase2.11 §7.2 排入 M4.2 一次 |

---

## 8. 已知限制与后续安排

| 项 | 当前状态 | 后续安排 |
| --- | --- | --- |
| 凭据租约存储 | 平台进程内存 `ConcurrentHashMap`（单实例有效） | 多实例部署时改 Redis 共享租约 + 分布式回收，随 M4.2 `sandbox-cluster` |
| 租约 TTL | 任务超时 + 30s 余量，夹紧 5s~300s；到期即终止执行 | 超长任务需续租机制（心跳续期）或拆分任务 |
| 可注入认证类型 | 7 类（`NONE` 无字段、`OAUTH2` 预留不注入） | OAUTH2 需令牌刷新与作用域裁剪后再放开 |
| 脚本主动外泄 | 平台对输出做全量脱敏（事后），脚本仍可尝试外传 | 后续叠加运行期出网审计与异常外传告警 |
| 凭据绑定载体 | `params.credential_ref`（JSON 列内键，不新增迁移） | 若需按凭证维度统计/回收，再评估独立绑定表与迁移登记 |
| 轻量需求（AU-09） | 未实现 | M4.2 启动前 Grooming 立项或明确裁剪 |
| 回归脚本位置 | e2e 脚本在 `.tmp/`（不入库），门禁脚本已入库 | 后续把 `e2e-m41*.py` 迁入 `platform/scripts/` |
| 本地验证 | 共享 RabbitMQ 存在旧消费者时需 `SDP_MQ_ENABLED=false` | 发布环境使用独立 vhost/队列 |

---

## 9. 同步清单

- 蓝图数据：`platform/sdp-front/src/views/blueprint/blueprintData.ts`（文件头新增批次三与 M4 收口说明、`STAGES.M4` 转 `done` 且 goal/criteria 按实测诚实化、`sandbox-credential-vault` 与 7 项承诺能力转 `done`、`sandbox-service` 加入 `CLOSURE_RESIDUAL_KEYS`、`COMMITTED_BY_STAGE` 注释）
- 蓝图页：`platform/sdp-front/src/views/blueprint/BlueprintView.vue`（抽屉组件化）、`BlueprintCapabilityDrawer.vue`（新增）
- 规划文档：`交付方案/Phase2.11-迭代承诺与重基线方案.md`（§2 阶段收口表新增 M4 行、§3.1 M4.1/M4.2 说明与候选池余项、§6 迁移表、§7.2 门禁状态、§8 复校记录、§10 同步清单）
- 实施方案：本文件 `交付方案/Phase2.16-迭代四M4.1批次三实施方案.md`
- 入口文档：`采集平台/README.md`（版本说明、文档索引、门禁脚本）、`发布文档.md`（发布版本/日期、交付物清单、验收清单、蓝图验收、迁移说明）
- 服务文档：`platform/sandbox-service/README.md`（凭据协议/环境变量/错误码/红线）、`platform/agent-service/README.md`（脚本生成与改稿的凭据约束）
- 门禁脚本：`platform/scripts/smoke-main-link.py`（每迭代必跑）
