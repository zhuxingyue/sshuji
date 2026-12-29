# Phase2.13 迭代四 M4.1 批次二实施方案（结果包受控入库 + 评测扩容门禁 + AI 改稿 diff 采纳）

> 版本：M4.1 批次二（已落地） · 日期：2026-12-28
> 上游规划：《Phase2.11-迭代承诺与重基线方案.md》§3.1（M4.1 承诺 11 项 P0）、《Phase2.12-迭代四M4.1批次一实施方案.md》§7（批次二待办）、《Phase2.10-迭代三遗留AI规划项整理与后续迭代归集.md》（L-03）、《Phase2.5-迭代三Agent独立服务实施方案.md》§13.6（结果包与平台唯一受控入库入口 `IngestService`）。
> 范围界定：本批次交付「`ai-result-ingest`（V32 入库台账 + `IngestService`/`IngestPipeline` 统一受控入库 + `/api/v1/ai-tools/result-envelopes`）」「`ai-eval-scale`（L-03，分类型样本扩容、准确率门禁接入 `test:gate`、报告归档与查询）」「`ai-script-studio`/`script-editor` 的 AI 改稿 diff 采纳（agent-service / sdp-back / sdp-front 三端）」。M4.1 承诺项仅余 `sandbox-credential-vault`（短期凭据注入，依赖 M4.5 `credential-vault`）待后续收口。

---

## 1. 背景与目标

批次一已打通「脚本工作台 → 静态检查 → 沙箱试运行 → 审批生效 → `AI_SCRIPT` 受控执行落表」最小闭环，但结果入库仍耦合在 `CollectExecutor` 内部、评测门禁样本量不足且无准确率阈值、AI 改稿仅能整体生成草稿。本批次目标：

1. **收口结果包入库（`ai-result-ingest`）**：抽取 `IngestPipeline` 公共处理链，新增 `IngestService` 统一承接采集执行与 AI/沙箱结果包入库；V32 新增 `result_ingest_record` 台账与幂等键 `trace_id + artifact_sha256 + table_key`；校验归属/生效状态/TTL/映射/行数上限，返回脱敏预览（≤5 行）。
2. **扩容评测门禁（`ai-eval-scale`，L-03）**：按 `source_type`（DB/API/FILE/SERVICE）每类 ≥20 条（共 80 条）脱敏样本；脚本语法正确率 ≥95%、映射准确率 ≥90% 为硬门禁并接入 `npm run test:gate`；报告归档到 `agent-service/.tmp/eval-reports` 并经平台 `GET /api/v1/ai-governance/eval-reports` 查询。
3. **AI 改稿 diff 采纳（`ai-script-studio` / `script-editor`）**：脚本工作台支持自然语言局部改稿，返回原文/建议稿/变更说明并以行级 diff 弹窗展示；人工确认采纳仅回填编辑器内容，不自动保存/试运行/提交；人工编辑优先（编辑器内容偏离请求基线时二次确认）。

M4.1 11 项承诺当前状态（与蓝图数据一致）：

| 能力 key | 状态 | 进度 | 说明 |
| --- | --- | --- | --- |
| `ai-script-sandbox` | done | 100% | 批次一已落地 |
| `ai-result-ingest` | done | 100% | **本批次落地**（V32 + IngestService + result-envelopes） |
| `ai-eval-scale` | done | 100% | **本批次落地**（80 样本 + 门禁 + 报告查询） |
| `script-editor` | doing | 95% | 批次一工作台 + 本批次 AI 改稿 diff 采纳 |
| `script-test-harness` | doing | 90% | 静态检查/试运行 + 本批次评测门禁与报告查询 |
| `ai-script-studio` | doing | 88% | 脚本草稿 + 本批次自然语言改稿与 diff 采纳 |
| `sandbox-task-protocol` | doing | 80% | 任务协议 + 本批次结果包正式契约与 V32 幂等台账 |
| `sandbox-runtime` | doing | 70% | 双运行时最小闭环，容器级隔离/集群化归 M4.2 |
| `sandbox-dependency-policy` | doing | 70% | 依赖白名单与静态准入已落地 |
| `sandbox-network` | doing | 60% | 网络白名单与内网拦截已落地 |
| `sandbox-credential-vault` | planned | 0% | 待 M4.5 `credential-vault` 落地后按 `credentialId` 短期注入 |

