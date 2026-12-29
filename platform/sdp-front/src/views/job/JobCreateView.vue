<template>
  <div class="page">
    <SdPageHeader
      :title="editingId ? '任务编辑' : '任务配置'"
      :subtitle="editingId ? '修改任务调度配置（仅本人创建的任务或管理者可操作）' : '仅可选择「采集中」（已关联数据源、未关联任务）需求建任务；Cron 由 Quartz 集群执行'"
      back
    />

    <el-row :gutter="12">
      <el-col :xs="24" :md="15">
        <el-card shadow="never" header="调度配置">
          <el-form ref="formRef" :model="form" label-width="120px" :rules="rules">
            <el-form-item label="关联需求" prop="demandId">
              <el-select v-model="form.demandId" filterable :disabled="!!editingId" placeholder="选择采集中需求" style="width: 100%" @change="onDemandChange">
                <el-option v-for="d in demands" :key="d.demandId" :label="`${d.demandName}（${d.demandId}）`" :value="d.demandId">
                  <span>{{ d.demandName }}</span>
                  <span class="muted" style="float: right">{{ d.demandId }}</span>
                </el-option>
              </el-select>
              <div v-if="!demands.length" class="muted" style="margin-top: 4px">
                暂无可选需求，请先完成需求审核并创建关联数据源（状态=采集中）。
              </div>
            </el-form-item>
            <el-form-item v-if="selectedDemand" label="数据源绑定" prop="demandSourceId">
              <el-select
                v-model="form.demandSourceId"
                :disabled="!!editingId"
                placeholder="选择该需求要采集的数据源绑定"
                style="width: 100%"
              >
                <el-option
                  v-for="b in bindings"
                  :key="b.demandSourceId"
                  :label="`${b.sourceKey} · ${b.sourceName || b.sourceId}${b.jobCount > 0 ? '（已有任务）' : ''}${b.status === '停用' ? '（停用）' : ''}`"
                  :value="b.demandSourceId"
                  :disabled="!!editingId || b.status === '停用' || b.jobCount > 0"
                >
                  <span class="mono">{{ b.sourceKey }}</span>
                  <span style="margin-left: 8px">{{ b.sourceName || b.sourceId }}</span>
                  <span class="muted" style="float: right">
                    {{ b.status === '停用' ? '停用' : b.jobCount > 0 ? '已有任务' : '可建任务' }}
                  </span>
                </el-option>
              </el-select>
              <div v-if="bindings.length" class="muted" style="margin-top: 4px">
                每个数据源绑定单独建一条任务；已关联任务或已停用的绑定不可选。
              </div>
              <div v-else class="muted" style="margin-top: 4px">
                该需求尚未创建数据源绑定，将按旧版默认数据源建任务。
              </div>
            </el-form-item>
            <el-form-item label="任务名称" prop="jobName">
              <el-input v-model="form.jobName" maxlength="100" placeholder="例如：角色清单每 5 分钟采集" />
            </el-form-item>
            <el-form-item label="Cron 表达式" prop="cronExpr">
              <el-input v-model="form.cronExpr" class="mono" placeholder="0 0/5 * * * ?" @input="previewCron" />
              <div class="cron-hint">
                <span class="muted">常用：每分钟 <el-link @click="setCron('0 * * * * ?')">0 * * * * ?</el-link></span>
                <span class="muted">· 每 5 分钟 <el-link @click="setCron('0 0/5 * * * ?')">0 0/5 * * * ?</el-link></span>
                <span class="muted">· 每天 2 点 <el-link @click="setCron('0 0 2 * * ?')">0 0 2 * * ?</el-link></span>
              </div>
            </el-form-item>
            <el-form-item label="Cron 预览">
              <div v-if="cronError" class="cron-error">{{ cronError }}</div>
              <el-space v-else direction="vertical" alignment="flex-start">
                <el-tag v-for="t in cronPreview" :key="t" size="small" type="info">{{ t }}</el-tag>
                <span v-if="!cronPreview.length" class="muted">输入表达式后预览未来 5 次执行时间</span>
              </el-space>
            </el-form-item>

            <el-divider content-position="left">执行参数</el-divider>
            <el-form-item label="超时（秒）">
              <el-input-number v-model="form.timeout" :min="30" :max="7200" />
            </el-form-item>
            <el-form-item label="失败重试">
              <el-space>
                <span>最多</span>
                <el-input-number v-model="form.retryTimes" :min="0" :max="10" controls-position="right" style="width: 100px" />
                <span>次，间隔</span>
                <el-input-number v-model="form.retryInterval" :min="0" :max="3600" controls-position="right" style="width: 110px" />
                <span>秒</span>
              </el-space>
            </el-form-item>
            <el-form-item label="并发上限">
              <el-input-number v-model="form.concurrency" :min="1" :max="10" />
            </el-form-item>
            <el-form-item label="前置任务">
              <el-select v-model="form.dependsOn" multiple filterable placeholder="DAG 依赖（可选）" style="width: 100%">
                <el-option v-for="j in jobs" :key="j.jobId" :label="`${j.jobName}（${j.jobId}）`" :value="j.jobId" />
              </el-select>
            </el-form-item>
            <el-form-item label="任务状态">
              <el-radio-group v-model="form.jobStatus">
                <el-radio-button value="启用">启用</el-radio-button>
                <el-radio-button value="停用">停用</el-radio-button>
              </el-radio-group>
            </el-form-item>
          </el-form>
        </el-card>
      </el-col>

      <el-col :xs="24" :md="9">
        <el-card shadow="never" header="关联需求快照">
          <el-alert
            v-if="selectedDemand && selectedDemand.mappingComplete === false"
            type="warning"
            :closable="false"
            show-icon
            style="margin-bottom: 10px"
            title="该需求技术映射待补全（缺少源字段/默认值），无法建任务或执行采集"
          >
            <template #default>
              <el-button link type="primary" @click="$router.push(`/demands/${selectedDemand.demandId}?mapping=1`)">
                前往需求详情补全技术映射
              </el-button>
            </template>
          </el-alert>
          <el-empty v-if="!selectedDemand" description="请选择需求" :image-size="60" />
          <el-descriptions v-else :column="1" border size="small">
            <el-descriptions-item label="demand_id"><span class="mono">{{ selectedDemand.demandId }}</span></el-descriptions-item>
            <el-descriptions-item label="需求名称">{{ selectedDemand.demandName }}</el-descriptions-item>
            <el-descriptions-item label="数据源">
              <template v-if="selectedBinding">
                <el-tag size="small" :type="selectedBinding.sourceKey === 'default' ? 'info' : 'primary'">
                  {{ selectedBinding.sourceKey }}
                </el-tag>
                <span class="mono" style="margin-left: 6px">{{ selectedBinding.sourceId }}</span>
                <span class="muted">（{{ sourceTypeLabel(selectedBinding.sourceType || selectedDemand.sourceType) }}）</span>
              </template>
              <template v-else-if="selectedDemand.sourceId"><span class="mono">{{ selectedDemand.sourceId }}</span>（{{ sourceTypeLabel(selectedDemand.sourceType) }}）</template>
              <span v-else class="muted">未关联</span>
            </el-descriptions-item>
            <el-descriptions-item label="优先级">P{{ selectedDemand.priority }}</el-descriptions-item>
            <el-descriptions-item label="技术映射">
              <el-tag v-if="selectedDemand.mappingComplete === false" size="small" type="warning">
                待补全（{{ selectedDemand.missingMappingCount || 0 }} 个字段）
              </el-tag>
              <el-tag v-else-if="selectedDemand.mappingComplete === true" size="small" type="success">完整</el-tag>
              <span v-else class="muted">-</span>
            </el-descriptions-item>
            <el-descriptions-item label="授权依据">{{ selectedDemand.authBasis }}</el-descriptions-item>
            <el-descriptions-item label="采集参数">
              <pre class="json">{{ pretty(selectedBinding ? selectedBinding.sourceConfig : selectedDemand.sourceConfig) }}</pre>
            </el-descriptions-item>
          </el-descriptions>
        </el-card>
      </el-col>
    </el-row>

    <div class="footer">
      <el-button type="primary" :loading="saving" :disabled="!demands.length || (!!selectedDemand && (!selectedDemand.sourceId || selectedDemand.mappingComplete === false)) || (bindings.length > 0 && !form.demandSourceId)" @click="save">{{ editingId ? '保存修改' : '保存任务' }}</el-button>
      <el-button @click="$router.back()">取消</el-button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, type FormInstance } from 'element-plus'
