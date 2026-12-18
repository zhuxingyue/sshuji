<template>
  <div class="page">
    <SdPageHeader title="我的工作台" :subtitle="`${greeting}，${user.displayName} · 数据采集全链路实时概览`">
      <template #actions>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </template>
    </SdPageHeader>

    <SdStateView :loading="loading && !summary" :error="!!error" :error-text="error" @retry="load">
      <div class="metric-grid">
        <div v-if="user.hasPerm('demand:view')" class="metric-card" data-tone="blue">
          <div class="metric-icon"><el-icon><component :is="Document" /></el-icon></div>
          <div class="label">需求总数</div>
          <div class="value">{{ summary?.demands.total ?? 0 }}</div>
          <div class="extra">
            待审核 {{ summary?.demands.pending ?? 0 }} · 开发中 {{ summary?.demands.developing ?? 0 }} · 已完成
            {{ summary?.demands.done ?? 0 }}
          </div>
        </div>
        <div v-if="user.hasPerm('source:view')" class="metric-card" data-tone="cyan">
          <div class="metric-icon"><el-icon><component :is="Coin" /></el-icon></div>
          <div class="label">数据源</div>
          <div class="value">{{ summary?.sources.total ?? 0 }}</div>
          <div class="extra">启用 {{ summary?.sources.enabled ?? 0 }} · 异常 {{ summary?.sources.abnormal ?? 0 }}</div>
        </div>
        <div v-if="user.hasPerm('job:view')" class="metric-card" data-tone="violet">
          <div class="metric-icon"><el-icon><component :is="AlarmClock" /></el-icon></div>
          <div class="label">采集任务</div>
          <div class="value">{{ summary?.jobs.total ?? 0 }}</div>
          <div class="extra">启用 {{ summary?.jobs.enabled ?? 0 }} · 最近失败 {{ summary?.jobs.failed ?? 0 }}</div>
        </div>
        <div v-if="user.hasPerm('result:view')" class="metric-card" data-tone="green">
          <div class="metric-icon"><el-icon><component :is="DataLine" /></el-icon></div>
          <div class="label">结果总量</div>
          <div class="value">{{ summary?.results.resultTotal ?? 0 }}</div>
          <div class="extra">今日 {{ summary?.results.todayResults ?? 0 }} · 执行 {{ summary?.results.jobRuns ?? 0 }} 次</div>
        </div>
        <div v-if="user.hasPerm('monitor:view')" class="metric-card" data-tone="amber">
          <div class="metric-icon"><el-icon><component :is="Bell" /></el-icon></div>
          <div class="label">待处理告警</div>
          <div class="value" :class="{ danger: (summary?.alerts.pending ?? 0) > 0 }">{{ summary?.alerts.pending ?? 0 }}</div>
          <div class="extra">失败执行 {{ summary?.results.failRuns ?? 0 }} 次</div>
        </div>
      </div>

      <el-row v-if="canResult || canMonitor" :gutter="12" style="margin-top: 12px">
        <el-col v-if="canResult" :xs="24" :md="canMonitor ? 14 : 24">
          <el-card shadow="never">
            <template #header>
              <div class="card-head">
                <span>近 7 天采集趋势</span>
                <span class="muted">按天统计落库结果行数</span>
              </div>
            </template>
            <div class="trend">
              <div v-for="p in trendBars" :key="p.day" class="trend-col">
                <div class="trend-bar-wrap">
                  <div class="trend-bar" :style="{ height: p.height + '%' }" :title="`${p.day}: ${p.total} 行`" />
                </div>
                <div class="trend-day">{{ p.day.slice(5) }}</div>
                <div class="trend-val">{{ p.total }}</div>
              </div>
            </div>
            <el-empty v-if="!trendBars.length" description="暂无采集数据" :image-size="60" />
          </el-card>
        </el-col>
        <el-col v-if="canMonitor" :xs="24" :md="canResult ? 10 : 24">
          <el-card shadow="never">
            <template #header>
              <div class="card-head">
                <span>最近告警</span>
                <el-link type="primary" @click="$router.push('/monitor/alerts')">查看全部</el-link>
              </div>
            </template>
            <div v-if="summary?.alerts.recent?.length">
              <div v-for="a in summary.alerts.recent" :key="a.recordId" class="alert-item">
                <el-tag :type="a.level === 'P1' ? 'danger' : a.level === 'P2' ? 'warning' : 'info'" size="small">
                  {{ a.level }}
                </el-tag>
                <div class="alert-body">
                  <div class="alert-content">{{ a.content }}</div>
                  <div class="muted">{{ a.alertTime }} · {{ a.handleStatus }}</div>
                </div>
              </div>
            </div>
            <el-empty v-else description="暂无告警" :image-size="60" />
          </el-card>
        </el-col>
      </el-row>

      <el-card v-if="user.hasPerm('job:view')" shadow="never" style="margin-top: 12px">
        <template #header>
          <div class="card-head">
            <span>最近执行任务</span>
            <el-link type="primary" @click="$router.push('/jobs')">任务调度</el-link>
          </div>
        </template>
        <el-table :data="summary?.recentJobs || []" size="small" empty-text="暂无执行记录">
          <el-table-column prop="jobId" label="任务 ID" width="170">
            <template #default="{ row }">
              <el-link type="primary" class="mono" @click="$router.push(`/jobs/${row.jobId}`)">{{ row.jobId }}</el-link>
            </template>
          </el-table-column>
          <el-table-column prop="jobName" label="任务名称" min-width="180" show-overflow-tooltip />
          <el-table-column prop="demandId" label="需求 ID" width="170">
            <template #default="{ row }">
              <el-link v-if="user.hasPerm('demand:view')" class="mono" @click="$router.push(`/demands/${row.demandId}`)">{{ row.demandId }}</el-link>
              <span v-else class="mono">{{ row.demandId }}</span>
            </template>
          </el-table-column>
          <el-table-column label="最近状态" width="100">
            <template #default="{ row }">
              <SdStatusTag :status="row.lastExecStatus" type="exec" />
            </template>
          </el-table-column>
          <el-table-column prop="lastExecTime" label="最近执行时间" width="170" />
          <el-table-column label="操作" width="150">
            <template #default="{ row }">
              <el-button v-if="user.hasPerm('result:view')" link type="primary" @click="$router.push(`/results?demandId=${row.demandId}`)">看结果</el-button>
              <el-button v-if="user.hasPerm('job:run') && user.canOperateOwner(row.ownerId)" link :loading="running === row.jobId" @click="run(row.jobId)">
                立即执行
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-card>
    </SdStateView>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { AlarmClock, Bell, Coin, DataLine, Document, Refresh } from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import SdStateView from '@/components/SdStateView.vue'
