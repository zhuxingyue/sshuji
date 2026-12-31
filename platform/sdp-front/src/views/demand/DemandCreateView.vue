<template>
  <div class="page">
    <SdPageHeader :title="editingId ? '需求编辑' : '需求登记'" :subtitle="editingId ? '修改需求内容/字段映射后提交：版本 +1 并重新进入待审核' : 'Step 1 基本信息 → Step 2 字段清单 → Step 3 授权依据 → Step 4 确认提交'" back />

    <el-card shadow="never">
      <el-steps :active="step" finish-status="success" align-center style="margin-bottom: 22px">
        <el-step title="基本信息" />
        <el-step title="字段清单" />
        <el-step title="授权依据" />
        <el-step title="确认提交" />
      </el-steps>

      <el-form ref="formRef" :model="form" label-width="120px" :rules="rules">
        <!-- Step 1 -->
        <div v-show="step === 0">
          <el-form-item label="需求名称" prop="demandName">
            <el-input v-model="form.demandName" maxlength="100" show-word-limit placeholder="例如：平台角色清单采集" />
          </el-form-item>
          <el-form-item label="优先级" prop="priority">
            <el-rate v-model="form.priority" :max="5" show-text :texts="['最低', '较低', '普通', '较高', '最高']" />
          </el-form-item>
          <el-form-item label="需求说明">
            <SdRichEditor
              v-model="form.descHtml"
              :min-height="170"
              :image-scope="editingId ? { demandId: editingId } : { draftKey }"
              placeholder="采集目的、使用方、更新频率、字段口径等，可加粗、列表、表格排版，支持粘贴或拖入图片"
            />
          </el-form-item>
          <el-form-item label="需求附件">
            <div class="attach-block">
              <el-upload
                :http-request="uploadAttachment"
                :show-file-list="false"
                :before-upload="beforeUpload"
                :accept="ACCEPT_EXT"
                multiple
              >
                <el-button plain :icon="Upload">上传附件</el-button>
              </el-upload>
              <div class="muted attach-tip">
                支持 文档 / 表格 / 图片 / 压缩包 / 文本，单个文件 ≤ 20MB；提交前附件暂存草稿区，提交需求后自动关联。
              </div>
              <el-table v-if="attachments.length" :data="attachments" size="small" border class="attach-table">
                <el-table-column label="文件名" min-width="200" show-overflow-tooltip>
                  <template #default="{ row }">
                    <el-icon class="attach-icon"><Document /></el-icon>
                    <span>{{ row.fileName }}</span>
                  </template>
                </el-table-column>
                <el-table-column label="大小" width="96">
                  <template #default="{ row }">{{ formatSize(row.fileSize) }}</template>
                </el-table-column>
                <el-table-column prop="uploaderId" label="上传人" width="120" />
                <el-table-column label="上传时间" width="168">
                  <template #default="{ row }">{{ (row.createTime || '').replace('T', ' ').slice(0, 19) }}</template>
                </el-table-column>
                <el-table-column label="操作" width="120" align="center">
                  <template #default="{ row }">
                    <el-button link type="primary" @click="downloadAttachment(row)">下载</el-button>
                    <el-button link type="danger" @click="removeAttachment(row)">删除</el-button>
                  </template>
                </el-table-column>
              </el-table>
            </div>
          </el-form-item>
        </div>

        <!-- Step 2 字段清单 -->
        <div v-show="step === 1">
          <div class="toolbar field-toolbar">
            <el-button type="primary" plain :icon="Plus" @click="addTable()">添加表</el-button>
            <span class="muted">按结果表维护字段：添加表会在当前表下方生成新表；单结果表时结果表名可留空（默认表）。目标字段为业务口径，同一结果表内唯一、不同结果表可重名；业务含义默认跟随目标字段，可单独修改。</span>
          </div>
          <div v-for="(tb, ti) in fieldTables" :key="tb.uid" class="field-table-card">
            <div class="field-table-head">
              <div class="field-table-title">
                <span class="ft-index">结果表 {{ ti + 1 }}</span>
                <el-input
                  v-model="tb.tableKey"
                  size="small"
                  class="ft-key-input"
                  placeholder="单表留空；多表填结果表名"
                />
              </div>
              <el-button v-if="fieldTables.length > 1" link type="danger" @click="removeTable(ti)">删除表</el-button>
            </div>
            <el-table :data="tb.fields" size="small" border empty-text="请添加字段">
              <el-table-column width="180">
                <template #header><span>目标字段<span class="req-mark">*</span></span></template>
                <template #default="{ row }">
                  <el-input
                    :model-value="row.resultField"
                    size="small"
                    maxlength="255"
                    @update:model-value="(v: string) => onResultFieldInput(row, v)"
                  />
                </template>
              </el-table-column>
              <el-table-column label="源字段" width="180">
                <template #default="{ row }"><el-input v-model="row.sourceField" size="small" placeholder="选填，可由执行者补全" /></template>
              </el-table-column>
              <el-table-column label="数据类型" width="120">
                <template #default="{ row }">
                  <el-select v-model="row.dataType" size="small">
                    <el-option v-for="t in ['字符串', '整数', '小数', '日期', '布尔']" :key="t" :label="t" :value="t" />
                  </el-select>
                </template>
              </el-table-column>
              <el-table-column label="转换规则" min-width="170">
                <template #default="{ row }">
                  <el-input v-model="row.transformRule" size="small" placeholder="trim|lower / date:yyyy-MM-dd" />
                </template>
              </el-table-column>
              <el-table-column label="校验规则" min-width="170">
                <template #default="{ row }">
                  <el-input v-model="row.validateRule" size="small" placeholder="notNull;maxLen:32;regex:^\\d+$" />
                </template>
              </el-table-column>
              <el-table-column label="必填" width="70" align="center">
                <template #default="{ row }"><el-checkbox v-model="row.isRequired" /></template>
              </el-table-column>
              <el-table-column label="业务含义" min-width="140">
                <template #default="{ row }">
                  <el-input v-model="row.bizMeaning" size="small" maxlength="255" placeholder="默认同目标字段，可修改" />
                </template>
              </el-table-column>
              <el-table-column label="操作" width="70" align="center">
                <template #default="{ $index }">
                  <el-button link type="danger" :disabled="tb.fields.length <= 1" @click="tb.fields.splice($index, 1)">
                    删除
                  </el-button>
                </template>
              </el-table-column>
            </el-table>
            <div class="field-add-row">
              <el-button link type="primary" :icon="Plus" @click="addField(ti)">添加字段</el-button>
              <el-button link type="primary" :icon="Plus" @click="addTable(ti + 1)">在当前表下方添加表</el-button>
            </div>
          </div>
        </div>

        <!-- Step 3 授权依据 -->
        <div v-show="step === 2">
          <el-form-item label="授权依据" prop="authBasis">
            <el-input v-model="form.authBasis" placeholder="合同 / 协议 / 内部审批单编号，例如：自有系统" />
            <div class="muted" style="font-size: 12px">合规硬门禁字段：缺失将阻断提交（前端提示 + 后端强校验）。</div>
          </el-form-item>
          <el-form-item label="允许用途">
            <el-select v-model="form.usageLimit" multiple clearable placeholder="留空表示不限制用途" style="width: 100%">
              <el-option v-for="p in PURPOSES" :key="p" :label="p" :value="p" />
            </el-select>
            <div class="muted" style="font-size: 12px">结果导出必须登记用途，且不得超出此处声明的范围；留空表示不限制。</div>
          </el-form-item>
          <el-form-item label="共享范围上限">
            <el-select v-model="form.shareScope" style="width: 100%">
              <el-option v-for="s in SHARE_SCOPES" :key="s" :label="s" :value="s" />
            </el-select>
            <div class="muted" style="font-size: 12px">导出时登记的共享范围不得超出该上限（默认「部门内」）。</div>
          </el-form-item>
          <el-form-item label="涉及数据出境">
            <el-switch v-model="form.crossBorder" />
            <span class="muted" style="margin-left: 8px; font-size: 12px">
              声明后需由合规角色完成出境安全评估；评估通过前不得按出境方式导出。
            </span>
          </el-form-item>
          <el-alert
            type="info"
            :closable="false"
            show-icon
            title="后续流程"
            description="提交后进入待审核；审核通过后可在需求列表点击「关联数据源」选择已有数据源，再点击「建任务」创建采集任务。"
            style="margin-top: 16px"
          />
        </div>

        <!-- Step 4 -->
        <div v-show="step === 3">
          <el-descriptions :column="2" border>
            <el-descriptions-item label="需求名称">{{ form.demandName }}</el-descriptions-item>
            <el-descriptions-item label="授权依据">{{ form.authBasis || '未填写' }}</el-descriptions-item>
            <el-descriptions-item label="优先级">P{{ form.priority }}</el-descriptions-item>
            <el-descriptions-item label="允许用途">{{ usageLimitText }}</el-descriptions-item>
            <el-descriptions-item label="共享范围上限">{{ form.shareScope }}</el-descriptions-item>
            <el-descriptions-item label="涉及数据出境">{{ form.crossBorder ? '是（需合规评估）' : '否' }}</el-descriptions-item>
            <el-descriptions-item label="结果表数量">{{ fieldTables.length }}</el-descriptions-item>
            <el-descriptions-item label="字段数量">{{ totalFields }}</el-descriptions-item>
            <el-descriptions-item label="需求附件">
              {{ attachments.length ? `${attachments.length} 个` : '无' }}
            </el-descriptions-item>
            <el-descriptions-item label="需求说明" :span="2">{{ descPreview }}</el-descriptions-item>
          </el-descriptions>
          <el-alert type="info" :closable="false" show-icon style="margin-top: 14px"
            :title="editingId ? '提交后版本 +1 并回到「待审核」，审核通过后重新进入后续流程。' : '提交后状态变为「待审核」；审核通过后先「关联数据源」再「建任务」。'" />
        </div>
      </el-form>

      <div class="footer">
        <el-button v-if="step > 0" @click="step--">上一步</el-button>
        <el-button v-if="step < 3" type="primary" @click="next">下一步</el-button>
        <el-button v-else type="primary" :loading="submitting" @click="submit">{{ editingId ? '提交审核' : '提交审核' }}</el-button>
        <el-button @click="$router.back()">取消</el-button>
      </div>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, type FormInstance, type UploadRequestOptions } from 'element-plus'
