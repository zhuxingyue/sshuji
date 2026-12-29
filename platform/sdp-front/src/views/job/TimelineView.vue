<template>
  <div class="page">
    <SdPageHeader title="调度甘特" subtitle="未来调度时间轴预览 · 小时级并发占用 · 同任务/同数据源/同需求冲突检测">
      <template #actions>
        <el-select v-model="hours" style="width: 120px" @change="load">
          <el-option label="未来 6 小时" :value="6" />
          <el-option label="未来 12 小时" :value="12" />
          <el-option label="未来 24 小时" :value="24" />
          <el-option label="未来 48 小时" :value="48" />
          <el-option label="未来 72 小时" :value="72" />
        </el-select>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </template>
    </SdPageHeader>

    <SdStateView :loading="loading && !timeline" :error="!!error" :error-text="error" @retry="load">
      <template v-if="timeline">
        <div class="metric-grid">
          <div class="metric-card" data-tone="blue">
            <div class="label">任务 / 已调度</div>
            <div class="value">{{ stats.scheduledJobs ?? 0 }} / {{ stats.jobs ?? 0 }}</div>
            <div class="extra">Cron 合法并纳入调度的任务</div>
          </div>
          <div class="metric-card" data-tone="cyan">
            <div class="label">调度时间槽</div>
            <div class="value">{{ stats.slots ?? 0 }}</div>
            <div class="extra">其中估算耗时槽 {{ stats.estimatedSlots ?? 0 }} 个</div>
          </div>
          <div class="metric-card" data-tone="amber">
            <div class="label">冲突数</div>
            <div class="value" :class="{ danger: Number(stats.conflicts) > 0 }">{{ stats.conflicts ?? 0 }}</div>
            <div class="extra">仅启用任务参与冲突检测</div>
          </div>
          <div class="metric-card" data-tone="violet">
            <div class="label">峰值并发</div>
            <div class="value">{{ stats.peakConcurrency ?? 0 }}</div>
            <div class="extra">峰值时段：{{ stats.peakHour || '-' }}</div>
          </div>
        </div>

        <div class="page-card" style="margin-top: 12px">
          <div class="toolbar">
            <span class="muted">窗口：{{ timeline.from }} ~ {{ timeline.to }}（{{ timeline.hours }} 小时）</span>
            <div class="spacer" />
            <el-tag size="small" type="info">实心条：按历史平均耗时</el-tag>
            <el-tag size="small" type="warning">斜纹条：无历史执行按 30s 估算</el-tag>
          </div>

          <el-empty v-if="!grouped.length" description="所选时间窗口内无调度计划" :image-size="72" />
          <template v-else>
            <div class="gantt-scroll">
              <div class="gantt" :style="{ minWidth: '980px' }">
                <div class="gantt-row gantt-head">
                  <div class="gantt-label">任务</div>
                  <div class="gantt-track tick-row">
                    <span
                      v-for="t in ticks"
                      :key="t.title"
                      class="tick"
                      :style="{ left: t.left + '%' }"
                      :title="t.title"
                    >
                      {{ t.label }}
                    </span>
                  </div>
                </div>
                <div v-for="g in grouped" :key="g.jobId" class="gantt-row">
                  <div class="gantt-label" :title="g.jobId">
                    <div class="label-name">{{ g.job.jobName || g.jobId }}</div>
                    <div class="label-sub mono">{{ g.job.cronExpr }}</div>
                    <el-tag size="small" :type="g.job.jobStatus === '启用' ? 'success' : 'info'">{{ g.job.jobStatus }}</el-tag>
                  </div>
                  <div class="gantt-track">
                    <div
                      v-for="(s, idx) in g.slots"
                      :key="idx"
                      class="gantt-bar"
                      :class="{ 'bar-estimated': s.estimated, 'bar-disabled': s.jobStatus !== '启用' }"
                      :style="barStyle(s)"
                      :title="`${s.jobName}（${s.jobId}）\n${s.start} ~ ${s.end}\n耗时 ${formatMs(s.durationMs)}${s.estimated ? '（估算）' : ''}\n需求：${s.demandName || s.demandId || '-'}\n数据源：${s.sourceId || '-'}${s.sourceKey ? '（绑定 ' + s.sourceKey + '）' : ''}`"
                    />
                  </div>
                </div>
              </div>
            </div>
          </template>
        </div>

        <el-row :gutter="12" style="margin-top: 12px">
          <el-col :xs="24" :md="10">
            <el-card shadow="never">
              <template #header>
                <div class="card-head">
                  <span>小时级并发占用</span>
                  <span class="muted">峰值 {{ stats.peakConcurrency ?? 0 }}</span>
                </div>
              </template>
              <div v-if="occupancyBars.length" class="occ">
                <div v-for="o in occupancyBars" :key="o.hour" class="occ-col" :title="`${o.hour}: 并发 ${o.count}`">
                  <div class="occ-count">{{ o.count }}</div>
                  <div class="occ-bar-wrap">
                    <div class="occ-bar" :class="{ 'occ-peak': o.count === maxOcc && o.count > 0 }" :style="{ height: o.height + '%' }" />
                  </div>
                  <div class="occ-hour">{{ o.hour.slice(11, 13) }}</div>
                </div>
              </div>
              <el-empty v-else description="暂无占用数据" :image-size="56" />
            </el-card>
          </el-col>
          <el-col :xs="24" :md="14">
            <el-card shadow="never">
              <template #header>
                <div class="card-head">
                  <span>调度冲突检测（{{ timeline.conflicts?.length || 0 }}）</span>
                  <span class="muted">同任务并发 / 数据源冲突 / 同需求重叠</span>
                </div>
              </template>
              <el-table :data="timeline.conflicts || []" size="small" empty-text="未检测到调度冲突" max-height="320">
                <el-table-column label="类型" width="120">
                  <template #default="{ row }">
                    <el-tag size="small" :type="row.severity === 'high' ? 'danger' : 'warning'">{{ row.type }}</el-tag>
                  </template>
                </el-table-column>
                <el-table-column label="任务 A / B" min-width="190" show-overflow-tooltip>
                  <template #default="{ row }">
                    <div>{{ row.jobA?.jobName || row.jobA?.jobId }}</div>
                    <div class="muted">{{ row.jobB?.jobName || row.jobB?.jobId }}</div>
                  </template>
                </el-table-column>
                <el-table-column label="重叠区间" min-width="160">
                  <template #default="{ row }">
                    <div class="mono">{{ row.start }}</div>
                    <div class="mono muted">{{ row.end }}</div>
                  </template>
                </el-table-column>
                <el-table-column label="重叠时长" width="90">
                  <template #default="{ row }">{{ formatMs(row.overlapMs) }}</template>
                </el-table-column>
                <el-table-column prop="suggestion" label="优化建议" min-width="200" show-overflow-tooltip />
              </el-table>
            </el-card>
          </el-col>
        </el-row>
      </template>
    </SdStateView>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import SdStateView from '@/components/SdStateView.vue'
