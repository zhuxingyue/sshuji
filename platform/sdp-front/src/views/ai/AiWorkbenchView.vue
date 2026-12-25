<template>
  <div class="page ai-workbench">
    <SdPageHeader title="AI 工作台" subtitle="按角色智能对话 · 查询真实数据 · 高危操作人工确认">
      <template #actions>
        <el-button :icon="Plus" :disabled="ai.sending" @click="ai.newSession()">新对话</el-button>
        <el-button :icon="Refresh" :loading="loadingSessions" @click="refreshSessions">刷新会话</el-button>
      </template>
    </SdPageHeader>

    <div class="wb-grid">
      <!-- 左：会话记录 -->
      <aside class="wb-col sessions">
        <div class="col-head">
          <span class="col-title">会话记录</span>
          <span class="col-count">{{ ai.sessions.length }}</span>
        </div>
        <div class="session-search">
          <el-input
            v-model="keyword"
            size="small"
            clearable
            placeholder="搜索会话标题/内容"
            :prefix-icon="Search"
            @input="onSearchInput"
            @clear="onSearchInput"
          />
        </div>
        <div class="session-list">
          <div v-if="!loadingSessions && !ai.sessions.length" class="session-empty">
            <el-empty :description="ai.sessionKeyword ? '未找到匹配的会话' : '暂无历史会话'" :image-size="54" />
          </div>
          <div
            v-for="s in ai.sessions"
            :key="s.sessionId"
            class="session-item"
            :class="{ active: s.sessionId === ai.activeSessionId, pinned: s.pinned }"
            @click="ai.selectSession(s.sessionId)"
          >
            <div class="session-main">
              <div class="session-title">
                <el-icon v-if="s.pinned" class="pin-flag"><StarFilled /></el-icon>
                <span class="title-text">{{ s.title || '新对话' }}</span>
              </div>
              <div class="session-sub">
                <span>{{ fmtTime(s.updateTime) }}</span>
                <span v-if="s.messageCount">{{ s.messageCount }} 条消息</span>
                <span v-if="s.roleCode">{{ skillName(s.roleCode) }}</span>
              </div>
            </div>
            <div class="session-actions">
              <el-tooltip :content="s.pinned ? '取消置顶' : '置顶'" placement="top">
                <el-button
                  class="session-act"
                  text
                  size="small"
                  :icon="s.pinned ? StarFilled : Star"
                  @click.stop="ai.togglePin(s)"
                />
              </el-tooltip>
              <el-tooltip content="重命名" placement="top">
                <el-button
                  class="session-act"
                  text
                  size="small"
                  :icon="EditPen"
                  @click.stop="renameSession(s)"
                />
              </el-tooltip>
              <el-tooltip content="导出 Markdown" placement="top">
                <el-button
                  class="session-act"
                  text
                  size="small"
                  :icon="Download"
                  @click.stop="exportSession(s)"
                />
              </el-tooltip>
              <el-tooltip content="删除" placement="top">
                <el-button
                  class="session-act del"
                  text
                  size="small"
                  :icon="Delete"
                  @click.stop="removeSession(s)"
                />
              </el-tooltip>
            </div>
          </div>
        </div>
      </aside>

      <!-- 中：对话面板 -->
      <section class="wb-col chat">
        <AiChatPanel />
      </section>

      <!-- 右：技能与说明 -->
      <aside class="wb-col side">
        <div class="side-card">
          <div class="side-title">当前技能</div>
          <div class="skill-head">
            <span class="skill-badge"><el-icon><component :is="iconOf(ai.currentSkill.icon)" /></el-icon></span>
            <div class="skill-text">
              <div class="skill-name">{{ ai.currentSkill.name }}</div>
              <div class="skill-desc">{{ ai.currentSkill.description }}</div>
            </div>
          </div>
          <div class="side-sub">切换角色</div>
          <div class="skill-list">
            <button
              v-for="s in AI_SKILLS"
              :key="s.code"
              class="skill-item"
              :class="{ active: s.code === ai.effectiveRoleCode }"
              @click="ai.setRole(s.code)"
            >
              <span class="si-icon"><el-icon><component :is="iconOf(s.icon)" /></el-icon></span>
              <span class="si-main">
                <span class="si-name">{{ s.name }}</span>
                <span class="si-desc">{{ s.description }}</span>
              </span>
            </button>
          </div>
        </div>

        <div class="side-card">
          <div class="side-title">快捷提问</div>
          <div class="quick-list">
            <button
              v-for="chip in ai.currentSkill.chips"
              :key="chip.label"
              class="quick-item"
              :disabled="ai.sending"
              @click="ai.sendMessage(chip.prompt)"
            >
              <el-icon><ChatLineRound /></el-icon>
              <span>{{ chip.label }}</span>
            </button>
          </div>
        </div>

        <div class="side-card">
          <div class="side-title usage-title">
            <span>用量与配额</span>
            <el-button
              text
              size="small"
              :icon="Refresh"
              :loading="ai.usageLoading"
              @click="ai.loadUsage()"
            />
          </div>
          <template v-if="ai.usage">
            <template v-if="ai.usage.quotaEnabled && ai.usage.quota">
              <div class="usage-row">
                <span>今日 Token</span>
                <span class="usage-num">
                  {{ fmtNum(ai.usage.quota.used) }} / {{ fmtNum(ai.usage.quota.limit) }}
                </span>
              </div>
              <el-progress
                :percentage="quotaPercent"
                :stroke-width="6"
                :status="quotaStatus"
                :show-text="false"
              />
              <div class="usage-note" :class="{ warn: quotaPercent >= 100 }">
                <template v-if="quotaPercent >= 100">今日配额已用尽，请明日再试或改走人工流程</template>
                <template v-else>
                  剩余 {{ fmtNum(ai.usage.quota.remaining) }} tokens · 限流
                  {{ ai.usage.rateLimitPerMinute }} 次/分钟
                </template>
              </div>
            </template>
            <div v-else class="usage-note">对话配额未开启（不限制 Token 消耗）</div>
            <div class="usage-sub">最近按日对话用量</div>
            <div v-if="!ai.usage.days?.length" class="usage-empty">暂无记录</div>
            <div v-for="d in ai.usage.days" :key="d.day" class="usage-day">
              <span>{{ String(d.day || '').slice(5) }}</span>
              <span>{{ fmtNum(d.tokens) }} tokens · {{ d.messages }} 条</span>
            </div>
          </template>
          <div v-else class="usage-empty">{{ ai.usageLoading ? '加载中…' : '暂无法获取用量' }}</div>
        </div>

        <div class="side-card">
          <div class="side-title">使用说明</div>
          <ul class="tip-list">
            <li v-for="(tip, idx) in ai.currentSkill.tips" :key="idx">{{ tip }}</li>
          </ul>
          <div class="ai-status">
            <span class="status-dot" :class="healthState" />
            <span>{{ healthText }}</span>
          </div>
        </div>
      </aside>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import dayjs from 'dayjs'
