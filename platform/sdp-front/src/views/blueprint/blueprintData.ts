/**
 * 未来蓝图数据源：交付方案（Phase1~Phase3 / V1.3 PRD）中已落地与规划中能力的单一事实来源。
 * 状态口径：
 *  done    已落地 —— 后端接口与前端页面均已可用，可直达
 *  doing   演进中 —— 核心链路已具备，周边能力（可视化/渠道/权限下沉）仍在推进
 *  planned 规划中 —— 尚未开始，按里程碑排期
 *
 * 最近校准（V1.3 落地）：补充需求富文本/附件、需求变更与字段新增审批、技术映射补全、
 * 数据服务（SERVICE）采集对接，并将结果表能力更新为按需求/子表独立建表。
 * 迭代二校准：质量治理看板、元数据血缘、运行看板与链路追踪、DAG 可视化编排、调度甘特、
 * 开放 API 签名限流与文档调试台、结果 Webhook 推送、告警静默窗口、脱敏规则按角色生效、
 * 字段分类分级与用途/出境/Robots 限制已落地；SSO、可观测底座与开放 API 多语言 SDK 仍在演进。
 * 迭代三 AI 校准：agent-service 独立服务 + 受约束多 Agent 流水线（P1）与对话式 AI 工作台（P2：/ai、
 * 全局抽屉、SSE 流式、5 类角色技能、27 个受控工具、高危双层确认、V29 会话持久化、用户上下文签名透传）
 * 已落地；可行性评估/审批意见回填/血缘影响/质量规则更新/知识分类缓存/评测门禁已补齐，采集执行闭环、角色能力深化、对话配额/会话治理、RAG 与评测、AI 脚本沙箱与自动化采集独立服务仍在演进。
 * AI 脚本与自动化执行规划：围绕「AI 脚本开发工作台 → 静态检查与样例测试 → 沙箱试运行与自修复 →
 * 审批与版本治理 → 自动化编排与运行自愈」补齐 M4 演进能力；最终在远期演进形成受审批/沙箱约束的端到端自动采集流水线。
 * 能力边界扩展规划（Phase2.5 §13.6）：agent-service 固定为 AI 编排与交互入口，执行/检索/编码能力经平台
 * 动态工具目录与独立执行服务（沙箱/浏览器/检索/MCP 网关）扩展；沙箱只产出标准化结果包（Result Envelope），
 * 进入平台的数据必须经平台唯一受控入库入口（复用 CollectExecutor 映射/去重/质量/加密/水位/审计约束链），无旁路。
 * 沙箱按分布式多服务设计（Phase2.5 §13.6.5）：无状态接入层多副本 + 按 python/node/browser 能力分池的可水平扩展 Worker 池，
 * 分布式任务队列、租约心跳与宕机重派、跨节点幂等、分布式并发/目标源限流与滚动升级优雅排空。
 * 迭代五规划（Phase2.6，M4.5）：数据源四层拆分（凭证/连接/采集参数/参数变量）、凭证中心与引用保护；
 * 需求 1:N 绑定数据源（demand_source）与 A 方案「每源一任务」（任务 1:1 绑定单源，结果按源分表，
 * 水位/去重/质量/告警按源独立，同源并发连接级限流）；凭证中心与沙箱凭据托管联动。
 * 未来演进规划（Phase2.7，蓝图 M6~M10 / 迭代六~迭代十）：数据消费与运营闭环（数据服务/订阅/Sink/语义层/NL2SQL/对账/消费度量）、
 * 采集规模化与运行可靠性（触发中心/回填重放/执行器扩展/SLA/止血/值班升级/可观测）、治理智能与合规深化
 * （敏感发现/质量 DSL/Schema Drift/数据标准/生命周期/审计防篡改/KMS/国密信创）、生态扩展与平台化
 * （连接器插件/边缘探针/配置即代码/审批流/协作订阅/计量配额/模板市场）、AI 治理与智能深化（治理控制台/多模态/
 * 数据合成/智能推荐/对账归因/运维助手）；FUTURE 实时化、资产目录、多租户与湖仓保持不变。
 * 容量与高性能演进规划（Phase2.8，蓝图 M11~M13 / 迭代十一~迭代十三）：面向千亿级结果行、千万级业务元数据、
 * 千万级 QPS 峰值、多租户同步、长期保留秒级可查与毫秒级延迟：容量底座与多租户（租户分级/业务元数据分片与
 * 读写分离/结果逻辑表与统一分区大表/Kafka 写入缓冲与异步双写/去重分层/权限决策缓存与脱敏投影/审计流式化）、
 * 千亿湖仓与极速访问服务（湖仓统一存储与查询/列存 MPP与物化/统一查询网关与查询预算/多级结果缓存/推送优先分流/
 * Kafka 消息化流出/数据资产目录）、云上托管与单元化弹性（云托管组件抽象/单元化多活/边缘缓存与快照静态化/
 * 弹性扩缩与容量门禁/租户成本分摊 FinOps/私有化轻量降级档）；FUTURE 保留 CDC 实时采集、端到端自动采集流水线与受控能力生态。
 * 非结构化数据采集演进规划（Phase2.9，蓝图 M5.5 / 迭代六前置专项，提前至 M6 数据消费与运营闭环之前）：原件资产与对象存储、非结构化采集适配器与连接器、
 * 解析编排与结果包（OCR/PDF/表格/ASR/网页正文经 Result Envelope 与 IngestService 入库）、结果建模与引用、
 * 解析质量与人工校对、切片与语义检索、自由文本敏感发现与原件生命周期；分 P0~P3 四期，承接 M4/M4.5/M6/M8/M9/M10/M12。
 * 迭代三遗留 AI 规划项整理（Phase2.10，M3 遗留项归入后续迭代）：归入 M4：需求附件解析与草稿回填（ai-requirement-intake）、
 * 批量审核视图与需求版本关系图（ai-batch-review）、评测样本扩容与准确率门禁（ai-eval-scale）、执行者能力延伸（ai-capability-hub/ai-script-studio 等扩展）
 * 与 Harness 接缝工程项；归入 M4.5：FILE/API 样例 schema 稳定性与凭据安全表单；协同 M5.5：需求附件深度解析与切片检索；
 * 归入 M7：MQ 事件异步触发 Agent 流水线（trigger-center）；归入 M8：异常行字段级下钻与治理规则批量应用（quality-rule-dsl）；
 * 归入 M10：知识库管理与混合检索（ai-knowledge-hub）、按 source_type 专精路由、Token 用量明细与成本分摊、对话治理深化；
 * 已在 M4 规划内的沙箱与 AI 脚本自动执行不重复立项。
 * 迭代承诺与重基线（Phase2.11）：蓝图定位为「能力地图 + 三层承诺制」（commit 已承诺 P0 / candidate 候选池 / frozen 触发式）；
 * M2/M3 收口（遗留分别进候选池与 Phase2.10 承载）；M4 拆 M4.1 承诺 11 项 P0（双运行时沙箱最小闭环 + 脚本工作台/静态检查 +
 * AI_SCRIPT 审批后受控落库 + L-03 评测准确率门禁）与 M4.2 候选池；M5.5 P0 最小集 4 项与 M6 并行、不阻塞 M6；M9 改为条件启动；
 * M11~M13 与 FUTURE 改为业务量阈值触发（M11 先做 M11.1 最小底座）；承诺分层统一在文件末尾 COMMITMENT 区块赋值，
 * 度量看「承诺交付率 / 溢出率」。
 * 迭代四 M4.1 批次一落地（Phase2.12）：沙箱独立服务 sandbox-service（Python3/Node 双运行时、静态准入与运行期防护、任务协议与产物区、
 * X-Sandbox-Token 服务令牌）、脚本工作台（Monaco 编辑、静态检查、沙箱试运行、版本快照与回滚、提交审批）、V31 迁移（检查报告/试运行记录/
 * 版本/sandbox_task/script:view|manage）、AI_SCRIPT 审批生效后沙箱真实执行（哈希一致 + 检查新鲜红线）并经 CollectExecutor 受控链落表、
 * 审批中心脚本检查状态展示与 agent-service 脚本草稿/检查/提交门禁衔接；批次二待办：ai-result-ingest 抽取 IngestService 与结果包正式契约、
 * ai-eval-scale 评测准确率门禁、sandbox-credential-vault 短期凭据注入（依赖 M4.5）、ai-script-studio AI 改稿 diff 采纳。
 * 迭代四 M4.1 批次二落地（Phase2.13）：V32 result_ingest_record 入库台账；IngestService + IngestPipeline 统一受控入库（CollectExecutor/AI_SCRIPT
 * 与 /api/v1/ai-tools/result-envelopes 结果包正式契约，幂等键 traceId+artifactSha256+tableKey、TTL/归属/生效/映射/行数上限校验、脱敏预览）；
 * ai-eval-scale 按 source_type（DB/API/FILE/SERVICE）每类 20 条脱敏样本，脚本语法≥95%/映射准确率≥90% 门禁接入 test:gate，评测报告归档并可由
 * GET /api/v1/ai-governance/eval-reports 查询；AI 改稿 diff 采纳（agent-service script-rewrite 三级降级 + /api/v1/scripts/{id}/ai-rewrite +
 * 工作台行级 diff 弹窗，人工确认采纳仅回填编辑器不自动保存/试运行/提交审批）；sandbox-credential-vault 短期凭据注入仍依赖 M4.5 credential-vault。
 * 迭代五 M4.5 批次一落地（Phase2.14）：V33 凭证中心（credential 表 + m2credential + credential:view/manage）与
 * 数据源四层底座（source-type-registry 类型注册表 GET /api/v1/source-types、GET /sources/{id}/schema；credential-vault 凭证中心
 * 引用保护/轮换/usages 与 AuthInjector 认证注入；source-config-layers credentialRef/defaultConfig/configVersion + 四层运行时合并，
 * 兼容旧 conn_config 内联凭据，修复 API 嵌套 headers 明文与服务无认证注入）；前端凭证中心页 /credentials 与数据源表单凭证选择/默认采集参数。
 * 迭代五 M4.5 批次二落地（Phase2.15）：V34 demand_source（需求 1:N 绑定 + 存量单源回填 default）与 collect_job.demand_source_id/source_key，
 * result/V3 job_exec_log 源标识；ParamTemplateResolver（系统/业务变量、SQL 参数化与标识符白名单、HTTP 编码、路径防穿越）与业务变量定义随
 * SourceTypeRegistry.variables 下发；demand-multi-source（source-bindings CRUD、按绑定试运行、状态按绑定派生）；job-multi-source（按绑定建任务、
 * 执行上下文按绑定四层合并 + 变量解析、结果按源分表 tableKey=source_key[__tableKey]、SourceRateLimiter 同源限流、timeline/DAG/执行日志带源标识、
 * AI 工具按 demandId+sourceKey/bindingId 带参采样与试运行、bind_demand_source/create_job 支持多源）；前端多源绑定弹窗、需求详情绑定管理与任务页绑定源选择。
 * M4.5 6 项已承诺能力全部落地（sandbox-credential-vault 依赖已解除）。
 * 迭代四 M4.1 批次三落地与 M4 收口（Phase2.16）：sandbox-credential-vault 沙箱凭据托管与短期注入（平台 SandboxCredentialVault 按 credentialId
 * 内存解密、仅保留 authType 声明字段并签发任务级租约 clease_<uuid>，TTL 夹紧 5s~300s；沙箱只写工作目录 credentials.json(0400) 与
 * SDP_CREDENTIAL_* 元数据环境变量，结束零覆盖删除并标记 revokedAt；stdout/stderr/error/warnings/rows/previewRows/artifact 全量脱敏，
 * 含 JSON 转义/base64/URL 编码派生值；绑定载体为 params.credential_ref，不新增迁移，绑定变更计入 materialChange 升版本并清检查快照）、
 * 主链路冒烟门禁持久化（platform/scripts/smoke-main-link.py，23 项：主链路 6 步 + 越权 3 项 + AU-05 调试不入库 + AU-08 exec_type 记录）、
 * 热点文件拆分（BlueprintView 能力详情抽屉拆为 BlueprintCapabilityDrawer.vue，1432→1172 行）；
 * M4.1 承诺 11 项 P0 全部落地（承诺交付率 11/11、溢出 0），M4 阶段按 Phase2.11 §1.4 收口为 done；
 * Phase3 迭代四验收项中 AU-02 容器级隔离（承载 sandbox-cluster）、AU-04 双视图（承载 dual-view）、AU-05 轻量需求（未立项）三项未在 M4.1 完成，
 * 已回登记 M4.2 候选池并写明原因；sandbox-service 多副本/环境隔离、对象存储临时区等余项同样登记 M4.2 候选池。
 */

export type CapStatus = 'done' | 'doing' | 'planned'
export type StageStatus = 'done' | 'doing' | 'planned'

/**
 * 迭代承诺层级（Phase2.11 三层承诺制）：
 * - commit    已承诺：当前/顺序承诺迭代的 P0 准出项，迭代内冻结，准出必须通过
 * - candidate 候选池：蓝图可见但不计准出，按容量排队（未列入 commit/frozen 的规划能力默认）
 * - frozen    触发式：附业务量/事件触发器，不按周计划推进，触发后才排期
 */
export type Commitment = 'commit' | 'candidate' | 'frozen'

export const COMMITMENT_META: Record<Commitment, { label: string; tone: string; hint: string }> = {
  commit: { label: '已承诺', tone: 'blue', hint: '本迭代 P0 准出项，迭代内冻结，准出必须通过' },
  candidate: { label: '候选池', tone: 'slate', hint: '蓝图可见但不计准出，按容量排队，溢出项回登记' },
  frozen: { label: '触发式', tone: 'amber', hint: '附业务量/事件触发器，不按周计划推进，触发后才排期' }
}

export interface ModuleInfo {
  key: string
  name: string
  fr: string
  icon: string
  tone: string
  desc: string
}

export interface StageInfo {
  key: string
  name: string
  iteration: string
  weeks: string
  status: StageStatus
  goal: string
  criteria: string[]
}

export interface Capability {
  key: string
  name: string
  moduleKey: string
  stageKey: string
  status: CapStatus
  fr: string
  progress: number
  desc: string
  points: string[]
  route?: string
  api?: string
  deps?: string[]
  acceptance?: string
  /** 迭代承诺层级（Phase2.11 三层承诺制，由文件末尾 COMMITMENT 区块统一赋值） */
  commitment?: Commitment
  /** 触发式能力的业务量/事件触发器（commitment === 'frozen' 时必填） */
  trigger?: string
}

export const STATUS_META: Record<CapStatus, { label: string; tone: string }> = {
  done: { label: '已落地', tone: 'green' },
  doing: { label: '演进中', tone: 'blue' },
  planned: { label: '规划中', tone: 'slate' }
}

export const MODULES: ModuleInfo[] = [
  { key: 'BASE', name: '工程底座', fr: '—', icon: 'SetUp', tone: 'slate', desc: '数据源/缓存/消息/存储/交付形态' },
  { key: 'M1', name: '需求与结果映射', fr: 'FR-01/02', icon: 'Document', tone: 'blue', desc: 'demand_id 主线、结果表与映射清洗' },
  { key: 'M2', name: '数据源与合规', fr: 'FR-07/08', icon: 'Coin', tone: 'cyan', desc: '凭据加密、连通性、脱敏与审计' },
  { key: 'M3', name: '权限与审批', fr: 'FR-04/11', icon: 'Lock', tone: 'violet', desc: 'RBAC、审批门禁、数据权限' },
  { key: 'M4', name: '质量治理', fr: 'FR-09', icon: 'CircleCheck', tone: 'green', desc: '质量规则、评分、元数据与血缘' },
  { key: 'M5', name: '监控告警', fr: 'FR-10', icon: 'Bell', tone: 'amber', desc: '告警收敛、多渠道、链路追踪' },
  { key: 'M8', name: '调度中心', fr: 'FR-03', icon: 'AlarmClock', tone: 'indigo', desc: 'Cron/重试/并发/DAG 编排与自动化执行' },
  { key: 'M6', name: '开放 API', fr: 'FR-06', icon: 'Connection', tone: 'teal', desc: '签名鉴权、限流幂等、文档门户' },
  { key: 'M7', name: '自动化采集', fr: 'FR-12', icon: 'MagicStick', tone: 'pink', desc: '脚本开发工作台、双视图配置器与自动化执行编排' },
  { key: 'AI', name: '智能体底座', fr: 'FR-05', icon: 'Cpu', tone: 'purple', desc: '对话式工作台、多 Agent 流水线、脚本/配置生成与自动化编排助手' },
  { key: 'SB', name: '沙箱执行器', fr: 'FR-05/12', icon: 'Box', tone: 'orange', desc: '双运行时隔离、依赖安全准入、网络白名单、凭据托管与通用任务/浏览器执行' }
]

