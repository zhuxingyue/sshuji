<template>
  <div class="page">
    <SdPageHeader title="SSO 接入" subtitle="企业单点登录提供方配置（OIDC 授权码流程）· 自动建号与角色映射">
      <template #actions>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
        <el-button type="primary" :icon="Plus" @click="openDialog()">新增提供方</el-button>
      </template>
    </SdPageHeader>

    <div class="page-card">
      <div class="toolbar">
        <span class="muted">仅管理员可维护；启用的提供方将显示在登录页「企业单点登录」入口</span>
      </div>
      <el-table :data="providers" stripe size="small" empty-text="暂无 SSO 提供方，点击右上角新增">
        <el-table-column label="provider_id" width="170">
          <template #default="{ row }"><span class="mono">{{ row.providerId }}</span></template>
        </el-table-column>
        <el-table-column prop="providerName" label="名称" min-width="140" show-overflow-tooltip />
        <el-table-column label="类型" width="80">
          <template #default="{ row }">
            <el-tag size="small" :type="row.providerType === 'OIDC' ? 'success' : 'info'">{{ row.providerType }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="issuer" label="Issuer" min-width="180" show-overflow-tooltip>
          <template #default="{ row }"><span class="mono">{{ row.issuer || '-' }}</span></template>
        </el-table-column>
        <el-table-column prop="clientId" label="Client ID" min-width="140" show-overflow-tooltip>
          <template #default="{ row }"><span class="mono">{{ row.clientId || '-' }}</span></template>
        </el-table-column>
        <el-table-column label="配置要点" min-width="210">
          <template #default="{ row }">
            <div class="cfg-line">
              <span class="muted">authorizeUrl：</span>{{ row.configMap?.authorizeUrl || '-' }}
            </div>
            <div class="cfg-line">
              <span class="muted">默认角色：</span>{{ row.configMap?.defaultRole || 'r_submitter' }}
              <span class="muted"> · 自动建号：</span>{{ autoProvisionText(row.configMap) }}
            </div>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="80">
          <template #default="{ row }">
            <el-tag size="small" :type="row.enabled === 1 ? 'success' : 'info'">{{ row.enabled === 1 ? '启用' : '停用' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="updateTime" label="更新时间" width="165" />
        <el-table-column label="操作" width="200" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDialog(row)">编辑</el-button>
            <el-button link :type="row.enabled === 1 ? 'warning' : 'success'" @click="toggle(row)">
              {{ row.enabled === 1 ? '停用' : '启用' }}
            </el-button>
            <el-button link type="danger" @click="remove(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <div class="muted tip">
        OIDC 登录回调地址：<span class="mono">{{ callbackPreview }}</span>（请在 IdP 侧登记该 redirect_uri；前端回调页路由为 /sso-callback/:providerId）
      </div>
    </div>

    <el-dialog v-model="dialog" :title="form.providerId ? '编辑 SSO 提供方' : '新增 SSO 提供方'" width="680px">
      <el-form :model="form" label-width="100px">
        <el-form-item label="提供方名称" required>
          <el-input v-model="form.providerName" maxlength="100" placeholder="如：企业统一身份平台" />
        </el-form-item>
        <el-form-item label="协议类型">
          <el-radio-group v-model="form.providerType">
            <el-radio value="OIDC">OIDC</el-radio>
            <el-radio value="SAML">SAML（占位）</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="Issuer">
          <el-input v-model="form.issuer" placeholder="https://idp.example.com" class="mono" />
        </el-form-item>
        <el-form-item label="Client ID">
          <el-input v-model="form.clientId" placeholder="sdp-platform" class="mono" />
        </el-form-item>
        <el-form-item label="Client Secret">
          <el-input
            v-model="form.clientSecret"
            type="password"
            show-password
            :placeholder="form.providerId ? '留空表示保持原密钥不变' : 'IdP 分配的客户端密钥'"
            class="mono"
          />
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="form.enabled" :active-value="1" :inactive-value="0" />
          <span class="muted" style="margin-left: 10px">启用 OIDC 提供方必须配置 authorizeUrl / tokenUrl / userInfoUrl</span>
        </el-form-item>
        <el-form-item label="扩展配置(JSON)">
          <el-input v-model="form.config" type="textarea" :rows="10" class="mono" />
          <div class="cfg-actions">
            <el-button size="small" @click="fillTemplate">填入 OIDC 模板</el-button>
            <el-button size="small" @click="fillRoleMapTemplate">填入角色映射示例</el-button>
            <span class="muted cfg-tip">支持字段：authorizeUrl / tokenUrl / userInfoUrl / scope / usernameClaim / defaultRole / autoProvision / roleMap / logoutUrl</span>
          </div>
        </el-form-item>
        <el-form-item v-if="form.providerId" label="回调地址">
          <span class="mono">{{ callbackPreview }}</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Refresh } from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import { http } from '@/utils/request'

const loading = ref(false)
const providers = ref<any[]>([])
const dialog = ref(false)
const saving = ref(false)

const form = reactive({
  providerId: '',
  providerName: '',
  providerType: 'OIDC',
  issuer: '',
  clientId: '',
  clientSecret: '',
  config: '{}',
  enabled: 0
})

const callbackPreview = computed(() => {
  const id = form.providerId || '{providerId}'
  return `${window.location.origin}/sso-callback/${id}`
})

function autoProvisionText(cfg: any) {
  const v = cfg?.autoProvision
  if (v === undefined || v === null) return '是'
  return v === false || String(v).toLowerCase() === 'false' ? '否' : '是'
}

function prettyConfig(raw: any, configMap: any): string {
  const obj = configMap && typeof configMap === 'object' ? configMap : undefined
  if (obj) {
    try {
      return JSON.stringify(obj, null, 2)
    } catch {
      // 忽略继续回退原始字符串
    }
  }
  if (!raw) return '{}'
  try {
    return JSON.stringify(JSON.parse(raw), null, 2)
  } catch {
    return raw
  }
}

const OIDC_TEMPLATE = {
  authorizeUrl: 'https://idp.example.com/oauth2/authorize',
  tokenUrl: 'https://idp.example.com/oauth2/token',
  userInfoUrl: 'https://idp.example.com/oauth2/userinfo',
  scope: 'openid profile email',
  usernameClaim: 'preferred_username',
  defaultRole: 'r_submitter',
  autoProvision: true,
  roleMap: {
    sdp_admin: 'r_admin',
    sdp_analyst: 'r_analyst',
    sdp_executor: 'r_executor'
  },
  logoutUrl: 'https://idp.example.com/logout'
}

function fillTemplate() {
  form.config = JSON.stringify(OIDC_TEMPLATE, null, 2)
  ElMessage.success('已填入 OIDC 配置模板，请按实际 IdP 地址修改')
}

function fillRoleMapTemplate() {
  try {
    const obj = form.config.trim() ? JSON.parse(form.config) : {}
    obj.roleMap = OIDC_TEMPLATE.roleMap
    form.config = JSON.stringify(obj, null, 2)
    ElMessage.success('已填入 roleMap 示例')
  } catch {
    ElMessage.warning('当前 config 不是合法 JSON，请先修正')
  }
}

async function load() {
  loading.value = true
  try {
    providers.value = await http.get('/sso/providers')
  } finally {
    loading.value = false
  }
}

function openDialog(row?: any) {
  if (row) {
    form.providerId = row.providerId
    form.providerName = row.providerName
    form.providerType = row.providerType || 'OIDC'
    form.issuer = row.issuer || ''
    form.clientId = row.clientId || ''
    form.clientSecret = ''
    form.config = prettyConfig(row.config, row.configMap)
    form.enabled = row.enabled === 1 ? 1 : 0
  } else {
    form.providerId = ''
    form.providerName = ''
    form.providerType = 'OIDC'
    form.issuer = ''
    form.clientId = ''
    form.clientSecret = ''
    form.config = JSON.stringify(OIDC_TEMPLATE, null, 2)
    form.enabled = 0
  }
  dialog.value = true
}

async function save() {
  if (!form.providerName.trim()) {
    ElMessage.warning('请输入提供方名称')
    return
  }
  let configText = form.config.trim() || '{}'
  try {
    const obj = JSON.parse(configText)
    if (obj === null || typeof obj !== 'object' || Array.isArray(obj)) {
      ElMessage.warning('扩展配置必须是 JSON 对象')
      return
    }
    configText = JSON.stringify(obj)
  } catch {
    ElMessage.warning('扩展配置必须是合法 JSON 对象')
    return
  }
  if (form.enabled === 1 && form.providerType === 'OIDC') {
    const obj = JSON.parse(configText)
    const missing = ['authorizeUrl', 'tokenUrl', 'userInfoUrl'].filter((k) => !obj[k])
    if (missing.length) {
      ElMessage.warning(`启用 OIDC 提供方必须配置：${missing.join(' / ')}`)
      return
    }
  }
  const payload: any = {
    providerName: form.providerName.trim(),
    providerType: form.providerType,
    issuer: form.issuer.trim() || undefined,
    clientId: form.clientId.trim() || undefined,
    config: configText,
    enabled: form.enabled
  }
  if (form.clientSecret.trim()) {
    payload.clientSecret = form.clientSecret.trim()
  }
  saving.value = true
  try {
    if (form.providerId) {
      await http.put(`/sso/providers/${form.providerId}`, payload)
      ElMessage.success('提供方已更新')
    } else {
      await http.post('/sso/providers', payload)
      ElMessage.success('提供方已创建')
    }
    dialog.value = false
    await load()
  } finally {
    saving.value = false
  }
}

async function toggle(row: any) {
  const enabled = row.enabled !== 1
  await http.post(`/sso/providers/${row.providerId}/toggle`, null, { enabled })
  ElMessage.success(enabled ? '提供方已启用' : '提供方已停用')
  load()
}

async function remove(row: any) {
  await ElMessageBox.confirm(`确认删除 SSO 提供方「${row.providerName}」？`, '删除确认', { type: 'warning' })
  await http.delete(`/sso/providers/${row.providerId}`)
  ElMessage.success('提供方已删除')
  load()
}

onMounted(load)
</script>

<style scoped>
.cfg-line {
  font-size: 12px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.tip {
  margin-top: 12px;
  font-size: 12px;
}
.cfg-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 6px;
}
.cfg-tip {
  font-size: 12px;
}
</style>
