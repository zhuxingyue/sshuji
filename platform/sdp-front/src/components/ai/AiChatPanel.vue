<template>
  <div class="ai-chat">
    <header class="chat-head">
      <div class="head-left">
        <el-select
          :model-value="ai.effectiveRoleCode"
          size="small"
          class="role-select"
          placeholder="选择助手角色"
          @change="(v: string) => ai.setRole(v)"
        >
          <el-option v-for="s in AI_SKILLS" :key="s.code" :label="s.name" :value="s.code" />
        </el-select>
        <el-tag
          v-if="ai.activeContextLabel"
          size="small"
          type="primary"
          effect="plain"
          closable
          class="context-tag"
          @close="ai.clearContext()"
        >
          {{ ai.activeContextLabel }}
        </el-tag>
      </div>
      <div class="head-right">
        <el-tooltip content="新对话" placement="bottom">
          <el-button text size="small" :icon="Plus" :disabled="ai.sending" @click="ai.newSession()" />
        </el-tooltip>
      </div>
    </header>

    <div ref="scrollRef" class="chat-body">
      <div v-if="!ai.messages.length" class="welcome">
        <div class="welcome-badge"><el-icon><MagicStick /></el-icon></div>
        <div class="welcome-title">{{ ai.currentSkill.name }}</div>
        <div class="welcome-desc">{{ ai.currentSkill.description }}</div>
        <div class="welcome-chips">
          <button
            v-for="chip in ai.currentSkill.chips"
            :key="chip.label"
            class="chip"
            :disabled="ai.sending"
            @click="sendChip(chip.prompt)"
          >
            {{ chip.label }}
          </button>
        </div>
        <div class="welcome-tips">
          <el-icon><InfoFilled /></el-icon>
          <span>AI 基于平台真实数据与你的权限作答；创建需求/数据源、关联、映射、建任务、触发执行、更新质量规则等高危操作需点击确认卡片后才会执行。</span>
        </div>
      </div>

      <div v-for="m in ai.messages" :key="m.id" class="msg-row" :class="m.role">
        <template v-if="m.role === 'assistant'">
          <div class="avatar ai"><el-icon><MagicStick /></el-icon></div>
          <div class="bubble-col">
            <div class="bubble assistant">
              <div v-if="m.tools?.length" class="tool-steps">
                <div
                  v-for="(t, idx) in m.tools"
                  :key="idx"
                  class="tool-step"
                  :class="{ fail: t.closed && t.ok === false, pending: t.pendingConfirm }"
                >
                  <el-icon v-if="!t.closed" class="is-loading"><Loading /></el-icon>
                  <el-icon v-else-if="t.pendingConfirm"><Clock /></el-icon>
                  <el-icon v-else-if="t.ok === false"><CircleClose /></el-icon>
                  <el-icon v-else><CircleCheck /></el-icon>
                  <span class="step-label">{{ t.label }}</span>
                  <span v-if="t.summary" class="step-summary">{{ t.summary }}</span>
                  <span v-if="t.elapsedMs !== undefined" class="step-ms">{{ t.elapsedMs }}ms</span>
                </div>
              </div>

              <div v-if="m.content" class="md-body" v-html="renderMarkdown(m.content)" />
              <div v-if="m.streaming && !m.content" class="thinking">
                <span class="dots"><i /><i /><i /></span>
                <span>{{ m.statusText || '正在思考…' }}</span>
              </div>
              <span v-else-if="m.streaming" class="stream-cursor" />

              <template v-if="m.cards?.length">
                <AiCard v-for="(c, idx) in m.cards" :key="idx" :card="c" />
              </template>

              <template v-if="m.confirms?.length">
                <div v-for="cf in m.confirms" :key="cf.id" class="confirm-card" :class="cf.status">
                  <div class="cf-head">
                    <el-tag size="small" type="danger" effect="dark" round>高危操作确认</el-tag>
                    <span class="cf-title">{{ cf.label }}</span>
                  </div>
                  <div v-if="cf.summary" class="cf-summary">{{ cf.summary }}</div>
                  <pre v-if="cf.args && Object.keys(cf.args).length" class="cf-args">{{ prettyArgs(cf) }}</pre>
                  <div class="cf-actions">
                    <template v-if="cf.status === 'pending'">
                      <el-button type="danger" size="small" @click="ai.confirmAction(m, cf)">确认执行</el-button>
                      <el-button size="small" @click="ai.cancelConfirm(m, cf)">取消</el-button>
                    </template>
                    <template v-else-if="cf.status === 'running'">
                      <el-button type="danger" size="small" loading>执行中…</el-button>
                    </template>
                    <template v-else-if="cf.status === 'done'">
                      <el-tag size="small" type="success" round>已确认执行</el-tag>
                    </template>
                    <template v-else-if="cf.status === 'failed'">
                      <span class="cf-error">执行失败：{{ cf.error || '未知错误' }}</span>
                      <el-button type="danger" size="small" @click="ai.confirmAction(m, cf)">重试</el-button>
                      <el-button size="small" @click="ai.cancelConfirm(m, cf)">取消</el-button>
                    </template>
                    <template v-else>
                      <el-tag size="small" type="info" round>已取消</el-tag>
                    </template>
                  </div>
                </div>
              </template>

              <div v-if="m.error" class="msg-error-row">
                <el-alert
                  class="msg-error"
                  type="error"
                  :closable="false"
                  show-icon
                  :title="m.error"
                />
                <el-button
                  v-if="canRetry(m)"
                  class="msg-retry"
                  size="small"
                  type="primary"
                  plain
                  :icon="RefreshRight"
                  :disabled="ai.sending"
                  @click="ai.retryLast()"
                >
                  重试
                </el-button>
              </div>
              <div v-if="m.cancelled" class="cancelled-tip">
                <span>已停止生成</span>
                <el-button
                  v-if="canRetry(m)"
                  text
                  size="small"
                  type="primary"
                  :icon="RefreshRight"
                  :disabled="ai.sending"
                  @click="ai.retryLast()"
                >
                  重新生成
                </el-button>
              </div>
              <div v-if="!m.streaming && (m.model || (m.tokens && m.tokens > 0) || m.traceId)" class="msg-foot">
                <span v-if="m.model">{{ m.model }}</span>
                <span v-if="m.tokens">{{ m.tokens }} tokens</span>
                <span v-if="m.traceId" class="mono">{{ m.traceId }}</span>
              </div>
            </div>
          </div>
        </template>
        <template v-else>
          <div class="bubble-col user-col">
            <div class="bubble user">{{ m.content }}</div>
            <div class="avatar user"><el-icon><User /></el-icon></div>
          </div>
        </template>
      </div>
    </div>

    <footer class="chat-input">
      <el-input
        v-model="input"
        type="textarea"
        :rows="2"
        resize="none"
        :disabled="ai.sending"
        :placeholder="placeholder"
        @keydown="onKeydown"
      />
      <div class="input-actions">
        <span class="input-hint">Enter 发送 · Shift+Enter 换行</span>
        <div class="input-btns">
          <el-button v-if="ai.sending" type="danger" plain :icon="VideoPause" @click="ai.stop()">停止</el-button>
          <el-button v-else type="primary" :icon="Promotion" :disabled="!input.trim()" @click="submit">发送</el-button>
        </div>
      </div>
    </footer>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import {
  CircleCheck,
  CircleClose,
  Clock,
  InfoFilled,
  Loading,
  MagicStick,
  Plus,
  Promotion,
  RefreshRight,
  User,
  VideoPause
} from '@element-plus/icons-vue'
import AiCard from '@/components/ai/AiCard.vue'
import { useAiStore, type ChatMessage } from '@/stores/ai'
import { AI_SKILLS } from '@/utils/aiSkills'
import { renderMarkdown } from '@/utils/markdown'

