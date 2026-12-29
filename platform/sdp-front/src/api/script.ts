import { http } from '@/utils/request'

/** 迭代四 M4.1：脚本工作台 API（/api/v1/scripts）。 */

export interface ScriptFinding {
  severity: 'error' | 'warning' | 'info' | string
  code: string
  message: string
  line?: number
  col?: number
}

export interface ScriptCheckView {
  ok: boolean
  status: 'PASS' | 'WARN' | 'FAIL' | string
  errorCount: number
  warningCount: number
  contentHash: string
  matchesCurrent?: boolean
  checkFresh?: boolean
  findings: ScriptFinding[]
  reportId?: string
  scriptId?: string
  checkedAt?: string
  runtime?: string
  lastCheckStatus?: string
  lastCheckSummary?: string
}

export interface ScriptRunView {
  runId: string
  scriptId: string
  contentHash?: string
  runtime?: string
  mode?: string
  taskId?: string
  status: string
  errorCode?: string
  errorMessage?: string
  rowCount?: number
  durationMs?: number
  schema?: any[]
  previewRows?: Record<string, any>[]
  warnings?: string[]
  artifact?: Record<string, any> | null
  inputRowCount?: number
  operatorName?: string
  createTime?: string
  updateTime?: string
  /** dry-run 响应附带：内联结果行（≤200 行）或静态拒绝 findings */
  rows?: Record<string, any>[]
  findings?: ScriptFinding[]
}

export interface BindableCredential {
  credentialId: string
  credentialName: string
  authType: string
  authTypeLabel?: string
  status?: string
  maskedAccount?: string | null
  expireTime?: string | null
}

export interface ScriptView {
  scriptId: string
  demandId?: string | null
  demandName?: string | null
  name: string
  description?: string | null
  language: string
  runtime?: string
  sourceType?: string
  content?: string
  contentHash?: string
  version: number
  ownerId?: string
  ownerName?: string
  dependencyManifest: string[]
  networkWhitelist: string[]
  params?: Record<string, any> | null
  timeoutMs?: number
  status: string
  /** sandbox-credential-vault：脚本绑定的凭证ID（仅保存 ID，明文永不落库） */
  credentialRef?: string | null
  credentialSummary?: BindableCredential | null
  lastCheckStatus?: string | null
  lastCheckTime?: string | null
  lastCheckSummary?: string | null
  approvedVersion?: number | null
  approvedTime?: string | null
  checkFresh?: boolean
  approvedMatches?: boolean
  createTime?: string
  updateTime?: string
  recentRuns?: ScriptRunView[]
  latestCheck?: ScriptCheckView | null
}

export interface ScriptVersionView {
  versionId: string
  scriptId: string
  version: number
  name?: string
  language?: string
  content?: string
  contentHash?: string
  dependencyManifest?: string[]
  networkWhitelist?: string[]
  params?: Record<string, any> | null
  timeoutMs?: number
  changeNote?: string
  source?: string
  operatorName?: string
  createTime?: string
  contentLength?: number
}

export interface ScriptRuntimeInfo {
  sandbox: Record<string, any>
  sandboxEnabled: boolean
  available: boolean
  dependencyWhitelist: Record<string, string[]>
  languages: { language: string; runtime: string }[]
  limits: Record<string, number>
  /** sandbox-credential-vault 运行时能力元信息（注入方式/掩码/TTL 上下限/可注入认证类型） */
  credentialVault?: {
    enabled: boolean
    injection: string
    mask: string
    minTtlMs: number
    maxTtlMs: number
    allowedAuthTypes: string[]
    activeLeases?: number
  }
}

export interface ScriptPayload {
  name?: string
  demandId?: string | null
  language?: string
  description?: string | null
  content?: string
  dependencyManifest?: string[]
  networkWhitelist?: string[]
  params?: Record<string, any> | null
  timeoutMs?: number
  sourceType?: string
  changeNote?: string
  /**
   * 绑定凭证：undefined/null=保持现状，空串=解除绑定，非空=绑定到该凭证。
   */
  credentialRef?: string | null
}

