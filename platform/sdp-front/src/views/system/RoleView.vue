<template>
  <div class="page">
    <SdPageHeader title="角色权限" subtitle="RBAC 权限点分配 · 内置管理员角色受保护">
      <template #actions>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </template>
    </SdPageHeader>

    <div class="page-card">
      <SdStateView :loading="loading" :error="!!error" :error-text="error" :empty="!loading && !roles.length" empty-text="暂无角色" @retry="load">
        <el-table :data="roles" stripe size="small">
          <el-table-column prop="roleId" label="role_id" width="110">
            <template #default="{ row }"><span class="mono">{{ row.roleId }}</span></template>
          </el-table-column>
          <el-table-column prop="roleCode" label="角色编码" width="160">
            <template #default="{ row }"><span class="mono">{{ row.roleCode }}</span></template>
          </el-table-column>
          <el-table-column prop="roleName" label="角色名称" width="150" />
          <el-table-column prop="description" label="说明" min-width="220" show-overflow-tooltip />
          <el-table-column label="类型" width="90">
            <template #default="{ row }">
              <el-tag size="small" :type="row.builtIn ? 'warning' : 'info'" effect="plain">{{ row.builtIn ? '内置' : '自定义' }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="权限数" width="90">
            <template #default="{ row }">{{ row.permissions?.length || 0 }}</template>
          </el-table-column>
          <el-table-column label="权限点" min-width="300">
            <template #default="{ row }">
              <div class="perm-tags">
                <el-tag v-for="code in row.permissions || []" :key="code" size="small" class="perm-tag">{{ code }}</el-tag>
                <span v-if="!row.permissions?.length" class="muted">未分配</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="110" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" :disabled="isAdmin(row)" @click="openAssign(row)">配置权限</el-button>
            </template>
          </el-table-column>
        </el-table>
      </SdStateView>
    </div>

    <el-dialog v-model="assignVisible" :title="`配置权限 · ${current?.roleName || ''}`" width="720px">
      <div class="toolbar">
        <span class="muted">已选 {{ checked.length }} 项</span>
        <span class="spacer" />
        <el-button link @click="checkAll">全选</el-button>
        <el-button link @click="checked = []">清空</el-button>
      </div>
      <el-checkbox-group v-model="checked">
        <el-checkbox v-for="p in permissions" :key="p.permId" :value="p.permId" class="perm-item">
          <span class="perm-code mono">{{ p.permCode }}</span>
          <span class="perm-name">{{ p.permName }}</span>
          <el-tag size="small" effect="plain" type="info" class="perm-scope">{{ p.dataScope }}</el-tag>
        </el-checkbox>
      </el-checkbox-group>
      <template #footer>
        <el-button @click="assignVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="savePermissions">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import SdStateView from '@/components/SdStateView.vue'
import { http } from '@/utils/request'

const loading = ref(false)
const saving = ref(false)
const error = ref('')
const roles = ref<any[]>([])
const permissions = ref<any[]>([])
const assignVisible = ref(false)
const current = ref<any>(null)
const checked = ref<string[]>([])

function isAdmin(role: any) {
  return !!role.builtIn && role.roleCode === 'ROLE_ADMIN'
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    roles.value = await http.get('/system/roles')
    if (!permissions.value.length) {
      permissions.value = await http.get('/system/permissions')
    }
  } catch (e: any) {
    error.value = e?.message || '加载失败'
  } finally {
    loading.value = false
  }
}

function openAssign(role: any) {
  current.value = role
  const codes: string[] = role.permissions || []
  checked.value = permissions.value.filter((p) => codes.includes(p.permCode)).map((p) => p.permId)
  assignVisible.value = true
}

function checkAll() {
  checked.value = permissions.value.map((p) => p.permId)
}

async function savePermissions() {
  saving.value = true
  try {
    await http.put(`/system/roles/${current.value.roleId}/permissions`, checked.value)
    ElMessage.success('角色权限已更新，用户下次登录生效')
    assignVisible.value = false
    load()
  } finally {
    saving.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.perm-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}
.perm-tag {
  font-family: 'SFMono-Regular', Consolas, monospace;
  font-size: 11px;
}
.perm-item {
  width: 46%;
  margin-right: 3%;
  display: inline-flex;
  align-items: center;
  height: 30px;
}
.perm-code {
  margin-right: 6px;
}
.perm-name {
  color: var(--sdp-muted);
  font-size: 12px;
  margin-right: 6px;
}
.perm-scope {
  transform: scale(0.9);
}
</style>