const ai = useAiStore()
const input = ref('')
const scrollRef = ref<HTMLElement | null>(null)

const placeholder = computed(() => `向${ai.currentSkill.name}描述你的问题…`)

/** 仅最后一条且失败/已停止的助手消息可重试，避免误触历史消息 */
function canRetry(m: ChatMessage): boolean {
  const last = ai.messages[ai.messages.length - 1]
  return m === last && !m.streaming && (Boolean(m.error) || Boolean(m.cancelled))
}

function submit() {
  const text = input.value.trim()
  if (!text || ai.sending) return
  input.value = ''
  ai.sendMessage(text)
}

function sendChip(prompt: string) {
  if (ai.sending) return
  ai.sendMessage(prompt)
}

function onKeydown(e: KeyboardEvent) {
  if (e.key !== 'Enter' || e.shiftKey) return
  if (e.isComposing || e.keyCode === 229) return
  e.preventDefault()
  submit()
}

function prettyArgs(cf: { tool?: string; args: Record<string, any> }): string {
  const args = cf.args || {}
  try {
    if (cf.tool === 'create_demand') {
      const fields = Array.isArray(args.fields) ? args.fields : []
      const names = fields
        .slice(0, 12)
        .map((f: any) => String(f?.resultField || ''))
        .filter(Boolean)
      const fieldPreview = names.length
        ? `${names.join('、')}${fields.length > names.length ? ' 等' : ''}（共 ${fields.length} 个）`
        : `共 ${fields.length} 个`
      const usage = Array.isArray(args.usageLimit)
        ? (args.usageLimit.length ? args.usageLimit.join('、') : '不限制')
        : (args.usageLimit || '不限制')
      return JSON.stringify(
        {
          需求名称: args.demandName || '-',
          优先级: `P${args.priority || 3}`,
          授权依据: args.authBasis || '-',
          允许用途: usage,
          共享范围: args.shareScope || '部门内',
          涉及数据出境: args.crossBorder ? '是' : '否',
          字段预览: fieldPreview
        },
        null,
        2
      )
    }
    return JSON.stringify(args, null, 2)
  } catch {
    return String(args)
  }
}

