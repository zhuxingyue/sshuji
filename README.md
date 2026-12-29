# 数据采集平台（SDP）

企业级数据采集平台：以 `demand_id` 为唯一业务主线，将**需求登记 → 审批生效 → 数据源关联 → 任务调度 → 采集执行 → 字段映射/清洗/去重/质量评分 → 结构化入库（按需求独立结果表）→ 查询/导出 → 审计与监控**串成统一闭环。

- 当前版本：应用 `1.0.0` / 方案基线 `V1.3`（迭代二 M2「可观测与质量」主体能力已落地；迭代三 Agent 独立服务 P1 + P2「对话式 AI 工作台」已落地（多角色技能、SSE 流式、高危确认、会话 V29、真实模型接入），方案见《Phase2.5-迭代三Agent独立服务实施方案.md》；迭代四 M4.1 批次一已落地（脚本工作台 `/scripts`、`sandbox-service` 双运行时沙箱、V31 迁移、`AI_SCRIPT` 审批生效后真实执行并经 `CollectExecutor` 受控链落表、审批中心脚本检查状态与 Agent 衔接），方案见《Phase2.12-迭代四M4.1批次一实施方案.md》；迭代四 M4.1 批次二已落地（V32 `result_ingest_record` 入库台账与 `IngestService`/`IngestPipeline` 结果包受控入库、`ai-eval-scale` 80 样本分类型评测门禁接入 `test:gate` 并归档报告、脚本工作台 AI 改稿 diff 采纳），方案见《Phase2.13-迭代四M4.1批次二实施方案.md》；迭代四 M4.1 批次三已落地并完成 M4 阶段收口（`sandbox-credential-vault` 沙箱凭据托管与短期注入：平台内存解密 + 任务级短 TTL 租约、沙箱只读 `credentials.json` 注入、全链路脱敏、结束即回收；主链路冒烟门禁 `platform/scripts/smoke-main-link.py` 持久化；`BlueprintView.vue` 热点拆分；M4.1 承诺 11 项 P0 全部落地、M4 阶段转「已完成」，容器级隔离/双视图/轻量需求等余项回登记 M4.2 候选池），方案见《Phase2.16-迭代四M4.1批次三实施方案.md》；AI 脚本与自动化执行其余能力（沙箱试运行自修复、自动化编排与自愈、沙箱集群化多服务、容器级隔离）与 AI 能力边界扩展（执行/检索/编码能力、浏览器驱动、平台 MCP 网关/第三方技能、外部数据连接）仍在蓝图 M4.2/FUTURE 规划中，详见 Phase2.5 §13.5、§13.6；迭代五 M4.5 批次一已落地（`biz/V33`：`credential` 凭证表与 `m2credential` 模块及 `/api/v1/credentials`、`credential:view/manage`；`data_source.default_config`/`config_version` 与 `credential_ref` 启用；`SourceTypeRegistry` 与 `/api/v1/source-types`、`/sources/{id}/schema`；`SourceConfigResolver` 四层合并与 `AuthInjector` 认证注入，修复 API 嵌套 headers 明文与数据服务无认证；前端凭证中心页 `/credentials` 与数据源表单凭证选择/默认采集参数），方案见《Phase2.14-迭代五M4.5批次一实施方案.md》；迭代五 M4.5 批次二已落地（`biz/V34` `demand_source` 与 `collect_job.demand_source_id`/`source_key`、`result/V3` 执行日志源标识；`ParamTemplateResolver` 参数变量与模板解析（SQL 参数化/标识符白名单/HTTP 编码/路径防穿越）；需求 1:N 多源绑定 `source-bindings` 与按绑定试运行；A 方案每源一任务、按源分表 `tableKey=sourceKey[__tableKey]`、同源限流、timeline/DAG/执行日志带源标识、AI 工具按绑定带参采样与试运行；M4.5 6 项已承诺能力全部落地），方案见《Phase2.15-迭代五M4.5批次二实施方案.md》，规划见《Phase2.6-迭代五数据源通用化与多源任务实施方案.md》（蓝图 M4.5：凭证/连接/采集参数/参数变量四层拆分、凭证中心、需求 1:N 多源绑定与 A 方案每源一任务）；迭代六~迭代十已形成未来演进规划（蓝图 M6~M10：数据消费与运营闭环、采集规模化与运行可靠性、治理智能与合规深化、生态扩展与平台化、AI 治理与智能深化），方案见《Phase2.7-未来演进规划-迭代六至迭代十.md》；迭代十一~迭代十三已形成容量与高性能演进规划（蓝图 M11~M13：容量底座与多租户、千亿湖仓与极速访问服务、云上托管与单元化弹性），面向千亿结果行、千万级业务元数据、千万 QPS 峰值与毫秒级读写，方案见《Phase2.8-容量与高性能演进规划.md》；非结构化数据采集已形成专项演进规划并提前至迭代六数据消费与运营闭环之前（蓝图 M5.5 / 迭代六前置专项：原件资产与对象存储、非结构化采集连接器、解析编排与结果包、结果建模与引用、解析质量与人工校对、切片与语义检索、自由文本敏感发现与原件生命周期，分 P0~P3 四期），方案见《Phase2.9-非结构化数据采集演进规划.md》）
- 技术栈：Spring Boot 3.2.5（JDK 17+）+ MyBatis-Plus 3.5.5 + Quartz + MySQL 5.7 / Redis / RabbitMQ / MinIO；Vue 3.5 + Vite 5 + Element Plus + Pinia + TypeScript；Agent 独立服务 Node 24 LTS
- **部署形态**：前后端分离 + Agent 旁路服务，Docker Compose 一键编排（Nginx 同源反代 `/api`，内置安全响应头与 SSE 300s 超时），中间件复用外部实例；部署配置全部通过环境变量注入（模板仅含占位符）

## 目录结构

