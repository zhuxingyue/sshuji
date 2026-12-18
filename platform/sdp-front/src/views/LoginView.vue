<template>
  <div class="login-page">
    <div class="bg-grid" />
    <div class="glow glow-a" />
    <div class="glow glow-b" />

    <div class="login-shell">
      <div class="intro">
        <div class="initials">
          <div class="logo">
            <span>M</span>
          </div>
          <span class="badge">V1.2</span>
        </div>
        <h1>数据采集平台</h1>
        <p class="slogan">Demand-driven Data Collection Console</p>
        <ul class="features">
          <li><span class="dot" />需求驱动 · 审批联动</li>
          <li><span class="dot" />多源接入 · 调度编排</li>
          <li><span class="dot" />质量校验 · 合规审计</li>
        </ul>
        <div class="stack">
          <span>Vue 3</span>
          <span>Spring Boot</span>
          <span>Quartz</span>
        </div>
      </div>

      <div class="login-card">
        <div class="card-head">
          <div class="head-title">账号登录</div>
          <div class="head-sub">请使用平台分配的账号登录控制台</div>
        </div>

        <el-form ref="formRef" :model="form" :rules="rules" size="large" @submit.prevent="submit">
          <el-form-item prop="username">
            <el-input v-model="form.username" placeholder="账号" autocomplete="username">
              <template #prefix><el-icon><User /></el-icon></template>
            </el-input>
          </el-form-item>
          <el-form-item prop="password">
            <el-input v-model="form.password" type="password" show-password placeholder="密码" autocomplete="current-password" @keyup.enter="submit">
              <template #prefix><el-icon><Lock /></el-icon></template>
            </el-input>
          </el-form-item>
          <el-button type="primary" class="submit" :loading="loading" @click="submit">登 录</el-button>
        </el-form>

        <template v-if="ssoProviders.length">
          <el-divider content-position="left">企业单点登录</el-divider>
          <div class="sso-list">
            <el-button
              v-for="p in ssoProviders"
              :key="p.providerId"
              class="sso-btn"
              :loading="ssoLoading === p.providerId"
              @click="startSso(p)"
            >
              {{ p.providerName }}（{{ p.providerType }}）
            </el-button>
          </div>
        </template>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, type FormInstance } from 'element-plus'
import { useUserStore } from '@/stores/user'
import { http } from '@/utils/request'

const router = useRouter()
const route = useRoute()
const user = useUserStore()
const formRef = ref<FormInstance>()
const loading = ref(false)
// 登录页不预填任何默认账号/密码，也不展示内置演示账号快捷入口
const form = reactive({ username: '', password: '' })
const ssoProviders = ref<any[]>([])
const ssoLoading = ref('')
const rules = {
  username: [{ required: true, message: '请输入账号', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }]
}

async function submit() {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return
  loading.value = true
  try {
    await user.login(form.username, form.password)
    ElMessage.success(`欢迎回来，${user.displayName}`)
    const redirect = (route.query.redirect as string) || '/dashboard'
    router.replace(redirect)
  } finally {
    loading.value = false
  }
}

/** 跳转企业 IdP 授权页；回调由 /sso-callback/:providerId 完成换取令牌 */
async function startSso(provider: any) {
  ssoLoading.value = provider.providerId
  try {
    const redirectUri = `${window.location.origin}/sso-callback/${provider.providerId}`
    const data = await http.post<any>(`/auth/sso/${provider.providerId}/authorize`, { redirectUri })
    if (data?.authorizeUrl) {
      window.location.href = data.authorizeUrl
    } else {
      ElMessage.error('未获取到 SSO 授权地址')
    }
  } finally {
    ssoLoading.value = ''
  }
}

onMounted(async () => {
  try {
    ssoProviders.value = (await http.get<any[]>('/auth/sso/providers')) || []
  } catch {
    ssoProviders.value = []
  }
})
</script>

