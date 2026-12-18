import { defineStore } from 'pinia'
import { http } from '@/utils/request'
import { emitAuthChange } from '@/utils/authEvents'

export interface UserInfo {
  userId: string
  username: string
  realName: string
  roles: string[]
  permissions: string[]
  dept?: string
  email?: string
}

interface LoginResp {
  token: string
  expiresIn: number
  user: UserInfo
}

const TOKEN_KEY = 'sdp_token'
const USER_KEY = 'sdp_user'

export const useUserStore = defineStore('user', {
  state: () => ({
    token: localStorage.getItem(TOKEN_KEY) || '',
    userInfo: JSON.parse(localStorage.getItem(USER_KEY) || 'null') as UserInfo | null
  }),
  getters: {
    roles: (s) => s.userInfo?.roles || [],
    permissions: (s) => s.userInfo?.permissions || [],
    isAdmin: (s) => (s.userInfo?.roles || []).includes('ROLE_ADMIN'),
    isLogin: (s) => !!s.token,
    displayName: (s) => s.userInfo?.realName || s.userInfo?.username || '未登录'
  },
  actions: {
    async login(username: string, password: string) {
      const data = await http.post<LoginResp>('/auth/login', { username, password })
      this.token = data.token
      this.userInfo = data.user
      localStorage.setItem(TOKEN_KEY, data.token)
      localStorage.setItem(USER_KEY, JSON.stringify(data.user))
      emitAuthChange()
      return data
    },
    async fetchProfile() {
      const data = await http.get<UserInfo>('/auth/me')
      this.userInfo = { ...(this.userInfo || ({} as UserInfo)), ...data }
      localStorage.setItem(USER_KEY, JSON.stringify(this.userInfo))
      return this.userInfo
    },
    /** SSO 回调等外部登录入口写入会话 */
    setSession(token: string, user: UserInfo) {
      this.token = token
      this.userInfo = user
      localStorage.setItem(TOKEN_KEY, token)
      localStorage.setItem(USER_KEY, JSON.stringify(user))
      emitAuthChange()
    },
    hasPerm(perm?: string | string[]) {
      if (!perm) return true
      const perms = this.permissions
      const list = Array.isArray(perm) ? perm : [perm]
      return list.some((p) => perms.includes(p))
    },
    hasRole(role: string) {
      return this.roles.includes(role)
    },
    /** 是否本人创建的数据 */
    isOwner(ownerId?: string) {
      return !!ownerId && !!this.userInfo?.userId && ownerId === this.userInfo.userId
    },
    /** 数据归属操作校验：本人创建或管理者 */
    canOperateOwner(ownerId?: string) {
      return this.isAdmin || this.isOwner(ownerId)
    },
    logout() {
      this.token = ''
      this.userInfo = null
      localStorage.removeItem(TOKEN_KEY)
      localStorage.removeItem(USER_KEY)
      emitAuthChange()
    }
  }
})
