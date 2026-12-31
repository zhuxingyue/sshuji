<template>
  <el-dialog
    :model-value="modelValue"
    :title="`AI 助手 · ${demandName || demandId || '需求'}`"
    width="980px"
    top="6vh"
    destroy-on-close
    @update:model-value="(v: boolean) => emit('update:modelValue', v)"
  >
    <el-alert
      type="info"
      :closable="false"
      show-icon
      title="AI 仅生成脚本与映射草稿，不自动执行、不自动提交；提交审批需人工二次确认，且不影响人工配置流程。"
      style="margin-bottom: 12px"
    />

    <div class="agent-toolbar">
      <div class="toolbar-left">
        <span class="muted">需求编号：<span class="mono">{{ demandId }}</span></span>
        <span v-if="result?.traceId" class="muted">
          traceId：<span class="mono">{{ result.traceId }}</span>
        </span>
      </div>
      <el-button type="primary" :icon="MagicStick" :loading="running" @click="runAgent">
        {{ result ? '重新生成' : '生成脚本与映射草稿' }}
      </el-button>
    </div>

    <el-alert v-if="errorMsg" type="error" :closable="false" show-icon :title="errorMsg" style="margin-bottom: 12px" />
    <el-alert
      v-if="result?.warning"
      type="warning"
      :closable="false"
      show-icon
      :title="`数据源样例拉取提醒：${result.warning}`"
      style="margin-bottom: 12px"
    />

    <div v-if="running" class="agent-running">
      <el-icon class="is-loading"><Loading /></el-icon>
      <span>AI 正在解析需求并生成脚本/映射草稿（通常数秒，最长约 2 分钟）…</span>
    </div>

    <template v-if="result && !running">
      <el-alert
        v-if="isNeedsElements"
        type="warning"
        :closable="false"
        show-icon
        title="缺少必要要素，AI 已停止生成（不臆造）："
        :description="missingText"
        style="margin-bottom: 12px"
      />
      <el-alert
        v-if="degradedText"
        type="warning"
        :closable="false"
        show-icon
        :title="degradedText"
        style="margin-bottom: 12px"
      />

      <!-- 需求要素 -->
      <section class="agent-section">
        <header class="section-head">
          <span class="section-title">需求要素</span>
          <div class="section-tags">
            <el-tag size="small" type="info">置信度 {{ confidenceText }}</el-tag>
            <el-tag v-if="elements?.generatedBy" size="small" type="info">生成方式 {{ elements.generatedBy }}</el-tag>
          </div>
        </header>
        <p v-if="elements?.summary" class="summary-text">{{ elements.summary }}</p>
        <div class="kv-grid">
          <div class="kv"><span class="k">数据源</span><span class="v mono">{{ elements?.sourceId || '-' }}</span></div>
          <div class="kv"><span class="k">接入类型</span><span class="v">{{ sourceTypeLabel(elements?.sourceType) }}</span></div>
          <div class="kv"><span class="k">结果表</span><span class="v mono">{{ elements?.resultTableName || '-' }}</span></div>
          <div class="kv"><span class="k">目标字段</span><span class="v">{{ (elements?.fields || []).join('、') || '-' }}</span></div>
        </div>
        <div v-if="schemaFields.length" class="schema-block">
          <div class="sub-title">源字段样例（已强制脱敏）</div>
          <el-table :data="schemaFields" size="small" border max-height="200">
            <el-table-column prop="name" label="源字段" width="160" />
            <el-table-column prop="dataType" label="类型" width="80" />
            <el-table-column prop="sample" label="脱敏样例" min-width="160" />
            <el-table-column prop="sensitiveType" label="敏感类型" width="110" />
            <el-table-column prop="securityLevel" label="安全等级" width="100" />
          </el-table>
        </div>
        <p v-else class="muted schema-empty">未获取到源字段样例（未关联数据源或数据源类型暂不支持样例拉取）</p>
      </section>

      <!-- 脚本草稿 -->
      <section v-if="scriptDraft" class="agent-section">
        <header class="section-head">
          <span class="section-title">脚本草稿</span>
          <div class="section-tags">
            <span class="mono muted">{{ scriptDraft.scriptId }}</span>
            <el-tag size="small" :type="statusTagType(scriptDraft.status)">{{ scriptDraft.status || '草稿' }}</el-tag>
            <el-tag size="small" type="info">{{ scriptDraft.language || 'python' }} · v{{ scriptDraft.version ?? 1 }}</el-tag>
            <el-tag v-if="scriptDraft.deduplicated" size="small" type="info">幂等复用</el-tag>
            <el-button
              type="warning"
              size="small"
              :loading="submittingType === 'ai_script'"
              :disabled="!canSubmitScript"
              @click="submitDraft('ai_script')"
            >
              确认提交脚本审批
            </el-button>
          </div>
        </header>
        <div v-if="scriptDraft.name" class="script-name">{{ scriptDraft.name }}</div>
        <pre class="code-block">{{ scriptDraft.content || '（未返回脚本内容）' }}</pre>
      </section>

      <!-- 字段映射草稿 -->
      <section v-if="mappingDraft" class="agent-section">
        <header class="section-head">
          <span class="section-title">字段映射草稿</span>
          <div class="section-tags">
            <span v-if="mappingDraft.draftId" class="mono muted">{{ mappingDraft.draftId }}</span>
            <el-tag size="small" :type="statusTagType(mappingDraft.status)">
              {{ mappingDraft.status || (mappingDraft.persisted ? '草稿' : '未落库') }}
            </el-tag>
            <el-tag size="small" :type="mappingDraft.persisted ? 'success' : 'danger'">
              {{ mappingDraft.persisted ? '已落草稿表' : '未落库' }}
            </el-tag>
            <el-tag v-if="mappingDraft.deduplicated" size="small" type="info">幂等复用</el-tag>
            <el-button
              type="warning"
              size="small"
              :loading="submittingType === 'ai_mapping'"
              :disabled="!canSubmitMapping"
              @click="submitDraft('ai_mapping')"
            >
              确认提交映射审批
            </el-button>
          </div>
        </header>
        <el-alert
          v-if="mappingIssues.length"
          type="warning"
          :closable="false"
          show-icon
          :title="`映射校验问题（${mappingIssues.length} 项）：${mappingIssues.join('；')}`"
          style="margin-bottom: 10px"
        />
        <el-alert
          v-if="mappingDraft.note"
          type="info"
          :closable="false"
          :title="mappingDraft.note"
          style="margin-bottom: 10px"
        />
        <el-table :data="mappingRows" size="small" border max-height="260" empty-text="暂无映射条目">
          <el-table-column label="目标字段" min-width="180">
            <template #default="{ row }">
              <el-tooltip v-if="isFieldTruncated(row.resultField)" :content="row.resultField" placement="top">
                <span>{{ ellipsisField(row.resultField) }}</span>
              </el-tooltip>
              <span v-else>{{ row.resultField }}</span>
            </template>
          </el-table-column>
          <el-table-column label="源字段" width="140">
            <template #default="{ row }">
              <span v-if="row.sourceField">{{ row.sourceField }}</span>
              <el-tag v-else size="small" type="danger">待确认</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="dataType" label="类型" width="80" />
          <el-table-column label="结果表 key" width="110">
            <template #default="{ row }">{{ row.tableKey || '默认表' }}</template>
          </el-table-column>
          <el-table-column label="转换规则" min-width="120">
            <template #default="{ row }">{{ row.transformRule || '-' }}</template>
          </el-table-column>
          <el-table-column label="校验规则" min-width="120">
            <template #default="{ row }">{{ row.validateRule || '-' }}</template>
          </el-table-column>
          <el-table-column label="默认值" width="100">
            <template #default="{ row }">{{ row.defaultValue || '-' }}</template>
          </el-table-column>
          <el-table-column label="低置信" width="80" align="center">
            <template #default="{ row }">
              <el-tag v-if="lowConfidenceSet.has(row.resultField)" size="small" type="warning">待确认</el-tag>
              <span v-else>-</span>
            </template>
          </el-table-column>
        </el-table>
      </section>
    </template>

    <template #footer>
      <div class="agent-footer">
        <el-button v-if="approvalVisible" link type="primary" @click="goApproval">去审批中心查看</el-button>
        <div>
          <el-button @click="emit('update:modelValue', false)">关闭</el-button>
          <el-button type="primary" :loading="running" @click="runAgent">
            {{ result ? '重新生成' : '生成草稿' }}
          </el-button>
        </div>
      </div>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Loading, MagicStick } from '@element-plus/icons-vue'
