import http from 'node:http';
import assert from 'node:assert/strict';
import { createHarness } from '../src/harness/plugin.mjs';
import { runScriptRewrite } from '../src/agents/scriptRewrite.mjs';

/**
 * 迭代四 M4.1 批次二：AI 改稿（script-rewrite）离线 golden set。
 * 覆盖：参数校验、模型改稿、局部修改保留原片段、语言透传、JSON 纠错重试、
 * 主模型失败切轻量模型、模型全失败降级原文、模型未配置降级、无变更判定、只返回建议不落库。
 * 运行：npm run test:rewrite
 */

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

const REWRITE_KEYS = [
  'changeNote', 'changed', 'degraded', 'degradedReason', 'instruction', 'language',
  'model', 'originalContent', 'proposedContent', 'scriptId', 'tokens',
];

function createMockModelServer() {
  const state = {
    calls: [],
    invalidOnce: false,
    emptyAlways: false,
    failMain: false,
    failAll: false,
    unchanged: false,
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
    const skill = system.includes('脚本改稿') ? 'script-rewrite' : 'unknown';
    const callNo = state.calls.length + 1;
    state.calls.push({ skill, model: body.model, callNo, payload });

    if (skill === 'script-rewrite' && state.failAll) {
      return sendJson(res, 400, { error: { message: 'rewrite model disabled' } });
    }
    if (skill === 'script-rewrite' && state.failMain && body.model === 'deepseek-chat') {
      return sendJson(res, 503, { error: { message: 'main model overloaded' } });
    }

    let content;
    if (skill === 'script-rewrite' && state.invalidOnce) {
      state.invalidOnce = false;
      content = '{not-valid-json';
    } else if (skill === 'script-rewrite' && state.emptyAlways) {
      content = JSON.stringify({ content: '   ', changeNote: '空内容' });
    } else if (skill === 'script-rewrite' && state.unchanged) {
      content = JSON.stringify({ content: payload.content, changeNote: '无需修改' });
    } else if (skill === 'script-rewrite') {
      const lang = payload.language === 'javascript' ? 'javascript' : 'python';
      const marker = lang === 'javascript'
        ? `// AI 改稿: ${payload.instruction}`
        : `# AI 改稿: ${payload.instruction}`;
      content = JSON.stringify({
        content: `${payload.content}\n${marker}\n`,
        changeNote: `按指令局部修改：${payload.instruction}`,
      });
    } else {
      content = JSON.stringify({});
    }
    return sendJson(res, 200, {
      id: `mock-${callNo}`,
      model: `${body.model}-mock`,
      choices: [{ index: 0, message: { role: 'assistant', content }, finish_reason: 'stop' }],
      usage: { prompt_tokens: 60, completion_tokens: 30, total_tokens: 90 },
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

const SERIAL = [
  '# 采集脚本',
  'import json',
  'import os',
  '',
  'params = json.loads(os.environ.get("SDP_PARAMS", "{}") or "{}")',
  'rows = [{ "orderId": "A1" }]',
  'print(json.dumps(rows, ensure_ascii=False))',
].join('\n');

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
  const modelServer = createMockModelServer();
  const modelUrl = await modelServer.start();
  const disabledHarness = createHarness({ modelApiKey: '' });
  const modelHarness = () => createHarness({
    modelApiKey: 'test-key', modelBaseUrl: modelUrl, model: 'deepseek-chat',
    lightModel: 'deepseek-light', modelMaxRetries: 1, modelTimeoutMs: 3000,
  });
  const reset = () => {
    modelServer.state.calls.length = 0;
    modelServer.state.invalidOnce = false;
    modelServer.state.emptyAlways = false;
    modelServer.state.failMain = false;
    modelServer.state.failAll = false;
    modelServer.state.unchanged = false;
  };

  console.log('AI 改稿（script-rewrite）golden set（离线 mock 模型）');

  await runCase('参数校验：空指令返回 40001', async () => {
    reset();
    await assert.rejects(
      () => runScriptRewrite({ instruction: '   ', content: SERIAL, language: 'python', harness: modelHarness() }),
      (err) => err.code === 40001 && err.httpStatus === 400,
    );
    assert.equal(modelServer.state.calls.length, 0);
  });

  await runCase('参数校验：空内容返回 40001', async () => {
    reset();
    await assert.rejects(
      () => runScriptRewrite({ instruction: '加超时', content: '   ', language: 'python', harness: modelHarness() }),
      (err) => err.code === 40001,
    );
    assert.equal(modelServer.state.calls.length, 0);
  });

  await runCase('参数校验：不支持的 language 返回 40001', async () => {
    reset();
    await assert.rejects(
      () => runScriptRewrite({ instruction: '加超时', content: SERIAL, language: 'java', harness: modelHarness() }),
      (err) => err.code === 40001,
    );
    assert.equal(modelServer.state.calls.length, 0);
  });

  await runCase('参数校验：content 超过 30000 字符返回 40001', async () => {
    reset();
    await assert.rejects(
      () => runScriptRewrite({ instruction: '加超时', content: 'x'.repeat(30001), language: 'python', harness: modelHarness() }),
      (err) => err.code === 40001,
    );
    assert.equal(modelServer.state.calls.length, 0);
  });

  await runCase('模型未配置：降级返回原文且不发起模型调用', async () => {
    reset();
    const out = await runScriptRewrite({ instruction: '加超时', content: SERIAL, language: 'python', scriptId: 'SC1', harness: disabledHarness });
    assert.equal(modelServer.state.calls.length, 0);
    assert.equal(out.degraded, true);
    assert.equal(out.changed, false);
    assert.equal(out.proposedContent, SERIAL);
    assert.equal(out.originalContent, SERIAL);
    assert.ok(out.degradedReason.includes('model-error'));
    assert.equal(out.model, 'template-fallback');
  });

  await runCase('模型改稿：返回建议稿/变更说明并透传 scriptId/language/instruction/content', async () => {
    reset();
    const out = await runScriptRewrite({ instruction: '末尾追加上限过滤', content: SERIAL, language: 'python', scriptId: 'SC_A', harness: modelHarness() });
    assert.equal(out.degraded, false);
    assert.equal(out.changed, true);
    assert.equal(out.degradedReason, null);
    assert.equal(out.scriptId, 'SC_A');
    assert.equal(out.language, 'python');
    assert.equal(out.instruction, '末尾追加上限过滤');
    assert.equal(out.model, 'deepseek-chat-mock');
    assert.ok(out.tokens > 0);
    assert.equal(out.originalContent, SERIAL);
    assert.ok(out.proposedContent.startsWith(SERIAL));
    assert.ok(out.changeNote.includes('末尾追加上限过滤'));
    const call = modelServer.state.calls[0];
    assert.equal(call.skill, 'script-rewrite');
    assert.equal(call.payload.scriptId, 'SC_A');
    assert.equal(call.payload.language, 'python');
    assert.equal(call.payload.instruction, '末尾追加上限过滤');
    assert.equal(call.payload.content, SERIAL);
  });

  await runCase('局部修改：建议稿保留原文全部行，仅新增目标行', async () => {
    reset();
    const out = await runScriptRewrite({ instruction: '记录开始时间与耗时', content: SERIAL, language: 'python', scriptId: 'SC_B', harness: modelHarness() });
    const originalLines = SERIAL.split('\n');
    const proposedLines = out.proposedContent.split('\n');
    for (const line of originalLines) {
      assert.ok(proposedLines.includes(line), `建议稿缺原文行：${line}`);
    }
    assert.equal(proposedLines.length, originalLines.length + 1);
    assert.equal(proposedLines[proposedLines.length - 1], '# AI 改稿: 记录开始时间与耗时');
    assert.equal(out.originalContent, SERIAL, '原文不得被就地修改');
  });

  await runCase('JavaScript 脚本改稿：语言透传并返回 javascript 建议', async () => {
    reset();
    const js = "import { readFileSync } from 'node:fs';\nconst rows = [{ id: 1 }];\nconsole.log(JSON.stringify(rows));\n";
    const out = await runScriptRewrite({ instruction: '输出增加 warnings 字段', content: js, language: 'javascript', scriptId: 'SC_JS', harness: modelHarness() });
    assert.equal(out.language, 'javascript');
    assert.equal(out.degraded, false);
    assert.ok(out.proposedContent.includes("// AI 改稿: 输出增加 warnings 字段"));
    assert.equal(modelServer.state.calls[0].payload.language, 'javascript');
  });

  await runCase('JSON 校验失败：带纠错提示重试 1 次后成功', async () => {
    reset();
    modelServer.state.invalidOnce = true;
    const out = await runScriptRewrite({ instruction: '加超时', content: SERIAL, language: 'python', scriptId: 'SC_C', harness: modelHarness() });
    assert.equal(out.degraded, false);
    assert.equal(out.changed, true);
    assert.equal(modelServer.state.calls.length, 2);
    assert.equal(modelServer.state.calls[0].payload.content, SERIAL);
  });

  await runCase('三级降级：主模型 503 自动切轻量模型成功', async () => {
    reset();
    modelServer.state.failMain = true;
    const out = await runScriptRewrite({ instruction: '加超时', content: SERIAL, language: 'python', scriptId: 'SC_D', harness: modelHarness() });
    assert.equal(out.degraded, false);
    assert.equal(out.model, 'deepseek-light-mock');
    const models = modelServer.state.calls.map((c) => c.model);
    assert.equal(models[0], 'deepseek-chat');
    assert.equal(models[models.length - 1], 'deepseek-light');
    assert.ok(models.slice(0, -1).every((m) => m === 'deepseek-chat'));
  });

  await runCase('模型全失败：降级返回原文（changed=false, degraded=true）', async () => {
    reset();
    modelServer.state.failAll = true;
    const out = await runScriptRewrite({ instruction: '加超时', content: SERIAL, language: 'python', scriptId: 'SC_E', harness: modelHarness() });
    assert.equal(out.degraded, true);
    assert.equal(out.changed, false);
    assert.equal(out.proposedContent, SERIAL);
    assert.equal(out.originalContent, SERIAL);
    assert.equal(out.model, 'template-fallback');
    assert.ok(out.degradedReason.includes('调用失败'));
  });

  await runCase('模型持续输出空白内容：校验重试后切轻量模型仍失败则降级原文', async () => {
    reset();
    modelServer.state.emptyAlways = true;
    const out = await runScriptRewrite({ instruction: '加超时', content: SERIAL, language: 'python', scriptId: 'SC_F', harness: modelHarness() });
    assert.equal(out.degraded, true);
    assert.equal(out.proposedContent, SERIAL);
    assert.equal(modelServer.state.calls.length, 4);
    assert.ok(out.degradedReason.includes('content 必须为非空字符串'));
  });

  await runCase('模型判定无需修改：changed=false 且 degraded=false', async () => {
    reset();
    modelServer.state.unchanged = true;
    const out = await runScriptRewrite({ instruction: '保持原样', content: SERIAL, language: 'python', scriptId: 'SC_G', harness: modelHarness() });
    assert.equal(out.degraded, false);
    assert.equal(out.changed, false);
    assert.equal(out.proposedContent, SERIAL);
    assert.equal(out.changeNote, '无需修改');
  });

  await runCase('契约：仅返回改稿建议（不落库/不保存/不执行/不提交审批）', async () => {
    reset();
    const out = await runScriptRewrite({ instruction: '加超时', content: SERIAL, language: 'python', scriptId: 'SC_H', harness: modelHarness() });
    assert.deepEqual(Object.keys(out).sort(), REWRITE_KEYS);
    assert.equal(out.originalContent, SERIAL);
    assert.equal(typeof out.proposedContent, 'string');
    assert.equal('saved' in out, false);
    assert.equal('executed' in out, false);
    assert.equal('version' in out, false);
  });

  await modelServer.close();

  const failed = results.filter((r) => !r.ok);
  console.log(`\n结果：${results.length - failed.length}/${results.length} 通过`);
  if (failed.length > 0) {
    process.exitCode = 1;
  }
}

main().catch((err) => {
  console.error('rewrite golden set 运行异常：', err);
  process.exit(1);
});
