# 数据采集平台 V1.2 — Phase2 后端服务设计方案

> 输出人：后端服务工程师 程不宕 ｜ 阶段：Phase 2 专项设计
> 依据：《数据采集平台需求规格说明书 V1.2》全文 + Phase1 总体架构方案（梁承宇）+ Phase1 场景定义与 MVP 范围（许可研）
> 范围声明：本文只做后端服务设计（服务内部结构、领域逻辑、调度异步、API 实现、鉴权权限、外部集成、幂等事务、可观测）。不重复总体架构选型、不写用户故事、不写详细表结构（数据工程师负责）。不确定处以【待确认】标注，不编造。

---

## 0. 一句话后端定位与设计原则

**定位**：以 `demand_id` 为唯一业务主轴、以「模块化单体 `sdp-back` 承载 M1~M8 + 独立进程 WK/AI/SB」为运行时形态，把采集主链路固化为「状态机驱动 + 事务事件 + MQ 削峰 + 幂等兜底」的确定性流水线——**主干确定性优先（能本地事务就不分布式），旁路隔离降级（外部依赖全部关进防腐层），一切可追溯（trace_id + demand_id 双主线）**。

**后端设计原则（按优先级）**：

1. **进程内优先、跨进程才上 MQ**：M1~M8 同属一个单体进程，模块间同步调用走进程内接口（依赖倒置），只有跨进程（→WK/AI/SB）或需要削峰/异步/解耦时才发 MQ，避免把简单调用复杂化。
2. **确定性与幂等兜底**：所有写操作、MQ 消费、Webhook 推送都以幂等键收口；外部调用的"不确定结果"一律通过幂等 + 对账收敛为确定结果。
3. **事务边界最小化**：本地事务只包住强一致的几步，跨模块一致性用 `@TransactionalEventListener(AFTER_COMMIT)` + MQ 达成最终一致，禁止跨模块长事务与数据库直连对方表。
4. **外部依赖零裸调用**：AI、沙箱、MinIO、数据源、下游 Webhook、告警渠道全部经防腐层（Integration 层），强制超时 + 重试上限 + 熔断 + 降级。
5. **安全默认**：凭据运行时注入不落盘、敏感字段按角色脱敏出参、越权在查询侧拦截（数据权限下沉到 SQL）、审批以 AOP 门禁统一声明。
6. **演进点预埋**：`exec_type` 区分来源、策略/SPI 接口预留 AI(FR-05) 与自动化采集(FR-12) 的接入位，MVP 不实现但接口先定义。

---

## 1. 服务 / 模块内部结构

### 1.1 运行时服务清单

| 服务 / 进程 | 职责 | 依赖 | 技术栈 | 扩展方式 |
|------|------|------|--------|---------|
| `sdp-gateway` | 统一鉴权(JWT/签名)、路由、限流、熔断、审计埋点 | Redis、M6 | Spring Cloud Gateway(WebFlux) | 多副本，无状态 |
| `sdp-back`（模块化单体） | M1~M8 业务逻辑与编排，`demand_id` 主线 | MySQL/Redis/MQ/MinIO | Spring Boot 3 + MyBatis-Plus | 多副本，无状态 |
| `sdp-worker`（独立进程×N） | 采集执行、清洗、质量校验、脱敏、批量入库、断点续传 | MQ、M1/M2/M4、SB、MinIO | Spring Boot 3 + 批量写入 | 按 MQ 积压水平扩容 |
| `sdp-ai`（独立进程） | 需求解析、脚本/映射生成、结果结构化、人工在环 | M1/M8、DeepSeek Harness、SB | Node 24 + DeepSeek Harness | 固定副本/按负载 |
| `sdp-sandbox`（独立容器） | 调试沙箱 + 运行时沙箱，脚本隔离执行 | M2 白名单、凭据注入 | Python3 容器 + Node24 容器 | 按调试/执行并发扩 |

> 与 Phase1 架构完全一致：主干 `sdp-back` 求稳，旁路 WK/AI/SB 求活；本文仅细化其后端内部结构，不推翻选型。

### 1.2 `sdp-back` 分层与包结构

采用「**按模块垂直切分 + 模块内四层水平分层**」的包结构。每个模块内部严格 Controller → Application → Domain → Infrastructure，依赖方向单向向下，模块间只通过 `api` 包接口或领域事件交互。

```
com.company.sdp
├── common/                         # 共享内核 Shared Kernel（只放 ID/枚举/DTO/异常，无业务逻辑）
│   ├── id/                         # IdGenerator: demandId()/jobId()/traceId()/batchNo()
│   ├── constant/                   # DemandStatus/ExecStatus/ExecType/ErrorCode/SourceType 枚举
│   ├── dto/                        # 跨模块公共 DTO（PageQuery/PageResult/R<T>）
│   └── exception/                  # BizException + ErrorCode 映射
├── config/                         # 全局配置（MyBatis-Plus 分页插件、数据权限插件、线程池、Resilience4j）
├── security/                       # M3 横切：Spring Security、JWT、权限注解、数据权限拦截器
├── module/
│   ├── m1demand/                   # FR-01/FR-02 需求与映射
│   │   ├── controller/             # DemandController（站内）
│   │   ├── application/            # DemandAppService / FieldMappingAppService（用例编排、事务边界）
│   │   ├── domain/                 # Demand 实体、DemandStatusMachine、ResultSchema、FieldMapping 值对象
│   │   │   └── event/              # DemandApprovedEvent / DemandCreatedEvent
│   │   ├── infrastructure/         # DemandMapper / FieldMappingMapper / ResultSchemaMapper
│   │   └── api/                    # DemandApi（进程内接口，供 M8/M6/AI 调用）
│   ├── m2source/                   # FR-07/FR-08 数据源与合规
│   │   ├── application/            # SourceAppService / ComplianceAppService / DesensitizeService
│   │   ├── domain/                 # DataSource、AuthBasis、DesensitizeRule、Classification
│   │   ├── infrastructure/         # SourceMapper、CredentialCipher、HealthCache(Redis)
│   │   └── api/                    # SourceApi.checkAuthorization() / DesensitizeApi.mask()
│   ├── m3auth/                     # FR-04/FR-11 权限与审批
│   │   ├── application/            # AuthAppService / ApprovalAppService
│   │   ├── domain/                 # Role/Permission、ApprovalFlow、ApprovalRecord
│   │   ├── infrastructure/         # UserMapper/RoleMapper/ApprovalMapper
│   │   └── api/                    # ApprovalApi.isApproved(bizType,bizId)
│   ├── m4quality/                  # FR-09 质量治理
│   │   ├── application/            # QualityAppService（异步订阅入库事件评分）
│   │   ├── domain/                 # QualityRule、QualityScore、Lineage
│   │   └── infrastructure/         # QualityMapper
│   ├── m5monitor/                  # FR-10 监控告警
│   │   ├── application/            # AlertAppService（订阅事件→规则匹配→收敛→通知）
│   │   └── infrastructure/         # AlertMapper
│   ├── m6openapi/                  # FR-06 开放 API
│   │   ├── controller/             # OpenDemandController / OpenJobController / OpenResultController / WebhookController
│   │   ├── application/            # OpenApiAppService（只调 M1/M8/M2 只读 api）
│   │   └── infrastructure/         # ApiCredentialMapper、SignatureVerifier、RateLimiter、IdempotentStore
│   ├── m7automation/               # FR-12 配置侧
│   │   ├── controller/             # CustomScriptController / ApiConfigController
│   │   ├── application/            # ScriptAppService / ApiConfigAppService / DualViewConvertService
│   │   ├── domain/                 # Script(content_hash)、ApiConfig(config_json 唯一源)
│   │   └── infrastructure/         # ScriptMapper/ApiConfigMapper/SandboxClient
│   └── m8schedule/                 # FR-03 调度中心
│       ├── application/            # ScheduleAppService / DagOrchestrator
│       ├── domain/                 # DagGraph、TopoSort、JobConfig、QuartzJobAdapter
│       ├── infrastructure/         # JobMapper、QuartzScheduler、JobPublisher(MQ)
│       └── api/                    # ScheduleApi.getDemandConfig() / triggerJob()
├── integration/                    # 防腐层（对外依赖的唯一出口）
│   ├── mq/                         # JobPublisher / EventPublisher / 各 Consumer
│   ├── ai/                         # AiClient（→ sdp-ai，超时/降级/配额）
│   ├── sandbox/                    # SandboxClient（→ sdp-sandbox）
│   ├── storage/                    # MinioClient（原始文件/归档/导出）
│   ├── datasource/                 # spi.DataSourceAdapter + 实现（DB/API/FILE/WEB）
│   └── notify/                     # spi.Notifier + 实现（Email/SMS/IM/Webhook）
└── SdpApplication.java
```