export const STAGES: StageInfo[] = [
  {
    key: 'M0',
    name: 'M0 底座就绪',
    iteration: 'Sprint 0',
    weeks: '1-2 周',
    status: 'done',
    goal: '环境规划、部署产物、双数据源与中间件接入，形成可复制的运行底座',
    criteria: ['一次构建跑通运行环境', '双数据源与中间件健康可探']
  },
  {
    key: 'M1',
    name: 'M1 主干可上线',
    iteration: '迭代一 MVP',
    weeks: '8-10 周',
    status: 'done',
    goal: '需求—数据源—任务—结果—审批主链路 8 步全通，合规门禁在位',
    criteria: ['主链路 8 步全通', '可灰度可回滚', '无 P0/P1 缺陷']
  },
  {
    key: 'M2',
    name: 'M2 可观测与质量',
    iteration: '迭代二',
    weeks: '4-6 周',
    status: 'done',
    goal: '质量治理、运行看板、开放 API 与数据权限下沉；按 Phase2.11 收口：SSO 的 SAML 适配、外部指标/日志聚合接入、开放 API 多语言 SDK 降级为候选池（P1），不再阻塞 M2 收口',
    criteria: ['[P0] 可观测项齐备', '[P0] 接口测试全量通过', '[P0] 质量评分可复算', '[P1 候选池] SAML 适配 / 外部指标日志接入 / 开放 API 多语言 SDK（已登记候选池，不阻塞收口）']
  },
  {
    key: 'M3',
    name: 'M3 AI 与沙箱底座',
    iteration: '迭代三',
    weeks: '4-6 周',
    status: 'done',
    goal: '独立 agent-service 与受约束多 Agent 已落地；P1 脚本/映射草稿 + P2 对话式 AI 工作台（/ai、SSE、27 个受控工具〔读取 19 / 普通动作 1 / 高危 7〕、高危确认）与对话治理收尾（配额/限流/会话治理/SSE 心跳/版本灰度/JSON 计划兜底）已完成；可行性评估/审批意见回填/血缘影响/质量规则更新/知识分类缓存/评测门禁已补齐，沙箱底座与 AI 脚本执行待 P3；剩余规划项已按《Phase2.10》归入后续迭代（M4/M4.5/M7/M8/M10，L-01~L-13）；按 Phase2.11 收口：遗留项按三层承诺制（已承诺/候选池/触发式）归入后续迭代，不再阻塞 M3 收口',
    criteria: ['[P0] golden set 评测门禁通过（P1 10 用例 + 对话 10 用例，通过率 ≥95%）', '[P0] AI 工作台采集闭环与高危确认可用', '[P0] 对话用量可控可审计且会话可治理', '[P0] AI 不可用不影响主链路', '[P0] 遗留规划项均已归入后续迭代并标注承载能力（Phase2.10）与承诺层级（Phase2.11）']
  },
  {
    key: 'M4',
    name: 'M4 自动化采集',
    iteration: '迭代四',
    weeks: '6-8 周',
    status: 'done',
    goal: '脚本开发工作台与 AI 脚本生成、静态检查/沙箱试运行、自动化编排执行与沙箱独立服务接入（AI_SCRIPT 审批后自动执行）；扩展执行/检索/编码能力与 AI/沙箱结果受控落库；承接迭代三遗留（Phase2.10）：需求附件解析与表单回填、批量审核与需求版本关系图、评测样本扩容与准确率门禁、执行者能力延伸与 Harness 接缝；按 Phase2.11 拆两段：M4.1 承诺 11 项 P0（双运行时沙箱最小闭环 + 脚本工作台/静态检查 + AI_SCRIPT 审批后执行与受控落库 + L-03 评测准确率门禁），M4.2 余项（多实例/分布式队列/浏览器/MCP/外部连接器/编排自愈/L-01/L-02）为候选池。M4.1 批次一已落地（Phase2.12）：sandbox-service 双运行时沙箱、V31 脚本工作台/检查/试运行/版本、AI_SCRIPT 审批后真实执行并经 CollectExecutor 受控链落表、审批中心与 agent-service 衔接；M4.1 批次二已落地（Phase2.13）：V32 result_ingest_record 入库台账与 IngestService 结果包受控入库（幂等/TTL/归属/生效/映射校验与脱敏预览）、ai-eval-scale 分类型评测门禁（每类 ≥20 样本、语法≥95%/映射≥90%）接入 test:gate 并归档报告、AI 改稿 diff 采纳（agent-service script-rewrite + 工作台 diff 弹窗，人工确认仅回填编辑器）；M4.1 批次三已落地（Phase2.16）：sandbox-credential-vault 沙箱凭据托管与短期注入（任务级租约、只读文件注入、全链路脱敏、结束即回收）、主链路冒烟门禁持久化与热点文件拆分；M4.1 承诺 11 项 P0 全部落地，按 Phase2.11 §1.4 收口：容器级隔离 / 双视图 / 轻量需求等余项已回登记 M4.2 候选池，不再阻塞 M4 收口',
    criteria: ['[P0] M4.1 承诺 11 项 P0 全部落地（承诺交付率 11/11、溢出 0；Phase2.12/2.13/2.16 三批次）', '[P0] AU-01 Python/Node 脚本全链路（编写→静态检查→沙箱试运行→审批→任务执行→受控落库）已验证', '[P0] AU-02 白名单与危险调用拦截已验证（静态 NET-002/DEP-001/PY-DANGER-001 + 运行期 socket/net/dns/子进程拦截）', '[P0] AU-03 调试不入库已验证（试运行仅落试运行记录、结果表行数不变，主链路冒烟门禁覆盖）', '[P0] AU-04 审批门禁与 exec_type 记录已验证（未生效/停用脚本不可执行、重复审批拦截、exec_type 记录与 ai_generated 标注）', '[P0] 沙箱凭据短期注入已验证（明文不进脚本/日志/结果，任务结束回收，轮换后新值生效；e2e 52/52 + 沙箱单测 21/21）', '[P0] 沙箱/AI 产出仅经受控入库入口落表（IngestService/IngestPipeline 统一 CollectExecutor 与结果包入库，幂等键 traceId+artifactSha256+tableKey，无旁路）', '[P0] 每类 source_type ≥20 样本，脚本语法正确率 ≥95% 与映射准确率 ≥90% 门禁生效并阻断不达标灰度（ai-eval-scale 已接入 test:gate）', '[P1 候选池 M4.2] AU-02 容器级隔离（seccomp/只读根文件系统/cgroup）→ 承载 sandbox-cluster', '[P1 候选池 M4.2] AU-04 双视图配置器双向同步 → 承载 dual-view', '[P1 候选池 M4.2] AU-05 轻量需求自动生成（首次保存脚本/配置时生成 demand_id 与轻量需求）→ 未立项，M4.2 启动前 Grooming 立项', '[P1 候选池 M4.2] 自动化编排发布/启停/回滚可审计', '[P1 候选池 M4.2] 扩展能力经平台动态工具目录接入', '[P1 候选池 M4.2] 沙箱多实例水平扩展与节点宕机任务恢复验收通过', '[P1 候选池 M4.2] 需求附件解析仅产草稿并可回填表单，批量审核不代审批']
  },
  {
    key: 'M4.5',
    name: 'M4.5 数据源通用化与多源任务',
    iteration: '迭代五',
    weeks: '3-4 周',
    status: 'done',
    goal: '数据源拆为凭证/连接/采集参数/参数变量四层（凭证独立维护与引用、同一连接按需求关联改参数复用）；需求可关联多个数据源并按 A 方案「每源一任务」执行，结果按源分表、治理按源独立；承接迭代三遗留（Phase2.10 L-04）：FILE/API 样例 schema 稳定性与凭据安全表单（凭据不经对话/模型）；按 Phase2.11 保持 6 项整体已承诺（凭据安全表单 P0，FILE/API 样例稳定性 P1 候选）。M4.5 批次一已落地（Phase2.14）：V33 凭证中心（credential 表 + /api/v1/credentials + credential:view/manage）、source-type-registry（/api/v1/source-types 与 /sources/{id}/schema）、source-config-layers（credentialRef/defaultConfig/configVersion 四层拆分与运行时合并、AuthInjector 认证注入，修复 API 嵌套 headers 明文与数据服务无认证注入）；前端凭证中心页 /credentials 与数据源表单凭证选择/默认采集参数。M4.5 批次二已落地（Phase2.15）：V34 demand_source 与 collect_job.demand_source_id/source_key、result/V3 执行日志源标识；ParamTemplateResolver 系统/业务变量与模板解析（SQL 参数化/标识符白名单/HTTP 编码/路径防穿越）；需求 1:N 多源绑定（source-bindings CRUD、按绑定试运行、状态按绑定派生）；A 方案每源一任务（按绑定建任务、执行上下文按绑定四层合并+变量解析、结果按源分表、SourceRateLimiter 同源限流、timeline/DAG/执行日志带源标识、AI 工具按绑定查询与带参试运行）；M4.5 6 项已承诺能力全部落地（sandbox-credential-vault 已随 M4.1 批次三 Phase2.16 落地）',
    criteria: ['[P0] 同一凭证/连接可被多个数据源与需求复用，关联时改采集参数即可采集，无需新建数据源', '[P0] 凭证明文不落库不进日志，API 嵌套 headers 与数据服务认证统一由凭证中心注入', '[P0] 需求多源绑定后各源任务独立成功/失败/水位/告警，结果按源分表且映射不串', '[P0] 存量单源需求与旧配置双读兼容不回退', '[P1 候选] FILE/API 样例 schema 稳定可推断，凭据仅由数据源/凭证中心安全表单录入，对话与模型只见脱敏摘要']
  },
  {
    key: 'M5',
    name: 'M5 上线与运营',
    iteration: '上线阶段',
    weeks: '—',
    status: 'planned',
    goal: '容灾演练、运维手册与全量发布',
    criteria: ['稳定观察期无 P1/P2', '连续 7 天稳定运行']
  },
  {
    key: 'M5.5',
    name: 'M5.5 非结构化数据采集',
    iteration: '迭代六前置专项',
    weeks: '8-10 周（分四期）',
    status: 'planned',
    goal: '提前至数据消费与运营闭环（M6）之前立项：在既有需求/数据源/映射/结果表/权限审计主链路上补齐「原件层 + 解析层 + 结果层 + 检索层」：原件资产与对象存储、非结构化来源适配器与连接器、解析编排与结果包（OCR/PDF/表格/ASR/网页正文）、结果建模与引用、解析质量与人工校对、切片与语义检索、自由文本敏感发现与原件生命周期；P0 元数据台账与 P1 解析型结构化行先行，P2/P3 随 M8/M10/M12 增强；协同承接迭代三遗留：需求附件深度解析（Phase2.10 L-01）与平台知识库切片检索（Phase2.10 L-06）；按 Phase2.11 重基线：P0 最小集 4 项（原件台账/解析结果包/结果引用建模/人工校对）与 M6 并行、不阻塞 M6；连接器/切片检索/自由文本敏感与生命周期入候选池并入 M8/M10/M12',
    criteria: ['[P0] 文档台账元数据行（原件引用型）可采集入库且原件授权访问', '[P0] 解析型采集经结果包与唯一受控入库入口落表，长任务可重试/取消/幂等', '[P0] 同文档重解析不重复入库且版本可追溯，原文不落结果表', '[P0] 解析质量可统计、低置信度可隔离与人工校对', '[P1 候选池] 语义检索可追溯到原文定位且越权 0 放行', '[P1 候选池] 自由文本敏感识别与保留期/合规删除可审计', '[P1 候选池] 需求附件与平台知识库可复用解析/切片产物（协同 L-01/L-06）']
  },
  {
    key: 'M6',
    name: 'M6 数据消费与运营闭环',
    iteration: '迭代六',
    weeks: '4-6 周',
    status: 'planned',
    goal: '把采集结果从“可查可导出”升级为可发布、可订阅、可对账、可度量的数据产品：数据服务与订阅授权、结果 Sink 反向同步、语义层与自然语言查询、跨源对账、消费价值度量；按 Phase2.11：P0 承诺为数据服务发布、订阅授权、结果 Sink、跨源对账；语义层/NL2SQL/消费度量入候选池（触发器：出现真实消费方）',
    criteria: ['[P0] 结果表可发布为受控服务并按订阅/配额/脱敏授权', '[P0] Sink 投递幂等可补偿且不影响入库主链路', '[P1 候选池] 自然语言查询只读、越权与注入 100% 拦截', '[P0] 对账差异可定位到主键并联动告警']
  },
  {
    key: 'M7',
    name: 'M7 采集规模化与运行可靠性',
    iteration: '迭代七',
    weeks: '4-6 周',
    status: 'planned',
    goal: '支撑任务与数据量增长：统一触发中心、回填/重放、执行器水平扩展与优先级 SLA、全局止血开关、值班升级与通知偏好、外部可观测接入；统一触发中心同时承接 MQ 事件异步触发 Agent 流水线/对话任务（Phase2.10 L-08）；按 Phase2.11：P0 为触发中心（含 L-08）、回填重放、全局止血、告警升级；执行器扩展/SLA 优先级/通知中心/OpenTelemetry 入候选池（触发器：任务数达数百级）',
    criteria: ['[P0] 多触发器幂等去重且可追溯', '[P0] 回填/重放不损坏增量水位且不重复落库', '[P1 候选池] 多执行器不重复执行且节点宕机可恢复', '[P0] 未确认告警可按升级链触达，全局暂停可控可审计', '[P0] MQ/Kafka 事件可幂等触发 Agent 任务且失败不阻塞主链路（L-08）']
  },
  {
    key: 'M8',
    name: 'M8 治理智能与合规深化',
    iteration: '迭代八',
    weeks: '5-7 周',
    status: 'planned',
    goal: '从人工配置规则走向自动发现与全生命周期合规：敏感发现、质量规则 DSL 与异常检测、Schema 变更影响与修复建议、数据标准、生命周期归档与合规删除、审计防篡改、外部 KMS/国密与信创适配；承接迭代三遗留：异常行字段级下钻与治理规则批量应用（Phase2.10 L-05）；按 Phase2.11：P0 为敏感发现、质量规则 DSL（含 L-05）、生命周期与合规删除、审计防篡改、KMS 轮换、国密信创（私有化交付硬指标）；Schema 漂移与数据标准入候选池',
    criteria: ['[P0] 敏感字段自动发现建议准确且人工确认后生效', '[P1 候选池] 源结构变更可定位受影响对象并生成修复草稿', '[P0] 到期数据按策略归档/删除且可追溯', '[P0] 密钥可轮换且国密/信创环境主链路验证通过', '[P0] 异常行可按字段下钻定位证据，治理规则批量应用前可预览影响面且人工确认后审计（L-05）']
  },
  {
    key: 'M9',
    name: 'M9 生态扩展与平台化',
    iteration: '迭代九',
    weeks: '5-7 周',
    status: 'planned',
    goal: '开放连接器插件 SDK 与边缘采集探针、DataOps 配置即代码与环境发布、可配置审批流、协作订阅与消息中心、计量计费配额、模板与行业方案市场；按 Phase2.11 改为条件启动（触发式）：触发器为 ≥3 个外部连接器/插件化诉求或客户合同要求，启动后第一批为 connector-plugin-sdk 与 dataops-config-as-code',
    criteria: ['[触发式] 新增连接器/探针不改主流程且受签名与审计约束', '[触发式] 配置包不含明文凭据且可校验回滚', '[触发式] 审批流多级/会签/条件路由可配置', '[触发式] 用量可核对、配额生效、模板安装仅生成草稿']
  },
  {
    key: 'M10',
    name: 'M10 AI 治理与智能深化',
    iteration: '迭代十',
    weeks: '4-6 周',
    status: 'planned',
    goal: '把 AI 能力做成可控、可审计、可成本运营的组织级智能：AI 治理控制台与模型路由、多模态采集辅助、测试数据合成、需求/映射智能推荐、对账归因与运维助手；承接迭代三遗留：知识库管理与混合检索（ai-knowledge-hub，L-06）、按 source_type 专精路由（L-07）、Token 用量明细与成本分摊（L-09）、对话治理深化（L-10）；按 Phase2.11：P0 为 ai-knowledge-hub（L-06）、ai-governance-console 最小集（L-07/L-09）、ai-multimodal-ingest 最小（复用 M5.5 解析）；数据合成/智能推荐/对账归因/运维助手深化入候选池',
    criteria: ['[P0] 模型路由/成本分摊/红线策略可审计', '[P0] 多模态产物仅经结果包受控入库', '[P1 候选池] 合成数据不可还原真实个体', '[P0] 所有 AI 建议均为草稿且人工确认后生效', '[P0] 知识检索可溯源到文档/版本/片段且越权 0 放行（L-06）', '[P0] Token 用量可核对并按部门/需求分摊（L-09）']
  },
  {
    key: 'M11',
    name: 'M11 容量底座与多租户',
    iteration: '迭代十一',
    weeks: '6-8 周',
    status: 'planned',
    goal: '面向千亿结果行、千万级业务元数据与千万 QPS 峰值打底座：多租户隔离与租户分级、业务元数据分片与读写分离、结果逻辑表与统一分区大表、IngestService 前置 Kafka 写入缓冲与异步双写、去重分层、权限决策缓存与脱敏投影、审计流式化；按 Phase2.11 触发式：按业务量触发器启动，先做 M11.1 最小底座（tenant_id / 逻辑结果表抽象 / 权限决策缓存 / 统一查询网关最小），其余按触发器分批',
    criteria: ['跨租户访问 0 放行，租户配额与分片路由生效', '千万级需求/字段元数据下 CRUD 与查询 p99 < 100ms', '物理结果表数量可控，存量结果表双读兼容且分区裁剪生效', '峰值 10 万行/秒写入不阻塞主链路，端到端可见 < 1s，缓存/点查 p99 < 50ms，源站 1 万 QPS 压测通过']
  },
  {
    key: 'M12',
    name: 'M12 千亿湖仓与极速访问服务',
    iteration: '迭代十二',
    weeks: '8-10 周',
    status: 'planned',
    goal: '湖仓统一存储与查询、列存 MPP 与物化视图、统一查询网关与查询预算、多级结果缓存与租户作用域键、推送优先消费分流、Kafka 消息化流出与数据资产目录：支撑千亿行长期保留、冷热统一秒级查询与热点毫秒级响应；按 Phase2.11 触发式：单表 > 20 亿行或复杂分析 P95 > 5s 持续出现时启动',
    criteria: ['10^11 行长期保留可查且冷热统一无需恢复等待', '热点/物化查询 p99 毫秒级，复杂查询保底 P95 秒级', '可推送场景 90%+ 走推送，源站回源受控', '多租户并发隔离压测通过，列存/湖仓/缓存故障自动回退']
  },
  {
    key: 'M13',
    name: 'M13 云上托管与单元化弹性',
    iteration: '迭代十三',
    weeks: '8-12 周',
    status: 'planned',
    goal: '云上托管组件抽象与迁移、单元化与多可用区多活、边缘缓存与快照静态化、弹性扩缩与容量门禁、租户成本分摊 FinOps、私有化轻量降级交付档：支撑千万 QPS 峰值与多租户规模化运营；按 Phase2.11 触发式：并发峰值 > 5 万 QPS 或多可用区容灾/单元化为合同要求时启动',
    criteria: ['千万 QPS 峰值模拟下 ≥99.9% 命中边缘/缓存/推送，源站回源 ≤ 1 万 QPS', '同可用区缓存 p99 毫秒级，租户级 RTO/RPO 达标', '压测门禁不达标阻断发布，弹性扩缩生效', '成本可按租户核算，私有化轻量档回归通过并可升级迁移']
  },
  {
    key: 'FUTURE',
    name: '远期演进',
    iteration: 'PRD 11.x 扩展',
    weeks: '按需评估',
    status: 'planned',
    goal: '核心稳定与规模达标后再启动：CDC 实时采集、端到端自动采集流水线与受控能力生态（第三方技能/MCP/连接器）；此前 multi-tenant、lakehouse、kafka-stream、asset-catalog 已由 M11~M13 承接；按 Phase2.11 为触发式，需单独立项评审后启动',
    criteria: ['核心链路稳定性与容量达标后评估启动']
  }
]

