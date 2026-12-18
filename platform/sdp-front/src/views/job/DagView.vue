<template>
  <div class="page">
    <SdPageHeader title="DAG 编排" subtitle="任务依赖可视化 · 分层拓扑 · 连线编辑与环路校验">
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
            <div class="value">{{ columns.length }}</div>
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
            <span class="muted">连线编辑支持多选上游任务，保存时会校验依赖合法性与环路</span>
            <div class="spacer" />
            <el-button link type="primary" @click="$router.push('/jobs')">返回任务列表</el-button>
          </div>

          <template v-if="columns.length">
            <div class="dag-scroll">
              <div class="dag-columns">
                <div v-for="col in columns" :key="col.level" class="dag-col">
                  <div class="dag-col-title">第 {{ col.level + 1 }} 层</div>
                  <div
                    v-for="node in col.nodes"
                    :key="node.jobId"
                    class="dag-node"
                    :class="{ 'node-disabled': node.jobStatus !== '启用' }"
                  >
                    <div class="node-head">
                      <span class="node-name" :title="node.jobName">{{ node.jobName || node.jobId }}</span>
                      <el-tag size="small" :type="node.jobStatus === '启用' ? 'success' : 'info'">{{ node.jobStatus }}</el-tag>
                    </div>
                    <div class="mono node-id">{{ node.jobId }}</div>
                    <div class="node-line">
                      <span class="muted">需求：</span>{{ node.demandName || node.demandId || '-' }}
                    </div>
                    <div class="node-line mono">{{ node.cronExpr }}</div>
                    <div class="node-tags">
                      <el-tag v-if="node.lastExecStatus" size="small" :type="execTag(node.lastExecStatus)">
                        最近：{{ node.lastExecStatus }}
                      </el-tag>
                      <el-tag v-for="d in node.dependsOn || []" :key="d" size="small" type="info" class="dep-tag">
                        依赖 {{ jobName(d) }}
                      </el-tag>
                    </div>
                    <div class="node-actions">
                      <el-button
                        v-if="canEdit(node)"
                        link
                        type="primary"
                        size="small"
                        @click="openDeps(node)"
                      >
                        编辑依赖
                      </el-button>
                      <el-button link type="primary" size="small" @click="$router.push(`/jobs/${node.jobId}`)">详情</el-button>
                    </div>
                  </div>
                </div>
              </div>
            </div>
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
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import SdStateView from '@/components/SdStateView.vue'
import { http } from '@/utils/request'
import { useUserStore } from '@/stores/user'

const user = useUserStore()
const loading = ref(false)
const error = ref('')
const dag = ref<any>(null)

const depDialog = ref(false)
const saving = ref(false)
const current = ref<any>(null)
const depSelected = ref<string[]>([])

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

const columns = computed(() => {
  const nodes: any[] = dag.value?.nodes || []
  const byId = new Map<string, any>(nodes.map((n) => [n.jobId, n]))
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
  const map = new Map<number, any[]>()
  for (const n of nodes) {
    const lv = level.get(n.jobId) || 0
    if (!map.has(lv)) map.set(lv, [])
    map.get(lv)!.push(n)
  }
  return [...map.entries()]
    .sort((a, b) => a[0] - b[0])
    .map(([lv, list]) => ({ level: lv, nodes: list }))
})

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
  } catch (e: any) {
    error.value = e?.message || '加载失败'
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.dag-scroll {
  overflow-x: auto;
  padding-bottom: 6px;
}
.dag-columns {
  display: flex;
  gap: 16px;
  align-items: flex-start;
  min-width: min-content;
}
.dag-col {
  width: 260px;
  flex: 0 0 260px;
  background: linear-gradient(180deg, rgba(37, 99, 235, 0.04), rgba(6, 182, 212, 0.02));
  border: 1px dashed rgba(15, 23, 42, 0.1);
  border-radius: var(--sdp-radius-sm);
  padding: 10px;
}
.dag-col-title {
  font-size: 12px;
  font-weight: 600;
  color: var(--sdp-muted);
  margin-bottom: 8px;
  letter-spacing: 0.02em;
}
.dag-node {
  background: var(--sdp-surface);
  border: 1px solid var(--sdp-border);
  border-radius: var(--sdp-radius-sm);
  padding: 10px;
  margin-bottom: 10px;
  box-shadow: var(--sdp-shadow-1);
  transition: border-color 0.2s ease, box-shadow 0.2s ease;
}
.dag-node:hover {
  border-color: rgba(37, 99, 235, 0.3);
  box-shadow: var(--sdp-shadow-glow);
}
.node-disabled {
  opacity: 0.72;
}
.node-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 6px;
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
}
.node-line {
  font-size: 12px;
  margin-top: 4px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.node-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  margin-top: 6px;
}
.dep-tag {
  cursor: default;
}
.node-actions {
  display: flex;
  justify-content: flex-end;
  margin-top: 6px;
}
.dep-tip {
  font-size: 12px;
  padding-left: 90px;
}
</style>
