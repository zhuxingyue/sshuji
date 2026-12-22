<template>
  <div class="page">
    <SdPageHeader title="SSO 接入" subtitle="企业单点登录提供方配置（OIDC 授权码流程）· 自动建号与角色映射">
      <template #actions>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
        <el-button type="primary" :icon="Plus" @click="openDialog()">新增提供方</el-button>
      </template>
    </SdPageHeader>

    <el-tabs v-model="tab" class="sso-tabs">
      <el-tab-pane label="提供方管理" name="providers">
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
      </el-tab-pane>

      <el-tab-pane label="使用说明" name="help">
        <div class="help-wrap">
          <div class="page-card">
            <div class="help-title">SSO 接入使用指南</div>
            <p class="help-p">
              SSO 接入用于配置企业单点登录提供方（OIDC 授权码流程）。启用后，登录页会出现「企业单点登录」入口，用户通过企业 IdP
              完成认证后自动映射或开通本地账号并签发平台令牌；本地账号密码登录保持可用，两者并存可切换。当前仅支持 OIDC，SAML
              为配置占位（在线登录暂未开放）。
            </p>
            <div class="help-section">快速开始</div>
            <ol class="help-steps">
              <li><b>在 IdP 注册应用：</b>向企业 IdP 申请 OIDC 客户端，获取 Client ID / Client Secret 与授权端点（authorizeUrl）、令牌端点（tokenUrl）、用户信息端点（userInfoUrl）；回调地址按第 3 步拿到 providerId 后再登记。</li>
              <li><b>新增提供方：</b>点击「新增提供方」，填写提供方名称、协议类型（OIDC）、Issuer、Client ID、Client Secret；扩展配置可直接点「填入 OIDC 模板」再按实际 IdP 地址修改。启用 OIDC 时 authorizeUrl / tokenUrl / userInfoUrl 必须齐全，否则保存或启用会被拦截。</li>
              <li><b>登记回调地址：</b>保存后列表底部与编辑弹窗会显示回调地址（格式为站点 origin + /sso-callback/ + providerId，例如 <span class="mono">{{ callbackPlaceholder }}</span>；providerId 在保存时生成）；请将该地址登记为 IdP 的 redirect_uri（协议、域名、端口、路径必须完全一致）。</li>
              <li><b>验证登录：</b>启用提供方后，登录页出现「企业单点登录」按钮；点击后跳转 IdP 授权，IdP 回调到前端回调页 /sso-callback/:providerId，由后端换取令牌、映射或自动开通账号并完成登录。</li>
              <li><b>维护：</b>列表支持编辑（Client Secret 留空表示保持原密钥不变）、启用/停用、删除；仅管理员（ROLE_ADMIN）可维护，所有管理操作与登录均写入审计（module=auth）。</li>
            </ol>
          </div>

          <div class="page-card">
            <div class="help-section">扩展配置字段（JSON 对象）</div>
            <p class="help-p">扩展配置必须是合法 JSON 对象；启用 OIDC 提供方必须配置 authorizeUrl、tokenUrl、userInfoUrl。</p>
            <el-table :data="SSO_CONFIG_FIELDS" size="small" stripe>
              <el-table-column label="字段" width="150">
                <template #default="{ row }"><span class="mono">{{ row.field }}</span></template>
              </el-table-column>
              <el-table-column prop="required" label="必填" width="120" />
              <el-table-column prop="desc" label="说明" min-width="340" />
            </el-table>
            <div class="code-label">配置模板示例</div>
            <pre class="json">{{ SSO_CONFIG_TEMPLATE }}</pre>
            <div class="code-grid">
              <div>
                <div class="code-label">角色映射示例（roleMap）</div>
                <pre class="json">{{ SSO_ROLEMAP_TEMPLATE }}</pre>
              </div>
              <div>
                <div class="code-label">角色映射说明</div>
                <pre class="json">{{ SSO_ROLEMAP_NOTE }}</pre>
              </div>
            </div>
          </div>

          <div class="page-card">
            <div class="help-section">登录流程</div>
            <ol class="help-steps">
              <li><b>登录页入口：</b>登录页加载已启用提供方（GET /api/v1/auth/sso/providers，仅返回 providerId / providerName / providerType）。</li>
              <li><b>发起授权：</b>点击入口后前端以 redirectUri = 当前站点 origin + /sso-callback/{providerId} 调用 POST /api/v1/auth/sso/{providerId}/authorize；后端生成随机 state（Redis 存储，10 分钟有效且一次性消费；Redis 不可用时降级进程内缓存），返回拼接好的 authorizeUrl（response_type=code、client_id、redirect_uri、scope、state），浏览器整页跳转 IdP。</li>
              <li><b>回调换取令牌：</b>IdP 携带 code/state 回调前端路由 /sso-callback/:providerId，页面调用 GET /api/v1/auth/sso/{providerId}/callback；后端校验 state 归属与有效期后，以表单方式 POST tokenUrl（grant_type=authorization_code、code、client_id、client_secret、redirect_uri）换取 access_token，再携带 Bearer access_token 请求 userInfoUrl 获取用户信息。</li>
              <li><b>账号匹配与自动建号：</b>sso_subject 为 {providerId}:{sub 或 username}；先按 sso_subject、再按 username 匹配本地账号。未匹配且 autoProvision=true 时自动建号（随机密码，不能用本地密码登录；用户名冲突自动加 _1/_2 后缀；姓名依次取 name / nickname / preferred_username / username；记录审计 sso_provision）；autoProvision=false 时拒绝并提示联系管理员。已有本地账号首次 SSO 登录会绑定 sso_subject；已停用账号不允许登录。</li>
              <li><b>角色映射：</b>仅自动建号时分配角色：roleMap（读取用户信息中的 roles，其次 groups）→ defaultRole（默认 r_submitter）→ 若角色不存在则回退系统第一个角色。</li>
              <li><b>签发令牌与跳转：</b>签发与本地登录同一套 JWT（有效期由 JWT_EXPIRE_MINUTES 决定），前端保存会话后跳转 redirect 参数或工作台 /dashboard；登录成功写审计 sso_login。</li>
            </ol>
          </div>

          <div class="page-card">
            <div class="help-section">常见问题</div>
            <ul class="help-faq">
              <li><b>登录页没有「企业单点登录」入口？</b>提供方未启用或已停用；只有启用的提供方会展示在登录页。</li>
              <li><b>保存/启用时提示缺少 authorizeUrl / tokenUrl / userInfoUrl？</b>启用 OIDC 提供方时三个端点均必填，请在扩展配置 JSON 中补齐。</li>
              <li><b>IdP 报 redirect_uri 不合法或重定向地址不一致？</b>请把页面显示的回调地址 <span class="mono">{{ callbackPlaceholder }}</span>（含实际站点 origin 与 providerId）登记到 IdP；浏览器访问的协议/域名/端口需与登记值完全一致。</li>
              <li><b>提示「SSO state 校验失败或已过期，请重新发起登录」或「state 与提供方不匹配」？</b>state 有效期 10 分钟且一次性使用，请勿重复刷新或复用回调链接；多实例部署请保证 Redis 可用（Redis 异常会降级进程内缓存，跨实例回调会校验失败）。</li>
              <li><b>提示「SSO 换取令牌失败」？</b>检查 Client ID / Client Secret 是否正确、tokenUrl 是否可达（连接超时 5 秒、请求 10 秒）、IdP 返回的 error_description；后端连不上 IdP 端点时会返回不可达错误。</li>
              <li><b>提示「SSO 账号尚未开通，请联系管理员」？</b>autoProvision 为 false 且本地无对应用户；改为 true 自动建号，或先在用户管理中开通账号。</li>
              <li><b>提示「账号已停用，请联系管理员」？</b>本地账号状态为停用，请联系管理员启用。</li>
              <li><b>提示「SSO 用户信息缺少用户名标识」？</b>userInfoUrl 返回中缺少 usernameClaim 指定字段及其回退字段（preferred_username / username / email / sub），请检查 IdP 返回的用户信息与 scope。</li>
              <li><b>登录后角色不符合预期？</b>roleMap 匹配用户信息中的 roles 或 groups（数组或逗号/空白分隔），且映射到的 roleId 必须是平台已存在角色；未命中回退 defaultRole，再回退系统第一个角色。</li>
              <li><b>SAML 提供方为什么无法登录？</b>SAML 目前仅保留配置与入口占位，在线登录仅支持 OIDC 授权码流程。</li>
              <li><b>修改 SDP_CRYPTO_KEY 后 SSO 登录失败？</b>Client Secret 使用 SDP_CRYPTO_KEY 加密存储，更换后历史密钥无法解密，需要重新编辑提供方填写 Client Secret。</li>
              <li><b>停用提供方后已登录用户会立即失效吗？</b>停用后登录页立即隐藏入口且无法发起新登录；已签发 JWT 在有效期内仍然有效，仅清除本地会话；若 IdP 配置了 logoutUrl，可通过单点登出地址一并退出。</li>
            </ul>
          </div>

          <div class="page-card">
            <div class="help-section">权限与安全</div>
            <p class="help-p">页面与菜单「系统 → SSO 接入」仅管理员（ROLE_ADMIN）可见与维护，管理端接口 /api/v1/sso/** 同样要求 ROLE_ADMIN；登录相关接口 /api/v1/auth/sso/** 为公开入口。Client Secret 加密存储、列表与接口不回显，编辑时留空表示保持不变。SSO 登录与本地账号登录并存，可自由切换；提供方新增/更新/启停/删除、账号自动开通与 SSO 登录均记录审计（module=auth）。</p>
          </div>
        </div>
      </el-tab-pane>
    </el-tabs>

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

const tab = ref('providers')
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

const callbackPlaceholder = `${window.location.origin}/sso-callback/{providerId}`

const SSO_CONFIG_FIELDS = [
  { field: 'authorizeUrl', required: '是（启用 OIDC）', desc: 'IdP 授权端点，浏览器整页跳转；authorize 接口会拼接 response_type=code、client_id、redirect_uri、scope、state' },
  { field: 'tokenUrl', required: '是（启用 OIDC）', desc: '令牌端点，后端以 application/x-www-form-urlencoded 表单 POST 换取 access_token（连接超时 5 秒、请求超时 10 秒）' },
  { field: 'userInfoUrl', required: '是（启用 OIDC）', desc: '用户信息端点，后端携带 Authorization: Bearer access_token 发起 GET' },
  { field: 'scope', required: '否', desc: '授权范围，默认 openid profile email' },
  { field: 'usernameClaim', required: '否', desc: '用户名字段，默认 preferred_username；依次回退 preferred_username、username、email、sub' },
  { field: 'defaultRole', required: '否', desc: '自动建号且 roleMap 未命中时的角色 ID，默认 r_submitter' },
  { field: 'autoProvision', required: '否', desc: '是否自动建号，默认 true；设为 false 时未开通账号会提示联系管理员' },
  { field: 'roleMap', required: '否', desc: 'IdP 角色/组 → 平台角色 ID 的映射对象；读取用户信息中的 roles 或 groups（数组或逗号/空白分隔），按顺序取第一个存在的角色' },
  { field: 'logoutUrl', required: '否', desc: '单点登出地址；未配置时仅清除本地登录态' },
  { field: 'redirectUrl', required: '否', desc: '备用回调地址，authorize 请求未传 redirectUri 时使用' }
]

const SSO_CONFIG_TEMPLATE = JSON.stringify({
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
}, null, 2)

const SSO_ROLEMAP_TEMPLATE = JSON.stringify({
  sdp_admin: 'r_admin',
  sdp_analyst: 'r_analyst',
  sdp_executor: 'r_executor'
}, null, 2)

const SSO_ROLEMAP_NOTE = `用户信息中读取 roles，其次 groups：
- 支持数组或逗号/空白分隔字符串
- 按顺序匹配 roleMap，命中且角色存在即采用
- 未命中用 defaultRole（默认 r_submitter）
- roleId 必须是平台已有角色`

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
.sso-tabs {
  margin-top: -6px;
}
.help-wrap {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.help-title {
  font-size: 16px;
  font-weight: 600;
  margin-bottom: 8px;
}
.help-section {
  font-size: 14px;
  font-weight: 600;
  margin: 16px 0 8px;
}
.help-section:first-child {
  margin-top: 0;
}
.help-p {
  margin: 0 0 10px;
  font-size: 13px;
  line-height: 1.7;
  color: var(--sdp-text-sub);
}
.help-steps,
.help-faq {
  margin: 0 0 4px;
  padding-left: 18px;
  font-size: 13px;
  line-height: 1.8;
  color: var(--sdp-text-sub);
}
.help-faq {
  list-style: none;
  padding-left: 0;
}
.help-steps li,
.help-faq li {
  margin-bottom: 4px;
}
.help-steps b,
.help-faq b {
  color: var(--sdp-text);
}
.code-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(280px, 1fr));
  gap: 12px;
}
.code-label {
  font-size: 12px;
  color: var(--sdp-muted);
  margin: 10px 0 6px;
}
</style>
