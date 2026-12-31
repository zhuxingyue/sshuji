<template>
  <div class="page">
    <SdPageHeader title="元数据与血缘" subtitle="元数据资产检索 · 字段级血缘图谱 · 上下游影响分析">
      <template #actions>
        <el-input v-model="syncDemandId" placeholder="demand_id（留空同步全部）" clearable style="width: 230px" />
        <el-button
          v-if="user.hasPerm('lineage:manage')"
          type="primary"
          :icon="Refresh"
          :loading="syncing"
          @click="syncLineage"
        >
          同步元数据血缘
        </el-button>
        <el-button :icon="Refresh" :loading="loading" @click="reloadAll">刷新</el-button>
      </template>
    </SdPageHeader>

    <SdStateView :loading="loading && !overview" :error="!!error" :error-text="error" @retry="reloadAll">
      <div class="metric-grid">
        <div class="metric-card" data-tone="blue">
          <div class="label">元数据资产</div>
          <div class="value">{{ overview?.assetTotal ?? 0 }}</div>
          <div class="extra">
            <el-tag v-for="a in overview?.assetsByType || []" :key="a.type" size="small" type="info" class="type-tag">
              {{ a.type }} {{ a.total }}
            </el-tag>
            <span v-if="!overview?.assetsByType?.length">尚未同步</span>
          </div>
        </div>
        <div class="metric-card" data-tone="cyan">
          <div class="label">血缘关系</div>
          <div class="value">{{ overview?.lineageTotal ?? 0 }}</div>
          <div class="extra">
            <el-tag v-for="l in overview?.lineagesByType || []" :key="l.type" size="small" type="info" class="type-tag">
              {{ l.type }} {{ l.total }}
            </el-tag>
            <span v-if="!overview?.lineagesByType?.length">尚未同步</span>
          </div>
        </div>
        <div class="metric-card" data-tone="green">
          <div class="label">已覆盖需求</div>
          <div class="value">{{ overview?.demandCovered ?? 0 }}</div>
          <div class="extra">按字段映射自动生成 DEMAND / TABLE / FIELD 血缘</div>
        </div>
      </div>

      <el-tabs v-model="tab" class="lineage-tabs" style="margin-top: 12px">
        <el-tab-pane label="元数据检索" name="metadata">
          <div class="page-card">
            <div class="toolbar">
              <el-input v-model="metaQuery.keyword" placeholder="关键字（名称 / 描述 / ID）" clearable style="width: 230px" @keyup.enter="loadMetadata" />
              <el-select v-model="metaQuery.type" placeholder="全部类型" clearable style="width: 130px" @change="loadMetadata">
                <el-option v-for="t in ASSET_TYPES" :key="t" :label="t" :value="t" />
              </el-select>
              <el-input v-model="metaQuery.demandId" placeholder="demand_id" clearable style="width: 190px" @keyup.enter="loadMetadata" />
              <el-button type="primary" :icon="Search" @click="loadMetadata">查询</el-button>
              <div class="spacer" />
              <span class="muted">共 {{ metadata.length }} 项（最多展示 200 项）</span>
            </div>
            <el-table :data="metadata" stripe size="small" empty-text="暂无元数据资产，请先同步">
              <el-table-column prop="assetId" label="asset_id" width="190">
                <template #default="{ row }"><span class="mono">{{ row.assetId }}</span></template>
              </el-table-column>
              <el-table-column prop="assetType" label="类型" width="88" />
              <el-table-column label="资产名称" min-width="170" show-overflow-tooltip>
                <template #default="{ row }">
                  <span class="asset-name">{{ row.assetName }}</span>
                </template>
              </el-table-column>
              <el-table-column prop="bizDesc" label="业务描述" min-width="180" show-overflow-tooltip />
              <el-table-column label="所属需求" width="160">
                <template #default="{ row }">
                  <el-link
                    v-if="row.technicalMeta?.demandId && user.hasPerm('demand:view')"
                    type="primary"
                    class="mono"
                    @click="$router.push(`/demands/${row.technicalMeta.demandId}`)"
                  >
                    {{ row.technicalMeta.demandId }}
                  </el-link>
                  <span v-else class="mono muted">{{ row.technicalMeta?.demandId || '-' }}</span>
                </template>
              </el-table-column>
              <el-table-column prop="securityLevel" label="密级" width="80" />
              <el-table-column prop="updateTime" label="更新时间" width="170" />
              <el-table-column label="操作" width="160" fixed="right">
                <template #default="{ row }">
                  <el-button link type="primary" @click="viewAssetLineage(row)">查看血缘</el-button>
                  <el-button link type="primary" @click="analyzeAsset(row)">影响分析</el-button>
                </template>
              </el-table-column>
            </el-table>
          </div>
        </el-tab-pane>

        <el-tab-pane label="血缘图谱" name="lineage">
          <div class="page-card">
            <div class="toolbar">
              <el-input v-model="lineageQuery.demandId" placeholder="demand_id" clearable style="width: 200px" @keyup.enter="loadLineage" />
              <el-input v-model="lineageQuery.assetId" placeholder="asset_id" clearable style="width: 190px" @keyup.enter="loadLineage" />
              <el-input v-model="lineageQuery.field" placeholder="字段名" clearable style="width: 160px" @keyup.enter="loadLineage" />
              <el-button type="primary" :icon="Search" @click="loadLineage">查询血缘</el-button>
              <div class="spacer" />
              <span class="muted">边 {{ lineage?.edges?.length || 0 }} 条 · 资产 {{ lineage?.assets?.length || 0 }} 个</span>
            </div>

            <template v-if="lineage?.edges?.length">
              <div class="graph-scroll">
                <div v-if="graphColumns.length" class="graph-columns">
                  <div v-for="col in graphColumns" :key="col.level" class="graph-col">
                    <div class="graph-col-title">第 {{ col.level + 1 }} 层</div>
                    <div v-for="asset in col.assets" :key="asset.assetId" class="graph-node" :title="asset.assetId">
                      <div class="node-type">{{ asset.assetType || '资产' }}</div>
                      <div class="node-name">{{ asset.assetName || asset.assetId }}</div>
                      <div class="node-id mono">{{ asset.assetId }}</div>
                    </div>
                  </div>
                </div>
              </div>
              <div class="section-title">字段级血缘明细</div>
              <el-table :data="lineage.edges" stripe size="small" max-height="360">
                <el-table-column label="类型" width="86">
                  <template #default="{ row }">
                    <el-tag size="small" :type="edgeTag(row.lineType)">{{ row.lineType }}</el-tag>
                  </template>
                </el-table-column>
                <el-table-column label="上游资产 / 字段" min-width="200" show-overflow-tooltip>
                  <template #default="{ row }">
                    <span class="asset-name">{{ row.srcAssetName || row.srcAsset }}</span>
                    <span v-if="row.srcField" class="field-chip">{{ row.srcField }}</span>
                  </template>
                </el-table-column>
                <el-table-column label="下游资产 / 字段" min-width="200" show-overflow-tooltip>
                  <template #default="{ row }">
                    <span class="asset-name">{{ row.dstAssetName || row.dstAsset }}</span>
                    <span v-if="row.dstField" class="field-chip">{{ row.dstField }}</span>
                  </template>
                </el-table-column>
                <el-table-column prop="demandId" label="需求" width="160">
                  <template #default="{ row }"><span class="mono">{{ row.demandId || '-' }}</span></template>
                </el-table-column>
                <el-table-column prop="createTime" label="生成时间" width="170" />
              </el-table>
            </template>
            <el-empty v-else description="暂无可展示的血缘关系，请先同步或调整过滤条件" :image-size="80" />
          </div>
        </el-tab-pane>

        <el-tab-pane label="影响分析" name="impact">
          <div class="page-card">
            <div class="toolbar">
              <el-input v-model="impactQuery.assetId" placeholder="asset_id（必填）" clearable style="width: 220px" @keyup.enter="runImpact" />
              <el-input v-model="impactQuery.field" placeholder="字段（可选）" clearable style="width: 160px" @keyup.enter="runImpact" />
              <el-select v-model="impactQuery.direction" style="width: 130px">
                <el-option label="双向" value="both" />
                <el-option label="仅上游" value="upstream" />
                <el-option label="仅下游" value="downstream" />
              </el-select>
              <el-button type="primary" :icon="Search" :loading="impactLoading" @click="runImpact">分析影响范围</el-button>
            </div>

            <template v-if="impact">
              <div class="impact-summary">
                <el-tag type="info">节点 {{ impact.nodes?.length || 0 }}</el-tag>
                <el-tag type="info">关系 {{ impact.edges?.length || 0 }}</el-tag>
                <el-tag v-if="impact.truncated" type="danger">已达边数上限，结果可能不完整</el-tag>
                <el-tag type="warning">涉及需求 {{ impact.demands?.length || 0 }}</el-tag>
                <el-tag type="warning">涉及任务 {{ impact.jobs?.length || 0 }}</el-tag>
                <span class="muted">起点：{{ impact.assetId }}{{ impact.field ? '.' + impact.field : '' }}</span>
              </div>
              <el-row :gutter="12">
                <el-col :xs="24" :md="14">
                  <div class="section-title">受影响节点（按深度）</div>
                  <el-table :data="impact.nodes || []" size="small" border max-height="360">
                    <el-table-column prop="depth" label="深度" width="64" />
                    <el-table-column prop="assetType" label="类型" width="88" />
                    <el-table-column label="资产 / 字段" min-width="180" show-overflow-tooltip>
                      <template #default="{ row }">
                        {{ row.assetName || row.assetId }}
                        <span v-if="row.field" class="field-chip">{{ row.field }}</span>
                      </template>
                    </el-table-column>
                    <el-table-column prop="assetId" label="asset_id" width="170">
                      <template #default="{ row }"><span class="mono">{{ row.assetId }}</span></template>
                    </el-table-column>
                  </el-table>
                </el-col>
                <el-col :xs="24" :md="10">
                  <div class="section-title">涉及需求与任务</div>
                  <el-table :data="impact.demands || []" size="small" border empty-text="无关联需求">
                    <el-table-column label="需求" min-width="150" show-overflow-tooltip>
                      <template #default="{ row }">{{ row.demandName || row.demandId }}</template>
                    </el-table-column>
                    <el-table-column prop="status" label="状态" width="90" />
                  </el-table>
                  <el-table :data="impact.jobs || []" size="small" border style="margin-top: 10px" empty-text="无关联任务">
                    <el-table-column label="任务" min-width="150" show-overflow-tooltip>
                      <template #default="{ row }">{{ row.jobName || row.jobId }}</template>
                    </el-table-column>
                    <el-table-column prop="jobStatus" label="状态" width="80" />
                  </el-table>
                </el-col>
              </el-row>
            </template>
            <el-empty v-else description="输入 asset_id 后执行影响分析，可追溯上下游资产与涉及需求/任务" :image-size="80" />
          </div>
        </el-tab-pane>
      </el-tabs>
    </SdStateView>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Refresh, Search } from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import SdStateView from '@/components/SdStateView.vue'
