<template>
  <div class="page">
    <SdPageHeader title="未来蓝图" subtitle="平台实施路线图 · 已落地能力与规划演进全景">
      <template #tag>
        <el-tag size="small" effect="dark" class="ver-tag">V1.3 演进 · AI 工作台与脚本自动化规划</el-tag>
      </template>
      <template #actions>
        <el-button :icon="playing ? VideoPause : VideoPlay" @click="togglePlay">
          {{ playing ? '暂停演进' : '播放演进' }}
        </el-button>
        <el-radio-group v-model="viewMode" size="default">
          <el-radio-button value="roadmap">实施路线图</el-radio-button>
          <el-radio-button value="capmap">能力地图</el-radio-button>
        </el-radio-group>
      </template>
    </SdPageHeader>

    <!-- ===== 概览：整体落地度 + 实时运行规模 ===== -->
    <div class="overview">
      <div class="page-card ring-card">
        <div class="ring-wrap">
          <svg class="ring" viewBox="0 0 120 120">
            <circle class="ring-track" cx="60" cy="60" r="52" />
            <circle class="ring-bar" cx="60" cy="60" r="52" :style="{ strokeDashoffset: ringOffset }" />
          </svg>
          <div class="ring-center">
            <div class="ring-num">{{ deliveryPct }}<span>%</span></div>
            <div class="ring-label">整体落地度</div>
          </div>
        </div>
        <div class="ring-side">
          <div class="stat-row">
            <div class="stat">
              <div class="stat-num done">{{ stats.done }}</div>
              <div class="stat-label">已落地能力</div>
            </div>
            <div class="stat">
              <div class="stat-num doing">{{ stats.doing }}</div>
              <div class="stat-label">演进中</div>
            </div>
            <div class="stat">
              <div class="stat-num planned">{{ stats.planned }}</div>
              <div class="stat-label">规划中</div>
            </div>
            <div class="stat">
              <div class="stat-num">{{ STAGES.length }}</div>
              <div class="stat-label">实施阶段</div>
            </div>
          </div>
          <div class="legend">
            <span class="lg"><i class="dot done" />已落地：接口与页面均可用</span>
            <span class="lg"><i class="dot doing" />演进中：核心可用，周边待补齐</span>
            <span class="lg"><i class="dot planned" />规划中：按里程碑排期</span>
            <span class="lg"><i class="dot commit" />已承诺：本迭代 P0 准出项 {{ cmStats.commit }}</span>
            <span class="lg"><i class="dot candidate" />候选池：按容量排队 {{ cmStats.candidate }}</span>
            <span class="lg"><i class="dot frozen" />触发式：业务量触发 {{ cmStats.frozen }}</span>
          </div>
        </div>
      </div>

      <div class="page-card live-card">
        <div class="live-head">
          <span class="live-title">已落地能力 · 实时规模</span>
          <span class="live-hint">来自工作台实时统计</span>
        </div>
        <div v-if="live" class="live-grid">
          <div v-if="live.demands" class="live-item">
            <span class="live-num">{{ live.demands.total ?? 0 }}</span>
            <span class="live-label">需求</span>
          </div>
          <div v-if="live.sources" class="live-item">
            <span class="live-num">{{ live.sources.total ?? 0 }}</span>
            <span class="live-label">数据源</span>
          </div>
          <div v-if="live.jobs" class="live-item">
            <span class="live-num">{{ live.jobs.total ?? 0 }}</span>
            <span class="live-label">采集任务</span>
          </div>
          <div v-if="live.results" class="live-item">
            <span class="live-num">{{ live.results.resultTotal ?? 0 }}</span>
            <span class="live-label">结果行</span>
          </div>
          <div v-if="live.alerts" class="live-item" :class="{ warn: (live.alerts.pending ?? 0) > 0 }">
            <span class="live-num">{{ live.alerts.pending ?? 0 }}</span>
            <span class="live-label">待处理告警</span>
          </div>
        </div>
        <div v-else class="live-empty">
          {{ liveDenied ? '实时规模暂不可用，蓝图能力清单不受影响' : '实时规模加载中…' }}
        </div>
      </div>
    </div>

    <!-- ===== 过滤器 ===== -->
    <div class="toolbar filter-bar">
      <el-radio-group v-model="statusFilter" size="default">
        <el-radio-button value="all">全部 {{ allCaps.length }}</el-radio-button>
        <el-radio-button value="done">已落地 {{ stats.done }}</el-radio-button>
        <el-radio-button value="doing">演进中 {{ stats.doing }}</el-radio-button>
        <el-radio-button value="planned">规划中 {{ stats.planned }}</el-radio-button>
      </el-radio-group>
      <el-select v-model="commitmentFilter" class="cm-select" placeholder="承诺层级">
        <el-option label="全部承诺层级" value="all" />
        <el-option :label="`已承诺 P0 · ${cmStats.commit}`" value="commit" />
        <el-option :label="`候选池 · ${cmStats.candidate}`" value="candidate" />
        <el-option :label="`触发式 · ${cmStats.frozen}`" value="frozen" />
      </el-select>
      <el-select
        v-model="moduleFilter"
        class="module-select"
        multiple
        collapse-tags
        collapse-tags-tooltip
        clearable
        placeholder="全部模块"
      >
        <el-option v-for="m in MODULES" :key="m.key" :label="`${m.name} · ${m.fr}`" :value="m.key" />
      </el-select>
      <el-input v-model="keyword" class="kw" clearable placeholder="搜索能力 / FR 编号">
        <template #prefix><el-icon><Search /></el-icon></template>
      </el-input>
      <span class="spacer" />
      <span class="filter-hint">当前展示 {{ filteredCaps.length }} 项能力</span>
    </div>

    <!-- ===== 视图一：实施路线图 ===== -->
    <div v-if="viewMode === 'roadmap'" class="roadmap">
      <div
        v-for="row in stageRows"
        :key="row.stage.key"
        class="stage"
        :class="[`st-${row.stage.status}`, { active: activeStage === row.stage.key }]"
      >
        <div class="rail">
          <span class="node"><i /></span>
        </div>
        <div class="stage-body page-card" @click="activeStage = row.stage.key">
          <div class="stage-head">
            <div class="stage-title">
              <span class="stage-name">{{ row.stage.name }}</span>
              <el-tag size="small" :type="tagTypeOf(row.stage.status)" effect="light">
                {{ statusText(row.stage.status) }}
              </el-tag>
              <span class="chip">{{ row.stage.iteration }}</span>
              <span class="chip">{{ row.stage.weeks }}</span>
              <span v-if="row.cm.commit" class="cm-chip commit">承诺 {{ row.cm.commit }}</span>
              <span v-if="row.cm.candidate" class="cm-chip candidate">候选 {{ row.cm.candidate }}</span>
              <span v-if="row.cm.frozen" class="cm-chip frozen">触发 {{ row.cm.frozen }}</span>
            </div>
            <div class="stage-right">
              <span class="stage-count">{{ row.caps.length }} / {{ row.total }} 项能力</span>
              <el-icon class="arrow" :class="{ open: isExpanded(row.stage.key) }" @click.stop="toggleStage(row.stage.key)">
                <ArrowRight />
              </el-icon>
            </div>
          </div>

          <div class="stage-goal">{{ row.stage.goal }}</div>

          <div class="stage-progress">
            <div class="bar"><i :style="{ width: (mounted ? row.pct : 0) + '%' }" /></div>
            <span class="pct">{{ row.pct }}%</span>
          </div>

          <div v-show="isExpanded(row.stage.key)" class="stage-caps">
            <span
              v-for="c in row.caps"
              :key="c.key"
              class="cap-chip"
              :class="`st-${c.status}`"
              @click.stop="openCap(c.key)"
            >
              <i class="dot" />{{ c.name }}
            </span>
            <span v-if="!row.caps.length" class="muted">当前筛选下无匹配能力</span>
          </div>

          <div v-show="isExpanded(row.stage.key)" class="stage-criteria">
            <span class="crit-label">完成判据</span>
            <span v-for="t in row.stage.criteria" :key="t" class="crit">{{ t }}</span>
          </div>
        </div>
      </div>
    </div>

    <!-- ===== 视图二：能力地图 ===== -->
    <div v-else class="capmap">
      <div v-for="lane in moduleRows" :key="lane.module.key" class="lane page-card">
        <div class="lane-head">
          <div class="lane-icon" :data-tone="lane.module.tone">
            <el-icon><component :is="lane.module.icon" /></el-icon>
          </div>
          <div class="lane-titles">
            <div class="lane-name">{{ lane.module.name }}</div>
            <div class="lane-sub">{{ lane.module.fr }} · {{ lane.module.desc }}</div>
          </div>
          <div class="lane-stats">
            <span class="mini done">{{ lane.doneCount }} 已落地</span>
            <span v-if="lane.doingCount" class="mini doing">{{ lane.doingCount }} 演进</span>
            <span v-if="lane.plannedCount" class="mini planned">{{ lane.plannedCount }} 规划</span>
          </div>
        </div>

        <div class="cap-grid">
          <div
            v-for="c in lane.caps"
            :key="c.key"
            class="cap"
            :class="[`st-${c.status}`, { 'dep-active': relatedKeys.has(c.key), 'dep-dim': hoveredKey && !relatedKeys.has(c.key) }]"
            @click="openCap(c.key)"
            @mouseenter="hoveredKey = c.key"
            @mouseleave="hoveredKey = ''"
          >
            <div class="cap-top">
              <i class="dot" />
              <span class="cap-name">{{ c.name }}</span>
              <el-tag size="small" :type="tagTypeOf(c.status)" effect="light">{{ statusText(c.status) }}</el-tag>
              <el-tag v-if="c.commitment" size="small" :type="cmTagTypeOf(c.commitment)" effect="plain">
                {{ cmText(c.commitment) }}
              </el-tag>
            </div>
            <div class="cap-desc">{{ c.desc }}</div>
            <div class="cap-foot">
              <span class="fr mono">{{ c.fr }}</span>
              <template v-if="c.status === 'planned'">
                <span class="pct" :class="c.commitment ? `cm-${c.commitment}` : 'planned'">{{ plannedFootText(c) }}</span>
              </template>
              <template v-else>
                <span class="mini-bar"><i :style="{ width: (mounted ? c.progress : 0) + '%' }" /></span>
                <span class="pct">{{ c.progress }}%</span>
              </template>
            </div>
          </div>
        </div>
      </div>
      <el-empty v-if="!moduleRows.length" description="当前筛选条件下没有匹配能力" />
    </div>

    <!-- ===== 能力详情 ===== -->
    <el-drawer v-model="drawerVisible" size="480px" :with-header="false" append-to-body class="cap-drawer">
      <div v-if="selectedCap" class="detail">
        <div class="detail-head">
          <div class="detail-titles">
            <div class="detail-name">
              {{ selectedCap.name }}
              <el-tag size="small" :type="tagTypeOf(selectedCap.status)" effect="light">
                {{ statusText(selectedCap.status) }}
              </el-tag>
            </div>
            <div class="detail-meta">
              <span class="chip">{{ moduleOf(selectedCap.moduleKey).name }}</span>
              <span class="chip">{{ stageOf(selectedCap.stageKey).name }}</span>
              <span class="chip mono">{{ selectedCap.fr }}</span>
              <span v-if="selectedCap.commitment" class="cm-chip" :class="selectedCap.commitment">
                {{ cmText(selectedCap.commitment) }}
              </span>
            </div>
          </div>
          <el-icon class="close" @click="drawerVisible = false"><Close /></el-icon>
        </div>

        <div class="detail-progress">
          <div class="mini-bar"><i :style="{ width: (mounted ? selectedCap.progress : 0) + '%' }" /></div>
          <span class="pct">{{ selectedCap.status === 'planned' ? '待排期' : selectedCap.progress + '%' }}</span>
        </div>

        <div class="detail-section">
          <div class="sec-title">能力说明</div>
          <p class="sec-text">{{ selectedCap.desc }}</p>
        </div>

        <div v-if="selectedCap.commitment" class="detail-section">
          <div class="sec-title">承诺层级</div>
          <div class="crit-box">{{ COMMITMENT_META[selectedCap.commitment].hint }}</div>
          <div v-if="selectedCap.trigger" class="trigger-box">
            <span class="trigger-label">触发条件</span>{{ selectedCap.trigger }}
          </div>
        </div>

        <div class="detail-section">
          <div class="sec-title">能力点</div>
          <ul class="points">
            <li v-for="p in selectedCap.points" :key="p">
              <el-icon class="pt" :class="{ planned: selectedCap.status === 'planned' }">
                <CircleCheckFilled v-if="selectedCap.status === 'done'" />
                <Clock v-else-if="selectedCap.status === 'planned'" />
                <MoreFilled v-else />
              </el-icon>
              <span>{{ p }}</span>
            </li>
          </ul>
        </div>

        <div v-if="selectedCap.deps?.length" class="detail-section">
          <div class="sec-title">前置依赖</div>
          <div class="dep-list">
            <span
              v-for="d in selectedCap.deps"
              :key="d"
              class="dep-chip"
              :class="`st-${capByKey(d)?.status}`"
              @click="openCap(d)"
            >
              {{ capByKey(d)?.name || d }}
            </span>
          </div>
        </div>

        <div v-if="selectedCap.api" class="detail-section">
          <div class="sec-title">接口入口</div>
          <div class="api mono">{{ selectedCap.api }}</div>
        </div>

        <div v-if="selectedCap.acceptance" class="detail-section">
          <div class="sec-title">验收判据</div>
          <div class="crit-box">{{ selectedCap.acceptance }}</div>
        </div>

        <div class="detail-foot">
          <el-button v-if="selectedCap.route" type="primary" :icon="Promotion" @click="gotoRoute(selectedCap.route)">
            进入已落地功能
          </el-button>
          <span v-else-if="selectedCap.status === 'done'" class="muted">
            该能力由平台底座提供，已通过接口与运行监控验证，无独立业务页面
          </span>
          <span v-else class="muted">该能力尚未开放入口，按里程碑推进后开放</span>
        </div>
      </div>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Promotion, VideoPause, VideoPlay } from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import { http } from '@/utils/request'
