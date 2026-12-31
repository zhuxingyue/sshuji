<template>
  <div class="page">
    <SdPageHeader title="DAG 编排" subtitle="任务依赖可视化 · 分层拓扑 · 流程图连线与环路校验">
      <template #actions>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </template>
    </SdPageHeader>

    <SdStateView :loading="loading && !dag" :error="!!error" :error-text="error" @retry="load">
      <template v-if="dag">
        <div class="metric-grid">
          <div class="metric-card" data-tone="blue">
            <div class="label">任务总数</div>
            <div class="value">{{ dag.total ?? 0 }}</div>
            <div class="extra">启用 {{ dag.enabled ?? 0 }} 个</div>
          </div>
          <div class="metric-card" data-tone="cyan">
            <div class="label">依赖关系</div>
            <div class="value">{{ dag.edges?.length || 0 }}</div>
            <div class="extra">跨任务依赖连线</div>
          </div>
          <div class="metric-card" data-tone="green">
            <div class="label">拓扑层级</div>
            <div class="value">{{ layout.cols.length }}</div>
            <div class="extra">按依赖关系自动分层</div>
          </div>
          <div class="metric-card" data-tone="amber">
            <div class="label">孤立任务</div>
            <div class="value">{{ isolatedCount }}</div>
            <div class="extra">无上游依赖的根任务</div>
          </div>
        </div>

        <div class="page-card" style="margin-top: 12px">
          <div class="toolbar">
            <div class="legend">
              <span class="legend-item"><i class="line line-default" />依赖连线（上游 → 下游）</span>
              <span class="legend-item"><i class="line line-in" />指向本任务（上游）</span>
              <span class="legend-item"><i class="line line-out" />本任务指向（下游）</span>
            </div>
            <div class="spacer" />
            <div class="zoom-ctrl">
              <el-button size="small" :icon="ZoomOut" circle title="缩小" @click="zoomOut" />
              <span class="zoom-val">{{ Math.round(scale * 100) }}%</span>
              <el-button size="small" :icon="ZoomIn" circle title="放大" @click="zoomIn" />
              <el-button size="small" @click="zoomReset">100%</el-button>
              <el-button size="small" :icon="FullScreen" @click="fitView">适应</el-button>
            </div>
            <el-button link type="primary" @click="$router.push('/jobs')">返回任务列表</el-button>
          </div>

          <template v-if="layout.cols.length">
            <div ref="wrapRef" class="dag-wrap" @wheel="onWheel">
              <div class="dag-stage" :style="stageStyle">
                <div class="dag-canvas" :style="canvasStyle" @click="selectedId = ''">
                  <div
                    v-for="c in layout.cols"
                    :key="c.level"
                    class="dag-band"
                    :style="{
                      left: c.bandX + 'px',
                      top: c.bandTop + 'px',
                      width: NODE_W + 28 + 'px',
                      height: c.bandH + 'px',
                    }"
                  >
                    <span class="dag-band-title">第 {{ c.level + 1 }} 层</span>
                  </div>

                  <svg class="dag-edges" :width="layout.width" :height="layout.height">
                    <defs>
                      <marker
                        id="dag-arrow"
                        viewBox="0 0 10 10"
                        refX="9"
                        refY="5"
                        markerWidth="7"
                        markerHeight="7"
                        orient="auto-start-reverse"
                      >
                        <path d="M 0 0 L 10 5 L 0 10 z" fill="#94a3b8" />
                      </marker>
                      <marker
                        id="dag-arrow-in"
                        viewBox="0 0 10 10"
                        refX="9"
                        refY="5"
                        markerWidth="7"
                        markerHeight="7"
                        orient="auto-start-reverse"
                      >
                        <path d="M 0 0 L 10 5 L 0 10 z" fill="#f59e0b" />
                      </marker>
                      <marker
                        id="dag-arrow-out"
                        viewBox="0 0 10 10"
                        refX="9"
                        refY="5"
                        markerWidth="7"
                        markerHeight="7"
                        orient="auto-start-reverse"
                      >
                        <path d="M 0 0 L 10 5 L 0 10 z" fill="#2563eb" />
                      </marker>
                      <marker
                        id="dag-arrow-chain"
                        viewBox="0 0 10 10"
                        refX="9"
                        refY="5"
                        markerWidth="7"
                        markerHeight="7"
                        orient="auto-start-reverse"
                      >
                        <path d="M 0 0 L 10 5 L 0 10 z" fill="#60a5fa" />
                      </marker>
                    </defs>
                    <path
                      v-for="e in edgeList"
                      :key="e.id"
                      :d="e.d"
                      class="dag-edge"
                      :class="edgeClass(e)"
                      :marker-end="edgeMarker(e)"
                    />
                  </svg>

                  <div
                    v-for="node in dag.nodes"
                    :key="node.jobId"
                    class="dag-node"
                    :class="nodeClass(node)"
                    :style="{
                      left: layout.pos.get(node.jobId)?.x + 'px',
                      top: layout.pos.get(node.jobId)?.y + 'px',
                      width: NODE_W + 'px',
                      height: NODE_H + 'px',
                    }"
                    @mouseenter="hoverId = node.jobId"
                    @mouseleave="hoverId = ''"
                    @click.stop="toggleSelect(node)"
                  >
                    <div class="node-head">
                      <span class="node-name" :title="node.jobName">{{ node.jobName || node.jobId }}</span>
                      <el-tag size="small" :type="node.jobStatus === '启用' ? 'success' : 'info'">
                        {{ node.jobStatus }}
                      </el-tag>
                    </div>
                    <div class="mono node-id">{{ node.jobId }}</div>
                    <div class="node-line">
                      <span class="cron-chip mono" :title="node.cronExpr">{{ cronText(node.cronExpr) }}</span>
                    </div>
                    <div class="node-line demand-line">
                      <span class="muted">需求：</span>{{ node.demandName || node.demandId || '-' }}
                    </div>
                    <div class="node-foot">
                      <el-tag
                        v-if="node.lastExecStatus"
                        size="small"
                        :type="execTag(node.lastExecStatus)"
                        effect="plain"
                        :title="node.lastExecTime || ''"
                      >
                        最近：{{ node.lastExecStatus }}
                      </el-tag>
                      <span v-else class="muted small">未执行</span>
                      <span class="node-actions" @click.stop>
                        <el-button v-if="canEdit(node)" link type="primary" size="small" @click="openDeps(node)">
                          编辑依赖
                        </el-button>
                        <el-button link type="primary" size="small" @click="$router.push(`/jobs/${node.jobId}`)">
                          详情
                        </el-button>
                      </span>
                    </div>
                  </div>
                </div>
              </div>
            </div>
            <div class="hint muted">悬停或点击任务卡片可高亮其上下游链路，点击空白处取消选中；按住 Ctrl / ⌘ 滚动可缩放画布</div>
          </template>
          <el-empty v-else description="暂无任务，需求审核通过后可创建采集任务" :image-size="80" />

          <template v-if="dag.edges?.length">
            <div class="section-title">依赖边明细</div>
            <el-table :data="dag.edges" size="small" stripe max-height="300">
              <el-table-column prop="id" label="edge_id" width="220">
                <template #default="{ row }"><span class="mono">{{ row.id }}</span></template>
              </el-table-column>
              <el-table-column label="上游任务" min-width="180" show-overflow-tooltip>
                <template #default="{ row }">
                  {{ row.fromName || row.from }} <span class="mono muted">{{ row.from }}</span>
                </template>
              </el-table-column>
              <el-table-column label="下游任务" min-width="180" show-overflow-tooltip>
                <template #default="{ row }">
                  {{ row.toName || row.to }} <span class="mono muted">{{ row.to }}</span>
                </template>
              </el-table-column>
            </el-table>
          </template>
        </div>
      </template>
    </SdStateView>

    <el-dialog v-model="depDialog" title="编辑任务依赖" width="620px">
      <el-form label-width="90px">
        <el-form-item label="当前任务">
          <div>
            <div>{{ current?.jobName }} <span class="mono muted">{{ current?.jobId }}</span></div>
          </div>
        </el-form-item>
        <el-form-item label="上游依赖">
          <el-select
            v-model="depSelected"
            multiple
            filterable
            placeholder="选择本任务执行前需完成的上游任务"
            style="width: 100%"
          >
            <el-option
              v-for="n in otherNodes"
              :key="n.jobId"
              :label="`${n.jobName}（${n.jobId}）`"
              :value="n.jobId"
            />
          </el-select>
        </el-form-item>
        <div class="muted dep-tip">保存时后端会校验：依赖任务必须存在、不得依赖自身、不得形成环路与间接循环。</div>
      </el-form>
      <template #footer>
        <el-button @click="depDialog = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveDeps">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { FullScreen, Refresh, ZoomIn, ZoomOut } from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import SdStateView from '@/components/SdStateView.vue'
