<template>
  <div class="page">
    <SdPageHeader title="脚本工作台" subtitle="脚本编写 · 静态安全检查 · 沙箱试运行 · 审批生效后供 AI_SCRIPT 数据源执行">
      <template #tag>
        <el-tag v-if="runtimeInfo" size="small" :type="runtimeInfo.available ? 'success' : 'danger'" round>
          沙箱 {{ runtimeInfo.available ? '在线' : '不可用' }}
        </el-tag>
      </template>
      <template #actions>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
        <el-button v-if="canManage" type="primary" :icon="Plus" @click="openCreate">新建脚本</el-button>
      </template>
    </SdPageHeader>

    <div class="page-card">
      <div class="toolbar">
        <el-input
          v-model="query.keyword"
          placeholder="脚本名称 / script_id / 需求"
          clearable
          style="width: 260px"
          @keyup.enter="load"
        />
        <el-select v-model="query.status" placeholder="全部状态" clearable style="width: 140px" @change="load">
          <el-option v-for="s in STATUS_OPTIONS" :key="s" :label="s" :value="s" />
        </el-select>
        <el-button type="primary" :icon="Search" @click="load">查询</el-button>
        <span class="spacer" />
        <span v-if="runtimeInfo && !runtimeInfo.available" class="muted sandbox-warn">
          沙箱服务未就绪：可编辑与静态检查，试运行将在沙箱恢复后可用
        </span>
      </div>

      <SdStateView
        :loading="loading"
        :error="!!error"
        :error-text="error"
        :empty="!loading && !list.length"
        empty-text="暂无脚本，点击右上角「新建脚本」开始编写"
        @retry="load"
      >
        <el-table :data="list" stripe>
          <el-table-column prop="scriptId" label="script_id" width="150">
            <template #default="{ row }">
              <el-link type="primary" class="mono" @click="open(row)">{{ row.scriptId }}</el-link>
            </template>
          </el-table-column>
          <el-table-column prop="name" label="脚本名称" min-width="170" show-overflow-tooltip>
            <template #default="{ row }">
              <el-link type="primary" class="name-link" @click="open(row)">{{ row.name }}</el-link>
              <div v-if="row.description" class="muted desc">{{ row.description }}</div>
            </template>
          </el-table-column>
          <el-table-column label="关联需求" min-width="190">
            <template #default="{ row }">
              <template v-if="row.demandId">
                <el-link type="primary" class="mono" @click="$router.push(`/demands/${row.demandId}`)">{{ row.demandId }}</el-link>
                <div v-if="row.demandName" class="muted desc">{{ row.demandName }}</div>
              </template>
              <span v-else class="muted">未关联</span>
            </template>
          </el-table-column>
          <el-table-column label="语言" width="110">
            <template #default="{ row }">
              <el-tag size="small" type="info">{{ languageLabel(row.language) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="版本" width="70">
            <template #default="{ row }">
              <span class="mono">v{{ row.version }}</span>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="100">
            <template #default="{ row }">
              <SdStatusTag :status="row.status" type="script" />
            </template>
          </el-table-column>
          <el-table-column label="安全检查" width="150">
            <template #default="{ row }">
              <el-tag v-if="row.lastCheckStatus" size="small" :type="checkTagType(row.lastCheckStatus)">
                {{ row.lastCheckStatus }}
              </el-tag>
              <el-tag v-else size="small" type="info">未检查</el-tag>
              <el-tag v-if="row.lastCheckStatus && !row.checkFresh" size="small" type="warning" class="fresh-tag">已过期</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="生效版本" width="110">
            <template #default="{ row }">
              <template v-if="row.approvedVersion">
                <span class="mono">v{{ row.approvedVersion }}</span>
              </template>
              <span v-else class="muted">-</span>
            </template>
          </el-table-column>
          <el-table-column label="负责人" width="100" show-overflow-tooltip>
            <template #default="{ row }">{{ row.ownerName || row.ownerId || '-' }}</template>
          </el-table-column>
          <el-table-column prop="updateTime" label="更新时间" width="165" />
          <el-table-column label="操作" width="110" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="open(row)">打开工作台</el-button>
            </template>
          </el-table-column>
        </el-table>
      </SdStateView>
    </div>

    <el-dialog v-model="dialog.visible" title="新建脚本" width="600px" destroy-on-close>
      <el-form ref="formRef" :model="form" label-width="96px" :rules="rules">
        <el-form-item label="脚本名称" prop="name">
          <el-input v-model="form.name" maxlength="128" show-word-limit placeholder="例如：订单增量采集脚本" />
        </el-form-item>
        <el-form-item label="脚本语言" prop="language">
          <el-radio-group v-model="form.language">
            <el-radio-button value="python">Python</el-radio-button>
            <el-radio-button value="javascript">Node.js (JavaScript)</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="关联需求">
          <el-select
            v-model="form.demandId"
            filterable
            remote
            clearable
            allow-create
            default-first-option
            :remote-method="searchDemands"
            :loading="demandLoading"
            placeholder="可选：绑定需求后 AI_SCRIPT 数据源自动匹配该需求已生效脚本"
            style="width: 100%"
            @focus="onDemandFocus"
          >
            <el-option
              v-for="d in demandOptions"
              :key="d.demandId"
              :label="`${d.demandId} ${d.demandName || ''}`"
              :value="d.demandId"
            />
          </el-select>
          <div class="muted tip">也可以直接粘贴 demand_id；同一需求下新建脚本版本号自动递增。</div>
        </el-form-item>
        <el-form-item label="脚本说明">
          <el-input v-model="form.description" type="textarea" :rows="2" maxlength="512" show-word-limit placeholder="脚本用途、输入参数与输出字段说明" />
        </el-form-item>
        <el-form-item label="初始模板">
          <div class="muted tip">
            将创建包含最小示例的草稿脚本（读取 SDP_PARAMS、末行输出 JSON 数组），可在工作台内编辑、检查与试运行。
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="submitCreate">创建并进入工作台</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, type FormInstance } from 'element-plus'
import { Plus, Refresh, Search } from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import SdStateView from '@/components/SdStateView.vue'
import SdStatusTag from '@/components/SdStatusTag.vue'
import { http, type PageResult } from '@/utils/request'
import { scriptApi, type ScriptRuntimeInfo, type ScriptView } from '@/api/script'
import { useUserStore } from '@/stores/user'

const STATUS_OPTIONS = ['草稿', '待审批', '已生效', '停用']

const TEMPLATES: Record<string, string> = {
  python: [
    'import json',
    'import os',
    '',
    'params = json.loads(os.environ.get("SDP_PARAMS", "{}"))',
    'input_file = os.environ.get("SDP_INPUT_FILE", "")',
    '',
    '# 采集逻辑：读取 params / input_file，构造结果行',
    'rows = [',
    '    {"id": "1", "name": "示例数据"}',
    ']',
    '',
    '# 末行输出 JSON 数组（或 {"rows": [...], "warnings": [...]}）',
    'print(json.dumps(rows, ensure_ascii=False))',
    ''
  ].join('\n'),
  javascript: [
    "const params = JSON.parse(process.env.SDP_PARAMS || '{}')",
    '',
    '// 采集逻辑：读取 params，构造结果行',
    'const rows = [',
    "  { id: '1', name: '示例数据' }",
    ']',
    '',
    '// 末行输出 JSON 数组（或 { rows: [...], warnings: [...] }）',
    'console.log(JSON.stringify(rows))',
    ''
  ].join('\n')
}

const router = useRouter()
const user = useUserStore()
const canManage = computed(() => user.hasPerm('script:manage'))

const loading = ref(false)
const error = ref('')
const list = ref<ScriptView[]>([])
const runtimeInfo = ref<ScriptRuntimeInfo | null>(null)
const query = reactive({ keyword: '', status: '' })

const dialog = reactive({ visible: false })
const creating = ref(false)
const formRef = ref<FormInstance>()
const form = reactive({ name: '', language: 'python', demandId: '', description: '' })
const rules = {
  name: [{ required: true, message: '请输入脚本名称', trigger: 'blur' }],
  language: [{ required: true, message: '请选择脚本语言', trigger: 'change' }]
}
const demandLoading = ref(false)
const demandOptions = ref<any[]>([])
let demandLoaded = false

function languageLabel(language: string) {
  return language === 'javascript' ? 'JavaScript' : 'Python'
}

function checkTagType(status: string) {
  if (status === 'PASS') return 'success'
  if (status === 'WARN') return 'warning'
  if (status === 'FAIL') return 'danger'
  return 'info'
}

function open(row: ScriptView) {
  router.push(`/scripts/${row.scriptId}`)
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    list.value = await scriptApi.list({
      keyword: query.keyword || undefined,
      status: query.status || undefined
    })
  } catch (e: any) {
    error.value = e?.message || '加载失败'
  } finally {
    loading.value = false
  }
}

