import http from 'node:http';
import { createHash } from 'node:crypto';
import assert from 'node:assert/strict';
import { config } from '../src/config.mjs';
import { createHarness } from '../src/harness/plugin.mjs';
import { createOrchestrator } from '../src/orchestrator.mjs';
import { createPlatformClient } from '../src/tools/platformClient.mjs';

/**
 * 迭代三 P1 golden set 回归（离线、无外部依赖）：
 * - 内置 mock 平台（实现 /api/v1/ai-tools/** 契约与幂等/门禁）与 mock 模型（OpenAI 兼容协议）；
 * - 覆盖：DB/API 闭环、缺要素停止、H3 二次确认门禁、幂等、配额超限降级、
 *   模型生成 + JSON 校验重试、主模型失败切轻量模型、模板降级。
 * 运行：npm run test:golden
 */

const TOKEN = 'golden-agent-token';

function readBody(req) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    req.on('data', (c) => chunks.push(c));
    req.on('end', () => {
      const raw = Buffer.concat(chunks).toString('utf8');
      if (!raw.trim()) return resolve({});
      try {
        resolve(JSON.parse(raw));
      } catch {
        reject(new Error('invalid json body'));
      }
    });
    req.on('error', reject);
  });
}

function sendJson(res, status, payload) {
  const text = JSON.stringify(payload);
  res.writeHead(status, { 'Content-Type': 'application/json;charset=UTF-8' });
  res.end(text);
}

const sha256 = (text) => createHash('sha256').update(text).digest('hex');