**`sdp-worker` 独立包结构**（与 `sdp-back` 同构，专注执行侧）：

```
com.company.sdp.worker
├── consumer/                       # CollectJobConsumer（MQ 消费 + 手动 ACK）
├── pipeline/                       # 执行流水线：FetchStage → CleanStage → QualityStage → DesensitizeStage → PersistStage
├── watermark/                      # WatermarkStore（断点续传/增量水位）
├── dedup/                          # DataMd5Deduplicator（Redis Bloom + DB 唯一索引兜底）
├── client/                         # SandboxClient / MinioClient / EventPublisher（复用 integration 约定）
└── WorkerApplication.java
```

### 1.3 模块间调用规约（进程内接口 vs 领域事件）

| 交互类型 | 适用场景 | 实现机制 | 纪律 |
|---------|---------|---------|------|
| **进程内同步接口** | 强一致、即时返回：M1→M2 授权校验、M8→M1 取配置、M3→各模块审批门禁、M6→M1/M8/M2 只读转发 | 各模块 `api` 包定义 interface（依赖倒置），调用方注入接口，Spring 注入实现；入参出参只用 `common.dto` | 禁止注入对方 `mapper`/`domain`；接口以 "Api" 后缀命名，方法名表达业务语义 |
| **进程内领域事件** | 同进程内跨模块、非即时：`DemandApprovedEvent`、`DemandCreatedEvent` | Spring `ApplicationEventPublisher` + `@TransactionalEventListener(phase=AFTER_COMMIT)` | 事件只携带 ID + 轻量快照，不携带大对象；监听器失败不回滚主事务，落补偿表 |
| **跨进程 MQ 事件** | 削峰/异步/跨进程/需重试：任务投递、执行结果、告警、Webhook | RabbitMQ（见第 3 章），消息头带 `trace_id`/`demand_id`/`job_id` | 消费端一律幂等 + 手动 ACK；生产端用事务事件 AFTER_COMMIT 发，避免"事务未提交消息已发" |

**依赖方向纪律**（对齐 Phase1）：M1~M8 只能单向依赖基础模块 M2/M3 与 `common`；M4/M5 通过事件订阅感知 M1/M8，不反向调用；M6 只读依赖 M1/M8/M2；`integration` 依赖 `common` 与各模块 `api`，各模块不得反向依赖 `integration` 具体实现（只依赖其 SPI 接口）。**禁止任何形式的循环依赖**，构建期用 ArchUnit 加一条断言守门。

```java
// ArchUnit 守门示例（放测试目录，循环/反向依赖直接让构建失败）
@ArchTest
static final ArchRule no_cyclic_module_dependency =
    slices().matching("com.company.sdp.module.(*)..").should().beFreeOfCycles();

@ArchTest
static final ArchRule modules_only_depend_on_common_and_base_modules =
    classes().that().resideInAPackage("..module..")
        .should().onlyDependOnClassesThat()
        .resideInAnyPackage("..common..", "..module.m2source..", "..module.m3auth..", "..integration..", "java..", "org.springframework..");
```

---

## 2. 核心领域逻辑实现要点

### 2.1 需求状态机（PRD 4.1.4）

**状态集**：`NEW(新建)` / `PENDING(待审核)` / `EFFECTIVE(已生效)` / `COLLECTING(采集中)` / `DONE(已完成)` / `REJECTED(已驳回)` / `ARCHIVED(已归档)`。

**转换矩阵**（唯一合法来源，代码即配置）：

| 当前状态 | 触发动作 | 目标状态 | 前置守卫（Guard） |
|---------|---------|---------|-----------------|
| NEW | submit | PENDING | 必填齐全 + 数据源已登记 + **授权依据齐全**（M2 硬门禁） |
| PENDING | approve | EFFECTIVE | 审批通过（`ApprovalApi.isApproved("demand", demandId)`）+ 审批人有权 |
| PENDING | reject | REJECTED | 驳回意见非空 |
| EFFECTIVE | create_job / first_run | COLLECTING | 存在已启用任务且首次执行投递成功 |
| COLLECTING | finish | DONE | 最近一次批次结果成功入库 |
| DONE / REJECTED | archive | ARCHIVED | 无运行中任务（M8 停用后） |

**实现**：不自研重型状态机框架（2-3 人小队维护成本高），用「枚举 + 显式转换表 + 领域方法」的轻量状态机，转换集中在 `DemandStatusMachine`，任何状态变更只能经它；非法流转抛 `BizException(40901)`。

```java
public enum DemandStatusMachine {
    // 三元组：from, action, to；守卫单独注册
    NEW("submit", PENDING),
    PENDING("approve", EFFECTIVE),
    PENDING("reject", REJECTED),
    EFFECTIVE("create_job", COLLECTING),
    COLLECTING("finish", DONE),
    DONE("archive", ARCHIVED),
    REJECTED("archive", ARCHIVED);

    // 领域方法：唯一状态变更入口，强一致事务内调用
    public static Demand transition(Demand demand, String action, GuardContext ctx) {
        DemandStatus target = TRANSITIONS.get(demand.getStatus(), action);   // 查表，非法→null
        if (target == null) throw new BizException(ErrorCode.ILLEGAL_STATE_TRANSITION); // 40901
        GUARDS.get(target).check(demand, ctx);                              // 守卫：授权/审批/任务状态
        demand.setStatus(target);                                            // 记录流转日志（audit_log）
        AuditUtil.record(ctx.getUserId(), "demand", demand.getDemandId(), action, demand.getStatus());
        return demand;
    }
}
```

> 要点：状态流转、审批记录、audit_log 在同一本地事务内完成；`EFFECTIVE→COLLECTING` 由"任务首次投递成功"事件触发而非人工点击，避免状态与实际执行脱节。

### 2.2 审批门禁 AOP（FR-11）

把"是否审批通过"从各业务模块中抽离为声明式注解，业务方法只声明不实现，统一由 M3 切面拦截。

