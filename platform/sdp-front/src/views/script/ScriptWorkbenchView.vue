<template>
  <div class="page">
    <SdPageHeader :title="detail?.name || '脚本工作台'" :subtitle="subtitle" back>
      <template #tag>
        <SdStatusTag v-if="detail" :status="detail.status" type="script" />
        <el-tag v-if="detail" size="small" type="info" round>v{{ detail.version }}</el-tag>
      </template>
      <template #actions>
        <el-tag v-if="runtimeInfo" size="small" :type="runtimeInfo.available ? 'success' : 'danger'" round>
          沙箱 {{ runtimeInfo.available ? '在线' : '不可用' }}
        </el-tag>
        <el-button :icon="MagicStick" @click="openAiAssist">AI 助手</el-button>
        <el-button v-if="canEdit" :icon="CircleCheck" :loading="checking" @click="runCheck">静态检查</el-button>
        <el-button
          v-if="canEdit"
          type="success"
          :icon="VideoPlay"
          :loading="dryRunning"
          :disabled="!sandboxAvailable"
          @click="runDryRun"
        >
          试运行
        </el-button>
        <el-button v-if="canEdit" type="primary" :icon="Check" :loading="saving" :disabled="!dirty" @click="save()">
          保存
        </el-button>
        <el-button
          v-if="canManage && (status === '草稿' || status === '停用')"
          type="primary"
          plain
          :icon="Promotion"
          :loading="submitting"
          @click="submitApproval"
        >
          提交审批
        </el-button>
        <el-button v-if="canManage && status === '已生效'" type="warning" plain :icon="SwitchButton" @click="disableScript">
          停用
        </el-button>
        <el-button
          v-if="canManage && (status === '草稿' || status === '停用')"
          type="danger"
          plain
          :icon="Delete"
          @click="removeScript"
        >
          删除
        </el-button>
      </template>
    </SdPageHeader>

    <el-alert v-if="readonlyReason" type="info" :closable="false" show-icon :title="readonlyReason" class="banner" />
    <el-alert
      v-if="status === '已生效'"
      type="success"
      :closable="false"
      show-icon
      class="banner"
      :title="`已生效版本 v${detail?.approvedVersion ?? '-'}${detail?.approvedTime ? '（' + formatTime(detail.approvedTime) + '）' : ''}：AI_SCRIPT 数据源仅执行已生效且审批哈希一致的脚本；修改保存后将退回草稿并需重新审批。`"
    />
    <el-alert
      v-if="status === '待审批'"
      type="warning"
      :closable="false"
      show-icon
      class="banner"
      title="脚本已提交审批：请到「审批中心 → 脚本准入」审核；待审批期间不可修改。"
    />

    <SdStateView
      :loading="loading"
      :error="!!error"
      :error-text="error"
      :empty="!loading && !detail"
      empty-text="脚本不存在"
      @retry="load()"
    >
      <div class="workbench">
        <div class="page-card editor-card">
          <div class="editor-head">
            <el-select v-model="form.language" size="small" style="width: 132px" :disabled="!canEdit">
              <el-option label="Python" value="python" />
              <el-option label="JavaScript" value="javascript" />
            </el-select>
            <el-tag size="small" type="info">runtime: {{ runtimeOf(form.language) }}</el-tag>
            <el-tag size="small" :type="checkTagType(currentCheckStatus)">
              {{ currentCheckStatus ? `检查 ${currentCheckStatus}` : '未检查' }}
            </el-tag>
            <el-tag v-if="detail && detail.lastCheckStatus && !detail.checkFresh" size="small" type="warning">检查已过期</el-tag>
            <span class="muted mono hash">sha256 {{ (detail?.contentHash || '').slice(0, 12) }}</span>
            <span class="spacer" />
            <el-tag v-if="dirty" size="small" type="warning">未保存</el-tag>
          </div>
          <div v-if="canEdit" class="ai-rewrite-bar">
            <el-input
              v-model="aiInstruction"
              size="small"
              clearable
              maxlength="2000"
              placeholder="AI 改稿：用自然语言描述局部修改，例如「增加按 updated_at 过滤并输出 warnings」"
              @keyup.enter="runAiRewrite"
            >
              <template #prefix>
                <el-icon><MagicStick /></el-icon>
              </template>
            </el-input>
            <el-button
              type="primary"
              plain
              size="small"
              :icon="MagicStick"
              :loading="aiRewriting"
              :disabled="!aiInstruction.trim()"
              @click="runAiRewrite"
            >
              AI 改稿
            </el-button>
            <span class="muted ai-tip">仅生成 diff 建议，不自动保存/执行</span>
          </div>
          <CodeEditor
            ref="editorRef"
            v-model="content"
            :language="editorLanguage"
            :readonly="!canEdit"
            height="520px"
          />
          <div class="editor-foot muted">
            脚本契约：环境变量 <span class="mono">SDP_PARAMS</span>（JSON 参数）、
            <span class="mono">SDP_INPUT_FILE</span>（样例输入 JSON 文件路径）、
            <span class="mono">SDP_NETWORK_WHITELIST</span>、<span class="mono">SDP_TASK_ID</span>、
            <span class="mono">SDP_DRY_RUN</span>、<span class="mono">SDP_CREDENTIAL_FILE</span>
            （绑定凭证的只读 JSON 文件，仅任务期内存在）；标准输出末行需为 JSON 数组或
            <span class="mono">{"rows":[...],"warnings":[...]}</span>，行内可用
            <span class="mono">__sdp_result_table</span> 标记多结果表。输出中的秘密值会被自动脱敏为
            <span class="mono">******</span>。
          </div>
        </div>

        <div class="page-card side-card">
          <el-tabs v-model="sideTab" stretch @tab-change="onSideTabChange">
            <el-tab-pane label="配置" name="config">
              <el-form label-width="90px" size="small" class="side-form">
                <el-form-item label="脚本名称" required>
                  <el-input v-model="form.name" maxlength="128" :disabled="!canEdit" />
                </el-form-item>
                <el-form-item label="关联需求">
                  <template v-if="detail?.demandId">
                    <el-link type="primary" class="mono" @click="$router.push(`/demands/${detail.demandId}`)">
                      {{ detail.demandId }}
                    </el-link>
                    <span v-if="detail?.demandName" class="muted demand-name">{{ detail.demandName }}</span>
                  </template>
                  <span v-else class="muted">未关联（AI_SCRIPT 需显式 scriptId 或按需求匹配）</span>
                </el-form-item>
                <el-form-item label="来源">
                  <el-tag size="small" type="info">{{ sourceTypeLabel(detail?.sourceType) }}</el-tag>
                </el-form-item>
                <el-form-item label="说明">
                  <el-input
                    v-model="form.description"
                    type="textarea"
                    :rows="2"
                    maxlength="512"
                    :disabled="!canEdit"
                    placeholder="脚本用途、输入参数与输出字段说明"
                  />
                </el-form-item>
                <el-form-item label="超时(ms)">
                  <el-input-number
                    v-model="form.timeoutMs"
                    :min="runtimeInfo?.limits?.minTimeoutMs || 1000"
                    :max="runtimeInfo?.limits?.maxTimeoutMs || 120000"
                    :step="1000"
                    :disabled="!canEdit"
                    controls-position="right"
                    style="width: 100%"
                  />
                </el-form-item>
                <el-form-item label="依赖清单">
                  <el-select
                    v-model="form.deps"
                    multiple
                    filterable
                    allow-create
                    default-first-option
                    :disabled="!canEdit"
                    placeholder="从白名单选择或输入"
                    style="width: 100%"
                  >
                    <el-option v-for="d in depWhitelist" :key="d" :label="d" :value="d" />
                  </el-select>
                  <div class="muted tip">
                    白名单：{{ depWhitelist.join('、') || '加载中…' }}；运行期不联网安装依赖
                  </div>
                </el-form-item>
                <el-form-item label="网络白名单">
                  <el-select
                    v-model="form.network"
                    multiple
                    filterable
                    allow-create
                    default-first-option
                    :disabled="!canEdit"
                    placeholder="外网域名（如 api.example.com）"
                    style="width: 100%"
                  >
                    <el-option v-for="h in form.network" :key="h" :label="h" :value="h" />
                  </el-select>
                  <div class="muted tip">留空表示禁止所有外网访问；内网地址（127.0.0.1 / 10.x / 192.168.x 等）始终禁止</div>
                </el-form-item>
                <el-form-item label="绑定凭证">
                  <el-select
                    v-model="form.credentialRef"
                    clearable
                    filterable
                    :disabled="!canEdit"
                    placeholder="不绑定（脚本不接触任何凭据）"
                    style="width: 100%"
                  >
                    <el-option
                      v-for="c in credentialOptions"
                      :key="c.credentialId"
                      :label="credentialLabel(c)"
                      :value="c.credentialId"
                    />
                  </el-select>
                  <div class="muted tip">
                    仅保存凭证 ID（不含明文）；试运行与正式执行时由平台签发任务级短期租约，脚本经
                    <span class="mono">SDP_CREDENTIAL_FILE</span> 只读读取，日志与结果中的秘密值自动脱敏，任务结束即回收。
                    默认参数中的 <span class="mono">credential_ref</span> 以此处选择为准。
                  </div>
                </el-form-item>
                <el-form-item label="默认参数">
                  <el-input
                    v-model="form.paramsText"
                    type="textarea"
                    :rows="4"
                    class="mono"
                    :disabled="!canEdit"
                    placeholder='{ "key": "value" }'
                  />
                  <div class="muted tip">JSON 对象；执行时与水位线、任务上下文合并后经 SDP_PARAMS 注入</div>
                </el-form-item>
                <el-form-item label="变更说明">
                  <el-input
                    v-model="form.changeNote"
                    maxlength="512"
                    :disabled="!canEdit"
                    placeholder="保存版本快照时记录（可选）"
                  />
                </el-form-item>
              </el-form>
            </el-tab-pane>

            <el-tab-pane :label="checkTabLabel" name="check">
              <div class="check-summary">
                <el-tag v-if="currentCheckStatus" :type="checkTagType(currentCheckStatus)" size="small">
                  {{ currentCheckStatus }}
                </el-tag>
                <span v-else class="muted">尚未检查</span>
                <span v-if="checkNote" class="muted note">{{ checkNote }}</span>
              </div>
              <el-table v-if="findingsList.length" :data="findingsList" size="small" stripe max-height="420">
                <el-table-column label="级别" width="72">
                  <template #default="{ row }">
                    <el-tag
                      size="small"
                      :type="row.severity === 'error' ? 'danger' : row.severity === 'warning' ? 'warning' : 'info'"
                    >
                      {{ row.severity }}
                    </el-tag>
                  </template>
                </el-table-column>
                <el-table-column prop="code" label="规则" width="116" />
                <el-table-column label="位置" width="70">
                  <template #default="{ row }">
                    <el-link v-if="row.line" type="primary" class="mono" @click="gotoFinding(row)">
                      {{ row.line }}:{{ row.col || 1 }}
                    </el-link>
                    <span v-else class="muted">-</span>
                  </template>
                </el-table-column>
                <el-table-column prop="message" label="说明" min-width="180" show-overflow-tooltip />
              </el-table>
              <el-empty v-else :image-size="56" description="暂无检查问题" />
              <div class="side-actions">
                <el-button v-if="canEdit" size="small" type="primary" plain :loading="checking" @click="runCheck">
                  重新检查
                </el-button>
                <span class="muted tip">
                  提交审批与试运行前系统都会按当前内容重新执行静态安全检查（与沙箱同口径）。
                </span>
              </div>
            </el-tab-pane>

            <el-tab-pane label="试运行" name="dryrun">
              <el-form label-width="82px" size="small" class="side-form">
                <el-form-item label="运行参数">
                  <el-input v-model="dryParamsText" type="textarea" :rows="3" class="mono" placeholder='{ "key": "value" }' />
                </el-form-item>
                <el-form-item label="输入行">
                  <el-input
                    v-model="dryInputRowsText"
                    type="textarea"
                    :rows="3"
                    class="mono"
                    placeholder='[{ "id": 1 }]（最多 200 行）'
                  />
                </el-form-item>
                <el-form-item label="注入凭证">
                  <el-select v-model="dryCredentialChoice" filterable style="width: 100%">
                    <el-option :label="`按脚本绑定（${boundCredentialLabel}）`" :value="DRY_CREDENTIAL_SCRIPT" />
                    <el-option label="本次不注入" :value="DRY_CREDENTIAL_NONE" />
                    <el-option
                      v-for="c in credentialOptions"
                      :key="c.credentialId"
                      :label="credentialLabel(c)"
                      :value="c.credentialId"
                    />
                  </el-select>
                  <div class="muted tip">
                    注入的凭据仅在本次任务期内有效（租约到期即终止执行）；凭证已停用/过期时试运行会被直接拒绝。
                  </div>
                </el-form-item>
                <el-form-item label=" ">
                  <el-button
                    type="success"
                    :icon="VideoPlay"
                    :loading="dryRunning"
                    :disabled="!canEdit || !sandboxAvailable"
                    @click="runDryRun"
                  >
                    在沙箱中试运行
                  </el-button>
                  <span class="muted tip inline-tip">
                    {{ sandboxAvailable ? '最长等待约 130 秒，返回结果预览（最多 20 行）' : '沙箱服务不可用，暂不可试运行' }}
                  </span>
                </el-form-item>
              </el-form>

              <template v-if="dryResult">
                <el-descriptions :column="2" border size="small" class="block">
                  <el-descriptions-item label="状态">
                    <el-tag size="small" :type="runStatusType(dryResult.status)">{{ dryResult.status }}</el-tag>
                  </el-descriptions-item>
                  <el-descriptions-item label="结果行数">{{ dryResult.rowCount ?? '-' }}</el-descriptions-item>
                  <el-descriptions-item label="耗时">
                    {{ dryResult.durationMs != null ? dryResult.durationMs + ' ms' : '-' }}
                  </el-descriptions-item>
                  <el-descriptions-item label="task_id">
                    <span class="mono">{{ dryResult.taskId || '-' }}</span>
                  </el-descriptions-item>
                  <el-descriptions-item label="run_id">
                    <span class="mono">{{ dryResult.runId }}</span>
                  </el-descriptions-item>
                  <el-descriptions-item label="错误码">
                    <span class="mono">{{ dryResult.errorCode || '-' }}</span>
                  </el-descriptions-item>
                </el-descriptions>
                <el-alert
                  v-if="dryResult.errorMessage"
                  :type="dryResult.status === 'SUCCEEDED' ? 'info' : 'error'"
                  :closable="false"
                  show-icon
                  :title="dryResult.errorMessage"
                  class="block"
                />
                <el-alert
                  v-for="(w, i) in dryResult.warnings || []"
                  :key="i"
                  type="warning"
                  :closable="false"
                  show-icon
                  :title="w"
                  class="block"
                />
                <template v-if="dryFindings.length">
                  <div class="section-title">静态拒绝 / 问题明细</div>
                  <el-table :data="dryFindings" size="small" stripe class="block">
                    <el-table-column label="级别" width="72">
                      <template #default="{ row }">
                        <el-tag size="small" :type="row.severity === 'error' ? 'danger' : 'warning'">
                          {{ row.severity }}
                        </el-tag>
                      </template>
                    </el-table-column>
                    <el-table-column prop="code" label="规则" width="116" />
                    <el-table-column prop="message" label="说明" min-width="180" show-overflow-tooltip />
                  </el-table>
                </template>
                <template v-if="dryTableRows.length">
                  <div class="section-title">
                    结果预览（{{ dryTableRows.length }} 行{{
                      (dryResult.rowCount || 0) > dryTableRows.length ? '，已截断' : ''
                    }}）
                  </div>
                  <el-table :data="dryTableRows" size="small" stripe max-height="260">
                    <el-table-column
                      v-for="col in dryColumns"
                      :key="col"
                      :prop="col"
                      :label="col"
                      min-width="110"
                      show-overflow-tooltip
                    />
                  </el-table>
                </template>
              </template>
              <el-empty v-else :image-size="56" description="尚未试运行" />
            </el-tab-pane>

            <el-tab-pane label="试运行记录" name="runs">
              <el-table :data="runs" size="small" stripe max-height="520">
                <el-table-column prop="runId" label="run_id" width="128">
                  <template #default="{ row }"><span class="mono">{{ row.runId }}</span></template>
                </el-table-column>
                <el-table-column label="状态" width="96">
                  <template #default="{ row }">
                    <el-tag size="small" :type="runStatusType(row.status)">{{ row.status }}</el-tag>
                  </template>
                </el-table-column>
                <el-table-column prop="rowCount" label="行数" width="60" />
                <el-table-column label="耗时" width="82">
                  <template #default="{ row }">{{ row.durationMs != null ? row.durationMs + 'ms' : '-' }}</template>
                </el-table-column>
                <el-table-column prop="errorCode" label="错误码" width="118" show-overflow-tooltip />
                <el-table-column prop="operatorName" label="操作人" width="88" />
                <el-table-column prop="createTime" label="时间" min-width="150" />
              </el-table>
            </el-tab-pane>

            <el-tab-pane label="版本" name="versions">
              <el-table :data="versions" size="small" stripe max-height="520">
                <el-table-column label="版本" width="62">
                  <template #default="{ row }"><span class="mono">v{{ row.version }}</span></template>
                </el-table-column>
                <el-table-column prop="changeNote" label="变更说明" min-width="140" show-overflow-tooltip />
                <el-table-column label="来源" width="82">
                  <template #default="{ row }">
                    <el-tag size="small" type="info">{{ versionSourceLabel(row.source) }}</el-tag>
                  </template>
                </el-table-column>
                <el-table-column prop="operatorName" label="操作人" width="82" />
                <el-table-column prop="createTime" label="时间" width="150" />
                <el-table-column label="操作" width="116" fixed="right">
                  <template #default="{ row }">
                    <el-button link type="primary" @click="openVersion(row)">查看</el-button>
                    <el-button v-if="canEdit" link type="warning" @click="restoreVersion(row)">回滚</el-button>
                  </template>
                </el-table-column>
              </el-table>
            </el-tab-pane>
          </el-tabs>
        </div>
      </div>
    </SdStateView>

    <el-dialog
      v-model="versionDialog"
      :title="`版本 v${versionDetail?.version ?? ''}`"
      width="760px"
      destroy-on-close
    >
      <template v-if="versionDetail">
        <el-descriptions :column="2" border size="small" class="block">
          <el-descriptions-item label="名称">{{ versionDetail.name }}</el-descriptions-item>
          <el-descriptions-item label="语言">
            {{ versionDetail.language === 'javascript' ? 'JavaScript' : 'Python' }}
          </el-descriptions-item>
          <el-descriptions-item label="哈希">
            <span class="mono">{{ (versionDetail.contentHash || '').slice(0, 16) }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="超时">{{ versionDetail.timeoutMs }} ms</el-descriptions-item>
          <el-descriptions-item label="依赖">
            {{ (versionDetail.dependencyManifest || []).join('、') || '-' }}
          </el-descriptions-item>
          <el-descriptions-item label="网络白名单">
            {{ (versionDetail.networkWhitelist || []).join('、') || '无' }}
          </el-descriptions-item>
          <el-descriptions-item label="变更说明" :span="2">
            {{ versionDetail.changeNote || '-' }}
          </el-descriptions-item>
        </el-descriptions>
        <CodeEditor
          :model-value="versionDetail.content || ''"
          :language="editorLanguageOf(versionDetail.language || 'python')"
          readonly
          height="360px"
        />
      </template>
      <template #footer>
        <el-button @click="versionDialog = false">关闭</el-button>
        <el-button
          v-if="canEdit && versionDetail"
          type="warning"
          :loading="restoring"
          @click="restoreVersion(versionDetail)"
        >
          回滚到此版本
        </el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="aiDialog" title="AI 改稿建议（diff 对比）" width="880px" top="6vh" destroy-on-close @closed="discardAiRewrite">
      <template v-if="aiResult">
        <el-alert
          v-if="aiResult.degraded"
          type="warning"
          :closable="false"
          show-icon
          class="block"
          :title="`模型降级：${aiResult.degradedReason || '未生成改稿建议'}`"
          description="未获得有效改稿建议，建议稿与原文一致；可稍后重试或继续人工修改。"
        />
        <el-alert
          v-else-if="!aiResult.changed"
          type="info"
          :closable="false"
          show-icon
          class="block"
          title="模型未产生改动：建议稿与原文一致。"
        />
        <div class="ai-meta">
          <el-tag size="small" type="info">指令：{{ aiResult.instruction }}</el-tag>
          <el-tag size="small" type="success">+{{ aiDiffSummary.added }} 行</el-tag>
          <el-tag size="small" type="danger">-{{ aiDiffSummary.deleted }} 行</el-tag>
          <el-tag v-if="aiResult.model" size="small" type="info" class="mono">{{ aiResult.model }}</el-tag>
        </div>
        <el-alert
          v-if="aiResult.changeNote"
          type="info"
          :closable="false"
          show-icon
          class="block"
          :title="`变更说明：${aiResult.changeNote}`"
        />
        <el-alert
          v-if="aiContentDiverged"
          type="warning"
          :closable="false"
          show-icon
          class="block"
          title="请求改稿后编辑器内容已变化：采纳将覆盖你在此期间的人工修改（人工编辑优先），请确认后再采纳。"
        />
        <div class="diff-view">
          <div v-for="(line, idx) in aiDiff" :key="idx" class="diff-line" :class="line.type">
            <span class="ln">{{ line.oldNo ?? '' }}</span>
            <span class="ln">{{ line.newNo ?? '' }}</span>
            <span class="sign">{{ line.type === 'add' ? '+' : line.type === 'del' ? '-' : ' ' }}</span>
            <span class="code">{{ line.text || ' ' }}</span>
          </div>
        </div>
      </template>
      <template #footer>
        <span class="muted ai-tip footer-tip">采纳仅回填编辑器，不自动保存、不试运行、不提交审批</span>
        <el-button @click="discardAiRewrite">丢弃</el-button>
        <el-button type="primary" :disabled="!aiResult?.changed" @click="adoptAiRewrite">采纳到编辑器</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Check, CircleCheck, Delete, MagicStick, Promotion, SwitchButton, VideoPlay } from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import SdStateView from '@/components/SdStateView.vue'
