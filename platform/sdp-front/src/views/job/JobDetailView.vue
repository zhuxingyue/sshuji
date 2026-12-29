<template>
  <div class="page">
    <SdPageHeader :title="job?.jobName || '任务详情'" :subtitle="jobId" back>
      <template #tag>
        <SdStatusTag v-if="job" :status="job.jobStatus" type="job" />
        <SdStatusTag v-if="job" :status="job.lastExecStatus" type="exec" />
      </template>
      <template #actions>
        <el-button v-if="canRun" type="primary" :loading="running" @click="run">立即执行</el-button>
        <el-button v-if="canOperate" @click="$router.push(`/jobs/${jobId}/edit`)">编辑</el-button>
        <el-button v-if="canOperate" @click="toggle">{{ job?.jobStatus === '启用' ? '停用' : '启用' }}</el-button>
        <el-button v-if="user.hasPerm('result:view')" @click="$router.push(`/results?demandId=${job?.demandId}`)">查看结果</el-button>
        <el-button :loading="loading" @click="load">刷新</el-button>
      </template>
    </SdPageHeader>

    <SdStateView :loading="loading" :error="!!error" :error-text="error" @retry="load">
      <el-row v-if="detail" :gutter="12">
        <el-col :xs="24" :md="15">
          <el-card shadow="never" header="任务配置">
            <el-descriptions :column="2" border size="small">
              <el-descriptions-item label="job_id"><span class="mono">{{ job.jobId }}</span></el-descriptions-item>
              <el-descriptions-item label="demand_id">
                <el-link type="primary" class="mono" @click="$router.push(`/demands/${job.demandId}`)">{{ job.demandId }}</el-link>
              </el-descriptions-item>
              <el-descriptions-item label="数据源绑定">
                <template v-if="job.sourceKey || job.sourceId">
                  <el-tag v-if="job.sourceKey" size="small" :type="job.sourceKey === 'default' ? 'info' : 'primary'">
                    {{ job.sourceKey }}
                  </el-tag>
                  <span v-if="job.sourceId" class="mono" style="margin-left: 6px">{{ job.sourceId }}</span>
                </template>
                <span v-else class="muted">-</span>
              </el-descriptions-item>
              <el-descriptions-item label="创建人">{{ job.ownerName || job.ownerId }}</el-descriptions-item>
              <el-descriptions-item label="Cron"><span class="mono">{{ job.cronExpr }}</span></el-descriptions-item>
              <el-descriptions-item label="Quartz 已注册">{{ detail.scheduled ? '是' : '否' }}</el-descriptions-item>
              <el-descriptions-item label="超时">{{ job.timeout }} 秒</el-descriptions-item>
              <el-descriptions-item label="失败重试">{{ job.retryTimes }} 次 / {{ job.retryInterval }} 秒</el-descriptions-item>
              <el-descriptions-item label="并发上限">{{ job.concurrency }}</el-descriptions-item>
              <el-descriptions-item label="前置依赖">{{ job.dependsOn === '[]' ? '无' : job.dependsOn }}</el-descriptions-item>
              <el-descriptions-item label="最近状态"><SdStatusTag :status="job.lastExecStatus" type="exec" /></el-descriptions-item>
              <el-descriptions-item label="最近执行">{{ job.lastExecTime || '-' }}</el-descriptions-item>
              <el-descriptions-item v-if="detail.binding" label="绑定策略">
                <span class="muted">sourceKey={{ detail.binding.sourceKey }} · 有效表键前缀：{{ detail.binding.sourceKey === 'default' ? '无（默认表）' : detail.binding.sourceKey }}</span>
              </el-descriptions-item>
            </el-descriptions>
          </el-card>

          <el-card shadow="never" header="执行历史" style="margin-top: 12px">
            <el-table :data="logs" size="small" empty-text="暂无执行记录">
              <el-table-column prop="log_id" label="log_id" width="80" />
              <el-table-column label="来源" width="120">
                <template #default="{ row }">
                  <el-tag v-if="row.source_key" size="small" :type="row.source_key === 'default' ? 'info' : 'primary'">
                    {{ row.source_key }}
                  </el-tag>
                  <span v-else class="muted">-</span>
                </template>
              </el-table-column>
              <el-table-column prop="source_id" label="source_id" width="130">
                <template #default="{ row }"><span class="mono">{{ row.source_id || '-' }}</span></template>
              </el-table-column>
              <el-table-column prop="start_time" label="开始时间" width="170" />
              <el-table-column prop="duration" label="耗时(ms)" width="90" />
              <el-table-column prop="row_count" label="新增行" width="80" />
              <el-table-column label="状态" width="90">
                <template #default="{ row }"><SdStatusTag :status="row.exec_status" type="exec" /></template>
              </el-table-column>
              <el-table-column prop="trigger_type" label="触发" width="90" />
              <el-table-column prop="batch_no" label="批次号" min-width="200">
                <template #default="{ row }"><span class="mono">{{ row.batch_no }}</span></template>
              </el-table-column>
              <el-table-column label="错误" min-width="150">
                <template #default="{ row }">
                  <span v-if="row.error_msg" class="danger">{{ row.error_msg }}</span>
                  <span v-else class="muted">-</span>
                </template>
              </el-table-column>
            </el-table>
            <div class="pager">
              <el-pagination v-model:current-page="page" :page-size="10" :total="logTotal" layout="total, prev, pager, next" @change="loadLogs" />
            </div>
          </el-card>
        </el-col>

        <el-col :xs="24" :md="9">
          <el-card shadow="never" header="水位线（增量采集）">
            <el-table v-if="watermarks.length" :data="watermarks" size="small" border>
              <el-table-column label="结果表" width="130">
                <template #default="{ row }">
                  <span v-if="row.tableKey" class="mono">{{ row.tableKey }}</span>
                  <span v-else class="muted">默认</span>
                </template>
              </el-table-column>
              <el-table-column label="水位值" min-width="120">
                <template #default="{ row }"><span class="mono">{{ row.watermark }}</span></template>
              </el-table-column>
              <el-table-column label="最近批次" min-width="150">
                <template #default="{ row }"><span class="mono">{{ row.batchNo }}</span></template>
              </el-table-column>
              <el-table-column prop="updateTime" label="更新时间" width="165" />
            </el-table>
            <el-empty v-else description="尚未产生水位线（首次执行后生成）" :image-size="60" />
          </el-card>

          <el-card shadow="never" header="最近一次执行" style="margin-top: 12px">
            <el-descriptions v-if="detail.runtime?.latestLog" :column="1" border size="small">
              <el-descriptions-item label="批次"><span class="mono">{{ detail.runtime.latestLog.batch_no }}</span></el-descriptions-item>
              <el-descriptions-item label="状态"><SdStatusTag :status="detail.runtime.latestLog.exec_status" type="exec" /></el-descriptions-item>
              <el-descriptions-item label="行数">{{ detail.runtime.latestLog.row_count }}</el-descriptions-item>
              <el-descriptions-item label="开始">{{ detail.runtime.latestLog.start_time }}</el-descriptions-item>
              <el-descriptions-item v-if="detail.runtime.latestLog.source_key" label="来源">
                <el-tag size="small" :type="detail.runtime.latestLog.source_key === 'default' ? 'info' : 'primary'">
                  {{ detail.runtime.latestLog.source_key }}
                </el-tag>
                <span v-if="detail.runtime.latestLog.source_id" class="mono" style="margin-left: 6px">
                  {{ detail.runtime.latestLog.source_id }}
                </span>
              </el-descriptions-item>
            </el-descriptions>
            <el-empty v-else description="暂无执行" :image-size="60" />
            <el-divider content-position="left">trace_id</el-divider>
            <div class="mono muted">{{ detail.runtime?.latestLog?.trace_id || '-' }}</div>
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
import { useUserStore } from '@/stores/user'

