# 数据采集平台 — 非结构化数据采集演进规划（Phase 2.9：迭代六前置专项 M5.5）

> 定位：面向文档、图片、表格、网页、音视频等**非结构化 / 半结构化数据**的采集、解析、入库、检索与治理专项演进方案。
> 关系：承接《Phase2.5-迭代三Agent独立服务实施方案》§13.6（结果包 / 唯一受控入库入口 `IngestService` / 沙箱非信任边界）、《Phase2.6-迭代五数据源通用化与多源任务实施方案》（类型注册表 / 凭证中心 / 按源分表）、《Phase2.7-未来演进规划-迭代六至迭代十》（M8 敏感发现与生命周期、M9 连接器插件 SDK、M10 多模态采集辅助）、《Phase2.8-容量与高性能演进规划》（M12 湖仓 / 列存 / 统一查询网关）；**不重写采集主链路，不改变唯一受控入库入口与合规红线**。
> 状态：**规划中（未开始实施）**；本文定义可行性结论、现状能力与缺口、目标范式、逐能力详细设计、分期路线、迁移规划、验收与红线。
> 关联蓝图阶段：**M5.5 非结构化数据采集（迭代六前置专项，排在 M6 数据消费与运营闭环之前）**。
> 关联迁移：规划 `biz/V39__unstructured_ingestion.sql`（尚未创建）。
> 承诺层级与重基线（Phase2.11）：按《Phase2.11-迭代承诺与重基线方案.md》，M5.5 改为「P0 最小集与 M6 并行、不阻塞 M6」——P0 承诺 4 项（`unstructured-asset-store` / `unstructured-parse-pipeline` / `unstructured-result-model` / `unstructured-quality-evidence`）；其余 3 项（`unstructured-source-connectors` / `unstructured-chunk-index` / `unstructured-governance`）入候选池，分别并入 M4/M8/M10/M12 协同推进。

---

## 0. 结论与目标

**可行性结论**：可行，但必须区分两类场景，不能把二进制文件、超大文本与向量直接塞进现有“结果表行 + 列”的采集范式。

| 场景 | 可行性 | 说明 |
| --- | --- | --- |
| ① 非结构化**元数据 / 台账**采集（文件名、类型、哈希、摘要、分类、原件引用） | **当前即可小改落地** | 完全复用现有「数据源 → 需求 → 映射 → 结果表 → 权限 / 审批 / 审计」主链路 |
| ② 非结构化**内容解析**采集（PDF / 图片 / Word / 表格 / 网页正文 / 音视频转写） | **规划内可行，提前至 M6 之前立项（M5.5）；基础能力按 M4 → M4.5 先行，增强随 M6 → M8 → M9 → M10 → M12 补齐** | 缺口在解析适配器、原件存储、结果建模、异步执行与检索，而非权限 / 审批框架 |
| ③ TB 级原件 + 语义检索 / 千亿结果 | **远期可行（M12 及以后）** | 依赖湖仓 / 列存 / 统一查询网关承载，结果表不是存放位置 |

**M5.5 目标（提前至数据消费与运营闭环 M6 之前立项）**：在既有主链路之上补齐「**原件层 + 解析层 + 结果层 + 检索层**」四层能力，使非结构化数据能够以“元数据行 + 结构化解析行”的受控形态进入平台，同时保持映射 / 去重 / 质量 / 加密 / 水位 / 权限 / 审批 / 审计约束链不降级。

---

## 1. 现状能力与代码事实

### 1.1 可直接复用的既有能力

