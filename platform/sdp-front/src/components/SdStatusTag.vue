<template>
  <el-tag :type="tagType" :effect="effect" size="small" round class="sd-status-tag">
    <span class="dot" />
    {{ status || '-' }}
  </el-tag>
</template>

<script setup lang="ts">
import { computed } from 'vue'

const props = withDefaults(
  defineProps<{ status?: string; type?: 'demand' | 'job' | 'exec' | 'source' | 'alert' | 'script' }>(),
  { type: 'demand' }
)

const MAPS: Record<string, Record<string, string>> = {
  demand: {
    待审核: 'warning',
    已驳回: 'danger',
    开发中: 'warning',
    采集中: 'primary',
    已完成: 'success',
    已归档: 'info'
  },
  job: { 启用: 'success', 停用: 'info', 成功: 'success', 失败: 'danger', 运行中: 'primary', 超时: 'warning', 跳过: 'info' },
  exec: { 成功: 'success', 失败: 'danger', 运行中: 'primary', 超时: 'warning', 跳过: 'info' },
  source: { 启用: 'success', 停用: 'info', 异常: 'danger' },
  alert: { 待处理: 'warning', 处理中: 'primary', 已关闭: 'success' },
  script: { 草稿: 'info', 待审批: 'warning', 已生效: 'success', 停用: 'info' }
}

const tagType = computed(() => {
  const map = MAPS[props.type] || MAPS.demand
  return (map[props.status || ''] || 'info') as any
})
const effect = 'light'
</script>

<style scoped>
.sd-status-tag {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 0 9px;
  font-size: 12px;
  line-height: 20px;
}
.dot {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: currentColor;
  box-shadow: 0 0 0 2px rgba(255, 255, 255, 0.55);
  opacity: 0.85;
}
</style>
