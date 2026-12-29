<template>
  <el-container class="layout">
    <el-aside :width="collapsed ? '64px' : '220px'" class="aside">
      <div class="brand">
        <div class="logo">
          <span>M</span>
        </div>
        <div v-show="!collapsed" class="brand-text">
          <div class="brand-name">数据采集平台</div>
          <div class="brand-sub">DATA COLLECTION</div>
        </div>
      </div>
      <el-menu
        :default-active="activePath"
        :collapse="collapsed"
        :collapse-transition="false"
        background-color="transparent"
        text-color="#94a3b8"
        active-text-color="#ffffff"
        router
      >
        <template v-for="group in menuGroups" :key="group.name">
          <el-menu-item v-if="group.items.length === 1" :index="group.items[0].path">
            <el-icon><component :is="group.items[0].icon" /></el-icon>
            <template #title>{{ group.items[0].title }}</template>
          </el-menu-item>
          <el-sub-menu v-else :index="group.name">
            <template #title>
              <el-icon><component :is="group.icon" /></el-icon>
              <span>{{ group.name }}</span>
            </template>
            <el-menu-item v-for="item in group.items" :key="item.path" :index="item.path">
              <el-icon><component :is="item.icon" /></el-icon>
              <template #title>{{ item.title }}</template>
            </el-menu-item>
          </el-sub-menu>
        </template>
      </el-menu>
    </el-aside>

    <el-container>
      <el-header class="header">
        <el-icon class="collapse-btn" @click="collapsed = !collapsed">
          <Fold v-if="!collapsed" />
          <Expand v-else />
        </el-icon>

        <el-input
          v-model="keyword"
          class="search"
          placeholder="输入 demand_id / job_id / source_id 直接跳转"
          clearable
          @keyup.enter="jump"
        >
          <template #prefix><el-icon><Search /></el-icon></template>
        </el-input>

        <div class="spacer" />
        <el-button class="ai-entry" :icon="MagicStick" round @click="ai.openDrawer()">AI 助手</el-button>
        <el-badge v-if="user.hasPerm('approval:audit')" :value="pendingTodo" :hidden="!pendingTodo" class="todo-badge">
          <el-button text @click="$router.push('/approvals')">待办</el-button>
        </el-badge>
        <el-dropdown @command="onCommand">
          <span class="user">
            <el-avatar :size="26">{{ displayName.slice(0, 1) }}</el-avatar>
            <span class="user-name">{{ displayName }}</span>
            <el-tag size="small" type="info">{{ roleLabel }}</el-tag>
          </span>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="profile">个人信息</el-dropdown-item>
              <el-dropdown-item command="logout" divided>退出登录</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </el-header>

      <el-main class="main">
        <router-view />
      </el-main>
    </el-container>
    <AiDrawer />
  </el-container>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { MagicStick } from '@element-plus/icons-vue'
import { routes } from '@/router'
import { useUserStore } from '@/stores/user'
import { useAiStore } from '@/stores/ai'
import { http } from '@/utils/request'
import AiDrawer from '@/components/ai/AiDrawer.vue'

const route = useRoute()
const router = useRouter()
const user = useUserStore()
const ai = useAiStore()
const collapsed = ref(false)
const keyword = ref('')
const pendingTodo = ref(0)

const displayName = computed(() => user.displayName)
const roleLabel = computed(() => (user.roles[0] || '只读').replace('ROLE_', ''))

const activePath = computed(() => {
  if (route.path === '/jobs/dag' || route.path === '/jobs/timeline') return route.path
  if (route.path.startsWith('/demands')) return '/demands'
  if (route.path.startsWith('/sources')) return '/sources'
  if (route.path.startsWith('/jobs')) return '/jobs'
  if (route.path.startsWith('/scripts')) return '/scripts'
  return route.path
})

interface MenuItem {
  path: string
  title: string
  icon: string
  group: string
}

const menuItems = computed<MenuItem[]>(() => {
  const layout = routes.find((r) => r.path === '/')
  const children = layout?.children || []
  return children
    .filter((c) => c.meta?.menu)
    .filter((c) => {
      const perm = c.meta?.perm as string | undefined
      return perm === 'ROLE_ADMIN' ? user.isAdmin : user.hasPerm(perm)
    })
    .map((c) => ({
      path: '/' + c.path,
      title: c.meta?.title as string,
      icon: (c.meta?.icon as string) || 'Grid',
      group: (c.meta?.group as string) || '其他'
    }))
})

