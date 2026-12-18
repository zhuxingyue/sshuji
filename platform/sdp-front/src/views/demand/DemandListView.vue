<template>
  <div class="page">
    <SdPageHeader title="采集需求" subtitle="以 demand_id 为主线：需求登记 → 审核 → 关联数据源 → 建任务 → 采集结果">
      <template #actions>
        <el-button v-if="user.hasPerm('demand:create')" type="primary" :icon="Plus" @click="$router.push('/demands/create')">
          需求登记
        </el-button>
      </template>
    </SdPageHeader>

    <div class="page-card">
      <div class="toolbar">
        <el-select v-model="query.status" placeholder="全部状态" clearable style="width: 150px" @change="search">
          <el-option v-for="s in statuses" :key="s" :label="s" :value="s" />
        </el-select>
        <el-input v-model="query.keyword" placeholder="需求名称 / demand_id" clearable style="width: 250px" @keyup.enter="search" />
        <el-checkbox v-model="query.mine" @change="search">只看我的</el-checkbox>
        <el-button type="primary" :icon="Search" @click="search">查询</el-button>
        <el-button :icon="RefreshLeft" @click="reset">重置</el-button>
      </div>

      <SdStateView :loading="loading" :error="!!error" :error-text="error" :empty="!loading && !list.length" empty-text="暂无需求，点击右上角「需求登记」创建" @retry="load">
        <el-table :data="list" stripe>
          <el-table-column prop="demandId" label="demand_id" width="170">
            <template #default="{ row }">
              <el-link type="primary" class="mono" @click="$router.push(`/demands/${row.demandId}`)">{{ row.demandId }}</el-link>
            </template>
          </el-table-column>
          <el-table-column prop="demandName" label="需求名称" min-width="200" show-overflow-tooltip />
          <el-table-column prop="sourceId" label="数据源" width="160">
            <template #default="{ row }">
              <el-link v-if="row.sourceId && user.hasPerm('source:view')" class="mono" @click="$router.push(`/sources/${row.sourceId}`)">{{ row.sourceId }}</el-link>
              <span v-else-if="row.sourceId" class="mono">{{ row.sourceId }}</span>
              <span v-else class="muted">未关联</span>
            </template>
          </el-table-column>
          <el-table-column label="类型" width="120">
            <template #default="{ row }">
              <el-tag v-if="row.sourceType" size="small" :type="sourceTypeTag(row.sourceType)">{{ sourceTypeLabel(row.sourceType) }}</el-tag>
              <span v-else class="muted">-</span>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="100">
            <template #default="{ row }"><SdStatusTag :status="row.status" /></template>
          </el-table-column>
          <el-table-column label="技术映射" width="100">
            <template #default="{ row }">
              <el-tag
                v-if="['开发中', '采集中', '已完成'].includes(row.status) && row.mappingComplete === false"
                size="small"
                type="warning"
              >
                待补全
              </el-tag>
              <el-tag
                v-else-if="['开发中', '采集中', '已完成'].includes(row.status) && row.mappingComplete === true"
                size="small"
                type="success"
              >
                完整
              </el-tag>
              <span v-else class="muted">-</span>
            </template>
          </el-table-column>
          <el-table-column label="创建人" width="110" show-overflow-tooltip>
            <template #default="{ row }">{{ row.ownerName || row.ownerId || '-' }}</template>
          </el-table-column>
          <el-table-column prop="priority" label="优先级" width="80" />
          <el-table-column label="版本" width="70">
            <template #default="{ row }">v{{ row.version }}</template>
          </el-table-column>
          <el-table-column prop="createTime" label="创建时间" width="170" />
          <el-table-column label="操作" width="300" fixed="right">
            <template #default="{ row }">
              <!-- 审核：待审核显示，审核完成不显示 -->
              <el-button
                v-if="row.status === '待审核' && user.hasPerm('demand:audit')"
                link
                type="warning"
                @click="$router.push(`/demands/audit/${row.demandId}`)"
              >
                审核
              </el-button>
              <!-- 编辑：待审核 / 已驳回 / 审核通过未关联数据源（开发中）显示，提交后重新审核 -->
              <el-button
                v-if="user.hasPerm('demand:edit') && user.canOperateOwner(row.ownerId) && ['待审核', '已驳回', '开发中'].includes(row.status)"
                link
                type="primary"
                @click="$router.push(`/demands/${row.demandId}/change`)"
              >
                编辑
              </el-button>
              <!-- 关联数据源：审核通过且未关联数据源（开发中）显示 -->
              <el-button
                v-if="row.status === '开发中' && !row.sourceId && user.hasPerm('source:manage')"
                link
                type="primary"
                @click="openBindSource(row)"
              >
                关联数据源
              </el-button>
              <!-- 数据源：已关联数据源显示 -->
              <el-button
                v-if="row.sourceId && user.hasPerm('source:view')"
                link
                type="primary"
                @click="$router.push(`/sources/${row.sourceId}`)"
              >
                数据源
              </el-button>
              <!-- 补全技术映射：审核通过后且映射不完整，由执行者补全源字段（不重新审核） -->
              <el-button
                v-if="row.mappingComplete === false && ['开发中', '采集中', '已完成'].includes(row.status) && user.hasPerm('demand:mapping_edit')"
                link
                type="warning"
                @click="$router.push(`/demands/${row.demandId}?mapping=1`)"
              >
                补全映射
              </el-button>
              <!-- 建任务：已关联数据源且未关联任务（采集中）显示 -->
              <el-button
                v-if="row.status === '采集中' && row.sourceId && !hasJob(row) && user.hasPerm('job:config')"
                link
                type="primary"
                :disabled="row.mappingComplete === false"
                :title="row.mappingComplete === false ? '技术映射待补全，请先补全源字段/默认值' : ''"
                @click="$router.push(`/jobs/create?demandId=${row.demandId}`)"
              >
                建任务
              </el-button>
              <!-- 任务：已关联任务显示 -->
              <el-button v-if="hasJob(row) && user.hasPerm('job:view')" link type="primary" @click="openJob(row)">
                任务
              </el-button>
              <!-- 变更：已关联数据源或任务显示，不重新审核 -->
              <el-button
                v-if="user.hasPerm('demand:change') && row.status !== '已归档' && (row.sourceId || hasJob(row))"
                link
                type="primary"
                @click="openChange(row)"
              >
                变更
              </el-button>
              <!-- 归档：已完成显示 -->
              <el-button
                v-if="user.hasPerm('demand:archive') && row.status === '已完成'"
                link
                type="danger"
                @click="archive(row)"
              >
                归档
              </el-button>
            </template>
          </el-table-column>
        </el-table>
        <div class="pager">
          <el-pagination
            v-model:current-page="query.page"
            v-model:page-size="query.pageSize"
            :total="total"
            :page-sizes="[10, 20, 50]"
            layout="total, sizes, prev, pager, next"
            @change="load"
          />
        </div>
      </SdStateView>
    </div>

    <SdDemandChangeDialog v-model="changeDialog.visible" :demand="changeDialog.demand" @saved="load" />
    <SdDemandSourceDialog v-model="sourceDialog.visible" :demand="sourceDialog.demand" @saved="load" />
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, RefreshLeft, Search } from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import SdStateView from '@/components/SdStateView.vue'
import SdStatusTag from '@/components/SdStatusTag.vue'
import SdDemandChangeDialog from '@/components/SdDemandChangeDialog.vue'
import SdDemandSourceDialog from '@/components/SdDemandSourceDialog.vue'
import { http, type PageResult } from '@/utils/request'
import { sourceTypeLabel, sourceTypeTag } from '@/utils/sourceType'
import { useUserStore } from '@/stores/user'