import {
  ChatDotRound,
  ChatLineRound,
  Cpu,
  DataAnalysis,
  Delete,
  DocumentAdd,
  Download,
  EditPen,
  Plus,
  Refresh,
  Search,
  Stamp,
  Star,
  StarFilled
} from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import AiChatPanel from '@/components/ai/AiChatPanel.vue'
import { agentHealth } from '@/api/agent'
import type { AgentSession } from '@/api/agent'
import { useAiStore } from '@/stores/ai'
import { AI_SKILLS } from '@/utils/aiSkills'

const ai = useAiStore()
const loadingSessions = ref(false)
const keyword = ref(ai.sessionKeyword)
let searchTimer: ReturnType<typeof setTimeout> | null = null
const HEALTH_ICONS: Record<string, any> = {
  ChatDotRound,
  DocumentAdd,
  Cpu,
  Stamp,
  DataAnalysis
}
const healthStatus = ref<{ ok: boolean; text: string } | null>(null)

const healthState = computed(() => {
  if (!healthStatus.value) return 'unknown'
  return healthStatus.value.ok ? 'ok' : 'bad'
})
const quotaPercent = computed(() => {
  const q = ai.usage?.quota
  if (!q || !q.limit || q.limit <= 0) return 0
  return Math.min(100, Math.round(((q.used || 0) / q.limit) * 100))
})
const quotaStatus = computed(() => {
  if (quotaPercent.value >= 100) return 'exception'
  if (quotaPercent.value >= 80) return 'warning'
  return 'success'
})

