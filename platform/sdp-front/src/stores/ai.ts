import { defineStore } from 'pinia'
import router from '@/router'
import {
  agentUsage,
  confirmTool,
  deleteSession as apiDeleteSession,
  exportSession as apiExportSession,
  getSession,
  listSessions,
  pinSession as apiPinSession,
  renameSession as apiRenameSession,
  streamAgentChat
} from '@/api/agent'
import type { AgentSession, AgentUsage } from '@/api/agent'
import {
  AI_SKILLS,
  contextLabel,
  inferRoleCode,
  isValidRoleCode,
  resolveContextFromRoute
} from '@/utils/aiSkills'
import type { AiContext } from '@/utils/aiSkills'
import { useUserStore } from '@/stores/user'
import { onAuthChange } from '@/utils/authEvents'

export interface ToolStep {
  name: string
  label: string
  phase: 'start' | 'end'
  ok?: boolean
  summary?: string
  elapsedMs?: number
  pendingConfirm?: boolean
  closed?: boolean
}

export interface ChatCard {
  type: string
  title: string
  data: any
}

export interface ConfirmItem {
  id: string
  tool: string
  label: string
  args: Record<string, any>
  summary?: string
  risk?: string
  status: 'pending' | 'running' | 'done' | 'failed' | 'cancelled'
  result?: any
  error?: string
}

export interface ChatMessage {
  id: string
  role: 'user' | 'assistant'
  content: string
  streaming?: boolean
  cancelled?: boolean
  statusText?: string
  tools?: ToolStep[]
  cards?: ChatCard[]
  confirms?: ConfirmItem[]
  error?: string
  traceId?: string
  model?: string
  tokens?: number
  promptVersion?: string
  skillVersion?: string
  createTime?: string
  status?: string
}

/** 会话排序：置顶优先，其次按最近更新时间倒序（与后端 ORDER BY pinned DESC, update_time DESC 对齐）。 */
function sortSessions(list: AgentSession[]): AgentSession[] {
  const ts = (v?: string) => {
    const t = v ? Date.parse(v.replace(' ', 'T')) : NaN
    return Number.isFinite(t) ? t : 0
  }
  return [...list].sort((a, b) => {
    const pa = a.pinned ? 1 : 0
    const pb = b.pinned ? 1 : 0
    if (pa !== pb) return pb - pa
    return ts(b.updateTime) - ts(a.updateTime)
  })
}

const ROLE_KEY = 'sdp_ai_role'
const CONFIRM_LABELS: Record<string, string> = {
  create_demand: '创建采集需求',
  create_source: '创建数据源',
  bind_demand_source: '关联数据源',
  update_technical_mappings: '补全技术映射',
  create_job: '创建采集任务',
  run_job: '触发任务执行',
  update_quality_rule: '更新质量规则'
}

let activeController: AbortController | null = null
/** 鉴权重置代际：异步响应/流式回调返回时若已切换账号则丢弃 */
let authEpoch = 0

function uid(prefix = 'm'): string {
  return `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`
}

/** 将后端落库的扁平 tool 事件序列折叠为步骤（start 与 end 合并）。 */
function toToolSteps(rawTools: any[]): ToolStep[] {
  const steps: ToolStep[] = []
  for (const t of rawTools || []) {
    if (!t || !t.name) continue
    const name = String(t.name)
    const label = String(t.label || name)
    if (t.phase === 'start') {
      const existing = steps.find((s) => !s.closed && s.name === name)
      if (existing) continue
      steps.push({
        name,
        label,
        phase: 'start',
        summary: t.summary ? String(t.summary) : '',
        closed: false
      })
    } else {
      const open = [...steps].reverse().find((s) => !s.closed && s.name === name)
      if (open) {
        open.phase = 'end'
        open.closed = true
        open.ok = t.ok !== false
        if (t.summary) open.summary = String(t.summary)
        if (typeof t.elapsedMs === 'number') open.elapsedMs = t.elapsedMs
        open.pendingConfirm = Boolean(t.pendingConfirm)
      } else {
        steps.push({
          name,
          label,
          phase: 'end',
          closed: true,
          ok: t.ok !== false,
          summary: t.summary ? String(t.summary) : '',
          elapsedMs: typeof t.elapsedMs === 'number' ? t.elapsedMs : undefined,
          pendingConfirm: Boolean(t.pendingConfirm)
        })
      }
    }
  }
  return steps
}

