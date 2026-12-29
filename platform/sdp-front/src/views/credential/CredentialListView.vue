<template>
  <div class="page">
    <SdPageHeader title="凭证中心" subtitle="出站凭据独立加密托管、引用保护与轮换，明文不回显">
      <template #actions>
        <el-button v-if="user.hasPerm('credential:manage')" type="primary" :icon="Plus" @click="openCreate">
          新建凭证
        </el-button>
      </template>
    </SdPageHeader>

    <div class="page-card">
      <div class="toolbar">
        <el-select v-model="query.authType" placeholder="全部认证类型" clearable style="width: 200px" @change="search">
          <el-option v-for="t in authTypes" :key="t.authType" :label="t.label" :value="t.authType" />
        </el-select>
        <el-select v-model="query.status" placeholder="全部状态" clearable style="width: 130px" @change="search">
          <el-option label="启用" value="启用" />
          <el-option label="停用" value="停用" />
        </el-select>
        <el-input v-model="query.keyword" placeholder="名称 / 账号" clearable style="width: 220px" @keyup.enter="search" />
        <el-button type="primary" :icon="Search" @click="search">查询</el-button>
        <el-button :icon="RefreshLeft" @click="reset">重置</el-button>
      </div>

      <SdStateView :loading="loading" :error="!!error" :error-text="error" :empty="!loading && !list.length" empty-text="暂无凭证" @retry="load">
        <el-table :data="list" stripe>
          <el-table-column prop="credentialId" label="credential_id" width="185">
            <template #default="{ row }"><span class="mono">{{ row.credentialId }}</span></template>
          </el-table-column>
          <el-table-column prop="credentialName" label="凭证名称" min-width="170" show-overflow-tooltip />
          <el-table-column label="认证类型" width="150">
            <template #default="{ row }">
              <el-tag size="small">{{ row.authTypeLabel || row.authType }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="账号 / 标识" min-width="140" show-overflow-tooltip>
            <template #default="{ row }"><span class="mono">{{ row.maskedAccount || '-' }}</span></template>
          </el-table-column>
          <el-table-column label="状态" width="85">
            <template #default="{ row }">
              <el-tag size="small" :type="row.status === '启用' ? 'success' : 'info'">{{ row.status }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="引用" width="80">
            <template #default="{ row }">
              <el-link v-if="row.referencedCount" type="primary" @click="openUsages(row)">{{ row.referencedCount }}</el-link>
              <span v-else>0</span>
            </template>
          </el-table-column>
          <el-table-column label="过期时间" width="160">
            <template #default="{ row }">{{ fmtTime(row.expireTime) }}</template>
          </el-table-column>
          <el-table-column label="创建人" width="110" show-overflow-tooltip>
            <template #default="{ row }">{{ row.ownerName || row.ownerId || '-' }}</template>
          </el-table-column>
          <el-table-column label="操作" width="250" fixed="right">
            <template #default="{ row }">
              <el-button v-if="user.hasPerm('credential:manage') && user.canOperateOwner(row.ownerId)" link @click="openEdit(row)">
                编辑
              </el-button>
              <el-button v-if="user.hasPerm('credential:manage') && user.canOperateOwner(row.ownerId)" link @click="openRotate(row)">
                轮换密钥
              </el-button>
              <el-button link @click="openUsages(row)">引用</el-button>
              <el-button v-if="user.hasPerm('credential:manage') && user.canOperateOwner(row.ownerId)" link type="danger" @click="remove(row)">
                删除
              </el-button>
            </template>
          </el-table-column>
        </el-table>
        <div class="pager">
          <el-pagination
            v-model:current-page="query.page"
            v-model:page-size="query.pageSize"
            :total="total"
            layout="total, prev, pager, next"
            @change="load"
          />
        </div>
      </SdStateView>
    </div>

    <el-dialog v-model="dialog.visible" :title="dialogTitle" width="640px" destroy-on-close>
      <el-form ref="formRef" :model="dialog" label-width="110px">
        <template v-if="dialog.mode !== 'rotate'">
          <el-form-item label="凭证名称" prop="credentialName" :rules="[{ required: true, message: '请输入凭证名称', trigger: 'blur' }]">
            <el-input v-model="dialog.credentialName" placeholder="例如：CRM 只读库账号" />
          </el-form-item>
          <el-form-item label="认证类型" prop="authType" :rules="[{ required: true, message: '请选择认证类型', trigger: 'change' }]">
            <el-select v-model="dialog.authType" :disabled="dialog.mode === 'edit'" style="width: 100%" @change="initFieldValues">
              <el-option v-for="t in authTypes" :key="t.authType" :label="`${t.label}（${t.authType}）`" :value="t.authType" />
            </el-select>
            <div v-if="currentTypeDef?.description" class="muted tip">{{ currentTypeDef.description }}</div>
          </el-form-item>
        </template>
        <el-form-item v-else label="认证类型">
          <el-tag>{{ currentTypeDef?.label || dialog.authType }}</el-tag>
          <div class="muted tip">轮换密钥即时生效：已绑定数据源下次运行时使用新值；敏感字段保持 ****** 或留空表示不修改。</div>
        </el-form-item>

        <template v-if="currentTypeDef && currentTypeDef.fields.length">
          <el-form-item
            v-for="f in currentTypeDef.fields"
            :key="f.key"
            :label="f.label"
            :required="f.required"
          >
            <template v-if="f.type === 'headers'">
              <div class="kv-list">
                <div v-for="(row, idx) in headerRows" :key="idx" class="kv-row">
                  <el-input v-model="row.key" placeholder="请求头名称，例如 Authorization" class="mono" style="width: 220px" />
                  <el-input v-model="row.value" placeholder="值（敏感）" class="mono" style="flex: 1" />
                  <el-button link type="danger" :icon="Delete" @click="headerRows.splice(idx, 1)" />
                </div>
                <el-button link type="primary" :icon="Plus" @click="headerRows.push({ key: '', value: '' })">添加请求头</el-button>
              </div>
            </template>
            <el-select v-else-if="f.type === 'select'" v-model="fieldValues[f.key]" style="width: 100%">
              <el-option v-for="o in f.options || []" :key="o" :label="o" :value="o" />
            </el-select>
            <el-input
              v-else
              v-model="fieldValues[f.key]"
              :type="f.type === 'password' ? 'password' : 'text'"
              :show-password="f.type === 'password'"
              :placeholder="f.placeholder"
              :class="{ mono: f.type !== 'password' }"
            />
          </el-form-item>
          <div v-if="dialog.mode !== 'create'" class="muted tip form-tip">
            敏感字段显示 <span class="mono">******</span> 或留空表示保持原值不变；输入新值即覆盖。
          </div>
        </template>
        <el-alert v-else type="info" :closable="false" title="该认证类型无需填写凭据字段" />

        <template v-if="dialog.mode !== 'rotate'">
          <el-form-item label="说明">
            <el-input v-model="dialog.description" type="textarea" :rows="2" placeholder="用途说明，例如：仅用于 CRM 只读查询" />
          </el-form-item>
          <el-form-item label="状态">
            <el-radio-group v-model="dialog.status">
              <el-radio-button value="启用">启用</el-radio-button>
              <el-radio-button value="停用">停用</el-radio-button>
            </el-radio-group>
          </el-form-item>
          <el-form-item label="过期时间">
            <el-date-picker
              v-model="dialog.expireTime"
              type="datetime"
              value-format="YYYY-MM-DD HH:mm:ss"
              placeholder="留空表示永不过期"
              style="width: 100%"
            />
          </el-form-item>
        </template>
      </el-form>
      <template #footer>
        <el-button @click="dialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">{{ dialog.mode === 'rotate' ? '确认轮换' : '保存' }}</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="usageDialog.visible" :title="`凭证引用（${usageDialog.credentialName || usageDialog.credentialId}）`" width="680px">
      <el-table :data="usageDialog.usages" size="small" empty-text="暂未被数据源引用">
        <el-table-column prop="sourceId" label="source_id" width="170">
          <template #default="{ row }">
            <el-link type="primary" class="mono" @click="$router.push(`/sources/${row.sourceId}`)">{{ row.sourceId }}</el-link>
          </template>
        </el-table-column>
        <el-table-column prop="sourceName" label="数据源名称" min-width="150" show-overflow-tooltip />
        <el-table-column label="类型" width="120">
          <template #default="{ row }">{{ sourceTypeLabel(row.sourceType) }}</template>
        </el-table-column>
        <el-table-column prop="status" label="状态" width="80" />
        <el-table-column label="创建人" width="100" show-overflow-tooltip>
          <template #default="{ row }">{{ row.ownerName || row.ownerId || '-' }}</template>
        </el-table-column>
      </el-table>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Delete, Plus, RefreshLeft, Search } from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import SdStateView from '@/components/SdStateView.vue'
import { credentialApi, type AuthTypeDef, type CredentialUsage, type CredentialView } from '@/api/credential'
import { sourceTypeLabel } from '@/utils/sourceType'
import { useUserStore } from '@/stores/user'

const user = useUserStore()
const loading = ref(false)
const saving = ref(false)
const error = ref('')
const list = ref<CredentialView[]>([])
const total = ref(0)
const authTypes = ref<AuthTypeDef[]>([])
const query = reactive({ page: 1, pageSize: 10, keyword: '', authType: '', status: '' })
const formRef = ref()

const dialog = reactive({
  visible: false,
  mode: 'create' as 'create' | 'edit' | 'rotate',
  credentialId: '',
  credentialName: '',
  authType: 'DB_PASSWORD',
  description: '',
  status: '启用',
  expireTime: '' as string | null
})
const fieldValues = reactive<Record<string, any>>({})
const headerRows = reactive<{ key: string; value: string }[]>([])

const usageDialog = reactive<{ visible: boolean; credentialId: string; credentialName: string; usages: CredentialUsage[] }>({
  visible: false,
  credentialId: '',
  credentialName: '',
  usages: []
})

const currentTypeDef = computed(() => authTypes.value.find((t) => t.authType === dialog.authType))
const dialogTitle = computed(() => {
  if (dialog.mode === 'create') return '新建凭证'
  if (dialog.mode === 'rotate') return `轮换密钥：${dialog.credentialName}`
  return `编辑凭证：${dialog.credentialName}`
})

function fmtTime(v?: string | null) {
  if (!v) return '-'
  return String(v).replace('T', ' ').slice(0, 19)
}

async function loadTypes() {
  try {
    authTypes.value = await credentialApi.types()
  } catch {
    authTypes.value = []
  }
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const data = await credentialApi.page({
      page: query.page,
      pageSize: query.pageSize,
      keyword: query.keyword || undefined,
      authType: query.authType || undefined,
      status: query.status || undefined
    })
    list.value = data.list
    total.value = data.total
  } catch (e: any) {
    error.value = e?.message || '加载失败'
  } finally {
    loading.value = false
  }
}

