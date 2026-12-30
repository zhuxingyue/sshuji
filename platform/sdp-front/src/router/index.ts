import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { useUserStore } from '@/stores/user'

/**
 * 路由表：meta.perm 与后端权限点同源，前端仅做展示控制（安全边界在后端）。
 * meta.menu / meta.group 供左侧菜单渲染。
 */
export const routes: RouteRecordRaw[] = [
  {
    path: '/login',
    name: 'login',
    component: () => import('@/views/LoginView.vue'),
    meta: { public: true, title: '登录' }
  },
  {
    path: '/sso-callback/:providerId',
    name: 'sso-callback',
    component: () => import('@/views/SsoCallbackView.vue'),
    meta: { public: true, title: 'SSO 登录' }
  },
  {
    path: '/',
    component: () => import('@/layouts/MainLayout.vue'),
    redirect: '/dashboard',
    children: [
      {
        path: 'dashboard',
        name: 'dashboard',
        component: () => import('@/views/DashboardView.vue'),
        meta: { title: '工作台', menu: true, group: '工作台', icon: 'Odometer' }
      },
      {
        path: 'ai',
        name: 'ai-workbench',
        component: () => import('@/views/ai/AiWorkbenchView.vue'),
        meta: { title: 'AI 工作台', menu: true, group: '工作台', icon: 'MagicStick' }
      },
      {
        path: 'blueprint',
        name: 'blueprint',
        component: () => import('@/views/blueprint/BlueprintView.vue'),
        meta: { title: '未来蓝图', menu: true, group: '蓝图', icon: 'Compass' }
      },
      {
        path: 'demands',
        name: 'demand-list',
        component: () => import('@/views/demand/DemandListView.vue'),
        meta: { title: '采集需求', perm: 'demand:view', menu: true, group: '业务主线', icon: 'Document' }
      },
      {
        path: 'demands/create',
        name: 'demand-create',
        component: () => import('@/views/demand/DemandCreateView.vue'),
        meta: { title: '需求登记', perm: 'demand:create' }
      },
      {
        path: 'demands/audit/:id',
        name: 'demand-audit',
        component: () => import('@/views/demand/DemandAuditView.vue'),
        meta: { title: '需求审核', perm: 'demand:audit' }
      },
      {
        path: 'demands/:id/change',
        name: 'demand-change',
        component: () => import('@/views/demand/DemandCreateView.vue'),
        meta: { title: '需求编辑', perm: 'demand:edit' }
      },
      {
        path: 'demands/:id',
        name: 'demand-detail',
        component: () => import('@/views/demand/DemandDetailView.vue'),
        meta: { title: '需求详情', perm: 'demand:view' }
      },
      {
        path: 'sources',
        name: 'source-list',
        component: () => import('@/views/source/SourceListView.vue'),
        meta: { title: '数据源管理', perm: 'source:view', menu: true, group: '业务主线', icon: 'Coin' }
      },
      {
        path: 'sources/:id',
        name: 'source-detail',
        component: () => import('@/views/source/SourceDetailView.vue'),
        meta: { title: '数据源详情', perm: 'source:view' }
      },
      {
        path: 'jobs',
        name: 'job-list',
        component: () => import('@/views/job/JobListView.vue'),
        meta: { title: '任务调度', perm: 'job:view', menu: true, group: '业务主线', icon: 'AlarmClock' }
      },
      {
        path: 'jobs/dag',
        name: 'job-dag',
        component: () => import('@/views/job/DagView.vue'),
        meta: { title: 'DAG 编排', perm: 'job:view', menu: true, group: '业务主线', icon: 'Share' }
      },
      {
        path: 'jobs/timeline',
        name: 'job-timeline',
        component: () => import('@/views/job/TimelineView.vue'),
        meta: { title: '调度甘特', perm: 'job:view', menu: true, group: '业务主线', icon: 'Calendar' }
      },
      {
        path: 'jobs/create',
        name: 'job-create',
        component: () => import('@/views/job/JobCreateView.vue'),
        meta: { title: '任务配置', perm: 'job:config' }
      },
      {
        path: 'jobs/:id/edit',
        name: 'job-edit',
        component: () => import('@/views/job/JobCreateView.vue'),
        meta: { title: '任务编辑', perm: 'job:config' }
      },
      {
        path: 'jobs/:id',
        name: 'job-detail',
        component: () => import('@/views/job/JobDetailView.vue'),
        meta: { title: '任务详情', perm: 'job:view' }
      },
      {
        path: 'results',
        name: 'result-query',
        component: () => import('@/views/result/ResultQueryView.vue'),
        meta: { title: '采集结果', perm: 'result:view', menu: true, group: '业务主线', icon: 'DataLine' }
      },
      {
        path: 'results/:demandId/:resultId',
        name: 'result-detail',
        component: () => import('@/views/result/ResultDetailView.vue'),
        meta: { title: '采集结果详情', perm: 'result:view' }
      },
      {
        path: 'approvals',
        name: 'approval',
        component: () => import('@/views/approval/ApprovalView.vue'),
        meta: { title: '审批中心', perm: 'approval:view', menu: true, group: '业务主线', icon: 'Stamp' }
      },
      {
        path: 'monitor/alerts',
        name: 'monitor-alerts',
        component: () => import('@/views/monitor/AlertView.vue'),
        meta: { title: '监控告警', perm: 'monitor:view', menu: true, group: '治理与合规', icon: 'Bell' }
      },
      {
        path: 'monitor/traces',
        name: 'monitor-traces',
        component: () => import('@/views/monitor/TraceView.vue'),
        meta: { title: '运行看板', perm: 'monitor:view', menu: true, group: '治理与合规', icon: 'DataAnalysis' }
      },
      {
        path: 'governance/quality',
        name: 'governance-quality',
        component: () => import('@/views/governance/QualityView.vue'),
        meta: { title: '质量治理', perm: 'quality:view', menu: true, group: '治理与合规', icon: 'CircleCheck' }
      },
      {
        path: 'governance/lineage',
        name: 'governance-lineage',
        component: () => import('@/views/governance/LineageView.vue'),
        meta: { title: '元数据血缘', perm: 'lineage:view', menu: true, group: '治理与合规', icon: 'Share' }
      },
      {
        path: 'compliance/desensitize',
        name: 'compliance-desensitize',
        component: () => import('@/views/compliance/DesensitizeView.vue'),
        meta: { title: '脱敏规则', perm: 'compliance:view', menu: true, group: '治理与合规', icon: 'Hide' }
      },
      {
        path: 'compliance/usage',
        name: 'compliance-usage',
        component: () => import('@/views/compliance/UsageView.vue'),
        meta: { title: '用途与出境', perm: 'compliance:view', menu: true, group: '治理与合规', icon: 'DocumentChecked' }
      },
      {
        path: 'compliance/audit',
        name: 'compliance-audit',
        component: () => import('@/views/compliance/AuditLogView.vue'),
        meta: { title: '审计日志', perm: 'audit:view', menu: true, group: '治理与合规', icon: 'Tickets' }
      },
      {
        path: 'collection-services',
        name: 'collection-service',
        component: () => import('@/views/source/CollectionServiceView.vue'),
        meta: { title: '数据服务管理', perm: 'collection-service:view', menu: true, group: '工具与资源', icon: 'SetUp' }
      },
      {
        path: 'credentials',
        name: 'credential-list',
        component: () => import('@/views/credential/CredentialListView.vue'),
        meta: { title: '凭证中心', perm: 'credential:view', menu: true, group: '工具与资源', icon: 'Key' }
      },
      {
        path: 'scripts',
        name: 'script-list',
        component: () => import('@/views/script/ScriptListView.vue'),
        meta: { title: '脚本工作台', perm: 'script:view', menu: true, group: '工具与资源', icon: 'Cpu' }
      },
      {
        path: 'scripts/:id',
        name: 'script-workbench',
        component: () => import('@/views/script/ScriptWorkbenchView.vue'),
        meta: { title: '脚本工作台', perm: 'script:view' }
      },
      {
        path: 'system/users',
        name: 'system-users',
        component: () => import('@/views/system/UserView.vue'),
        meta: { title: '用户管理', perm: 'system:user', menu: true, group: '系统', icon: 'User' }
      },
      {
        path: 'system/roles',
        name: 'system-roles',
        component: () => import('@/views/system/RoleView.vue'),
        meta: { title: '角色权限', perm: 'system:role', menu: true, group: '系统', icon: 'Lock' }
      },
      {
        path: 'system/openapi',
        name: 'system-openapi',
        component: () => import('@/views/system/OpenApiView.vue'),
        meta: { title: '开放 API', perm: 'openapi:manage', menu: true, group: '系统', icon: 'Connection' }
      },
      {
        path: 'system/webhooks',
        name: 'system-webhooks',
        component: () => import('@/views/system/WebhookView.vue'),
        meta: { title: 'Webhook 推送', perm: 'webhook:manage', menu: true, group: '系统', icon: 'Promotion' }
      },
      {
        path: 'system/sso',
        name: 'system-sso',
        component: () => import('@/views/system/SsoView.vue'),
        meta: { title: 'SSO 接入', perm: 'ROLE_ADMIN', menu: true, group: '系统', icon: 'Key' }
      },
      {
        path: '403',
        name: 'forbidden',
        component: () => import('@/views/ForbiddenView.vue'),
        meta: { title: '无权限' }
      }
    ]
  },
  { path: '/:pathMatch(.*)*', redirect: '/dashboard' }
]

const router = createRouter({
  history: createWebHistory(),
  routes
})

let profilePromise: Promise<void> | null = null

router.beforeEach(async (to) => {
  const user = useUserStore()
  if (to.meta.public) {
    return true
  }
  if (!user.isLogin) {
    return { path: '/login', query: { redirect: to.fullPath } }
  }
  // 每次页面加载时从后端同步最新角色与权限，避免角色权限调整后本地缓存过期
  if (!profilePromise) {
    profilePromise = user
      .fetchProfile()
      .then(() => undefined)
      .catch(() => undefined)
  }
  await profilePromise
  if (!user.isLogin) {
    return { path: '/login', query: { redirect: to.fullPath } }
  }
  const perm = to.meta.perm as string | undefined
  if (perm) {
    const allowed = perm === 'ROLE_ADMIN' ? user.isAdmin : user.hasPerm(perm)
    if (!allowed) {
      return { path: '/403' }
    }
  }
  return true
})

router.afterEach((to) => {
  const title = (to.meta.title as string) || ''
  document.title = title ? `${title} · 数据采集平台` : '数据采集平台'
})

export default router
