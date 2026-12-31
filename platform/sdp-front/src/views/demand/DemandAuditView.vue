<template>
  <div class="page">
    <SdPageHeader title="需求审核" :subtitle="demandId" back>
      <template #tag>
        <SdStatusTag v-if="demand" :status="demand.status" />
      </template>
    </SdPageHeader>

    <SdStateView :loading="loading" :error="!!error" :error-text="error" :forbidden="forbidden" @retry="load">
      <el-row v-if="detail" :gutter="12">
        <el-col :xs="24" :md="14">
          <el-card shadow="never" header="需求快照（只读）">
            <el-descriptions :column="2" border size="small">
              <el-descriptions-item label="需求名称" :span="2">{{ demand.demandName }}</el-descriptions-item>
              <el-descriptions-item label="demand_id"><span class="mono">{{ demand.demandId }}</span></el-descriptions-item>
              <el-descriptions-item label="数据源">
                <template v-if="demand.sourceId">
                  <span class="mono">{{ demand.sourceId }}</span>（{{ sourceTypeLabel(demand.sourceType) }}）
                </template>
                <span v-else class="muted">未关联（选填）</span>
              </el-descriptions-item>
              <el-descriptions-item label="优先级">P{{ demand.priority }}</el-descriptions-item>
              <el-descriptions-item label="提交人">{{ demand.ownerId }}</el-descriptions-item>
              <el-descriptions-item label="版本">v{{ demand.version }}</el-descriptions-item>
              <el-descriptions-item label="提交时间">{{ demand.updateTime }}</el-descriptions-item>
              <el-descriptions-item label="需求说明" :span="2">{{ demand.remark || '-' }}</el-descriptions-item>
              <el-descriptions-item label="采集参数" :span="2">
                <pre class="json">{{ pretty(demand.sourceConfig) }}</pre>
              </el-descriptions-item>
            </el-descriptions>

            <el-divider content-position="left">字段清单</el-divider>
            <el-table :data="detail.mappings" size="small" border empty-text="无字段映射">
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
                  <span v-else class="muted">-</span>
                </template>
              </el-table-column>
              <el-table-column prop="dataType" label="类型" width="90" />
              <el-table-column prop="validateRule" label="校验规则" min-width="150" />
              <el-table-column label="必填" width="60" align="center">
                <template #default="{ row }">{{ row.isRequired === 1 ? '是' : '否' }}</template>
              </el-table-column>
            </el-table>

            <template v-if="detail.pendingFieldAdd">
              <el-divider content-position="left">新增字段申请（待审核）</el-divider>
              <el-alert
                type="warning"
                :closable="false"
                show-icon
                :title="`结果表：${detail.pendingFieldAdd.tableKey || '默认表'}`"
                :description="`提交人：${detail.pendingFieldAdd.submitterId || '-'}，提交时间：${detail.pendingFieldAdd.submitTime || '-'}。审核通过后新增字段随采集生效；审核期间不影响当前采集执行。`"
              />
              <el-table :data="detail.pendingFieldAdd.fields" size="small" border style="margin-top: 10px">
                <el-table-column label="目标字段" min-width="180">
                  <template #default="{ row }">
                    <el-tooltip v-if="isFieldTruncated(row.resultField)" :content="row.resultField" placement="top">
                      <span>{{ ellipsisField(row.resultField) }}</span>
                    </el-tooltip>
                    <span v-else>{{ row.resultField }}</span>
                  </template>
                </el-table-column>
                <el-table-column label="源字段" width="130">
                  <template #default="{ row }">
                    <span v-if="row.sourceField">{{ row.sourceField }}</span>
                    <span v-else class="muted">-</span>
                  </template>
                </el-table-column>
                <el-table-column prop="dataType" label="类型" width="90" />
                <el-table-column prop="validateRule" label="校验规则" min-width="140" />
                <el-table-column label="必填" width="60" align="center">
                  <template #default="{ row }">{{ row.isRequired ? '是' : '否' }}</template>
                </el-table-column>
                <el-table-column prop="bizMeaning" label="业务含义" min-width="120" />
              </el-table>
            </template>
          </el-card>
        </el-col>

        <el-col :xs="24" :md="10">
          <el-card shadow="never" header="合规校验">
            <el-alert
              :type="demand.authBasis ? 'success' : 'error'"
              :title="demand.authBasis ? '授权依据已登记' : '授权依据缺失'"
              :description="demand.authBasis ? `依据：${demand.authBasis}` : '通过按钮已禁用，需提交人补充授权依据'"
              show-icon
              :closable="false"
            />
            <el-alert
              v-if="detail.mappings?.length"
              type="success"
              title="字段映射完整"
              :description="`共 ${detail.mappings.length} 个字段映射`"
              show-icon
              :closable="false"
              style="margin-top: 10px"
            />
            <el-alert
              v-else
              type="error"
              title="缺少字段映射"
              description="通过前需补齐字段清单"
              show-icon
              :closable="false"
              style="margin-top: 10px"
            />
          </el-card>

          <el-card shadow="never" header="审核操作" style="margin-top: 12px">
            <el-form label-position="top">
              <el-form-item :label="action === '驳回' ? '驳回意见（必填）' : '审核意见'">
                <el-input v-model="opinion" type="textarea" :rows="3" maxlength="300" show-word-limit placeholder="请填写审核说明" />
              </el-form-item>
              <el-form-item v-if="isHighRisk">
                <el-checkbox v-model="highRiskConfirm">我已确认该需求涉及敏感数据，完成高危二次确认</el-checkbox>
              </el-form-item>
            </el-form>
            <div class="actions">
              <el-button
                type="success"
                :loading="submitting"
                :disabled="!demand.authBasis || !detail.mappings?.length || demand.status !== '待审核'"
                @click="decide('通过')"
              >
                审核通过
              </el-button>
              <el-button type="danger" plain :loading="submitting" :disabled="demand.status !== '待审核'" @click="decide('驳回')">
                驳回
              </el-button>
            </div>
          </el-card>

          <el-card shadow="never" header="流转记录" style="margin-top: 12px">
            <el-timeline v-if="detail.history?.length">
              <el-timeline-item v-for="h in detail.history" :key="h.historyId || h.version" :timestamp="h.createTime">
                {{ h.action }}：{{ h.fromStatus }} → {{ h.toStatus }}
              </el-timeline-item>
            </el-timeline>
            <el-empty v-else description="暂无记录" :image-size="50" />
          </el-card>
        </el-col>
      </el-row>
    </SdStateView>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import SdPageHeader from '@/components/SdPageHeader.vue'