import { http } from '@/utils/request'
import { sourceTypeLabel } from '@/utils/sourceType'
import { ellipsisField, isFieldTruncated } from '@/utils/fieldText'

const props = defineProps<{ modelValue: boolean; demandId: string; demandName?: string }>()
const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  (e: 'submitted', payload: any): void
}>()

const router = useRouter()
const running = ref(false)
const result = ref<any>(null)
const errorMsg = ref('')
const submittingType = ref('')
const approvalVisible = ref(false)

const elements = computed<any>(() => result.value?.elements || null)
const scriptDraft = computed<any>(() => result.value?.drafts?.script || null)
const mappingDraft = computed<any>(() => result.value?.drafts?.mapping || null)
const schemaFields = computed<any[]>(() =>
  Array.isArray(elements.value?.schemaFields) ? elements.value.schemaFields : []
)
const mappingRows = computed<any[]>(() =>
  Array.isArray(mappingDraft.value?.normalized) ? mappingDraft.value.normalized : []
)
const mappingIssues = computed<string[]>(() =>
  Array.isArray(mappingDraft.value?.issues) ? mappingDraft.value.issues : []
)
const lowConfidenceSet = computed<Set<string>>(
  () => new Set(Array.isArray(mappingDraft.value?.lowConfidence) ? mappingDraft.value.lowConfidence : [])
)
const isNeedsElements = computed(() => result.value?.status === 'NEEDS_ELEMENTS')
const confidenceText = computed(() => {
  const c = Number(elements.value?.confidence)
  return Number.isFinite(c) ? `${Math.round(c * 100)}%` : '-'
})