import SdStatusTag from '@/components/SdStatusTag.vue'
import CodeEditor from '@/components/CodeEditor.vue'
import {
  editorLanguageOf,
  runtimeOf,
  scriptApi,
  type BindableCredential,
  type ScriptAiRewriteResult,
  type ScriptCheckView,
  type ScriptRunView,
  type ScriptRuntimeInfo,
  type ScriptVersionView,
  type ScriptView
} from '@/api/script'
import { diffLines, summarizeDiff, type DiffLine } from '@/utils/textDiff'
import { useUserStore } from '@/stores/user'
import { useAiStore } from '@/stores/ai'

const route = useRoute()
const router = useRouter()
const user = useUserStore()
const ai = useAiStore()

const scriptId = computed(() => String(route.params.id || ''))
const canManage = computed(() => user.hasPerm('script:manage'))
/** 试运行凭据选择：按脚本绑定（默认）/ 本次不注入 / 临时指定具体凭证。 */
const DRY_CREDENTIAL_SCRIPT = '__SCRIPT__'
const DRY_CREDENTIAL_NONE = '__NONE__'

const loading = ref(false)
const error = ref('')
const detail = ref<ScriptView | null>(null)
const runtimeInfo = ref<ScriptRuntimeInfo | null>(null)
const content = ref('')
const editorRef = ref<InstanceType<typeof CodeEditor> | null>(null)

