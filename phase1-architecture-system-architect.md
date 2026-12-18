# 数据采集平台 V1.2 — 总体架构与技术选型方案

> 输出人：系统架构师 梁承宇 ｜ 阶段：Phase 1 ｜ 依据：《数据采集平台需求规格说明书 V1.2》（评审稿）全文
> 说明：本文只做架构与选型，不含用户故事（产品专家负责）与详细表结构（数据建模工程师负责）。不确定的约束以【待确认】标注，成本/工期均给出假设前提。

---

## 0. 一句话架构定位与架构原则

**定位**：以 `demand_id` 为唯一业务主轴、以"模块化单体 + 少数可水平扩展的独立执行进程"为主干、以容器化为交付形态的企业级采集平台——**主干求稳（2-3 人可运维），旁路求活（AI/沙箱可插拔可替换）**。

**架构原则（按优先级）**：

1. **小队可运维优先于组件先进**：组件数直接决定 2-3 人小队的故障面与认知负担，能用一个组件解决的不引入第二个。
2. **demand_id 单一关联主键**：全平台以 demand_id 逻辑关联（不滥用数据库跨表外键），保证可追溯与松耦合。
3. **主链路与增强链路隔离**：采集主链路（需求→任务→执行→入库）不依赖 AI 与沙箱的可用性；AI/自动化采集是增强旁路，故障可降级而不阻断主干。
4. **私有化与云上同构**：容器化为唯一交付单元，编排层做薄适配（Compose / 标准 Helm），不绑定任何云厂商专有能力。
5. **安全默认（Secure by Default）**：沙箱最小权限、凭据不落盘、高危操作人工确认、全链路审计为默认值而非可选项。
6. **演进式而非一次到位**：先打通主干与容器底座（第一阶段），AI/双视图/多数据源随阶段增量接入。

---

## 1. 架构总览

### 1.1 总体架构图

```mermaid
graph TB
  subgraph L1["接入层 Access"]
    UI["Vue3 SPA<br/>Element Plus + Pinia + Monaco"]
    GW["API 网关<br/>Spring Cloud Gateway<br/>鉴权/限流/熔断/路由/审计"]
  end

  subgraph L2["业务层 · sdp-back 模块化单体"]
    M1["M1 需求与映射<br/>FR-01 / FR-02"]
    M2["M2 数据源与合规<br/>FR-07 / FR-08"]
    M3["M3 权限与审批<br/>FR-04 / FR-11"]
    M4["M4 质量治理<br/>FR-09"]
    M5["M5 监控告警<br/>FR-10"]
    M6["M6 开放 API<br/>FR-06"]
    M7["M7 自动化采集配置<br/>FR-12 配置侧"]
    M8["M8 调度中心<br/>FR-03"]
  end

  subgraph L3["执行与 AI 底座层 · 独立可扩容进程"]
    WK["采集执行器 Worker ×N"]
    AI["AI Agent 服务<br/>DeepSeek Harness / Node 24"]
    SB["沙箱执行器<br/>Python 3.x / Node 双运行时"]
  end

  subgraph L4["数据层"]
    DB[("MySQL 主从<br/>业务库 + 结果库")]
    RD[("Redis<br/>缓存/锁/限流/幂等")]
    MQ[("RabbitMQ<br/>任务队列/重试/死信")]
    OS[("MinIO<br/>对象存储 S3 兼容")]
  end

  subgraph L5["外围系统"]
    SRC["目标数据源<br/>DB/API/文件/网页"]
    DST["下游消费系统"]
    IDP["企业 SSO IdP"]
    LLM["DeepSeek / 兼容 OpenAI 模型"]
  end

  UI --> GW
  GW --> M1
  GW --> M6
  GW -. "SSO 对接" .-> IDP
  M8 -->|"Cron 触发 + DAG 就绪"| MQ
  MQ -->|"消费任务"| WK
  WK --> SB
  M7 -->|"调试请求"| SB
  M1 -. "生成脚本/映射" .-> AI
  AI --> LLM
  AI -. "人工在环回写" .-> M1
  WK --> DB
  WK --> OS
  WK -->|"Webhook 推送"| DST
  SB -->|"网络白名单"| SRC
  M1 -. "demand_id 关联" .-> M2
  M1 -.-> M4
  M1 -.-> M6
  M5 -. "订阅事件" .-> MQ
```

**分层职责（对齐 PRD 3.1，补充执行层）**：

| 层级 | 主要组成 | 核心职责 | 扩容方式 |
|------|---------|---------|---------|
| 接入层 | Vue3 SPA、Spring Cloud Gateway | 统一鉴权、路由、限流熔断、协议转换、调用审计 | 网关多副本 + 前端 CDN/静态托管 |
| 业务层 | sdp-back 模块化单体（M1~M8） | 业务逻辑与跨模块流程编排，demand_id 主线 | 应用多副本（无状态，水平扩展） |
| 执行与底座层 | Worker、AI Agent、沙箱执行器 | 采集执行/清洗入库、智能生成、脚本隔离运行 | Worker/沙箱按队列积压水平扩容；AI 独立副本 |
| 数据层 | MySQL、Redis、RabbitMQ、MinIO | 全链路存储、检索、队列、归档 | 主从读写分离、Redis 集群、MQ 镜像、MinIO 分布式 |
| 外围系统 | 数据源、下游、SSO、模型 | 采集来源与数据消费，标准协议接入 | 插件化适配，不改主干 |

