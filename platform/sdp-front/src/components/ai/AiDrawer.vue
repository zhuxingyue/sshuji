<template>
  <el-drawer
    v-model="ai.drawerVisible"
    :size="drawerSize"
    :with-header="false"
    append-to-body
    class="ai-drawer"
  >
    <div class="drawer-wrap">
      <div class="drawer-head">
        <div class="head-title">
          <span class="head-badge"><el-icon><MagicStick /></el-icon></span>
          <div class="head-text">
            <div class="t">AI 助手</div>
            <div class="s">查询真实数据 · 编排采集流程 · 高危操作人工确认</div>
          </div>
        </div>
        <div class="head-actions">
          <el-button text size="small" :icon="FullScreen" @click="goWorkbench">工作台</el-button>
          <el-button text size="small" :icon="Close" @click="ai.closeDrawer()" />
        </div>
      </div>
      <div class="drawer-body">
        <AiChatPanel />
      </div>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Close, FullScreen, MagicStick } from '@element-plus/icons-vue'
import AiChatPanel from '@/components/ai/AiChatPanel.vue'
import { useAiStore } from '@/stores/ai'

const ai = useAiStore()
const router = useRouter()
const viewportWidth = ref(typeof window === 'undefined' ? 1440 : window.innerWidth)

const drawerSize = computed(() => (viewportWidth.value < 720 ? '100%' : '620px'))

function onResize() {
  viewportWidth.value = window.innerWidth
}

function goWorkbench() {
  ai.closeDrawer()
  router.push('/ai')
}

onMounted(() => window.addEventListener('resize', onResize))
onBeforeUnmount(() => window.removeEventListener('resize', onResize))
</script>

<style>
.ai-drawer .el-drawer__body {
  padding: 0;
  overflow: hidden;
}
</style>

<style scoped>
.drawer-wrap {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
  background: var(--sdp-canvas);
}
.drawer-head {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 14px 16px;
  background: rgba(255, 255, 255, 0.86);
  backdrop-filter: blur(12px);
  border-bottom: 1px solid var(--sdp-border);
}
.head-title {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}
.head-badge {
  width: 34px;
  height: 34px;
  border-radius: 11px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 17px;
  color: #fff;
  background: var(--sdp-gradient);
  box-shadow: 0 10px 22px -12px rgba(37, 99, 235, 0.95), inset 0 0 0 1px rgba(255, 255, 255, 0.25);
  flex-shrink: 0;
}
.head-text {
  min-width: 0;
}
.t {
  font-size: 15px;
  font-weight: 700;
  color: var(--sdp-text);
  letter-spacing: 0.02em;
}
.s {
  margin-top: 2px;
  font-size: 11.5px;
  color: var(--sdp-muted);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.head-actions {
  display: flex;
  align-items: center;
  gap: 2px;
  flex-shrink: 0;
}
.drawer-body {
  flex: 1;
  min-height: 0;
  padding: 10px;
  display: flex;
  flex-direction: column;
}
.drawer-body > :deep(*) {
  flex: 1;
  min-height: 0;
}
</style>