| 能力 | 代码事实 / 现状 | 对非结构化采集的价值 |
| --- | --- | --- |
| 数据源与适配器 | `DB / API / FILE / SERVICE / AI_SCRIPT(占位)` 五类（`SourceAdapter` / `SourceAdapterFactory`）；M4.5 规划类型注册表与四层配置（凭证 / 连接 / 采集参数 / 参数变量） | 新增对象存储、解析、爬虫类型不改主流程；凭据统一进凭证中心 |
| 多源任务与分表 | M4.5 规划「每源一任务」、结果按源 `tableKey` 分表、水位 / 去重 / 质量按源独立 | 一类文档 / 一个来源一张结果表；文档头与明细可拆多表 |
| 映射与执行引擎 | `FieldMappingEngine` 支持 `a.b.c` 嵌套路径、5 种 `dataType`（字符串 / 整型 / 浮点 / 日期 / 布尔）、`transformRule / validateRule / defaultValue / 必填` | 解析服务产出的规范化 JSON 可直接作为源数据映射入库 |
| 结果存储 | `ResultTableService` 按需求建物理表 `r_<demandId>[_<tableKey>]`，按月 RANGE 分区，业务列统一 `TEXT NULL`，系统列 `job_id / batch_no / trace_id / watermark / collect_time / data_md5 / row_status` | 结构化解析字段与 `file_id` 引用列可直接落地；无需改造物理表范式 |
| 去重 / 质量 / 加密 / 权限 | 规范化 JSON MD5 去重、质量评分与隔离、机密字段 `ENC(...)`、四级分级与脱敏、行级 / 字段级数据权限 | 非结构化结果行沿用同一套约束链 |
| 审批 / 审计 / 消费 | 需求 / 脚本 / 映射审批、全链路审计、导出 / Webhook / 开放 API / 数据服务（M6 规划） | 解析产物需人工校对 / 审批时可直接复用 |
| 对象存储 | MinIO（S3 兼容，当前 `sdp-export` / `sdp-archive` / `sdp-attachment`，可降级本地） | 可扩展为“采集原件桶”，复用预签名与访问控制 |
| 规划中的接缝 | `sandbox-browser`（M4）、`sandbox-task-protocol` / `ai-result-ingest`（结果包与 `IngestService`）、`connector-plugin-sdk`（M9，含对象存储）、`ai-multimodal-ingest`（M10：`parse_document / extract_table / vision_crawl`）、`sensitive-discovery` / `data-lifecycle`（M8）、`lakehouse` / `columnar-mpp` / `query-gateway`（M12）、`ai-rag`（doing） | 非结构化能力按既有规划次序接入，不另起体系 |

### 1.2 关键缺口（代码事实）

| 缺口 | 现状事实 | 影响 |
| --- | --- | --- |
| 文件适配器能力不足 | `FileSourceAdapter` 只读本地 / HTTP 的 `csv/tsv/txt` 分隔文本，逐行 `BufferedReader`；不支持二进制、压缩包、Excel、PDF、图片、音视频、对象存储桶列表与文件元数据 | 无法直接采集非结构化原件 |
| 缺抓取适配器 | 无 `WEB` 抓取适配器（仅 `robots.txt` 在线校验） | 网页正文 / 公告 / 列表页无法纳入 |
| 结果表不适合存原件与大文本 | 业务列固定 `TEXT NULL`（约 64KB），无 `LONGTEXT/BLOB`、无对象引用 / 置信度 / 定位信息列；MinIO 仅用于导出 / 归档 / 附件 | 原文、大文本、图片不宜进结果表 |
| 类型体系偏窄 | `dataType` 仅 5 类；`transformRule` 限 255 字符且为轻量规则 | 缺长文本、JSON、文档引用、置信度、页码 / 坐标 / 时间戳等表达 |
| 缺解析层与证据链 | 无 OCR / 版面 / 表格抽取 / ASR / 正文抽取 / 切片 / Embedding；无解析状态机、解析版本、段落级定位 | 解析结果不可追溯、不可校对、不可复核 |
| 质量与合规口径不足 | 质量规则面向行字段（非空 / 正则 / 枚举），缺解析成功率 / 覆盖度 / 置信度 / 重复段落 / 抽检；自由文本脱敏仅靠字段名规则，缺 NER 敏感识别；缺原件保留期与合规删除 | 解析质量不可度量；自由文本泄露风险 |
| 执行模型不适配长耗时 | Worker 同步拉取 + 多轮排空（默认 `50 × 1000` 行、上限 `240s`），`IngestService` 与 `AI_SCRIPT` 仍是规划 / 占位 | 分钟级解析 / 大文件会超时；需异步任务协议、租约重派、分片与幂等 |
| 查重幂等需稳定键 | 去重 MD5 基于整行规范化 JSON，无稳定业务键约定 | 重解析 / 版本更新会重复入库或漏更新 |

---

## 2. 目标范式与设计原则

### 2.1 四层架构（不重写主链路）