### 1.2 模块清单与职责（对齐我的输出规范）

| 模块 | 职责 | 依赖 | 技术栈 |
|------|------|------|--------|
| M1 需求与映射 | FR-01 需求全生命周期 + FR-02 结果表/字段映射；生成并持有 demand_id | M2（数据源校验）、M3（审批状态） | Spring Boot 3 / MyBatis-Plus / MySQL |
| M2 数据源与合规 | FR-07 数据源注册/凭据/健康 + FR-08 授权/分类分级/脱敏规则 | M3（权限）、Redis（健康缓存） | Spring Boot 3 / Redis / Jasypt 加密 |
| M3 权限与审批 | FR-04 RBAC/SSO/脱敏 + FR-11 多级审批门禁 | 无（基础模块） | Spring Security + JWT + OAuth2 Client |
| M4 质量治理 | FR-09 元数据/血缘/质量规则/评分/异常隔离 | M1（字段清单）、M2（分级） | Spring Boot 3 / MySQL / 领域事件 |
| M5 监控告警 | FR-10 指标/告警/收敛/链路追踪/日志检索 | RabbitMQ（事件订阅）、M1/M8 | Micrometer + Prometheus + Grafana + Loki |
| M6 开放 API | FR-06 对外 REST 接口、签名鉴权、限流配额、幂等、Webhook | M1/M8/M2、Gateway | Spring Boot 3 / Spring Cloud Gateway |
| M7 自动化采集配置 | FR-12 脚本/接口配置保存、双视图互转、调试编排、版本与哈希 | M2（授权）、M3（审批）、SB（沙箱） | Spring Boot 3 / Monaco（前端）/ MySQL |
| M8 调度中心 | FR-03 Cron 触发、DAG 依赖编排、重试/死信、错峰并发 | M1（需求配置）、RabbitMQ | Quartz 集群 + 自研轻量 DAG 编排器 |
| WK 采集执行器 | 执行采集脚本、清洗、质量校验、脱敏、批量入库、断点续传 | MQ、M1/M2/M4、SB | Spring Boot 3 / 批量写入 / MinIO |
| AI Agent 服务 | FR-05 需求解析、脚本/映射生成、结果结构化、人工在环 | M1/M8、LLM、SB | Node 24 + DeepSeek Harness（Cordis 插件） |
| SB 沙箱执行器 | FR-12 脚本试运行与运行时执行；调试/运行时双沙箱隔离 | M2（白名单）、凭据注入 | Python 3.x 容器 + Node 24 容器 |

> **依赖方向纪律**：M1~M8 单向依赖基础模块（M2/M3），禁止反向与循环依赖；跨进程交互一律经领域事件或 RabbitMQ，不经数据库直连对方表。

### 1.3 核心链路说明

**主链路（需求→入库）**：
1. M1 登记需求生成 `demand_id`，经 M2 校验数据源授权依据（无授权不得提交）→ M3 审批通过后状态"已生效"。
2. AI 旁路（可选）：AI Agent 读取需求，生成脚本/字段映射，回写 M1，经人工确认准入。
3. M8 按 `demand_id` 创建任务，Quartz 按 Cron 触发 + DAG 就绪判定，投递消息到 RabbitMQ。
4. WK 消费任务：在 SB 沙箱内执行采集（增量按水位线、断点续传），结果经清洗→M4 质量校验→M2 脱敏→批量写入结果库，回写执行日志（`trace_id`、`exec_type`）。
5. M5 订阅事件生成告警；结果经 M6 OpenAPI 查询或 Webhook 推送下游（失败退避重试）。

**自动化采集分支（FR-12）**：脚本开发者在 M7 保存脚本/接口配置（自动生成 demand_id 与轻量需求）→ M2 授权校验 → SB 调试沙箱限量(100 条)/限时(60s)试运行、仅预览不入库 → M3 审批 → 采集执行者创建定时任务 → 复用主链路步骤 4-5。

**跨模块关联**：一切以 `demand_id` 为业务关联主键；任务以 `job_id` 关联并可回溯 `demand_id`；每次执行生成 `trace_id` 贯通调度/执行/入库/推送。

---

## 2. 技术选型

### 2.1 关键前置决策：模块化单体 + 独立进程，而非微服务

**结论**：12 个 FR 模块**不拆成 12 个微服务**。采用"1 个模块化单体承载 M1~M8 + 3 类独立进程（Worker/AI/沙箱）"。

| 维度 | 模块化单体（主选） | 全套微服务（否决） |
|------|------------------|-------------------|
| 2-3 人运维面 | 1 个应用 + 3 类进程，链路短、排查快 | 12+ 服务，注册中心/配置中心/链路治理全套，小队失控 |
| 部署复杂度 | Compose/Helm 少量编排单元 | 大量 Service/Ingress/ConfigMap，私有化交付困难 |
| 事务一致性 | 主链路同库，本地事务 + 事件即可 | 分布式事务/最终一致性设计成本陡增 |
| 满足 PRD | PRD 只要求"逻辑分层、松耦合、可独立扩容"，未要求物理微服务 | 超出需求 |
| 扩展能力 | Worker/调度/AI/沙箱已独立进程，可水平扩容，满足 7.4 | 同样满足，但代价过高 |