import { http } from '@/utils/request'
import { useUserStore } from '@/stores/user'

const ASSET_TYPES = ['需求', '数据源', '结果表', '字段']

const user = useUserStore()
const loading = ref(false)
const syncing = ref(false)
const error = ref('')
const tab = ref('metadata')
const overview = ref<any>(null)
const metadata = ref<any[]>([])
const lineage = ref<any>(null)
const impact = ref<any>(null)
const impactLoading = ref(false)
const syncDemandId = ref('')
const metaQuery = reactive({ keyword: '', type: '', demandId: '' })
const lineageQuery = reactive({ demandId: '', assetId: '', field: '' })
const impactQuery = reactive({ assetId: '', field: '', direction: 'both' })

const graphColumns = computed(() => {
  const assets: any[] = lineage.value?.assets || []
  const edges: any[] = lineage.value?.edges || []
  if (!assets.length || !edges.length) return []
  const levels = new Map<string, number>()
  const indeg = new Map<string, number>()
  assets.forEach((a) => {
    levels.set(a.assetId, 0)
    indeg.set(a.assetId, 0)
  })
  edges.forEach((e) => {
    if (e.srcAsset && e.dstAsset) {
      indeg.set(e.dstAsset, (indeg.get(e.dstAsset) || 0) + 1)
    }
  })
  // 拓扑分层（迭代收敛，限制层数避免环路）
  for (let i = 0; i < assets.length; i++) {
    let changed = false
    edges.forEach((e) => {
      if (!e.srcAsset || !e.dstAsset || !levels.has(e.srcAsset) || !levels.has(e.dstAsset)) return
      const next = Math.min(5, (levels.get(e.srcAsset) || 0) + 1)
      if (next > (levels.get(e.dstAsset) || 0)) {
        levels.set(e.dstAsset, next)
        changed = true
      }
    })
    if (!changed) break
  }
  const byLevel = new Map<number, any[]>()
  assets.forEach((a) => {
    const level = levels.get(a.assetId) || 0
    if (!byLevel.has(level)) byLevel.set(level, [])
    byLevel.get(level)!.push(a)
  })
  return [...byLevel.entries()]
    .sort((a, b) => a[0] - b[0])
    .map(([level, list]) => ({ level, assets: list.slice(0, 8) }))
})