const form = reactive({
  name: '',
  description: '',
  language: 'python',
  timeoutMs: 30000,
  deps: [] as string[],
  network: [] as string[],
  paramsText: '{}',
  credentialRef: '',
  changeNote: ''
})

const sideTab = ref('config')
const checking = ref(false)
const saving = ref(false)
const dryRunning = ref(false)
const submitting = ref(false)
const restoring = ref(false)
const checkResult = ref<ScriptCheckView | null>(null)
const dryResult = ref<ScriptRunView | null>(null)
const dryParamsText = ref('{}')
const dryInputRowsText = ref('[]')
const dryCredentialChoice = ref<string>(DRY_CREDENTIAL_SCRIPT)
const bindableCredentials = ref<BindableCredential[]>([])
const runs = ref<ScriptRunView[]>([])
const versions = ref<ScriptVersionView[]>([])
const versionDialog = ref(false)
const versionDetail = ref<ScriptVersionView | null>(null)
const aiInstruction = ref('')
const aiRewriting = ref(false)
const aiDialog = ref(false)
const aiResult = ref<ScriptAiRewriteResult | null>(null)
const aiDiff = ref<DiffLine[]>([])

const status = computed(() => detail.value?.status || '')
const canEdit = computed(() => canManage.value && status.value !== '待审批')
const sandboxAvailable = computed(() => !!runtimeInfo.value?.available)
const editorLanguage = computed(() => editorLanguageOf(form.language))
const depWhitelist = computed(() => runtimeInfo.value?.dependencyWhitelist?.[runtimeOf(form.language)] || [])

