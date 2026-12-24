<template>
  <div class="ai-card">
    <div class="card-head">
      <span class="card-icon"><el-icon><component :is="iconMap[card.type] || DataBoard" /></el-icon></span>
      <span class="card-title">{{ card.title || '数据卡片' }}</span>
      <el-tag v-if="view.total" size="small" type="info" round>共 {{ view.total }} 条</el-tag>
    </div>

    <div class="card-body">
      <!-- 键值对：需求/数据源/映射/任务/执行/质量/审批 -->
      <div v-if="view.kvs?.length" class="kv-grid">
        <div v-for="kv in view.kvs" :key="kv.label" class="kv-item">
          <span class="kv-label">{{ kv.label }}</span>
          <span class="kv-value" :class="{ mono: kv.mono }">{{ kv.value }}</span>
        </div>
      </div>

      <!-- 单层列表：需求/数据源/任务/告警 -->
      <template v-if="view.rows">
        <div v-if="view.rows.length" class="mini-list">
          <div v-for="(row, idx) in view.rows" :key="idx" class="mini-row">
            <div class="mini-main">
              <div class="mini-title">{{ row.title }}</div>
              <div v-if="row.sub" class="mini-sub">{{ row.sub }}</div>
            </div>
            <div v-if="row.tags?.length" class="mini-tags">
              <el-tag v-for="(tag, ti) in row.tags" :key="ti" size="small" :type="tag.type || 'info'" round>
                {{ tag.text }}
              </el-tag>
            </div>
          </div>
        </div>
        <div v-else class="card-empty">暂无数据</div>
      </template>

      <!-- 分组列表：结果摘要（结果表 / 最近执行 / 最近质量） -->
      <template v-if="view.sections?.length">
        <div v-for="sec in view.sections" :key="sec.title" class="mini-section">
          <div class="section-label">{{ sec.title }}</div>
          <div v-if="sec.rows.length" class="mini-list">
            <div v-for="(row, idx) in sec.rows" :key="idx" class="mini-row">
              <div class="mini-main">
                <div class="mini-title">{{ row.title }}</div>
                <div v-if="row.sub" class="mini-sub">{{ row.sub }}</div>
              </div>
              <div v-if="row.tags?.length" class="mini-tags">
                <el-tag v-for="(tag, ti) in row.tags" :key="ti" size="small" :type="tag.type || 'info'" round>
                  {{ tag.text }}
                </el-tag>
              </div>
            </div>
          </div>
          <div v-else class="card-empty">暂无数据</div>
        </div>
      </template>

      <div v-if="view.extras?.length" class="card-extras">
        <div v-for="(line, idx) in view.extras" :key="idx" class="extra-line">{{ line }}</div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import {
  AlarmClock,
  Bell,
  CircleCheck,
  Coin,
  Connection,
  DataBoard,
  DataLine,
  Document,
  Link as LinkIcon,
  List,
  SetUp,
  Stamp,
  Tickets,
  VideoPlay
} from '@element-plus/icons-vue'
import type { ChatCard } from '@/stores/ai'

type TagType = 'success' | 'info' | 'warning' | 'danger' | 'primary'

interface KvItem {
  label: string
  value: string
  mono?: boolean
}

interface RowItem {
  title: string
  sub?: string
  tags?: { text: string; type?: TagType }[]
}

interface RowSection {
  title: string
  rows: RowItem[]
}

interface CardView {
  kvs?: KvItem[]
  rows?: RowItem[]
  total?: number
  extras?: string[]
  sections?: RowSection[]
}

const props = defineProps<{ card: ChatCard }>()

const iconMap: Record<string, any> = {
  demand: Document,
  demand_created: Document,
  demand_link: LinkIcon,
  demand_list: List,
  source: Coin,
  source_list: Connection,
  mapping: SetUp,
  job: AlarmClock,
  job_list: Tickets,
  execution: VideoPlay,
  result: DataLine,
  quality: CircleCheck,
  alerts: Bell,
  approvals: Stamp
}

function text(value: any): string {
  if (value === null || value === undefined || value === '') return '-'
  return String(value)
}

function truncate(value: any, max = 60): string {
  const t = text(value)
  return t.length > max ? `${t.slice(0, max)}…` : t
}

