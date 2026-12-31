<template>
  <div class="page">
    <SdPageHeader :title="detail?.demand?.demandName || '需求详情'" :subtitle="demandId" back>
      <template #tag>
        <SdStatusTag v-if="detail" :status="detail.demand.status" />
        <el-tag v-if="detail" size="small" type="info">v{{ detail.demand.version }}</el-tag>
      </template>
      <template #actions>
        <el-button v-if="canAudit" type="warning" @click="$router.push(`/demands/audit/${demandId}`)">审核</el-button>
        <el-button v-if="canEdit" type="primary" @click="$router.push(`/demands/${demandId}/change`)">编辑</el-button>
        <el-button v-if="canBindSource" type="primary" @click="openAddBinding">
          {{ bindings.length ? '添加数据源' : '关联数据源' }}
        </el-button>
        <el-button v-if="detail?.demand?.sourceId && user.hasPerm('source:view')" @click="$router.push(`/sources/${detail.demand.sourceId}`)">数据源</el-button>
        <el-button v-if="canUseAgent" type="primary" plain @click="openAiAssistant">AI 助手</el-button>
        <el-button v-if="canUseAgent" plain @click="agentVisible = true">AI 草稿</el-button>
        <el-button
          v-if="canEditMapping"
          :type="detail?.mappingComplete === false ? 'warning' : 'default'"
          @click="openMappingDialog"
        >
          {{ detail?.mappingComplete === false ? '补全技术映射' : '技术映射' }}
        </el-button>
        <el-button
          v-if="canCreateJob"
          type="primary"
          :disabled="detail?.mappingComplete === false"
          :title="detail?.mappingComplete === false ? '技术映射待补全，请先点击「补全技术映射」' : ''"
          @click="$router.push(`/jobs/create?demandId=${demandId}`)"
        >
          建任务
        </el-button>
        <el-button v-if="(jobs.length || detail?.demand?.jobId) && user.hasPerm('job:view')" @click="$router.push(`/jobs?demandId=${demandId}`)">任务</el-button>
        <el-button v-if="canChange" @click="changeVisible = true">变更</el-button>
        <el-button v-if="canArchive" type="danger" plain @click="archive">归档</el-button>
        <el-button @click="$router.push(`/results?demandId=${demandId}`)">查看采集结果</el-button>
      </template>
    </SdPageHeader>

    <SdStateView :loading="loading" :error="!!error" :error-text="error" @retry="load">
      <el-card v-if="detail" shadow="never">
        <el-tabs v-model="tab">
          <el-tab-pane label="概览" name="overview">
            <div class="ov">
              <el-alert
                v-if="detail.mappingComplete === false"
                type="warning"
                :closable="false"
                show-icon
                class="mapping-warning"
                :title="`技术映射待补全：${(detail.missingSourceFields || []).join('、') || '尚未配置字段映射'}`"
                description="审核已通过，可由采集执行者在「补全技术映射」中填写源字段/结果表 key；补全前不可建任务或执行采集。"
              />
              <!-- 指标条：状态 / 优先级 / 负责人 / 编号（点击可复制） -->
              <div class="ov-metrics">
                <div class="ov-tile">
                  <div class="tile-label">当前状态</div>
                  <div class="tile-value"><SdStatusTag :status="detail.demand.status" /></div>
                  <div class="tile-extra">版本 v{{ detail.demand.version }} · 更新 {{ fmtShort(detail.demand.updateTime) }}</div>
                </div>
                <div class="ov-tile">
                  <div class="tile-label">优先级</div>
                  <div class="tile-value">
                    <el-icon class="tile-icon"><Star /></el-icon>
                    P{{ detail.demand.priority }}
                  </div>
                  <div class="tile-extra">{{ priorityText }}</div>
                </div>
                <div class="ov-tile">
                  <div class="tile-label">创建人</div>
                  <div class="tile-value">
                    <el-icon class="tile-icon"><User /></el-icon>
                    {{ detail.demand.ownerName || detail.demand.ownerId }}
                  </div>
                  <div class="tile-extra">{{ detail.demand.ownerId }} · 创建于 {{ fmtShort(detail.demand.createTime) }}</div>
                </div>
                <div class="ov-tile">
                  <div class="tile-label">需求编号</div>
                  <div class="tile-value">
                    <button class="code-btn mono" title="点击复制" @click="copyDemandId">
                      {{ detail.demand.demandId }}
                      <el-icon><CopyDocument /></el-icon>
                    </button>
                  </div>
                  <div class="tile-extra">点击编号可一键复制</div>
                </div>
              </div>

              <div class="ov-grid">
                <!-- 主栏：需求说明 + 采集参数 -->
                <div class="ov-main">
                  <section class="ov-card">
                    <header class="ov-card-head">
                      <span class="dot" />需求说明
                    </header>
                    <div v-if="detail.demand.descHtml" class="rich-text" v-html="detail.demand.descHtml" />
                    <p v-else class="ov-empty">{{ detail.demand.remark || '未填写需求说明' }}</p>
                  </section>

                  <section class="ov-card">
                    <header class="ov-card-head">
                      <span class="dot" />关联任务
                      <span v-if="jobs.length" class="count">{{ jobs.length }} 个任务</span>
                      <el-button
                        v-if="jobs.length && user.hasPerm('job:view')"
                        link
                        type="primary"
                        size="small"
                        class="head-more"
                        @click="$router.push(`/jobs?demandId=${demandId}`)"
                      >
                        全部任务
                      </el-button>
                    </header>
                    <template v-if="jobs.length">
                      <div v-for="job in jobs" :key="job.jobId" class="ov-job">
                        <div class="ov-job-head">
                          <el-tag size="small" :type="!job.sourceKey || job.sourceKey === 'default' ? 'info' : 'primary'">
                            {{ job.sourceKey || 'default' }}
                          </el-tag>
                          <button
                            v-if="user.hasPerm('job:view')"
                            class="link-btn ov-job-name"
                            :title="`查看任务 ${job.jobId}`"
                            @click="$router.push(`/jobs/${job.jobId}`)"
                          >
                            {{ job.jobName || job.jobId }}
                          </button>
                          <span v-else class="ov-job-name">{{ job.jobName || job.jobId }}</span>
                          <SdStatusTag v-if="job.jobStatus" :status="job.jobStatus" type="job" />
                          <SdStatusTag v-if="job.lastExecStatus" :status="job.lastExecStatus" type="exec" />
                        </div>
                        <div class="ov-job-meta">
                          <el-link
                            v-if="user.hasPerm('job:view')"
                            type="primary"
                            class="mono ov-job-id"
                            @click="$router.push(`/jobs/${job.jobId}`)"
                          >
                            {{ job.jobId }}
                          </el-link>
                          <span v-else class="mono">{{ job.jobId }}</span>
                          <span v-if="job.sourceId" class="mono muted" :title="job.sourceId">数据源 {{ job.sourceName || job.sourceId }}</span>
                          <span v-if="job.cronExpr" class="mono muted">Cron {{ job.cronExpr }}</span>
                          <span class="muted">最近执行 {{ job.lastExecTime ? fmtTime(job.lastExecTime) : '-' }}</span>
                        </div>
                      </div>
                    </template>
                    <template v-else-if="detail.demand.jobId">
                      <button v-if="user.hasPerm('job:view')" class="ov-action" @click="$router.push(`/jobs/${detail.demand.jobId}`)">
                        <el-icon><LinkIcon /></el-icon>
                        <span class="mono">{{ detail.demand.jobId }}</span>
                        <el-icon><ArrowRight /></el-icon>
                      </button>
                      <div v-else class="ov-kv is-first">
                        <span class="k">关联任务</span>
                        <span class="v mono">{{ detail.demand.jobId }}</span>
                      </div>
                    </template>
                    <p v-else class="ov-empty">未关联任务（已关联数据源后可「建任务」）</p>
                  </section>
                </div>

                <!-- 侧栏：数据源 / 结果表 / 附件 -->
                <aside class="ov-side">
                  <section class="ov-card">
                    <header class="ov-card-head">
                      <span class="dot" />数据源
                      <span v-if="bindings.length" class="count">{{ bindings.length }} 个绑定</span>
                    </header>
                    <template v-if="bindings.length">
                      <div v-for="b in bindings" :key="b.demandSourceId" class="binding-item">
                        <div class="binding-head">
                          <el-tag size="small" :type="b.sourceKey === 'default' ? 'info' : 'primary'">{{ b.sourceKey }}</el-tag>
                          <button
                            v-if="user.hasPerm('source:view')"
                            class="link-btn mono"
                            :title="b.sourceName || b.sourceId"
                            @click="$router.push(`/sources/${b.sourceId}`)"
                          >
                            {{ b.sourceId }}
                          </button>
                          <span v-else class="mono">{{ b.sourceId }}</span>
                          <el-tag v-if="b.status === '停用'" size="small" type="danger">停用</el-tag>
                          <span class="binding-type">{{ sourceTypeLabel(b.sourceType) }}</span>
                        </div>
                        <div class="ov-kv is-first">
                          <span class="k">关联任务</span>
                          <span class="v">
                            <template v-if="b.jobIds && b.jobIds.length">
                              <span v-for="jid in b.jobIds" :key="jid" class="binding-job">
                                <el-link
                                  v-if="user.hasPerm('job:view')"
                                  type="primary"
                                  class="mono job-link"
                                  :title="jobById.get(jid)?.jobName || jid"
                                  @click="$router.push(`/jobs/${jid}`)"
                                >
                                  {{ jid }}
                                </el-link>
                                <span v-else class="mono job-link">{{ jid }}</span>
                                <SdStatusTag v-if="jobById.get(jid)?.jobStatus" :status="jobById.get(jid).jobStatus" type="job" />
                              </span>
                            </template>
                            <span v-else class="muted">未建任务</span>
                          </span>
                        </div>
                        <div v-if="bindingConfigSummary(b)" class="ov-kv">
                          <span class="k">绑定参数</span>
                          <span class="v mono small" :title="bindingConfigSummary(b)">{{ bindingConfigSummary(b) }}</span>
                        </div>
                        <div v-if="b.variableDefs && b.variableDefs.length" class="ov-kv">
                          <span class="k">变量</span>
                          <span class="v small">{{ b.variableDefs.map((v: any) => v.name).join('、') }}</span>
                        </div>
                        <div class="binding-actions">
                          <el-button v-if="canBindSource" link type="primary" size="small" @click="openEditBinding(b)">
                            编辑参数
                          </el-button>
                          <el-button v-if="canCreateBindingJob(b)" link type="primary" size="small" @click="gotoCreateJob(b)">
                            建任务
                          </el-button>
                          <el-button
                            v-if="canBindSource && !(b.jobCount > 0)"
                            link
                            type="danger"
                            size="small"
                            @click="removeBinding(b)"
                          >
                            解绑
                          </el-button>
                        </div>
                      </div>
                    </template>
                    <template v-else-if="detail.demand.sourceId">
                      <button v-if="user.hasPerm('source:view')" class="ov-action" @click="$router.push(`/sources/${detail.demand.sourceId}`)">
                        <el-icon><LinkIcon /></el-icon>
                        <span class="mono">{{ detail.demand.sourceId }}</span>
                        <el-icon><ArrowRight /></el-icon>
                      </button>
                      <div v-else class="ov-kv is-first">
                        <span class="k">关联数据源</span>
                        <span class="v mono">{{ detail.demand.sourceId }}</span>
                      </div>
                      <div class="ov-kv is-first">
                        <span class="k">接入类型</span>
                        <span class="v">{{ sourceTypeLabel(detail.demand.sourceType) }}</span>
                      </div>
                    </template>
                    <p v-else class="ov-empty">未关联数据源（审核通过后点击「关联数据源」选择已有数据源）</p>
                    <div class="ov-kv" :class="{ 'is-first': !detail.demand.sourceId }">
                      <span class="k">授权依据</span>
                      <span class="v v-hl">{{ detail.demand.authBasis || '未登记' }}</span>
                    </div>
                    <div class="ov-kv">
                      <span class="k">允许用途</span>
                      <span class="v">{{ usageLimitText }}</span>
                    </div>
                    <div class="ov-kv">
                      <span class="k">共享上限</span>
                      <span class="v">{{ detail.demand.shareScope || '部门内' }}</span>
                    </div>
                    <div class="ov-kv">
                      <span class="k">数据出境</span>
                      <span class="v">
                        <template v-if="detail.demand.crossBorder === 1">涉及 · 评估：{{ detail.demand.crossBorderStatus || '未评估' }}</template>
                        <template v-else>不涉及</template>
                      </span>
                    </div>
                  </section>

                  <section class="ov-card">
                    <header class="ov-card-head"><span class="dot" />采集结果表</header>
                    <template v-if="resultTables.length > 1">
                      <div v-for="rt in resultTables" :key="rt.tableKey || 'default'" class="rt-item">
                        <div class="rt-head">
                          <span class="rt-name">{{ rt.displayName || rt.tableKey || '默认表' }}</span>
                          <el-tag size="small" :type="rt.built ? 'success' : 'info'">
                            {{ rt.built ? '已建表' : '待建表' }}
                          </el-tag>
                        </div>
                        <div class="ov-kv is-first">
                          <span class="k">结果子表</span>
                          <span class="v mono">{{ rt.tableKey || '默认' }}</span>
                        </div>
                        <div class="ov-kv">
                          <span class="k">物理表</span>
                          <span class="v mono">{{ rt.tableName }}</span>
                        </div>
                        <div class="ov-kv">
                          <span class="k">累计行数</span>
                          <span class="v">{{ rt.rowCount ?? 0 }} 行</span>
                        </div>
                      </div>
                    </template>
                    <template v-else>
                      <div class="ov-kv is-first">
                        <span class="k">描述名</span>
                        <span class="v">{{ detail.resultTable?.displayName || detail.demand.resultTableName || '未填写' }}</span>
                      </div>
                      <div class="ov-kv">
                        <span class="k">物理表</span>
                        <span class="v mono">{{ detail.resultTable?.tableName }}</span>
                      </div>
                      <div class="ov-kv">
                        <span class="k">建表状态</span>
                        <span class="v">
                          <el-tag size="small" :type="detail.resultTable?.built ? 'success' : 'info'">
                            {{ detail.resultTable?.built ? '已建表' : '待建表' }}
                          </el-tag>
                          <span class="muted" style="margin-left: 6px">累计 {{ detail.resultTable?.rowCount ?? 0 }} 行</span>
                        </span>
                      </div>
                    </template>
                    <button class="ov-action is-block" @click="$router.push(`/results?demandId=${demandId}`)">
                      <el-icon><DataLine /></el-icon>
                      查看采集数据
                      <el-icon><ArrowRight /></el-icon>
                    </button>
                  </section>

                  <section class="ov-card">
                    <header class="ov-card-head">
                      <span class="dot" />需求附件
                      <span class="count">{{ detail.attachments?.length || 0 }} 个</span>
                    </header>
                    <div v-if="detail.attachments?.length" class="attach-list">
                      <div
                        v-for="a in detail.attachments"
                        :key="a.attachmentId"
                        class="attach-item"
                        :title="`下载 ${a.fileName}`"
                        @click="downloadAttachment(a)"
                      >
                        <el-icon class="ficon"><Document /></el-icon>
                        <div class="fbody">
                          <div class="fname">{{ a.fileName }}</div>
                          <div class="fmeta">{{ formatSize(a.fileSize) }} · {{ fmtTime(a.createTime) }}</div>
                        </div>
                        <span class="dl"><el-icon><Download /></el-icon>下载</span>
                      </div>
                    </div>
                    <p v-else class="ov-empty">暂无附件</p>
                  </section>
                </aside>
              </div>
            </div>
          </el-tab-pane>

          <el-tab-pane label="字段清单" name="fields">
            <el-alert v-if="pendingFieldAdd" type="warning" :closable="false" show-icon class="pending-add-alert">
              <template #title>
                字段新增申请待审核（结果表：{{ pendingFieldAdd.tableKey || '默认表' }}）
              </template>
              <div class="pending-add-body">
                <div>
                  新增字段：
                  <span v-for="(f, fi) in pendingFieldAdd.fields" :key="fi" class="pending-add-field">
                    {{ f.resultField }}
                  </span>
                </div>
                <div class="muted">
                  审核通过后新增字段随采集生效；审核期间不影响当前采集执行与已有结果。
                </div>
              </div>
            </el-alert>
            <el-alert v-if="detail.mappingComplete === false" type="warning" :closable="false" show-icon class="pending-add-alert">
              <template #title>
                技术映射待补全（{{ detail.missingSourceFields?.length || 0 }} 个字段缺少源字段或默认值）
              </template>
              <div class="pending-add-body">
                <div v-if="detail.missingSourceFields?.length">
                  待补全字段：
                  <span v-for="f in detail.missingSourceFields" :key="f" class="pending-add-field">{{ f }}</span>
                </div>
                <div class="muted">
                  审核已通过，无需重新审核；请执行者点击右上角「补全技术映射」填写源字段/结果表 key 等，源字段或结果表变化时会重置关联任务水位以便重跑补采。
                </div>
              </div>
            </el-alert>
            <template v-if="fieldGroups.length">
              <div v-for="(g, gi) in fieldGroups" :key="g.tableKey || 'default'" class="ft-card">
                <div class="ft-head">
                  <div class="ft-title">
                    <span class="ft-index">结果表 {{ gi + 1 }}</span>
                    <span class="ft-name">{{ g.displayName }}</span>
                    <el-tag size="small" :type="g.tableKey ? 'primary' : 'info'">{{ g.tableKey || '默认表' }}</el-tag>
                    <span class="ft-count">{{ g.fields.length }} 个字段</span>
                  </div>
                  <div class="ft-meta">
                    <span v-if="g.tableName" class="ft-table mono">{{ g.tableName }}</span>
                    <el-tag v-if="g.built !== undefined" size="small" :type="g.built ? 'success' : 'info'">
                      {{ g.built ? '已建表' : '待建表' }}
                    </el-tag>
                    <el-button v-if="canAddFields" link type="primary" :icon="Plus" @click="openAddFields(g)">
                      添加字段
                    </el-button>
                  </div>
                </div>
                <el-table :data="g.fields" size="small" border>
                  <el-table-column prop="resultField" label="目标字段" min-width="200" />
                  <el-table-column label="源字段" width="160">
                    <template #default="{ row }">
                      <span v-if="row.sourceField">{{ row.sourceField }}</span>
                      <el-tag v-else-if="!row.defaultValue" size="small" type="danger">待补全</el-tag>
                      <span v-else class="muted">使用默认值</span>
                    </template>
                  </el-table-column>
                  <el-table-column prop="defaultValue" label="默认值" width="110" />
                  <el-table-column prop="dataType" label="类型" width="100" />
                  <el-table-column prop="transformRule" label="转换规则" min-width="160" />
                  <el-table-column prop="validateRule" label="校验规则" min-width="160" />
                  <el-table-column label="必填" width="70" align="center">
                    <template #default="{ row }">{{ row.isRequired === 1 ? '是' : '否' }}</template>
                  </el-table-column>
                  <el-table-column prop="bizMeaning" label="业务含义" min-width="140" />
                  <el-table-column prop="version" label="版本" width="70" />
                </el-table>
              </div>
            </template>
            <el-empty v-else description="暂无字段映射" :image-size="60" />
          </el-tab-pane>

          <el-tab-pane label="审批记录" name="approvals">
            <el-timeline v-if="detail.approvals?.length">
              <el-timeline-item
                v-for="a in detail.approvals"
                :key="a.recordId"
                :timestamp="a.opTime || a.decideTime || a.createTime"
                :type="a.action === '通过' ? 'success' : 'danger'"
              >
                <div>{{ a.action }} · 审批人：{{ a.approverName || a.approverId || '-' }}</div>
                <div class="muted">{{ a.opinion || '无意见' }}</div>
              </el-timeline-item>
            </el-timeline>
            <el-empty v-else description="暂无审批记录" :image-size="60" />
          </el-tab-pane>

          <el-tab-pane label="版本流转" name="history">
            <el-table :data="detail.history" size="small" empty-text="暂无流转记录">
              <el-table-column prop="version" label="版本" width="80" />
              <el-table-column label="动作" width="130">
                <template #default="{ row }">{{ row.action || '-' }}</template>
              </el-table-column>
              <el-table-column label="原状态" width="110">
                <template #default="{ row }">{{ row.fromStatus || '-' }}</template>
              </el-table-column>
              <el-table-column label="新状态" width="110">
                <template #default="{ row }">{{ row.toStatus || '-' }}</template>
              </el-table-column>
              <el-table-column label="操作人" width="140">
                <template #default="{ row }">{{ row.operatorName || row.operatorId || '-' }}</template>
              </el-table-column>
              <el-table-column label="说明" min-width="200">
                <template #default="{ row }">{{ row.remark || '-' }}</template>
              </el-table-column>
              <el-table-column prop="createTime" label="时间" width="170" />
            </el-table>
          </el-tab-pane>
        </el-tabs>
      </el-card>
    </SdStateView>

    <el-dialog
      v-model="addFieldsVisible"
      :title="`新增字段 · ${addFieldsTable?.displayName || addFieldsTable?.tableKey || '默认表'}`"
      width="960px"
      destroy-on-close
    >
      <el-alert
        type="info"
        :closable="false"
        show-icon
        title="新增字段提交后进入审核；审核通过后新增字段随采集生效，审核期间不影响当前采集执行与已有结果。"
      />
      <div class="add-field-toolbar">
        <span class="muted">结果表：{{ addFieldsTable?.tableKey || '默认表' }}</span>
        <el-button type="primary" plain size="small" :icon="Plus" @click="addFieldRow">添加字段</el-button>
      </div>
      <el-table :data="addFields" size="small" border>
        <el-table-column width="170">
          <template #header><span>目标字段<span class="req-mark">*</span></span></template>
          <template #default="{ row }">
            <el-input
              :model-value="row.resultField"
              size="small"
              maxlength="255"
              @update:model-value="(v: string) => onAddResultFieldInput(row, v)"
            />
          </template>
        </el-table-column>
        <el-table-column label="源字段" width="160">
          <template #default="{ row }"><el-input v-model="row.sourceField" size="small" placeholder="选填" /></template>
        </el-table-column>
        <el-table-column label="数据类型" width="110">
          <template #default="{ row }">
            <el-select v-model="row.dataType" size="small">
              <el-option v-for="t in ['字符串', '整数', '小数', '日期', '布尔']" :key="t" :label="t" :value="t" />
            </el-select>
          </template>
        </el-table-column>
        <el-table-column label="转换规则" min-width="140">
          <template #default="{ row }"><el-input v-model="row.transformRule" size="small" /></template>
        </el-table-column>
        <el-table-column label="校验规则" min-width="140">
          <template #default="{ row }"><el-input v-model="row.validateRule" size="small" /></template>
        </el-table-column>
        <el-table-column label="必填" width="64" align="center">
          <template #default="{ row }"><el-checkbox v-model="row.isRequired" /></template>
        </el-table-column>
        <el-table-column label="业务含义" min-width="130">
          <template #default="{ row }">
            <el-input v-model="row.bizMeaning" size="small" maxlength="255" placeholder="默认同目标字段，可修改" />
          </template>
        </el-table-column>
        <el-table-column label="操作" width="64" align="center">
          <template #default="{ $index }">
            <el-button link type="danger" :disabled="addFields.length <= 1" @click="addFields.splice($index, 1)">
              删除
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <template #footer>
        <el-button @click="addFieldsVisible = false">取消</el-button>
        <el-button type="primary" :loading="submittingAdd" @click="submitAddFields">提交审核</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="mappingVisible" title="补全技术映射" width="1180px" destroy-on-close>
      <el-alert
        type="info"
        :closable="false"
        show-icon
        title="仅补全源字段、结果表 key、类型/转换/校验规则/默认值等技术配置；不修改目标字段与需求业务内容、不重新审核。源字段或结果表 key 变化时会重置关联任务水位，请重新执行任务补采。"
      />
      <div class="add-field-toolbar">
        <span class="muted">共 {{ mappingGroups.length }} 张结果表 · {{ mappingRows.length }} 个字段</span>
        <span v-if="detail?.resultLocked" class="muted">结果表已有采集数据，暂不允许调整所属结果表</span>
      </div>
      <div class="mapping-cards">
        <div v-for="(g, gi) in mappingGroups" :key="g.tableKey || 'default'" class="ft-card">
          <div class="ft-head">
            <div class="ft-title">
              <span class="ft-index">结果表 {{ gi + 1 }}</span>
              <span class="ft-name">{{ g.displayName }}</span>
              <el-tag size="small" :type="g.tableKey ? 'primary' : 'info'">{{ g.tableKey || '默认表' }}</el-tag>
              <span class="ft-count">{{ g.fields.length }} 个字段</span>
              <el-tag v-if="g.missingCount > 0" size="small" type="warning">待补全 {{ g.missingCount }}</el-tag>
            </div>
            <div class="ft-meta">
              <span v-if="g.tableName" class="ft-table mono">{{ g.tableName }}</span>
              <el-tag v-if="g.built !== undefined" size="small" :type="g.built ? 'success' : 'info'">
                {{ g.built ? '已建表' : '待建表' }}
              </el-tag>
            </div>
          </div>
          <el-table :data="g.fields" size="small" border :row-class-name="mappingRowClass">
            <el-table-column prop="resultField" label="目标字段" min-width="180" />
            <el-table-column label="所属结果表 key" width="140">
              <template #default="{ row }">
                <el-input
                  v-model="row.tableKey"
                  size="small"
                  placeholder="默认表留空"
                  :disabled="detail?.resultLocked"
                  @change="applyTableKey(row)"
                />
              </template>
            </el-table-column>
            <el-table-column label="源字段" width="140">
              <template #default="{ row }">
                <el-input v-model="row.sourceField" size="small" placeholder="源字段或填默认值" />
              </template>
            </el-table-column>
            <el-table-column label="默认值" width="110">
              <template #default="{ row }"><el-input v-model="row.defaultValue" size="small" placeholder="选填" /></template>
            </el-table-column>
            <el-table-column label="数据类型" width="105">
              <template #default="{ row }">
                <el-select v-model="row.dataType" size="small">
                  <el-option v-for="t in ['字符串', '整数', '小数', '日期', '布尔']" :key="t" :label="t" :value="t" />
                </el-select>
              </template>
            </el-table-column>
            <el-table-column label="转换规则" min-width="120">
              <template #default="{ row }"><el-input v-model="row.transformRule" size="small" /></template>
            </el-table-column>
            <el-table-column label="校验规则" min-width="120">
              <template #default="{ row }"><el-input v-model="row.validateRule" size="small" /></template>
            </el-table-column>
            <el-table-column label="必填" width="56" align="center">
              <template #default="{ row }"><el-checkbox v-model="row.isRequired" /></template>
            </el-table-column>
            <el-table-column label="业务含义" min-width="120">
              <template #default="{ row }">
                <el-input v-model="row.bizMeaning" size="small" maxlength="255" placeholder="默认同目标字段" />
              </template>
            </el-table-column>
          </el-table>
        </div>
        <el-empty v-if="!mappingGroups.length" description="暂无字段映射可补全" :image-size="60" />
      </div>
      <template #footer>
        <el-button @click="mappingVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingMapping" @click="submitMappings">保存技术映射</el-button>
      </template>
    </el-dialog>

    <SdDemandChangeDialog v-model="changeVisible" :demand="detail?.demand" @saved="load" />
    <SdDemandSourceDialog v-model="sourceVisible" :demand="detail?.demand" :binding="editingBinding" @saved="load" />
    <SdAgentAssistant
      v-model="agentVisible"
      :demand-id="demandId"
      :demand-name="detail?.demand?.demandName || ''"
    />
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  ArrowRight,
  CopyDocument,
  DataLine,
  Document,
  Download,
  Link as LinkIcon,
  Plus,
  Star,
  User
} from '@element-plus/icons-vue'
import SdPageHeader from '@/components/SdPageHeader.vue'
import SdStateView from '@/components/SdStateView.vue'
import SdStatusTag from '@/components/SdStatusTag.vue'
import SdDemandChangeDialog from '@/components/SdDemandChangeDialog.vue'
import SdDemandSourceDialog from '@/components/SdDemandSourceDialog.vue'
import SdAgentAssistant from '@/components/SdAgentAssistant.vue'
import { http } from '@/utils/request'
import { sourceTypeLabel } from '@/utils/sourceType'
import { useUserStore } from '@/stores/user'
import { useAiStore } from '@/stores/ai'

