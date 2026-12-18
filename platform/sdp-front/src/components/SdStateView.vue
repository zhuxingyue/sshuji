<template>
  <div v-if="loading" class="state">
    <el-skeleton :rows="4" animated />
  </div>
  <el-result v-else-if="forbidden" icon="warning" title="无权限访问" sub-title="当前账号不具备该功能权限，请联系管理员开通">
    <template #extra>
      <el-button type="primary" @click="$router.replace('/dashboard')">返回工作台</el-button>
    </template>
  </el-result>
  <el-result v-else-if="error" icon="error" title="加载失败" :sub-title="errorText || '请稍后重试'">
    <template #extra>
      <el-button @click="emit('retry')">重试</el-button>
    </template>
  </el-result>
  <el-empty v-else-if="empty" :description="emptyText || '暂无数据'">
    <slot name="empty-action" />
  </el-empty>
  <slot v-else />
</template>

<script setup lang="ts">
withDefaults(
  defineProps<{
    loading?: boolean
    error?: boolean
    empty?: boolean
    forbidden?: boolean
    emptyText?: string
    errorText?: string
  }>(),
  { loading: false, error: false, empty: false, forbidden: false }
)
const emit = defineEmits<{ (e: 'retry'): void }>()
</script>

<style scoped>
.state {
  position: relative;
  padding: 24px;
  background: #fff;
  border: 1px solid var(--sdp-border);
  border-radius: var(--sdp-card-radius);
  box-shadow: var(--sdp-shadow-1);
  overflow: hidden;
}
.state::before {
  content: '';
  position: absolute;
  inset: 0 0 auto 0;
  height: 2px;
  background: var(--sdp-gradient-line);
}
:deep(.el-result) {
  padding: 28px 16px;
}
:deep(.el-result__title p) {
  font-weight: 600;
  letter-spacing: 0.02em;
}
:deep(.el-empty) {
  padding: 28px 0;
}
</style>