function scrollToBottom() {
  nextTick(() => {
    const el = scrollRef.value
    if (el) el.scrollTop = el.scrollHeight
  })
}

watch(
  () => ai.messages,
  () => scrollToBottom(),
  { deep: true }
)
watch(
  () => ai.activeSessionId,
  () => scrollToBottom()
)
watch(
  () => ai.queuedPrompt,
  (text) => {
    if (!text) return
    input.value = text
    ai.clearQueuedPrompt()
  },
  { immediate: true }
)
onMounted(scrollToBottom)
</script>

<style scoped>
.ai-chat {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
  background: linear-gradient(180deg, #f8fbff 0%, #f1f6fd 100%);
  border-radius: var(--sdp-card-radius);
  overflow: hidden;
}

/* 顶部工具栏 */
.chat-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 10px 14px;
  background: rgba(255, 255, 255, 0.86);
  backdrop-filter: blur(10px);
  border-bottom: 1px solid var(--sdp-border);
  flex-shrink: 0;
}
.head-left {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  flex-wrap: wrap;
}
.role-select {
  width: 140px;
}
.context-tag {
  max-width: 240px;
  overflow: hidden;
  text-overflow: ellipsis;
}
.head-right {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
}

/* 消息区 */
.chat-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 16px 14px 10px;
  scroll-behavior: smooth;
}

