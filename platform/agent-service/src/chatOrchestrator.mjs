import { config } from './config.mjs';
import { parseJsonObject } from './harness/plugin.mjs';
import { buildSystemPrompt, normalizeRoleCode } from './skills.mjs';
import { resolveVersions } from './versions.mjs';
import { HIGH_RISK_TOOLS, TOOL_META, TOOLS } from './tools/registry.mjs';

const MAX_TOOL_RESULT_CHARS = 12000;
const MAX_HISTORY = 16;

function parseArgs(raw) {
  if (raw && typeof raw === 'object') return raw;
  if (typeof raw !== 'string' || !raw.trim()) return {};
  try {
    const parsed = JSON.parse(raw);
    return parsed && typeof parsed === 'object' && !Array.isArray(parsed) ? parsed : {};
  } catch {
    return {};
  }
}

function truncateJson(value, max = MAX_TOOL_RESULT_CHARS) {
  let text;
  try {
    text = JSON.stringify(value ?? {});
  } catch {
    text = '{}';
  }
  if (text.length <= max) return text;
  return `${text.slice(0, max)}…(结果过长已截断，原始长度 ${text.length} 字符)`;
}

/**
 * 回填工具结果：tools 模式用标准 tool 角色消息；JSON 计划模式（网关不支持 tools）
 * 改用普通 user 消息，避免兼容网关拒绝 tool 角色。
 */
function pushToolResult(messages, mode, callId, payload) {
  const text = truncateJson(payload);
  if (mode === 'tools') {
    messages.push({ role: 'tool', tool_call_id: callId, content: text });
  } else {
    messages.push({ role: 'user', content: `工具结果：${text}` });
  }
}

function friendlyModelError(err) {
  const code = err?.code || '';
  const msg = String(err?.message || '');
  if (code === 'MODEL_DISABLED') return '模型未配置（AGENT_MODEL_API_KEY），AI 助手暂不可用；不影响人工配置流程';
  if (code === 'MODEL_ABORTED') return '请求已取消';
  if (code === 'MODEL_TIMEOUT') return 'AI 响应超时，请稍后重试或缩小问题范围';
  if (code === 'MODEL_NETWORK') return `无法连接模型服务：${msg}`;
  if (code === 'MODEL_HTTP_401' || code === 'MODEL_HTTP_403') return '模型服务鉴权失败，请检查 AGENT_MODEL_API_KEY 配置';
  if (code === 'MODEL_HTTP_429') return '模型服务限流，请稍后重试';
  if (code.startsWith('MODEL_HTTP_')) return `模型接口返回错误：${msg}`;
  return msg || 'AI 服务异常';
}