export const CAPABILITIES: Capability[] = [
  // ===== 工程底座 =====
  {
    key: 'base-dualds',
    name: '双数据源与自动迁移',
    moduleKey: 'BASE',
    stageKey: 'M0',
    status: 'done',
    fr: '基础设施',
    progress: 100,
    desc: '业务库 sdp_biz 与结果库 sdp_result 物理分离，启动时按版本顺序执行迁移脚本，兼容 MySQL 5.7。',
    points: ['Hikari 双连接池 biz/result', 'SchemaMigrator 顺序执行 V{n}__*.sql', '健康检查暴露双数据源状态'],
    api: 'GET /actuator/health',
    acceptance: '双数据源与 Redis/RabbitMQ 组件均 UP'
  },
  {
    key: 'base-redis',
    name: 'Redis 锁与幂等',
    moduleKey: 'BASE',
    stageKey: 'M0',
    status: 'done',
    fr: '基础设施',
    progress: 100,
    desc: '分布式锁与任务幂等键，Redis 不可用时自动降级为进程内实现，避免主链路受阻。',
    points: ['分布式锁组件', 'SDP_REDIS_ENABLED 开关降级', '幂等键防重复投递']
  },
  {
    key: 'base-mq',
    name: 'RabbitMQ 任务投递',
    moduleKey: 'BASE',
    stageKey: 'M0',
    status: 'done',
    fr: '基础设施',
    progress: 100,
    desc: '任务按队列投递至执行器，失败按 TTL 重试队列退避，可关闭走进程内异步执行。',
    points: ['执行器消费队列', 'TTL 退避重试', 'SDP_MQ_ENABLED 可切换进程内执行'],
    api: 'sdp.mq.enabled'
  },
  {
    key: 'base-minio',
    name: 'MinIO 对象存储',
    moduleKey: 'BASE',
    stageKey: 'M0',
    status: 'done',
    fr: '基础设施',
    progress: 100,
    desc: '导出文件与归档走 S3 兼容对象存储，按运行环境可降级为本地存储。',
    points: ['导出桶 sdp-export / 归档桶 sdp-archive', '预签名 URL 下载', 'LocalExportStorage 兜底']
  },
  {
    key: 'base-deploy',
    name: '容器化交付产物',
    moduleKey: 'BASE',
    stageKey: 'M0',
    status: 'done',
    fr: '部署形态',
    progress: 100,
    desc: '前后端 Dockerfile、Nginx 反向代理与 docker-compose 一键编排，私有化优先、云上可迁移；提供生产配置模板与镜像构建脚本。',
    points: ['Dockerfile.backend / frontend', 'nginx.conf 反向代理与静态托管', 'release.sh 镜像构建与离线导出', '.env.production.example 生产配置模板']
  },
  {
    key: 'base-cicd',
    name: 'CI/CD 与灰度回滚',
    moduleKey: 'BASE',
    stageKey: 'M0',
    status: 'planned',
    fr: '工程效能',
    progress: 0,
    desc: '镜像仓库、流水线端到端绿灯与灰度发布/快速回滚通路，当前依赖手工构建。',
    points: ['镜像构建与版本标记', '多环境部署流水线', '灰度分组与一键回滚'],
    deps: ['base-deploy'],
    acceptance: '一次构建跑通多环境，流水线端到端绿灯'
  },
  {
    key: 'base-observe',
    name: '可观测底座',
    moduleKey: 'BASE',
    stageKey: 'M2',
    status: 'doing',
    fr: '运维',
    progress: 60,
    desc: '平台内指标与批次链路追踪已上线（运行看板 + 阶段耗时分解），外部指标与日志聚合系统尚未接入。',
    points: ['平台内运行看板与告警指标（已具备）', '批次链路阶段耗时采集（已具备）', '外部指标与日志聚合（规划中）'],
    deps: ['base-deploy'],
    route: '/monitor/traces',
    api: 'GET /api/v1/monitor/overview',
    acceptance: 'PRD 7.6 可观测项齐备（外部指标/日志聚合待接入）'
  },

  // ===== M1 需求与结果映射 =====
  {
    key: 'demand-register',
    name: '需求登记与状态流转',
    moduleKey: 'M1',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-01',
    progress: 100,
    desc: '以 demand_id 为全平台主键的需求登记入口，状态机按规则流转并落需求快照。',
    points: ['分步登记与字段校验', '状态流转规则约束', '需求详情与变更入口'],
    route: '/demands',
    api: 'GET/POST /api/v1/demands',
    acceptance: '登记→审核→生效→建任务主链路可走通'
  },
  {
    key: 'demand-audit',
    name: '需求审核与合规门禁',
    moduleKey: 'M1',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-01/11',
    progress: 100,
    desc: '审核页汇总授权依据与合规结果，未通过门禁的需求不允许生成任务。',
    points: ['审核通过/驳回/关闭/归档', '授权依据校验', '审核动作写审计日志'],
    route: '/approvals',
    api: 'POST /api/v1/demands/{id}/approve'
  },
  {
    key: 'demand-version',
    name: '需求版本与变更留痕',
    moduleKey: 'M1',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-01',
    progress: 100,
    desc: '需求变更走独立入口并自增版本号，历史版本、变更内容与状态流转可追溯。',
    points: ['变更登记页复用', 'version 自增', '变更前后对比与状态流转留痕'],
    route: '/demands',
    api: 'PUT /api/v1/demands/{id}'
  },
  {
    key: 'demand-rich',
    name: '需求富文本与附件',
    moduleKey: 'M1',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-01',
    progress: 100,
    desc: '需求说明支持富文本与内嵌图片，附件统一存储到 MinIO（可降级本地），服务端按白名单清洗 HTML 防 XSS。',
    points: ['富文本白名单清洗（jsoup）', '附件与内嵌图片共用存储', '签名 URL 安全访问附件'],
    route: '/demands',
    api: 'POST /api/v1/demands/attachments'
  },
  {
    key: 'demand-field-add',
    name: '需求变更与字段新增审批',
    moduleKey: 'M1',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-01',
    progress: 100,
    desc: '采集中/已完成需求可提交字段新增申请，审批通过后自动补列并回到原状态；字段新增历史可追溯。',
    points: ['字段新增申请与审批流转', '通过后自动并入当前版本映射', '结果表自动补列'],
    route: '/demands',
    api: 'POST /api/v1/demands/{id}/field-additions'
  },
  {
    key: 'mapping-complete',
    name: '技术映射补全',
    moduleKey: 'M1',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-02',
    progress: 100,
    desc: '审核通过后由采集执行者补全源字段、结果表 key 与转换规则，不重新审核、不升版本；映射不完整时拦截建任务与执行。',
    points: ['待补全状态门禁拦截建任务/执行', '源字段或 tableKey 变化才重置水位', '旧空表自动清理并补建结果表'],
    route: '/demands',
    api: 'PUT /api/v1/demands/{id}/technical-mappings'
  },
  {
    key: 'result-table-1to1',
    name: '按需求独立结果表（多表）',
    moduleKey: 'M1',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-02',
    progress: 100,
    desc: '需求默认表与数据服务子表 1:N 独立建表，物理表名按 r_<demandId>[_<tableKey>] 生成，按月分区并支持一键同步表结构。',
    points: ['ResultTableMeta 元数据登记', '动态建表/补列与按月分区', '历史宽表数据回填与结构同步'],
    api: 'POST /api/v1/results/tables/sync'
  },
  {
    key: 'field-mapping',
    name: '字段映射与清洗引擎',
    moduleKey: 'M1',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-02',
    progress: 100,
    desc: '入湖前按 action 分流执行映射、清洗与类型转换，脏数据按规则拦截。',
    points: ['FieldMappingEngine action 分流', '类型转换与默认值', '空值/异常值处理'],
    api: 'GET /api/v1/results/mapping'
  },
  {
    key: 'watermark',
    name: '增量水位线与断点续传',
    moduleKey: 'M1',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-02',
    progress: 100,
    desc: '按需求维护水位线，增量拉取可从中断批次继续，避免重复与漏采。',
    points: ['WatermarkStore 持久化水位', '批次断点续传', '增量窗口计算']
  },
  {
    key: 'dedup',
    name: '两级去重',
    moduleKey: 'M1',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-02',
    progress: 100,
    desc: 'data_md5 指纹结合结果库唯一索引实现两级去重，保证"不丢不重"。',
    points: ['DedupService 指纹计算', '唯一索引兜底', '重复行计数入执行日志']
  },
  {
    key: 'result-query',
    name: '结果查询与详情',
    moduleKey: 'M1',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-02',
    progress: 100,
    desc: '按结果表选择查询（默认表/子表），动态列头来自字段映射，支持分页加载、行详情、字段映射查看与质量分展示。',
    points: ['按结果表切换与表信息条', '动态列头与分页加载', '行详情与字段映射抽屉'],
    route: '/results',
    api: 'GET /api/v1/results/tables'
  },
  {
    key: 'result-export',
    name: '结果导出与下载',
    moduleKey: 'M1',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-02',
    progress: 100,
    desc: '导出任务异步生成文件并落对象存储，返回预签名地址供直接下载；导出仅校验 result:export 权限，无需额外审批。',
    points: ['异步导出任务', '导出记录追踪', '预签名 URL 下载'],
    route: '/results',
    api: 'POST /api/v1/results/export'
  },

  // ===== M2 数据源与合规 =====
  {
    key: 'source-register',
    name: '数据源注册与凭据加密',
    moduleKey: 'M2',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-07',
    progress: 100,
    desc: '数据源连接配置落库前以 AES-256 加密凭据，界面仅回显掩码。',
    points: ['连接配置编辑与校验', 'SDP_CRYPTO_KEY 凭据加密', '凭据掩码回显'],
    route: '/sources',
    api: 'GET/POST /api/v1/sources'
  },
  {
    key: 'source-probe',
    name: '连通性探测与健康状态',
    moduleKey: 'M2',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-07',
    progress: 100,
    desc: '保存前与运行中均可探测数据源连通性，结果沉淀为健康状态与探测记录。',
    points: ['即时连通性测试', '探测记录留痕', 'health_status 更新'],
    route: '/sources',
    api: 'POST /api/v1/sources/{id}/test'
  },
  {
    key: 'source-service',
    name: '数据服务采集对接',
    moduleKey: 'M2',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-07',
    progress: 100,
    desc: '数据源支持数据库直连与数据服务（SERVICE）两类；数据服务对接采集执行服务（5600），按统一接口目录配置平台/动作并增量读取采集结果库。',
    points: ['平台/接口目录统一维护', '触发采集并轮询后台任务状态', '按结果表映射增量读取 data_center'],
    route: '/sources',
    api: 'GET /api/v1/sources/service-catalog'
  },
  {
    key: 'source-type-registry',
    name: '数据源类型注册表与 SourceApi 收口',
    moduleKey: 'M2',
    stageKey: 'M4.5',
    status: 'done',
    fr: 'FR-07',
    progress: 100,
    desc: '数据源模块解耦：以类型注册表统一 DB/FILE/API/SERVICE/AI_SCRIPT 能力，声明 connectionSchema/credentialSchema/bindingSchema/bindingKeys/variables/capabilities，收口适配接口与连接配置单一事实源，驱动后端校验、前端动态表单与 AI schema。M4.5 批次一已落地（Phase2.14）：SourceTypeRegistry 声明 5 类契约驱动后端校验/前端凭证选择/AI schema，新增 GET /api/v1/source-types 与 GET /api/v1/sources/{id}/schema；外部连接器按注册表扩展归 M4.2/M9。',
    points: [
      '按 source_type 注册适配器与能力声明（schema/采样/执行/配置表单）（已落地）',
      '类型注册表声明 connectionSchema/credentialSchema/bindingSchema/bindingKeys/variables/capabilities（已落地）',
      'SourceApi 新增 resolveRuntimeConfig 委托 SourceConfigResolver，AgentToolService 已改用四层解析；SourceApiImpl 旧方法与绑定层收口已随批次二完成',
      '连接配置单一事实源与配置版本校验；GET /api/v1/source-types 与 /sources/{id}/schema 下发元数据（已落地）',
      '全类型 schema 推断与凭据安全表单/托管（凭据仅由凭证中心/数据源页面录入，对话与模型只见脱敏摘要；FILE/API 样例 schema 稳定性、数据源/凭证动态表单与 AI 侧按绑定带参样例推断均已落地）',
      '外部数据连接器（SaaS/消息/对象存储/第三方 MCP 数据源）按注册表扩展，AI 只读连接器沿用同一能力声明（归 M4.2/M9）'
    ],
    deps: ['source-service'],
    acceptance: '新增数据源类型不改业务主流程；前端表单、后端校验、AI schema 与采集执行均由统一注册表驱动',
    api: 'GET /api/v1/source-types · GET /api/v1/sources/{id}/schema · GET/POST /api/v1/sources'
  },
  {
    key: 'credential-vault',
    name: '凭证中心与引用保护',
    moduleKey: 'M2',
    stageKey: 'M4.5',
    status: 'done',
    fr: 'FR-07',
    progress: 100,
    desc: '账号、密码、Token、AK/SK 与认证头从数据源连接配置中抽出独立维护：按 authType 声明加密字段（复用 AES-256/GCM），掩码回显、可复用、可轮换、被引用时禁止删除；修复 API 嵌套 headers 明文落库与数据服务无认证注入。M4.5 批次一已落地（Phase2.14）：V33 credential 表 + m2credential（9 种 authType 声明/加密/掩码/轮换/usages/引用保护/审计）、AuthInjector 统一注入 API 与数据服务请求、前端凭证中心页 /credentials（动态表单与引用弹窗）。',
    points: [
      '独立 credential 表与 m2credential 模块：authType（NONE/DB_PASSWORD/BASIC/BEARER/API_KEY/AK_SK/SERVICE_TOKEN/CUSTOM_HEADERS/OAUTH2 预留）（已落地）',
      '按 authType 声明敏感字段加密与掩码回显，编辑回传 ****** 保留旧密文（已落地）',
      '凭证列表/详情仅返回摘要，支持 rotate 轮换与 usages 反查引用方（已落地）',
      '被数据源引用时禁止删除；创建/更新/轮换/绑定/解绑/引用测试均审计且不记明文（已落地）',
      '与入站 api_credential 不复用；远期作为 sandbox-credential-vault 平台统一出站凭证事实源（凭证中心已就绪，沙箱凭据托管归 M4.2）',
      '统一 AuthInjector：Basic/Bearer/API_KEY/自定义头/Service Token 注入 API 与数据服务请求（已落地）',
      '凭据安全表单（Phase2.10 L-04）：凭据仅由凭证中心/数据源页面录入，对话与模型只读取脱敏摘要，凭据不经对话与模型（已落地）'
    ],
    deps: ['source-type-registry'],
    api: 'GET/POST /api/v1/credentials · POST /api/v1/credentials/{id}/rotate · GET /api/v1/credentials/{id}/usages',
    acceptance: '同一凭证可被多个数据源引用，删除被引用凭证被拦截，更新凭证后无需改数据源即可生效；接口/日志/审计/前端无明文凭据，嵌套 headers 敏感键落库为 ENC(...)'
  },
  {
    key: 'source-config-layers',
    name: '数据源四层拆分与通用配置',
    moduleKey: 'M2',
    stageKey: 'M4.5',
    status: 'done',
    fr: 'FR-07',
    progress: 100,
    desc: '数据源连接配置拆为「连接定位 / 凭证引用 / 默认采集参数」：同一数据库、接口、文件、数据服务只需注册一次连接，不同需求在关联时按类型 bindingKeys 白名单覆盖 sql/table/path/url/endpoint/params 等采集参数即可采集，无需复制新建数据源。M4.5 批次一已落地（Phase2.14）：data_source 新增 default_config/config_version 并启用 credential_ref；SourceConfigResolver 四层合并（connection < credential 展开 < default_config < 绑定覆盖）与白名单校验；绑定凭证时剥离内联凭据与敏感请求头；旧内联 conn_config 双读兼容；数据源表单支持凭证选择与默认采集参数。',
    points: [
      'conn_config 瘦身为连接定位；启用 credential_ref；新增 default_config 与 config_version（已落地）',
      'SourceTypeRegistry 声明 connectionSchema/credentialSchema/bindingSchema/bindingKeys/variables/capabilities，驱动校验、表单与 AI schema（已落地）',
      '运行时合并顺序：connection < credential 展开 < default_config < 绑定 source_config < 系统变量注入，白名单禁止覆盖连接与凭证键（四层合并、白名单与系统变量注入均已落地）',
      '兼容双读旧 conn_config 整包，编辑保存或迁移后归一；保持 SourceAdapter.fetch(config, maxRows) SPI 不变（已落地）',
      'test(id, bindingParams) 区分连接探测与带参试运行；Robots 校验按绑定目标；File rootPath 规范化防路径穿越（均已落地）'
    ],
    deps: ['source-type-registry', 'credential-vault'],
    api: 'GET /api/v1/source-types · GET /api/v1/sources/{id}/schema',
    acceptance: '同一连接可在不同需求填不同采集参数正常采集，无需新建数据源；绑定参数不能覆盖连接/凭证键；旧数据双读兼容不回退'
  },
  {
    key: 'param-variables',
    name: '参数变量与模板解析',
    moduleKey: 'M2',
    stageKey: 'M4.5',
    status: 'done',
    fr: 'FR-07',
    progress: 100,
    desc: '采集参数支持参数变量模板：系统变量（now/today/watermark/lastSuccessTime/batchNo/maxRows/page/cursor）由执行期注入，业务变量（shopId/bizDate/tenantId 等）随数据类型在 bindingSchema/variables 中声明定义、在需求关联时填值。M4.5 批次二已落地（Phase2.15）：ParamTemplateResolver 统一解析 ${var} 与 ${var:default}，DB SQL 参数化（? 绑定）/标识符白名单、HTTP query/header/body 编码与路径防穿越，系统变量注入执行链路；变量定义随 SourceTypeRegistry.variables 下发并有单测覆盖。',
    points: [
      '系统变量（now/today/watermark/lastSuccessTime/batchNo/maxRows/page/cursor）由执行上下文与水位自动注入（已落地）',
      '业务变量定义随类型注册表 bindingSchema/variables 下发，前端动态渲染变量表单与必填校验（已落地）',
      'ParamTemplateResolver 统一解析模板，SQL 参数化/标识符白名单与 HTTP 编码防注入（已落地）',
      '变量缺失、引用明文凭据或越界取值即报错，失败不执行采集（已落地）',
      '执行期变量快照写入执行日志与 trace 属后续增强（当前执行日志已记录来源标识 demand_source_id/source_key/source_id）'
    ],
    deps: ['source-config-layers'],
    api: 'GET /api/v1/source-types（含 variables 定义） · PUT /api/v1/demands/{id}/source-bindings/{bindingId}',
    acceptance: '同连接不同需求可传不同变量值正确采集；必填变量缺失被拦截；SQL 注入/路径穿越/请求注入字符不生效'
  },
  {
    key: 'demand-multi-source',
    name: '需求多源绑定与参数配置',
    moduleKey: 'M1',
    stageKey: 'M4.5',
    status: 'done',
    fr: 'FR-01/07',
    progress: 100,
    desc: '一个需求可 1:N 绑定多个数据源（demand_source），每条绑定含 source_key、采集参数与变量值；在关联弹窗中按 bindingSchema 填写参数、可试运行校验，映射完整性与需求状态按绑定派生。M4.5 批次二已落地（Phase2.15）：V34 新建 demand_source 与 source-bindings CRUD（GET/POST/PUT/DELETE /api/v1/demands/{id}/source-bindings）、sourceKey 规则与唯一性校验、绑定白名单与变量校验、按绑定试运行（POST /api/v1/sources/{id}/test 带 bindingParams）、存量单源回填 default 绑定。',
    points: [
      '新增 demand_source（demand_id/source_id/source_key/source_config/sort_no/status，唯一键 demand_id+source_key）（已落地）',
      'SdDemandSourceDialog 支持多源绑定与按类型自定义参数/变量表单、必填校验与默认值预填（已落地）',
      '已绑定列表支持编辑采集参数、更换源、解绑（校验任务与映射）与关联前试运行（已落地）',
      'bindSource/change 与 source-bindings 接口接收绑定参数，白名单校验，拒绝连接/凭证键与缺失必填变量（已落地）',
      '存量 collect_demand.source_id/source_config 回填为默认绑定，单源需求行为不回退（已落地）'
    ],
    deps: ['source-config-layers', 'param-variables'],
    route: '/demands',
    api: 'PUT /api/v1/demands/{id}/source-bindings/{bindingId} · GET /api/v1/demands/{id}',
    acceptance: '同一需求可绑定多个数据源并各自保存参数变量；绑定参数越权/缺变量被拦截；存量单源需求展示与执行不回退'
  },
  {
    key: 'job-multi-source',
    name: '多源任务执行与结果归属（A 方案）',
    moduleKey: 'M8',
    stageKey: 'M4.5',
    status: 'done',
    fr: 'FR-03',
    progress: 100,
    desc: '按 A 方案实现「需求 1:N 源、任务 1:1 源」：每个数据源绑定对应一个独立采集任务，执行上下文从需求唯一源改为任务绑定源；多源由多任务 + DAG/Cron 编排，各源独立成功/失败/水位/告警，结果按源分表复用多结果表机制。M4.5 批次二已落地（Phase2.15）：collect_job 绑定 demand_source_id/source_key（同绑定重复建任务 409、多绑定须指定 demandSourceId）、CollectExecutor 按绑定四层合并与系统/业务变量解析、结果按源分表（tableKey=source_key[__tableKey]）、result/V3 执行日志源标识、timeline/DAG 带源标识、SourceRateLimiter 同源限流、AI 工具按绑定带参查询与试运行。',
    points: [
      'collect_job 新增 demand_source_id / source_key，建任务指定需求+绑定源，source_id 冗余保留（已落地）',
      'CollectExecutor 执行上下文改读任务绑定与四层合并配置 + 变量解析；多轮排空天然按任务隔离（已落地）',
      '结果表按源分表（table_key = source_key[__原 tableKey]），复用 V11 多结果表建表与映射机制（已落地）',
      '水位 watermark_store、去重 scope、质量评分按源独立；单源失败不影响其他源（已落地）',
      'timeline 冲突检测与 DAG 节点按绑定源；同源并发任务接入连接级限流（rate_limit/min_interval 生效，进程内实现）（已落地）',
      '执行日志/timeline/DAG 带源标识（告警/Webhook 按每源独立任务天然隔离）；AI 工具按 demandId+sourceKey/bindingId 查询 schema 与带参试运行（已落地）'
    ],
    deps: ['demand-multi-source', 'exec-log', 'schedule-timeline', 'concurrency'],
    route: '/jobs',
    api: 'POST /api/v1/jobs（指定 demandSourceId） · GET /api/v1/jobs/{id}/logs',
    acceptance: '同一需求绑定 2+ 数据源后各源任务独立成功/失败/重试/水位/告警，结果分表且映射不串；同需求不同源任务不误报冲突，同源并发受限流约束；存量单源需求行为不回退'
  },
  {
    key: 'rate-limit',
    name: '频率约束与错峰',
    moduleKey: 'M2',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-07',
    progress: 100,
    desc: '数据源级 rate_limit 与 min_interval 约束采集频率，调度侧错峰执行。',
    points: ['频率上下限校验', '最小间隔约束', '采集侧信号量控制']
  },
  {
    key: 'desensitize',
    name: '脱敏规则与敏感字段',
    moduleKey: 'M2',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-08',
    progress: 100,
    desc: '按字段名与敏感类型配置脱敏策略，支持优先级与作用域，可在线试跑验证效果。',
    points: ['规则增改与启停', '字段映射命中预览', '规则试跑校验'],
    route: '/compliance/desensitize',
    api: 'GET/POST /api/v1/compliance/desensitize/rules'
  },
  {
    key: 'audit-log',
    name: '全链路审计日志',
    moduleKey: 'M2',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-08',
    progress: 100,
    desc: '需求、数据源、审批、脱敏等关键动作统一落审计，可按业务对象检索。',
    points: ['统一 auditService 埋点', '按业务类型/ID 检索', '操作人与时间可追溯'],
    route: '/compliance/audit',
    api: 'GET /api/v1/audits'
  },
  {
    key: 'classify-level',
    name: '分类分级与用途限制',
    moduleKey: 'M2',
    stageKey: 'M2',
    status: 'done',
    fr: 'FR-08',
    progress: 100,
    desc: '脱敏规则扩展四级数据分级（公开/内部/敏感/机密），机密字段入库 AES-GCM 加密且默认全员遮蔽、仅显式授权角色可解密；需求登记允许用途与共享上限，导出必须登记用途/共享范围并受出境评估约束；数据源可在线校验 robots.txt，判定为禁止时采集执行前拦截。',
    points: ['字段四级分级（公开不脱敏 / 内部按角色 / 敏感默认全员 / 机密加密）', '机密字段入库加密与授权解密', '需求用途声明与导出登记校验', '数据出境评估闭环（未通过不得出境导出）', 'Robots 校验结果留存与执行前拦截'],
    deps: ['desensitize'],
    route: '/compliance/usage',
    api: 'GET/POST /api/v1/compliance/desensitize · GET/PUT /api/v1/compliance/usage · POST /api/v1/sources/{id}/robots-check · POST /api/v1/results/export',
    acceptance: '机密字段库内为密文且未授权角色返回 ***；用途或共享范围超出需求声明、出境评估未通过的导出被拒；Robots 判定禁止的数据源采集被拦截'
  },

  // ===== M3 权限与审批 =====
  {
    key: 'rbac',
    name: 'RBAC 与权限点',
    moduleKey: 'M3',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-04',
    progress: 100,
    desc: '8 类角色按权限点控制菜单与按钮，后端注解鉴权为唯一安全边界。',
    points: ['用户/角色/权限点管理', '菜单按权限动态生成', '注解式接口鉴权'],
    route: '/system/users',
    api: 'GET /api/v1/system/users'
  },
  {
    key: 'approval',
    name: '审批中心',
    moduleKey: 'M3',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-11',
    progress: 100,
    desc: '需求审批与可扩展审批框架，待办角标与审批记录贯穿需求生命周期；数据导出审批已撤销，审批流仅保留需求生效与脚本准入。',
    points: ['待办列表与认领', '通过与驳回意见', '审批结果回写业务状态'],
    route: '/approvals',
    api: 'GET /api/v1/approvals/pending'
  },
  {
    key: 'data-perm',
    name: '行级/字段级数据权限',
    moduleKey: 'M3',
    stageKey: 'M2',
    status: 'done',
    fr: 'FR-04',
    progress: 100,
    desc: '行级数据范围与结果出参字段级脱敏均已生效：需求提交者仅可见本人创建的需求及结果，跨需求协作角色可见全部；脱敏规则可按角色声明生效范围，实现字段级差异化可见性。',
    points: ['角色权限点（31 个）', 'owner_id 行级数据范围', '结果列表/详情/导出字段级脱敏', '脱敏规则按角色生效（role_scope）'],
    deps: ['rbac', 'desensitize'],
    route: '/results',
    api: 'GET /api/v1/results/tables · POST /api/v1/results/export · GET/PUT /api/v1/compliance/desensitize',
    acceptance: '不同角色查询同一需求返回不同行/字段；指定生效角色后仅该角色被遮蔽'
  },
  {
    key: 'sso',
    name: '企业 SSO 接入',
    moduleKey: 'M3',
    stageKey: 'M2',
    status: 'doing',
    fr: 'FR-04',
    progress: 85,
    desc: 'OIDC 授权码流程已上线：登录页按启用提供方展示入口，回调自动建号并按 roleMap 映射角色，支持单点登出；SAML 仍为配置占位。',
    points: ['OIDC 授权码登录（已具备）', '自动建号与角色映射（已具备）', '单点登出（已具备）', 'SAML 适配（占位）'],
    deps: ['rbac'],
    route: '/system/sso',
    api: 'GET/POST /api/v1/sso/providers · GET /api/v1/auth/sso/{providerId}/authorize',
    acceptance: 'SSO 登录与本地账号并存可切换'
  },

  // ===== M4 质量治理 =====
  {
    key: 'quality-score',
    name: '入库质量评分',
    moduleKey: 'M4',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-09',
    progress: 100,
    desc: '入库前执行质量校验并按阈值评分，低于阈值的批次进入隔离与告警。',
    points: ['QualityChecker 入库前校验', '质量分随结果落库', '阈值可配置 SDP_QUALITY_THRESHOLD']
  },
  {
    key: 'quality-rule',
    name: '质量规则与批次结果',
    moduleKey: 'M4',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-09',
    progress: 100,
    desc: '提供质量规则清单与按需求查询最近批次质量结果的接口能力。',
    points: ['规则清单查询', '最近批次质量结果', '规则按需求或全局生效'],
    api: 'GET /api/v1/quality/rules'
  },
  {
    key: 'quality-board',
    name: '质量治理看板',
    moduleKey: 'M4',
    stageKey: 'M2',
    status: 'done',
    fr: 'FR-09',
    progress: 100,
    desc: '质量总览、趋势、规则 CRUD、批次明细与复算/隔离均已上线，质量分可按批次重算并可视化。',
    points: ['质量总览与趋势看板', '质量规则 CRUD 与启停', '批次复算与异常隔离'],
    deps: ['quality-score'],
    route: '/governance/quality',
    api: 'GET /api/v1/quality/overview · POST /api/v1/quality/batches/recompute',
    acceptance: '质量分可按批次复算并可视化'
  },
  {
    key: 'lineage',
    name: '元数据与血缘图谱',
    moduleKey: 'M4',
    stageKey: 'M2',
    status: 'done',
    fr: 'FR-09',
    progress: 100,
    desc: '以需求、数据源、结果表与字段为节点构建字段级血缘，支持元数据检索与上下游影响分析。',
    points: ['元数据资产同步与检索', '字段级血缘（源字段→结果字段）', '上下游影响分析'],
    deps: ['quality-board'],
    route: '/governance/lineage',
    api: 'GET /api/v1/governance/lineage · POST /api/v1/governance/lineage/sync',
    acceptance: '可追溯结果字段→源字段的完整链路'
  },

  // ===== M5 监控告警 =====
  {
    key: 'alert-center',
    name: '告警中心与处理',
    moduleKey: 'M5',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-10',
    progress: 100,
    desc: '执行失败与质量异常自动生成分级告警，支持认领与处置闭环。',
    points: ['P1/P2/P3 分级', '告警列表与处置', '工作台最近告警卡片'],
    route: '/monitor/alerts',
    api: 'GET /api/v1/alerts'
  },
  {
    key: 'alert-channel',
    name: '多渠道通知、收敛与静默',
    moduleKey: 'M5',
    stageKey: 'M2',
    status: 'done',
    fr: 'FR-10',
    progress: 100,
    desc: '告警按规则收敛后推送服务日志/Webhook/邮件/IM/工单渠道，通知送达可追踪并支持失败退避重试与人工补发；静默窗口内命中规则/任务/级别的通知不再外发。',
    points: ['规则级多渠道（LOG/WEBHOOK/EMAIL/IM/TICKET）', '按规则+任务+重复间隔收敛', '通知记录、退避重试与人工补发', '静默窗口（规则/任务/级别三维，窗口内不外发、不补发）'],
    deps: ['alert-center'],
    route: '/monitor/alerts',
    api: 'GET/POST /api/v1/alerts/rules · GET /api/v1/alerts/notify · GET/POST /api/v1/alerts/silences',
    acceptance: '同一根因在规则重复间隔内不重复轰炸；静默窗口内通知记为「已静默」，人工补发可强制送达'
  },
  {
    key: 'trace',
    name: '运行看板与链路追踪',
    moduleKey: 'M5',
    stageKey: 'M2',
    status: 'done',
    fr: 'FR-10',
    progress: 100,
    desc: '以调度批次为粒度串联拉取、映射、入库、质量与告警的完整执行轨迹，阶段耗时可分解并定位失败环节。',
    points: ['批次执行轨迹与阶段耗时分解', '失败环节定位与错误摘要', '关联质量分、告警与通知记录'],
    deps: ['base-observe'],
    route: '/monitor/traces',
    api: 'GET /api/v1/monitor/overview · GET /api/v1/monitor/traces/{traceId}',
    acceptance: '单批次全链路可回放'
  },

  // ===== M8 调度中心 =====
  {
    key: 'cron-quartz',
    name: 'Cron 调度与集群',
    moduleKey: 'M8',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-03',
    progress: 100,
    desc: 'Quartz JDBC 集群存储，启动时按启用任务同步调度，持锁防重复触发。',
    points: ['Cron 表达式配置', '集群持锁防重', '启动自动同步调度'],
    route: '/jobs',
    api: 'GET /api/v1/jobs'
  },
  {
    key: 'manual-run',
    name: '手动执行与状态回写',
    moduleKey: 'M8',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-03',
    progress: 100,
    desc: '支持立即执行单任务并回写最近执行状态与时间，便于排障验证。',
    points: ['立即执行入口', 'last_exec_status 回写', '工作台快捷执行'],
    route: '/jobs',
    api: 'POST /api/v1/jobs/{id}/run'
  },
  {
    key: 'exec-log',
    name: '执行日志与探测记录',
    moduleKey: 'M8',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-03',
    progress: 100,
    desc: '任务执行过程逐批记录，失败原因与探测结果可在任务详情查看。',
    points: ['执行批次日志', '失败堆栈摘要', '探测记录列表'],
    api: 'GET /api/v1/jobs/{id}/logs'
  },
  {
    key: 'retry-policy',
    name: '失败重试与退避',
    moduleKey: 'M8',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-03',
    progress: 100,
    desc: '按任务配置重试次数与间隔，TTL 队列退避并限制延迟上限。',
    points: ['retry_times / retry_interval', 'TTL 退避队列', 'SDP_RETRY_DELAY_CAP 上限']
  },
  {
    key: 'concurrency',
    name: '并发控制与错峰',
    moduleKey: 'M8',
    stageKey: 'M1',
    status: 'done',
    fr: 'FR-03',
    progress: 100,
    desc: '任务级并发策略与执行器线程池配合，避免同时打爆同一数据源。',
    points: ['并发策略配置', '执行器线程池隔离', '数据源最小间隔联动']
  },
  {
    key: 'dag-orchestration',
    name: 'DAG 依赖编排',
    moduleKey: 'M8',
    stageKey: 'M2',
    status: 'done',
    fr: 'FR-03',
    progress: 100,
    desc: '任务依赖关系、环检测、就绪门控与可视化编排器均已上线，依赖连线可在线编辑并即时校验。',
    points: ['depends_on 依赖配置与环检测', '可视化 DAG 拓扑分层展示', '在线编辑依赖连线', '上游未成功时下游不触发'],
    deps: ['cron-quartz'],
    route: '/jobs/dag',
    api: 'GET /api/v1/jobs/dag · PUT /api/v1/jobs/{id}/dependencies',
    acceptance: '上游失败时下游不触发且可追溯'
  },
  {
    key: 'schedule-timeline',
    name: '调度甘特与冲突视图',
    moduleKey: 'M8',
    stageKey: 'M2',
    status: 'done',
    fr: 'FR-03',
    progress: 100,
    desc: '以时间轴展示各任务未来触发窗口与小时并发占用，自动识别重叠冲突并给出调整建议。',
    points: ['任务触发时间轴（甘特）', '小时并发占用柱', '冲突检测与调整建议'],
    deps: ['concurrency'],
    route: '/jobs/timeline',
    api: 'GET /api/v1/jobs/timeline?hours=',
    acceptance: '可识别并调整时间重叠任务'
  },

  // ===== M6 开放 API =====
  {
    key: 'openapi-auth',
    name: '开放接口签名与限流',
    moduleKey: 'M6',
    stageKey: 'M2',
    status: 'done',
    fr: 'FR-06',
    progress: 100,
    desc: '对外接口采用 HMAC-SHA256 签名、QPS 与配额限流、request_id 幂等回放，凭据可在线管理与轮换。',
    points: ['app_key/timestamp/nonce 验签', 'QPS 与配额限流', 'request_id 幂等回放', '凭据启停/重置密钥/过期时间'],
    route: '/system/openapi',
    api: '/open-api/v1/** · GET/POST /api/v1/openapi/credentials',
    acceptance: '重放与超配额请求被稳定拦截'
  },
  {
    key: 'openapi-doc',
    name: '接口文档门户与 SDK',
    moduleKey: 'M6',
    stageKey: 'M2',
    status: 'doing',
    fr: 'FR-06',
    progress: 90,
    desc: '在线接口文档、签名示例（curl/JavaScript/Python）与在线调试台已上线，下游可按文档完成接入；多语言 SDK 仍待提供。',
    points: ['在线文档与签名示例（已具备）', '在线调试台（已具备）', '多语言 SDK（规划中）'],
    deps: ['openapi-auth'],
    route: '/system/openapi',
    api: 'GET /api/v1/openapi/docs · POST /api/v1/openapi/debug',
    acceptance: '下游按文档可在 1 天内完成接入'
  },
  {
    key: 'webhook',
    name: '结果 Webhook 推送',
    moduleKey: 'M6',
    stageKey: 'M2',
    status: 'done',
    fr: 'FR-06',
    progress: 100,
    desc: '结果就绪后按订阅地址推送签名事件，失败退避重试、超限转人工处理并可手动补偿。',
    points: ['订阅地址与事件配置', 'HMAC 签名投递与退避重试', '失败转人工告警与手动补偿'],
    deps: ['alert-center'],
    route: '/system/webhooks',
    api: 'GET/POST /api/v1/webhooks/subscriptions · GET /api/v1/webhooks/deliveries',
    acceptance: '推送失败可重试且可人工补偿'
  },

  // ===== M7 自动化采集 =====
  {
    key: 'dual-view',
    name: '双视图配置器',
    moduleKey: 'M7',
    stageKey: 'M4',
    status: 'planned',
    fr: 'FR-12',
    progress: 0,
    desc: '表单与配置文本共享单一数据源，双向增量同步且不打断光标。',
    points: ['config_json 单一数据源', '路径级 patch 增量同步', '非法配置保留表单原值并高亮'],
    deps: ['sandbox-runtime'],
    acceptance: '同步延迟 ≤200ms 且无循环更新'
  },
  {
    key: 'script-editor',
    name: '脚本编辑与调试预览',
    moduleKey: 'M7',
    stageKey: 'M4',
    status: 'done',
    fr: 'FR-12',
    progress: 100,
    desc: 'Monaco 按需加载的脚本编辑器，支持参数/依赖声明、AI 草稿 diff 采纳、沙箱内调试预览与结果抽样。M4.1 批次一已落地脚本工作台（/scripts）：Monaco 编辑、参数/依赖/网络白名单声明、静态检查、沙箱试运行与结果抽样、版本快照与回滚、提交审批；批次二已落地 AI 改稿 diff 采纳（POST /api/v1/scripts/{id}/ai-rewrite 返回原文/建议稿/变更说明，工作台行级 LCS diff 弹窗对比，人工确认后仅回填编辑器，不自动保存/试运行/提交）。',
    points: ['Monaco 路由级懒加载', '脚本参数与依赖清单声明', '沙箱内调试运行与预览行数上限', '版本快照、回滚与提交审批（已落地）', 'AI 草稿 diff 对比与采纳（已落地，人工确认仅回填编辑器）'],
    deps: ['sandbox-runtime'],
    route: '/scripts',
    api: 'GET/POST/PUT /api/v1/scripts/** · POST /api/v1/scripts/{id}/check|dry-run|submit-approval|ai-rewrite · GET /api/v1/scripts/{id}/versions',
    acceptance: '调试结果可预览且不影响生产数据'
  },
  {
    key: 'script-test-harness',
    name: '脚本静态检查与样例测试',
    moduleKey: 'M7',
    stageKey: 'M4',
    status: 'done',
    fr: 'FR-12',
    progress: 100,
    desc: '人工与 AI 脚本共用质量门：语法/AST/危险 API/依赖白名单静态检查，基于样例或模拟数据执行断言与输出 schema 校验。M4.1 批次一已落地：ScriptStaticChecker（PY/JS 危险 API、凭据硬编码、路径穿越、内网/元数据地址、网络白名单、依赖白名单、输出契约）与 sandbox-service 沙箱试运行（样例输入、预览行、执行断言），检查报告回显工作台与审批中心，FAIL/过期拦截提交审批与审批通过；批次二已接入按 source_type 每类 ≥20 样本的评测门禁（test:gate）与评测报告归档查询；M4.1 P0 已收口，输出字段与需求技术映射一致性自动校验归 M4.2 候选池。',
    points: [
      '语法、AST、危险 API 与依赖白名单检查（已落地）',
      '样例数据/模拟数据用例执行与结果断言（已落地）',
      '输出字段与需求技术映射一致性校验',
      '检查报告回显脚本编辑页与审批页（已落地）',
      '与 M4 ai-eval-scale 协同：每类 source_type ≥20 样本与脚本语法正确率 ≥95% / 映射准确率 ≥90% 门禁接入 test:gate（Phase2.10 L-03，已落地）'
    ],
    deps: ['script-editor', 'sandbox-runtime'],
    route: '/scripts',
    api: 'POST /api/v1/scripts/check · POST /api/v1/scripts/{id}/check · GET /api/v1/scripts/{id}/runs',
    acceptance: '不合规脚本无法提交审批；报告可定位到行列与字段'
  },
  {
    key: 'template-market',
    name: '采集模板与行业方案市场',
    moduleKey: 'M7',
    stageKey: 'M9',
    status: 'planned',
    fr: 'FR-12',
    progress: 0,
    desc: '沉淀常用采集模板与行业/场景方案包（连接注释 + 需求模板 + 脚本/映射草稿 + 质量规则 + 数据服务），版本与兼容性声明；一键安装到指定环境/租户并生成草稿，人工确认后生效，与 AI 能力目录互通。',
    points: [
      '模板/方案包上架审核、版本与兼容性声明',
      '一键安装到环境/租户并生成需求/映射/任务草稿（不直接发布执行）',
      '安装/升级/卸载可回滚，使用度量与评分',
      '配置包不携带明文凭据，凭据仅引用 credentialId 或导入时人工补录',
      '与 ai-capability-ecosystem 能力目录互通'
    ],
    deps: ['dual-view', 'source-type-registry', 'credential-vault', 'approval'],
    acceptance: '模板安装只生成草稿不直接生效；升级/卸载可回滚；无明文凭据'
  },
  {
    key: 'automation-orchestration',
    name: '自动化执行编排',
    moduleKey: 'M7',
    stageKey: 'M4',
    status: 'planned',
    fr: 'FR-03/12',
    progress: 0,
    desc: '将脚本/配置/API 采集统一为可审批发布的自动化流水线：Cron、事件、DAG 依赖触发，参数与水位贯通，支持试运行、启停、灰度与版本回滚。',
    points: [
      'Pipeline 定义：数据源→任务→映射清洗→质量→入库→通知',
      '触发器：Cron、需求生效事件、上游 DAG 完成、手动试运行（MQ 异步）',
      '审批门禁：仅审批通过版本可启用定时与真实执行，支持停用/回滚/灰度',
      '参数化运行（增量水位、时间窗、业务参数）与失败重试/并发错峰'
    ],
    deps: ['sandbox-service', 'ai-script-sandbox', 'dag-orchestration'],
    acceptance: '未审批脚本无法被调度执行；启停、回滚与触发均可审计'
  },

  // ===== AI 智能体 =====
  {
    key: 'ai-agent',
    name: 'Agent 独立服务与多 Agent 流水线',
    moduleKey: 'AI',
    stageKey: 'M3',
    status: 'done',
    fr: 'FR-05',
    progress: 100,
    desc: '独立 agent-service（Node 24，旁路可降级）内的编排者状态机 + 专职 Agent（需求解析/脚本生成/映射生成）；生成脚本与映射草稿落库，人工确认后提交 FR-11 审批。',
    points: [
      '独立服务 /health、/api/agent/run、/api/agent/submit，经 /api/v1/agent/** 受控代理（JWT + 权限 + 审计）',
      'RECEIVE→配额检查→PARSE→SCRIPT→MAPPING→APPROVAL 状态机，逐阶段写 agent_trace（V27）',
      '脚本草稿落 custom_script、映射草稿落 agent_mapping_draft（V28，审批前隔离）；平台能力经 /api/v1/ai-tools/** 服务令牌调用',
      '三级降级（主模型→轻量模型→模板/规则）与按需求每日 Token 配额 quota-fallback',
      'agent-service 不直连业务库、不持凭据、不执行脚本；不可用返回 50301 不影响人工流程'
    ],
    api: 'GET /api/v1/agent/health · POST /api/v1/agent/run · POST /api/v1/agent/submit',
    acceptance: '生成物一律落草稿，人工确认后方可提交审批；越权率 = 0；服务不可用不影响主流程'
  },
  {
    key: 'ai-assistant',
    name: '对话式 AI 工作台',
    moduleKey: 'AI',
    stageKey: 'M3',
    status: 'done',
    fr: 'FR-05',
    progress: 100,
    desc: '平台内置多角色对话工作台：/ai 三栏页 + 顶栏全局 AI 抽屉，SSE 流式输出与 27 个受控工具（读取 19 / 普通动作 1 / 高危 7），覆盖通用、需求提交、采集执行、审核、数据治理 5 类角色技能。',
    points: [
      '/ai 三栏工作台（会话列表/对话区/角色与快捷） + 全局 AI 抽屉；需求详情「AI 助手」自动携带页面上下文',
      'SSE 事件流（meta/status/delta/tool/card/confirm/done/error）与停止/重试；卡片支持需求/数据源/映射/任务/执行/质量/告警/审批/版本对比/根因/规则建议/合规/审批上下文/可行性/血缘/知识/规则已更新',
      '5 类角色技能（general/submitter/executor/auditor/governor），按登录角色推断默认技能',
      '会话持久化 V29 agent_session / agent_message：按用户隔离、逻辑删除、历史还原工具步骤与确认结果',
      '真实用户身份/角色/权限 HMAC-SHA256 签名透传（X-Agent-User-Context / X-Agent-User-Sig），工具层按权限执行并审计 tool.<name> / assistant.chat'
    ],
    deps: ['ai-agent'],
    route: '/ai',
    api: 'POST /api/v1/agent/chat (SSE) · GET /api/v1/agent/sessions · GET/DELETE /api/v1/agent/sessions/{id}',
    acceptance: '回答基于工具真实数据；未确认不执行写操作；会话严格按用户隔离；AI 不可用不影响人工流程'
  },
  {
    key: 'ai-executor-loop',
    name: '采集执行者 AI 闭环',
    moduleKey: 'AI',
    stageKey: 'M3',
    status: 'doing',
    fr: 'FR-05',
    progress: 95,
    desc: '采集执行助手端到端跑通 需求→数据源→技术映射→任务→执行→结果/质量 闭环：19 个读取工具 + 1 个普通动作（test_source）+ 7 个高危写工具（平台共 27 个受控工具）；get_source_schema 已支持 DB / API / FILE / SERVICE，其中 SERVICE 只读采样采集服务结果表（不触发采集）推断字段并强制脱敏。',
    points: [
      '读取工具覆盖需求概览、数据源列表与脱敏样例 schema（DB/API/FILE/SERVICE，SERVICE 只读采样结果表不触发采集）、任务/执行记录、结果摘要、质量与告警',
      '高危写操作双层门禁：模型只发确认卡片，用户点击确认后经 /api/v1/agent/confirm 执行，工具层再校验 confirmedByUser 与权限（高危 7 个：create_demand/create_source/bind_demand_source/update_technical_mappings/create_job/run_job/update_quality_rule）',
      'update_technical_mappings 支持部分字段合并提交、dataType 归一与 sourceField 继承校验',
      '待补（归入迭代五 M4.5 source-type-registry/credential-vault，见 Phase2.10 L-04）：FILE/API 样例 schema 稳定性与凭据安全表单（真实凭据由数据源页面/凭证中心录入，不经对话与模型）'
    ],
    deps: ['ai-assistant'],
    api: 'POST /api/v1/agent/chat · POST /api/v1/agent/confirm',
    acceptance: '执行者可在对话中完成一次完整采集闭环，7 个高危动作均先确认后执行并审计'
  },
  {
    key: 'ai-requirement-assist',
    name: '需求提交者 AI 辅助',
    moduleKey: 'AI',
    stageKey: 'M3',
    status: 'doing',
    fr: 'FR-05',
    progress: 85,
    desc: '需求提交助手已支持可行性评估与语义查重（assess_demand_feasibility：可行性评分 0~100、阻塞项/注意事项/亮点/建议、bigram 名称相似度 + 字段重合度相似需求候选 Top5 与规范需求草稿）、list_demands 查重、进度追踪，以及经高危确认卡片确认后直接创建采集需求（初始待审核、字段上限 150）；附件解析与草稿回填表单仍在演进。',
    points: [
      '已实现：assess_demand_feasibility 可行性评分与查重（名称 bigram Dice + 字段重合度 + 结果表名相同/名称互含加权，输出 similarity% 与 reasons；top 相似度 ≥60% 记 caution）',
      '已实现：规范需求草稿（draft 可直接作为 create_demand 参数）与逐字段规范校验（resultField/dataType/tableKey/validateRule/transformRule/bizMeaning）',
      '已实现：经高危确认卡片创建采集需求（create_demand，初始「待审核」、归属当前用户、字段上限 150、多结果表 tableKey 与字段校验，对话不支持附件）',
      '规划（归入迭代四 M4 ai-requirement-intake，见 Phase2.10 L-01）：需求附件解析（PRD/截图/清单）与草稿一键回填需求登记页表单；深度解析协同 M5.5 unstructured-parse-pipeline 与 M10 ai-multimodal-ingest'
    ],
    deps: ['ai-assistant'],
    acceptance: '输出可复制回填且不臆造平台对象；创建需求必须确认卡片确认并校验权限/合规要素，不提供编辑/审批写入'
  },
  {
    key: 'ai-review-assist',
    name: '审核者 AI 辅助',
    moduleKey: 'AI',
    stageKey: 'M3',
    status: 'doing',
    fr: 'FR-05',
    progress: 95,
    desc: '审核助手已支持待办汇总、待审对象上下文核验（get_approval_detail 输出风险点、建议与 opinionDraft 审核意见草稿）、需求版本差异对比（get_demand_version_diff）、映射完整性核验、质量与审计参考；审批弹窗已集成「AI 审核建议」抽屉与意见草稿一键复制/回填；批量审核视图与版本关系图仍在演进。',
    points: [
      '已实现：待办汇总、待审对象上下文核验（DEMAND/SCRIPT/MAPPING 风险点、建议与 opinionDraft 审核意见草稿）',
      '已实现：需求版本差异对比（授权依据/用途/共享范围/出境/优先级与字段新增/删除/修改风险提示）',
      '已实现：审批弹窗「AI 审核建议」打开审核助手抽屉并预填待审对象核对提示词；卡片支持「复制审核意见」「回填审批意见」一键填入弹窗意见框',
      '规划（归入迭代四 M4 ai-batch-review，见 Phase2.10 L-02）：批量审核视图与需求版本关系图（批量预填意见，不代审批）'
    ],
    deps: ['ai-assistant'],
    acceptance: '不臆造审批结果与平台对象；审核写入仍由人工在审批中心完成'
  },
  {
    key: 'ai-governance-assist',
    name: '数据治理者 AI 辅助',
    moduleKey: 'AI',
    stageKey: 'M3',
    status: 'doing',
    fr: 'FR-05',
    progress: 95,
    desc: '数据治理助手已支持质量概览与失败批次根因分析（quality_root_cause 含 fieldClues 字段级线索）、质量规则与阈值建议（quality_rule_advice）、update_quality_rule 高危确认后更新规则（fieldName/ruleType/ruleExpr/action/weight/status）、get_lineage_impact 血缘影响解读、治理合规巡检、告警分布与审计摘要。',
    points: [
      '已实现：质量概览与 quality_root_cause 根因分析（rule_detail、执行错误、规则、告警聚合 + fieldClues 字段级线索：validateRule/transformRule/缺失源字段/字段级规则）',
      '已实现：quality_rule_advice 阈值/规则建议与 update_quality_rule（高危确认后写入并审计 rule_update；全局阈值走部署环境变量，批次隔离人工处理）',
      '已实现：get_lineage_impact（按 assetId/demandId/field/direction 汇总节点/边、受影响需求与启用任务、风险与建议）',
      '已实现：governance_compliance_check 出境评估/对外共享/授权依据/停用规则/未关闭高等级告警/高危 AI 操作巡检',
      '已实现：alert_overview 告警分布、audit_summary 审计摘要与处理路径建议',
      '规划（归入迭代八 M8 quality-rule-dsl + lineage，见 Phase2.10 L-05）：异常行字段级下钻与治理规则批量应用（人工确认、影响面预览、审计）'
    ],
    deps: ['ai-assistant'],
    acceptance: '治理建议引用真实批次/告警/审计数据，可定位到处理页面'
  },
  {
    key: 'ai-rag',
    name: '知识检索与提示词版本化',
    moduleKey: 'AI',
    stageKey: 'M3',
    status: 'doing',
    fr: 'FR-05',
    progress: 70,
    desc: 'search_knowledge 已支持平台内置知识库（16 条知识，按分类 category 与 sourceType 过滤、bigram/关键词打分、topK≤5、Redis 热点缓存 600s、matched 命中词提示），提示词/技能版本化与按用户/角色/百分比灰度已落地；规划升级为技能库/历史案例/schema 混合检索与知识库管理界面。',
    points: [
      '已实现：search_knowledge 分类（流程/权限/数据源/映射/任务/结果质量/告警/审批/审计合规/AI/集成/治理）与 sourceType 过滤、命中词 matched、Redis 缓存（sdp:agent:kb:v2:*，TTL 600s）',
      '已实现：promptVersion/skillVersion 版本引用与灰度（AGENT_PROMPT_GRAY_VERSION / AGENT_SKILL_GRAY_VERSION，用户名单→角色名单→稳定哈希百分比，版本随 meta 返回并写入 agent_trace）',
      '规划（归入迭代十 M10 ai-knowledge-hub，见 Phase2.10 L-06）：MySQL 全文索引/向量混合检索与按 source_type 精确匹配加权、回答给出文档来源',
      '规划（归入迭代十 M10 ai-knowledge-hub / ai-governance-console，见 Phase2.10 L-06）：知识库管理界面、文档入库审核与向量化/版本化维护；切片检索协同 M5.5 unstructured-chunk-index'
    ],
    deps: ['ai-assistant'],
    acceptance: '知识命中可溯源、提示词可灰度可回滚'
  },
  {
    key: 'ai-eval',
    name: '评测门禁与幻觉治理',
    moduleKey: 'AI',
    stageKey: 'M3',
    status: 'doing',
    fr: 'FR-05',
    progress: 80,
    desc: '已具备 P1 离线 golden set 回归（10 用例）与对话 golden set（10 用例：工具选择/未确认不执行/越权拦截/版本灰度/JSON 计划模式/审核与治理新工具/可行性评估与血缘影响/知识检索与质量规则高危确认/摘要注入/SSE 心跳），并新增评测门禁 npm run test:gate（用例数下限 10/套件、通过率 ≥95% 才放行）；工具层权限/确认/审计与提示词安全约束齐备；规划扩充每类 source_type ≥20 样本与模型输出语法/映射准确率门禁。',
    points: [
      '已实现：离线 golden set 回归（npm run test:golden，10 用例）',
      '已实现：对话 golden set（npm run test:chat，10 用例，离线 mock 平台+模型）',
      '已实现：评测门禁 npm run test:gate（解析各套件通过率，用例数 <10 或通过率 <95% 退出码 1，支持 AGENT_GATE_MIN_PASS_RATE / AGENT_GATE_MIN_CASES 覆盖）',
      '已实现：五层防护（权限、归属、确认、脱敏 maskForAgent、审计）与只用真实数据约束',
      '规划（归入迭代四 M4 ai-eval-scale，见 Phase2.10 L-03）：每类 source_type ≥20 样本；脚本语法正确率 ≥95% / 映射准确率 ≥90%，不达标阻断灰度'
    ],
    deps: ['ai-agent', 'ai-assistant'],
    acceptance: 'golden set 回归全绿才允许上线，越权与确认绕过用例全部拦截'
  },
  {
    key: 'ai-quota',
    name: 'Token 配额与三级降级',
    moduleKey: 'AI',
    stageKey: 'M3',
    status: 'doing',
    fr: 'FR-05',
    progress: 85,
    desc: 'P1 生成流水线与 P2 对话链路均已接入按自然日 Token 配额、每用户对话限流、用量看板与 agent_trace 联动（stage=CHAT/TOOL）；超限友好提示并保留人工流程。',
    points: [
      '已实现：/api/v1/ai-tools/quota/consume 按自然日+scope 累计（Redis，不可用降级本地计数）；对话 scope=chat:<userId>',
      '已实现：主模型→轻量→模板/规则三级降级与 quota-fallback',
      '已实现：对话配额预检（tokens=0）+ done 帧按实际 tokens 消费并回填 quota；每用户每分钟限流（Redis 固定窗口，降级本地计数）',
      '已实现：每轮对话写 agent_trace（CHAT + TOOL 步骤）与用量看板 /api/v1/agent/usage（今日配额 + 按日 Token）',
      '规划（归入迭代十 M10 ai-governance-console，见 Phase2.10 L-09）：管理端按用户/需求/部门维度查看 Token 用量明细与成本分摊（协同 M9 metering-billing）'
    ],
    deps: ['ai-agent', 'ai-assistant'],
    acceptance: '超限自动降级/提示且不阻断采集主链路；用量可按用户/需求查看'
  },
  {
    key: 'ai-chat-governance',
    name: '对话会话治理与对话配额',
    moduleKey: 'AI',
    stageKey: 'M3',
    status: 'done',
    fr: 'FR-05',
    progress: 100,
    desc: '对话式工作台运营治理已落地：对话 Token 配额与限流、agent_trace 联动、会话搜索/重命名/置顶/导出/保留期清理/长会话摘要、SSE 心跳与前端错误重试、对话 golden set 与版本灰度、模型不支持 tools 时的 JSON 计划模式兜底。',
    points: [
      '已实现：对话配额预检+按实际 tokens 消费（scope=chat:<userId>）与每用户每分钟限流；每轮写 agent_trace（CHAT/TOOL）',
      '已实现：会话搜索（标题+消息内容）、重命名、置顶、导出 Markdown、保留期定时清理（V30 迁移 + AgentChatRetentionJob）、长会话较早轮次摘要注入',
      '已实现：平台代理与 agent-service 双层 SSE 心跳注释帧（: ping）、前端失败/停止消息一键重试',
      '已实现：对话 golden set（10 用例）、评测门禁 npm run test:gate、提示词/技能版本灰度（名单/角色/百分比）、JSON 计划模式兜底'
    ],
    deps: ['ai-assistant'],
    acceptance: '对话用量可控可审计，会话可治理且断线可恢复'
  },
  {
    key: 'ai-capability-hub',
    name: 'AI 能力编排入口与动态工具目录',
    moduleKey: 'AI',
    stageKey: 'M4',
    status: 'planned',
    fr: 'FR-05',
    progress: 0,
    desc: 'agent-service 固定为 AI 编排与交互入口；平台维护统一动态工具目录（内置工具 + 沙箱执行 + 检索 + MCP 外部工具），风险等级与按角色/技能的工具白名单由平台服务端强制，长任务统一异步协议。',
    points: [
      '平台工具目录接口：名称、JSON Schema、label、风险等级（普通/高危）、是否需确认、按角色/技能白名单',
      'agent-service 从静态 registry 改为内置 + 动态目录合并，服务端强校验白名单与确认策略',
      '长任务统一 submit → status → result artifact 异步协议与进度事件，不占对话工具同步超时',
      'agent-service 不加载第三方代码、不持凭据、不直连外部或数据库',
      '承接迭代三遗留（Phase2.10 L-13）：执行者延伸工具（数据源配置草稿、技术映射建议表批量确认、失败批次根因与重试建议、Cron/DAG 依赖与并发建议、脚本草稿快捷技能）经动态工具目录声明风险等级/白名单/确认策略，均草稿或确认后生效'
    ],
    deps: ['ai-assistant', 'sandbox-service', 'source-type-registry'],
    acceptance: '新增执行/检索/编码能力仅通过平台工具目录接入；越权或未授权工具调用 100% 被服务端拦截并审计'
  },
  {
    key: 'ai-mcp-skill-gateway',
    name: '平台 MCP 网关与第三方技能注册表',
    moduleKey: 'AI',
    stageKey: 'M4',
    status: 'planned',
    fr: 'FR-05',
    progress: 0,
    desc: '在 sdp-back 建设 MCP 网关与第三方技能注册表：MCP Server/技能安装须管理员审批、版本与哈希锁定并可扫描停用；外部工具默认按高危确认，凭据由平台托管；提示词+工具白名单型技能优先，含可执行代码的技能一律进沙箱。',
    points: [
      'MCP Server 注册表（地址/鉴权/启用工具/风险等级/超时/限流）与统一执行代理',
      '外部工具描述与返回结果视为不可信输入，截断、脱敏并防提示词注入',
      '第三方技能注册表：版本/哈希锁定、审批安装、灰度启用与一键停用',
      '含可执行代码的技能与第三方依赖一律进沙箱，平台不直接执行'
    ],
    deps: ['ai-capability-hub'],
    acceptance: '未审批或超范围的 MCP/技能不可用；凭据不落入 agent-service 或模型；工具越权与注入用例全部拦截'
  },
  {
    key: 'ai-result-ingest',
    name: 'AI 与沙箱结果受控落库',
    moduleKey: 'AI',
    stageKey: 'M4',
    status: 'done',
    fr: 'FR-05/12',
    progress: 100,
    desc: 'M4.1 批次二已落地（Phase2.13）：统一结果包（schema + rows + previewRows + watermarkHint + artifact sha256/bytes/expiresAt）与平台唯一受控入库入口 IngestService（公共 IngestPipeline：字段映射 → 去重 → 质量评分 → 加密 → 结果表分片写入 → 水位/元数据 touch → Webhook）；CollectExecutor/AI_SCRIPT 与 POST /api/v1/ai-tools/result-envelopes（X-Agent-Token）共用同一入库链，AI 与沙箱不直连业务库或结果表；V32 result_ingest_record 入库台账，幂等键 traceId + artifactSha256 + tableKey（重复提交返回 duplicate 不重复写入），入库前校验需求生效状态/负责人归属/映射完整性/单包行数上限(5000)/产物 TTL 与 sha256 格式，返回脱敏预览行（≤5 行）。',
    points: [
      '结果包契约：schema、行数/大小限制、artifact sha256/TTL、预览行脱敏（已落地）',
      '抽取公共 IngestPipeline：FieldMappingEngine → DedupService → QualityChecker → MaskingService 加密 → ResultTableService/ResultRepository 分片写入 → 水位/元数据 touch → Webhook（已落地）',
      '来源标注 exec_type=ai_generated，幂等键 traceId + artifact sha256（+ tableKey），重复提交不重复写入（已落地）',
      '入库前校验用户归属、需求生效与映射完整性；异常行标记 row_status，临时产物入库后按 TTL 回收（归属/生效/映射/行数/TTL 校验与异常行计数已落地）'
    ],
    deps: ['ai-capability-hub', 'sandbox-task-protocol', 'mapping-complete', 'dedup', 'quality-score', 'classify-level', 'watermark'],
    api: 'POST /api/v1/ai-tools/result-envelopes（X-Agent-Token） · IngestService.ingest / ingestTable',
    acceptance: '任何 AI/沙箱产出只能经 IngestService 写入结果表；字段白名单、类型校验、去重、质量评分、机密字段加密、水位单调与审计全链路生效，无旁路'
  },
  {
    key: 'ai-external-connectors',
    name: '外部数据连接器与 AI 只读检索',
    moduleKey: 'AI',
    stageKey: 'M4',
    status: 'planned',
    fr: 'FR-05/07',
    progress: 0,
    desc: '扩展检索与外部数据连接：内置知识、网页/浏览器检索与外部数据源连接器统一以只读工具接入平台；凭据托管、域名/数据源白名单、限量脱敏与用途/出境约束沿用平台合规。',
    points: [
      '外部连接器（SaaS/消息/对象存储/第三方 MCP 数据源）按数据源类型注册表扩展',
      'AI 只读连接器工具：凭据托管、限时限行、参数化防注入、返回前脱敏',
      '检索结果可溯源；需要持久化时转结果包走 IngestService',
      '对外连接受白名单、Robots 与用途/共享/出境约束'
    ],
    deps: ['ai-capability-hub', 'source-type-registry', 'sandbox-network'],
    acceptance: '检索结果可溯源且限量脱敏；对外连接均经白名单与凭据托管，无明文凭据外泄'
  },
  {
    key: 'ai-script-studio',
    name: 'AI 脚本开发工作台',
    moduleKey: 'AI',
    stageKey: 'M4',
    status: 'done',
    fr: 'FR-05/12',
    progress: 100,
    desc: '在 /ai 工作台与脚本页按需求、数据源类型与字段映射生成参数化脚本骨架（Python3/Node），支持自然语言改稿、diff 采纳、依赖声明与版本草稿；生成物不直接执行。M4.1 批次一已落地：脚本草稿由 agent-service/工作台生成落 custom_script（source_type=ai_generated）+ script_version 快照，自动静态检查并回显风险点，页面内完成试运行/提交审批；批次二已落地自然语言局部改稿与 diff 采纳：POST /api/v1/scripts/{id}/ai-rewrite 经 agent-service /api/agent/script-rewrite（主模型→轻量模型→原文降级）返回原文/建议稿/变更说明（applied=false），工作台行级 diff 对比、人工确认采纳仅回填编辑器（编辑器已有修改时二次确认），不自动保存/试运行/提交审批；M4.1 P0 已收口，模板片段复用归 M4.2 候选池。',
    points: [
      '注入需求/映射/数据源 schema，生成入口契约（参数、分页/水位、返回字段）与样例注释',
      '生成物落 custom_script 草稿并记录模型/提示词/技能版本与来源追溯（已落地）',
      '依赖清单声明（运行时与包白名单）与模板片段复用',
      '承接迭代三遗留（Phase2.10 L-13）：将 P1 脚本草稿生成能力并入工作台「快捷技能」入口（已落地）',
      '自然语言局部改稿与 diff 对比采纳，保留人工编辑优先（已落地）'
    ],
    deps: ['ai-assistant', 'script-editor', 'source-type-registry'],
    route: '/scripts',
    api: 'POST /api/v1/agent/chat（脚本草稿工具） · GET /api/v1/scripts/** · POST /api/v1/scripts/{id}/ai-rewrite（agent-service /api/agent/script-rewrite）',
    acceptance: 'AI 生成脚本 100% 落草稿且可追溯；语法/结构检查通过后方可进入测试'
  },
  {
    key: 'ai-script-debug-loop',
    name: 'AI 脚本沙箱试运行与自修复',
    moduleKey: 'AI',
    stageKey: 'M4',
    status: 'planned',
    fr: 'FR-05/12',
    progress: 0,
    desc: '生成脚本进入沙箱以只读样例/模拟数据 dry-run，收集语法、运行时与字段差异反馈给模型在限定轮次内自修复，收敛后由人工确认。',
    points: [
      '静态检查→沙箱试运行→结果抽样预览（行数/时长限制）',
      '错误定位回传模型自动修复，最多 N 轮且每轮可追溯',
      '修复失败可回退上一版本或改用模板/规则',
      '试运行产物隔离，不写生产结果表'
    ],
    deps: ['ai-script-studio', 'script-test-harness', 'sandbox-runtime'],
    acceptance: '试运行无生产副作用；自修复有轮次上限且每轮可审计'
  },
  {
    key: 'ai-automation-copilot',
    name: 'AI 自动化编排助手',
    moduleKey: 'AI',
    stageKey: 'M4',
    status: 'planned',
    fr: 'FR-05/03',
    progress: 0,
    desc: '通过对话把采集需求转为自动化方案草稿：选择脚本/配置/API 执行方式，生成任务、DAG、Cron、重试与告警策略，完成预检后由人工确认发布。',
    points: [
      '自然语言→自动化方案草稿（任务、DAG 依赖、Cron、重试、并发、告警/静默）',
      '复用平台校验（映射完整性、水位、频率限制、审批/合规状态）并预检冲突',
      '发布/启停等高危动作走确认卡片与审批，AI 不直接启用定时或执行',
      '执行后复盘失败批次并生成重试/调参/修复草稿'
    ],
    deps: ['ai-assistant', 'automation-orchestration'],
    acceptance: '自动化方案仅落草稿；发布/启停必须人工确认与审批'
  },
  {
    key: 'automation-self-healing',
    name: '自动化执行自愈建议',
    moduleKey: 'AI',
    stageKey: 'M4',
    status: 'planned',
    fr: 'FR-05/10',
    progress: 0,
    desc: '自动任务失败、超时或质量异常时，基于执行日志、批次轨迹与水位给出根因归类与处置建议；变更以草稿呈现，人工确认后执行，不自动修改生产脚本。',
    points: [
      '失败根因归类（数据源/网络/字段/脚本/水位/质量）与日志证据引用',
      '重试/退避/水位回退/告警静默等处置建议草稿',
      '修复脚本生成新版本草稿，必须重新试运行与审批',
      '与告警、工单与运行看板联动形成闭环'
    ],
    deps: ['trace', 'retry-policy', 'ai-automation-copilot'],
    acceptance: '自愈建议可溯源到真实日志；任何生产变更均经人工确认与审批'
  },
  {
    key: 'ai-script-sandbox',
    name: 'AI 脚本审批与沙箱执行',
    moduleKey: 'AI',
    stageKey: 'M4',
    status: 'done',
    fr: 'FR-05/12',
    progress: 100,
    desc: '将 AI 生成脚本经静态检查/沙箱试运行与审批后在双运行时沙箱中真实执行，补齐 S4 结构化与 S5 沙箱调试，exec_type=ai_generated，版本与来源可追溯。M4.1 批次一已落地：AI_SCRIPT 占位替换为真实沙箱执行（已生效 + 内容哈希一致 + 检查新鲜三重红线），结果经受控链路落表。',
    points: [
      'custom_script 草稿经检查与试运行后进入 SCRIPT 审批与版本管理',
      'AI_SCRIPT 占位 → 审批后沙箱真实执行，版本哈希与模型/提示词/技能来源追溯',
      'exec_type=ai_generated 与人工/配置脚本共用调度、入库、质量与审计通道',
      '执行失败回传日志与产物摘要，进入 AI 自愈建议或人工处置'
    ],
    deps: ['ai-agent', 'ai-script-studio', 'ai-script-debug-loop', 'script-test-harness', 'sandbox-runtime'],
    route: '/scripts',
    api: 'GET /api/v1/scripts/runtime · POST /api/v1/jobs/{id}/run（AI_SCRIPT 数据源沙箱执行）',
    acceptance: 'AI 脚本与手工脚本同通道检查、审批与执行，未审批版本无法执行'
  },
  {
    key: 'ai-requirement-intake',
    name: '需求附件解析与草稿回填',
    moduleKey: 'AI',
    stageKey: 'M4',
    status: 'planned',
    fr: 'FR-05/01',
    progress: 0,
    desc: '承接迭代三遗留（Phase2.10 L-01）：需求提交者上传 PRD、截图、字段清单等附件，解析为结构化需求要素与字段清单草稿，一键回填需求登记页表单，人工复核后按既有流程提交；create_demand 仍走高危确认卡片与既有校验。',
    points: [
      '受理 PDF/Word/Excel/图片/文本等需求附件，解析输出结构化需求要素、字段清单与多结果表 tableKey 草稿',
      '草稿一键回填需求登记页表单（差异逐项可改；create_demand 仍需确认卡片与权限/字段上限 150/类型/重复校验）',
      '不可信附件内容隔离、大小/页数限制、防提示词注入；解析结果标注置信度与来源片段',
      '深度版面/OCR/表格解析協同 M5.5 unstructured-parse-pipeline 与 M10 ai-multimodal-ingest；原件授权与保留期沿用非结构化口径',
      '解析受权限与数据范围约束，审计留痕；凭据不入附件/对话/模型'
    ],
    deps: ['ai-requirement-assist', 'ai-capability-hub', 'demand-rich'],
    api: 'POST /api/v1/agent/chat（工具化解析附件） · POST /api/v1/demands（草稿回填后人工提交）',
    acceptance: '附件解析结果仅生成草稿并可由人工逐项修正回填；恶意附件/注入内容被隔离；不自动创建或修改需求；凭据不进模型上下文'
  },
  {
    key: 'ai-batch-review',
    name: '批量审核视图与需求版本关系图',
    moduleKey: 'AI',
    stageKey: 'M4',
    status: 'planned',
    fr: 'FR-05/11',
    progress: 0,
    desc: '承接迭代三遗留（Phase2.10 L-02）：为审核者提供待办批量视图（按风险/类型/需求分组，AI 批量生成风险摘要与审核意见草稿）与需求版本关系图（版本→字段/映射/变更/审批因果与继承关系）；批量结论仅为建议，审批仍由人工在审批中心确认。',
    points: [
      '批量审核视图：待办按风险等级/对象类型（DEMAND/SCRIPT/MAPPING）/需求分组，AI 批量生成风险摘要与意见草稿',
      '需求版本关系图：版本、字段变更、映射、审批与变更申请关系可视化，支持定位差异与追溯来源',
      '批量选择预填审核意见，提交仍走审批中心人工确认与既有门禁，不代审批、不绕过审批',
      '高风险项强制单独确认；批量建议与采纳全量审计留痕'
    ],
    deps: ['ai-review-assist', 'approval', 'demand-version', 'lineage'],
    api: 'GET /api/v1/agent/chat（批量审核工具） · GET /api/v1/demands/{id}/versions · POST /api/v1/approvals/**',
    acceptance: '批量视图不改变审批权限与门禁；高风险项需单独确认；结论可回溯到版本/字段/审批数据、不臆造'
  },
  {
    key: 'ai-eval-scale',
    name: '评测样本扩容与准确率门禁',
    moduleKey: 'AI',
    stageKey: 'M4',
    status: 'done',
    fr: 'FR-05',
    progress: 100,
    desc: '承接迭代三遗留（Phase2.10 L-03），M4.1 批次二已落地（Phase2.13）：按 source_type（DB/API/FILE/SERVICE）每类 20 条脱敏样本（共 80 条，样本批次 eval-2026q4-v1，样本与报告不含凭证明文与业务原值）；评测脚本 eval-script-mapping.mjs 计算脚本语法正确率、映射准确率与降级数，并校验每类样本下限；npm run test:gate 串联 P1/对话/AI 改稿 golden set 与本评测（合计 114 用例），脚本语法≥95%、映射准确率≥90%、每类≥20 样本任一不达标退出码 1 阻断灰度/发布；评测报告按模型/提示词版本/技能版本/样本批次归档至 agent-service/.tmp/eval-reports 并可由 GET /api/v1/ai-governance/eval-reports 查询（含 latest）。',
    points: [
      '每类 source_type ≥20 样本（脱敏样例数据 + 期望脚本/映射断言），样本来源与版本可追溯（已落地）',
      '脚本语法正确率 ≥95%、映射准确率 ≥90% 阈值接入评测门禁，不达标阻断灰度/发布（已落地）',
      '评测结果按模型/提示词版本/技能版本/样本批次归档，可在验收与治理看板查看（归档与查询接口已落地）',
      '评测样本与报告脱敏保存，不含凭证明文与未脱敏业务原值（已落地）'
    ],
    deps: ['ai-eval', 'script-test-harness'],
    api: 'npm run test:gate · GET /api/v1/ai-governance/eval-reports（M10 看板）',
    acceptance: '样本规模与准确率阈值纳入门禁并阻断不达标灰度；样本与报告可追溯、脱敏合规'
  },
  {
    key: 'ai-autonomous-pipeline',
    name: '端到端自动采集流水线',
    moduleKey: 'AI',
    stageKey: 'FUTURE',
    status: 'planned',
    fr: 'FR-05/12',
    progress: 0,
    desc: 'M4 稳定后推进：AI 在审批与沙箱红线内自动串联需求解析、数据源/映射、脚本/配置生成、测试、提交审批、发布监控与复盘，关键动作保留人工在环。',
    points: [
      '端到端编排状态机（解析→配置/脚本→测试→审批→发布→监控→复盘）',
      '按 source_type 路由专精 Agent 与 RAG 知识增强',
      '失败自动降级/回滚与人工接管机制',
      '执行/检索/编码能力经平台动态工具目录按风险分级接入，结果只经受控入库入口落表',
      '采集成功率、耗时与 Token 成本看板'
    ],
    deps: ['ai-automation-copilot', 'automation-orchestration', 'ai-script-sandbox', 'ai-chat-governance'],
    acceptance: '全流程可审计、可中断、可回滚；审批与沙箱红线不放宽'
  },
  {
    key: 'ai-capability-ecosystem',
    name: '受控能力生态（技能/MCP/连接器）',
    moduleKey: 'AI',
    stageKey: 'FUTURE',
    status: 'planned',
    fr: 'FR-05',
    progress: 0,
    desc: '在审批、沙箱、动态工具目录与受控落库成熟后，开放受治理的第三方技能/MCP/外部连接器生态：上架审核、签名与版本锁定、按租户/角色订阅与配额、灰度启用与一键停用，与采集模板市场和数据资产目录联动。',
    points: [
      '第三方技能/MCP/连接器上架审核、签名、版本锁定与扫描',
      '按租户/角色订阅与配额、灰度启用与一键停用',
      '与采集模板市场、数据资产目录联动形成能力目录',
      '所有能力执行与产出继续受沙箱、确认与受控入库约束'
    ],
    deps: ['ai-mcp-skill-gateway', 'ai-result-ingest', 'template-market'],
    acceptance: '任何第三方能力上架须审核与沙箱验证；按需启用、可审计可回滚'
  },

  // ===== 沙箱执行器 =====
  {
    key: 'sandbox-runtime',
    name: '双运行时沙箱',
    moduleKey: 'SB',
    stageKey: 'M4',
    status: 'done',
    fr: 'FR-05/12',
    progress: 100,
    desc: 'Python3 与 Node 双运行时隔离执行用户脚本，最小权限与资源上限。M4.1 批次一已落地：sandbox-service 双运行时（Python3 sitecustomize 注入 + Node --permission/node_guard）、并发/超时/输出大小/行数上限与任务产物回收；容器级隔离（seccomp/只读根文件系统/cgroup）随 M4.2 sandbox-cluster 补齐；M4.1 P0（双运行时隔离与资源上限）已收口。',
    points: ['双运行时隔离（已落地）', '并发/超时/输出/行数上限（已落地）', '执行审计与产物回收（已落地）', '容器级镜像与资源 cgroup 限额（M4.2）'],
    deps: ['ai-agent'],
    api: 'GET http://127.0.0.1:3090/health（sandbox-service）',
    acceptance: '沙箱逃逸与越权访问测试全部拦截'
  },
  {
    key: 'sandbox-network',
    name: '网络白名单与隔离',
    moduleKey: 'SB',
    stageKey: 'M4',
    status: 'done',
    fr: 'FR-12',
    progress: 100,
    desc: '沙箱出网仅允许数据源白名单，配合 NetworkPolicy/iptables 兜底。M4.1 批次一已落地：静态准入扫描外网白名单/内网与元数据地址（SSRF）拦截 + 运行期 socket/net/dns 拦截（sitecustomize / node_guard），未在白名单一律拒绝；NetworkPolicy/iptables 兜底与浏览器 Robots 校验随 M4.2 sandbox-cluster/sandbox-browser 补齐；M4.1 P0（出网白名单与 SSRF 拦截）已收口。',
    points: ['出网白名单（已落地）', '内网/元数据地址（SSRF）拦截（已落地）', '运行期网络系统调用拦截（已落地）', 'NetworkPolicy/iptables 兜底（M4.2）', '浏览器抓取 Robots 校验（M4.2 规划）'],
    deps: ['sandbox-runtime'],
    acceptance: '白名单外访问 100% 被拒绝并告警'
  },
  {
    key: 'sandbox-service',
    name: '自动化采集与沙箱独立服务',
    moduleKey: 'SB',
    stageKey: 'M4',
    status: 'doing',
    fr: 'FR-12',
    progress: 65,
    desc: '按 P3 将自动化采集执行与沙箱拆分独立服务接入平台：双运行时隔离、网络白名单、依赖准入、资源限额、审批后执行与异步任务编排，降低主平台压力与耦合；同时作为执行/检索/编码能力扩展的统一运行底座，只产出结果包、不直连业务库或结果表；支持接入层多副本 + Worker 池水平扩展的多实例集群部署。M4.1 批次一已落地独立进程 sandbox-service（Node 24 零依赖，默认 3090，X-Sandbox-Token 服务令牌，/health + /api/v1/sandbox/tasks 异步协议、双运行时、白名单、依赖准入与产物区）；无状态多副本与 Worker 池水平扩展随 M4.2 sandbox-cluster/sandbox-scheduler 补齐；M4 收口后按 Phase2.11 §1.4 登记为候选池遗留（不阻塞阶段收口）。',
    points: [
      '独立服务接入与平台受控服务令牌通信（不直连业务库）（已落地）',
      'Python/Node 双运行时、超时/并发/输出/行数限额与产物回收（已落地）',
      '出网白名单 + 内网/元数据拦截与运行期网络/子进程拦截（已落地）',
      '异步任务协议、状态查询、取消、幂等与演练/生产环境隔离（任务协议已落地，环境隔离随 M4.2）',
      '联动 AI_SCRIPT 审批后执行（已落地）、自动化编排与数据源类型注册表（M4.2）',
      '通用任务协议与结果包输出，落库统一交平台受控入库入口（已落地结果包 + CollectExecutor 受控链）',
      '无状态接入层多副本 + 按运行时/能力分池的 Worker 池，支持水平扩缩容、滚动升级与优雅排空（M4.2）'
    ],
    deps: ['sandbox-runtime', 'sandbox-network', 'sandbox-dependency-policy'],
    api: 'POST/GET http://127.0.0.1:3090/api/v1/sandbox/tasks（sandbox-service）',
    acceptance: '沙箱逃逸与白名单外访问全部拦截；独立服务不可用不影响采集主链路'
  },
  {
    key: 'sandbox-dependency-policy',
    name: '脚本依赖与安全准入',
    moduleKey: 'SB',
    stageKey: 'M4',
    status: 'done',
    fr: 'FR-12',
    progress: 100,
    desc: '沙箱镜像预置受控依赖并锁定版本，危险 API/子进程/文件系统与出网行为静态扫描 + 运行时拦截，确保脚本只能在白名单能力内运行。M4.1 批次一已落地：平台侧 ScriptStaticChecker（PY/JS 危险调用、凭据硬编码、路径穿越、内网/元数据地址、网络与依赖白名单、输出契约）与 sandbox-service 静态准入共用规则，运行期子进程/网络/文件系统拦截生效；预置镜像依赖版本锁定与制品缓存随 M4.2 补齐；M4.1 P0（依赖白名单 + 静态扫描 + 运行期拦截）已收口。',
    points: [
      'Python/Node 依赖白名单与版本锁定（白名单已落地，镜像制品缓存 M4.2）',
      '危险 API、内网地址与元数据访问静态扫描（已落地）',
      '子进程/文件系统/网络系统调用运行时拦截（已落地）',
      '违规行为阻断、审计并联动告警（阻断与检查留痕已落地，告警联动待后续）'
    ],
    deps: ['sandbox-runtime'],
    acceptance: '未授权依赖与危险调用 100% 被拒绝并留痕'
  },
  {
    key: 'sandbox-credential-vault',
    name: '沙箱凭据托管与短期注入',
    moduleKey: 'SB',
    stageKey: 'M4',
    status: 'done',
    fr: 'FR-07/12',
    progress: 100,
    desc: 'M4.1 批次三已落地（Phase2.16）：自动化任务运行时按 credentialId 签发任务级短期凭据租约并只读注入沙箱，脚本、模型与日志均不接触明文，任务结束即回收；平台凭证中心（credential-vault）为统一出站凭证事实源，沙箱按 credentialId 签发、不接触原始密文。平台侧 SandboxCredentialVault 内存解密后仅保留 authType 声明字段，签发 clease_<uuid> 租约（TTL 夹紧 5s~300s）并下发 credential 载荷；沙箱侧仅写工作目录 credentials.json（0400）与 SDP_CREDENTIAL_FILE/REF/LEASE_ID/AUTH_TYPE/SECRET_KEYS/EXPIRES_AT 元数据环境变量，结束零覆盖删除并标记 revokedAt；stdout/stderr/error/warnings/rows/previewRows/artifact 全量脱敏（含 JSON 转义、base64、URL 编码派生值，BASIC 额外含 base64(user:pass)）；脚本绑定载体为 params.credential_ref（仅存凭证ID，不新增迁移），绑定变更计入 materialChange（升版本 + 清检查快照 + 已生效退回草稿），停用或不存在的凭证拒绝绑定与保存。',
    points: [
      '任务级短期凭据/令牌签发与最小权限授予（已落地：clease_<uuid> 租约 + TTL 5s~300s 夹紧 + 仅下发 authType 声明字段）',
      '只读文件注入与日志自动脱敏（已落地：credentials.json 0400 + 环境变量仅元数据 + 全链路脱敏含派生值）',
      '运行结束/超时/失败即时回收与轮换（已落地：零覆盖删除 + revokedAt 标记 + 租约到期即终止执行 CREDENTIAL_EXPIRED）',
      '与数据源凭证中心（credential-vault）及 source_type 注册表联动，按 credentialId 签发短期只读凭据（已落地）'
    ],
    deps: ['sandbox-runtime', 'sandbox-network', 'source-type-registry', 'credential-vault'],
    api: 'POST/PUT /api/v1/scripts（credentialRef 绑定/解除） · POST /api/v1/scripts/{id}/dry-run（credentialRef 临时指定） · GET http://127.0.0.1:3090/api/v1/sandbox/tasks/{taskId}（凭据元数据台账）',
    acceptance: '脚本与日志中无明文凭据；凭据仅任务期内有效（e2e 52/52 + 沙箱单测 21/21 已验证）'
  },
  {
    key: 'sandbox-task-protocol',
    name: '沙箱任务协议与结果产物区',
    moduleKey: 'SB',
    stageKey: 'M4',
    status: 'done',
    fr: 'FR-05/12',
    progress: 100,
    desc: '沙箱服务统一异步任务协议（submit → status → result artifact）与标准化结果包输出；大结果写对象存储临时区并带 sha256/TTL，小结果限量预览返回；不直连业务库/结果库，入库统一交平台 IngestService。M4.1 批次一已落地：sandbox-service 异步协议（提交/状态/结果/产物下载/取消，超时与并发上限、幂等与 TTL 清理）与平台侧 sandbox_task 台账（task_id、状态、错误码、行数、耗时、产物摘要）；批次二已落地结果包正式契约（schema/rows/previewRows/watermarkHint/artifact sha256+bytes+expiresAt）经 IngestService 受控入库与 V32 result_ingest_record 幂等台账；对象存储临时区随 M4.2/M6 对象存储接入补齐；M4.1 P0（异步协议 + 结果包契约 + 任务台账）已收口。',
    points: [
      'submit/status/cancel/result/artifact 异步协议：轮询 + 超时 + 取消 + 并发上限（已落地）',
      '结果包（Result Envelope）：schema、rowCount、artifact 引用、previewRows、watermarkHint（已落地）',
      '产物区本地临时区、按 TTL 回收与任务记录清理（已落地）；对象存储临时区（M4.2/M6）',
      '沙箱任务台账 sandbox_task（V31）落 trace_id/状态/错误码/行数/耗时/产物摘要（已落地）'
    ],
    deps: ['sandbox-runtime', 'sandbox-service'],
    acceptance: '长任务可追踪、可取消、可幂等重试；沙箱产物不直接写入任何业务/结果表'
  },
  {
    key: 'sandbox-cluster',
    name: '沙箱集群化与多实例弹性',
    moduleKey: 'SB',
    stageKey: 'M4',
    status: 'planned',
    fr: 'FR-05/12',
    progress: 0,
    desc: '沙箱按无状态接入层（多副本）+ 可水平扩展 Worker 池 + 共享存储 + 持久任务状态部署；按 python/node/browser 能力分池独立伸缩，节点不保留本地会话或产物，支持滚动升级与优雅排空。',
    points: [
      '接入层与执行层分离：任务提交/查询/取消/回调接口无状态可多副本',
      '按运行时分池（python/node/browser），独立镜像、资源规格与配额，各池可独立扩缩容',
      '任务状态落共享存储（DB/Redis）、产物落 MinIO 临时区，Worker 不落本地盘',
      'K8s Deployment/HPA 或 Compose scale/多主机部署；滚动升级先停领新任务再优雅排空',
      '每任务独立容器/会话隔离，节点间通信与队列访问走服务令牌/内网隔离'
    ],
    deps: ['sandbox-service', 'sandbox-runtime'],
    acceptance: '多实例水平扩展时任务不丢不重；节点重启/滚动升级期间在途任务可恢复或重派；沙箱不可用不影响采集主链路'
  },
  {
    key: 'sandbox-scheduler',
    name: '分布式任务调度与租约恢复',
    moduleKey: 'SB',
    stageKey: 'M4',
    status: 'planned',
    fr: 'FR-05/12',
    progress: 0,
    desc: '沙箱任务经分布式队列调度：按能力标签路由、优先级与公平调度、租约心跳与宕机重派（at-least-once）、跨节点幂等、分布式并发配额与目标源限流、死信告警及跨节点 trace 聚合。',
    points: [
      '任务队列（RabbitMQ/专用队列）承接提交/重试/死信，带 task_id、trace_id、优先级与租户/用户配额',
      '能力标签路由到对应 Worker 池；调试/演练/生产隔离队列与优先级，队列水位触发背压',
      'Worker 领取任务获取 TTL 租约并周期心跳，超时/宕机租约过期后由其他节点重派',
      '结果幂等键 task_id + attempt + artifact.sha256，重复提交/重派不重复落库；超最大重试进死信并告警',
      '全局/租户/用户/单任务并发配额与分布式信号量（Redis）；对同一目标域名/数据源分布式限速；取消/超时 watchdog 跨节点传播'
    ],
    deps: ['sandbox-service', 'sandbox-task-protocol', 'sandbox-network'],
    acceptance: '节点宕机后任务可被其他节点恢复且不重复落库；并发/限流在多实例下仍严格生效；跨节点可按 task_id/trace_id 追溯'
  },
  {
    key: 'sandbox-browser',
    name: '浏览器驱动与受控网页检索',
    moduleKey: 'SB',
    stageKey: 'M4',
    status: 'planned',
    fr: 'FR-05/12',
    progress: 0,
    desc: '在沙箱独立服务中提供 Playwright/Chromium 浏览器执行能力（独立镜像、独立浏览器池与资源限额），以受控工具形式接入；域名白名单、SSRF/内网防护、Robots 校验、页面内容视为不可信输入，截图/提取结果脱敏留存并可转结果包入库。',
    points: [
      '独立浏览器镜像与容器隔离（CPU/内存/时长/会话上限），浏览器池独立扩缩容',
      '域名白名单 + 内网/元数据地址拦截 + Robots 校验',
      '页面内容/下载物按不可信输入处理，防提示词注入与超限',
      '提取结果结构化摘要回传，持久化需转结果包走受控入库'
    ],
    deps: ['sandbox-task-protocol', 'sandbox-cluster', 'sandbox-network', 'sandbox-credential-vault'],
    acceptance: '白名单外/内网访问全部拦截；浏览器产物不直接落库且可审计'
  },

  // ===== 远期演进 =====
  {
    key: 'kafka-stream',
    name: 'Kafka 消息化流出',
    moduleKey: 'M6',
    stageKey: 'M12',
    status: 'planned',
    fr: 'FR-06',
    progress: 0,
    desc: '结果变更以事件流方式推送给下游（替代轮询拉取）：按租户/订阅/数据类型分 Topic 与分区，至少一次投递、有序、位点监控与重放，受订阅授权与数据范围约束。',
    points: [
      'Topic/分区规划（租户/订阅/数据类型）与保留策略',
      '至少一次投递、断点续读、位点监控与重放',
      '订阅授权与数据范围/脱敏投影校验，越权主题不可消费',
      '积压/延迟指标与告警联动'
    ],
    deps: ['openapi-auth', 'data-subscription', 'result-sink', 'ingest-buffer'],
    api: 'GET /api/v1/streams/topics · GET /api/v1/streams/consumer-offsets',
    acceptance: '下游可订阅并断点续读；越权主题不可消费；位点与积压可监控'
  },
  {
    key: 'cdc',
    name: '实时/流式采集',
    moduleKey: 'M1',
    stageKey: 'FUTURE',
    status: 'planned',
    fr: 'PRD 11.3',
    progress: 0,
    desc: '基于 CDC 与流式通道实现准实时采集，与批调度共用入库与质量链路。',
    points: ['CDC 位点管理', '流批共用去重与水位', '实时延迟看板'],
    deps: ['watermark', 'dedup']
  },
  {
    key: 'asset-catalog',
    name: '数据资产目录',
    moduleKey: 'M4',
    stageKey: 'M12',
    status: 'planned',
    fr: 'FR-09',
    progress: 0,
    desc: '以逻辑结果表/湖表为资产单元编目，挂接语义层、血缘、质量与分级，支撑检索、申请、服务化、资产健康评分与租户可见范围。',
    points: [
      '资产编目与全文/语义检索，挂接语义层/血缘/质量/分级',
      '资产申请与授权联动（审批/订阅）',
      '服务化接口与资产健康评分',
      '租户可见范围，租户仅见授权资产'
    ],
    deps: ['lineage', 'lakehouse', 'semantic-layer'],
    api: 'GET /api/v1/assets · POST /api/v1/assets/{id}/apply',
    acceptance: '资产可检索、可申请、可追溯血缘；租户仅见授权资产'
  },
  {
    key: 'multi-tenant',
    name: '多租户精细授权',
    moduleKey: 'M3',
    stageKey: 'M11',
    status: 'planned',
    fr: 'FR-04',
    progress: 0,
    desc: '租户维度全链路隔离与配额，支持多部门/多租户独立运营同一平台与跨租户共享审批：业务元数据、结果、缓存、消息、密钥与审计均带 tenant_id。',
    points: [
      '租户维度隔离（元数据/结果/缓存/消息/KMS 密钥/审计）',
      '资源配额与限流，租户分级（池化/专属单元）',
      '跨租户共享审批与留痕',
      '存量数据按默认租户回填，跨租户访问 0 放行'
    ],
    deps: ['data-perm', 'sso', 'metering-billing'],
    api: 'GET/POST /api/v1/tenants · 租户上下文由 JWT 声明与请求头校验',
    acceptance: '平台全部业务表与结果表带 tenant_id 且查询默认带租户条件；跨租户共享须审批留痕；存量数据按默认租户回填'
  },
  {
    key: 'lakehouse',
    name: '湖仓一体与隐私计算',
    moduleKey: 'BASE',
    stageKey: 'M12',
    status: 'planned',
    fr: 'PRD 11.4',
    progress: 0,
    desc: '基于对象存储（S3/MinIO 兼容）+ 开放表格式（Iceberg/Paimon）的统一湖仓：长期保留全部历史结果、冷热统一查询、分区/列统计/压缩与快照时间旅行；隐私计算预留。',
    points: [
      '开放表格式与对象存储，长期保留千亿历史结果',
      '分区裁剪/列统计/压缩，冷热统一查询无需恢复等待',
      '快照与时间旅行，支持重算与回溯',
      '隐私计算预留；湖仓故障不影响热链路与采集'
    ],
    deps: ['result-shared-table', 'ingest-buffer', 'base-minio'],
    api: 'GET /api/v1/lakehouse/tables',
    acceptance: '10^11 行长期保留可查；冷热统一查询无需恢复等待；对象存储/湖仓故障不影响热链路'
  },

  // ===== 迭代六前置专项 M5.5：非结构化数据采集（Phase2.9，排在 M6 之前）=====
  {
    key: 'unstructured-asset-store',
    name: '原件资产与对象存储',
    moduleKey: 'BASE',
    stageKey: 'M5.5',
    status: 'planned',
    fr: 'FR-07',
    progress: 0,
    desc: '采集原件（文档/图片/音视频/压缩包）统一登记为 file_asset 并写入对象存储「采集原件桶」sdp-origin；维护 file_id、来源、MIME、大小、sha256、授权依据、分级、保留期、解析状态与版本，提供预签名下载与授权校验。',
    points: [
      'file_asset / file_asset_version 原件元数据与版本，sha256 幂等去重',
      '对象存储原件桶（MinIO/S3 兼容，可降级本地）与预签名下载',
      '授权依据、分级、保留期与需求/来源关联',
      '对象存储不可用不影响主链路，元数据不丢'
    ],
    deps: ['base-minio', 'source-type-registry', 'demand-register', 'classify-level'],
    api: 'GET/POST /api/v1/file-assets · POST /api/v1/file-assets/{id}/versions · GET /api/v1/file-assets/{id}/download-url',
    acceptance: '原件按授权可访问、未授权不可见；重复上传按 sha256 幂等；对象存储降级时元数据不丢；到期/合规删除可追溯'
  },
  {
    key: 'unstructured-source-connectors',
    name: '非结构化采集适配器与连接器',
    moduleKey: 'M2',
    stageKey: 'M5.5',
    status: 'planned',
    fr: 'FR-07',
    progress: 0,
    desc: '在类型注册表上扩展非结构化来源：OBJECT_STORAGE（桶/前缀/文件过滤/元数据模式）、DOC_PARSE（解析服务或沙箱入口）、WEB_CRAWL（受控网页抓取，复用 sandbox-browser 与 Robots）；兼容 FILE 并新增目录/文件清单模式；连接与凭据按 M4.5 四层模型管理。',
    points: [
      'OBJECT_STORAGE / DOC_PARSE / WEB_CRAWL 非结构化来源类型',
      'FILE 兼容 CSV/TSV/TXT，扩展目录清单与文件元数据模式',
      '连接与凭据走四层模型与凭证中心，不落明文',
      '网页抓取受 Robots、白名单与用途/出境约束'
    ],
    deps: ['source-type-registry', 'credential-vault', 'connector-plugin-sdk', 'sandbox-browser', 'base-minio'],
    api: 'GET /api/v1/source-types · POST /api/v1/sources/{id}/probe',
    acceptance: '对象存储/文件名录可按增量拉取；新增类型不改主流程；越界路径与禁止抓取的 Robots 被拦截并审计；存量 FILE/DB/API/SERVICE 不回退'
  },
  {
    key: 'unstructured-parse-pipeline',
    name: '解析编排与结果包',
    moduleKey: 'SB',
    stageKey: 'M5.5',
    status: 'planned',
    fr: 'FR-12',
    progress: 0,
    desc: '原件解析走异步任务协议（submit → status/心跳 → result），支持重试、取消、租约重派与分片；OCR/PDF/表格/图片/网页正文/音视频转写在沙箱或独立解析服务执行，产出标准化 Result Envelope（结构化行 + 定位证据 + 置信度），临时产物落对象存储临时区并按 TTL 清理。',
    points: [
      '异步解析任务协议：重试/取消/租约重派/分片幂等',
      'parse_task / parse_artifact 记录解析版本、页码/坐标/置信度',
      '不可信文件与页面内容隔离，防提示词注入',
      '解析产物只经结果包与 IngestService 入库，无旁路',
      '协同 M4 ai-requirement-intake：需求附件（PRD/截图/清单）深度解析供给规范需求草稿（Phase2.10 L-01）'
    ],
    deps: ['sandbox-task-protocol', 'sandbox-service', 'ai-result-ingest', 'ai-multimodal-ingest'],
    api: 'GET/POST /api/v1/parse-tasks · POST /api/v1/parse-tasks/{id}/retry|cancel · GET /api/v1/parse-tasks/{id}/artifacts',
    acceptance: '长耗时解析不阻塞主链路；失败可重试且幂等；恶意文件/注入内容被隔离；解析产物无业务库/结果库直连'
  },
  {
    key: 'unstructured-result-model',
    name: '非结构化结果建模与引用',
    moduleKey: 'M1',
    stageKey: 'M5.5',
    status: 'planned',
    fr: 'FR-01/02',
    progress: 0,
    desc: '在现有结果表上约定非结构化结果建模：结构化字段用现有 5 类 dataType 存储，原文与大文本仅以 file_id/artifact_id 引用；一文多表按 tableKey 分表；可选扩展长文本/JSON/文档引用类型与 MEDIUMTEXT 新增列；稳定去重键为 file_id + 页码/段落序号 + parse_version 或业务主键。',
    points: [
      '结果行引用 file_id / artifact_id / page_no / block_index / confidence / parse_version',
      '一文多表按 tableKey 分表，映射不串',
      '原文不落结果表；超长大文本走引用或独立切片表',
      '稳定幂等键：重解析与版本更新不重复入库、可区分版本'
    ],
    deps: ['field-mapping', 'result-table-1to1', 'unstructured-asset-store'],
    api: 'PUT /api/v1/demands/{id}/mappings · GET /api/v1/results/{demandId}',
    acceptance: '原文不落入结果表；同文档重解析/版本更新不重复入库且可区分版本；多结果表映射不串；存量需求与结果表双读兼容'
  },
  {
    key: 'unstructured-quality-evidence',
    name: '解析质量与人工校对',
    moduleKey: 'M4',
    stageKey: 'M5.5',
    status: 'planned',
    fr: 'FR-09',
    progress: 0,
    desc: '新增解析质量维度：解析成功率、字段抽取覆盖度、字段级置信度、重复段落率、人工抽检与校对；低置信度/失败件进入隔离与重试队列；校对与解析版本留痕并可回溯原文定位。',
    points: [
      '解析成功率/覆盖度/置信度分布/重复段落率看板',
      '低置信度与失败件隔离、重试与复算',
      '人工校对队列与抽检，校对结果入审计',
      '置信度与页码/坐标证据链可回溯原文'
    ],
    deps: ['quality-score', 'quality-rule', 'unstructured-result-model', 'unstructured-parse-pipeline'],
    api: 'GET /api/v1/quality/parse-overview · POST /api/v1/parse-tasks/{id}/review',
    acceptance: '解析质量可按需求/批次/解析版本统计；置信度阈值可配；低质量批次可隔离并复算；人工校对有审计与版本记录'
  },
  {
    key: 'unstructured-chunk-index',
    name: '切片与语义检索',
    moduleKey: 'AI',
    stageKey: 'M5.5',
    status: 'planned',
    fr: 'FR-05',
    progress: 0,
    desc: '对解析产物按段落/页/时间戳切片并生成向量索引（content_chunk + Embedding），支持语义检索与带证据问答（返回 file_id/页码/片段）；检索只读、经查询网关与权限脱敏，引用而非改写主结果表；模型与版本可追踪，向量/列存长期承载依赖 M12。',
    points: [
      'content_chunk 切片与 Embedding（模型/版本可追踪）',
      '语义检索返回原文定位证据（file_id/页码/片段）',
      '只读检索经 query-gateway 与权限/脱敏，越权 0 放行',
      '向量不可用时回退关键词/元数据检索',
      '协同 M10 ai-knowledge-hub 与 M3 ai-rag：切片/证据检索作为平台知识库混合检索来源（Phase2.10 L-06）'
    ],
    deps: ['ai-rag', 'semantic-layer', 'unstructured-parse-pipeline', 'query-gateway', 'lakehouse'],
    api: 'POST /api/v1/chunks/query · GET /api/v1/chunks?fileId=',
    acceptance: '检索结果可追溯到原文定位与版本；越权文件/字段不可检索或返回脱敏片段；检索不改变结果表口径；向量不可用时可回退'
  },
  {
    key: 'unstructured-governance',
    name: '自由文本敏感发现与原件生命周期',
    moduleKey: 'M2',
    stageKey: 'M5.5',
    status: 'planned',
    fr: 'FR-08',
    progress: 0,
    desc: '对原件与解析文本做敏感识别（手机号/身份证/银行卡/邮箱/地址/账号等，规则 + 可选模型），给出分级/脱敏/是否允许进入模型上下文的建议；原件与解析产物按保留期归档或合规删除，删除前导出校验、删除后留证；原文默认不出平台、不进模型上下文。',
    points: [
      '原件与解析片段敏感发现（扩展 sensitive-discovery 目标类型）',
      '建议分级/脱敏/模型上下文许可，人工确认后生效',
      '原件保留期、归档与合规删除（复用 data-lifecycle）',
      '扫描报告不落明文，授权依据/用途/出境/Robots 约束不降级'
    ],
    deps: ['desensitize', 'classify-level', 'sensitive-discovery', 'data-lifecycle', 'audit-log', 'unstructured-asset-store'],
    api: 'GET/POST /api/v1/compliance/file-discovery · GET/POST /api/v1/lifecycle/file-retention',
    acceptance: '扫描不泄露明文到报告；确认后分级/脱敏生效并审计；到期清理不影响未到期数据与在线查询；合规删除可追溯且不可绕过审计'
  },

  // ===== 迭代六 M6：数据消费与运营闭环（Phase2.7）=====
  {
    key: 'data-service-publish',
    name: '数据服务发布与查询端点',
    moduleKey: 'M6',
    stageKey: 'M6',
    status: 'planned',
    fr: 'FR-06',
    progress: 0,
    desc: '将结果表发布为受控查询服务：字段/筛选/排序白名单、分页与最大行数、QPS/日配额、JSON/CSV 返回；版本化发布/下线/变更走审批，复用行级数据范围、字段级脱敏与机密字段默认遮蔽。',
    points: [
      '发布向导：选表/字段白名单/筛选与排序白名单/返回格式/配额',
      'draft → 待审批 → 已发布 → 已下线 版本化管理，发布/下线/变更走审批并留痕',
      '调用鉴权复用开放 API 签名与配额，文档/调试复用接口文档门户',
      '机密字段默认全员遮蔽且不可通过服务参数绕过，调用全量审计可按调用方与 trace_id 检索'
    ],
    deps: ['result-query', 'data-perm', 'openapi-auth', 'approval'],
    api: 'GET/POST /api/v1/data-services · POST /api/v1/data-services/{id}/submit|publish|offline · POST /data-service/v1/{serviceKey}/query',
    acceptance: '未授权字段/行不可见，机密字段不明文返回；超配额被限流；下线后旧链接立即失效；调用可审计'
  },
  {
    key: 'data-subscription',
    name: '数据订阅与授权',
    moduleKey: 'M6',
    stageKey: 'M6',
    status: 'planned',
    fr: 'FR-06',
    progress: 0,
    desc: '下游按结果表或数据服务提交订阅申请（用途、期限、字段范围、消费方式），审批通过后签发只读订阅令牌，支持续期、吊销与到期自动失效，并统计订阅用量。',
    points: [
      '订阅申请：用途/期限/字段范围/消费方式（API/导出/推送）',
      '审批通过签发只读订阅令牌（哈希存储），到期自动失效与续期/吊销',
      '订阅范围校验与越权拦截，续期/吊销/访问全留审计',
      '我的订阅 / 订阅审批 / 订阅方管理与用量统计'
    ],
    deps: ['data-service-publish', 'openapi-auth', 'approval'],
    api: 'GET/POST /api/v1/subscriptions · POST /api/v1/subscriptions/{id}/approve|reject|renew|revoke · GET /api/v1/subscriptions/usage',
    acceptance: '到期/吊销后访问立即失效；超字段范围或超用途被拒并留审计；续期/吊销全留痕'
  },
  {
    key: 'result-sink',
    name: '结果 Sink 与反向同步',
    moduleKey: 'M6',
    stageKey: 'M6',
    status: 'planned',
    fr: 'FR-06',
    progress: 0,
    desc: '把结果表/批次变更同步到外部目标（数仓、BI、业务库、对象存储、第三方 API）：配置映射、批量/增量、幂等键、失败重试退避、死信与人工补偿；写方向连接复用类型注册表与凭证中心。',
    points: [
      'Sink 配置：目标类型/连接/凭证引用/字段映射/批量与增量模式',
      '批次投递幂等键与断点续传，失败退避重试与人工补偿',
      '投递记录与指标可查；Sink 不可用不影响入库主链路与质量结果',
      '写方向连接复用 source-type-registry 与 credential-vault，不落明文凭据'
    ],
    deps: ['credential-vault', 'source-type-registry', 'webhook'],
    api: 'GET/POST /api/v1/result-sinks · POST /api/v1/result-sinks/{id}/test|retry · GET /api/v1/result-sinks/deliveries',
    acceptance: '断点续传与幂等键保证不重复投递；失败可重试/人工补偿；不影响入库主链路'
  },
  {
    key: 'semantic-layer',
    name: '语义层与指标口径',
    moduleKey: 'M4',
    stageKey: 'M6',
    status: 'planned',
    fr: 'FR-09',
    progress: 0,
    desc: '在结果表上维护业务语义模型：维度、指标（聚合口径/公式）、业务描述、字典引用与指标可见范围，版本化并审核；供数据服务、对账与自然语言查询共用同一口径。',
    points: [
      '语义模型：维度、指标口径/公式、单位、可见范围',
      '版本化与审核发布，变更留痕',
      '数据服务与 ai-data-qa 共用同一语义定义，避免各处重复写 SQL 与口径不一致',
      '指标可关联数据标准字典（迭代八）'
    ],
    deps: ['result-table-1to1', 'field-mapping'],
    api: 'GET/POST /api/v1/semantic-models · POST /api/v1/semantic-models/{id}/publish',
    acceptance: '指标口径可版本化与审核；数据服务与自然语言查询口径一致'
  },
  {
    key: 'ai-data-qa',
    name: '自然语言查询结果表',
    moduleKey: 'AI',
    stageKey: 'M6',
    status: 'planned',
    fr: 'FR-05',
    progress: 0,
    desc: '在 AI 工作台/角色技能中新增“问数据”：自然语言转基于语义层的只读查询计划，校验表/字段/权限/脱敏后受限执行，返回表格/图表与 SQL 解释；只读、限量、限时并全量审计。',
    points: [
      '自然语言 → 语义层 → 只读查询计划，展示 SQL 解释与依据',
      '表/字段/行级权限与脱敏在服务端强制执行，机密字段不明文返回',
      '作为 ai-capability-hub 工具接入，复用用户身份签名透传与 maskForAgent',
      '只读、行数/耗时上限，越权与 SQL/提示词注入用例纳入 ai-eval 评测集'
    ],
    deps: ['semantic-layer', 'ai-assistant', 'ai-capability-hub', 'data-perm'],
    route: '/ai',
    api: 'POST /api/v1/agent/data-qa',
    acceptance: '越权字段/行、SQL 注入与提示词注入全部拦截；生成查询可追溯到语义模型；结果与人工查询一致'
  },
  {
    key: 'data-reconciliation',
    name: '跨源对账',
    moduleKey: 'M4',
    stageKey: 'M6',
    status: 'planned',
    fr: 'FR-09',
    progress: 0,
    desc: '定义对账任务（源 A vs 源 B / 结果表 vs 源系统），支持主键/指标/容差、抽样或全量与调度执行；输出差异汇总、差异率与可定位到主键/字段的差异明细，超阈值告警并可生成补采或修复草稿。',
    points: [
      '对账任务：左右对象、匹配主键、指标、容差、抽样/全量与调度',
      '运行记录与差异趋势，差异明细定位到主键与字段',
      '失败/超阈值告警，可生成补采或修复草稿（人工确认后执行）',
      '结果可复算，支持接入结果表/数据服务/源系统'
    ],
    deps: ['result-query', 'watermark', 'quality-score', 'exec-log'],
    api: 'GET/POST /api/v1/reconciliations · POST /api/v1/reconciliations/{id}/run · GET /api/v1/reconciliations/{id}/runs',
    acceptance: '差异可定位到主键与字段；容差可配置；对账结果可复算并与告警联动'
  },
  {
    key: 'consumption-insight',
    name: '采集价值与消费度量',
    moduleKey: 'M5',
    stageKey: 'M6',
    status: 'planned',
    fr: 'FR-10',
    progress: 0,
    desc: '统计结果表/数据服务/订阅/导出/API 调用的使用度，识别高频资产与闲置需求，输出采集量、存储与调用成本及需求 ROI 参考，支撑需求优先级与资源回收建议。',
    points: [
      '按需求/数据源/角色统计使用度（查询、导出、API 调用、订阅）',
      '高频资产与闲置需求识别，资源回收建议仅建议不自动删除',
      '采集量/存储/调用成本与消耗趋势',
      '工作台新增“数据价值”看板'
    ],
    deps: ['trace', 'audit-log', 'openapi-auth'],
    api: 'GET /api/v1/insights/consumption · GET /api/v1/dashboard/value',
    acceptance: '按需求/数据源/角色可查看使用度；闲置建议有数据依据且不自动删除'
  },

  // ===== 迭代七 M7：采集规模化与运行可靠性（Phase2.7）=====
  {
    key: 'trigger-center',
    name: '统一触发中心',
    moduleKey: 'M8',
    stageKey: 'M7',
    status: 'planned',
    fr: 'FR-03',
    progress: 0,
    desc: '在 Cron/手动/DAG/需求生效之外补齐文件到达、MQ/Kafka 消息、HTTP API 与 Webhook 回调触发；统一幂等键、优先级、触发审计与来源追溯，触发后仍走既有审批/映射/限流/暂停校验。',
    points: [
      '触发器类型：Cron、手动、DAG 上游完成、需求生效、文件到达、MQ/Kafka 消息、HTTP API、Webhook 回调',
      '触发幂等键去重与时间窗，重复触发不重复执行',
      '触发器启停、灰度与签名校验，拒绝原因可追溯',
      '与 automation-orchestration 触发器规划统一',
      '事件驱动 Agent 流水线（Phase2.10 L-08）：MQ/Kafka 事件（如 demand.effective、结果就绪）幂等异步触发受控 Agent 任务，失败不阻塞主链路，来源与拒绝原因可追溯'
    ],
    deps: ['cron-quartz', 'dag-orchestration', 'manual-run', 'automation-orchestration'],
    api: 'GET/POST /api/v1/triggers · POST /api/v1/triggers/{key}/fire · POST /api/v1/triggers/{key}/pause|resume',
    acceptance: '重复触发按幂等键去重；触发来源与拒绝原因可追溯；停用后不再触发'
  },
  {
    key: 'backfill-replay',
    name: '回填、重跑与重放',
    moduleKey: 'M8',
    stageKey: 'M7',
    status: 'planned',
    fr: 'FR-03',
    progress: 0,
    desc: '支持时间区间、业务主键集合与失败批次三种回填模式：自动拆片、限并发限速、独立回填水位或指定时间窗（不回退正式水位），失败批次一键重放，进度与差异明细可查。',
    points: [
      '回填模式：时间区间 / 业务主键集合 / 失败批次重放',
      '自动分片 + 并发与速率上限，可暂停/恢复/取消',
      '独立回填水位或指定时间窗，不破坏正式水位单调性',
      '复用去重与幂等保证不重复落库；失败分片可单独重跑'
    ],
    deps: ['watermark', 'job-multi-source', 'retry-policy', 'exec-log'],
    api: 'GET/POST /api/v1/backfills · POST /api/v1/backfills/{id}/pause|resume|cancel · POST /api/v1/jobs/{id}/replay',
    acceptance: '回填/重放不损坏增量水位、不产生重复行；大批量回填限速可控；失败分片可重跑'
  },
  {
    key: 'executor-scaling',
    name: '执行器水平扩展与任务分片',
    moduleKey: 'M8',
    stageKey: 'M7',
    status: 'planned',
    fr: 'FR-03',
    progress: 0,
    desc: '主采集执行器多实例消费（消费组/租约/分区键）、任务级优先级队列、死信中心与人工重投、队列水位与背压监控；分布式锁/幂等扩展至多实例。',
    points: [
      '执行器多实例消费：消费组/租约/分区键，同任务不重复执行',
      '任务级优先级队列与背压（队列水位触发限流/拒绝）',
      '死信消息集中管理、失败原因与人工重投（幂等）',
      '执行器实例心跳与状态监控、节点宕机任务恢复/重派'
    ],
    deps: ['base-mq', 'concurrency', 'exec-log'],
    api: 'GET /api/v1/ops/workers · GET /api/v1/ops/dlq · POST /api/v1/ops/dlq/{id}/replay',
    acceptance: '多实例下同一任务不重复执行；节点宕机任务可恢复或重派；优先级队列生效；死信可重投且审计'
  },
  {
    key: 'sla-priority',
    name: 'SLA 与优先级调度',
    moduleKey: 'M8',
    stageKey: 'M7',
    status: 'planned',
    fr: 'FR-03',
    progress: 0,
    desc: '需求/任务配置数据时效 SLA（如每日 08:00 前完成）、优先级（P0~P2）、截止时间与超时策略；调度器按优先级与截止时间排序，SLA 风险提前预警并统计达成率。',
    points: [
      '需求/任务级 SLA 目标时间、时区、优先级与预警提前量',
      '调度排序综合优先级与截止时间，SLA 临近提前预警',
      'SLA 达成率看板与未达成记录',
      '与值班升级/通知中心联动'
    ],
    deps: ['cron-quartz', 'schedule-timeline', 'alert-center'],
    api: 'GET/PUT /api/v1/sla/demands/{id} · GET /api/v1/sla/overview',
    acceptance: '高优先级/SLA 临近任务先执行；SLA 未达成或将超时预警并记录；达成率可统计'
  },
  {
    key: 'ops-kill-switch',
    name: '全局止血与降级开关',
    moduleKey: 'M8',
    stageKey: 'M7',
    status: 'planned',
    fr: 'FR-10',
    progress: 0,
    desc: '一键暂停某数据源/某数据源类型/某队列/全部调度，支持维护窗口与计划停采；集中管理 AI/沙箱/MQ/MinIO/通知渠道降级开关并提示影响面；恢复需二次确认，操作全审计。',
    points: [
      '暂停粒度：数据源 / 数据源类型 / 队列 / 全部调度，在途任务策略（等待/取消）',
      '维护窗口与计划停采（按数据源/时间段）',
      '降级开关集中管理与影响面提示，恢复二次确认',
      '暂停/恢复/降级全审计并可追溯到操作人'
    ],
    deps: ['cron-quartz', 'manual-run', 'concurrency'],
    api: 'GET/PUT /api/v1/ops/switches · POST /api/v1/ops/pause|resume · GET/POST /api/v1/ops/maintenance-windows',
    acceptance: '暂停期间不触发新执行；在途任务策略生效；所有操作审计可追溯'
  },
  {
    key: 'alert-escalation',
    name: '值班表与告警升级',
    moduleKey: 'M5',
    stageKey: 'M7',
    status: 'planned',
    fr: 'FR-10',
    progress: 0,
    desc: '按团队维护值班表；告警未确认按升级链（间隔升级到上级/值班负责人/强提醒）触达，与既有认领、静默窗口、收敛规则和多渠道通知联动，升级与确认全留痕。',
    points: [
      '团队值班表与轮值',
      '告警升级链：未确认按间隔逐级升级，已确认/关闭不重复升级',
      '与静默窗口、收敛规则、多渠道通知优先级明确',
      '升级/确认/关闭全程留痕'
    ],
    deps: ['alert-channel', 'alert-center'],
    api: 'GET/POST /api/v1/oncall/schedules · GET/POST /api/v1/alerts/escalations',
    acceptance: '未确认告警按升级链触达；已确认/关闭不重复升级；升级路径可追溯'
  },
  {
    key: 'notify-hub',
    name: '通知模板与用户偏好中心',
    moduleKey: 'M5',
    stageKey: 'M7',
    status: 'planned',
    fr: 'FR-10',
    progress: 0,
    desc: '统一通知模板（邮件/IM/Webhook/站内）与变量渲染，用户/角色订阅偏好与免打扰，通知渠道健康与送达率看板，支持 IM 卡片交互（审批、认领、确认执行/回填）。',
    points: [
      '通知模板管理：渠道/场景/标题正文模板/版本',
      '用户/角色订阅偏好与免打扰（与规则静默窗口明确优先级）',
      '通知渠道健康与送达率看板',
      'IM 卡片交互：审批/认领/确认执行/确认回填'
    ],
    deps: ['alert-channel', 'webhook'],
    api: 'GET/POST /api/v1/notify/templates · GET/PUT /api/v1/notify/preferences · GET /api/v1/notify/health',
    acceptance: '偏好生效且与静默/升级优先级有明确规则；模板版本化不改写历史通知'
  },
  {
    key: 'observe-otel',
    name: '外部可观测接入',
    moduleKey: 'BASE',
    stageKey: 'M7',
    status: 'planned',
    fr: 'FR-10',
    progress: 0,
    desc: '补齐 base-observe 外部接入能力：Micrometer/Prometheus 指标端点、OpenTelemetry Trace（任务/批次/工具调用/沙箱阶段）导出、JSON 日志带 trace_id、Grafana 示例大盘与告警规则，外部 traceId 与平台 trace 关联。',
    points: [
      'Prometheus 指标端点与核心业务指标（任务/批次/告警/队列/沙箱/Token）',
      'OpenTelemetry Trace 导出，阶段与平台 trace 对齐',
      'JSON 日志携带 trace_id 与关键业务字段',
      'Grafana 示例大盘与告警规则模板，导出失败不影响主链路'
    ],
    deps: ['base-observe', 'trace'],
    api: 'GET /actuator/prometheus',
    acceptance: 'Prometheus 可采集核心指标并定位到 traceId；导出失败不影响主链路'
  },

  // ===== 迭代八 M8：治理智能与合规深化（Phase2.7）=====
  {
    key: 'sensitive-discovery',
    name: '敏感数据自动发现',
    moduleKey: 'M2',
    stageKey: 'M8',
    status: 'planned',
    fr: 'FR-08',
    progress: 0,
    desc: '对数据源样例/结果表按字段类型、正则、关键字、字典与可选模型抽样识别敏感类型（手机号/身份证/银行卡/邮箱/地址/账号等），自动建议分级与脱敏规则，人工确认后生效；扫描任务可调度，报告可导出并忽略误报。',
    points: [
      '抽样识别：正则/关键字/字典/模型多策略与置信度',
      '自动建议分级与脱敏规则，人工确认后写入 desensitize_rule / security_level',
      '扫描任务调度、发现报告与误报忽略（记录依据）',
      '报告与样例摘要不落明文、不越权'
    ],
    deps: ['classify-level', 'desensitize', 'source-probe'],
    api: 'GET/POST /api/v1/compliance/discovery · POST /api/v1/compliance/discovery/{id}/run|confirm',
    acceptance: '扫描不泄露明文；确认后分级/脱敏规则生效并审计；误报可忽略并记录依据'
  },
  {
    key: 'quality-rule-dsl',
    name: '质量规则 DSL 与异常检测',
    moduleKey: 'M4',
    stageKey: 'M8',
    status: 'planned',
    fr: 'FR-09',
    progress: 0,
    desc: '质量规则支持受控表达式/SQL 模板（只读、行数与超时限制、参数化），新增跨批次异常检测（同比/环比波动、新鲜度/延迟、完整性、唯一性）；规则版本化、试跑与影响评估，异常自动生成质量事件并可隔离批次。',
    points: [
      '规则 DSL：受控表达式 / 只读 SQL 模板，参数化与超时/行数限制',
      '跨批次异常检测：同比/环比波动、新鲜度/延迟、完整性、唯一性',
      '规则版本化、试跑与影响评估；阈值可调、误报可标记',
      '越界触发告警/隔离，异常证据可追溯',
      '异常行字段级下钻与治理规则批量应用（Phase2.10 L-05）：引用真实批次/行证据、变更前预览影响面、人工确认后生效并审计'
    ],
    deps: ['quality-board', 'quality-rule', 'lineage'],
    api: 'GET/POST /api/v1/quality/rules · GET /api/v1/quality/anomalies',
    acceptance: '规则可试跑与版本化；异常检测阈值可调、误报可标记；越界触发告警/隔离且有证据'
  },
  {
    key: 'schema-drift-insight',
    name: 'Schema 变更影响与映射修复建议',
    moduleKey: 'M4',
    stageKey: 'M8',
    status: 'planned',
    fr: 'FR-09',
    progress: 0,
    desc: '定时或执行前比对源 schema 指纹，识别新增/删除/类型变化；基于血缘列出受影响映射/结果表/数据服务/订阅/Sink，生成映射修复与需求变更申请草稿（人工确认后走审批）并自动告警。',
    points: [
      'Schema 快照与指纹比对：新增/删除/类型变化',
      '基于 lineage 输出受影响对象（映射/结果表/数据服务/订阅/Sink）',
      '生成映射修复与需求变更草稿，不自动生效',
      '结构变更自动告警，忽略/确认留审计'
    ],
    deps: ['lineage', 'source-probe', 'mapping-complete'],
    api: 'GET /api/v1/governance/schema-drift · POST /api/v1/governance/schema-drift/{id}/draft-fix',
    acceptance: '结构变更可发现并定位受影响对象；修复草稿不自动生效；忽略/确认有审计'
  },
  {
    key: 'data-standard',
    name: '数据标准与字典',
    moduleKey: 'M4',
    stageKey: 'M8',
    status: 'planned',
    fr: 'FR-09',
    progress: 0,
    desc: '字段标准、数据字典/码表、单位与取值约束维护并版本化；字段映射、质量规则与语义层可引用标准，输出标准符合度评估，字典变更通知受影响对象。',
    points: [
      '字段标准与版本管理（类型、格式、取值范围、单位）',
      '数据字典/码表维护与启停',
      '映射/质量规则/语义指标引用标准，标准符合度评估',
      '字典变更通知受影响对象并留审计'
    ],
    deps: ['field-mapping', 'quality-rule', 'semantic-layer'],
    api: 'GET/POST /api/v1/governance/standards · GET/POST /api/v1/governance/dictionaries',
    acceptance: '结果字段可关联标准；不符合标准能被质量规则检出；字典更新有审计与通知'
  },
  {
    key: 'data-lifecycle',
    name: '数据生命周期、归档与合规删除',
    moduleKey: 'M1',
    stageKey: 'M8',
    status: 'planned',
    fr: 'FR-02/08',
    progress: 0,
    desc: '结果表分区归档策略（冷数据转归档存储/压缩/降表）、保留期策略（按需求/分级/租户）、到期自动清理或审批删除；合规删除支持删除前导出验证与不可篡改凭证，归档联动对象存储。',
    points: [
      '保留期与归档策略：按需求/分级/租户，先归档后删除',
      '到期自动清理或人工审批删除，删除前导出与校验',
      '合规删除（需求归档连带、被遗忘权申请）留不可篡改凭证',
      '清理不影响未到期数据与在线查询'
    ],
    deps: ['result-table-1to1', 'audit-log'],
    api: 'GET/POST /api/v1/lifecycle/policies · POST /api/v1/lifecycle/deletions · GET /api/v1/lifecycle/archives',
    acceptance: '到期数据按策略归档/删除且可追溯；删除经过审批与凭证留存；不影响未到期数据'
  },
  {
    key: 'audit-integrity',
    name: '审计防篡改与合规证据包',
    moduleKey: 'M2',
    stageKey: 'M8',
    status: 'planned',
    fr: 'FR-08',
    progress: 0,
    desc: '审计日志哈希链/签名校验，按批次生成证据包（导出/解密/删除/发布/回填等关键操作），可选外部 WORM/对象存储归档；提供校验接口与合规报告导出（按时间/对象/操作人）。',
    points: [
      '审计日志哈希链（prev_hash/entry_hash）与签名校验',
      '关键操作证据包生成与离线校验',
      '可选外部 WORM/对象存储归档',
      '合规报告导出（按时间/对象/操作人），导出本身留审计'
    ],
    deps: ['audit-log'],
    api: 'GET /api/v1/audits/verify · POST /api/v1/audits/evidence · GET /api/v1/audits/report',
    acceptance: '任何篡改可被校验发现；证据包可离线校验；报告导出有审计且不泄露明文'
  },
  {
    key: 'kms-key-rotation',
    name: '外部 KMS 与密钥轮换',
    moduleKey: 'M2',
    stageKey: 'M8',
    status: 'planned',
    fr: 'FR-07/08',
    progress: 0,
    desc: '抽象 KeyProvider（本地 SDP_CRYPTO_KEY / 外部 KMS/Vault），信封加密（DEK 加密数据、KEK 由 KMS 管理），密钥版本化、轮换与后台重加密任务；兼容存量 ENC(...) 双读迁移，KMS 不可用按策略降级或阻断并告警。',
    points: [
      'KeyProvider 抽象与外部 KMS/Vault 对接',
      '信封加密与密钥版本化、轮换、重加密任务（可续跑、进度可查）',
      '兼容存量 ENC(...) 双读与渐进迁移',
      'KMS 故障可观测并有处置路径，明文凭据仍零外泄'
    ],
    deps: ['credential-vault', 'classify-level'],
    api: 'GET/POST /api/v1/system/crypto-keys · POST /api/v1/system/crypto-keys/{id}/rotate',
    acceptance: '轮换期间旧数据可读、重加密可续跑；KMS 故障可观测；明文凭据零外泄'
  },
  {
    key: 'crypto-sm-compat',
    name: '国密与信创适配',
    moduleKey: 'BASE',
    stageKey: 'M8',
    status: 'planned',
    fr: 'FR-07/08',
    progress: 0,
    desc: '国密算法支持（SM2/SM3/SM4 可配置用于凭据加密、签名与摘要）；国产数据库（达梦/人大金仓等）方言与迁移脚本兼容、国产 OS/中间件/CPU 适配清单与验证脚本、离线安装包与部署文档。',
    points: [
      '国密 SM2/SM3/SM4 可配置加密/签名/摘要',
      '国产数据库方言、迁移脚本与分页/DDL 兼容',
      '国产 OS/中间件/CPU 适配清单与自检脚本',
      '离线安装包与部署文档'
    ],
    deps: ['base-dualds', 'kms-key-rotation', 'base-deploy'],
    api: 'GET /actuator/health',
    acceptance: '信创环境跑通登录、需求→采集→入库→导出主链路与迁移；国密配置下存量数据可兼容解密或迁移'
  },

  // ===== 迭代九 M9：生态扩展与平台化（Phase2.7）=====
  {
    key: 'connector-plugin-sdk',
    name: '连接器插件 SDK 与扩展包',
    moduleKey: 'M2',
    stageKey: 'M9',
    status: 'planned',
    fr: 'FR-07',
    progress: 0,
    desc: '在类型注册表上开放连接器插件 SPI：插件包声明连接 schema、能力（fetch/probe/sink）、配置模板与依赖，支持签名校验、版本锁定、启停、沙箱验证与审计；内置扩展 MQ、对象存储、NoSQL、GraphQL，并支持 OpenAPI 契约导入与接口变更检测。',
    points: [
      '插件 SPI：连接 schema / 能力声明（fetch/probe/sink）/ 配置模板 / 依赖',
      '签名校验、版本锁定、启停、升级与沙箱验证，卸载升级全审计且不影响存量绑定',
      '内置扩展 MQ（Kafka/RabbitMQ）、对象存储（S3/OSS/MinIO）、NoSQL、GraphQL',
      'OpenAPI/Swagger 契约导入生成连接配置与接口变更检测'
    ],
    deps: ['source-type-registry', 'credential-vault'],
    api: 'GET/POST /api/v1/connectors/plugins · POST /api/v1/connectors/plugins/{id}/enable|disable|upgrade',
    acceptance: '新增连接器不改业务主流程；签名/版本校验失败拒绝加载；卸载与升级审计且不影响存量绑定'
  },
  {
    key: 'edge-collector',
    name: '边缘采集探针',
    moduleKey: 'M2',
    stageKey: 'M9',
    status: 'planned',
    fr: 'FR-07/12',
    progress: 0,
    desc: '面向平台无法直达的内网数据源：轻量探针以一次性注册令牌 + 双向认证注册，平台受控下发任务（poll/长轮询），探针本地执行 DB/文件/API 适配并回传标准化结果包，复用沙箱任务协议与结果入库的幂等与约束链；不持有平台业务库凭据、不直连结果库。',
    points: [
      '一次性注册令牌 + 双向认证注册，探针心跳/健康/版本管理与吊销',
      '平台受控下发任务（poll/长轮询 + 租约），探针本地适配 DB/文件/API',
      '结果包复用 sandbox-task-protocol 与 ai-result-ingest 的唯一入库与幂等约束',
      '探针失联/越权/篡改任务被拒并告警，吊销立即失效'
    ],
    deps: ['sandbox-task-protocol', 'ai-result-ingest', 'source-type-registry', 'credential-vault'],
    api: 'GET/POST /api/v1/edge-probes · POST /api/v1/edge-probes/{id}/revoke · POST /api/v1/edge-probes/{id}/poll|result',
    acceptance: '内网数据源可采集且结果只经平台入库；失联/越权/篡改被拒并告警；吊销立即失效'
  },
  {
    key: 'dataops-config-as-code',
    name: '配置即代码与环境发布',
    moduleKey: 'BASE',
    stageKey: 'M9',
    status: 'planned',
    fr: '工程效能',
    progress: 0,
    desc: '需求/数据源/任务/映射/质量规则/数据服务导出为版本化配置包（YAML/JSON），CLI/API 做静态校验（映射完整性、审批状态、合规与迁移兼容），支持 Git 同步、环境间发布单、差异对比与回滚；配置包不含凭证明文。',
    points: [
      '导出/导入版本化配置包（YAML/JSON），内容哈希校验',
      '静态校验：映射完整性、审批状态、合规与迁移兼容',
      'Git 仓库同步、环境间发布单、差异对比与回滚',
      '配置包仅引用 credentialId 或占位符，导入时人工补录/选择凭证'
    ],
    deps: ['demand-register', 'source-config-layers', 'base-cicd'],
    api: 'POST /api/v1/config-packages/validate|import|export · GET/POST /api/v1/config-releases',
    acceptance: '导出包无明文凭据；校验拦截缺映射/越权引用；发布失败可回滚且审计'
  },
  {
    key: 'approval-workflow-config',
    name: '可配置审批流',
    moduleKey: 'M3',
    stageKey: 'M9',
    status: 'planned',
    fr: 'FR-11',
    progress: 0,
    desc: '审批流程模板与节点配置：多级审批、会签/或签、条件路由（敏感级别/用途/数据量/类型）、加签/转交/委托、超时提醒与自动流转（高敏不自动通过）；需求/脚本/数据服务/订阅/合规删除复用统一流程引擎，流程版本化，旧实例按旧版本流转。',
    points: [
      '流程模板：多级、会签/或签、条件路由、加签/转交/委托',
      '超时提醒与自动流转（高敏不自动通过）、代理审批',
      '需求/脚本/数据服务/订阅/合规删除复用统一流程引擎',
      '流程版本化，旧实例按旧版本流转，全过程留痕'
    ],
    deps: ['approval', 'rbac'],
    api: 'GET/POST /api/v1/approval-flows · POST /api/v1/approval-flows/{id}/publish',
    acceptance: '条件路由正确；多级/会签/委托可流转；全过程留痕且与既有审批记录兼容'
  },
  {
    key: 'collaboration-hub',
    name: '协作与订阅',
    moduleKey: 'M1',
    stageKey: 'M9',
    status: 'planned',
    fr: 'FR-01',
    progress: 0,
    desc: '需求评论/@提醒、关注与动态订阅、变更通知；收藏/模板/批量 Excel 导入；需求间依赖关系（结果引用/前置需求）；站内消息中心与未读提醒。',
    points: [
      '需求评论/@ 提醒、评论与依赖变更留审计',
      '关注与动态订阅、变更通知，用户可关闭不关心的通知',
      '收藏/模板/批量 Excel 导入，需求间依赖（结果引用/前置需求）',
      '站内消息中心与未读提醒'
    ],
    deps: ['demand-register', 'notify-hub'],
    api: 'GET/POST /api/v1/demands/{id}/comments · POST /api/v1/demands/{id}/subscribe · GET /api/v1/messages',
    acceptance: '@ 与关注触发通知；评论与依赖变更留审计；用户可关闭不关心的通知'
  },
  {
    key: 'metering-billing',
    name: '计量、配额与成本分摊',
    moduleKey: 'M3',
    stageKey: 'M9',
    status: 'planned',
    fr: 'FR-04',
    progress: 0,
    desc: '统一计量任务执行次数、拉取行数、存储占用、API 调用、Token 消耗与沙箱时长；租户/部门/需求维度配额与超限策略（拒绝/降级/审批扩容）；成本看板与分摊报表，对接 multi-tenant 与既有 ai-quota。',
    points: [
      '统一计量：执行次数、拉取行数、存储占用、API 调用、Token、沙箱时长',
      '租户/部门/需求维度配额与超限策略（拒绝/降级/审批扩容）',
      '用量可按执行日志/存储/调用记录核对，报表可导出',
      '成本看板与分摊报表，对接 multi-tenant 与 ai-quota'
    ],
    deps: ['ai-quota', 'audit-log', 'trace'],
    api: 'GET /api/v1/metering/usage · GET /api/v1/metering/cost · GET/POST /api/v1/quotas',
    acceptance: '用量可按执行日志/存储/调用记录核对；超限策略生效；报表可导出'
  },

  // ===== 迭代十 M10：AI 治理与智能深化（Phase2.7）=====
  {
    key: 'ai-governance-console',
    name: 'AI 治理控制台',
    moduleKey: 'AI',
    stageKey: 'M10',
    status: 'planned',
    fr: 'FR-05',
    progress: 0,
    desc: '模型清单与路由策略（按数据敏感级/成本/任务类型选择模型或私有化模型）；调用与 Token 成本按部门/需求/用户维度分摊；红线策略（禁输出内容/禁工具/数据范围）；提示词与技能版本发布、回滚；评测报告与灰度门禁看板；按 source_type 专精技能/模型路由、对话治理深化（承接迭代三遗留 Phase2.10 L-07/L-09/L-10）。',
    points: [
      '模型清单与路由策略：按敏感级/成本/任务类型选模或私有化模型',
      '调用与 Token 成本按部门/需求/用户维度分摊，报表可核对',
      '红线策略：禁输出内容、禁工具、数据范围，敏感数据不发给未批准模型',
      '提示词/技能版本发布与回滚，评测报告与灰度门禁看板',
      '按 source_type（DB/API/FILE/SERVICE）与任务类型配置专精技能/模型路由（Phase2.10 L-07，可灰度可回滚）',
      'Token 用量明细按用户/需求/部门/角色维度查看与成本分摊（Phase2.10 L-09，与 M9 metering-billing 共用计量口径）',
      '对话治理深化（Phase2.10 L-10）：配额/限流按会话/角色/需求维度细化、多级递归摘要、长期偏好记忆显式可控（默认关闭、可查看可清除）',
      '评测报告纳入每类 source_type ≥20 样本与脚本语法/映射准确率门禁（协同 M4 ai-eval-scale，Phase2.10 L-03）'
    ],
    deps: ['ai-agent', 'ai-assistant', 'ai-quota', 'ai-eval'],
    route: '/ai',
    api: 'GET/POST /api/v1/ai-governance/models|policies · GET /api/v1/ai-governance/cost · GET /api/v1/ai-governance/eval-reports',
    acceptance: '路由策略与红线可审计；敏感数据不发给未批准模型；成本报表可核对；提示词/技能可版本回滚'
  },
  {
    key: 'ai-multimodal-ingest',
    name: '多模态采集辅助',
    moduleKey: 'AI',
    stageKey: 'M10',
    status: 'planned',
    fr: 'FR-05/12',
    progress: 0,
    desc: '在沙箱内提供 OCR/PDF/表格/图片解析工具与网页截图/样式变化检测（复用 sandbox-browser）；解析结果为结构化行 + 字段映射草稿；不可信文件/页面内容隔离与防提示词注入；产物转结果包经 IngestService 入库。M5.5 非结构化解析流水线的核心能力供给；协同 M4 需求附件解析（Phase2.10 L-01）。',
    points: [
      'ai-capability-hub 新增 parse_document / extract_table / vision_crawl 等工具',
      '解析输出结构化行与字段映射草稿，人工校对后生效',
      '不可信文件/页面内容隔离与防提示词注入',
      '持久化只经结果包与平台唯一入库入口',
      '协同 M4 ai-requirement-intake：需求附件（截图/PDF/表格）解析供给规范需求草稿（Phase2.10 L-01）'
    ],
    deps: ['sandbox-browser', 'sandbox-task-protocol', 'ai-result-ingest', 'ai-capability-hub'],
    acceptance: '恶意文件/注入内容被隔离；OCR/表格结果可人工校对；持久化只经结果包与唯一入库入口'
  },
  {
    key: 'ai-data-synthesis',
    name: '测试数据合成与演练数据集',
    moduleKey: 'AI',
    stageKey: 'M10',
    status: 'planned',
    fr: 'FR-05',
    progress: 0,
    desc: '基于结果表 schema、脱敏规则与样本分布生成仿真数据（保留分布但不可还原真实个体），用于脚本 dry-run、沙箱演练、联调与演示；合成数据标记来源、带保留期与自动清理。',
    points: [
      '按结果表 schema 与脱敏规则生成仿真数据，保留分布不可还原真实个体',
      '不越权引用敏感原值，仅用于测试/演练环境',
      '合成数据标记来源，带保留期与到期自动清理',
      '用于脚本 dry-run、沙箱演练与联调演示'
    ],
    deps: ['desensitize', 'classify-level', 'script-test-harness'],
    api: 'POST /api/v1/ai/synth-datasets · GET /api/v1/ai/synth-datasets',
    acceptance: '合成数据不还原真实个体、不越权引用敏感原值；到期自动清理；仅用于测试/演练环境'
  },
  {
    key: 'ai-recommendation',
    name: '需求/映射/规则智能推荐',
    moduleKey: 'AI',
    stageKey: 'M10',
    status: 'planned',
    fr: 'FR-05',
    progress: 0,
    desc: '基于历史需求、模板市场、血缘与质量记录，推荐可复用数据源/采集参数/映射/质量规则/语义指标；语义相似需求检索（升级关键词查重）；生成需求规范草稿与测试用例草稿，全部人工确认。',
    points: [
      '推荐可复用数据源/采集参数/映射/质量规则/语义指标',
      '语义相似需求检索，升级既有关键词查重',
      '需求规范草稿与测试用例草稿，推荐可溯源到历史依据与置信度',
      '不自动写入任何业务对象，均需人工确认'
    ],
    deps: ['ai-rag', 'lineage', 'template-market'],
    acceptance: '推荐可溯源到历史依据与置信度；不自动写入任何业务对象'
  },
  {
    key: 'ai-reconcile-copilot',
    name: '对账与异常归因助手',
    moduleKey: 'AI',
    stageKey: 'M10',
    status: 'planned',
    fr: 'FR-05/09',
    progress: 0,
    desc: '在 data-reconciliation 基础上自动解释差异（字段映射/时区/去重/源系统延迟/脚本逻辑），给出补采、修复、质量规则建议草稿；引用真实行/批次/日志证据，人工确认后执行。',
    points: [
      '差异归因：字段映射、时区、去重、源系统延迟、脚本逻辑',
      '给出补采/修复/质量规则建议草稿，引用真实行/批次/日志证据',
      '归因必须有证据引用、不臆造；建议均为草稿',
      '执行走确认卡片与审计，可回溯关联原对账批次'
    ],
    deps: ['data-reconciliation', 'trace', 'ai-assistant'],
    acceptance: '归因必须有证据引用、不臆造；建议均为草稿；执行后可回溯原对账批次'
  },
  {
    key: 'ai-ops-runbook',
    name: '智能运维助手与 Runbook',
    moduleKey: 'AI',
    stageKey: 'M10',
    status: 'planned',
    fr: 'FR-05/10',
    progress: 0,
    desc: '对话式只读运维查询（任务健康、SLA、队列、告警、死信）与受控操作草稿（暂停/恢复/重试/回填/切换模型路由）；运维 Runbook 知识库（与 ai-rag 合并）；高危运维动作需二次确认与双人复核。',
    points: [
      '只读运维查询：任务健康、SLA、队列、告警、死信',
      '受控操作草稿：暂停/恢复/重试/回填/切换模型路由',
      'Runbook 知识库并入 M10 ai-knowledge-hub（兼容 ai-rag，Phase2.10 L-06）',
      '高危动作二次确认 + 双人复核 + 全量审计，无自动生产变更'
    ],
    deps: ['ai-capability-hub', 'ops-kill-switch', 'alert-escalation', 'ai-knowledge-hub'],
    acceptance: '高危动作双人确认并全量审计；AI 不可用不影响运维手工操作；无自动生产变更'
  },
  {
    key: 'ai-knowledge-hub',
    name: '知识库管理与混合检索',
    moduleKey: 'AI',
    stageKey: 'M10',
    status: 'planned',
    fr: 'FR-05',
    progress: 0,
    desc: '承接迭代三遗留（Phase2.10 L-06）：把内置静态知识（16 条）升级为企业知识库——PRD/交付方案/操作手册/历史案例/schema/运维 Runbook 版本化入库，检索升级为 MySQL 全文索引 + 向量混合检索并按 source_type 精确匹配加权，回答给出文档来源与版本片段；提供知识库管理界面与入库审核/向量化流水线。',
    points: [
      '知识条目管理界面（分类/来源类型/版本/启停/灰度/入库审核），替代内置静态知识代码维护（L-11 知识维护流程）',
      'MySQL 全文索引 + 向量混合检索，按 source_type 精确匹配加权，返回命中词与文档来源（可溯源到版本/片段）',
      '文档入库流水线：解析→切片→向量化→索引，失败可重试；向量不可用时回退关键词/元数据检索',
      'Runbook 与运维知识并入（协同 M10 ai-ops-runbook）；切片/证据索引协同 M5.5 unstructured-chunk-index',
      '知识检索受权限与数据范围约束，敏感内容不入索引/不进模型上下文；凭证明文永不入知识库'
    ],
    deps: ['ai-rag', 'ai-governance-console', 'unstructured-chunk-index'],
    api: 'POST /api/v1/ai-tools/execute（search_knowledge） · GET/POST /api/v1/ai-governance/knowledge',
    acceptance: '知识命中可溯源到文档/版本/片段；管理端可审校启停并回滚版本；混合检索不可用时回退关键词；越权与敏感内容 0 放行'
  },

  // ===== 迭代十一 M11：容量底座与多租户（Phase2.8）=====
  {
    key: 'tenant-isolation',
    name: '多租户隔离与租户分级',
    moduleKey: 'M3',
    stageKey: 'M11',
    status: 'planned',
    fr: 'FR-04',
    progress: 0,
    desc: '租户模型与成员/角色、租户分级（池化/专属单元）与分片路由、租户维度配额/限流/缓存命名空间、每租户 KMS 密钥；跨租户共享走审批留痕，全链路 tenant_id 校验与默认拒绝。',
    points: [
      '租户模型、成员与角色，JWT 声明 + 请求头校验 + MyBatis 拦截器兜底',
      '租户分级（池化/专属单元）与分片路由，专属/池化可切换',
      '租户维度配额、限流与缓存命名空间',
      '每租户 KMS 密钥；跨租户访问 0 放行与越权审计'
    ],
    deps: ['multi-tenant', 'rbac', 'data-perm', 'audit-log'],
    api: 'GET/POST /api/v1/tenants · POST /api/v1/tenants/{id}/suspend|upgrade',
    acceptance: '跨租户访问 0 放行；租户配额超限按策略拒绝/降级并审计；专属/池化路由可按租户切换；存量数据按默认租户回填且查询兼容'
  },
  {
    key: 'metadata-sharding',
    name: '业务元数据分片与读写分离',
    moduleKey: 'BASE',
    stageKey: 'M11',
    status: 'planned',
    fr: '基础设施',
    progress: 0,
    desc: '业务库按 tenant_id + hash(demand_id) 分片（可选云托管分布式 MySQL），读写分离 + 热点元数据缓存，支撑千万级需求/字段/映射/任务元数据；分片键与路由表对 MyBatis 透明，支持在线扩容迁移与双读校验。',
    points: [
      '分片键与路由表对 MyBatis 透明',
      '读写分离与主从一致性读（写后读走主库/会话粘滞）',
      '热点元数据缓存与变更失效',
      '在线扩容迁移与双读校验'
    ],
    deps: ['base-dualds', 'demand-register', 'base-redis'],
    api: 'GET /api/v1/system/sharding/status',
    acceptance: '10^7 元数据下常规 CRUD/查询 p99 < 100ms；分片后存量查询兼容；主从延迟不破坏一致性读语义'
  },
  {
    key: 'result-shared-table',
    name: '结果逻辑表与统一分区大表',
    moduleKey: 'M1',
    stageKey: 'M11',
    status: 'planned',
    fr: 'FR-01/02',
    progress: 0,
    desc: '取消「一需求一物理表」硬约束：result_table_meta 保持逻辑表映射，物理上收敛为按 tenant_id + demand_id + collect_time 分区的统一热表与湖表，超大热需求保留独立热分区；老表 r_<demandId> 双读兼容并在线迁移。',
    points: [
      '逻辑表到物理表路由，DDL 不再随需求数增长',
      '统一分区热表（tenant_id + demand_id + collect_time）与分区滚动',
      '超大热需求独立热分区，其余共享大表',
      '存量 r_<demandId> 双读兼容与在线迁移校验'
    ],
    deps: ['result-table-1to1', 'field-mapping', 'result-query', 'result-export'],
    api: 'GET /api/v1/result-tables/{tableKey}/storage',
    acceptance: '千万级需求下物理表数量可控（常数级/租户级）；存量结果表双读一致；分区裁剪生效且按月分区滚动不停机'
  },
  {
    key: 'ingest-buffer',
    name: '写入缓冲与异步双写',
    moduleKey: 'BASE',
    stageKey: 'M11',
    status: 'planned',
    fr: '基础设施',
    progress: 0,
    desc: 'IngestService 唯一受控入库入口前置 Kafka 写入缓冲：按 tenant/demand 分区、批次幂等（traceId + batchNo）、批量落库、背压与死信；异步双写热 MySQL 与湖表，位点与积压可观测，下游故障不阻塞采集主链路。',
    points: [
      'Kafka Topic/分区键（tenant/demand）与批次幂等、重放',
      '批量落库、背压与失败重试、死信',
      '热 MySQL 与湖表异步双写及位点监控',
      '端到端可见 < 1s（热表 + 快照）'
    ],
    deps: ['base-mq', 'ai-result-ingest', 'watermark', 'dedup'],
    api: 'GET /api/v1/monitor/ingest-buffer',
    acceptance: '峰值 10 万行/秒持续写入不阻塞主链路；重复投递不重复落库；湖表/热表任一故障可恢复且不丢数据'
  },
  {
    key: 'dedup-tiering',
    name: '去重分层与幂等下沉',
    moduleKey: 'M1',
    stageKey: 'M11',
    status: 'planned',
    fr: 'FR-02',
    progress: 0,
    desc: '去重从 biz 库单表 1:1 登记升级为分层：批次幂等优先，去重表按时间分区 + TTL 清理，可选布隆过滤/唯一约束下沉到目标存储；避免结果行与去重记录同步膨胀，清理不影响幂等正确性。',
    points: [
      '批次幂等（traceId + batchNo）优先',
      '去重表按时间分区与 TTL 清理',
      '布隆过滤/唯一索引下沉（可选）',
      '幂等可重放，清理与分区滚动不阻塞写入'
    ],
    deps: ['dedup', 'watermark', 'result-shared-table', 'ingest-buffer'],
    api: 'GET /api/v1/system/dedup/stats',
    acceptance: '千亿结果不产生等量业务库去重记录；重复数据仍被拦截；清理与分区滚动不影响幂等正确性'
  },
  {
    key: 'policy-decision-cache',
    name: '权限决策缓存与脱敏投影',
    moduleKey: 'M3',
    stageKey: 'M11',
    status: 'planned',
    fr: 'FR-04/08',
    progress: 0,
    desc: '行级/字段级数据权限与脱敏决策结果缓存（租户/角色/用户/资源作用域键，含权限版本），写侧预计算多套脱敏投影，读侧按投影访问；权限/脱敏变更事件广播失效，越权与绕过检测审计。',
    points: [
      '决策缓存键与 TTL/权限版本失效',
      '多套脱敏投影预计算与口径一致性',
      '权限/脱敏变更事件广播失效',
      '越权与绕过检测审计，跨租户/跨角色缓存不可复用'
    ],
    deps: ['data-perm', 'rbac', 'desensitize', 'data-service-publish'],
    api: 'GET /api/v1/data-perm/decisions/cache-stats',
    acceptance: '高 QPS 下鉴权/脱敏不逐行回退数据库；权限变更后缓存及时失效；越权 0 放行'
  },
  {
    key: 'audit-streaming',
    name: '审计流式化与分层留存',
    moduleKey: 'M2',
    stageKey: 'M11',
    status: 'planned',
    fr: 'FR-08',
    progress: 0,
    desc: '控制面（审批/权限/配置/凭证/租户变更）保留全量哈希链审计；数据面访问审计走流式写入 + 聚合/采样与指标化，避免千万 QPS 下逐条落 MySQL；支持按租户/用户检索与证据导出。',
    points: [
      '控制面全量审计（哈希链，衔接 audit-integrity）',
      '数据面访问聚合/采样与指标化',
      '审计日志流式写入与冷存检索',
      '审计保留策略与证据导出'
    ],
    deps: ['audit-log', 'audit-integrity', 'observe-otel'],
    api: 'GET /api/v1/audit/stream-stats',
    acceptance: '控制面审计 100% 可验证防篡改；数据面审计不影响查询/写入延迟；可按租户/用户检索并满足留存要求'
  },

  // ===== 迭代十二 M12：千亿湖仓与极速访问服务（Phase2.8）=====
  {
    key: 'columnar-mpp',
    name: '列存 MPP 与物化引擎',
    moduleKey: 'BASE',
    stageKey: 'M12',
    status: 'planned',
    fr: '性能',
    progress: 0,
    desc: '引入列存 MPP（Doris/StarRocks/ClickHouse 或云托管）承载高选择性查询与聚合，向量化执行、分区裁剪与查询下推；与湖仓/热 MySQL 路由协同，引擎不可用自动回退并告警。',
    points: [
      '列存引擎选型与部署/云托管',
      '查询下推与分区裁剪',
      '与热 MySQL/湖仓查询路由协同',
      '引擎健康监控与故障自动回退'
    ],
    deps: ['lakehouse', 'semantic-layer', 'result-shared-table'],
    api: 'GET /api/v1/analytics/health',
    acceptance: '常见聚合 P95 秒级、热点物化毫秒级；引擎故障自动回退并告警'
  },
  {
    key: 'materialized-view',
    name: '物化视图与预聚合',
    moduleKey: 'M4',
    stageKey: 'M12',
    status: 'planned',
    fr: 'FR-09',
    progress: 0,
    desc: '基于语义层指标定义物化视图/预聚合，增量或定时刷新，发布为数据服务与快照缓存；刷新失败回退最近快照；支持多租户隔离视图。',
    points: [
      '物化定义与刷新策略（增量/定时）',
      '指标口径复用语义层，结果与明细口径一致',
      '数据服务/订阅直接命中物化，刷新失败回退最近快照',
      '多租户隔离视图'
    ],
    deps: ['semantic-layer', 'columnar-mpp', 'data-service-publish'],
    api: 'GET/POST /api/v1/materialized-views · POST /api/v1/materialized-views/{id}/refresh',
    acceptance: '物化结果与明细口径一致；刷新不影响查询可用性；热点指标 p99 毫秒级'
  },
  {
    key: 'query-gateway',
    name: '统一查询网关与查询预算',
    moduleKey: 'M6',
    stageKey: 'M12',
    status: 'planned',
    fr: 'FR-06',
    progress: 0,
    desc: '所有结果查询/数据服务/订阅/NL2SQL 经统一查询网关：查询预算（扫描行数/时限/并发/超时）、keyset 分页替代 OFFSET、COUNT 预计算/缓存、慢查询熔断、防大查询与异步导出、查询路由（缓存→列存/物化→湖仓→MySQL）。',
    points: [
      '查询预算与路由（缓存→列存/物化→湖仓→MySQL）',
      'keyset 分页替代 OFFSET，COUNT 预计算/缓存',
      '慢查询熔断与异步导出',
      '配额/限流与 trace 关联，NL2SQL 只经网关只读访问'
    ],
    deps: ['data-service-publish', 'openapi-auth', 'result-query', 'data-perm'],
    api: 'POST /api/v1/query-gateway/query · GET /api/v1/query-gateway/budgets',
    acceptance: '超预算查询被拦截或转异步；深分页无 OFFSET 退化；查询延迟与回源符合 SLO'
  },
  {
    key: 'result-cache',
    name: '多级结果缓存与租户作用域键',
    moduleKey: 'M6',
    stageKey: 'M12',
    status: 'planned',
    fr: 'FR-06',
    progress: 0,
    desc: '本地缓存 + Redis 集群 + 结果快照多级缓存；缓存键纳入租户/角色/权限版本/脱敏投影；热点快照与物化结果常驻；变更事件精准失效与击穿/雪崩防护。',
    points: [
      '租户/角色/权限版本/脱敏投影作用域缓存键',
      '快照与热点结果预加载',
      '变更事件驱动失效与一致性校验',
      '缓存击穿/雪崩防护'
    ],
    deps: ['base-redis', 'result-query', 'tenant-isolation', 'policy-decision-cache'],
    api: 'GET /api/v1/cache/stats · POST /api/v1/cache/invalidate',
    acceptance: '热点查询 p99 毫秒级；跨租户/角色缓存不可复用；失效后一致性可验证'
  },
  {
    key: 'push-channel',
    name: '推送优先消费分流',
    moduleKey: 'M6',
    stageKey: 'M12',
    status: 'planned',
    fr: 'FR-06',
    progress: 0,
    desc: '将高频拉取改为推送优先：订阅/Sink/Webhook/Kafka 事件流主动投递，按租户/订阅/数据类型分区，至少一次、有序、位点监控与重放；保留按需拉取 API 兜底。',
    points: [
      '订阅事件流与分区键（租户/订阅/数据类型）',
      '至少一次投递、位点监控与重放',
      '推送量/失败/积压指标',
      '拉取 API 仅兜底，受查询网关预算约束'
    ],
    deps: ['data-subscription', 'result-sink', 'kafka-stream', 'webhook', 'notify-hub'],
    api: 'GET /api/v1/push/subscriptions/status',
    acceptance: '可推送场景 90%+ 走推送；推送故障可回补；不重复/不丢关键事件'
  },

  // ===== 迭代十三 M13：云上托管与单元化弹性（Phase2.8）=====
  {
    key: 'cloud-managed',
    name: '云上托管与组件抽象',
    moduleKey: 'BASE',
    stageKey: 'M13',
    status: 'planned',
    fr: '部署形态',
    progress: 0,
    desc: '规模增长后切换云托管组件：对象存储（S3/OSS）、托管 Kafka、托管 OLAP/湖仓、托管分布式 MySQL、API 网关、CDN 与 KMS；保留存储/消息/查询/KMS 抽象接口与私有化实现，迁移双跑与配置切换可回退。',
    points: [
      '托管组件清单与适配层（对象存储/消息/查询/KMS/网关）',
      '逐步迁移/双跑与配置切换、回退',
      '云上运维与成本监控',
      '国产化与私有化兼容保留'
    ],
    deps: ['base-deploy', 'lakehouse', 'columnar-mpp', 'base-mq'],
    api: 'GET /api/v1/system/runtime-profile',
    acceptance: '同一版本可在云托管与私有化形态运行；迁移过程业务不中断；组件切换可回退'
  },
  {
    key: 'cell-multi-region',
    name: '单元化与多可用区多活',
    moduleKey: 'BASE',
    stageKey: 'M13',
    status: 'planned',
    fr: '部署形态/高可用',
    progress: 0,
    desc: '按租户/地域单元化部署（每单元独立服务、缓存、消息、数据分片）；同城多可用区多活、单元故障隔离、租户专属单元、跨单元路由与数据驻留策略；容灾演练与切换。',
    points: [
      '单元路由与租户归属',
      '同城多活与单元故障隔离',
      '数据驻留与副本策略',
      '容灾演练与切换'
    ],
    deps: ['cloud-managed', 'tenant-isolation', 'base-observe'],
    api: 'GET /api/v1/system/cells/status',
    acceptance: '单单元故障不影响其他租户；租户可指定单元；同城多活 RPO≈0、RTO 分钟级'
  },
  {
    key: 'edge-cache',
    name: '边缘缓存与快照静态化',
    moduleKey: 'M6',
    stageKey: 'M13',
    status: 'planned',
    fr: 'FR-06',
    progress: 0,
    desc: '面向千万 QPS 峰值：热点查询结果/快照生成签名化静态视图，经 CDN/边缘节点缓存，边缘校验租户与授权签名及短 TTL；未命中回源到查询网关且回源受限流与合并保护。',
    points: [
      '边缘缓存键与租户/权限版本、签名策略',
      '签名 URL/令牌与短 TTL，越权/过期快照不可访问',
      '边缘回源限流与请求合并',
      '静态化快照与一致性刷新'
    ],
    deps: ['result-cache', 'query-gateway', 'push-channel'],
    api: 'GET /api/v1/edge/cache/rules',
    acceptance: '千万 QPS 峰值模拟下 ≥99.9% 命中边缘/缓存/推送，源站回源 ≤ 1 万 QPS；越权/过期快照不可访问'
  },
  {
    key: 'elastic-scaling',
    name: '弹性扩缩与容量门禁',
    moduleKey: 'BASE',
    stageKey: 'M13',
    status: 'planned',
    fr: '运维/容量',
    progress: 0,
    desc: '基于队列积压、QPS、延迟、CPU、缓存命中的自动扩缩（服务/执行器/查询层副本）；容量基线与压测门禁纳入流水线；热点自动隔离与限流；容量报告与水位预测。',
    points: [
      '指标驱动的自动扩缩策略',
      '容量基线与压测门禁（写入/查询/并发），不达标阻断发布',
      '热点自动隔离与限流',
      '容量报告与水位预测'
    ],
    deps: ['cloud-managed', 'observe-otel', 'executor-scaling', 'query-gateway'],
    api: 'GET /api/v1/capacity/baselines · GET /api/v1/capacity/scaling-events',
    acceptance: '压测门禁不达标阻断发布；指标触发扩缩生效；容量基线可追溯'
  },
  {
    key: 'finops-metering',
    name: '租户成本分摊与 FinOps',
    moduleKey: 'M3',
    stageKey: 'M13',
    status: 'planned',
    fr: 'FR-04',
    progress: 0,
    desc: '在 M9 计量基础上按租户/部门/需求分摊存储、计算、查询、Token 与出口成本，支持预算告警、超额策略与优化建议；作为云上托管与多租户定价依据。',
    points: [
      '成本项与分摊口径（存储/计算/查询/Token/出口）',
      '租户预算、预算告警与超额策略',
      '成本报表与优化建议',
      '与计量/配额联动，计费口径可审计'
    ],
    deps: ['metering-billing', 'tenant-isolation', 'consumption-insight'],
    api: 'GET /api/v1/finops/cost · GET/POST /api/v1/finops/budgets',
    acceptance: '成本可按租户核对与导出；预算超限告警/限流生效；计费口径可审计'
  },
  {
    key: 'priv-degrade-tier',
    name: '私有化轻量降级交付档',
    moduleKey: 'BASE',
    stageKey: 'M13',
    status: 'planned',
    fr: '部署形态',
    progress: 0,
    desc: '面向中小规模的私有化轻量档：仅 MySQL+Redis+RabbitMQ+MinIO 单套即可运行（无 Kafka/列存/湖仓/边缘），自动降级为 M6~M11 能力并保留主链路与合规红线；与集群档共用 schema、接口与权限模型。',
    points: [
      '轻量档组件裁剪与自动降级',
      '能力开关与配置探测',
      '与集群档数据兼容（同一 schema/逻辑表）',
      '轻量档回归与性能基线'
    ],
    deps: ['base-deploy', 'cloud-managed', 'base-mq', 'base-redis'],
    api: 'GET /api/v1/system/profile',
    acceptance: '轻量档完整跑通需求→采集→入库→查询主链路；降级不绕过权限/脱敏/审计；与集群档可升级迁移'
  },

]