> 触发拆微服务的条件见第 7 节演进路径（团队 >6 人、单模块独立扩容/发布诉求强烈、领域边界稳定后）。

### 2.2 分层选型表（含被否决方案）

| 领域 | 主选方案 | 被否决备选 | 否决原因 | 适用前提 |
|------|---------|-----------|---------|---------|
| 网关/接入 | Spring Cloud Gateway（Java，与栈统一） | Kong / Nginx+Lua | 引入独立组件与 Lua 技能栈，2-3 人运维成本上升；鉴权/限流逻辑需另写 | 若纯静态前端 + 极少路由，Nginx 可退化为前置反代 |
| 后端框架 | Spring Boot 3（硬约束），MVC 为主、WebFlux 仅网关 | Quarkus / Micronaut | 团队不熟、生态与现有 sdp-back 不一致，冷启动优势对小队非刚需 | 已沿用 sdp-back 体系 |
| 前端 | Vue3 + Vite + Element Plus + Pinia（硬约束）；配置双视图用 Monaco Editor | React + Ant Design | 硬约束 Vue3，排除 | 需控制 Monaco 体积（按需加载、独立 chunk） |
| 数据库 | MySQL 8.0（硬约束），业务库/结果库分库，结果按时间分区 | PostgreSQL | 团队不熟悉、Vacuum/WAL 调优增加小队负担；PRD 无 PG 诉求，JSON 场景 MySQL 8 已够用 | 若未来有复杂 GIS/JSONB 分析再评估 |
| 缓存 | Redis 7（缓存/分布式锁/限流/幂等键/会话/健康态） | Memcached | 仅 KV，无数据结构/发布订阅/Lua，无法支撑锁与幂等，反而要多引入组件 | 单节点起，按需 cluster |
| 消息队列 | RabbitMQ 3.12（任务队列/削峰/重试/DLX 死信/延迟队列） | **Kafka**（重点否决） | Kafka 为高吞吐日志流设计，需 KRaft/ZK、分区与 offset 管理、rebalance，运维重；V1.2 场景是任务队列+重试+死信，RabbitMQ 开箱即用且有管理界面。PRD 11.2 才规划 Kafka 作为"消息化数据流出"，非 V1.2 范围 | 近期扩展要做数据流出订阅时，可增量引入 Kafka，与 RabbitMQ 分工 |
| 消息队列（退路） | — | Redis Stream（备选退路，非主选） | 组件更少但缺管理界面、死信/延迟能力弱、ack 复杂度高，与 Redis 缓存职责混用 | 若极致压缩组件数可临时替代，代价是可观测性与运维体验下降 |
| 调度 | **Quartz 集群（JDBC 存储）做 Cron 触发 + 自研轻量 DAG 编排器 + RabbitMQ 承担执行/重试/死信** | **XXL-Job（重点否决）** | XXL-Job 需独立 admin 调度中心及其自带权限/用户体系，与平台自有 M3 权限/M5 监控割裂；分片/日志等能力超出需求，2-3 人要维护两套模型。Quartz 嵌入应用、与 demand_id 同库同事务边界，DAG 用 `depends_on` 拓扑排序即可满足 PRD 4.3 | 团队规模扩大、需可视化分片调度再评估 XXL-Job |
| 调度（补充） | — | Spring `@Scheduled` | 无集群协调、无动态 Cron、无持久化，仅适合简单内部轮询 | 仅用于健康探测等轻量内部任务 |
| 对象存储 | MinIO（S3 兼容，私有化与云上同一协议） | 自建 NFS / 直连公有云 OSS | NFS 并发与生命周期管理弱；OSS 直连破坏私有化形态。MinIO 是私有化↔云迁移的最佳桥梁 | 云上可无缝替换为云 S3 兼容服务 |
| AI 底座 | DeepSeek Harness（Node 24 LTS，Cordis 插件内核，锁版本，端口 3080） | 自研 Agent / 直接调大模型 API | 失去插件生态与内置沙箱能力，且 PRD 4.5 明确要求 Harness；直调模型无法复用技能/工具/子代理 | 模型侧不绑定单一厂商，走兼容 OpenAI 协议 |
| 脚本沙箱 | Python 3.x 容器 + Node 24 容器；非 root + cgroups 限额 + 网络白名单 + workspace-write + seccomp | 进程级隔离（subprocess + ulimit） | 隔离强度不足，恶意脚本可逃逸访问平台主服务文件/网络，不满足 PRD 7.2 | gVisor/Kata 作为安全增强可选（成本/复杂度上升，暂不纳入 V1.2） |
| 监控告警 | Prometheus + Grafana + Loki + Micrometer Tracing(OTel)/Zipkin | ELK（Elasticsearch+Logstash+Kibana） | ELK 资源消耗与调优成本高，对 2-3 人偏重；Loki 更轻且与 Grafana 原生集成 | 若已有企业 ELK 平台，可改造对接而非自建 |
| 鉴权/SSO | Spring Security + JWT；OAuth2.0/SAML 通过 Spring Security Client/Keycloak 对接 | Apache Shiro | 与 Spring Boot 3 / OAuth2 生态整合弱于 Security | SSO 具体协议【待确认】 |
| 密钥管理 | 应用级加密（Jasypt）+ 环境变量/配置注入；凭据密文存库、运行时解密注入不落盘 | HashiCorp Vault（V1.2 暂不引入） | Vault 增加部署与运维复杂度，超出小队承载 | 合规要求强化后作为演进项 |
| DB 版本化 | Flyway（Spring Boot 原生集成） | Liquibase | 配置较繁琐，小队用 Flyway 足够 | 脚本纳入版本库、发布时自动迁移 |
| 构建/编排 | Docker Compose（私有化）+ 标准 Helm Chart（云上 K8s）；镜像 + GitLab CI/GitHub Actions | 深度绑定某云厂商容器服务专有特性 | 破坏"私有化兼容 + 云上可迁移"硬约束 | K8s 版本/发行版【待确认】，只用标准 API |

