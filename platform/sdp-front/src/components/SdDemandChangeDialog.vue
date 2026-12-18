<template>
  <el-dialog
    :model-value="modelValue"
    title="需求变更"
    width="560px"
    destroy-on-close
    @update:model-value="(v: boolean) => emit('update:modelValue', v)"
  >
    <el-alert
      type="info"
      :closable="false"
      show-icon
      title="变更无需重新审核"
      description="仅支持更换关联数据源或关联任务；保存后版本 +1，需求状态按「数据源 + 任务」关联关系刷新。"
      style="margin-bottom: 14px"
    />
    <el-form label-width="100px">
      <el-form-item label="关联数据源" required>
        <el-select v-model="form.sourceId" filterable placeholder="选择已登记的数据源" style="width: 100%" :loading="loading">
          <el-option v-for="s in sources" :key="s.sourceId" :label="`${s.sourceName}（${s.sourceId}）`" :value="s.sourceId">
            <span>{{ s.sourceName }}</span>
            <span class="muted" style="float: right">{{ sourceTypeLabel(s.sourceType) }} · {{ s.healthStatus || '未知' }}</span>
          </el-option>
        </el-select>
      </el-form-item>
      <el-form-item label="关联任务">
        <el-select
          v-model="form.jobId"
          clearable
          filterable
          :disabled="!jobs.length"
          :placeholder="jobs.length ? '选择该需求已关联的任务' : '暂无可更换任务（需先建任务）'"
          style="width: 100%"
          :loading="loading"
        >
          <el-option v-for="j in jobs" :key="j.jobId" :label="`${j.jobName}（${j.jobId}）`" :value="j.jobId">
            <span>{{ j.jobName }}</span>
            <span class="muted" style="float: right">{{ j.jobId }}</span>
          </el-option>
        </el-select>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="emit('update:modelValue', false)">取消</el-button>
      <el-button type="primary" :loading="saving" :disabled="!form.sourceId" @click="save">保存变更</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { http, type PageResult } from '@/utils/request'
import { sourceTypeLabel } from '@/utils/sourceType'

const props = defineProps<{ modelValue: boolean; demand: any }>()
const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  (e: 'saved'): void
}>()

const loading = ref(false)
const saving = ref(false)
const sources = ref<any[]>([])
const jobs = ref<any[]>([])
const form = reactive({ sourceId: '', jobId: '' })

async function load() {
  const demandId = props.demand?.demandId
  if (!demandId) return
  loading.value = true
  form.sourceId = props.demand.sourceId || ''
  form.jobId = props.demand.jobId || ''
  try {
    const [s, j] = await Promise.all([
      http.get<PageResult<any>>('/sources', { page: 1, pageSize: 200 }),
      http.get<PageResult<any>>('/jobs', { page: 1, pageSize: 200, demandId })
    ])
    sources.value = s.list || []
    jobs.value = j.list || []
    if (!form.jobId && jobs.value.length) form.jobId = jobs.value[0].jobId
  } catch (e: any) {
    ElMessage.error(e?.message || '加载变更选项失败')
  } finally {
    loading.value = false
  }
}

watch(
  () => props.modelValue,
  (v) => {
    if (v) load()
  }
)

async function save() {
  if (!form.sourceId) {
    ElMessage.error('请选择关联数据源')
    return
  }
  saving.value = true
  try {
    await http.post(`/demands/${props.demand.demandId}/change`, {
      sourceId: form.sourceId,
      jobId: form.jobId || undefined
    })
    ElMessage.success('需求变更已保存（无需重新审核）')
    emit('update:modelValue', false)
    emit('saved')
  } finally {
    saving.value = false
  }
}
</script>