const route = useRoute()
const router = useRouter()
const user = useUserStore()
const ai = useAiStore()
const demandId = route.params.id as string
const loading = ref(false)
const error = ref('')
const detail = ref<any>(null)
const resultTables = computed<any[]>(() => {
  const list = detail.value?.resultTables
  if (Array.isArray(list) && list.length) return list
  return detail.value?.resultTable ? [detail.value.resultTable] : []
})

/** FR-08：需求声明的允许用途（兼容逗号分隔字符串与数组；空 = 不限制） */
const usageLimitText = computed(() => {
  const raw = detail.value?.demand?.usageLimit
  const list = Array.isArray(raw)
    ? raw.map((v: any) => String(v).trim()).filter(Boolean)
    : String(raw || '')
        .split(/[,;、]/)
        .map((v) => v.trim())
        .filter(Boolean)
  return list.length ? list.join('、') : '不限制'
})

/** 字段清单按结果表分组，用于表卡片形式展示 */
const fieldGroups = computed<any[]>(() => {
  const mappings = detail.value?.mappings || []
  const metaByKey = new Map<string, any>()
  for (const rt of resultTables.value) metaByKey.set(rt.tableKey || '', rt)
  const groups: any[] = []
  const groupMap = new Map<string, any>()
  for (const m of mappings) {
    const key = m.tableKey || ''
    let g = groupMap.get(key)
    if (!g) {
      const meta = metaByKey.get(key)
      g = {
        tableKey: key,
        displayName: meta?.displayName || (key || '默认表'),
        tableName: meta?.tableName || '',
        built: meta?.built,
        rowCount: meta?.rowCount,
        fields: []
      }
      groupMap.set(key, g)
      groups.push(g)
    }
    g.fields.push(m)
  }
  return groups
})
const tab = ref('overview')
const changeVisible = ref(false)
const sourceVisible = ref(false)
const editingBinding = ref<any>(null)
const agentVisible = ref(false)
const bindings = computed<any[]>(() => detail.value?.sourceBindings || [])
const jobs = computed<any[]>(() => detail.value?.jobs || [])
const jobById = computed(() => {
  const map = new Map<string, any>()
  for (const j of jobs.value) map.set(j.jobId, j)
  return map
})