### 2.3 AI 调用的超时、重试、降级与成本约束（强制要求）

- **超时**：AI 需求解析 P95 ≤ 10s（PRD 7.1）。设连接超时 2s、读超时 12s、整体 deadline 15s；超时即返回"降级建议"并落库异步补偿，不阻塞需求提交。
- **重试**：仅对 5xx / 429 / 网络抖动重试，指数退避（1s/2s/4s）最多 2 次；4xx（参数/内容违规）不重试。
- **降级阶梯**：① 主模型不可用 → 切轻量模型；② 全部不可用 → 回退"预设脚本/映射模板"（按 source_type 匹配模板）供人工选用；③ AI 整体旁路，采集主链路不依赖 AI，永远可用。
- **成本控制**：按需求/团队 Token 配额（硬限额 + 超限熔断）；相同需求解析结果缓存；分级模型路由（简单解析用小模型）；批量合并请求；用量看板与预算告警（对齐 PRD 4.5.2/10.1）。
- **版本风险**：Harness 为开发者预览版，`package.json` 精确锁定版本与插件版本，独立容器隔离，升级须回归（对齐 PRD 4.5.3/10.2）。

---

## 3. 模块划分与边界（FR-01~FR-12 归并）

| 归并模块 | 覆盖 FR | 边界职责 | 与其他模块的松耦合方式 |
|---------|--------|---------|----------------------|
| M1 需求与映射 | FR-01、FR-02 | demand_id 生成/状态流转/版本；结果表与字段映射 | 对外暴露 demand_id 与需求快照；不感知任务执行细节 |
| M2 数据源与合规 | FR-07、FR-08 | source_id、凭据、健康、授权依据、分类分级、脱敏规则 | 以接口提供"授权校验/脱敏策略"，屏蔽凭据细节 |
| M3 权限与审批 | FR-04、FR-11 | RBAC、SSO、字段级权限、审批流与门禁 | 以注解/AOP 提供审批门禁，业务模块只声明不实现 |
| M4 质量治理 | FR-09 | 元数据、血缘、质量规则与评分、异常隔离 | 订阅入库事件异步评分，不嵌入主链路同步路径 |
| M5 监控告警 | FR-10 | 指标、告警规则/收敛、链路追踪、日志 | 订阅 MQ 事件，双向解耦 |
| M6 开放 API | FR-06 | 对外 REST、签名鉴权、限流配额、幂等、Webhook | 经网关转发，内部只调 M1/M8/M2 只读接口 |
| M7 自动化采集配置 | FR-12 配置侧 | 脚本/配置保存、双视图互转、版本哈希、调试编排 | 只管"配置与准入"，执行交给 SB、审批交给 M3 |
| M8 调度中心 | FR-03 | Cron 触发、DAG 编排、重试/死信、错峰并发 | 只读 M1 需求配置，投递 MQ 不直调 Worker |
| WK/AI/SB | FR-05、FR-03/12 执行侧 | 采集执行、智能生成、沙箱隔离 | 全部经 MQ/事件与业务层通信，可独立替换扩容 |

**松耦合四要素**：
1. **demand_id 逻辑主键**：跨模块以 ID 关联，禁止跨模块直接访问对方数据表。
2. **领域事件 + MQ**：需求生效、审批通过、任务完成等以事件驱动（Spring 事务事件 + RabbitMQ 跨进程）。
3. **接口隔离 + 共享内核**：Shared Kernel 仅放 ID/状态码/公共 DTO；各模块 domain 私有。
4. **可插拔点**：数据源适配器、告警渠道、模型与插件均做成 SPI/策略接口，新增无需改主干。

---

## 4. 接口契约

### 4.1 内部模块接口（对齐 PRD 6.1）