import { http } from '@/utils/request'
import { useUserStore } from '@/stores/user'

/* 画布几何参数（节点固定尺寸，保证连线锚点稳定） */
const NODE_W = 264
const NODE_H = 152
const GAP_X = 96
const GAP_Y = 26
const PAD_X = 36
/* 顶部预留层级标题带的空间，避免「第 N 层」被节点卡片遮挡 */
const PAD_Y = 56

const user = useUserStore()
const loading = ref(false)
const error = ref('')
const dag = ref<any>(null)

const depDialog = ref(false)
const saving = ref(false)
const current = ref<any>(null)
const depSelected = ref<string[]>([])

const hoverId = ref('')
const selectedId = ref('')
const focusId = computed(() => hoverId.value || selectedId.value)

const scale = ref(1)
const wrapRef = ref<HTMLElement | null>(null)
let fitted = false

const nodeMap = computed(() => {
  const map: Record<string, any> = {}
  for (const n of dag.value?.nodes || []) map[n.jobId] = n
  return map
})

const otherNodes = computed(() =>
  (dag.value?.nodes || []).filter((n: any) => n.jobId !== current.value?.jobId)
)

const isolatedCount = computed(() =>
  (dag.value?.nodes || []).filter((n: any) => !(n.dependsOn && n.dependsOn.length)).length
)