import { http } from '@/utils/request'

const hours = ref(12)
const loading = ref(false)
const error = ref('')
const timeline = ref<any>(null)

const stats = computed(() => timeline.value?.stats || {})

function parseMs(text?: string) {
  if (!text) return 0
  const t = new Date(String(text).replace(' ', 'T')).getTime()
  return Number.isNaN(t) ? 0 : t
}

const fromMs = computed(() => parseMs(timeline.value?.from))
const toMs = computed(() => parseMs(timeline.value?.to))
const spanMs = computed(() => Math.max(1, toMs.value - fromMs.value))

const grouped = computed(() => {
  const map = new Map<string, { jobId: string; job: any; slots: any[] }>()
  for (const s of timeline.value?.slots || []) {
    if (!map.has(s.jobId)) map.set(s.jobId, { jobId: s.jobId, job: s, slots: [] })
    map.get(s.jobId)!.slots.push(s)
  }
  return [...map.values()]
})

const ticks = computed(() => {
  if (!timeline.value) return []
  const totalHours = Number(timeline.value.hours) || 12
  const step = totalHours <= 12 ? 2 : totalHours <= 24 ? 4 : totalHours <= 48 ? 8 : 12
  const list: any[] = []
  for (let h = 0; h <= totalHours; h += step) {
    const ms = fromMs.value + h * 3600 * 1000
    if (ms > toMs.value) break
    const left = ((ms - fromMs.value) / spanMs.value) * 100
    const d = new Date(ms)
    const label = h === 0 ? '现在' : `${String(d.getHours()).padStart(2, '0')}:00`
    list.push({
      left,
      label,
      title: `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')} ${String(d.getHours()).padStart(2, '0')}:00`
    })
  }
  return list
})

const occupancyBars = computed(() => {
  const list: any[] = timeline.value?.occupancy || []
  const max = Math.max(1, ...list.map((o) => Number(o.count) || 0))
  return list.map((o) => ({
    ...o,
    height: Math.round(((Number(o.count) || 0) / max) * 100)
  }))
})

