<template>
  <div class="page">
    <SdPageHeader title="用户管理" subtitle="账号启停 · 角色分配 · 密码重置，全部操作写入审计">
      <template #actions>
        <el-button type="primary" :icon="Plus" @click="openCreate">新建用户</el-button>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </template>
    </SdPageHeader>

    <div class="page-card">
      <div class="toolbar">
        <el-input v-model="query.keyword" placeholder="用户名 / 姓名" clearable style="width: 240px" @keyup.enter="search" />
        <el-button type="primary" :icon="Search" @click="search">查询</el-button>
      </div>

      <SdStateView
        :loading="loading"
        :error="!!error"
        :error-text="error"
        :empty="!loading && !list.length"
        empty-text="暂无用户"
        @retry="load"
      >
        <el-table :data="list" stripe size="small">
          <el-table-column type="expand">
            <template #default="{ row }">
              <div class="role-line">
                <span class="muted">已分配角色：</span>
                <template v-if="userRoles[row.userId]?.length">
                  <el-tag v-for="rid in userRoles[row.userId]" :key="rid" size="small" class="role-tag">
                    {{ roleName(rid) }}
                  </el-tag>
                </template>
                <span v-else-if="userRoles[row.userId]" class="muted">未分配角色</span>
                <el-button v-else link type="primary" @click="loadUserRoles(row)">查看角色</el-button>
              </div>
            </template>
          </el-table-column>
          <el-table-column prop="userId" label="user_id" width="140">
            <template #default="{ row }"><span class="mono">{{ row.userId }}</span></template>
          </el-table-column>
          <el-table-column prop="username" label="用户名" width="140" />
          <el-table-column prop="realName" label="姓名" width="120" />
          <el-table-column prop="dept" label="部门" min-width="140">
            <template #default="{ row }">{{ row.dept || '-' }}</template>
          </el-table-column>
          <el-table-column prop="email" label="邮箱" min-width="180">
            <template #default="{ row }">{{ row.email || '-' }}</template>
          </el-table-column>
          <el-table-column label="状态" width="85">
            <template #default="{ row }">
              <el-tag size="small" :type="row.status === '启用' ? 'success' : 'info'">{{ row.status }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="lastLoginTime" label="最近登录" width="165">
            <template #default="{ row }">{{ row.lastLoginTime || '从未登录' }}</template>
          </el-table-column>
          <el-table-column label="操作" width="210" fixed="right">
            <template #default="{ row }">
              <el-button link :type="row.status === '启用' ? 'warning' : 'success'" @click="toggleStatus(row)">
                {{ row.status === '启用' ? '停用' : '启用' }}
              </el-button>
              <el-button link type="primary" @click="openPassword(row)">重置密码</el-button>
              <el-button link @click="loadUserRoles(row)">角色</el-button>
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

    <el-dialog v-model="createVisible" title="新建用户" width="520px">
      <el-form ref="formRef" :model="form" label-width="90px" :rules="rules">
        <el-form-item label="用户名" prop="username">
          <el-input v-model="form.username" placeholder="登录账号，创建后不可修改" />
        </el-form-item>
        <el-form-item label="姓名" prop="realName">
          <el-input v-model="form.realName" placeholder="真实姓名" />
        </el-form-item>
        <el-form-item label="初始密码" prop="password">
          <el-input v-model="form.password" type="password" show-password placeholder="至少 6 位，留空默认 sdp@123456" />
        </el-form-item>
        <el-form-item label="部门">
          <el-input v-model="form.dept" placeholder="可选" />
        </el-form-item>
        <el-form-item label="邮箱">
          <el-input v-model="form.email" placeholder="可选" />
        </el-form-item>
        <el-form-item label="角色">
          <el-select v-model="form.roleIds" multiple placeholder="选择角色（可多选）" style="width: 100%">
            <el-option v-for="r in roles" :key="r.roleId" :label="`${r.roleName}（${r.roleCode}）`" :value="r.roleId" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="create">创建</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="passwordVisible" title="重置密码" width="420px">
      <el-form label-width="90px">
        <el-form-item label="用户">
          <span class="mono">{{ passwordTarget?.username }}</span>
          <span class="muted" style="margin-left: 8px">{{ passwordTarget?.realName }}</span>
        </el-form-item>
        <el-form-item label="新密码">
          <el-input v-model="newPassword" type="password" show-password placeholder="至少 6 位" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="passwordVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="resetPassword">确认重置</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance } from 'element-plus'
import { Plus, Refresh, Search } from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import SdStateView from '@/components/SdStateView.vue'
import { http, type PageResult } from '@/utils/request'

const loading = ref(false)
const saving = ref(false)
const error = ref('')
const list = ref<any[]>([])
const total = ref(0)
const roles = ref<any[]>([])
const userRoles = reactive<Record<string, string[]>>({})
const createVisible = ref(false)
const passwordVisible = ref(false)
const passwordTarget = ref<any>(null)
const newPassword = ref('')
const formRef = ref<FormInstance>()
const query = reactive({ page: 1, pageSize: 10, keyword: '' })
const form = reactive<any>({ username: '', realName: '', password: '', dept: '', email: '', roleIds: [] })
const rules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  realName: [{ required: true, message: '请输入姓名', trigger: 'blur' }]
}

function roleName(roleId: string) {
  return roles.value.find((r) => r.roleId === roleId)?.roleName || roleId
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const data = await http.get<PageResult<any>>('/system/users', {
      page: query.page,
      pageSize: query.pageSize,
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

function openCreate() {
  form.username = ''
  form.realName = ''
  form.password = ''
  form.dept = ''
  form.email = ''
  form.roleIds = []
  createVisible.value = true
}

async function create() {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return
  saving.value = true
  try {
    const created = await http.post<any>('/system/users', { ...form })
    ElMessage.success(`用户 ${created.username} 已创建`)
    createVisible.value = false
    load()
  } finally {
    saving.value = false
  }
}

async function toggleStatus(row: any) {
  const next = row.status === '启用' ? '停用' : '启用'
  await ElMessageBox.confirm(`确认${next}用户「${row.realName || row.username}」？`, '状态变更', { type: 'warning' })
  await http.put(`/system/users/${row.userId}/status`, null, { status: next })
  ElMessage.success(`已${next}`)
  load()
}

function openPassword(row: any) {
  passwordTarget.value = row
  newPassword.value = ''
  passwordVisible.value = true
}

async function resetPassword() {
  if (newPassword.value.length < 6) {
    ElMessage.warning('密码长度至少 6 位')
    return
  }
  saving.value = true
  try {
    await http.put(`/system/users/${passwordTarget.value.userId}/password`, { password: newPassword.value })
    ElMessage.success('密码已重置')
    passwordVisible.value = false
  } finally {
    saving.value = false
  }
}

async function loadUserRoles(row: any) {
  const ids = await http.get<string[]>(`/system/users/${row.userId}/roles`)
  userRoles[row.userId] = ids || []
}

onMounted(async () => {
  try {
    roles.value = await http.get('/system/roles')
  } catch {
    roles.value = []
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
.role-line {
  padding: 4px 16px;
  font-size: 13px;
}
.role-tag {
  margin-right: 6px;
}
</style>