/**
 * 分层布局：按依赖关系计算拓扑层级（上游在左、下游在右），
 * 同层内按上游节点的平均纵坐标排序（重心法），减少连线交叉。
 */
const layout = computed(() => {
  const nodes: any[] = dag.value?.nodes || []
  const byId = new Map<string, any>(nodes.map((n) => [n.jobId, n]))
  const orderOf = new Map<string, number>(nodes.map((n, i) => [n.jobId, i]))
  const level = new Map<string, number>()
  const visiting = new Set<string>()
  const compute = (id: string, depth: number): number => {
    if (level.has(id)) return level.get(id) as number
    if (visiting.has(id) || depth > 30) return 0
    visiting.add(id)
    const n = byId.get(id)
    const deps: string[] = (n?.dependsOn || []).filter((d: string) => byId.has(d))
    let lv = 0
    for (const d of deps) lv = Math.max(lv, compute(d, depth + 1) + 1)
    visiting.delete(id)
    level.set(id, lv)
    return lv
  }
  for (const n of nodes) compute(n.jobId, 0)

  const maxLv = nodes.length ? Math.max(...nodes.map((n) => level.get(n.jobId) || 0)) : -1
  const groups: any[][] = Array.from({ length: Math.max(maxLv + 1, 0) }, () => [])
  for (const n of nodes) groups[level.get(n.jobId) || 0].push(n)

  for (let lv = 1; lv <= maxLv; lv++) {
    const prevIndex = new Map(groups[lv - 1].map((n, i) => [n.jobId, i]))
    const weight = (n: any) => {
      const ps = (n.dependsOn || [])
        .map((d: string) => prevIndex.get(d))
        .filter((v: number | undefined): v is number => v !== undefined)
      return ps.length ? ps.reduce((s: number, v: number) => s + v, 0) / ps.length : Number.MAX_SAFE_INTEGER
    }
    groups[lv] = [...groups[lv]].sort(
      (a, b) => weight(a) - weight(b) || (orderOf.get(a.jobId) as number) - (orderOf.get(b.jobId) as number)
    )
  }

  const pos = new Map<string, { x: number; y: number }>()
  const cols: { level: number; x: number; bandX: number; bandTop: number; bandH: number; count: number }[] = []
  let maxBottom = 0
  for (let lv = 0; lv <= maxLv; lv++) {
    const x = PAD_X + lv * (NODE_W + GAP_X)
    let y = PAD_Y
    for (const n of groups[lv]) {
      pos.set(n.jobId, { x, y })
      y += NODE_H + GAP_Y
    }
    const bottom = y - GAP_Y
    if (groups[lv].length) maxBottom = Math.max(maxBottom, bottom)
    const bandTop = 14
    const bandH = groups[lv].length ? bottom + 14 - bandTop : 40
    cols.push({ level: lv, x, bandX: x - 14, bandTop, bandH, count: groups[lv].length })
  }
  const width = maxLv < 0 ? 0 : PAD_X * 2 + (maxLv + 1) * NODE_W + maxLv * GAP_X
  const height = maxBottom ? maxBottom + 28 : 0
  return { pos, cols, width, height }
})