```java
// 注解：标注在需要审批门禁的方法上
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface NeedApproval {
    String bizType();                 // demand / custom_script / api_config / export / ...
    String bizIdExpr();               // SpEL，如 "#dto.demandId"，用于取业务ID
    boolean highRisk() default false; // 高危操作强制二次确认
}

// 切面
@Aspect
@Component
public class ApprovalGateAspect {
    @Around("@annotation(needApproval)")
    public Object check(ProceedingJoinPoint pjp, NeedApproval needApproval) throws Throwable {
        String bizId = spelEval(needApproval.bizIdExpr(), pjp);
        boolean approved = approvalApi.isApproved(needApproval.bizType(), bizId); // 进程内调 M3
        if (!approved) throw new BizException(ErrorCode.NOT_APPROVED);            // 40301
        if (needApproval.highRisk() && !approvalApi.hasSecondConfirm(bizId))
            throw new BizException(ErrorCode.NEED_SECOND_CONFIRM);                // 40301
        return pjp.proceed();
    }
}
```

**落点**：`创建正式任务`（demand/script/config 生效校验）、`数据导出`、`权限申请生效`、`数据出境` 均挂该注解，满足 PRD 4.11.3 审批场景。MVP 先启用"需求生效 + 脚本准入"两类，其余随模块启用。

### 2.3 字段映射与清洗（FR-02）

`FieldMappingEngine` 按 `field_mapping` 规则逐字段执行，顺序固定为 **取值 → 转换(transform) → 校验(validate) → 默认值(default)**；校验命中按 `action` 分流。

```
source_field 取值（支持 JSONPath / XPath / 列名）
   → transform_rule（去空格/日期格式化/单位换算/枚举翻译）
   → validate_rule（非空/正则/枚举范围）
        ├─ pass → 写入 result_field
        ├─ fail + action=告警  → 写入 + 记录质量告警
        ├─ fail + action=隔离  → 送入异常暂存区（不入库）
        └─ fail + action=阻断  → 中止该批次，触发重试/补偿
   → 空值 + default_value 填默认
```

- 映射规则按 `demand_id` 加载并缓存到 Redis（变更主动失效），避免每条数据查库。
- `biz_meaning` 沉淀到元数据（M4），供血缘与下游理解。
- 结果结构统一为 `result_data(JSON)` + 扁平化标准列，兼顾灵活查询与索引。

### 2.4 增量水位线与断点续传（FR-02 / 3.4）

**水位线（watermark）**：每任务按数据源类型记录上次采集位点（时间戳 / 自增主键 / 游标），存 `watermark_store`（数据源类型不同位点格式不同，用字符串 + 类型标记）。

```java
// 增量拉取伪代码
Watermark wm = watermarkStore.load(jobId, demandId);          // 读上个批次水位
Page<T> page = dataSourceAdapter.fetchIncremental(wm, batchSize); // SPI 按类型增量拉
while (page.hasNext()) {
    List<ResultRow> rows = pipeline.process(page.getRows());   // 清洗→质量→脱敏
    dedupAndPersist(rows, demandId, jobId, batchNo);           // data_md5 去重 + 批量入库
    wm = Watermark.from(page.getLastRow());                    // 推进水位
    watermarkStore.save(jobId, batchNo, wm);                   // 每页落一次，缩小重跑范围
    page = dataSourceAdapter.fetchIncremental(wm, batchSize);
}
// 断点续传：进程中断后重启，load 已提交的最高水位，从该位点继续；batch_no 相同则靠幂等跳过已入库行
```

- **关键纪律**：水位推进与结果入库需在**同一批次事务**内提交（或水位以"已入库最大位点"回算），杜绝"水位前进但数据没入库"导致丢数。
- **断点续传**：WK 启动时扫描 `exec_status=INTERRUPTED/RUNNING(超时)` 的执行记录，按其 `batch_no + watermark` 续跑；依赖 data_md5 幂等保证不重。
- **自适应降速**：命中目标限流（429/响应变慢）时，按响应码与耗时动态调整 `min_interval` 与并发，回写 Redis 供本数据源所有任务共享。

### 2.5 `data_md5` 去重

- 对每行按 `demand_id + 业务主键字段集` 规范化（排序、去空白、统一精度）后计算 MD5，写入 `collect_result.data_md5`。
- 两级去重：① **Redis Bloom Filter**（`bf:dedup:{demandId}`，10 万级低内存快速判重，误判率可接受因为有二级）；② **数据库唯一索引 `(demand_id, data_md5)`** 兜底，`INSERT ... ON DUPLICATE KEY UPDATE` 幂等吸收误判与并发重复。
- 去重范围按 `demand_id` 隔离（同一数据在不同需求下应各自保留）。【待确认：是否存在跨需求全局去重诉求，若有需调整键维度】

### 2.6 DAG 依赖编排（FR-03，拓扑排序）

`depends_on` 解析为有向图，用 Kahn 算法拓扑排序，检测环；每轮只把"入度为 0 且上游已在本轮成功完成"的任务投递 MQ。

```java
public class DagOrchestrator {
    public List<JobConfig> readyJobs(List<JobConfig> jobs, Set<String> finishedThisRound) {
        Map<String, List<String>> graph = buildGraph(jobs);        // jobId -> 依赖它的下游
        Map<String, Integer> indegree = calcIndegree(jobs);
        if (hasCycle(indegree, graph)) throw new BizException(ErrorCode.DAG_CYCLE); // 40001
        // 入度为0：无 depends_on，或 depends_on 全部在 finishedThisRound
        return jobs.stream()
            .filter(j -> j.getDependsOn().isEmpty()
                      || finishedThisRound.containsAll(j.getDependsOn()))
            .filter(j -> indegree.get(j.getJobId()) == 0)
            .toList();
    }
}
```

- 调度周期到点 → 取该批任务构图 → 拓扑分层 → 逐层投递 MQ → 消费 `ExecutionCompletedEvent` 更新 `finishedThisRound` → 触发下一层。
- 上游失败/进死信 → 下游不触发并标记 `BLOCKED`，发告警（PRD 4.3.2 "上游未完成时下游不触发"）。
- DAG 编排器自研轻量实现（Phase1 决策），不引第三方工作流引擎。

### 2.7 错峰与并发控制（FR-03 / 4.7）

- **调度错峰**：Quartz 触发时刻按 `job_id` hash 加一个随机偏移（如 0~60s），分散集中触发，避免整点资源抢占。
- **单数据源并发上限**：Redis 信号量 `semaphore:source:{sourceId}`（Lua 原子获取/释放），`concurrency` 为容量；获取不到则消息 `basic.reject(requeue=true)` 短暂回队或进延迟队列等待。
- **最小访问间隔**：Redis 分布式锁 + `last_access:{sourceId}` 时间戳，两次访问间隔不足 `min_interval` 则等待/延迟重投；与自适应降速共用该 Key。
- **配额限流**：`rate_limit`（每秒最大请求数）用 Redis 令牌桶按 `sourceId` 控制，和开放 API 的 `app_key` 限流是两套独立维度。

---

## 3. 任务调度与异步

### 3.1 Quartz 集群配置（JDBC 存储 + 防重复触发）

