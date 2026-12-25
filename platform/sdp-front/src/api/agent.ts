import { useUserStore } from '@/stores/user'
import { http } from '@/utils/request'

/** 迭代四：站内 AI 会话（与后端 AgentSessionService 同构）。 */
export interface AgentSession {
  sessionId: string
  title?: string
  roleCode?: string
  contextType?: string
  contextId?: string
  messageCount?: number
  /** 是否置顶：1 置顶 / 0 普通（迭代三 P2 收尾：会话治理） */
  pinned?: number | boolean
  createTime?: string
  updateTime?: string
}

export interface AgentSessionDetail {
  session: AgentSession
  messages: any[]
}

export interface AgentConfirmResult {
  tool: string
  traceId: string
  data: any
}

/** 当前用户 AI 对话用量：今日配额 + 最近按日 Token 消耗。 */
export interface AgentUsage {
  quotaEnabled: boolean
  rateLimitPerMinute: number
  quota: {
    scope?: string
    day?: string
    used?: number
    limit?: number
    remaining?: number
    exceeded?: boolean
    degraded?: boolean
    note?: string
  } | null
  days: Array<{ day: string; tokens: number; messages: number }>
}

/** 关键字同时匹配会话标题与会话消息内容；置顶会话排在前。 */
export function listSessions(keyword?: string): Promise<AgentSession[]> {
  return http.get<AgentSession[]>('/agent/sessions', keyword ? { keyword } : undefined)
}

export function renameSession(id: string, title: string): Promise<AgentSession> {
  return http.patch<AgentSession>(`/agent/sessions/${encodeURIComponent(id)}`, { title })
}

export function pinSession(id: string, pinned: boolean): Promise<AgentSession> {
  return http.post<AgentSession>(`/agent/sessions/${encodeURIComponent(id)}/pin`, { pinned })
}