```
采集平台/
├── README.md                          # 项目总览（本文件）
├── 发布文档.md                         # V1.3 / 应用 1.0.0 发布说明、部署与回滚手册
├── .gitignore                         # 依赖、构建产物、日志、密钥等忽略规则
├── 交付方案/                           # Phase1~Phase3 交付方案、权限控制规则等文档
├── phase1-architecture-system-architect.md
├── 数据采集平台PRD_V1.3.html           # 最新产品需求文档
├── 数据采集平台PRD_V1.2.html
├── 数据采集平台需求规格说明书V1.1.docx
├── 需求规格.txt
└── platform/
    ├── deploy/                        # 部署产物：Dockerfile、docker-compose、Nginx、环境模板、发布脚本
    ├── agent-service/                 # 迭代三：Agent 独立服务（Node 24，编排者 + 专职 Agent + 对话式工作台，端口 3080）
    ├── sandbox-service/               # 迭代四 M4.1：脚本沙箱独立服务（Node 24 零依赖，双运行时隔离 + 任务协议/产物区 + 凭据短期注入，端口 3090）
    ├── scripts/                       # 门禁脚本：主链路接口冒烟（smoke-main-link.py，Phase2.11 §7.2 每迭代必跑）
    ├── sdp-back/                      # 后端：模块化单体（M1~M8 + Worker 执行链路）
    │   ├── src/main/java/com/company/sdp/
    │   │   ├── module/                # m1demand / m2source / m2credential / m3auth / m4script / m8schedule / result / worker / monitor / compliance / audit / quality / governance / openapi / webhook / dashboard / agent
    │   │   ├── integration/           # 数据源适配器、MQ 投递
    │   │   ├── config/                # 双数据源、Quartz、SchemaMigrator、Jackson、Security 等
    │   │   └── bootstrap/             # 启动初始化（内置账号与演示数据）
    │   ├── src/main/resources/db/migration/
    │   │   ├── biz/                   # 业务库迁移 V1~V34
    │   │   └── result/                # 结果库迁移 V1~V3
    │   └── pom.xml
    └── sdp-front/                     # 前端：Vue 3 + Vite + Element Plus
        ├── src/views/                 # 工作台、未来蓝图、采集需求、数据源、任务、结果、审批、监控、合规、系统
        ├── src/components/            # SdPageHeader、SdRichEditor、SdStatusTag、SdAgentAssistant、ai/AiChatPanel 等公共组件
        └── package.json
```

## 核心功能