/** 依赖边：从上游卡片右侧中点以三次贝塞尔曲线连到下游卡片左侧中点 */
const edgeList = computed(() => {
  const pos = layout.value.pos
  const list: { id: string; from: string; to: string; d: string }[] = []
  for (const e of dag.value?.edges || []) {
    const s = pos.get(e.from)
    const t = pos.get(e.to)
    if (!s || !t) continue
    const sx = s.x + NODE_W
    const sy = s.y + NODE_H / 2
    const tx = t.x
    const ty = t.y + NODE_H / 2
    const c = Math.max(42, Math.abs(tx - sx) * 0.5)
    list.push({
      id: e.id,
      from: e.from,
      to: e.to,
      d: `M ${sx} ${sy} C ${sx + c} ${sy}, ${tx - c} ${ty}, ${tx} ${ty}`,
    })
  }
  return list
})

/** 高亮关系：聚焦节点的直接上游边、直接下游边及整条上下游链路 */
const relation = computed(() => {
  const f = focusId.value
  const ancestor = new Set<string>()
  const descendant = new Set<string>()
  const inEdges = new Set<string>()
  const outEdges = new Set<string>()
  if (!f || !dag.value) {
    return { focus: '', ancestor, descendant, inEdges, outEdges, ancestorPlus: new Set<string>(), descendantPlus: new Set<string>() }
  }
  const edges: any[] = dag.value.edges || []
  for (const e of edges) {
    if (e.to === f) inEdges.add(e.id)
    if (e.from === f) outEdges.add(e.id)
  }
  const collect = (direction: 'up' | 'down') => {
    const found = new Set<string>()
    const seen = new Set<string>([f])
    let frontier: string[] = [f]
    while (frontier.length) {
      const next: string[] = []
      for (const id of frontier) {
        for (const e of edges) {
          const cur = direction === 'up' ? e.to : e.from
          const nxt = direction === 'up' ? e.from : e.to
          if (cur === id && !seen.has(nxt)) {
            seen.add(nxt)
            found.add(nxt)
            next.push(nxt)
          }
        }
      }
      frontier = next
    }
    return found
  }
  const up = collect('up')
  const down = collect('down')
  up.forEach((id) => ancestor.add(id))
  down.forEach((id) => descendant.add(id))
  return {
    focus: f,
    ancestor,
    descendant,
    inEdges,
    outEdges,
    ancestorPlus: new Set([...up, f]),
    descendantPlus: new Set([...down, f]),
  }
})

const hasInSet = computed(() => new Set<string>((dag.value?.edges || []).map((e: any) => e.to)))
const hasOutSet = computed(() => new Set<string>((dag.value?.edges || []).map((e: any) => e.from)))

function edgeClass(e: { id: string; from: string; to: string }) {
  const r = relation.value
  if (!r.focus) return ''
  if (r.inEdges.has(e.id)) return 'edge-in'
  if (r.outEdges.has(e.id)) return 'edge-out'
  const inChain =
    (r.ancestorPlus.has(e.from) && r.ancestorPlus.has(e.to)) ||
    (r.descendantPlus.has(e.from) && r.descendantPlus.has(e.to))
  return inChain ? 'edge-chain' : 'edge-dim'
}

function edgeMarker(e: { id: string; from: string; to: string }) {
  const cls = edgeClass(e)
  if (cls === 'edge-in') return 'url(#dag-arrow-in)'
  if (cls === 'edge-out') return 'url(#dag-arrow-out)'
  if (cls === 'edge-chain') return 'url(#dag-arrow-chain)'
  return 'url(#dag-arrow)'
}

function nodeClass(node: any) {
  const r = relation.value
  const related = !!r.focus && (r.ancestor.has(node.jobId) || r.descendant.has(node.jobId))
  return {
    'node-disabled': node.jobStatus !== '启用',
    'node-focus': r.focus === node.jobId,
    'node-related': related,
    'node-dim': !!r.focus && r.focus !== node.jobId && !related,
    'has-in': hasInSet.value.has(node.jobId),
    'has-out': hasOutSet.value.has(node.jobId),
  }
}

function toggleSelect(node: any) {
  selectedId.value = selectedId.value === node.jobId ? '' : node.jobId
}

