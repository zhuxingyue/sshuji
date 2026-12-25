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

      <div v-if="approvalOpinion" class="card-actions">
        <el-button size="small" type="primary" plain @click="copyOpinion">复制审核意见</el-button>
        <el-button size="small" type="primary" @click="fillOpinion">回填审批意见</el-button>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { ElMessage } from 'element-plus'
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
  Reading,
  SetUp,
  Stamp,
  Tickets,
  VideoPlay
} from '@element-plus/icons-vue'
import type { ChatCard } from '@/stores/ai'
import { useAiStore } from '@/stores/ai'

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
  approvals: Stamp,
  version_diff: Document,
  quality_root: DataLine,
  quality_rule_advice: CircleCheck,
  compliance: Stamp,
  approval_detail: Stamp,
  feasibility: CircleCheck,
  lineage: Connection,
  knowledge: Reading,
  quality_rule_updated: SetUp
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
    case 'version_diff': {
      const attributeChanges = Array.isArray(d.attributeChanges) ? d.attributeChanges : []
      const riskPoints: string[] = Array.isArray(d.riskPoints) ? d.riskPoints.map((r: any) => String(r)) : []
      const suggestions: string[] = Array.isArray(d.suggestions) ? d.suggestions.map((s: any) => String(s)) : []
      const fd = d.fieldDiff || {}
      const sections: RowSection[] = []
      if (attributeChanges.length) {
        sections.push({
          title: '属性变更',
          rows: attributeChanges.map((it: any) => ({
            title: `${text(it.label || it.field)}：${text(it.from)} → ${text(it.to)}`,
            sub: it.field ? `字段 ${it.field}` : ''
          }))
        })
      }
      if (riskPoints.length) {
        sections.push({
          title: '风险提示',
          rows: riskPoints.map((p) => ({
            title: truncate(p, 70),
            tags: [{ text: '风险', type: 'warning' as TagType }]
          }))
        })
      }
      return {
        kvs: [
          { label: '需求编号', value: text(d.demandId), mono: true },
          { label: '需求名称', value: text(d.demandName) },
          { label: '版本范围', value: `v${text(d.from?.version)} → v${text(d.to?.version)}`, mono: true },
          { label: '字段数', value: `${fd.fromCount ?? 0} → ${fd.toCount ?? 0}` },
          {
            label: '字段变化',
            value: `新增 ${fd.added ?? 0} / 删除 ${fd.removed ?? 0} / 修改 ${fd.changed ?? 0}`
          },
          { label: '属性变更', value: `${attributeChanges.length} 项` },
          { label: '风险提示', value: `${riskPoints.length} 个` }
        ],
        sections: sections.length ? sections : undefined,
        extras: suggestions.map((s) => `建议：${s}`)
      }
    }
    case 'quality_root': {
      const batches = Array.isArray(d.batches) ? d.batches : []
      const causes: string[] = Array.isArray(d.causes) ? d.causes.map((c: any) => String(c)) : []
      const suggestions: string[] = Array.isArray(d.suggestions) ? d.suggestions.map((s: any) => String(s)) : []
      const fieldClues = Array.isArray(d.fieldClues) ? d.fieldClues : []
      return {
        kvs: [
          { label: '需求编号', value: text(d.demandId), mono: true },
          { label: '失败批次数', value: text(d.failedBatchCount ?? 0) },
          { label: '异常行合计', value: text(d.totalFailCount ?? 0) },
          { label: '根因线索', value: `${causes.length} 条` }
        ],
        rows: batches.length
          ? batches.map((it: any) => ({
              title: `批次 ${text(it.batchNo)}${it.demandId ? ' · ' + it.demandId : ''}`,
              sub: [
                it.jobId ? `任务 ${it.jobId}` : '',
                it.threshold != null ? `阈值 ${it.threshold}` : '',
                it.isolateStatus ? `隔离状态 ${it.isolateStatus}` : ''
              ]
                .filter(Boolean)
                .join(' · '),
              tags: [
                ...(it.score != null ? [{ text: `${it.score} 分`, type: 'info' as TagType }] : []),
                {
                  text: `${it.failCount ?? 0}/${it.totalCount ?? 0} 异常`,
                  type: (it.failCount ? 'danger' : 'info') as TagType
                }
              ]
            }))
          : undefined,
        extras: [
          ...causes.map((c) => `根因线索：${c}`),
          ...fieldClues.map(
            (c: any) =>
              `字段线索 ${text(c.field)}：${Array.isArray(c.hints) && c.hints.length ? c.hints.join('；') : '请核对字段校验/转换规则'}`
          ),
          ...suggestions.map((s) => `建议：${s}`)
        ]
      }
    }
    case 'quality_rule_advice': {
      const st = d.statistics && typeof d.statistics === 'object' ? d.statistics : {}
      const insights = Array.isArray(d.ruleInsights) ? d.ruleInsights : []
      const suggestions: string[] = Array.isArray(d.suggestions) ? d.suggestions.map((s: any) => String(s)) : []
      const recommended = d.recommendedThreshold
      return {
        kvs: [
          { label: '需求编号', value: text(d.demandId), mono: true },
          { label: '统计批次', value: `近 ${text(d.window)} 批 / ${st.batches ?? 0} 条` },
          { label: '平均质量分', value: text(st.avgScore) },
          { label: '分数区间', value: `${st.minScore ?? '-'} ~ ${st.maxScore ?? '-'}` },
          { label: '通过 / 未通过', value: `${st.passedBatches ?? 0} / ${st.failedBatches ?? 0}` },
          { label: '失败率', value: text(st.failedRate) },
          { label: '当前阈值', value: text(st.threshold) },
          {
            label: '推荐阈值',
            value: recommended === null || recommended === undefined ? '维持现状' : String(recommended)
          },
          { label: '启用 / 停用规则', value: `${st.enabledRules ?? 0} / ${st.disabledRules ?? 0}` }
        ],
        rows: insights.length
          ? insights.map((it: any) => ({
              title: `规则 ${text(it.ruleId)}${it.fieldName ? ' · ' + it.fieldName : ''}`,
              sub: Array.isArray(it.notes) ? it.notes.join('；') : '',
              tags: [
                { text: text(it.ruleType || '规则'), type: 'info' as TagType },
                { text: text(it.status), type: tagTypeFor(it.status) }
              ]
            }))
          : undefined,
        extras: suggestions.map((s) => `建议：${s}`)
      }
    }
    case 'compliance': {
      const s = d.summary && typeof d.summary === 'object' ? d.summary : {}
      const riskItems = Array.isArray(d.riskItems) ? d.riskItems : []
      const suggestions: string[] = Array.isArray(d.suggestions) ? d.suggestions.map((x: any) => String(x)) : []
      return {
        kvs: [
          { label: '巡检范围', value: `最近 ${text(d.days)} 天` },
          { label: '涉出境待评估', value: text(s.crossBorderPending ?? 0) },
          { label: '对外共享生效', value: text(s.externalShareActive ?? 0) },
          { label: '授权依据缺失', value: text(s.emptyAuthBasis ?? 0) },
          { label: '停用质量规则', value: text(s.disabledQualityRules ?? 0) },
          { label: '未关闭高等级告警', value: text(s.openHighLevelAlerts ?? 0) },
          { label: '高危 AI 操作', value: text(s.highRiskAgentToolCalls ?? 0) }
        ],
        rows: riskItems.length
          ? riskItems.map((it: any) => ({
              title: truncate(it.description, 60),
              sub: [
                it.objectId ? `对象 ${it.objectId}` : '',
                it.objectName && it.objectName !== it.objectId ? it.objectName : '',
                it.path ? `前往 ${it.path}` : ''
              ]
                .filter(Boolean)
                .join(' · '),
              tags: [
                {
                  text: text(it.level),
                  type: (it.level === '高' ? 'danger' : it.level === '中' ? 'warning' : 'info') as TagType
                }
              ]
            }))
          : undefined,
        extras: suggestions.map((x) => `建议：${x}`)
      }
    }
    case 'approval_detail': {
      const riskPoints: string[] = Array.isArray(d.riskPoints) ? d.riskPoints.map((x: any) => String(x)) : []
      const suggestions: string[] = Array.isArray(d.suggestions) ? d.suggestions.map((x: any) => String(x)) : []
      return {
        kvs: [
          { label: '待审类型', value: text(d.bizType) },
          { label: '业务标识', value: text(d.bizId), mono: true },
          { label: '待审对象', value: truncate(d.subject, 40) },
          { label: '风险点', value: `${riskPoints.length} 个` }
        ],
        extras: [
          ...riskPoints.map((r) => `风险点：${r}`),
          ...suggestions.map((s) => `审核要点：${s}`),
          ...(d.opinionDraft ? [`审核意见草稿：${String(d.opinionDraft)}`] : []),
          ...noteExtras()
        ]
      }
    }
    case 'feasibility': {
      const f = d.feasibility && typeof d.feasibility === 'object' ? d.feasibility : {}
      const blockers: string[] = Array.isArray(f.blockers) ? f.blockers.map((x: any) => String(x)) : []
      const cautions: string[] = Array.isArray(f.cautions) ? f.cautions.map((x: any) => String(x)) : []
      const strengths: string[] = Array.isArray(f.strengths) ? f.strengths.map((x: any) => String(x)) : []
      const suggestions: string[] = Array.isArray(f.suggestions) ? f.suggestions.map((x: any) => String(x)) : []
      const dups = Array.isArray(d.duplicateCandidates) ? d.duplicateCandidates : []
      const fi = d.fieldInsights && typeof d.fieldInsights === 'object' ? d.fieldInsights : {}
      const issues: string[] = Array.isArray(fi.issues) ? fi.issues.map((x: any) => String(x)) : []
      const missing: string[] = Array.isArray(d.missingElements) ? d.missingElements.map((x: any) => String(x)) : []
      const sections: RowSection[] = []
      if (dups.length) {
        sections.push({
          title: '相似需求候选',
          rows: dups.map((it: any) => ({
            title: `${text(it.demandId)} · ${truncate(it.demandName, 40)}`,
            sub: [
              it.ownerName ? `负责人 ${it.ownerName}` : '',
              Array.isArray(it.reasons) ? it.reasons.join('；') : ''
            ]
              .filter(Boolean)
              .join(' · '),
            tags: [
              { text: `相似度 ${text(it.similarity)}%`, type: 'warning' as TagType },
              { text: text(it.status), type: tagTypeFor(it.status) }
            ]
          }))
        })
      }
      return {
        kvs: [
          { label: '需求名称', value: truncate(d.demandName, 40) },
          { label: '可行性结论', value: text(f.level) },
          { label: '综合评分', value: f.score != null ? `${f.score} 分` : '-' },
          { label: '阻塞项', value: `${blockers.length} 个` },
          { label: '注意事项', value: `${cautions.length} 条` },
          { label: '字段总数', value: text(fi.total ?? 0) },
          { label: '缺业务含义字段', value: text(fi.missingBizMeaning ?? 0) },
          { label: '缺失要素', value: missing.length ? missing.join('、') : '无' },
          { label: '字段问题', value: `${issues.length} 项` }
        ],
        sections: sections.length ? sections : undefined,
        extras: [
          ...blockers.map((b) => `阻塞项：${b}`),
          ...cautions.map((c) => `注意：${c}`),
          ...strengths.map((s) => `亮点：${s}`),
          ...issues.map((i) => `字段问题：${i}`),
          ...suggestions.map((s) => `建议：${s}`)
        ]
      }
    }
    case 'quality_rule_updated': {
      const changed: string[] = Array.isArray(d.changedFields) ? d.changedFields.map((x: any) => String(x)) : []
      return {
        kvs: [
          { label: '规则编号', value: text(d.ruleId), mono: true },
          { label: '需求编号', value: text(d.demandId || '-'), mono: !!d.demandId },
          { label: '字段', value: text(d.fieldName || '-') },
          { label: '规则类型', value: text(d.ruleType || '-') },
          { label: '处置动作', value: text(d.action || '-') },
          { label: '权重', value: text(d.weight ?? '-') },
          { label: '状态', value: text(d.status || '-') },
          { label: '变更字段', value: changed.length ? changed.join('、') : '-' }
        ],
        extras: noteExtras()
      }
    }
    case 'lineage': {
      const s = d.summary && typeof d.summary === 'object' ? d.summary : {}
      const demands = Array.isArray(d.impactedDemands) ? d.impactedDemands : []
      const jobs = Array.isArray(d.impactedJobs) ? d.impactedJobs : []
      const nodes = Array.isArray(d.nodes) ? d.nodes : []
      const risks: string[] = Array.isArray(d.risks) ? d.risks.map((x: any) => String(x)) : []
      const suggestions: string[] = Array.isArray(d.suggestions) ? d.suggestions.map((x: any) => String(x)) : []
      const sections: RowSection[] = [
        {
          title: '受影响需求',
          rows: demands.map((it: any) => ({
            title: `${text(it.demandId)} · ${truncate(it.demandName, 40)}`,
            tags: [{ text: text(it.status), type: tagTypeFor(it.status) }]
          }))
        },
        {
          title: '受影响任务',
          rows: jobs.map((it: any) => ({
            title: `${text(it.jobId)} · ${truncate(it.jobName, 40)}`,
            sub: it.demandId ? `需求 ${it.demandId}` : '',
            tags: [{ text: text(it.jobStatus), type: tagTypeFor(it.jobStatus) }]
          }))
        }
      ]
      return {
        kvs: [
          { label: '资产', value: text(d.assetId || '-'), mono: !!d.assetId },
          { label: '需求编号', value: text(d.demandId || '-'), mono: !!d.demandId },
          { label: '字段', value: text(d.field || '-') },
          { label: '分析方向', value: text(d.direction || 'both') },
          { label: '关联节点', value: `${s.nodeCount ?? nodes.length} 个` },
          { label: '血缘边', value: `${s.edgeCount ?? 0} 条` },
          { label: '影响需求', value: `${s.demandCount ?? demands.length} 个（活跃 ${s.activeDemandCount ?? 0}）` },
          { label: '影响任务', value: `${s.jobCount ?? jobs.length} 个（启用 ${s.activeJobCount ?? 0}）` },
          { label: '风险提示', value: `${risks.length} 条` }
        ],
        sections,
        extras: [...risks.map((r) => `风险：${r}`), ...suggestions.map((x) => `建议：${x}`), ...noteExtras()]
      }
    }
    case 'knowledge': {
      const items = Array.isArray(d.items) ? d.items : []
      return {
        rows: items.map((it: any) => ({
          title: truncate(it.title, 50),
          sub: truncate(it.content, 120),
          tags: [
            { text: text(it.category), type: 'info' as TagType },
            ...(Array.isArray(it.matched) && it.matched.length
              ? [{ text: `命中：${it.matched.slice(0, 3).join('、')}`, type: 'primary' as TagType }]
              : [])
          ]
        })),
        extras: [
          `检索词：${text(d.query)}${d.category ? ` · 分类 ${d.category}` : ''}${d.sourceType ? ` · 类型 ${d.sourceType}` : ''}${d.cached ? ' · 缓存命中' : ''}`
        ]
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

/** 审批详情卡片的审核意见草稿：可复制或一键回填审批中心弹窗 */
const approvalOpinion = computed(() => {
  if (props.card.type !== 'approval_detail') return ''
  const data = props.card.data && typeof props.card.data === 'object' ? props.card.data : {}
  return String(data.opinionDraft || '').trim()
})

async function copyOpinion() {
  const text = approvalOpinion.value
  if (!text) return
  try {
    if (navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(text)
    } else {
      const ta = document.createElement('textarea')
      ta.value = text
      ta.style.position = 'fixed'
      ta.style.opacity = '0'
      document.body.appendChild(ta)
      ta.select()
      document.execCommand('copy')
      document.body.removeChild(ta)
    }
    ElMessage.success('已复制审核意见')
  } catch {
    ElMessage.warning('复制失败，请手动选择文本复制')
  }
}

function fillOpinion() {
  const text = approvalOpinion.value
  if (!text) return
  useAiStore().pushApprovalOpinion(text)
  ElMessage.success('已回填审批意见到审批弹窗')
}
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
.card-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 10px;
  padding-top: 8px;
  border-top: 1px dashed rgba(15, 23, 42, 0.08);
}
</style>