/** AI 助手入口：与 /api/v1/agent/** 权限一致（需求提交者/采集执行者/管理者） */
const canUseAgent = computed(
  () => !!detail.value && user.hasPerm(['demand:edit', 'demand:create', 'demand:mapping_edit'])
)

/** 打开全局 AI 抽屉并携带当前需求上下文 */
function openAiAssistant() {
  ai.openDrawer({ type: 'demand', id: demandId })
}

const pendingFieldAdd = computed<any>(() => detail.value?.pendingFieldAdd || null)
const canAddFields = computed(
  () =>
    detail.value &&
    ['采集中', '已完成'].includes(detail.value.demand.status) &&
    user.hasPerm('demand:field_add')
)
const canEditMapping = computed(
  () =>
    detail.value &&
    !detail.value?.pendingFieldAdd &&
    ['开发中', '采集中', '已完成'].includes(detail.value.demand.status) &&
    user.hasPerm('demand:mapping_edit')
)

const mappingVisible = ref(false)
const mappingRows = ref<any[]>([])
const savingMapping = ref(false)

/** 映射弹窗按结果表分卡片：以 groupKey（失焦确认后的 tableKey）分组，避免输入过程中卡片跳动 */
const mappingGroups = computed<any[]>(() => {
  const metaByKey = new Map<string, any>()
  for (const rt of resultTables.value) metaByKey.set(rt.tableKey || '', rt)
  const baseName = detail.value?.demand?.resultTableName || detail.value?.demand?.demandName || '采集结果表'
  const groups: any[] = []
  const groupMap = new Map<string, any>()
  for (const row of mappingRows.value) {
    const key = String(row.groupKey ?? row.tableKey ?? '').trim()
    let g = groupMap.get(key)
    if (!g) {
      const meta = metaByKey.get(key)
      const suffix = key ? '_' + key.toLowerCase().replace(/[^a-z0-9_]/g, '_') : ''
      g = {
        tableKey: key,
        displayName: meta?.displayName || (key ? `${baseName}·${key}` : baseName),
        tableName: meta?.tableName || `r_${String(demandId).toLowerCase().replace(/[^a-z0-9_]/g, '_')}${suffix}`,
        built: meta ? !!meta.built : false,
        missingCount: 0,
        fields: []
      }
      groupMap.set(key, g)
      groups.push(g)
    }
    g.fields.push(row)
    if (!String(row.sourceField || '').trim() && !String(row.defaultValue || '').trim()) {
      g.missingCount += 1
    }
  }
  return groups
})