import { Document, Plus, Upload } from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import SdRichEditor from '@/components/SdRichEditor.vue'
import { http } from '@/utils/request'
import { useUserStore } from '@/stores/user'

const router = useRouter()
const route = useRoute()
const user = useUserStore()
const editingId = computed(() => (route.params.id as string) || '')
const step = ref(0)
const submitting = ref(false)
const formRef = ref<FormInstance>()

/** 附件：登记草稿态以 draftKey 归属，提交后才绑定 demandId */
const MAX_ATTACH_SIZE = 20 * 1024 * 1024
const ALLOWED_EXT = [
  'pdf', 'doc', 'docx', 'xls', 'xlsx', 'ppt', 'pptx', 'txt', 'md', 'csv',
  'png', 'jpg', 'jpeg', 'gif', 'webp', 'bmp',
  'zip', 'rar', '7z', 'json', 'xml', 'sql', 'log'
]
const ACCEPT_EXT = ALLOWED_EXT.map((e) => `.${e}`).join(',')
const attachments = ref<any[]>([])
const draftKey = ref(
  typeof crypto !== 'undefined' && crypto.randomUUID ? crypto.randomUUID() : 'draft-' + Date.now().toString(36)
)

interface FieldRow {
  resultField: string
  sourceField?: string
  dataType: string
  transformRule?: string
  validateRule?: string
  defaultValue?: string
  isRequired: boolean
  bizMeaning?: string
  /** 上一次的目标字段，用于判断业务含义是否仍处于「跟随」状态 */
  lastResultField?: string
}