```
原件层：对象存储（MinIO / S3 / OSS）+ file_asset 元数据表
        （file_id / 来源 / sha256 / 大小 / MIME / 授权依据 / 分级 / 保留期 / 解析状态）
解析层：沙箱或解析服务（OCR / PDF / 表格 / ASR / 网页正文）
        → 标准化 Result Envelope（结构化行 + 定位证据 + 置信度）
结果层：现有结果表（结构化字段 + file_id 引用 + 置信度 / 页码等）
        经 IngestService（映射 / 去重 / 质量 / 加密 / 水位 / 审计）入库
检索层：chunk + embedding（独立表或向量库），供 ai-rag / ai-data-qa 使用
```

### 2.2 设计原则

1. **原件与解析产物分离**：原件只进对象存储，结果表只存引用与结构化字段；解析大文本 / 切片存独立表或向量索引。
2. **解析即结果包**：解析服务只产出标准化 Result Envelope，不直连业务库 / 结果表；入库统一经 `IngestService`，复用映射 / 去重 / 质量 / 加密 / 水位 / 审计约束链。
3. **无旁路与人工在环**：解析结果与映射草稿默认草稿态，人工校对 / 确认后生效；高危动作走确认卡片与审计。
4. **稳定幂等键**：重解析与版本更新以 `file_id + 页码 / 段落序号 + 解析版本` 或业务主键为稳定键，避免重复入库与漏更新。
5. **检索面与记录面分离**：chunk / embedding 只服务语义检索与问数，不替代结果表，不改变结果口径。
6. **合规不降级**：原文不进模型上下文（先摘要 / 脱敏）、不泄露凭据；自由文本敏感识别、授权依据、用途 / 共享 / 出境 / Robots、保留期与合规删除同样适用。
7. **分期可裁剪**：按 P0~P3 分期交付，先跑通“元数据台账”与“解析型结构化行”，再扩展多模态与语义检索。

---

## 3. 迭代六前置专项（M5.5）能力与详细设计

### 3.1 目标与边界

在既有数据源 / 需求 / 映射 / 结果表 / 权限审计框架上，补齐非结构化数据的原件管理、采集连接、解析编排、结果建模、质量校对、切片检索与治理能力。**边界**：不替换现有结果表范式；不引入第二套入库通道；不在平台账号体系之外新建权限模型；解析引擎与向量库的选型与镜像边界待评审确认。

### 3.2 能力设计

#### 3.2.1 原件资产与对象存储（`unstructured-asset-store`，P0）
- **功能**：采集原件（文档 / 图片 / 音视频 / 压缩包）统一登记为 `file_asset`，写入对象存储（新增「采集原件桶」`sdp-origin`，可按环境配置）；维护 `file_id`、来源、MIME、大小、`sha256`、授权依据、分级、保留期、解析状态、标签与版本；提供预签名下载与权限校验，原件访问与业务对象授权一致。
- **衔接**：复用 MinIO / 本地降级能力与现有 `sdp-attachment` 访问控制；分级复用 `classify-level`、脱敏复用 `desensitize`；保留期与删除联动 M8 `data-lifecycle`。
- **数据模型（规划 V39）**：`file_asset`（file_id、file_name、mime_type、size_bytes、sha256、storage_bucket、storage_key、source_id、demand_id、owner_id、auth_basis、security_level、retention_days、expire_at、parse_status、parse_version、tags JSON、meta_json、status、时间字段）；`file_asset_version`（version_id、file_id、version_no、sha256、size_bytes、storage_key、change_note、create_time）。
- **接口 / 前端**：`GET/POST /api/v1/file-assets`、`POST /api/v1/file-assets/{id}/versions`、`GET /api/v1/file-assets/{id}/download-url`；前端需求 / 结果页新增「原件资产」入口与元数据卡片。
- **验收**：原件按授权可访问、未授权不可见；重复上传按 `sha256` 幂等；原件桶不可用时可降级本地且不丢元数据；到期 / 合规删除按策略执行并留痕。

