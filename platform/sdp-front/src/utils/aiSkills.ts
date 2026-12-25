/**
 * 迭代四：AI 工作台角色技能与页面上下文定义。
 * 角色编码与 agent-service/src/skills.mjs 保持一致：general / submitter / executor / auditor / governor。
 */
export interface AiChip {
  label: string
  prompt: string
}

export interface AiSkill {
  code: string
  name: string
  description: string
  icon: string
  chips: AiChip[]
  tips: string[]
}

export interface AiContext {
  type?: string
  id?: string
}

export const AI_SKILLS: AiSkill[] = [
  {
    code: 'general',
    name: '通用助手',
    description: '查询平台数据、解释流程与权限、解答平台使用问题',
    icon: 'ChatDotRound',
    chips: [
      { label: '平台采集主流程', prompt: '平台的标准采集主流程和各角色职责是什么？' },
      { label: 'Webhook 接入说明', prompt: 'Webhook 结果订阅怎么用？回调地址怎么填，签名如何计算，投递失败怎么重试？' },
      { label: '开放 API 接入说明', prompt: '开放 API 怎么接入？凭据怎么创建，签名怎么计算，在线调试失败怎么排查？' },
      { label: 'SSO 接入说明', prompt: '企业 SSO 怎么接入？OIDC 配置和回调地址怎么填，roleMap 角色映射与登录失败怎么排查？' },
      { label: '血缘与质量规则', prompt: '平台的血缘影响分析和质量规则/阈值分别怎么配置？有哪些注意事项？' },
      { label: '最近数据质量', prompt: '分析一下最近的数据质量情况' }
    ],
    tips: [
      '回答基于工具查询到的真实数据，查不到会如实说明',
      '可查询需求、数据源、任务、结果、质量、告警与审计',
      'Webhook 订阅、开放 API 等平台使用问题可查询内置知识库，支持按分类检索并命中缓存',
      '涉及写操作会先弹出确认卡片，点击确认后才执行'
    ]
  },
  {
    code: 'submitter',
    name: '需求提交助手',
    description: '可行性评估与查重、创建采集需求、查看需求进度',
    icon: 'DocumentAdd',
    chips: [
      {
        label: '分析需求可行性',
        prompt: '我想采集一批客户订单数据，帮我做可行性评估与查重：分析这个需求是否清晰可行、有没有相似需求，需要补齐哪些要素'
      },
      { label: '创建采集需求', prompt: '我想创建一个采集需求：平台角色清单，每天更新一次，字段包括角色编码、角色名称、状态。授权依据：自有系统。请帮我查重并生成字段清单，确认后创建。' },
      { label: '需求查重', prompt: '帮我查询平台最近的采集需求，看看有没有相似的重复需求' },
      { label: '查看需求进度', prompt: '我提交的需求目前进展到哪一步了？映射和任务情况如何？' }
    ],
    tips: [
      '给出可直接填入「需求登记」的规范描述与字段清单建议',
      '创建前会先做可行性评估与语义查重，输出阻塞项、相似需求候选与规范字段草稿',
      '创建需求等高危写操作会弹确认卡片，点击确认后才进入「待审核」',
      '授权依据、用途、共享范围与出境声明需由你明确提供，AI 不会编造；对话中暂不支持上传附件'
    ]
  },
  {
    code: 'executor',
    name: '采集执行助手',
    description: '端到端完成 数据源 → 技术映射 → 任务 → 执行 → 结果/质量 闭环',
    icon: 'Cpu',
    chips: [
      {
        label: '跑通采集闭环',
        prompt: '列出处于开发中的需求，选择一个未关联数据源的需求，按步骤完成数据源选择或创建、关联、补全技术映射、创建任务并触发执行'
      },
      { label: '拉取数据源样例', prompt: '查看最近的数据源列表，并拉取其中一个数据源的样例字段' },
      { label: '查看执行结果', prompt: '查看最近采集任务的执行记录和结果摘要' }
    ],
    tips: [
      '高危写操作（创建数据源、关联、映射、建任务、触发执行、更新质量规则）需点击确认卡片后才会执行',
      '数据源样例字段支持 DB / API / FILE / SERVICE（SERVICE 只读采样结果表，不触发采集）',
      '凭据（密码/令牌）不要发在对话里，请到数据源页面录入',
      'AI 沿用你的真实权限，越权操作会被工具层拒绝'
    ]
  },
  {
    code: 'auditor',
    name: '审核助手',
    description: '查看待办审批、核验需求与映射完整性、对比版本差异、给出审核意见草稿',
    icon: 'Stamp',
    chips: [
      { label: '我的待办审批', prompt: '查看我的待办审批数量和明细（需求/脚本/映射）并给出审核建议' },
      { label: '核验映射完整性', prompt: '检查最近待审核需求的字段映射完整度，指出缺失项' },
      { label: '对比需求版本差异', prompt: '对比最近待审核需求的历史版本差异，指出合规与字段变更风险，并起草审核意见' },
      { label: '生成审核意见草稿', prompt: '查看我的待办审批，针对待审需求输出风险点、审核要点与可直接回填的审核意见草稿' },
      { label: '近期操作审计', prompt: '总结最近 7 天的关键操作审计' }
    ],
    tips: [
      '汇总待审 DEMAND / SCRIPT / MAPPING 待办并输出审核要点与风险提示',
      '支持查看待审对象上下文、对比需求历史版本差异并起草可直接复制的审核意见',
      '审核意见草稿卡片支持「复制审核意见」或「回填审批意见」到审批弹窗',
      '参考历史质量与审计记录辅助判断风险；审批仍需在审批中心人工操作，AI 不会代为审批'
    ]
  },
  {
    code: 'governor',
    name: '数据治理助手',
    description: '分析数据质量根因、规则阈值建议、血缘影响与治理合规巡检',
    icon: 'DataAnalysis',
    chips: [
      { label: '分析数据质量', prompt: '分析最近的数据质量：通过率、质量分和失败批次，并对失败批次做根因分析' },
      { label: '规则与阈值建议', prompt: '根据最近的质量批次和现有规则，给出阈值调整与规则治理建议' },
      { label: '血缘影响分析', prompt: '分析 D-1 需求变更对上下游血缘的影响，列出受影响的需求、启用中的任务与风险建议' },
      { label: '治理合规巡检', prompt: '检查近 30 天的治理合规风险：出境评估、对外共享、授权依据、停用规则、高等级告警与高危 AI 操作' },
      { label: '告警分布', prompt: '查看当前告警的数量、等级和状态分布，给出优先处理建议' },
      { label: '审计摘要', prompt: '查看最近 7 天的审计摘要，指出异常或高频操作' }
    ],
    tips: [
      '优先指出失败批次、高频告警、异常审计动作与合规风险项',
      '支持字段级根因线索、质量规则阈值建议、血缘影响解读与治理合规巡检，结论附带处理路径',
      '质量规则调整（update_quality_rule）为高危写操作，需点击确认卡片后执行；全局阈值属部署配置，批次隔离请在质量治理页人工处理'
    ]
  }
]