import SdStateView from '@/components/SdStateView.vue'
import SdStatusTag from '@/components/SdStatusTag.vue'
import { http } from '@/utils/request'
import { sourceTypeLabel } from '@/utils/sourceType'
import { ellipsisField, isFieldTruncated } from '@/utils/fieldText'

const route = useRoute()
const router = useRouter()
const demandId = route.params.id as string
const loading = ref(false)
const error = ref('')
const forbidden = ref(false)
const detail = ref<any>(null)
const action = ref<'通过' | '驳回'>('通过')
const opinion = ref('')
const highRiskConfirm = ref(false)
const submitting = ref(false)

const demand = computed(() => detail.value?.demand)
const isHighRisk = computed(() => /敏感|个人|身份|手机/.test(demand.value?.remark || ''))

function pretty(v: any) {
  if (!v) return '-'
  try {
    return JSON.stringify(typeof v === 'string' ? JSON.parse(v) : v, null, 2)
  } catch {
    return String(v)
  }
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    detail.value = await http.get(`/demands/${demandId}`)
  } catch (e: any) {
    error.value = e?.message || '加载失败'
    if (e?.message?.includes('权限')) forbidden.value = true
  } finally {
    loading.value = false
  }
}

async function decide(act: '通过' | '驳回') {
  if (act === '驳回' && !opinion.value.trim()) {
    ElMessage.error('驳回必须填写意见')
    return
  }
  if (act === '通过' && isHighRisk.value && !highRiskConfirm.value) {
    ElMessage.error('涉及敏感数据，请先勾选高危二次确认')
    return
  }
  await ElMessageBox.confirm(
    `确认${act}需求「${demand.value.demandName}」？`,
    `${act}确认`,
    { type: act === '通过' ? 'success' : 'warning' }
  )
  submitting.value = true
  action.value = act
  try {
    await http.post(`/approvals/DEMAND/${demandId}`, {
      action: act,
      opinion: opinion.value,
      highRiskConfirm: highRiskConfirm.value
    })
    ElMessage.success(`已${act}`)
    router.replace(`/demands/${demandId}`)
  } finally {
    submitting.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.actions {
  display: flex;
  gap: 10px;
}
</style>
