<template>
  <div class="page">
    <SdPageHeader title="Webhook 推送" subtitle="结果事件订阅 · HMAC 签名投递 · 指数退避重试与人工补偿">
      <template #actions>
        <el-button :icon="Refresh" :loading="loading" @click="reloadAll">刷新</el-button>
      </template>
    </SdPageHeader>

    <el-tabs v-model="tab" class="wh-tabs">
      <el-tab-pane label="订阅管理" name="subs">
        <div class="page-card">
          <div class="toolbar">
            <span class="muted">采集成功落库后推送 result.ready 事件，请求头 X-SDP-Signature = hex(HMAC_SHA256(secret, timestamp + "." + payload))</span>
            <div class="spacer" />
            <el-button type="primary" :icon="Plus" @click="openSubDialog()">新建订阅</el-button>
          </div>
          <el-table :data="subscriptions" stripe size="small" empty-text="暂无 Webhook 订阅">
            <el-table-column prop="subId" label="sub_id" width="180">
              <template #default="{ row }"><span class="mono">{{ row.subId }}</span></template>
            </el-table-column>
            <el-table-column prop="name" label="订阅名称" min-width="140" show-overflow-tooltip />
            <el-table-column prop="url" label="回调地址" min-width="230" show-overflow-tooltip>
              <template #default="{ row }"><span class="mono">{{ row.url }}</span></template>
            </el-table-column>
            <el-table-column label="订阅事件" width="150">
              <template #default="{ row }">
                <el-tag v-for="e in parseEvents(row.events)" :key="e" size="small" type="info" class="ev-tag">{{ e }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="80">
              <template #default="{ row }">
                <el-tag size="small" :type="row.status === '启用' ? 'success' : 'info'">{{ row.status }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="归属人" width="110" show-overflow-tooltip>
              <template #default="{ row }">{{ row.ownerName || row.ownerId || '-' }}</template>
            </el-table-column>
            <el-table-column prop="lastSuccessTime" label="最近成功投递" width="165" />
            <el-table-column prop="createTime" label="创建时间" width="165" />
            <el-table-column label="操作" width="300" fixed="right">
              <template #default="{ row }">
                <template v-if="canOperate(row)">
                  <el-button link type="primary" :loading="testing === row.subId" @click="testSub(row)">测试</el-button>
                  <el-button link type="primary" @click="openSubDialog(row)">编辑</el-button>
                  <el-button link type="primary" @click="resetSecret(row)">重置密钥</el-button>
                  <el-button link :type="row.status === '启用' ? 'warning' : 'success'" @click="toggleSub(row)">
                    {{ row.status === '启用' ? '停用' : '启用' }}
                  </el-button>
                  <el-button link type="danger" @click="removeSub(row)">删除</el-button>
                </template>
                <span v-else class="muted">仅本人/管理员可维护</span>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </el-tab-pane>

      <el-tab-pane label="投递记录" name="deliveries">
        <div class="page-card">
          <div class="toolbar">
            <el-select v-model="deliveryQuery.subId" placeholder="全部订阅" clearable filterable style="width: 190px" @change="searchDeliveries">
              <el-option v-for="s in subscriptions" :key="s.subId" :label="s.name" :value="s.subId" />
            </el-select>
            <el-select v-model="deliveryQuery.eventType" placeholder="全部事件" clearable style="width: 150px" @change="searchDeliveries">
              <el-option label="result.ready" value="result.ready" />
              <el-option label="webhook.test" value="webhook.test" />
            </el-select>
            <el-select v-model="deliveryQuery.status" placeholder="全部状态" clearable style="width: 130px" @change="searchDeliveries">
              <el-option v-for="s in DELIVERY_STATUSES" :key="s" :label="s" :value="s" />
            </el-select>
            <el-button type="primary" :icon="Search" @click="searchDeliveries">查询</el-button>
            <div class="spacer" />
            <span class="muted">共 {{ deliveryTotal }} 条投递记录</span>
          </div>
          <el-table :data="deliveries" stripe size="small" empty-text="暂无投递记录">
            <el-table-column type="expand">
              <template #default="{ row }">
                <div class="expand-box">
                  <div class="expand-line">
                    <span class="muted">投递 ID：</span><span class="mono">{{ row.deliveryId }}</span>
                    <span class="muted" style="margin-left: 16px">下次重试：</span>{{ row.nextRetryTime || '-' }}
                    <span class="muted" style="margin-left: 16px">成功时间：</span>{{ row.deliveredTime || '-' }}
                  </div>
                  <div v-if="row.lastError" class="expand-line">
                    <span class="muted">错误信息：</span><span class="err-text">{{ row.lastError }}</span>
                  </div>
                  <div class="code-label">Payload</div>
                  <pre class="json">{{ pretty(row.payload) }}</pre>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="投递 ID" width="190">
              <template #default="{ row }"><span class="mono">{{ row.deliveryId }}</span></template>
            </el-table-column>
            <el-table-column label="订阅" min-width="150" show-overflow-tooltip>
              <template #default="{ row }">{{ row.subscriptionName || row.subId }}</template>
            </el-table-column>
            <el-table-column label="事件" width="130">
              <template #default="{ row }"><el-tag size="small" type="info">{{ row.eventType }}</el-tag></template>
            </el-table-column>
            <el-table-column label="状态" width="105">
              <template #default="{ row }">
                <el-tag size="small" :type="deliveryTag(row.status)">{{ row.status }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="尝试次数" width="85">
              <template #default="{ row }">{{ row.attemptCount ?? 0 }} / {{ row.maxAttempts ?? 5 }}</template>
            </el-table-column>
            <el-table-column prop="responseCode" label="响应码" width="75" />
            <el-table-column prop="lastError" label="最近错误" min-width="160" show-overflow-tooltip />
            <el-table-column prop="nextRetryTime" label="下次重试" width="160" />
            <el-table-column prop="createTime" label="创建时间" width="160" />
            <el-table-column label="操作" width="85" fixed="right">
              <template #default="{ row }">
                <el-button
                  v-if="row.status !== '成功'"
                  link
                  type="primary"
                  :loading="retrying === row.deliveryId"
                  @click="retryDelivery(row)"
                >
                  重试
                </el-button>
                <span v-else class="muted">已送达</span>
              </template>
            </el-table-column>
          </el-table>
          <div class="pager">
            <el-pagination
              v-model:current-page="deliveryQuery.page"
              v-model:page-size="deliveryQuery.pageSize"
              :total="deliveryTotal"
              layout="total, prev, pager, next"
              @change="loadDeliveries"
            />
          </div>
        </div>
      </el-tab-pane>
    </el-tabs>

    <el-dialog v-model="subDialog" :title="subForm.subId ? '编辑订阅' : '新建订阅'" width="580px">
      <el-form :model="subForm" label-width="90px">
        <el-form-item label="订阅名称" required>
          <el-input v-model="subForm.name" maxlength="100" placeholder="如：数据中台结果同步" />
        </el-form-item>
        <el-form-item label="回调地址" required>
          <el-input v-model="subForm.url" placeholder="https://example.com/webhook/sdp" class="mono" />
        </el-form-item>
        <el-form-item label="订阅事件">
          <el-select v-model="subForm.events" multiple style="width: 100%">
            <el-option label="result.ready（采集成功落库）" value="result.ready" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="!subForm.subId" label="自定义密钥">
          <el-input v-model="subForm.secretPlain" placeholder="可选；留空自动生成" class="mono" />
        </el-form-item>
        <el-form-item label="状态">
          <el-radio-group v-model="subForm.status">
            <el-radio value="启用">启用</el-radio>
            <el-radio value="停用">停用</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="subDialog = false">取消</el-button>
        <el-button type="primary" :loading="savingSub" @click="saveSub">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="secretDialog" title="Webhook 签名密钥（仅展示一次）" width="580px">
      <el-alert
        type="warning"
        :closable="false"
        show-icon
        title="请立即复制并配置到接收端，用于校验 X-SDP-Signature"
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
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Refresh, Search } from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import { http, type PageResult } from '@/utils/request'
import { useUserStore } from '@/stores/user'

const DELIVERY_STATUSES = ['待投递', '成功', '失败', '待人工处理']

const user = useUserStore()
const tab = ref('subs')
const loading = ref(false)
const subscriptions = ref<any[]>([])
const deliveries = ref<any[]>([])
const deliveryTotal = ref(0)
const deliveryQuery = reactive({ page: 1, pageSize: 10, subId: '', eventType: '', status: '' })
const testing = ref('')
const retrying = ref('')

const subDialog = ref(false)
const savingSub = ref(false)
const subForm = reactive({
  subId: '',
  name: '',
  url: '',
  events: ['result.ready'] as string[],
  secretPlain: '',
  status: '启用'
})

const secretDialog = ref(false)
const secretValue = ref('')

function parseEvents(raw?: string): string[] {
  if (!raw) return ['result.ready']
  try {
    const v = JSON.parse(raw)
    if (Array.isArray(v)) return v.map(String)
  } catch {
    // 兼容逗号分隔
  }
  return raw.split(/[,;]/).map((s) => s.trim()).filter(Boolean)
}

function deliveryTag(status: string) {
  if (status === '成功') return 'success'
  if (status === '待人工处理') return 'warning'
  if (status === '失败') return 'danger'
  return 'info'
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

function canOperate(row: any) {
  return user.isAdmin || user.isOwner(row.ownerId)
}

async function loadSubscriptions() {
  try {
    subscriptions.value = await http.get('/webhooks/subscriptions')
  } catch {
    subscriptions.value = []
  }
}

async function loadDeliveries() {
  try {
    const data = await http.get<PageResult<any>>('/webhooks/deliveries', {
      page: deliveryQuery.page,
      pageSize: deliveryQuery.pageSize,
      subId: deliveryQuery.subId || undefined,
      eventType: deliveryQuery.eventType || undefined,
      status: deliveryQuery.status || undefined
    })
    deliveries.value = data.list
    deliveryTotal.value = data.total
  } catch {
    deliveries.value = []
    deliveryTotal.value = 0
  }
}

function searchDeliveries() {
  deliveryQuery.page = 1
  loadDeliveries()
}

function reloadAll() {
  loading.value = true
  Promise.all([loadSubscriptions(), loadDeliveries()]).finally(() => {
    loading.value = false
  })
}

function openSubDialog(row?: any) {
  if (row) {
    subForm.subId = row.subId
    subForm.name = row.name
    subForm.url = row.url
    subForm.events = parseEvents(row.events)
    subForm.secretPlain = ''
    subForm.status = row.status || '启用'
  } else {
    subForm.subId = ''
    subForm.name = ''
    subForm.url = ''
    subForm.events = ['result.ready']
    subForm.secretPlain = ''
    subForm.status = '启用'
  }
  subDialog.value = true
}

async function saveSub() {
  if (!subForm.name.trim()) {
    ElMessage.warning('请输入订阅名称')
    return
  }
  if (!subForm.url.trim()) {
    ElMessage.warning('请输入回调地址')
    return
  }
  const events = JSON.stringify(subForm.events.length ? subForm.events : ['result.ready'])
  savingSub.value = true
  try {
    if (subForm.subId) {
      await http.put(`/webhooks/subscriptions/${subForm.subId}`, {
        name: subForm.name.trim(),
        url: subForm.url.trim(),
        events,
        status: subForm.status
      })
      ElMessage.success('订阅已更新')
      subDialog.value = false
      await loadSubscriptions()
    } else {
      const res = await http.post<any>('/webhooks/subscriptions', {
        name: subForm.name.trim(),
        url: subForm.url.trim(),
        events,
        status: subForm.status,
        secretPlain: subForm.secretPlain.trim() || undefined
      })
      subDialog.value = false
      await loadSubscriptions()
      if (res?.secretPlain) {
        secretValue.value = res.secretPlain
        secretDialog.value = true
      } else {
        ElMessage.success('订阅已创建')
      }
    }
  } finally {
    savingSub.value = false
  }
}

async function testSub(row: any) {
  testing.value = row.subId
  try {
    const res = await http.post<any>(`/webhooks/subscriptions/${row.subId}/test`)
    if (res?.ok) {
      ElMessage.success(`测试投递成功（HTTP ${res.responseCode ?? '-'}）`)
    } else {
      ElMessage.warning(`测试投递未成功：${res?.error || res?.status || '接收端未响应'}`)
    }
    loadDeliveries()
  } finally {
    testing.value = ''
  }
}

async function resetSecret(row: any) {
  await ElMessageBox.confirm(`确认重置订阅「${row.name}」的签名密钥？旧密钥将立即失效。`, '重置密钥', {
    type: 'warning'
  })
  const res = await http.post<any>(`/webhooks/subscriptions/${row.subId}/reset-secret`)
  secretValue.value = res?.secretPlain || ''
  secretDialog.value = true
  loadSubscriptions()
}

async function toggleSub(row: any) {
  const enabled = row.status !== '启用'
  await http.post(`/webhooks/subscriptions/${row.subId}/toggle`, null, { enabled })
  ElMessage.success(enabled ? '订阅已启用' : '订阅已停用')
  loadSubscriptions()
}

async function removeSub(row: any) {
  await ElMessageBox.confirm(`确认删除订阅「${row.name}」及其投递记录？`, '删除确认', { type: 'warning' })
  await http.delete(`/webhooks/subscriptions/${row.subId}`)
  ElMessage.success('订阅已删除')
  loadSubscriptions()
  loadDeliveries()
}

async function retryDelivery(row: any) {
  retrying.value = row.deliveryId
  try {
    await http.post(`/webhooks/deliveries/${row.deliveryId}/retry`)
    ElMessage.success('已触发人工重试')
    loadDeliveries()
    loadSubscriptions()
  } finally {
    retrying.value = ''
  }
}

onMounted(reloadAll)
</script>

<style scoped>
.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 12px;
}
.ev-tag {
  margin: 0 4px 2px 0;
}
.expand-box {
  padding: 4px 8px 8px;
}
.expand-line {
  font-size: 12px;
  margin-bottom: 6px;
}
.err-text {
  color: var(--sdp-danger);
}
.code-label {
  font-size: 12px;
  color: var(--sdp-muted);
  margin: 6px 0 4px;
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
.wh-tabs {
  margin-top: -6px;
}
</style>