import SdPageHeader from '@/components/SdPageHeader.vue'
import { http } from '@/utils/request'
import type { DemandSourceBinding } from '@/api/credential'
import { sourceTypeLabel } from '@/utils/sourceType'
import { useUserStore } from '@/stores/user'

const route = useRoute()
const router = useRouter()
const user = useUserStore()
const editingId = computed(() => (route.params.id as string) || '')
const formRef = ref<FormInstance>()
const saving = ref(false)
const demands = ref<any[]>([])
const jobs = ref<any[]>([])
const bindings = ref<DemandSourceBinding[]>([])
const cronPreview = ref<string[]>([])
const cronError = ref('')

const form = reactive<any>({
  demandId: (route.query.demandId as string) || '',
  demandSourceId: (route.query.demandSourceId as string) || '',
  jobName: '',
  cronExpr: '0 0/5 * * * ?',
  retryTimes: 3,
  retryInterval: 60,
  timeout: 300,
  concurrency: 1,
  dependsOn: [],
  jobStatus: '停用',
  notifyUrl: '',
  execTypeDefault: 'manual'
})

const rules = {
  demandId: [{ required: true, message: '请选择关联需求', trigger: 'change' }],
  jobName: [{ required: true, message: '请输入任务名称', trigger: 'blur' }],
  cronExpr: [{ required: true, message: '请输入 Cron 表达式', trigger: 'blur' }]
}

