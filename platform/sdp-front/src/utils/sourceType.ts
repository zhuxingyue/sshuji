export type SourceTypeTag = 'primary' | 'success' | 'info' | 'warning' | 'danger'

export interface SourceTypeOption {
  value: string
  label: string
  tag: SourceTypeTag
}

/** 数据源类型统一目录（与后端 SourceAdapterFactory 注册的类型保持一致） */
export const SOURCE_TYPES: SourceTypeOption[] = [
  { value: 'DB', label: '数据库', tag: 'primary' },
  { value: 'FILE', label: '文件', tag: 'success' },
  { value: 'API', label: '接口', tag: 'warning' },
  { value: 'SERVICE', label: '数据服务', tag: 'primary' },
  { value: 'AI_SCRIPT', label: '自动化脚本（AI）', tag: 'info' }
]

export function sourceTypeLabel(type?: string): string {
  if (!type) return '-'
  return SOURCE_TYPES.find((t) => t.value === type)?.label || type
}

export function sourceTypeTag(type?: string): SourceTypeTag {
  return SOURCE_TYPES.find((t) => t.value === type)?.tag || 'info'
}