/* 欢迎态 */
.welcome {
  display: flex;
  flex-direction: column;
  align-items: center;
  text-align: center;
  padding: 34px 16px 20px;
}
.welcome-badge {
  width: 52px;
  height: 52px;
  border-radius: 16px;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 24px;
  color: #fff;
  background: var(--sdp-gradient);
  box-shadow: 0 14px 30px -14px rgba(37, 99, 235, 0.9), inset 0 0 0 1px rgba(255, 255, 255, 0.25);
  margin-bottom: 12px;
}
.welcome-title {
  font-size: 16px;
  font-weight: 700;
  color: var(--sdp-text);
  letter-spacing: 0.01em;
}
.welcome-desc {
  margin-top: 6px;
  font-size: 12.5px;
  line-height: 1.6;
  color: var(--sdp-muted);
  max-width: 420px;
}
.welcome-chips {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 8px;
  margin-top: 16px;
}
.chip {
  cursor: pointer;
  border: 1px solid rgba(37, 99, 235, 0.22);
  background: rgba(255, 255, 255, 0.9);
  color: var(--sdp-primary);
  font-size: 12.5px;
  padding: 7px 13px;
  border-radius: 999px;
  transition: all 0.18s ease;
  font-family: inherit;
}
.chip:hover:not(:disabled) {
  background: var(--sdp-primary-soft);
  border-color: rgba(37, 99, 235, 0.45);
  transform: translateY(-1px);
  box-shadow: 0 8px 18px -12px rgba(37, 99, 235, 0.7);
}
.chip:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
.welcome-tips {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  margin-top: 20px;
  padding: 9px 12px;
  border-radius: 10px;
  background: rgba(37, 99, 235, 0.06);
  color: var(--sdp-muted);
  font-size: 11.5px;
  line-height: 1.55;
  text-align: left;
  max-width: 460px;
}
.welcome-tips .el-icon {
  flex-shrink: 0;
  margin-top: 2px;
  color: var(--sdp-primary);
}