function edgeTag(type?: string) {
  if (type === 'FIELD') return 'success'
  if (type === 'TABLE') return 'primary'
  return 'info'
}

async function loadOverview() {
  overview.value = await http.get('/governance/overview')
}

async function loadMetadata() {
  metadata.value = await http.get('/governance/metadata', {
    keyword: metaQuery.keyword || undefined,
    type: metaQuery.type || undefined,
    demandId: metaQuery.demandId || undefined,
    limit: 200
  })
}

async function loadLineage() {
  lineage.value = await http.get('/governance/lineage', {
    demandId: lineageQuery.demandId || undefined,
    assetId: lineageQuery.assetId || undefined,
    field: lineageQuery.field || undefined
  })
}

async function reloadAll() {
  loading.value = true
  error.value = ''
  try {
    await Promise.all([loadOverview(), loadMetadata(), loadLineage()])
  } catch (e: any) {
    error.value = e?.message || '治理数据加载失败'
  } finally {
    loading.value = false
  }
}

async function syncLineage() {
  syncing.value = true
  try {
    // 全量同步耗时较长（逐需求重建血缘），单独放宽超时，避免被全局 30s 拦截
    const data = await http.post<any>('/governance/lineage/sync', undefined, {
      demandId: syncDemandId.value || undefined
    }, { timeout: 180000 })
    ElMessage.success(
      `同步完成：需求 ${data.demands} 个，资产 ${data.assets} 个，血缘 ${data.lineages} 条`
        + (data.removedAssets > 0 ? `，清理孤儿资产 ${data.removedAssets} 个` : '')
    )
    await reloadAll()
  } finally {
    syncing.value = false
  }
}

