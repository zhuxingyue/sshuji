<template>
  <el-dialog
    :model-value="modelValue"
    :title="isEdit ? '编辑数据源绑定' : '关联数据源'"
    width="820px"
    destroy-on-close
    @update:model-value="(v: boolean) => emit('update:modelValue', v)"
  >
    <el-alert
      type="info"
      :closable="false"
      show-icon
      :title="isEdit ? '调整数据源绑定参数与变量' : '选择已有数据源关联到当前需求（可多次关联多个数据源）'"
      :description="`需求：${demand?.demandName || '-'}（${demand?.demandId || '-'}），${
        isEdit
          ? 'sourceKey 不可修改；更换数据源需先解绑关联任务。'
          : '关联后需求进入「采集中」，仅启用状态的数据源可关联；每个绑定可配置独立的采集参数与变量。'
      }`"
      style="margin-bottom: 12px"
    />

    <div v-if="selectedSource && !showPicker" class="selected-source">
      <div class="selected-info">
        <span class="lbl">数据源</span>
        <el-tag size="small" :type="sourceTypeTag(selectedSource.sourceType)">{{ sourceTypeLabel(selectedSource.sourceType) }}</el-tag>
        <span class="name">{{ selectedSource.sourceName || '-' }}</span>
        <span class="mono muted">{{ selectedSource.sourceId }}</span>
      </div>
      <el-button v-if="!isEdit || canChangeSource" link type="primary" @click="showPicker = true">
        {{ isEdit ? '更换数据源' : '重新选择' }}
      </el-button>
    </div>

    <template v-if="showPicker">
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
        max-height="280"
        highlight-current-row
        empty-text="暂无可关联的数据源，请先到「数据源管理」注册"
        @row-click="selectRow"
      >
        <el-table-column width="48" align="center">
          <template #default="{ row }">
            <el-radio
              :model-value="selectedId"
              :value="row.sourceId"
              :disabled="!canPick(row)"
              @change="pickSource(row)"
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
    </template>

    <template v-if="selectedId">
      <el-divider content-position="left">绑定参数与变量</el-divider>
      <el-form label-width="132px" size="small" class="binding-form">
        <el-form-item v-if="!isEdit" label="数据源标识">
          <el-input
            v-model="sourceKey"
            placeholder="留空自动生成（首个 default，后续 s2…）"
            maxlength="12"
            clearable
            style="width: 240px"
          />
          <span class="muted hint">sourceKey 用于多源区分与结果分表：字母开头，仅字母/数字/下划线，≤12 位</span>
        </el-form-item>
        <el-form-item v-else label="数据源标识">
          <el-tag>{{ binding?.sourceKey || 'default' }}</el-tag>
          <span v-if="binding?.jobCount" class="muted hint">已关联 {{ binding.jobCount }} 个任务</span>
          <span v-else class="muted hint">未关联任务时可更换数据源</span>
        </el-form-item>

        <template v-for="f in bindingFields" :key="f.key">
          <el-form-item :label="f.label" :required="!!f.required">
            <el-input
              v-if="f.widget === 'textarea'"
              v-model="bindingForm[f.key]"
              type="textarea"
              :rows="2"
              :placeholder="f.placeholder || ''"
            />
            <el-input-number
              v-else-if="f.widget === 'number'"
              v-model="bindingForm[f.key]"
              :min="0"
              :controls="false"
              style="width: 160px"
            />
            <el-switch v-else-if="f.widget === 'switch'" v-model="bindingForm[f.key]" />
            <el-select
              v-else-if="f.widget === 'select'"
              v-model="bindingForm[f.key]"
              clearable
              filterable
              allow-create
              default-first-option
              style="width: 220px"
            >
              <el-option v-for="o in selectOptions(f)" :key="o" :label="o" :value="o" />
            </el-select>
            <el-input
              v-else-if="f.widget === 'json'"
              v-model="bindingJson[f.key]"
              type="textarea"
              :rows="2"
              :placeholder="f.placeholder || '{}'"
            />
            <el-input v-else v-model="bindingForm[f.key]" :placeholder="f.placeholder || ''" />
            <span v-if="f.defaultValue && f.widget !== 'switch'" class="muted hint">默认 {{ f.defaultValue }}</span>
          </el-form-item>
        </template>

        <template v-if="variableFields.length">
          <el-divider content-position="left">参数变量</el-divider>
          <el-form-item v-for="v in variableFields" :key="v.name" :label="v.label || v.name" :required="!!v.required">
            <el-select
              v-if="v.options && v.options.length"
              v-model="variableForm[v.name]"
              clearable
              filterable
              allow-create
              default-first-option
              :placeholder="v.defaultValue || ''"
              style="width: 260px"
            >
              <el-option v-for="o in v.options" :key="o" :label="o" :value="o" />
            </el-select>
            <el-input
              v-else
              v-model="variableForm[v.name]"
              :placeholder="v.defaultValue || '变量值'"
              :show-password="v.type === 'password' || v.type === 'secret'"
              style="width: 300px"
            />
            <span class="muted hint">可通过 {{ '${' + v.name + '}' }} 在配置中引用</span>
          </el-form-item>
        </template>

        <el-empty
          v-if="!bindingFields.length && !variableFields.length"
          description="该数据源类型无绑定参数或变量定义"
          :image-size="50"
        />
      </el-form>
    </template>

    <template #footer>
      <div class="footer">
        <el-button v-if="!isEdit" link type="primary" @click="goCreate">去注册数据源</el-button>
        <span v-else />
        <div>
          <el-button v-if="selectedId && canTest" :loading="testing" @click="testRun">带参试运行</el-button>
          <el-button @click="emit('update:modelValue', false)">取消</el-button>
          <el-button type="primary" :loading="saving" :disabled="!selectedId" @click="confirm">
            {{ isEdit ? '保存绑定' : '确认关联' }}
          </el-button>
        </div>
      </div>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { RefreshLeft, Search } from '@element-plus/icons-vue'
import SdStatusTag from '@/components/SdStatusTag.vue'
import { http, type PageResult } from '@/utils/request'
import { sourceTypeApi, type SourceTypeSchema, type VariableDef } from '@/api/credential'
import { sourceTypeLabel, sourceTypeTag } from '@/utils/sourceType'
import { useUserStore } from '@/stores/user'

const props = defineProps<{ modelValue: boolean; demand: any; binding?: any }>()
const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  (e: 'saved'): void
}>()

const router = useRouter()
const user = useUserStore()
const loading = ref(false)
const saving = ref(false)
const testing = ref(false)
const keyword = ref('')
const list = ref<any[]>([])
const selectedId = ref('')
const showPicker = ref(true)
const sourceKey = ref('')
const schema = ref<SourceTypeSchema | null>(null)
const bindingForm = reactive<Record<string, any>>({})
const bindingJson = reactive<Record<string, string>>({})
const variableForm = reactive<Record<string, string | undefined>>({})

const isEdit = computed(() => !!props.binding?.demandSourceId)
const canTest = computed(() => user.hasPerm('source:manage'))
/** 已关联任务时不允许更换数据源（后端同样校验） */
const canChangeSource = computed(() => !isEdit.value || !(props.binding?.jobCount > 0))

const selectedSource = computed(() => {
  const found = list.value.find((s) => s.sourceId === selectedId.value)
  if (found) return found
  if (props.binding && props.binding.sourceId === selectedId.value) {
    return {
      sourceId: props.binding.sourceId,
      sourceName: props.binding.sourceName,
      sourceType: props.binding.sourceType,
      status: props.binding.sourceEnabled === false ? '停用' : '启用',
      healthStatus: '未知'
    }
  }
  return null
})

const bindingFields = computed(() => schema.value?.bindingSchema || [])
const variableFields = computed<VariableDef[]>(() => {
  const map = new Map<string, VariableDef>()
  for (const v of schema.value?.variables || []) map.set(v.name, v)
  for (const v of props.binding?.variableDefs || []) {
    if (!map.has(v.name)) map.set(v.name, v)
  }
  return Array.from(map.values())
})

function selectOptions(f: { key: string; widget: string }): string[] {
  if (f.key === 'encoding') return ['UTF-8', 'GBK', 'GB18030']
  if (f.key === 'method') return ['GET', 'POST', 'PUT', 'DELETE']
  return []
}

function canPick(row: any): boolean {
  if (row.status !== '启用') return false
  if (isEdit.value && !canChangeSource.value && row.sourceId !== props.binding?.sourceId) return false
  return true
}

async function load() {
  loading.value = true
  try {
    const data = await http.get<PageResult<any>>('/sources', {
      page: 1,
      pageSize: 200,
      keyword: keyword.value.trim() || undefined
    })
    list.value = data.list || []
  } catch (e: any) {
    ElMessage.error(e?.message || '加载数据源失败')
  } finally {
    loading.value = false
  }
}

function reset() {
  keyword.value = ''
  load()
}

async function loadSchema(sourceId: string, sourceType?: string) {
  try {
    schema.value = await http.get<SourceTypeSchema>(`/sources/${sourceId}/schema`)
  } catch {
    try {
      schema.value = sourceType ? await sourceTypeApi.detail(sourceType) : null
    } catch {
      schema.value = null
    }
  }
}

function clearForms() {
  Object.keys(bindingForm).forEach((k) => delete bindingForm[k])
  Object.keys(bindingJson).forEach((k) => delete bindingJson[k])
  Object.keys(variableForm).forEach((k) => delete variableForm[k])
}

/** 依据 schema 初始化绑定表单：keepExisting=true 时以当前绑定配置回填（编辑态） */
function initForms(keepExisting: boolean) {
  clearForms()
  const existingConfig: Record<string, any> =
    keepExisting && props.binding?.sourceConfig ? props.binding.sourceConfig || {} : {}
  const existingVars: Record<string, any> = existingConfig.variables || {}
  for (const f of bindingFields.value) {
    const val = existingConfig[f.key]
    if (f.widget === 'json') {
      bindingForm[f.key] = undefined
      bindingJson[f.key] = val != null ? JSON.stringify(val, null, 2) : ''
    } else if (f.widget === 'switch') {
      bindingForm[f.key] = val != null ? String(val) !== 'false' : f.defaultValue !== 'false'
    } else if (f.widget === 'number') {
      bindingForm[f.key] = val != null && val !== '' ? Number(val) : undefined
    } else {
      bindingForm[f.key] = val != null ? String(val) : undefined
    }
  }
  for (const v of variableFields.value) {
    const val = existingVars[v.name]
    variableForm[v.name] = val != null ? String(val) : undefined
  }
}

async function pickSource(row: { sourceId: string; sourceType?: string }) {
  if (!canPick(row)) {
    ElMessage.warning(
      isEdit.value && !canChangeSource.value ? '该绑定已关联任务，不可更换数据源' : '仅启用状态的数据源可关联'
    )
    return
  }
  const changed = row.sourceId !== selectedId.value
  selectedId.value = row.sourceId
  showPicker.value = false
  if (changed) {
    await loadSchema(row.sourceId, row.sourceType || selectedSource.value?.sourceType)
    initForms(false)
  }
}

function selectRow(row: any) {
  pickSource(row)
}

/** 组装绑定参数（绑定表单 + 变量值），失败时提示并返回 ok=false */
function buildBindingParams(): { ok: boolean; sourceConfig: Record<string, any>; variables: Record<string, any> } {
  const config: Record<string, any> = {}
  for (const f of bindingFields.value) {
    if (f.widget === 'json') {
      const text = String(bindingJson[f.key] || '').trim()
      if (text) {
        try {
          config[f.key] = JSON.parse(text)
        } catch {
          ElMessage.error(`「${f.label}」必须是合法 JSON`)
          return { ok: false, sourceConfig: {}, variables: {} }
        }
      }
      continue
    }
    const v = bindingForm[f.key]
    if (v === undefined || v === null || v === '') continue
    if (f.widget === 'number') {
      const n = Number(v)
      if (!Number.isFinite(n)) {
        ElMessage.error(`「${f.label}」必须是数字`)
        return { ok: false, sourceConfig: {}, variables: {} }
      }
      config[f.key] = n
    } else {
      config[f.key] = v
    }
  }
  const vars: Record<string, any> = {}
  for (const v of variableFields.value) {
    const val = variableForm[v.name]
    if (val === undefined || val === null || String(val).trim() === '') continue
    vars[v.name] = val
  }
  return { ok: true, sourceConfig: config, variables: vars }
}

function validateRequired(): boolean {
  for (const f of bindingFields.value) {
    if (!f.required) continue
    const val = f.widget === 'json' ? String(bindingJson[f.key] || '').trim() : bindingForm[f.key]
    if (val === undefined || val === null || val === '') {
      ElMessage.error(`请填写「${f.label}」`)
      return false
    }
  }
  return true
}

async function testRun() {
  if (!selectedId.value) return
  if (!validateRequired()) return
  const built = buildBindingParams()
  if (!built.ok) return
  testing.value = true
  try {
    const res = await http.post<any>(`/sources/${selectedId.value}/test`, {
      bindingParams: built.sourceConfig
    })
    if (res.ok) {
      ElMessage.success(`试运行成功（${res.latencyMs ?? 0}ms）：${res.message || ''}`)
    } else {
      ElMessage.error(res.message || '试运行失败')
    }
  } finally {
    testing.value = false
  }
}

async function confirm() {
  if (!props.demand?.demandId) return
  if (!selectedId.value) {
    ElMessage.error('请选择要关联的数据源')
    return
  }
  if (!isEdit.value) {
    const key = sourceKey.value.trim()
    if (key && !/^[A-Za-z][A-Za-z0-9_]{0,11}$/.test(key)) {
      ElMessage.error('数据源标识需以字母开头，仅含字母/数字/下划线，长度≤12')
      return
    }
  }
  if (!validateRequired()) return
  const built = buildBindingParams()
  if (!built.ok) return
  saving.value = true
  try {
    if (isEdit.value) {
      await http.put(`/demands/${props.demand.demandId}/source-bindings/${props.binding.demandSourceId}`, {
        sourceId: selectedId.value,
        sourceConfig: built.sourceConfig,
        variables: built.variables
      })
      ElMessage.success('数据源绑定已更新')
    } else {
      await http.post(`/demands/${props.demand.demandId}/source-bindings`, {
        sourceId: selectedId.value,
        sourceKey: sourceKey.value.trim() || undefined,
        sourceConfig: built.sourceConfig,
        variables: built.variables
      })
      ElMessage.success('已关联数据源，需求进入「采集中」')
    }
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
  async (v) => {
    if (!v) return
    keyword.value = ''
    schema.value = null
    sourceKey.value = ''
    selectedId.value = props.binding?.sourceId || ''
    showPicker.value = !isEdit.value
    clearForms()
    await load()
    if (selectedId.value) {
      const src = list.value.find((s) => s.sourceId === selectedId.value)
      await loadSchema(selectedId.value, src?.sourceType || props.binding?.sourceType)
      initForms(isEdit.value)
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
.selected-source {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  margin-bottom: 10px;
  padding: 8px 12px;
  border: 1px solid var(--sdp-border);
  border-radius: 8px;
  background: #f8fafc;
}
.selected-info {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.selected-info .lbl {
  font-size: 12px;
  color: var(--sdp-muted);
}
.selected-info .name {
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.binding-form {
  max-height: 42vh;
  overflow-y: auto;
  padding-right: 6px;
}
.hint {
  margin-left: 10px;
  font-size: 12px;
}
</style>
