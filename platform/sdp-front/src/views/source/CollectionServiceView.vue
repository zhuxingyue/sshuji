<template>
  <div class="page">
    <SdPageHeader title="数据服务管理" subtitle="维护采集服务与功能接口配置（请求方式、参数、结果表），数据源选择服务功能后按配置调用">
      <template #actions>
        <el-button v-if="canManage" type="primary" :icon="Plus" @click="openServiceDialog()">新增数据服务</el-button>
      </template>
    </SdPageHeader>

    <div class="page-card">
      <div class="toolbar">
        <el-input v-model="query.keyword" placeholder="服务名称 / 编码" clearable style="width: 240px" @keyup.enter="search" />
        <el-select v-model="query.status" placeholder="全部状态" clearable style="width: 140px" @change="search">
          <el-option label="启用" value="启用" />
          <el-option label="停用" value="停用" />
        </el-select>
        <el-button type="primary" :icon="Search" @click="search">查询</el-button>
        <el-button :icon="RefreshLeft" @click="reset">重置</el-button>
        <div class="toolbar-tip">
          <el-tag v-if="!canManage" size="small" type="info">只读模式：仅管理员可维护</el-tag>
        </div>
      </div>

      <SdStateView :loading="loading" :error="!!error" :error-text="error" :empty="!loading && !list.length" empty-text="暂无数据服务" @retry="load">
        <el-table :data="list" stripe row-key="serviceId" @expand-change="onExpandChange">
          <el-table-column type="expand" width="46">
            <template #default="{ row }">
              <div class="expand-panel">
                <div class="expand-head">
                  <span class="expand-title">功能接口列表</span>
                  <el-button v-if="canManage" size="small" type="primary" plain :icon="Plus" @click="openActionDialog(row)">新增功能接口</el-button>
                </div>
                <el-table :data="actionsOf(row)" size="small" v-loading="actionLoading[row.serviceId]" empty-text="暂无功能接口">
                  <el-table-column label="功能" min-width="180">
                    <template #default="{ row: a }">
                      <div class="cell-main">{{ a.actionName }}</div>
                      <div class="cell-sub mono">{{ a.actionCode }}</div>
                    </template>
                  </el-table-column>
                  <el-table-column label="请求" width="150">
                    <template #default="{ row: a }">
                      <el-tag size="small" :type="methodTag(a.httpMethod)">{{ a.httpMethod }}</el-tag>
                      <el-tag v-if="a.httpMethod !== 'GET'" size="small" type="info" class="ml4">{{ paramLocationLabel(a.paramLocation) }}</el-tag>
                    </template>
                  </el-table-column>
                  <el-table-column label="触发接口" min-width="220" show-overflow-tooltip>
                    <template #default="{ row: a }"><span class="mono">{{ a.endpoint }}</span></template>
                  </el-table-column>
                  <el-table-column label="状态接口" min-width="200" show-overflow-tooltip>
                    <template #default="{ row: a }"><span class="mono">{{ a.statusPath || '-' }}</span></template>
                  </el-table-column>
                  <el-table-column label="参数" min-width="150" show-overflow-tooltip>
                    <template #default="{ row: a }">{{ paramSummary(a) }}</template>
                  </el-table-column>
                  <el-table-column label="结果表" min-width="200" show-overflow-tooltip>
                    <template #default="{ row: a }">{{ resultSummary(a) }}</template>
                  </el-table-column>
                  <el-table-column label="状态" width="80">
                    <template #default="{ row: a }">
                      <el-tag size="small" :type="a.status === '启用' ? 'success' : 'info'">{{ a.status }}</el-tag>
                    </template>
                  </el-table-column>
                  <el-table-column v-if="canManage" label="操作" width="130" fixed="right">
                    <template #default="{ row: a }">
                      <el-button link @click="openActionDialog(row, a)">编辑</el-button>
                      <el-button link type="danger" @click="removeAction(row, a)">删除</el-button>
                    </template>
                  </el-table-column>
                </el-table>
              </div>
            </template>
          </el-table-column>
          <el-table-column prop="serviceCode" label="服务编码" width="180">
            <template #default="{ row }"><span class="mono">{{ row.serviceCode }}</span></template>
          </el-table-column>
          <el-table-column prop="serviceName" label="服务名称" min-width="150" show-overflow-tooltip />
          <el-table-column prop="description" label="说明" min-width="220" show-overflow-tooltip />
          <el-table-column label="功能数" width="80">
            <template #default="{ row }">{{ row.actionCount ?? 0 }}</template>
          </el-table-column>
          <el-table-column label="状态" width="80">
            <template #default="{ row }">
              <el-tag size="small" :type="row.status === '启用' ? 'success' : 'info'">{{ row.status }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="sortNo" label="排序" width="70" />
          <el-table-column v-if="canManage" label="操作" width="150" fixed="right">
            <template #default="{ row }">
              <el-button link @click="openServiceDialog(row)">编辑</el-button>
              <el-button link type="danger" @click="removeService(row)">删除</el-button>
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

    <div class="page-card node-card">
      <div class="section-head">
        <div>
          <div class="section-title">采集服务节点池</div>
          <div class="section-sub">同构多实例部署下的采集执行服务节点；数据源选择「自动（节点池）」时按健康状态与权重自动调度，触发失败自动切换下一节点</div>
        </div>
        <div class="section-actions">
          <el-button v-if="canManage" :icon="Refresh" :loading="nodeProbingAll" @click="probeAllNodes">全部探测</el-button>
          <el-button v-if="canManage" type="primary" :icon="Plus" @click="openNodeDialog()">新增节点</el-button>
        </div>
      </div>
      <SdStateView
        :loading="nodeLoading"
        :error="!!nodeError"
        :error-text="nodeError"
        :empty="!nodeLoading && !nodes.length"
        empty-text="暂无采集服务节点，点击「新增节点」添加采集执行服务地址"
        @retry="loadNodes"
      >
        <el-table :data="nodes" stripe row-key="nodeId">
          <el-table-column label="节点名称" min-width="160">
            <template #default="{ row }">
              <div class="cell-main">{{ row.nodeName }}</div>
              <div class="cell-sub mono">{{ row.nodeId }}</div>
            </template>
          </el-table-column>
          <el-table-column label="节点地址" min-width="230" show-overflow-tooltip>
            <template #default="{ row }"><span class="mono">{{ row.baseUrl }}</span></template>
          </el-table-column>
          <el-table-column label="健康状态" width="130">
            <template #default="{ row }">
              <el-tag size="small" :type="nodeHealthTag(row)">{{ nodeHealthLabel(row) }}</el-tag>
              <span v-if="row.lastLatencyMs != null" class="muted ml4">{{ row.lastLatencyMs }}ms</span>
            </template>
          </el-table-column>
          <el-table-column label="最近探测" width="170">
            <template #default="{ row }">{{ row.lastProbeTime ? formatTime(row.lastProbeTime) : '-' }}</template>
          </el-table-column>
          <el-table-column label="最近错误" min-width="180" show-overflow-tooltip>
            <template #default="{ row }"><span class="muted">{{ row.lastError || '-' }}</span></template>
          </el-table-column>
          <el-table-column label="权重" width="80">
            <template #default="{ row }">{{ row.weight ?? 100 }}</template>
          </el-table-column>
          <el-table-column label="状态" width="80">
            <template #default="{ row }">
              <el-tag size="small" :type="row.status === '启用' ? 'success' : 'info'">{{ row.status }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="sortNo" label="排序" width="70" />
          <el-table-column v-if="canManage" label="操作" width="190" fixed="right">
            <template #default="{ row }">
              <el-button link :loading="nodeProbingId === row.nodeId" @click="probeNode(row)">探测</el-button>
              <el-button link @click="openNodeDialog(row)">编辑</el-button>
              <el-button link type="danger" @click="removeNode(row)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </SdStateView>
    </div>

    <!-- 采集服务节点编辑 -->
    <el-dialog v-model="nodeDialog.visible" :title="nodeDialog.editing ? '编辑采集服务节点' : '新增采集服务节点'" width="560px" destroy-on-close>
      <el-form label-width="90px">
        <el-form-item label="节点名称" required>
          <el-input v-model="nodeForm.nodeName" placeholder="例如：采集实例-01" />
        </el-form-item>
        <el-form-item label="节点地址" required>
          <el-input v-model="nodeForm.baseUrl" class="mono" placeholder="例如：http://10.0.0.1:5600" />
          <div class="muted tip">填写采集执行服务实例的访问地址（含协议与端口），同一节点池内各实例需为同构部署、功能一致。</div>
        </el-form-item>
        <el-form-item label="调度权重">
          <el-input-number v-model="nodeForm.weight" :min="1" :max="10000" controls-position="right" style="width: 140px" />
          <span class="muted ml12">数值越大被选中的概率越高</span>
        </el-form-item>
        <el-form-item label="状态">
          <el-radio-group v-model="nodeForm.status">
            <el-radio-button value="启用">启用</el-radio-button>
            <el-radio-button value="停用">停用</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="nodeForm.sortNo" :min="0" :max="9999" controls-position="right" style="width: 140px" />
        </el-form-item>
        <el-form-item label="说明">
          <el-input v-model="nodeForm.remark" type="textarea" :rows="2" placeholder="节点说明（可选）" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="nodeDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="nodeSaving" @click="saveNode">保存</el-button>
      </template>
    </el-dialog>

    <!-- 数据服务编辑 -->
    <el-dialog v-model="serviceDialog.visible" :title="serviceDialog.editing ? '编辑数据服务' : '新增数据服务'" width="560px" destroy-on-close>
      <el-form label-width="90px">
        <el-form-item label="服务编码" required>
          <el-input v-model="serviceForm.serviceCode" class="mono" placeholder="例如：feigua" />
        </el-form-item>
        <el-form-item label="服务名称" required>
          <el-input v-model="serviceForm.serviceName" placeholder="例如：飞瓜智投" />
        </el-form-item>
        <el-form-item label="说明">
          <el-input v-model="serviceForm.description" type="textarea" :rows="2" placeholder="服务用途说明" />
        </el-form-item>
        <el-form-item label="状态">
          <el-radio-group v-model="serviceForm.status">
            <el-radio-button value="启用">启用</el-radio-button>
            <el-radio-button value="停用">停用</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="serviceForm.sortNo" :min="0" :max="9999" controls-position="right" style="width: 140px" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="serviceDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveService">保存</el-button>
      </template>
    </el-dialog>

    <!-- 服务功能编辑 -->
    <el-dialog v-model="actionDialog.visible" :title="actionDialog.editing ? '编辑功能接口' : '新增功能接口'" width="860px" top="5vh" destroy-on-close>
      <div class="dialog-sub">所属服务：{{ actionDialog.serviceName }}</div>
      <el-form label-width="110px">
        <el-form-item label="功能编码" required>
          <el-input v-model="actionForm.actionCode" class="mono" placeholder="例如：room/data" />
        </el-form-item>
        <el-form-item label="功能名称" required>
          <el-input v-model="actionForm.actionName" placeholder="例如：直播间数据采集" />
        </el-form-item>
        <el-form-item label="说明">
          <el-input v-model="actionForm.description" placeholder="功能用途说明" />
        </el-form-item>
        <el-form-item label="触发接口路径" required>
          <el-input v-model="actionForm.endpoint" class="mono" placeholder="例如：/collection/fg/room/data" />
        </el-form-item>
        <el-form-item label="状态接口路径">
          <el-input v-model="actionForm.statusPath" class="mono" placeholder="例如：/collection/fg/room/data/status（留空则按接口推导）" />
        </el-form-item>
        <el-form-item label="请求方式" required>
          <el-select v-model="actionForm.httpMethod" style="width: 180px" @change="onActionMethodChange">
            <el-option v-for="m in HTTP_METHODS" :key="m" :label="m" :value="m" />
          </el-select>
          <span class="ml12">参数位置</span>
          <el-select v-model="actionForm.paramLocation" :disabled="actionForm.httpMethod === 'GET'" style="width: 150px; margin-left: 8px">
            <el-option label="QUERY（查询参数）" value="QUERY" />
            <el-option label="BODY（JSON 请求体）" value="BODY" />
          </el-select>
          <div class="muted tip">GET 请求参数固定拼接到查询串；POST/PUT/PATCH/DELETE 可选择 QUERY 或 BODY（JSON 请求体）。</div>
        </el-form-item>
        <el-form-item label="状态类接口">
          <el-switch v-model="actionForm.statusOnly" active-text="不产出结果表" inactive-text="产出结果表" />
          <div class="muted tip">仅查询服务状态/存活的接口不产出业务数据，开启后无需配置结果表。</div>
        </el-form-item>
        <el-form-item label="等待/轮询">
          <span class="muted">超时</span>
          <el-input-number v-model="actionForm.waitTimeoutSeconds" :min="1" :max="86400" controls-position="right" placeholder="默认1800" style="width: 130px; margin: 0 8px" />
          <span class="muted">秒 · 间隔</span>
          <el-input-number v-model="actionForm.pollIntervalSeconds" :min="1" :max="3600" controls-position="right" placeholder="默认3" style="width: 120px; margin: 0 8px" />
          <span class="muted">秒（留空用全局默认）</span>
        </el-form-item>
        <el-form-item label="状态/排序">
          <el-radio-group v-model="actionForm.status">
            <el-radio-button value="启用">启用</el-radio-button>
            <el-radio-button value="停用">停用</el-radio-button>
          </el-radio-group>
          <el-input-number v-model="actionForm.sortNo" :min="0" :max="9999" controls-position="right" style="width: 130px; margin-left: 12px" />
        </el-form-item>

        <el-form-item label="参数定义">
          <div class="editor-box">
            <el-table :data="actionForm.params" size="small" empty-text="暂无参数">
              <el-table-column label="参数名" min-width="120">
                <template #default="{ row }"><el-input v-model="row.name" size="small" class="mono" placeholder="如 shops" /></template>
              </el-table-column>
              <el-table-column label="显示名称" min-width="120">
                <template #default="{ row }"><el-input v-model="row.label" size="small" placeholder="如 店铺白名单" /></template>
              </el-table-column>
              <el-table-column label="类型" width="110">
                <template #default="{ row }">
                  <el-select v-model="row.type" size="small">
                    <el-option v-for="t in PARAM_TYPES" :key="t" :label="t" :value="t" />
                  </el-select>
                </template>
              </el-table-column>
              <el-table-column label="默认值" min-width="110">
                <template #default="{ row }"><el-input v-model="row.defaultValue" size="small" placeholder="可留空" /></template>
              </el-table-column>
              <el-table-column label="占位提示" min-width="150">
                <template #default="{ row }"><el-input v-model="row.placeholder" size="small" placeholder="输入提示" /></template>
              </el-table-column>
              <el-table-column v-if="hasSelectParam" label="可选项（逗号分隔）" min-width="150">
                <template #default="{ row }">
                  <el-input v-model="row.optionsText" size="small" :disabled="row.type !== 'select'" placeholder="a,b,c" />
                </template>
              </el-table-column>
              <el-table-column label="必填" width="60" align="center">
                <template #default="{ row }"><el-checkbox v-model="row.required" /></template>
              </el-table-column>
              <el-table-column label="操作" width="60" align="center">
                <template #default="{ $index }">
                  <el-button link type="danger" @click="actionForm.params.splice($index, 1)">删除</el-button>
                </template>
              </el-table-column>
            </el-table>
            <el-button size="small" plain :icon="Plus" style="margin-top: 8px" @click="addParam">添加参数</el-button>
          </div>
        </el-form-item>

        <el-form-item v-if="!actionForm.statusOnly" label="结果表定义">
          <div class="editor-box">
            <el-table :data="actionForm.resultTables" size="small" empty-text="暂无结果表">
              <el-table-column label="结果表名" min-width="190">
                <template #default="{ row }"><el-input v-model="row.table" size="small" class="mono" placeholder="如 fg_live_room_analyze_room" /></template>
              </el-table-column>
              <el-table-column label="显示名称" min-width="160">
                <template #default="{ row }"><el-input v-model="row.name" size="small" placeholder="如 直播间分析-直播间" /></template>
              </el-table-column>
              <el-table-column label="增量字段" min-width="130">
                <template #default="{ row }"><el-input v-model="row.incrementalColumn" size="small" class="mono" placeholder="默认 id" /></template>
              </el-table-column>
              <el-table-column label="操作" width="60" align="center">
                <template #default="{ $index }">
                  <el-button link type="danger" @click="actionForm.resultTables.splice($index, 1)">删除</el-button>
                </template>
              </el-table-column>
            </el-table>
            <el-button size="small" plain :icon="Plus" style="margin-top: 8px" @click="addResultTable">添加结果表</el-button>
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="actionDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveAction">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Refresh, RefreshLeft, Search } from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import SdStateView from '@/components/SdStateView.vue'
import {
  collectionServiceApi,
  type CollectionServiceAction,
  type CollectionServiceActionPayload,
  type CollectionServiceNodePayload,
  type CollectionServiceNodeView,
  type CollectionServiceView
} from '@/api/collectionService'
import { useUserStore } from '@/stores/user'

interface ParamRow {
  name: string
  label: string
  type: string
  placeholder: string
  defaultValue: string
  required: boolean
  optionsText: string
}

interface TableRow {
  table: string
  name: string
  incrementalColumn: string
}

const HTTP_METHODS = ['GET', 'POST', 'PUT', 'PATCH', 'DELETE']
const PARAM_TYPES = ['text', 'number', 'date', 'select', 'textarea']

const user = useUserStore()
const canManage = computed(() => user.hasPerm('collection-service:manage'))

const loading = ref(false)
const saving = ref(false)
const error = ref('')
const list = ref<CollectionServiceView[]>([])
const total = ref(0)
const query = reactive({ page: 1, pageSize: 10, keyword: '', status: '' })

const actionsMap = reactive<Record<string, CollectionServiceAction[]>>({})
const actionLoading = reactive<Record<string, boolean>>({})

const serviceDialog = reactive({ visible: false, editing: false, serviceId: '' })
const serviceForm = reactive({
  serviceCode: '',
  serviceName: '',
  description: '',
  status: '启用',
  sortNo: 0
})

const actionDialog = reactive({ visible: false, editing: false, serviceId: '', actionId: '', serviceName: '' })
const actionForm = reactive({
  actionCode: '',
  actionName: '',
  description: '',
  endpoint: '',
  statusPath: '',
  httpMethod: 'GET',
  paramLocation: 'QUERY',
  statusOnly: false,
  waitTimeoutSeconds: undefined as number | undefined,
  pollIntervalSeconds: undefined as number | undefined,
  status: '启用',
  sortNo: 0,
  params: [] as ParamRow[],
  resultTables: [] as TableRow[]
})

const hasSelectParam = computed(() => actionForm.params.some((p) => p.type === 'select'))

const nodeLoading = ref(false)
const nodeError = ref('')
const nodeSaving = ref(false)
const nodeProbingId = ref('')
const nodeProbingAll = ref(false)
const nodes = ref<CollectionServiceNodeView[]>([])
const nodeDialog = reactive({ visible: false, editing: false, nodeId: '' })
const nodeForm = reactive({
  nodeName: '',
  baseUrl: '',
  weight: 100,
  status: '启用',
  sortNo: 0,
  remark: ''
})

function actionsOf(row: CollectionServiceView): CollectionServiceAction[] {
  return actionsMap[row.serviceId] || []
}

function methodTag(method: string) {
  if (method === 'GET') return 'success'
  if (method === 'POST') return 'primary'
  if (method === 'DELETE') return 'danger'
  return 'warning'
}

function paramLocationLabel(location: string) {
  return location === 'BODY' ? 'JSON 请求体' : '查询参数'
}

function paramSummary(action: CollectionServiceAction) {
  const names = (action.params || []).map((p) => p.name).filter(Boolean)
  return names.length ? names.join('、') : '-'
}

function resultSummary(action: CollectionServiceAction) {
  if (action.statusOnly) return '状态类接口（无结果表）'
  const tables = (action.resultTables || []).map((t) => t.table).filter(Boolean)
  return tables.length ? tables.join('、') : '-'
}

async function loadActions(serviceId: string) {
  actionLoading[serviceId] = true
  try {
    const detail = await collectionServiceApi.detail(serviceId)
    actionsMap[serviceId] = detail.actions || []
  } catch {
    actionsMap[serviceId] = []
  } finally {
    actionLoading[serviceId] = false
  }
}

function onExpandChange(row: CollectionServiceView, expanded: any) {
  const isExpanded = Array.isArray(expanded) ? expanded.includes(row) : !!expanded
  if (isExpanded) loadActions(row.serviceId)
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const data = await collectionServiceApi.page({
      page: query.page,
      pageSize: query.pageSize,
      keyword: query.keyword || undefined,
      status: query.status || undefined
    })
    list.value = data.list || []
    total.value = data.total || 0
    // 已展开过的服务同步刷新功能列表
    for (const row of list.value) {
      if (actionsMap[row.serviceId]) loadActions(row.serviceId)
    }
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
  query.status = ''
  search()
}

function openServiceDialog(row?: CollectionServiceView) {
  if (row) {
    serviceDialog.editing = true
    serviceDialog.serviceId = row.serviceId
    Object.assign(serviceForm, {
      serviceCode: row.serviceCode,
      serviceName: row.serviceName,
      description: row.description || '',
      status: row.status || '启用',
      sortNo: row.sortNo ?? 0
    })
  } else {
    serviceDialog.editing = false
    serviceDialog.serviceId = ''
    Object.assign(serviceForm, { serviceCode: '', serviceName: '', description: '', status: '启用', sortNo: 0 })
  }
  serviceDialog.visible = true
}

async function saveService() {
  const code = serviceForm.serviceCode.trim()
  const name = serviceForm.serviceName.trim()
  if (!code) return ElMessage.error('请输入服务编码')
  if (!name) return ElMessage.error('请输入服务名称')
  saving.value = true
  try {
    const payload = {
      serviceCode: code,
      serviceName: name,
      description: serviceForm.description.trim() || undefined,
      status: serviceForm.status,
      sortNo: serviceForm.sortNo ?? 0
    }
    if (serviceDialog.editing) {
      await collectionServiceApi.update(serviceDialog.serviceId, payload)
      ElMessage.success('已保存')
    } else {
      await collectionServiceApi.create(payload)
      ElMessage.success('数据服务已创建')
    }
    serviceDialog.visible = false
    load()
  } finally {
    saving.value = false
  }
}

async function removeService(row: CollectionServiceView) {
  await ElMessageBox.confirm(
    `确认删除数据服务「${row.serviceName}」？将同时删除其下所有功能接口，已引用该服务的数据源需先调整。`,
    '删除确认',
    { type: 'warning' }
  )
  await collectionServiceApi.remove(row.serviceId)
  ElMessage.success('已删除')
  delete actionsMap[row.serviceId]
  load()
}

function onActionMethodChange(method: string) {
  if (method === 'GET') actionForm.paramLocation = 'QUERY'
}

function addParam() {
  actionForm.params.push({ name: '', label: '', type: 'text', placeholder: '', defaultValue: '', required: false, optionsText: '' })
}

function addResultTable() {
  actionForm.resultTables.push({ table: '', name: '', incrementalColumn: '' })
}

function openActionDialog(service: CollectionServiceView, action?: CollectionServiceAction) {
  actionDialog.serviceId = service.serviceId
  actionDialog.serviceName = service.serviceName
  if (action) {
    actionDialog.editing = true
    actionDialog.actionId = action.actionId
    Object.assign(actionForm, {
      actionCode: action.actionCode,
      actionName: action.actionName,
      description: action.description || '',
      endpoint: action.endpoint,
      statusPath: action.statusPath || '',
      httpMethod: action.httpMethod || 'GET',
      paramLocation: action.paramLocation || 'QUERY',
      statusOnly: !!action.statusOnly,
      waitTimeoutSeconds: action.waitTimeoutSeconds ?? undefined,
      pollIntervalSeconds: action.pollIntervalSeconds ?? undefined,
      status: action.status || '启用',
      sortNo: action.sortNo ?? 0,
      params: (action.params || []).map((p) => ({
        name: p.name || '',
        label: p.label || '',
        type: p.type || 'text',
        placeholder: p.placeholder || '',
        defaultValue: p.defaultValue || '',
        required: !!p.required,
        optionsText: (p.options || []).join(',')
      })),
      resultTables: (action.resultTables || []).map((t) => ({
        table: t.table || '',
        name: t.name || '',
        incrementalColumn: t.incrementalColumn || ''
      }))
    })
  } else {
    actionDialog.editing = false
    actionDialog.actionId = ''
    Object.assign(actionForm, {
      actionCode: '',
      actionName: '',
      description: '',
      endpoint: '',
      statusPath: '',
      httpMethod: 'GET',
      paramLocation: 'QUERY',
      statusOnly: false,
      waitTimeoutSeconds: undefined,
      pollIntervalSeconds: undefined,
      status: '启用',
      sortNo: 0,
      params: [],
      resultTables: []
    })
  }
  actionDialog.visible = true
}

function buildActionPayload(): CollectionServiceActionPayload | null {
  const actionCode = actionForm.actionCode.trim()
  const actionName = actionForm.actionName.trim()
  const endpoint = actionForm.endpoint.trim()
  if (!actionCode) {
    ElMessage.error('请输入功能编码')
    return null
  }
  if (!actionName) {
    ElMessage.error('请输入功能名称')
    return null
  }
  if (!endpoint) {
    ElMessage.error('请输入触发接口路径')
    return null
  }
  if (!endpoint.startsWith('/') && !/^https?:\/\//i.test(endpoint)) {
    ElMessage.error('触发接口路径需以 / 开头或为完整 http(s) 地址')
    return null
  }
  const params: any[] = []
  const paramNames = new Set<string>()
  for (const p of actionForm.params) {
    const name = p.name.trim()
    if (!name && !p.label.trim()) continue
    if (!/^[A-Za-z_][A-Za-z0-9_]*$/.test(name)) {
      ElMessage.error(`参数名不合法（仅允许字母、数字、下划线且不以数字开头）：${name || '（空）'}`)
      return null
    }
    if (paramNames.has(name)) {
      ElMessage.error(`参数名重复：${name}`)
      return null
    }
    paramNames.add(name)
    const item: any = {
      name,
      label: p.label.trim() || name,
      type: p.type || 'text',
      placeholder: p.placeholder.trim() || undefined,
      defaultValue: p.defaultValue.trim() || undefined,
      required: !!p.required
    }
    if (p.type === 'select') {
      item.options = p.optionsText.split(/[,，]/).map((s) => s.trim()).filter(Boolean)
    }
    params.push(item)
  }
  const resultTables: any[] = []
  if (!actionForm.statusOnly) {
    const seen = new Set<string>()
    for (const t of actionForm.resultTables) {
      const table = t.table.trim()
      if (!table && !t.name.trim()) continue
      if (!/^[A-Za-z0-9_]+$/.test(table)) {
        ElMessage.error(`结果表名不合法（仅允许字母、数字、下划线）：${table || '（空）'}`)
        return null
      }
      if (seen.has(table)) {
        ElMessage.error(`结果表重复：${table}`)
        return null
      }
      seen.add(table)
      const column = t.incrementalColumn.trim()
      if (column && !/^[A-Za-z0-9_]+$/.test(column)) {
        ElMessage.error(`增量字段名不合法：${column}`)
        return null
      }
      resultTables.push({ table, name: t.name.trim() || table, incrementalColumn: column || 'id' })
    }
  }
  const httpMethod = actionForm.httpMethod || 'GET'
  return {
    actionCode,
    actionName,
    description: actionForm.description.trim() || undefined,
    endpoint,
    statusPath: actionForm.statusPath.trim() || undefined,
    httpMethod,
    paramLocation: httpMethod === 'GET' ? 'QUERY' : actionForm.paramLocation || 'QUERY',
    statusOnly: actionForm.statusOnly,
    waitTimeoutSeconds: actionForm.waitTimeoutSeconds || null,
    pollIntervalSeconds: actionForm.pollIntervalSeconds || null,
    params,
    resultTables,
    status: actionForm.status || '启用',
    sortNo: actionForm.sortNo ?? 0
  }
}

async function saveAction() {
  const payload = buildActionPayload()
  if (!payload) return
  saving.value = true
  try {
    if (actionDialog.editing) {
      await collectionServiceApi.updateAction(actionDialog.serviceId, actionDialog.actionId, payload)
      ElMessage.success('已保存')
    } else {
      await collectionServiceApi.createAction(actionDialog.serviceId, payload)
      ElMessage.success('功能接口已创建')
    }
    actionDialog.visible = false
    await loadActions(actionDialog.serviceId)
    load()
  } finally {
    saving.value = false
  }
}

async function removeAction(service: CollectionServiceView, action: CollectionServiceAction) {
  await ElMessageBox.confirm(
    `确认删除功能接口「${action.actionName}」？已引用该功能的数据源需先调整。`,
    '删除确认',
    { type: 'warning' }
  )
  await collectionServiceApi.removeAction(service.serviceId, action.actionId)
  ElMessage.success('已删除')
  await loadActions(service.serviceId)
  load()
}

function nodeHealthLabel(row: CollectionServiceNodeView) {
  if (row.lastProbeOk === true) return '正常'
  if (row.lastProbeOk === false) return '异常'
  return '未探测'
}

function nodeHealthTag(row: CollectionServiceNodeView) {
  if (row.lastProbeOk === true) return 'success'
  if (row.lastProbeOk === false) return 'danger'
  return 'info'
}

function formatTime(value?: string | null) {
  if (!value) return '-'
  return String(value).replace('T', ' ').slice(0, 19)
}

async function loadNodes() {
  nodeLoading.value = true
  nodeError.value = ''
  try {
    nodes.value = (await collectionServiceApi.listNodes()) || []
  } catch (e: any) {
    nodeError.value = e?.message || '加载节点失败'
  } finally {
    nodeLoading.value = false
  }
}

function openNodeDialog(row?: CollectionServiceNodeView) {
  if (row) {
    nodeDialog.editing = true
    nodeDialog.nodeId = row.nodeId
    Object.assign(nodeForm, {
      nodeName: row.nodeName,
      baseUrl: row.baseUrl,
      weight: row.weight ?? 100,
      status: row.status || '启用',
      sortNo: row.sortNo ?? 0,
      remark: row.remark || ''
    })
  } else {
    nodeDialog.editing = false
    nodeDialog.nodeId = ''
    Object.assign(nodeForm, { nodeName: '', baseUrl: '', weight: 100, status: '启用', sortNo: 0, remark: '' })
  }
  nodeDialog.visible = true
}

async function saveNode() {
  const nodeName = nodeForm.nodeName.trim()
  const baseUrl = nodeForm.baseUrl.trim().replace(/\/+$/, '')
  if (!nodeName) return ElMessage.error('请输入节点名称')
  if (!baseUrl) return ElMessage.error('请输入节点地址')
  if (!/^https?:\/\/[^\s/]+/i.test(baseUrl)) return ElMessage.error('节点地址需以 http:// 或 https:// 开头')
  nodeSaving.value = true
  try {
    const payload: CollectionServiceNodePayload = {
      nodeName,
      baseUrl,
      weight: nodeForm.weight ?? 100,
      status: nodeForm.status || '启用',
      sortNo: nodeForm.sortNo ?? 0,
      remark: nodeForm.remark.trim() || undefined
    }
    if (nodeDialog.editing) {
      await collectionServiceApi.updateNode(nodeDialog.nodeId, payload)
      ElMessage.success('节点已保存')
    } else {
      await collectionServiceApi.createNode(payload)
      ElMessage.success('节点已创建')
    }
    nodeDialog.visible = false
    loadNodes()
  } finally {
    nodeSaving.value = false
  }
}

async function removeNode(row: CollectionServiceNodeView) {
  await ElMessageBox.confirm(`确认删除采集服务节点「${row.nodeName}」？`, '删除确认', { type: 'warning' })
  await collectionServiceApi.removeNode(row.nodeId)
  ElMessage.success('已删除')
  loadNodes()
}

async function probeNode(row: CollectionServiceNodeView) {
  nodeProbingId.value = row.nodeId
  try {
    const res = await collectionServiceApi.probeNode(row.nodeId)
    if (res?.lastProbeOk) ElMessage.success(`节点正常（${res.lastLatencyMs ?? '-'}ms）`)
    else ElMessage.error(`节点异常：${res?.lastError || '探测失败'}`)
    loadNodes()
  } finally {
    nodeProbingId.value = ''
  }
}

async function probeAllNodes() {
  nodeProbingAll.value = true
  try {
    const result = await collectionServiceApi.probeAllNodes()
    const okCount = (result || []).filter((n) => n.lastProbeOk === true).length
    ElMessage.success(`探测完成：正常 ${okCount} / 共 ${(result || []).length} 个节点`)
    loadNodes()
  } finally {
    nodeProbingAll.value = false
  }
}

onMounted(() => {
  load()
  loadNodes()
})
</script>

<style scoped>
.toolbar-tip {
  margin-left: auto;
}
.ml4 {
  margin-left: 4px;
}
.ml12 {
  margin-left: 12px;
}
.expand-panel {
  padding: 10px 16px 14px 46px;
  background: #fafcff;
}
.expand-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}
.expand-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--el-text-color-primary);
}
.cell-main {
  font-size: 13px;
  line-height: 1.4;
}
.cell-sub {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  line-height: 1.4;
}
.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 12px;
}
.tip {
  font-size: 12px;
  line-height: 1.6;
}
.dialog-sub {
  margin: 0 0 12px 110px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.editor-box {
  width: 100%;
}
.node-card {
  margin-top: 16px;
}
.section-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 12px;
}
.section-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--el-text-color-primary);
}
.section-sub {
  margin-top: 4px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--el-text-color-secondary);
}
.section-actions {
  display: flex;
  gap: 8px;
  flex-shrink: 0;
}
</style>