export function isValidRoleCode(code?: string): boolean {
  return !!code && AI_SKILLS.some((s) => s.code === code)
}

/** 与后端 normalizeRoleCode 一致：按登录用户角色推断默认技能。 */
export function inferRoleCode(roles: string[] = []): string {
  const list = (roles || []).map((r) => String(r || '').toUpperCase())
  if (list.includes('ROLE_ADMIN') || list.includes('ADMIN')) return 'general'
  if (list.some((r) => r.includes('EXECUTOR'))) return 'executor'
  if (list.some((r) => r.includes('AUDITOR'))) return 'auditor'
  if (list.some((r) => r.includes('COMPLIANCE') || r.includes('GOVERNOR'))) return 'governor'
  if (list.some((r) => r.includes('SUBMITTER'))) return 'submitter'
  return 'general'
}

const CONTEXT_PAGE_LABELS: Record<string, string> = {
  demand: '需求',
  demand_audit: '需求审核',
  source: '数据源',
  job: '采集任务',
  result: '采集结果',
  approvals: '审批中心',
  script: '脚本工作台',
  quality: '质量治理',
  alerts: '监控告警',
  audit: '审计日志',
  knowledge: '平台知识',
  webhook: 'Webhook 推送',
  openapi: '开放 API',
  sso: 'SSO 接入'
}

export function contextLabel(context?: AiContext | null): string {
  if (!context || !context.type) return ''
  const base = CONTEXT_PAGE_LABELS[context.type] || context.type
  return context.id ? `${base} · ${context.id}` : base
}

/** 由当前路由推导页面上下文（打开全局抽屉时自动携带）。 */
export function resolveContextFromRoute(route: { path: string; query?: Record<string, any> }): AiContext | null {
  const path = route?.path || ''
  const query = route?.query || {}
  const pickQuery = (...keys: string[]): string | undefined => {
    for (const k of keys) {
      const v = query[k]
      if (typeof v === 'string' && v.trim()) return v.trim()
    }
    return undefined
  }
  let m: RegExpMatchArray | null
  if ((m = path.match(/^\/demands\/audit\/([^/]+)/))) {
    return { type: 'demand_audit', id: decodeURIComponent(m[1]) }
  }
  if ((m = path.match(/^\/demands\/([^/]+)$/)) && m[1] !== 'create') {
    return { type: 'demand', id: decodeURIComponent(m[1]) }
  }
  if ((m = path.match(/^\/sources\/([^/]+)$/))) {
    return { type: 'source', id: decodeURIComponent(m[1]) }
  }
  if (path === '/sources') return { type: 'source' }
  if ((m = path.match(/^\/jobs\/([^/]+)$/)) && !['create', 'dag', 'timeline'].includes(m[1])) {
    return { type: 'job', id: decodeURIComponent(m[1]) }
  }
  if (path === '/jobs') return { type: 'job' }
  if ((m = path.match(/^\/results\/([^/]+)\/([^/]+)$/))) {
    return { type: 'result', id: decodeURIComponent(m[1]) }
  }
  if (path === '/results') return { type: 'result', id: pickQuery('demandId') }
  if (path === '/approvals') return { type: 'approvals', id: pickQuery('bizType') }
  if ((m = path.match(/^\/scripts\/([^/]+)$/))) {
    return { type: 'script', id: decodeURIComponent(m[1]) }
  }
  if (path === '/governance/quality') return { type: 'quality' }
  if (path === '/monitor/alerts') return { type: 'alerts' }
  if (path === '/compliance/audit') return { type: 'audit' }
  if (path === '/system/webhooks') return { type: 'webhook' }
  if (path === '/system/openapi') return { type: 'openapi' }
  if (path === '/system/sso') return { type: 'sso' }
  return null
}