#### 3.2.2 非结构化采集适配器与连接器（`unstructured-source-connectors`，P0）
- **功能**：在类型注册表上扩展非结构化来源类型：`OBJECT_STORAGE`（桶 / 前缀 / 文件过滤 / 元数据模式）、`DOC_PARSE`（解析服务或沙箱任务入口）、`WEB_CRAWL`（受控网页抓取，复用 `sandbox-browser` 与 Robots）；兼容现有 `FILE`（保留 CSV/TSV/TXT，新增“目录 / 文件清单 + 元数据”模式）；采集参数与凭据按 M4.5 四层模型管理。
- **衔接**：复用 M4.5 `source-type-registry` / `credential-vault` / `param-variables` 与 M9 `connector-plugin-sdk`（对象存储 / 网页连接器）；网页抓取受 `robots_url / robots_result` 与白名单约束；连接 / 凭证键禁止出现在需求 `source_config`。
- **接口 / 前端**：数据源页按类型渲染连接与采集参数表单；`POST /api/v1/sources/{id}/probe` 探活；`GET /api/v1/source-types` 下发非结构化类型描述。
- **验收**：对象存储 / 文件名录可按增量拉取；新增类型不改业务主流程；越界路径、禁止抓取的 Robots 被拦截并审计；存量 FILE/DB/API/SERVICE 行为不回退。

#### 3.2.3 解析编排与结果包（`unstructured-parse-pipeline`，P1）
- **功能**：原件的解析走异步任务协议：提交 → 状态 / 心跳 → 结果获取，支持重试、取消、租约重派与分片；解析能力（PDF / OCR / 表格 / 图片 / 网页正文 / 音视频转写）在沙箱或独立解析服务内执行，产出标准化 Result Envelope（schema、rowCount、artifact 引用、previewRows、定位证据与置信度）；解析产物临时落对象存储临时区并按 TTL 清理。
- **衔接**：复用 M4 `sandbox-task-protocol` / `sandbox-service` / `ai-result-ingest`；工具入口复用 M10 `ai-multimodal-ingest`（`parse_document / extract_table / vision_crawl`）；不可信文件 / 页面内容隔离，防提示词注入；解析调用计入 M9 `metering-billing`；协同 M4 `ai-requirement-intake`：需求附件（PRD/截图/清单）深度解析供给规范需求草稿（Phase2.10 L-01）。
- **数据模型（规划 V39）**：`parse_task`（task_id、file_id、demand_id、job_id、batch_no、trace_id、parser_type、parser_version、params JSON、status、retry_count、error_summary、result_envelope_ref、started_at、finished_at）；`parse_artifact`（artifact_id、task_id、file_id、page_no、block_index、artifact_type、lang、confidence、bbox JSON、content_ref、token_count、create_time）。
- **接口 / 前端**：`GET/POST /api/v1/parse-tasks`、`POST /api/v1/parse-tasks/{id}/retry|cancel`、`GET /api/v1/parse-tasks/{id}/artifacts`；前端新增「解析任务」列表与失败明细；结果页可查看解析证据（页码 / 坐标 / 时间戳）。
- **验收**：长耗时解析不阻塞主链路；失败可重试且幂等；恶意文件 / 注入内容被隔离；解析产物只经结果包进入平台，无业务库 / 结果库直连。

#### 3.2.4 非结构化结果建模与引用（`unstructured-result-model`，P1）
- **功能**：在现有结果表上约定非结构化结果建模：结构化字段用现有 5 类 `dataType` 存储，原文与解析大文本仅以 `file_id` / `artifact_id` 引用；一份文档产出多行 / 多表（如发票头 + 明细、合同条款分段）按 `tableKey` 分表；可选扩展 `dataType`（长文本 / JSON / 文档引用）与超长列 `MEDIUMTEXT`（仅新增列、仅前向兼容）；稳定去重键为 `file_id + 页码 / 段落序号 + parse_version` 或业务主键。
- **衔接**：复用 `FieldMappingEngine`、`ResultTableService`（按需建表 / 补列）、`DedupService`、水位；经 `IngestService` 唯一入口入库；`biz_meaning` 沉淀到元数据与血缘。
- **接口 / 前端**：字段映射页支持“引用型字段”配置（`file_id / page_no / block_index / confidence / parse_version`）；结果详情展示原件引用与解析版本；需求详情展示文档级 / 表级血缘。
- **验收**：原文不落入结果表；同文档重解析 / 版本更新不重复入库且可区分版本；多结果表映射不串；存量需求与结果表双读兼容。

#### 3.2.5 解析质量与人工校对（`unstructured-quality-evidence`，P1）
- **功能**：新增解析质量维度：解析成功率、字段抽取覆盖度、字段级置信度、重复段落率、人工抽检与校对；低置信度 / 失败件进入失败隔离与重试队列；人工校对记录与解析版本留痕，可追溯到原文定位。
- **衔接**：复用 `quality-score` / `quality-rule` 与质量看板 / 隔离机制；人工校对复用确认卡片 / 审批（可选走 MAPPING 或独立校对场景）；质量事件联动告警。
- **接口 / 前端**：`GET /api/v1/quality/parse-overview`、`POST /api/v1/parse-tasks/{id}/review`；质量治理页新增「解析质量」页签（成功率 / 覆盖度 / 置信度分布 / 抽检队列）。
- **验收**：解析质量可按需求 / 批次 / 解析版本统计；置信度阈值可配；低质量批次可隔离并复算；人工校对有审计与版本记录。