function fmtNum(value?: number | null): string {
  const n = Number(value || 0)
  return Number.isFinite(n) ? n.toLocaleString('zh-CN') : '0'
}

function onSearchInput() {
  if (searchTimer) clearTimeout(searchTimer)
  searchTimer = setTimeout(() => {
    ai.searchSessions(keyword.value)
  }, 300)
}

async function renameSession(session: AgentSession) {
  try {
    const { value } = await ElMessageBox.prompt('请输入新的会话标题（最多 60 字）', '重命名会话', {
      confirmButtonText: '保存',
      cancelButtonText: '取消',
      inputValue: session.title || '',
      inputValidator: (v: string) => {
        const t = (v || '').trim()
        if (!t) return '标题不能为空'
        if (t.length > 60) return '标题最多 60 个字符'
        return true
      }
    })
    await ai.renameSession(session.sessionId, value)
  } catch {
    /* 取消重命名 */
  }
}

async function exportSession(session: AgentSession) {
  try {
    await ai.exportSession(session.sessionId)
    ElMessage.success('已导出 Markdown 文件')
  } catch {
    /* 拦截器已提示 */
  }
}
const healthText = computed(() => {
  if (!healthStatus.value) return 'AI 服务状态检测中…'
  return healthStatus.value.text
})

function iconOf(name: string) {
  return HEALTH_ICONS[name] || ChatDotRound
}

function skillName(code?: string): string {
  return AI_SKILLS.find((s) => s.code === code)?.name || code || ''
}

function fmtTime(value?: string): string {
  if (!value) return ''
  const d = dayjs(value)
  return d.isValid() ? d.format('MM-DD HH:mm') : String(value)
}

async function refreshSessions() {
  loadingSessions.value = true
  try {
    await ai.loadSessions()
  } finally {
    loadingSessions.value = false
  }
}