```yaml
spring:
  quartz:
    job-store-type: jdbc          # JDBC 存储，集群共享 QRTZ_* 表（Flyway 初始化 9 张官方表）
    jdbc:
      initialize-schema: never    # 由 Flyway 管理，避免 Quartz 与 Flyway 双初始化冲突
    properties:
      org.quartz.scheduler.instanceName: SdpScheduler
      org.quartz.scheduler.instanceId: AUTO                 # 集群节点唯一标识自动生成
      org.quartz.jobStore.isClustered: true                  # 集群模式
      org.quartz.jobStore.clusterCheckinInterval: 20000
      org.quartz.jobStore.acquireTriggersWithinLock: true    # 取触发器持锁，防重复触发
      org.quartz.jobStore.txIsolationLevelSerializable: false
      org.quartz.threadPool.threadCount: 20                  # 支撑并发调度≥100 的触发密度
```

**防重复触发**：集群模式基于数据库行锁，同一 Trigger 同一时刻只被一个节点获取；`acquireTriggersWithinLock=true` 进一步消除并发窗口。**增加二次防重**：触发器落地时以 `job_id + fire_time` 在 Redis `SETNX` 一道幂等锁，双保险杜绝极端情况下的重复执行（对齐"并发调度≥100"下的稳定性）。

**职责边界**：Quartz 只负责"到点触发"，触发后 `QuartzJobAdapter` 只做一件事——经 DAG 就绪判定后 `JobPublisher.publish(job_id, demand_id, batch_no, trace_id)` 投递 MQ，**绝不直调 Worker**。misfire 策略用 `MISFIRE_INSTRUCTION_DO_NOTHING`（错过就等下次，不补爆）。

### 3.2 RabbitMQ 队列 / 交换机设计

| 类型 | 名称 | 用途 | 路由键 |
|------|------|------|--------|
| Direct Exchange | `sdp.job.exchange` | 采集任务分发 | `job.collect.{sourceType}` |
| Queue | `sdp.job.collect.{sourceType}` | 按数据源类型分队列（DB/API/FILE/WEB），Worker 按类型订阅 | — |
| Direct Exchange | `sdp.retry.exchange` | 重试/延迟 | `retry.{n}` / `webhook.retry` |
| Queue | `sdp.job.retry` + `sdp.webhook.retry` | 失败重试（延迟退避） | — |
| DLX | `sdp.dlx.exchange` | 死信交换机 | `dlx.job` / `dlx.webhook` |
| Queue | `sdp.job.dlq` / `sdp.webhook.dlq` | 死信队列（超限），人工重跑/转人工 | — |
| Topic Exchange | `sdp.event.exchange` | 领域事件（执行结果/告警/质量） | `event.exec.*` / `event.alert.*` / `event.quality.*` |
| Queue | `sdp.event.monitor` / `sdp.event.quality` / `sdp.event.webhook` | 各订阅者 | — |

- **按 `sourceType` 分队列**：不同类型 Worker 可独立扩容、隔离故障（如网页类抓取慢不拖累 DB 类）。
- 消息统一头：`trace_id`、`demand_id`、`job_id`、`batch_no`、`exec_type`、`x-retry-count`。
- 消息体只放"执行参数引用"（ID + watermark + 关键参数），不放大对象，Worker 按需回查 M1 配置。

### 3.3 失败重试 3 次 + DLX 死信 + 延迟退避

```
Worker 执行失败
   → 读取消息头 x-retry-count（首次为0）
   → count < retry_times(默认3)：count+1，投递 sdp.retry.exchange，延迟 = retry_interval × 2^(count-1)
        （指数退避：如 2s/4s/8s），路由回原 sdp.job.collect.{type}
   → count ≥ retry_times：投递 sdp.dlx.exchange → sdp.job.dlq
        → M5 告警 + 落库，进入人工重跑列表
```

**延迟实现选型**：优先用 `rabbitmq_delayed_message_exchange` 插件（`x-delayed-message`），避免 TTL+DLX 方案的**队头阻塞**（早到短 TTL 消息被队头长 TTL 消息卡住）。【待确认：私有化/云上 RabbitMQ 是否允许安装该插件；若不允许，退化为"每个退避档位一个 TTL 队列 + DLX"方案】

**幂等消费**：Worker 消费前用 `job_id + batch_no + trace_id` 在 Redis SETNX 消费锁（TTL 略大于最大执行时长），业务成功后手动 `basicAck`；失败/超时 `basicNack` 触发重试。跨进程重复投递由消费锁 + data_md5 双层吸收。

### 3.4 回调 Webhook 退避重试

任务完成后 `EventPublisher` 投递 `webhook.notify` 消息 → Webhook 消费者签名 POST 到 `notify_url`：

- 成功（2xx）→ ACK 完成。
- 失败（非 2xx / 超时）→ `sdp.webhook.retry` 指数退避（1s/2s/4s/8s/16s…）重试，默认上限 5 次（`retry_times` 可配）。
- 超限 → `sdp.webhook.dlq` + 告警 + 转人工处理队列（PRD 3.4 "回调失败转人工"）。
- 每次推送幂等键 = `batch_no + notify_url`，防下游重复接收；`notify_url` 必须校验在白名单内，防 SSRF。
- 推送记录（时间/响应码/次数）落库供审计与下游对账。

### 3.5 幂等实现汇总（详见第 7 章）

| 场景 | 幂等键 | 存储 | TTL |
|------|--------|------|-----|
| 开放 API 写接口 | `request_id` | Redis `idem:api:{request_id}` | 24h |
| MQ 消费 | `job_id+batch_no+trace_id` | Redis `consume:{key}` | >最大执行时长 |
| Quartz 触发 | `job_id+fire_time` | Redis `fire:{key}` | 调度周期×2 |
| Webhook 推送 | `batch_no+notify_url` | Redis `webhook:{key}` | 7d |
| 结果入库 | `(demand_id, data_md5)` 唯一索引 | MySQL | 长期 |

---

## 4. API 实现契约

### 4.1 开放 API 与内部接口实现要点

**统一约定**：响应三段 `{code, message, data}`；错误码沿用 PRD 6.4；`page/page_size` 分页；写接口 `request_id` 幂等；签名 HMAC-SHA256 + timestamp + nonce。