function createMockPlatform() {
  const state = {
    demands: new Map(),
    schemas: new Map(),
    traces: [],
    traceKeys: new Set(),
    scripts: new Map(),
    scriptByHash: new Map(),
    mappings: new Map(),
    mappingByHash: new Map(),
    submissions: [],
    quotaCalls: [],
    requests: [],
    quotaExceeded: false,
    seq: 0,
  };

  const server = http.createServer(async (req, res) => {
    try {
      const path = new URL(req.url, 'http://localhost').pathname;
      state.requests.push(`${req.method} ${path}`);
      if (req.headers['x-agent-token'] !== TOKEN) {
        sendJson(res, 401, { code: 40101, message: 'Agent 服务令牌无效', data: null });
        return;
      }
      const body = req.method === 'POST' ? await readBody(req) : null;

      let m;
      if (req.method === 'GET' && (m = path.match(/^\/api\/v1\/ai-tools\/demands\/([^/]+)$/))) {
        const demand = state.demands.get(decodeURIComponent(m[1]));
        if (!demand) return sendJson(res, 404, { code: 40401, message: '需求不存在', data: null });
        return sendJson(res, 200, { code: 0, message: 'success', data: demand });
      }
      if (req.method === 'GET' && (m = path.match(/^\/api\/v1\/ai-tools\/sources\/([^/]+)\/schema$/))) {
        const schema = state.schemas.get(decodeURIComponent(m[1]));
        if (!schema) return sendJson(res, 404, { code: 40401, message: '数据源不存在', data: null });
        return sendJson(res, 200, { code: 0, message: 'success', data: schema });
      }
      if (req.method === 'POST' && path === '/api/v1/ai-tools/trace') {
        if (!body.traceId || body.seq === undefined || !body.stage) {
          return sendJson(res, 400, { code: 40001, message: 'traceId/seq/stage 不能为空', data: null });
        }
        const key = `${body.traceId}#${body.seq}`;
        if (state.traceKeys.has(key)) {
          return sendJson(res, 200, { code: 0, message: 'success', data: { ...body, deduplicated: true } });
        }
        state.traceKeys.add(key);
        state.traces.push(body);
        return sendJson(res, 200, {
          code: 0, message: 'success',
          data: { traceStepId: state.traces.length, traceId: body.traceId, seq: body.seq, stage: body.stage, deduplicated: false },
        });
      }
      if (req.method === 'POST' && path === '/api/v1/ai-tools/script-drafts') {
        if (!state.demands.has(body.demandId) || !body.content) {
          return sendJson(res, 400, { code: 40001, message: 'demandId/content 不能为空', data: null });
        }
        const hash = sha256(body.content);
        const key = `${body.demandId}#${hash}`;
        if (state.scriptByHash.has(key)) {
          const s = state.scripts.get(state.scriptByHash.get(key));
          return sendJson(res, 200, { code: 0, message: 'success', data: { ...s, deduplicated: true } });
        }
        state.seq += 1;
        const script = {
          scriptId: `SC_GOLDEN_${state.seq}`, demandId: body.demandId, name: body.name || '脚本',
          language: body.language || 'python', content: body.content, contentHash: hash,
          version: state.scripts.size + 1, status: '草稿', deduplicated: false,
        };
        state.scripts.set(script.scriptId, script);
        state.scriptByHash.set(key, script.scriptId);
        return sendJson(res, 200, {
          code: 0, message: 'success',
          data: { ...script, dependencyManifest: body.dependencyManifest, params: body.params },
        });
      }
      if (req.method === 'POST' && path === '/api/v1/ai-tools/mapping-drafts') {
        if (!body.demandId || !Array.isArray(body.mappings) || body.mappings.length === 0) {
          return sendJson(res, 200, {
            code: 0, message: 'success',
            data: { demandId: body.demandId, valid: false, issues: ['mappings 不能为空'], normalized: [], persisted: false },
          });
        }
        const issues = [];
        const seen = new Set();
        for (const item of body.mappings) {
          if (!item?.resultField) issues.push('resultField 不能为空');
          else if (seen.has(item.resultField)) issues.push(`resultField 重复：${item.resultField}`);
          else seen.add(item.resultField);
          if (!item?.sourceField) issues.push(`sourceField 不能为空：${item?.resultField}`);
        }
        const valid = issues.length === 0;
        const normalized = body.mappings.map((x) => ({
          resultField: x.resultField, sourceField: x.sourceField, dataType: x.dataType || '字符串',
          transformRule: x.transformRule ?? null, validateRule: x.validateRule ?? null,
          defaultValue: x.defaultValue ?? null, required: Boolean(x.required), tableKey: x.tableKey || '',
        }));
        if (!valid) {
          return sendJson(res, 200, {
            code: 0, message: 'success',
            data: { demandId: body.demandId, valid: false, issues, normalized, persisted: false, deduplicated: false },
          });
        }
        const hash = sha256(JSON.stringify(normalized));
        const key = `${body.demandId}#${hash}`;
        if (state.mappingByHash.has(key)) {
          const d = state.mappings.get(state.mappingByHash.get(key));
          return sendJson(res, 200, {
            code: 0, message: 'success',
            data: { demandId: body.demandId, valid: true, issues: [], normalized, persisted: true, deduplicated: true, draftId: d.draftId, status: d.status, contentHash: hash },
          });
        }
        state.seq += 1;
        const draft = { draftId: `MD_GOLDEN_${state.seq}`, demandId: body.demandId, status: '草稿', items: normalized, contentHash: hash, traceId: body.traceId };
        state.mappings.set(draft.draftId, draft);
        state.mappingByHash.set(key, draft.draftId);
        return sendJson(res, 200, {
          code: 0, message: 'success',
          data: { demandId: body.demandId, valid: true, issues: [], normalized, persisted: true, deduplicated: false, draftId: draft.draftId, status: '草稿', contentHash: hash },
        });
      }
      if (req.method === 'POST' && path === '/api/v1/ai-tools/submit-approval') {
        if (body.confirmedByUser !== true) {
          return sendJson(res, 403, { code: 40301, message: '高危操作需人工二次确认（confirmed_by_user=true）', data: null });
        }
        let frBizType;
        if (body.bizType === 'ai_script') frBizType = 'SCRIPT';
        else if (body.bizType === 'ai_mapping') frBizType = 'MAPPING';
        else return sendJson(res, 400, { code: 40001, message: 'bizType 仅支持 ai_script / ai_mapping', data: null });
        if (frBizType === 'SCRIPT') {
          const script = state.scripts.get(body.bizId);
          if (!script) return sendJson(res, 404, { code: 40401, message: '脚本草稿不存在', data: null });
          if (!['草稿', '待审批'].includes(script.status)) {
            return sendJson(res, 409, { code: 40901, message: `当前脚本状态不允许提交审批：${script.status}`, data: null });
          }
          const deduplicated = script.status === '待审批';
          script.status = '待审批';
          state.submissions.push({ ...body, frBizType, deduplicated });
          return sendJson(res, 200, {
            code: 0, message: 'success',
            data: {
              bizId: body.bizId, bizType: body.bizType, status: '待审批', deduplicated,
              approvalFlowConnected: true,
              approvalFlow: { flowId: 'flow_script', flowName: '脚本准入审批', bizType: 'SCRIPT' },
            },
          });
        }
        const draft = state.mappings.get(body.bizId);
        if (!draft) return sendJson(res, 404, { code: 40401, message: '映射草稿不存在', data: null });
        if (!['草稿', '待审批'].includes(draft.status)) {
          return sendJson(res, 409, { code: 40901, message: `当前映射草稿状态不允许提交审批：${draft.status}`, data: null });
        }
        const deduplicated = draft.status === '待审批';
        draft.status = '待审批';
        state.submissions.push({ ...body, frBizType, deduplicated });
        return sendJson(res, 200, {
          code: 0, message: 'success',
          data: {
            bizId: body.bizId, bizType: body.bizType, status: '待审批', deduplicated,
            approvalFlowConnected: true,
            approvalFlow: { flowId: 'flow_mapping', flowName: '字段映射准入审批', bizType: 'MAPPING' },
          },
        });
      }
      if (req.method === 'POST' && path === '/api/v1/ai-tools/quota/consume') {
        state.quotaCalls.push(body);
        const used = state.quotaExceeded ? 999999 : (body.tokens || 0);
        return sendJson(res, 200, {
          code: 0, message: 'success',
          data: {
            scope: body.scope, day: '20261218', used, limit: 200000,
            remaining: state.quotaExceeded ? 0 : Math.max(0, 200000 - used),
            exceeded: state.quotaExceeded, degraded: false,
            note: state.quotaExceeded ? '配额超限，Agent 应降级为模板/规则模式' : 'ok',
          },
        });
      }
      return sendJson(res, 404, { code: 40401, message: `接口不存在：${req.method} ${path}`, data: null });
    } catch (err) {
      sendJson(res, 500, { code: 50001, message: err.message, data: null });
    }
  });

  return {
    state,
    async start() {
      await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
      return `http://127.0.0.1:${server.address().port}`;
    },
    async close() {
      await new Promise((resolve) => server.close(resolve));
    },
  };
}