---

## 2. 交付物清单

### 2.1 数据库迁移 `biz/V32`

`V32__iteration4_ingest_result_envelope.sql` 新增表 `result_ingest_record`（结果包入库台账）：

- 主键 `ingest_id`；归属与追踪：`tenant_id`（默认 `default`）、`demand_id`、`job_id`、`batch_no`、`trace_id`、`artifact_sha256`、`table_key`；
- 执行与来源：`exec_type`（默认 `ai_generated`）、`source_type`、`status`（`PROCESSING` / `SUCCEEDED` / `FAILED`）；
- 行数统计：`total_rows`、`valid_rows`、`invalid_rows`、`duplicate_rows`；
- 质量与水位：`quality_score`、`quality_passed`、`watermark`；
- 产物信息：`artifact_bytes`、`artifact_expires_at`；
- 失败原因与操作人：`error_message`、`operator_id`、`create_time`、`update_time`；
- 索引：`UNIQUE KEY uk_ingest_idem (trace_id, artifact_sha256, table_key)` 幂等键、`idx_demand_time (demand_id, create_time)`、`idx_status_time (status, create_time)`。

未新增权限点（服务入口 `result-envelopes` 使用 `X-Agent-Token`，查询接口复用 `script:view`）。

### 2.2 结果包受控入库（`ai-result-ingest`）

- **`IngestPipeline`**（`module/result/application/IngestPipeline.java`）：公共入库处理链抽取——`splitByTable`（按表分组）、`stripMarkers`（剥离内部标记）、`resolveTableKey`（解析子表 key）与逐表受控落表（映射/校验/去重/质量/加密/水位），供 `IngestService` 统一调用。
- **`IngestService`**（`module/result/application/IngestService.java`）：
  - `ingestTable(TableIngestCommand, tableCache, previewLimit)`：`CollectExecutor` 与结果包共用入口；携带 artifact sha 时先 claim 幂等台账，已全部重复时返回 `skippedAllDuplicate`。
  - `ingest(EnvelopeCommand, ResultEnvelope)`：AI/沙箱结果包入口。校验顺序：结果包非空 → `demandId`/`traceId` 必填 → 需求存在 → 需求状态 ∈ {开发中, 采集中, 已完成} → 归属校验（无登录上下文时按 `operatorId == ownerId`）→ 行数 ≤ `maxEnvelopeRows`（超限拒绝 `40001`）→ 样例 schema 校验 → artifact 引用校验（sha256 64 位 hex、bytes ≥ 0、`expiresAt` 已过期返回 409）→ 映射非空 → 分表 → 写台账 claim → `IngestPipeline.ingestTable` → 成功/失败回写台账状态 → 质量评估写质量结果并触发 Webhook。
  - 返回 `EnvelopeResult`：`duplicate`、`ingestId`、`demandId`、`traceId`、`artifactSha256`、`jobId`、`batchNo`、`execType`、`sourceType`、`status`、`totalRows`、`validRows`、`invalidRows`、`duplicateRows`、`qualityScore`、`qualityPassed`、`watermark`、`preview`（脱敏预览 ≤5 行）、`warnings`。