function summarizeArgs(name, args = {}) {
  const a = args || {};
  switch (name) {
    case 'get_demand_overview':
      return `demandId=${a.demandId || '-'}`;
    case 'list_demands':
      return [a.status ? `状态=${a.status}` : '', a.keyword ? `关键词=${a.keyword}` : '', a.mine ? '仅本人' : '']
        .filter(Boolean).join('，') || '全部需求';
    case 'create_demand': {
      const fields = Array.isArray(a.fields) ? a.fields : [];
      const usage = Array.isArray(a.usageLimit)
        ? (a.usageLimit.length ? a.usageLimit.join('、') : '不限制')
        : (a.usageLimit || '不限制');
      return `创建需求「${a.demandName || '-'}」（字段 ${fields.length} 个，优先级 P${a.priority || 3}，授权依据：${a.authBasis || '-'}，允许用途：${usage}，共享范围：${a.shareScope || '部门内'}，${a.crossBorder ? '涉及数据出境' : '不涉及数据出境'}）`;
    }
    case 'get_source_schema':
    case 'test_source':
      return `sourceId=${a.sourceId || '-'}`;
    case 'list_sources':
      return [a.sourceType ? `类型=${a.sourceType}` : '', a.keyword ? `关键词=${a.keyword}` : '']
        .filter(Boolean).join('，') || '全部数据源';
    case 'create_source':
      return `创建数据源「${a.sourceName || '-'}」（${a.sourceType || '-'}）`;
    case 'bind_demand_source':
      return `需求 ${a.demandId || '-'} → 数据源 ${a.sourceId || '-'}`;
    case 'update_technical_mappings': {
      const count = Array.isArray(a.mappings) ? a.mappings.length : 0;
      return `需求 ${a.demandId || '-'}，提交 ${count} 个字段映射`;
    }
    case 'create_job':
      return `需求 ${a.demandId || '-'}，任务「${a.jobName || '-'}」，Cron ${a.cronExpr || '-'}`;
    case 'run_job':
      return `jobId=${a.jobId || '-'}`;
    case 'list_jobs':
      return [a.demandId ? `需求=${a.demandId}` : '', a.status ? `状态=${a.status}` : '', a.keyword || '']
        .filter(Boolean).join('，') || '全部任务';
    case 'list_job_executions':
      return [a.jobId ? `jobId=${a.jobId}` : '', a.demandId ? `demandId=${a.demandId}` : '']
        .filter(Boolean).join('，') || '最近执行记录';
    case 'results_summary':
      return [a.demandId ? `demandId=${a.demandId}` : '', a.jobId ? `jobId=${a.jobId}` : '']
        .filter(Boolean).join('，') || '全局结果摘要';
    case 'list_pending_approvals':
      return `待办类型=${a.bizType || 'ALL'}`;
    case 'get_approval_detail':
      return `${a.bizType || '-'} ${a.bizId || '-'}`;
    case 'get_demand_version_diff':
      return `demandId=${a.demandId || '-'}${a.fromVersion ? `，v${a.fromVersion}→v${a.toVersion || '最新'}` : ''}`;
    case 'assess_demand_feasibility':
      return `评估需求「${a.demandName || '-'}」（字段 ${Array.isArray(a.fields) ? a.fields.length : 0} 个${a.authBasis ? `，授权依据：${a.authBasis}` : ''}）`;
    case 'quality_overview':
      return [a.demandId ? `demandId=${a.demandId}` : '', a.jobId ? `jobId=${a.jobId}` : '']
        .filter(Boolean).join('，') || '全局质量概览';
    case 'quality_root_cause':
      return [a.demandId ? `demandId=${a.demandId}` : '', a.jobId ? `jobId=${a.jobId}` : '']
        .filter(Boolean).join('，') || '全局最近失败批次';
    case 'quality_rule_advice':
      return [a.demandId ? `demandId=${a.demandId}` : '', a.jobId ? `jobId=${a.jobId}` : '', `近${a.window || 10}批`]
        .filter(Boolean).join('，');
    case 'update_quality_rule':
      return [`规则 ${a.ruleId || '-'}`, a.fieldName != null ? `字段=${a.fieldName || '（清空）'}` : '',
        a.ruleType ? `类型=${a.ruleType}` : '', a.action ? `动作=${a.action}` : '',
        a.weight != null ? `权重=${a.weight}` : '', a.status ? `状态=${a.status}` : '']
        .filter(Boolean).join('，');
    case 'alert_overview':
      return [a.handleStatus ? `状态=${a.handleStatus}` : '', a.level ? `等级=${a.level}` : '']
        .filter(Boolean).join('，') || '最近告警';
    case 'audit_summary':
      return [a.module ? `模块=${a.module}` : '', `最近${a.days || 7}天`].join('，');
    case 'governance_compliance_check':
      return `最近${a.days || 30}天`;
    case 'get_lineage_impact':
      return [a.assetId ? `assetId=${a.assetId}` : '', a.demandId ? `demandId=${a.demandId}` : '',
        a.field ? `字段=${a.field}` : '', `方向=${a.direction || 'both'}`].filter(Boolean).join('，');
    case 'search_knowledge':
      return `检索「${a.query || '-'}」${a.category ? `，分类=${a.category}` : ''}${a.sourceType ? `，类型=${a.sourceType}` : ''}`;
    default: {
      const text = JSON.stringify(a);
      return text.length > 100 ? `${text.slice(0, 100)}…` : text;
    }
  }
}