function applyTableKey(row: any) {
  row.groupKey = String(row.tableKey || '').trim()
}

function mappingRowClass({ row }: any) {
  const empty = !String(row.sourceField || '').trim() && !String(row.defaultValue || '').trim()
  return empty ? 'mapping-row-missing' : ''
}

function openMappingDialog() {
  mappingRows.value = (detail.value?.mappings || []).map((m: any) => {
    const required = typeof m.isRequired === 'boolean' ? m.isRequired : m.isRequired === 1
    const key = String(m.tableKey || '').trim()
    return {
      resultField: m.resultField,
      sourceField: m.sourceField || '',
      tableKey: key,
      groupKey: key,
      dataType: m.dataType || '字符串',
      transformRule: m.transformRule || '',
      validateRule: m.validateRule || '',
      defaultValue: m.defaultValue || '',
      isRequired: required,
      bizMeaning: m.bizMeaning || ''
    }
  })
  mappingVisible.value = true
}

async function submitMappings() {
  if (!mappingRows.value.length) {
    ElMessage.warning('暂无字段映射可补全')
    return
  }
  const invalidKey = mappingRows.value.find((r: any) => {
    const k = String(r.tableKey || '').trim()
    return k && !/^[A-Za-z0-9_]{1,40}$/.test(k)
  })
  if (invalidKey) {
    ElMessage.error(`字段「${invalidKey.resultField}」的所属结果表不合法（仅字母/数字/下划线，长度≤40）`)
    return
  }
  const missing = mappingRows.value.filter(
    (r: any) => !String(r.sourceField || '').trim() && !String(r.defaultValue || '').trim()
  )
  if (missing.length) {
    ElMessage.error(`以下字段需填写源字段或默认值：${missing.map((r: any) => r.resultField).join('、')}`)
    return
  }
  savingMapping.value = true
  try {
    await http.put(`/demands/${demandId}/technical-mappings`, mappingRows.value.map((r: any) => ({
      resultField: r.resultField,
      sourceField: String(r.sourceField || '').trim() || undefined,
      tableKey: String(r.tableKey || '').trim(),
      dataType: r.dataType || '字符串',
      transformRule: r.transformRule || undefined,
      validateRule: r.validateRule || undefined,
      defaultValue: String(r.defaultValue || '').trim() || undefined,
      isRequired: !!r.isRequired,
      bizMeaning: r.bizMeaning || undefined
    })))
    ElMessage.success('技术映射已保存；若变更了源字段或结果表 key 将重置关联任务水位，请重新执行任务补采')
    mappingVisible.value = false
    await load()
  } finally {
    savingMapping.value = false
  }
}

