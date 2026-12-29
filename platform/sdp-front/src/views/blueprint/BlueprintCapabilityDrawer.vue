<template>
  <el-drawer
    :model-value="visible"
    size="480px"
    :with-header="false"
    append-to-body
    class="cap-drawer"
    @update:model-value="emit('update:visible', $event)"
  >
    <div v-if="capability" class="detail">
      <div class="detail-head">
        <div class="detail-titles">
          <div class="detail-name">
            {{ capability.name }}
            <el-tag size="small" :type="tagTypeOf(capability.status)" effect="light">
              {{ statusText(capability.status) }}
            </el-tag>
          </div>
          <div class="detail-meta">
            <span class="chip">{{ moduleOf(capability.moduleKey).name }}</span>
            <span class="chip">{{ stageOf(capability.stageKey).name }}</span>
            <span class="chip mono">{{ capability.fr }}</span>
            <span v-if="capability.commitment" class="cm-chip" :class="capability.commitment">
              {{ cmText(capability.commitment) }}
            </span>
          </div>
        </div>
        <el-icon class="close" @click="close"><Close /></el-icon>
      </div>

      <div class="detail-progress">
        <div class="mini-bar"><i :style="{ width: (animated ? capability.progress : 0) + '%' }" /></div>
        <span class="pct">{{ capability.status === 'planned' ? '待排期' : capability.progress + '%' }}</span>
      </div>

      <div class="detail-section">
        <div class="sec-title">能力说明</div>
        <p class="sec-text">{{ capability.desc }}</p>
      </div>

      <div v-if="capability.commitment" class="detail-section">
        <div class="sec-title">承诺层级</div>
        <div class="crit-box">{{ COMMITMENT_META[capability.commitment].hint }}</div>
        <div v-if="capability.trigger" class="trigger-box">
          <span class="trigger-label">触发条件</span>{{ capability.trigger }}
        </div>
      </div>

      <div class="detail-section">
        <div class="sec-title">能力点</div>
        <ul class="points">
          <li v-for="p in capability.points" :key="p">
            <el-icon class="pt" :class="{ planned: capability.status === 'planned' }">
              <CircleCheckFilled v-if="capability.status === 'done'" />
              <Clock v-else-if="capability.status === 'planned'" />
              <MoreFilled v-else />
            </el-icon>
            <span>{{ p }}</span>
          </li>
        </ul>
      </div>

      <div v-if="capability.deps?.length" class="detail-section">
        <div class="sec-title">前置依赖</div>
        <div class="dep-list">
          <span
            v-for="d in capability.deps"
            :key="d"
            class="dep-chip"
            :class="`st-${capByKey(d)?.status}`"
            @click="emit('select', d)"
          >
            {{ capByKey(d)?.name || d }}
          </span>
        </div>
      </div>

      <div v-if="capability.api" class="detail-section">
        <div class="sec-title">接口入口</div>
        <div class="api mono">{{ capability.api }}</div>
      </div>

      <div v-if="capability.acceptance" class="detail-section">
        <div class="sec-title">验收判据</div>
        <div class="crit-box">{{ capability.acceptance }}</div>
      </div>

      <div class="detail-foot">
        <el-button v-if="capability.route" type="primary" :icon="Promotion" @click="gotoRoute(capability.route)">
          进入已落地功能
        </el-button>
        <span v-else-if="capability.status === 'done'" class="muted">
          该能力由平台底座提供，已通过接口与运行监控验证，无独立业务页面
        </span>
        <span v-else class="muted">该能力尚未开放入口，按里程碑推进后开放</span>
      </div>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
/**
 * 蓝图能力详情抽屉（Phase2.11 §7.2 热点文件拆分：从 BlueprintView.vue 按区块拆出）。
 * 只负责详情展示与跳转；筛选、路线图与能力地图仍由父组件负责。
 */
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import { Promotion } from '@element-plus/icons-vue'
import {
  CAPABILITIES,
  COMMITMENT_META,
  MODULES,
  STAGES,
  capMapOf,
  type CapStatus,
  type Commitment,
  type StageStatus
} from './blueprintData'

const props = defineProps<{
  /** 抽屉显隐（v-model:visible） */
  visible: boolean
  /** 当前选中的能力 key */
  capabilityKey: string
  /** 进度条入场动画是否已触发（父组件挂载后置 true） */
  animated: boolean
}>()

const emit = defineEmits<{
  (e: 'update:visible', value: boolean): void
  /** 点击前置依赖时通知父组件切换选中能力 */
  (e: 'select', key: string): void
}>()

const router = useRouter()
const capIndex = capMapOf(CAPABILITIES)
const capability = computed(() => capIndex.get(props.capabilityKey))
const capByKey = (key: string) => capIndex.get(key)
const moduleOf = (key: string) => MODULES.find((m) => m.key === key) || MODULES[0]
const stageOf = (key: string) => STAGES.find((s) => s.key === key) || STAGES[0]

function tagTypeOf(status: CapStatus | StageStatus) {
  if (status === 'done') return 'success'
  if (status === 'doing') return 'primary'
  return 'info'
}

function statusText(status: CapStatus | StageStatus) {
  return status === 'done' ? '已落地' : status === 'doing' ? '演进中' : '规划中'
}

function cmText(cm: Commitment) {
  return COMMITMENT_META[cm].label
}

