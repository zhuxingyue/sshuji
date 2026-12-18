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
 * 全局抽屉、SSE 流式、5 类角色技能、18 个受控工具、高危双层确认、V29 会话持久化、用户上下文签名透传）
 * 已落地；采集执行闭环、角色能力深化、对话配额/会话治理、RAG 与评测、AI 脚本沙箱与自动化采集独立服务仍在演进。
 * AI 脚本与自动化执行规划：围绕「AI 脚本开发工作台 → 静态检查与样例测试 → 沙箱试运行与自修复 →
 * 审批与版本治理 → 自动化编排与运行自愈」补齐 M4 演进能力；最终在远期演进形成受审批/沙箱约束的端到端自动采集流水线。
 */

export type CapStatus = 'done' | 'doing' | 'planned'
export type StageStatus = 'done' | 'doing' | 'planned'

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
  { key: 'SB', name: '沙箱执行器', fr: 'FR-05/12', icon: 'Box', tone: 'orange', desc: '双运行时隔离、依赖安全准入、网络白名单与凭据托管' }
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
    status: 'doing',
    goal: '质量治理、运行看板、开放 API 与数据权限下沉',
    criteria: ['可观测项齐备', '接口测试全量通过', '质量评分可复算']
  },
  {
    key: 'M3',
    name: 'M3 AI 与沙箱底座',
    iteration: '迭代三',
    weeks: '4-6 周',
    status: 'doing',
    goal: '独立 agent-service 与受约束多 Agent 已落地；P1 脚本/映射草稿 + P2 对话式 AI 工作台（/ai、SSE、18 工具、高危确认），沙箱底座与 AI 脚本执行待 P3',
    criteria: ['golden set 回归通过', 'AI 工作台采集闭环与高危确认可用', 'AI 不可用不影响主链路']
  },
  {
    key: 'M4',
    name: 'M4 自动化采集',
    iteration: '迭代四',
    weeks: '6-8 周',
    status: 'planned',
    goal: '脚本开发工作台与 AI 脚本生成、静态检查/沙箱试运行、自动化编排执行与沙箱独立服务接入（AI_SCRIPT 审批后自动执行）',
    criteria: ['AU-01~09 全通过', 'AI 脚本经试运行、审批后在沙箱自动执行', '自动化编排发布/启停/回滚可审计', '沙箱隔离验收通过']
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
    key: 'FUTURE',
    name: '远期演进',
    iteration: 'PRD 11.x 扩展',
    weeks: '按需评估',
    status: 'planned',
    goal: '核心稳定后再启动：实时化、资产化与多租户',
    criteria: ['核心链路稳定性达标后评估启动']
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
    stageKey: 'M4',
    status: 'planned',
    fr: 'FR-07',
    progress: 0,
    desc: '数据源模块解耦：以类型注册表统一 DB/API/FILE/SERVICE 能力，收口适配接口与连接配置单一事实源，为 AI 全类型 schema、凭据安全托管与自动化沙箱服务打底。',
    points: ['按 source_type 注册适配器与能力声明（schema/采样/执行/配置表单）', '收口 SourceApi，消除服务层对具体适配器与 SourceMapper 的直读', '连接配置单一事实源与配置版本校验', '全类型 schema 推断与凭据安全表单/托管（对话不收集明文凭据）'],
    deps: ['source-service'],
    acceptance: '新增数据源类型不改业务主流程；AI 与采集执行均经统一注册表获取 schema/能力',
    api: 'GET/POST /api/v1/sources（后续按注册表暴露类型能力）'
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
    status: 'planned',
    fr: 'FR-12',
    progress: 0,
    desc: 'Monaco 按需加载的脚本编辑器，支持参数/依赖声明、AI 草稿 diff 采纳、沙箱内调试预览与结果抽样。',
    points: ['Monaco 路由级懒加载', '脚本参数与依赖清单声明', 'AI 草稿 diff 对比与采纳', '沙箱内调试运行与预览行数上限'],
    deps: ['sandbox-runtime'],
    acceptance: '调试结果可预览且不影响生产数据'
  },
  {
    key: 'script-test-harness',
    name: '脚本静态检查与样例测试',
    moduleKey: 'M7',
    stageKey: 'M4',
    status: 'planned',
    fr: 'FR-12',
    progress: 0,
    desc: '人工与 AI 脚本共用质量门：语法/AST/危险 API/依赖白名单静态检查，基于样例或模拟数据执行断言与输出 schema 校验。',
    points: [
      '语法、AST、危险 API 与依赖白名单检查',
      '样例数据/模拟数据用例执行与结果断言',
      '输出字段与需求技术映射一致性校验',
      '检查报告回显脚本编辑页与审批页'
    ],
    deps: ['script-editor', 'sandbox-runtime'],
    acceptance: '不合规脚本无法提交审批；报告可定位到行列与字段'
  },
  {
    key: 'template-market',
    name: '采集模板市场',
    moduleKey: 'M7',
    stageKey: 'FUTURE',
    status: 'planned',
    fr: 'FR-12',
    progress: 0,
    desc: '沉淀常用数据源采集模板，一键实例化为需求与任务。',
    points: ['模板上架与版本', '一键实例化', '模板使用度量'],
    deps: ['dual-view']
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
    desc: '平台内置多角色对话工作台：/ai 三栏页 + 顶栏全局 AI 抽屉，SSE 流式输出与 18 个受控工具，覆盖通用、需求提交、采集执行、审核、数据治理 5 类角色技能。',
    points: [
      '/ai 三栏工作台（会话列表/对话区/角色与快捷） + 全局 AI 抽屉；需求详情「AI 助手」自动携带页面上下文',
      'SSE 事件流（meta/status/delta/tool/card/confirm/done/error）与停止/重试',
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
    progress: 85,
    desc: '采集执行助手端到端跑通 需求→数据源→技术映射→任务→执行→结果/质量 闭环：12 个读取工具 + test_source + 5 个高危写工具。',
    points: [
      '读取工具覆盖需求概览、数据源列表与脱敏样例 schema、任务/执行记录、结果摘要、质量与告警',
      '高危写操作双层门禁：模型只发确认卡片，用户点击确认后经 /api/v1/agent/confirm 执行，工具层再校验 confirmedByUser 与权限',
      'update_technical_mappings 支持部分字段合并提交、dataType 归一与 sourceField 继承校验',
      '待补：SERVICE 数据源样例（当前 UNSUPPORTED）、FILE/API schema 稳定性与凭据安全表单'
    ],
    deps: ['ai-assistant'],
    api: 'POST /api/v1/agent/chat · POST /api/v1/agent/confirm',
    acceptance: '执行者可在对话中完成一次完整采集闭环，5 个高危动作均先确认后执行并审计'
  },
  {
    key: 'ai-requirement-assist',
    name: '需求提交者 AI 辅助',
    moduleKey: 'AI',
    stageKey: 'M3',
    status: 'doing',
    fr: 'FR-05',
    progress: 30,
    desc: '需求提交助手已支持可行性要点分析、规范需求与字段清单建议、list_demands 查重与需求进度追踪；规范需求草稿生成并回填登记页、语义查重与可行性评分仍在演进。',
    points: [
      '已实现：可行性/要素完整性建议、关键词查重、进度与映射完整度追踪',
      '已实现：规范需求描述与字段清单建议（引导到需求登记页填写，不代提交）',
      '规划：规范需求草稿生成与登记页回填、语义查重、可行性评分'
    ],
    deps: ['ai-assistant'],
    acceptance: '输出可复制回填且不臆造平台对象；不提供越权写入'
  },
  {
    key: 'ai-review-assist',
    name: '审核者 AI 辅助',
    moduleKey: 'AI',
    stageKey: 'M3',
    status: 'doing',
    fr: 'FR-05',
    progress: 30,
    desc: '审核助手已支持待办（DEMAND/SCRIPT/MAPPING）汇总、映射完整性核验、质量与审计参考及结构化审核建议；版本对比、风险提示与审核意见草稿仍在演进。',
    points: [
      '已实现：待办汇总、需求映射完整性核验',
      '已实现：参考质量与审计摘要输出风险点与建议（审批仍由人工在审批中心操作）',
      '规划：版本对比、风险提示、审核意见草稿'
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
    progress: 35,
    desc: '数据治理助手已支持质量概览与失败批次分析、结果摘要、告警分布与审计摘要，并给出治理处理路径；质量根因分析与规则建议仍在演进。',
    points: [
      '已实现：quality_overview 通过率/质量分/失败批次分析',
      '已实现：alert_overview 告警分布、audit_summary 审计摘要与处理路径建议',
      '规划：质量根因分析、规则阈值建议与治理合规检查建议'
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
    progress: 35,
    desc: '当前 search_knowledge 为平台内置静态知识条目（bigram/关键词检索，topK≤5）；规划升级为技能库/历史案例/schema 混合检索与 RAG，提示词版本化并按用户/需求灰度。',
    points: [
      '已实现：内置知识条目检索工具 search_knowledge 与 promptVersion/skillVersion 版本引用',
      '规划：按 source_type 精确匹配优先 + MySQL 全文索引/向量混合检索 + Redis 热点缓存',
      '规划：提示词版本按用户/需求灰度（5%→20%→100%）与回滚'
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
    progress: 50,
    desc: '已具备 P1 离线 golden set 回归（10 用例）、工具层权限/确认/审计与提示词安全约束；规划扩充每类 source_type ≥20 样本与对话评测集，形成灰度门禁。',
    points: [
      '已实现：离线 golden set 回归（npm run test:golden，10 用例）',
      '已实现：五层防护（权限、归属、确认、脱敏 maskForAgent、审计）与只用真实数据约束',
      '规划：每类 source_type ≥20 样本，扩充对话/工具调用评测集',
      '规划：脚本语法正确率 ≥95% / 映射准确率 ≥90%，不达标阻断灰度'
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
    progress: 60,
    desc: 'P1 生成流水线已接入按需求每日 Token 配额与三级降级；P2 对话已统计 tokens，但对话配额、用量看板与 agent_trace 联动仍在演进。',
    points: [
      '已实现：/api/v1/ai-tools/quota/consume 按自然日+需求累计（Redis，不可用降级本地计数）',
      '已实现：主模型→轻量→模板/规则三级降级与 quota-fallback',
      '已实现：P1 模型调用 15s 超时 + 指数退避重试；P2 流式 120s 超时与取消',
      '规划：对话 Token 配额、用量看板与 agent_trace 联动'
    ],
    deps: ['ai-agent', 'ai-assistant'],
    acceptance: '超限自动降级/提示且不阻断采集主链路；用量可按用户/需求查看'
  },
  {
    key: 'ai-chat-governance',
    name: '对话会话治理与对话配额',
    moduleKey: 'AI',
    stageKey: 'M3',
    status: 'planned',
    fr: 'FR-05',
    progress: 0,
    desc: '围绕对话式工作台的运营治理：对话 Token 配额、会话搜索/重命名/置顶/导出、保留期与摘要、SSE 心跳与断线重连。',
    points: [
      '对话配额与 agent_trace 联动',
      '会话搜索/重命名/置顶/导出/保留期/摘要',
      'SSE 心跳、断线重连与跨端恢复',
      '对话 golden set、评测与灰度'
    ],
    deps: ['ai-assistant'],
    acceptance: '对话用量可控可审计，会话可治理且断线可恢复'
  },
  {
    key: 'ai-script-studio',
    name: 'AI 脚本开发工作台',
    moduleKey: 'AI',
    stageKey: 'M4',
    status: 'planned',
    fr: 'FR-05/12',
    progress: 0,
    desc: '在 /ai 工作台与脚本页按需求、数据源类型与字段映射生成参数化脚本骨架（Python3/Node），支持自然语言改稿、diff 采纳、依赖声明与版本草稿；生成物不直接执行。',
    points: [
      '注入需求/映射/数据源 schema，生成入口契约（参数、分页/水位、返回字段）与样例注释',
      '自然语言局部改稿与 diff 对比采纳，保留人工编辑优先',
      '生成物落 custom_script 草稿并记录模型/提示词/技能版本与来源追溯',
      '依赖清单声明（运行时与包白名单）与模板片段复用'
    ],
    deps: ['ai-assistant', 'script-editor', 'source-type-registry'],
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
    status: 'planned',
    fr: 'FR-05/12',
    progress: 0,
    desc: '将 AI 生成脚本经静态检查/沙箱试运行与审批后在双运行时沙箱中真实执行，补齐 S4 结构化与 S5 沙箱调试，exec_type=ai_generated，版本与来源可追溯。',
    points: [
      'custom_script 草稿经检查与试运行后进入 SCRIPT 审批与版本管理',
      'AI_SCRIPT 占位 → 审批后沙箱真实执行，版本哈希与模型/提示词/技能来源追溯',
      'exec_type=ai_generated 与人工/配置脚本共用调度、入库、质量与审计通道',
      '执行失败回传日志与产物摘要，进入 AI 自愈建议或人工处置'
    ],
    deps: ['ai-agent', 'ai-script-studio', 'ai-script-debug-loop', 'script-test-harness', 'sandbox-runtime'],
    acceptance: 'AI 脚本与手工脚本同通道检查、审批与执行，未审批版本无法执行'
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
      '采集成功率、耗时与 Token 成本看板'
    ],
    deps: ['ai-automation-copilot', 'automation-orchestration', 'ai-script-sandbox', 'ai-chat-governance'],
    acceptance: '全流程可审计、可中断、可回滚；审批与沙箱红线不放宽'
  },

  // ===== 沙箱执行器 =====
  {
    key: 'sandbox-runtime',
    name: '双运行时沙箱',
    moduleKey: 'SB',
    stageKey: 'M4',
    status: 'planned',
    fr: 'FR-05/12',
    progress: 0,
    desc: 'Python3 与 Node 双运行时隔离执行用户脚本，最小权限与资源上限。',
    points: ['双运行时镜像', 'CPU/内存/时长上限', '执行审计与产物回收'],
    deps: ['ai-agent'],
    acceptance: '沙箱逃逸与越权访问测试全部拦截'
  },
  {
    key: 'sandbox-network',
    name: '网络白名单与隔离',
    moduleKey: 'SB',
    stageKey: 'M4',
    status: 'planned',
    fr: 'FR-12',
    progress: 0,
    desc: '沙箱出网仅允许数据源白名单，配合 NetworkPolicy/iptables 兜底。',
    points: ['出网白名单', 'NetworkPolicy/iptables', '违规访问告警'],
    deps: ['sandbox-runtime'],
    acceptance: '白名单外访问 100% 被拒绝并告警'
  },
  {
    key: 'sandbox-service',
    name: '自动化采集与沙箱独立服务',
    moduleKey: 'SB',
    stageKey: 'M4',
    status: 'planned',
    fr: 'FR-12',
    progress: 0,
    desc: '按 P3 将自动化采集执行与沙箱拆分独立服务接入平台：双运行时隔离、网络白名单、依赖准入、资源限额、审批后执行与异步任务编排，降低主平台压力与耦合。',
    points: [
      '独立服务接入与平台受控工具/服务令牌通信（不直连业务库）',
      'Python/Node 双运行时、CPU/内存/时长/磁盘限额与产物回收',
      '出网白名单 + NetworkPolicy/iptables 兜底与违规告警',
      '异步任务队列、状态回调、幂等重试与演练/生产环境隔离',
      '联动 AI_SCRIPT 审批后执行、自动化编排与数据源类型注册表'
    ],
    deps: ['sandbox-runtime', 'sandbox-network', 'sandbox-dependency-policy'],
    acceptance: '沙箱逃逸与白名单外访问全部拦截；独立服务不可用不影响采集主链路'
  },
  {
    key: 'sandbox-dependency-policy',
    name: '脚本依赖与安全准入',
    moduleKey: 'SB',
    stageKey: 'M4',
    status: 'planned',
    fr: 'FR-12',
    progress: 0,
    desc: '沙箱镜像预置受控依赖并锁定版本，危险 API/子进程/文件系统与出网行为静态扫描 + 运行时拦截，确保脚本只能在白名单能力内运行。',
    points: [
      'Python/Node 依赖白名单、版本锁定与制品缓存',
      '危险 API、内网地址与元数据访问静态扫描',
      '子进程/文件系统/网络系统调用运行时拦截',
      '违规行为阻断、审计并联动告警'
    ],
    deps: ['sandbox-runtime'],
    acceptance: '未授权依赖与危险调用 100% 被拒绝并留痕'
  },
  {
    key: 'sandbox-credential-vault',
    name: '沙箱凭据托管与短期注入',
    moduleKey: 'SB',
    stageKey: 'M4',
    status: 'planned',
    fr: 'FR-07/12',
    progress: 0,
    desc: '自动化任务运行时按数据源与任务签发短期凭据/令牌，只读注入沙箱环境，脚本、模型与日志均不接触明文凭据，任务结束即回收。',
    points: [
      '任务级短期凭据/令牌签发与最小权限授予',
      '环境变量或只读文件注入，日志自动脱敏',
      '运行结束/超时/失败即时回收与轮换',
      '与凭据安全表单及 source_type 注册表联动'
    ],
    deps: ['sandbox-runtime', 'sandbox-network', 'source-type-registry'],
    acceptance: '脚本与日志中无明文凭据；凭据仅任务期内有效'
  },

  // ===== 远期演进 =====
  {
    key: 'kafka-stream',
    name: 'Kafka 消息化流出',
    moduleKey: 'M6',
    stageKey: 'FUTURE',
    status: 'planned',
    fr: 'PRD 11.2',
    progress: 0,
    desc: '结果以事件流方式推送给下游，替代轮询拉取。',
    points: ['Topic 规划与分区', '至少一次投递', '消费位点监控'],
    deps: ['openapi-auth']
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
    stageKey: 'FUTURE',
    status: 'planned',
    fr: 'PRD 11.3',
    progress: 0,
    desc: '以结果表为资产单元编目，支撑检索、申请与服务化。',
    points: ['资产编目与检索', '资产申请流程', '服务化接口'],
    deps: ['lineage']
  },
  {
    key: 'multi-tenant',
    name: '多租户精细授权',
    moduleKey: 'M3',
    stageKey: 'FUTURE',
    status: 'planned',
    fr: 'PRD 11.3',
    progress: 0,
    desc: '租户隔离与配额，支持多部门独立运营同一平台。',
    points: ['租户维度隔离', '资源配额', '跨租户共享审批'],
    deps: ['data-perm', 'sso']
  },
  {
    key: 'lakehouse',
    name: '湖仓一体与隐私计算',
    moduleKey: 'BASE',
    stageKey: 'FUTURE',
    status: 'planned',
    fr: 'PRD 11.4',
    progress: 0,
    desc: '面向大规模数据沉淀的湖仓形态与隐私计算能力，属长期架构演进。',
    points: ['湖仓存储分层', '隐私计算对接', '资源池化'],
    deps: ['cdc', 'asset-catalog']
  }
]

export function capMapOf(list: Capability[]): Map<string, Capability> {
  return new Map(list.map((c) => [c.key, c]))
}
