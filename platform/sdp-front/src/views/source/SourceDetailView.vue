<template>
  <div class="page">
    <SdPageHeader :title="source?.sourceName || '数据源详情'" :subtitle="sourceId" back>
      <template #tag>
        <SdStatusTag v-if="source" :status="source.status" type="source" />
        <SdStatusTag v-if="source" :status="source.healthStatus || '未知'" type="source" />
      </template>
      <template #actions>
        <el-button
          v-if="source && user.hasPerm('source:manage') && user.canOperateOwner(source.ownerId)"
          :loading="robotsChecking"
          @click="checkRobots"
        >
          Robots 校验
        </el-button>
        <el-button
          v-if="source && user.hasPerm('source:manage') && user.canOperateOwner(source.ownerId)"
          :loading="testing"
          @click="probe"
        >
          测试连通性
        </el-button>
      </template>
    </SdPageHeader>

    <SdStateView :loading="loading" :error="!!error" :error-text="error" @retry="load">
      <el-row v-if="source" :gutter="12">
        <el-col :xs="24" :md="14">
          <el-card shadow="never" header="基础信息">
            <el-descriptions :column="2" border size="small">
              <el-descriptions-item label="source_id"><span class="mono">{{ source.sourceId }}</span></el-descriptions-item>
              <el-descriptions-item label="类型">{{ sourceTypeLabel(source.sourceType) }}</el-descriptions-item>
              <el-descriptions-item label="状态">{{ source.status }}</el-descriptions-item>
              <el-descriptions-item label="健康态">{{ source.healthStatus || '未知' }}</el-descriptions-item>
              <el-descriptions-item label="限流">{{ source.rateLimit }} 次/秒</el-descriptions-item>
              <el-descriptions-item label="最小间隔">{{ source.minInterval }} 秒</el-descriptions-item>
              <el-descriptions-item label="最近探测">{{ source.lastProbeTime || '-' }}</el-descriptions-item>
              <el-descriptions-item label="创建人">{{ source.ownerName || source.ownerId }}</el-descriptions-item>
              <el-descriptions-item label="凭证" :span="2">
                <template v-if="source.credentialSummary">
                  {{ source.credentialSummary.credentialName }}（{{ source.credentialSummary.authTypeLabel || source.credentialSummary.authType
                  }}<template v-if="source.credentialSummary.maskedAccount"> · {{ source.credentialSummary.maskedAccount }}</template>）
                </template>
                <template v-else-if="source.credentialRef"><span class="mono">{{ source.credentialRef }}</span></template>
                <template v-else>未绑定独立凭证（连接配置内联凭据）</template>
              </el-descriptions-item>
              <el-descriptions-item label="配置版本"><span class="mono">v{{ source.configVersion || 1 }}</span></el-descriptions-item>
              <el-descriptions-item label="创建时间" :span="2">{{ source.createTime }}</el-descriptions-item>
            </el-descriptions>
          </el-card>

          <el-card shadow="never" header="连接配置（凭据已脱敏）" style="margin-top: 12px">
            <pre class="json">{{ pretty(source.connConfig) }}</pre>
          </el-card>

          <el-card shadow="never" header="默认采集参数（default_config）" style="margin-top: 12px">
            <pre v-if="hasDefaultConfig" class="json">{{ pretty(source.defaultConfig) }}</pre>
            <div v-else class="muted">未配置默认采集参数；运行时按「连接 &lt; 凭证展开 &lt; 默认采集参数 &lt; 需求绑定」四层合并。</div>
          </el-card>

          <el-card shadow="never" header="Robots 遵从（FR-08）" style="margin-top: 12px">
            <el-descriptions :column="1" border size="small">
              <el-descriptions-item label="校验结果">
                <el-tag size="small" :type="robotsTag(robotsResult)">{{ robotsResult }}</el-tag>
              </el-descriptions-item>
              <el-descriptions-item label="robots.txt"><span class="mono">{{ source.robotsUrl || '-' }}</span></el-descriptions-item>
              <el-descriptions-item label="校验说明">{{ source.robotsDetail || '尚未校验' }}</el-descriptions-item>
              <el-descriptions-item label="最近校验">{{ source.robotsCheckedTime || '-' }}</el-descriptions-item>
            </el-descriptions>
            <div class="muted robots-tip">仅网页 / 接口类（API）数据源需校验；校验结果为「禁止」时采集任务会被拦截。</div>
          </el-card>
        </el-col>

        <el-col :xs="24" :md="10">
          <el-card shadow="never" header="探测记录">
            <el-table :data="probes" size="small" empty-text="暂无探测记录">
              <el-table-column prop="probeTime" label="时间" width="165" />
              <el-table-column label="结果" width="80">
                <template #default="{ row }">
                  <el-tag size="small" :type="row.status === '正常' ? 'success' : 'danger'">{{ row.status }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="latencyMs" label="耗时(ms)" width="90" />
              <el-table-column prop="message" label="说明" min-width="120" show-overflow-tooltip />
            </el-table>
          </el-card>
        </el-col>
      </el-row>
    </SdStateView>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import SdPageHeader from '@/components/SdPageHeader.vue'
import SdStateView from '@/components/SdStateView.vue'
import SdStatusTag from '@/components/SdStatusTag.vue'
import { http } from '@/utils/request'
import { sourceTypeLabel } from '@/utils/sourceType'
import { useUserStore } from '@/stores/user'

const route = useRoute()
const user = useUserStore()
const sourceId = route.params.id as string
const loading = ref(false)
const testing = ref(false)
const robotsChecking = ref(false)
const error = ref('')
const source = ref<any>(null)
const probes = ref<any[]>([])

/** FR-08 Robots 校验结果：仅网页/接口类（API）数据源需校验，其余视为「不适用」 */
const robotsResult = computed(() => {
  const stored = source.value?.robotsResult
  if (stored && stored !== '未校验') return stored
  return source.value?.sourceType === 'API' ? '未校验' : '不适用'
})

function robotsTag(result: string) {
  if (result === '允许') return 'success'
  if (result === '禁止') return 'danger'
  if (result === '未校验') return 'warning'
  return 'info'
}

function pretty(v: any) {
  if (!v) return '-'
  try {
    return JSON.stringify(typeof v === 'string' ? JSON.parse(v) : v, null, 2)
  } catch {
    return String(v)
  }
}

const hasDefaultConfig = computed(() => {
  const raw = source.value?.defaultConfig
  if (!raw) return false
  try {
    const cfg = typeof raw === 'string' ? JSON.parse(raw) : raw
    return !!cfg && typeof cfg === 'object' && Object.keys(cfg).length > 0
  } catch {
    return false
  }
})

async function load() {
  loading.value = true
  error.value = ''
  try {
    source.value = await http.get(`/sources/${sourceId}`)
    probes.value = await http.get(`/sources/${sourceId}/probes`)
  } catch (e: any) {
    error.value = e?.message || '加载失败'
  } finally {
    loading.value = false
  }
}

async function probe() {
  testing.value = true
  try {
    const res = await http.post<any>(`/sources/${sourceId}/test`)
    if (res.ok) ElMessage.success(`连通正常（${res.latencyMs}ms）`)
    else ElMessage.error(res.message || '连通性测试失败')
    load()
  } finally {
    testing.value = false
  }
}

async function checkRobots() {
  robotsChecking.value = true
  try {
    const res = await http.post<any>(`/sources/${sourceId}/robots-check`)
    if (res.result === '禁止') ElMessage.error(`Robots 禁止采集：${res.detail || ''}`)
    else if (res.result === '允许') ElMessage.success(`Robots 允许采集：${res.detail || ''}`)
    else ElMessage.warning(`${res.result}：${res.detail || ''}`)
    load()
  } finally {
    robotsChecking.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.robots-tip {
  margin-top: 8px;
  font-size: 12px;
}
</style>