/* =============================================================================
 * 迭代承诺分层（Phase2.11 重基线，口径见《Phase2.11-迭代承诺与重基线方案.md》）
 * - commit    已承诺：承诺迭代的 P0 准出项，迭代内冻结，准出必须通过
 * - candidate 候选池：蓝图可见但不计准出，按容量排队（规划能力默认落此层）
 * - frozen    触发式：附业务量/事件触发器，触发后才排期
 * 调整承诺分层只改本区块；校验要求：所有 planned 能力必须有 commitment，frozen 必须带 trigger。
 * ========================================================================== */

/** 已承诺（P0）能力：按顺序承诺的迭代列出 P0 准出项（M4 为 M4.1 承诺集，11 项，已随 Phase2.12/2.13/2.16 三批次全部落地，承诺交付率 11/11、溢出 0；M4.5 6 项已全部落地：credential-vault / source-type-registry / source-config-layers 随 Phase2.14 批次一，param-variables / demand-multi-source / job-multi-source 随 Phase2.15 批次二） */
const COMMITTED_BY_STAGE: Record<string, string[]> = {
  M4: [
    'sandbox-runtime',
    'sandbox-network',
    'sandbox-dependency-policy',
    'sandbox-credential-vault',
    'sandbox-task-protocol',
    'ai-script-sandbox',
    'ai-result-ingest',
    'script-editor',
    'script-test-harness',
    'ai-script-studio',
    'ai-eval-scale'
  ],
  'M4.5': [
    'source-type-registry',
    'credential-vault',
    'source-config-layers',
    'param-variables',
    'demand-multi-source',
    'job-multi-source'
  ],
  'M5.5': [
    'unstructured-asset-store',
    'unstructured-parse-pipeline',
    'unstructured-result-model',
    'unstructured-quality-evidence'
  ],
  M6: ['data-service-publish', 'data-subscription', 'result-sink', 'data-reconciliation'],
  M7: ['trigger-center', 'backfill-replay', 'ops-kill-switch', 'alert-escalation'],
  M8: [
    'sensitive-discovery',
    'quality-rule-dsl',
    'data-lifecycle',
    'audit-integrity',
    'kms-key-rotation',
    'crypto-sm-compat'
  ],
  M10: ['ai-knowledge-hub', 'ai-governance-console', 'ai-multimodal-ingest']
}