function search() {
  query.page = 1
  load()
}

function reset() {
  query.keyword = ''
  query.authType = ''
  query.status = ''
  search()
}

function initFieldValues() {
  for (const k of Object.keys(fieldValues)) delete fieldValues[k]
  headerRows.splice(0, headerRows.length)
  const def = currentTypeDef.value
  if (!def) return
  for (const f of def.fields) {
    if (f.type === 'headers') {
      headerRows.push({ key: '', value: '' })
    } else if (f.type === 'select') {
      fieldValues[f.key] = f.options?.length ? f.options[0] : ''
    } else {
      fieldValues[f.key] = ''
    }
  }
}

function loadSecretConfigToForm(secretConfig?: Record<string, any>) {
  initFieldValues()
  const cfg = secretConfig || {}
  const def = currentTypeDef.value
  if (!def) return
  for (const f of def.fields) {
    if (f.type === 'headers') {
      headerRows.splice(0, headerRows.length)
      const headers = cfg[f.key]
      if (headers && typeof headers === 'object' && !Array.isArray(headers)) {
        for (const [key, value] of Object.entries(headers)) {
          headerRows.push({ key, value: value == null ? '' : String(value) })
        }
      }
      if (!headerRows.length) headerRows.push({ key: '', value: '' })
    } else if (cfg[f.key] !== undefined && cfg[f.key] !== null) {
      fieldValues[f.key] = String(cfg[f.key])
    }
  }
}