function viewAssetLineage(row: any) {
  // 源字段资产跨需求共享，technicalMeta.demandId 会被后同步的需求覆盖，按需求过滤会漏掉其他需求的边
  lineageQuery.demandId = row.technicalMeta?.kind === 'source_field' ? '' : row.technicalMeta?.demandId || ''
  lineageQuery.assetId = row.assetId
  lineageQuery.field = ''
  tab.value = 'lineage'
  loadLineage()
}

function analyzeAsset(row: any) {
  impactQuery.assetId = row.assetId
  impactQuery.field = ''
  impactQuery.direction = 'both'
  tab.value = 'impact'
  runImpact()
}

async function runImpact() {
  if (!impactQuery.assetId) {
    ElMessage.warning('请输入 artifact asset_id')
    return
  }
  impactLoading.value = true
  try {
    impact.value = await http.get('/governance/lineage/impact', {
      assetId: impactQuery.assetId,
      field: impactQuery.field || undefined,
      direction: impactQuery.direction
    })
  } finally {
    impactLoading.value = false
  }
}

onMounted(reloadAll)
</script>

<style scoped>
.metric-card[data-tone='blue'] {
  --tone-gradient: linear-gradient(135deg, #2563eb, #60a5fa);
}
.metric-card[data-tone='cyan'] {
  --tone-gradient: linear-gradient(135deg, #0891b2, #22d3ee);
}
.metric-card[data-tone='green'] {
  --tone-gradient: linear-gradient(135deg, #047857, #34d399);
}
.metric-card::before {
  background: var(--tone-gradient, var(--sdp-gradient-line));
}
.type-tag {
  margin-right: 4px;
  margin-bottom: 2px;
}
.asset-name {
  font-weight: 500;
}
.field-chip {
  display: inline-block;
  margin-left: 6px;
  padding: 0 6px;
  border-radius: 6px;
  font-size: 11px;
  font-family: 'SFMono-Regular', Consolas, monospace;
  color: #1d4ed8;
  background: rgba(37, 99, 235, 0.09);
}
.graph-scroll {
  overflow-x: auto;
  padding: 10px 4px 14px;
  border-radius: 12px;
  background: linear-gradient(160deg, rgba(239, 246, 255, 0.85), rgba(248, 250, 252, 0.6));
  border: 1px dashed rgba(37, 99, 235, 0.18);
}
.graph-columns {
  display: flex;
  gap: 26px;
  min-width: max-content;
  padding: 0 12px;
}
.graph-col {
  position: relative;
  min-width: 190px;
}
.graph-col:not(:last-child)::after {
  content: '→';
  position: absolute;
  right: -20px;
  top: 50%;
  color: rgba(37, 99, 235, 0.45);
  font-weight: 700;
}
.graph-col-title {
  font-size: 11px;
  letter-spacing: 0.08em;
  color: var(--sdp-muted);
  margin-bottom: 8px;
}
.graph-node {
  padding: 8px 10px;
  margin-bottom: 8px;
  border-radius: 10px;
  background: #fff;
  border: 1px solid rgba(37, 99, 235, 0.16);
  box-shadow: 0 6px 16px -12px rgba(37, 99, 235, 0.7);
}
.node-type {
  font-size: 10px;
  color: #1d4ed8;
  letter-spacing: 0.06em;
}
.node-name {
  font-size: 13px;
  font-weight: 600;
  margin: 2px 0;
  word-break: break-all;
}
.node-id {
  color: var(--sdp-muted);
  font-size: 10px;
  word-break: break-all;
}
.section-title {
  margin: 16px 0 10px;
  font-size: 14px;
  font-weight: 600;
}
.impact-summary {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
}
</style>