export interface ScriptAiRewriteResult {
  scriptId: string
  instruction: string
  language: string
  originalContent: string
  proposedContent: string
  changeNote?: string | null
  model?: string | null
  degraded: boolean
  degradedReason?: string | null
  changed: boolean
  /** 恒为 false：改稿建议不落库、不自动保存，需人工在 diff 弹窗确认采纳 */
  applied: boolean
}

export const ALLOWED_RUNTIMES = ['python', 'node'] as const

export function runtimeOf(language: string): string {
  const lang = (language || '').toLowerCase()
  if (lang === 'javascript' || lang === 'js' || lang === 'node') return 'node'
  return 'python'
}

export function editorLanguageOf(language: string): string {
  return runtimeOf(language) === 'node' ? 'javascript' : 'python'
}

export const scriptApi = {
  list(params?: { keyword?: string; status?: string; demandId?: string }) {
    return http.get<ScriptView[]>('/scripts', params)
  },
  runtime() {
    return http.get<ScriptRuntimeInfo>('/scripts/runtime')
  },
  /** 可绑定凭证（启用、未过期且支持沙箱注入）；仅摘要不含明文。 */
  bindableCredentials(limit = 100) {
    return http.get<BindableCredential[]>('/scripts/credentials', { limit })
  },
  detail(scriptId: string) {
    return http.get<ScriptView>(`/scripts/${scriptId}`)
  },
  create(payload: ScriptPayload) {
    return http.post<ScriptView>('/scripts', payload)
  },
  update(scriptId: string, payload: ScriptPayload) {
    return http.put<ScriptView>(`/scripts/${scriptId}`, payload)
  },
  remove(scriptId: string) {
    return http.delete<void>(`/scripts/${scriptId}`)
  },
  checkInline(payload: {
    runtime: string
    content: string
    dependencyManifest?: string[]
    networkWhitelist?: string[]
  }) {
    return http.post<ScriptCheckView>('/scripts/check', payload)
  },
  check(scriptId: string, content?: string) {
    return http.post<ScriptCheckView>(`/scripts/${scriptId}/check`, content == null ? {} : { content })
  },
  dryRun(
    scriptId: string,
    payload: { params?: Record<string, any>; inputRows?: Record<string, any>[]; credentialRef?: string | null }
  ) {
    // 试运行同步等待沙箱任务结束（上限约 130s），放宽前端超时
    return http.post<ScriptRunView>(`/scripts/${scriptId}/dry-run`, payload, undefined, { timeout: 180000 })
  },
  /** AI 改稿建议：仅返回原文/建议稿/变更说明，不落库、不自动保存/执行。 */
  aiRewrite(scriptId: string, payload: { instruction: string; content?: string; language?: string }) {
    return http.post<ScriptAiRewriteResult>(`/scripts/${scriptId}/ai-rewrite`, payload, undefined, {
      timeout: 180000
    })
  },
  runs(scriptId: string, limit = 20) {
    return http.get<ScriptRunView[]>(`/scripts/${scriptId}/runs`, { limit })
  },
  cancelRun(scriptId: string, runId: string) {
    return http.post<ScriptRunView>(`/scripts/${scriptId}/runs/${runId}/cancel`)
  },
  submitApproval(scriptId: string, opinion?: string) {
    return http.post<ScriptView>(`/scripts/${scriptId}/submit-approval`, { opinion })
  },
  versions(scriptId: string) {
    return http.get<ScriptVersionView[]>(`/scripts/${scriptId}/versions`)
  },
  versionDetail(scriptId: string, versionId: string) {
    return http.get<ScriptVersionView>(`/scripts/${scriptId}/versions/${versionId}`)
  },
  restoreVersion(scriptId: string, versionId: string, changeNote?: string) {
    return http.post<ScriptView>(`/scripts/${scriptId}/versions/${versionId}/restore`, { changeNote })
  },
  disable(scriptId: string) {
    return http.post<ScriptView>(`/scripts/${scriptId}/disable`)
  }
}
