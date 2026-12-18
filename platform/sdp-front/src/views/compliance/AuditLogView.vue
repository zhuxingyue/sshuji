<template>
  <div class="page">
    <SdPageHeader title="审计日志" subtitle="关键操作 100% 留痕 · 只读不可篡改 · 支持按模块与业务标识追溯">
      <template #actions>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </template>
    </SdPageHeader>

    <div class="page-card">
      <div class="toolbar">
        <el-select v-model="query.module" placeholder="全部模块" clearable style="width: 140px" @change="search">
          <el-option v-for="m in MODULES" :key="m.value" :label="m.label" :value="m.value" />
        </el-select>
        <el-input v-model="query.bizId" placeholder="业务标识（如 demand_id / job_id）" clearable style="width: 260px" @keyup.enter="search" />
        <el-input v-model="query.keyword" placeholder="关键字（动作 / 详情 / 用户）" clearable style="width: 240px" @keyup.enter="search" />
        <el-button type="primary" :icon="Search" @click="search">查询</el-button>
        <el-button @click="reset">重置</el-button>
      </div>

      <SdStateView
        :loading="loading"
        :error="!!error"
        :error-text="error"
        :empty="!loading && !list.length"
        empty-text="暂无审计记录"
        @retry="load"
      >
        <el-table :data="list" stripe size="small">
          <el-table-column prop="logId" label="log_id" width="95" />
          <el-table-column prop="opTime" label="操作时间" width="165" />
          <el-table-column label="操作人" width="130">
            <template #default="{ row }">
              {{ row.username || row.userId || '系统' }}
              <div v-if="row.username && row.userId" class="muted mono">{{ row.userId }}</div>
            </template>
          </el-table-column>
          <el-table-column label="模块" width="100">
            <template #default="{ row }">
              <el-tag size="small" effect="plain">{{ moduleLabel(row.module) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="action" label="动作" width="160">
            <template #default="{ row }"><span class="mono">{{ row.action }}</span></template>
          </el-table-column>
          <el-table-column prop="bizId" label="业务标识" width="180">
            <template #default="{ row }"><span class="mono muted">{{ row.bizId || '-' }}</span></template>
          </el-table-column>
          <el-table-column prop="detail" label="详情" min-width="260" show-overflow-tooltip />
          <el-table-column prop="ip" label="IP" width="130">
            <template #default="{ row }"><span class="mono muted">{{ row.ip || '-' }}</span></template>
          </el-table-column>
          <el-table-column prop="traceId" label="trace_id" width="170" show-overflow-tooltip>
            <template #default="{ row }"><span class="mono muted">{{ row.traceId || '-' }}</span></template>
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
import { onMounted, reactive, ref } from 'vue'
import { Refresh, Search } from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import SdStateView from '@/components/SdStateView.vue'
import { http, type PageResult } from '@/utils/request'

const MODULES = [
  { label: '需求', value: 'demand' },
  { label: '数据源', value: 'source' },
  { label: '任务', value: 'job' },
  { label: '结果', value: 'result' },
  { label: '审批', value: 'approval' },
  { label: '合规', value: 'compliance' },
  { label: '告警', value: 'alert' },
  { label: '系统', value: 'system' }
]

const loading = ref(false)
const error = ref('')
const list = ref<any[]>([])
const total = ref(0)
const query = reactive({ page: 1, pageSize: 20, module: '', bizId: '', keyword: '' })

function moduleLabel(m?: string) {
  if (!m) return '-'
  return MODULES.find((x) => x.value === m)?.label || m
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const data = await http.get<PageResult<any>>('/audits', {
      page: query.page,
      pageSize: query.pageSize,
      module: query.module || undefined,
      bizId: query.bizId || undefined,
      keyword: query.keyword || undefined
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
  query.module = ''
  query.bizId = ''
  query.keyword = ''
  search()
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