import SdStatusTag from '@/components/SdStatusTag.vue'
import { http } from '@/utils/request'
import { useUserStore } from '@/stores/user'

const user = useUserStore()
const loading = ref(false)
const error = ref('')
const summary = ref<any>(null)
const running = ref('')
const canResult = computed(() => user.hasPerm('result:view'))
const canMonitor = computed(() => user.hasPerm('monitor:view'))

const greeting = computed(() => {
  const h = new Date().getHours()
  if (h < 6) return '凌晨好'
  if (h < 12) return '上午好'
  if (h < 14) return '中午好'
  if (h < 18) return '下午好'
  return '晚上好'
})

const trendBars = computed(() => {
  const list: any[] = summary.value?.trend || []
  const max = Math.max(1, ...list.map((i) => Number(i.total) || 0))
  return list.map((i) => ({
    day: String(i.day),
    total: Number(i.total) || 0,
    height: Math.max(4, Math.round(((Number(i.total) || 0) / max) * 100))
  }))
})

async function load() {
  loading.value = true
  error.value = ''
  try {
    summary.value = await http.get('/dashboard/summary')
  } catch (e: any) {
    error.value = e?.message || '工作台数据加载失败'
  } finally {
    loading.value = false
  }
}

async function run(jobId: string) {
  running.value = jobId
  try {
    await http.post(`/jobs/${jobId}/run`)
    ElMessage.success('任务已触发，稍后刷新查看执行结果')
    setTimeout(load, 1500)
  } finally {
    running.value = ''
  }
}

onMounted(load)
</script>

<style scoped>
.card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-weight: 600;
  letter-spacing: 0.02em;
}
.card-head .muted {
  font-weight: 400;
  font-size: 12px;
}
.danger {
  color: #dc2626;
}