| API | 方法/路径 | 入参校验 | 业务步骤（实现要点） | 出参 | 错误码 | 幂等键 |
|-----|----------|---------|---------------------|------|--------|--------|
| 需求提交 | POST `/api/v1/demand` | `request_id`(UUID非空)、`demand_name`、`source_id`、`field_list` 非空；`priority` 1-5 | 签名→限流→幂等拦截→M2 校验数据源+授权→生成 demand_id→状态机 NEW→PENDING→建映射/结果结构(本地事务)→事件 | demand_id/status | 40001/40101/40301/40901 | request_id |
| 需求查询 | GET `/api/v1/demand/{id}` | demand_id 格式 | 鉴权→数据权限过滤→M1 只读→脱敏出参 | 需求详情+状态 | 40401/40301 | — |
| 数据源查询 | GET `/api/v1/source` | page/page_size 合法性 | 鉴权→M2 只读→健康态缓存 | 列表+健康态 | 40101/40301 | — |
| 任务触发 | POST `/api/v1/job/{id}/run` | job_id 存在、`request_id`、可选 params | 幂等→审批门禁 M3→M8 生成 trace_id+batch_no→DAG 就绪判定→投递 MQ(异步) | trace_id/受理状态 | 40401/40901/50301 | request_id |
| 任务状态查询 | GET `/api/v1/job/{id}/status` | job_id | 鉴权→查 job_exec_log 最近一次 | 状态+最近结果 | 40401 | — |
| 数据查询 | GET `/api/v1/result` | demand_id、时间范围、分页 | 鉴权→**数据权限下沉 SQL**→脱敏出参→分页(覆盖索引) | 结果分页 | 40001/40301 | — |
| 质量查询 | GET `/api/v1/quality` | demand_id/batch_no | 鉴权→M4 只读 | 质量评分 | 40401 | — |
| 脚本保存 | POST `/api/v1/custom-script` | language∈{python,javascript}、content、依赖声明 | 幂等→算 content_hash→版本+1→首次自动建轻量需求→M2 授权校验 | script_id/version | 40001/40901 | request_id |
| 脚本调试 | POST `/api/v1/custom-script/{id}/debug` | id、input_params | 审批前的 M2 授权门禁→SandboxClient.debug(限100条/60s)→预览不入库 | trace_id/result_preview | 40301/50301 | request_id |
| 配置保存 | POST `/api/v1/api-config` | config_json 合法、form_schema_version | 幂等→config_json 唯一源校验→版本+1→首次建轻量需求 | config_id/version | 40001/40901 | request_id |
| 配置转换 | POST `/api/v1/api-config/parse` | config_text 或 form_schema | 双向转换（YAML/JSON↔表单），非法高亮定位 | 互转结果+错误定位 | 40001 | — |
| 提交审批 | POST `/api/v1/automation/{id}/submit` | id、biz_type | 幂等→M3 创建 ApprovalFlow→发审批事件 | flow_record_id | 40301 | request_id |
| 结果推送(Webhook) | POST 下游 `notify_url` | 下游 2xx ACK | 退避重试（见 3.4） | 200 ACK | 50301 | batch_no+url |

> 内部模块接口（PRD 4.1 / Phase1 4.1）按第 1.3 节"进程内接口 / MQ"规约落地，此处不重复列表，仅强调 `checkAuthorization`、`isApproved`、`getDemandConfig` 三个高频接口必须走 `api` 接口而非直接注入 Mapper。

### 4.2 签名校验中间件

在 Gateway 全局 Filter（WebFlux）实现，M6 侧 HandlerInterceptor 二次校验（防御绕过网关直连）：

```java
// 验签核心逻辑
public void verify(ServerHttpRequest req) {
    String appKey = header("X-App-Key");
    ApiCredential cred = credentialCache.get(appKey);              // Redis 缓存，含 status
    if (cred == null || !cred.isEnabled()) throw 40101;
    long ts = Long.parseLong(header("X-Timestamp"));
    if (Math.abs(System.currentTimeMillis() - ts) > 5 * 60_000) throw 40101; // 5min 防重放
    String nonce = header("X-Nonce");
    if (!redis.setNx("nonce:" + appKey + ":" + nonce, "1", 5, MINUTES)) throw 40101; // nonce 防重放
    String canonical = method + "\n" + path + "\n" + ts + "\n" + nonce + "\n" + bodySha256;
    String expected = HmacSHA256(cred.getAppSecret(), canonical);
    if (!MessageDigest.isEqual(expected.getBytes(), header("X-Signature").getBytes())) throw 40101;
    ctx.setAppKey(appKey);
}
```

### 4.3 限流令牌桶（按 app_key + 数据源双维度）

- **开放 API 维度**：Redis + Lua 令牌桶，键 `rate:api:{appKey}`，容量=`limit_qps`，按 `quota` 做日/月计量，超限 42901。
- **数据源维度**：Redis 令牌桶 `rate:source:{sourceId}`（控制采集侧对目标系统的压力，见 2.7）。
- Lua 保证"取令牌 + 更新计数"原子性，避免多副本下并发击穿。

```lua
-- 令牌桶（简化）
local key = KEYS[1]; local cap = tonumber(ARGV[1]); local now = tonumber(ARGV[2])
local b = redis.call('HMGET', key, 'tokens', 'ts')
local tokens = tonumber(b[1]) or cap; local ts = tonumber(b[2]) or now
tokens = math.min(cap, tokens + (now - ts) * cap / 1000)          -- 按时间补充
if tokens < 1 then return 0 end                                    -- 限流
redis.call('HMSET', key, 'tokens', tokens - 1, 'ts', now)
redis.call('PEXPIRE', key, 2000); return 1
```

### 4.4 幂等拦截器

`@Idempotent` 注解 + `HandlerInterceptor`（preHandle 读 `request_id`，Redis `SETNX`）：

```java
// 命中：已存在结果 → 直接返回首次结果（不重复执行）；未命中 → 放行，postHandle 缓存结果
String key = "idem:api:" + requestId;
String cached = redis.get(key);
if (cached != null) { response.write(cached); return false; }       // 幂等命中，短路
boolean ok = redis.setNx(key, "PROCESSING", 24, HOURS);
if (!ok) { response.write(firstResult); return false; }             // 并发重复，返回首次
// 处理完成后 redis.set(key, serialize(result), 24, HOURS)
```

- 状态机 `PROCESSING → SUCCESS/FAIL`；处理中重复请求返回 40901（或按业务返回"处理中"）；失败结果不长期缓存，允许重试。
- `request_id` 冲突但参数不同 → 40001，防误用。

### 4.5 分页、错误码映射、版本

- **分页**：全局 `PaginationInnerInterceptor`（MyBatis-Plus），入参 `page/page_size`（默认 20，上限 200），出参 `PageResult<T>{list,total,page,page_size}`；结果库按 `demand_id + collect_time` 覆盖索引支撑 P95≤2s。
- **错误码映射**：`@RestControllerAdvice` + `BizException(code)` → HTTP 200 + `{code,message,data:null}`（对齐 PRD 三段结构，业务错误走 code 而非 HTTP status）；未知异常 → 50001 并记录 trace_id 供排查；下游不可用 → 50301。
- **版本**：路径 `/api/v1/`；新增字段向后兼容；废弃接口保留过渡期并公告。

### 4.6 关键接口伪代码

**伪代码 A：任务触发（POST `/api/v1/job/{id}/run`）**：

```java
@PostMapping("/api/v1/job/{id}/run")
@Idempotent                                   // request_id 幂等（4.4）
@NeedApproval(bizType="job", bizIdExpr="#dto.jobId")   // 审批门禁（2.2）
public R<TriggerVO> run(@PathVariable String id, @RequestBody RunJobDTO dto) {
    // 1 参数校验（@Valid + 业务校验）
    JobConfig job = scheduleApi.getDemandConfig(id);              // 进程内调 M8→M1
    if (job == null) throw 40401;
    // 2 生成链路标识与批次
    String traceId = IdGenerator.traceId();
    String batchNo = IdGenerator.batchNo(job.getJobId());
    // 3 DAG 就绪判定
    if (!dagOrchestrator.isReady(job)) throw new BizException(40901, "上游任务未完成");
    // 4 本地事务：写执行日志(INIT) + 发事务事件
    execLogService.init(job.getId(), traceId, batchNo, dto.getExecType());
    eventPublisher.publishEvent(new JobTriggeredEvent(job, traceId, batchNo)); // AFTER_COMMIT
    return R.ok(new TriggerVO(traceId, "ACCEPTED"));
}

@TransactionalEventListener(phase = AFTER_COMMIT)
public void onTriggered(JobTriggeredEvent e) {
    jobPublisher.publish(e.getJob(), e.getTraceId(), e.getBatchNo()); // 投递 MQ（3.2）
}
```

