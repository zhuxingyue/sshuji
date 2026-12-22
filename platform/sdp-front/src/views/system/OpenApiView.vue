<template>
  <div class="page">
    <SdPageHeader title="开放 API" subtitle="凭据与配额管理 · HMAC-SHA256 验签文档 · 服务端在线调试">
      <template #actions>
        <el-button :icon="Refresh" :loading="loading" @click="reloadAll">刷新</el-button>
      </template>
    </SdPageHeader>

    <el-tabs v-model="tab" class="openapi-tabs">
      <el-tab-pane label="凭据管理" name="credentials">
        <div class="page-card">
          <div class="toolbar">
            <span class="muted">App Secret 仅在创建或重置时一次性明文展示，列表与日志永不回显</span>
            <div class="spacer" />
            <el-button type="primary" :icon="Plus" @click="openCreate">创建凭据</el-button>
          </div>
          <el-table :data="credentials" stripe size="small" empty-text="暂无开放 API 凭据">
            <el-table-column label="App Key" width="230">
              <template #default="{ row }"><span class="mono">{{ row.appKey }}</span></template>
            </el-table-column>
            <el-table-column prop="appName" label="凭据名称" min-width="150" show-overflow-tooltip />
            <el-table-column prop="ownerId" label="归属人" width="150">
              <template #default="{ row }"><span class="mono">{{ row.ownerId || '-' }}</span></template>
            </el-table-column>
            <el-table-column label="QPS 限制" width="90">
              <template #default="{ row }">{{ row.limitQps ?? '-' }}</template>
            </el-table-column>
            <el-table-column label="调用配额" width="150">
              <template #default="{ row }">
                <span :class="{ danger: Number(row.quota) > 0 && Number(row.quotaUsed) >= Number(row.quota) }">
                  {{ row.quotaUsed ?? 0 }} / {{ row.quota && Number(row.quota) > 0 ? row.quota : '不限' }}
                </span>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="80">
              <template #default="{ row }">
                <el-tag size="small" :type="row.status === '启用' ? 'success' : 'info'">{{ row.status }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="有效期" width="170">
              <template #default="{ row }">
                <span :class="isExpired(row.expireTime) ? 'danger' : ''">{{ row.expireTime || '长期有效' }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="createTime" label="创建时间" width="170" />
            <el-table-column label="操作" width="240" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
                <el-button link type="primary" @click="resetSecret(row)">重置密钥</el-button>
                <el-button link :type="row.status === '启用' ? 'warning' : 'success'" @click="toggleCred(row)">
                  {{ row.status === '启用' ? '停用' : '启用' }}
                </el-button>
                <el-button link type="danger" @click="removeCred(row)">删除</el-button>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </el-tab-pane>

      <el-tab-pane label="接口文档" name="docs">
        <div v-if="docs" class="docs-wrap">
          <div class="page-card">
            <div class="docs-head">
              <div>
                <div class="docs-title">落库数据开放接口</div>
                <div class="muted">版本 {{ docs.version }} · 基础路径 <span class="mono">{{ docs.baseUrl }}</span></div>
              </div>
              <el-tag type="info">{{ docs.auth?.type }}</el-tag>
            </div>
            <div class="section-title">签名规范</div>
            <div class="muted sign-note">{{ docs.auth?.note }}</div>
            <div class="code-grid">
              <div>
                <div class="code-label">待签名字符串（canonicalString）</div>
                <pre class="json">{{ docs.auth?.canonicalString }}</pre>
              </div>
              <div>
                <div class="code-label">签名算法</div>
                <pre class="json">{{ docs.auth?.signature }}</pre>
              </div>
            </div>
            <div class="section-title">请求头</div>
            <el-table :data="docs.auth?.headers || []" size="small" border>
              <el-table-column prop="name" label="Header" width="160">
                <template #default="{ row }"><span class="mono">{{ row.name }}</span></template>
              </el-table-column>
              <el-table-column label="必填" width="70">
                <template #default="{ row }">
                  <el-tag size="small" :type="row.required ? 'danger' : 'info'">{{ row.required ? '是' : '否' }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="desc" label="说明" min-width="260" />
            </el-table>
          </div>

          <div class="page-card" style="margin-top: 12px">
            <div class="section-title" style="margin-top: 0">接口清单</div>
            <el-table :data="docs.endpoints || []" size="small" stripe>
              <el-table-column prop="method" label="方法" width="80">
                <template #default="{ row }">
                  <el-tag size="small" type="success">{{ row.method }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column label="路径" min-width="230">
                <template #default="{ row }"><span class="mono">{{ row.path }}</span></template>
              </el-table-column>
              <el-table-column prop="desc" label="说明" min-width="220" show-overflow-tooltip />
              <el-table-column label="参数" min-width="240">
                <template #default="{ row }">
                  <el-tag v-for="p in row.params || []" :key="p" size="small" type="info" class="param-tag">{{ p }}</el-tag>
                </template>
              </el-table-column>
            </el-table>

            <div class="section-title">错误码</div>
            <el-table :data="docs.errors || []" size="small" border>
              <el-table-column prop="code" label="业务码" width="110">
                <template #default="{ row }"><span class="mono">{{ row.code }}</span></template>
              </el-table-column>
              <el-table-column prop="desc" label="说明" min-width="300" />
            </el-table>

            <div class="section-title">接入示例</div>
            <el-tabs v-model="sampleTab">
              <el-tab-pane label="cURL" name="curl">
                <el-button size="small" class="copy-btn" @click="copy(docs.samples?.curl)">复制</el-button>
                <pre class="json">{{ docs.samples?.curl }}</pre>
              </el-tab-pane>
              <el-tab-pane label="JavaScript" name="javascript">
                <el-button size="small" class="copy-btn" @click="copy(docs.samples?.javascript)">复制</el-button>
                <pre class="json">{{ docs.samples?.javascript }}</pre>
              </el-tab-pane>
              <el-tab-pane label="Python" name="python">
                <el-button size="small" class="copy-btn" @click="copy(docs.samples?.python)">复制</el-button>
                <pre class="json">{{ docs.samples?.python }}</pre>
              </el-tab-pane>
            </el-tabs>
          </div>
        </div>
        <div v-else class="page-card"><el-empty description="暂无接口文档" :image-size="72" /></div>
      </el-tab-pane>

      <el-tab-pane label="在线调试" name="debug">
        <div class="page-card">
          <el-form :model="debugForm" label-width="100px" class="debug-form">
            <el-row :gutter="12">
              <el-col :xs="24" :md="12">
                <el-form-item label="App Key" required>
                  <el-select v-model="debugForm.appKey" filterable placeholder="选择已创建的凭据" style="width: 100%">
                    <el-option
                      v-for="c in credentials"
                      :key="c.appKey"
                      :label="`${c.appName}（${c.appKey}）`"
                      :value="c.appKey"
                    />
                  </el-select>
                </el-form-item>
              </el-col>
              <el-col :xs="24" :md="12">
                <el-form-item label="请求方法">
                  <el-select v-model="debugForm.method" style="width: 140px">
                    <el-option v-for="m in ['GET', 'POST', 'PUT', 'DELETE', 'PATCH']" :key="m" :label="m" :value="m" />
                  </el-select>
                </el-form-item>
              </el-col>
            </el-row>
            <el-form-item label="请求路径" required>
              <el-autocomplete
                v-model="debugForm.path"
                :fetch-suggestions="searchEndpoints"
                value-key="path"
                placeholder="选择接口路径，或直接输入 /open-api/..."
                class="endpoint-select mono"
                @select="onEndpointSelect"
              >
                <template #default="{ item }">
                  <span class="mono">{{ item.method }} {{ item.path }}</span>
                  <span class="muted" style="margin-left: 8px">{{ item.desc }}</span>
                </template>
              </el-autocomplete>
              <div v-if="selectedEndpoint" class="endpoint-tip">
                <div class="muted">接口说明：{{ selectedEndpoint.desc }}</div>
                <div v-if="selectedEndpoint.params?.length" class="muted">
                  参数模板：{{ selectedEndpoint.params.join('、') }}（带 * 为必填，空值参数不会发送）
                </div>
                <div v-if="selectedPathVars.length" class="muted">
                  路径参数：{{ selectedPathVars.join('、') }}，在下方填写后自动替换路径中的占位符（也可直接在路径框内修改）
                </div>
              </div>
            </el-form-item>
            <el-form-item
              v-for="name in selectedPathVars"
              :key="`path-param-${name}`"
              :label="`路径参数 ${name}`"
              required
            >
              <el-input
                v-model="pathParamValues[name]"
                :placeholder="`请输入 ${name}（替换路径中的 {${name}}）`"
                class="path-param-input mono"
              />
            </el-form-item>
            <el-form-item label="查询参数">
              <el-input v-model="debugForm.query" type="textarea" :rows="3" placeholder='JSON 对象，如 {"page": 1, "pageSize": 5}；值留空的参数不会发送' class="mono" />
            </el-form-item>
            <el-form-item label="请求体">
              <el-input v-model="debugForm.body" type="textarea" :rows="3" placeholder="JSON（GET 可留空）" class="mono" />
            </el-form-item>
            <el-form-item label="幂等键">
              <el-input v-model="debugForm.requestId" placeholder="可选；相同 X-Request-Id 24 小时内回放首次响应" style="width: 340px" class="mono" />
            </el-form-item>
            <el-form-item>
              <el-button type="primary" :icon="Promotion" :loading="debugging" @click="runDebug">发送调试请求</el-button>
              <span class="muted" style="margin-left: 10px">服务端使用凭据密钥签名并请求本地开放 API 网关</span>
            </el-form-item>
          </el-form>

          <template v-if="debugResult">
            <div class="section-title">调试结果</div>
            <div class="debug-summary">
              <el-tag :type="debugResult.ok ? 'success' : 'danger'">
                {{ debugResult.ok ? `HTTP ${debugResult.status}` : '调用失败' }}
              </el-tag>
              <el-tag type="info">耗时 {{ debugResult.durationMs }} ms</el-tag>
              <span class="mono muted">{{ debugResult.request?.method }} {{ debugResult.request?.url }}</span>
            </div>
            <el-row :gutter="12">
              <el-col :xs="24" :md="10">
                <div class="code-label">请求头</div>
                <pre class="json">{{ pretty(debugResult.request?.headers) }}</pre>
                <template v-if="debugResult.request?.body !== undefined && debugResult.request?.body !== null">
                  <div class="code-label">请求体</div>
                  <pre class="json">{{ pretty(debugResult.request?.body) }}</pre>
                </template>
              </el-col>
              <el-col :xs="24" :md="14">
                <div class="code-label">响应</div>
                <pre class="json">{{ pretty(debugResult.response ?? debugResult.error) }}</pre>
              </el-col>
            </el-row>
          </template>
        </div>
      </el-tab-pane>
    </el-tabs>

    <el-dialog v-model="credDialog" :title="credForm.editing ? '编辑凭据' : '创建凭据'" width="560px">
      <el-form :model="credForm" label-width="90px">
        <el-form-item label="凭据名称" required>
          <el-input v-model="credForm.appName" maxlength="100" placeholder="如：数据中台同步" />
        </el-form-item>
        <el-form-item v-if="!credForm.editing" label="归属人">
          <el-input v-model="credForm.ownerId" placeholder="留空默认当前登录用户" />
        </el-form-item>
        <el-form-item label="QPS 限制">
          <el-input-number v-model="credForm.limitQps" :min="1" :max="100000" />
        </el-form-item>
        <el-form-item label="调用配额">
          <el-input-number v-model="credForm.quota" :min="0" :step="1000" />
          <span class="muted" style="margin-left: 8px">0 表示不限</span>
        </el-form-item>
        <el-form-item v-if="credForm.editing" label="状态">
          <el-radio-group v-model="credForm.status">
            <el-radio value="启用">启用</el-radio>
            <el-radio value="停用">停用</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="有效期">
          <el-date-picker
            v-model="credForm.expireTime"
            type="datetime"
            placeholder="留空长期有效"
            value-format="YYYY-MM-DD HH:mm:ss"
            style="width: 220px"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="credDialog = false">取消</el-button>
        <el-button type="primary" :loading="savingCred" @click="saveCred">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="secretDialog" title="凭据密钥（仅展示一次）" width="580px">
      <el-alert
        type="warning"
        :closable="false"
        show-icon
        title="请立即复制并妥善保存 App Secret，关闭后将无法再次查看"
        class="mb"
      />
      <div class="secret-row">
        <span class="mono secret-text">{{ secretValue }}</span>
        <el-button size="small" @click="copy(secretValue)">复制</el-button>
      </div>
      <template #footer>
        <el-button type="primary" @click="secretDialog = false">我已保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Promotion, Refresh } from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import { http } from '@/utils/request'

const tab = ref('credentials')
const sampleTab = ref('curl')
const loading = ref(false)
const credentials = ref<any[]>([])
const docs = ref<any>(null)

const credDialog = ref(false)
const savingCred = ref(false)
const credForm = reactive({
  editing: false,
  appKey: '',
  appName: '',
  ownerId: '',
  limitQps: 60,
  quota: 100000,
  status: '启用',
  expireTime: ''
})

const secretDialog = ref(false)
const secretValue = ref('')

const debugForm = reactive({
  appKey: '',
  method: 'GET',
  path: '/open-api/v1/demands',
  query: '{"page": 1, "pageSize": 5}',
  body: '',
  requestId: ''
})
const debugging = ref(false)
const debugResult = ref<any>(null)

const endpoints = computed<any[]>(() => (Array.isArray(docs.value?.endpoints) ? docs.value.endpoints : []))
const selectedEndpoint = computed<any>(() => endpoints.value.find((ep: any) => ep.path === debugForm.path) || null)
const selectedPathVars = computed<string[]>(() => pathVarsOf(debugForm.path))
const pathParamValues = reactive<Record<string, string>>({})

watch(
  selectedPathVars,
  (names) => {
    for (const key of Object.keys(pathParamValues)) {
      if (!names.includes(key)) delete pathParamValues[key]
    }
    for (const name of names) {
      if (pathParamValues[name] === undefined) pathParamValues[name] = ''
    }
  },
  { immediate: true }
)

const PARAM_DEFAULT_VALUES: Record<string, any> = { page: 1, pageSize: 5 }

/** 提取路径中的 {xxx} 占位参数名 */
function pathVarsOf(path?: string): string[] {
  const vars: string[] = []
  String(path || '').replace(/\{(\w+)\}/g, (_, name) => {
    vars.push(name)
    return ''
  })
  return vars
}

/** 按接口定义生成查询参数模板：路径占位参数不进入 query，分页参数给默认值，其余留空待填 */
function buildQueryTemplate(ep: any): Record<string, any> {
  const tpl: Record<string, any> = {}
  const pathVars = new Set(pathVarsOf(ep?.path))
  for (const raw of ep?.params || []) {
    const name = String(raw).replace(/\*$/, '')
    if (!name || pathVars.has(name)) continue
    tpl[name] = name in PARAM_DEFAULT_VALUES ? PARAM_DEFAULT_VALUES[name] : ''
  }
  return tpl
}

/** 接口路径下拉建议（按方法/路径/说明模糊匹配） */
function searchEndpoints(queryString: string, cb: (items: any[]) => void) {
  const q = (queryString || '').trim().toLowerCase()
  const items = endpoints.value
    .filter((ep: any) => !q || `${ep.method} ${ep.path} ${ep.desc || ''}`.toLowerCase().includes(q))
    .map((ep: any) => ({ ...ep }))
  cb(items)
}

/** 选择接口路径后：同步方法并按路径参数模板填充查询参数（支持手动修改） */
function onEndpointSelect(item: any) {
  const path = typeof item === 'string' ? item : item?.path ?? item?.value
  const ep = endpoints.value.find((entry: any) => entry.path === path)
  if (!ep) return
  debugForm.path = ep.path
  debugForm.method = String(ep.method || 'GET').toUpperCase()
  const tpl = buildQueryTemplate(ep)
  debugForm.query = Object.keys(tpl).length ? JSON.stringify(tpl, null, 2) : ''
  debugForm.body = ''
  for (const key of Object.keys(pathParamValues)) delete pathParamValues[key]
  for (const name of pathVarsOf(ep.path)) pathParamValues[name] = ''
}

/** 将路径中的 {xxx} 占位符用填写的路径参数替换，返回实际请求路径与缺失的参数名 */
function buildActualPath(): { path: string; missing: string[] } {
  const missing: string[] = []
  const path = debugForm.path.trim().replace(/\{(\w+)\}/g, (_, name) => {
    const value = (pathParamValues[name] ?? '').trim()
    if (!value) {
      missing.push(name)
      return `{${name}}`
    }
    return encodeURIComponent(value)
  })
  return { path, missing }
}

function isExpired(expireTime?: string) {
  if (!expireTime) return false
  const t = new Date(String(expireTime).replace(' ', 'T')).getTime()
  return !Number.isNaN(t) && t < Date.now()
}

function pretty(v: any) {
  if (v === undefined || v === null) return ''
  if (typeof v === 'string') {
    try {
      return JSON.stringify(JSON.parse(v), null, 2)
    } catch {
      return v
    }
  }
  try {
    return JSON.stringify(v, null, 2)
  } catch {
    return String(v)
  }
}

async function copy(text?: string) {
  if (!text) return
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success('已复制到剪贴板')
  } catch {
    ElMessage.warning('复制失败，请手动选择复制')
  }
}

async function loadCredentials() {
  try {
    credentials.value = await http.get('/openapi/credentials')
  } catch {
    credentials.value = []
  }
}

async function loadDocs() {
  try {
    docs.value = await http.get('/openapi/docs')
  } catch {
    docs.value = null
  }
}

function reloadAll() {
  loading.value = true
  Promise.all([loadCredentials(), loadDocs()]).finally(() => {
    loading.value = false
  })
}

function openCreate() {
  credForm.editing = false
  credForm.appKey = ''
  credForm.appName = ''
  credForm.ownerId = ''
  credForm.limitQps = 60
  credForm.quota = 100000
  credForm.status = '启用'
  credForm.expireTime = ''
  credDialog.value = true
}

function openEdit(row: any) {
  credForm.editing = true
  credForm.appKey = row.appKey
  credForm.appName = row.appName
  credForm.ownerId = row.ownerId
  credForm.limitQps = row.limitQps ?? 60
  credForm.quota = row.quota ?? 0
  credForm.status = row.status || '启用'
  credForm.expireTime = row.expireTime || ''
  credDialog.value = true
}

async function saveCred() {
  if (!credForm.appName.trim()) {
    ElMessage.warning('请输入凭据名称')
    return
  }
  savingCred.value = true
  try {
    if (credForm.editing) {
      await http.put(`/openapi/credentials/${credForm.appKey}`, {
        appName: credForm.appName.trim(),
        limitQps: credForm.limitQps,
        quota: credForm.quota,
        status: credForm.status,
        expireTime: credForm.expireTime || null
      })
      ElMessage.success('凭据已更新')
      credDialog.value = false
      await loadCredentials()
    } else {
      const res = await http.post<any>('/openapi/credentials', {
        appName: credForm.appName.trim(),
        ownerId: credForm.ownerId.trim() || undefined,
        limitQps: credForm.limitQps,
        quota: credForm.quota,
        expireTime: credForm.expireTime || null
      })
      credDialog.value = false
      await loadCredentials()
      if (res?.appSecretPlain) {
        secretValue.value = res.appSecretPlain
        secretDialog.value = true
      } else {
        ElMessage.success('凭据已创建')
      }
    }
  } finally {
    savingCred.value = false
  }
}

async function resetSecret(row: any) {
  await ElMessageBox.confirm(`确认重置凭据「${row.appName}」的密钥？旧密钥将立即失效。`, '重置密钥', {
    type: 'warning'
  })
  const res = await http.post<any>(`/openapi/credentials/${row.appKey}/reset-secret`)
  secretValue.value = res?.appSecretPlain || ''
  secretDialog.value = true
  loadCredentials()
}

async function toggleCred(row: any) {
  const enabled = row.status !== '启用'
  await http.post(`/openapi/credentials/${row.appKey}/toggle`, null, { enabled })
  ElMessage.success(enabled ? '凭据已启用' : '凭据已停用')
  loadCredentials()
}

async function removeCred(row: any) {
  await ElMessageBox.confirm(`确认删除凭据「${row.appName}」？删除后使用该凭据的调用将立即失败。`, '删除确认', {
    type: 'warning'
  })
  await http.delete(`/openapi/credentials/${row.appKey}`)
  ElMessage.success('凭据已删除')
  loadCredentials()
}

async function runDebug() {
  if (!debugForm.appKey) {
    ElMessage.warning('请选择 App Key')
    return
  }
  if (!debugForm.path.trim().startsWith('/open-api/')) {
    ElMessage.warning('调试路径必须以 /open-api/ 开头')
    return
  }
  const actual = buildActualPath()
  if (actual.missing.length) {
    ElMessage.warning(`请填写路径参数：${actual.missing.join('、')}`)
    return
  }
  if (/[{}]/.test(actual.path)) {
    ElMessage.warning('请求路径包含非法的 {} 占位符，请检查')
    return
  }
  let query: any = undefined
  if (debugForm.query.trim()) {
    try {
      const parsed = JSON.parse(debugForm.query)
      if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
        ElMessage.warning('查询参数必须是合法 JSON 对象')
        return
      }
      const cleaned = Object.fromEntries(
        Object.entries(parsed).filter(([, v]) => v !== '' && v !== null && v !== undefined)
      )
      if (Object.keys(cleaned).length) query = cleaned
    } catch {
      ElMessage.warning('查询参数必须是合法 JSON 对象')
      return
    }
  }
  let body: any = undefined
  if (debugForm.body.trim()) {
    try {
      body = JSON.parse(debugForm.body)
    } catch {
      ElMessage.warning('请求体必须是合法 JSON')
      return
    }
  }
  debugging.value = true
  try {
    debugResult.value = await http.post('/openapi/debug', {
      appKey: debugForm.appKey,
      method: debugForm.method,
      path: actual.path,
      query,
      body,
      requestId: debugForm.requestId.trim() || undefined
    })
  } finally {
    debugging.value = false
  }
}

onMounted(reloadAll)
</script>

<style scoped>
.docs-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  margin-bottom: 8px;
}
.docs-title {
  font-size: 16px;
  font-weight: 600;
  margin-bottom: 4px;
}
.sign-note {
  font-size: 12px;
  margin-bottom: 10px;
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
.copy-btn {
  float: right;
  margin-bottom: 6px;
}
.param-tag {
  margin: 0 4px 3px 0;
}
.debug-form {
  max-width: 900px;
}
.endpoint-select {
  width: 100%;
}
.path-param-input {
  width: 360px;
}
.endpoint-tip {
  width: 100%;
  margin-top: 4px;
  font-size: 12px;
  line-height: 1.6;
}
.debug-summary {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 8px;
}
.secret-row {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border: 1px dashed rgba(37, 99, 235, 0.35);
  border-radius: var(--sdp-radius-sm);
  background: rgba(37, 99, 235, 0.04);
}
.secret-text {
  flex: 1;
  word-break: break-all;
  font-size: 13px;
}
.mb {
  margin-bottom: 12px;
}
.danger {
  color: var(--sdp-danger);
  font-weight: 600;
}
.openapi-tabs {
  margin-top: -6px;
}
</style>