/** 可选凭证：可绑定列表 + 当前已绑定但已不在列表内（如已停用/过期）的凭证。 */
const credentialOptions = computed<BindableCredential[]>(() => {
  const list = [...bindableCredentials.value]
  const bound = detail.value?.credentialRef
  if (bound && !list.some((c) => c.credentialId === bound)) {
    const summary = detail.value?.credentialSummary
    list.unshift(summary || { credentialId: bound, credentialName: bound, authType: '' })
  }
  return list
})

const boundCredentialLabel = computed(() => {
  const ref = detail.value?.credentialRef
  if (!ref) return '当前未绑定'
  const found = credentialOptions.value.find((c) => c.credentialId === ref)
  return found ? credentialLabel(found) : ref
})

function credentialLabel(c: BindableCredential) {
  const parts = [c.credentialName || c.credentialId]
  if (c.authTypeLabel || c.authType) parts.push(c.authTypeLabel || c.authType)
  if (c.maskedAccount) parts.push(c.maskedAccount)
  return parts.join(' · ')
}

function dryCredentialRefPayload(): string | null | undefined {
  if (dryCredentialChoice.value === DRY_CREDENTIAL_SCRIPT) return undefined
  if (dryCredentialChoice.value === DRY_CREDENTIAL_NONE) return ''
  return dryCredentialChoice.value
}