**伪代码 B：需求提交（POST `/api/v1/demand`）— 含硬门禁与状态机**：

```java
@PostMapping("/api/v1/demand")
@Idempotent
public R<DemandVO> create(@RequestBody DemandDTO dto) {
    // 1 硬门禁：数据源已登记 + 授权依据齐全（M2，违反则不可提交审核）
    AuthCheck auth = sourceApi.checkAuthorization(dto.getSourceId()); // 进程内调 M2
    if (!auth.isRegistered() || !auth.hasAuthBasis())
        throw new BizException(40301, "数据源未登记或无授权依据");

    return txTemplate.execute(status -> {                            // 本地事务边界
        Demand demand = Demand.create(IdGenerator.demandId(), dto);  // 领域工厂
        DemandStatusMachine.transition(demand, "submit", ctx);       // NEW→PENDING（2.1）
        demandMapper.insert(demand);
        resultSchemaService.createSchema(demand.getDemandId(), dto.getFieldList()); // 建映射/结果结构
        eventPublisher.publishEvent(new DemandCreatedEvent(demand.getDemandId())); // AFTER_COMMIT
        return R.ok(new DemandVO(demand.getDemandId(), demand.getStatus()));
    });
}
```

---

## 5. 鉴权与权限

### 5.1 认证流程（Spring Security + JWT）

```
登录(账号密码 或 SSO 回调)
   → 校验密码(BCrypt)/断言 → 成功
   → 签发 JWT(access_token 短时效如 2h + refresh_token 长时效如 7d【待确认有效期】)
   → 客户端带 Authorization: Bearer <access>
   → Gateway JwtAuthenticationFilter 校验签名/过期 → 解析 user_id/roles → 注入请求头透传下游
   → sdp-back SecurityContext 建立 principal（含 user_id/roles/dept/dataScope）
   → refresh_token 用于无感续期；登出/Kick 用 Redis 黑名单（jti）
```

- 登录失败次数超限锁定（Redis 计数 + 账号 status），密码 BCrypt 加密存储。
- 开放 API（第三方系统）走 **API Key + HMAC 签名**（第 4.2 节），与站内 JWT 是两套入口，Gateway 按路径分流。

### 5.2 权限模型（RBAC）与功能权限注解

- **模型**：`sys_user — sys_user_role — sys_role — sys_permission`，权限分两类：`FUNC`（菜单/按钮）+ `DATA`（数据范围）。
- **内置 8 角色**（PRD 2.4）：系统管理员、需求提交者、需求审核人、采集执行者、数据治理员、数据合规管理员、数据查看者、脚本开发者；支持自定义角色。
- **功能权限**：方法级 `@RequirePermission("demand:submit")` 或 Spring `@PreAuthorize("hasAuthority('job:config')")`，粒度到菜单/按钮；前端按权限码渲染。
- **权限点命名**：`{资源}:{动作}`，如 `demand:submit/audit/view`、`job:config/run/export`、`script:debug/submit`、`result:view/export`、`compliance:classify/mask/audit`。

### 5.3 数据权限（行级 / 字段级脱敏）查询侧落地

**行级隔离**——下沉到 SQL，不靠业务 if-else：

- 自定义 MyBatis-Plus `DataPermissionInterceptor`，在 SQL 解析阶段按当前用户 `dataScope` 追加 WHERE 条件：
  - 系统管理员：不加条件；
  - 需求提交者/脚本开发者：`owner_id = 当前 user_id`；
  - 按部门维度【待确认】：`dept_id IN (当前用户部门子树)`；
  - 数据查看者：`demand_id IN (已授权需求集合)`。
- 注解 `@DataScope(type=OWNER/DEPT/AUTHORIZED)` 声明在 Mapper 方法或 Service 上，拦截器读取并拼条件；开放 API 用 `app_key` 绑定的数据范围同样注入。

**字段级脱敏**——出参统一处理，双保险：

1. **入库脱敏**（合规硬要求）：WK 在脱敏阶段按 `desensitize_rule` 对敏感字段（身份证/手机号/姓名/地址）做去标识化/遮蔽后入库，非授权角色库里就无明文。
2. **出参脱敏**（查询兜底）：查询结果出参经 `DesensitizeAspect`，按 `@Desensitize(type=PHONE)` + 当前角色判定：有权限显示明文，否则按 `mask_rule` 脱敏（如 `138****5678`）。脱敏规则从 M2 加载并缓存。
3. **导出**：批量导出需审批门禁（`@NeedApproval(bizType="export")`），导出内容同样应用行级过滤 + 字段脱敏 + 审计留痕，异步生成文件存 MinIO 返回预签名链接（PRD "百万级异步导出"）。

> 关键：越权防护必须落在**查询侧**（SQL 过滤 + 出参脱敏），不能只靠前端隐藏，满足 F-04 "越权访问 100% 被拒"、S-02 "非授权可见明文=0"。

### 5.4 SSO 对接抽象

```java
public interface SsoClient {
    AuthResult authenticate(String code, String redirectUri);  // OAuth2 授权码换 token
    UserProfile resolveUser(String accessToken);              // 取用户信息并映射本地角色
    String logoutUrl();
}
// 实现：OAuth2SsoClient / SamlSsoClient（按配置 spring.profiles 切换）
```

- 用 Spring Security OAuth2 Client / Keycloak 适配，协议可插拔；SSO 用户首次登录自动建本地账号并映射角色。
- 【待确认】企业现有 SSO 协议（OAuth2.0 / SAML / 其他）与 IdP，决定启用哪个实现。

---

## 6. 第三方与集成（全部经 Integration 防腐层）

### 6.1 外部依赖治理总表

| 依赖 | 超时 | 重试 | 熔断 | 降级方案 | 成本/审计记录 |
|------|------|------|------|---------|--------------|
| DeepSeek Harness / 模型 | 连接 2s / 读 12s / 整体 15s | 仅 5xx/429/网络抖动，指数退避 1s/2s/4s，≤2 次；4xx 不重试 | Resilience4j CircuitBreaker（失败率 50% 开 30s） | ①切轻量模型 ②回退预设脚本/映射模板 ③AI 旁路，主链路不受影响 | Token 按 demand/team 配额、用量看板、调用轨迹落库 |
| 沙箱执行器 SB | 调试 60s / 运行时按 job.timeout | 网络抖动重试 1 次（幂等键去重） | 独立容器故障隔离 | 调试失败提示重试；运行时失败转 MQ 重试/DLQ | 每次调用 trace_id 留痕 |
| MinIO | 连接 3s / 读 10s | 幂等重试 2 次 | 快速失败 | 本地临时盘兜底小文件；上传失败可重传 | 对象 key + demand_id 关联审计 |
| 数据源适配器 | 连通性 ≤3s / 采集按 job.timeout | 有限重试 + 自适应降速 | 按 sourceId 隔离熔断 | 标记数据源异常 + 告警，任务进重试/DLQ | 访问日志 + 频率约束留痕 |
| 下游 Webhook | 连接 3s / 读 5s | 指数退避 ≤5 次（3.4） | 按 notify_url 熔断 | 进 DLQ + 转人工 | 推送记录（响应码/次数/时间）审计 |
| 告警渠道（邮件/短信/IM） | 单渠道 5s | 2 次 | 按渠道熔断 | 主渠道失败切备用渠道 | 发送记录落 alert_record |