interface FieldTable {
  uid: number
  tableKey: string
  fields: FieldRow[]
}

let tableSeed = 0

function newField(required = false): FieldRow {
  return { resultField: '', lastResultField: '', sourceField: '', dataType: '字符串', isRequired: required }
}

/** 业务含义默认跟随目标字段：未手动改过（或已清空）时随目标字段变化，手动修改后不再覆盖 */
function onResultFieldInput(row: FieldRow, value: string) {
  const prev = String(row.lastResultField ?? '').trim()
  const meaning = String(row.bizMeaning || '').trim()
  row.resultField = value
  if (!meaning || meaning === prev) {
    row.bizMeaning = value
  }
  row.lastResultField = value
}

function newTable(): FieldTable {
  return { uid: ++tableSeed, tableKey: '', fields: [newField(true)] }
}

const fieldTables = ref<FieldTable[]>([newTable()])
const totalFields = computed(() => fieldTables.value.reduce((n, t) => n + t.fields.length, 0))

const form = reactive<any>({
  demandName: '',
  resultTableName: '',
  authBasis: '',
  priority: 3,
  descHtml: '',
  usageLimit: [] as string[],
  shareScope: '部门内',
  crossBorder: false
})

/** FR-08 用途与共享限制：与后端 UsagePolicyService 枚举同源 */
const PURPOSES = ['内部分析', '报表统计', '模型训练', '对外服务', '二次交易']
const SHARE_SCOPES = ['仅本人', '部门内', '跨部门', '对外共享']

