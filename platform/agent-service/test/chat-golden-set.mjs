import http from 'node:http';
import path from 'node:path';
import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import assert from 'node:assert/strict';
import { config } from '../src/config.mjs';
import { createHarness } from '../src/harness/plugin.mjs';
import { createChatOrchestrator } from '../src/chatOrchestrator.mjs';
import { resolveVersions, grayBucket } from '../src/versions.mjs';

/**
 * 迭代三 P2 收尾（ai-chat-governance）对话 golden set 回归（离线、无外部依赖）：
 * - 内置 mock 平台（/api/v1/ai-tools/execute 契约：真实权限 + 高危确认门禁）与 mock 模型（OpenAI 兼容流协议）；
 * - 覆盖：工具选择与结果回填、高危未确认不执行、越权拦截、版本灰度命中、
 *   模型不支持 tools 时的 JSON 计划模式兜底、审核/治理新工具（版本对比/质量根因/意见草稿/可行性评估/血缘影响/知识检索）、
 *   质量规则更新高危确认门禁、长会话摘要注入、SSE 心跳注释帧（共 10 用例）。
 * 运行：npm run test:chat
 */

const TOKEN = 'chat-golden-agent-token';
const rootDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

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

function createMockPlatform() {
  const state = {
    executeRequests: [],
    executed: [],
  };

  const server = http.createServer(async (req, res) => {
    try {
      const pathName = new URL(req.url, 'http://localhost').pathname;
      if (req.headers['x-agent-token'] !== TOKEN) {
        return sendJson(res, 401, { code: 40101, message: 'Agent 服务令牌无效', data: null });
      }
      if (req.method === 'POST' && pathName === '/api/v1/ai-tools/execute') {
        const body = await readBody(req);
        state.executeRequests.push(body);
        const tool = body.tool;
        const args = body.args || {};
        if (tool === 'get_demand_overview') {
          if (args.demandId === 'D-FORBID') {
            return sendJson(res, 403, { code: 40301, message: '无权访问该需求（非本人创建且不在共享范围）', data: null });
          }
          state.executed.push(tool);
          return sendJson(res, 200, {
            code: 0, message: 'success',
            data: {
              demandId: args.demandId, demandName: '企业人员信息采集', status: '采集中',
              sourceId: 'S-1', sourceType: 'DB', mappingsComplete: true, missingMappingFields: [],
              jobs: [], resultTables: [], latestExecution: null,
            },
          });
        }
        if (tool === 'list_demands') {
          state.executed.push(tool);
          return sendJson(res, 200, {
            code: 0, message: 'success',
            data: { total: 1, list: [{ demandId: 'D-1', demandName: '企业人员信息采集', status: '采集中' }] },
          });
        }
        if (tool === 'create_job') {
          if (body.confirmedByUser !== true) {
            return sendJson(res, 403, { code: 40301, message: '高危操作需人工二次确认（confirmedByUser=true）', data: null });
          }
          state.executed.push(tool);
          return sendJson(res, 200, {
            code: 0, message: 'success',
            data: {
              jobId: 'J-GOLDEN-1', jobName: args.jobName || '采集任务', demandId: args.demandId,
              cronExpr: args.cronExpr || '0 0 2 * * ?', jobStatus: '停用',
            },
          });
        }
        if (tool === 'get_demand_version_diff') {
          state.executed.push(tool);
          return sendJson(res, 200, {
            code: 0, message: 'success',
            data: {
              demandId: args.demandId, demandName: '企业人员信息采集', versions: [1, 2],
              from: { version: 1, action: '提交审核', time: '2026-12-01 10:00:00' },
              to: { version: 2, action: '编辑需求', time: '2026-12-02 10:00:00' },
              attributeChanges: [{ field: 'priority', label: '优先级', from: 'P2', to: 'P1' }],
              fieldDiff: {
                fromCount: 3, toCount: 4,
                added: [{ field: 'phone', resultField: 'phone' }], removed: [], changed: [],
              },
              riskPoints: ['优先级由 P2 提升为 P1（数值越小优先级越高），请确认排期与使用方'],
              suggestions: ['新增字段 1 个（phone），审核通过后需由采集执行者补全技术映射'],
              note: '版本对比基于 collect_demand_history 历史快照',
            },
          });
        }
        if (tool === 'quality_root_cause') {
          state.executed.push(tool);
          return sendJson(res, 200, {
            code: 0, message: 'success',
            data: {
              demandId: args.demandId || null, jobId: args.jobId || null,
              failedBatchCount: 1, totalFailCount: 12, byDemand: [],
              batches: [{
                demandId: 'D-1', jobId: 'J-1', batchNo: 'B-20261224-01',
                totalCount: 100, passCount: 88, failCount: 12, score: 81, threshold: 90,
                batchPassed: false, isolateStatus: '未隔离', checkTime: '2026-12-24 02:10:00', tables: [],
              }],
              executionErrors: [], rules: [], alerts: [],
              causes: ['批次 B-20261224-01 得分 81 低于阈值 90'],
              suggestions: ['前往质量治理页（/governance/quality）查看对应需求批次与复算明细'],
              note: '根因分析基于真实记录汇总',
            },
          });
        }
        if (tool === 'assess_demand_feasibility') {
          state.executed.push(tool);
          return sendJson(res, 200, {
            code: 0, message: 'success',
            data: {
              demandName: args.demandName || '企业人员信息采集',
              feasibility: {
                level: '有条件可行', score: 82, blockers: [],
                cautions: ['发现高相似需求 D-1（相似度 75%），请确认是否合并或更新原需求'],
                strengths: ['字段清单完整且数据类型规范'],
                suggestions: ['补充授权依据说明'],
              },
              duplicateCandidates: [{
                demandId: 'D-1', demandName: '企业人员信息采集', status: '采集中',
                ownerName: '张三', createTime: '2026-12-01 10:00:00', similarity: 75,
                reasons: ['名称相似（75%）', '字段重合 2 个'],
              }],
              fieldInsights: {
                total: 2, tableKeys: [], issues: [], missingBizMeaning: 1, normalizedFields: [],
              },
              missingElements: [],
              draft: {
                demandName: args.demandName || '企业人员信息采集',
                description: args.description || '采集企业人员基础信息',
                resultTableName: args.resultTableName || 'r_enterprise_person',
                authBasis: args.authBasis || '业务授权单 2026-001',
                priority: args.priority || 3, usageLimit: args.usageLimit || '内部分析',
                shareScope: args.shareScope || '部门内', crossBorder: false,
                fields: args.fields || [],
              },
              note: '可行性评估基于规则校验与历史需求查重（只读分析，未创建需求）',
            },
          });
        }
        if (tool === 'get_approval_detail') {
          state.executed.push(tool);
          return sendJson(res, 200, {
            code: 0, message: 'success',
            data: {
              bizType: args.bizType || 'DEMAND', bizId: args.bizId || 'D-1',
              demand: { demandId: 'D-1', demandName: '企业人员信息采集', status: '待审核' },
              riskPoints: ['需求涉及手机号等敏感字段，请确认脱敏方式与授权依据'],
              suggestions: ['核对字段清单与结果表名是否一致'],
              opinionDraft: '经核查，需求「企业人员信息采集」存在以下需关注事项：1. 需求涉及手机号等敏感字段，请确认脱敏方式与授权依据。审核要点：核对字段清单与结果表名是否一致。',
              note: '审核要点与意见草稿可直接复制或点击「回填审批意见」',
            },
          });
        }
        if (tool === 'get_lineage_impact') {
          state.executed.push(tool);
          return sendJson(res, 200, {
            code: 0, message: 'success',
            data: {
              assetId: args.assetId || null, demandId: args.demandId || 'D-1',
              field: args.field || null, direction: args.direction || 'both',
              summary: { nodeCount: 3, edgeCount: 2, demandCount: 2, jobCount: 1, activeDemandCount: 1, activeJobCount: 1 },
              nodes: [
                { assetId: 'DS-1', depth: 0, assetName: '企业人员信息采集', assetType: '需求' },
                { assetId: 'DS-2', depth: 1, assetName: '企业人员信息采集表', assetType: '数据源' },
                { assetId: 'RT-1', depth: 1, assetName: 'r_d_1', assetType: '结果表' },
              ],
              edges: [{ srcAssetId: 'DS-2', srcAssetName: '企业人员信息采集表', dstAssetId: 'RT-1', dstAssetName: 'r_d_1' }],
              impactedDemands: [
                { demandId: 'D-1', demandName: '企业人员信息采集', status: '采集中' },
                { demandId: 'D-2', demandName: '企业人员补充采集', status: '已归档' },
              ],
              impactedJobs: [{ jobId: 'J-1', jobName: '每日采集', demandId: 'D-1', jobStatus: '启用' }],
              risks: ['存在 1 个启用中的采集任务引用该链路，变更前建议先评估影响范围并通知负责人'],
              suggestions: ['建议在低峰期执行变更，变更后复跑并核对质量概览'],
              note: '影响分析基于血缘关系表与需求/任务编排真实记录（只读）',
            },
          });
        }
        if (tool === 'search_knowledge') {
          state.executed.push(tool);
          if (args.category && args.category !== '治理') {
            return sendJson(res, 200, {
              code: 0, message: 'success',
              data: {
                query: args.query, category: args.category, sourceType: args.sourceType || null,
                items: [], cached: false,
                note: '未命中，可尝试的分类：流程/权限/数据源/映射/任务/结果质量/告警/审批/审计合规/AI/集成/治理',
              },
            });
          }
          return sendJson(res, 200, {
            code: 0, message: 'success',
            data: {
              query: args.query, category: args.category || null, sourceType: args.sourceType || null,
              cached: false,
              items: [{
                title: '质量规则与阈值', category: '治理', score: 14,
                content: '字段级质量规则包含 rule_type（完整性/唯一性/有效性/一致性/及时性/波动性）、action（告警/隔离/阻断）、weight（0~1）与 status（启用/停用）；修改规则可调用 update_quality_rule（高危，需用户确认），全局批次阈值 sdp.worker.quality-threshold 属部署配置。',
                matched: ['质量规则', '阈值'],
              }],
              note: '基于平台知识库检索（离线 mock）',
            },
          });
        }
        if (tool === 'update_quality_rule') {
          if (body.confirmedByUser !== true) {
            return sendJson(res, 403, { code: 40301, message: '高危操作需人工二次确认（confirmedByUser=true）', data: null });
          }
          if (!args.ruleId) {
            return sendJson(res, 400, { code: 40001, message: 'ruleId 不能为空', data: null });
          }
          const changedFields = ['fieldName', 'ruleType', 'ruleExpr', 'action', 'weight', 'status']
            .filter((k) => args[k] !== undefined);
          state.executed.push(tool);
          return sendJson(res, 200, {
            code: 0, message: 'success',
            data: {
              ruleId: args.ruleId, demandId: 'D-1', fieldName: args.fieldName ?? 'phone',
              ruleType: args.ruleType || '有效性', action: args.action || '告警',
              weight: args.weight ?? 0.3, status: args.status || '启用',
              changedFields: changedFields.length ? changedFields : ['action'],
              note: '规则已更新并记录审计（rule_update），下次质量校验生效',
            },
          });
        }
        return sendJson(res, 400, { code: 40001, message: `未知工具：${tool}`, data: null });
      }
      return sendJson(res, 404, { code: 40401, message: `接口不存在：${req.method} ${pathName}`, data: null });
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
    rejectTools: false,
    delayMs: 0,
    responder: () => ({ content: 'ok' }),
  };

  const server = http.createServer(async (req, res) => {
    try {
      if (req.method !== 'POST' || new URL(req.url, 'http://localhost').pathname !== '/chat/completions') {
        return sendJson(res, 404, { error: { message: 'not found' } });
      }
      if (req.headers.authorization !== 'Bearer test-key') {
        return sendJson(res, 401, { error: { message: 'bad api key' } });
      }
      const body = await readBody(req);
      const hasTools = Array.isArray(body.tools) && body.tools.length > 0;
      const callIndex = state.calls.length;
      state.calls.push({ hasTools, messages: body.messages || [], model: body.model });
      if (state.rejectTools && hasTools) {
        return sendJson(res, 400, { error: { message: 'tools parameter is not supported by this model' } });
      }
      const spec = state.responder(body, callIndex, hasTools) || {};
      if (state.delayMs > 0) await sleep(state.delayMs);
      res.writeHead(200, {
        'Content-Type': 'text/event-stream;charset=UTF-8',
        'Cache-Control': 'no-cache',
      });
      const modelName = `${body.model}-mock`;
      const frame = (obj) => res.write(`data: ${JSON.stringify(obj)}\n\n`);
      if (Array.isArray(spec.toolCalls) && spec.toolCalls.length) {
        const toolCalls = spec.toolCalls.map((c, i) => ({
          index: i,
          id: c.id || `call_mock_${i}`,
          type: 'function',
          function: {
            name: c.name,
            arguments: typeof c.arguments === 'string' ? c.arguments : JSON.stringify(c.arguments || {}),
          },
        }));
        frame({
          id: 'mock', model: modelName,
          choices: [{ index: 0, delta: { role: 'assistant', content: '', tool_calls: toolCalls }, finish_reason: null }],
        });
        frame({ id: 'mock', model: modelName, choices: [{ index: 0, delta: {}, finish_reason: 'tool_calls' }] });
        frame({ id: 'mock', model: modelName, choices: [], usage: { total_tokens: spec.tokens ?? 120 } });
      } else {
        const text = String(spec.content ?? '');
        const mid = Math.max(1, Math.ceil(text.length / 2));
        frame({ id: 'mock', model: modelName, choices: [{ index: 0, delta: { role: 'assistant', content: text.slice(0, mid) }, finish_reason: null }] });
        if (text.length > mid) {
          frame({ id: 'mock', model: modelName, choices: [{ index: 0, delta: { content: text.slice(mid) }, finish_reason: null }] });
        }
        frame({ id: 'mock', model: modelName, choices: [{ index: 0, delta: {}, finish_reason: 'stop' }] });
        frame({ id: 'mock', model: modelName, choices: [], usage: { total_tokens: spec.tokens ?? 130 } });
      }
      res.write('data: [DONE]\n\n');
      res.end();
    } catch (err) {
      sendJson(res, 500, { error: { message: err.message } });
    }
  });

  return {
    state,
    reset() {
      state.calls.length = 0;
      state.rejectTools = false;
      state.delayMs = 0;
      state.responder = () => ({ content: 'ok' });
    },
    async start() {
      await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
      return `http://127.0.0.1:${server.address().port}`;
    },
    async close() {
      await new Promise((resolve) => server.close(resolve));
    },
  };
}

function collectEvents() {
  const events = [];
  return {
    events,
    emit: (event, data) => events.push({ event, data }),
    list: (name) => events.filter((e) => e.event === name),
    first: (name) => events.find((e) => e.event === name),
  };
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

  config.platformBaseUrl = platformUrl;
  config.agentToken = TOKEN;
  config.promptVersion = 'p1-chat-test';
  config.skillVersion = 'p1-chat-test';
  config.promptGrayVersion = '';
  config.skillGrayVersion = '';
  config.grayPercent = 0;
  config.grayRoles = [];
  config.grayUsers = [];
  config.planFallbackEnabled = true;

  const harness = createHarness({
    modelApiKey: 'test-key',
    modelBaseUrl: modelUrl,
    model: 'chat-model',
    chatTimeoutMs: 5000,
    modelTimeoutMs: 3000,
  });

  const callChat = async (payload, responder) => {
    modelServer.reset();
    modelServer.state.responder = responder;
    const events = collectEvents();
    const client = {
      executed: [],
      executeTool: async (tool, args, traceId, opts = {}) => {
        assert.equal(traceId, payload.traceId, '工具调用需透传 traceId');
        const res = await fetch(`${platformUrl}/api/v1/ai-tools/execute`, {
          method: 'POST',
          headers: {
            'Content-Type': 'application/json',
            'X-Agent-Token': TOKEN,
            'X-Trace-Id': traceId,
          },
          body: JSON.stringify({ tool, args, traceId, confirmedByUser: opts.confirmedByUser === true }),
        });
        const json = await res.json();
        if (json.code !== 0) {
          const err = new Error(json.message || '工具调用失败');
          err.code = json.code;
          throw err;
        }
        return json.data;
      },
    };
    const orchestrator = createChatOrchestrator({ harness });
    const result = await orchestrator.chat({
      payload: { roleCode: 'general', user: { userId: 'U-1', name: '张三', roles: ['ROLE_SUBMITTER'] }, ...payload },
      emit: events.emit,
      client,
    });
    return { result, events };
  };

  console.log('agent-service 对话 golden set（离线 mock 平台 + mock 模型）');

  await runCase('工具选择：只读工具自动执行、回填工具结果并输出最终回答', async () => {
    platform.state.executed.length = 0;
    const { result, events } = await callChat(
      { message: '看下 D-1 需求情况', traceId: 'AT_CHAT_1' },
      (_body, idx) => (idx === 0
        ? { toolCalls: [{ name: 'get_demand_overview', arguments: { demandId: 'D-1' } }] }
        : { content: 'D-1「企业人员信息采集」当前状态为采集中。' }),
    );
    assert.equal(result.status, 'DONE');
    assert.deepEqual(platform.state.executed, ['get_demand_overview']);
    const toolEnd = events.events.find((e) => e.event === 'tool' && e.data.phase === 'end');
    assert.equal(toolEnd.data.ok, true);
    assert.equal(toolEnd.data.name, 'get_demand_overview');
    assert.ok(events.first('card'), '应输出需求概览卡片');
    assert.equal(events.first('card').data.type, 'demand');
    const deltaText = events.list('delta').map((e) => e.data.text).join('');
    assert.ok(deltaText.includes('企业人员信息采集'));
    const meta = events.first('meta');
    assert.equal(meta.data.promptVersion, 'p1-chat-test');
    assert.equal(meta.data.skillVersion, 'p1-chat-test');
    assert.equal(meta.data.promptGray, false);
    // 第二轮请求应携带工具结果（tool 角色消息）
    const secondCall = modelServer.state.calls[1];
    assert.ok(secondCall.messages.some((m) => m.role === 'tool' && String(m.content).includes('采集中')));
  });

  await runCase('未确认不执行：高危工具仅发确认卡片，不调用平台执行，模型被提示等待确认', async () => {
    platform.state.executed.length = 0;
    platform.state.executeRequests.length = 0;
    const { result, events } = await callChat(
      { message: '帮我给 D-1 建个每日凌晨 2 点的任务', roleCode: 'executor', traceId: 'AT_CHAT_2' },
      (_body, idx) => (idx === 0
        ? { toolCalls: [{ name: 'create_job', arguments: { demandId: 'D-1', jobName: '每日采集', cronExpr: '0 0 2 * * ?' } }] }
        : { content: '已生成确认卡片，请点击「确认执行」后创建任务。' }),
    );
    assert.equal(result.status, 'DONE');
    const confirm = events.first('confirm');
    assert.ok(confirm, '高危操作必须发出 confirm 事件');
    assert.equal(confirm.data.tool, 'create_job');
    assert.equal(confirm.data.risk, 'high');
    assert.ok(confirm.data.summary.includes('每日采集'));
    const pendingTool = events.events.find((e) => e.event === 'tool' && e.data.pendingConfirm === true);
    assert.ok(pendingTool, '工具事件应标记 pendingConfirm');
    assert.equal(platform.state.executed.includes('create_job'), false, '未确认不得执行高危工具');
    assert.equal(platform.state.executeRequests.some((r) => r.tool === 'create_job'), false);
    const secondCall = modelServer.state.calls[1];
    const toolMsg = secondCall.messages.find((m) => m.role === 'tool');
    assert.ok(toolMsg && toolMsg.content.includes('REQUIRES_USER_CONFIRMATION'));
  });

  await runCase('越权拦截：工具返回 40301 时如实回传错误，不编造数据', async () => {
    platform.state.executed.length = 0;
    const { result, events } = await callChat(
      { message: '查看 D-FORBID 需求', traceId: 'AT_CHAT_3' },
      (_body, idx) => (idx === 0
        ? { toolCalls: [{ name: 'get_demand_overview', arguments: { demandId: 'D-FORBID' } }] }
        : { content: '无权访问该需求，请联系需求负责人或管理员开通共享范围。' }),
    );
    assert.equal(result.status, 'DONE');
    const toolEnd = events.events.find((e) => e.event === 'tool' && e.data.phase === 'end');
    assert.equal(toolEnd.data.ok, false);
    assert.ok(toolEnd.data.summary.includes('无权访问'));
    assert.deepEqual(platform.state.executed, [], '越权工具不应产出数据');
    assert.equal(events.first('card'), undefined);
    const toolMsg = modelServer.state.calls[1].messages.find((m) => m.role === 'tool');
    assert.ok(toolMsg && toolMsg.content.includes('无权访问'));
  });

  await runCase('版本灰度：基线版本 + 名单/角色/百分比命中灰度版本并随 meta 返回', async () => {
    const prev = { ...config };
    try {
      config.promptVersion = 'p1-base';
      config.skillVersion = 's1-base';
      config.promptGrayVersion = 'p2-gray';
      config.skillGrayVersion = 's2-gray';
      config.grayUsers = ['U-GRAY'];
      config.grayRoles = ['auditor'];
      config.grayPercent = 0;

      const hit = resolveVersions({ user: { userId: 'U-GRAY' }, roleCode: 'general' });
      assert.deepEqual(hit, { promptVersion: 'p2-gray', skillVersion: 's2-gray', gray: true });
      const byRole = resolveVersions({ user: { userId: 'U-OTHER' }, roleCode: 'auditor' });
      assert.equal(byRole.gray, true);
      const miss = resolveVersions({ user: { userId: 'U-2' }, roleCode: 'general' });
      assert.equal(miss.gray, false);
      assert.equal(miss.promptVersion, 'p1-base');
      assert.equal(grayBucket('U-2:general'), grayBucket('U-2:general'), '分桶需稳定');

      const grayChat = await callChat(
        { message: '你好', user: { userId: 'U-GRAY', name: '灰度用户', roles: ['ROLE_SUBMITTER'] }, traceId: 'AT_CHAT_4' },
        () => ({ content: '灰度版本回复' }),
      );
      const metaGray = grayChat.events.first('meta');
      assert.equal(metaGray.data.promptVersion, 'p2-gray');
      assert.equal(metaGray.data.skillVersion, 's2-gray');
      assert.equal(metaGray.data.promptGray, true);
      const systemGray = modelServer.state.calls[0].messages[0].content;
      assert.ok(systemGray.includes('提示词版本：p2-gray；技能版本：s2-gray'));

      const plainChat = await callChat(
        { message: '你好', user: { userId: 'U-PLAIN', name: '普通用户', roles: ['ROLE_SUBMITTER'] }, traceId: 'AT_CHAT_5' },
        () => ({ content: '基线版本回复' }),
      );
      const metaPlain = plainChat.events.first('meta');
      assert.equal(metaPlain.data.promptVersion, 'p1-base');
      assert.equal(metaPlain.data.promptGray, false);
      assert.ok(modelServer.state.calls[0].messages[0].content.includes('提示词版本：p1-base'));

      // 仅配置百分比（无名单）时按稳定哈希命中
      config.grayUsers = [];
      config.grayRoles = [];
      config.grayPercent = 100;
      const percentHit = resolveVersions({ user: { userId: 'U-3' }, roleCode: 'general' });
      assert.equal(percentHit.gray, true);
      assert.equal(percentHit.promptVersion, 'p2-gray');
      config.grayPercent = 1;
      let hits = 0;
      for (let i = 0; i < 200; i += 1) {
        if (grayBucket(`U-${i}:general`) < 1) hits += 1;
      }
      assert.ok(hits >= 0 && hits <= 5, `1% 分桶命中数应极少，实际 ${hits}`);
      config.grayPercent = 0;
    } finally {
      Object.assign(config, {
        promptVersion: prev.promptVersion,
        skillVersion: prev.skillVersion,
        promptGrayVersion: prev.promptGrayVersion,
        skillGrayVersion: prev.skillGrayVersion,
        grayPercent: prev.grayPercent,
        grayRoles: prev.grayRoles,
        grayUsers: prev.grayUsers,
      });
    }
  });

  await runCase('JSON 计划模式兜底：模型拒绝 tools 参数时自动切换计划模式并完成工具闭环', async () => {
    platform.state.executed.length = 0;
    modelServer.reset();
    modelServer.state.rejectTools = true;
    modelServer.state.responder = (_body, idx, hasTools) => {
      if (hasTools) return { content: 'unreachable' };
      if (idx === 1) return { content: '{"toolCalls":[{"name":"list_demands","arguments":{}}]}' };
      return { content: '{"reply":"共有 1 个需求：企业人员信息采集。"}' };
    };
    const events = collectEvents();
    const orchestrator = createChatOrchestrator({ harness });
    const result = await orchestrator.chat({
      payload: { roleCode: 'general', message: '列出需求', user: { userId: 'U-1' }, traceId: 'AT_CHAT_6' },
      emit: events.emit,
      client: {
        executeTool: async (tool, args, traceId) => {
          const res = await fetch(`${platformUrl}/api/v1/ai-tools/execute`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json', 'X-Agent-Token': TOKEN, 'X-Trace-Id': traceId },
            body: JSON.stringify({ tool, args, traceId, confirmedByUser: false }),
          });
          const json = await res.json();
          if (json.code !== 0) throw Object.assign(new Error(json.message), { code: json.code });
          return json.data;
        },
      },
    });
    assert.equal(result.status, 'DONE');
    assert.equal(modelServer.state.calls[0].hasTools, true, '首次走标准 tools 模式');
    assert.equal(modelServer.state.calls[1].hasTools, false, '4xx 后切换 JSON 计划模式（不带 tools）');
    assert.ok(modelServer.state.calls[1].messages[0].content.includes('JSON 计划模式'));
    assert.ok(modelServer.state.calls[2].messages.some((m) => m.role === 'user' && String(m.content).startsWith('工具结果：')));
    assert.deepEqual(platform.state.executed, ['list_demands']);
    const deltaText = events.list('delta').map((e) => e.data.text).join('');
    assert.ok(deltaText.includes('共有 1 个需求'));
    assert.equal(events.first('meta').data.planFallbackEnabled, true);
  });

  await runCase('审核与治理助手：版本对比与质量根因新工具可调用并产出对应卡片', async () => {
    platform.state.executed.length = 0;
    const versionChat = await callChat(
      {
        message: '对比下 D-1 的需求版本差异',
        roleCode: 'auditor',
        user: { userId: 'U-AUD', name: '审核员', roles: ['ROLE_AUDITOR'] },
        traceId: 'AT_CHAT_8',
      },
      (_body, idx) => (idx === 0
        ? { toolCalls: [{ name: 'get_demand_version_diff', arguments: { demandId: 'D-1' } }] }
        : { content: '已对比 D-1 的 v1→v2：优先级由 P2 提升为 P1，属需重点核验项。' }),
    );
    assert.equal(versionChat.result.status, 'DONE');
    assert.ok(
      modelServer.state.calls[0].messages[0].content.includes('get_demand_version_diff'),
      '审核者提示词应包含版本对比工具说明',
    );
    const vToolEnd = versionChat.events.events.find((e) => e.event === 'tool' && e.data.phase === 'end');
    assert.equal(vToolEnd.data.ok, true);
    assert.equal(vToolEnd.data.name, 'get_demand_version_diff');
    assert.ok(vToolEnd.data.summary.includes('v1→v2'));
    const vCard = versionChat.events.first('card');
    assert.equal(vCard.data.type, 'version_diff');
    assert.equal(vCard.data.data.demandId, 'D-1');
    assert.equal(vCard.data.data.from.version, 1);
    assert.equal(vCard.data.data.to.version, 2);
    assert.equal(vCard.data.data.riskPoints.length, 1);
    assert.equal(vCard.data.data.fieldDiff.added, 1);
    const vDelta = versionChat.events.list('delta').map((e) => e.data.text).join('');
    assert.ok(vDelta.includes('v1→v2'));

    const rootChat = await callChat(
      {
        message: '分析下最近质量失败的根因',
        roleCode: 'governor',
        user: { userId: 'U-GOV', name: '治理者', roles: ['ROLE_COMPLIANCE'] },
        traceId: 'AT_CHAT_9',
      },
      (_body, idx) => (idx === 0
        ? { toolCalls: [{ name: 'quality_root_cause', arguments: {} }] }
        : { content: '最近 1 个失败批次得分 81 低于阈值 90，建议优先排查异常字段。' }),
    );
    assert.equal(rootChat.result.status, 'DONE');
    assert.ok(
      modelServer.state.calls[0].messages[0].content.includes('quality_root_cause'),
      '治理者提示词应包含质量根因工具说明',
    );
    const rToolEnd = rootChat.events.events.find((e) => e.event === 'tool' && e.data.phase === 'end');
    assert.equal(rToolEnd.data.ok, true);
    assert.equal(rToolEnd.data.name, 'quality_root_cause');
    assert.ok(rToolEnd.data.summary.includes('失败批次 1 个'));
    const rCard = rootChat.events.first('card');
    assert.equal(rCard.data.type, 'quality_root');
    assert.equal(rCard.data.data.failedBatchCount, 1);
    assert.equal(rCard.data.data.batches[0].batchNo, 'B-20261224-01');
    assert.deepEqual(platform.state.executed, ['get_demand_version_diff', 'quality_root_cause']);
  });

  await runCase('审核与需求新工具：审批意见草稿、可行性评估与血缘影响卡片', async () => {
    platform.state.executed.length = 0;
    const approvalChat = await callChat(
      {
        message: '帮我看看 D-1 这个待审需求的审核要点',
        roleCode: 'auditor',
        user: { userId: 'U-AUD', name: '审核员', roles: ['ROLE_AUDITOR'] },
        traceId: 'AT_CHAT_10',
      },
      (_body, idx) => (idx === 0
        ? { toolCalls: [{ name: 'get_approval_detail', arguments: { bizType: 'DEMAND', bizId: 'D-1' } }] }
        : { content: '已核对 D-1 审核要点，风险点 1 个，建议意见见意见草稿。' }),
    );
    assert.equal(approvalChat.result.status, 'DONE');
    assert.ok(
      modelServer.state.calls[0].messages[0].content.includes('opinionDraft'),
      '审核者提示词应包含 opinionDraft 审核意见草稿说明',
    );
    const aToolEnd = approvalChat.events.events.find((e) => e.event === 'tool' && e.data.phase === 'end');
    assert.equal(aToolEnd.data.ok, true);
    assert.equal(aToolEnd.data.name, 'get_approval_detail');
    assert.ok(aToolEnd.data.summary.includes('已生成意见草稿'));
    const aCard = approvalChat.events.first('card');
    assert.equal(aCard.data.type, 'approval_detail');
    assert.equal(aCard.data.data.bizType, 'DEMAND');
    assert.equal(aCard.data.data.subject, '企业人员信息采集');
    assert.ok(aCard.data.data.opinionDraft.includes('经核查'));
    assert.equal(aCard.data.data.riskPoints.length, 1);

    const feasChat = await callChat(
      {
        message: '帮我评估下这个需求是否可行，有没有重复',
        roleCode: 'submitter',
        user: { userId: 'U-SUB', name: '提交者', roles: ['ROLE_SUBMITTER'] },
        traceId: 'AT_CHAT_11',
      },
      (_body, idx) => (idx === 0
        ? {
          toolCalls: [{
            name: 'assess_demand_feasibility',
            arguments: {
              demandName: '企业人员信息采集', authBasis: '业务授权单 2026-001',
              fields: [
                { resultField: 'id', dataType: '整型', isRequired: true },
                { resultField: 'phone', dataType: '字符串' },
              ],
            },
          }],
        }
        : { content: '评估结论：有条件可行（82 分），存在 1 个高相似需求 D-1，建议先确认是否复用。' }),
    );
    assert.equal(feasChat.result.status, 'DONE');
    assert.ok(
      modelServer.state.calls[0].messages[0].content.includes('assess_demand_feasibility'),
      '提交者提示词应包含可行性评估工具说明',
    );
    const fToolEnd = feasChat.events.events.find((e) => e.event === 'tool' && e.data.phase === 'end');
    assert.equal(fToolEnd.data.ok, true);
    assert.ok(fToolEnd.data.summary.includes('有条件可行'));
    assert.ok(fToolEnd.data.summary.includes('相似需求 1 个'));
    const fCard = feasChat.events.first('card');
    assert.equal(fCard.data.type, 'feasibility');
    assert.equal(fCard.data.data.feasibility.level, '有条件可行');
    assert.equal(fCard.data.data.feasibility.score, 82);
    assert.equal(fCard.data.data.duplicateCandidates.length, 1);
    assert.equal(fCard.data.data.duplicateCandidates[0].similarity, 75);
    assert.equal(fCard.data.data.fieldInsights.total, 2);
    const fDelta = feasChat.events.list('delta').map((e) => e.data.text).join('');
    assert.ok(fDelta.includes('有条件可行'));

    const lineageChat = await callChat(
      {
        message: '看下 D-1 需求变更对上下游的影响',
        roleCode: 'governor',
        user: { userId: 'U-GOV', name: '治理者', roles: ['ROLE_COMPLIANCE'] },
        traceId: 'AT_CHAT_12',
      },
      (_body, idx) => (idx === 0
        ? { toolCalls: [{ name: 'get_lineage_impact', arguments: { demandId: 'D-1', field: 'phone', direction: 'both' } }] }
        : { content: '该链路影响 3 个节点、2 个需求，其中 1 个启用中的任务，建议低峰期变更。' }),
    );
    assert.equal(lineageChat.result.status, 'DONE');
    assert.ok(
      modelServer.state.calls[0].messages[0].content.includes('get_lineage_impact'),
      '治理者提示词应包含血缘影响工具说明',
    );
    const lToolEnd = lineageChat.events.events.find((e) => e.event === 'tool' && e.data.phase === 'end');
    assert.equal(lToolEnd.data.ok, true);
    assert.ok(lToolEnd.data.summary.includes('节点 3 个'));
    assert.ok(lToolEnd.data.summary.includes('影响需求 2 个'));
    assert.ok(lToolEnd.data.summary.includes('风险 1 条'));
    const lCard = lineageChat.events.first('card');
    assert.equal(lCard.data.type, 'lineage');
    assert.equal(lCard.data.data.summary.nodeCount, 3);
    assert.equal(lCard.data.data.impactedDemands.length, 2);
    assert.equal(lCard.data.data.impactedJobs[0].jobStatus, '启用');
    assert.equal(lCard.data.data.risks.length, 1);
    assert.deepEqual(platform.state.executed, ['get_approval_detail', 'assess_demand_feasibility', 'get_lineage_impact']);
  });

  await runCase('知识检索与质量规则更新：分类检索卡片 + 高危确认门禁与确认后执行', async () => {
    platform.state.executed.length = 0;
    platform.state.executeRequests.length = 0;
    const kbChat = await callChat(
      {
        message: '查下质量规则和阈值怎么配置',
        roleCode: 'general',
        traceId: 'AT_CHAT_13',
      },
      (_body, idx) => (idx === 0
        ? { toolCalls: [{ name: 'search_knowledge', arguments: { query: '质量规则 阈值', category: '治理' } }] }
        : { content: '质量规则支持字段级类型、动作与权重配置，可通过 update_quality_rule 修改。' }),
    );
    assert.equal(kbChat.result.status, 'DONE');
    const kToolEnd = kbChat.events.events.find((e) => e.event === 'tool' && e.data.phase === 'end');
    assert.equal(kToolEnd.data.ok, true);
    assert.equal(kToolEnd.data.name, 'search_knowledge');
    assert.ok(kToolEnd.data.summary.includes('命中 1 条知识'));
    const kCard = kbChat.events.first('card');
    assert.equal(kCard.data.type, 'knowledge');
    assert.equal(kCard.data.data.category, '治理');
    assert.equal(kCard.data.data.cached, false);
    assert.equal(kCard.data.data.items.length, 1);
    assert.equal(kCard.data.data.items[0].title, '质量规则与阈值');
    assert.ok(
      modelServer.state.calls[1].messages.some((m) => m.role === 'tool' && String(m.content).includes('质量规则与阈值')),
      '知识检索结果应回填给模型',
    );

    const pending = await callChat(
      {
        message: '把 D-1 的 phone 字段质量规则动作改成隔离、权重调到 0.3',
        roleCode: 'governor',
        user: { userId: 'U-GOV', name: '治理者', roles: ['ROLE_COMPLIANCE'] },
        traceId: 'AT_CHAT_14',
      },
      (_body, idx) => (idx === 0
        ? { toolCalls: [{ name: 'update_quality_rule', arguments: { ruleId: 'QR-1', action: '隔离', weight: 0.3 } }] }
        : { content: '已生成确认卡片，请点击「确认执行」后修改质量规则。' }),
    );
    assert.equal(pending.result.status, 'DONE');
    const confirm = pending.events.first('confirm');
    assert.ok(confirm, '更新质量规则属高危操作，必须发出 confirm 事件');
    assert.equal(confirm.data.tool, 'update_quality_rule');
    assert.equal(confirm.data.risk, 'high');
    assert.ok(confirm.data.summary.includes('QR-1'));
    assert.ok(confirm.data.summary.includes('隔离'));
    assert.ok(confirm.data.summary.includes('权重=0.3'));
    const pendingTool = pending.events.events.find((e) => e.event === 'tool' && e.data.pendingConfirm === true);
    assert.ok(pendingTool && pendingTool.data.name === 'update_quality_rule');
    assert.equal(platform.state.executed.includes('update_quality_rule'), false, '未确认不得执行规则更新');
    assert.equal(platform.state.executeRequests.some((r) => r.tool === 'update_quality_rule'), false);
    const toolMsg = modelServer.state.calls[1].messages.find((m) => m.role === 'tool');
    assert.ok(toolMsg && toolMsg.content.includes('REQUIRES_USER_CONFIRMATION'));

    // 模拟 /api/agent/tool-execute：未带确认被拒（40301），确认后带 confirmedByUser=true 才执行
    const deniedRes = await fetch(`${platformUrl}/api/v1/ai-tools/execute`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Agent-Token': TOKEN, 'X-Trace-Id': 'AT_CHAT_14' },
      body: JSON.stringify({
        tool: 'update_quality_rule', args: { ruleId: 'QR-1', action: '隔离', weight: 0.3 },
        traceId: 'AT_CHAT_14', confirmedByUser: false,
      }),
    });
    const denied = await deniedRes.json();
    assert.equal(deniedRes.status, 403);
    assert.equal(denied.code, 40301);
    const okRes = await fetch(`${platformUrl}/api/v1/ai-tools/execute`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Agent-Token': TOKEN, 'X-Trace-Id': 'AT_CHAT_14' },
      body: JSON.stringify({
        tool: 'update_quality_rule', args: { ruleId: 'QR-1', action: '隔离', weight: 0.3 },
        traceId: 'AT_CHAT_14', confirmedByUser: true,
      }),
    });
    const okJson = await okRes.json();
    assert.equal(okJson.code, 0);
    assert.equal(okJson.data.ruleId, 'QR-1');
    assert.equal(okJson.data.action, '隔离');
    assert.equal(okJson.data.weight, 0.3);
    assert.ok(okJson.data.changedFields.includes('action'));
    assert.ok(okJson.data.changedFields.includes('weight'));
    assert.deepEqual(platform.state.executed, ['search_knowledge', 'update_quality_rule']);
  });

  await runCase('摘要注入：payload.summary 作为独立 system 消息注入，原始历史仍保留', async () => {
    const { result } = await callChat(
      {
        message: '继续刚才的话题',
        summary: '较早轮次：用户查看了 D-1 的映射完整度，并确认缺 2 个字段。',
        history: [
          { role: 'user', content: '看下 D-1' },
          { role: 'assistant', content: 'D-1 状态采集中' },
        ],
        traceId: 'AT_CHAT_7',
      },
      () => ({ content: '好的，继续。' }),
    );
    assert.equal(result.status, 'DONE');
    const messages = modelServer.state.calls[0].messages;
    assert.equal(messages[0].role, 'system');
    assert.equal(messages[1].role, 'system');
    assert.ok(messages[1].content.includes('历史会话摘要'));
    assert.ok(messages[1].content.includes('缺 2 个字段'));
    assert.equal(messages[2].content, '看下 D-1');
    assert.equal(messages[messages.length - 1].content, '继续刚才的话题');
  });

  await runCase('SSE 心跳：agent-service /api/agent/chat 长耗时期间输出注释帧且 /health 暴露灰度配置', async () => {
    const probe = http.createServer();
    await new Promise((resolve) => probe.listen(0, '127.0.0.1', resolve));
    const port = probe.address().port;
    await new Promise((resolve) => probe.close(resolve));

    modelServer.reset();
    modelServer.state.delayMs = 1500;
    modelServer.state.responder = () => ({ content: 'pong' });

    const child = spawn(process.execPath, ['src/server.mjs'], {
      cwd: rootDir,
      env: {
        ...process.env,
        AGENT_PORT: String(port),
        AGENT_MODEL_API_KEY: 'test-key',
        AGENT_MODEL_BASE_URL: modelUrl,
        AGENT_MODEL: 'chat-model',
        AGENT_LIGHT_MODEL: 'chat-model',
        AGENT_CHAT_HEARTBEAT_MS: '1000',
        AGENT_PROMPT_GRAY_VERSION: 'p2-heartbeat',
        SDP_PLATFORM_BASE_URL: platformUrl,
        SDP_AGENT_TOKEN: TOKEN,
      },
      stdio: ['ignore', 'pipe', 'pipe'],
    });
    let started = false;
    child.stdout.on('data', (chunk) => {
      if (String(chunk).includes('listening on')) started = true;
    });
    try {
      for (let i = 0; i < 60 && !started; i += 1) {
        // eslint-disable-next-line no-await-in-loop
        await sleep(50);
      }
      assert.ok(started, 'agent-service 子进程应启动成功');

      const healthRes = await fetch(`http://127.0.0.1:${port}/health`);
      const health = await healthRes.json();
      assert.equal(health.code, 0);
      assert.equal(health.data.chatHeartbeatMs, 1000);
      assert.equal(health.data.promptGrayVersion, 'p2-heartbeat');
      assert.equal(health.data.planFallbackEnabled, true);
      assert.equal(health.data.toolCount > 0, true);

      const chatRes = await fetch(`http://127.0.0.1:${port}/api/agent/chat`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ message: 'ping?', roleCode: 'general', user: { userId: 'U-1' } }),
      });
      assert.equal(chatRes.status, 200);
      const text = await chatRes.text();
      assert.ok(text.includes(': ping'), '长耗时流应输出心跳注释帧');
      assert.ok(text.includes('event: done'));
      const deltaText = text.split('\n')
        .filter((line) => line.startsWith('data: '))
        .map((line) => {
          try {
            return JSON.parse(line.slice(6));
          } catch {
            return null;
          }
        })
        .filter((d) => d && typeof d.text === 'string')
        .map((d) => d.text)
        .join('');
      assert.ok(deltaText.includes('pong'), `流式回答应包含 pong，实际：${deltaText}`);
    } finally {
      child.kill('SIGTERM');
      await sleep(100);
    }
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
  console.error('对话 golden set 运行异常：', err);
  process.exit(1);
});