function openCreate() {
  if (!authTypes.value.length) loadTypes()
  Object.assign(dialog, {
    visible: true,
    mode: 'create',
    credentialId: '',
    credentialName: '',
    authType: authTypes.value.some((t) => t.authType === 'DB_PASSWORD')
      ? 'DB_PASSWORD'
      : authTypes.value[0]?.authType || 'NONE',
    description: '',
    status: '启用',
    expireTime: null
  })
  initFieldValues()
}

async function openEdit(row: CredentialView) {
  if (!authTypes.value.length) await loadTypes()
  const detail = await credentialApi.detail(row.credentialId)
  Object.assign(dialog, {
    visible: true,
    mode: 'edit',
    credentialId: detail.credentialId,
    credentialName: detail.credentialName,
    authType: detail.authType,
    description: detail.description || '',
    status: detail.status || '启用',
    expireTime: detail.expireTime || null
  })
  loadSecretConfigToForm(detail.secretConfig)
}

async function openRotate(row: CredentialView) {
  if (!authTypes.value.length) await loadTypes()
  const detail = await credentialApi.detail(row.credentialId)
  Object.assign(dialog, {
    visible: true,
    mode: 'rotate',
    credentialId: detail.credentialId,
    credentialName: detail.credentialName,
    authType: detail.authType,
    description: detail.description || '',
    status: detail.status || '启用',
    expireTime: detail.expireTime || null
  })
  loadSecretConfigToForm(detail.secretConfig)
}