const GROUP_ICONS: Record<string, string> = {
  工作台: 'Odometer',
  蓝图: 'Compass',
  业务主线: 'Files',
  治理与合规: 'CircleCheck',
  工具与资源: 'Tools',
  系统: 'Setting'
}

const menuGroups = computed(() => {
  const map = new Map<string, MenuItem[]>()
  for (const item of menuItems.value) {
    if (!map.has(item.group)) map.set(item.group, [])
    map.get(item.group)!.push(item)
  }
  return [...map.entries()].map(([name, items]) => ({
    name,
    items,
    icon: GROUP_ICONS[name] || 'Menu'
  }))
})

function jump() {
  const v = keyword.value.trim()
  if (!v) return
  if (v.startsWith('D')) router.push(`/demands/${v}`)
  else if (v.startsWith('J')) router.push(`/jobs/${v}`)
  else if (v.startsWith('S')) router.push(`/sources/${v}`)
  else ElMessage.warning('无法识别 ID 类型（D/J/S 开头）')
  keyword.value = ''
}

function onCommand(cmd: string) {
  if (cmd === 'logout') {
    user.logout()
    router.replace('/login')
  } else {
    ElMessage.info(`当前账号：${user.userInfo?.username}（${user.roles.join(', ')}）`)
  }
}

onMounted(async () => {
  try {
    if (user.hasPerm('approval:audit')) {
      const pending = await http.get<any[]>('/approvals/pending')
      pendingTodo.value = pending?.length || 0
    }
  } catch {
    /* 待办角标失败不影响主流程 */
  }
})
</script>

<style scoped>
.layout {
  height: 100%;
  background: var(--sdp-bg);
}

