/** 行级 LCS diff（供脚本工作台 AI 改稿 diff 弹窗使用；纯函数无依赖）。 */

export type DiffType = 'equal' | 'add' | 'del'

export interface DiffLine {
  type: DiffType
  text: string
  oldNo: number | null
  newNo: number | null
}

export interface DiffOptions {
  /** LCS 矩阵最大单元数（m*n），超过后退化为前缀/后缀匹配的粗粒度 diff，避免大脚本阻塞主线程 */
  maxCells?: number
}

/**
 * 对比 before / after 两份文本，按行做 LCS 差异。
 * - 统一按 \n 拆分（保留空行），忽略 \r；
 * - 输出顺序与原文一致：删除行（del）出现在新增行（add）之前；
 * - diff 只读，不修改入参。
 */
export function diffLines(before: string, after: string, options: DiffOptions = {}): DiffLine[] {
  const a = splitLines(before)
  const b = splitLines(after)
  const maxCells = options.maxCells ?? 4_000_000
  if (a.length * b.length > maxCells) {
    return coarseDiff(a, b)
  }
  return lcsDiff(a, b)
}

export interface DiffSummary {
  added: number
  deleted: number
  unchanged: number
  changed: boolean
}

export function summarizeDiff(lines: DiffLine[]): DiffSummary {
  let added = 0
  let deleted = 0
  let unchanged = 0
  for (const line of lines) {
    if (line.type === 'add') added += 1
    else if (line.type === 'del') deleted += 1
    else unchanged += 1
  }
  return { added, deleted, unchanged, changed: added > 0 || deleted > 0 }
}

function splitLines(text: string): string[] {
  const normalized = (text || '').replace(/\r\n?/g, '\n')
  // 去掉末尾换行造成的空尾行，避免“只是末尾换行不同”时出现多余空行噪音
  const trimmed = normalized.endsWith('\n') ? normalized.slice(0, -1) : normalized
  if (trimmed === '' && normalized === '') return []
  return trimmed.split('\n')
}

function lcsDiff(a: string[], b: string[]): DiffLine[] {
  const m = a.length
  const n = b.length
  // 行级 LCS 长度矩阵（扁平 Int32Array，索引 i*(n+1)+j）
  const width = n + 1
  const dp = new Int32Array((m + 1) * width)
  for (let i = m - 1; i >= 0; i--) {
    const rowBase = i * width
    const nextBase = (i + 1) * width
    for (let j = n - 1; j >= 0; j--) {
      if (a[i] === b[j]) {
        dp[rowBase + j] = dp[nextBase + j + 1] + 1
      } else {
        const down = dp[nextBase + j]
        const right = dp[rowBase + j + 1]
        dp[rowBase + j] = down >= right ? down : right
      }
    }
  }
  const out: DiffLine[] = []
  let i = 0
  let j = 0
  while (i < m && j < n) {
    if (a[i] === b[j]) {
      out.push({ type: 'equal', text: a[i], oldNo: i + 1, newNo: j + 1 })
      i += 1
      j += 1
    } else if (dp[(i + 1) * width + j] >= dp[i * width + j + 1]) {
      out.push({ type: 'del', text: a[i], oldNo: i + 1, newNo: null })
      i += 1
    } else {
      out.push({ type: 'add', text: b[j], oldNo: null, newNo: j + 1 })
      j += 1
    }
  }
  while (i < m) {
    out.push({ type: 'del', text: a[i], oldNo: i + 1, newNo: null })
    i += 1
  }
  while (j < n) {
    out.push({ type: 'add', text: b[j], oldNo: null, newNo: j + 1 })
    j += 1
  }
  return out
}

/** 大文本兜底：保留公共前缀/后缀，中间段整体标记为删除 + 新增。 */
function coarseDiff(a: string[], b: string[]): DiffLine[] {
  let start = 0
  while (start < a.length && start < b.length && a[start] === b[start]) start += 1
  let endA = a.length - 1
  let endB = b.length - 1
  while (endA >= start && endB >= start && a[endA] === b[endB]) {
    endA -= 1
    endB -= 1
  }
  const out: DiffLine[] = []
  for (let i = 0; i < start; i++) {
    out.push({ type: 'equal', text: a[i], oldNo: i + 1, newNo: i + 1 })
  }
  for (let i = start; i <= endA; i++) {
    out.push({ type: 'del', text: a[i], oldNo: i + 1, newNo: null })
  }
  for (let j = start; j <= endB; j++) {
    out.push({ type: 'add', text: b[j], oldNo: null, newNo: j + 1 })
  }
  let oldNo = endA + 2
  let newNo = endB + 2
  for (let i = endA + 1; i < a.length; i++) {
    out.push({ type: 'equal', text: a[i], oldNo, newNo })
    oldNo += 1
    newNo += 1
  }
  return out
}