async function loadRuntime() {
  try {
    runtimeInfo.value = await scriptApi.runtime()
  } catch {
    runtimeInfo.value = null
  }
}

async function searchDemands(keyword = '') {
  demandLoading.value = true
  try {
    const data = await http.get<PageResult<any>>('/demands', {
      page: 1,
      pageSize: 50,
      keyword: keyword || undefined
    })
    demandOptions.value = data.list || []
    demandLoaded = true
  } catch {
    demandOptions.value = []
  } finally {
    demandLoading.value = false
  }
}

function onDemandFocus() {
  if (!demandLoaded) searchDemands()
}

function openCreate() {
  Object.assign(form, { name: '', language: 'python', demandId: '', description: '' })
  dialog.visible = true
  if (!demandLoaded) searchDemands()
}

async function submitCreate() {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return
  creating.value = true
  try {
    const created = await scriptApi.create({
      name: form.name.trim(),
      language: form.language,
      demandId: form.demandId || null,
      description: form.description || null,
      content: TEMPLATES[form.language] || TEMPLATES.python,
      sourceType: 'manual'
    })
    ElMessage.success(`脚本已创建：${created.scriptId}`)
    dialog.visible = false
    router.push(`/scripts/${created.scriptId}`)
  } finally {
    creating.value = false
  }
}

onMounted(() => {
  loadRuntime()
  load()
})
</script>

<style scoped>
.spacer {
  flex: 1;
}
.sandbox-warn {
  font-size: 12px;
}
.name-link {
  font-weight: 500;
}
.desc {
  font-size: 12px;
  line-height: 1.4;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.fresh-tag {
  margin-left: 4px;
}
.tip {
  font-size: 12px;
  line-height: 1.6;
}
</style>
