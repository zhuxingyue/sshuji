import axios, { type AxiosRequestConfig } from 'axios'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores/user'
import router from '@/router'

export interface ApiResponse<T = any> {
  code: number
  message: string
  data: T
}

/** 错误码兜底文案（后端 message 优先） */
const ERROR_MESSAGE: Record<number, string> = {
  40001: '参数校验失败',
  40101: '登录已失效，请重新登录',
  40301: '无权限执行该操作',
  40401: '资源不存在',
  40901: '操作冲突或重复提交',
  42901: '请求过于频繁，请稍后重试',
  50001: '服务内部错误',
  50301: '服务暂不可用，请稍后重试'
}

const instance = axios.create({
  baseURL: '/api/v1',
  timeout: 30000
})

function uuid(): string {
  if (crypto?.randomUUID) return crypto.randomUUID()
  return 'req-' + Date.now() + '-' + Math.random().toString(16).slice(2)
}

instance.interceptors.request.use((config) => {
  const user = useUserStore()
  if (user.token) {
    config.headers.Authorization = `Bearer ${user.token}`
  }
  const method = (config.method || 'get').toLowerCase()
  if (method !== 'get') {
    config.headers['X-Request-Id'] = uuid()
  }
  return config
})

instance.interceptors.response.use(
  (response) => {
    const body = response.data as ApiResponse
    if (body && typeof body.code === 'number') {
      if (body.code === 0) {
        return body.data
      }
      if (body.code === 40101) {
        useUserStore().logout()
        router.replace('/login')
      }
      ElMessage.error(body.message || ERROR_MESSAGE[body.code] || '请求失败')
      return Promise.reject(new Error(body.message || String(body.code)))
    }
    return body
  },
  (error) => {
    const status = error.response?.status
    if (status === 401) {
      useUserStore().logout()
      router.replace('/login')
      ElMessage.error('登录已失效，请重新登录')
    } else if (status === 403) {
      ElMessage.error('无权限执行该操作')
    } else {
      const body = error.response?.data
      ElMessage.error(body?.message || ERROR_MESSAGE[status] || error.message || '网络异常')
    }
    return Promise.reject(error)
  }
)

export const http = {
  get<T = any>(url: string, params?: any, config?: AxiosRequestConfig): Promise<T> {
    return instance.get(url, { params, ...config }) as unknown as Promise<T>
  },
  post<T = any>(url: string, data?: any, params?: any, config?: AxiosRequestConfig): Promise<T> {
    return instance.post(url, data, { params, ...config }) as unknown as Promise<T>
  },
  put<T = any>(url: string, data?: any, params?: any): Promise<T> {
    return instance.put(url, data, { params }) as unknown as Promise<T>
  },
  patch<T = any>(url: string, data?: any, params?: any): Promise<T> {
    return instance.patch(url, data, { params }) as unknown as Promise<T>
  },
  delete<T = any>(url: string): Promise<T> {
    return instance.delete(url) as unknown as Promise<T>
  }
}

export interface PageResult<T> {
  list: T[]
  total: number
  page: number
  pageSize: number
}

export default instance
