<template>
  <div class="page">
    <SdPageHeader title="数据源管理" subtitle="注册数据源、连通性测试与健康态跟踪">
      <template #actions>
        <el-button v-if="user.hasPerm('source:manage')" type="primary" :icon="Plus" @click="openCreate()">注册数据源</el-button>
      </template>
    </SdPageHeader>

    <div class="page-card">
      <div class="toolbar">
        <el-select v-model="query.sourceType" placeholder="全部类型" clearable style="width: 180px" @change="search">
          <el-option v-for="t in SOURCE_TYPES" :key="t.value" :label="`${t.label} ${t.value}`" :value="t.value" />
        </el-select>
        <el-input v-model="query.keyword" placeholder="名称 / source_id" clearable style="width: 240px" @keyup.enter="search" />
        <el-button type="primary" :icon="Search" @click="search">查询</el-button>
        <el-button :icon="RefreshLeft" @click="reset">重置</el-button>
      </div>

      <SdStateView :loading="loading" :error="!!error" :error-text="error" :empty="!loading && !list.length" empty-text="暂无数据源" @retry="load">
        <el-table :data="list" stripe>
          <el-table-column prop="sourceId" label="source_id" width="160">
            <template #default="{ row }">
              <el-link type="primary" class="mono" @click="$router.push(`/sources/${row.sourceId}`)">{{ row.sourceId }}</el-link>
            </template>
          </el-table-column>
          <el-table-column prop="sourceName" label="名称" min-width="170" show-overflow-tooltip />
          <el-table-column label="类型" width="130">
            <template #default="{ row }">
              <el-tag size="small" :type="sourceTypeTag(row.sourceType)">{{ sourceTypeLabel(row.sourceType) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="健康态" width="100">
            <template #default="{ row }"><SdStatusTag :status="row.healthStatus || '未知'" type="source" /></template>
          </el-table-column>
          <el-table-column label="状态" width="90">
            <template #default="{ row }"><SdStatusTag :status="row.status" type="source" /></template>
          </el-table-column>
          <el-table-column label="Robots" width="110">
            <template #default="{ row }">
              <el-tag size="small" :type="robotsTag(robotsResultOf(row))">{{ robotsResultOf(row) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="创建人" width="110" show-overflow-tooltip>
            <template #default="{ row }">{{ row.ownerName || row.ownerId || '-' }}</template>
          </el-table-column>
          <el-table-column label="限流" width="120">
            <template #default="{ row }">{{ row.rateLimit }} 次/秒 · ≥{{ row.minInterval }}s</template>
          </el-table-column>
          <el-table-column prop="lastProbeTime" label="最近探测" width="170" />
          <el-table-column label="操作" width="250" fixed="right">
            <template #default="{ row }">
              <el-button
                v-if="user.hasPerm('source:manage') && user.canOperateOwner(row.ownerId)"
                link
                :loading="probing === row.sourceId"
                @click="probe(row)"
              >
                测试
              </el-button>
              <el-button
                v-if="user.hasPerm('source:manage') && user.canOperateOwner(row.ownerId)"
                link
                :loading="robotsChecking === row.sourceId"
                @click="checkRobots(row)"
              >
                Robots 校验
              </el-button>
              <el-button v-if="user.hasPerm('source:manage') && user.canOperateOwner(row.ownerId)" link @click="openEdit(row)">编辑</el-button>
              <el-button v-if="user.hasPerm('source:manage') && user.canOperateOwner(row.ownerId)" link type="danger" @click="remove(row)">删除</el-button>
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

    <el-dialog v-model="dialog.visible" :title="dialog.editing ? '编辑数据源' : '注册数据源'" width="720px" destroy-on-close>
      <el-form ref="formRef" :model="form" label-width="110px" :rules="rules">
        <el-form-item label="数据源名称" prop="sourceName">
          <el-input v-model="form.sourceName" placeholder="例如：CRM 业务库" />
        </el-form-item>
        <el-form-item label="类型" prop="sourceType">
          <el-radio-group v-model="form.sourceType" :disabled="dialog.editing" class="type-group" @change="applyTemplate">
            <el-radio-button v-for="t in SOURCE_TYPES" :key="t.value" :value="t.value">{{ t.label }}</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="限流策略">
          <el-space>
            <span>每秒</span>
            <el-input-number v-model="form.rateLimit" :min="1" :max="1000" controls-position="right" style="width: 110px" />
            <span>次，最小间隔</span>
            <el-input-number v-model="form.minInterval" :min="0" :max="3600" controls-position="right" style="width: 110px" />
            <span>秒</span>
          </el-space>
        </el-form-item>
        <el-form-item label="凭证">
          <el-select
            v-model="form.credentialRef"
            :disabled="!canSelectCredential"
            clearable
            filterable
            placeholder="不使用独立凭证（连接配置内联凭据）"
            style="width: 100%"
          >
            <el-option
              v-for="c in availableCredentials"
              :key="c.credentialId"
              :label="credentialOptionLabel(c)"
              :value="c.credentialId"
            />
          </el-select>
          <div class="muted tip">
            凭证由凭证中心独立加密托管；绑定后连接配置中的内联密码 / 令牌与敏感请求头会被清理，运行时按「连接 &lt; 凭证展开 &lt; 默认采集参数 &lt; 需求绑定」四层合并。
            <template v-if="!user.hasPerm('credential:view')">当前角色无凭证查看权限，仅可使用连接配置内联凭据。</template>
            <template v-else>
              <el-link type="primary" @click="$router.push('/credentials')">前往凭证中心</el-link>
            </template>
          </div>
        </el-form-item>

        <!-- 文件：配置本地目录，采集时读取目录下文本文件 -->
        <template v-if="form.sourceType === 'FILE'">
          <el-form-item label="本地目录地址" prop="fileDir">
            <el-input v-model="form.fileDir" class="mono" placeholder="例如：/data/import/shop 或 D:\data\import" />
            <div class="muted tip">
              填写平台后端可直接访问的本地目录绝对路径；采集时自动读取目录下的 CSV / TSV / TXT 文件，按下方解析配置解析后写入采集结果。
            </div>
          </el-form-item>
          <el-form-item label="解析配置">
            <el-space wrap>
              <span>分隔符</span>
              <el-input v-model="form.delimiter" style="width: 130px" placeholder="自动（CSV=, TSV=TAB）" />
              <span>编码</span>
              <el-select v-model="form.encoding" style="width: 110px">
                <el-option label="UTF-8" value="UTF-8" />
                <el-option label="GBK" value="GBK" />
              </el-select>
              <el-checkbox v-model="form.hasHeader">首行为表头</el-checkbox>
            </el-space>
            <div class="muted tip">
              分隔符留空时按文件扩展名自动识别；目录内多个文件按文件名顺序依次读取，每个文件独立解析表头。
            </div>
          </el-form-item>
        </template>

        <!-- 数据服务：对接已开发的采集执行服务 -->
        <template v-else-if="form.sourceType === 'SERVICE'">
          <el-form-item label="采集服务节点" required>
            <el-radio-group v-model="form.serviceNodeMode" @change="onServiceNodeModeChange">
              <el-radio-button value="AUTO">自动（节点池）</el-radio-button>
              <el-radio-button value="FIXED">指定固定节点</el-radio-button>
            </el-radio-group>
            <div v-if="form.serviceNodeMode === 'AUTO'" class="muted tip">
              <template v-if="serviceCatalog.nodes.length">
                按节点池健康状态与权重自动选择，触发失败自动切换下一节点（共 {{ serviceCatalog.nodes.length }} 个节点，可用 {{ availableServiceNodeCount }} 个）。
              </template>
              <template v-else>
                尚未配置节点池，将使用默认地址：<span class="mono">{{ serviceCatalog.defaultBaseUrl || '-' }}</span>。
              </template>
              <el-link type="primary" @click="$router.push('/collection-services')">前往数据服务管理维护节点</el-link>
            </div>
            <template v-else>
              <el-select
                v-model="form.serviceBaseUrl"
                filterable
                allow-create
                default-first-option
                placeholder="选择或输入采集服务节点地址"
                style="width: 100%; margin-top: 8px"
              >
                <el-option
                  v-for="n in serviceCatalog.nodes"
                  :key="n.nodeId"
                  :label="`${n.nodeName}（${n.baseUrl}）`"
                  :value="n.baseUrl"
                  :disabled="n.status === '停用'"
                >
                  <span>{{ n.nodeName }}</span>
                  <span class="muted" style="float: right">{{ n.baseUrl }}<template v-if="n.status === '停用'"> · 已停用</template></span>
                </el-option>
              </el-select>
              <div class="muted tip">固定节点不参与自动切换，节点异常时触发会直接失败；需要自动容灾请选择「自动（节点池）」。节点池外的旧地址也可继续固定使用。</div>
            </template>
          </el-form-item>
          <el-form-item label="数据服务" required>
            <el-select v-model="form.serviceId" placeholder="选择数据服务" style="width: 100%" @change="onServicePlatformChange">
              <el-option
                v-for="p in serviceCatalog.platforms"
                :key="p.serviceId || p.platform"
                :label="`${p.name}（${p.platform}）`"
                :value="p.serviceId || p.platform"
                :disabled="p.status === '停用'"
              >
                <span>{{ p.name }}</span>
                <span class="muted" style="float: right">{{ p.platform }}<template v-if="p.status === '停用'"> · 已停用</template></span>
              </el-option>
            </el-select>
            <div v-if="currentServicePlatform?.description" class="muted tip">{{ currentServicePlatform.description }}</div>
          </el-form-item>
          <el-form-item label="服务功能" required>
            <el-select v-model="form.serviceActionId" placeholder="选择服务功能" style="width: 100%" @change="onServiceActionChange">
              <el-option
                v-for="a in currentServiceActions"
                :key="a.actionId || a.endpoint"
                :label="`${a.name}（${a.endpoint}）`"
                :value="a.actionId || a.endpoint"
                :disabled="a.status === '停用'"
              >
                <span>{{ a.name }}</span>
                <span class="muted" style="float: right">{{ a.endpoint }} · {{ a.httpMethod || a.method || 'GET' }}</span>
              </el-option>
            </el-select>
            <div v-if="currentServiceAction" class="muted tip">
              {{ currentServiceAction.description }}
              · 请求方式：<el-tag size="small" :type="serviceMethodTag">{{ currentServiceMethod }}</el-tag>
              <template v-if="currentServiceMethod !== 'GET'">
                · 参数位置：{{ currentServiceParamLocation === 'BODY' ? 'JSON 请求体（BODY）' : '查询参数（QUERY）' }}
              </template>
              · 状态接口：<span class="mono">{{ currentServiceAction.statusPath || '-' }}</span>
            </div>
          </el-form-item>
          <el-form-item v-if="currentServiceAction?.statusOnly" label="结果表">
            <div class="muted tip">该接口为服务状态/存活查询接口，不产出结果表数据，无需配置结果表。</div>
          </el-form-item>
          <el-form-item v-else-if="currentServiceResultTables.length" label="结果表" required>
            <el-select
              v-model="form.serviceResultTables"
              placeholder="选择采集服务结果表（可多选）"
              multiple
              filterable
              allow-create
              default-first-option
              style="width: 100%"
              @change="onServiceResultTablesChange"
            >
              <el-option
                v-for="t in currentServiceResultTables"
                :key="t.table"
                :label="`${t.name || t.table}（${t.table}）`"
                :value="t.table"
              >
                <span>{{ t.name || t.table }}</span>
                <span class="muted" style="float: right">{{ t.table }}</span>
              </el-option>
            </el-select>
            <div class="muted tip">可勾选一张或多张结果表；触发采集后只触发一次并等待后台任务完成，再按各表增量字段分别增量读取新增行，经字段映射写入平台采集结果表。</div>
          </el-form-item>
          <el-form-item v-else label="结果表">
            <div class="muted tip">该服务功能未配置结果表，请先在「数据服务管理」中维护，或在下方填写结果表。</div>
          </el-form-item>
          <el-form-item v-if="form.serviceResultTables.length" label="增量字段">
            <div class="service-table-grid">
              <div v-for="t in form.serviceResultTables" :key="t" class="service-table-item">
                <span class="service-table-name mono">{{ t }}</span>
                <el-input v-model="form.serviceTableColumns[t]" class="mono" placeholder="默认 id（自增主键）" />
              </div>
            </div>
            <div class="muted tip">每张结果表独立配置增量字段，按该字段对比上次水位增量读取，首次执行只拉取本次触发后新增的数据；留空则使用结果表默认增量字段。</div>
          </el-form-item>
          <el-form-item v-if="currentServiceActionParams.length" label="采集参数">
            <div class="param-grid">
              <div v-for="p in currentServiceActionParams" :key="p.name" class="param-item">
                <div class="param-label">{{ p.label || p.name }}<span v-if="p.required" class="req-mark">*</span></div>
                <el-select
                  v-if="p.options && p.options.length"
                  v-model="form.serviceParams[p.name]"
                  :placeholder="p.placeholder || '请选择'"
                  clearable
                  style="width: 100%"
                >
                  <el-option v-for="opt in p.options" :key="opt" :label="opt" :value="opt" />
                </el-select>
                <el-input
                  v-else
                  v-model="form.serviceParams[p.name]"
                  :type="p.type === 'textarea' ? 'textarea' : 'text'"
                  :placeholder="p.placeholder"
                  clearable
                />
              </div>
            </div>
            <div class="muted tip">
              <template v-if="currentServiceMethod !== 'GET' && currentServiceParamLocation === 'BODY'">
                参数以 JSON 请求体（BODY）提交给采集服务，留空则不传。
              </template>
              <template v-else>
                参数以查询参数（query）透传给采集服务，留空则不传。
              </template>
              参数定义与请求方式在「数据服务管理」中维护。
            </div>
          </el-form-item>
          <el-form-item v-if="!serviceCatalog.platforms.length" label=" ">
            <el-alert type="warning" :closable="false" title="采集服务目录加载失败，请刷新页面重试" />
          </el-form-item>
        </template>

        <!-- 自动化脚本：AI 形式预留 -->
        <template v-else-if="form.sourceType === 'AI_SCRIPT'">
          <el-form-item label="执行说明">
            <el-alert
              type="success"
              :closable="false"
              show-icon
              title="自动化脚本（AI 形式）在沙箱中执行已审批生效的脚本"
              description="请先在「脚本工作台」编写脚本、通过静态安全检查与沙箱试运行，并提交审批生效。任务采集时按 scriptId 精确匹配，或按关联需求匹配最近一次审批生效的脚本；未生效、审批哈希不一致或检查已过期的脚本将被拒绝执行。"
            />
          </el-form-item>
          <el-form-item label="脚本配置">
            <el-input v-model="form.connConfigText" type="textarea" :rows="7" class="mono" spellcheck="false" />
            <div class="muted tip">
              示例：<span class="mono">{ "scriptId": "SCR_xxxx", "params": { "keyword": "订单" }, "maxRows": 500 }</span>；
              留空或用 <span class="mono">params</span> 传参即可，采集时自动合并水位线与任务上下文（demandId / jobId / batchNo / traceId）。
            </div>
          </el-form-item>
        </template>

        <!-- 数据库 / 接口：配置 JSON -->
        <template v-else>
          <el-form-item label="连接配置">
            <el-input v-model="form.connConfigText" type="textarea" :rows="8" class="mono" spellcheck="false" />
            <div class="muted tip">
              凭据由后端 AES 加密存储；前端只提交配置，不回显明文。
              <template v-if="form.sourceType === 'DB'">
                DB 示例：<span class="mono">{ "url": "jdbc:mysql://host:3306/db", "username": "u", "password": "p", "sql": "SELECT ..." }</span>
              </template>
              <template v-else>
                API 示例：<span class="mono">{ "baseUrl": "https://api.example.com", "url": "/v1/orders", "method": "GET", "headers": {}, "listPath": "data.list" }</span>
              </template>
            </div>
          </el-form-item>
        </template>

        <el-form-item label="默认采集参数">
          <el-input
            v-model="form.defaultConfigText"
            type="textarea"
            :rows="3"
            class="mono"
            spellcheck="false"
            :placeholder="defaultConfigPlaceholder"
          />
          <div class="muted tip">
            可选 JSON 对象，作为该数据源的采集参数默认层（如采集 SQL / 列表路径 / 结果表 / 最大行数），需求绑定时可再覆盖；留空表示不配置。
            <template v-if="currentBindingKeys.length">
              允许的键：<span class="mono">{{ currentBindingKeys.join(' / ') }}</span>。
            </template>
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance } from 'element-plus'
import { Plus, RefreshLeft, Search } from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import SdStateView from '@/components/SdStateView.vue'
import SdStatusTag from '@/components/SdStatusTag.vue'
import { http, type PageResult } from '@/utils/request'
import { SOURCE_TYPES, sourceTypeLabel, sourceTypeTag } from '@/utils/sourceType'
import { sourceTypeApi } from '@/api/credential'
import { useUserStore } from '@/stores/user'

interface ServiceParamDef {
  name: string
  label: string
  type?: string
  placeholder?: string
  defaultValue?: string
  required?: boolean
  options?: string[] | null
}

interface ServiceResultTableDef {
  table: string
  name?: string
  incrementalColumn?: string
}

interface ServiceActionDef {
  actionId: string
  serviceId: string
  action: string
  actionCode?: string
  name: string
  actionName?: string
  endpoint: string
  statusPath: string
  description?: string
  httpMethod?: string
  method?: string
  paramLocation?: string
  statusOnly?: boolean
  status?: string
  params: ServiceParamDef[]
  resultTables?: ServiceResultTableDef[]
}

interface ServiceNodeDef {
  nodeId: string
  nodeName: string
  baseUrl: string
  weight?: number
  status: string
  healthy?: boolean
  lastProbeOk?: boolean | null
  lastProbeTime?: string | null
  lastLatencyMs?: number | null
  lastError?: string | null
}

interface ServicePlatformDef {
  platform: string
  serviceId: string
  serviceCode?: string
  name: string
  description?: string
  status?: string
  actions: ServiceActionDef[]
}

const user = useUserStore()
const loading = ref(false)
const saving = ref(false)
const error = ref('')
const list = ref<any[]>([])
const total = ref(0)
const probing = ref('')
const robotsChecking = ref('')
const credentials = ref<any[]>([])
const sourceTypeSchemas = ref<Record<string, any>>({})
const query = reactive({ page: 1, pageSize: 10, keyword: '', sourceType: '' })
const dialog = reactive({ visible: false, editing: false })
const formRef = ref<FormInstance>()
const serviceCatalog = reactive<{ defaultBaseUrl: string; platforms: ServicePlatformDef[]; nodes: ServiceNodeDef[] }>({
  defaultBaseUrl: '',
  platforms: [],
  nodes: []
})

const DEFAULT_TEMPLATES: Record<string, any> = {
  DB: { url: 'jdbc:mysql://<db-host>:3306/<db-name>?useSSL=false&serverTimezone=Asia/Shanghai', username: '<db-user>', password: '', sql: 'SELECT 1' },
  API: { baseUrl: 'https://example.com/api', url: '/v1/orders', method: 'GET', headers: {}, listPath: 'data.list' },
  AI_SCRIPT: { scriptId: '', params: {}, maxRows: 500 }
}

const form = reactive<any>({
  sourceId: '',
  sourceName: '',
  sourceType: 'DB',
  rateLimit: 5,
  minInterval: 3,
  credentialRef: '',
  defaultConfigText: '',
  connConfigText: JSON.stringify(DEFAULT_TEMPLATES.DB, null, 2),
  fileDir: '',
  delimiter: '',
  encoding: 'UTF-8',
  hasHeader: true,
  serviceNodeMode: 'AUTO',
  serviceBaseUrl: '',
  serviceId: '',
  serviceActionId: '',
  serviceResultTables: [] as string[],
  serviceTableColumns: {} as Record<string, string>,
  serviceParams: {} as Record<string, string>
})

const rules = {
  sourceName: [{ required: true, message: '请输入数据源名称', trigger: 'blur' }],
  sourceType: [{ required: true, message: '请选择类型', trigger: 'change' }],
  fileDir: [
    {
      validator: (_rule: any, value: any, callback: any) => {
        if (form.sourceType === 'FILE' && !String(value || '').trim()) {
          return callback(new Error('请输入本地目录地址'))
        }
        callback()
      },
      trigger: 'blur'
    }
  ],
  connConfigText: [
    {
      validator: (_rule: any, value: any, callback: any) => {
        if (form.sourceType === 'FILE' || form.sourceType === 'SERVICE') return callback()
        if (!value || !String(value).trim()) return callback(new Error('请填写连接配置 JSON'))
        callback()
      },
      trigger: 'blur'
    }
  ]
}

const currentServicePlatform = computed(() =>
  serviceCatalog.platforms.find((p) => (p.serviceId || p.platform) === form.serviceId)
)
const canSelectCredential = computed(() => user.hasPerm('credential:view'))
const currentTypeSchema = computed(() => sourceTypeSchemas.value[form.sourceType])
const currentBindingKeys = computed<string[]>(() => currentTypeSchema.value?.bindingKeys || [])
const currentCredentialAuthTypes = computed<string[]>(() => {
  const schema = currentTypeSchema.value
  return schema?.credentialSchema?.authTypes || schema?.credentialAuthTypes || []
})
const availableCredentials = computed(() => {
  const allowed = currentCredentialAuthTypes.value
  return credentials.value.filter((c) => {
    if (!c) return false
    if (allowed.length && !allowed.includes(c.authType)) return false
    return true
  })
})
const defaultConfigPlaceholder = computed(() => {
  const keys = currentBindingKeys.value
  return keys.length ? `例如：{ "${keys[0]}": ... }` : '{}'
})

function credentialOptionLabel(c: any) {
  const parts = [c.credentialName]
  const typeText = c.authTypeLabel || c.authType
  if (typeText) parts.push(typeText)
  if (c.maskedAccount) parts.push(c.maskedAccount)
  if (c.status && c.status !== '启用') parts.push(c.status)
  return parts.join(' · ')
}

async function loadCredentials() {
  if (!user.hasPerm('credential:view')) return
  try {
    const data = await http.get<PageResult<any>>('/credentials', { page: 1, pageSize: 200 })
    credentials.value = data.list || []
  } catch {
    credentials.value = []
  }
}

async function loadSourceTypes() {
  try {
    const types = await sourceTypeApi.list()
    const map: Record<string, any> = {}
    for (const t of types || []) map[t.type] = t
    sourceTypeSchemas.value = map
  } catch {
    sourceTypeSchemas.value = {}
  }
}
const currentServiceActions = computed(() => currentServicePlatform.value?.actions || [])
const currentServiceAction = computed(() =>
  currentServiceActions.value.find((a) => (a.actionId || a.endpoint) === form.serviceActionId)
)
const currentServiceActionParams = computed(() => currentServiceAction.value?.params || [])
const currentServiceResultTables = computed(() => currentServiceAction.value?.resultTables || [])
const currentServiceMethod = computed(() => {
  const a = currentServiceAction.value
  return String(a?.httpMethod || a?.method || 'GET').toUpperCase()
})
const currentServiceParamLocation = computed(() => {
  if (currentServiceMethod.value === 'GET') return 'QUERY'
  return String(currentServiceAction.value?.paramLocation || 'QUERY').toUpperCase()
})
const serviceMethodTag = computed(() => {
  const m = currentServiceMethod.value
  if (m === 'GET') return 'success'
  if (m === 'POST') return 'primary'
  if (m === 'DELETE') return 'danger'
  return 'warning'
})
const availableServiceNodeCount = computed(
  () => serviceCatalog.nodes.filter((n) => n.status !== '停用' && n.healthy !== false).length
)

function normalizeBaseUrlStr(raw: any): string {
  return String(raw || '').trim().replace(/\/+$/, '')
}

function findNodeByUrl(raw: any): ServiceNodeDef | null {
  const url = normalizeBaseUrlStr(raw)
  if (!url) return null
  return serviceCatalog.nodes.find((n) => normalizeBaseUrlStr(n.baseUrl) === url) || null
}

function onServiceNodeModeChange(mode: string) {
  if (mode === 'FIXED' && !String(form.serviceBaseUrl || '').trim()) {
    const enabled = serviceCatalog.nodes.find((n) => n.status !== '停用')
    form.serviceBaseUrl = enabled?.baseUrl || serviceCatalog.defaultBaseUrl || ''
  }
}

async function loadServiceCatalog() {
  try {
    const data = await http.get<any>('/sources/service-catalog')
    serviceCatalog.defaultBaseUrl = data?.defaultBaseUrl || ''
    serviceCatalog.platforms = data?.platforms || []
    serviceCatalog.nodes = data?.nodes || []
  } catch {
    serviceCatalog.platforms = []
    serviceCatalog.nodes = []
  }
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const data = await http.get<PageResult<any>>('/sources', {
      page: query.page,
      pageSize: query.pageSize,
      keyword: query.keyword || undefined,
      sourceType: query.sourceType || undefined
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
  query.sourceType = ''
  search()
}

function resetFileFields() {
  form.fileDir = ''
  form.delimiter = ''
  form.encoding = 'UTF-8'
  form.hasHeader = true
}

function resetServiceFields() {
  form.serviceNodeMode = 'AUTO'
  form.serviceBaseUrl = ''
  form.serviceId = ''
  form.serviceActionId = ''
  form.serviceResultTables = []
  form.serviceTableColumns = {}
  form.serviceParams = {}
}

function syncServiceParams() {
  const next: Record<string, string> = {}
  for (const p of currentServiceActionParams.value) {
    const existing = form.serviceParams?.[p.name]
    const text = existing === undefined || existing === null ? '' : String(existing)
    next[p.name] = text !== '' ? text : p.defaultValue || ''
  }
  form.serviceParams = next
}

function defaultColumnOf(table: string) {
  const matched = currentServiceResultTables.value.find((t) => t.table === table)
  return matched?.incrementalColumn || 'id'
}

function syncServiceTableColumns() {
  const next: Record<string, string> = {}
  for (const t of form.serviceResultTables) {
    next[t] = form.serviceTableColumns?.[t] ?? ''
  }
  form.serviceTableColumns = next
}

function applyServiceResultDefaults(force = false) {
  const tables = currentServiceResultTables.value
  if (!tables.length) {
    if (force) {
      form.serviceResultTables = []
      form.serviceTableColumns = {}
    }
    return
  }
  if (force || !form.serviceResultTables.length) {
    form.serviceResultTables = [tables[0].table]
  }
  syncServiceTableColumns()
  for (const t of form.serviceResultTables) {
    if (!form.serviceTableColumns[t]) form.serviceTableColumns[t] = defaultColumnOf(t)
  }
}

function onServiceResultTablesChange(values: string[]) {
  form.serviceResultTables = (values || []).filter((t) => !!String(t || '').trim())
  syncServiceTableColumns()
  for (const t of form.serviceResultTables) {
    if (!form.serviceTableColumns[t]) form.serviceTableColumns[t] = defaultColumnOf(t)
  }
}

function findServiceByIdOrCode(raw: string): ServicePlatformDef | null {
  if (!raw) return null
  return serviceCatalog.platforms.find((p) => p.serviceId === raw || p.platform === raw || p.serviceCode === raw) || null
}

function findActionById(serviceId: string, actionId: string): ServiceActionDef | null {
  const svc = findServiceByIdOrCode(serviceId)
  return (svc?.actions || []).find((a) => a.actionId === actionId) || null
}

function firstEnabledAction(service: ServicePlatformDef | null | undefined): ServiceActionDef | null {
  const actions = service?.actions || []
  return actions.find((a) => a.status !== '停用') || actions[0] || null
}

function initServiceDefaults() {
  if (!form.serviceNodeMode) form.serviceNodeMode = 'AUTO'
  if (!form.serviceId && serviceCatalog.platforms.length) {
    const first = serviceCatalog.platforms.find((p) => p.status !== '停用') || serviceCatalog.platforms[0]
    form.serviceId = first.serviceId || first.platform
    form.serviceActionId = ''
  }
  if (!form.serviceActionId) {
    const action = firstEnabledAction(currentServicePlatform.value)
    form.serviceActionId = action ? action.actionId || action.endpoint : ''
  }
  syncServiceParams()
  applyServiceResultDefaults(!form.serviceResultTables.length)
}

function onServicePlatformChange() {
  const action = firstEnabledAction(currentServicePlatform.value)
  form.serviceActionId = action ? action.actionId || action.endpoint : ''
  form.serviceResultTables = []
  form.serviceTableColumns = {}
  form.serviceParams = {}
  syncServiceParams()
  applyServiceResultDefaults(true)
}

function onServiceActionChange() {
  form.serviceResultTables = []
  form.serviceTableColumns = {}
  form.serviceParams = {}
  syncServiceParams()
  applyServiceResultDefaults(true)
}

function applyTemplate() {
  if (form.sourceType === 'FILE') {
    resetFileFields()
  } else if (form.sourceType === 'SERVICE') {
    resetServiceFields()
    if (serviceCatalog.platforms.length) initServiceDefaults()
    else loadServiceCatalog().then(() => initServiceDefaults())
  } else {
    form.connConfigText = JSON.stringify(DEFAULT_TEMPLATES[form.sourceType] || {}, null, 2)
  }
}

function openCreate() {
  dialog.editing = false
  dialog.visible = true
  Object.assign(form, {
    sourceId: '',
    sourceName: '',
    sourceType: 'DB',
    rateLimit: 5,
    minInterval: 3,
    credentialRef: '',
    defaultConfigText: '',
    connConfigText: JSON.stringify(DEFAULT_TEMPLATES.DB, null, 2),
    serviceNodeMode: 'AUTO',
    serviceBaseUrl: '',
    serviceId: '',
    serviceActionId: '',
    serviceResultTables: [],
    serviceTableColumns: {},
    serviceParams: {}
  })
  resetFileFields()
}

function configObject(raw: any): any {
  let cfg = raw
  // 列表/详情接口返回的是 JSON 字符串，需先解成对象后才能在编辑框里重新序列化
  if (typeof cfg === 'string') {
    try {
      cfg = JSON.parse(cfg)
    } catch {
      cfg = {}
    }
  }
  if (typeof cfg === 'string') return configObject(cfg)
  return cfg && typeof cfg === 'object' ? cfg : {}
}

function parseResultTablesConfig(list: any): any[] {
  if (Array.isArray(list)) return list
  if (typeof list === 'string' && list.trim()) {
    try {
      const parsed = JSON.parse(list)
      return Array.isArray(parsed) ? parsed : []
    } catch {
      return []
    }
  }
  return []
}

function loadServiceResultTablesFromConfig(cfg: any) {
  const tables: string[] = []
  const columns: Record<string, string> = {}
  for (const item of parseResultTablesConfig(cfg?.resultTables)) {
    const table = typeof item === 'string' ? item : item?.table
    const key = String(table || '').trim()
    if (!key || tables.includes(key)) continue
    tables.push(key)
    columns[key] =
      item && typeof item === 'object' && item.incrementalColumn ? String(item.incrementalColumn) : ''
  }
  if (!tables.length && cfg?.resultTable) {
    const key = String(cfg.resultTable).trim()
    if (key) {
      tables.push(key)
      columns[key] = cfg.incrementalColumn ? String(cfg.incrementalColumn) : ''
    }
  }
  form.serviceResultTables = tables
  form.serviceTableColumns = columns
}

function defaultConfigToText(raw: any): string {
  if (raw == null || raw === '') return ''
  const cfg = configObject(raw)
  if (!cfg || typeof cfg !== 'object' || !Object.keys(cfg).length) return ''
  return JSON.stringify(cfg, null, 2)
}

function openEdit(row: any) {
  dialog.editing = true
  dialog.visible = true
  const cfg = configObject(row.connConfig)
  const defaultConfigText = defaultConfigToText(row.defaultConfig)
  Object.assign(form, {
    sourceId: row.sourceId,
    sourceName: row.sourceName,
    sourceType: row.sourceType,
    rateLimit: row.rateLimit,
    minInterval: row.minInterval,
    credentialRef: row.credentialRef || '',
    defaultConfigText,
    connConfigText: '',
    fileDir: '',
    delimiter: '',
    encoding: 'UTF-8',
    hasHeader: true,
    serviceNodeMode: 'AUTO',
    serviceBaseUrl: '',
    serviceId: '',
    serviceActionId: '',
    serviceResultTables: [],
    serviceTableColumns: {},
    serviceParams: {}
  })
  if (row.sourceType === 'FILE') {
    form.fileDir = cfg.path || cfg.url || ''
    form.delimiter = cfg.delimiter === undefined ? '' : String(cfg.delimiter)
    form.encoding = cfg.encoding || 'UTF-8'
    form.hasHeader = !(cfg.hasHeader === false || cfg.hasHeader === 'false')
  } else if (row.sourceType === 'SERVICE') {
    loadServiceResultTablesFromConfig(cfg)
    form.serviceParams = cfg.params && typeof cfg.params === 'object' ? { ...cfg.params } : {}
    const applyServiceNodeMode = () => {
      const mode = String(cfg.nodeMode || '').toUpperCase()
      const rawUrl = normalizeBaseUrlStr(cfg.baseUrl)
      if (mode === 'FIXED') {
        form.serviceNodeMode = 'FIXED'
        form.serviceBaseUrl = rawUrl
      } else if (mode === 'AUTO') {
        form.serviceNodeMode = 'AUTO'
        form.serviceBaseUrl = ''
      } else if (rawUrl && !findNodeByUrl(rawUrl)) {
        // 存量数据源：节点池外地址保持固定，节点池内地址/空地址走自动
        form.serviceNodeMode = 'FIXED'
        form.serviceBaseUrl = rawUrl
      } else {
        form.serviceNodeMode = 'AUTO'
        form.serviceBaseUrl = ''
      }
      onServiceNodeModeChange(form.serviceNodeMode)
    }
    const applyServiceSelection = () => {
      applyServiceNodeMode()
      let svc = findServiceByIdOrCode(cfg.serviceId) || findServiceByIdOrCode(cfg.platform)
      let act: ServiceActionDef | null = null
      if (cfg.actionId) {
        for (const p of serviceCatalog.platforms) {
          const hit = (p.actions || []).find((a) => a.actionId === cfg.actionId)
          if (hit) {
            svc = p
            act = hit
            break
          }
        }
      }
      if (!act && cfg.endpoint) {
        if (svc) {
          const hit = (svc.actions || []).find((a) => a.endpoint === cfg.endpoint)
          if (hit) act = hit
        }
        if (!act) {
          for (const p of serviceCatalog.platforms) {
            const hit = (p.actions || []).find((a) => a.endpoint === cfg.endpoint)
            if (hit) {
              svc = p
              act = hit
              break
            }
          }
        }
      }
      if (!act && svc) act = firstEnabledAction(svc)
      form.serviceId = svc ? svc.serviceId || svc.platform : ''
      form.serviceActionId = act ? act.actionId || act.endpoint : ''
      syncServiceParams()
      applyServiceResultDefaults(false)
    }
    if (!serviceCatalog.platforms.length) {
      loadServiceCatalog().then(applyServiceSelection)
    } else {
      applyServiceSelection()
    }
  } else {
    form.connConfigText = JSON.stringify(cfg, null, 2)
  }
}

function buildFileConfig(): any | null {
  const dir = String(form.fileDir || '').trim()
  if (!dir) {
    ElMessage.error('请输入本地目录地址')
    return null
  }
  return {
    path: dir,
    delimiter: form.delimiter || '',
    encoding: form.encoding || 'UTF-8',
    hasHeader: form.hasHeader ? 'true' : 'false'
  }
}

function buildServiceConfig(): any | null {
  const nodeMode = form.serviceNodeMode === 'FIXED' ? 'FIXED' : 'AUTO'
  let baseUrl = ''
  if (nodeMode === 'FIXED') {
    baseUrl = normalizeBaseUrlStr(form.serviceBaseUrl)
    if (!baseUrl) {
      ElMessage.error('请选择或输入固定节点地址')
      return null
    }
    if (!/^https?:\/\//i.test(baseUrl)) {
      ElMessage.error('采集服务地址需以 http:// 或 https:// 开头')
      return null
    }
  } else if (!serviceCatalog.nodes.length && !String(serviceCatalog.defaultBaseUrl || '').trim()) {
    ElMessage.error('节点池为空，请先在「数据服务管理 → 服务节点」中配置采集服务节点')
    return null
  }
  const service = currentServicePlatform.value
  if (!service) {
    ElMessage.error('请选择数据服务')
    return null
  }
  const action = currentServiceAction.value
  if (!action) {
    ElMessage.error('请选择服务功能')
    return null
  }
  const method = currentServiceMethod.value
  const paramLocation = currentServiceParamLocation.value
  const tables: string[] = []
  if (!action.statusOnly) {
    for (const raw of form.serviceResultTables || []) {
      const t = String(raw || '').trim()
      if (!t || tables.includes(t)) continue
      if (!/^[A-Za-z0-9_]+$/.test(t)) {
        ElMessage.error('结果表名只能包含字母、数字和下划线')
        return null
      }
      tables.push(t)
    }
    if (!tables.length && currentServiceResultTables.value.length) {
      ElMessage.error('请选择或填写采集服务结果表')
      return null
    }
  }
  const resultTables: any[] = []
  for (const t of tables) {
    const col = String(form.serviceTableColumns?.[t] || '').trim()
    if (col && !/^[A-Za-z0-9_]+$/.test(col)) {
      ElMessage.error(`结果表 ${t} 的增量字段只能包含字母、数字和下划线`)
      return null
    }
    resultTables.push({ table: t, incrementalColumn: col || undefined })
  }
  const params: Record<string, string> = {}
  for (const p of action.params || []) {
    const value = String(form.serviceParams?.[p.name] ?? '').trim()
    if (!value) {
      if (p.required) {
        ElMessage.error(`请填写采集参数：${p.label || p.name}`)
        return null
      }
      continue
    }
    params[p.name] = value
  }
  const payload: any = {
    nodeMode,
    serviceId: service.serviceId || service.platform,
    serviceCode: service.serviceCode || service.platform,
    serviceName: service.name,
    actionId: action.actionId || action.endpoint,
    actionCode: action.actionCode || action.action,
    actionName: action.name || action.actionName,
    platform: service.platform,
    platformName: service.name,
    endpoint: action.endpoint,
    statusPath: action.statusPath,
    httpMethod: method,
    paramLocation,
    resultTable: resultTables.length ? resultTables[0].table : undefined,
    incrementalColumn: resultTables.length ? resultTables[0].incrementalColumn : undefined,
    resultTables,
    params
  }
  if (nodeMode === 'FIXED') payload.baseUrl = baseUrl
  return payload
}

async function save() {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return
  let connConfig: any
  if (form.sourceType === 'FILE') {
    connConfig = buildFileConfig()
    if (!connConfig) return
  } else if (form.sourceType === 'SERVICE') {
    connConfig = buildServiceConfig()
    if (!connConfig) return
  } else {
    try {
      connConfig = configObject(JSON.parse(form.connConfigText))
      if (!connConfig || typeof connConfig !== 'object' || Array.isArray(connConfig)) {
        throw new Error('not an object')
      }
    } catch {
      ElMessage.error('连接配置必须是合法的 JSON 对象')
      return
    }
  }
  saving.value = true
  try {
    let defaultConfig: any = {}
    const defaultsText = String(form.defaultConfigText || '').trim()
    if (defaultsText) {
      try {
        defaultConfig = JSON.parse(defaultsText)
        if (!defaultConfig || typeof defaultConfig !== 'object' || Array.isArray(defaultConfig)) {
          throw new Error('not an object')
        }
      } catch {
        ElMessage.error('默认采集参数必须是合法的 JSON 对象')
        saving.value = false
        return
      }
    }
    const payload: any = {
      sourceName: form.sourceName,
      sourceType: form.sourceType,
      connConfig,
      credentialRef: form.credentialRef || null,
      defaultConfig,
      rateLimit: form.rateLimit,
      minInterval: form.minInterval,
      status: '启用'
    }
    if (dialog.editing) {
      await http.put(`/sources/${form.sourceId}`, payload)
      ElMessage.success('已保存')
    } else {
      const created = await http.post<any>('/sources', payload)
      ElMessage.success(`数据源已注册：${created.sourceId}`)
    }
    dialog.visible = false
    load()
  } finally {
    saving.value = false
  }
}

async function probe(row: any) {
  probing.value = row.sourceId
  try {
    const res = await http.post<any>(`/sources/${row.sourceId}/test`)
    if (res.ok) ElMessage.success(`连通正常（${res.latencyMs}ms）：${res.message || ''}`)
    else ElMessage.error(res.message || '连通性测试失败')
    load()
  } finally {
    probing.value = ''
  }
}

/** FR-08 Robots 遵从：仅网页/接口类（API）数据源需校验，其余类型直接视为「不适用」 */
function robotsResultOf(row: any) {
  if (row.robotsResult && row.robotsResult !== '未校验') return row.robotsResult
  return row.sourceType === 'API' ? '未校验' : '不适用'
}

function robotsTag(result: string) {
  if (result === '允许') return 'success'
  if (result === '禁止') return 'danger'
  if (result === '未校验') return 'warning'
  return 'info'
}

async function checkRobots(row: any) {
  robotsChecking.value = row.sourceId
  try {
    const res = await http.post<any>(`/sources/${row.sourceId}/robots-check`)
    if (res.result === '禁止') ElMessage.error(`Robots 禁止采集：${res.detail || ''}`)
    else if (res.result === '允许') ElMessage.success(`Robots 允许采集：${res.detail || ''}`)
    else ElMessage.warning(`${res.result}：${res.detail || ''}`)
    load()
  } finally {
    robotsChecking.value = ''
  }
}

async function remove(row: any) {
  await ElMessageBox.confirm(`确认删除数据源「${row.sourceName}」？删除后不可恢复。`, '删除确认', { type: 'warning' })
  await http.delete(`/sources/${row.sourceId}`)
  ElMessage.success('已删除')
  load()
}

onMounted(() => {
  loadServiceCatalog()
  loadCredentials()
  loadSourceTypes()
  load()
})
</script>

<style scoped>
.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 12px;
}
.type-group {
  flex-wrap: wrap;
  row-gap: 6px;
}
.tip {
  font-size: 12px;
  line-height: 1.6;
}
.param-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px 14px;
  width: 100%;
}
.param-item {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.param-label {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.req-mark {
  color: var(--el-color-danger);
  margin-left: 2px;
}
.service-table-grid {
  display: flex;
  flex-direction: column;
  gap: 8px;
  width: 100%;
}
.service-table-item {
  display: flex;
  align-items: center;
  gap: 10px;
}
.service-table-name {
  flex: 0 0 200px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>