const selectedDemand = computed(() => demands.value.find((d) => d.demandId === form.demandId))
const selectedBinding = computed(() => bindings.value.find((b) => b.demandSourceId === form.demandSourceId))

/** 加载需求的数据源绑定：未指定时自动选择唯一可用绑定（编辑态保留原绑定） */
async function loadBindings(preferId?: string, keepName = false) {
  const demandId = form.demandId
  bindings.value = []
  if (!demandId) {
    form.demandSourceId = ''
    return
  }
  try {
    bindings.value = await http.get<DemandSourceBinding[]>(`/demands/${demandId}/source-bindings`)
  } catch {
    bindings.value = []
  }
  const exists = (id?: string) => !!id && bindings.value.some((b) => b.demandSourceId === id)
  if (exists(preferId)) {
    form.demandSourceId = preferId as string
  } else if (!exists(form.demandSourceId)) {
    const available = bindings.value.filter((b) => b.status !== '停用' && !(b.jobCount && b.jobCount > 0))
    form.demandSourceId = available.length ? available[0].demandSourceId : ''
  }
  if (!keepName && !editingId.value && selectedDemand.value) {
    const b = bindings.value.find((x) => x.demandSourceId === form.demandSourceId)
    form.jobName =
      b && bindings.value.length > 1
        ? `${selectedDemand.value.demandName}·${b.sourceKey}·定时采集`
        : `${selectedDemand.value.demandName}·定时采集`
  }
}

async function onDemandChange() {
  form.demandSourceId = ''
  await loadBindings((route.query.demandSourceId as string) || undefined)
}

function pretty(v: any) {
  if (!v) return '-'
  try {
    return JSON.stringify(typeof v === 'string' ? JSON.parse(v) : v, null, 2)
  } catch {
    return String(v)
  }
}

function setCron(v: string) {
  form.cronExpr = v
  previewCron()
}

/** 字段匹配：支持 * ? 固定值 列表 区间 步长（覆盖平台常用表达式） */
function matchField(expr: string, value: number): boolean {
  if (expr === '*' || expr === '?') return true
  return expr.split(',').some((part) => {
    const [range, stepStr] = part.split('/')
    const step = stepStr ? Number(stepStr) : 1
    if (!Number.isFinite(step) || step <= 0) return false
    if (range === '*' || range === '') return value % step === 0
    if (range.includes('-')) {
      const [a, b] = range.split('-').map(Number)
      return value >= a && value <= b && (value - a) % step === 0
    }
    const fixed = Number(range)
    return Number.isFinite(fixed) && value === fixed
  })
}

function previewCron() {
  cronError.value = ''
  cronPreview.value = []
  const parts = form.cronExpr.trim().split(/\s+/)
  if (parts.length < 6) {
    cronError.value = 'Cron 至少 6 段（秒 分 时 日 月 周），如 0 0/5 * * * ?'
    return
  }
  const [sec, min, hour, dom, month, dow] = parts
  const results: string[] = []
  const cursor = new Date()
  cursor.setSeconds(0, 0)
  cursor.setMinutes(cursor.getMinutes() + 1)
  const limit = 366 * 24 * 60
  for (let i = 0; i < limit && results.length < 5; i++) {
    if (
      matchField(sec, cursor.getSeconds()) &&
      matchField(min, cursor.getMinutes()) &&
      matchField(hour, cursor.getHours()) &&
      matchField(dom, cursor.getDate()) &&
      matchField(month, cursor.getMonth() + 1) &&
      matchField(dow, cursor.getDay())
    ) {
      results.push(cursor.toLocaleString('zh-CN', { hour12: false }))
    }
    cursor.setMinutes(cursor.getMinutes() + 1)
  }
  cronPreview.value = results
  if (!results.length) cronError.value = '未来一年内无匹配执行时间，请检查表达式'
}