const subtitle = computed(() => {
  const d = detail.value
  if (!d) return ''
  const parts = [d.scriptId]
  if (d.demandId) parts.push(`需求 ${d.demandId}${d.demandName ? ' ' + d.demandName : ''}`)
  if (d.ownerName) parts.push(`负责人 ${d.ownerName}`)
  return parts.join(' · ')
})

const readonlyReason = computed(() => {
  if (!detail.value) return ''
  if (!canManage.value) return '当前角色仅有脚本查看权限（script:view），工作台为只读模式。'
  if (status.value === '待审批') return '脚本待审批中：审核完成或被驳回前不可修改、试运行或重复提交。'
  return ''
})

function sameList(a: string[], b: string[]) {
  if (a.length !== b.length) return false
  for (let i = 0; i < a.length; i++) {
    if (a[i] !== b[i]) return false
  }
  return true
}

function normalizeJson(value: any): any {
  if (Array.isArray(value)) return value.map(normalizeJson)
  if (value && typeof value === 'object') {
    const out: Record<string, any> = {}
    for (const key of Object.keys(value).sort()) out[key] = normalizeJson(value[key])
    return out
  }
  return value
}

function canonicalJson(text: string): string {
  const raw = (text || '').trim()
  if (!raw) return '{}'
  try {
    return JSON.stringify(normalizeJson(JSON.parse(raw)))
  } catch {
    return '__invalid__:' + raw
  }
}

const dirty = computed(() => {
  const d = detail.value
  if (!d) return false
  if (content.value !== (d.content || '')) return true
  if (form.name !== (d.name || '')) return true
  if ((form.description || '') !== (d.description || '')) return true
  if (form.language !== (d.language || 'python')) return true
  if ((form.timeoutMs || 30000) !== (d.timeoutMs || 30000)) return true
  if (!sameList(form.deps, d.dependencyManifest || [])) return true
  if (!sameList(form.network, d.networkWhitelist || [])) return true
  if ((form.credentialRef || '') !== (d.credentialRef || '')) return true
  return canonicalJson(form.paramsText) !== JSON.stringify(normalizeJson(d.params || {}))
})

const currentCheckStatus = computed(() => {
  if (checkResult.value) return checkResult.value.status
  return detail.value?.lastCheckStatus || ''
})

const findingsList = computed(() => {
  if (checkResult.value) return checkResult.value.findings || []
  return detail.value?.latestCheck?.findings || []
})

const checkTabLabel = computed(() => {
  const count = findingsList.value.length
  return count ? `检查 (${count})` : '检查'
})

const checkNote = computed(() => {
  const cr = checkResult.value
  if (cr) {
    const base = cr.matchesCurrent === false ? '基于未保存内容' : '基于当前内容'
    const at = cr.checkedAt ? ` · ${formatTime(cr.checkedAt)}` : ''
    return `${base} · ${cr.errorCount} 阻断 / ${cr.warningCount} 提示${at}`
  }
  const d = detail.value
  if (d?.lastCheckTime) {
    const summary = d.lastCheckSummary ? `${d.lastCheckSummary} · ` : ''
    return `${summary}${formatTime(d.lastCheckTime)}${d.checkFresh ? '' : ' · 与当前内容不一致，需重新检查'}`
  }
  return ''
})

