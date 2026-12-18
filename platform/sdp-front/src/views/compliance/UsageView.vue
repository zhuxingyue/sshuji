<template>
  <div class="page">
    <SdPageHeader title="用途与出境" subtitle="需求用途声明 · 共享范围上限 · 数据出境安全评估">
      <template #actions>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </template>
    </SdPageHeader>

    <el-alert
      type="info"
      :closable="false"
      show-icon
      class="tip"
      title="需求登记时声明允许用途、共享范围上限与是否涉及数据出境；结果导出必须登记用途与共享范围，超出声明范围或出境评估未通过的导出会被直接拦截（不引入导出审批流）。"
    />

    <div class="page-card">
      <div class="toolbar">
        <el-input
          v-model="keyword"
          placeholder="需求名称 / demand_id"
          clearable
          style="width: 280px"
          @keyup.enter="load"
        />
        <el-button type="primary" :icon="Search" @click="load">查询</el-button>
        <el-button @click="reset">重置</el-button>
        <span class="spacer" />
        <span class="muted">共 {{ list.length }} 条（最多展示最近 200 条）</span>
      </div>

      <SdStateView
        :loading="loading"
        :error="!!error"
        :error-text="error"
        :empty="!loading && !list.length"
        empty-text="暂无需求用途声明"
        @retry="load"
      >
        <el-table :data="list" stripe size="small">
          <el-table-column prop="demandId" label="demand_id" width="170">
            <template #default="{ row }">
              <el-link type="primary" class="mono" @click="$router.push(`/demands/${row.demandId}`)">{{ row.demandId }}</el-link>
            </template>
          </el-table-column>
          <el-table-column prop="demandName" label="需求名称" min-width="180" show-overflow-tooltip />
          <el-table-column prop="status" label="状态" width="90" />
          <el-table-column label="负责人" width="110" show-overflow-tooltip>
            <template #default="{ row }">{{ row.ownerName || row.ownerId || '-' }}</template>
          </el-table-column>
          <el-table-column prop="authBasis" label="授权依据" min-width="150" show-overflow-tooltip />
          <el-table-column label="允许用途" min-width="200">
            <template #default="{ row }">
              <template v-if="row.usageLimit?.length">
                <el-tag v-for="u in row.usageLimit" :key="u" size="small" effect="plain" class="tag-item">{{ u }}</el-tag>
              </template>
              <span v-else class="muted">不限制</span>
            </template>
          </el-table-column>
          <el-table-column prop="shareScope" label="共享上限" width="100" />
          <el-table-column label="涉及出境" width="90">
            <template #default="{ row }">
              <el-tag size="small" :type="row.crossBorder ? 'warning' : 'info'">{{ row.crossBorder ? '是' : '否' }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="出境评估" width="100">
            <template #default="{ row }">
              <el-tag size="small" :type="statusTag(row.crossBorderStatus)">{{ row.crossBorderStatus || '未评估' }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="crossBorderNote" label="评估结论" min-width="180" show-overflow-tooltip>
            <template #default="{ row }">{{ row.crossBorderNote || '-' }}</template>
          </el-table-column>
          <el-table-column prop="createTime" label="登记时间" width="165">
            <template #default="{ row }">{{ (row.createTime || '').replace('T', ' ').slice(0, 19) }}</template>
          </el-table-column>
          <el-table-column v-if="canManage" label="操作" width="110" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openReview(row)">出境评估</el-button>
            </template>
          </el-table-column>
        </el-table>
      </SdStateView>
    </div>

    <el-dialog v-model="dialog.visible" title="数据出境安全评估" width="520px">
      <el-form :model="dialog.form" label-width="100px">
        <el-form-item label="需求">
          <span>{{ dialog.form.demandName }}（{{ dialog.form.demandId }}）</span>
        </el-form-item>
        <el-form-item label="评估状态">
          <el-select v-model="dialog.form.status" style="width: 100%">
            <el-option v-for="s in statuses" :key="s" :label="s" :value="s" />
          </el-select>
        </el-form-item>
        <el-form-item label="结论与依据">
          <el-input
            v-model="dialog.form.note"
            type="textarea"
            :rows="3"
            maxlength="255"
            show-word-limit
            placeholder="填写评估结论、依据与有效期（选填）"
          />
        </el-form-item>
      </el-form>
      <el-alert
        type="warning"
        :closable="false"
        show-icon
        title="仅评估状态为「已通过」且需求已声明涉及出境时，才允许按出境方式导出结果。"
      />
      <template #footer>
        <el-button @click="dialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveReview">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Refresh, Search } from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import SdStateView from '@/components/SdStateView.vue'
import { http } from '@/utils/request'
import { useUserStore } from '@/stores/user'

const user = useUserStore()
const canManage = computed(() => user.hasPerm('compliance:manage'))

const loading = ref(false)
const saving = ref(false)
const error = ref('')
const keyword = ref('')
const list = ref<any[]>([])
const statuses = ref<string[]>(['未评估', '待评估', '已通过', '未通过'])
const dialog = reactive({
  visible: false,
  form: { demandId: '', demandName: '', status: '未评估', note: '' }
})

function statusTag(status?: string) {
  if (status === '已通过') return 'success'
  if (status === '未通过') return 'danger'
  if (status === '待评估') return 'warning'
  return 'info'
}

async function loadOptions() {
  try {
    const data = await http.get<any>('/compliance/usage/options')
    if (data?.crossBorderStatuses?.length) statuses.value = data.crossBorderStatuses
  } catch {
    // 枚举获取失败时使用内置默认值
  }
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    list.value = await http.get<any[]>('/compliance/usage', { keyword: keyword.value || undefined })
  } catch (e: any) {
    error.value = e?.message || '加载失败'
  } finally {
    loading.value = false
  }
}

function reset() {
  keyword.value = ''
  load()
}

function openReview(row: any) {
  dialog.form.demandId = row.demandId
  dialog.form.demandName = row.demandName
  dialog.form.status = row.crossBorderStatus || '未评估'
  dialog.form.note = row.crossBorderNote || ''
  dialog.visible = true
}

async function saveReview() {
  saving.value = true
  try {
    await http.put(`/compliance/usage/${dialog.form.demandId}/cross-border`, {
      status: dialog.form.status,
      note: dialog.form.note || null
    })
    ElMessage.success('出境评估结论已保存')
    dialog.visible = false
    load()
  } finally {
    saving.value = false
  }
}

onMounted(() => {
  loadOptions()
  load()
})
</script>

<style scoped>
.tip {
  margin-bottom: 12px;
}
.tag-item {
  margin: 0 4px 2px 0;
}
</style>