const MISSING_LABEL: Record<string, string> = {
  sourceId: '关联数据源（sourceId）',
  sourceType: '数据源类型（sourceType）',
  resultTableName: '结果表名（resultTableName）'
}
const missingText = computed(() => {
  const list: string[] = Array.isArray(result.value?.requiredMissing) ? result.value.requiredMissing : []
  return list.length
    ? `请先补充：${list.map((x: string) => MISSING_LABEL[x] || x).join('、')}，补充后点击「重新生成」。`
    : '请先补充需求要素后重试。'
})
const degradedText = computed(() => {
  const d = result.value?.degraded
  if (!d) return ''
  if (d.quotaExceeded) return '今日 Token 配额已超限，本次降级为规则/模板模式，请人工仔细校对草稿内容。'
  if (d.modelFallback) return '本次由规则/模板降级生成（模型未启用或调用失败），请人工仔细校对草稿内容。'
  return ''
})
const canSubmitScript = computed(
  () =>
    submittingType.value === '' &&
    !!scriptDraft.value?.scriptId &&
    scriptDraft.value?.status === '草稿'
)
const canSubmitMapping = computed(
  () =>
    submittingType.value === '' &&
    !!mappingDraft.value?.persisted &&
    !!mappingDraft.value?.draftId &&
    mappingDraft.value?.status === '草稿'
)

function statusTagType(status?: string): 'info' | 'warning' | 'success' | 'danger' {
  if (status === '待审批') return 'warning'
  if (status === '已通过' || status === '已生效') return 'success'
  if (status === '已驳回') return 'danger'
  return 'info'
}

async function runAgent() {
  if (running.value) return
  running.value = true
  errorMsg.value = ''
  result.value = null
  approvalVisible.value = false
  try {
    result.value = await http.post<any>(
      '/agent/run',
      { demandId: props.demandId },
      undefined,
      { timeout: 120000 }
    )
  } catch (e: any) {
    errorMsg.value = `AI 生成失败：${e?.message || '服务暂不可用'}（不影响人工配置流程，可稍后重试）`
  } finally {
    running.value = false
  }
}