| 模块 | 已落地能力 |
| --- | --- |
| 工作台 | 需求/数据源/任务/结果/告警指标聚合、近 7 天结果趋势、最近执行任务；按角色模块权限返回数据 |
| 采集需求 | 分步登记、富文本说明与附件/内嵌图片、状态流转（待审核/已驳回/开发中/采集中/已完成/已归档）、需求变更、字段新增审批、版本与流转留痕 |
| 技术映射 | 审核通过后由采集执行者补全源字段、结果表 key、类型/转换/校验/默认值；不重新审核、不升版本；映射不完整时拦截建任务与执行 |
| 数据源管理 | DB 直连、数据服务（SERVICE）与 AI 脚本（`AI_SCRIPT`，仅已生效且审批哈希一致、检查新鲜的脚本可在沙箱执行）三类；凭据 AES 加密、掩码回显、连通性探测、频率约束；SERVICE 对接采集执行服务（5600）统一接口目录（含精选联盟按店铺补采、京东直播补采按店铺名称关键词、采集服务存活/状态类接口，状态类接口不产出结果表、无需配置结果表）；网页类数据源可在线校验 `robots.txt` 并留存结果；迭代五 M4.5 批次一已落地四层拆分底座：独立凭证中心（`/credentials`，9 种 authType 加密/掩码/轮换/引用保护，`credential:view`/`credential:manage`）、数据源 `credentialRef`/`defaultConfig`/`configVersion` 与运行时四层合并（connection < credential 展开 < defaultConfig < 绑定覆盖）、`AuthInjector` 统一注入 API 与数据服务请求（修复 API 嵌套 headers 明文与数据服务无认证注入）、类型注册表 `/api/v1/source-types` 与 `/sources/{id}/schema`；迭代五 M4.5 批次二已落地参数变量与模板解析（`ParamTemplateResolver`，系统/业务变量、SQL 参数化/标识符白名单、HTTP 编码、路径防穿越）、需求 1:N 多源绑定（`demand_source`、`source-bindings` CRUD、按绑定试运行）与多源任务按源分表，详见 Phase2.15 / Phase2.6 |
| 任务调度 | Quartz JDBC 集群 Cron 调度、手动执行、失败重试退避、执行日志；新建任务默认停用，手动执行不受启停限制；单次执行多轮排空（每轮最多 `SDP_MAX_FETCH_ROWS` 行，最多 `SDP_MAX_DRAIN_ROUNDS` 轮 / `SDP_MAX_DRAIN_SECONDS` 秒，后续轮次不重复触发采集，水位不推进时提前终止，超出上限的数据留待下次调度继续消费）；迭代五 M4.5 批次二：任务 1:1 绑定需求数据源绑定（`demandSourceId`/`sourceKey`，A 方案每源一任务），执行上下文按绑定四层合并 + 变量解析，结果按源分表，timeline/DAG/执行日志带源标识，`SourceRateLimiter` 按 `sourceId` 约束同源频率（进程内实现） |
| 采集结果 | 按需求/子表独立物理表（`r_<demandId>[_<tableKey>]`，1:N，按月分区、动态列），增量水位线（数值水位按数值比较、日期时间按字典序）、两级去重（落库成功后登记 MD5，500 行分片写入）、质量评分（多轮排空按累计行数评分）、多源按源分表（`tableKey=sourceKey[__原tableKey]`）；结果查询、行详情、字段映射（含数据分级标签）、CSV 导出（无导出审批，但需登记用途与共享范围） |
| 审批中心 | 需求审核通过/驳回与待办（`DEMAND`）；迭代三支持采集脚本（`SCRIPT`）与字段映射草稿（`MAPPING`）待办与决策；迭代四 M4.1 批次一 `SCRIPT` 待办展示脚本静态检查状态/新鲜度/依赖与网络白名单，审批通过需检查 PASS/WARN 且与当前内容一致；审批记录与流程；导出审批已撤销 |
| 监控告警 | 告警规则 CRUD 与分级告警（含首次空批次告警）、认领/关闭闭环、多渠道通知（LOG/WEBHOOK/EMAIL/IM/TICKET）、按规则收敛、通知记录与失败重试、静默窗口（规则/任务/级别三维，窗口内通知不外发、人工可补发） |
| 运行看板与链路追踪 | 执行/质量/告警/通知指标聚合、批次链路阶段耗时分解（拉取/映射/入库/质量）、失败环节定位、关联告警与通知记录 |
| 质量治理 | 质量总览与趋势、规则 CRUD 与启停、批次明细、按批次复算与异常隔离 |
| 元数据血缘 | 需求/数据源/结果表/字段资产同步与检索、字段级血缘、上下游影响分析 |
| 调度编排 | DAG 拓扑可视化与依赖在线编辑（含环检测、上游未成功不触发）、调度甘特时间轴、小时并发占用与冲突检测建议 |
| 开放 API | 凭据管理与密钥轮换、HMAC-SHA256 验签、QPS/配额限流、request_id 幂等、在线接口文档与调试台 |
| Webhook 推送 | 订阅与事件配置、HMAC 签名投递、退避重试、失败转人工处理与手动补偿 |
| SSO 接入 | OIDC 授权码登录、自动建号与角色映射、单点登出（SAML 为配置占位） |
| 分类分级与用途限制 | 字段四级分级（公开/内部/敏感/机密，机密入库 AES-GCM 加密且默认全员遮蔽）、需求用途与共享上限声明、导出登记用途/共享范围并校验、数据出境评估闭环、Robots 校验与采集执行前拦截 |
| 数据权限 | 结果数据 owner 行级范围（需求提交者仅本人需求的结果）、出参字段级脱敏（管理者/数据治理者可见明文，其余角色按规则脱敏）、脱敏规则按角色生效（`role_scope`，实现字段级差异化可见性） |
| 合规与审计 | 脱敏规则维护与实时脱敏、需求用途/共享/出境清单与出境评估维护、全链路审计日志（trace_id） |
| AI 智能体（迭代三 P1 + P2） | **Agent 独立服务**：独立 `agent-service`（Node 24，旁路可降级），编排者 + 需求解析/脚本生成/映射生成三个专职 Agent；经 `/api/v1/ai-tools/**` 服务令牌（`X-Agent-Token`）受控调用平台；`agent_trace`（V27）+ `agent_mapping_draft`（V28）+ `custom_script` 脚本草稿；Harness 接缝（OpenAI 兼容 `invoke/streamChat`，已接真实模型）与三级降级、JSON 校验纠错重试、配额 `quota-fallback`、golden set 离线回归 10 用例。**对话式 AI 工作台**：`/ai` 独立工作台 + 顶栏全局右侧抽屉，5 类角色技能（通用/需求提交/采集执行/审核/数据治理），SSE 流式对话与工具调用（27 个受控工具〔读取 19 / 普通动作 1 / 高危 7〕，含创建需求/建数据源/关联/补全映射/建任务/触发执行/更新质量规则 7 个高危工具；审核与治理工具支持待审上下文核验与审核意见草稿、需求版本对比与风险提示、质量根因分析（含字段级线索）、规则阈值建议与规则更新、血缘影响分析、治理合规巡检；需求提交支持可行性评估与语义查重；数据源样例支持 DB/API/FILE/SERVICE 只读采样；知识检索支持分类过滤与 Redis 缓存），高危工具必须点击确认卡片后经 `/api/v1/agent/confirm` 执行；用户身份与权限经 HMAC-SHA256 签名上下文（`X-Agent-User-Context`/`X-Agent-User-Sig`）透传，工具层按真实权限/归属校验并审计；会话与消息落 `agent_session`/`agent_message`（V29，`meta_json` 还原工具/卡片/确认）；页面路由自动注入需求/数据源/任务/结果/审批等上下文；浏览器不直连 `agent-service`（JWT + 权限 + 审计，服务不可用返回 50301 不影响人工流程） |
| 脚本工作台与沙箱（迭代四 M4.1 批次一 ~ 批次三） | 独立 `sandbox-service`（Node 24 零依赖，默认 3090，`X-Sandbox-Token` 服务令牌）：Python3/Node 双运行时隔离、静态准入（危险 API/凭据/路径穿越/内网与元数据地址/网络与依赖白名单）与运行期防护、异步任务协议（提交/状态/结果/产物下载/取消）、结果包与产物区 TTL；`/scripts` 脚本工作台（Monaco 懒加载、参数/依赖/网络白名单、静态检查 `PASS/WARN/FAIL` 与行列定位、沙箱试运行与预览、运行记录/取消、版本快照/回滚、提交审批、停用）；`AI_SCRIPT` 数据源审批生效后真实执行（已生效 + 审批哈希一致 + 检查新鲜三重红线），结果统一经 `IngestService`/`IngestPipeline` 受控链映射/去重/质量/加密/水位/入库/审计（V32 `result_ingest_record` 台账与幂等键 `traceId+artifactSha256+tableKey`；结果包正式入口 `POST /api/v1/ai-tools/result-envelopes`，归属/生效/TTL/映射/行数上限校验与脱敏预览）；审批中心展示脚本检查状态与风险点；Agent 脚本草稿自动快照/检查与提交门禁；AI 改稿 diff 采纳（`POST /api/v1/scripts/{id}/ai-rewrite` 自然语言局部改稿、行级 diff 弹窗、人工确认仅回填编辑器，不自动保存/试运行/提交）；`ai-eval-scale` 评测门禁（DB/API/FILE/SERVICE 每类 20 共 80 条样本，语法正确率 ≥95%、映射准确率 ≥90% 接入 `test:gate` 114 用例，报告归档并经 `GET /api/v1/ai-governance/eval-reports` 查询）；权限 `script:view` / `script:manage`；迁移 V31/V32；批次三已落地 `sandbox-credential-vault` 沙箱凭据短期注入（平台 `SandboxCredentialVault` 内存解密 + 任务级租约 TTL 5s~300s、绑定载体 `params.credential_ref`、试运行与执行分别签发 `SCRIPT_TEST`/`SCRIPT_EXEC` 租约并结束即回收；沙箱只写工作目录只读 `credentials.json`（0400）、环境变量仅元数据、stdout/stderr/结果行/产物全量脱敏；`GET /api/v1/scripts/credentials` 返回可绑定凭证摘要；不新增权限点与迁移），M4.1 承诺 11 项 P0 全部落地 |
| 系统与未来蓝图 | 用户/角色/权限管理（五类主业务线角色 + 35 个权限点）、未来蓝图路线图与能力地图；蓝图已登记迭代四 M4.1 批次一~批次三落地进展（M4 阶段已按 Phase2.11 §1.4 收口转「已完成」，M4.1 承诺 11 项 P0 全部落地：批次一 `ai-script-sandbox`、批次二 `ai-result-ingest`/`ai-eval-scale`、批次三 `sandbox-credential-vault`；`sandbox-service` 集群化多服务与 AU-02 容器级隔离、AU-04 双视图、AU-05 轻量需求等余项已回登记 M4.2 候选池），以及迭代五 M4.5 批次一/批次二落地（M4.5 6 项已承诺能力全部落地、阶段转「已完成」：批次一 `credential-vault`/`source-type-registry`/`source-config-layers`，批次二 `param-variables`/`demand-multi-source`/`job-multi-source`）、迭代六~迭代十（M6~M10）未来演进规划（数据服务/订阅/Sink/语义层/对账、触发中心/回填重放/执行器扩展/可观测、敏感发现/质量 DSL/生命周期/KMS/国密信创、连接器插件/边缘探针/配置即代码/审批流/计量配额/模板市场、AI 治理控制台/多模态/数据合成/智能推荐）、迭代十一~迭代十三（M11~M13）容量与高性能演进规划（多租户隔离与分级、元数据分片、统一分区大表、写入 Kafka 缓冲、湖仓与列存 MPP、物化与统一查询网关、多级缓存与推送优先、云托管与单元化弹性、边缘缓存与 FinOps）、迭代六前置专项（M5.5，排在 M6 数据消费与运营闭环之前）非结构化数据采集专项（原件资产与对象存储、非结构化采集连接器、解析编排与结果包、结果建模与引用、解析质量与人工校对、切片与语义检索、自由文本敏感发现与原件生命周期） |

## 快速开始（本地开发）