import { useUserStore } from '@/stores/user'
import {
  CAPABILITIES,
  COMMITMENT_META,
  MODULES,
  STAGES,
  capMapOf,
  type CapStatus,
  type Capability,
  type Commitment,
  type StageStatus
} from './blueprintData'

const router = useRouter()
const user = useUserStore()

const allCaps = CAPABILITIES
const capIndex = capMapOf(allCaps)

/** ===== 概览统计 ===== */
const stats = computed(() => ({
  done: allCaps.filter((c) => c.status === 'done').length,
  doing: allCaps.filter((c) => c.status === 'doing').length,
  planned: allCaps.filter((c) => c.status === 'planned').length
}))

/** 三层承诺制统计（Phase2.11） */
const cmStats = computed(() => ({
  commit: allCaps.filter((c) => c.commitment === 'commit').length,
  candidate: allCaps.filter((c) => c.commitment === 'candidate').length,
  frozen: allCaps.filter((c) => c.commitment === 'frozen').length
}))

const deliveryPct = computed(() => {
  const score = allCaps.reduce(
    (sum, c) => sum + (c.status === 'done' ? 1 : c.status === 'doing' ? c.progress / 100 : 0),
    0
  )
  return Math.round((score / allCaps.length) * 100)
})

const RING_LEN = 2 * Math.PI * 52
const mounted = ref(false)
const ringOffset = computed(() => RING_LEN * (1 - (mounted.value ? deliveryPct.value : 0) / 100))