function summarizeResult(name, data) {
  if (!data || typeof data !== 'object') return '完成';
  const cut = (s, n = 80) => {
    const t = String(s ?? '');
    return t.length > n ? `${t.slice(0, n)}…` : t;
  };
  switch (name) {
    case 'get_demand_overview':
      return cut(`${data.demandName || data.demandId}（${data.status || '-'}）`);
    case 'list_demands':
    case 'list_sources':
      return `共 ${data.total ?? data.list?.length ?? 0} 条`;
    case 'create_demand':
      return `已创建需求 ${data.demandId || '-'}（${data.status || '待审核'}，字段 ${data.fieldCount ?? 0} 个）`;
    case 'get_source_schema':
      return `字段 ${data.fields?.length ?? 0} 个（${data.fieldsStatus || '-'}）`;
    case 'test_source':
      return cut(`${data.ok ? '连通正常' : '测试失败'}${data.message ? `：${data.message}` : ''}`);
    case 'create_source':
      return `已创建 sourceId=${data.sourceId || '-'}`;
    case 'bind_demand_source':
      return `需求 ${data.demandId || '-'} 已关联 ${data.sourceId || '-'}`;
    case 'update_technical_mappings':
      return `已更新 ${data.updatedFields ?? 0} 个字段映射`;
    case 'create_job':
      return `已创建 jobId=${data.jobId || '-'}`;
    case 'run_job':
      return `已触发，批次 ${data.batchNo || '-'}`;
    case 'list_jobs':
    case 'list_job_executions':
      return `共 ${data.list?.length ?? 0} 条`;
    case 'results_summary':
      return `结果表 ${data.resultTables?.length ?? 0} 个，执行记录 ${data.recentExecutions?.length ?? 0} 条`;
    case 'list_pending_approvals': {
      const c = data.counts || {};
      return `需求 ${c.DEMAND ?? 0} / 脚本 ${c.SCRIPT ?? 0} / 映射 ${c.MAPPING ?? 0}`;
    }
    case 'get_approval_detail':
      return `${data.bizType || '-'} 风险点 ${data.riskPoints?.length ?? 0} 个${data.opinionDraft ? '，已生成意见草稿' : ''}`;
    case 'get_demand_version_diff':
      return `v${data.from?.version ?? '-'}→v${data.to?.version ?? '-'}，属性变更 ${data.attributeChanges?.length ?? 0} 项，风险点 ${data.riskPoints?.length ?? 0} 个`;
    case 'assess_demand_feasibility':
      return `可行性：${data.feasibility?.level || '-'}（${data.feasibility?.score ?? '-'} 分），阻塞项 ${data.feasibility?.blockers?.length ?? 0} 个，相似需求 ${data.duplicateCandidates?.length ?? 0} 个`;
    case 'quality_overview':
      return `批次 ${data.batches ?? 0}，平均分 ${data.avgScore ?? 0}，通过率 ${data.passRate ?? '0%'}`;
    case 'quality_root_cause':
      return `失败批次 ${data.failedBatchCount ?? 0} 个，根因线索 ${data.causes?.length ?? 0} 条`;
    case 'quality_rule_advice':
      return `近 ${data.window ?? 0} 批平均分 ${data.statistics?.avgScore ?? 0}，建议 ${data.suggestions?.length ?? 0} 条`;
    case 'update_quality_rule':
      return `规则 ${data.ruleId || '-'} 已更新（${(data.changedFields || []).join('、') || '-'}）`;
    case 'alert_overview':
      return `最近 ${data.list?.length ?? 0} 条告警`;
    case 'audit_summary':
      return `采样 ${data.sampled ?? 0} 条审计`;
    case 'governance_compliance_check':
      return `风险项 ${data.riskItems?.length ?? 0} 个`;
    case 'get_lineage_impact':
      return `节点 ${data.summary?.nodeCount ?? 0} 个，影响需求 ${data.summary?.demandCount ?? 0} 个，风险 ${data.risks?.length ?? 0} 条`;
    case 'search_knowledge':
      return `命中 ${data.items?.length ?? 0} 条知识${data.cached ? '（缓存）' : ''}`;
    default:
      return '完成';
  }
}