function tagTypeFor(status?: any): TagType {
  const s = String(status || '')
  if (!s) return 'info'
  if (['成功', '已完成', '启用', '已关闭', '通过', '正常', '已处理'].some((k) => s.includes(k))) {
    return 'success'
  }
  if (['失败', '异常', '已驳回', '超时'].some((k) => s.includes(k))) return 'danger'
  if (['运行中', '采集中', '处理中'].some((k) => s.includes(k))) return 'primary'
  if (['待审核', '开发中', '待处理', '警告'].some((k) => s.includes(k))) return 'warning'
  return 'info'
}

const view = computed<CardView>(() => {
  const card = props.card
  const d = card.data && typeof card.data === 'object' ? card.data : {}
  const noteExtras = (): string[] => (d.note ? [String(d.note)] : [])
  switch (card.type) {
    case 'demand': {
      const jobs = Array.isArray(d.jobs) ? d.jobs : []
      const tables = Array.isArray(d.resultTables) ? d.resultTables : []
      const extras: string[] = []
      if (d.mappingsComplete === false && Array.isArray(d.missingMappingFields) && d.missingMappingFields.length) {
        extras.push(`待补全字段：${d.missingMappingFields.join('、')}`)
      }
      if (d.latestExecution) {
        const le = d.latestExecution
        extras.push(`最近执行：批次 ${text(le.batchNo)} · ${text(le.execStatus)} · 行数 ${text(le.rowCount)}`)
      }
      if (d.latestQuality) {
        const lq = d.latestQuality
        extras.push(`最近质量：批次 ${text(lq.batchNo)} · 分数 ${text(lq.score)}`)
      }
      return {
        kvs: [
          { label: '需求编号', value: text(d.demandId), mono: true },
          { label: '需求名称', value: text(d.demandName) },
          { label: '当前状态', value: text(d.status) },
          {
            label: '数据源',
            value: d.sourceId ? `${d.sourceId}${d.sourceType ? ' · ' + d.sourceType : ''}` : '未关联',
            mono: !!d.sourceId
          },
          { label: '技术映射', value: d.mappingsComplete === false ? '待补全' : '已补全' },
          { label: '任务 / 结果表', value: `${jobs.length} 个任务 / ${tables.length} 张表` }
        ],
        extras
      }
    }
    case 'demand_created': {
      const usage = Array.isArray(d.usageLimit)
        ? (d.usageLimit.length ? d.usageLimit.join('、') : '不限制')
        : (d.usageLimit || '不限制')
      return {
        kvs: [
          { label: '需求编号', value: text(d.demandId), mono: true },
          { label: '需求名称', value: text(d.demandName) },
          { label: '当前状态', value: text(d.status) },
          { label: '优先级', value: `P${text(d.priority)}` },
          { label: '授权依据', value: text(d.authBasis) },
          { label: '允许用途', value: usage },
          { label: '共享范围上限', value: text(d.shareScope) },
          { label: '涉及数据出境', value: d.crossBorder ? '是（需合规评估）' : '否' },
          {
            label: '结果表 / 字段',
            value: `${d.resultTableCount ?? 1} 张表 / ${d.fieldCount ?? 0} 个字段`
          }
        ],
        extras: noteExtras()
      }
    }
    case 'demand_link':
      return {
        kvs: [
          { label: '需求编号', value: text(d.demandId), mono: true },
          { label: '数据源', value: text(d.sourceId), mono: true },
          { label: '数据源类型', value: text(d.sourceType) },
          { label: '需求状态', value: text(d.status) }
        ],
        extras: noteExtras()
      }
    case 'source':
      return {
        kvs: [
          { label: '数据源编号', value: text(d.sourceId), mono: true },
          { label: '名称', value: text(d.sourceName) },
          { label: '接入类型', value: text(d.sourceType) },
          { label: '状态', value: text(d.status) },
          { label: '健康状态', value: text(d.healthStatus) }
        ],
        extras: noteExtras()
      }
    case 'mapping':
      return {
        kvs: [
          { label: '需求编号', value: text(d.demandId), mono: true },
          { label: '已保存字段数', value: text(d.updatedFields) },
          { label: '本次补丁字段数', value: text(d.patchedFields) }
        ],
        extras: noteExtras()
      }
    case 'job':
      return {
        kvs: [
          { label: '任务编号', value: text(d.jobId), mono: true },
          { label: '任务名称', value: text(d.jobName) },
          { label: '需求编号', value: text(d.demandId), mono: true },
          { label: 'Cron', value: text(d.cronExpr), mono: true },
          { label: '任务状态', value: text(d.jobStatus) }
        ],
        extras: noteExtras()
      }
    case 'execution':
      return {
        kvs: [
          { label: '任务编号', value: text(d.jobId), mono: true },
          { label: '批次号', value: text(d.batchNo), mono: true },
          { label: 'traceId', value: text(d.traceId || d.trace_id), mono: true }
        ],
        extras: noteExtras()
      }
    case 'quality':
      return {
        kvs: [
          { label: '批次数', value: text(d.batches) },
          { label: '总行数', value: text(d.totalCount) },
          { label: '通过行数', value: text(d.passCount) },
          { label: '失败行数', value: text(d.failCount) },
          { label: '通过率', value: text(d.passRate) },
          { label: '平均质量分', value: text(d.avgScore) },
          { label: '失败批次数', value: text(d.failedBatches) }
        ]
      }
    case 'approvals': {
      const c = d.counts || {}
      return {
        kvs: [
          { label: '待审需求', value: text(c.DEMAND ?? 0) },
          { label: '待审脚本', value: text(c.SCRIPT ?? 0) },
          { label: '待审映射', value: text(c.MAPPING ?? 0) }
        ]
      }
    }
    case 'demand_list': {
      const list = Array.isArray(d.list) ? d.list : []
      return {
        total: Number(d.total || 0),
        rows: list.map((it: any) => ({
          title: `${text(it.demandId)} · ${truncate(it.demandName, 40)}`,
          sub: [it.ownerName ? `负责人 ${it.ownerName}` : '', it.sourceType ? `数据源 ${it.sourceType}` : '']
            .filter(Boolean)
            .join(' · '),
          tags: [{ text: text(it.status), type: tagTypeFor(it.status) }]
        }))
      }
    }
    case 'source_list': {
      const list = Array.isArray(d.list) ? d.list : []
      return {
        total: Number(d.total || 0),
        rows: list.map((it: any) => ({
          title: `${text(it.sourceId)} · ${truncate(it.sourceName, 40)}`,
          sub: [it.sourceType, it.ownerName ? `负责人 ${it.ownerName}` : ''].filter(Boolean).join(' · '),
          tags: [
            ...(it.status ? [{ text: text(it.status), type: tagTypeFor(it.status) }] : []),
            ...(it.healthStatus ? [{ text: text(it.healthStatus), type: tagTypeFor(it.healthStatus) }] : [])
          ]
        }))
      }
    }
    case 'job_list': {
      const list = Array.isArray(d.list) ? d.list : []
      return {
        rows: list.map((it: any) => ({
          title: `${text(it.jobId)} · ${truncate(it.jobName, 40)}`,
          sub: [it.cronExpr ? `Cron ${it.cronExpr}` : '', it.demandId ? `需求 ${it.demandId}` : '']
            .filter(Boolean)
            .join(' · '),
          tags: [
            ...(it.jobStatus ? [{ text: text(it.jobStatus), type: tagTypeFor(it.jobStatus) }] : []),
            ...(it.lastExecStatus
              ? [{ text: `最近 ${it.lastExecStatus}`, type: tagTypeFor(it.lastExecStatus) }]
              : [])
          ]
        }))
      }
    }
    case 'result': {
      const tables = Array.isArray(d.resultTables) ? d.resultTables : []
      const execs = Array.isArray(d.recentExecutions) ? d.recentExecutions : []
      const quality = Array.isArray(d.recentQuality) ? d.recentQuality : []
      const sections: RowSection[] = [
        {
          title: '结果表',
          rows: tables.map((it: any) => ({
            title: it.displayName || it.tableName || it.tableKey || '-',
            sub: [it.tableName, it.tableKey ? `key ${it.tableKey}` : ''].filter(Boolean).join(' · '),
            tags: [
              ...(it.status ? [{ text: text(it.status), type: tagTypeFor(it.status) }] : []),
              { text: `${it.rowCount ?? 0} 行`, type: 'info' as TagType }
            ]
          }))
        },
        {
          title: '最近执行',
          rows: execs.map((it: any) => ({
            title: `批次 ${text(it.batchNo)}`,
            sub: [it.startTime ? `开始 ${it.startTime}` : '', it.duration != null ? `耗时 ${it.duration}ms` : '']
              .filter(Boolean)
              .join(' · '),
            tags: [
              { text: text(it.execStatus), type: tagTypeFor(it.execStatus) },
              { text: `${it.rowCount ?? 0} 行`, type: 'info' as TagType }
            ]
          }))
        },
        {
          title: '最近质量',
          rows: quality.map((it: any) => ({
            title: `批次 ${text(it.batchNo)}`,
            sub: it.checkTime ? `检查时间 ${it.checkTime}` : '',
            tags: [
              ...(it.score != null ? [{ text: `${it.score} 分`, type: 'info' as TagType }] : []),
              it.batchPassed === false || it.batchPassed === 0
                ? { text: '未通过', type: 'danger' as TagType }
                : { text: '通过', type: 'success' as TagType }
            ]
          }))
        }
      ]
      return { sections }
    }
    case 'alerts': {
      const list = Array.isArray(d.list) ? d.list : []
      const byStatus = Array.isArray(d.byStatus) ? d.byStatus : []
      const byLevel = Array.isArray(d.byLevel) ? d.byLevel : []
      const extras: string[] = []
      if (byStatus.length) {
        extras.push(
          '处理状态分布：' + byStatus.map((s: any) => `${text(s.handleStatus)} ${s.cnt ?? 0}`).join(' / ')
        )
      }
      if (byLevel.length) {
        extras.push('等级分布：' + byLevel.map((s: any) => `${text(s.level)} ${s.cnt ?? 0}`).join(' / '))
      }
      return {
        rows: list.map((it: any) => ({
          title: truncate(it.content, 60),
          sub: [
            it.alertTime ? `时间 ${it.alertTime}` : '',
            it.demandId ? `需求 ${it.demandId}` : '',
            it.jobId ? `任务 ${it.jobId}` : ''
          ]
            .filter(Boolean)
            .join(' · '),
          tags: [
            {
              text: text(it.level),
              type: (it.level === 'P1' ? 'danger' : it.level === 'P2' ? 'warning' : 'info') as TagType
            },
            { text: text(it.handleStatus), type: tagTypeFor(it.handleStatus) }
          ]
        })),
        extras
      }
    }
    default: {
      const kvs: KvItem[] = []
      for (const [key, val] of Object.entries(d)) {
        if (val === null || val === undefined) continue
        if (typeof val === 'string' || typeof val === 'number' || typeof val === 'boolean') {
          kvs.push({ label: key, value: String(val) })
        }
      }
      return { kvs }
    }
  }
})
</script>