/** ===== 筛选 ===== */
const statusFilter = ref<'all' | CapStatus>('all')
const commitmentFilter = ref<'all' | Commitment>('all')
const moduleFilter = ref<string[]>([])
const keyword = ref('')

const filteredCaps = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return allCaps.filter((c) => {
    if (statusFilter.value !== 'all' && c.status !== statusFilter.value) return false
    if (commitmentFilter.value !== 'all' && c.commitment !== commitmentFilter.value) return false
    if (moduleFilter.value.length && !moduleFilter.value.includes(c.moduleKey)) return false
    if (kw) {
      const hay = `${c.name} ${c.desc} ${c.fr} ${c.points.join(' ')}`.toLowerCase()
      if (!hay.includes(kw)) return false
    }
    return true
  })
})

/** ===== 路线图 ===== */
const viewMode = ref<'roadmap' | 'capmap'>('roadmap')
const activeStage = ref('M1')
const expandedStages = ref<string[]>(STAGES.map((s) => s.key))
const isExpanded = (key: string) => expandedStages.value.includes(key)
function toggleStage(key: string) {
  expandedStages.value = isExpanded(key) ? expandedStages.value.filter((k) => k !== key) : [...expandedStages.value, key]
}

const stageRows = computed(() =>
  STAGES.map((stage) => {
    const all = allCaps.filter((c) => c.stageKey === stage.key)
    const caps = filteredCaps.value.filter((c) => c.stageKey === stage.key)
    const score = all.reduce(
      (sum, c) => sum + (c.status === 'done' ? 1 : c.status === 'doing' ? c.progress / 100 : 0),
      0
    )
    const pct = all.length ? Math.round((score / all.length) * 100) : 0
    const cm = { commit: 0, candidate: 0, frozen: 0 }
    all.forEach((c) => {
      if (c.commitment) cm[c.commitment] += 1
    })
    return { stage, caps, total: all.length, pct, cm }
  })
)