- **`AiToolController`** 新增 `POST /api/v1/ai-tools/result-envelopes`（`X-Agent-Token`）：`AiToolRequests.ResultEnvelope` / `ArtifactRef` → `EnvelopeCommand` → `IngestService.ingest`。
- **`CollectExecutor`** 改造：注入 `IngestService`（移除直接依赖的 `FieldMappingEngine`/`DedupService`/`MaskingService`/`ResultTableService`）；每轮 `fetchConfig.remove(SourceAdapter.RESULT_META)` 后拉取并读取 `artifactMetaOf(fetchConfig)`；统一经 `IngestPipeline` 分表与 `ingestService.ingestTable` 入库，消除旁路。
- **`JobRunService`** 改造：新增 `resolveExecType(job, messageExecType)`——消息或任务默认 `exec_type` 为 `ai_generated` 时直接返回，否则需求 `sourceType == "AI_SCRIPT"` 时判定为 `ai_generated`，执行日志与重试均使用该口径。
- **`AiScriptSourceAdapter`** 改造：fetch 后将 `taskId`、`rowCount`、`truncated`、artifact 的 `sha256`/`bytes`/`expiresAt`、`schema`、`watermarkHint`、`warnings` 写入 `config[SourceAdapter.RESULT_META]`（常量 `__sdp_result_meta`），供 `IngestService` 以 artifact 幂等键入库。

### 2.3 评测扩容与门禁（`ai-eval-scale`，L-03）

- **样本集** `test/eval-samples.mjs`：4 类 `source_type`（DB/API/FILE/SERVICE）各 20 条、共 80 条脱敏样本，批次标识 `eval-2026q4-v1`。
- **评测脚本** `test/eval-script-mapping.mjs`（`npm run test:eval`）：使用模拟模型 `eval-sim-llm` / `eval-sim-llm-light`（报告 `model.simulated=true`，`calls=160`）离线执行脚本生成与映射生成，统计脚本语法正确率（80/80）、映射准确率（320/320）、每类样本数（20）等指标；阈值可由 `AGENT_EVAL_MIN_SCRIPT_SYNTAX`（默认 `0.95`，对应语法正确率 ≥95%）、`AGENT_EVAL_MIN_MAPPING_ACCURACY`（默认 `0.90`）、`AGENT_EVAL_MIN_SAMPLES_PER_TYPE`（默认 `20`）覆盖；任一指标不达标退出码 1。
- **报告归档**：写入 `agent-service/.tmp/eval-reports/EVR-<时间戳>-eval-2026q4-v1.json`，字段含 `reportId`、`generatedAt`、`sampleBatch`、`sampleCount`、`samplesByType`、`model`、`promptVersion`、`skillVersion`、`metrics`、`bySourceType`、`thresholds`、`pass`、`issues`、`failures`、`archivedAt`。
- **门禁接入** `test/gate.mjs`：四套件串联——P1 golden set（10）、对话 golden set（10）、AI 改稿 golden set（14）、ai-eval-scale（80），共 114 用例；保留 `AGENT_GATE_MIN_PASS_RATE`（0.95）、`AGENT_GATE_MIN_CASES`（10）并追加评测阈值；任一不达标退出码 1；`npm test` 同步覆盖四套件。
- **`scriptGen.mjs` 修正**：脚本模板补充 `# 凭据仅以 credential_ref 占位从 params 读取，禁止硬编码` 与 `credential_ref = params.get("credential_ref")`，避免模板生成脚本命中静态检查硬编码凭据规则，同时为后续 `sandbox-credential-vault` 预留占位。
- **报告查询**：新增 `AiGovernanceController`（`module/governance/controller`）与 `AiEvalReportService`（`module/governance/application`），`GET /api/v1/ai-governance/eval-reports?limit=`（`script:view`）返回 `{reportsDir, count, latest, reports}`，按模型/提示词版本/技能版本/样本批次回看；无报告时 `count=0` 并返回提示 `尚无评测报告，请先在 agent-service 执行 npm run test:eval（或 test:gate）`。完整评测看板归入 M10 `ai-governance-console`。

### 2.4 AI 改稿 diff 采纳（`ai-script-studio` / `script-editor`）