#### 3.2.6 切片与语义检索（`unstructured-chunk-index`，P2）
- **功能**：对解析产物按段落 / 页 / 时间戳切片并生成向量索引（`content_chunk` + Embedding），支持语义检索与带证据的问答（返回 `file_id` / 页码 / 片段）；检索由只读查询链路提供，结果引用而非改写主结果表；Embedding 模型与版本可追踪。
- **衔接**：复用 `ai-rag`（知识检索与提示词版本化）、M6 `semantic-layer` / `ai-data-qa`；只读访问经 M12 `query-gateway` 与权限 / 脱敏；向量与切片长期承载依赖 `lakehouse` / `columnar-mpp`；Token 与存储成本计入 M9 `metering-billing`；协同 M10 `ai-knowledge-hub` 与 `ai-rag`：切片/证据检索作为平台知识库混合检索来源（Phase2.10 L-06）。
- **数据模型（规划 V39）**：`content_chunk`（chunk_id、file_id、artifact_id、demand_id、chunk_no、text_preview、token_count、page_from、page_to、ts_from_ms、ts_to_ms、embedding_model、embedding_version、vector_ref、status、create_time）。
- **接口 / 前端**：`POST /api/v1/chunks/query`（语义检索）、`GET /api/v1/chunks?fileId=`；AI 工作台新增「问文档」技能；检索结果展示证据来源。
- **验收**：检索结果可追溯到原文定位与版本；越权字段 / 文件不可检索或返回脱敏片段；检索不改变结果表口径；向量不可用时回退关键词 / 元数据检索。

#### 3.2.7 自由文本敏感发现与原件生命周期（`unstructured-governance`，P0/P1）
- **功能**：对原件与解析文本做敏感识别（手机号 / 身份证 / 银行卡 / 邮箱 / 地址 / 账号等，基于规则 + 可选模型），给出分级 / 脱敏 / 是否允许进入模型上下文的建议；原件与解析产物按保留期归档 / 删除，支持“被遗忘权”合规删除、删除前导出校验与删除后留证；原文默认不出平台 / 不进模型，必要时先摘要或脱敏。
- **衔接**：复用 M8 `sensitive-discovery`（扩展 `target_type=FILE_ASSET` / 解析片段）、`data-lifecycle`（保留期 / 归档 / 合规删除）、`audit-integrity`；脱敏复用 `desensitize` / `classify-level`；授权依据 / 用途 / 共享 / 出境沿用 `UsagePolicyService`。
- **接口 / 前端**：合规页新增「原件敏感发现」与「原件生命周期」；`GET/POST /api/v1/compliance/file-discovery`、`GET/POST /api/v1/lifecycle/file-retention`。
- **验收**：扫描不泄露明文到报告；确认后分级 / 脱敏生效并审计；到期清理不影响未到期数据与在线查询；合规删除可追溯且不可绕过审计。

---

## 4. 分期施工路线与既有里程碑依赖