/* ===== 侧边栏：深空底 + 科技网格 + 顶部光晕 ===== */
.aside {
  position: relative;
  background: linear-gradient(180deg, #0b1220 0%, #0e1a2e 55%, #091120 100%);
  border-right: 1px solid rgba(96, 165, 250, 0.12);
  transition: width 0.22s ease;
  overflow-x: hidden;
}
.aside::before {
  content: '';
  position: absolute;
  inset: 0;
  background-image: linear-gradient(rgba(96, 165, 250, 0.06) 1px, transparent 1px),
    linear-gradient(90deg, rgba(96, 165, 250, 0.06) 1px, transparent 1px);
  background-size: 22px 22px;
  -webkit-mask-image: linear-gradient(180deg, rgba(0, 0, 0, 0.85), transparent 80%);
  mask-image: linear-gradient(180deg, rgba(0, 0, 0, 0.85), transparent 80%);
  pointer-events: none;
}
.aside::after {
  content: '';
  position: absolute;
  top: -130px;
  left: -70px;
  width: 280px;
  height: 280px;
  background: radial-gradient(circle, rgba(37, 99, 235, 0.34), transparent 66%);
  pointer-events: none;
}

.brand {
  position: relative;
  z-index: 1;
  height: 62px;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 0 14px;
  color: #f8fafc;
}
.logo {
  position: relative;
  flex: 0 0 32px;
  width: 32px;
  height: 32px;
  border-radius: 10px;
  background: linear-gradient(135deg, #2563eb, #06b6d4);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 16px;
  font-weight: 700;
  color: #fff;
  box-shadow: 0 8px 20px -8px rgba(37, 99, 235, 0.95), inset 0 0 0 1px rgba(255, 255, 255, 0.25);
}
.logo::after {
  content: '';
  position: absolute;
  inset: -4px;
  border-radius: 13px;
  border: 1px solid rgba(96, 165, 250, 0.32);
}
.brand-text {
  min-width: 0;
  line-height: 1.3;
}
.brand-name {
  font-size: 14px;
  font-weight: 600;
  letter-spacing: 0.05em;
  white-space: nowrap;
}
.brand-sub {
  font-size: 9px;
  letter-spacing: 0.2em;
  color: #64748b;
  white-space: nowrap;
}

/* ===== 菜单：悬浮高亮 + 激活发光条 ===== */
.aside :deep(.el-menu) {
  position: relative;
  z-index: 1;
  border-right: none;
  background: transparent;
  padding: 4px 8px 18px;
  --el-menu-item-height: 42px;
  --el-menu-sub-item-height: 38px;
}
.aside :deep(.el-menu-item),
.aside :deep(.el-sub-menu__title) {
  position: relative;
  border-radius: 9px;
  margin: 2px 0;
  transition: background 0.18s ease, color 0.18s ease;
}
.aside :deep(.el-menu-item:hover),
.aside :deep(.el-sub-menu__title:hover) {
  background: rgba(96, 165, 250, 0.1) !important;
  color: #e2e8f0 !important;
}
.aside :deep(.el-menu-item.is-active) {
  background: linear-gradient(90deg, rgba(37, 99, 235, 0.95), rgba(6, 182, 212, 0.5)) !important;
  color: #fff !important;
  box-shadow: 0 10px 24px -14px rgba(37, 99, 235, 1), inset 0 0 0 1px rgba(255, 255, 255, 0.12);
}
.aside :deep(.el-menu-item.is-active)::before {
  content: '';
  position: absolute;
  left: 0;
  top: 50%;
  transform: translateY(-50%);
  width: 3px;
  height: 18px;
  border-radius: 0 3px 3px 0;
  background: #fff;
  box-shadow: 0 0 12px 2px rgba(255, 255, 255, 0.75);
}
.aside :deep(.el-sub-menu .el-sub-menu__title) {
  color: #cbd5e1;
  letter-spacing: 0.02em;
}
.aside :deep(.el-menu:not(.el-menu--collapse) .el-sub-menu .el-menu-item) {
  padding-left: 46px !important;
  font-size: 13px;
}
.aside :deep(.el-menu--collapse .el-menu-item),
.aside :deep(.el-menu--collapse .el-sub-menu__title) {
  justify-content: center;
}

/* ===== 顶栏：玻璃拟态 ===== */
.header {
  position: relative;
  z-index: 5;
  height: 62px;
  padding: 0 18px;
  display: flex;
  align-items: center;
  gap: 12px;
  background: rgba(255, 255, 255, 0.78);
  backdrop-filter: blur(14px) saturate(160%);
  -webkit-backdrop-filter: blur(14px) saturate(160%);
  border-bottom: 1px solid var(--sdp-border);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.7), 0 10px 26px -26px rgba(15, 23, 42, 0.8);
}
.collapse-btn {
  cursor: pointer;
  font-size: 18px;
  padding: 8px;
  border-radius: 9px;
  color: var(--sdp-text-sub);
  transition: background 0.18s ease, color 0.18s ease;
}
.collapse-btn:hover {
  background: var(--sdp-primary-soft);
  color: var(--sdp-primary);
}
.header .search {
  max-width: 360px;
}
.header .search :deep(.el-input__wrapper) {
  border-radius: 999px;
  background: rgba(241, 245, 249, 0.9);
  box-shadow: inset 0 0 0 1px rgba(15, 23, 42, 0.06);
}
.header .search :deep(.el-input__wrapper.is-focus) {
  background: #fff;
  box-shadow: 0 0 0 1px var(--sdp-primary) inset, 0 0 0 4px rgba(37, 99, 235, 0.1);
}
.spacer {
  flex: 1;
}
.ai-entry {
  border: 1px solid rgba(37, 99, 235, 0.24);
  background: linear-gradient(135deg, rgba(37, 99, 235, 0.08), rgba(6, 182, 212, 0.08));
  color: var(--sdp-primary);
  font-weight: 600;
  transition: all 0.18s ease;
}
.ai-entry:hover,
.ai-entry:focus {
  background: var(--sdp-primary-soft);
  border-color: rgba(37, 99, 235, 0.45);
  color: #1d4ed8;
  box-shadow: 0 8px 18px -12px rgba(37, 99, 235, 0.7);
}
.todo-badge :deep(.el-badge__content) {
  border: none;
  box-shadow: 0 4px 10px -4px rgba(239, 68, 68, 0.9);
}
.user {
  display: flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
  outline: none;
  padding: 5px 10px 5px 6px;
  border-radius: 999px;
  transition: background 0.18s ease;
}
.user:hover {
  background: rgba(37, 99, 235, 0.07);
}
.user :deep(.el-avatar) {
  background: linear-gradient(135deg, #2563eb, #06b6d4);
  font-weight: 600;
  box-shadow: 0 4px 12px -6px rgba(37, 99, 235, 0.9);
}
.user-name {
  font-size: 13px;
  font-weight: 500;
}

/* ===== 内容区：画布底 + 细网格 ===== */
.main {
  padding: 18px;
  background: var(--sdp-canvas);
  background-attachment: fixed;
  overflow: auto;
}
</style>