- **agent-service**：新增 `scriptRewrite.mjs` 与 `server.mjs` 路由 `POST /api/agent/script-rewrite`（自然语言局部改稿，返回建议稿与变更说明；未配置模型/失败走降级并标记 `degraded`）；新增离线回归 `test/rewrite-golden-set.mjs`（`npm run test:rewrite`，14 用例，本地 mock 模型按 system 中的「脚本改稿」识别技能）。
- **sdp-back**：`ScriptController` 新增 `POST /api/v1/scripts/{scriptId}/ai-rewrite`（`script:manage`，`ScriptDtos.AiRewriteRequest`）→ `ScriptService.aiRewrite` → `AgentProxyService` 转发 `agent-service /api/agent/script-rewrite`；返回原文/建议稿/变更说明（含 `changed`、`degraded`、模型标识等），**不落库、不自动保存、不自动试运行、不自动提交审批**。
- **sdp-front**：`ScriptWorkbenchView.vue` 增加「AI 改稿」输入与提交；`utils/textDiff.ts` 计算行级 diff；弹窗对比原文/建议稿与变更说明；「采纳」仅将建议稿回填编辑器（不触发保存/检查/试运行/提交）；若编辑器当前内容与发起改稿时的基线不一致（人工编辑优先），采纳前二次确认；`api/script.ts` 新增 `aiRewrite` 调用。

---

## 3. 接口与权限速查

| 接口 / 能力 | 鉴权 | 说明 |
| --- | --- | --- |
| `POST /api/v1/ai-tools/result-envelopes` | `X-Agent-Token`（服务令牌） | 结果包受控入库：`IngestService.ingest`；校验通过落 `result_ingest_record` 与结果表，返回 `EnvelopeResult`（含脱敏预览 ≤5 行）；重复批次按幂等键返回 `duplicate=true` |
| `GET /api/v1/ai-governance/eval-reports?limit=` | `script:view` | 评测报告列表与最新报告（`reportsDir/count/latest/reports`；无报告返回提示） |
| `POST /api/v1/scripts/{scriptId}/ai-rewrite` | `script:manage` | 自然语言局部改稿，返回原文/建议稿/变更说明与 `changed/degraded`；仅建议，不改库 |
| `agent-service POST /api/agent/script-rewrite` | `X-Agent-Token` | 内部服务调用（平台代理转发），不暴露前端 |
| `POST /api/v1/scripts/{id}/check|dry-run|submit-approval|disable`、版本回滚 | `script:manage` | 沿用批次一契约，未变更 |
| `POST /api/v1/jobs/{id}/run`（`AI_SCRIPT`） | 任务执行权限 + 归属 | 经 `IngestService.ingestTable` 落表，执行日志 `exec_type=ai_generated` |

---

## 4. 配置与环境变量

- `sdp-back`（`application.yml`）：
  - `sdp.ingest.max-envelope-rows` ← `SDP_INGEST_MAX_ENVELOPE_ROWS`（默认 `5000`）：单个结果包允许的最大行数，超限直接拒绝（`40001`）。
  - `sdp.ai.eval-reports-dir` ← `SDP_AI_EVAL_REPORTS_DIR`（默认空）：评测报告归档目录；留空时按常见启动目录探测 `agent-service/.tmp/eval-reports`。容器部署如需查询报告，将宿主/卷中的 `agent-service/.tmp/eval-reports` 挂载到容器并设置该变量。
- `deploy/`：`.env.example`、`.env.production.example` 在沙箱配置段后追加 `SDP_INGEST_MAX_ENVELOPE_ROWS=5000` 与 `SDP_AI_EVAL_REPORTS_DIR=`；`docker-compose.yml` 为 `sdp-back` 注入同名环境变量（默认 `5000` 与空）。
- `agent-service`：沿用 `.env`；评测阈值变量 `AGENT_EVAL_MIN_SCRIPT_SYNTAX`（0.95）、`AGENT_EVAL_MIN_MAPPING_ACCURACY`（0.90）、`AGENT_EVAL_MIN_SAMPLES_PER_TYPE`（20）；门禁阈值 `AGENT_GATE_MIN_PASS_RATE`（0.95）、`AGENT_GATE_MIN_CASES`（10）。
- 本地端到端验证提示（沿用批次一）：`deploy/.env` 指向共享 RabbitMQ 时，队列可能存在其他环境旧版消费者抢占 `sdp.job.execute`，本地联调建议以 `SDP_MQ_ENABLED=false` 启动 `sdp-back`（进程内异步执行，结果确定）；`deploy/.env` 发布配置保持 `true`。