/* 消息气泡 */
.msg-row {
  display: flex;
  gap: 8px;
  margin-bottom: 16px;
  animation: msg-in 0.22s ease;
}
@keyframes msg-in {
  from {
    opacity: 0;
    transform: translateY(4px);
  }
  to {
    opacity: 1;
    transform: none;
  }
}
.msg-row.assistant {
  align-items: flex-start;
}
.msg-row.user {
  justify-content: flex-end;
}
.avatar {
  flex: 0 0 28px;
  width: 28px;
  height: 28px;
  border-radius: 9px;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 14px;
  color: #fff;
}
.avatar.ai {
  background: var(--sdp-gradient);
  box-shadow: 0 6px 14px -8px rgba(37, 99, 235, 0.9);
}
.avatar.user {
  background: linear-gradient(135deg, #64748b, #94a3b8);
}
.bubble-col {
  min-width: 0;
}
.msg-row.assistant .bubble-col {
  flex: 1;
  max-width: calc(100% - 36px);
}
.msg-row.user .bubble-col {
  max-width: 88%;
}
.user-col {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  justify-content: flex-end;
}
.bubble {
  font-size: 13px;
  line-height: 1.65;
  word-break: break-word;
}
.bubble.assistant {
  background: #fff;
  border: 1px solid var(--sdp-border);
  border-radius: 4px 14px 14px 14px;
  padding: 10px 12px;
  box-shadow: 0 6px 18px -16px rgba(15, 23, 42, 0.5);
  width: 100%;
}
.bubble.user {
  background: var(--sdp-gradient);
  color: #fff;
  border-radius: 14px 4px 14px 14px;
  padding: 9px 13px;
  white-space: pre-wrap;
  box-shadow: 0 10px 22px -14px rgba(37, 99, 235, 0.9);
}

/* 工具步骤 */
.tool-steps {
  display: flex;
  flex-direction: column;
  gap: 5px;
  margin-bottom: 8px;
}
.tool-step {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 5px 9px;
  border-radius: 8px;
  background: rgba(241, 245, 249, 0.85);
  border: 1px solid rgba(15, 23, 42, 0.05);
  font-size: 12px;
  color: var(--sdp-text-sub);
  min-width: 0;
}
.tool-step .el-icon {
  flex-shrink: 0;
  color: var(--sdp-primary);
}
.tool-step.fail .el-icon {
  color: var(--sdp-danger);
}
.tool-step.pending {
  background: rgba(254, 243, 199, 0.75);
  border-color: rgba(245, 158, 11, 0.28);
}
.tool-step.pending .el-icon {
  color: var(--sdp-warning);
}
.step-label {
  font-weight: 600;
  color: var(--sdp-text);
  flex-shrink: 0;
}
.step-summary {
  flex: 1;
  min-width: 0;
  color: var(--sdp-muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.step-ms {
  flex-shrink: 0;
  font-size: 11px;
  color: var(--sdp-muted);
  font-variant-numeric: tabular-nums;
}

/* 流式思考与光标 */
.thinking {
  display: flex;
  align-items: center;
  gap: 8px;
  color: var(--sdp-muted);
  font-size: 12.5px;
  padding: 2px 0;
}
.dots {
  display: inline-flex;
  gap: 3px;
}
.dots i {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--sdp-primary);
  animation: dot-bounce 1.2s infinite ease-in-out;
}
.dots i:nth-child(2) {
  animation-delay: 0.15s;
}
.dots i:nth-child(3) {
  animation-delay: 0.3s;
}
@keyframes dot-bounce {
  0%,
  60%,
  100% {
    opacity: 0.35;
    transform: translateY(0);
  }
  30% {
    opacity: 1;
    transform: translateY(-3px);
  }
}
.stream-cursor {
  display: inline-block;
  width: 7px;
  height: 13px;
  margin-left: 2px;
  border-radius: 2px;
  background: var(--sdp-primary);
  vertical-align: -2px;
  animation: cursor-blink 0.9s steps(2, start) infinite;
}
@keyframes cursor-blink {
  50% {
    opacity: 0;
  }
}

/* Markdown 渲染 */
.md-body {
  font-size: 13px;
  line-height: 1.7;
  color: var(--sdp-text);
}
.md-body :deep(p) {
  margin: 0 0 6px;
}
.md-body :deep(p:last-child) {
  margin-bottom: 0;
}
.md-body :deep(h3),
.md-body :deep(h4),
.md-body :deep(h5),
.md-body :deep(h6) {
  margin: 10px 0 6px;
  font-size: 13.5px;
  font-weight: 700;
  color: var(--sdp-text);
}
.md-body :deep(ul),
.md-body :deep(ol) {
  margin: 4px 0 8px;
  padding-left: 18px;
}
.md-body :deep(li) {
  margin: 2px 0;
}
.md-body :deep(strong) {
  font-weight: 600;
  color: #0b1220;
}
.md-body :deep(code.md-inline-code) {
  font-family: 'SFMono-Regular', Consolas, 'Liberation Mono', monospace;
  font-size: 12px;
  background: rgba(37, 99, 235, 0.08);
  color: #1d4ed8;
  padding: 1px 5px;
  border-radius: 5px;
}
.md-body :deep(pre.md-code) {
  margin: 8px 0;
  padding: 10px 12px;
  border-radius: 10px;
  background: linear-gradient(160deg, #0b1220, #111c33);
  color: #cbd5e1;
  overflow-x: auto;
  font-size: 12px;
  line-height: 1.6;
}
.md-body :deep(blockquote) {
  margin: 6px 0;
  padding: 4px 10px;
  border-left: 3px solid rgba(37, 99, 235, 0.4);
  background: rgba(37, 99, 235, 0.04);
  color: var(--sdp-text-sub);
  border-radius: 0 8px 8px 0;
}
.md-body :deep(hr) {
  border: none;
  border-top: 1px dashed rgba(15, 23, 42, 0.12);
  margin: 8px 0;
}
.md-body :deep(.md-table-wrap) {
  overflow-x: auto;
  margin: 8px 0;
}
.md-body :deep(.md-table) {
  width: 100%;
  border-collapse: collapse;
  font-size: 12px;
}
.md-body :deep(.md-table th),
.md-body :deep(.md-table td) {
  border: 1px solid rgba(15, 23, 42, 0.08);
  padding: 5px 8px;
  text-align: left;
  vertical-align: top;
}
.md-body :deep(.md-table th) {
  background: #f1f6fd;
  font-weight: 600;
  color: var(--sdp-text-sub);
}
.md-body :deep(a) {
  color: var(--sdp-primary);
  text-decoration: none;
}
.md-body :deep(a:hover) {
  text-decoration: underline;
}

/* 确认卡片 */
.confirm-card {
  margin-top: 10px;
  border: 1px solid rgba(239, 68, 68, 0.32);
  background: linear-gradient(180deg, #fff7f7 0%, #ffffff 100%);
  border-radius: 12px;
  padding: 10px 12px;
  box-shadow: 0 10px 24px -20px rgba(239, 68, 68, 0.6);
}
.confirm-card.running {
  border-color: rgba(245, 158, 11, 0.4);
  background: linear-gradient(180deg, #fffbeb 0%, #ffffff 100%);
}
.confirm-card.done {
  border-color: rgba(16, 185, 129, 0.32);
  background: linear-gradient(180deg, #f0fdf4 0%, #ffffff 100%);
}
.confirm-card.failed {
  border-color: rgba(239, 68, 68, 0.5);
  background: linear-gradient(180deg, #fef2f2 0%, #ffffff 100%);
}
.confirm-card.cancelled {
  border-color: rgba(100, 116, 139, 0.25);
  background: #f8fafc;
}
.cf-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
}
.cf-title {
  font-size: 13px;
  font-weight: 700;
  color: #b91c1c;
}
.cf-summary {
  font-size: 12.5px;
  color: var(--sdp-text-sub);
  line-height: 1.55;
  margin-bottom: 6px;
  word-break: break-all;
}
.cf-args {
  margin: 0 0 8px;
  padding: 8px 10px;
  max-height: 180px;
  overflow: auto;
  border-radius: 8px;
  background: #0b1220;
  color: #cbd5e1;
  font-size: 11.5px;
  line-height: 1.55;
  font-family: 'SFMono-Regular', Consolas, 'Liberation Mono', monospace;
}
.cf-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.cf-error {
  font-size: 12px;
  color: var(--sdp-danger);
  margin-right: auto;
}

/* 错误与底部信息 */
.msg-error-row {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  margin-top: 8px;
}
.msg-error {
  flex: 1;
  min-width: 0;
  margin-top: 0;
  border-radius: 8px;
}
.msg-retry {
  flex-shrink: 0;
}
.cancelled-tip {
  display: flex;
  align-items: center;
  gap: 4px;
  margin-top: 6px;
  font-size: 11.5px;
  color: var(--sdp-muted);
}
.msg-foot {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 6px;
  font-size: 11px;
  color: #94a3b8;
}

/* 输入区 */
.chat-input {
  flex-shrink: 0;
  padding: 10px 14px 12px;
  background: rgba(255, 255, 255, 0.92);
  backdrop-filter: blur(10px);
  border-top: 1px solid var(--sdp-border);
}
.chat-input :deep(.el-textarea__inner) {
  border-radius: 12px;
  font-size: 13px;
  line-height: 1.55;
  padding: 8px 11px;
  background: #fff;
  box-shadow: 0 0 0 1px rgba(15, 23, 42, 0.08) inset;
  resize: none;
}
.chat-input :deep(.el-textarea__inner:focus) {
  box-shadow: 0 0 0 1px var(--sdp-primary) inset, 0 0 0 3px rgba(37, 99, 235, 0.12);
}
.input-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-top: 8px;
}
.input-hint {
  font-size: 11px;
  color: var(--sdp-muted);
}
.input-btns {
  display: flex;
  align-items: center;
  gap: 8px;
}
</style>
