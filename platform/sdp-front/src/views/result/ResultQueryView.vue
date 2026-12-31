<template>
  <div class="page">
    <SdPageHeader title="采集结果" subtitle="按需求结果表查询（1 需求 : N 结果表）· 实时脱敏 · keyset 分页 · MinIO 导出">
      <template #actions>
        <el-button v-if="user.isAdmin" :icon="Refresh" :loading="syncing" @click="syncTables">补建结果表</el-button>
        <el-button v-if="user.hasPerm('result:export')" :icon="Document" :disabled="!selected" @click="openExports">导出记录</el-button>
        <el-button
          v-if="user.hasPerm('result:export')"
          type="primary"
          :icon="Download"
          :disabled="!selected || !tableInfo?.built"
          :loading="exporting"
          @click="openExport"
        >
          导出 CSV
        </el-button>
      </template>
    </SdPageHeader>

    <div class="page-card">
      <div class="toolbar">
        <el-select v-model="query.key" filterable placeholder="选择需求结果表" style="width: 380px" @change="search">
          <el-option v-for="t in tables" :key="t.key" :label="tableLabel(t)" :value="t.key">
            <span>{{ t.displayName || t.demandName }}</span>
            <span class="muted" style="float: right">{{ t.built ? `${t.rowCount} 行` : '未建表' }}</span>
          </el-option>
        </el-select>
        <el-date-picker
          v-model="range"
          type="datetimerange"
          start-placeholder="开始时间"
          end-placeholder="结束时间"
          value-format="YYYY-MM-DD HH:mm:ss"
          style="width: 360px"
          @change="search"
        />
        <el-button :icon="Refresh" :loading="loading" @click="reload">刷新</el-button>
        <el-button :icon="SetUp" :disabled="!selected" @click="openMapping">字段映射</el-button>
        <el-select
          v-model="selectedFields"
          multiple
          filterable
          collapse-tags
          collapse-tags-tooltip
          :max-collapse-tags="1"
          placeholder="选择显示字段"
          style="width: 240px"
          :disabled="!columns.length"
          @change="scheduleSavePref"
        >
          <el-option v-for="c in columns" :key="fieldKey(c)" :label="ellipsisField(c.resultField)" :value="fieldKey(c)">
            <span :title="c.resultField">{{ ellipsisField(c.resultField) }}</span>
            <span v-if="c.bizMeaning" class="muted option-meaning">{{ c.bizMeaning }}</span>
          </el-option>
        </el-select>
        <el-button link type="primary" :disabled="!columns.length" @click="resetColumns">默认前 12 项</el-button>
        <span class="spacer" />
        <span class="muted">共 {{ total }} 条 · 已加载 {{ list.length }} 条</span>
      </div>

      <div v-if="tableInfo" class="table-bar">
        <div class="kv">
          <span class="label">物理结果表</span>
          <span class="mono">{{ tableInfo.tableName }}</span>
          <el-tag size="small" :type="tableInfo.built ? 'success' : 'info'" style="margin-left: 6px">
            {{ tableInfo.built ? '已建表' : '待建表' }}
          </el-tag>
        </div>
        <div v-if="tableInfo.tableKey" class="kv">
          <span class="label">结果子表</span>
          <span class="mono">{{ tableInfo.tableKey }}</span>
        </div>
        <div class="kv"><span class="label">需求</span>{{ tableInfo.demandName }}（{{ tableInfo.demandId }}）</div>
        <div class="kv"><span class="label">累计行数</span>{{ tableInfo.rowCount }}</div>
        <div class="kv"><span class="label">字段数</span>{{ tableInfo.columnCount }}</div>
        <div class="kv"><span class="label">最近采集</span>{{ tableInfo.lastCollectTime || '-' }}</div>
        <div class="kv"><span class="label">最近批次</span>{{ tableInfo.lastBatch || '-' }}</div>
      </div>

      <el-alert
        v-if="tableInfo?.isolatedBatchCount > 0"
        type="warning"
        :closable="false"
        show-icon
        class="isolate-tip"
        :title="`该需求有 ${tableInfo.isolatedBatchCount} 个批次已被质量治理隔离，查询、详情与导出已自动排除这些批次的数据；如需查看请在「质量治理 → 批次列表」放行。`"
      />

      <el-row v-if="quality" :gutter="12" class="quality-row">
        <el-col :xs="12" :sm="6">
          <div class="q-card">
            <div class="label">最近批次质量分</div>
            <div class="value" :class="quality.score >= 90 ? 'ok' : 'warn'">{{ quality.score }}</div>
            <div class="extra mono">{{ quality.batchNo }}</div>
          </div>
        </el-col>
        <el-col :xs="12" :sm="6">
          <div class="q-card">
            <div class="label">校验通过 / 失败</div>
            <div class="value">{{ quality.passCount }} / {{ quality.failCount }}</div>
            <div class="extra">总行数 {{ quality.totalCount }}</div>
          </div>
        </el-col>
        <el-col :xs="12" :sm="6">
          <div class="q-card">
            <div class="label">批次结论</div>
            <div class="value">
              <el-tag :type="quality.batchPassed ? 'success' : 'danger'" size="small">
                {{ quality.batchPassed ? '通过' : '未达标' }}
              </el-tag>
            </div>
            <div class="extra">{{ quality.checkTime }}</div>
          </div>
        </el-col>
        <el-col :xs="12" :sm="6">
          <div class="q-card">
            <div class="label">质量历史</div>
            <div class="value">{{ qualityHistory.length }}</div>
            <div class="extra">最近 20 个批次</div>
          </div>
        </el-col>
      </el-row>

      <SdStateView
        :loading="loading"
        :error="!!error"
        :error-text="error"
        :empty="!loading && !list.length && !!selected"
        empty-text="该结果表暂无采集数据；建表后可执行采集任务写入"
        @retry="reload"
      >
        <el-empty v-if="!selected" description="请选择需求结果表后查询采集结果" :image-size="90" />
        <template v-else>
          <el-table :data="list" stripe size="small">
            <el-table-column prop="resultId" label="result_id" width="110" />
            <el-table-column prop="batchNo" label="批次号" width="180">
              <template #default="{ row }"><span class="mono">{{ row.batchNo }}</span></template>
            </el-table-column>
            <el-table-column prop="collectTime" label="采集时间" width="160">
              <template #default="{ row }">{{ (row.collectTime || '').slice(0, 19) }}</template>
            </el-table-column>
            <el-table-column v-for="c in displayColumns" :key="c.column" min-width="140" show-overflow-tooltip>
              <template #header>
                <el-tooltip :content="c.resultField" placement="top" :disabled="!isFieldTruncated(c.resultField)">
                  <span>{{ columnLabel(c) }}</span>
                </el-tooltip>
              </template>
              <template #default="{ row }">{{ cell(row, c.resultField) }}</template>
            </el-table-column>
            <el-table-column prop="watermark" label="水位线" width="150">
              <template #default="{ row }"><span class="mono muted">{{ row.watermark || '-' }}</span></template>
            </el-table-column>
            <el-table-column label="状态" width="80">
              <template #default="{ row }">
                <el-tag size="small" type="success">{{ row.status || '有效' }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="90" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" @click.stop="openDetail(row)">详情</el-button>
              </template>
            </el-table-column>
          </el-table>
          <div v-if="columns.length" class="muted table-tip">
            共 {{ columns.length }} 个字段，表格展示已选 {{ displayColumns.length }} 个（默认前 {{ DEFAULT_COLUMN_LIMIT }} 个，可在上方「选择显示字段」中调整）；完整字段与来源见「字段映射」，全部取值见详情页。
          </div>
          <div class="more">
            <el-button v-if="list.length < total" :loading="loadingMore" @click="loadMore">加载更多</el-button>
            <span v-else class="muted">已到达末页</span>
          </div>
        </template>
      </SdStateView>
    </div>

    <el-drawer v-model="mappingDrawer" :title="`字段映射 · ${tableInfo?.displayName || tableInfo?.demandName || ''}`" size="760px">
      <SdStateView :loading="mappingLoading" :empty="!mappingLoading && !mappings.length" empty-text="该需求暂无字段映射">
        <el-table :data="mappings" size="small" border>
          <el-table-column label="结果字段" min-width="180">
            <template #default="{ row }">
              <el-tooltip v-if="isFieldTruncated(row.resultField)" :content="row.resultField" placement="top">
                <span>{{ ellipsisField(row.resultField) }}</span>
              </el-tooltip>
              <span v-else>{{ row.resultField }}</span>
            </template>
          </el-table-column>
          <el-table-column prop="column" label="物理列" width="150">
            <template #default="{ row }"><span class="mono">{{ row.column || '-' }}</span></template>
          </el-table-column>
          <el-table-column prop="sourceField" label="源字段" width="150" />
          <el-table-column prop="dataType" label="类型" width="90" />
          <el-table-column label="数据分级" width="100">
            <template #default="{ row }">
              <el-tag size="small" :type="levelTag(row.securityLevel)">{{ row.securityLevel || '未分级' }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="敏感类型" width="100">
            <template #default="{ row }">{{ row.sensitiveType || '-' }}</template>
          </el-table-column>
          <el-table-column label="必填" width="70" align="center">
            <template #default="{ row }">{{ row.required ? '是' : '否' }}</template>
          </el-table-column>
          <el-table-column prop="bizMeaning" label="业务含义" min-width="140" />
          <el-table-column prop="transformRule" label="转换规则" min-width="150" show-overflow-tooltip />
          <el-table-column prop="validateRule" label="校验规则" min-width="150" show-overflow-tooltip />
        </el-table>
      </SdStateView>
      <div class="muted drawer-tip">映射来自需求登记的字段清单（当前版本）；物理列按列名规则生成后回写到结果表；数据分级来自脱敏规则（机密字段入库加密，仅授权角色可见明文）。</div>
    </el-drawer>

    <el-drawer v-model="exportDrawer" title="导出记录" size="760px">
      <SdStateView :loading="exportLoading" :empty="!exportLoading && !exports.length" empty-text="暂无导出记录">
        <el-table :data="exports" size="small">
          <el-table-column prop="exportId" label="export_id" width="130" />
          <el-table-column prop="rowCount" label="行数" width="70" />
          <el-table-column prop="purpose" label="用途" width="100">
            <template #default="{ row }">{{ row.purpose || '-' }}</template>
          </el-table-column>
          <el-table-column prop="shareScope" label="共享范围" width="100">
            <template #default="{ row }">{{ row.shareScope || '-' }}</template>
          </el-table-column>
          <el-table-column label="出境" width="70">
            <template #default="{ row }">{{ row.crossBorder === 1 ? '是' : '否' }}</template>
          </el-table-column>
          <el-table-column label="最高分级" width="100">
            <template #default="{ row }">
              <el-tag v-if="row.maxLevel" size="small" :type="levelTag(row.maxLevel)">{{ row.maxLevel }}</el-tag>
              <span v-else class="muted">未分级</span>
            </template>
          </el-table-column>
          <el-table-column prop="status" label="状态" width="80">
            <template #default="{ row }">
              <el-tag size="small" :type="row.status === '成功' ? 'success' : row.status === '失败' ? 'danger' : 'info'">{{ row.status }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="createTime" label="创建时间" width="160" />
          <el-table-column label="操作" width="100">
            <template #default="{ row }">
              <el-button link type="primary" :disabled="row.status !== '成功'" @click="download(row)">下载</el-button>
            </template>
          </el-table-column>
        </el-table>
      </SdStateView>
      <div class="muted drawer-tip">导出文件存于 MinIO，下载链接为预签名地址（默认 30 分钟有效），到期可重新获取；每次导出均登记用途、共享范围与最高数据分级。</div>
    </el-drawer>

    <el-dialog v-model="exportDialog.visible" title="导出登记" width="540px">
      <el-alert
        type="info"
        :closable="false"
        show-icon
        class="dialog-tip"
        :title="`需求声明：允许用途 ${usageLimitText}；共享上限 ${tableInfo?.shareScope || '部门内'}；出境评估 ${tableInfo?.crossBorderStatus || '未评估'}`"
      />
      <el-form label-width="110px">
        <el-form-item label="导出用途" required>
          <el-select v-model="exportDialog.purpose" placeholder="选择本次导出用途" style="width: 100%">
            <el-option v-for="p in options.purposes" :key="p" :label="p" :value="p" />
          </el-select>
        </el-form-item>
        <el-form-item label="共享范围" required>
          <el-select v-model="exportDialog.shareScope" placeholder="选择本次共享范围" style="width: 100%">
            <el-option v-for="s in options.shareScopes" :key="s" :label="s" :value="s" />
          </el-select>
        </el-form-item>
        <el-form-item label="数据出境">
          <el-switch v-model="exportDialog.crossBorder" />
          <span class="muted switch-tip">本次导出是否涉及数据出境（需需求已声明出境且安全评估已通过）</span>
        </el-form-item>
      </el-form>
      <div class="muted dialog-foot">
        {{ range ? `时间范围：${range[0]} ~ ${range[1]}` : '时间范围：全部采集结果' }}；导出将记录审计日志并套用脱敏规则。
      </div>
      <template #footer>
        <el-button @click="exportDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="exporting" @click="doExport">确认导出</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Document, Download, Refresh, SetUp } from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import SdStateView from '@/components/SdStateView.vue'
import { http, type PageResult } from '@/utils/request'
import { ellipsisField, isFieldTruncated } from '@/utils/fieldText'
import { useUserStore } from '@/stores/user'

const route = useRoute()
const router = useRouter()
const user = useUserStore()

const tables = ref<any[]>([])
const range = ref<[string, string] | null>(null)
const loading = ref(false)
const loadingMore = ref(false)
const syncing = ref(false)
const error = ref('')
const list = ref<any[]>([])
const total = ref(0)
const quality = ref<any>(null)
const qualityHistory = ref<any[]>([])
const query = reactive({ key: (route.query.key as string) || '' })
const exporting = ref(false)
const exportDrawer = ref(false)
const exportLoading = ref(false)
const exports = ref<any[]>([])
const mappingDrawer = ref(false)
const mappingLoading = ref(false)
const mappings = ref<any[]>([])
const exportDialog = reactive({ visible: false, purpose: '', shareScope: '', crossBorder: false })
const options = reactive({
  purposes: ['内部分析', '报表统计', '模型训练', '对外服务', '二次交易'],
  shareScopes: ['仅本人', '部门内', '跨部门', '对外共享']
})
let optionsLoaded = false

/** 需求声明的允许用途（空 = 不限制） */
const usageLimitText = computed(() => {
  const list = tableInfo.value?.usageLimit || []
  return list.length ? list.join('、') : '不限制'
})

function levelTag(level?: string) {
  if (level === '公开') return 'success'
  if (level === '敏感') return 'warning'
  if (level === '机密') return 'danger'
  return 'info'
}

const selected = computed(() => tables.value.find((t) => t.key === query.key) || null)
const tableInfo = computed(() => selected.value)
const currentDemandId = computed(() => selected.value?.demandId || '')
const currentTableKey = computed(() => selected.value?.tableKey || '')
/** 结果表字段（来自需求映射建表结果） */
const columns = computed<any[]>(() => tableInfo.value?.columns || [])
/** 表格默认展示的字段数 */
const DEFAULT_COLUMN_LIMIT = 12
/** 已勾选展示的字段（存物理列名，回退结果字段名；表格仍按原字段顺序渲染） */
const selectedFields = ref<string[]>([])

function fieldKey(c: any) {
  return c.column || c.resultField
}

const displayColumns = computed(() => {
  const picked = new Set(selectedFields.value)
  return columns.value.filter((c) => picked.has(fieldKey(c)))
})

function resetColumns() {
  selectedFields.value = columns.value.slice(0, DEFAULT_COLUMN_LIMIT).map(fieldKey)
  savePref()
}

/** 读取当前用户在该结果表已保存的字段偏好（未保存过则保持默认前 12 项） */
async function loadColumnPref() {
  const demandId = currentDemandId.value
  if (!demandId || !columns.value.length) return
  const tableKey = currentTableKey.value
  try {
    const data = await http.get<any>('/results/columns/pref', {
      demandId,
      tableKey: tableKey || undefined
    })
    // 期间已切换结果表时丢弃过期响应
    if (demandId !== currentDemandId.value || tableKey !== currentTableKey.value) return
    if (!data?.saved || !Array.isArray(data.columns)) return
    // 列映射变更后已不存在的列直接剔除；全部失效时保持默认
    const valid = new Set(columns.value.map(fieldKey))
    const picked = data.columns.filter((k: string) => valid.has(k))
    if (picked.length) selectedFields.value = picked
  } catch {
    // 偏好读取失败时沿用默认前 12 项，不阻断查看
  }
}

/** 勾选变更后防抖保存，避免连续勾选/取消触发多次请求 */
let prefTimer: any = null
function scheduleSavePref() {
  if (!currentDemandId.value || !columns.value.length) return
  clearTimeout(prefTimer)
  prefTimer = setTimeout(() => {
    savePref()
  }, 400)
}

/** 保存当前选择（按用户 + 需求 + 结果子表落库，刷新或重新登录后恢复） */
async function savePref() {
  const demandId = currentDemandId.value
  if (!demandId || !columns.value.length) return
  try {
    await http.put('/results/columns/pref', {
      demandId,
      tableKey: currentTableKey.value || undefined,
      columns: selectedFields.value
    })
  } catch {
    // 保存失败不阻断查看；下次勾选会重新提交
  }
}

// 切换结果表或列集合变化时先回到默认前 12 项，再读取该用户已保存的偏好；
// 同一批列刷新时保留已选并剔除失效项
let columnSignature = ''
watch(columns, (list) => {
  const signature = list.map(fieldKey).join('|')
  if (signature === columnSignature) {
    const valid = new Set(list.map(fieldKey))
    selectedFields.value = selectedFields.value.filter((k) => valid.has(k))
    return
  }
  columnSignature = signature
  selectedFields.value = list.slice(0, DEFAULT_COLUMN_LIMIT).map(fieldKey)
  loadColumnPref()
}, { immediate: true })

function tableLabel(t: any) {
  return `${t.displayName || t.demandName}（${t.tableName}）`
}

/** 列头：结果字段名（列表超 32 字符省略，悬停显示全量） */
function columnLabel(c: any) {
  return ellipsisField(c.resultField)
}

function cell(row: any, field: string) {
  const v = row.data?.[field]
  if (v === null || v === undefined || v === '') return '-'
  return typeof v === 'object' ? JSON.stringify(v) : String(v)
}

/** LocalDateTime 后端要求 ISO（T 分隔），JDBC 返回多为空格分隔 */
function iso(v?: string) {
  return v ? String(v).replace(' ', 'T') : undefined
}

function makePlaceholder(demandId: string, tableKey: string) {
  const key = tableKey ? `${demandId}__${tableKey}` : demandId
  return { key, demandId, demandName: demandId, tableKey, built: false, rowCount: 0, columns: [] }
}

async function loadTables(selectDefault = false) {
  try {
    tables.value = await http.get<any[]>('/results/tables')
  } catch {
    tables.value = []
  }
  const routeDemandId = (route.query.demandId as string) || ''
  const routeTableKey = (route.query.tableKey as string) || ''
  if (selectDefault) {
    if (routeDemandId) {
      const candidates = tables.value.filter((t) => t.demandId === routeDemandId)
      let preferred: any = null
      if (routeTableKey) {
        preferred = candidates.find((t) => t.tableKey === routeTableKey)
        if (!preferred) preferred = makePlaceholder(routeDemandId, routeTableKey)
      } else {
        preferred =
          candidates.find((t) => t.built && t.rowCount > 0) ||
          candidates.find((t) => !t.tableKey) ||
          candidates[0] ||
          makePlaceholder(routeDemandId, '')
      }
      if (!tables.value.some((t) => t.key === preferred.key)) {
        tables.value = [...tables.value, preferred]
      }
      query.key = preferred.key
    } else if (typeof route.query.key === 'string' && route.query.key) {
      query.key = route.query.key
    } else if (!query.key && tables.value.length) {
      const preferred = tables.value.find((t) => t.built && t.rowCount > 0) || tables.value[0]
      query.key = preferred.key
    }
  } else if (query.key && !tables.value.some((t) => t.key === query.key) && routeDemandId) {
    const placeholder = makePlaceholder(routeDemandId, routeTableKey)
    if (placeholder.key === query.key) tables.value = [...tables.value, placeholder]
  }
}

async function load(reset = true) {
  if (!selected.value) {
    list.value = []
    total.value = 0
    quality.value = null
    qualityHistory.value = []
    return
  }
  if (reset) loading.value = true
  else loadingMore.value = true
  error.value = ''
  try {
    const last = reset ? null : list.value[list.value.length - 1]
    const data = await http.get<PageResult<any>>('/results', {
      demandId: currentDemandId.value,
      tableKey: currentTableKey.value || undefined,
      start: iso(range.value?.[0]),
      end: iso(range.value?.[1]),
      lastTime: last ? iso(last.collectTime) : undefined,
      lastId: last?.resultId,
      pageSize: 20
    })
    list.value = reset ? data.list : list.value.concat(data.list)
    total.value = data.total
    if (reset) {
      const raw = await http.get<any[]>('/results/quality', { demandId: currentDemandId.value })
      qualityHistory.value = raw || []
      quality.value = raw?.length ? normalizeQuality(raw[0]) : null
      // 首次查询会触发后端按规则建表/回填，刷新表清单拿到列与行数
      if (!tableInfo.value?.built) await loadTables()
    }
  } catch (e: any) {
    error.value = e?.message || '加载失败'
  } finally {
    loading.value = false
    loadingMore.value = false
  }
}

/** 质量接口返回 snake_case 列名，统一为页面使用的驼峰字段 */
function normalizeQuality(q: any) {
  const passed = q.batchPassed ?? q.batch_passed
  return {
    batchNo: q.batchNo ?? q.batch_no,
    totalCount: q.totalCount ?? q.total_count,
    passCount: q.passCount ?? q.pass_count,
    failCount: q.failCount ?? q.fail_count,
    score: Number(q.score ?? 0),
    batchPassed: passed === 1 || passed === true,
    checkTime: q.checkTime ?? q.check_time
  }
}

function reload() {
  load(true)
}

function search() {
  load(true)
}

function loadMore() {
  load(false)
}

function openDetail(row: any) {
  if (!currentDemandId.value || !row?.resultId) return
  router.push({
    path: `/results/${currentDemandId.value}/${row.resultId}`,
    query: currentTableKey.value ? { tableKey: currentTableKey.value } : undefined
  })
}

async function openMapping() {
  mappingDrawer.value = true
  mappingLoading.value = true
  try {
    mappings.value = await http.get<any[]>('/results/mapping', {
      demandId: currentDemandId.value,
      tableKey: currentTableKey.value || undefined
    })
  } catch (e: any) {
    mappings.value = []
  } finally {
    mappingLoading.value = false
  }
}

async function syncTables() {
  syncing.value = true
  try {
    const res = await http.post<any>('/results/tables/sync')
    ElMessage.success(`结果表同步完成：新建 ${res.created} 张，已存在 ${res.exists} 张`)
    await loadTables()
    if (!query.key || !tables.value.some((t) => t.key === query.key)) {
      query.key = tables.value.length ? tables.value[0].key : ''
    }
    if (selected.value) await load(true)
  } finally {
    syncing.value = false
  }
}

async function openExport() {
  if (!optionsLoaded) {
    try {
      const data = await http.get<any>('/compliance/usage/options')
      if (data?.purposes?.length) options.purposes = data.purposes
      if (data?.shareScopes?.length) options.shareScopes = data.shareScopes
      optionsLoaded = true
    } catch {
      // 枚举获取失败时使用内置默认值，后端仍会强校验
    }
  }
  const limit = tableInfo.value?.shareScope || '部门内'
  exportDialog.purpose = ''
  exportDialog.shareScope = options.shareScopes.includes(limit) ? limit : options.shareScopes[0]
  exportDialog.crossBorder = false
  exportDialog.visible = true
}

async function doExport() {
  if (!exportDialog.purpose || !exportDialog.shareScope) {
    ElMessage.warning('请先登记导出用途与共享范围')
    return
  }
  exporting.value = true
  try {
    const res = await http.post<any>('/results/export', {
      demandId: currentDemandId.value,
      tableKey: currentTableKey.value || undefined,
      start: iso(range.value?.[0]),
      end: iso(range.value?.[1]),
      purpose: exportDialog.purpose,
      shareScope: exportDialog.shareScope,
      crossBorder: exportDialog.crossBorder
    })
    exportDialog.visible = false
    if (res.url) {
      window.open(res.url, '_blank')
      ElMessage.success(
        `已生成导出文件（${res.rowCount} 行）`
          + (res.excludedIsolatedBatches > 0 ? `，已排除隔离批次 ${res.excludedIsolatedBatches} 个` : '')
          + '，链接 30 分钟内有效'
      )
    } else {
      ElMessage.warning('导出任务已提交，可在导出记录中查看')
    }
  } finally {
    exporting.value = false
  }
}

async function openExports() {
  exportDrawer.value = true
  exportLoading.value = true
  try {
    exports.value = await http.get('/results/exports', { demandId: currentDemandId.value })
  } finally {
    exportLoading.value = false
  }
}

async function download(row: any) {
  const res = await http.get<any>(`/results/exports/${row.exportId}/url`)
  window.open(res.url, '_blank')
}

onMounted(async () => {
  await loadTables(true)
  if (selected.value) load(true)
})
</script>

<style scoped>
.table-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 24px;
  padding: 10px 14px;
  margin-bottom: 12px;
  background: #f8fafc;
  border: 1px solid #eef2f7;
  border-radius: 8px;
  font-size: 13px;
}
.table-bar .kv .label {
  color: var(--sdp-muted);
  margin-right: 6px;
}
.quality-row {
  margin-bottom: 12px;
}
.isolate-tip {
  margin-bottom: 12px;
}
.q-card {
  background: #f8fafc;
  border: 1px solid #eef2f7;
  border-radius: 8px;
  padding: 12px 14px;
}
.q-card .label {
  font-size: 12px;
  color: var(--sdp-muted);
}
.q-card .value {
  font-size: 22px;
  font-weight: 600;
  margin-top: 4px;
}
.q-card .value.ok {
  color: #059669;
}
.q-card .value.warn {
  color: #d97706;
}
.q-card .extra {
  margin-top: 2px;
  font-size: 12px;
  color: var(--sdp-muted);
}
.table-tip {
  margin-top: 8px;
  font-size: 12px;
}
.option-meaning {
  float: right;
  margin-left: 12px;
}
.more {
  display: flex;
  justify-content: center;
  margin-top: 12px;
}
.drawer-tip {
  margin-top: 12px;
  font-size: 12px;
}
.dialog-tip {
  margin-bottom: 14px;
}
.switch-tip {
  margin-left: 8px;
  font-size: 12px;
}
.dialog-foot {
  font-size: 12px;
}
</style>