> 统一原则：**禁止裸调用**——所有外部调用必须经 `integration` 层封装，携带超时、重试上限、熔断、降级、审计。用 Resilience4j（RxJava/Hystrix 已停更，不引入）。

### 6.2 DeepSeek Harness 调用（AI 旁路）

- `AiClient`（后端侧防腐层）→ `sdp-ai`（Node 24 独立服务）→ Harness(3080) → 兼容 OpenAI 协议模型。
- 需求解析 P95≤10s，超时即返回"降级建议"并落异步补偿，**不阻塞需求提交**（主链路不依赖 AI）。
- Token 配额（硬限额 + 超限熔断）、相同需求解析结果缓存、分级模型路由、执行轨迹与回放落库（PRD 4.5.2）。
- Harness 为开发者预览版：`package.json` 精确锁版本与插件版本，独立容器隔离，升级须回归（PRD 10.2）。
- AI 生成的脚本/映射经人工在环审批（2.2 门禁）后才准入，`exec_type=ai_generated`。

### 6.3 沙箱执行器对接

- `SandboxClient.debug(config, params)` / `run(script, params)`，异步，消息/响应带 `trace_id`。
- 调试沙箱：禁外网、限 100 条/60s、结果仅预览不入库；运行时沙箱：仅访问白名单数据源、审批通过后自动触发、无需逐次确认（PRD 4.12.4）。
- **凭据注入不落盘**：后端从 `credential_ref` 解密出临时凭据，运行时通过环境变量注入沙箱容器，容器销毁即失效；沙箱网络白名单由 M2 登记 + 基础设施层（iptables/NetworkPolicy）保证，后端负责传递白名单 `source_id` 并校验。
- `exec_type` 由后端在触发时按来源写入（ai_generated / custom_script / api_config / manual）。

### 6.4 MinIO 对接

- 桶按用途隔离：`sdp-raw`（原始文件）、`sdp-archive`（冷数据归档）、`sdp-export`（导出数据集）、`sdp-deps`（脚本依赖包缓存）。
- S3 SDK，私有化 MinIO / 云上 S3 同一协议；对外返回**预签名 URL**（有限时效）而非直连地址；配置生命周期策略自动转冷/过期；对象 key 含 `demand_id/batch_no` 便于追溯。

### 6.5 数据源适配器 SPI（可扩展）

```java
public interface DataSourceAdapter {
    SourceType type();                                   // DB/API/FILE/WEB
    ConnectResult testConnection(DataSource ds);          // 连通性 ≤3s + 权限
    Page<RawRow> fetchIncremental(Watermark wm, int size);// 增量拉取
    default RatePolicy ratePolicy() { return ...; }       // 频率约束
}
// 注册：@Component 按 type() 注入 Map<SourceType, DataSourceAdapter>，工厂路由
```

- 首发 DB（JDBC + 只读账号）+ API（RestClient + `config_json` 解析 JSONPath/XPath）【待确认：首发类型优先级】；FILE 解析后置；WEB 需 Robots 校验留痕，后置。
- 新增数据源类型 = 实现一个 Adapter + 注册，不改主干（PRD 7.4）。凭据从 `credential_ref` 解密，接入侧不接触明文。

### 6.6 告警渠道 SPI

```java
public interface Notifier {
    ChannelType channel();                               // EMAIL/SMS/IM
    void send(AlertMessage msg);
}
// 工厂按 alert_rule.notify_channel 路由；主渠道失败切备用；发送记录落库
```

- 告警收敛在 M5：相同 `(rule_id, demand_id)` 在窗口内合并抑制，支持认领/关闭，避免告警风暴。

---

## 7. 幂等与事务

### 7.1 本地事务边界

| 用例 | 同一本地事务内 | 事务外（AFTER_COMMIT） |
|------|--------------|----------------------|
| 需求创建 | 需求 insert + 字段映射/结果结构 + 状态流转 + audit_log | 发 `DemandCreatedEvent` → AI 旁路/通知 |
| 需求审核 | 审批记录 + 状态 PENDING→EFFECTIVE + audit_log | 发 `DemandApprovedEvent` → M8 可建任务 |
| 审批通过 | ApprovalRecord + 业务状态变更 | 发审批通过事件 |
| 结果入库 | 批量 result insert + 批次状态 + watermark + 消费 ACK 前置 | 发 `ExecutionCompletedEvent` → M4 质量 / M5 监控 / Webhook |
| 任务触发 | exec_log(INIT) + 状态变更 | 投递 MQ |

- 事务边界尽量小，长耗时操作（AI 调用、沙箱执行、HTTP 推送、文件导出）**一律移到事务外**。
- MyBatis-Plus + Spring `@Transactional`，结果库与业务库分库 → 跨库不做本地事务，靠事件最终一致。

### 7.2 跨模块最终一致性（事务事件 + MQ）

- **模式**：本地事务提交 → `@TransactionalEventListener(AFTER_COMMIT)` → `EventPublisher` 发 MQ → 订阅方幂等消费 → 失败重试/DLQ → 定时对账补偿。避免"事务回滚但消息已发"或"事务提交但消息丢失"。
- **事务消息兜底**：若 MQ 发送失败，落 `outbox_event` 表（本地事务内同写），由定时 `OutboxRelay` 扫描补发，保证至少一次投递（结合消费幂等实现恰好一次效果）。
- **典型链路**：
  - `ExecutionCompletedEvent` → M4（异步质量评分 + 血缘）、M5（指标/告警）、M6（Webhook 推送）三方各自订阅，互不阻塞。
  - `DemandApprovedEvent` → M8 允许建任务；需求驳回/归档 → 发事件 → M8 停用关联任务并保留历史（PRD 3.4）。
- **对账补偿**：定时 Job 扫描"需求=DONE 但无成功 exec_log""任务成功但无 batch_no 结果"等不一致状态，告警并按需重跑。

### 7.3 幂等键设计总表

| 操作 | 幂等键 | 存储/机制 | 有效期 |
|------|--------|----------|--------|
| 开放 API 写 | `request_id` | Redis `idem:api:*` | 24h |
| MQ 消费 | `job_id+batch_no+trace_id` | Redis `consume:*` + 手动 ACK | >最大执行时长 |
| Quartz 触发 | `job_id+fire_time` | Redis `fire:*` | 调度周期×2 |
| Webhook 推送 | `batch_no+notify_url` | Redis `webhook:*` | 7d |
| 结果入库 | `(demand_id, data_md5)` | MySQL 唯一索引 + `ON DUPLICATE KEY` | 长期 |
| 脚本/配置版本 | `biz_id+content_hash/config_hash` | 判重不重复建版本 | 长期 |
| 审批提交 | `biz_type+biz_id+node` | 判重防重复审批流 | 长期 |

> 本项目无资金/订单，但对"结果入库、Webhook 推送、审批、导出"按资金级幂等标准处理（一旦重复会造成数据污染或合规风险）。

---

## 8. 容错与可观测

### 8.1 限流熔断降级

