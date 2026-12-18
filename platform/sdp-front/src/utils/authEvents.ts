type AuthListener = () => void

const listeners = new Set<AuthListener>()

/** 登录/切换账号/登出时通知需要隔离的本地状态（如 AI 会话）重置 */
export function onAuthChange(fn: AuthListener): () => void {
  listeners.add(fn)
  return () => listeners.delete(fn)
}

export function emitAuthChange(): void {
  for (const fn of [...listeners]) fn()
}
