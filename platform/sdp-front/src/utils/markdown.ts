/**
 * 轻量安全 Markdown 渲染（无第三方依赖）：先转义 HTML 再做有限语法替换，
 * 支持标题、列表、表格、代码块、行内代码、加粗与 http(s) 链接。
 */
function escapeHtml(input: string): string {
  return input
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;')
}

export function renderMarkdown(raw: string): string {
  if (!raw) return ''
  const blocks: string[] = []
  const inlines: string[] = []

  // 1) 提取围栏代码块（在转义前，保留原始代码文本）
  let text = raw.replace(/```[a-zA-Z0-9_-]*\n?([\s\S]*?)```/g, (_all, code: string) => {
    const cleaned = code.replace(/\n$/, '')
    blocks.push(`<pre class="md-code"><code>${escapeHtml(cleaned)}</code></pre>`)
    return `\u0000BLOCK${blocks.length - 1}\u0000`
  })

  // 2) 转义其余 HTML
  text = escapeHtml(text)

  // 3) 行内代码优先占位，避免其中内容被后续规则改写
  text = text.replace(/`([^`\n]+)`/g, (_all, code: string) => {
    inlines.push(`<code class="md-inline-code">${code}</code>`)
    return `\u0001I${inlines.length - 1}\u0001`
  })

  // 4) 加粗与安全链接
  text = text.replace(/\*\*([^*\n]+)\*\*/g, '<strong>$1</strong>')
  text = text.replace(
    /\[([^\]\n]+)\]\((https?:\/\/[^\s)]+)\)/g,
    '<a href="$2" target="_blank" rel="noopener noreferrer">$1</a>'
  )

  const lines = text.split(/\r?\n/)
  const html: string[] = []
  let listType: 'ul' | 'ol' | null = null
  const closeList = () => {
    if (listType) {
      html.push(`</${listType}>`)
      listType = null
    }
  }
  const splitRow = (row: string): string[] =>
    row
      .trim()
      .replace(/^\|/, '')
      .replace(/\|$/, '')
      .split('|')
      .map((cell) => cell.trim())

  let i = 0
  while (i < lines.length) {
    const trimmed = lines[i].trim()
    if (!trimmed) {
      closeList()
      i++
      continue
    }
    if (/^\u0000BLOCK\d+\u0000$/.test(trimmed)) {
      closeList()
      html.push(trimmed)
      i++
      continue
    }
    // Markdown 表格：表头行 + 分隔行（|---|） + 若干数据行
    if (trimmed.startsWith('|') && trimmed.endsWith('|') && i + 1 < lines.length) {
      const next = lines[i + 1].trim()
      if (/^\|[\s:|-]+\|?$/.test(next) && next.includes('-')) {
        closeList()
        const headers = splitRow(trimmed)
        let j = i + 2
        const rows: string[][] = []
        while (j < lines.length && lines[j].trim().startsWith('|')) {
          rows.push(splitRow(lines[j]))
          j++
        }
        const headHtml = headers.map((h) => `<th>${h}</th>`).join('')
        const bodyHtml = rows.length
          ? rows
              .map(
                (r) =>
                  `<tr>${headers.map((_h, idx) => `<td>${r[idx] ?? ''}</td>`).join('')}</tr>`
              )
              .join('')
          : `<tr><td colspan="${headers.length}" class="md-empty">暂无数据</td></tr>`
        html.push(
          `<div class="md-table-wrap"><table class="md-table"><thead><tr>${headHtml}</tr></thead><tbody>${bodyHtml}</tbody></table></div>`
        )
        i = j
        continue
      }
    }
    const heading = trimmed.match(/^(#{1,4})\s+(.+)$/)
    if (heading) {
      closeList()
      const level = Math.min(heading[1].length + 2, 6)
      html.push(`<h${level}>${heading[2]}</h${level}>`)
      i++
      continue
    }
    if (/^(-{3,}|\*{3,}|_{3,})$/.test(trimmed)) {
      closeList()
      html.push('<hr/>')
      i++
      continue
    }
    const ul = trimmed.match(/^[-*•]\s+(.+)$/)
    if (ul) {
      if (listType !== 'ul') {
        closeList()
        html.push('<ul>')
        listType = 'ul'
      }
      html.push(`<li>${ul[1]}</li>`)
      i++
      continue
    }
    const ol = trimmed.match(/^\d+[.)、]\s+(.+)$/)
    if (ol) {
      if (listType !== 'ol') {
        closeList()
        html.push('<ol>')
        listType = 'ol'
      }
      html.push(`<li>${ol[1]}</li>`)
      i++
      continue
    }
    if (/^>\s?/.test(trimmed)) {
      closeList()
      html.push(`<blockquote>${trimmed.replace(/^>\s?/, '')}</blockquote>`)
      i++
      continue
    }
    closeList()
    html.push(`<p>${trimmed}</p>`)
    i++
  }
  closeList()

  let out = html.join('')
  out = out.replace(/\u0001I(\d+)\u0001/g, (_all, idx: string) => inlines[Number(idx)] || '')
  out = out.replace(/\u0000BLOCK(\d+)\u0000/g, (_all, idx: string) => blocks[Number(idx)] || '')
  return out
}