/** 将历史消息（meta_json）还原为前端消息模型，并回填已确认执行的高危操作。 */
function mapHistoryMessages(rawMessages: any[]): ChatMessage[] {
  const out: ChatMessage[] = []
  const pendingConfirms: ConfirmItem[] = []
  for (const m of rawMessages || []) {
    if (!m) continue
    const meta = m.meta || {}
    const role: 'user' | 'assistant' = m.role === 'user' ? 'user' : 'assistant'
    const msg: ChatMessage = {
      id: m.messageId ? `db-${m.messageId}` : uid(),
      role,
      content: String(m.content || ''),
      traceId: m.traceId || undefined,
      model: m.model || undefined,
      tokens: m.tokens || undefined,
      createTime: m.createTime || undefined,
      status: m.status || undefined
    }
    if (role === 'assistant') {
      if (Array.isArray(meta.tools) && meta.tools.length) {
        msg.tools = toToolSteps(meta.tools)
      }
      if (Array.isArray(meta.cards) && meta.cards.length) {
        msg.cards = meta.cards
      }
      if (Array.isArray(meta.confirms) && meta.confirms.length) {
        msg.confirms = meta.confirms.map((c: any) => ({
          id: String(c.id || uid('cf')),
          tool: String(c.tool || ''),
          label: String(c.label || c.tool || '操作'),
          args: c.args && typeof c.args === 'object' ? c.args : {},
          summary: c.summary ? String(c.summary) : '',
          risk: c.risk || 'high',
          status: 'pending' as const
        }))
        pendingConfirms.push(...msg.confirms)
      }
      if (meta.error) msg.error = String(meta.error)
      const confirmResult = meta.confirmResult
      if (confirmResult && confirmResult.tool) {
        const target = pendingConfirms.find(
          (c) => c.status === 'pending' && c.tool === String(confirmResult.tool)
        )
        if (target) {
          target.status = 'done'
          target.result = confirmResult.data
        }
      }
    }
    out.push(msg)
  }
  return out
}

function confirmSummary(tool: string, data: any): string {
  const label = CONFIRM_LABELS[tool] || '执行操作'
  const d = data && typeof data === 'object' ? data : {}
  let detail = ''
  if (d.sourceId) detail = `（sourceId=${d.sourceId}）`
  else if (d.jobId) detail = `（jobId=${d.jobId}）`
  else if (d.demandId) detail = `（demandId=${d.demandId}）`
  else if (d.ruleId) detail = `（ruleId=${d.ruleId}）`
  return `已确认并${label}${detail}，操作已记录审计。`
}

function confirmCards(tool: string, data: any): ChatCard[] {
  if (!data || typeof data !== 'object') return []
  switch (tool) {
    case 'create_demand':
      return [{ type: 'demand_created', title: '需求已创建', data }]
    case 'create_source':
      return [{ type: 'source', title: '数据源已创建', data }]
    case 'bind_demand_source':
      return [{ type: 'demand_link', title: '需求已关联数据源', data }]
    case 'update_technical_mappings':
      return [{ type: 'mapping', title: '技术映射已更新', data }]
    case 'create_job':
      return [{ type: 'job', title: '采集任务已创建', data }]
    case 'run_job':
      return [{ type: 'execution', title: '任务已触发', data }]
    case 'update_quality_rule':
      return [{ type: 'quality_rule_updated', title: '质量规则已更新', data }]
    default:
      return []
  }
}