const aiDiffSummary = computed(() => summarizeDiff(aiDiff.value))
const aiContentDiverged = computed(() => {
  const r = aiResult.value
  return !!r && content.value !== r.originalContent
})

const dryFindings = computed(() => dryResult.value?.findings || [])
const dryTableRows = computed(() => {
  const r = dryResult.value
  if (!r) return []
  if (r.rows && r.rows.length) return r.rows
  return r.previewRows || []
})
const dryColumns = computed(() => {
  const r = dryResult.value
  if (!r) return []
  if (Array.isArray(r.schema) && r.schema.length) {
    const names = r.schema.map((s: any) => s?.name).filter(Boolean)
    if (names.length) return names as string[]
  }
  const first = dryTableRows.value[0]
  return first ? Object.keys(first) : []
})

function openAiAssist() {
  const sid = scriptId.value
  if (!sid) return
  const ctx = { type: 'script', id: sid }
  const sameScript =
    ai.activeContext?.type === 'script' && String(ai.activeContext?.id || '') === String(sid)
  // 同一脚本重复打开抽屉时保留上次会话；仅在切换到其他脚本/上下文时开启新会话
  if (!sameScript && (ai.messages.length || ai.activeSessionId)) {
    ai.newSession()
  }
  ai.setRole('executor')
  ai.setContext(ctx)
  // 已有聊天内容时不再覆写输入框，仅在空会话时预填核对提示词
  if (!ai.messages.length) {
    ai.queuePrompt(
      `请核对脚本工作台当前脚本 ${sid}（bizType=SCRIPT）：调用 get_approval_detail 输出静态检查状态（checkStatus/checkFresh/checkSummary）、风险点与下一步操作指引（修改代码/重新静态检查/沙箱试运行/提交审批），不要代替我执行任何写操作。`
    )
  }
  ai.openDrawer(ctx)
}

function formatTime(v: any): string {
  if (!v) return ''
  return String(v).replace('T', ' ').slice(0, 19)
}

function checkTagType(s: string) {
  if (s === 'PASS') return 'success'
  if (s === 'WARN') return 'warning'
  if (s === 'FAIL') return 'danger'
  return 'info'
}

function runStatusType(s: string) {
  if (s === 'SUCCEEDED') return 'success'
  if (s === 'FAILED') return 'danger'
  if (s === 'TIMEOUT') return 'warning'
  if (s === 'RUNNING') return 'primary'
  return 'info'
}

function sourceTypeLabel(t?: string) {
  if (t === 'ai_generated') return 'AI 生成'
  if (t === 'imported') return '导入'
  return '手工编写'
}

function versionSourceLabel(s?: string) {
  if (s === 'submit') return '提交'
  if (s === 'approve') return '生效'
  if (s === 'rollback') return '回滚'
  if (s === 'agent') return 'AI 生成'
  return '保存'
}

function parseParamsText(text: string, label = '默认参数'): Record<string, any> {
  const raw = (text || '').trim()
  if (!raw) return {}
  let parsed: any
  try {
    parsed = JSON.parse(raw)
  } catch (e: any) {
    throw new Error(`${label}不是合法 JSON：${e?.message || ''}`)
  }
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
    throw new Error(`${label}必须是 JSON 对象`)
  }
  return parsed
}

function parseInputRows(text: string): Record<string, any>[] {
  const raw = (text || '').trim()
  if (!raw) return []
  let parsed: any
  try {
    parsed = JSON.parse(raw)
  } catch (e: any) {
    throw new Error(`输入行不是合法 JSON：${e?.message || ''}`)
  }
  if (!Array.isArray(parsed)) throw new Error('输入行必须是 JSON 数组')
  for (let i = 0; i < parsed.length; i++) {
    const item = parsed[i]
    if (!item || typeof item !== 'object' || Array.isArray(item)) {
      throw new Error(`输入第 ${i + 1} 行必须是 JSON 对象`)
    }
  }
  return parsed
}

function applyDetail(data: ScriptView) {
  detail.value = data
  content.value = data.content || ''
  form.name = data.name || ''
  form.description = data.description || ''
  form.language = data.language || 'python'
  form.timeoutMs = data.timeoutMs || 30000
  form.deps = [...(data.dependencyManifest || [])]
  form.network = [...(data.networkWhitelist || [])]
  form.paramsText = JSON.stringify(data.params || {}, null, 2)
  form.credentialRef = data.credentialRef || ''
  runs.value = data.recentRuns || []
}

async function load(silent = false) {
  if (!silent) {
    loading.value = true
    error.value = ''
  }
  try {
    const [d, rt, creds] = await Promise.all([
      scriptApi.detail(scriptId.value),
      scriptApi.runtime().catch(() => null),
      scriptApi.bindableCredentials().catch(() => [] as BindableCredential[])
    ])
    if (rt) runtimeInfo.value = rt
    bindableCredentials.value = creds || []
    applyDetail(d)
    loadVersions()
  } catch (e: any) {
    if (!silent) error.value = e?.message || '加载失败'
  } finally {
    loading.value = false
  }
}

async function loadVersions() {
  try {
    versions.value = await scriptApi.versions(scriptId.value)
  } catch {
    versions.value = versions.value
  }
}

async function loadRuns() {
  try {
    runs.value = await scriptApi.runs(scriptId.value, 20)
  } catch {
    /* 忽略列表刷新失败 */
  }
}

function onSideTabChange(name: string) {
  if (name === 'runs') loadRuns()
  if (name === 'versions') loadVersions()
}