function buildCard(name, data) {
  if (!data || typeof data !== 'object') return null;
  switch (name) {
    case 'get_demand_overview':
      return {
        type: 'demand',
        title: '需求概览',
        data: {
          demandId: data.demandId,
          demandName: data.demandName,
          status: data.status,
          sourceId: data.sourceId,
          sourceType: data.sourceType,
          mappingsComplete: data.mappingsComplete,
          missingMappingFields: data.missingMappingFields || [],
          jobs: data.jobs || [],
          resultTables: data.resultTables || [],
          latestExecution: data.latestExecution || null,
        },
      };
    case 'list_demands':
      return {
        type: 'demand_list',
        title: '需求列表',
        data: { total: data.total ?? 0, list: (data.list || []).slice(0, 6) },
      };
    case 'create_demand':
      return {
        type: 'demand_created',
        title: '需求已创建',
        data: {
          demandId: data.demandId, demandName: data.demandName, status: data.status,
          priority: data.priority, authBasis: data.authBasis, usageLimit: data.usageLimit,
          shareScope: data.shareScope, crossBorder: data.crossBorder,
          resultTableCount: data.resultTableCount, fieldCount: data.fieldCount, note: data.note,
        },
      };
    case 'list_sources':
      return {
        type: 'source_list',
        title: '数据源列表',
        data: { total: data.total ?? 0, list: (data.list || []).slice(0, 6) },
      };
    case 'create_source':
      return {
        type: 'source',
        title: '数据源已创建',
        data: {
          sourceId: data.sourceId, sourceName: data.sourceName, sourceType: data.sourceType,
          status: data.status, healthStatus: data.healthStatus,
        },
      };
    case 'update_technical_mappings':
      return {
        type: 'mapping',
        title: '技术映射已更新',
        data: { demandId: data.demandId, updatedFields: data.updatedFields, patchedFields: data.patchedFields },
      };
    case 'create_job':
      return {
        type: 'job',
        title: '采集任务已创建',
        data: {
          jobId: data.jobId, jobName: data.jobName, demandId: data.demandId,
          cronExpr: data.cronExpr, jobStatus: data.jobStatus,
        },
      };
    case 'run_job':
      return {
        type: 'execution',
        title: '任务已触发',
        data: { jobId: data.jobId, traceId: data.traceId, batchNo: data.batchNo },
      };
    case 'list_jobs':
      return {
        type: 'job_list',
        title: '任务列表',
        data: { list: (data.list || []).slice(0, 6) },
      };
    case 'results_summary':
      return {
        type: 'result',
        title: '结果与执行摘要',
        data: {
          resultTables: (data.resultTables || []).slice(0, 5),
          recentExecutions: (data.recentExecutions || []).slice(0, 5),
          recentQuality: (data.recentQuality || []).slice(0, 3),
        },
      };
    case 'quality_overview':
      return {
        type: 'quality',
        title: '质量概览',
        data: {
          batches: data.batches, totalCount: data.totalCount, passCount: data.passCount,
          failCount: data.failCount, passRate: data.passRate, avgScore: data.avgScore,
          failedBatches: data.failedBatches,
        },
      };
    case 'alert_overview':
      return {
        type: 'alerts',
        title: '告警概览',
        data: { list: (data.list || []).slice(0, 5), byStatus: data.byStatus || [], byLevel: data.byLevel || [] },
      };
    case 'list_pending_approvals':
      return {
        type: 'approvals',
        title: '待办审批',
        data: { counts: data.counts || {} },
      };
    case 'get_approval_detail': {
      const subject = data.bizType === 'DEMAND'
        ? (data.demand?.demandName || data.demandId || '')
        : data.bizType === 'SCRIPT'
          ? (data.script?.name || data.scriptId || '')
          : (data.mappingDraft?.demandName || data.draftId || '');
      return {
        type: 'approval_detail',
        title: '待审对象上下文',
        data: {
          bizType: data.bizType,
          bizId: data.bizId,
          subject,
          riskPoints: (data.riskPoints || []).slice(0, 6),
          suggestions: (data.suggestions || []).slice(0, 4),
          opinionDraft: data.opinionDraft || '',
          note: data.note,
        },
      };
    }
    case 'assess_demand_feasibility':
      return {
        type: 'feasibility',
        title: '需求可行性评估',
        data: {
          demandName: data.demandName,
          feasibility: data.feasibility || {},
          duplicateCandidates: (data.duplicateCandidates || []).slice(0, 3),
          fieldInsights: data.fieldInsights
            ? {
              total: data.fieldInsights.total ?? 0,
              tableKeys: data.fieldInsights.tableKeys || [],
              issues: (data.fieldInsights.issues || []).slice(0, 5),
              missingBizMeaning: data.fieldInsights.missingBizMeaning ?? 0,
            }
            : {},
          missingElements: data.missingElements || [],
        },
      };
    case 'get_demand_version_diff':
      return {
        type: 'version_diff',
        title: '需求版本对比',
        data: {
          demandId: data.demandId,
          demandName: data.demandName,
          from: { version: data.from?.version, action: data.from?.action, time: data.from?.time },
          to: { version: data.to?.version, action: data.to?.action, time: data.to?.time },
          attributeChanges: (data.attributeChanges || []).slice(0, 8),
          fieldDiff: {
            fromCount: data.fieldDiff?.fromCount ?? 0,
            toCount: data.fieldDiff?.toCount ?? 0,
            added: data.fieldDiff?.added?.length ?? 0,
            removed: data.fieldDiff?.removed?.length ?? 0,
            changed: data.fieldDiff?.changed?.length ?? 0,
          },
          riskPoints: (data.riskPoints || []).slice(0, 5),
          suggestions: (data.suggestions || []).slice(0, 3),
        },
      };
    case 'quality_root_cause':
      return {
        type: 'quality_root',
        title: '质量根因分析',
        data: {
          demandId: data.demandId,
          failedBatchCount: data.failedBatchCount ?? 0,
          totalFailCount: data.totalFailCount ?? 0,
          causes: (data.causes || []).slice(0, 5),
          batches: (data.batches || []).slice(0, 4),
          fieldClues: (data.fieldClues || []).slice(0, 5).map((c) => ({
            demandId: c.demandId, field: c.field, hints: (c.hints || []).slice(0, 2),
          })),
          suggestions: (data.suggestions || []).slice(0, 4),
        },
      };
    case 'quality_rule_advice':
      return {
        type: 'quality_rule_advice',
        title: '质量规则与阈值建议',
        data: {
          demandId: data.demandId,
          window: data.window,
          statistics: data.statistics || {},
          recommendedThreshold: data.recommendedThreshold ?? null,
          ruleInsights: (data.ruleInsights || []).slice(0, 4),
          suggestions: (data.suggestions || []).slice(0, 4),
        },
      };
    case 'update_quality_rule':
      return {
        type: 'quality_rule_updated',
        title: '质量规则已更新',
        data: {
          ruleId: data.ruleId,
          demandId: data.demandId,
          fieldName: data.fieldName,
          ruleType: data.ruleType,
          action: data.action,
          weight: data.weight,
          status: data.status,
          changedFields: data.changedFields || [],
          note: data.note,
        },
      };
    case 'governance_compliance_check':
      return {
        type: 'compliance',
        title: '治理合规检查',
        data: {
          days: data.days,
          summary: data.summary || {},
          riskItems: (data.riskItems || []).slice(0, 6),
          suggestions: (data.suggestions || []).slice(0, 4),
        },
      };
    case 'get_lineage_impact':
      return {
        type: 'lineage',
        title: '血缘影响分析',
        data: {
          assetId: data.assetId,
          demandId: data.demandId,
          field: data.field,
          direction: data.direction,
          summary: data.summary || {},
          nodes: (data.nodes || []).slice(0, 5),
          impactedDemands: (data.impactedDemands || []).slice(0, 5),
          impactedJobs: (data.impactedJobs || []).slice(0, 3),
          risks: (data.risks || []).slice(0, 4),
          suggestions: (data.suggestions || []).slice(0, 3),
        },
      };
    case 'search_knowledge':
      return {
        type: 'knowledge',
        title: '平台知识检索',
        data: {
          query: data.query,
          category: data.category,
          sourceType: data.sourceType,
          cached: Boolean(data.cached),
          items: (data.items || []).slice(0, 3).map((i) => ({
            title: i.title,
            category: i.category,
            content: String(i.content || '').slice(0, 600),
            score: i.score,
            matched: (i.matched || []).slice(0, 5),
          })),
        },
      };
    default:
      return null;
  }
}

