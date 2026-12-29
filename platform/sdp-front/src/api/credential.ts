import { http, type PageResult } from '@/utils/request'

/** 迭代五 M4.5：出站凭证中心 API（/api/v1/credentials）。 */
export interface CredentialFieldDef {
  key: string
  label: string
  type: string
  required: boolean
  secret: boolean
  placeholder?: string
  options?: string[] | null
}

export interface AuthTypeDef {
  authType: string
  label: string
  description?: string
  fields: CredentialFieldDef[]
}

export interface CredentialSummary {
  credentialId: string
  credentialName: string
  authType: string
  authTypeLabel?: string
  status?: string
  maskedAccount?: string
}

export interface CredentialView {
  credentialId: string
  credentialName: string
  authType: string
  authTypeLabel?: string
  status: string
  description?: string
  secretConfig?: Record<string, any>
  maskedAccount?: string
  referencedCount?: number
  expireTime?: string | null
  lastCheckTime?: string | null
  lastUsedTime?: string | null
  ownerId?: string
  ownerName?: string
  createTime?: string
  updateTime?: string
}

export interface CredentialPayload {
  credentialName: string
  authType: string
  secretConfig: Record<string, any>
  description?: string
  status?: string
  expireTime?: string | null
}

export interface CredentialUsage {
  sourceId: string
  sourceName: string
  sourceType: string
  status: string
  ownerId?: string
  ownerName?: string
}

export interface SourceTypeSchema {
  type: string
  label: string
  description?: string
  connectionSchema: { key: string; label: string; widget: string; required: boolean; placeholder?: string; defaultValue?: string }[]
  credentialSchema?: { authTypes: string[] }
  bindingSchema: { key: string; label: string; widget: string; required: boolean; placeholder?: string; defaultValue?: string }[]
  bindingKeys: string[]
  connectionKeys: string[]
  capabilities: string[]
  robotsApplicable?: boolean
  /** /sources/{id}/schema 返回附加字段 */
  sourceId?: string
  credentialRef?: string | null
  credentialSummary?: CredentialSummary | null
  defaultConfig?: Record<string, any>
  configVersion?: number
}

export const credentialApi = {
  types() {
    return http.get<AuthTypeDef[]>('/credentials/types')
  },
  page(params: { page?: number; pageSize?: number; keyword?: string; authType?: string; status?: string }) {
    return http.get<PageResult<CredentialView>>('/credentials', params)
  },
  detail(credentialId: string) {
    return http.get<CredentialView>(`/credentials/${credentialId}`)
  },
  usages(credentialId: string) {
    return http.get<CredentialUsage[]>(`/credentials/${credentialId}/usages`)
  },
  create(payload: CredentialPayload) {
    return http.post<CredentialView>('/credentials', payload)
  },
  update(credentialId: string, payload: CredentialPayload) {
    return http.put<CredentialView>(`/credentials/${credentialId}`, payload)
  },
  rotate(credentialId: string, payload: CredentialPayload) {
    return http.post<CredentialView>(`/credentials/${credentialId}/rotate`, payload)
  },
  remove(credentialId: string) {
    return http.delete<void>(`/credentials/${credentialId}`)
  }
}

export const sourceTypeApi = {
  list() {
    return http.get<SourceTypeSchema[]>('/source-types')
  },
  detail(type: string) {
    return http.get<SourceTypeSchema>(`/source-types/${type}`)
  },
  sourceSchema(sourceId: string) {
    return http.get<SourceTypeSchema>(`/sources/${sourceId}/schema`)
  }
}
