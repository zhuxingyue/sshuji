<template>
  <div class="page">
    <SdPageHeader title="运行看板" subtitle="执行成功率 · 质量概览 · 告警与通知 · 批次全链路追踪">
      <template #actions>
        <el-button :icon="Refresh" :loading="loading" @click="reloadAll">刷新</el-button>
      </template>
    </SdPageHeader>

    <SdStateView :loading="loading && !overview" :error="!!error" :error-text="error" @retry="reloadAll">
      <template v-if="overview">
        <div class="metric-grid">
          <div class="metric-card" data-tone="blue">
            <div class="label">执行总数 / 成功率</div>
            <div class="value">{{ exec.totalRuns ?? 0 }} · {{ exec.successRate ?? 100 }}%</div>
            <div class="extra">
              今日 {{ exec.todayRuns ?? 0 }}（成功 {{ exec.todaySuccess ?? 0 }}）· 失败 {{ exec.failedRuns ?? 0 }} · 运行中 {{ exec.runningRuns ?? 0 }}
            </div>
          </div>
          <div class="metric-card" data-tone="green">
            <div class="label">质量批次通过率</div>
            <div class="value">{{ quality.passRate ?? 100 }}%</div>
            <div class="extra">
              批次 {{ quality.totalBatches ?? 0 }} · 未通过 {{ quality.failedBatches ?? 0 }} · 隔离 {{ quality.isolatedBatches ?? 0 }}
            </div>
          </div>
          <div class="metric-card" data-tone="cyan">
            <div class="label">平均质量分</div>
            <div class="value">{{ quality.avgScore ?? 0 }}</div>
            <div class="extra">今日批次 {{ quality.todayBatches ?? 0 }} · 平均耗时 {{ formatMs(exec.avgDuration) }}</div>
          </div>
          <div class="metric-card" data-tone="amber">
            <div class="label">告警</div>
            <div class="value">{{ overview.alerts?.total ?? 0 }}</div>
            <div class="extra">
              待处理 {{ overview.alerts?.pending ?? 0 }} · 处理中 {{ overview.alerts?.processing ?? 0 }} · 已关闭 {{ overview.alerts?.closed ?? 0 }}
            </div>
          </div>
          <div class="metric-card" data-tone="violet">
            <div class="label">通知</div>
            <div class="value">{{ overview.notify?.total ?? 0 }}</div>
            <div class="extra">
              <el-tag v-for="s in overview.notify?.byStatus || []" :key="s.status" size="small" type="info" class="mini-tag">
                {{ s.status }} {{ s.total }}
              </el-tag>
              <span v-if="!overview.notify?.byStatus?.length">暂无通知记录</span>
            </div>
          </div>
          <div class="metric-card" data-tone="slate">
            <div class="label">任务 / 需求</div>
            <div class="value">{{ overview.jobs?.enabled ?? 0 }} / {{ overview.demands?.total ?? 0 }}</div>
            <div class="extra">启用任务 / 全部需求（任务共 {{ overview.jobs?.total ?? 0 }} 个）</div>
          </div>
        </div>

        <el-row :gutter="12" style="margin-top: 12px">
          <el-col :xs="24" :md="13">
            <el-card shadow="never">
              <template #header>
                <div class="card-head">
                  <span>最近告警</span>
                  <el-link type="primary" @click="$router.push('/monitor/alerts')">前往告警中心</el-link>
                </div>
              </template>
              <el-table :data="overview.recentAlerts || []" size="small" height="236" empty-text="暂无告警">
                <el-table-column label="级别" width="68">
                  <template #default="{ row }">
                    <el-tag size="small" :type="row.level === 'P1' ? 'danger' : 'warning'">{{ row.level }}</el-tag>
                  </template>
                </el-table-column>
                <el-table-column prop="content" label="告警内容" min-width="200" show-overflow-tooltip />
                <el-table-column prop="alertTime" label="时间" width="150" />
                <el-table-column label="状态" width="82">
                  <template #default="{ row }"><SdStatusTag :status="row.handleStatus" type="alert" /></template>
                </el-table-column>
              </el-table>
            </el-card>
          </el-col>
          <el-col :xs="24" :md="11">
            <el-card shadow="never">
              <template #header>
                <div class="card-head">
                  <span>最近执行链路</span>
                  <span class="muted">点击查看阶段耗时</span>
                </div>
              </template>
              <el-table :data="overview.recentTraces || []" size="small" height="236" empty-text="暂无执行记录">
                <el-table-column label="任务 / 需求" min-width="150" show-overflow-tooltip>
                  <template #default="{ row }">
                    <div>{{ row.jobName || row.jobId || '-' }}</div>
                    <div class="muted">{{ row.demandName || row.demandId || '-' }}</div>
                  </template>
                </el-table-column>
                <el-table-column label="状态" width="82">
                  <template #default="{ row }"><SdStatusTag :status="row.execStatus" type="exec" /></template>
                </el-table-column>
                <el-table-column label="耗时" width="90">
                  <template #default="{ row }">{{ formatMs(row.duration) }}</template>
                </el-table-column>
                <el-table-column label="操作" width="70">
                  <template #default="{ row }">
                    <el-button link type="primary" @click="openTrace(row)">追踪</el-button>
                  </template>
                </el-table-column>
              </el-table>
            </el-card>
          </el-col>
        </el-row>
      </template>

      <div class="page-card" style="margin-top: 12px">
        <div class="toolbar">
          <el-input v-model="traceQuery.jobId" placeholder="job_id" clearable style="width: 170px" @keyup.enter="searchTraces" />
          <el-input v-model="traceQuery.demandId" placeholder="demand_id" clearable style="width: 190px" @keyup.enter="searchTraces" />
          <el-input v-model="traceQuery.traceId" placeholder="trace_id" clearable style="width: 200px" @keyup.enter="searchTraces" />
          <el-select v-model="traceQuery.status" placeholder="全部状态" clearable style="width: 120px" @change="searchTraces">
            <el-option v-for="s in EXEC_STATUSES" :key="s" :label="s" :value="s" />
          </el-select>
          <el-button type="primary" :icon="Search" @click="searchTraces">查询</el-button>
          <div class="spacer" />
          <span class="muted">共 {{ traceTotal }} 条执行链路</span>
        </div>
        <el-table :data="traces" stripe size="small" empty-text="暂无执行链路">
          <el-table-column label="trace_id" width="200">
            <template #default="{ row }">
              <el-link type="primary" class="mono" @click="openTrace(row)">{{ row.traceId }}</el-link>
            </template>
          </el-table-column>
          <el-table-column label="任务" min-width="150" show-overflow-tooltip>
            <template #default="{ row }">{{ row.jobName || row.jobId || '-' }}</template>
          </el-table-column>
          <el-table-column label="需求" min-width="150" show-overflow-tooltip>
            <template #default="{ row }">{{ row.demandName || row.demandId || '-' }}</template>
          </el-table-column>
          <el-table-column prop="batchNo" label="批次号" min-width="170" show-overflow-tooltip>
            <template #default="{ row }"><span class="mono">{{ row.batchNo || '-' }}</span></template>
          </el-table-column>
          <el-table-column label="状态" width="82">
            <template #default="{ row }"><SdStatusTag :status="row.execStatus" type="exec" /></template>
          </el-table-column>
          <el-table-column label="耗时" width="90">
            <template #default="{ row }">{{ formatMs(row.duration) }}</template>
          </el-table-column>
          <el-table-column prop="rowCount" label="行数" width="76" />
          <el-table-column prop="startTime" label="开始时间" width="160" />
          <el-table-column prop="endTime" label="结束时间" width="160" />
          <el-table-column label="操作" width="80" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openTrace(row)">详情</el-button>
            </template>
          </el-table-column>
        </el-table>
        <div class="pager">
          <el-pagination
            v-model:current-page="traceQuery.page"
            v-model:page-size="traceQuery.pageSize"
            :total="traceTotal"
            layout="total, prev, pager, next"
            @change="loadTraces"
          />
        </div>
      </div>
    </SdStateView>

    <el-drawer v-model="traceDrawer" title="执行链路详情" size="760px">
      <div v-if="traceDetail" class="trace-detail">
        <el-alert
          v-if="traceDetail.failureReason || traceDetail.failureStage"
          type="error"
          :closable="false"
          show-icon
          class="mb"
          :title="`失败阶段：${failStageLabel(traceDetail.failureStage)}`"
          :description="traceDetail.failureReason || '执行失败'"
        />

        <el-descriptions :column="3" border size="small">
          <el-descriptions-item label="trace_id">
            <span class="mono">{{ traceDetail.trace?.traceId }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="任务">{{ traceDetail.trace?.jobName || traceDetail.trace?.jobId || '-' }}</el-descriptions-item>
          <el-descriptions-item label="需求">{{ traceDetail.trace?.demandName || traceDetail.trace?.demandId || '-' }}</el-descriptions-item>
          <el-descriptions-item label="批次号">
            <span class="mono">{{ traceDetail.trace?.batchNo || '-' }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="执行状态">
            <SdStatusTag :status="traceDetail.trace?.execStatus" type="exec" />
          </el-descriptions-item>
          <el-descriptions-item label="触发方式">{{ traceDetail.trace?.triggerType || '-' }}</el-descriptions-item>
          <el-descriptions-item label="开始时间">{{ traceDetail.trace?.startTime || '-' }}</el-descriptions-item>
          <el-descriptions-item label="结束时间">{{ traceDetail.trace?.endTime || '-' }}</el-descriptions-item>
          <el-descriptions-item label="总耗时">{{ formatMs(traceDetail.totalDuration) }}</el-descriptions-item>
          <el-descriptions-item label="采集行数">{{ traceDetail.trace?.rowCount ?? '-' }}</el-descriptions-item>
          <el-descriptions-item label="执行类型">{{ traceDetail.trace?.execType || '-' }}</el-descriptions-item>
          <el-descriptions-item label="错误信息" :span="3">{{ traceDetail.trace?.errorMsg || '-' }}</el-descriptions-item>
        </el-descriptions>

        <div class="section-title">阶段耗时</div>
        <div class="stage-list">
          <div v-for="s in traceDetail.stages || []" :key="s.key" class="stage-row">
            <div class="stage-name">{{ s.label }}</div>
            <div class="stage-bar-wrap">
              <div
                class="stage-bar"
                :class="s.status === '失败' ? 'bar-fail' : s.durationMs != null ? 'bar-ok' : 'bar-none'"
                :style="{ width: stageWidth(s.durationMs) }"
              />
            </div>
            <div class="stage-ms">{{ s.durationMs != null ? formatMs(s.durationMs) : '-' }}</div>
            <el-tag size="small" :type="s.status === '失败' ? 'danger' : s.durationMs != null ? 'success' : 'info'">{{ s.status }}</el-tag>
          </div>
        </div>

        <template v-if="traceDetail.quality">
          <div class="section-title">质量评分</div>
          <el-descriptions :column="3" border size="small">
            <el-descriptions-item label="质量分">
              <span :class="traceDetail.quality.batchPassed ? 'score-good' : 'score-bad'">{{ traceDetail.quality.score ?? '-' }}</span>
            </el-descriptions-item>
            <el-descriptions-item label="批次结果">
              <el-tag size="small" :type="traceDetail.quality.batchPassed ? 'success' : 'danger'">
                {{ traceDetail.quality.batchPassed ? '通过' : '未通过' }}
              </el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="通过 / 总数">
              {{ traceDetail.quality.passCount ?? '-' }} / {{ traceDetail.quality.totalCount ?? '-' }}
            </el-descriptions-item>
          </el-descriptions>
        </template>

        <div class="section-title">关联告警（{{ traceDetail.alerts?.length || 0 }}）</div>
        <el-table :data="traceDetail.alerts || []" size="small" empty-text="无关联告警" max-height="200">
          <el-table-column label="级别" width="66">
            <template #default="{ row }">
              <el-tag size="small" :type="row.level === 'P1' ? 'danger' : 'warning'">{{ row.level }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="content" label="内容" min-width="220" show-overflow-tooltip />
          <el-table-column prop="alertTime" label="时间" width="150" />
          <el-table-column label="状态" width="82">
            <template #default="{ row }"><SdStatusTag :status="row.handleStatus" type="alert" /></template>
          </el-table-column>
        </el-table>

        <div class="section-title">通知记录（{{ traceDetail.notifyLogs?.length || 0 }}）</div>
        <el-table :data="traceDetail.notifyLogs || []" size="small" empty-text="无通知记录" max-height="200">
          <el-table-column prop="channel" label="渠道" width="90" />
          <el-table-column prop="target" label="目标" min-width="160" show-overflow-tooltip>
            <template #default="{ row }"><span class="mono">{{ row.target || '-' }}</span></template>
          </el-table-column>
          <el-table-column prop="status" label="状态" width="100" />
          <el-table-column prop="attemptCount" label="尝试" width="60" />
          <el-table-column prop="errorMsg" label="错误" min-width="150" show-overflow-tooltip />
          <el-table-column prop="createTime" label="时间" width="150" />
        </el-table>
      </div>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Refresh, Search } from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import SdStateView from '@/components/SdStateView.vue'
import SdStatusTag from '@/components/SdStatusTag.vue'
import { http, type PageResult } from '@/utils/request'

const EXEC_STATUSES = ['成功', '失败', '超时', '跳过', '运行中']

const loading = ref(false)
const error = ref('')
const overview = ref<any>(null)
const traces = ref<any[]>([])
const traceTotal = ref(0)
const traceQuery = reactive({ page: 1, pageSize: 10, jobId: '', demandId: '', traceId: '', status: '' })
const traceDrawer = ref(false)
const traceDetail = ref<any>(null)

const exec = ref<any>({})
const quality = ref<any>({})

function formatMs(ms: any) {
  if (ms === null || ms === undefined || ms === '') return '-'
  const n = Number(ms)
  if (Number.isNaN(n)) return String(ms)
  if (n < 1000) return `${n} ms`
  if (n < 60000) return `${(n / 1000).toFixed(2)} s`
  return `${(n / 60000).toFixed(1)} min`
}

function failStageLabel(stage?: string) {
  const map: Record<string, string> = {
    fetch: '数据拉取（fetch）',
    transform: '字段映射与去重（transform）',
    write: '结果入库（write）',
    quality: '质量评分（quality）',
    dependency: '依赖未满足（dependency）'
  }
  return stage ? map[stage] || stage : '-'
}

function stageWidth(ms: any) {
  if (ms === null || ms === undefined) return '0%'
  const total = Number(traceDetail.value?.totalDuration) || 0
  const n = Number(ms)
  if (total <= 0) return n > 0 ? '100%' : '0%'
  const pct = Math.max(4, Math.min(100, (n / total) * 100))
  return pct + '%'
}

async function loadOverview() {
  loading.value = true
  error.value = ''
  try {
    const data = await http.get<any>('/monitor/overview')
    overview.value = data
    exec.value = data.exec || {}
    quality.value = data.quality || {}
  } catch (e: any) {
    error.value = e?.message || '加载失败'
  } finally {
    loading.value = false
  }
}

async function loadTraces() {
  try {
    const data = await http.get<PageResult<any>>('/monitor/traces', {
      page: traceQuery.page,
      pageSize: traceQuery.pageSize,
      jobId: traceQuery.jobId || undefined,
      demandId: traceQuery.demandId || undefined,
      traceId: traceQuery.traceId || undefined,
      status: traceQuery.status || undefined
    })
    traces.value = data.list
    traceTotal.value = data.total
  } catch {
    traces.value = []
    traceTotal.value = 0
  }
}

function searchTraces() {
  traceQuery.page = 1
  loadTraces()
}

function reloadAll() {
  loadOverview()
  loadTraces()
}

async function openTrace(row: any) {
  const traceId = row.traceId
  if (!traceId) {
    ElMessage.warning('缺少 trace_id')
    return
  }
  traceDetail.value = await http.get(`/monitor/traces/${encodeURIComponent(traceId)}`)
  traceDrawer.value = true
}

onMounted(reloadAll)
</script>

<style scoped>
.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 12px;
}
.card-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.mini-tag {
  margin-right: 4px;
}
.trace-detail {
  padding-bottom: 16px;
}
.mb {
  margin-bottom: 12px;
}
.stage-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-bottom: 6px;
}
.stage-row {
  display: flex;
  align-items: center;
  gap: 10px;
}
.stage-name {
  width: 120px;
  font-size: 13px;
  color: var(--sdp-text-sub);
}
.stage-bar-wrap {
  flex: 1;
  height: 10px;
  border-radius: 6px;
  background: rgba(15, 23, 42, 0.06);
  overflow: hidden;
}
.stage-bar {
  height: 100%;
  border-radius: 6px;
  transition: width 0.3s ease;
}
.bar-ok {
  background: var(--sdp-gradient);
}
.bar-fail {
  background: var(--sdp-danger);
}
.bar-none {
  background: transparent;
}
.stage-ms {
  width: 78px;
  text-align: right;
  font-size: 12px;
  color: var(--sdp-muted);
  font-variant-numeric: tabular-nums;
}
.score-good {
  color: var(--sdp-success);
  font-weight: 600;
}
.score-bad {
  color: var(--sdp-danger);
  font-weight: 600;
}
</style>