function close() {
  emit('update:visible', false)
}

function gotoRoute(route?: string) {
  if (!route) return
  close()
  router.push(route)
}
</script>

<style scoped>
/* 与父组件共用的徽标/进度条样式在此复制一份（scoped 不跨组件） */
.chip {
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 999px;
  color: var(--sdp-muted);
  background: rgba(148, 163, 184, 0.14);
  border: 1px solid rgba(148, 163, 184, 0.2);
  white-space: nowrap;
}
.chip.mono {
  font-size: 11px;
}
.cm-chip {
  font-size: 11px;
  padding: 1px 8px;
  border-radius: 999px;
  border: 1px solid transparent;
  white-space: nowrap;
  line-height: 1.6;
}
.cm-chip.commit {
  color: #1d4ed8;
  background: rgba(37, 99, 235, 0.09);
  border-color: rgba(37, 99, 235, 0.26);
}
.cm-chip.candidate {
  color: #475569;
  background: rgba(148, 163, 184, 0.14);
  border-color: rgba(148, 163, 184, 0.3);
}
.cm-chip.frozen {
  color: #b45309;
  background: rgba(245, 158, 11, 0.12);
  border-color: rgba(245, 158, 11, 0.3);
}
.trigger-box {
  margin-top: 8px;
  font-size: 12px;
  line-height: 1.7;
  padding: 10px 12px;
  border-radius: var(--sdp-radius-sm);
  color: #b45309;
  background: rgba(245, 158, 11, 0.08);
  border: 1px dashed rgba(245, 158, 11, 0.35);
}
.trigger-label {
  font-weight: 600;
  margin-right: 6px;
}
.mini-bar {
  flex: 1;
  height: 4px;
  border-radius: 999px;
  background: rgba(15, 23, 42, 0.07);
  overflow: hidden;
}
.mini-bar i {
  display: block;
  height: 100%;
  border-radius: 999px;
  background: var(--sdp-gradient);
  transition: width 0.9s cubic-bezier(0.22, 1, 0.36, 1);
}

/* ===== 详情抽屉 ===== */
.detail {
  flex: 1;
  padding: 20px 22px;
  display: flex;
  flex-direction: column;
  gap: 18px;
  padding: 4px 2px 8px;
}
.detail-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  padding-bottom: 14px;
  border-bottom: 1px solid var(--sdp-border);
}
.detail-name {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 17px;
  font-weight: 600;
}
.detail-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 8px;
}
.close {
  cursor: pointer;
  font-size: 16px;
  color: var(--sdp-muted);
  padding: 6px;
  border-radius: 8px;
  /* .el-icon 默认 1em 宽 + border-box，叠加 padding 会把图标挤成细竖线 */
  box-sizing: content-box;
}
.close:hover {
  background: var(--sdp-primary-soft);
  color: var(--sdp-primary);
}
.detail-progress {
  display: flex;
  align-items: center;
  gap: 10px;
}
.detail-progress .pct {
  font-size: 12px;
  font-weight: 600;
  color: var(--sdp-primary);
  min-width: 40px;
  text-align: right;
}
.sec-title {
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.06em;
  color: var(--sdp-muted);
  margin-bottom: 8px;
}
.sec-text {
  margin: 0;
  font-size: 13px;
  line-height: 1.75;
  color: var(--sdp-text-sub);
}
.points {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.points li {
  display: flex;
  gap: 8px;
  font-size: 13px;
  line-height: 1.6;
  color: var(--sdp-text-sub);
  padding: 8px 10px;
  border-radius: 8px;
  background: rgba(248, 250, 252, 0.85);
  border: 1px solid var(--sdp-border);
}
.pt {
  margin-top: 2px;
  color: #10b981;
  font-size: 14px;
  flex: 0 0 14px;
}
.pt.planned {
  color: #94a3b8;
}
.dep-list {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.dep-chip {
  font-size: 12px;
  padding: 5px 11px;
  border-radius: 999px;
  cursor: pointer;
  border: 1px solid var(--sdp-border-strong);
  background: #fff;
  transition: border-color 0.18s ease, box-shadow 0.18s ease;
}
.dep-chip:hover {
  border-color: rgba(37, 99, 235, 0.42);
  box-shadow: var(--sdp-shadow-glow);
}
.dep-chip.st-done {
  color: #047857;
  border-color: rgba(16, 185, 129, 0.35);
}
.dep-chip.st-doing {
  color: #1d4ed8;
  border-color: rgba(37, 99, 235, 0.35);
}
.dep-chip.st-planned {
  color: var(--sdp-muted);
  border-style: dashed;
}
.api {
  font-size: 12px;
  padding: 10px 12px;
  border-radius: var(--sdp-radius-sm);
  background: linear-gradient(160deg, #0b1220, #111c33);
  color: #cbd5e1;
  border: 1px solid rgba(96, 165, 250, 0.18);
  word-break: break-all;
}
.crit-box {
  font-size: 12px;
  line-height: 1.7;
  padding: 10px 12px;
  border-radius: var(--sdp-radius-sm);
  color: #1d4ed8;
  background: rgba(37, 99, 235, 0.07);
  border: 1px dashed rgba(37, 99, 235, 0.25);
}
.detail-foot {
  margin-top: auto;
  padding-top: 14px;
  border-top: 1px solid var(--sdp-border);
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 12px;
}
</style>
