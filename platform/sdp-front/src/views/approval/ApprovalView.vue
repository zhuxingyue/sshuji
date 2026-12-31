<template>
  <div class="page">
    <SdPageHeader title="审批中心" subtitle="需求生效审批入口 · 硬门禁先审后采">
      <template #actions>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </template>
    </SdPageHeader>

    <div class="page-card">
      <el-tabs v-model="tab" @tab-change="onTabChange">
        <el-tab-pane v-if="canAudit" name="pending">
          <template #label>
            待办审批
            <el-badge v-if="pending.length" :value="pending.length" class="tab-badge" />
          </template>
          <div class="toolbar">
            <el-radio-group v-model="pendingBizType" @change="onPendingBizTypeChange">
              <el-radio-button value="DEMAND">需求生效</el-radio-button>
              <el-radio-button value="SCRIPT">脚本准入</el-radio-button>
              <el-radio-button value="MAPPING">字段映射</el-radio-button>
            </el-radio-group>
          </div>
          <SdStateView
            :loading="loading"
            :error="!!error"
            :error-text="error"
            :empty="!loading && !pending.length"
            :empty-text="`暂无待审批${bizLabel(pendingBizType)}`"
            @retry="load"
          >
            <el-table v-if="pendingBizType === 'DEMAND'" key="pending-demand" :data="pending" stripe size="small">
              <el-table-column prop="demandId" label="demand_id" width="170">
                <template #default="{ row }">
                  <el-link type="primary" class="mono" @click="$router.push(`/demands/${row.demandId}`)">{{ row.demandId }}</el-link>
                </template>
              </el-table-column>
              <el-table-column prop="demandName" label="需求名称" min-width="200" show-overflow-tooltip />
              <el-table-column prop="sourceId" label="数据源" width="170">
                <template #default="{ row }">
                  <span v-if="row.sourceId" class="mono">{{ row.sourceId }}</span>
                  <span v-else class="muted">未关联</span>
                </template>
              </el-table-column>
              <el-table-column label="优先级" width="80">
                <template #default="{ row }"><el-tag size="small" :type="row.priority === 1 ? 'danger' : row.priority === 2 ? 'warning' : 'info'">P{{ row.priority }}</el-tag></template>
              </el-table-column>
              <el-table-column prop="authBasis" label="授权依据" min-width="180" show-overflow-tooltip />
              <el-table-column prop="updateTime" label="提交时间" width="160" />
              <el-table-column label="操作" width="150" fixed="right">
                <template #default="{ row }">
                  <el-button v-if="user.hasPerm(['demand:audit', 'approval:audit'])" link type="primary" @click="openDecide(row)">审批</el-button>
                  <el-button link @click="$router.push(`/demands/${row.demandId}`)">查看</el-button>
                </template>
              </el-table-column>
            </el-table>
            <el-table v-else-if="pendingBizType === 'SCRIPT'" key="pending-script" :data="pending" stripe size="small">
              <el-table-column prop="scriptId" label="script_id" width="160">
                <template #default="{ row }">
                  <el-link type="primary" class="mono" @click="$router.push(`/scripts/${row.scriptId}`)">{{ row.scriptId }}</el-link>
                </template>
              </el-table-column>
              <el-table-column prop="demandId" label="需求" min-width="200">
                <template #default="{ row }">
                  <el-link v-if="row.demandId" type="primary" class="mono" @click="$router.push(`/demands/${row.demandId}`)">{{ row.demandId }}</el-link>
                  <span v-else class="muted">-</span>
                  <span v-if="row.demandName" class="muted"> {{ row.demandName }}</span>
                </template>
              </el-table-column>
              <el-table-column label="脚本名称" min-width="170" show-overflow-tooltip>
                <template #default="{ row }">
                  <div>{{ row.name }}</div>
                  <div v-if="row.description" class="muted sub">{{ row.description }}</div>
                </template>
              </el-table-column>
              <el-table-column label="语言/版本" width="120">
                <template #default="{ row }">{{ row.language }} / v{{ row.version }}</template>
              </el-table-column>
              <el-table-column label="安全检查" width="150">
                <template #default="{ row }">
                  <el-tag v-if="row.lastCheckStatus" size="small" :type="checkTagType(row.lastCheckStatus)">{{ row.lastCheckStatus }}</el-tag>
                  <el-tag v-else size="small" type="danger">未检查</el-tag>
                  <el-tag v-if="row.lastCheckStatus && !row.checkFresh" size="small" type="danger" class="tab-badge">已过期</el-tag>
                </template>
              </el-table-column>
              <el-table-column label="依赖 / 网络" min-width="180" show-overflow-tooltip>
                <template #default="{ row }">
                  <span class="muted">依赖：{{ (row.dependencyManifest || []).join('、') || '无' }}</span>
                  <div class="muted sub">网络：{{ (row.networkWhitelist || []).join('、') || '禁止外网' }}</div>
                </template>
              </el-table-column>
              <el-table-column prop="updateTime" label="提交时间" width="160" />
              <el-table-column label="操作" width="150" fixed="right">
                <template #default="{ row }">
                  <el-button v-if="user.hasPerm(['demand:audit', 'approval:audit'])" link type="primary" @click="openDecide(row)">审批</el-button>
                  <el-button link @click="$router.push(`/scripts/${row.scriptId}`)">工作台</el-button>
                </template>
              </el-table-column>
            </el-table>
            <el-table v-else key="pending-mapping" :data="pending" stripe size="small">
              <el-table-column prop="draftId" label="draft_id" width="150">
                <template #default="{ row }"><span class="mono">{{ row.draftId }}</span></template>
              </el-table-column>
              <el-table-column prop="demandId" label="需求" min-width="220">
                <template #default="{ row }">
                  <el-link v-if="row.demandId" type="primary" class="mono" @click="$router.push(`/demands/${row.demandId}`)">{{ row.demandId }}</el-link>
                  <span v-if="row.demandName" class="muted"> {{ row.demandName }}</span>
                </template>
              </el-table-column>
              <el-table-column label="映射字段" min-width="260">
                <template #default="{ row }">
                  <span class="muted">{{ (row.items || []).slice(0, 4).map((m: any) => `${ellipsisField(m.resultField)}←${m.sourceField}`).join('；') }}</span>
                  <el-tag v-if="row.itemCount > 4" size="small" type="info" class="tab-badge">共 {{ row.itemCount }} 项</el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="traceId" label="trace_id" width="170">
                <template #default="{ row }"><span class="mono muted">{{ row.traceId || '-' }}</span></template>
              </el-table-column>
              <el-table-column prop="submitTime" label="提交时间" width="160" />
              <el-table-column label="操作" width="120" fixed="right">
                <template #default="{ row }">
                  <el-button v-if="user.hasPerm(['demand:audit', 'approval:audit'])" link type="primary" @click="openDecide(row)">审批</el-button>
                </template>
              </el-table-column>
            </el-table>
          </SdStateView>
        </el-tab-pane>

        <el-tab-pane label="审批记录" name="records">
          <div class="toolbar">
            <el-select v-model="recordBizType" style="width: 140px" @change="loadRecords">
              <el-option label="需求生效" value="DEMAND" />
              <el-option label="脚本准入" value="SCRIPT" />
              <el-option label="字段映射" value="MAPPING" />
            </el-select>
            <el-input v-model="recordBizId" placeholder="按业务标识过滤（如 demand_id / script_id / draft_id）" clearable style="width: 320px" @keyup.enter="loadRecords" />
            <el-button type="primary" @click="loadRecords">查询</el-button>
          </div>
          <SdStateView :loading="recordLoading" :empty="!recordLoading && !records.length" empty-text="暂无审批记录">
            <el-table :data="records" stripe size="small">
              <el-table-column prop="recordId" label="record_id" width="130" />
              <el-table-column prop="bizType" label="业务类型" width="100" />
              <el-table-column prop="bizId" label="业务标识" width="180">
                <template #default="{ row }"><span class="mono">{{ row.bizId }}</span></template>
              </el-table-column>
              <el-table-column prop="node" label="审批节点" width="140" />
              <el-table-column prop="approverName" label="审批人" width="110" />
              <el-table-column label="动作" width="90">
                <template #default="{ row }">
                  <el-tag size="small" :type="row.action === '通过' ? 'success' : 'danger'">{{ row.action }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="opinion" label="意见" min-width="200" show-overflow-tooltip />
              <el-table-column label="高风险确认" width="110">
                <template #default="{ row }">{{ row.highRiskConfirm ? '是' : '否' }}</template>
              </el-table-column>
              <el-table-column prop="opTime" label="时间" width="160" />
            </el-table>
          </SdStateView>
        </el-tab-pane>

        <el-tab-pane label="审批流程" name="flows">
          <SdStateView :loading="flowLoading" :empty="!flowLoading && !flows.length" empty-text="暂无流程配置">
            <el-table :data="flows" size="small">
              <el-table-column prop="flowId" label="flow_id" width="140" />
              <el-table-column prop="bizType" label="业务类型" width="120" />
              <el-table-column prop="flowName" label="流程名称" min-width="200" />
              <el-table-column prop="nodeConfig" label="节点配置" min-width="260">
                <template #default="{ row }"><span class="mono muted">{{ row.nodeConfig }}</span></template>
              </el-table-column>
              <el-table-column prop="version" label="版本" width="70" />
              <el-table-column prop="status" label="状态" width="80">
                <template #default="{ row }">
                  <el-tag size="small" :type="row.status === '启用' ? 'success' : 'info'">{{ row.status }}</el-tag>
                </template>
              </el-table-column>
            </el-table>
          </SdStateView>
        </el-tab-pane>
      </el-tabs>
    </div>

    <el-dialog v-model="decideVisible" :title="`${bizLabel(decideBizType)}审批`" width="560px">
      <el-descriptions v-if="current && decideBizType === 'DEMAND'" :column="1" border size="small" class="decide-info">
        <el-descriptions-item label="需求"><span class="mono">{{ current.demandId }}</span> {{ current.demandName }}</el-descriptions-item>
        <el-descriptions-item label="优先级">P{{ current.priority }}</el-descriptions-item>
        <el-descriptions-item label="授权依据">{{ current.authBasis }}</el-descriptions-item>
      </el-descriptions>
      <el-descriptions v-else-if="current && decideBizType === 'SCRIPT'" :column="1" border size="small" class="decide-info">
        <el-descriptions-item label="脚本"><span class="mono">{{ current.scriptId }}</span> {{ current.name }}</el-descriptions-item>
        <el-descriptions-item label="需求"><span class="mono">{{ current.demandId || '-' }}</span> {{ current.demandName || '' }}</el-descriptions-item>
        <el-descriptions-item label="语言/版本">{{ current.language }} / v{{ current.version }}（超时 {{ current.timeoutMs }} ms）</el-descriptions-item>
        <el-descriptions-item label="说明">{{ current.description || '-' }}</el-descriptions-item>
        <el-descriptions-item label="内容哈希"><span class="mono">{{ current.contentHash }}</span></el-descriptions-item>
        <el-descriptions-item label="依赖清单">{{ (current.dependencyManifest || []).join('、') || '无' }}</el-descriptions-item>
        <el-descriptions-item label="网络白名单">{{ (current.networkWhitelist || []).join('、') || '禁止外网' }}</el-descriptions-item>
        <el-descriptions-item label="默认参数"><span class="mono">{{ JSON.stringify(current.params || {}) }}</span></el-descriptions-item>
        <el-descriptions-item label="提交人/时间">{{ current.ownerName || current.ownerId || '-' }} / {{ current.updateTime }}</el-descriptions-item>
      </el-descriptions>
      <el-descriptions v-else-if="current && decideBizType === 'MAPPING'" :column="1" border size="small" class="decide-info">
        <el-descriptions-item label="映射草稿"><span class="mono">{{ current.draftId }}</span></el-descriptions-item>
        <el-descriptions-item label="需求"><span class="mono">{{ current.demandId || '-' }}</span> {{ current.demandName || '' }}</el-descriptions-item>
        <el-descriptions-item label="字段映射">{{ (current.items || []).map((m: any) => `${m.resultField}←${m.sourceField}`).join('；') || '-' }}</el-descriptions-item>
        <el-descriptions-item label="trace_id"><span class="mono">{{ current.traceId || '-' }}</span></el-descriptions-item>
      </el-descriptions>
      <template v-if="current && decideBizType === 'SCRIPT'">
        <el-alert
          v-if="current.checkFresh && (current.lastCheckStatus === 'PASS' || current.lastCheckStatus === 'WARN')"
          :type="current.lastCheckStatus === 'WARN' ? 'warning' : 'success'"
          :closable="false"
          show-icon
          class="decide-info"
          :title="`静态安全检查：${current.lastCheckStatus}（${current.lastCheckSummary || '与当前内容哈希一致'}）`"
          description="审批通过后脚本将立即生效（AI_SCRIPT 数据源仅执行已生效且审批哈希一致 + 检查新鲜的脚本）。如需重新验证执行效果，请驳回让提交人在工作台重新试运行后再提交。"
        />
        <el-alert
          v-else
          type="error"
          :closable="false"
          show-icon
          class="decide-info"
          :title="!current.lastCheckStatus ? '未通过静态安全检查（禁止审批通过）' : '静态检查结果已过期或未通过（禁止审批通过）'"
          description="当前内容没有与之哈希一致的 PASS/WARN 检查结果，审批通过将被后端门禁拒绝；请驳回并让提交人重新静态检查后提交。"
        />
        <div v-if="current.latestCheck && (current.latestCheck.findings || []).length" class="decide-info">
          <div class="section-title">最新检查报告（{{ current.latestCheck.status }}，报告 {{ current.latestCheck.reportId }}，{{ current.latestCheck.operatorName || '-' }}）</div>
          <el-table :data="current.latestCheck.findings" size="small" max-height="180" border>
            <el-table-column prop="severity" label="级别" width="76" />
            <el-table-column prop="code" label="规则" width="120" />
            <el-table-column label="位置" width="72">
              <template #default="{ row }"><span class="mono">{{ row.line ? `${row.line}:${row.col || 1}` : '-' }}</span></template>
            </el-table-column>
            <el-table-column prop="message" label="说明" min-width="200" show-overflow-tooltip />
          </el-table>
        </div>
        <div v-else class="decide-info muted">暂无与当前内容一致的历史检查报告明细</div>
        <div class="decide-info">
          <div class="section-title">脚本内容（{{ current.language }}）</div>
          <pre class="code-preview">{{ current.content || '' }}</pre>
        </div>
      </template>
      <el-alert
        v-if="pendingAdd"
        type="warning"
        :closable="false"
        show-icon
        class="decide-info"
        :title="`字段新增申请待审核（结果表：${pendingAdd.tableKey || '默认表'}）`"
        :description="`新增字段：${(pendingAdd.fields || []).map((f: any) => f.resultField).join('、') || '-'}。审核通过后随采集生效，审核期间不影响采集执行。`"
      />
      <el-form label-width="90px">
        <el-form-item label="审批动作">
          <el-radio-group v-model="decision.action">
            <el-radio-button value="通过">通过</el-radio-button>
            <el-radio-button value="驳回">驳回</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="高风险确认">
          <el-checkbox v-model="decision.highRiskConfirm" :disabled="decision.action !== '通过'">
            已确认变更范围合规并承担审批责任（需求 P1 必须勾选）
          </el-checkbox>
        </el-form-item>
        <el-form-item label="审批意见">
          <el-input v-model="decision.opinion" type="textarea" :rows="3" maxlength="500" show-word-limit placeholder="填写审批意见（驳回必填）" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :icon="MagicStick" :disabled="!current" @click="openAiSuggest">AI 审核建议</el-button>
        <el-button @click="decideVisible = false">取消</el-button>
        <el-button type="primary" :loading="deciding" @click="submitDecision">提交审批</el-button>
      </template>
    </el-dialog>

    <el-drawer v-model="aiDrawer" title="AI 审核建议" size="480px">
      <div class="ai-drawer-body">
        <AiChatPanel />
      </div>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { MagicStick, Refresh } from '@element-plus/icons-vue'
import AiChatPanel from '@/components/ai/AiChatPanel.vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import SdStateView from '@/components/SdStateView.vue'
import { http } from '@/utils/request'
import { ellipsisField } from '@/utils/fieldText'
import { useAiStore } from '@/stores/ai'
import { useUserStore } from '@/stores/user'

const user = useUserStore()
const ai = useAiStore()
const aiDrawer = ref(false)
const canAudit = computed(() => user.hasPerm('approval:audit'))
const tab = ref(canAudit.value ? 'pending' : 'records')
const loading = ref(false)
const error = ref('')
const pending = ref<any[]>([])
let loadSeq = 0
const records = ref<any[]>([])
const flows = ref<any[]>([])
const recordLoading = ref(false)
const flowLoading = ref(false)
const pendingBizType = ref<'DEMAND' | 'SCRIPT' | 'MAPPING'>('DEMAND')
const decideBizType = ref<'DEMAND' | 'SCRIPT' | 'MAPPING'>('DEMAND')
const recordBizType = ref<'DEMAND' | 'SCRIPT' | 'MAPPING'>('DEMAND')
const recordBizId = ref('')
const decideVisible = ref(false)
const deciding = ref(false)
const current = ref<any>(null)
const pendingAdd = ref<any>(null)
const decision = reactive({ action: '通过', opinion: '', highRiskConfirm: false })

function bizLabel(type: string) {
  if (type === 'SCRIPT') return '脚本准入'
  if (type === 'MAPPING') return '字段映射'
  return '需求生效'
}

function checkTagType(status: string) {
  if (status === 'PASS') return 'success'
  if (status === 'WARN') return 'warning'
  if (status === 'FAIL') return 'danger'
  return 'info'
}

function bizIdOf(type: string, row: any) {
  if (type === 'SCRIPT') return row?.scriptId
  if (type === 'MAPPING') return row?.draftId
  return row?.demandId
}

async function load() {
  const seq = ++loadSeq
  const bizType = pendingBizType.value
  loading.value = true
  error.value = ''
  try {
    const data = await http.get('/approvals/pending', { bizType })
    if (seq !== loadSeq) return
    pending.value = data as any
  } catch (e: any) {
    if (seq !== loadSeq) return
    pending.value = []
    error.value = e?.message || '加载失败'
  } finally {
    if (seq === loadSeq) loading.value = false
  }
}

function onPendingBizTypeChange() {
  pending.value = []
  load()
}

async function loadRecords() {
  recordLoading.value = true
  try {
    records.value = await http.get('/approvals/records', {
      bizType: recordBizType.value,
      bizId: recordBizId.value || undefined
    })
  } finally {
    recordLoading.value = false
  }
}

async function loadFlows() {
  flowLoading.value = true
  try {
    flows.value = await http.get('/approvals/flows')
  } finally {
    flowLoading.value = false
  }
}

function onTabChange(name: string) {
  if (name === 'pending') load()
  if (name === 'records' && !records.value.length) loadRecords()
  if (name === 'flows' && !flows.value.length) loadFlows()
}

async function openDecide(row: any) {
  current.value = row
  pendingAdd.value = null
  decideBizType.value = pendingBizType.value
  decision.action = '通过'
  decision.opinion = ''
  decision.highRiskConfirm = pendingBizType.value === 'DEMAND' ? row.priority !== 1 : true
  decideVisible.value = true
  if (pendingBizType.value !== 'DEMAND') return
  try {
    const d = await http.get<any>(`/demands/${row.demandId}`)
    pendingAdd.value = d?.pendingFieldAdd || null
  } catch {
    pendingAdd.value = null
  }
}

async function submitDecision() {
  if (decision.action === '驳回' && !decision.opinion.trim()) {
    ElMessage.warning('驳回必须填写审批意见')
    return
  }
  const bizId = bizIdOf(decideBizType.value, current.value)
  if (!bizId) {
    ElMessage.warning('缺少业务标识，无法提交审批')
    return
  }
  deciding.value = true
  try {
    await http.post(`/approvals/${decideBizType.value}/${bizId}`, { ...decision })
    ElMessage.success(`已${decision.action}${bizLabel(decideBizType.value)} ${bizId}`)
    decideVisible.value = false
    load()
  } finally {
    deciding.value = false
  }
}

onMounted(() => {
  if (canAudit.value) load()
  else loadRecords()
})

/** 打开 AI 审核建议抽屉：切到审核助手并预填当前待审对象的核对提示词 */
function openAiSuggest() {
  const bizId = bizIdOf(decideBizType.value, current.value)
  if (!bizId) {
    ElMessage.warning('缺少业务标识，无法生成 AI 审核建议')
    return
  }
  const subject =
    decideBizType.value === 'SCRIPT' ? current.value?.name || '' : current.value?.demandName || ''
  ai.setRole('auditor')
  ai.newSession()
  ai.setContext({ type: 'approvals', id: decideBizType.value })
  ai.queuePrompt(
    `请核对待审${bizLabel(decideBizType.value)}对象 ${bizId}${subject ? `（${subject}）` : ''} 的审核要点：调用 get_approval_detail 输出风险点、审核要点与可直接回填的审核意见草稿。`
  )
  aiDrawer.value = true
}

// AI 审核建议卡片点击「回填审批意见」后，自动填入当前审批弹窗意见框
watch(
  () => ai.pendingOpinion,
  (val) => {
    if (!val?.text) return
    decision.opinion = val.text
    ai.clearPendingOpinion()
    ElMessage.success('已填入 AI 审核意见草稿')
  }
)
</script>

<style scoped>
.tab-badge {
  margin-left: 6px;
  vertical-align: middle;
}
.decide-info {
  margin-bottom: 14px;
}
.sub {
  font-size: 12px;
  line-height: 1.4;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.section-title {
  font-size: 12px;
  font-weight: 600;
  color: var(--sdp-text-sub);
  margin-bottom: 6px;
}
.code-preview {
  margin: 0;
  max-height: 220px;
  overflow: auto;
  padding: 10px;
  border-radius: 8px;
  background: #0f172a;
  color: #e2e8f0;
  font-family: 'JetBrains Mono', Menlo, Consolas, monospace;
  font-size: 12px;
  line-height: 1.6;
  white-space: pre;
}
.ai-drawer-body {
  height: calc(100vh - 80px);
  min-height: 480px;
}
</style>