const MIN_SCALE = 0.45
const MAX_SCALE = 1.6
function setScale(v: number) {
  scale.value = Math.min(MAX_SCALE, Math.max(MIN_SCALE, Number(v.toFixed(2))))
}
function zoomIn() {
  setScale(scale.value + 0.1)
}
function zoomOut() {
  setScale(scale.value - 0.1)
}
function zoomReset() {
  setScale(1)
}
function fitView() {
  const el = wrapRef.value
  if (!el || !layout.value.width) return
  const avail = el.clientWidth - 4
  setScale(Math.min(1, avail / layout.value.width))
}
function onWheel(e: WheelEvent) {
  if (!e.ctrlKey && !e.metaKey) return
  e.preventDefault()
  setScale(scale.value + (e.deltaY < 0 ? 0.1 : -0.1))
}

const stageStyle = computed(() => ({
  width: `${layout.value.width * scale.value}px`,
  height: `${Math.max(layout.value.height, 1) * scale.value}px`,
}))
const canvasStyle = computed(() => ({
  width: `${layout.value.width}px`,
  height: `${layout.value.height}px`,
  transform: `scale(${scale.value})`,
}))

/** 将 Quartz 6 段表达式中的「每日定时」转成可读文本，其余保持原样 */
function cronText(expr: string) {
  if (!expr) return '-'
  const p = expr.trim().split(/\s+/)
  const isNum = (s: string) => /^\d+$/.test(s)
  if (
    p.length === 6 &&
    isNum(p[0]) &&
    isNum(p[1]) &&
    isNum(p[2]) &&
    p[3] === '*' &&
    p[4] === '*' &&
    (p[5] === '?' || p[5] === '*')
  ) {
    return `每日 ${p[2].padStart(2, '0')}:${p[1].padStart(2, '0')}`
  }
  if (
    p.length === 5 &&
    isNum(p[0]) &&
    isNum(p[1]) &&
    p[2] === '*' &&
    p[3] === '*' &&
    (p[4] === '?' || p[4] === '*')
  ) {
    return `每日 ${p[1].padStart(2, '0')}:${p[0].padStart(2, '0')}`
  }
  return expr
}

function jobName(jobId: string) {
  return nodeMap.value[jobId]?.jobName || jobId
}

function execTag(status: string) {
  if (status === '成功') return 'success'
  if (status === '失败' || status === '超时') return 'danger'
  if (status === '跳过') return 'info'
  return 'warning'
}

function canEdit(node: any) {
  return user.hasPerm('job:config') && user.canOperateOwner(node.ownerId)
}

function openDeps(node: any) {
  current.value = node
  depSelected.value = [...(node.dependsOn || [])]
  depDialog.value = true
}

