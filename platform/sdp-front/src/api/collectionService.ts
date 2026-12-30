import { http, type PageResult } from '@/utils/request'

/** 数据服务（采集服务）目录管理 API（/api/v1/collection-services）。 */
export interface CollectionServiceParamDef {
  name: string
  label?: string
  type?: string
  placeholder?: string
  defaultValue?: string
  required?: boolean
  options?: string[] | null
}

export interface CollectionServiceResultTableDef {
  table: string
  name?: string
  incrementalColumn?: string
}

export interface CollectionServiceAction {
  actionId: string
  serviceId: string
  actionCode: string
  actionName: string
  description?: string
  endpoint: string
  statusPath?: string
  httpMethod: string
  paramLocation: string
  statusOnly?: boolean
  waitTimeoutSeconds?: number | null
  pollIntervalSeconds?: number | null
  params: CollectionServiceParamDef[]
  resultTables: CollectionServiceResultTableDef[]
  status: string
  sortNo?: number
  createTime?: string
  updateTime?: string
}

export interface CollectionServiceView {
  serviceId: string
  serviceCode: string
  serviceName: string
  description?: string
  status: string
  sortNo?: number
  actionCount?: number
  ownerId?: string
  createTime?: string
  updateTime?: string
  actions?: CollectionServiceAction[]
}

export interface CollectionServicePayload {
  serviceCode: string
  serviceName: string
  description?: string
  status?: string
  sortNo?: number
}

export interface CollectionServiceActionPayload {
  actionCode: string
  actionName: string
  description?: string
  endpoint: string
  statusPath?: string
  httpMethod: string
  paramLocation: string
  statusOnly?: boolean
  waitTimeoutSeconds?: number | null
  pollIntervalSeconds?: number | null
  params: CollectionServiceParamDef[]
  resultTables: CollectionServiceResultTableDef[]
  status?: string
  sortNo?: number
}

export interface CollectionServiceNodeView {
  nodeId: string
  nodeName: string
  baseUrl: string
  weight?: number
  status: string
  sortNo?: number
  remark?: string
  lastProbeTime?: string | null
  lastProbeOk?: boolean | null
  lastLatencyMs?: number | null
  lastError?: string | null
  healthy?: boolean
  ownerId?: string
  createTime?: string
  updateTime?: string
}

export interface CollectionServiceNodePayload {
  nodeName: string
  baseUrl: string
  weight?: number
  status?: string
  sortNo?: number
  remark?: string
}

export const collectionServiceApi = {
  page(params: { page?: number; pageSize?: number; keyword?: string; status?: string }) {
    return http.get<PageResult<CollectionServiceView>>('/collection-services', params)
  },
  catalog() {
    return http.get<any>('/collection-services/catalog')
  },
  detail(serviceId: string) {
    return http.get<CollectionServiceView>(`/collection-services/${serviceId}`)
  },
  create(payload: CollectionServicePayload) {
    return http.post<CollectionServiceView>('/collection-services', payload)
  },
  update(serviceId: string, payload: CollectionServicePayload) {
    return http.put<CollectionServiceView>(`/collection-services/${serviceId}`, payload)
  },
  remove(serviceId: string) {
    return http.delete<void>(`/collection-services/${serviceId}`)
  },
  createAction(serviceId: string, payload: CollectionServiceActionPayload) {
    return http.post<CollectionServiceAction>(`/collection-services/${serviceId}/actions`, payload)
  },
  updateAction(serviceId: string, actionId: string, payload: CollectionServiceActionPayload) {
    return http.put<CollectionServiceAction>(`/collection-services/${serviceId}/actions/${actionId}`, payload)
  },
  removeAction(serviceId: string, actionId: string) {
    return http.delete<void>(`/collection-services/${serviceId}/actions/${actionId}`)
  },
  listNodes() {
    return http.get<CollectionServiceNodeView[]>('/collection-services/nodes')
  },
  createNode(payload: CollectionServiceNodePayload) {
    return http.post<CollectionServiceNodeView>('/collection-services/nodes', payload)
  },
  updateNode(nodeId: string, payload: CollectionServiceNodePayload) {
    return http.put<CollectionServiceNodeView>(`/collection-services/nodes/${nodeId}`, payload)
  },
  removeNode(nodeId: string) {
    return http.delete<void>(`/collection-services/nodes/${nodeId}`)
  },
  probeNode(nodeId: string) {
    return http.post<CollectionServiceNodeView>(`/collection-services/nodes/${nodeId}/probe`)
  },
  probeAllNodes() {
    return http.post<CollectionServiceNodeView[]>('/collection-services/nodes/probe-all')
  }
}
