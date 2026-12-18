<template>
  <div class="page-header">
    <div class="left">
      <el-button v-if="back" text class="back-btn" @click="$router.back()">
        <el-icon><ArrowLeft /></el-icon>
      </el-button>
      <span class="accent" />
      <div class="titles">
        <div class="title">
          {{ title }}
          <slot name="tag" />
        </div>
        <div v-if="subtitle" class="subtitle">{{ subtitle }}</div>
      </div>
    </div>
    <div class="actions">
      <slot name="actions" />
    </div>
  </div>
</template>

<script setup lang="ts">
defineProps<{ title: string; subtitle?: string; back?: boolean }>()
</script>

<style scoped>
.page-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 16px;
  padding: 12px 16px;
  border-radius: var(--sdp-card-radius);
  background: linear-gradient(100deg, rgba(255, 255, 255, 0.95), rgba(246, 250, 255, 0.72));
  border: 1px solid var(--sdp-border);
  box-shadow: var(--sdp-shadow-1);
  backdrop-filter: blur(10px);
  position: relative;
  overflow: hidden;
}
.page-header::after {
  content: '';
  position: absolute;
  right: -40px;
  top: -70px;
  width: 190px;
  height: 190px;
  background: radial-gradient(circle, rgba(6, 182, 212, 0.14), transparent 68%);
  pointer-events: none;
}
.left {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}
.back-btn {
  border-radius: 8px;
}
.accent {
  width: 4px;
  height: 30px;
  border-radius: 4px;
  background: var(--sdp-gradient-line);
  box-shadow: 0 0 14px -2px rgba(37, 99, 235, 0.8);
  flex: 0 0 4px;
}
.titles {
  min-width: 0;
}
.title {
  font-size: 18px;
  font-weight: 600;
  letter-spacing: 0.02em;
  display: flex;
  align-items: center;
  gap: 8px;
  color: var(--sdp-text);
}
.subtitle {
  margin-top: 3px;
  font-size: 12px;
  color: var(--sdp-muted);
  letter-spacing: 0.01em;
}
.actions {
  display: flex;
  gap: 8px;
  position: relative;
  z-index: 1;
}
</style>