/**
 * 迭代四：对话式编排器（多轮流式 + 工具调用）。
 * 事件协议：meta / status / delta / tool / card / confirm / done / error。
 * 高危写工具不直接执行：发出 confirm 事件并回填「等待用户确认」工具结果，
 * 由前端确认后经平台 /api/v1/agent/confirm → agent-service /api/agent/tool-execute 执行。
 */
export function createChatOrchestrator({ harness }) {
  function buildPlanInstruction() {
    const catalog = TOOLS.map((t) => {
      const f = t.function || {};
      const props = f.parameters?.properties ? Object.keys(f.parameters.properties) : [];
      const risk = HIGH_RISK_TOOLS.has(f.name) ? '高危，需用户确认' : '普通';
      const desc = String(f.description || '').replace(/\s+/g, ' ').slice(0, 80);
      return `- ${f.name}（${TOOL_META[f.name]?.label || f.name}，${risk}）：${desc}；参数：${props.join(',') || '无'}`;
    }).join('\n');
    return [
      '当前模型/网关不支持 function calling，请使用 JSON 计划模式：每次只输出一个 JSON 对象，不要输出解释。',
      '需要调用工具时输出：{"toolCalls":[{"name":"工具名","arguments":{...}}]}（一次最多 3 个）；',
      '不需要调用工具时输出：{"reply":"给用户的回答"}。',
      '可用工具：',
      catalog,
    ].join('\n');
  }

  /** JSON 计划模式：无 tools 参数，要求模型输出 JSON 计划，由服务端解析并按同一套确认/权限链路执行。 */
  async function runPlanRound({ messages, model, signal, emit }) {
    emit('status', { text: '正在生成工具计划（JSON 计划模式）…' });
    const raw = await harness.streamChat({
      messages: [{ role: 'system', content: buildPlanInstruction() }, ...messages],
      model,
      signal,
    });
    let parsed = null;
    try {
      parsed = parseJsonObject(raw.content || '');
    } catch {
      parsed = null;
    }
    if (parsed && Array.isArray(parsed.toolCalls)) {
      const toolCalls = parsed.toolCalls
        .filter((c) => c && typeof c === 'object' && c.name)
        .slice(0, 3)
        .map((c, idx) => ({
          id: `plan_${Date.now()}_${idx}`,
          type: 'function',
          function: {
            name: String(c.name),
            arguments: JSON.stringify(c.arguments && typeof c.arguments === 'object' ? c.arguments : {}),
          },
        }));
      if (toolCalls.length) {
        return { content: '', toolCalls, tokens: raw.tokens || 0, model: raw.model, finishReason: 'tool_calls' };
      }
    }
    const reply = parsed && typeof parsed.reply === 'string' ? parsed.reply : String(raw.content || '');
    if (reply) emit('delta', { text: reply });
    return {
      content: reply,
      toolCalls: [],
      tokens: raw.tokens || 0,
      model: raw.model,
      finishReason: raw.finishReason || 'stop',
    };
  }

  async function chat({ payload = {}, emit, signal, client } = {}) {
    const traceId = payload.traceId || `AT${Date.now()}`;
    const roleCode = normalizeRoleCode(payload.roleCode, payload.user);
    const context = payload.context || {};
    const message = String(payload.message || '').trim();
    const model = harness.model;
    const safeEmit = typeof emit === 'function' ? emit : () => {};
    const versions = resolveVersions({ user: payload.user, roleCode });

    safeEmit('meta', {
      sessionId: payload.sessionId || null,
      traceId,
      model,
      roleCode,
      context,
      toolsEnabled: Boolean(harness.enabled),
      toolCount: TOOLS.length,
      promptVersion: versions.promptVersion,
      skillVersion: versions.skillVersion,
      promptGray: versions.gray,
      planFallbackEnabled: config.planFallbackEnabled,
    });

    if (!harness.enabled) {
      safeEmit('error', { code: 50301, message: '模型未配置（AGENT_MODEL_API_KEY），AI 助手暂不可用；不影响人工配置流程' });
      safeEmit('done', { status: 'FAILED', model: null, tokens: 0, traceId });
      return { status: 'FAILED', traceId };
    }
    if (!message) {
      safeEmit('error', { code: 40001, message: '消息内容不能为空' });
      safeEmit('done', { status: 'FAILED', model, tokens: 0, traceId });
      return { status: 'FAILED', traceId };
    }
    if (!client || typeof client.executeTool !== 'function') {
      safeEmit('error', { code: 50001, message: '工具客户端未初始化' });
      safeEmit('done', { status: 'FAILED', model, tokens: 0, traceId });
      return { status: 'FAILED', traceId };
    }

    const history = Array.isArray(payload.history)
      ? payload.history
        .filter((h) => h && (h.role === 'user' || h.role === 'assistant') && typeof h.content === 'string' && h.content.trim())
        .slice(-MAX_HISTORY)
      : [];
    const summary = typeof payload.summary === 'string' ? payload.summary.trim().slice(0, 2000) : '';
    const messages = [
      { role: 'system', content: buildSystemPrompt({ roleCode, context, user: payload.user, ...versions }) },
      ...(summary ? [{ role: 'system', content: `历史会话摘要（较早轮次，仅供参考）：${summary}` }] : []),
      ...history,
      { role: 'user', content: message },
    ];

    let totalTokens = 0;
    let finalText = '';
    let lastModel = model;
    let mode = 'tools';
    const pendingConfirms = new Set();
    const maxRounds = Math.max(1, Number(config.chatMaxRounds) || 6);
    const callModel = async () => {
      if (mode === 'plan') {
        return await runPlanRound({ messages, model, signal, emit: safeEmit });
      }
      try {
        return await harness.streamChat({
          messages,
          tools: TOOLS,
          model,
          signal,
          onDelta: (text) => safeEmit('delta', { text }),
        });
      } catch (err) {
        // 部分模型/网关不支持 tools 参数（返回 4xx）时切换 JSON 计划模式兜底
        const code = String(err?.code || '');
        const plain4xx = code.startsWith('MODEL_HTTP_4') && code !== 'MODEL_HTTP_401'
          && code !== 'MODEL_HTTP_403' && code !== 'MODEL_HTTP_429';
        if (plain4xx && config.planFallbackEnabled) {
          mode = 'plan';
          return await runPlanRound({ messages, model, signal, emit: safeEmit });
        }
        throw err;
      }
    };

    for (let round = 0; round < maxRounds; round += 1) {
      if (signal?.aborted) {
        safeEmit('done', { status: 'FAILED', model: lastModel, tokens: totalTokens, traceId, cancelled: true });
        return { status: 'FAILED', traceId };
      }
      safeEmit('status', { text: round === 0 ? '正在思考…' : '正在分析工具结果…' });
      let result;
      try {
        result = await callModel();
      } catch (err) {
        if (err?.code === 'MODEL_ABORTED' || signal?.aborted) {
          safeEmit('done', { status: 'FAILED', model: lastModel, tokens: totalTokens, traceId, cancelled: true });
          return { status: 'FAILED', traceId };
        }
        safeEmit('error', { code: err?.code || 50001, message: friendlyModelError(err) });
        safeEmit('done', { status: 'FAILED', model: lastModel, tokens: totalTokens, traceId });
        return { status: 'FAILED', traceId };
      }
      totalTokens += Number(result.tokens) || 0;
      if (result.model) lastModel = result.model;
      if (result.content) {
        finalText += (finalText ? '\n\n' : '') + result.content;
      }
      const toolCalls = Array.isArray(result.toolCalls) ? result.toolCalls : [];
      if (toolCalls.length === 0) {
        if (!finalText) {
          const fallback = '已完成。';
          finalText = fallback;
          safeEmit('delta', { text: fallback });
        }
        safeEmit('done', {
          status: 'DONE', model: lastModel, tokens: totalTokens, traceId,
          finishReason: result.finishReason || 'stop',
        });
        return { status: 'DONE', traceId, model: lastModel, tokens: totalTokens };
      }

      if (mode === 'tools') {
        messages.push({ role: 'assistant', content: result.content || '', tool_calls: toolCalls });
      } else {
        messages.push({
          role: 'assistant',
          content: result.content || JSON.stringify({
            toolCalls: toolCalls.map((c) => ({
              name: c.function?.name || '',
              arguments: parseArgs(c.function?.arguments),
            })),
          }),
        });
      }

      for (const call of toolCalls) {
        const name = call.function?.name || '';
        const meta = TOOL_META[name];
        const args = parseArgs(call.function?.arguments);
        if (!meta) {
          safeEmit('tool', { name, label: name, phase: 'end', ok: false, summary: '未知工具' });
          pushToolResult(messages, mode, call.id, { error: `未知工具：${name}` });
          continue;
        }
        if (HIGH_RISK_TOOLS.has(name)) {
          const key = `${name}:${JSON.stringify(args)}`;
          if (pendingConfirms.has(key)) {
            pushToolResult(messages, mode, call.id, {
              status: 'ALREADY_AWAITING_CONFIRMATION',
              message: '该高危操作已向用户展示确认卡片，正在等待用户点击确认，请勿重复调用，直接向用户说明即可。',
            });
            continue;
          }
          pendingConfirms.add(key);
          safeEmit('confirm', {
            id: call.id,
            tool: name,
            label: meta.label,
            args,
            summary: summarizeArgs(name, args),
            risk: 'high',
          });
          safeEmit('tool', {
            name, label: meta.label, phase: 'end', ok: true,
            summary: '等待用户确认后执行', pendingConfirm: true,
          });
          pushToolResult(messages, mode, call.id, {
            status: 'REQUIRES_USER_CONFIRMATION',
            message: `高危操作「${meta.label}」需用户在界面点击确认后才会执行，当前尚未执行。请向用户说明将要执行的操作与影响并提示点击确认卡片；不要编造执行结果。`,
          });
          continue;
        }

        const summary = summarizeArgs(name, args);
        safeEmit('status', { text: `正在调用工具：${meta.label}…` });
        safeEmit('tool', { name, label: meta.label, phase: 'start', summary });
        const startedAt = Date.now();
        let toolResult;
        try {
          toolResult = await client.executeTool(name, args, traceId, { confirmedByUser: false });
          safeEmit('tool', {
            name, label: meta.label, phase: 'end', ok: true,
            summary: summarizeResult(name, toolResult),
            elapsedMs: Date.now() - startedAt,
          });
          const card = buildCard(name, toolResult);
          if (card) safeEmit('card', card);
        } catch (err) {
          toolResult = { error: err?.message || '工具执行失败', code: err?.code || 50001 };
          safeEmit('tool', {
            name, label: meta.label, phase: 'end', ok: false,
            summary: err?.message || '工具执行失败',
            elapsedMs: Date.now() - startedAt,
          });
        }
        pushToolResult(messages, mode, call.id, toolResult);
      }
    }

    const tail = '已达到单轮工具调用上限，以上为当前能获取到的结果。你可以继续追问或缩小问题范围。';
    safeEmit('delta', { text: tail });
    safeEmit('done', { status: 'DONE', model: lastModel, tokens: totalTokens, traceId, finishReason: 'max_rounds' });
    return { status: 'DONE', traceId, model: lastModel, tokens: totalTokens };
  }

  return { chat };
}