---

## 5. 迁移编号登记

按《Phase2.11》§6「先登记后创建」规则：`biz/V32` 已被本批次实际占用（`V32__iteration4_ingest_result_envelope.sql`，原表 `V32` 为 M6 数据服务占位），M6~M13/M5.5 占位统一再顺延为 `V33~V41`；Phase2.11 §6 登记表与 §8 复校记录已同步更新。后续 M4.2 / M4.5 迁移在 `V32` 后顺延分配并回填登记表。

---

## 6. 验证与验收结果

| 验证项 | 方法 | 结果 |
| --- | --- | --- |
| Agent 语法与自测 | `cd platform/agent-service && npm run check && npm test` | 通过；P1 10/10、对话 10/10、AI 改稿 14/14、ai-eval-scale 80/80 |
| 评测门禁 | `npm run test:gate` | **114/114 通过（100.0%）**；报告归档 `.tmp/eval-reports/EVR-20261228160319-eval-2026q4-v1.json`（语法正确率 100%、映射准确率 100%、每类 20 条） |
| 后端测试/构建 | `mvn -B test` / `mvn -B -q -DskipTests package` | 测试 EXIT=0；打包成功（`target/sdp-back-1.0.0.jar`） |
| 前端类型检查/构建 | `npm run typecheck` / `npm run build` | 通过 |
| 蓝图数据校验 | esbuild bundle + node 校验 + `vue-tsc --noEmit` | `TOTAL 157 / dups 0 / badStage 0 / badMod 0 / dangling 0 / selfDep 0`；状态 done 49 / doing 18 / planned 90；承诺 commit 35 / candidate 33 / frozen 32；`plannedNoCm 0 / frozenNoTrigger 0`；`vue-tsc --noEmit` EXIT=0 |
| 端到端接口验证 | `.tmp/e2e-m41.py`（本地 `sdp-back` + `sandbox-service` + `agent-service`，admin/analyst/auditor 多角色） | **76/76 PASS / ALL PASS** |

端到端新增覆盖（在批次一 51 项基础上新增 25 项）：

- **第 8 节 结果包受控入库（14 项）**：`POST /api/v1/ai-tools/result-envelopes` 正向上报（台账落 `result_ingest_record`、`status=SUCCEEDED`、`totalRows/validRows` 正确、结果表可查、脱敏预览 ≤5 行）；相同 `traceId + artifactSha256 + tableKey` 重复上报返回 `duplicate=true` 且不重复落表；缺失 `traceId`/需求不存在/状态不合法/非归属人/映射为空/行数超限/artifact 过期/非法 sha256 等被拒绝并返回明确原因。
- **第 9 节 AI 改稿建议（7 项）**：`POST /api/v1/scripts/{id}/ai-rewrite` 返回原文/建议稿/变更说明；`analyst` 无 `script:manage` 返回 403；改稿不修改脚本库内容（前后内容一致）；采纳后脚本仍须人工保存/检查/试运行/审批；真实模型链路返回 `changed=true`、`degraded=false`（模型 `DeepSeek-V4.1-Flash-1017`）。
- **第 10 节 AI 评测报告查询（4 项）**：`GET /api/v1/ai-governance/eval-reports` 返回 `count>=1`、`latest` 含 `reportId/sampleBatch/sampleCount/metrics/thresholds/pass`；`analyst` 无 `script:view` 返回 403；`limit` 生效；报告目录自动探测正确。
- 第 7 节历史审计记录抽查探测接口未匹配，按设计 `[SKIP]`，不影响主链路。