function createMockModelServer() {
  const state = {
    calls: [],
    invalidScriptOnce: false,
    failMainForScript: false,
    failAllScript: false,
  };

  const server = http.createServer(async (req, res) => {
    if (req.method !== 'POST' || new URL(req.url, 'http://localhost').pathname !== '/chat/completions') {
      return sendJson(res, 404, { error: { message: 'not found' } });
    }
    if (req.headers.authorization !== 'Bearer test-key') {
      return sendJson(res, 401, { error: { message: 'bad api key' } });
    }
    const body = await readBody(req);
    const system = body.messages?.[0]?.content || '';
    const userText = body.messages?.[1]?.content || '{}';
    let payload = {};
    try {
      payload = JSON.parse(userText);
    } catch {
      payload = {};
    }
    let skill = 'unknown';
    if (system.includes('需求解析')) skill = 'demand-parse';
    else if (system.includes('脚本生成')) skill = 'script-gen';
    else if (system.includes('字段映射')) skill = 'mapping-gen';
    const callNo = state.calls.length + 1;
    state.calls.push({ skill, model: body.model, callNo });

    if (skill === 'script-gen' && state.failAllScript) {
      return sendJson(res, 400, { error: { message: 'script model disabled' } });
    }
    if (skill === 'script-gen' && state.failMainForScript && body.model === 'deepseek-chat') {
      return sendJson(res, 503, { error: { message: 'main model overloaded' } });
    }

    let content = '';
    if (skill === 'demand-parse') {
      const fields = payload?.demand?.fields || [];
      content = JSON.stringify({
        fields, confidence: 0.92, summary: '模型解析完成', requiredMissing: [],
      });
    } else if (skill === 'script-gen') {
      if (state.invalidScriptOnce) {
        state.invalidScriptOnce = false;
        content = '{not-valid-json';
      } else {
        content = JSON.stringify({
          name: '模型生成采集脚本',
          language: 'python',
          content: 'def collect(ctx):\n    credential_ref = ctx.get("credential_ref")\n    rows = []\n    return {"credential_ref": credential_ref, "rows": rows}\n',
          dependencyManifest: [],
          params: { engine: 'model' },
        });
      }
    } else if (skill === 'mapping-gen') {
      const mappings = (payload?.elements?.mappings || []).map((m) => ({
        ...m, dataType: m.dataType || '字符串', tableKey: m.tableKey || '',
      }));
      content = JSON.stringify({ mappings, lowConfidence: [] });
    } else {
      content = JSON.stringify({});
    }
    return sendJson(res, 200, {
      id: `mock-${callNo}`,
      model: `${body.model}-mock`,
      choices: [{ index: 0, message: { role: 'assistant', content }, finish_reason: 'stop' }],
      usage: { prompt_tokens: 80, completion_tokens: 40, total_tokens: 120 },
    });
  });

  return {
    state,
    async start() {
      await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
      return `http://127.0.0.1:${server.address().port}`;
    },
    async close() {
      await new Promise((resolve) => server.close(resolve));
    },
  };
}