<style scoped>
.ai-card {
  margin-top: 8px;
  background: linear-gradient(180deg, #ffffff 0%, #f8fbff 100%);
  border: 1px solid rgba(37, 99, 235, 0.14);
  border-radius: 12px;
  overflow: hidden;
  box-shadow: 0 8px 22px -18px rgba(15, 23, 42, 0.45);
}
.card-head {
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 9px 12px;
  background: linear-gradient(90deg, rgba(37, 99, 235, 0.08), rgba(6, 182, 212, 0.04) 60%, transparent);
  border-bottom: 1px solid rgba(15, 23, 42, 0.06);
}
.card-icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  border-radius: 7px;
  background: var(--sdp-gradient);
  color: #fff;
  font-size: 12px;
}
.card-title {
  flex: 1;
  font-size: 13px;
  font-weight: 600;
  color: var(--sdp-text);
}
.card-body {
  padding: 10px 12px;
}
.kv-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(150px, 1fr));
  gap: 8px 12px;
}
.kv-item {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.kv-label {
  font-size: 11px;
  color: var(--sdp-muted);
}
.kv-value {
  font-size: 13px;
  font-weight: 600;
  color: var(--sdp-text);
  word-break: break-all;
}
.kv-value.mono {
  font-family: 'SFMono-Regular', Consolas, 'Liberation Mono', monospace;
  font-size: 12px;
  font-weight: 500;
}
.mini-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.mini-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 6px 8px;
  border-radius: 8px;
  background: rgba(241, 245, 249, 0.65);
}
.mini-main {
  flex: 1;
  min-width: 0;
}
.mini-title {
  font-size: 12.5px;
  font-weight: 500;
  color: var(--sdp-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.mini-sub {
  margin-top: 2px;
  font-size: 11px;
  color: var(--sdp-muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.mini-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  justify-content: flex-end;
  flex-shrink: 0;
}
.mini-section + .mini-section {
  margin-top: 10px;
}
.section-label {
  margin-bottom: 6px;
  font-size: 11.5px;
  font-weight: 600;
  color: var(--sdp-muted);
  letter-spacing: 0.04em;
}
.card-empty {
  padding: 8px 0;
  text-align: center;
  font-size: 12px;
  color: var(--sdp-muted);
}
.card-extras {
  margin-top: 8px;
  padding-top: 8px;
  border-top: 1px dashed rgba(15, 23, 42, 0.08);
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.extra-line {
  font-size: 12px;
  color: var(--sdp-text-sub);
  line-height: 1.5;
}
</style>