const addFieldsVisible = ref(false)
const addFieldsTable = ref<any>(null)
const addFields = ref<any[]>([])
const submittingAdd = ref(false)

function newAddFieldRow() {
  return {
    resultField: '',
    lastResultField: '',
    sourceField: '',
    dataType: '字符串',
    transformRule: '',
    validateRule: '',
    isRequired: false,
    bizMeaning: ''
  }
}

/** 业务含义默认跟随目标字段：未手动改过（或已清空）时随目标字段变化，手动修改后不再覆盖 */
function onAddResultFieldInput(row: any, value: string) {
  const prev = String(row.lastResultField ?? '').trim()
  const meaning = String(row.bizMeaning || '').trim()
  row.resultField = value
  if (!meaning || meaning === prev) {
    row.bizMeaning = value
  }
  row.lastResultField = value
}

function openAddFields(group: any) {
  addFieldsTable.value = group
  addFields.value = [newAddFieldRow()]
  addFieldsVisible.value = true
}

function addFieldRow() {
  addFields.value.push(newAddFieldRow())
}

async function submitAddFields() {
  if (!addFields.value.length) {
    ElMessage.warning('请至少添加 1 个字段')
    return
  }
  if (addFields.value.some((r) => !String(r.resultField || '').trim())) {
    ElMessage.error('请填写新增字段的目标字段')
    return
  }
  if (addFields.value.some((r) => String(r.resultField || '').trim().length > 255)) {
    ElMessage.error('目标字段不能超过 255 个字符')
    return
  }
  const names = addFields.value.map((r) => String(r.resultField).trim().toLowerCase())
  if (new Set(names).size !== names.length) {
    ElMessage.error('新增字段存在重复的目标字段')
    return
  }
  submittingAdd.value = true
  try {
    await http.post(`/demands/${demandId}/field-additions`, {
      tableKey: addFieldsTable.value?.tableKey || '',
      fields: addFields.value.map((r) => ({
        resultField: String(r.resultField).trim(),
        sourceField: r.sourceField || undefined,
        dataType: r.dataType || '字符串',
        transformRule: r.transformRule || undefined,
        validateRule: r.validateRule || undefined,
        isRequired: !!r.isRequired,
        bizMeaning: r.bizMeaning || undefined
      }))
    })
    ElMessage.success('新增字段申请已提交审核')
    addFieldsVisible.value = false
    await load()
  } finally {
    submittingAdd.value = false
  }
}