/** ===== 能力地图 ===== */
const moduleRows = computed(() =>
  MODULES.map((module) => {
    const all = allCaps.filter((c) => c.moduleKey === module.key)
    const caps = filteredCaps.value.filter((c) => c.moduleKey === module.key)
    return {
      module,
      caps,
      doneCount: all.filter((c) => c.status === 'done').length,
      doingCount: all.filter((c) => c.status === 'doing').length,
      plannedCount: all.filter((c) => c.status === 'planned').length
    }
  }).filter((lane) => lane.caps.length)
)

/** ===== 依赖高亮 ===== */
const hoveredKey = ref('')
const relatedKeys = computed(() => {
  const set = new Set<string>()
  const key = hoveredKey.value
  if (!key) return set
  set.add(key)
  capIndex.get(key)?.deps?.forEach((d) => set.add(d))
  allCaps.forEach((c) => {
    if (c.deps?.includes(key)) set.add(c.key)
  })
  return set
})

/** ===== 详情抽屉 ===== */
const drawerVisible = ref(false)
const selectedKey = ref('')
const selectedCap = computed<Capability | undefined>(() => capIndex.get(selectedKey.value))
function openCap(key: string) {
  selectedKey.value = key
  drawerVisible.value = true
}
const capByKey = (key: string) => capIndex.get(key)
const moduleOf = (key: string) => MODULES.find((m) => m.key === key) || MODULES[0]
const stageOf = (key: string) => STAGES.find((s) => s.key === key) || STAGES[0]
function gotoRoute(route?: string) {
  if (!route) return
  drawerVisible.value = false
  router.push(route)
}

/** ===== 状态映射 ===== */
function tagTypeOf(status: CapStatus | StageStatus) {
  if (status === 'done') return 'success'
  if (status === 'doing') return 'primary'
  return 'info'
}
function statusText(status: CapStatus | StageStatus) {
  return status === 'done' ? '已落地' : status === 'doing' ? '演进中' : '规划中'
}

/** ===== 承诺层级映射（Phase2.11 三层承诺制） ===== */
function cmText(cm: Commitment) {
  return COMMITMENT_META[cm].label
}
function cmTagTypeOf(cm: Commitment) {
  if (COMMITMENT_META[cm].tone === 'blue') return 'primary'
  if (COMMITMENT_META[cm].tone === 'amber') return 'warning'
  return 'info'
}
function plannedFootText(c: Capability) {
  return c.commitment ? COMMITMENT_META[c.commitment].label : '待排期'
}

/** ===== 演进播放 ===== */
const playing = ref(false)
let timer: number | undefined
function stopPlay() {
  playing.value = false
  if (timer) {
    window.clearTimeout(timer)
    timer = undefined
  }
}
function togglePlay() {
  if (playing.value) {
    stopPlay()
    return
  }
  viewMode.value = 'roadmap'
  playing.value = true
  let i = 0
  const step = () => {
    if (!playing.value) return
    if (i >= STAGES.length) {
      stopPlay()
      return
    }
    activeStage.value = STAGES[i].key
    i += 1
    timer = window.setTimeout(step, 1100)
  }
  step()
}