| 阶段 | 内容 | 前置依赖 | 可交付验收 |
| --- | --- | --- | --- |
| **P0（可立即启动，1 个迭代内）** | 原件资产与对象存储（`unstructured-asset-store`）+ 非结构化来源适配（目录 / 对象存储列表 / 文件元数据，`unstructured-source-connectors` 最小集）+ “文档台账”元数据行入库 + 基础敏感发现（规则初版，`unstructured-governance` 最小集） | 现有 MinIO / 数据源 / 映射 / 结果表 / 权限审计框架；M4.5 类型注册表（可选，慢一步也能先走 FILE 目录模式） | 文档台账可按需求采集与查询；原件可授权访问；元数据行经映射 / 去重 / 质量 / 审计入库；重复上传幂等 |
| **P1（解析型采集）** | 解析编排与结果包（`unstructured-parse-pipeline`）+ 结果建模与引用（`unstructured-result-model`）+ 解析质量与人工校对（`unstructured-quality-evidence`）+ 网页 / 对象存储 / 压缩包连接器 | M4 `sandbox-task-protocol` / `sandbox-service` / `sandbox-browser` / `ai-result-ingest`（`IngestService`）；基础连接器按 M4.5 类型注册表内置实现，M9 `connector-plugin-sdk` 提供插件化增强 | 一份 PDF / 网页解析为结构化行并入库；长任务可重试 / 取消 / 幂等；低置信度可人工校对；原文不落结果表 |
| **P2（多模态与合规深化，随后续里程碑增强）** | OCR / 表格 / 图片 / 音视频转写 / 网页截图完整解析；证据链（页码 / 坐标 / 时间戳）；自由文本 NER 敏感发现与原件生命周期完整版 | M10 `ai-multimodal-ingest`；M8 `sensitive-discovery` / `data-lifecycle` / `audit-integrity`；M4 `sandbox-browser` | 多模态解析可人工校对与回溯；敏感识别确认后分级 / 脱敏生效；到期归档 / 合规删除可追溯 |
| **P3（检索与规模化承载，随后续里程碑增强）** | 切片与语义检索（`unstructured-chunk-index`）+ 大文本 / 向量承载 + 成本计量 | M6 `data-service-publish` / `semantic-layer` / `ai-data-qa`；M12 `lakehouse` / `columnar-mpp` / `query-gateway`；M9 `metering-billing`；`ai-rag` | 语义检索可追溯到原文定位；越权 0 放行；向量 / 列存故障自动回退；Token / 存储成本可计量 |

> 说明：本专项目标位置在 **M6 数据消费与运营闭环之前**（蓝图 M5.5，迭代六前置专项）；P0 随 M4/M4.5 之后即可启动并交付，P1 在 M4 沙箱 / 结果包到位后交付；P2/P3 依赖的 M8/M9/M10/M12 属后续增强，随里程碑并行补齐，不阻塞前置交付，也不跳过唯一受控入库入口与权限 / 审计红线。

---

## 5. 典型场景建模示例

| 场景 | 原件 | 结果表建模（`tableKey`） | 关键结构化字段（示例） | 备注 |
| --- | --- | --- | --- | --- |
| 文档台账 | 任意文档 | 默认表 | `file_id`、`file_name`、`mime_type`、`size_bytes`、`sha256`、`source`、`category`、`summary`、`owner` | 仅元数据，P0 即可落地 |
| 发票 / 单据解析 | PDF / 图片 | `invoice_head` + `invoice_item` | 表头：`invoice_no`、`date`、`amount`、`file_id`；明细：`item_name`、`qty`、`price`、`page_no` | 一文多表；置信度与页码随行落表 |
| 合同 / 报告分段 | PDF / Word | 默认表（段落行） | `file_id`、`page_no`、`block_index`、`clause_type`、`clause_text_summary`、`parse_version` | 长文本存解析产物 / 切片表，结果表存摘要与引用 |
| 网页正文 / 公告 | URL | 按来源 / 栏目分表 | `url`、`title`、`publish_time`、`content_summary`、`file_id`、`fetched_at` | 复用 `sandbox-browser` 与 Robots 约束 |
| 扫描件 / 图片 OCR | 图片 / PDF | 默认表 | `file_id`、`doc_type`、抽取字段…、`confidence` | 低置信度进人工校对队列 |
| 音视频转写 | 音频 / 视频 | `transcript_segment` | `file_id`、`segment_no`、`ts_from_ms`、`ts_to_ms`、`speaker`、`text_summary` | 长文本切片入 `content_chunk` |

**建模约定**：结果表业务列保持 `TEXT`；确需超 64KB 的字段按“长文本”扩展类型（新增列用 `MEDIUMTEXT`，前向兼容）；原文与完整解析文本一律走 `file_asset` / `parse_artifact` / `content_chunk` 引用，不写入结果表。

---

## 6. 质量与合规口径