| 调用方 → 被调用方 | 接口内容 | 方式 |
|------------------|---------|------|
| M1 → M2 | `checkAuthorization(source_id)` 校验授权依据 | 同步 RPC（进程内） |
| M1 → M2/M1 | `createResultSchema(demand_id, field_list)` 建结果表与映射 | 同步 + 事件 |
| M8 → M1 | `getDemandConfig(demand_id)` 获取需求配置与执行参数 | 同步 |
| M8 → MQ | `publishJob(job_id, demand_id, params)` 投递执行消息 | 异步 |
| WK → M1/M4 | `saveResult(batch)` 批量入库并回写状态、`evaluateQuality()` | 异步/批量 |
| WK → M5 | `reportExecution(trace_id, status, duration)` 上报执行指标 | 异步事件 |
| AI → M1/M8 | 读需求、回写脚本/映射、触发任务 | 同步（经网关/防腐层） |
| M3 → 各模块 | `isApproved(biz_type, biz_id)` 审批门禁 | AOP 同步 |
| M7 → SB | `debugScript(script_id, params)` 沙箱试运行 | 异步（≤60s） |
| M6 → M1/M8/M2 | 统一鉴权后转发需求/任务/查询请求 | 同步 |

### 4.2 开放 API（对齐 PRD 6.2/6.3/6.5）

| API | 方法 | 路径 | 入参 | 出参 | 同步/异步 | 错误码 |
|-----|------|------|------|------|----------|--------|
| 需求提交 | POST | /api/v1/demand | demand_name, source_id, field_list, priority, owner, **request_id** | demand_id, status | 同步 | 40001/40101/40301/40901 |
| 需求查询 | GET | /api/v1/demand/{id} | demand_id | 需求详情+状态 | 同步 | 40401/40301 |
| 数据源查询 | GET | /api/v1/source | page, page_size | 数据源列表+健康态 | 同步 | 40101/40301 |
| 任务触发 | POST | /api/v1/job/{id}/run | job_id, params, **request_id** | trace_id, 受理状态 | 异步 | 40401/40901/50301 |
| 任务状态查询 | GET | /api/v1/job/{id}/status | job_id | 状态+最近结果 | 同步 | 40401 |
| 数据查询 | GET | /api/v1/result | demand_id, start/end, page, page_size | 结果分页 | 同步 | 40001/40301 |
| 质量查询 | GET | /api/v1/quality | demand_id, batch_no | 质量评分 | 同步 | 40401 |
| 结果推送 | POST | Webhook notify_url | 结果报文+签名 | 200 ACK | 异步（退避重试） | 50301 |
| 脚本保存 | POST | /api/v1/custom-script | language, content, dependency_manifest, **request_id** | script_id, version | 同步 | 40001/40901 |
| 脚本调试 | POST | /api/v1/custom-script/{id}/debug | id, input_params | trace_id, result_preview | 异步(≤60s) | 40301/50301 |
| 配置保存 | POST | /api/v1/api-config | config_json, form_schema_version | config_id, version | 同步 | 40001/40901 |
| 配置转换 | POST | /api/v1/api-config/parse | config_text / form_schema | 互转结果+错误定位 | 同步 | 40001 |
| 提交审批 | POST | /api/v1/automation/{id}/submit | id, biz_type | flow_record_id | 同步 | 40301 |

### 4.3 OpenAPI 风格示例（需求提交）

```yaml
paths:
  /api/v1/demand:
    post:
      summary: 创建采集需求（幂等）
      security: [ { apiKey: [] }, { signature: [] } ]
      parameters:
        - in: header
          name: X-App-Key
          required: true
          schema: { type: string }
        - in: header
          name: X-Timestamp
          required: true
          schema: { type: integer }        # 毫秒时间戳，防重放
        - in: header
          name: X-Nonce
          required: true
          schema: { type: string }         # 随机串，防重放
        - in: header
          name: X-Signature
          required: true
          schema: { type: string }         # HMAC-SHA256(app_secret, method+path+timestamp+nonce+body)
      requestBody:
        required: true
        content:
          application/json:
            schema:
              type: object
              required: [request_id, demand_name, source_id, field_list, owner]
              properties:
                request_id:  { type: string, description: "幂等键，UUID" }
                demand_name: { type: string }
                source_id:   { type: string }
                field_list:  { type: array, items: { type: object } }
                priority:    { type: integer, minimum: 1, maximum: 5, default: 3 }
                owner:       { type: string }
      responses:
        '200':
          description: 成功或幂等命中（均返回同一结果）
          content:
            application/json:
              example: { code: 0, message: "ok", data: { demand_id: "D202611190001", status: "待审核" } }
        '400':
          example: { code: 40001, message: "参数校验失败", data: null }
        '401':
          example: { code: 40101, message: "鉴权失败", data: null }
        '409':
          example: { code: 40901, message: "重复请求", data: null }
```

**统一约定**：响应三段 `{code, message, data}`；错误码沿用 PRD 6.4（0/40001/40101/40301/40401/40901/42901/50001/50301）；写接口以 `request_id` 幂等（Redis 存储首次结果，TTL 24h）；列表统一 `page/page_size`；签名 HMAC-SHA256 且时间戳+随机串防重放；按 `app_key` 限流/配额，超限返回 42901；下游异常熔断返回 50301。

---

## 5. 非功能性设计