/** ===== 实时规模（可选增强，无权限静默降级）===== */
const live = ref<any>(null)
const liveDenied = ref(false)
onMounted(async () => {
  window.setTimeout(() => {
    mounted.value = true
  }, 60)
  try {
    live.value = await http.get('/dashboard/summary')
  } catch {
    liveDenied.value = true
  }
})
onUnmounted(stopPlay)
</script>

<style scoped>
.ver-tag {
  background: var(--sdp-gradient);
  border: none;
  letter-spacing: 0.04em;
}

/* ===== 概览 ===== */
.overview {
  display: grid;
  grid-template-columns: minmax(340px, 1.15fr) minmax(300px, 1fr);
  gap: 14px;
  margin-bottom: 12px;
}
@media (max-width: 1180px) {
  .overview {
    grid-template-columns: 1fr;
  }
}
.ring-card {
  display: flex;
  align-items: center;
  gap: 22px;
}
.ring-wrap {
  position: relative;
  flex: 0 0 132px;
  width: 132px;
  height: 132px;
}
.ring {
  width: 132px;
  height: 132px;
  transform: rotate(-90deg);
}
.ring-track {
  fill: none;
  stroke: rgba(15, 23, 42, 0.07);
  stroke-width: 11;
}
.ring-bar {
  fill: none;
  stroke: #2563eb;
  stroke-width: 11;
  stroke-linecap: round;
  stroke-dasharray: 326.7;
  transition: stroke-dashoffset 1.1s cubic-bezier(0.22, 1, 0.36, 1);
  filter: drop-shadow(0 0 8px rgba(37, 99, 235, 0.55));
}
.ring-center {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
}
.ring-num {
  font-size: 30px;
  font-weight: 700;
  letter-spacing: -0.03em;
  font-variant-numeric: tabular-nums;
  background: linear-gradient(135deg, #1d4ed8, #06b6d4);
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
}
.ring-num span {
  font-size: 14px;
  margin-left: 1px;
}
.ring-label {
  font-size: 11px;
  color: var(--sdp-muted);
  letter-spacing: 0.06em;
}
.ring-side {
  flex: 1;
  min-width: 0;
}
.stat-row {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 8px;
}
.stat {
  padding: 10px 8px;
  border-radius: var(--sdp-radius-sm);
  background: linear-gradient(160deg, #f8fbff, #f1f6fd);
  border: 1px solid var(--sdp-border);
  text-align: center;
}
.stat-num {
  font-size: 21px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  color: var(--sdp-text);
}
.stat-num.done {
  color: #047857;
}
.stat-num.doing {
  color: var(--sdp-primary);
}
.stat-num.planned {
  color: #64748b;
}
.stat-label {
  font-size: 11px;
  color: var(--sdp-muted);
  margin-top: 3px;
}
.legend {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 14px;
  margin-top: 12px;
  font-size: 11px;
  color: var(--sdp-muted);
}
.lg {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}
.dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  flex: 0 0 7px;
  background: #94a3b8;
}
.dot.done {
  background: #10b981;
  box-shadow: 0 0 0 3px rgba(16, 185, 129, 0.16);
}
.dot.doing {
  background: #2563eb;
  box-shadow: 0 0 0 3px rgba(37, 99, 235, 0.18);
  animation: pulse 1.8s ease-in-out infinite;
}
.dot.planned {
  background: #cbd5e1;
  box-shadow: inset 0 0 0 1px rgba(100, 116, 139, 0.5);
}
.dot.commit {
  background: #2563eb;
  box-shadow: 0 0 0 3px rgba(37, 99, 235, 0.16);
}
.dot.candidate {
  background: #94a3b8;
}
.dot.frozen {
  background: #d97706;
  box-shadow: 0 0 0 3px rgba(217, 119, 6, 0.14);
}
.cm-select {
  width: 152px;
}
.cm-chip {
  font-size: 11px;
  padding: 1px 8px;
  border-radius: 999px;
  border: 1px solid transparent;
  white-space: nowrap;
  line-height: 1.6;
}
.cm-chip.commit {
  color: #1d4ed8;
  background: rgba(37, 99, 235, 0.09);
  border-color: rgba(37, 99, 235, 0.26);
}
.cm-chip.candidate {
  color: #475569;
  background: rgba(148, 163, 184, 0.14);
  border-color: rgba(148, 163, 184, 0.3);
}
.cm-chip.frozen {
  color: #b45309;
  background: rgba(245, 158, 11, 0.12);
  border-color: rgba(245, 158, 11, 0.3);
}
.cap-foot .pct.cm-commit {
  color: #1d4ed8;
}
.cap-foot .pct.cm-candidate {
  color: var(--sdp-muted);
  font-weight: 400;
}
.cap-foot .pct.cm-frozen {
  color: #b45309;
}
.trigger-box {
  margin-top: 8px;
  font-size: 12px;
  line-height: 1.7;
  padding: 10px 12px;
  border-radius: var(--sdp-radius-sm);
  color: #b45309;
  background: rgba(245, 158, 11, 0.08);
  border: 1px dashed rgba(245, 158, 11, 0.35);
}
.trigger-label {
  font-weight: 600;
  margin-right: 6px;
}
@keyframes pulse {
  0%,
  100% {
    box-shadow: 0 0 0 3px rgba(37, 99, 235, 0.18);
  }
  50% {
    box-shadow: 0 0 0 6px rgba(37, 99, 235, 0.04);
  }
}

/* ===== 实时规模 ===== */
.live-card {
  display: flex;
  flex-direction: column;
}
.live-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 12px;
}
.live-title {
  font-weight: 600;
  font-size: 14px;
}
.live-hint {
  font-size: 11px;
  color: var(--sdp-muted);
}
.live-grid {
  flex: 1;
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  gap: 8px;
  align-content: center;
}
.live-item {
  padding: 12px 6px;
  border-radius: var(--sdp-radius-sm);
  text-align: center;
  background: rgba(248, 250, 252, 0.85);
  border: 1px dashed rgba(37, 99, 235, 0.18);
  transition: border-color 0.2s ease, box-shadow 0.2s ease, background 0.2s ease;
}
.live-item:hover {
  background: #fff;
  border-color: rgba(37, 99, 235, 0.4);
  box-shadow: var(--sdp-shadow-glow);
}
.live-item.warn .live-num {
  color: #dc2626;
}
.live-num {
  display: block;
  font-size: 20px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  color: var(--sdp-primary);
}
.live-label {
  font-size: 11px;
  color: var(--sdp-muted);
}
.live-empty {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 12px;
  color: var(--sdp-muted);
  border: 1px dashed rgba(100, 116, 139, 0.28);
  border-radius: var(--sdp-radius-sm);
  padding: 16px;
  text-align: center;
}