function seedPlatform(state) {
  const baseMapping = (resultField, sourceField, dataType) => ({
    resultField, sourceField, dataType, transformRule: null, validateRule: null,
    defaultValue: null, required: resultField === 'id', tableKey: '',
  });
  state.demands.set('D-DB', {
    demandId: 'D-DB', demandName: '企业人员信息采集', status: '采集中', sourceId: 'S-DB', sourceType: 'DB',
    ownerId: 'U1', version: 2, resultTableName: 'r_d_db', sourceConfig: {},
    mappings: [baseMapping('id', 'id', '整型'), baseMapping('phone', 'mobile', '字符串')],
  });
  state.demands.set('D-API', {
    demandId: 'D-API', demandName: '接口订单同步', status: '开发中', sourceId: 'S-API', sourceType: 'API',
    ownerId: 'U1', version: 1, resultTableName: 'r_d_api', sourceConfig: {},
    mappings: [baseMapping('orderId', 'data.order_id', '字符串')],
  });
  state.demands.set('D-MISS', {
    demandId: 'D-MISS', demandName: '缺要素需求', status: '草稿', sourceId: null, sourceType: null,
    ownerId: 'U1', version: 1, resultTableName: null, sourceConfig: {},
    mappings: [baseMapping('id', 'id', '整型')],
  });
  state.schemas.set('S-DB', {
    sourceId: 'S-DB', sourceName: '业务库', sourceType: 'DB', connConfig: { password: '******' },
    fields: [
      { name: 'id', dataType: '整型', sample: '1', sensitiveType: null, securityLevel: null },
      { name: 'phone', dataType: '字符串', sample: '138****1234', sensitiveType: '手机号', securityLevel: '内部' },
    ],
    fieldsStatus: 'OK', fieldsNote: '基于 5 行样例推断字段，样例值已强制脱敏', sampleRows: 5,
  });
  state.schemas.set('S-API', {
    sourceId: 'S-API', sourceName: '订单接口', sourceType: 'API', connConfig: {},
    fields: [], fieldsStatus: 'UNSUPPORTED', fieldsNote: '当前数据源类型暂不支持样例字段拉取：API', sampleRows: 0,
  });
}

const results = [];
async function runCase(name, fn) {
  try {
    await fn();
    results.push({ name, ok: true });
    console.log(`  PASS  ${name}`);
  } catch (err) {
    results.push({ name, ok: false, error: err });
    console.error(`  FAIL  ${name}\n        ${err.message}`);
  }
}