| 维度 | 目标（PRD 基准） | 实现手段 | 验证方式 |
|------|----------------|---------|---------|
| **性能** | 需求登记 ≤1s、结果查询 ≤2s(P95)、连通性 ≤3s；单任务 ≥10 万条；并发调度 ≥100；单源并发 ≥10；AI 解析 ≤10s；百万级异步导出；脚本调试 ≤60s；双视图同步 ≤200ms | 执行器 Worker 水平扩容 + MQ 削峰；结果批量写入（batch)+分区表+覆盖索引；Redis 缓存热点与幂等；异步导出（MinIO 生成文件+下载链接）；AI 超时/缓存/降级；双视图以 config_json 单源+前端 diff 增量渲染 | JMeter 压测 100 并发任务/单任务 10 万条；P95 看板；导出百万级演练；双视图同步时延打点 |
| **可用性** | 整体 ≥99.5%；RTO ≤5min、RPO ≤15min；核心多副本 | 应用/MQ/沙箱无状态多副本 + 健康检查 + 滚动发布；MySQL 主从半同步 + 自动切换（RTO≤5min）；每日全量+每小时增量备份、异地保存 30 天（RPO≤15min）；失败重试 3 次 + DLX 死信 + 熔断限流 + 告警收敛 | 混沌演练（杀副本/断主库）测切换时间；恢复演练；连续 7 天稳定性观察 |
| **安全** | 沙箱隔离、最小权限、凭据不落盘、脱敏、审计 ≥6 个月 | 双运行时独立容器、非 root、cgroups CPU/内存/超时限额、网络白名单(iptables/NetworkPolicy)、workspace-write、seccomp；凭据加密存库 + 运行时环境变量注入不落盘；API Key+签名+JWT+SSO；字段级脱敏与导出审批；全链路 audit_log | 安全测试（越权/注入/逃逸尝试）；非白名单访问拦截告警；审计留存核查 |
| **可扩展性** | 数据源插件化、调度水平扩展、demand_id 松耦合、告警渠道可插拔 | SPI 数据源适配器与告警渠道策略；Quartz 集群 + Worker 按队列扩容；模块间事件解耦；AI 插件化替换 | 新增一种数据源/告警渠道不改主干的回归验证；压测扩容前后吞吐 |

### 5.1 数据流转与存储概要（详细建模交数据工程师）

| 存储 | 分工 | 选型要点 |
|------|------|---------|
| MySQL 业务库 | collect_demand、data_source、collect_job、权限/审批/质量规则/脱敏/元数据/血缘/审计、custom_script、api_collect_config 等主数据 | InnoDB，demand_id/source_id/job_id 建索引；JSON 字段用 MySQL 8 JSON 类型 |
| MySQL 结果库 | collect_result、job_exec_log、quality_result、script_debug_log 等高并发写入数据 | **与业务库物理分离**；按 collect_time 时间分区；data_md5 去重；定期归档冷数据到 MinIO |
| Redis | 会话、热点缓存、分布式锁、限流计数、幂等键、数据源健康态 | 键前缀按模块隔离；设 TTL；避免大 key |
| RabbitMQ | 任务队列、执行结果、告警事件、Webhook 重试 | 按 数据源/优先级 分队列；DLX 死信；延迟队列做退避 |
| MinIO | 原始文件、归档数据、百万级导出数据集、脚本依赖包缓存 | 桶按环境/用途隔离；S3 兼容便于云迁移 |
| 向量知识库 | 智能体技能/提示词/历史案例检索（FR-05） | 【待确认】V1.2 是否必须独立向量库；可先用 MySQL 存元数据 + 轻量向量方案，规模上来再引入 |

> 数据保留：结果在线 12 个月（可按 demand 覆盖），冷数据归档 MinIO；审计日志 ≥6 个月单独备份，不随业务数据清理（PRD 7.7/8.4）。

---

## 6. 部署架构（私有化兼容 + 云上可迁移）

### 6.1 同构部署思路

**唯一交付单元 = OCI 容器镜像**；编排层做薄适配：

- **私有化（默认）**：Docker Compose 编排全部组件（网关、sdp-back、Worker、AI、沙箱、MySQL、Redis、RabbitMQ、MinIO、监控），单机/多机均可，2-3 人交付运维简单；宿主开放必要端口、启用 TLS。
- **云上（可迁移）**：同一组镜像用**标准 Helm Chart** 部署到任意 K8s 发行版（只用标准 API：Deployment/Service/Ingress/PVC/HPA），不依赖某云专有 CRD；MinIO 可切云 S3，MySQL 可切云RDS，镜像推公有/私有镜像仓库。
- **一致性保障**：配置全部外置（环境变量/ConfigMap/Secret），机密用 Secret 注入；12-Factor；镜像一次构建多环境部署；开发/测试/预发/生产四套环境隔离。

### 6.2 容器编排要点