验证过程说明：

- 本地联调中共享 RabbitMQ 旧消费者抢占导致 AI_SCRIPT 执行用例失败，以 `SDP_MQ_ENABLED=false` 重启 `sdp-back` 后 76/76 全部通过（非产品缺陷）。
- `sdp-back` 启动成功日志关键字为 `Started SdpApplication`（服务类名非 `SdpBackApplication`），构建/启动脚本已按此识别。

---

## 7. 已知限制与后续安排

| 项 | 当前状态 | 后续安排 |
| --- | --- | --- |
| `sandbox-credential-vault` | 未开始（依赖 M4.5 `credential-vault`） | 凭据中心落地后按 `credentialId` 签发短期只读凭据注入沙箱，任务结束回收；脚本模板已预留 `credential_ref` 占位 |
| `ai-eval-scale` 模型来源 | 离线模拟模型（`eval-sim-llm`，`simulated=true`）确定性评测，不消耗真实模型额度 | 如需真实模型评测可在评测脚本切换模型；完整评测看板与历史对比归 M10 `ai-governance-console` |
| 评测报告存储 | 查询服务读取本地/挂载目录中的报告 JSON | 容器部署需挂载 `agent-service/.tmp/eval-reports` 并设置 `SDP_AI_EVAL_REPORTS_DIR`；后续可迁对象存储 |
| 结果包入口 | 仅服务令牌 `X-Agent-Token` 可调用，不向前端开放；台账 `result_ingest_record` 暂无归档清理策略 | 后续按 M4.2/M6 对象存储接入清理产物与归档台账 |
| AI 改稿 | 仅提供建议与 diff 采纳回填编辑器，不自动保存/试运行/提交；agent-service 不可用或模型未配置时返回降级/友好提示 | 自修复闭环（`ai-script-debug-loop`）归 M4.2 候选池 |
| `AI_SCRIPT` 执行与结果包 | 已统一经 `IngestService.ingestTable` 落表（幂等键含 artifact sha），`exec_type=ai_generated` | 与批次一一致；容器级隔离/集群化仍归 M4.2 |
| 沙箱独立服务 | 仍为无容器本地最小闭环（并发默认 2、超时上限 120s 等） | M4.2 `sandbox-cluster`/`sandbox-scheduler`（独立镜像、seccomp/只读根文件系统/NetworkPolicy、Worker 池与租约恢复） |

---

## 8. 同步清单

- 蓝图数据：`platform/sdp-front/src/views/blueprint/blueprintData.ts`（文件头批次二校准说明、STAGES.M4 goal/criteria、`script-editor` / `script-test-harness` / `ai-result-ingest` / `ai-script-studio` / `ai-eval-scale` / `sandbox-task-protocol` 状态与进度、COMMITTED_BY_STAGE 注释）
- 规划文档：`交付方案/Phase2.11-迭代承诺与重基线方案.md`（§6 迁移编号登记 `biz/V32` 与 `V33~V41` 顺延、§8 批次二复校记录）
- 入口文档：`采集平台/README.md`（版本说明、目录结构、核心功能、快速开始测试命令、文档索引、迁移与配置说明）、`发布文档.md`（发布版本、交付物清单、构建命令、数据库变更、验证清单、未来蓝图验收、已知限制与后续演进、发布检查表）
- 部署产物：`platform/deploy/.env.example`、`.env.production.example`、`docker-compose.yml`（`SDP_INGEST_MAX_ENVELOPE_ROWS`、`SDP_AI_EVAL_REPORTS_DIR`）
- 服务说明：`platform/agent-service/README.md`（AI 改稿接口与 `test:rewrite`/`test:eval`/gate 四套件）、`platform/deploy/README.md`（批次二配置变量）
- 后端配置：`platform/sdp-back/src/main/resources/application.yml`（`sdp.ingest.max-envelope-rows`、`sdp.ai.eval-reports-dir`）