环境要求：JDK 17+、Maven 3.9+、Node.js 20+（`agent-service` 需 Node 24+）、可访问的 MySQL 5.7 / Redis / RabbitMQ / MinIO（不可达时可在配置中关闭降级）。

> 仓库源码与配置模板不包含真实中间件地址与凭据，本地运行前请先准备环境变量：复制 `platform/deploy/.env.example` 为 `platform/deploy/.env` 并按本机/联调环境填写，然后执行 `set -a; source platform/deploy/.env; set +a` 后再启动后端（或在 IDE 运行配置中直接设置同名环境变量）。

```bash
# 后端（默认 8080，首次启动自动建库建表并初始化内置账号/演示数据；演示数据由 SDP_SEED_DEMO 控制）
cd platform/sdp-back
mvn -DskipTests package
java -jar target/sdp-back-1.0.0.jar
# 开发环境（采集服务结果库指向开发库）：
# java -jar target/sdp-back-1.0.0.jar --spring.profiles.active=dev

# 前端（默认 5173，/api 代理到 127.0.0.1:8080）
cd platform/sdp-front
npm ci
npm run dev

# 类型检查与构建
npm run typecheck
npm run build

# Agent 独立服务（迭代三 P1 + P2，默认 3080；零第三方依赖，需 Node 24+）
cd platform/agent-service
cp .env.example .env    # 填 SDP_AGENT_TOKEN（与 sdp-back 一致）与 SDP_PLATFORM_BASE_URL；需模型生成时再填 AGENT_MODEL_API_KEY
npm run check           # 语法检查
npm run test:golden     # P1 离线 golden set 回归（mock 平台 + mock 模型，10 用例）
npm run test:chat       # 对话 golden set 回归（10 用例：工具选择/未确认不执行/越权/灰度/计划兜底/审核治理新工具/可行性评估与血缘/知识检索与质量规则确认/摘要/心跳）
npm run test:rewrite    # AI 改稿 golden set 回归（14 用例：自然语言局部改稿/diff/降级/越权等）
npm run test:eval       # ai-eval-scale 分类型评测（DB/API/FILE/SERVICE 每类 20 共 80 条；语法≥95%/映射≥90%，报告归档 .tmp/eval-reports）
npm run test:gate       # 评测门禁（四套件共 114 用例：P1/对话/改稿/ai-eval-scale，用例数 ≥10、通过率 ≥95% 与评测阈值达标才放行，否则退出码 1）
npm start               # npm 启动自动加载 .env；后端需同步设置 SDP_AGENT_TOKEN

# 沙箱独立服务（迭代四 M4.1，默认 3090；零第三方依赖，需 Node 20+ 与 python3）
cd platform/sandbox-service
cp .env.example .env    # 填 SDP_SANDBOX_TOKEN（与 sdp-back 的 SDP_SANDBOX_TOKEN 一致）与 SANDBOX_PYTHON_BIN
npm test                # 21 项自测（正常/拦截/越权/超时/取消/产物/凭据短期注入与脱敏）
npm start               # 后端需同步设置 SANDBOX_SERVICE_BASE_URL 与 SDP_SANDBOX_TOKEN
```

也可用 `VITE_API_TARGET=http://<host>:8080 npm run dev` 指向远端后端。

```bash
# 主链路冒烟门禁（Phase2.11 §7.2，每迭代必跑；需后端已启动，失败退出码 1）
python3 platform/scripts/smoke-main-link.py   # 23 项：主链路 6 步 + 越权 3 项 + AU-05 调试不入库 + AU-08 exec_type 记录
```

## 部署与发布

- 生产环境配置模板：[platform/deploy/.env.production.example](platform/deploy/.env.production.example)（顶部含 MySQL/Redis/RabbitMQ/MinIO/采集执行服务/模型网关等外部组件准备清单）
- 开发/联调环境配置模板：[platform/deploy/.env.example](platform/deploy/.env.example)（占位符，无真实地址与凭据）
- 容器编排与健康检查：[platform/deploy/docker-compose.yml](platform/deploy/docker-compose.yml)、[platform/deploy/README.md](platform/deploy/README.md)（仅对外暴露前端端口，后端默认绑定 `127.0.0.1:8080`，`agent-service` 不映射宿主端口）
- 镜像构建/离线导出脚本：`platform/deploy/release.sh`
- 完整发布步骤、验证清单与回滚方案见 [发布文档.md](发布文档.md)

## 文档索引