| 组件 | 私有化形态 | 云上形态 | 扩容 |
|------|-----------|---------|------|
| 接入层+业务层 | Compose 服务，2 副本 | Deployment 2+ 副本 + Ingress | HPA by CPU/QPS |
| Worker | Compose 服务 ×N | Deployment + HPA by MQ 积压 | 按队列长度弹性 |
| AI Agent | 独立容器（Node 24，≥4GB，锁版本，端口 3080） | 独立 Deployment + 资源限制 | 副本固定/按负载 |
| 沙箱执行器 | 独立容器（Python3/Node），非 root、seccomp、网络白名单 | 独立 Deployment + NetworkPolicy + resource limits | 按调试/执行并发扩 |
| 数据层 | Compose 有状态服务 + 本地卷备份 | 标准 StatefulSet/PVC 或云托管服务 | 主从/集群 |

> 沙箱网络白名单：私有化用宿主 iptables/独立网桥，云上用 NetworkPolicy；两者目标一致——沙箱只能访问 data_source 登记的白名单地址。

### 6.3 发布与回滚

代码评审+自动化测试通过 → 测试环境 → 预发回归/性能抽检 → 生产灰度（按流量比例）→ 观察指标后全量；DB 变更用 Flyway 版本化，异常按预案回滚（PRD 8.3）。

---

## 7. 演进路径与风险

| 触发条件 | 演进动作 | 成本估计 |
|----------|---------|---------|
| 数据源类型增多、单模块需独立发布 | 按边界拆出 M7 自动化采集 / M8 调度 为独立服务（沿既有进程边界平滑拆分） | 中（引入注册/配置中心，+2-4 周） |
| 团队扩至 >6 人、领域边界稳定 | 模块化单体进一步拆微服务 | 高（分布式事务/治理，需专门规划） |
| 下游要求消息订阅（PRD 11.2） | 增量引入 Kafka 做数据流出，与 RabbitMQ 分工 | 中（+1 个组件运维） |
| 需要准实时/CDC（PRD 11.3） | 接入 CDC（Debezium）+ 流处理 | 高 |
| AI 调用量大/成本高 | 独立向量库 + 模型路由网关 + 结果缓存强化 | 中 |
| 合规要求强化（密钥托管） | 引入 Vault/KMS 集中密钥管理 | 中 |
| 数据量激增 | 结果库分区细化 + 冷热分层 + 归档到对象存储/湖仓 | 中 |

**架构风险**：DeepSeek Harness 预览版不兼容变更（锁版本+独立隔离）；双运行时沙箱逃逸（多层隔离+定期安全测试）；配置双视图不一致（config_json 单源+一致性测试）；定时集中触发资源抢占（错峰+限流）；数据源结构变更致映射失效（版本回滚+告警）。

---

## 8. 成本估算（架构视角复核）

### 8.1 PRD 基准（沿用）

研发人力 38-70K（21 周）、基础设施 14-23K/年、大模型 3-8K/年，首年 55-101K（30 数据源、≤200GB、含 FR-12）。

### 8.2 架构视角复核与假设前提

**假设前提**：2 名全栈工程师为主（峰值 3 人）；21 周≈42 人周≈9.7 人月；数据源 ≤30、存储 ≤200GB、并发调度 ≤100、AI 为旁路轻负载；私有化部署为主。

- **基础设施**：本方案组件（MySQL 主从、Redis、RabbitMQ、MinIO、网关、2 副本应用、AI 节点、沙箱节点）与 PRD 8.1 资源清单基本吻合，14-23K/年区间**合理**；容器化不额外显著增加成本。
- **大模型**：AI 为旁路 + Token 配额 + 缓存 + 分级路由，3-8K/年**可控**，上限取决于实际调用量【待确认】。
- **研发人力口径【待确认】**：PRD 的 38-70K"按 21 周估算"若指内部结算/外包服务差价口径则成立；**若按市场化人力成本（约 X/人月），2 人×21 周通常显著高于该区间**。建议明确该数字是否含人力工资，避免预算口径偏差。
- **组件运维隐性成本**：本方案已刻意压缩组件数（单体+3 进程、RabbitMQ 而非 Kafka、Loki 而非 ELK、Compose/标准 Helm），是对 2-3 人小队人力成本的关键保护；任何新增中间件都应评估"是否需要 +1 名运维人力"。

> 结论：在 PRD 口径下首年 55-101K 可覆盖；从架构角度，**组件预算与人力预算必须联动评估**，且需先确认人力成本口径。

---

## 9. 架构风险与待确认

| # | 待确认项 | 影响 | 建议 |
|---|---------|------|------|
| 1 | 最终部署形态（私有化 / 云 / 混合）与 K8s 版本/发行版【待确认】 | 影响网关、存储、编排细节 | 先用 Compose 交付私有化，云上仅用标准 Helm API |
| 2 | 企业 SSO 协议（OAuth2.0 / SAML）与 IdP【待确认】 | 影响 M3 对接方式 | 用 Spring Security 抽象，协议可插拔 |
| 3 | 首发数据源类型优先级（DB/API/文件/网页）【待确认】 | 影响适配器开发排期 | 建议首发 DB+API，网页类后置 |
| 4 | 是否 V1.2 必须独立向量知识库【待确认】 | 影响组件数与成本 | 先用轻量方案，规模上来再引入 |
| 5 | AI 模型选型与 Token 预算上限【待确认】 | 影响成本与降级策略 | 走兼容 OpenAI 协议，不绑定单一厂商 |
| 6 | 并发/数据量真实峰值【待确认】 | 影响扩容阈值与存储设计 | 以 PRD 7.1 为设计基准，上线后压测校准 |
| 7 | 研发人力成本口径【待确认】 | 影响预算准确性 | 明确是否含人力工资 |
| 8 | DeepSeek Harness 预览版升级节奏【待确认】 | 兼容性风险 | 锁版本，独立容器隔离，升级走回归 |