async function removeSession(session: AgentSession) {
  try {
    await ElMessageBox.confirm(`确认删除会话「${session.title || '新对话'}」？删除后不可恢复。`, '删除会话', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  await ai.deleteSession(session.sessionId)
}

async function checkHealth() {
  try {
    const data = await agentHealth()
    const ok = data?.harnessEnabled !== false && data?.chatEnabled !== false
    const model = data?.model ? ` · 模型 ${data.model}` : ''
    healthStatus.value = {
      ok,
      text: ok ? `AI 服务在线${model}` : '模型未配置，AI 助手暂不可用'
    }
  } catch {
    healthStatus.value = { ok: false, text: 'AI 服务不可达或无权访问' }
  }
}

onMounted(() => {
  refreshSessions()
  checkHealth()
  ai.loadUsage()
})

onUnmounted(() => {
  if (searchTimer) clearTimeout(searchTimer)
})
</script>

<style scoped>
.wb-grid {
  display: grid;
  grid-template-columns: 248px minmax(0, 1fr) 300px;
  gap: 12px;
  height: calc(100vh - 198px);
  min-height: 540px;
}
.wb-col {
  min-height: 0;
  display: flex;
  flex-direction: column;
  background: var(--sdp-surface);
  border: 1px solid var(--sdp-border);
  border-radius: var(--sdp-card-radius);
  box-shadow: var(--sdp-shadow-1);
  overflow: hidden;
}
.wb-col.chat {
  background: transparent;
  border: none;
  box-shadow: none;
  border-radius: 0;
  overflow: hidden;
  padding: 0;
}
.wb-col.chat > :deep(*) {
  flex: 1;
  min-height: 0;
  border: 1px solid var(--sdp-border);
  box-shadow: var(--sdp-shadow-1);
}

/* 会话列表 */
.col-head {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 12px 14px;
  border-bottom: 1px solid var(--sdp-border);
  background: linear-gradient(90deg, rgba(37, 99, 235, 0.06), transparent);
}
.col-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--sdp-text);
}
.col-count {
  font-size: 11px;
  color: var(--sdp-muted);
  background: rgba(100, 116, 139, 0.12);
  border-radius: 999px;
  padding: 1px 7px;
}
.session-search {
  flex-shrink: 0;
  padding: 8px 10px 4px;
}
.session-list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 8px;
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.session-empty {
  padding-top: 26px;
}
.session-item {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 8px 10px;
  border-radius: 10px;
  cursor: pointer;
  border: 1px solid transparent;
  transition: background 0.16s ease, border-color 0.16s ease;
}
.session-item:hover {
  background: rgba(37, 99, 235, 0.05);
}
.session-item.active {
  background: linear-gradient(90deg, rgba(37, 99, 235, 0.1), rgba(6, 182, 212, 0.05));
  border-color: rgba(37, 99, 235, 0.22);
}
.session-main {
  flex: 1;
  min-width: 0;
}
.session-title {
  display: flex;
  align-items: center;
  gap: 4px;
  font-size: 12.5px;
  font-weight: 500;
  color: var(--sdp-text);
  min-width: 0;
}
.pin-flag {
  flex-shrink: 0;
  font-size: 12px;
  color: var(--sdp-warning);
}
.title-text {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.session-sub {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 3px;
  font-size: 11px;
  color: var(--sdp-muted);
}
.session-actions {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  gap: 0;
  opacity: 0;
  transition: opacity 0.16s ease;
}
.session-item:hover .session-actions,
.session-item.active .session-actions,
.session-item.pinned .session-actions {
  opacity: 1;
}
.session-act {
  padding: 4px;
  margin-left: 0;
  color: var(--sdp-muted);
}
.session-act:hover {
  color: var(--sdp-primary);
}
.session-act.del:hover {
  color: var(--sdp-danger);
}

/* 右侧栏 */
.side {
  gap: 10px;
  background: transparent;
  border: none;
  box-shadow: none;
  overflow-y: auto;
  padding-right: 2px;
}
.side-card {
  position: relative;
  flex-shrink: 0;
  background: var(--sdp-surface);
  border: 1px solid var(--sdp-border);
  border-radius: var(--sdp-card-radius);
  box-shadow: var(--sdp-shadow-1);
  padding: 12px 14px;
}
.side-card::before {
  content: '';
  position: absolute;
  inset: 0 0 auto 0;
  height: 2px;
  border-radius: var(--sdp-card-radius) var(--sdp-card-radius) 0 0;
  background: var(--sdp-gradient-line);
  opacity: 0.85;
}
.side-title {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--sdp-text);
  letter-spacing: 0.02em;
  margin-bottom: 10px;
}
.side-sub {
  margin: 12px 0 6px;
  font-size: 11.5px;
  color: var(--sdp-muted);
}
.skill-head {
  display: flex;
  align-items: flex-start;
  gap: 10px;
}
.skill-badge {
  flex-shrink: 0;
  width: 34px;
  height: 34px;
  border-radius: 10px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 16px;
  color: #fff;
  background: var(--sdp-gradient);
  box-shadow: 0 10px 20px -12px rgba(37, 99, 235, 0.9);
}
.skill-text {
  min-width: 0;
}
.skill-name {
  font-size: 13.5px;
  font-weight: 700;
  color: var(--sdp-text);
}
.skill-desc {
  margin-top: 3px;
  font-size: 11.5px;
  line-height: 1.5;
  color: var(--sdp-muted);
}
.skill-list {
  display: flex;
  flex-direction: column;
  gap: 5px;
}
.skill-item {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  width: 100%;
  text-align: left;
  padding: 7px 9px;
  border-radius: 9px;
  border: 1px solid transparent;
  background: transparent;
  cursor: pointer;
  font-family: inherit;
  transition: all 0.16s ease;
}
.skill-item:hover {
  background: rgba(37, 99, 235, 0.05);
}
.skill-item.active {
  background: linear-gradient(90deg, rgba(37, 99, 235, 0.1), rgba(6, 182, 212, 0.04));
  border-color: rgba(37, 99, 235, 0.24);
}
.si-icon {
  flex-shrink: 0;
  width: 24px;
  height: 24px;
  border-radius: 7px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 13px;
  color: var(--sdp-primary);
  background: rgba(37, 99, 235, 0.1);
}
.skill-item.active .si-icon {
  color: #fff;
  background: var(--sdp-gradient);
}
.si-main {
  display: flex;
  flex-direction: column;
  min-width: 0;
  gap: 2px;
}
.si-name {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--sdp-text);
}
.si-desc {
  font-size: 11px;
  line-height: 1.45;
  color: var(--sdp-muted);
}
.quick-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.quick-item {
  display: flex;
  align-items: center;
  gap: 7px;
  width: 100%;
  text-align: left;
  padding: 8px 10px;
  border-radius: 9px;
  border: 1px solid rgba(37, 99, 235, 0.16);
  background: rgba(248, 251, 255, 0.9);
  color: var(--sdp-primary);
  font-size: 12px;
  cursor: pointer;
  font-family: inherit;
  transition: all 0.16s ease;
}
.quick-item:hover:not(:disabled) {
  background: var(--sdp-primary-soft);
  border-color: rgba(37, 99, 235, 0.38);
  transform: translateX(2px);
}
.quick-item:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
.quick-item .el-icon {
  flex-shrink: 0;
  font-size: 13px;
}
.tip-list {
  margin: 0;
  padding-left: 16px;
  color: var(--sdp-text-sub);
  font-size: 12px;
  line-height: 1.65;
}
.tip-list li {
  margin-bottom: 4px;
}
/* 用量与配额 */
.usage-title {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 6px;
}
.usage-title .el-button {
  padding: 2px;
}
.usage-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12px;
  color: var(--sdp-text-sub);
  margin-bottom: 6px;
}
.usage-num {
  font-weight: 600;
  color: var(--sdp-text);
}
.usage-note {
  margin-top: 6px;
  font-size: 11px;
  line-height: 1.5;
  color: var(--sdp-muted);
}
.usage-note.warn {
  color: var(--sdp-danger);
}
.usage-sub {
  margin: 10px 0 4px;
  font-size: 11.5px;
  color: var(--sdp-muted);
}
.usage-empty {
  font-size: 11.5px;
  color: var(--sdp-muted);
}
.usage-day {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 3px 0;
  font-size: 11.5px;
  color: var(--sdp-text-sub);
  border-bottom: 1px dashed rgba(15, 23, 42, 0.06);
}
.usage-day:last-child {
  border-bottom: none;
}
.ai-status {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px dashed rgba(15, 23, 42, 0.08);
  font-size: 11.5px;
  color: var(--sdp-muted);
}
.status-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #cbd5e1;
  flex-shrink: 0;
}
.status-dot.ok {
  background: var(--sdp-success);
  box-shadow: 0 0 0 3px rgba(16, 185, 129, 0.16);
}
.status-dot.bad {
  background: var(--sdp-danger);
  box-shadow: 0 0 0 3px rgba(239, 68, 68, 0.16);
}
.status-dot.unknown {
  background: var(--sdp-warning);
}

@media (max-width: 1280px) {
  .wb-grid {
    grid-template-columns: 220px minmax(0, 1fr);
  }
  .wb-col.side {
    display: none;
  }
}
@media (max-width: 860px) {
  .wb-grid {
    grid-template-columns: minmax(0, 1fr);
    height: calc(100vh - 190px);
  }
  .wb-col.sessions {
    display: none;
  }
}
</style>