| 文档 | 说明 |
| --- | --- |
| [发布文档.md](发布文档.md) | 当前发布内容、部署配置、验证清单、回滚方案 |
| [platform/deploy/README.md](platform/deploy/README.md) | 部署产物、中间件依赖、环境变量、本地开发与容器部署 |
| [数据采集平台PRD_V1.3.html](数据采集平台PRD_V1.3.html) | 产品需求文档 V1.3（最新） |
| [交付方案/权限控制规则-主业务线.md](交付方案/权限控制规则-主业务线.md) | 角色矩阵、权限点与数据归属/数据范围规则（含 V13/V14/V17/V20/V21/V23/V24/V25/V26 变更） |
| [交付方案/数据采集平台V1.2-完整交付方案.md](交付方案/数据采集平台V1.2-完整交付方案.md) | 完整交付方案（V1.2 规划基线，含实现状态说明） |
| [交付方案/Phase1-场景定义与MVP范围.md](交付方案/Phase1-场景定义与MVP范围.md) | 场景、角色、MVP 范围 |
| [交付方案/Phase2-前端方案.md](交付方案/Phase2-前端方案.md) / [Phase2-后端方案.md](交付方案/Phase2-后端方案.md) / [Phase2-数据模型设计.md](交付方案/Phase2-数据模型设计.md) / [Phase2-智能体编排方案.md](交付方案/Phase2-智能体编排方案.md) | 前后端、数据模型与智能体方案 |
| [交付方案/Phase2.5-迭代三Agent独立服务实施方案.md](交付方案/Phase2.5-迭代三Agent独立服务实施方案.md) | 迭代三（Agent 独立服务 + 受约束多 Agent + 自动化执行独立服务）架构决策、分期路线、契约与已落地内容清单 |
| [交付方案/Phase2.6-迭代五数据源通用化与多源任务实施方案.md](交付方案/Phase2.6-迭代五数据源通用化与多源任务实施方案.md) | 迭代五规划（蓝图 M4.5）：数据源四层拆分（凭证/连接/采集参数/参数变量）、凭证中心、需求多源绑定与 A 方案多源任务执行、迁移与验收（批次一已落地见 Phase2.14，批次二已落地见 Phase2.15） |
| [交付方案/Phase2.7-未来演进规划-迭代六至迭代十.md](交付方案/Phase2.7-未来演进规划-迭代六至迭代十.md) | 未来演进规划（蓝图 M6~M10）：迭代六数据消费与运营闭环、迭代七采集规模化与运行可靠性、迭代八治理智能与合规深化、迭代九生态扩展与平台化、迭代十 AI 治理与智能深化（规划中，迁移占位按 Phase2.11 §6 顺延为 V35~V39，未创建） |
| [交付方案/Phase2.8-容量与高性能演进规划.md](交付方案/Phase2.8-容量与高性能演进规划.md) | 容量与高性能演进规划（蓝图 M11~M13）：面向千亿结果行、千万级业务元数据、千万 QPS 峰值、多租户同步与毫秒级读写；迭代十一容量底座与多租户（租户隔离与分级、元数据分片、统一分区大表、写入缓冲、去重分层、权限决策缓存与脱敏投影、审计流式化）、迭代十二千亿湖仓与极速访问服务（湖仓、列存 MPP、物化视图、统一查询网关与查询预算、多级缓存、推送优先、Kafka 流式、资产目录）、迭代十三云上托管与单元化弹性（云托管抽象、单元化多活、边缘缓存、弹性扩缩与容量门禁、FinOps、私有化轻量降级档）（规划中，迁移占位按 Phase2.11 §6 顺延为 V40~V42，未创建） |
| [交付方案/Phase2.9-非结构化数据采集演进规划.md](交付方案/Phase2.9-非结构化数据采集演进规划.md) | 非结构化数据采集演进规划（蓝图 M5.5 / 迭代六前置专项，排在数据消费与运营闭环 M6 之前）：可行性结论、现状能力与缺口、目标四层范式（原件层/解析层/结果层/检索层）、逐能力详细设计、P0~P3 分期路线、典型场景建模、质量与合规口径、迁移与红线（规划中，迁移占位按 Phase2.11 §6 顺延为 V43，未创建） |
| [交付方案/Phase2.10-迭代三遗留AI规划项整理与后续迭代归集.md](交付方案/Phase2.10-迭代三遗留AI规划项整理与后续迭代归集.md) | 迭代三遗留 AI 规划项整理（L-01~L-13）与后续迭代归集：M4 新增 `ai-requirement-intake`/`ai-batch-review`/`ai-eval-scale` 并扩展执行者能力；M4.5 FILE/API 样例 schema 稳定性与凭据安全表单；M7 MQ 事件触发 Agent；M8 异常行下钻与规则批量应用；M10 新增 `ai-knowledge-hub` 并扩展治理控制台/多模态/运维助手（规划中，不新增独立迁移编号） |
| [交付方案/Phase2.11-迭代承诺与重基线方案.md](交付方案/Phase2.11-迭代承诺与重基线方案.md) | 迭代承诺与重基线方案（M3 收口后实施）：蓝图三层承诺制（已承诺 P0 / 候选池 / 触发式）、单迭代承诺容量红线、M2/M3 收口、M4 拆 M4.1/M4.2、M5.5 最小前置与 M6 并行、M9 条件启动、M11~M13 触发阈值、底座接缝清单、迁移编号登记表（V31/V32/V33/V34 与 `result/V3` 已被 M4.1 批次一/批次二与 M4.5 批次一/批次二占用，后续占位顺延为 V35~V43）与度量门禁（流程治理，不新增迁移编号与业务接口） |
| [交付方案/Phase2.12-迭代四M4.1批次一实施方案.md](交付方案/Phase2.12-迭代四M4.1批次一实施方案.md) | 迭代四 M4.1 批次一实施方案：sandbox-service 双运行时沙箱、V31 迁移（脚本工作台/检查报告/试运行/版本/沙箱任务 + `script:view/manage`）、脚本工作台与静态检查/试运行/版本、AI_SCRIPT 审批生效后真实执行并受控落表、审批中心与 Agent 衔接、验证结果（自测 13/13、端到端 51/51）；批次二已落地见 Phase2.13（迁移 `biz/V31`） |
| [交付方案/Phase2.13-迭代四M4.1批次二实施方案.md](交付方案/Phase2.13-迭代四M4.1批次二实施方案.md) | 迭代四 M4.1 批次二实施方案：V32 `result_ingest_record` 入库台账与 `IngestService`/`IngestPipeline` 结果包受控入库（`/api/v1/ai-tools/result-envelopes`）、`ai-eval-scale` 80 样本分类型评测与 `test:gate` 门禁及报告查询（`/api/v1/ai-governance/eval-reports`）、脚本工作台 AI 改稿 diff 采纳（`/api/v1/scripts/{id}/ai-rewrite`）、验证结果（agent 114/114、端到端 76/76）（已落地，迁移 `biz/V32`） |
| [交付方案/Phase2.14-迭代五M4.5批次一实施方案.md](交付方案/Phase2.14-迭代五M4.5批次一实施方案.md) | 迭代五 M4.5 批次一实施方案：V33 `credential` 凭证表与 `m2credential`（`/api/v1/credentials`、9 种 authType 加密/掩码/轮换/引用保护/审计、`credential:view/manage`）、`SourceTypeRegistry` 与 `/api/v1/source-types`、`/sources/{id}/schema`、数据源四层拆分（`credentialRef`/`defaultConfig`/`configVersion`）与 `SourceConfigResolver` 四层合并、`AuthInjector` 认证注入、前端凭证中心页 `/credentials` 与数据源表单（已落地，端到端 49/49；迁移 `biz/V33`） |
| [交付方案/Phase2.15-迭代五M4.5批次二实施方案.md](交付方案/Phase2.15-迭代五M4.5批次二实施方案.md) | 迭代五 M4.5 批次二实施方案：`biz/V34` `demand_source` 与 `collect_job.demand_source_id`/`source_key`、`result/V3` 执行日志源标识；`ParamTemplateResolver` 参数变量与模板解析（SQL 参数化/标识符白名单/HTTP 编码/路径防穿越）；需求 1:N 多源绑定 `source-bindings` 与按绑定试运行；A 方案每源一任务、按源分表 `tableKey=sourceKey[__tableKey]`、`SourceRateLimiter` 同源限流、timeline/DAG/执行日志带源标识、AI 工具按绑定带参采样与试运行；前端多源绑定弹窗与任务绑定源选择（已落地，端到端 72/72、单测 20 项；迁移 `biz/V34` + `result/V3`） |
| [交付方案/Phase2.16-迭代四M4.1批次三实施方案.md](交付方案/Phase2.16-迭代四M4.1批次三实施方案.md) | 迭代四 M4.1 批次三实施方案：`sandbox-credential-vault` 沙箱凭据托管与短期注入（平台 `SandboxCredentialVault` 租约、沙箱只读文件注入与全链路脱敏、脚本绑定与试运行凭据）、主链路冒烟门禁 `platform/scripts/smoke-main-link.py`（23 项）、`BlueprintView.vue` 热点拆分、M4 阶段收口与 M4.2 候选池登记（已落地，未新增迁移与权限点） |
| [交付方案/Phase3-测试验收方案.md](交付方案/Phase3-测试验收方案.md) / [Phase3-部署运维方案.md](交付方案/Phase3-部署运维方案.md) | 测试验收与部署运维方案 |
| [phase1-architecture-system-architect.md](phase1-architecture-system-architect.md) | 总体架构与技术选型方案 |