async function main() {
  const platform = createMockPlatform();
  const modelServer = createMockModelServer();
  const platformUrl = await platform.start();
  const modelUrl = await modelServer.start();
  seedPlatform(platform.state);

  config.platformBaseUrl = platformUrl;
  config.agentToken = TOKEN;
  config.quotaEnabled = true;
  config.quotaEstimateTokens = 1500;

  const fallbackHarness = createHarness({ modelApiKey: '', modelMaxRetries: 1 });
  const makeOrchestrator = (h = fallbackHarness) =>
    createOrchestrator({ harness: h, client: createPlatformClient() });

  console.log('agent-service golden set（离线 mock 平台 + mock 模型）');

  await runCase('DB 需求：解析→脚本草稿→映射草稿→等待人工确认，trace 完整', async () => {
    platform.state.traces.length = 0;
    platform.state.traceKeys.clear();
    const out = await makeOrchestrator().run({ demandId: 'D-DB' });
    assert.equal(out.status, 'DRAFT_READY');
    assert.ok(out.traceId.startsWith('TA'));
    assert.ok(out.drafts.script.scriptId.startsWith('SC_GOLDEN_'));
    assert.equal(out.drafts.script.status, '草稿');
    // 凭据契约：模板仅经 SDP_CREDENTIAL_FILE 读取注入的只读文件，不硬编码任何秘密值
    assert.ok(out.drafts.script.content.includes('SDP_CREDENTIAL_FILE'));
    assert.ok(!/password\s*=\s*["'][^"']+["']/.test(out.drafts.script.content));
    assert.equal(out.drafts.mapping.persisted, true);
    assert.ok(out.drafts.mapping.draftId.startsWith('MD_GOLDEN_'));
    assert.equal(out.elements.schemaFields.length, 2);
    const stages = platform.state.traces.map((t) => t.stage);
    assert.deepEqual(stages, ['RECEIVE', 'RECEIVE', 'PARSE', 'SCRIPT', 'MAPPING', 'APPROVAL']);
    assert.deepEqual(platform.state.traces.map((t) => t.seq), [0, 1, 2, 3, 4, 5]);
    assert.equal(out.degraded.modelFallback, true);
  });

  await runCase('H3 门禁：未人工确认提交审批被拒（40301），确认后进入 FR-11 审批流', async () => {
    const orch = makeOrchestrator();
    const out = await orch.run({ demandId: 'D-DB' });
    const before = platform.state.submissions.length;
    await assert.rejects(
      () => orch.submit({ bizType: 'ai_script', bizId: out.drafts.script.scriptId, confirmedByUser: false }),
      (err) => err.code === 40301 && err.httpStatus === 403,
    );
    assert.equal(platform.state.submissions.length, before);
    const approved = await orch.submit({ bizType: 'ai_script', bizId: out.drafts.script.scriptId, confirmedByUser: true });
    assert.equal(approved.approvalFlowConnected, true);
    assert.equal(approved.approvalFlow.bizType, 'SCRIPT');
    const mappingApproved = await orch.submit({ bizType: 'ai_mapping', bizId: out.drafts.mapping.draftId, confirmedByUser: true });
    assert.equal(mappingApproved.approvalFlow.bizType, 'MAPPING');
  });

  await runCase('幂等：同一需求重复运行返回相同脚本/映射草稿', async () => {
    const orch = makeOrchestrator();
    const a = await orch.run({ demandId: 'D-DB' });
    const b = await orch.run({ demandId: 'D-DB' });
    assert.equal(b.drafts.script.scriptId, a.drafts.script.scriptId);
    assert.equal(b.drafts.script.deduplicated, true);
    assert.equal(b.drafts.mapping.draftId, a.drafts.mapping.draftId);
    assert.equal(b.drafts.mapping.deduplicated, true);
  });

  await runCase('API 数据源闭环：schema 不支持采样仍可生成草稿', async () => {
    const out = await makeOrchestrator().run({ demandId: 'D-API' });
    assert.equal(out.status, 'DRAFT_READY');
    assert.equal(out.elements.sourceType, 'API');
    assert.equal(out.elements.schemaFields.length, 0);
    assert.equal(out.drafts.mapping.persisted, true);
  });

  await runCase('缺要素负例：返回 required_missing 并停止，不产出脚本/映射', async () => {
    platform.state.traces.length = 0;
    platform.state.traceKeys.clear();
    platform.state.requests.length = 0;
    const out = await makeOrchestrator().run({ demandId: 'D-MISS' });
    assert.equal(out.status, 'NEEDS_ELEMENTS');
    assert.deepEqual([...out.requiredMissing].sort(), ['resultTableName', 'sourceId', 'sourceType']);
    assert.equal(out.drafts, null);
    assert.deepEqual(platform.state.traces.map((t) => t.stage), ['RECEIVE', 'RECEIVE', 'PARSE', 'DONE']);
    assert.ok(!platform.state.requests.some((p) => p.includes('script-drafts') || p.includes('mapping-drafts')));
  });

  await runCase('配额超限：本轮机降级为规则/模板并记录 quota-fallback', async () => {
    platform.state.quotaExceeded = true;
    platform.state.traces.length = 0;
    platform.state.traceKeys.clear();
    const out = await makeOrchestrator().run({ demandId: 'D-DB' });
    platform.state.quotaExceeded = false;
    assert.equal(out.status, 'DRAFT_READY');
    assert.equal(out.degraded.quotaExceeded, true);
    const parseTrace = platform.state.traces.find((t) => t.stage === 'PARSE');
    assert.equal(parseTrace.model, 'quota-fallback');
    const receiveTrace = platform.state.traces.find((t) => t.seq === 1);
    assert.ok(receiveTrace.outputRef.includes('quota:exceeded'));
  });

  const modelHarness = () => createHarness({
    modelApiKey: 'test-key', modelBaseUrl: modelUrl, model: 'deepseek-chat',
    lightModel: 'deepseek-light', modelMaxRetries: 1, modelTimeoutMs: 3000,
  });

  await runCase('模型路径：三个专职 Agent 走模型生成，token 落 trace，映射草稿持久化', async () => {
    modelServer.state.calls.length = 0;
    modelServer.state.invalidScriptOnce = false;
    modelServer.state.failMainForScript = false;
    modelServer.state.failAllScript = false;
    platform.state.traces.length = 0;
    platform.state.traceKeys.clear();
    const out = await makeOrchestrator(modelHarness()).run({ demandId: 'D-DB' });
    assert.equal(out.status, 'DRAFT_READY');
    assert.equal(out.elements.generatedBy, 'deepseek-light-mock');
    assert.equal(out.degraded.modelFallback, false);
    const parseTrace = platform.state.traces.find((t) => t.stage === 'PARSE');
    const scriptTrace = platform.state.traces.find((t) => t.stage === 'SCRIPT');
    const mappingTrace = platform.state.traces.find((t) => t.stage === 'MAPPING');
    assert.equal(parseTrace.model, 'deepseek-light-mock');
    assert.equal(scriptTrace.model, 'deepseek-chat-mock');
    assert.equal(mappingTrace.model, 'deepseek-chat-mock');
    assert.ok(parseTrace.tokens > 0 && scriptTrace.tokens > 0 && mappingTrace.tokens > 0);
    assert.equal(out.drafts.mapping.persisted, true);
    assert.equal(modelServer.state.calls.filter((c) => c.skill === 'script-gen').length, 1);
  });

  await runCase('JSON 校验失败：脚本生成带纠错提示重试 1 次后成功', async () => {
    modelServer.state.calls.length = 0;
    modelServer.state.invalidScriptOnce = true;
    platform.state.traces.length = 0;
    platform.state.traceKeys.clear();
    const out = await makeOrchestrator(modelHarness()).run({ demandId: 'D-API' });
    assert.equal(out.status, 'DRAFT_READY');
    const scriptCalls = modelServer.state.calls.filter((c) => c.skill === 'script-gen');
    assert.equal(scriptCalls.length, 2);
    const scriptTrace = platform.state.traces.find((t) => t.stage === 'SCRIPT');
    assert.equal(scriptTrace.model, 'deepseek-chat-mock');
  });

  await runCase('三级降级：主模型 503 自动切轻量模型成功', async () => {
    modelServer.state.calls.length = 0;
    modelServer.state.invalidScriptOnce = false;
    modelServer.state.failMainForScript = true;
    modelServer.state.failAllScript = false;
    platform.state.traces.length = 0;
    platform.state.traceKeys.clear();
    const out = await makeOrchestrator(modelHarness()).run({ demandId: 'D-API' });
    modelServer.state.failMainForScript = false;
    assert.equal(out.status, 'DRAFT_READY');
    const scriptTrace = platform.state.traces.find((t) => t.stage === 'SCRIPT');
    assert.equal(scriptTrace.model, 'deepseek-light-mock');
  });

  await runCase('模板降级：主/轻量模型均失败时脚本回退模板仍可生成草稿', async () => {
    modelServer.state.calls.length = 0;
    modelServer.state.invalidScriptOnce = false;
    modelServer.state.failMainForScript = false;
    modelServer.state.failAllScript = true;
    platform.state.traces.length = 0;
    platform.state.traceKeys.clear();
    const out = await makeOrchestrator(modelHarness()).run({ demandId: 'D-API' });
    modelServer.state.failAllScript = false;
    assert.equal(out.status, 'DRAFT_READY');
    const scriptTrace = platform.state.traces.find((t) => t.stage === 'SCRIPT');
    assert.equal(scriptTrace.model, 'template-fallback');
    assert.equal(out.drafts.script.status, '草稿');
  });

  await platform.close();
  await modelServer.close();

  const failed = results.filter((r) => !r.ok);
  console.log(`\n结果：${results.length - failed.length}/${results.length} 通过`);
  if (failed.length > 0) {
    process.exitCode = 1;
  }
}

main().catch((err) => {
  console.error('golden set 运行异常：', err);
  process.exit(1);
});