/* ===== 指标卡：渐变色图标块 ===== */
.metric-card[data-tone='blue'] {
  --tone-gradient: linear-gradient(135deg, #2563eb, #60a5fa);
  --tone-glow: rgba(37, 99, 235, 0.55);
}
.metric-card[data-tone='cyan'] {
  --tone-gradient: linear-gradient(135deg, #0891b2, #22d3ee);
  --tone-glow: rgba(6, 182, 212, 0.55);
}
.metric-card[data-tone='violet'] {
  --tone-gradient: linear-gradient(135deg, #6d28d9, #a78bfa);
  --tone-glow: rgba(124, 58, 237, 0.55);
}
.metric-card[data-tone='green'] {
  --tone-gradient: linear-gradient(135deg, #047857, #34d399);
  --tone-glow: rgba(16, 185, 129, 0.55);
}
.metric-card[data-tone='amber'] {
  --tone-gradient: linear-gradient(135deg, #b45309, #fbbf24);
  --tone-glow: rgba(245, 158, 11, 0.55);
}
.metric-card {
  padding-right: 52px;
  background: linear-gradient(160deg, #ffffff 0%, #f7fbff 70%, #f2f7ff 100%);
}
.metric-card::before {
  background: var(--tone-gradient, var(--sdp-gradient-line));
}
.metric-icon {
  position: absolute;
  top: 14px;
  right: 14px;
  width: 36px;
  height: 36px;
  border-radius: 11px;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 17px;
  color: #fff;
  background: var(--tone-gradient, var(--sdp-gradient));
  box-shadow: 0 10px 22px -12px var(--tone-glow, rgba(37, 99, 235, 0.8)),
    inset 0 1px 0 rgba(255, 255, 255, 0.35);
}
.metric-card .value.danger {
  background: linear-gradient(135deg, #b91c1c, #f87171);
  -webkit-background-clip: text;
  background-clip: text;
}

/* ===== 趋势图 ===== */
.trend {
  position: relative;
  display: flex;
  align-items: flex-end;
  gap: 10px;
  height: 186px;
  padding: 10px 6px 0;
  border-radius: 12px;
  background-image: linear-gradient(rgba(37, 99, 235, 0.07) 1px, transparent 1px);
  background-size: 100% 34px;
}
.trend-col {
  flex: 1;
  text-align: center;
}
.trend-bar-wrap {
  height: 116px;
  display: flex;
  align-items: flex-end;
  justify-content: center;
}
.trend-bar {
  width: 56%;
  min-height: 4px;
  border-radius: 6px 6px 3px 3px;
  background: linear-gradient(180deg, #67e8f9 0%, #3b82f6 55%, #2563eb 100%);
  box-shadow: 0 0 18px -6px rgba(37, 99, 235, 0.65), inset 0 1px 0 rgba(255, 255, 255, 0.45);
  transition: height 0.35s ease, filter 0.2s ease;
}
.trend-col:hover .trend-bar {
  filter: brightness(1.1) saturate(1.1);
}
.trend-day {
  font-size: 11px;
  color: var(--sdp-muted);
  margin-top: 8px;
}
.trend-val {
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

/* ===== 告警条目 ===== */
.alert-item {
  position: relative;
  display: flex;
  gap: 10px;
  padding: 10px 10px 10px 14px;
  margin-bottom: 6px;
  border-radius: 10px;
  background: rgba(248, 250, 252, 0.75);
  border: 1px solid transparent;
  transition: background 0.2s ease, border-color 0.2s ease, box-shadow 0.2s ease;
}
.alert-item::before {
  content: '';
  position: absolute;
  left: 0;
  top: 10px;
  bottom: 10px;
  width: 3px;
  border-radius: 3px;
  background: var(--sdp-gradient);
  opacity: 0.75;
}
.alert-item:hover {
  background: #fff;
  border-color: rgba(37, 99, 235, 0.18);
  box-shadow: var(--sdp-shadow-1);
}
.alert-body {
  flex: 1;
  min-width: 0;
}
.alert-content {
  font-size: 13px;
  margin-bottom: 3px;
  color: var(--sdp-text-sub);
}
</style>