async function saveDeps() {
  if (!current.value) return
  saving.value = true
  try {
    await http.put(`/jobs/${current.value.jobId}/dependencies`, { dependsOn: depSelected.value })
    ElMessage.success('依赖已保存')
    depDialog.value = false
    await load()
  } finally {
    saving.value = false
  }
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    dag.value = await http.get('/jobs/dag')
    await nextTick()
    if (!fitted) {
      fitted = true
      fitView()
    }
  } catch (e: any) {
    error.value = e?.message || '加载失败'
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.small {
  font-size: 12px;
}

/* 工具栏：图例 + 缩放 */
.legend {
  display: flex;
  flex-wrap: wrap;
  gap: 14px;
  align-items: center;
  font-size: 12px;
  color: var(--sdp-muted);
}
.legend-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.line {
  display: inline-block;
  width: 22px;
  height: 0;
  border-top: 2px solid #94a3b8;
  position: relative;
}
.line::after {
  content: '';
  position: absolute;
  right: -1px;
  top: -4px;
  border-left: 5px solid #94a3b8;
  border-top: 3px solid transparent;
  border-bottom: 3px solid transparent;
}
.line-in {
  border-top-color: #f59e0b;
}
.line-in::after {
  border-left-color: #f59e0b;
}
.line-out {
  border-top-color: #2563eb;
}
.line-out::after {
  border-left-color: #2563eb;
}
.zoom-ctrl {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.zoom-val {
  min-width: 42px;
  text-align: center;
  font-size: 12px;
  font-variant-numeric: tabular-nums;
  color: var(--sdp-text-sub);
}

/* 画布与缩放容器 */
.dag-wrap {
  position: relative;
  overflow: auto;
  max-height: 640px;
  min-height: 260px;
  border: 1px solid var(--sdp-border);
  border-radius: var(--sdp-radius-sm);
  background: #f8fafd;
}
.dag-stage {
  position: relative;
  transition: width 0.15s ease, height 0.15s ease;
}
.dag-canvas {
  position: absolute;
  top: 0;
  left: 0;
  transform-origin: top left;
  background-image: radial-gradient(rgba(15, 23, 42, 0.08) 1px, transparent 1px);
  background-size: 20px 20px;
}

/* 层级背景带 */
.dag-band {
  position: absolute;
  pointer-events: none;
  border: 1px dashed rgba(15, 23, 42, 0.12);
  border-radius: var(--sdp-radius-sm);
  background: linear-gradient(180deg, rgba(37, 99, 235, 0.045), rgba(6, 182, 212, 0.02));
}
.dag-band-title {
  position: absolute;
  top: 5px;
  left: 10px;
  padding: 1px 8px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.85);
  border: 1px solid var(--sdp-border);
  font-size: 11px;
  font-weight: 600;
  line-height: 18px;
  letter-spacing: 0.03em;
  color: var(--sdp-text-sub);
  white-space: nowrap;
}

/* 连线层 */
.dag-edges {
  position: absolute;
  top: 0;
  left: 0;
  pointer-events: none;
  overflow: visible;
}
.dag-edge {
  fill: none;
  stroke: #94a3b8;
  stroke-width: 1.6;
  opacity: 0.85;
  transition: stroke 0.18s ease, opacity 0.18s ease, stroke-width 0.18s ease;
}
.edge-in {
  stroke: #f59e0b;
  stroke-width: 2.4;
  opacity: 1;
}
.edge-out {
  stroke: #2563eb;
  stroke-width: 2.4;
  opacity: 1;
}
.edge-chain {
  stroke: #60a5fa;
  stroke-width: 2;
  opacity: 0.9;
}
.edge-dim {
  opacity: 0.14;
}

/* 任务节点卡片 */
.dag-node {
  position: absolute;
  display: flex;
  flex-direction: column;
  background: var(--sdp-surface);
  border: 1px solid var(--sdp-border);
  border-radius: var(--sdp-radius-sm);
  padding: 10px 12px;
  box-shadow: var(--sdp-shadow-1);
  cursor: pointer;
  overflow: hidden;
  transition: border-color 0.18s ease, box-shadow 0.18s ease, opacity 0.18s ease, transform 0.18s ease;
}
.dag-node:hover {
  border-color: rgba(37, 99, 235, 0.35);
  box-shadow: var(--sdp-shadow-glow);
}
.node-disabled {
  opacity: 0.72;
  background: linear-gradient(180deg, #ffffff 0%, #f8fafc 100%);
}
.node-focus {
  border-color: var(--sdp-primary);
  box-shadow: 0 0 0 2px rgba(37, 99, 235, 0.18), var(--sdp-shadow-2);
}
.node-related {
  border-color: rgba(96, 165, 250, 0.6);
}
.node-dim {
  opacity: 0.32;
}

/* 上下游端口圆点 */
.has-in::before,
.has-out::after {
  content: '';
  position: absolute;
  top: 50%;
  width: 8px;
  height: 8px;
  margin-top: -4px;
  border-radius: 50%;
  background: var(--sdp-surface);
  border: 2px solid #94a3b8;
  box-sizing: border-box;
}
.has-in::before {
  left: -5px;
}
.has-out::after {
  right: -5px;
  border-color: var(--sdp-primary);
}
.node-focus.has-in::before {
  border-color: #f59e0b;
}
.node-focus.has-out::after {
  border-color: var(--sdp-primary);
  background: var(--sdp-primary);
}

.node-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 6px;
  flex: 0 0 auto;
}
.node-name {
  font-weight: 600;
  font-size: 13px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.node-id {
  color: var(--sdp-muted);
  margin-top: 2px;
  flex: 0 0 auto;
}
.node-line {
  font-size: 12px;
  margin-top: 5px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  flex: 0 0 auto;
}
.cron-chip {
  display: inline-block;
  padding: 1px 6px;
  border-radius: 5px;
  background: rgba(37, 99, 235, 0.07);
  color: #1d4ed8;
}
.demand-line {
  color: var(--sdp-text-sub);
}
.node-foot {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 4px;
  margin-top: auto;
  padding-top: 4px;
}
.node-actions {
  display: inline-flex;
  gap: 2px;
  flex: 0 0 auto;
}
.node-actions :deep(.el-button + .el-button) {
  margin-left: 4px;
}

.hint {
  margin-top: 8px;
  font-size: 12px;
}
.section-title {
  margin: 16px 0 8px;
  font-size: 13px;
  font-weight: 600;
  color: var(--sdp-text-sub);
}
.dep-tip {
  font-size: 12px;
  padding-left: 90px;
}
</style>
