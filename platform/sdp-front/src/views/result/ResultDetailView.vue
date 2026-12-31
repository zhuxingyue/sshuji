<template>
  <div class="page">
    <SdPageHeader title="采集结果详情" :subtitle="`${demandId} · result_id ${resultId}`" back>
      <template #tag>
        <el-tag size="small" :type="row ? 'success' : 'info'">{{ row?.status || '未知' }}</el-tag>
        <el-tag v-if="row?.tableName" size="small" type="info" class="mono">{{ row.tableName }}</el-tag>
      </template>
      <template #actions>
        <el-button @click="$router.push(backTo)">返回结果列表</el-button>
      </template>
    </SdPageHeader>

    <SdStateView :loading="loading" :error="!!error" :error-text="error" @retry="load">
      <template v-if="row">
        <el-card shadow="never" class="card">
          <el-descriptions :column="3" border>
            <el-descriptions-item label="result_id"><span class="mono">{{ row.resultId }}</span></el-descriptions-item>
            <el-descriptions-item label="物理结果表"><span class="mono">{{ row.tableName }}</span></el-descriptions-item>
            <el-descriptions-item label="表描述名">{{ row.displayName || '-' }}</el-descriptions-item>
            <el-descriptions-item label="需求编号"><span class="mono">{{ row.demandId }}</span></el-descriptions-item>
            <el-descriptions-item v-if="row.tableKey || tableKey" label="结果子表">
              <span class="mono">{{ row.tableKey || tableKey }}</span>
            </el-descriptions-item>
            <el-descriptions-item label="任务编号"><span class="mono">{{ row.jobId }}</span></el-descriptions-item>
            <el-descriptions-item label="批次号"><span class="mono">{{ row.batchNo }}</span></el-descriptions-item>
            <el-descriptions-item label="采集时间">{{ row.collectTime }}</el-descriptions-item>
            <el-descriptions-item label="水位线"><span class="mono">{{ row.watermark || '-' }}</span></el-descriptions-item>
            <el-descriptions-item label="链路追踪"><span class="mono">{{ row.traceId || '-' }}</span></el-descriptions-item>
          </el-descriptions>
        </el-card>

        <el-card shadow="never" class="card">
          <template #header>
            <div class="card-head">
              <span>字段取值</span>
              <span class="muted">按需求字段映射展开，敏感字段已脱敏</span>
            </div>
          </template>
          <el-table :data="fieldRows" size="small" border empty-text="该结果无字段值">
            <el-table-column prop="resultField" label="结果字段" min-width="200" />
            <el-table-column prop="column" label="物理列" width="180">
              <template #default="{ row: r }"><span class="mono">{{ r.column || '-' }}</span></template>
            </el-table-column>
            <el-table-column prop="sourceField" label="源字段" width="180" />
            <el-table-column prop="dataType" label="类型" width="90" />
            <el-table-column label="值" min-width="280" show-overflow-tooltip>
              <template #default="{ row: r }">{{ r.value }}</template>
            </el-table-column>
            <el-table-column prop="bizMeaning" label="业务含义" min-width="160" />
          </el-table>
        </el-card>

        <el-card shadow="never" class="card">
          <template #header>
            <div class="card-head">
              <span>
                原始数据
                <span class="muted head-tip">key 为源字段名（映射缺失时回退物理列 / 结果字段）</span>
              </span>
              <el-button link type="primary" @click="showJson = !showJson">{{ showJson ? '收起' : '展开' }}</el-button>
            </div>
          </template>
          <pre v-if="showJson" class="json">{{ pretty(rawData) }}</pre>
          <div v-else class="muted">点击「展开」查看本条结果的 JSON 原始数据</div>
        </el-card>
      </template>
    </SdStateView>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import SdPageHeader from '@/components/SdPageHeader.vue'
import SdStateView from '@/components/SdStateView.vue'
import { http } from '@/utils/request'

const route = useRoute()
const demandId = route.params.demandId as string
const resultId = route.params.resultId as string
const tableKey = (route.query.tableKey as string) || ''
const backTo = `/results?demandId=${demandId}${tableKey ? `&tableKey=${encodeURIComponent(tableKey)}` : ''}`
const loading = ref(false)
const error = ref('')
const row = ref<any>(null)
const showJson = ref(false)

/** 字段值：合并结果数据与需求字段映射（含物理列、源字段、业务含义） */
const fieldRows = computed(() => {
  if (!row.value) return []
  const data = row.value.data || {}
  const mappings = row.value.mapping || []
  if (!mappings.length) {
    return Object.keys(data).map((k) => ({
      resultField: k,
      column: '',
      sourceField: '',
      dataType: '',
      bizMeaning: '',
      value: render(data[k])
    }))
  }
  return mappings.map((m: any) => ({
    resultField: m.resultField,
    column: m.column,
    sourceField: m.sourceField,
    dataType: m.dataType,
    bizMeaning: m.bizMeaning,
    value: render(data[m.resultField])
  }))
})

function render(v: any) {
  if (v === null || v === undefined || v === '') return '-'
  return typeof v === 'object' ? JSON.stringify(v) : String(v)
}

/**
 * 原始数据 JSON：key 改用源字段（原字段）展示，与来源表字段名对齐。
 * 映射缺失时回退物理列、结果字段；多个结果字段映射到同一源字段时自动加序号，避免 key 覆盖丢值。
 */
const rawData = computed(() => {
  const data = row.value?.data || {}
  const mappings = row.value?.mapping || []
  const byResultField = new Map<string, any>()
  for (const m of mappings) {
    if (m?.resultField) byResultField.set(m.resultField, m)
  }
  const out: Record<string, any> = {}
  const used = new Set<string>()
  for (const [resultField, value] of Object.entries(data)) {
    const m = byResultField.get(resultField)
    const base = String(m?.sourceField || m?.column || resultField).trim() || resultField
    let key = base
    let n = 2
    while (used.has(key)) {
      key = `${base}_${n++}`
    }
    used.add(key)
    out[key] = value
  }
  return out
})

function pretty(v: any) {
  if (!v) return '-'
  return JSON.stringify(v, null, 2)
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    row.value = await http.get<any>(`/results/${demandId}/detail/${resultId}`, {
      tableKey: tableKey || undefined
    })
  } catch (e: any) {
    error.value = e?.message || '结果加载失败'
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.card {
  margin-bottom: 12px;
}
.card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.card-head .muted {
  font-size: 12px;
}
.head-tip {
  margin-left: 8px;
}
</style>