---

## 10. 与需求侧（Phase1 场景定义）对齐补充

> 本节为收到产品专家许可研的裁剪结论后新增，固化协作共识，供 Phase4 汇编使用。

### 10.1 公共能力底座：6 个汇合点只建一套

需求侧明确 FR-05 AI 与 FR-12 自动化采集共用同一套准入/沙箱/调度/入库/审计机制（PRD 4.12.1）。架构侧映射如下，**只建一套，两类链路复用**：

| 汇合点 | 统一承载组件/模块 | 统一数据载体 | 复用方式 |
|--------|------------------|-------------|---------|
| 沙箱执行 | SB 沙箱执行器（Python3 + Node 双运行时容器） | script_debug_log / job_exec_log.trace_id | AI 生成脚本、用户自定义脚本、API 配置三者进同一沙箱执行器；调试沙箱与运行时沙箱是同一组件的不同启动策略（禁外网 vs 白名单），非两套实现 |
| 字段映射 FR-02 | M1 需求与映射 | field_mapping（demand_id 关联） | AI 生成映射、人工配置映射、API 响应映射统一写入同一映射表 |
| 调度 FR-03 | M8 调度中心 | collect_job（demand_id 关联） | 三类来源任务统一由 Quartz 触发 + 自研 DAG |
| 入库 FR-02 | WK 采集执行器 | collect_result（demand_id/job_id/batch_no/data_md5） | 统一清洗→质量→脱敏→批量入库 |
| 审计 FR-08/11 | M2 合规 + audit_log | audit_log（biz_id 关联） | 统一埋点，以 exec_type 区分来源 |
| 人工在环审批 FR-11 | M3 权限与审批 | approval_flow / approval_record | 统一审批门禁，AI 脚本准入与自定义脚本准入走同一审批框架 |

`exec_type`（ai_generated / custom_script / api_config / manual）是区分来源的唯一标签，job_exec_log 已含该字段——**MVP 即落库**，为迭代三/四预留。

### 10.2 MVP 执行环境澄清（重要，回应沙箱接口位）

PRD 3.3 步骤 5 提到"脚本在沙箱执行"，而需求侧 MVP（迭代一）不含沙箱、只预留接口位。架构结论：**MVP 主链路采用"配置式内置连接器"执行**——DB 直连查询 / HTTP 接口按配置解析 / 文件解析，由 WK 内置执行，`exec_type=manual`，**不执行用户自定义代码，故 MVP 无需沙箱即可跑通闭环**。SB 沙箱执行器设计为 WK 的一个可插拔执行策略（Strategy）：迭代三随 FR-05 启用（AI 生成脚本），迭代四随 FR-12 扩展双运行时——既守住 MVP 不含沙箱的裁剪，又保证公共底座只有一套。

【待确认】MVP 首发数据源类型（建议 DB + API，见第 9 节 #3）。

### 10.3 部署形态下 RTO/RPO 达标路径与验收口径澄清（回应 A-03）

| 形态 | 高可用与切换手段 | RTO | RPO | 关键要点 |
|------|----------------|-----|-----|---------|
| 私有化 | MySQL 主从半同步 + Keepalived/MHA/Orchestrator 自动切换；应用无状态多副本 | ≤5min（**依赖自动切换工具**，纯人工切换不满足） | ≤15min（**依赖主从准实时同步 + binlog 持续复制**） | ⚠️ 仅"每日全量 + 每小时增量备份"最坏 RPO 约 1 小时，达不到 15min；必须启用准实时复制 |
| 云上 | 云 RDS 主备多可用区自动故障切换 | 通常 <5min（依云厂商 SLA【待确认】） | 接近 0（跨 AZ 同步复制） | 应用层标准 K8s 编排自愈 |

**给需求侧的建议**：验收项 A-03 的 RPO≤15min 应补充前提"启用主从准实时同步 / 云 RDS 多可用区"，否则单靠备份策略不达标。最终部署形态仍【待确认】（见第 9 节 #1）。

### 10.4 其余对齐确认

- 合规硬门禁（授权校验 / 脱敏 / 审计）进 Must 最小集——M2/M3 已覆盖，一致。
- 8 角色 RBAC、功能与数据权限分离——M3 已覆盖，一致。
- AI 底座预览版高不确定、MVP 不依赖 AI——架构已将 AI 设为可降级旁路 + 锁版本 + 独立容器，一致。
- 工期：需求侧估算 24-32 周 vs PRD 21 周，与本文第 8 节口径一致，【待确认】需 team-lead / 业务方裁定。

---

*本方案为总体架构与选型，详细数据建模交数据建模工程师、智能体编排细节交智能体工程师、前后端详细设计与部署运维细化在 Phase 2/3 展开。*