async function save(silent = false): Promise<boolean> {
  if (!canEdit.value) return false
  if (!form.name.trim()) {
    ElMessage.warning('脚本名称不能为空')
    return false
  }
  let params: Record<string, any>
  try {
    params = parseParamsText(form.paramsText)
  } catch (e: any) {
    ElMessage.error(e?.message || '默认参数格式不正确')
    return false
  }
  // 绑定凭证以选择器为准：剔除参数中手写的 credential_ref，由显式 credentialRef 统一落库
  delete params.credential_ref
  if (status.value === '已生效' && !silent) {
    try {
      await ElMessageBox.confirm(
        '已生效脚本修改保存后将退回草稿，需重新提交审批并生效后才能被 AI_SCRIPT 执行。是否继续？',
        '修改已生效脚本',
        { type: 'warning', confirmButtonText: '继续保存', cancelButtonText: '取消' }
      )
    } catch {
      return false
    }
  }
  saving.value = true
  try {
    const res = await scriptApi.update(scriptId.value, {
      name: form.name.trim(),
      language: form.language,
      description: form.description || null,
      content: content.value,
      dependencyManifest: form.deps,
      networkWhitelist: form.network,
      params,
      timeoutMs: form.timeoutMs,
      credentialRef: form.credentialRef || '',
      changeNote: form.changeNote || undefined
    })
    checkResult.value = null
    form.changeNote = ''
    applyDetail(res)
    if (!silent) ElMessage.success(`已保存为 v${res.version}`)
    loadVersions()
    return true
  } catch {
    return false
  } finally {
    saving.value = false
  }
}

async function runCheck() {
  if (!canEdit.value) return
  checking.value = true
  try {
    if (dirty.value) {
      const res = await scriptApi.checkInline({
        runtime: runtimeOf(form.language),
        content: content.value,
        dependencyManifest: form.deps,
        networkWhitelist: form.network
      })
      checkResult.value = res
      sideTab.value = 'check'
      if (res.ok) {
        ElMessage.warning('静态检查通过，但当前有未保存修改：请保存后重新检查，检查快照才可用于提交审批')
      } else {
        ElMessage.error(`静态检查未通过：${res.errorCount} 项阻断问题`)
      }
    } else {
      const res = await scriptApi.check(scriptId.value)
      checkResult.value = res
      sideTab.value = 'check'
      if (res.ok) {
        ElMessage.success(`静态检查通过（${res.status}${res.warningCount ? '，' + res.warningCount + ' 项提示' : ''}）`)
      } else {
        ElMessage.error(`静态检查未通过：${res.errorCount} 项阻断问题`)
      }
      const d = await scriptApi.detail(scriptId.value)
      detail.value = d
      runs.value = d.recentRuns || runs.value
    }
  } finally {
    checking.value = false
  }
}

async function runDryRun() {
  if (!canEdit.value) return
  if (!sandboxAvailable.value) {
    ElMessage.warning('沙箱服务不可用，暂不可试运行')
    return
  }
  if (dirty.value) {
    try {
      await ElMessageBox.confirm('当前有未保存修改，试运行将执行已保存的版本。是否先保存并试运行？', '试运行', {
        type: 'info',
        confirmButtonText: '保存并试运行',
        cancelButtonText: '取消'
      })
    } catch {
      return
    }
    const ok = await save(true)
    if (!ok) return
  }
  let params: Record<string, any>
  let inputRows: Record<string, any>[]
  try {
    params = parseParamsText(dryParamsText.value, '运行参数')
    inputRows = parseInputRows(dryInputRowsText.value)
  } catch (e: any) {
    ElMessage.error(e?.message || '试运行输入格式不正确')
    return
  }
  dryRunning.value = true
  sideTab.value = 'dryrun'
  try {
    const res = await scriptApi.dryRun(scriptId.value, {
      params,
      inputRows,
      credentialRef: dryCredentialRefPayload()
    })
    dryResult.value = res
    if (res.status === 'SUCCEEDED') {
      ElMessage.success(`试运行成功：${res.rowCount ?? 0} 行，耗时 ${res.durationMs ?? '-'} ms`)
    } else {
      ElMessage.warning(`试运行未成功：${res.status}${res.errorCode ? '（' + res.errorCode + '）' : ''}`)
    }
    await Promise.all([loadRuns(), scriptApi.detail(scriptId.value).then((d) => (detail.value = d)).catch(() => undefined)])
  } finally {
    dryRunning.value = false
  }
}

async function submitApproval() {
  if (!canEdit.value) return
  if (dirty.value) {
    ElMessage.warning('请先保存当前修改')
    return
  }
  const d = detail.value
  if (!d?.checkFresh || !['PASS', 'WARN'].includes(d?.lastCheckStatus || '')) {
    ElMessage.warning('提交审批前需先完成静态安全检查并通过（且检查结果与当前内容一致）')
    sideTab.value = 'check'
    return
  }
  let opinion = ''
  try {
    const res = await ElMessageBox.prompt('可填写提交说明（选填）', '提交审批', {
      confirmButtonText: '提交审批',
      cancelButtonText: '取消',
      inputPlaceholder: '例如：新增订单增量采集脚本，请审核'
    })
    opinion = res.value || ''
  } catch {
    return
  }
  submitting.value = true
  try {
    const res = await scriptApi.submitApproval(scriptId.value, opinion || undefined)
    checkResult.value = null
    applyDetail(res)
    ElMessage.success('已提交审批，请在「审批中心 → 脚本准入」审核')
    loadVersions()
  } finally {
    submitting.value = false
  }
}

async function disableScript() {
  try {
    await ElMessageBox.confirm('停用后 AI_SCRIPT 将无法执行该脚本，可重新提交审批生效。确认停用？', '停用脚本', {
      type: 'warning'
    })
  } catch {
    return
  }
  const res = await scriptApi.disable(scriptId.value)
  checkResult.value = null
  applyDetail(res)
  ElMessage.success('脚本已停用')
}

async function removeScript() {
  try {
    await ElMessageBox.confirm('确认删除该脚本及其检查报告/试运行记录/版本快照？删除后不可恢复。', '删除脚本', {
      type: 'warning'
    })
  } catch {
    return
  }
  await scriptApi.remove(scriptId.value)
  ElMessage.success('脚本已删除')
  router.push('/scripts')
}