function buildSecretConfig(): Record<string, any> | null {
  const def = currentTypeDef.value
  const out: Record<string, any> = {}
  if (!def) return out
  for (const f of def.fields) {
    if (f.type === 'headers') {
      const headers: Record<string, string> = {}
      for (const row of headerRows) {
        const key = String(row.key || '').trim()
        if (!key) continue
        headers[key] = String(row.value ?? '')
      }
      if (f.required && !Object.keys(headers).length) {
        ElMessage.error(`请填写：${f.label}`)
        return null
      }
      if (Object.keys(headers).length) out[f.key] = headers
      continue
    }
    const raw = fieldValues[f.key]
    const value = raw == null ? '' : String(raw).trim()
    if (!value) {
      if (f.required) {
        ElMessage.error(`请填写：${f.label}`)
        return null
      }
      continue
    }
    out[f.key] = value
  }
  return out
}

async function save() {
  if (dialog.mode !== 'rotate') {
    const valid = await formRef.value?.validate().catch(() => false)
    if (!valid) return
  }
  if (!dialog.credentialName.trim()) {
    ElMessage.error('请输入凭证名称')
    return
  }
  const secretConfig = buildSecretConfig()
  if (!secretConfig) return
  saving.value = true
  try {
    if (dialog.mode === 'create') {
      await credentialApi.create({
        credentialName: dialog.credentialName,
        authType: dialog.authType,
        secretConfig,
        description: dialog.description,
        status: dialog.status,
        expireTime: dialog.expireTime || null
      })
      ElMessage.success('凭证已创建')
    } else if (dialog.mode === 'rotate') {
      await credentialApi.rotate(dialog.credentialId, {
        credentialName: dialog.credentialName,
        authType: dialog.authType,
        secretConfig
      })
      ElMessage.success('密钥已轮换')
    } else {
      await credentialApi.update(dialog.credentialId, {
        credentialName: dialog.credentialName,
        authType: dialog.authType,
        secretConfig,
        description: dialog.description,
        status: dialog.status,
        expireTime: dialog.expireTime || null
      })
      ElMessage.success('已保存')
    }
    dialog.visible = false
    load()
  } finally {
    saving.value = false
  }
}

async function openUsages(row: CredentialView) {
  usageDialog.credentialId = row.credentialId
  usageDialog.credentialName = row.credentialName
  usageDialog.usages = await credentialApi.usages(row.credentialId)
  usageDialog.visible = true
}

async function remove(row: CredentialView) {
  await ElMessageBox.confirm(`确认删除凭证「${row.credentialName}」？删除后不可恢复。`, '删除确认', { type: 'warning' })
  await credentialApi.remove(row.credentialId)
  ElMessage.success('已删除')
  load()
}

onMounted(() => {
  loadTypes()
  load()
})
</script>

<style scoped>
.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 12px;
}
.tip {
  font-size: 12px;
  line-height: 1.6;
}
.form-tip {
  margin: -4px 0 10px 110px;
}
.kv-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  width: 100%;
}
.kv-row {
  display: flex;
  align-items: center;
  gap: 8px;
}
</style>
