<template>
  <div class="page">
    <SdPageHeader title="监控告警" subtitle="任务失败 / 数据源异常 / 质量不达标 · 认领与关闭留痕 · 多渠道通知、静默窗口与重试">
      <template #actions>
        <el-button :icon="Refresh" :loading="loading" @click="reloadAll">刷新</el-button>
      </template>
    </SdPageHeader>

    <el-tabs v-model="tab" class="alert-tabs">
      <el-tab-pane label="告警记录" name="alerts">
        <div class="page-card">
          <div class="toolbar">
            <el-select v-model="query.status" placeholder="全部处理状态" clearable style="width: 150px" @change="search">
              <el-option label="待处理" value="待处理" />
              <el-option label="处理中" value="处理中" />
              <el-option label="已关闭" value="已关闭" />
            </el-select>
            <el-select v-model="query.level" placeholder="全部级别" clearable style="width: 120px" @change="search">
              <el-option label="P1（严重）" value="P1" />
              <el-option label="P2（警告）" value="P2" />
              <el-option label="P3" value="P3" />
              <el-option label="P4" value="P4" />
            </el-select>
            <el-input v-model="query.jobId" placeholder="job_id" clearable style="width: 180px" @keyup.enter="search" />
            <el-button type="primary" :icon="Search" @click="search">查询</el-button>
          </div>

          <SdStateView
            :loading="loading"
            :error="!!error"
            :error-text="error"
            :empty="!loading && !list.length"
            empty-text="暂无告警，系统运行正常"
            @retry="load"
          >
            <el-table :data="list" stripe size="small">
              <el-table-column prop="recordId" label="record_id" width="120" />
              <el-table-column label="级别" width="80">
                <template #default="{ row }">
                  <el-tag size="small" :type="row.level === 'P1' ? 'danger' : 'warning'">{{ row.level }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="ruleId" label="规则" width="140">
                <template #default="{ row }"><span class="mono">{{ row.ruleId }}</span></template>
              </el-table-column>
              <el-table-column prop="content" label="告警内容" min-width="260" show-overflow-tooltip />
              <el-table-column prop="demandId" label="demand_id" width="165">
                <template #default="{ row }">
                  <el-link v-if="row.demandId" class="mono" @click="$router.push(`/demands/${row.demandId}`)">{{ row.demandId }}</el-link>
                  <span v-else class="muted">-</span>
                </template>
              </el-table-column>
              <el-table-column prop="jobId" label="job_id" width="160">
                <template #default="{ row }">
                  <el-link v-if="row.jobId" class="mono" @click="$router.push(`/jobs/${row.jobId}`)">{{ row.jobId }}</el-link>
                  <span v-else class="muted">-</span>
                </template>
              </el-table-column>
              <el-table-column prop="alertTime" label="告警时间" width="160" />
              <el-table-column label="处理状态" width="95">
                <template #default="{ row }"><SdStatusTag :status="row.handleStatus" type="alert" /></template>
              </el-table-column>
              <el-table-column prop="claimerName" label="认领人" width="120">
                <template #default="{ row }">{{ row.claimerName || row.claimerId || '-' }}</template>
              </el-table-column>
              <el-table-column label="操作" width="130" fixed="right">
                <template #default="{ row }">
                  <template v-if="user.hasPerm('monitor:manage')">
                    <el-button
                      v-if="row.handleStatus === '待处理'"
                      link
                      type="primary"
                      :loading="acting === row.recordId"
                      @click="claim(row)"
                    >
                      认领
                    </el-button>
                    <el-button
                      v-if="row.handleStatus !== '已关闭'"
                      link
                      type="success"
                      :loading="acting === row.recordId"
                      @click="close(row)"
                    >
                      关闭
                    </el-button>
                  </template>
                  <span v-if="row.handleStatus === '已关闭'" class="muted">已闭环</span>
                  <span v-else-if="!user.hasPerm('monitor:manage')" class="muted">-</span>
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
      </el-tab-pane>

      <el-tab-pane label="告警规则" name="rules">
        <div class="page-card">
          <div class="toolbar">
            <span class="muted">规则触发后按配置渠道通知，重复间隔内同规则告警自动收敛</span>
            <div class="spacer" />
            <el-button v-if="user.hasPerm('monitor:manage')" type="primary" :icon="Plus" @click="openRuleDialog()">新增规则</el-button>
          </div>
          <el-table :data="rules" size="small" stripe empty-text="暂无告警规则">
            <el-table-column prop="ruleId" label="rule_id" width="130">
              <template #default="{ row }"><span class="mono">{{ row.ruleId }}</span></template>
            </el-table-column>
            <el-table-column prop="ruleName" label="规则名称" min-width="150" show-overflow-tooltip />
            <el-table-column prop="metric" label="监控指标" width="150">
              <template #default="{ row }"><span class="mono">{{ row.metric }}</span></template>
            </el-table-column>
            <el-table-column label="阈值" min-width="160" show-overflow-tooltip>
              <template #default="{ row }"><span class="mono muted">{{ row.threshold }}</span></template>
            </el-table-column>
            <el-table-column label="级别" width="70">
              <template #default="{ row }">
                <el-tag size="small" :type="row.level === 'P1' ? 'danger' : 'warning'">{{ row.level }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="通知渠道" width="170">
              <template #default="{ row }">
                <el-tag v-for="c in parseChannels(row.notifyChannel)" :key="c" size="small" type="info" class="ch-tag">{{ c }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="repeatInterval" label="收敛(秒)" width="90" />
            <el-table-column label="状态" width="80">
              <template #default="{ row }">
                <el-tag size="small" :type="row.status === '启用' ? 'success' : 'info'">{{ row.status }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="220" fixed="right">
              <template #default="{ row }">
                <template v-if="user.hasPerm('monitor:manage')">
                  <el-button link type="primary" @click="openRuleDialog(row)">编辑</el-button>
                  <el-button link type="primary" :loading="testing === row.ruleId" @click="testRule(row)">测试</el-button>
                  <el-button link :type="row.status === '启用' ? 'warning' : 'success'" @click="toggleRule(row)">
                    {{ row.status === '启用' ? '停用' : '启用' }}
                  </el-button>
                  <el-button link type="danger" @click="removeRule(row)">删除</el-button>
                </template>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </el-tab-pane>

      <el-tab-pane label="静默窗口" name="silences">
        <div class="page-card">
          <div class="toolbar">
            <span class="muted">窗口内命中规则 / 任务 / 级别的告警通知不再外发；告警记录照常落库，窗口结束后不补发，可在通知记录人工补发</span>
            <div class="spacer" />
            <el-button v-if="user.hasPerm('monitor:manage')" type="primary" :icon="Plus" @click="openSilenceDialog()">新增窗口</el-button>
          </div>
          <el-table :data="silences" size="small" stripe empty-text="暂无静默窗口">
            <el-table-column prop="name" label="窗口名称" min-width="150" show-overflow-tooltip />
            <el-table-column label="生效范围" min-width="240">
              <template #default="{ row }">
                <el-tag size="small" type="info" class="ch-tag">规则：{{ row.ruleName || '全部' }}</el-tag>
                <el-tag size="small" type="info" class="ch-tag">任务：{{ row.jobId || '全部' }}</el-tag>
                <el-tag size="small" type="info" class="ch-tag">级别：{{ row.level || '全部' }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="startTime" label="开始时间" width="160" />
            <el-table-column prop="endTime" label="结束时间" width="160" />
            <el-table-column label="状态" width="130">
              <template #default="{ row }">
                <el-tag size="small" :type="row.status === '启用' ? 'success' : 'info'">{{ row.status }}</el-tag>
                <el-tag v-if="row.active" size="small" type="warning" class="ch-tag">生效中</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="reason" label="原因" min-width="150" show-overflow-tooltip />
            <el-table-column label="创建人" width="110" show-overflow-tooltip>
              <template #default="{ row }">{{ row.ownerName || row.ownerId || '-' }}</template>
            </el-table-column>
            <el-table-column label="操作" width="180" fixed="right">
              <template #default="{ row }">
                <template v-if="user.hasPerm('monitor:manage')">
                  <el-button link type="primary" @click="openSilenceDialog(row)">编辑</el-button>
                  <el-button link :type="row.status === '启用' ? 'warning' : 'success'" @click="toggleSilence(row)">
                    {{ row.status === '启用' ? '停用' : '启用' }}
                  </el-button>
                  <el-button link type="danger" @click="removeSilence(row)">删除</el-button>
                </template>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </el-tab-pane>

      <el-tab-pane label="通知渠道" name="channels">
        <div class="page-card">
          <div class="toolbar">
            <span class="muted">渠道端点在服务端配置（sdp.alert.channels.*），未配置的渠道将记为「未配置」并支持人工重试</span>
          </div>
          <el-table :data="channels" size="small" stripe>
            <el-table-column label="渠道" width="120">
              <template #default="{ row }"><el-tag size="small">{{ row.channel }}</el-tag></template>
            </el-table-column>
            <el-table-column prop="label" label="说明" width="160" />
            <el-table-column label="配置状态" width="110">
              <template #default="{ row }">
                <el-tag size="small" :type="row.configured ? 'success' : 'info'">{{ row.configured ? '已配置' : '未配置' }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="目标地址" min-width="260" show-overflow-tooltip>
              <template #default="{ row }"><span class="mono">{{ row.target || '-' }}</span></template>
            </el-table-column>
          </el-table>
        </div>
      </el-tab-pane>

      <el-tab-pane label="通知记录" name="notify">
        <div class="page-card">
          <div class="toolbar">
            <el-select v-model="notifyQuery.channel" placeholder="全部渠道" clearable style="width: 130px" @change="searchNotify">
              <el-option v-for="c in CHANNELS" :key="c" :label="c" :value="c" />
            </el-select>
            <el-select v-model="notifyQuery.status" placeholder="全部状态" clearable style="width: 140px" @change="searchNotify">
              <el-option v-for="s in NOTIFY_STATUSES" :key="s" :label="s" :value="s" />
            </el-select>
            <el-input v-model="notifyQuery.alertId" placeholder="alert_id" clearable style="width: 180px" @keyup.enter="searchNotify" />
            <el-button type="primary" :icon="Search" @click="searchNotify">查询</el-button>
          </div>
          <el-table :data="notifyList" size="small" stripe empty-text="暂无通知记录">
            <el-table-column prop="notifyId" label="notify_id" width="150">
              <template #default="{ row }"><span class="mono">{{ row.notifyId }}</span></template>
            </el-table-column>
            <el-table-column label="告警" width="150" show-overflow-tooltip>
              <template #default="{ row }">
                <div class="mono">{{ row.alertId || '-' }}</div>
                <div class="muted">{{ row.alertLevel || '' }}</div>
              </template>
            </el-table-column>
            <el-table-column prop="ruleName" label="规则名称" min-width="130" show-overflow-tooltip />
            <el-table-column label="渠道" width="90">
              <template #default="{ row }"><el-tag size="small" type="info">{{ row.channel }}</el-tag></template>
            </el-table-column>
            <el-table-column prop="target" label="目标" min-width="140" show-overflow-tooltip>
              <template #default="{ row }"><span class="mono">{{ row.target || '-' }}</span></template>
            </el-table-column>
            <el-table-column label="状态" width="110">
              <template #default="{ row }">
                <el-tag size="small" :type="notifyTag(row.status)">{{ row.status }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="attemptCount" label="尝试" width="60" />
            <el-table-column prop="errorMsg" label="错误信息" min-width="150" show-overflow-tooltip />
            <el-table-column prop="nextRetryTime" label="下次重试" width="160" />
            <el-table-column prop="sentTime" label="发送时间" width="160" />
            <el-table-column prop="createTime" label="创建时间" width="160" />
            <el-table-column label="操作" width="80" fixed="right">
              <template #default="{ row }">
                <el-button
                  v-if="user.hasPerm('monitor:manage') && row.status !== '成功'"
                  link
                  type="primary"
                  :loading="retrying === row.notifyId"
                  @click="retryNotify(row)"
                >
                  重试
                </el-button>
              </template>
            </el-table-column>
          </el-table>
          <div class="pager">
            <el-pagination
              v-model:current-page="notifyQuery.page"
              v-model:page-size="notifyQuery.pageSize"
              :total="notifyTotal"
              layout="total, prev, pager, next"
              @change="loadNotify"
            />
          </div>
        </div>
      </el-tab-pane>
    </el-tabs>

    <el-dialog v-model="ruleDialog" :title="ruleForm.ruleId ? '编辑告警规则' : '新增告警规则'" width="620px">
      <el-form :model="ruleForm" label-width="100px">
        <el-form-item label="规则名称" required>
          <el-input v-model="ruleForm.ruleName" maxlength="100" placeholder="如：任务连续失败告警" />
        </el-form-item>
        <el-form-item label="监控指标" required>
          <el-input v-model="ruleForm.metric" placeholder="如 job_fail / source_error / quality_low / webhook_fail" />
        </el-form-item>
        <el-form-item label="阈值(JSON)">
          <el-input v-model="ruleForm.threshold" type="textarea" :rows="3" placeholder='如 {"count": 3, "windowMinutes": 10}' />
        </el-form-item>
        <el-form-item label="告警级别">
          <el-select v-model="ruleForm.level" style="width: 160px">
            <el-option label="P1（严重）" value="P1" />
            <el-option label="P2（警告）" value="P2" />
            <el-option label="P3" value="P3" />
            <el-option label="P4" value="P4" />
          </el-select>
        </el-form-item>
        <el-form-item label="通知渠道">
          <el-checkbox-group v-model="ruleForm.channels">
            <el-checkbox v-for="c in CHANNELS" :key="c" :value="c">{{ c }}</el-checkbox>
          </el-checkbox-group>
        </el-form-item>
        <el-form-item label="收敛间隔">
          <el-input-number v-model="ruleForm.repeatInterval" :min="0" :step="60" />
          <span class="muted" style="margin-left: 8px">秒（同规则重复告警收敛）</span>
        </el-form-item>
        <el-form-item label="状态">
          <el-radio-group v-model="ruleForm.status">
            <el-radio value="启用">启用</el-radio>
            <el-radio value="停用">停用</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="ruleDialog = false">取消</el-button>
        <el-button type="primary" :loading="savingRule" @click="saveRule">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="silenceDialog" :title="silenceForm.silenceId ? '编辑静默窗口' : '新增静默窗口'" width="620px">
      <el-form :model="silenceForm" label-width="100px">
        <el-form-item label="窗口名称" required>
          <el-input v-model="silenceForm.name" maxlength="100" placeholder="如：数据源割接维护" />
        </el-form-item>
        <el-form-item label="生效时间" required>
          <el-date-picker
            v-model="silenceForm.range"
            type="datetimerange"
            value-format="YYYY-MM-DD HH:mm:ss"
            start-placeholder="开始时间"
            end-placeholder="结束时间"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="规则">
          <el-select v-model="silenceForm.ruleId" clearable placeholder="全部规则" style="width: 100%">
            <el-option v-for="r in rules" :key="r.ruleId" :label="`${r.ruleName}（${r.ruleId}）`" :value="r.ruleId" />
          </el-select>
        </el-form-item>
        <el-form-item label="任务">
          <el-input v-model="silenceForm.jobId" clearable placeholder="留空表示全部任务" />
        </el-form-item>
        <el-form-item label="级别">
          <el-select v-model="silenceForm.level" clearable placeholder="全部级别" style="width: 160px">
            <el-option label="P1（严重）" value="P1" />
            <el-option label="P2（警告）" value="P2" />
            <el-option label="P3" value="P3" />
            <el-option label="P4" value="P4" />
          </el-select>
        </el-form-item>
        <el-form-item label="原因">
          <el-input v-model="silenceForm.reason" type="textarea" :rows="2" maxlength="200" placeholder="选填，记录静默原因" />
        </el-form-item>
        <el-form-item label="状态">
          <el-radio-group v-model="silenceForm.status">
            <el-radio value="启用">启用</el-radio>
            <el-radio value="停用">停用</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="silenceDialog = false">取消</el-button>
        <el-button type="primary" :loading="savingSilence" @click="saveSilence">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Refresh, Search } from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import SdStateView from '@/components/SdStateView.vue'
import SdStatusTag from '@/components/SdStatusTag.vue'
import { http, type PageResult } from '@/utils/request'
import { useUserStore } from '@/stores/user'

const CHANNELS = ['LOG', 'WEBHOOK', 'EMAIL', 'IM', 'TICKET']
const NOTIFY_STATUSES = ['待发送', '成功', '失败', '待人工处理', '未配置', '已静默']

const user = useUserStore()
const tab = ref('alerts')
const loading = ref(false)
const error = ref('')
const list = ref<any[]>([])
const total = ref(0)
const acting = ref('')

const query = reactive({ page: 1, pageSize: 10, status: '', level: '', jobId: '' })

const rules = ref<any[]>([])
const testing = ref('')
const ruleDialog = ref(false)
const savingRule = ref(false)
const ruleForm = reactive({
  ruleId: '',
  ruleName: '',
  metric: '',
  threshold: '{}',
  level: 'P2',
  channels: ['LOG'] as string[],
  repeatInterval: 600,
  status: '启用'
})

const channels = ref<any[]>([])
const notifyList = ref<any[]>([])
const notifyTotal = ref(0)
const retrying = ref('')
const notifyQuery = reactive({ page: 1, pageSize: 10, status: '', channel: '', alertId: '' })

const silences = ref<any[]>([])
const silenceDialog = ref(false)
const savingSilence = ref(false)
const silenceForm = reactive({
  silenceId: '',
  name: '',
  ruleId: '',
  jobId: '',
  level: '',
  range: [] as string[],
  reason: '',
  status: '启用'
})

function parseChannels(raw?: string): string[] {
  if (!raw) return ['LOG']
  try {
    const v = JSON.parse(raw)
    if (Array.isArray(v)) return v.map(String)
  } catch {
    // 兼容逗号分隔
  }
  return raw.split(/[,;]/).map((s) => s.trim()).filter(Boolean)
}

function notifyTag(status: string) {
  if (status === '成功') return 'success'
  if (status === '失败') return 'danger'
  if (status === '待人工处理') return 'warning'
  return 'info'
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const data = await http.get<PageResult<any>>('/alerts', {
      page: query.page,
      pageSize: query.pageSize,
      status: query.status || undefined,
      level: query.level || undefined,
      jobId: query.jobId || undefined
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

async function loadRules() {
  try {
    rules.value = await http.get('/alerts/rules')
  } catch {
    rules.value = []
  }
}

async function loadChannels() {
  try {
    channels.value = await http.get('/alerts/channels')
  } catch {
    channels.value = []
  }
}

async function loadNotify() {
  try {
    const data = await http.get<PageResult<any>>('/alerts/notify', {
      page: notifyQuery.page,
      pageSize: notifyQuery.pageSize,
      status: notifyQuery.status || undefined,
      channel: notifyQuery.channel || undefined,
      alertId: notifyQuery.alertId || undefined
    })
    notifyList.value = data.list
    notifyTotal.value = data.total
  } catch {
    notifyList.value = []
    notifyTotal.value = 0
  }
}

function searchNotify() {
  notifyQuery.page = 1
  loadNotify()
}

function reloadAll() {
  load()
  loadRules()
  loadChannels()
  loadNotify()
  loadSilences()
}

async function loadSilences() {
  try {
    silences.value = await http.get('/alerts/silences')
  } catch {
    silences.value = []
  }
}

function openSilenceDialog(row?: any) {
  if (row) {
    silenceForm.silenceId = row.silenceId
    silenceForm.name = row.name
    silenceForm.ruleId = row.ruleId || ''
    silenceForm.jobId = row.jobId || ''
    silenceForm.level = row.level || ''
    silenceForm.range = row.startTime && row.endTime ? [row.startTime, row.endTime] : []
    silenceForm.reason = row.reason || ''
    silenceForm.status = row.status || '启用'
  } else {
    silenceForm.silenceId = ''
    silenceForm.name = ''
    silenceForm.ruleId = ''
    silenceForm.jobId = ''
    silenceForm.level = ''
    silenceForm.range = []
    silenceForm.reason = ''
    silenceForm.status = '启用'
  }
  silenceDialog.value = true
}

async function saveSilence() {
  if (!silenceForm.name.trim()) {
    ElMessage.warning('请输入窗口名称')
    return
  }
  if (!silenceForm.range || silenceForm.range.length !== 2) {
    ElMessage.warning('请选择生效时间范围')
    return
  }
  const payload = {
    name: silenceForm.name.trim(),
    ruleId: silenceForm.ruleId || null,
    jobId: silenceForm.jobId.trim() || null,
    level: silenceForm.level || null,
    startTime: silenceForm.range[0],
    endTime: silenceForm.range[1],
    reason: silenceForm.reason || null,
    status: silenceForm.status
  }
  savingSilence.value = true
  try {
    if (silenceForm.silenceId) {
      await http.put(`/alerts/silences/${silenceForm.silenceId}`, payload)
      ElMessage.success('静默窗口已更新')
    } else {
      await http.post('/alerts/silences', payload)
      ElMessage.success('静默窗口已创建')
    }
    silenceDialog.value = false
    loadSilences()
  } finally {
    savingSilence.value = false
  }
}

async function toggleSilence(row: any) {
  const enabled = row.status !== '启用'
  await http.post(`/alerts/silences/${row.silenceId}/toggle`, null, { enabled })
  ElMessage.success(enabled ? '窗口已启用' : '窗口已停用')
  loadSilences()
}

async function removeSilence(row: any) {
  await ElMessageBox.confirm(`确认删除静默窗口「${row.name}」？`, '删除确认', { type: 'warning' })
  await http.delete(`/alerts/silences/${row.silenceId}`)
  ElMessage.success('窗口已删除')
  loadSilences()
}

async function claim(row: any) {
  acting.value = row.recordId
  try {
    await http.post(`/alerts/${row.recordId}/claim`)
    ElMessage.success('已认领，请及时处理')
    load()
  } finally {
    acting.value = ''
  }
}

async function close(row: any) {
  acting.value = row.recordId
  try {
    await http.post(`/alerts/${row.recordId}/close`)
    ElMessage.success('告警已关闭')
    load()
  } finally {
    acting.value = ''
  }
}

function openRuleDialog(row?: any) {
  if (row) {
    ruleForm.ruleId = row.ruleId
    ruleForm.ruleName = row.ruleName
    ruleForm.metric = row.metric
    ruleForm.threshold = row.threshold || '{}'
    ruleForm.level = row.level || 'P2'
    ruleForm.channels = parseChannels(row.notifyChannel)
    ruleForm.repeatInterval = row.repeatInterval ?? 600
    ruleForm.status = row.status || '启用'
  } else {
    ruleForm.ruleId = ''
    ruleForm.ruleName = ''
    ruleForm.metric = ''
    ruleForm.threshold = '{}'
    ruleForm.level = 'P2'
    ruleForm.channels = ['LOG']
    ruleForm.repeatInterval = 600
    ruleForm.status = '启用'
  }
  ruleDialog.value = true
}

async function saveRule() {
  if (!ruleForm.ruleName.trim()) {
    ElMessage.warning('请输入规则名称')
    return
  }
  if (!ruleForm.metric.trim()) {
    ElMessage.warning('请输入监控指标')
    return
  }
  const payload = {
    ruleName: ruleForm.ruleName.trim(),
    metric: ruleForm.metric.trim(),
    threshold: ruleForm.threshold || '{}',
    level: ruleForm.level,
    notifyChannel: JSON.stringify(ruleForm.channels.length ? ruleForm.channels : ['LOG']),
    repeatInterval: ruleForm.repeatInterval,
    status: ruleForm.status
  }
  savingRule.value = true
  try {
    if (ruleForm.ruleId) {
      await http.put(`/alerts/rules/${ruleForm.ruleId}`, payload)
      ElMessage.success('规则已更新')
    } else {
      await http.post('/alerts/rules', payload)
      ElMessage.success('规则已创建')
    }
    ruleDialog.value = false
    loadRules()
  } finally {
    savingRule.value = false
  }
}

async function toggleRule(row: any) {
  const enabled = row.status !== '启用'
  await http.post(`/alerts/rules/${row.ruleId}/toggle`, null, { enabled })
  ElMessage.success(enabled ? '规则已启用' : '规则已停用')
  loadRules()
}

async function testRule(row: any) {
  testing.value = row.ruleId
  try {
    const res = await http.post<any>(`/alerts/rules/${row.ruleId}/test`)
    const results: any[] = res?.results || []
    const summary = results.map((r) => `${r.channel}: ${r.ok ? '成功' : r.message || '失败'}`).join('；')
    if (res?.ok) {
      ElMessage.success(`渠道测试通过：${summary}`)
    } else {
      ElMessage.warning(`渠道测试未全部通过：${summary}`)
    }
  } finally {
    testing.value = ''
  }
}

async function removeRule(row: any) {
  await ElMessageBox.confirm(`确认删除告警规则「${row.ruleName}」？`, '删除确认', { type: 'warning' })
  await http.delete(`/alerts/rules/${row.ruleId}`)
  ElMessage.success('规则已删除')
  loadRules()
}

async function retryNotify(row: any) {
  retrying.value = row.notifyId
  try {
    await http.post(`/alerts/notify/${row.notifyId}/retry`)
    ElMessage.success('已重新发送')
    loadNotify()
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
.ch-tag {
  margin: 0 4px 2px 0;
}
.alert-tabs {
  margin-top: -6px;
}
</style>
