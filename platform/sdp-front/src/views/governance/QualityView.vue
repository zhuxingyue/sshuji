<template>
  <div class="page">
    <SdPageHeader title="质量治理" subtitle="批次质量评分看板 · 复算与异常隔离 · 质量规则管理">
      <template #actions>
        <el-select v-model="days" style="width: 110px" @change="loadOverview">
          <el-option label="近 7 天" :value="7" />
          <el-option label="近 14 天" :value="14" />
          <el-option label="近 30 天" :value="30" />
        </el-select>
        <el-button :icon="Refresh" :loading="loading" @click="reloadAll">刷新</el-button>
      </template>
    </SdPageHeader>

    <SdStateView :loading="loading && !overview" :error="!!error" :error-text="error" @retry="reloadAll">
      <el-tabs v-model="tab" class="quality-tabs">
        <el-tab-pane label="质量看板" name="board">
          <div v-if="overview" class="metric-grid">
            <div class="metric-card" data-tone="blue">
              <div class="label">总批次</div>
              <div class="value">{{ summary.totalBatches ?? 0 }}</div>
              <div class="extra">今日 {{ summary.todayBatches ?? 0 }} · 阈值 {{ summary.threshold ?? overview.threshold }}</div>
            </div>
            <div class="metric-card" data-tone="green">
              <div class="label">批次通过率</div>
              <div class="value">{{ summary.passRate ?? 100 }}%</div>
              <div class="extra">通过 {{ summary.passedBatches ?? 0 }} · 未通过 {{ summary.failedBatches ?? 0 }}</div>
            </div>
            <div class="metric-card" data-tone="cyan">
              <div class="label">平均质量分</div>
              <div class="value">{{ summary.avgScore ?? 0 }}</div>
              <div class="extra">passCount / totalCount × 100</div>
            </div>
            <div class="metric-card" data-tone="amber">
              <div class="label">已隔离批次</div>
              <div class="value" :class="{ danger: Number(summary.isolatedBatches) > 0 }">{{ summary.isolatedBatches ?? 0 }}</div>
              <div class="extra">低于阈值可隔离或放行</div>
            </div>
          </div>

          <el-row v-if="overview" :gutter="12" style="margin-top: 12px">
            <el-col :xs="24" :md="14">
              <el-card shadow="never">
                <template #header>
                  <div class="card-head">
                    <span>质量趋势</span>
                    <span class="muted">柱高为批次量 · 上方数字为当日平均分</span>
                  </div>
                </template>
                <div v-if="trendBars.length" class="trend">
                  <div v-for="p in trendBars" :key="p.day" class="trend-col">
                    <div class="trend-score" :title="`平均分 ${p.avgScore}`">{{ p.avgScore }}</div>
                    <div class="trend-bar-wrap">
                      <div class="trend-bar" :style="{ height: p.height + '%' }" :title="`${p.day}: 通过 ${p.passed}/${p.total}`">
                        <span class="trend-pass" :style="{ height: p.passPct + '%' }" />
                      </div>
                    </div>
                    <div class="trend-day">{{ p.day.slice(5) }}</div>
                    <div class="trend-val">{{ p.passed }}/{{ p.total }}</div>
                  </div>
                </div>
                <el-empty v-else description="暂无质量批次数据" :image-size="60" />
              </el-card>
            </el-col>
            <el-col :xs="24" :md="10">
              <el-card shadow="never">
                <template #header>
                  <div class="card-head">
                    <span>低分需求排行</span>
                    <span class="muted">未通过批次数量 Top 10</span>
                  </div>
                </template>
                <el-table :data="overview?.failedByDemand || []" size="small" height="214" empty-text="暂无未通过批次">
                  <el-table-column label="需求" min-width="160" show-overflow-tooltip>
                    <template #default="{ row }">
                      <el-link v-if="user.hasPerm('demand:view')" type="primary" @click="$router.push(`/demands/${row.demandId}`)">
                        {{ row.demandName || row.demandId }}
                      </el-link>
                      <span v-else>{{ row.demandName || row.demandId }}</span>
                    </template>
                  </el-table-column>
                  <el-table-column prop="failedCount" label="未通过批次" width="90" />
                  <el-table-column label="平均分" width="80">
                    <template #default="{ row }"><span class="score-bad">{{ row.avgScore }}</span></template>
                  </el-table-column>
                </el-table>
              </el-card>
            </el-col>
          </el-row>

          <el-card v-if="overview" shadow="never" style="margin-top: 12px">
            <template #header>
              <div class="card-head">
                <span>最近质量批次</span>
                <el-link type="primary" @click="tab = 'batches'">查看全部批次</el-link>
              </div>
            </template>
            <el-table :data="overview.recent || []" size="small" empty-text="暂无数据">
              <el-table-column label="需求" min-width="150" show-overflow-tooltip>
                <template #default="{ row }">{{ row.demandName || row.demandId }}</template>
              </el-table-column>
              <el-table-column prop="batchNo" label="批次号" min-width="180">
                <template #default="{ row }"><span class="mono">{{ row.batchNo }}</span></template>
              </el-table-column>
              <el-table-column label="通过/总数" width="100">
                <template #default="{ row }">{{ row.passCount }} / {{ row.totalCount }}</template>
              </el-table-column>
              <el-table-column label="质量分" width="90">
                <template #default="{ row }">
                  <span :class="row.passed ? 'score-good' : 'score-bad'">{{ row.score }}</span>
                </template>
              </el-table-column>
              <el-table-column label="结果" width="90">
                <template #default="{ row }">
                  <el-tag size="small" :type="row.passed ? 'success' : 'danger'">{{ row.passed ? '通过' : '未通过' }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column label="隔离状态" width="100">
                <template #default="{ row }">
                  <el-tag size="small" :type="isolateTag(row.isolateStatus)">{{ row.isolateStatus || '正常' }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="checkTime" label="检查时间" width="160" />
              <el-table-column label="操作" width="80" fixed="right">
                <template #default="{ row }">
                  <el-button link type="primary" @click="openBatch(row)">详情</el-button>
                </template>
              </el-table-column>
            </el-table>
          </el-card>
        </el-tab-pane>

        <el-tab-pane label="批次列表" name="batches">
          <div class="page-card">
            <div class="toolbar">
              <el-input v-model="batchQuery.demandId" placeholder="demand_id" clearable style="width: 200px" @keyup.enter="searchBatches" />
              <el-select v-model="batchQuery.filter" placeholder="全部结果" clearable style="width: 140px" @change="searchBatches">
                <el-option label="通过" value="通过" />
                <el-option label="未通过" value="未通过" />
                <el-option label="已隔离" value="已隔离" />
              </el-select>
              <el-button type="primary" :icon="Search" @click="searchBatches">查询</el-button>
              <div class="spacer" />
              <span class="muted">共 {{ batchTotal }} 个批次</span>
            </div>
            <el-table :data="batches" stripe size="small" empty-text="暂无质量批次">
              <el-table-column type="expand">
                <template #default="{ row }">
                  <div class="expand-box">
                    <div><span class="muted">job_id：</span><span class="mono">{{ row.jobId || '-' }}</span></div>
                    <div><span class="muted">demand_id：</span><span class="mono">{{ row.demandId }}</span></div>
                    <div><span class="muted">复算时间：</span>{{ row.recomputedAt || '未复算' }}</div>
                  </div>
                </template>
              </el-table-column>
              <el-table-column label="需求" min-width="170" show-overflow-tooltip>
                <template #default="{ row }">
                  <div>{{ row.demandName || row.demandId }}</div>
                  <div class="mono muted">{{ row.demandId }}</div>
                </template>
              </el-table-column>
              <el-table-column prop="batchNo" label="批次号" min-width="190">
                <template #default="{ row }"><span class="mono">{{ row.batchNo }}</span></template>
              </el-table-column>
              <el-table-column label="通过/失败/总数" width="130">
                <template #default="{ row }">
                  <span class="score-good">{{ row.passCount }}</span> /
                  <span class="score-bad">{{ row.failCount }}</span> / {{ row.totalCount }}
                </template>
              </el-table-column>
              <el-table-column label="质量分" width="90">
                <template #default="{ row }">
                  <span :class="row.passed ? 'score-good' : 'score-bad'">{{ row.score }}</span>
                </template>
              </el-table-column>
              <el-table-column label="结果" width="85">
                <template #default="{ row }">
                  <el-tag size="small" :type="row.passed ? 'success' : 'danger'">{{ row.passed ? '通过' : '未通过' }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column label="隔离状态" width="100">
                <template #default="{ row }">
                  <el-tag size="small" :type="isolateTag(row.isolateStatus)">{{ row.isolateStatus || '正常' }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="checkTime" label="检查时间" width="160" />
              <el-table-column label="操作" width="230" fixed="right">
                <template #default="{ row }">
                  <el-button link type="primary" @click="openBatch(row)">详情</el-button>
                  <template v-if="user.hasPerm('quality:manage')">
                    <el-button link type="primary" :loading="acting === row.batchNo" @click="recompute(row)">复算</el-button>
                    <el-button v-if="row.isolateStatus !== '已隔离'" link type="warning" @click="isolate(row, 'isolate')">隔离</el-button>
                    <el-button v-if="row.isolateStatus === '已隔离'" link type="success" @click="isolate(row, 'release')">放行</el-button>
                    <el-button v-if="row.isolateStatus && row.isolateStatus !== '正常'" link @click="isolate(row, 'reset')">恢复</el-button>
                  </template>
                </template>
              </el-table-column>
            </el-table>
            <div class="pager">
              <el-pagination
                v-model:current-page="batchQuery.page"
                v-model:page-size="batchQuery.pageSize"
                :total="batchTotal"
                layout="total, prev, pager, next"
                @change="loadBatches"
              />
            </div>
          </div>
        </el-tab-pane>

        <el-tab-pane label="质量规则" name="rules">
          <div class="page-card">
            <div class="toolbar">
              <el-input v-model="ruleDemandId" placeholder="按 demand_id 过滤（含全局规则）" clearable style="width: 260px" @keyup.enter="loadRules" />
              <el-button type="primary" :icon="Search" @click="loadRules">查询</el-button>
              <div class="spacer" />
              <el-button v-if="user.hasPerm('quality:manage')" type="primary" :icon="Plus" @click="openRuleDialog()">新增规则</el-button>
            </div>
            <el-table :data="rules" stripe size="small" empty-text="暂无质量规则">
              <el-table-column prop="ruleId" label="rule_id" width="190">
                <template #default="{ row }"><span class="mono">{{ row.ruleId }}</span></template>
              </el-table-column>
              <el-table-column label="作用范围" width="150">
                <template #default="{ row }">
                  <span v-if="row.demandId" class="mono">{{ row.demandId }}</span>
                  <el-tag v-else size="small" type="info">全局</el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="fieldName" label="字段" width="120">
                <template #default="{ row }">{{ row.fieldName || '-' }}</template>
              </el-table-column>
              <el-table-column prop="ruleType" label="规则类型" width="90" />
              <el-table-column prop="ruleExpr" label="规则表达式" min-width="200" show-overflow-tooltip>
                <template #default="{ row }"><span class="mono muted">{{ row.ruleExpr || '-' }}</span></template>
              </el-table-column>
              <el-table-column prop="action" label="处置动作" width="90">
                <template #default="{ row }">
                  <el-tag size="small" :type="row.action === '阻断' ? 'danger' : row.action === '隔离' ? 'warning' : 'info'">{{ row.action }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="weight" label="权重" width="75" />
              <el-table-column label="状态" width="80">
                <template #default="{ row }">
                  <el-tag size="small" :type="row.status === '启用' ? 'success' : 'info'">{{ row.status }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column label="操作" width="170" fixed="right">
                <template #default="{ row }">
                  <el-button v-if="user.hasPerm('quality:manage')" link type="primary" @click="openRuleDialog(row)">编辑</el-button>
                  <el-button v-if="user.hasPerm('quality:manage')" link @click="toggleRule(row)">{{ row.status === '启用' ? '停用' : '启用' }}</el-button>
                  <el-button v-if="user.hasPerm('quality:manage')" link type="danger" @click="deleteRule(row)">删除</el-button>
                </template>
              </el-table-column>
            </el-table>
          </div>
        </el-tab-pane>
      </el-tabs>
    </SdStateView>

    <el-drawer v-model="batchDrawer" title="批次质量详情" size="720px">
      <template v-if="currentBatch">
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item label="需求">{{ currentBatch.demandName || currentBatch.demandId }}</el-descriptions-item>
          <el-descriptions-item label="demand_id"><span class="mono">{{ currentBatch.demandId }}</span></el-descriptions-item>
          <el-descriptions-item label="批次号" :span="2"><span class="mono">{{ currentBatch.batchNo }}</span></el-descriptions-item>
          <el-descriptions-item label="通过 / 失败 / 总数">
            {{ currentBatch.passCount }} / {{ currentBatch.failCount }} / {{ currentBatch.totalCount }}
          </el-descriptions-item>
          <el-descriptions-item label="质量分">
            <span :class="currentBatch.passed ? 'score-good' : 'score-bad'">{{ currentBatch.score }}</span>
            <el-tag size="small" style="margin-left: 8px" :type="currentBatch.passed ? 'success' : 'danger'">
              {{ currentBatch.passed ? '通过' : '未通过' }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="隔离状态">
            <el-tag size="small" :type="isolateTag(currentBatch.isolateStatus)">{{ currentBatch.isolateStatus || '正常' }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="检查时间">{{ currentBatch.checkTime }}</el-descriptions-item>
          <el-descriptions-item label="复算时间" :span="2">{{ currentBatch.recomputedAt || '未复算' }}</el-descriptions-item>
        </el-descriptions>

        <template v-if="currentBatch.ruleDetailParsed?.tables?.length">
          <div class="section-title">结果表明细（复算）</div>
          <el-table :data="currentBatch.ruleDetailParsed.tables" size="small" border>
            <el-table-column label="结果表" min-width="180">
              <template #default="{ row }">{{ row.displayName || row.tableKey || '默认表' }}</template>
            </el-table-column>
            <el-table-column prop="tableName" label="物理表" min-width="180">
              <template #default="{ row }"><span class="mono">{{ row.tableName }}</span></template>
            </el-table-column>
            <el-table-column prop="total" label="总行数" width="80" />
            <el-table-column prop="pass" label="正常" width="80" />
            <el-table-column prop="fail" label="异常" width="80" />
            <el-table-column label="错误" min-width="140">
              <template #default="{ row }"><span class="danger">{{ row.error || '-' }}</span></template>
            </el-table-column>
          </el-table>
        </template>

        <template v-if="currentBatch.ruleDetailParsed">
          <div class="section-title">复算明细</div>
          <pre class="json">{{ JSON.stringify(currentBatch.ruleDetailParsed, null, 2) }}</pre>
        </template>
        <el-empty v-else-if="!currentBatch.ruleDetailParsed" description="该批次尚未复算，暂无明细规则结果" :image-size="60" />

        <div v-if="user.hasPerm('quality:manage')" class="drawer-actions">
          <el-button :loading="acting === currentBatch.batchNo" @click="recompute(currentBatch)">复算</el-button>
          <el-button v-if="currentBatch.isolateStatus !== '已隔离'" type="warning" @click="isolate(currentBatch, 'isolate')">隔离</el-button>
          <el-button v-if="currentBatch.isolateStatus === '已隔离'" type="success" @click="isolate(currentBatch, 'release')">放行</el-button>
          <el-button v-if="currentBatch.isolateStatus && currentBatch.isolateStatus !== '正常'" @click="isolate(currentBatch, 'reset')">恢复正常</el-button>
        </div>
      </template>
    </el-drawer>

    <el-dialog v-model="ruleDialog" :title="ruleForm.ruleId ? '编辑质量规则' : '新增质量规则'" width="560px">
      <el-form :model="ruleForm" label-width="90px" size="small">
        <el-form-item label="需求 ID">
          <el-input v-model="ruleForm.demandId" placeholder="留空表示全局规则" clearable />
        </el-form-item>
        <el-form-item label="字段名">
          <el-input v-model="ruleForm.fieldName" placeholder="留空表示整行规则" clearable />
        </el-form-item>
        <el-form-item label="规则类型" required>
          <el-select v-model="ruleForm.ruleType" style="width: 100%">
            <el-option v-for="t in RULE_TYPES" :key="t" :label="t" :value="t" />
          </el-select>
        </el-form-item>
        <el-form-item label="规则表达式">
          <el-input v-model="ruleForm.ruleExpr" type="textarea" :rows="3" placeholder='JSON，例如 {"op":"not_null_required"}' />
        </el-form-item>
        <el-form-item label="处置动作">
          <el-select v-model="ruleForm.action" style="width: 100%">
            <el-option label="告警" value="告警" />
            <el-option label="隔离" value="隔离" />
            <el-option label="阻断" value="阻断" />
          </el-select>
        </el-form-item>
        <el-form-item label="权重">
          <el-input-number v-model="ruleForm.weight" :min="0" :max="1" :step="0.05" :precision="2" />
          <span class="muted" style="margin-left: 10px">0 ~ 1，默认 0.1</span>
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="ruleForm.status" style="width: 100%">
            <el-option label="启用" value="启用" />
            <el-option label="停用" value="停用" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="ruleDialog = false">取消</el-button>
        <el-button type="primary" :loading="savingRule" @click="saveRule">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Refresh, Search } from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import SdStateView from '@/components/SdStateView.vue'
import { http, type PageResult } from '@/utils/request'
import { useUserStore } from '@/stores/user'

const RULE_TYPES = ['完整性', '唯一性', '有效性', '一致性', '及时性', '波动性']

const user = useUserStore()
const loading = ref(false)
const error = ref('')
const tab = ref('board')
const days = ref(7)
const overview = ref<any>(null)
const batches = ref<any[]>([])
const batchTotal = ref(0)
const rules = ref<any[]>([])
const ruleDemandId = ref('')
const acting = ref('')
const batchDrawer = ref(false)
const currentBatch = ref<any>(null)
const ruleDialog = ref(false)
const savingRule = ref(false)
const ruleForm = reactive<any>({
  ruleId: '',
  demandId: '',
  fieldName: '',
  ruleType: '完整性',
  ruleExpr: '',
  action: '告警',
  weight: 0.1,
  status: '启用'
})
const batchQuery = reactive({ page: 1, pageSize: 10, demandId: '', filter: '' })

const summary = computed(() => overview.value?.summary || {})

const trendBars = computed(() => {
  const list: any[] = overview.value?.trend || []
  const max = Math.max(1, ...list.map((i) => Number(i.total) || 0))
  return list.map((i) => {
    const total = Number(i.total) || 0
    const passed = Number(i.passed) || 0
    return {
      day: String(i.day),
      total,
      passed,
      avgScore: Number(i.avgScore || 0),
      height: Math.max(6, Math.round((total / max) * 100)),
      passPct: total === 0 ? 0 : Math.round((passed / total) * 100)
    }
  })
})

function isolateTag(status?: string) {
  if (status === '已隔离') return 'danger'
  if (status === '已放行') return 'success'
  return 'info'
}

async function loadOverview() {
  overview.value = await http.get('/quality/overview', { days: days.value })
}

async function loadBatches() {
  const data = await http.get<PageResult<any>>('/quality/batches', {
    page: batchQuery.page,
    pageSize: batchQuery.pageSize,
    demandId: batchQuery.demandId || undefined,
    filter: batchQuery.filter || undefined
  })
  batches.value = data.list
  batchTotal.value = data.total
}

async function loadRules() {
  rules.value = await http.get('/quality/rules', { demandId: ruleDemandId.value || undefined })
}

async function reloadAll() {
  loading.value = true
  error.value = ''
  try {
    await Promise.all([loadOverview(), loadBatches(), loadRules()])
  } catch (e: any) {
    error.value = e?.message || '质量数据加载失败'
  } finally {
    loading.value = false
  }
}

function searchBatches() {
  batchQuery.page = 1
  loadBatches()
}

function openBatch(row: any) {
  currentBatch.value = { ...row }
  batchDrawer.value = true
}

async function refreshBatchDetail(row: any, updated: any) {
  currentBatch.value = { ...updated }
  const idx = batches.value.findIndex((b) => b.batchNo === row.batchNo && b.demandId === row.demandId)
  if (idx >= 0) batches.value[idx] = { ...batches.value[idx], ...updated }
  await loadOverview()
}

async function recompute(row: any) {
  acting.value = row.batchNo
  try {
    const data = await http.post<any>('/quality/batches/recompute', { demandId: row.demandId, batchNo: row.batchNo })
    ElMessage.success(`复算完成：得分 ${data.score}`)
    await refreshBatchDetail(row, data)
  } finally {
    acting.value = ''
  }
}

async function isolate(row: any, action: 'isolate' | 'release' | 'reset') {
  const label = action === 'isolate' ? '隔离' : action === 'release' ? '放行' : '恢复正常'
  try {
    await ElMessageBox.confirm(`确认将批次 ${row.batchNo} 执行「${label}」？`, '批次处置', { type: 'warning' })
  } catch {
    return
  }
  const data = await http.post<any>('/quality/batches/isolate', { demandId: row.demandId, batchNo: row.batchNo, action })
  ElMessage.success(`批次已${label}`)
  await refreshBatchDetail(row, data)
}

function openRuleDialog(row?: any) {
  Object.assign(ruleForm, {
    ruleId: row?.ruleId || '',
    demandId: row?.demandId || '',
    fieldName: row?.fieldName || '',
    ruleType: row?.ruleType || '完整性',
    ruleExpr: row?.ruleExpr || '',
    action: row?.action || '告警',
    weight: row?.weight != null ? Number(row.weight) : 0.1,
    status: row?.status || '启用'
  })
  ruleDialog.value = true
}

async function saveRule() {
  if (!ruleForm.ruleType) {
    ElMessage.warning('请选择规则类型')
    return
  }
  savingRule.value = true
  try {
    const payload = {
      demandId: ruleForm.demandId || null,
      fieldName: ruleForm.fieldName || null,
      ruleType: ruleForm.ruleType,
      ruleExpr: ruleForm.ruleExpr || null,
      action: ruleForm.action,
      weight: ruleForm.weight,
      status: ruleForm.status
    }
    if (ruleForm.ruleId) {
      await http.put(`/quality/rules/${ruleForm.ruleId}`, payload)
    } else {
      await http.post('/quality/rules', payload)
    }
    ElMessage.success('质量规则已保存')
    ruleDialog.value = false
    await loadRules()
  } finally {
    savingRule.value = false
  }
}

async function toggleRule(row: any) {
  await http.post(`/quality/rules/${row.ruleId}/toggle`, undefined, { enabled: row.status !== '启用' })
  ElMessage.success(row.status === '启用' ? '规则已停用' : '规则已启用')
  await loadRules()
}

async function deleteRule(row: any) {
  try {
    await ElMessageBox.confirm(`确认删除质量规则 ${row.ruleId}？`, '删除确认', { type: 'warning' })
  } catch {
    return
  }
  await http.delete(`/quality/rules/${row.ruleId}`)
  ElMessage.success('规则已删除')
  await loadRules()
}

onMounted(reloadAll)
</script>

<style scoped>
.quality-tabs :deep(.el-tabs__header) {
  margin-bottom: 12px;
}
.card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-weight: 600;
}
.card-head .muted {
  font-weight: 400;
  font-size: 12px;
}
.metric-card[data-tone='blue'] {
  --tone-gradient: linear-gradient(135deg, #2563eb, #60a5fa);
}
.metric-card[data-tone='green'] {
  --tone-gradient: linear-gradient(135deg, #047857, #34d399);
}
.metric-card[data-tone='cyan'] {
  --tone-gradient: linear-gradient(135deg, #0891b2, #22d3ee);
}
.metric-card[data-tone='amber'] {
  --tone-gradient: linear-gradient(135deg, #b45309, #fbbf24);
}
.metric-card::before {
  background: var(--tone-gradient, var(--sdp-gradient-line));
}
.metric-card .value.danger {
  background: linear-gradient(135deg, #b91c1c, #f87171);
  -webkit-background-clip: text;
  background-clip: text;
}
.trend {
  display: flex;
  align-items: flex-end;
  gap: 10px;
  height: 218px;
  padding: 10px 6px 0;
  border-radius: 12px;
  background-image: linear-gradient(rgba(37, 99, 235, 0.07) 1px, transparent 1px);
  background-size: 100% 34px;
}
.trend-col {
  flex: 1;
  text-align: center;
  min-width: 0;
}
.trend-score {
  font-size: 11px;
  color: var(--sdp-muted);
  margin-bottom: 4px;
  font-variant-numeric: tabular-nums;
}
.trend-bar-wrap {
  height: 120px;
  display: flex;
  align-items: flex-end;
  justify-content: center;
}
.trend-bar {
  position: relative;
  width: 56%;
  min-height: 6px;
  border-radius: 6px 6px 3px 3px;
  background: linear-gradient(180deg, #fca5a5 0%, #ef4444 100%);
  box-shadow: 0 0 16px -6px rgba(239, 68, 68, 0.55);
  overflow: hidden;
  transition: height 0.35s ease;
}
.trend-pass {
  position: absolute;
  left: 0;
  right: 0;
  top: 0;
  background: linear-gradient(180deg, #6ee7b7 0%, #10b981 100%);
}
.trend-day {
  font-size: 11px;
  color: var(--sdp-muted);
  margin-top: 8px;
}
.trend-val {
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.score-good {
  color: #059669;
  font-weight: 600;
}
.score-bad {
  color: #dc2626;
  font-weight: 600;
}
.danger {
  color: #dc2626;
}
.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 12px;
}
.expand-box {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 28px;
  font-size: 12px;
  padding: 2px 8px;
}
.section-title {
  margin: 18px 0 10px;
  font-size: 14px;
  font-weight: 600;
}
.drawer-actions {
  margin-top: 18px;
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}
</style>