const maxOcc = computed(() => Math.max(0, ...(timeline.value?.occupancy || []).map((o: any) => Number(o.count) || 0)))

function barStyle(s: any) {
  const total = spanMs.value
  const rawLeft = ((s.startMs - fromMs.value) / total) * 100
  const rawWidth = ((s.endMs - s.startMs) / total) * 100
  const left = Math.max(0, Math.min(99.6, rawLeft))
  const width = Math.max(0.35, Math.min(100 - left, rawWidth))
  return { left: left + '%', width: width + '%' }
}

function formatMs(ms: any) {
  if (ms === null || ms === undefined || ms === '') return '-'
  const n = Number(ms)
  if (Number.isNaN(n)) return String(ms)
  if (n < 1000) return `${n} ms`
  if (n < 60000) return `${(n / 1000).toFixed(1)} s`
  if (n < 3600000) return `${(n / 60000).toFixed(1)} min`
  return `${(n / 3600000).toFixed(1)} h`
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    timeline.value = await http.get('/jobs/timeline', { hours: hours.value })
  } catch (e: any) {
    error.value = e?.message || '加载失败'
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.card-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.gantt-scroll {
  overflow-x: auto;
  padding-bottom: 4px;
}
.gantt {
  border: 1px solid var(--sdp-border);
  border-radius: var(--sdp-radius-sm);
  overflow: hidden;
}
.gantt-row {
  display: flex;
  border-bottom: 1px solid rgba(15, 23, 42, 0.06);
  min-height: 44px;
  contain: layout style paint;
}
.gantt-row:last-child {
  border-bottom: none;
}
.gantt-head {
  background: #f8fbff;
  min-height: 34px;
}
.gantt-label {
  width: 190px;
  flex: 0 0 190px;
  padding: 6px 10px;
  border-right: 1px solid rgba(15, 23, 42, 0.06);
  font-size: 12px;
  overflow: hidden;
}
.gantt-head .gantt-label {
  font-weight: 600;
  color: var(--sdp-text-sub);
  display: flex;
  align-items: center;
}
.label-name {
  font-weight: 600;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.label-sub {
  color: var(--sdp-muted);
  margin: 1px 0 3px;
}
.gantt-track {
  position: relative;
  flex: 1;
  background-image: repeating-linear-gradient(
    90deg,
    transparent,
    transparent calc(100% / 12 - 1px),
    rgba(15, 23, 42, 0.04) calc(100% / 12 - 1px),
    rgba(15, 23, 42, 0.04) calc(100% / 12)
  );
}
.tick-row {
  overflow: hidden;
}
.tick {
  position: absolute;
  top: 50%;
  transform: translate(-50%, -50%);
  font-size: 11px;
  color: var(--sdp-muted);
  white-space: nowrap;
  background: #f8fbff;
  padding: 0 4px;
}
.tick:first-child {
  transform: translate(0, -50%);
}
.gantt-bar {
  position: absolute;
  top: 50%;
  transform: translateY(-50%);
  height: 18px;
  border-radius: 5px;
  /* 时间槽可能上千个：避免逐条渐变/阴影/filter 过渡导致滚动重绘卡顿 */
  background: #3b82f6;
  cursor: default;
}
.gantt-bar:hover {
  background: #2563eb;
}
.bar-estimated {
  background: repeating-linear-gradient(
    45deg,
    #f59e0b,
    #f59e0b 4px,
    #fbbf24 4px,
    #fbbf24 8px
  );
}
.bar-estimated:hover {
  background: repeating-linear-gradient(
    45deg,
    #d97706,
    #d97706 4px,
    #f59e0b 4px,
    #f59e0b 8px
  );
}
.bar-disabled {
  opacity: 0.4;
}
.occ {
  display: flex;
  align-items: flex-end;
  gap: 3px;
  height: 180px;
}
.occ-col {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  height: 100%;
}
.occ-count {
  font-size: 10px;
  color: var(--sdp-muted);
  line-height: 14px;
}
.occ-bar-wrap {
  flex: 1;
  width: 100%;
  display: flex;
  align-items: flex-end;
  justify-content: center;
}
.occ-bar {
  width: 70%;
  max-width: 16px;
  min-height: 2px;
  border-radius: 4px 4px 0 0;
  background: linear-gradient(180deg, #60a5fa, #2563eb);
}
.occ-peak {
  background: linear-gradient(180deg, #fbbf24, #f59e0b);
}
.occ-hour {
  font-size: 10px;
  color: var(--sdp-muted);
  margin-top: 4px;
  line-height: 14px;
}
.danger {
  color: var(--sdp-danger) !important;
}
</style>
