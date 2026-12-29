<template>
  <div class="page">
    <SdPageHeader title="任务调度" subtitle="Quartz 集群调度 · 失败重试 · 水位线增量 · DAG 依赖">
      <template #actions>
        <el-button v-if="user.hasPerm('job:config')" type="primary" :icon="Plus" @click="$router.push('/jobs/create')">任务配置</el-button>
      </template>
    </SdPageHeader>

    <div class="page-card">
      <div class="toolbar">
        <el-select v-model="query.status" placeholder="全部状态" clearable style="width: 130px" @change="search">
          <el-option label="启用" value="启用" />
          <el-option label="停用" value="停用" />
        </el-select>
        <el-input v-model="query.demandId" placeholder="demand_id" clearable style="width: 190px" @keyup.enter="search" />
        <el-input v-model="query.keyword" placeholder="任务名称 / job_id" clearable style="width: 220px" @keyup.enter="search" />
        <el-button type="primary" :icon="Search" @click="search">查询</el-button>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>

      <SdStateView :loading="loading" :error="!!error" :error-text="error" :empty="!loading && !list.length" empty-text="暂无任务；需求审核通过后可创建采集任务" @retry="load">
        <el-table :data="list" stripe>
          <el-table-column prop="jobId" label="job_id" width="160">
            <template #default="{ row }">
              <el-link type="primary" class="mono" @click="$router.push(`/jobs/${row.jobId}`)">{{ row.jobId }}</el-link>
            </template>
          </el-table-column>
          <el-table-column prop="jobName" label="任务名称" min-width="180" show-overflow-tooltip />
          <el-table-column prop="demandId" label="demand_id" width="165">
            <template #default="{ row }">
              <el-link class="mono" @click="$router.push(`/demands/${row.demandId}`)">{{ row.demandId }}</el-link>
            </template>
          </el-table-column>
          <el-table-column label="数据源" width="140" show-overflow-tooltip>
            <template #default="{ row }">
              <el-tag v-if="row.sourceKey" size="small" :type="row.sourceKey === 'default' ? 'info' : 'primary'">
                {{ row.sourceKey }}
              </el-tag>
              <span v-if="row.sourceId" class="mono muted" style="margin-left: 6px">{{ row.sourceId }}</span>
              <span v-if="!row.sourceKey && !row.sourceId" class="muted">-</span>
            </template>
          </el-table-column>
          <el-table-column label="创建人" width="110" show-overflow-tooltip>
            <template #default="{ row }">{{ row.ownerName || row.ownerId || '-' }}</template>
          </el-table-column>
          <el-table-column prop="cronExpr" label="Cron" width="140">
            <template #default="{ row }"><span class="mono">{{ row.cronExpr }}</span></template>
          </el-table-column>
          <el-table-column label="状态" width="85">
            <template #default="{ row }"><SdStatusTag :status="row.jobStatus" type="job" /></template>
          </el-table-column>
          <el-table-column label="最近执行" width="100">
            <template #default="{ row }"><SdStatusTag :status="row.lastExecStatus" type="exec" /></template>
          </el-table-column>
          <el-table-column prop="lastExecTime" label="最近执行时间" width="170" />
          <el-table-column label="操作" width="220" fixed="right">
            <template #default="{ row }">
              <el-button v-if="canRun(row)" link :loading="running === row.jobId" @click="run(row)">执行</el-button>
              <el-button v-if="canOperate(row)" link @click="$router.push(`/jobs/${row.jobId}/edit`)">编辑</el-button>
              <el-button
                v-if="canOperate(row)"
                link
                :type="row.jobStatus === '启用' ? 'warning' : 'success'"
                @click="toggle(row)"
              >
                {{ row.jobStatus === '启用' ? '停用' : '启用' }}
              </el-button>
              <el-button v-if="canOperate(row)" link type="danger" @click="remove(row)">删除</el-button>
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
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Refresh, Search } from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import SdStateView from '@/components/SdStateView.vue'
import SdStatusTag from '@/components/SdStatusTag.vue'
import { http, type PageResult } from '@/utils/request'
import { useUserStore } from '@/stores/user'

const user = useUserStore()
const route = useRoute()
const loading = ref(false)
const error = ref('')
const list = ref<any[]>([])
const total = ref(0)
const running = ref('')
const query = reactive({
  page: 1,
  pageSize: 10,
  status: '',
  keyword: '',
  demandId: (route.query.demandId as string) || ''
})

// 从需求列表「查看任务」跳转过来时，按路由上的 demandId 自动筛选
watch(
  () => route.query.demandId,
  (v) => {
    query.demandId = (v as string) || ''
    query.page = 1
    load()
  }
)

async function load() {
  loading.value = true
  error.value = ''
  try {
    const data = await http.get<PageResult<any>>('/jobs', {
      page: query.page,
      pageSize: query.pageSize,
      status: query.status || undefined,
      keyword: query.keyword || undefined,
      demandId: query.demandId || undefined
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

/** 任务调度操作（编辑/启停/删除）仅本人创建的任务或管理者 */
function canOperate(row: any) {
  return user.hasPerm('job:config') && user.canOperateOwner(row.ownerId)
}

/** 手动执行同样仅限本人创建的任务或管理者 */
function canRun(row: any) {
  return user.hasPerm('job:run') && user.canOperateOwner(row.ownerId)
}

async function run(row: any) {
  running.value = row.jobId
  try {
    await http.post(`/jobs/${row.jobId}/run`)
    ElMessage.success('已触发执行，可在详情查看执行日志')
    setTimeout(load, 1500)
  } finally {
    running.value = ''
  }
}

async function toggle(row: any) {
  const enable = row.jobStatus !== '启用'
  await http.post(`/jobs/${row.jobId}/toggle`, null, { enabled: enable })
  ElMessage.success(enable ? '已启用' : '已停用')
  load()
}

async function remove(row: any) {
  await ElMessageBox.confirm(`确认删除任务「${row.jobName}」？`, '删除确认', { type: 'warning' })
  await http.delete(`/jobs/${row.jobId}`)
  ElMessage.success('已删除')
  load()
}

onMounted(load)
</script>

<style scoped>
.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 12px;
}
</style>