const route = useRoute()
const user = useUserStore()
const jobId = route.params.id as string
const loading = ref(false)
const running = ref(false)
const error = ref('')
const detail = ref<any>(null)
const logs = ref<any[]>([])
const page = ref(1)
const logTotal = ref(0)

const job = computed(() => detail.value?.job)
const canOperate = computed(
  () => !!job.value && user.hasPerm('job:config') && user.canOperateOwner(job.value.ownerId)
)
const canRun = computed(
  () => !!job.value && user.hasPerm('job:run') && user.canOperateOwner(job.value.ownerId)
)
const watermarks = computed<any[]>(() => {
  const list = detail.value?.watermarks
  if (Array.isArray(list) && list.length) return list
  return detail.value?.watermark ? [detail.value.watermark] : []
})

async function load() {
  loading.value = true
  error.value = ''
  try {
    detail.value = await http.get(`/jobs/${jobId}`)
    await loadLogs()
  } catch (e: any) {
    error.value = e?.message || '加载失败'
  } finally {
    loading.value = false
  }
}

async function loadLogs() {
  const data = await http.get<any>(`/jobs/${jobId}/logs`, { page: page.value, pageSize: 10 })
  logs.value = data.list
  logTotal.value = data.total
}

async function run() {
  running.value = true
  try {
    const res = await http.post<any>(`/jobs/${jobId}/run`)
    ElMessage.success(`已触发执行（批次 ${res.batchNo}）`)
    setTimeout(load, 2000)
  } finally {
    running.value = false
  }
}

async function toggle() {
  const enable = detail.value.job.jobStatus !== '启用'
  await http.post(`/jobs/${jobId}/toggle`, null, { enabled: enable })
  ElMessage.success(enable ? '已启用' : '已停用')
  load()
}

onMounted(load)
</script>

<style scoped>
.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 10px;
}
.danger {
  color: #dc2626;
  font-size: 12px;
}
</style>
