<template>
  <div class="page">
    <SdPageHeader title="脱敏规则" subtitle="结果查询与导出实时套用 · 字段分级决定存储加密与可见范围 · 变更即时生效并留审计">
      <template #actions>
        <el-button v-if="user.hasPerm('compliance:manage')" type="primary" :icon="Plus" @click="openDialog()">新增规则</el-button>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </template>
    </SdPageHeader>

    <el-alert
      type="info"
      :closable="false"
      show-icon
      title="脱敏在服务端执行：无论页面查看还是 CSV 导出，敏感字段都按规则遮蔽；规则按字段名匹配，优先级数字小者优先。「数据分级」决定默认可见范围：公开=不脱敏，内部=非明文角色脱敏，敏感=全员脱敏，机密=入库加密且仅授权角色可见明文。"
      class="tip"
    />

    <div class="page-card">
      <SdStateView
        :loading="loading"
        :error="!!error"
        :error-text="error"
        :empty="!loading && !list.length"
        empty-text="暂无脱敏规则，敏感字段将以原文展示，请尽快配置"
        @retry="load"
      >
        <el-table :data="list" stripe size="small">
          <el-table-column prop="ruleId" label="rule_id" width="130" />
          <el-table-column prop="fieldName" label="字段名" min-width="140">
            <template #default="{ row }"><span class="mono">{{ row.fieldName }}</span></template>
          </el-table-column>
          <el-table-column prop="sensitiveType" label="敏感类型" width="110">
            <template #default="{ row }">
              <el-tag size="small" type="danger" effect="plain">{{ row.sensitiveType || '通用' }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="数据分级" width="100">
            <template #default="{ row }">
              <el-tag size="small" :type="levelTag(row.securityLevel)">{{ row.securityLevel || '内部' }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="脱敏方式" min-width="200">
            <template #default="{ row }">
              <span class="mono">{{ row.maskRule }}</span>
              <span class="muted rule-desc">（{{ describe(row.maskRule) }}）</span>
            </template>
          </el-table-column>
          <el-table-column prop="scope" label="适用范围" min-width="180">
            <template #default="{ row }"><span class="mono muted">{{ row.scope || '全局' }}</span></template>
          </el-table-column>
          <el-table-column label="生效角色" min-width="190">
            <template #default="{ row }">
              <template v-if="parseRoles(row.roleScope).length">
                <el-tag v-for="c in parseRoles(row.roleScope)" :key="c" size="small" type="warning" class="role-tag">
                  {{ roleLabel(c) }}
                </el-tag>
              </template>
              <span v-else class="muted">{{ defaultScopeText(row.securityLevel) }}</span>
            </template>
          </el-table-column>
          <el-table-column prop="priority" label="优先级" width="85" />
          <el-table-column label="状态" width="85">
            <template #default="{ row }">
              <el-tag size="small" :type="row.status === '启用' ? 'success' : 'info'">{{ row.status }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="创建人" width="110" show-overflow-tooltip>
            <template #default="{ row }">{{ row.ownerName || row.ownerId || '-' }}</template>
          </el-table-column>
          <el-table-column prop="updateTime" label="更新时间" width="160" />
          <el-table-column v-if="user.hasPerm('compliance:manage')" label="操作" width="180" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openDialog(row)">编辑</el-button>
              <el-button link :type="row.status === '启用' ? 'warning' : 'success'" @click="toggle(row)">
                {{ row.status === '启用' ? '停用' : '启用' }}
              </el-button>
              <el-button link type="danger" @click="remove(row)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </SdStateView>
    </div>

    <el-dialog v-model="dialogVisible" :title="form.ruleId ? '编辑脱敏规则' : '新增脱敏规则'" width="520px">
      <el-form ref="formRef" :model="form" label-width="100px" :rules="rules">
        <el-form-item label="字段名" prop="fieldName">
          <el-input v-model="form.fieldName" placeholder="结果数据中的字段名，如 id_card" />
        </el-form-item>
        <el-form-item label="敏感类型" prop="sensitiveType">
          <el-select v-model="form.sensitiveType" placeholder="选择敏感类型" style="width: 100%">
            <el-option v-for="t in SENSITIVE_TYPES" :key="t" :label="t" :value="t" />
          </el-select>
        </el-form-item>
        <el-form-item label="数据分级" prop="securityLevel">
          <el-select v-model="form.securityLevel" placeholder="选择数据分级" style="width: 100%">
            <el-option v-for="l in LEVELS" :key="l" :label="l" :value="l" />
          </el-select>
          <div class="muted hint">{{ levelHint(form.securityLevel) }}</div>
        </el-form-item>
        <el-form-item label="脱敏方式" prop="maskRule">
          <el-select v-model="form.maskRule" filterable allow-create default-first-option placeholder="keep(3,4) / hash(SHA256) / full" style="width: 100%">
            <el-option v-for="m in MASK_PRESETS" :key="m" :label="`${m}（${describe(m)}）`" :value="m" />
          </el-select>
          <div class="muted hint">keep(前保留,后保留) · hash(算法) · full(全遮蔽) · email / phone 为常用快捷方式</div>
        </el-form-item>
        <el-form-item label="适用范围">
          <el-input v-model="form.scope" placeholder='默认全局，可填 {"roles":["ROLE_VIEWER"]}' />
        </el-form-item>
        <el-form-item label="生效角色">
          <el-select
            v-model="form.roles"
            multiple
            collapse-tags
            collapse-tags-tooltip
            clearable
            :placeholder="roleScopeHint(form.securityLevel)"
            style="width: 100%"
          >
            <el-option v-for="r in roleOptions" :key="r.roleCode" :label="`${r.roleName}（${r.roleCode}）`" :value="r.roleCode" />
          </el-select>
          <div class="muted hint">
            留空时按分级默认范围生效（内部=非明文角色，敏感/机密=全员）；选定角色后仅对选定角色生效。机密级字段仅「生效角色」可解密查看明文。
          </div>
        </el-form-item>
        <el-form-item label="优先级">
          <el-input-number v-model="form.priority" :min="1" :max="999" />
          <span class="muted hint-inline">数字越小越先匹配</span>
        </el-form-item>
        <el-form-item label="状态">
          <el-radio-group v-model="form.status">
            <el-radio-button value="启用">启用</el-radio-button>
            <el-radio-button value="停用">停用</el-radio-button>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance } from 'element-plus'
import { Plus, Refresh } from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import SdStateView from '@/components/SdStateView.vue'
import { http } from '@/utils/request'
import { useUserStore } from '@/stores/user'

const user = useUserStore()

const SENSITIVE_TYPES = ['身份证', '手机号', '姓名', '地址', '银行卡', '邮箱']
const MASK_PRESETS = ['keep(3,4)', 'hash(SHA256)', 'full', 'phone', 'email']
/** 数据分级（由低到高），与后端 MaskingService.LEVELS 同源 */
const LEVELS = ['公开', '内部', '敏感', '机密']
const LEVEL_HINTS: Record<string, string> = {
  公开: '公开：不脱敏，任何角色均可见原文',
  内部: '内部：默认对非明文角色脱敏（管理员 / 合规管理员可见原文）',
  敏感: '敏感：未指定生效角色时全员脱敏（含管理员 / 合规管理员）',
  机密: '机密：入库加密存储，出参默认全员遮蔽为 ***，仅「生效角色」显式授权的角色可解密查看明文'
}

const loading = ref(false)
const saving = ref(false)
const error = ref('')
const list = ref<any[]>([])
const roleOptions = ref<{ roleCode: string; roleName: string }[]>([])
const dialogVisible = ref(false)
const formRef = ref<FormInstance>()
const form = reactive<any>({
  ruleId: '',
  fieldName: '',
  sensitiveType: '手机号',
  securityLevel: '内部',
  maskRule: 'keep(3,4)',
  scope: '',
  roles: [] as string[],
  priority: 50,
  status: '启用'
})
const rules = {
  fieldName: [{ required: true, message: '请输入字段名', trigger: 'blur' }],
  maskRule: [{ required: true, message: '请选择脱敏方式', trigger: 'change' }]
}

function levelHint(level?: string) {
  return LEVEL_HINTS[level || '内部'] || LEVEL_HINTS['内部']
}

function levelTag(level?: string) {
  const v = level || '内部'
  if (v === '公开') return 'success'
  if (v === '敏感') return 'warning'
  if (v === '机密') return 'danger'
  return 'info'
}

/** 未指定生效角色时的默认范围文案 */
function defaultScopeText(level?: string) {
  const v = level || '内部'
  if (v === '公开') return '不脱敏'
  if (v === '机密') return '全员遮蔽（未授权解密）'
  if (v === '敏感') return '全部角色'
  return '全部非明文角色'
}

/** 生效角色输入提示：机密级的角色清单含义为「解密授权」 */
function roleScopeHint(level?: string) {
  return level === '机密'
    ? '机密级：仅所选角色可解密查看明文，其余角色一律显示 ***'
    : '留空表示按分级默认范围生效'
}

function describe(rule?: string) {
  if (!rule) return '未配置'
  if (rule === 'full') return '全部遮蔽'
  if (rule.startsWith('hash')) return '哈希不可逆'
  if (rule === 'phone') return '手机号保留前 3 后 4'
  if (rule === 'email') return '邮箱保留首字符与域名'
  const m = rule.match(/^keep\((\d+),(\d+)\)$/)
  if (m) return `保留前 ${m[1]} 后 ${m[2]} 位`
  return '自定义'
}

function parseRoles(raw?: string): string[] {
  if (!raw) return []
  const text = String(raw).trim()
  if (text.startsWith('[')) {
    try {
      const v = JSON.parse(text)
      if (Array.isArray(v)) return v.map((s) => String(s).trim().toUpperCase()).filter(Boolean)
    } catch {
      // 兼容逗号分隔
    }
  }
  return text.split(/[,;]/).map((s) => s.trim().toUpperCase()).filter(Boolean)
}

function roleLabel(code: string) {
  return roleOptions.value.find((r) => r.roleCode === code)?.roleName || code
}

async function loadRoles() {
  try {
    roleOptions.value = await http.get('/compliance/desensitize/roles')
  } catch {
    roleOptions.value = []
  }
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    list.value = await http.get('/compliance/desensitize')
  } catch (e: any) {
    error.value = e?.message || '加载失败'
  } finally {
    loading.value = false
  }
}

function openDialog(row?: any) {
  form.ruleId = row?.ruleId || ''
  form.fieldName = row?.fieldName || ''
  form.sensitiveType = row?.sensitiveType || '手机号'
  form.securityLevel = row?.securityLevel || '内部'
  form.maskRule = row?.maskRule || 'keep(3,4)'
  form.scope = row?.scope || ''
  form.roles = parseRoles(row?.roleScope)
  form.priority = row?.priority ?? 50
  form.status = row?.status || '启用'
  dialogVisible.value = true
}

async function save() {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return
  saving.value = true
  try {
    const payload = {
      fieldName: form.fieldName,
      sensitiveType: form.sensitiveType,
      securityLevel: form.securityLevel,
      maskRule: form.maskRule,
      scope: form.scope || null,
      roleScope: form.roles.length ? JSON.stringify(form.roles) : null,
      priority: form.priority,
      status: form.status
    }
    if (form.ruleId) {
      await http.put(`/compliance/desensitize/${form.ruleId}`, payload)
      ElMessage.success('规则已更新，立即对结果查询与导出生效')
    } else {
      await http.post('/compliance/desensitize', payload)
      ElMessage.success('规则已创建，立即对结果查询与导出生效')
    }
    dialogVisible.value = false
    load()
  } finally {
    saving.value = false
  }
}

async function toggle(row: any) {
  const enable = row.status !== '启用'
  await http.post(`/compliance/desensitize/${row.ruleId}/toggle`, null, { enabled: enable })
  ElMessage.success(enable ? '已启用' : '已停用')
  load()
}

async function remove(row: any) {
  await ElMessageBox.confirm(`确认删除脱敏规则「${row.fieldName}」？删除后该字段将不再按此规则遮蔽。`, '删除确认', {
    type: 'warning'
  })
  await http.delete(`/compliance/desensitize/${row.ruleId}`)
  ElMessage.success('规则已删除')
  load()
}

onMounted(() => {
  loadRoles()
  load()
})
</script>

<style scoped>
.tip {
  margin-bottom: 12px;
}
.rule-desc {
  font-size: 12px;
  margin-left: 4px;
}
.hint {
  font-size: 12px;
  margin-top: 2px;
}
.hint-inline {
  font-size: 12px;
  margin-left: 8px;
}
.role-tag {
  margin: 0 4px 2px 0;
}
</style>