async function submitDraft(bizType: 'ai_script' | 'ai_mapping') {
  const draft = bizType === 'ai_script' ? scriptDraft.value : mappingDraft.value
  const bizId = bizType === 'ai_script' ? draft?.scriptId : draft?.draftId
  if (!bizId) return
  const label = bizType === 'ai_script' ? '采集脚本草稿' : '字段映射草稿'
  try {
    await ElMessageBox.confirm(
      `确认将${label}「${bizId}」提交人工审批？提交后进入审批中心待办，审批通过前不会生效，也不会自动执行。`,
      '高危操作二次确认',
      { type: 'warning', confirmButtonText: '确认提交审批', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  submittingType.value = bizType
  errorMsg.value = ''
  try {
    const res = await http.post<any>('/agent/submit', {
      bizType,
      bizId,
      confirmedByUser: true,
      traceId: result.value?.traceId
    })
    if (draft) draft.status = res?.status || '待审批'
    approvalVisible.value = true
    ElMessage.success(res?.deduplicated ? '该草稿已在审批中（幂等返回）' : '已提交审批中心待办，请等待人工审批')
    emit('submitted', { bizType, bizId, ...res })
  } catch (e: any) {
    errorMsg.value = `提交审批失败：${e?.message || '请稍后重试'}`
  } finally {
    submittingType.value = ''
  }
}

function goApproval() {
  emit('update:modelValue', false)
  router.push('/approvals')
}

watch(
  () => props.modelValue,
  (v) => {
    if (!v) return
    result.value = null
    errorMsg.value = ''
    approvalVisible.value = false
  }
)
</script>

<style scoped>
.agent-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
}

.toolbar-left {
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
  font-size: 12.5px;
}

.muted {
  color: var(--sdp-muted);
}

.mono {
  font-family: 'SFMono-Regular', Consolas, 'Liberation Mono', monospace;
  font-size: 12px;
}

.agent-running {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 22px 16px;
  border: 1px dashed var(--sdp-border);
  border-radius: var(--sdp-radius-sm);
  background: rgba(37, 99, 235, 0.04);
  color: var(--sdp-text-sub);
  font-size: 13px;
}

.agent-running .el-icon {
  font-size: 18px;
  color: var(--sdp-primary);
}

.agent-section {
  border: 1px solid rgba(15, 23, 42, 0.1);
  border-radius: 10px;
  padding: 12px 14px;
  margin-bottom: 12px;
  background: #fff;
  box-shadow: var(--sdp-shadow-1);
}

.agent-section:last-child {
  margin-bottom: 0;
}

.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}

.section-title {
  font-size: 14px;
  font-weight: 650;
  color: var(--sdp-text);
}

.section-tags {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.summary-text {
  margin: 0 0 8px;
  font-size: 13px;
  line-height: 1.7;
  color: var(--sdp-text-sub);
}

.kv-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 6px 18px;
}

.kv {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 6px 0;
  font-size: 13px;
}

.kv .k {
  flex: none;
  width: 64px;
  color: var(--sdp-muted);
}

.kv .v {
  flex: 1;
  min-width: 0;
  color: var(--sdp-text);
  word-break: break-all;
}

.sub-title {
  margin: 12px 0 6px;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--sdp-text-sub);
}

.schema-empty {
  margin: 10px 0 0;
  font-size: 12.5px;
}

.script-name {
  margin-bottom: 6px;
  font-size: 13px;
  font-weight: 600;
  color: var(--sdp-text);
}

.code-block {
  margin: 0;
  padding: 12px 14px;
  border-radius: 10px;
  background: #0b1220;
  color: #cbd5e1;
  font-family: 'SFMono-Regular', Consolas, 'Liberation Mono', monospace;
  font-size: 12px;
  line-height: 1.65;
  max-height: 240px;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-all;
}

.agent-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
</style>