/* ===== 过滤器 ===== */
.filter-bar {
  padding: 10px 12px;
  background: var(--sdp-surface-glass);
  border: 1px solid var(--sdp-border);
  border-radius: var(--sdp-card-radius);
  backdrop-filter: blur(10px);
  box-shadow: var(--sdp-shadow-1);
}
.module-select {
  width: 220px;
}
.kw {
  width: 240px;
}
.filter-hint {
  font-size: 12px;
  color: var(--sdp-muted);
}

/* ===== 路线图 ===== */
.roadmap {
  position: relative;
  padding-left: 6px;
}
.roadmap::before {
  content: '';
  position: absolute;
  left: 21px;
  top: 12px;
  bottom: 16px;
  width: 2px;
  border-radius: 2px;
  background: linear-gradient(180deg, #10b981 0%, #2563eb 32%, rgba(37, 99, 235, 0.35) 55%, rgba(148, 163, 184, 0.3) 100%);
  opacity: 0.55;
}
.stage {
  position: relative;
  display: grid;
  grid-template-columns: 44px 1fr;
  gap: 12px;
  margin-bottom: 12px;
}
.rail {
  display: flex;
  justify-content: center;
  padding-top: 18px;
}
.node {
  position: relative;
  width: 14px;
  height: 14px;
  border-radius: 50%;
  background: #fff;
  border: 2px solid #cbd5e1;
  z-index: 1;
  transition: border-color 0.2s ease, box-shadow 0.2s ease;
}
.stage.st-done .node {
  border-color: #10b981;
  box-shadow: 0 0 0 4px rgba(16, 185, 129, 0.14);
}
.stage.st-doing .node {
  border-color: #2563eb;
  box-shadow: 0 0 0 4px rgba(37, 99, 235, 0.16);
}
.stage.st-doing .node i {
  position: absolute;
  inset: -5px;
  border-radius: 50%;
  border: 1px solid rgba(37, 99, 235, 0.5);
  animation: ripple 2s ease-out infinite;
}
@keyframes ripple {
  0% {
    transform: scale(0.7);
    opacity: 0.9;
  }
  100% {
    transform: scale(1.9);
    opacity: 0;
  }
}
.stage.active .stage-body {
  border-color: rgba(37, 99, 235, 0.4);
  box-shadow: var(--sdp-shadow-glow);
}
.stage-body {
  cursor: pointer;
  padding: 14px 16px;
  transition: border-color 0.2s ease, box-shadow 0.2s ease;
}
.stage-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}
.stage-title {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  min-width: 0;
}
.stage-name {
  font-size: 15px;
  font-weight: 600;
  letter-spacing: 0.01em;
}
.chip {
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 999px;
  color: var(--sdp-muted);
  background: rgba(148, 163, 184, 0.14);
  border: 1px solid rgba(148, 163, 184, 0.2);
  white-space: nowrap;
}
.chip.mono {
  font-size: 11px;
}
.stage-right {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: 0 0 auto;
}
.stage-count {
  font-size: 12px;
  color: var(--sdp-muted);
  font-variant-numeric: tabular-nums;
}
.arrow {
  font-size: 13px;
  color: var(--sdp-muted);
  padding: 4px;
  border-radius: 6px;
  transition: transform 0.22s ease, background 0.18s ease, color 0.18s ease;
}
.arrow:hover {
  background: var(--sdp-primary-soft);
  color: var(--sdp-primary);
}
.arrow.open {
  transform: rotate(90deg);
}
.stage-goal {
  margin-top: 6px;
  font-size: 12px;
  color: var(--sdp-text-sub);
  line-height: 1.6;
}
.stage-progress {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-top: 10px;
}
.bar {
  position: relative;
  flex: 1;
  height: 6px;
  border-radius: 999px;
  background: rgba(15, 23, 42, 0.07);
  overflow: hidden;
}
.bar i {
  display: block;
  height: 100%;
  border-radius: 999px;
  background: var(--sdp-gradient);
  box-shadow: 0 0 12px -2px rgba(37, 99, 235, 0.8);
  transition: width 1s cubic-bezier(0.22, 1, 0.36, 1);
}
.stage-progress .pct {
  font-size: 12px;
  font-weight: 600;
  color: var(--sdp-primary);
  font-variant-numeric: tabular-nums;
  min-width: 34px;
  text-align: right;
}
.stage-caps {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px dashed rgba(15, 23, 42, 0.08);
}
.cap-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 5px 11px;
  font-size: 12px;
  border-radius: 999px;
  background: #fff;
  border: 1px solid var(--sdp-border-strong);
  cursor: pointer;
  transition: transform 0.16s ease, box-shadow 0.18s ease, border-color 0.18s ease;
}
.cap-chip:hover {
  transform: translateY(-1px);
  border-color: rgba(37, 99, 235, 0.4);
  box-shadow: var(--sdp-shadow-glow);
}
.cap-chip.st-done {
  border-color: rgba(16, 185, 129, 0.35);
  background: rgba(236, 253, 245, 0.75);
}
.cap-chip.st-done .dot {
  background: #10b981;
}
.cap-chip.st-doing {
  border-color: rgba(37, 99, 235, 0.35);
  background: rgba(239, 246, 255, 0.85);
}
.cap-chip.st-doing .dot {
  background: #2563eb;
}
.cap-chip.st-planned {
  border-style: dashed;
  color: var(--sdp-muted);
  background: rgba(248, 250, 252, 0.9);
}
.cap-chip.st-planned .dot {
  background: #cbd5e1;
}
.stage-criteria {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 10px;
}
.crit-label {
  font-size: 11px;
  color: var(--sdp-muted);
  letter-spacing: 0.04em;
}
.crit {
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 6px;
  color: #1d4ed8;
  background: rgba(37, 99, 235, 0.08);
}