- **限流**：Gateway + Redis 令牌桶（4.3），分 `app_key` 与 `source` 两维度；超限 42901。
- **熔断**：Resilience4j CircuitBreaker 作用于所有外部调用（6.1 表），失败率阈值 50%、熔断窗口 30s、半开探测；开放 API 侧对下游异常快速失败返回 50301，防雪崩。
- **降级**：AI 三级降级（6.2）；Webhook 转人工；质量评分异步化不阻塞入库；监控看板读缓存快照。
- **隔离**：Worker 按 `sourceType` 分队列 + 线程池隔离；沙箱独立容器；慢数据源不影响其他类型。

### 8.2 健康检查

- Spring Boot Actuator：`/actuator/health`、`/actuator/info`；K8s liveness（进程存活）/ readiness（依赖就绪）探针分开配置。
- 自定义 `HealthIndicator`：MySQL、Redis、RabbitMQ、MinIO、Quartz 调度器状态；依赖不就绪时 readiness=false，摘除流量但不重启。
- Worker 心跳上报Redis，M5 监控 Worker 在线数；数据源健康探测定时执行并更新 `health_status`。

### 8.3 trace_id 全链路

- 网关/API 入口生成 `trace_id`（32/64 位），写入 MDC（logback `%X{trace_id}`）与请求头透传。
- 跨进程经 MQ 消息头携带（3.2），Worker/AI/SB 消费时回填 MDC，保证调度→执行→入库→推送同一 trace_id。
- 技术选型：Micrometer Tracing（桥接 OTel/Bridging）或 SkyWalking【待确认：企业是否已有统一 APM】；至少保证 `job_exec_log.trace_id`、`script_debug_log.trace_id` 落库供按链路检索。

### 8.4 结构化日志

- Logback + `logstash-logback-encoder` 输出 JSON，必含字段：`ts`/`level`/`trace_id`/`demand_id`/`job_id`/`app_key`/`user_id`/`module`/`msg`。
- 敏感信息（凭据、明文手机号/身份证、签名密钥）禁止入日志；记录参数摘要而非全文。
- Loki + Grafana 集中检索（Phase1 选型），支持按 demand_id/job_id/trace_id 下钻。

### 8.5 指标埋点与告警阈值

| 指标 | 埋点位置 | 告警阈值（PRD 10.3 / 4.10.3） |
|------|---------|------------------------------|
| 任务执行成功率 | WK ExecutionCompletedEvent | 连续失败 ≥3 次 |
| 调度延迟 | M8 fire_time vs 实际触发 | >调度周期 1 倍 |
| 采集条数/数据量波动 | WK batch row_count | 环比 ±30% |
| 数据源健康 | M2 探测 | 连续失败 ≥2 次 |
| 质量评分 | M4 评分 | <90 分 |
| 存储水位 | MinIO/DB 监控 | 使用率 ≥80% |
| 接口耗时 P95 | Gateway/M6 Micrometer | 登记>1s、查询>2s、连通性>3s |
| AI 解析耗时/配额 | AiClient | P95>10s、Token 超限 |
| 重复采集率 | data_md5 命中计数 | 环比不上升 |

- Micrometer 暴露 `/actuator/prometheus`，Prometheus 抓取 + Grafana 看板；告警规则落 `alert_rule`，命中经 M5 收敛后多渠道通知。

---

## 9. 风险与【待确认】清单

### 9.1 后端侧风险与应对

| 风险 | 影响 | 后端应对 |
|------|------|---------|
| 集中触发资源抢占 | 并发调度 ≥100 时 DB/目标源被打爆 | Quartz 错峰 + Redis 信号量/令牌桶 + 按 sourceType 分队列削峰 |
| 水位与入库不一致导致丢/重数 | 数据不丢不重验收失败 | 水位与批次入库同事务提交 + data_md5 双层去重 + 对账补偿 |
| MQ 重复投递 / 消费堆积 | 重复采集、延迟 | 消费幂等 + 手动 ACK + 按队列扩容 Worker + DLQ 兜底 |
| 事务消息丢失 | 状态与事件不一致 | `@TransactionalEventListener(AFTER_COMMIT)` + outbox 补发 + 定时对账 |
| 外部调用拖垮主干 | 可用性 <99.5% | AI/沙箱/MinIO/Webhook 全防腐层 + 超时/熔断/降级，主链路不依赖 AI |
| 越权/明文泄露 | 合规红线（F-04/S-02） | 数据权限下沉 SQL + 出参脱敏 + 入库脱敏 + 导出审批 + 审计 |
| DeepSeek Harness 预览版不兼容 | 迭代三返工 | 锁版本 + 独立容器 + AiClient 隔离 + 三级降级 |
| 慢 SQL / 结果库膨胀 | 查询 P95>2s | 覆盖索引 + 时间分区 + 冷热归档 MinIO + 分页上限 |

### 9.2 【待确认】清单（需 team-lead / 架构师 / 业务方裁定）

| # | 待确认项 | 影响 | 后端建议 |
|---|---------|------|------|
| 1 | RabbitMQ 是否允许安装 `rabbitmq_delayed_message_exchange` 插件 | 决定延迟退避实现方式 | 优先插件（避免 TTL+DLX 队头阻塞）；不允许则每档 TTL 队列 + DLX |
| 2 | 企业 SSO 协议（OAuth2.0 / SAML）与 IdP | 决定启用哪个 SsoClient 实现 | Spring Security 抽象，协议可插拔 |
| 3 | JWT access/refresh 有效期与续期策略 | 安全与体验平衡 | 建议 access 2h / refresh 7d，Redis 黑名单登出 |
| 4 | 首发数据源类型优先级（DB/API/文件/网页） | 适配器开发排期 | 建议首发 DB + API |
| 5 | data_md5 去重维度（demand 级 vs 全局） | 去重键设计 | 默认 demand 级，若有跨需求全局去重诉求需调整 |
| 6 | 数据权限是否需要部门/团队维度 | 行级 SQL 条件设计 | 预留 DEPT 维度，待岗位映射确认后启用 |
| 7 | 最终部署形态（私有化/云/混合）与 K8s 版本 | Quartz 集群、探针、RTO/RPO 口径 | Compose 私有化 + 标准 Helm 云上；RPO≤15min 依赖准实时同步 |
| 8 | 是否已有统一 APM（SkyWalking/OTel 后端） | trace_id 技术选型 | 有则对接，无则用 Micrometer+Prometheus+Grafana |
| 9 | 是否需独立向量知识库（FR-05） | AI 旁路依赖与成本 | 先用轻量方案，规模上来再引入 |
| 10 | `request_id` 幂等 TTL 24h 是否满足业务 | 幂等存储容量与语义 | 沿用 Phase1 的 24h；超长对账场景按需延长 |
| 11 | 并发/数据量真实峰值 | 线程池、连接池、扩容阈值 | 以 PRD 7.1 为基准，上线后压测校准 |
| 12 | DeepSeek Harness 版本锁定与升级节奏 | AI 兼容性与回归 | 精确锁版本 + 独立容器 + 升级回归 |

---

*本文为 Phase 2 后端服务设计，与 Phase1 架构选型、Phase1 场景/MVP 范围对齐；详细表结构由数据工程师输出，智能体编排细节由智能体工程师输出，部署运维与测试验收在 Phase 3 展开。*