/** 导出会话为 Markdown 并触发浏览器下载。 */
export async function exportSession(id: string, title?: string): Promise<void> {
  const text = await http.get<string>(
    `/agent/sessions/${encodeURIComponent(id)}/export`,
    undefined,
    { responseType: 'text' }
  )
  const blob = new Blob([typeof text === 'string' ? text : String(text ?? '')], {
    type: 'text/markdown;charset=UTF-8'
  })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  const safeTitle = (title || `ai-session-${id}`).replace(/[\\/:*?"<>|\s]+/g, '_').slice(0, 40)
  a.href = url
  a.download = `${safeTitle}.md`
  document.body.appendChild(a)
  a.click()
  a.remove()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}

export function agentUsage(days = 7): Promise<AgentUsage> {
  return http.get<AgentUsage>('/agent/usage', { days })
}

export function getSession(id: string): Promise<AgentSessionDetail> {
  return http.get<AgentSessionDetail>(`/agent/sessions/${encodeURIComponent(id)}`)
}

export function deleteSession(id: string): Promise<void> {
  return http.delete<void>(`/agent/sessions/${encodeURIComponent(id)}`)
}

export function confirmTool(
  sessionId: string,
  tool: string,
  args: Record<string, any>
): Promise<AgentConfirmResult> {
  return http.post<AgentConfirmResult>('/agent/confirm', { sessionId, tool, args: args || {} })
}

export function agentHealth(): Promise<any> {
  return http.get<any>('/agent/health')
}

export interface AgentStreamHandlers {
  onMeta?: (data: any) => void
  onStatus?: (data: any) => void
  onDelta?: (data: any) => void
  onTool?: (data: any) => void
  onCard?: (data: any) => void
  onConfirm?: (data: any) => void
  onDone?: (data: any) => void
  onError?: (data: any) => void
}

export interface AgentChatPayload {
  sessionId?: string
  message: string
  roleCode?: string
  context?: { type?: string; id?: string }
}

export interface AgentDoneInfo {
  status?: string
  model?: string
  tokens?: number
  traceId?: string
  cancelled?: boolean
  quota?: AgentUsage['quota']
  promptVersion?: string
  skillVersion?: string
}

/**
 * 流式对话（SSE over fetch POST）。
 * 事件协议与后端透传一致：meta / status / delta / tool / card / confirm / done / error。
 */
export async function streamAgentChat(
  payload: AgentChatPayload,
  handlers: AgentStreamHandlers,
  signal?: AbortSignal
): Promise<void> {
  const user = useUserStore()
  const headers: Record<string, string> = {
    'Content-Type': 'application/json;charset=UTF-8',
    Accept: 'text/event-stream'
  }
  if (user.token) {
    headers.Authorization = `Bearer ${user.token}`
  }
  const response = await fetch('/api/v1/agent/chat', {
    method: 'POST',
    headers,
    body: JSON.stringify(payload),
    signal
  })

  if (!response.ok) {
    let message = `AI 服务请求失败（HTTP ${response.status}）`
    try {
      const body = await response.json()
      if (body?.message) message = String(body.message)
    } catch {
      /* 非 JSON 响应，使用默认文案 */
    }
    throw new Error(message)
  }

  const contentType = (response.headers.get('content-type') || '').toLowerCase()
  if (!contentType.includes('text/event-stream')) {
    let message = `AI 服务返回异常（HTTP ${response.status}）`
    try {
      const text = await response.text()
      if (text) {
        try {
          const body = JSON.parse(text)
          if (body?.message) message = String(body.message)
        } catch {
          message = text.slice(0, 200)
        }
      }
    } catch {
      /* 读取失败，使用默认文案 */
    }
    throw new Error(message)
  }
  if (!response.body) {
    throw new Error('当前浏览器不支持流式响应')
  }

  const reader = response.body.getReader()
  const decoder = new TextDecoder('utf-8')
  let buffer = ''
  let eventName = 'message'
  let dataLines: string[] = []

  const dispatch = () => {
    if (!dataLines.length) {
      eventName = 'message'
      return
    }
    const rawData = dataLines.join('\n').trim()
    const event = eventName || 'message'
    eventName = 'message'
    dataLines = []
    if (!rawData) return
    let data: any
    try {
      data = JSON.parse(rawData)
    } catch {
      return
    }
    switch (event) {
      case 'meta':
        handlers.onMeta?.(data)
        break
      case 'status':
        handlers.onStatus?.(data)
        break
      case 'delta':
        handlers.onDelta?.(data)
        break
      case 'tool':
        handlers.onTool?.(data)
        break
      case 'card':
        handlers.onCard?.(data)
        break
      case 'confirm':
        handlers.onConfirm?.(data)
        break
      case 'done':
        handlers.onDone?.(data)
        break
      case 'error':
        handlers.onError?.(data)
        break
      default:
        break
    }
  }

  const handleLine = (rawLine: string) => {
    const line = rawLine.replace(/\r$/, '')
    if (line === '') {
      dispatch()
      return
    }
    if (line.startsWith(':')) return
    if (line.startsWith('event:')) {
      eventName = line.slice(6).trim() || 'message'
      return
    }
    if (line.startsWith('data:')) {
      dataLines.push(line.slice(5).trim())
    }
  }

  try {
    while (true) {
      const { value, done } = await reader.read()
      if (done) break
      buffer += decoder.decode(value, { stream: true })
      let idx = buffer.indexOf('\n')
      while (idx >= 0) {
        handleLine(buffer.slice(0, idx))
        buffer = buffer.slice(idx + 1)
        idx = buffer.indexOf('\n')
      }
    }
    buffer += decoder.decode()
    if (buffer) {
      for (const line of buffer.split('\n')) {
        handleLine(line)
      }
    }
    dispatch()
  } finally {
    try {
      reader.releaseLock()
    } catch {
      /* 忽略释放失败 */
    }
  }
}
