<template>
  <div class="sso-page">
    <div class="sso-card">
      <div class="title">企业单点登录</div>
      <div v-if="processing" class="state">
        <el-icon class="is-loading" :size="22"><Loading /></el-icon>
        <span>正在完成身份验证，请稍候…</span>
      </div>
      <template v-else-if="error">
        <el-alert type="error" :title="error" :closable="false" show-icon />
        <div class="actions">
          <el-button @click="retry">重新授权</el-button>
          <el-button type="primary" @click="$router.replace('/login')">返回登录页</el-button>
        </div>
      </template>
    </div>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Loading } from '@element-plus/icons-vue'
import { http } from '@/utils/request'
import { useUserStore } from '@/stores/user'

const route = useRoute()
const router = useRouter()
const user = useUserStore()
const providerId = route.params.providerId as string
const processing = ref(true)
const error = ref('')

async function complete() {
  processing.value = true
  error.value = ''
  const code = route.query.code as string | undefined
  const state = route.query.state as string | undefined
  const idpError = route.query.error_description || route.query.error
  if (idpError) {
    error.value = `身份提供方返回错误：${idpError}`
    processing.value = false
    return
  }
  if (!code || !state) {
    error.value = '缺少 SSO 回调参数（code / state）'
    processing.value = false
    return
  }
  try {
    const data = await http.get<any>(`/auth/sso/${providerId}/callback`, { code, state })
    if (!data?.token || !data?.user) {
      throw new Error('SSO 回调未返回有效令牌')
    }
    user.setSession(data.token, data.user)
    ElMessage.success(`欢迎回来，${user.displayName}`)
    const redirect = (route.query.redirect as string) || '/dashboard'
    router.replace(redirect)
  } catch (e: any) {
    error.value = e?.message || 'SSO 登录失败'
    processing.value = false
  }
}

function retry() {
  router.replace('/login')
}

onMounted(complete)
</script>

<style scoped>
.sso-page {
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 24px;
  background: radial-gradient(circle at 18% 12%, #1e3a8a 0, #0f172a 52%, #020617 100%);
}
.sso-card {
  width: min(440px, 100%);
  padding: 28px;
  border-radius: 16px;
  background: rgba(255, 255, 255, 0.97);
  box-shadow: 0 40px 90px -40px rgba(2, 6, 23, 0.9);
}
.title {
  font-size: 18px;
  font-weight: 700;
  margin-bottom: 18px;
}
.state {
  display: flex;
  align-items: center;
  gap: 10px;
  color: var(--sdp-text-sub);
  font-size: 14px;
  padding: 12px 0;
}
.actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 16px;
}
</style>