- **解析质量**：解析成功率 = 成功任务 / 总任务；字段覆盖度 = 成功抽取字段数 / 应抽取字段数；字段置信度取解析服务给出值并可按规则校验；重复段落率、抽检通过率纳入看板；失败 / 低置信度默认隔离，不影响其他批次。
- **人工在环**：解析结果与映射草稿默认草稿态，校对 / 确认后生效；写操作走确认卡片与审计；支持抽检与全量校对两种模式（按需求配置）。
- **自由文本脱敏**：敏感识别基于规则 + 可选模型，输出建议而非直接改写原文；确认后落分级 / 脱敏规则，原文默认不进模型上下文，必要时先摘要 / 脱敏；扫描报告不落明文。
- **生命周期**：原件与解析产物按需求 / 分级设置保留期，到期归档或审批删除；合规删除支持删除前导出校验与删除后不可篡改凭证。
- **外部约束**：网页抓取遵循 Robots 与目标站点条款；授权依据必填；用途 / 共享范围 / 出境评估与现有合规体系一致；凭证明文永不落库 / 日志 / 审计 / 前端 / AI 上下文。

---

## 7. 迁移与兼容性规划（均未创建）

| 迁移 | 对应阶段 | 主要变更（示意） |
| --- | --- | --- |
| `biz/V39__unstructured_ingestion.sql` | 迭代六前置专项 M5.5 | `file_asset`、`file_asset_version`、`parse_task`、`parse_artifact`、`content_chunk`；`result_table_meta` / `field_mapping` 可选增补引用型字段说明；复用 M8 的 `discovery_task` / `discovery_finding`（扩展目标类型）与 M8 `retention_policy` / `deletion_request`（扩展原件范围） |

所有迁移遵循 MySQL 5.7 兼容与 expand-contract（先只增表 / 增列 + 双读兼容，稳定后再清理）；存量 `FILE` 数据源与结果表不回退；新增权限点（如 `file_asset:view`、`file_asset:manage`、`parse_task:manage`、`chunk:query` 等）在落地评审时确认命名。

---

## 8. 关键决策与待确认

**已定原则**

1. 先做“元数据 / 台账”再做“内容解析”，不把二进制、大文本、向量塞进结果表。
2. 解析产物只经 Result Envelope + `IngestService` 入库；不直连业务库 / 结果库，不另起入库通道。
3. 检索面（chunk / embedding）与记录面（结果表）分离，检索不改变结果口径。
4. 自由文本与原件合规不降级：敏感识别、授权依据、用途 / 出境 / Robots、保留期与合规删除同等适用。
5. 稳定幂等键（`file_id + 定位 + parse_version` 或业务主键），重解析与版本更新可追溯。

**待确认（不阻塞 P0 启动，落地评审逐项确认）**

| 事项 | 影响 |
| --- | --- |
| 解析引擎选型（自建 OCR / 版面分析 vs 采购 / 模型网关）、沙箱镜像体积与 GPU 需求 | `unstructured-parse-pipeline`、`ai-multimodal-ingest` 成本与部署 |
| 是否允许解析服务直读对象存储；原件下载是否统一预签名 + 权限校验 | `unstructured-asset-store` 安全边界 |
| 向量承载方式（独立向量库 vs MySQL / 湖仓扩展）、切片长度与 Embedding 成本 | `unstructured-chunk-index`、M9 计量配额 |
| 自由文本脱敏与敏感识别的规则维护责任方及准确率目标 | `unstructured-governance`、M8 `sensitive-discovery` |
| 解析准确率 / 覆盖率 / 置信度阈值与抽检比例 | `unstructured-quality-evidence` 验收口径 |
| 长文本列是否引入 `MEDIUMTEXT` 与新增 `dataType` 的命名 | `unstructured-result-model` 与前端表单 |
| 音视频是否首期纳入（转写模型与存储成本较高） | P2 范围裁剪 |

---

## 9. 红线与约束

- 进入平台的数据（含原件元数据、解析结果行、切片）仍经 `IngestService` 或受控原件登记链路，复用映射 / 去重 / 质量 / 加密 / 水位 / 审计约束链，无旁路。
- 凭证明文永不落库、不进日志 / 审计 / 前端 / AI / 向量索引；原件访问必须带授权与审计。
- 自由文本与表单文本同等受分级、脱敏、行级 / 字段级数据权限、用途 / 共享 / 出境与 Robots 约束；原文默认不出平台、不进模型上下文。
- 解析产物与向量索引不得替代结果表口径；检索越权 0 放行，结果必须可追溯到原文定位与解析版本。
- 解析失败 / 低置信度 / 恶意文件与提示词注入必须隔离并可审计；长耗时解析可取消 / 重试 / 幂等，不影响主链路。
- 原件与解析产物遵循保留期与合规删除，删除 / 归档不可绕过审批与审计。