async function save() {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return
  if (selectedDemand.value && !selectedDemand.value.sourceId) {
    ElMessage.error('该需求未关联数据源，无法创建采集任务')
    return
  }
  if (bindings.value.length > 0 && !form.demandSourceId) {
    ElMessage.error('请选择该需求的数据源绑定（已关联任务或停用的绑定不可选）')
    return
  }
  if (selectedDemand.value && selectedDemand.value.mappingComplete === false) {
    ElMessage.error('该需求技术映射待补全，请先前往需求详情补全技术映射')
    return
  }
  if (cronError.value) {
    ElMessage.error(cronError.value)
    return
  }
  saving.value = true
  try {
    const payload = { ...form, demandSourceId: form.demandSourceId || undefined }
    if (editingId.value) {
      await http.put(`/jobs/${editingId.value}`, payload)
      ElMessage.success('任务已更新')
      router.replace(`/jobs/${editingId.value}`)
      return
    }
    const created = await http.post<any>('/jobs', payload)
    ElMessage.success(`任务已创建：${created.jobId}`)
    router.replace(`/jobs/${created.jobId}`)
  } finally {
    saving.value = false
  }
}

onMounted(async () => {
  try {
    demands.value = await http.get('/demands/job-candidates')
  } catch {
    demands.value = []
  }
  try {
    const data = await http.get<any>('/jobs', { page: 1, pageSize: 200 })
    jobs.value = data.list || []
  } catch {
    jobs.value = []
  }
  if (editingId.value) {
    try {
      const detail = await http.get<any>(`/jobs/${editingId.value}`)
      const job = detail.job
      // 主业务线：任务编辑仅本人创建的任务（管理者不受限）
      if (!user.canOperateOwner(job?.ownerId)) {
        ElMessage.error('仅可编辑本人创建的任务')
        router.replace(`/jobs/${editingId.value}`)
        return
      }
      if (job?.demandId && !demands.value.some((d) => d.demandId === job.demandId)) {
        try {
          const d = await http.get<any>(`/demands/${job.demandId}`)
          if (d?.demand) {
            demands.value = [{
              ...d.demand,
              sourceId: d.demand.sourceId || job.sourceId,
              mappingComplete: d.mappingComplete,
              missingMappingCount: (d.missingSourceFields || []).length
            }, ...demands.value]
          }
        } catch {
          /* 需求快照加载失败不影响任务配置展示 */
        }
      }
      let deps: string[] = []
      try {
        deps = JSON.parse(job.dependsOn || '[]')
      } catch {
        deps = []
      }
      Object.assign(form, {
        demandId: job.demandId,
        demandSourceId: job.demandSourceId || '',
        jobName: job.jobName,
        cronExpr: job.cronExpr,
        retryTimes: job.retryTimes ?? 3,
        retryInterval: job.retryInterval ?? 60,
        timeout: job.timeout ?? 300,
        concurrency: job.concurrency ?? 1,
        dependsOn: Array.isArray(deps) ? deps : [],
        jobStatus: job.jobStatus || '停用',
        notifyUrl: job.notifyUrl || '',
        execTypeDefault: job.execTypeDefault || 'manual'
      })
      jobs.value = jobs.value.filter((j) => j.jobId !== editingId.value)
      await loadBindings(job.demandSourceId || undefined, true)
    } catch (e: any) {
      ElMessage.error(e?.message || '加载任务失败')
      router.replace('/jobs')
      return
    }
  } else if (form.demandId) {
    await loadBindings((route.query.demandSourceId as string) || undefined)
  }
  previewCron()
})
</script>

<style scoped>
.cron-hint {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  font-size: 12px;
  margin-top: 4px;
}
.cron-error {
  color: #dc2626;
  font-size: 13px;
}
.footer {
  display: flex;
  justify-content: center;
  gap: 10px;
  margin-top: 16px;
}
</style>
