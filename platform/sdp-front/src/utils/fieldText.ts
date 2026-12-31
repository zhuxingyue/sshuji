/** 目标字段（业务口径）展示工具：列表超 32 个字符省略，详情页全量展示 */
export const FIELD_LIST_LIMIT = 32

/** 列表展示：超过 limit 个字符时截断并追加省略号（悬停或详情页可看全量） */
export function ellipsisField(text: unknown, limit = FIELD_LIST_LIMIT): string {
  const s = String(text ?? '')
  return s.length > limit ? `${s.slice(0, limit)}…` : s
}

/** 是否被截断（用于决定是否需要悬停提示全量） */
export function isFieldTruncated(text: unknown, limit = FIELD_LIST_LIMIT): boolean {
  return String(text ?? '').length > limit
}