const usageLimitText = computed(() => (form.usageLimit?.length ? form.usageLimit.join('、') : '不限制'))

/** 兼容后端返回的逗号分隔字符串与数组两种形态 */
function parseUsageLimit(raw: any): string[] {
  if (Array.isArray(raw)) return raw.map((v) => String(v).trim()).filter(Boolean)
  if (!raw) return []
  return String(raw)
    .split(/[,;、]/)
    .map((v) => v.trim())
    .filter(Boolean)
}

const rules = {
  demandName: [{ required: true, message: '请输入需求名称', trigger: 'blur' }],
  authBasis: [{ required: true, message: '授权依据为合规硬门禁，必填', trigger: 'blur' }]
}

/** 确认页用纯文本预览富文本内容 */
const descPreview = computed(() => {
  if (!form.descHtml) return '未填写'
  const text = String(form.descHtml)
    .replace(/<[^>]+>/g, ' ')
    .replace(/&nbsp;/g, ' ')
    .replace(/\s+/g, ' ')
    .trim()
  if (!text) return '未填写'
  return text.length > 200 ? text.slice(0, 200) + '…' : text
})

function escapeHtml(text: string) {
  return text.replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c] as string))
}

function formatSize(size?: number) {
  if (!size) return '-'
  if (size < 1024) return `${size} B`
  if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`
  return `${(size / 1024 / 1024).toFixed(1)} MB`
}

function beforeUpload(file: File) {
  const ext = file.name.includes('.') ? file.name.split('.').pop()!.toLowerCase() : ''
  if (!ALLOWED_EXT.includes(ext)) {
    ElMessage.error(`不支持的附件类型：${ext || file.name}`)
    return false
  }
  if (file.size > MAX_ATTACH_SIZE) {
    ElMessage.error('附件不能超过 20MB')
    return false
  }
  return true
}

async function uploadAttachment(options: UploadRequestOptions) {
  const data = new FormData()
  data.append('file', options.file)
  if (editingId.value) {
    data.append('demandId', editingId.value)
  } else {
    data.append('draftKey', draftKey.value)
  }
  const created = await http.post<any>('/demands/attachments', data)
  attachments.value = [created, ...attachments.value]
  ElMessage.success(`附件已上传：${created.fileName}`)
}

async function downloadAttachment(row: any) {
  const url = row.url || (await http.get<any>(`/demands/attachments/${row.attachmentId}/url`))?.url
  if (url) {
    window.open(url, '_blank', 'noopener')
  } else {
    ElMessage.error('下载地址获取失败')
  }
}

async function removeAttachment(row: any) {
  await http.delete(`/demands/attachments/${row.attachmentId}`)
  attachments.value = attachments.value.filter((a) => a.attachmentId !== row.attachmentId)
  ElMessage.success('附件已删除')
}

function addTable(index?: number) {
  const tb = newTable()
  if (index === undefined || index >= fieldTables.value.length) {
    fieldTables.value.push(tb)
  } else {
    fieldTables.value.splice(Math.max(index, 0), 0, tb)
  }
}

function removeTable(index: number) {
  if (fieldTables.value.length <= 1) return
  fieldTables.value.splice(index, 1)
}

function addField(tableIndex: number) {
  fieldTables.value[tableIndex].fields.push(newField())
}

async function next() {
  if (step.value === 0) {
    const ok = await formRef.value?.validateField(['demandName']).catch(() => false)
    if (!ok) return
  }
  if (step.value === 1) {
    const multi = fieldTables.value.length > 1
    const seenKeys = new Set<string>()
    for (let ti = 0; ti < fieldTables.value.length; ti++) {
      const tb = fieldTables.value[ti]
      const key = String(tb.tableKey || '').trim()
      if (key && !/^[A-Za-z0-9_]{1,40}$/.test(key)) {
        ElMessage.error(`结果表 ${ti + 1} 的结果表名只能包含字母、数字和下划线且不超过 40 位`)
        return
      }
      if (multi) {
        if (!key) {
          ElMessage.error(`多结果表场景下结果表 ${ti + 1} 必须填写结果表名`)
          return
        }
        if (seenKeys.has(key)) {
          ElMessage.error(`结果表名重复：${key}`)
          return
        }
        seenKeys.add(key)
      }
      const invalid = tb.fields.some((f) => !String(f.resultField || '').trim())
      if (invalid) {
        ElMessage.error(`结果表 ${ti + 1} 存在未填写目标字段的行`)
        return
      }
      // 目标字段：同一结果表内唯一（跨表可重名），长度 ≤ 255
      const seenFields = new Set<string>()
      for (const f of tb.fields) {
        const rf = String(f.resultField || '').trim()
        if (rf.length > 255) {
          ElMessage.error(`结果表 ${ti + 1} 目标字段超过 255 个字符：${rf.slice(0, 32)}…`)
          return
        }
        const lower = rf.toLowerCase()
        if (seenFields.has(lower)) {
          ElMessage.error(`结果表 ${ti + 1} 目标字段重复：${rf}`)
          return
        }
        seenFields.add(lower)
      }
    }
  }
  if (step.value === 2) {
    if (!form.authBasis) {
      ElMessage.error('授权依据缺失，无法继续（合规硬门禁）')
      return
    }
  }
  step.value++
}

async function submit() {
  submitting.value = true
  try {
    const payload = {
      demandName: form.demandName,
      resultTableName: editingId.value ? form.resultTableName || undefined : undefined,
      authBasis: form.authBasis,
      priority: form.priority,
      usageLimit: form.usageLimit,
      shareScope: form.shareScope,
      crossBorder: form.crossBorder,
      descHtml: form.descHtml || undefined,
      attachmentIds: attachments.value.map((a) => a.attachmentId),
      // 新建时靠草稿键把正文内嵌图片一并绑定到新需求
      draftKey: editingId.value ? undefined : draftKey.value,
      fieldList: fieldTables.value.flatMap((tb) => {
        const tableKey = String(tb.tableKey || '').trim() || undefined
        return tb.fields.map((f) => ({
          resultField: f.resultField,
          tableKey,
          sourceField: f.sourceField,
          dataType: f.dataType,
          transformRule: f.transformRule,
          validateRule: f.validateRule,
          defaultValue: f.defaultValue,
          isRequired: !!f.isRequired,
          bizMeaning: f.bizMeaning || undefined
        }))
      })
    }
    if (editingId.value) {
      await http.put(`/demands/${editingId.value}`, payload)
      ElMessage.success('需求已提交审核（版本 +1）')
      router.replace(`/demands/${editingId.value}`)
      return
    }
    const created = await http.post<any>('/demands', payload)
    ElMessage.success(`需求已提交审核：${created.demandId}`)
    router.replace(`/demands/${created.demandId}`)
  } finally {
    submitting.value = false
  }
}

async function loadDemand() {
  const data = await http.get<any>(`/demands/${editingId.value}`)
  const d = data.demand
  // 主业务线：需求编辑仅本人创建的数据（管理者不受限）
  if (!user.canOperateOwner(d?.ownerId)) {
    ElMessage.error('仅可编辑本人创建的需求')
    router.replace(`/demands/${editingId.value}`)
    return
  }
  form.demandName = d.demandName
  form.resultTableName = d.resultTableName || ''
  form.authBasis = d.authBasis
  form.priority = d.priority || 3
  form.usageLimit = parseUsageLimit(d.usageLimit)
  form.shareScope = d.shareScope || '部门内'
  form.crossBorder = d.crossBorder === 1 || d.crossBorder === true
  form.descHtml = d.descHtml || (d.remark ? `<p>${escapeHtml(d.remark)}</p>` : '')
  attachments.value = data.attachments || []
  const groups: FieldTable[] = []
  const groupMap = new Map<string, FieldTable>()
  for (const f of data.fieldList || []) {
    const key = String(f.tableKey || '').trim()
    let g = groupMap.get(key)
    if (!g) {
      g = { uid: ++tableSeed, tableKey: key, fields: [] }
      groupMap.set(key, g)
      groups.push(g)
    }
    g.fields.push({
      resultField: f.resultField || '',
      lastResultField: f.resultField || '',
      sourceField: f.sourceField || '',
      dataType: f.dataType || '字符串',
      transformRule: f.transformRule || '',
      validateRule: f.validateRule || '',
      defaultValue: f.defaultValue || '',
      isRequired: !!f.isRequired,
      bizMeaning: f.bizMeaning || ''
    })
  }
  fieldTables.value = groups.length ? groups : [newTable()]
}

onMounted(async () => {
  if (editingId.value) {
    await loadDemand()
  }
})
</script>

<style scoped>
.footer {
  display: flex;
  justify-content: center;
  gap: 10px;
  margin-top: 20px;
}

.attach-block {
  width: 100%;
}

.attach-tip {
  margin-top: 6px;
  font-size: 12px;
}

.attach-table {
  margin-top: 10px;
}

.attach-icon {
  margin-right: 4px;
  vertical-align: -2px;
  color: var(--el-text-color-secondary);
}

/* 必填标识：星号统一标红 */
.req-mark {
  margin-left: 3px;
  color: #ef4444;
  font-style: normal;
  font-weight: 700;
}

:deep(.el-form-item.is-required:not(.is-no-asterisk).asterisk-left > .el-form-item__label::before) {
  color: #ef4444 !important;
  font-weight: 700;
}

.field-toolbar {
  margin-bottom: 12px;
}

.field-table-card {
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  padding: 12px;
  margin-bottom: 14px;
  background: var(--el-fill-color-blank);
}

.field-table-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
}

.field-table-title {
  display: flex;
  align-items: center;
  gap: 10px;
  flex: 1;
}

.ft-index {
  font-weight: 600;
  color: var(--el-text-color-primary);
  white-space: nowrap;
}

.ft-key-input {
  width: 280px;
}

.field-add-row {
  display: flex;
  align-items: center;
  gap: 16px;
  margin-top: 8px;
  padding: 4px 8px;
  border: 1px dashed var(--el-border-color);
  border-radius: 6px;
  background: var(--el-fill-color-light);
}
</style>
