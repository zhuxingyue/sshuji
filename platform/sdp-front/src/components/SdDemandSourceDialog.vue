<template>
  <el-dialog
    :model-value="modelValue"
    title="关联数据源"
    width="760px"
    destroy-on-close
    @update:model-value="(v: boolean) => emit('update:modelValue', v)"
  >
    <el-alert
      type="info"
      :closable="false"
      show-icon
      title="选择已有数据源关联到当前需求"
      :description="`需求：${demand?.demandName || '-'}（${demand?.demandId || '-'}），关联后需求进入「采集中」，仅启用状态的数据源可关联。`"
      style="margin-bottom: 12px"
    />

    <div class="toolbar">
      <el-input
        v-model="keyword"
        placeholder="搜索数据源名称 / source_id"
        clearable
        style="width: 280px"
        @keyup.enter="load"
      />
      <el-button type="primary" :icon="Search" :loading="loading" @click="load">查询</el-button>
      <el-button :icon="RefreshLeft" @click="reset">重置</el-button>
    </div>

    <el-table
      v-loading="loading"
      :data="list"
      size="small"
      border
      max-height="360"
      highlight-current-row
      empty-text="暂无可关联的数据源，请先到「数据源管理」注册"
      @row-click="selectRow"
    >
      <el-table-column width="48" align="center">
        <template #default="{ row }">
          <el-radio
            :model-value="selectedId"
            :value="row.sourceId"
            :disabled="row.status !== '启用'"
            @change="selectedId = row.sourceId"
          >
            <span />
          </el-radio>
        </template>
      </el-table-column>
      <el-table-column prop="sourceId" label="source_id" width="150">
        <template #default="{ row }"><span class="mono">{{ row.sourceId }}</span></template>
      </el-table-column>
      <el-table-column prop="sourceName" label="名称" min-width="160" show-overflow-tooltip />
      <el-table-column label="类型" width="120">
        <template #default="{ row }">
          <el-tag size="small" :type="sourceTypeTag(row.sourceType)">{{ sourceTypeLabel(row.sourceType) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="健康态" width="84">
        <template #default="{ row }">
          <SdStatusTag :status="row.healthStatus || '未知'" type="source" />
        </template>
      </el-table-column>
      <el-table-column label="状态" width="84">
        <template #default="{ row }">
          <SdStatusTag :status="row.status" type="source" />
        </template>
      </el-table-column>
    </el-table>

    <template #footer>
      <div class="footer">
        <el-button link type="primary" @click="goCreate">去注册数据源</el-button>
        <div>
          <el-button @click="emit('update:modelValue', false)">取消</el-button>
          <el-button type="primary" :loading="saving" :disabled="!selectedId" @click="confirm">确认关联</el-button>
        </div>
      </div>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { RefreshLeft, Search } from '@element-plus/icons-vue'
import SdStatusTag from '@/components/SdStatusTag.vue'
import { http, type PageResult } from '@/utils/request'
import { sourceTypeLabel, sourceTypeTag } from '@/utils/sourceType'

const props = defineProps<{ modelValue: boolean; demand: any }>()
const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  (e: 'saved'): void
}>()

const router = useRouter()
const loading = ref(false)
const saving = ref(false)
const keyword = ref('')
const list = ref<any[]>([])
const selectedId = ref('')

async function load() {
  loading.value = true
  try {
    const data = await http.get<PageResult<any>>('/sources', {
      page: 1,
      pageSize: 200,
      keyword: keyword.value.trim() || undefined
    })
    list.value = data.list || []
    if (selectedId.value && !list.value.some((s) => s.sourceId === selectedId.value)) {
      selectedId.value = ''
    }
  } catch (e: any) {
    ElMessage.error(e?.message || '加载数据源失败')
  } finally {
    loading.value = false
  }
}

function reset() {
  keyword.value = ''
  selectedId.value = ''
  load()
}

function selectRow(row: any) {
  if (row.status !== '启用') {
    ElMessage.warning('仅启用状态的数据源可关联')
    return
  }
  selectedId.value = row.sourceId
}

async function confirm() {
  if (!props.demand?.demandId) return
  if (!selectedId.value) {
    ElMessage.error('请选择要关联的数据源')
    return
  }
  saving.value = true
  try {
    await http.post(`/demands/${props.demand.demandId}/source`, { sourceId: selectedId.value })
    ElMessage.success('已关联数据源，需求进入「采集中」')
    emit('update:modelValue', false)
    emit('saved')
  } finally {
    saving.value = false
  }
}

function goCreate() {
  emit('update:modelValue', false)
  router.push('/sources')
}

watch(
  () => props.modelValue,
  (v) => {
    if (v) {
      keyword.value = ''
      selectedId.value = ''
      load()
    }
  }
)
</script>

<style scoped>
.toolbar {
  display: flex;
  gap: 8px;
  margin-bottom: 12px;
}
.footer {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
</style>