const canAudit = computed(
  () => detail.value?.demand?.status === '待审核' && user.hasPerm(['demand:audit', 'approval:audit'])
)
const hasJob = computed(() => jobs.value.length > 0 || !!detail.value?.demand?.jobId)
const canEdit = computed(
  () =>
    detail.value &&
    !detail.value?.pendingFieldAdd &&
    ['待审核', '已驳回', '开发中'].includes(detail.value.demand.status) &&
    user.hasPerm('demand:edit') &&
    user.canOperateOwner(detail.value.demand.ownerId)
)
const canBindSource = computed(
  () =>
    detail.value &&
    ['开发中', '采集中', '已完成'].includes(detail.value.demand.status) &&
    user.hasPerm('source:manage')
)
const canCreateJob = computed(() => {
  if (!detail.value || detail.value.demand.status !== '采集中' || !user.hasPerm('job:config')) return false
  const list = bindings.value
  if (list.length) {
    return list.some((b: any) => b.status !== '停用' && !(b.jobCount > 0))
  }
  return !hasJob.value && !!detail.value.demand.sourceId
})
function openAddBinding() {
  editingBinding.value = null
  sourceVisible.value = true
}
function openEditBinding(b: any) {
  editingBinding.value = b
  sourceVisible.value = true
}
function canCreateBindingJob(b: any) {
  return (
    ['采集中', '已完成'].includes(detail.value?.demand?.status) &&
    detail.value?.mappingComplete !== false &&
    b.status !== '停用' &&
    !(b.jobCount > 0) &&
    user.hasPerm('job:config')
  )
}
function gotoCreateJob(b: any) {
  router.push(`/jobs/create?demandId=${demandId}&demandSourceId=${b.demandSourceId}`)
}
async function removeBinding(b: any) {
  await ElMessageBox.confirm(`确认解绑数据源「${b.sourceKey}（${b.sourceId}）」？`, '解绑确认', {
    type: 'warning'
  })
  await http.delete(`/demands/${demandId}/source-bindings/${b.demandSourceId}`)
  ElMessage.success('已解绑数据源')
  await load()
}
function bindingConfigSummary(b: any) {
  const cfg = b?.sourceConfig || {}
  const keys = Object.keys(cfg).filter((k) => k !== 'variables' && !k.startsWith('__'))
  if (!keys.length) return ''
  return keys.map((k) => `${k}=${typeof cfg[k] === 'object' ? JSON.stringify(cfg[k]) : cfg[k]}`).join('；')
}
const canChange = computed(
  () =>
    detail.value &&
    !detail.value?.pendingFieldAdd &&
    detail.value.demand.status !== '已归档' &&
    (!!detail.value.demand.sourceId || hasJob.value) &&
    user.hasPerm('demand:change')
)
const canArchive = computed(
  () => detail.value?.demand?.status === '已完成' && user.hasPerm('demand:archive')
)

async function archive() {
  await ElMessageBox.confirm(`确认归档需求「${detail.value?.demand?.demandName}」？归档后不可再变更或采集。`, '归档确认', {
    type: 'warning'
  })
  await http.post(`/demands/${demandId}/archive`)
  ElMessage.success('已归档')
  await load()
}

const priorityText = computed(
  () => ['最低', '较低', '普通', '较高', '最高'][(detail.value?.demand?.priority || 3) - 1] || '普通'
)

function fmtTime(v?: string) {
  if (!v) return '-'
  return String(v).replace('T', ' ').slice(0, 19)
}

function fmtShort(v?: string) {
  if (!v) return '-'
  return String(v).slice(5, 16).replace('T', ' ')
}

async function copyDemandId() {
  const id = detail.value?.demand?.demandId
  if (!id) return
  try {
    await navigator.clipboard.writeText(id)
    ElMessage.success('需求编号已复制')
  } catch {
    ElMessage.warning(`复制失败，请手动选择：${id}`)
  }
}