async function runAiRewrite() {
  if (!canEdit.value) return
  const instruction = aiInstruction.value.trim()
  if (!instruction) {
    ElMessage.warning('请先输入改稿指令（自然语言描述局部修改）')
    return
  }
  aiRewriting.value = true
  try {
    const res = await scriptApi.aiRewrite(scriptId.value, {
      instruction,
      content: content.value,
      language: form.language
    })
    aiResult.value = res
    aiDiff.value = diffLines(res.originalContent || '', res.proposedContent || '')
    aiDialog.value = true
    if (res.degraded) {
      ElMessage.warning('AI 改稿模型暂不可用，已降级为原文保持不变，可稍后重试')
    } else if (!res.changed) {
      ElMessage.info('AI 未产生改动')
    }
  } finally {
    aiRewriting.value = false
  }
}

async function adoptAiRewrite() {
  const r = aiResult.value
  if (!r || !r.changed) return
  try {
    if (aiContentDiverged.value) {
      await ElMessageBox.confirm(
        '请求改稿后编辑器内容已发生变化：采纳将覆盖你在此期间的人工修改（人工编辑优先）。确认采纳 AI 建议稿？',
        '覆盖人工修改确认',
        { type: 'warning', confirmButtonText: '仍然采纳', cancelButtonText: '放弃采纳' }
      )
    } else {
      await ElMessageBox.confirm(
        '采纳后仅将建议稿回填到编辑器（不自动保存、不试运行、不提交审批），需重新静态检查并保存。是否采纳？',
        '采纳 AI 改稿',
        { type: 'info', confirmButtonText: '采纳到编辑器', cancelButtonText: '取消' }
      )
    }
  } catch {
    return
  }
  content.value = r.proposedContent
  if (!form.changeNote.trim() && r.changeNote) {
    form.changeNote = `AI 改稿：${r.changeNote}`.slice(0, 512)
  }
  checkResult.value = null
  aiDialog.value = false
  aiResult.value = null
  aiDiff.value = []
  ElMessage.success('已回填编辑器（未保存）：请重新静态检查后保存')
}

function discardAiRewrite() {
  aiDialog.value = false
  aiResult.value = null
  aiDiff.value = []
}

async function openVersion(v: ScriptVersionView) {
  versionDetail.value = await scriptApi.versionDetail(scriptId.value, v.versionId)
  versionDialog.value = true
}

async function restoreVersion(v: ScriptVersionView) {
  try {
    await ElMessageBox.confirm(`将基于 v${v.version} 生成新版本并回到草稿，需重新检查与审批。确认回滚？`, '回滚版本', {
      type: 'warning'
    })
  } catch {
    return
  }
  restoring.value = true
  try {
    const res = await scriptApi.restoreVersion(scriptId.value, v.versionId, `回滚至 v${v.version}`)
    checkResult.value = null
    applyDetail(res)
    versionDialog.value = false
    ElMessage.success(`已回滚至 v${v.version} 内容，新版本 v${res.version}（草稿）`)
    loadVersions()
  } finally {
    restoring.value = false
  }
}

function gotoFinding(f: any) {
  if (f?.line) editorRef.value?.revealLine(Number(f.line), Number(f.col || 1))
}

watch(
  () => route.params.id,
  (id, old) => {
    if (id && id !== old) {
      checkResult.value = null
      dryResult.value = null
      versionDetail.value = null
      dryCredentialChoice.value = DRY_CREDENTIAL_SCRIPT
      discardAiRewrite()
      aiInstruction.value = ''
      detail.value = null
      load()
    }
  }
)

onMounted(() => load())
</script>

<style scoped>
.banner {
  margin-bottom: 12px;
}
.workbench {
  display: grid;
  grid-template-columns: minmax(0, 1.25fr) minmax(380px, 0.95fr);
  gap: 14px;
  align-items: start;
}
@media (max-width: 1280px) {
  .workbench {
    grid-template-columns: minmax(0, 1fr);
  }
}
.editor-card {
  padding: 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.editor-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.editor-head .spacer {
  flex: 1;
}
.hash {
  font-size: 12px;
}
.editor-foot {
  font-size: 12px;
  line-height: 1.7;
}
.side-card {
  padding: 8px 14px 14px;
}
.side-card :deep(.el-tabs__header) {
  margin-bottom: 12px;
}
.side-form :deep(.el-form-item) {
  margin-bottom: 12px;
}
.side-form :deep(.el-form-item__content) {
  flex-direction: column;
  align-items: stretch;
}
.side-form :deep(.el-form-item__content > .el-button + .tip) {
  margin-top: 6px;
}
.tip {
  font-size: 12px;
  line-height: 1.6;
}
.inline-tip {
  margin-left: 4px;
}
.demand-name {
  margin-left: 8px;
  font-size: 12px;
}
.check-summary {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}
.check-summary .note {
  font-size: 12px;
}
.side-actions {
  margin-top: 10px;
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.block {
  margin-bottom: 10px;
}
.section-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--sdp-text);
  margin: 12px 0 8px;
}
.ai-rewrite-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.ai-rewrite-bar .el-input {
  flex: 1;
  min-width: 240px;
}
.ai-tip {
  font-size: 12px;
}
.footer-tip {
  margin-right: 10px;
}
.ai-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}
.diff-view {
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
  max-height: 460px;
  overflow: auto;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
  line-height: 1.6;
  background: var(--el-fill-color-blank);
}
.diff-line {
  display: flex;
  align-items: flex-start;
  white-space: pre;
}
.diff-line .ln {
  flex: 0 0 42px;
  text-align: right;
  padding-right: 8px;
  color: var(--el-text-color-placeholder);
  user-select: none;
}
.diff-line .sign {
  flex: 0 0 18px;
  text-align: center;
  user-select: none;
}
.diff-line .code {
  flex: 1;
  padding-right: 10px;
}
.diff-line.add {
  background: var(--el-color-success-light-9);
}
.diff-line.add .sign {
  color: var(--el-color-success);
}
.diff-line.del {
  background: var(--el-color-danger-light-9);
}
.diff-line.del .sign {
  color: var(--el-color-danger);
}
</style>