## 迁移与配置说明

- **数据库迁移**：`SchemaMigrator` 启动时按 `V{n}__*.sql` 顺序执行（不使用 Flyway，兼容 MySQL 5.7），执行记录落 `schema_history_biz` / `schema_history_result`；当前已创建 `biz/V1~V34`、`result/V1~V3`。
- **双数据源**：业务库 `sdp_biz`（默认 `sdp_biz`）与结果库 `sdp_result`（默认 `sdp_result`），首次启动自动建库建表；按需求建表默认落在结果库。
- **部署环境与组件**：所有中间件连接一律由环境变量注入（`application.yml` 默认仅指向本机且无内置账号密码）；生产使用 `platform/deploy/.env.production.example` 并替换全部 `CHANGE_ME`、执行 `chmod 600 .env`；MySQL 账号需具备建库/建表/ALTER/INDEX/REFERENCES/TRIGGER 权限；Redis 支持 ACL `REDIS_USERNAME`/`REDIS_PASSWORD`；RabbitMQ 支持 `MQ_VHOST`（队列/交换机自动声明）；MinIO 桶首次使用时自动创建。详见 `platform/deploy/README.md` §2。
- **关键安全配置**：生产必须覆盖 `JWT_SECRET`、`SDP_CRYPTO_KEY`、`SDP_AGENT_TOKEN`、数据库 / Redis / RabbitMQ / MinIO / 采集结果库凭据；`SDP_CRYPTO_KEY` 变更后已加密的数据源凭据将无法解密，请谨慎变更并提前备份。`SDP_SEED_DEMO=false` 关闭演示数据初始化（容器编排默认 `false`），`SDP_LOG_LEVEL` 控制日志级别（生产建议 `info`）。
- **降级开关**：`SDP_REDIS_ENABLED=false`（进程内锁）、`SDP_MQ_ENABLED=false`（ 进程内异步）、`SDP_MINIO_ENABLED=false`（导出/附件落本地 `/app/data` 或 `./data`）。
- **采集排空配置**（Worker 执行链）：`SDP_MAX_FETCH_ROWS`（单轮最多拉取行数，默认 `1000`）、`SDP_MAX_DRAIN_ROUNDS`（单次执行最多排空轮数，默认 `50`）、`SDP_MAX_DRAIN_SECONDS`（单次执行排空阶段最长秒数，默认 `240`）；达到轮数或时长上限时停止继续拉取，剩余数据留待下次调度继续消费；任务分布式锁 TTL 会覆盖「等待采集完成 + 多轮排空」总时长。
- **迭代二配置**：告警渠道 `SDP_ALERT_WEBHOOK_URL` / `SDP_ALERT_EMAIL_URL` / `SDP_ALERT_IM_URL` / `SDP_ALERT_TICKET_URL`（未配置的渠道通知记为「未配置」）、通知重试 `SDP_ALERT_NOTIFY_*`；开放 API `SDP_OPENAPI_SKEW_SECONDS` / `SDP_OPENAPI_NONCE_TTL_SECONDS` / `SDP_OPENAPI_IDEMPOTENCY_TTL_HOURS` / `SDP_OPENAPI_DEBUG_BASE_URL`；Webhook `SDP_WEBHOOK_MAX_ATTEMPTS` / `SDP_WEBHOOK_INITIAL_DELAY_MS` / `SDP_WEBHOOK_POLL_MS` / `SDP_WEBHOOK_TIMEOUT_SECONDS`；质量阈值 `SDP_QUALITY_THRESHOLD`。
- **迭代三配置（Agent 独立服务）**：`SDP_AGENT_TOKEN`（平台 `/api/v1/ai-tools/**` 与 `agent-service` 共用的服务令牌，两边必须一致；同时用作站内用户上下文透传的 HMAC 签名密钥，平台侧未配置时接口返回 503、令牌无效 401）、`SDP_AGENT_DAILY_TOKEN_LIMIT`（平台侧单日单需求 Token 配额，默认 200000，0 不限；Redis 不可用降级本地计数）、站内 AI 助手代理 `SDP_AGENT_SERVICE_ENABLED`（默认 `true`，置 `false` 关闭 `/api/v1/agent/**` 入口）/ `AGENT_SERVICE_BASE_URL`（本地默认 `http://127.0.0.1:3080`，容器内 `http://agent-service:3080`）/ `SDP_AGENT_SERVICE_TIMEOUT_MS`（单次生成/对话请求默认 `120000`）/ `SDP_AGENT_STREAM_TIMEOUT_MS`（SSE 流超时，映射 `sdp.agent-service.stream-timeout-ms`，默认 `300000`，与 Nginx `/api/` 300s 读超时对齐）、`AGENT_PORT`（服务监听端口，容器内固定 3080 且不映射宿主端口）、`SDP_PLATFORM_BASE_URL`（容器内 `http://sdp-back:8080`）、`AGENT_MODEL` / `AGENT_LIGHT_MODEL` / `AGENT_MODEL_BASE_URL` / `AGENT_MODEL_API_KEY`（未配置则 Harness 禁用走降级）/ `AGENT_MODEL_TIMEOUT_MS` / `AGENT_MODEL_MAX_RETRIES` / `AGENT_CHAT_TIMEOUT_MS`（对话流式模型超时，默认 120000）/ `AGENT_CHAT_MAX_ROUNDS`（单轮工具循环上限，默认 6）/ `AGENT_QUOTA_ENABLED` / `AGENT_QUOTA_ESTIMATE_TOKENS` / `AGENT_PROMPT_VERSION` / `AGENT_SKILL_VERSION` / `AGENT_HTTP_TIMEOUT_MS`、对话治理（P2 收尾）`SDP_AGENT_CHAT_QUOTA_ENABLED`（对话配额消费，默认 `true`）/ `SDP_AGENT_CHAT_RATE_LIMIT`（每用户每分钟限流，默认 `20`）/ `SDP_AGENT_CHAT_HEARTBEAT_MS`（平台 SSE 心跳间隔，默认 `15000`）/ `SDP_AGENT_CHAT_RETENTION_DAYS` 与 `SDP_AGENT_CHAT_RETENTION_CRON`（会话保留期与清理，默认 `90` 天与每日 `0 30 3 * * ?`）/ `AGENT_CHAT_HEARTBEAT_MS` / `AGENT_PLAN_FALLBACK_ENABLED` / `AGENT_PROMPT_GRAY_VERSION` / `AGENT_SKILL_GRAY_VERSION` / `AGENT_GRAY_PERCENT` / `AGENT_GRAY_ROLES` / `AGENT_GRAY_USERS`（提示词/技能灰度）。迭代三 P2 收尾（对话配额/限流/trace、会话治理、SSE 心跳与重试、对话 golden set 与版本灰度、JSON 计划兜底）与角色能力首轮深化（可行性评估与语义查重、审核意见草稿与审批弹窗回填、规则更新高危确认、血缘影响、SERVICE 只读样例、知识分类缓存、评测门禁 `npm run test:gate`）已落地；剩余规划项已统一整理并归入后续迭代（见 Phase2.10 文档 L-01~L-13 与 `platform/agent-service/README.md`）。
- **迭代三遗留 AI 规划项归集（未落地，Phase2.10）**：将迭代三 M3 未纳入项 L-01~L-13 归入后续迭代——迭代四 M4（需求附件解析与草稿回填 `ai-requirement-intake`、批量审核视图与需求版本关系图 `ai-batch-review`、执行者能力延伸、Harness 接缝工程项；评测样本扩容与准确率门禁 `ai-eval-scale` 已在 M4.1 批次二落地）、迭代五 M4.5（FILE/API 样例 schema 稳定性与凭据安全表单，L-04）、迭代六前置专项 M5.5（需求附件深度解析与知识库切片检索协同）、迭代七 M7（MQ 事件异步触发 Agent，L-08）、迭代八 M8（异常行字段级下钻与治理规则批量应用，L-05）、迭代十 M10（知识库管理与混合检索 `ai-knowledge-hub`、按 `source_type` 专精路由、Token 用量明细与成本分摊、对话治理深化，L-06/L-07/L-09/L-10）；沙箱与 AI 脚本审批后自动执行已在 M4 规划内不重复立项（L-12）。详见《Phase2.10-迭代三遗留AI规划项整理与后续迭代归集.md》。
- **迭代承诺与重基线（Phase2.11，已落地，流程治理，不新增迁移编号与业务接口）**：M3 收口后对 157 项蓝图能力实行三层承诺制——初始为已承诺 P0 38 项、候选池 34 项、触发式 32 项，M4.1 批次一~三与 M4.5 批次一/二落地后复校为已承诺 21 / 候选池 34 / 触发式 32（done 63 / doing 11 / planned 83）（M2/M3/M4/M4.5 收口为 `done`，M2 遗留 `base-observe`/`sso`/`openapi-doc` 与 M4 遗留 `sandbox-service` 降为候选池）；单迭代承诺 ≤ 12 项；M4 拆为 M4.1（11 项 P0 承诺）与 M4.2（14 项候选池）；M4.5 承诺 6 项、M5.5 仅 P0 4 项与 M6 并行不阻塞、M6/M7/M8/M10 仅 P0 计准出、M9 条件启动（触发式）、M11~M13 与 FUTURE 按阈值触发；蓝图页已支持承诺层级图例/筛选/阶段计数/抽屉触发条件展示；详见《Phase2.11-迭代承诺与重基线方案.md》。
- **迭代四 M4.1 配置（脚本工作台与沙箱，已落地）**：`sdp-back` 侧 `SDP_SANDBOX_ENABLED`（默认 `true`）、`SANDBOX_SERVICE_BASE_URL`（本地默认 `http://127.0.0.1:3090`，容器内 `http://sandbox-service:3090`）、`SDP_SANDBOX_TOKEN`（与 `sandbox-service` 一致）、`SDP_SANDBOX_CONNECT_TIMEOUT_MS` / `SDP_SANDBOX_REQUEST_TIMEOUT_MS` / `SDP_SANDBOX_POLL_INTERVAL_MS` / `SDP_SANDBOX_MAX_WAIT_MS`；`sandbox-service` 侧配置见 `platform/sandbox-service/.env.example`（`SANDBOX_PORT`、`SDP_SANDBOX_TOKEN`、`SANDBOX_PYTHON_BIN`、并发/超时/输出/行数限额、产物与任务 TTL）。本地端到端验证时，若共享 RabbitMQ 的 `sdp.job.execute` 队列存在其他环境旧版消费者，建议以 `SDP_MQ_ENABLED=false` 启动 `sdp-back`（进程内异步）保证执行确定性；`deploy/.env` 仍保留 `true` 供发布/联调使用。详见《Phase2.12-迭代四M4.1批次一实施方案.md》。迭代四 M4.1 批次二配置：`SDP_INGEST_MAX_ENVELOPE_ROWS`（单结果包最大行数，默认 `5000`，超限拒绝 `40001`）、`SDP_AI_EVAL_REPORTS_DIR`（评测报告归档目录，留空自动探测 `../agent-service/.tmp/eval-reports`）；agent-service 评测阈值 `AGENT_EVAL_MIN_SCRIPT_SYNTAX`（0.95）/ `AGENT_EVAL_MIN_MAPPING_ACCURACY`（0.90）/ `AGENT_EVAL_MIN_SAMPLES_PER_TYPE`（20）。详见《Phase2.13-迭代四M4.1批次二实施方案.md》。迭代四 M4.1 批次三配置（凭据短期注入）：`sdp-back` 侧 `sdp.sandbox.credential.max-ttl-ms`（默认 300000）/ `sdp.sandbox.credential.min-ttl-ms`（默认 5000，租约 TTL = 任务超时 + 30s 余量并夹紧）；`sandbox-service` 侧 `SANDBOX_MAX_CREDENTIAL_TTL_MS` / `SANDBOX_MAX_CREDENTIAL_FIELDS`（默认 32）/ `SANDBOX_MAX_CREDENTIAL_VALUE_BYTES`（默认 8192）；**不新增权限点与数据库迁移**。详见《Phase2.16-迭代四M4.1批次三实施方案.md》。
- **迭代四 M4.1 迁移与占位顺延（Phase2.12 / Phase2.13）**：`biz/V31` 已被 M4.1 批次一实际占用（`V31__iteration4_script_sandbox.sql`：`custom_script` 扩展、`script_check_report`、`script_test_run`、`script_version`、`sandbox_task`、`script:view` / `script:manage`）；`biz/V32` 已被 M4.1 批次二实际占用（`V32__iteration4_ingest_result_envelope.sql`：`result_ingest_record` 入库台账，幂等键 `trace_id + artifact_sha256 + table_key`，未新增权限点）；`biz/V33` 已被 M4.5 批次一实际占用（`V33__iteration5_credential_vault.sql`：`credential` 凭证表、`data_source.default_config`/`config_version`/`idx_credential_ref`、`credential:view`/`credential:manage`）；`biz/V34` 已被 M4.5 批次二实际占用（`V34__iteration5_demand_multi_source.sql`：`demand_source` 需求-数据源绑定表、`collect_job.demand_source_id`/`source_key`、存量单源需求回填默认绑定），结果库新增 `result/V3`（`V3__iteration5_exec_log_source.sql`：`job_exec_log` 增 `demand_source_id`/`source_key`/`source_id`）；按 Phase2.11 §6 登记表，原 V31~V39 规划占位依次顺延为 `V35~V43`（M6~M13 / M5.5），后续新迁移先登记再创建。M4.1 批次二已落地（结果包受控入库 / `ai-eval-scale` / AI 改稿 diff）；M4.1 批次三（`sandbox-credential-vault` 沙箱凭据短期注入）**未新增迁移**——绑定载体为 `custom_script.params` 内的 `credential_ref` 键（仅存凭证ID），租约仅内存存活不入库；M4.2 迁移尚未创建。
- **迭代五 M4.5 批次一（已落地，Phase2.14）**：独立凭证中心 `credential` + `m2credential`（`/api/v1/credentials`，9 种 authType：`NONE/DB_PASSWORD/BASIC/BEARER/API_KEY/AK_SK/SERVICE_TOKEN/CUSTOM_HEADERS/OAUTH2`，敏感字段 AES-GCM 加密、掩码回显、编辑回传 `******` 保留旧密文、轮换、`usages` 引用反查、被引用删除拦截返回 `40901`、审计不记明文；权限 `credential:view`/`credential:manage`）；类型注册表 `/api/v1/source-types` 与 `/api/v1/sources/{id}/schema`（`connectionSchema/credentialSchema/bindingSchema/bindingKeys/variables/capabilities`）；`data_source` 启用 `credential_ref` 并新增 `default_config`/`config_version`，绑定凭证时剥离内联凭据与敏感请求头；运行时 `SourceConfigResolver` 按「connection < credential 展开 < default_config < 绑定覆盖」合并，`AuthInjector` 注入 DB/API/数据服务请求（修复 API 嵌套 `headers` 明文落库与数据服务无认证注入）；兼容双读旧 `conn_config` 内联凭据；**不新增环境变量**，沿用 `SDP_CRYPTO_KEY`（上线后不可随意变更）。前端新增凭证中心页 `/credentials`，数据源列表/详情支持凭证选择、默认采集参数与配置版本。详见《Phase2.14-迭代五M4.5批次一实施方案.md》。
- **迭代五 M4.5 批次二（已落地，Phase2.15）**：`param-variables`（参数变量与模板解析：`ParamTemplateResolver` 系统变量 `now/today/watermark/lastSuccessTime/batchNo/maxRows/page/cursor` 与业务变量 `${var}`/`${var:default}`，DB SQL 参数化与标识符白名单、HTTP query/header/body 编码、FILE/API/SERVICE 路径防穿越；变量定义随 `SourceTypeRegistry.variables` 与 `default_config.variables` 下发）、`demand-multi-source`（`biz/V34` `demand_source` 需求 1:N 绑定，`GET/POST/PUT/DELETE /api/v1/demands/{id}/source-bindings`，`sourceKey` 唯一与首个 `default`，按绑定试运行 `POST /api/v1/sources/{id}/test` 带 `bindingParams`，存量单源回填默认绑定）、`job-multi-source`（`collect_job.demand_source_id`/`source_key` 按绑定建任务；`CollectExecutor` 按绑定四层合并 + 变量解析；结果按源分表 `tableKey=sourceKey[__原tableKey]`；`result/V3` 执行日志源标识；timeline/DAG 带源标识；`SourceRateLimiter` 按 `sourceId` 进程内限流；`get_source_schema`/`test_source`/`bind_demand_source`/`create_job` 支持多源绑定与带参试运行；前端多源绑定弹窗、需求详情绑定管理与任务绑定源选择）；**不新增环境变量**，变量/绑定校验与模板解析由平台强制。本地端到端验证若共享 RabbitMQ 存在旧消费者，建议以 `SDP_MQ_ENABLED=false` 启动 `sdp-back`。详见《Phase2.15-迭代五M4.5批次二实施方案.md》。
- **迭代六~迭代十规划（未落地，Phase2.7 / 蓝图 M6~M10）**：依次规划数据消费与运营闭环（M6：数据服务发布、订阅授权、结果 Sink、语义层、自然语言查询、跨源对账、消费度量）、采集规模化与运行可靠性（M7：触发中心、回填重放、执行器扩展、SLA 优先级、全局止血、告警升级、通知中心、OpenTelemetry 接入）、治理智能与合规深化（M8：敏感发现、质量规则 DSL、Schema 漂移、数据标准、生命周期与合规删除、审计防篡改、KMS 轮换、国密信创）、生态扩展与平台化（M9：连接器插件 SDK、边缘探针、配置即代码、可配置审批流、协作订阅、计量配额、模板市场）、AI 治理与智能深化（M10：AI 治理控制台、多模态采集、数据合成、智能推荐、对账归因、运维助手）；对应迁移占位按 Phase2.11 §6 顺延为 `biz/V35__data_consumption.sql` ~ `biz/V39__ai_governance.sql`（`V31`/`V32`/`V33`/`V34` 已被迭代四 M4.1 批次一/批次二与迭代五 M4.5 批次一/批次二占用），均未创建，当前版本无需额外配置。
- **迭代十一~迭代十三规划（未落地，Phase2.8 / 蓝图 M11~M13）**：面向千亿级结果行长期保留、千万级平台业务元数据、千万 QPS 峰值、多租户同步与毫秒级读写，规划容量底座与多租户（M11：多租户隔离与分级、业务元数据分片与读写分离、结果逻辑表与统一分区大表、写入 Kafka 缓冲、去重分层、权限决策缓存与脱敏投影、审计流式化）、千亿湖仓与极速访问服务（M12：湖仓、列存 MPP、物化视图、统一查询网关与查询预算、多级结果缓存、推送优先、Kafka 流式、数据资产目录）、云上托管与单元化弹性（M13：云托管组件抽象、单元化多活、边缘缓存、弹性扩缩与容量门禁、租户成本分摊 FinOps、私有化轻量降级档）；`FUTURE` 中 `multi-tenant`、`lakehouse`、`kafka-stream`、`asset-catalog` 已前移细化；对应迁移占位按 Phase2.11 §6 顺延为 `biz/V40__capacity_and_tenant_base.sql` ~ `biz/V42__cloud_and_cell.sql`，均未创建，详见《Phase2.8-容量与高性能演进规划.md》。
- **迭代六前置专项（未落地，Phase2.9 / 蓝图 M5.5，排在数据消费与运营闭环 M6 之前）**：非结构化数据采集专项——原件资产与对象存储（`file_asset`/`file_asset_version`）、非结构化采集连接器（对象存储/解析/网页）、解析编排与结果包（`parse_task`/`parse_artifact`，经 `IngestService` 入库）、非结构化结果建模与引用、解析质量与人工校对、切片与语义检索（`content_chunk`）、自由文本敏感发现与原件生命周期；分 P0~P3 四期，承接 M4/M4.5/M6/M8/M9/M10/M12；对应迁移占位按 Phase2.11 §6 顺延为 `biz/V43__unstructured_ingestion.sql`，尚未创建，详见《Phase2.9-非结构化数据采集演进规划.md》。