function formatSize(size?: number) {
  if (!size) return '-'
  if (size < 1024) return `${size} B`
  if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`
  return `${(size / 1024 / 1024).toFixed(1)} MB`
}

function downloadAttachment(row: any) {
  if (row.url) {
    window.open(row.url, '_blank', 'noopener')
  } else {
    http
      .get<any>(`/demands/attachments/${row.attachmentId}/url`)
      .then((res) => window.open(res.url, '_blank', 'noopener'))
      .catch(() => undefined)
  }
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    detail.value = await http.get(`/demands/${demandId}`)
  } catch (e: any) {
    error.value = e?.message || '需求加载失败'
  } finally {
    loading.value = false
  }
}

onMounted(async () => {
  await load()
  if (route.query.mapping === '1' && canEditMapping.value) {
    openMappingDialog()
  }
})
</script>

<style scoped>
.ov {
  padding-top: 2px;
}

.mapping-warning {
  margin-bottom: 12px;
}

/* ---------- 指标条 ---------- */
.ov-metrics {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(176px, 1fr));
  gap: 12px;
  margin-bottom: 14px;
}

.ov-tile {
  position: relative;
  padding: 12px 14px 11px;
  border: 1px solid var(--sdp-border);
  border-radius: var(--sdp-radius-sm);
  background: linear-gradient(160deg, #ffffff 0%, #f6f9ff 100%);
  box-shadow: var(--sdp-shadow-1);
  overflow: hidden;
  transition: transform 0.22s ease, box-shadow 0.22s ease, border-color 0.22s ease;
}

.ov-tile::after {
  content: '';
  position: absolute;
  right: -36px;
  bottom: -46px;
  width: 96px;
  height: 96px;
  border-radius: 50%;
  background: radial-gradient(circle, rgba(37, 99, 235, 0.12), transparent 70%);
  pointer-events: none;
}

.ov-tile:hover {
  transform: translateY(-2px);
  border-color: rgba(37, 99, 235, 0.24);
  box-shadow: var(--sdp-shadow-glow);
}

.tile-label {
  font-size: 12px;
  letter-spacing: 0.04em;
  color: var(--sdp-muted);
}

.tile-value {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: 7px;
  font-size: 17px;
  font-weight: 650;
  letter-spacing: -0.01em;
  color: var(--sdp-text);
}

.tile-icon {
  color: var(--sdp-primary);
}

.tile-value :deep(.el-tag) {
  height: 24px;
  padding: 0 10px;
  font-size: 12.5px;
}

.tile-extra {
  margin-top: 7px;
  font-size: 12px;
  color: var(--sdp-muted);
}

.code-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 9px;
  border: 1px dashed rgba(37, 99, 235, 0.4);
  border-radius: 8px;
  background: rgba(37, 99, 235, 0.06);
  color: var(--sdp-primary);
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
  transition: background 0.2s ease, box-shadow 0.2s ease, border-color 0.2s ease;
}

.code-btn:hover {
  background: rgba(37, 99, 235, 0.12);
  border-style: solid;
  border-color: var(--sdp-primary);
  box-shadow: 0 6px 16px -10px rgba(37, 99, 235, 0.85);
}

/* ---------- 主栅格 ---------- */
.ov-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.6fr) minmax(280px, 1fr);
  gap: 14px;
  align-items: start;
}

@media (max-width: 960px) {
  .ov-grid {
    grid-template-columns: 1fr;
  }
}

.ov-main,
.ov-side {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-width: 0;
}

/* ---------- 内容卡片 ---------- */
.ov-card {
  position: relative;
  padding: 14px 16px 16px;
  border: 1px solid var(--sdp-border);
  border-radius: var(--sdp-radius-sm);
  background: var(--sdp-surface);
  box-shadow: var(--sdp-shadow-1);
  overflow: hidden;
  transition: box-shadow 0.22s ease, border-color 0.22s ease;
}

.ov-card:hover {
  border-color: rgba(37, 99, 235, 0.16);
  box-shadow: var(--sdp-shadow-2);
}

.ov-card-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
  font-size: 13px;
  font-weight: 600;
  letter-spacing: 0.01em;
  color: var(--sdp-text-sub);
}

.ov-card-head .dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--sdp-gradient);
  box-shadow: 0 0 0 3px rgba(37, 99, 235, 0.12);
}

.ov-card-head .count {
  margin-left: auto;
  font-size: 12px;
  font-weight: 500;
  color: var(--sdp-muted);
}

.ov-card > .json {
  margin: 0;
}

.ov-kv {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 8px 0;
  font-size: 13px;
}

.ov-kv + .ov-kv {
  border-top: 1px dashed rgba(15, 23, 42, 0.08);
}

.ov-kv.is-first {
  padding-top: 6px;
}

.ov-kv .k {
  flex: none;
  color: var(--sdp-muted);
}

.ov-kv .v {
  color: var(--sdp-text);
  text-align: right;
  word-break: break-all;
}

.ov-kv .v-hl {
  color: var(--sdp-primary);
  font-weight: 600;
}

.ov-empty {
  margin: 0;
  padding: 10px 0;
  font-size: 13px;
  color: var(--sdp-muted);
}

/* ---------- 高亮可点击动作 ---------- */
.ov-action {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  margin-top: 10px;
  padding: 7px 12px;
  border: 1px solid rgba(37, 99, 235, 0.3);
  border-radius: 999px;
  background: linear-gradient(135deg, rgba(37, 99, 235, 0.12), rgba(6, 182, 212, 0.08));
  color: var(--sdp-primary);
  font-size: 12.5px;
  font-weight: 600;
  cursor: pointer;
  transition: transform 0.2s ease, box-shadow 0.2s ease, border-color 0.2s ease;
}

.ov-action .el-icon {
  transition: transform 0.2s ease;
}

.ov-action:hover {
  transform: translateY(-1px);
  border-color: var(--sdp-primary);
  box-shadow: 0 10px 20px -12px rgba(37, 99, 235, 0.85);
}

.ov-action:hover .el-icon:last-child {
  transform: translateX(3px);
}

.ov-action.is-block {
  display: flex;
  justify-content: center;
  width: 100%;
  margin-top: 12px;
  padding: 9px 12px;
}

/* ---------- 高亮可下载附件 ---------- */
.attach-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.attach-item {
  position: relative;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 9px 12px 9px 14px;
  border: 1px solid var(--sdp-border);
  border-radius: 10px;
  background: linear-gradient(120deg, rgba(37, 99, 235, 0.05), rgba(255, 255, 255, 0) 70%);
  cursor: pointer;
  transition: transform 0.2s ease, border-color 0.2s ease, box-shadow 0.2s ease;
}

.attach-item::before {
  content: '';
  position: absolute;
  left: 0;
  top: 9px;
  bottom: 9px;
  width: 3px;
  border-radius: 0 3px 3px 0;
  background: var(--sdp-gradient);
}

.attach-item:hover {
  transform: translateY(-1px);
  border-color: rgba(37, 99, 235, 0.35);
  box-shadow: 0 14px 26px -20px rgba(37, 99, 235, 0.75);
}

.attach-item .ficon {
  flex: none;
  font-size: 18px;
  color: var(--sdp-primary);
}

.attach-item .fbody {
  flex: 1;
  min-width: 0;
}

.attach-item .fname {
  font-size: 13px;
  font-weight: 600;
  color: var(--sdp-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.attach-item .fmeta {
  margin-top: 2px;
  font-size: 12px;
  color: var(--sdp-muted);
}

.attach-item .dl {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex: none;
  font-size: 12px;
  font-weight: 600;
  color: var(--sdp-primary);
}

/* ---------- 多结果表 ---------- */
.binding-item {
  padding: 8px 0;
  border-bottom: 1px dashed rgba(15, 23, 42, 0.08);
}
.binding-item:first-of-type {
  padding-top: 2px;
}
.binding-item:last-of-type {
  border-bottom: none;
}
.binding-head {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  font-size: 13px;
}
.binding-head .binding-type {
  margin-left: auto;
  font-size: 12px;
  color: var(--sdp-muted);
  white-space: nowrap;
}
.link-btn {
  padding: 0;
  border: none;
  background: none;
  color: var(--sdp-primary);
  cursor: pointer;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.link-btn:hover {
  text-decoration: underline;
}
.binding-actions {
  display: flex;
  justify-content: flex-end;
  gap: 4px;
  margin-top: 4px;
}
.job-link {
  margin-left: 6px;
  font-size: 12px;
}
.head-more {
  flex: none;
  padding: 0;
  height: auto;
  font-size: 12px;
  font-weight: 500;
}
.binding-job {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin-left: 6px;
}
.binding-job:first-child {
  margin-left: 0;
}
.binding-job .job-link {
  margin-left: 0;
}
/* ---------- 关联任务（多源多任务） ---------- */
.ov-job {
  padding: 10px 12px;
  border: 1px solid rgba(15, 23, 42, 0.08);
  border-radius: 10px;
  background: linear-gradient(180deg, rgba(248, 250, 252, 0.9), #fff);
  transition: border-color 0.15s ease, box-shadow 0.15s ease;
}
.ov-job + .ov-job {
  margin-top: 8px;
}
.ov-job:hover {
  border-color: rgba(37, 99, 235, 0.35);
  box-shadow: 0 8px 18px -14px rgba(37, 99, 235, 0.6);
}
.ov-job-head {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.ov-job-name {
  flex: 1;
  min-width: 0;
  font-size: 13px;
  font-weight: 600;
  color: var(--sdp-text);
  text-align: left;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
button.ov-job-name:hover {
  color: var(--sdp-primary);
}
.ov-job-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 12px;
  margin-top: 6px;
  padding-left: 2px;
  font-size: 12px;
  color: var(--sdp-muted);
}
.ov-job-id {
  font-size: 12px;
}
.ov-job-meta .muted {
  color: var(--sdp-muted);
}
.ov-kv .v.small {
  font-size: 12px;
  max-width: 160px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  display: inline-block;
}

/* ---------- 多结果表 ---------- */
.rt-item {
  padding: 8px 0;
  border-bottom: 1px dashed rgba(15, 23, 42, 0.08);
}
.rt-item:first-child {
  padding-top: 2px;
}
.rt-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 2px;
}
.rt-name {
  font-size: 13px;
  font-weight: 600;
  color: var(--sdp-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* ---------- 字段清单表卡片 ---------- */
.ft-card {
  border: 1px solid rgba(15, 23, 42, 0.1);
  border-radius: 10px;
  padding: 12px 14px;
  margin-bottom: 14px;
  background: #fff;
  box-shadow: var(--sdp-shadow-1);
}
.ft-card:last-child {
  margin-bottom: 0;
}
.ft-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}
.ft-title {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.ft-index {
  font-size: 12px;
  font-weight: 600;
  color: var(--sdp-muted);
  white-space: nowrap;
}
.ft-name {
  font-size: 14px;
  font-weight: 650;
  color: var(--sdp-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ft-count {
  font-size: 12px;
  color: var(--sdp-muted);
  white-space: nowrap;
}
.ft-meta {
  display: flex;
  align-items: center;
  gap: 8px;
}
.ft-table {
  font-size: 12px;
  color: var(--sdp-muted);
}

.pending-add-alert {
  margin-bottom: 14px;
}
.pending-add-body {
  margin-top: 4px;
  font-size: 13px;
  line-height: 1.7;
}
.pending-add-field {
  display: inline-block;
  margin-right: 6px;
  padding: 1px 8px;
  border-radius: 999px;
  background: rgba(217, 119, 6, 0.12);
  color: #b45309;
  font-weight: 600;
  font-size: 12px;
}

.add-field-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin: 12px 0 8px;
}

.mapping-cards {
  max-height: 58vh;
  overflow-y: auto;
  padding-right: 2px;
}

.mapping-cards :deep(.mapping-row-missing) td.el-table__cell {
  background: rgba(245, 158, 11, 0.08);
}

.req-mark {
  margin-left: 3px;
  color: #ef4444;
  font-weight: 700;
}

/* ---------- 富文本正文（层次化排版，非表格） ---------- */
.rich-text {
  max-width: 100%;
  font-size: 13.5px;
  line-height: 1.85;
  color: var(--sdp-text-sub);
  word-break: break-word;
}

.rich-text :deep(h1),
.rich-text :deep(h2),
.rich-text :deep(h3),
.rich-text :deep(h4) {
  margin: 16px 0 8px;
  color: var(--sdp-text);
  font-weight: 650;
  line-height: 1.4;
}

.rich-text :deep(h1) {
  font-size: 19px;
}

.rich-text :deep(h2) {
  font-size: 16.5px;
  padding-left: 10px;
  border-left: 3px solid var(--sdp-primary);
}

.rich-text :deep(h3) {
  font-size: 14.5px;
}

.rich-text :deep(p) {
  margin: 8px 0;
}

.rich-text :deep(ul),
.rich-text :deep(ol) {
  margin: 8px 0;
  padding-left: 22px;
}

.rich-text :deep(li) {
  margin: 4px 0;
}

.rich-text :deep(blockquote) {
  margin: 10px 0;
  padding: 8px 12px;
  border-left: 3px solid rgba(37, 99, 235, 0.35);
  border-radius: 0 8px 8px 0;
  background: rgba(37, 99, 235, 0.05);
}

.rich-text :deep(img) {
  max-width: 100%;
  margin: 8px 0;
  border: 1px solid var(--sdp-border);
  border-radius: 10px;
  box-shadow: var(--sdp-shadow-1);
}

.rich-text :deep(a) {
  color: var(--sdp-primary);
  text-decoration: none;
  border-bottom: 1px dashed rgba(37, 99, 235, 0.45);
}

.rich-text :deep(code) {
  padding: 1px 6px;
  border-radius: 6px;
  background: #eef3fb;
  font-family: 'SFMono-Regular', Consolas, 'Liberation Mono', monospace;
  font-size: 12px;
  color: #1d4ed8;
}

.rich-text :deep(pre) {
  padding: 12px 14px;
  border-radius: 10px;
  background: #0b1220;
  color: #cbd5e1;
  overflow: auto;
  font-size: 12px;
}

.rich-text :deep(table) {
  width: 100%;
  margin: 10px 0;
  border-collapse: collapse;
  font-size: 12.5px;
}

.rich-text :deep(th) {
  background: #f4f8ff;
  color: var(--sdp-text-sub);
  font-weight: 600;
}

.rich-text :deep(th),
.rich-text :deep(td) {
  border: 1px solid rgba(15, 23, 42, 0.1);
  padding: 6px 10px;
}

.rich-text :deep(hr) {
  margin: 16px 0;
  border: none;
  border-top: 1px dashed rgba(15, 23, 42, 0.12);
}
</style>