const router = useRouter()
const user = useUserStore()
const loading = ref(false)
const error = ref('')
const list = ref<any[]>([])
const total = ref(0)
const statuses = ref<string[]>([])
const query = reactive({ page: 1, pageSize: 10, status: '', keyword: '', mine: false })
const changeDialog = reactive<{ visible: boolean; demand: any }>({ visible: false, demand: null })
const sourceDialog = reactive<{ visible: boolean; demand: any }>({ visible: false, demand: null })

function hasJob(row: any) {
  return !!(row.jobId || (row.jobCount || 0) > 0)
}

function openJob(row: any) {
  if (row.jobId) {
    router.push(`/jobs/${row.jobId}`)
  } else {
    router.push({ path: '/jobs', query: { demandId: row.demandId } })
  }
}

function openChange(row: any) {
  changeDialog.demand = row
  changeDialog.visible = true
}

function openBindSource(row: any) {
  sourceDialog.demand = row
  sourceDialog.visible = true
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const data = await http.get<PageResult<any>>('/demands', {
      page: query.page,
      pageSize: query.pageSize,
      status: query.status || undefined,
      keyword: query.keyword || undefined,
      mine: query.mine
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

function reset() {
  query.status = ''
  query.keyword = ''
  query.mine = false
  search()
}

async function archive(row: any) {
  await ElMessageBox.confirm(`确认归档需求「${row.demandName}」？归档后不可再变更或采集。`, '归档确认', { type: 'warning' })
  await http.post(`/demands/${row.demandId}/archive`)
  ElMessage.success('已归档')
  load()
}

onMounted(async () => {
  try {
    statuses.value = await http.get('/demands/statuses')
  } catch {
    statuses.value = ['待审核', '已驳回', '开发中', '采集中', '已完成', '已归档']
  }
  load()
})
</script>

<style scoped>
.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 12px;
}
</style>