export const useAiStore = defineStore('ai', {
  state: () => ({
    sessions: [] as AgentSession[],
    sessionsLoaded: false,
    sessionKeyword: '',
    activeSessionId: '',
    messages: [] as ChatMessage[],
    sending: false,
    usage: null as AgentUsage | null,
    usageLoading: false,
    roleCode: localStorage.getItem(ROLE_KEY) || '',
    activeContext: null as AiContext | null,
    drawerVisible: false,
    /** 审批意见回填：AI 审核建议卡片点击「回填审批意见」后暂存，审批中心监听消费 */
    pendingOpinion: null as { text: string; ts: number } | null,
    /** 预填输入框：其它页面（如审批中心）请求打开 AI 抽屉并自动填入提示词 */
    queuedPrompt: ''
  }),
  getters: {
    effectiveRoleCode(state): string {
      const user = useUserStore()
      if (isValidRoleCode(state.roleCode)) return state.roleCode
      return inferRoleCode(user.roles)
    },
    currentSkill(): (typeof AI_SKILLS)[number] {
      return AI_SKILLS.find((s) => s.code === this.effectiveRoleCode) || AI_SKILLS[0]
    },
    activeContextLabel(state): string {
      return contextLabel(state.activeContext)
    }
  },
  actions: {
    setRole(code: string) {
      if (!isValidRoleCode(code)) return
      this.roleCode = code
      localStorage.setItem(ROLE_KEY, code)
    },
    setContext(context: AiContext | null) {
      this.activeContext = context
    },
    clearContext() {
      this.activeContext = null
    },
    /** 审批意见回填：由 AI 卡片按钮触发，审批中心监听后填入审批弹窗意见框 */
    pushApprovalOpinion(text: string) {
      const safe = String(text || '').trim()
      if (!safe) return
      this.pendingOpinion = { text: safe, ts: Date.now() }
    },
    clearPendingOpinion() {
      this.pendingOpinion = null
    },
    /** 全局 AI 抽屉预填输入框（如审批中心「AI 审核建议」按钮） */
    queuePrompt(text: string) {
      this.queuedPrompt = String(text || '')
    },
    clearQueuedPrompt() {
      this.queuedPrompt = ''
    },
    openDrawer(context?: AiContext) {
      this.activeContext = context || resolveContextFromRoute(router.currentRoute.value)
      this.drawerVisible = true
    },
    closeDrawer() {
      this.drawerVisible = false
    },
    /** 登录、切换账号或登出时清空当前用户的 AI 会话与流式状态 */
    reset() {
      authEpoch++
      if (activeController) {
        activeController.abort()
        activeController = null
      }
      this.sessions = []
      this.sessionsLoaded = false
      this.sessionKeyword = ''
      this.activeSessionId = ''
      this.messages = []
      this.sending = false
      this.usage = null
      this.usageLoading = false
      this.roleCode = ''
      this.activeContext = null
      this.drawerVisible = false
      this.pendingOpinion = null
      this.queuedPrompt = ''
      localStorage.removeItem(ROLE_KEY)
    },
    async loadSessions() {
      const epoch = authEpoch
      const keyword = this.sessionKeyword.trim()
      try {
        const list = await listSessions(keyword || undefined)
        if (epoch !== authEpoch) return
        this.sessions = sortSessions(Array.isArray(list) ? list : [])
      } catch {
        if (epoch !== authEpoch) return
        /* 拦截器已提示 */
      } finally {
        if (epoch === authEpoch) this.sessionsLoaded = true
      }
    },
    /** 会话搜索：关键字同时匹配标题与消息内容（后端 LIKE 转义） */
    async searchSessions(keyword: string) {
      this.sessionKeyword = keyword || ''
      await this.loadSessions()
    },
    /** 会话重命名 */
    async renameSession(sessionId: string, title: string) {
      const safe = (title || '').replace(/\s+/g, ' ').trim()
      if (!sessionId || !safe) return
      const epoch = authEpoch
      try {
        const updated = await apiRenameSession(sessionId, safe.slice(0, 60))
        if (epoch !== authEpoch) return
        const target = this.sessions.find((s) => s.sessionId === sessionId)
        if (target) target.title = updated?.title || safe.slice(0, 60)
      } catch {
        /* 拦截器已提示 */
      }
    },
    /** 会话置顶 / 取消置顶 */
    async togglePin(session: AgentSession) {
      if (!session?.sessionId) return
      const next = !session.pinned
      const epoch = authEpoch
      try {
        const updated = await apiPinSession(session.sessionId, next)
        if (epoch !== authEpoch) return
        const target = this.sessions.find((s) => s.sessionId === session.sessionId)
        if (target) target.pinned = updated?.pinned ?? (next ? 1 : 0)
        this.sessions = sortSessions(this.sessions)
      } catch {
        /* 拦截器已提示 */
      }
    },
    /** 导出会话为 Markdown */
    async exportSession(sessionId: string) {
      const target = this.sessions.find((s) => s.sessionId === sessionId)
      if (!sessionId) return
      await apiExportSession(sessionId, target?.title)
    },
    /** 刷新当前用户对话用量（今日配额 + 按日 Token 消耗） */
    async loadUsage(days = 7) {
      if (this.usageLoading) return
      const epoch = authEpoch
      this.usageLoading = true
      try {
        const data = await agentUsage(days)
        if (epoch !== authEpoch) return
        this.usage = data || null
      } catch {
        /* 拦截器已提示 */
      } finally {
        if (epoch === authEpoch) this.usageLoading = false
      }
    },
    async selectSession(sessionId: string) {
      if (!sessionId || sessionId === this.activeSessionId) return
      if (this.sending) this.stop()
      const epoch = authEpoch
      try {
        const detail = await getSession(sessionId)
        if (epoch !== authEpoch) return
        this.activeSessionId = sessionId
        this.messages = mapHistoryMessages(detail?.messages || [])
        const session = detail?.session
        if (session?.roleCode && isValidRoleCode(session.roleCode)) {
          this.setRole(session.roleCode)
        }
        this.activeContext = session?.contextType
          ? { type: session.contextType, id: session.contextId || undefined }
          : null
      } catch {
        /* 拦截器已提示 */
      }
    },
    newSession() {
      if (this.sending) this.stop()
      this.activeSessionId = ''
      this.messages = []
      this.activeContext = null
    },
    async deleteSession(sessionId: string) {
      if (!sessionId) return
      const epoch = authEpoch
      try {
        await apiDeleteSession(sessionId)
        if (epoch !== authEpoch) return
        this.sessions = this.sessions.filter((s) => s.sessionId !== sessionId)
        if (this.activeSessionId === sessionId) {
          if (this.sending) this.stop()
          this.activeSessionId = ''
          this.messages = []
        }
      } catch {
        /* 拦截器已提示 */
      }
    },
    stop() {
      if (activeController) {
        activeController.abort()
      }
    },
    /**
     * 发送消息；appendUser=false 用于错误重试（保留原用户提问不重复追加）。
     */
    async sendMessage(text: string, options: { appendUser?: boolean } = {}) {
      const content = (text || '').trim()
      if (!content || this.sending) return
      if (options.appendUser !== false) {
        this.messages.push({
          id: uid('u'),
          role: 'user',
          content,
          createTime: new Date().toISOString()
        })
      }
      this.messages.push({
        id: uid('a'),
        role: 'assistant',
        content: '',
        streaming: true,
        statusText: '正在连接 AI 服务…',
        tools: [],
        cards: [],
        confirms: []
      })
      const aiMsg = this.messages[this.messages.length - 1]
      this.sending = true
      const epoch = authEpoch
      const isCurrent = () => epoch === authEpoch
      const controller = new AbortController()
      activeController = controller
      const context =
        this.activeContext && this.activeContext.type
          ? { type: this.activeContext.type, id: this.activeContext.id }
          : undefined

      try {
        await streamAgentChat(
          {
            sessionId: this.activeSessionId || undefined,
            message: content,
            roleCode: this.effectiveRoleCode,
            context
          },
          {
            onMeta: (d) => {
              if (!isCurrent()) return
              if (d?.sessionId && !this.activeSessionId) {
                this.activeSessionId = String(d.sessionId)
              }
              if (d?.traceId) aiMsg.traceId = String(d.traceId)
              if (d?.model) aiMsg.model = String(d.model)
              if (d?.promptVersion) aiMsg.promptVersion = String(d.promptVersion)
              if (d?.skillVersion) aiMsg.skillVersion = String(d.skillVersion)
              if (isValidRoleCode(d?.roleCode)) this.roleCode = String(d.roleCode)
              aiMsg.statusText = ''
            },
            onStatus: (d) => {
              if (!isCurrent()) return
              if (d?.text) aiMsg.statusText = String(d.text)
            },
            onDelta: (d) => {
              if (!isCurrent()) return
              if (d?.text) {
                aiMsg.content += String(d.text)
                aiMsg.statusText = ''
              }
            },
            onTool: (d) => {
              if (!isCurrent() || !d?.name) return
              const tools = (aiMsg.tools = aiMsg.tools || [])
              const name = String(d.name)
              const label = String(d.label || name)
              if (d.phase === 'start') {
                tools.push({
                  name,
                  label,
                  phase: 'start',
                  summary: d.summary ? String(d.summary) : '',
                  closed: false
                })
              } else {
                const open = [...tools].reverse().find((s) => !s.closed && s.name === name)
                if (open) {
                  open.phase = 'end'
                  open.closed = true
                  open.ok = d.ok !== false
                  if (d.summary) open.summary = String(d.summary)
                  if (typeof d.elapsedMs === 'number') open.elapsedMs = d.elapsedMs
                  open.pendingConfirm = Boolean(d.pendingConfirm)
                } else {
                  tools.push({
                    name,
                    label,
                    phase: 'end',
                    closed: true,
                    ok: d.ok !== false,
                    summary: d.summary ? String(d.summary) : '',
                    elapsedMs: typeof d.elapsedMs === 'number' ? d.elapsedMs : undefined,
                    pendingConfirm: Boolean(d.pendingConfirm)
                  })
                }
              }
            },
            onCard: (d) => {
              if (!isCurrent() || !d) return
              ;(aiMsg.cards = aiMsg.cards || []).push(d)
            },
            onConfirm: (d) => {
              if (!isCurrent() || !d) return
              const item: ConfirmItem = {
                id: String(d.id || uid('cf')),
                tool: String(d.tool || ''),
                label: String(d.label || d.tool || '操作'),
                args: d.args && typeof d.args === 'object' ? d.args : {},
                summary: d.summary ? String(d.summary) : '',
                risk: d.risk || 'high',
                status: 'pending'
              }
              ;(aiMsg.confirms = aiMsg.confirms || []).push(item)
            },
            onError: (d) => {
              if (!isCurrent()) return
              aiMsg.error = String(d?.message || 'AI 服务异常')
              aiMsg.statusText = ''
            },
            onDone: (d) => {
              if (!isCurrent()) return
              aiMsg.streaming = false
              aiMsg.statusText = ''
              if (d?.model) aiMsg.model = String(d.model)
              if (typeof d?.tokens === 'number') aiMsg.tokens = d.tokens
              if (d?.traceId) aiMsg.traceId = String(d.traceId)
              if (d?.cancelled) {
                aiMsg.cancelled = true
              }
              if (d?.promptVersion) aiMsg.promptVersion = String(d.promptVersion)
              if (d?.skillVersion) aiMsg.skillVersion = String(d.skillVersion)
              if (d?.status === 'FAILED' && !aiMsg.content && !aiMsg.error && !d?.cancelled) {
                aiMsg.error = 'AI 请求失败，请稍后重试'
              }
            }
          },
          controller.signal
        )
      } catch (err: any) {
        if (!isCurrent()) return
        aiMsg.streaming = false
        aiMsg.statusText = ''
        if (err?.name === 'AbortError' || controller.signal.aborted) {
          aiMsg.cancelled = true
        } else {
          aiMsg.error = err?.message || 'AI 服务请求失败'
        }
      } finally {
        aiMsg.streaming = false
        aiMsg.statusText = ''
        if (isCurrent()) {
          this.sending = false
          if (activeController === controller) activeController = null
          if (aiMsg.tools?.length) {
            for (const step of aiMsg.tools) {
              if (!step.closed) {
                step.closed = true
                if (step.ok === undefined) step.ok = false
              }
            }
          }
          this.loadSessions()
          this.loadUsage()
        }
      }
    },
    /**
     * 迭代三 P2 收尾：流式错误重试。
     * 移除最后一个失败/已停止的助手消息，并用其对应的用户提问重新发起对话（不重复追加提问）。
     */
    retryLast() {
      if (this.sending) return
      for (let i = this.messages.length - 1; i >= 0; i -= 1) {
        const m = this.messages[i]
        if (m.role !== 'assistant') continue
        if (m.streaming || (!m.error && !m.cancelled)) return
        let userText = ''
        for (let j = i - 1; j >= 0; j -= 1) {
          if (this.messages[j].role === 'user') {
            userText = this.messages[j].content
            break
          }
        }
        if (!userText) return
        this.messages.splice(i, 1)
        this.sendMessage(userText, { appendUser: false })
        return
      }
    },
    async confirmAction(message: ChatMessage, confirm: ConfirmItem) {
      if (!confirm || confirm.status === 'running' || confirm.status === 'done') return
      if (!this.activeSessionId) {
        message.error = '会话尚未建立，请先发送消息后再确认执行'
        return
      }
      confirm.status = 'running'
      confirm.error = ''
      const epoch = authEpoch
      try {
        const res = await confirmTool(this.activeSessionId, confirm.tool, confirm.args || {})
        if (epoch !== authEpoch) return
        confirm.status = 'done'
        confirm.result = res?.data ?? null
        this.messages.push({
          id: uid('a'),
          role: 'assistant',
          status: 'done',
          content: confirmSummary(confirm.tool, res?.data),
          traceId: res?.traceId || undefined,
          cards: confirmCards(confirm.tool, res?.data)
        })
        this.loadSessions()
      } catch (err: any) {
        if (epoch !== authEpoch) return
        confirm.status = 'failed'
        confirm.error = err?.message || '执行失败'
      }
    },
    cancelConfirm(_message: ChatMessage, confirm: ConfirmItem) {
      if (!confirm) return
      if (confirm.status === 'pending' || confirm.status === 'failed') {
        confirm.status = 'cancelled'
        confirm.error = ''
      }
    }
  }
})

// 登录/切换账号/登出统一清空 AI 会话，避免切换用户后残留上一账号的聊天记录
onAuthChange(() => {
  useAiStore().reset()
})