/** 触发式（frozen）能力：整个阶段按业务量/事件触发器启动 */
const FROZEN_BY_STAGE: Record<string, string> = {
  M9: '触发启动：≥3 个外部连接器/插件化诉求或客户合同要求；启动后第一批为 connector-plugin-sdk 与 dataops-config-as-code',
  M11: '触发启动：单租户结果行数 > 5 亿 或 业务元数据 > 100 万 或 明确多租户合同；先做 M11.1 最小底座（tenant_id / 逻辑结果表抽象 / 权限决策缓存 / 统一查询网关最小）',
  M12: '触发启动：单表 > 20 亿行 或 复杂分析查询 P95 > 5s 持续出现 或 冷热统一秒级查询成为交付硬要求',
  M13: '触发启动：并发访问峰值 > 5 万 QPS 或 多可用区容灾/单元化为合同要求',
  FUTURE: '按需评估：端到端自动采集流水线、受控能力生态、CDC 实时采集需单独立项评审'
}

/** 已收口阶段（M2 / M4）的 doing 遗留：降级为候选池，不再阻塞阶段收口 */
const CLOSURE_RESIDUAL_KEYS = new Set(['base-observe', 'sso', 'openapi-doc', 'sandbox-service'])

const COMMITTED_KEYS = new Set(Object.values(COMMITTED_BY_STAGE).flat())

for (const c of CAPABILITIES) {
  if (c.status === 'done') continue
  if (COMMITTED_KEYS.has(c.key)) {
    c.commitment = 'commit'
    continue
  }
  if (CLOSURE_RESIDUAL_KEYS.has(c.key)) {
    c.commitment = 'candidate'
    continue
  }
  if (c.stageKey in FROZEN_BY_STAGE) {
    c.commitment = 'frozen'
    c.trigger = FROZEN_BY_STAGE[c.stageKey]
    continue
  }
  if (c.status === 'planned') c.commitment = 'candidate'
}

export function capMapOf(list: Capability[]): Map<string, Capability> {
  return new Map(list.map((c) => [c.key, c]))
}