/* ===== 能力地图 ===== */
.capmap {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.lane {
  padding: 14px 16px;
}
.lane-head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
}
.lane-icon {
  width: 34px;
  height: 34px;
  border-radius: 10px;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 16px;
  color: #fff;
  background: var(--sdp-gradient);
  box-shadow: 0 8px 18px -10px rgba(37, 99, 235, 0.9), inset 0 1px 0 rgba(255, 255, 255, 0.3);
}
.lane-icon[data-tone='cyan'] {
  background: linear-gradient(135deg, #0891b2, #22d3ee);
}
.lane-icon[data-tone='violet'] {
  background: linear-gradient(135deg, #6d28d9, #a78bfa);
}
.lane-icon[data-tone='green'] {
  background: linear-gradient(135deg, #047857, #34d399);
}
.lane-icon[data-tone='amber'] {
  background: linear-gradient(135deg, #b45309, #fbbf24);
}
.lane-icon[data-tone='indigo'] {
  background: linear-gradient(135deg, #4338ca, #818cf8);
}
.lane-icon[data-tone='teal'] {
  background: linear-gradient(135deg, #0f766e, #2dd4bf);
}
.lane-icon[data-tone='pink'] {
  background: linear-gradient(135deg, #be185d, #f472b6);
}
.lane-icon[data-tone='purple'] {
  background: linear-gradient(135deg, #7e22ce, #c084fc);
}
.lane-icon[data-tone='orange'] {
  background: linear-gradient(135deg, #c2410c, #fb923c);
}
.lane-icon[data-tone='slate'] {
  background: linear-gradient(135deg, #334155, #94a3b8);
}
.lane-titles {
  min-width: 0;
  flex: 1;
}
.lane-name {
  font-size: 14px;
  font-weight: 600;
}
.lane-sub {
  font-size: 11px;
  color: var(--sdp-muted);
  margin-top: 2px;
}
.lane-stats {
  display: flex;
  gap: 6px;
  flex: 0 0 auto;
}
.mini {
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 999px;
  white-space: nowrap;
}
.mini.done {
  color: #047857;
  background: rgba(16, 185, 129, 0.12);
}
.mini.doing {
  color: #1d4ed8;
  background: rgba(37, 99, 235, 0.1);
}
.mini.planned {
  color: #64748b;
  background: rgba(148, 163, 184, 0.16);
}
.cap-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(268px, 1fr));
  gap: 10px;
}
.cap {
  position: relative;
  padding: 12px 13px 11px;
  border-radius: var(--sdp-radius-sm);
  background: linear-gradient(160deg, #ffffff, #f9fbff);
  border: 1px solid var(--sdp-border);
  cursor: pointer;
  overflow: hidden;
  transition: transform 0.18s ease, box-shadow 0.2s ease, border-color 0.2s ease, opacity 0.2s ease;
}
.cap::before {
  content: '';
  position: absolute;
  left: 0;
  top: 0;
  bottom: 0;
  width: 3px;
  background: #cbd5e1;
}
.cap.st-done::before {
  background: linear-gradient(180deg, #34d399, #059669);
}
.cap.st-doing::before {
  background: linear-gradient(180deg, #60a5fa, #2563eb);
}
.cap.st-planned {
  border-style: dashed;
  background: linear-gradient(160deg, #fdfefe, #f7f9fc);
}
.cap:hover {
  transform: translateY(-2px);
  border-color: rgba(37, 99, 235, 0.32);
  box-shadow: var(--sdp-shadow-glow);
}
.cap.dep-active {
  border-color: rgba(37, 99, 235, 0.5);
  box-shadow: 0 0 0 1px rgba(37, 99, 235, 0.25), var(--sdp-shadow-glow);
}
.cap.dep-dim {
  opacity: 0.5;
}
.cap-top {
  display: flex;
  align-items: center;
  gap: 7px;
}
.cap-name {
  flex: 1;
  min-width: 0;
  font-size: 13px;
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.cap-desc {
  margin-top: 6px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--sdp-muted);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.cap-foot {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 9px;
  padding-top: 8px;
  border-top: 1px dashed rgba(15, 23, 42, 0.07);
}
.cap-foot .fr {
  font-size: 11px;
  color: var(--sdp-muted);
}
.mini-bar {
  flex: 1;
  height: 4px;
  border-radius: 999px;
  background: rgba(15, 23, 42, 0.07);
  overflow: hidden;
}
.mini-bar i {
  display: block;
  height: 100%;
  border-radius: 999px;
  background: var(--sdp-gradient);
  transition: width 0.9s cubic-bezier(0.22, 1, 0.36, 1);
}
.cap-foot .pct {
  font-size: 11px;
  font-weight: 600;
  color: var(--sdp-primary);
  font-variant-numeric: tabular-nums;
}
.cap-foot .pct.planned {
  color: var(--sdp-muted);
  font-weight: 400;
}

/* ===== 详情抽屉 ===== */
.detail {
  flex: 1;
  padding: 20px 22px;
  display: flex;
  flex-direction: column;
  gap: 18px;
  padding: 4px 2px 8px;
}
.detail-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  padding-bottom: 14px;
  border-bottom: 1px solid var(--sdp-border);
}
.detail-name {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 17px;
  font-weight: 600;
}
.detail-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 8px;
}
.close {
  cursor: pointer;
  font-size: 16px;
  color: var(--sdp-muted);
  padding: 6px;
  border-radius: 8px;
}
.close:hover {
  background: var(--sdp-primary-soft);
  color: var(--sdp-primary);
}
.detail-progress {
  display: flex;
  align-items: center;
  gap: 10px;
}
.detail-progress .pct {
  font-size: 12px;
  font-weight: 600;
  color: var(--sdp-primary);
  min-width: 40px;
  text-align: right;
}
.sec-title {
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.06em;
  color: var(--sdp-muted);
  margin-bottom: 8px;
}
.sec-text {
  margin: 0;
  font-size: 13px;
  line-height: 1.75;
  color: var(--sdp-text-sub);
}
.points {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.points li {
  display: flex;
  gap: 8px;
  font-size: 13px;
  line-height: 1.6;
  color: var(--sdp-text-sub);
  padding: 8px 10px;
  border-radius: 8px;
  background: rgba(248, 250, 252, 0.85);
  border: 1px solid var(--sdp-border);
}
.pt {
  margin-top: 2px;
  color: #10b981;
  font-size: 14px;
  flex: 0 0 14px;
}
.pt.planned {
  color: #94a3b8;
}
.dep-list {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.dep-chip {
  font-size: 12px;
  padding: 5px 11px;
  border-radius: 999px;
  cursor: pointer;
  border: 1px solid var(--sdp-border-strong);
  background: #fff;
  transition: border-color 0.18s ease, box-shadow 0.18s ease;
}
.dep-chip:hover {
  border-color: rgba(37, 99, 235, 0.42);
  box-shadow: var(--sdp-shadow-glow);
}
.dep-chip.st-done {
  color: #047857;
  border-color: rgba(16, 185, 129, 0.35);
}
.dep-chip.st-doing {
  color: #1d4ed8;
  border-color: rgba(37, 99, 235, 0.35);
}
.dep-chip.st-planned {
  color: var(--sdp-muted);
  border-style: dashed;
}
.api {
  font-size: 12px;
  padding: 10px 12px;
  border-radius: var(--sdp-radius-sm);
  background: linear-gradient(160deg, #0b1220, #111c33);
  color: #cbd5e1;
  border: 1px solid rgba(96, 165, 250, 0.18);
  word-break: break-all;
}
.crit-box {
  font-size: 12px;
  line-height: 1.7;
  padding: 10px 12px;
  border-radius: var(--sdp-radius-sm);
  color: #1d4ed8;
  background: rgba(37, 99, 235, 0.07);
  border: 1px dashed rgba(37, 99, 235, 0.25);
}
.detail-foot {
  margin-top: auto;
  padding-top: 14px;
  border-top: 1px solid var(--sdp-border);
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 12px;
}
</style>