<style scoped>
.login-page {
  position: relative;
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 24px;
  overflow: hidden;
  background: radial-gradient(circle at 18% 12%, #1e3a8a 0, #0f172a 52%, #020617 100%);
}

/* 科技网格底纹 */
.bg-grid {
  position: absolute;
  inset: -20%;
  background-image: linear-gradient(rgba(96, 165, 250, 0.09) 1px, transparent 1px),
    linear-gradient(90deg, rgba(96, 165, 250, 0.09) 1px, transparent 1px);
  background-size: 46px 46px;
  transform: perspective(600px) rotateX(52deg) translateY(-8%);
  -webkit-mask-image: radial-gradient(ellipse at 50% 30%, #000 0%, transparent 72%);
  mask-image: radial-gradient(ellipse at 50% 30%, #000 0%, transparent 72%);
  pointer-events: none;
}

.glow {
  position: absolute;
  border-radius: 50%;
  filter: blur(70px);
  pointer-events: none;
  animation: glow-float 12s ease-in-out infinite alternate;
}
.glow-a {
  width: 420px;
  height: 420px;
  left: -120px;
  top: -80px;
  background: rgba(37, 99, 235, 0.45);
}
.glow-b {
  width: 380px;
  height: 380px;
  right: -100px;
  bottom: -120px;
  background: rgba(6, 182, 212, 0.28);
  animation-delay: -6s;
}
@keyframes glow-float {
  from {
    transform: translate3d(0, 0, 0) scale(1);
  }
  to {
    transform: translate3d(24px, 18px, 0) scale(1.08);
  }
}

.login-shell {
  position: relative;
  z-index: 1;
  display: grid;
  grid-template-columns: minmax(0, 1fr) 400px;
  align-items: center;
  gap: 56px;
  width: min(1000px, 100%);
}

/* ===== 左侧品牌区 ===== */
.intro {
  color: #e2e8f0;
  animation: sdp-fade-up 0.5s ease both;
}
.initials {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 22px;
}
.logo {
  position: relative;
  width: 52px;
  height: 52px;
  border-radius: 15px;
  background: linear-gradient(135deg, #2563eb, #06b6d4);
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  font-weight: 700;
  font-size: 22px;
  box-shadow: 0 16px 40px -16px rgba(37, 99, 235, 1), inset 0 0 0 1px rgba(255, 255, 255, 0.28);
}
.logo::after {
  content: '';
  position: absolute;
  inset: -6px;
  border-radius: 19px;
  border: 1px solid rgba(96, 165, 250, 0.3);
}
.badge {
  font-size: 11px;
  letter-spacing: 0.12em;
  padding: 3px 10px;
  border-radius: 999px;
  color: #7dd3fc;
  border: 1px solid rgba(125, 211, 252, 0.35);
  background: rgba(14, 165, 233, 0.1);
}
.intro h1 {
  margin: 0 0 10px;
  font-size: 34px;
  line-height: 1.2;
  letter-spacing: 0.04em;
  background: linear-gradient(120deg, #ffffff 20%, #93c5fd 90%);
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
}
.slogan {
  margin: 0 0 26px;
  font-size: 13px;
  letter-spacing: 0.14em;
  text-transform: uppercase;
  color: #64748b;
}
.features {
  list-style: none;
  margin: 0 0 28px;
  padding: 0;
  display: grid;
  gap: 12px;
}
.features li {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 14px;
  color: #cbd5e1;
}
.features .dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: linear-gradient(135deg, #22d3ee, #3b82f6);
  box-shadow: 0 0 10px 2px rgba(34, 211, 238, 0.55);
}
.stack {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}
.stack span {
  font-size: 11px;
  letter-spacing: 0.08em;
  padding: 5px 12px;
  border-radius: 8px;
  color: #94a3b8;
  background: rgba(148, 163, 184, 0.08);
  border: 1px solid rgba(148, 163, 184, 0.16);
}

/* ===== 右侧登录卡 ===== */
.login-card {
  position: relative;
  padding: 30px 28px;
  border-radius: 18px;
  background: rgba(255, 255, 255, 0.96);
  box-shadow: 0 40px 90px -40px rgba(2, 6, 23, 0.9), inset 0 1px 0 rgba(255, 255, 255, 0.8);
  overflow: hidden;
  animation: sdp-fade-up 0.5s ease 0.08s both;
}
.login-card::before {
  content: '';
  position: absolute;
  inset: 0 0 auto 0;
  height: 3px;
  background: var(--sdp-gradient-line);
}
.card-head {
  margin-bottom: 22px;
}
.head-title {
  font-size: 19px;
  font-weight: 700;
  letter-spacing: 0.04em;
}
.head-sub {
  margin-top: 6px;
  font-size: 12px;
  color: var(--sdp-muted);
}
.submit {
  width: 100%;
  margin-top: 4px;
  height: 42px;
  font-size: 15px;
  letter-spacing: 0.28em;
  border-radius: 10px;
}
.sso-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.sso-btn {
  width: 100%;
  margin-left: 0 !important;
  border-radius: 10px;
}
:deep(.el-divider__text) {
  font-size: 12px;
  color: var(--sdp-muted);
  background: #fff;
}

@media (max-width: 900px) {
  .login-shell {
    grid-template-columns: minmax(0, 1fr);
    gap: 28px;
    width: min(420px, 100%);
  }
  .intro {
    text-align: center;
  }
  .initials,
  .stack {
    justify-content: center;
  }
  .features {
    display: none;
  }
  .intro h1 {
    font-size: 26px;
  }
}
</style>
