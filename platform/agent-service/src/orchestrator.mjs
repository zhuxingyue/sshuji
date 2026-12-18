import { randomUUID } from 'node:crypto';
import { config } from './config.mjs';
import { createHarness } from './harness/plugin.mjs';
import { createPlatformClient } from './tools/platformClient.mjs';
import { runDemandParser } from './agents/demandParser.mjs';
import { runScriptGen } from './agents/scriptGen.mjs';
import { runMappingGen } from './agents/mappingGen.mjs';

function newTraceId() {
  // 与平台 trace_id VARCHAR(64) 对齐
  return `TA${Date.now()}${randomUUID().replace(/-/g, '').slice(0, 12)}`;
}

function badRequest(message) {
  return Object.assign(new Error(message), { code: 40001, httpStatus: 400 });
}

/**
 * 编排者（Orchestrator）：确定性状态机驱动受约束多 Agent 流水线。
 * 流程：RECEIVE →（配额检查）→ PARSE →（缺要素停止）→ SCRIPT → MAPPING → APPROVAL（等待人工确认，不自动提交）。
 * 每个阶段写入 agent_trace（trace_id + seq 幂等），模型/模板降级信息随阶段记录。
 */
export function createOrchestrator({ harness = createHarness(), client = createPlatformClient() } = {}) {
  const modelTag = (name, h = harness) => {
    if (h.enabled) return name;
    return h.fallbackTag || 'rule-fallback';
  };

  async function recordStep(traceId, step, h = harness) {
    return client.recordTrace({
      traceId,
      demandId: step.demandId ?? null,
      inputRef: step.inputRef ?? null,
      outputRef: step.outputRef ?? null,
      promptVersion: config.promptVersion,
      skillVersion: config.skillVersion,
      model: step.model ?? modelTag(config.model, h),
      tokens: step.tokens ?? 0,
      seq: step.seq,
      stage: step.stage,
    }, traceId);
  }

  /** Token 配额检查：超限则本次运行降级为规则/模板模式（不阻断主流程）。 */
  async function checkQuota(demandId, traceId) {
    if (!config.quotaEnabled || typeof client.consumeQuota !== 'function') {
      return { quota: null, exceeded: false };
    }
    try {
      const quota = await client.consumeQuota({
        scope: demandId,
        tokens: config.quotaEstimateTokens,
      }, traceId);
      return { quota, exceeded: Boolean(quota?.exceeded) };
    } catch (err) {
      // 配额服务不可用不阻断 Agent：标记降级说明继续执行
      return {
        quota: { exceeded: false, degraded: true, note: `quota-unavailable: ${err.message}` },
        exceeded: false,
      };
    }
  }

  /** 执行"解析 → 脚本 → 映射"并落草稿；不自动提交审批（H2 人工门禁）。 */
  async function run({ demandId } = {}) {
    if (!demandId || !String(demandId).trim()) {
      throw badRequest('demandId 不能为空');
    }
    const id = String(demandId).trim();
    const traceId = newTraceId();

    await recordStep(traceId, { seq: 0, stage: 'RECEIVE', demandId: id, inputRef: `demand:${id}` });

    const demand = await client.getDemand(id, traceId);

    const { quota, exceeded: quotaExceeded } = await checkQuota(id, traceId);
    const useHarness = quotaExceeded
      ? { ...harness, enabled: false, fallbackTag: 'quota-fallback' }
      : harness;

    await recordStep(traceId, {
      seq: 1, stage: 'RECEIVE', demandId: id,
      inputRef: `demand:${id}@v${demand.version}`,
      outputRef: `source:${demand.sourceId || 'none'}`
        + (quotaExceeded ? ';quota:exceeded' : ''),
      model: modelTag(config.model, useHarness),
    }, useHarness);

    let sourceSchema = null;
    let schemaWarning = null;
    if (demand.sourceId) {
      try {
        sourceSchema = await client.getSourceSchema(demand.sourceId, traceId);
      } catch (err) {
        // 读 schema 失败不阻断解析：降级为无 schema 继续，由 trace 与返回结果标记
        schemaWarning = err.message;
      }
    }

    const elements = await runDemandParser({ demand, sourceSchema, harness: useHarness });
    await recordStep(traceId, {
      seq: 2, stage: 'PARSE', demandId: id,
      inputRef: `demand:${id}@v${demand.version}`,
      outputRef: elements.requiredMissing?.length
        ? `missing:${elements.requiredMissing.join(',')}`
        : `fields:${elements.fields?.length ?? 0}`,
      model: elements.model ?? modelTag(config.lightModel, useHarness),
      tokens: elements.tokens ?? 0,
    }, useHarness);

    if (elements.requiredMissing?.length) {
      await recordStep(traceId, {
        seq: 3, stage: 'DONE', demandId: id, outputRef: 'STOPPED_REQUIRED_MISSING',
      }, useHarness);
      return {
        traceId,
        status: 'NEEDS_ELEMENTS',
        requiredMissing: elements.requiredMissing,
        elements,
        drafts: null,
        warning: schemaWarning,
        degraded: { quotaExceeded, quota, modelFallback: !useHarness.enabled },
      };
    }

    const scriptDraft = await runScriptGen({ elements, harness: useHarness });
    const savedScript = await client.saveScriptDraft({
      demandId: id,
      name: scriptDraft.name,
      language: scriptDraft.language,
      content: scriptDraft.content,
      dependencyManifest: scriptDraft.dependencyManifest,
      params: scriptDraft.params,
      traceId,
    }, traceId);
    await recordStep(traceId, {
      seq: 3, stage: 'SCRIPT', demandId: id,
      inputRef: `elements:${id}`,
      outputRef: `script:${savedScript.scriptId}`,
      model: scriptDraft.model ?? modelTag(config.model, useHarness),
      tokens: scriptDraft.tokens ?? 0,
    }, useHarness);

    const mappingDraft = await runMappingGen({ elements, sourceSchema, scriptDraft, harness: useHarness });
    const mappingCheck = await client.saveMappingDraft({
      demandId: id,
      mappings: mappingDraft.mappings,
      traceId,
    }, traceId);
    await recordStep(traceId, {
      seq: 4, stage: 'MAPPING', demandId: id,
      inputRef: `script:${savedScript.scriptId}`,
      outputRef: mappingCheck.draftId
        ? `mapping:${mappingCheck.draftId}`
        : `mapping:${mappingCheck.valid ? 'valid-not-persisted' : 'issues:' + mappingCheck.issues.length}`,
      model: mappingDraft.model ?? modelTag(config.model, useHarness),
      tokens: mappingDraft.tokens ?? 0,
    }, useHarness);

    // APPROVAL 阶段仅记录"等待人工确认"，不自动提交（H2 强制人工审批）
    await recordStep(traceId, {
      seq: 5, stage: 'APPROVAL', demandId: id,
      inputRef: mappingCheck.draftId
        ? `script:${savedScript.scriptId},mapping:${mappingCheck.draftId}`
        : `script:${savedScript.scriptId}`,
      outputRef: 'PENDING_HUMAN_CONFIRM',
    }, useHarness);

    return {
      traceId,
      status: mappingCheck.valid ? 'DRAFT_READY' : 'DRAFT_READY_WITH_ISSUES',
      elements,
      drafts: {
        script: {
          // 预览字段：平台草稿落库返回仅含 scriptId/status 等，回传生成内容供站内 AI 助手展示
          name: scriptDraft.name,
          language: scriptDraft.language,
          content: scriptDraft.content,
          dependencyManifest: scriptDraft.dependencyManifest,
          params: scriptDraft.params,
          generatedBy: scriptDraft.generatedBy,
          degraded: scriptDraft.degraded,
          ...savedScript,
        },
        mapping: { lowConfidence: mappingDraft.lowConfidence, ...mappingCheck },
      },
      warning: schemaWarning,
      degraded: { quotaExceeded, quota, modelFallback: !useHarness.enabled },
    };
  }

  /** 人工确认后提交审批（H2/H3 门禁由平台工具层再次强制校验 confirmed_by_user）。 */
  async function submit({ bizType, bizId, confirmedByUser, traceId } = {}) {
    if (!bizType || !bizId) {
      throw badRequest('bizType 与 bizId 不能为空');
    }
    if (!['ai_script', 'ai_mapping'].includes(bizType)) {
      throw badRequest('bizType 仅支持 ai_script / ai_mapping');
    }
    if (confirmedByUser !== true) {
      throw Object.assign(new Error('高危操作需人工二次确认（confirmedByUser=true）'),
        { code: 40301, httpStatus: 403 });
    }
    const tid = traceId || newTraceId();
    const result = await client.submitApproval({ bizType, bizId, confirmedByUser: true }, tid);
    return { traceId: tid, ...result };
  }

  return { run, submit };
}
