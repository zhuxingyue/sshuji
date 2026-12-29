import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import crypto from 'node:crypto';
import http from 'node:http';
import { createSandboxServer } from '../src/server.mjs';

const TOKEN = 'test-token';
const TERMINAL = ['SUCCEEDED', 'FAILED', 'TIMEOUT', 'CANCELLED'];

let sbx;

async function startSandbox() {
  const dataDir = fs.mkdtempSync(path.join(os.tmpdir(), 'sdp-sbx-test-'));
  const { server, runner } = createSandboxServer({
    port: 0,
    host: '127.0.0.1',
    token: TOKEN,
    dataDir,
    maxConcurrent: 2,
    cleanupIntervalMs: 60 * 60 * 1000
  });
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const base = `http://127.0.0.1:${server.address().port}`;

  const api = async (method, p, body, withToken = true) => {
    const headers = {};
    if (withToken) headers['x-sandbox-token'] = TOKEN;
    if (body !== undefined) headers['Content-Type'] = 'application/json';
    const res = await fetch(base + p, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body)
    });
    const text = await res.text();
    let json = null;
    try {
      json = JSON.parse(text);
    } catch {
      // 非 JSON 响应（如 artifact）
    }
    return { status: res.status, json, text };
  };

  const waitTask = async (taskId, timeoutMs = 20000) => {
    const deadline = Date.now() + timeoutMs;
    for (;;) {
      const r = await api('GET', `/api/v1/sandbox/tasks/${taskId}`);
      if (r.json && TERMINAL.includes(r.json.status)) return r.json;
      if (Date.now() > deadline) throw new Error(`等待任务结束超时：${taskId} ${r.json && r.json.status}`);
      await new Promise((resolve) => setTimeout(resolve, 100));
    }
  };

  const run = async (body, timeoutMs) => {
    const submitted = await api('POST', '/api/v1/sandbox/tasks', body);
    if (submitted.status !== 202) return { submitted };
    const task = await waitTask(submitted.json.taskId, timeoutMs);
    const result = await api('GET', `/api/v1/sandbox/tasks/${submitted.json.taskId}/result`);
    return { submitted, task, result };
  };

  const stop = () =>
    new Promise((resolve) => {
      runner.shutdown();
      server.close(() => {
        fs.rmSync(dataDir, { recursive: true, force: true });
        resolve();
      });
    });

  return { base, api, run, waitTask, stop, runner, server, dataDir };
}

function credentialPayload(overrides = {}) {
  return {
    leaseId: `clease_${crypto.randomBytes(8).toString('hex')}`,
    credentialId: 'CRD202601010001',
    authType: 'API_KEY',
    fields: { in: 'header', name: 'X-Api-Key', value: 'sk-live-super-secret-value' },
    secretKeys: ['value'],
    scope: 'SCRIPT_TEST',
    expiresAt: new Date(Date.now() + 60000).toISOString(),
    ...overrides
  };
}

function startLocalHttpServer() {
  return new Promise((resolve) => {
    const server = http.createServer((req, res) => {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end('{"ok":true}');
    });
    server.listen(0, '127.0.0.1', () => {
      resolve({
        port: server.address().port,
        close: () => new Promise((done) => server.close(() => done()))
      });
    });
  });
}

test.before(async () => {
  sbx = await startSandbox();
});

test.after(async () => {
  if (sbx) await sbx.stop();
});

test('health 无需令牌且报告双运行时可用', async () => {
  const r = await sbx.api('GET', '/health', undefined, false);
  assert.equal(r.status, 200);
  assert.equal(r.json.status, 'ok');
  assert.equal(r.json.tokenRequired, true);
  assert.equal(r.json.runtimes.python, true);
  assert.equal(r.json.runtimes.node, true);
});

test('业务接口校验 X-Sandbox-Token', async () => {
  const r = await sbx.api('GET', '/api/v1/sandbox/tasks', undefined, false);
  assert.equal(r.status, 401);
  assert.equal(r.json.code, 'UNAUTHORIZED');
  const ok = await sbx.api('GET', '/api/v1/sandbox/tasks');
  assert.equal(ok.status, 200);
});

test('python 试运行：参数/输入行透传、stdout 末行 JSON、内联 rows', async () => {
  const script = [
    "import json, os",
    "params = json.loads(os.environ.get('SDP_PARAMS', '{}'))",
    "with open(os.environ['SDP_INPUT_FILE'], 'r', encoding='utf-8') as f:",
    "    data = json.load(f)",
    "rows = [{'id': r.get('id'), 'tag': params.get('tag', 'x')} for r in data.get('inputRows', [])]",
    "print('debug line should be ignored')",
    "print(json.dumps({'rows': rows, 'watermarkHint': '2026-01-01T00:00:00Z', 'warnings': ['样例告警']}, ensure_ascii=False))"
  ].join('\n');
  const { submitted, task, result } = await sbx.run({
    runtime: 'python',
    mode: 'dry_run',
    script,
    params: { tag: 'v1' },
    inputRows: [{ id: 1 }, { id: 2 }]
  });
  assert.equal(submitted.status, 202);
  assert.equal(task.status, 'SUCCEEDED');
  assert.equal(result.status, 200);
  assert.equal(result.json.rowCount, 2);
  assert.deepEqual(result.json.rows, [
    { id: 1, tag: 'v1' },
    { id: 2, tag: 'v1' }
  ]);
  assert.equal(result.json.watermarkHint, '2026-01-01T00:00:00Z');
  assert.ok(result.json.warnings.includes('样例告警'));
  assert.deepEqual(result.json.schema, [
    { name: 'id', type: 'number' },
    { name: 'tag', type: 'string' }
  ]);
});

test('node 试运行：结果解析 + 文件系统权限仅限工作目录', async () => {
  const script = [
    "const fs = require('fs');",
    'const input = JSON.parse(fs.readFileSync(process.env.SDP_INPUT_FILE, "utf8"));',
    'let leaked = true;',
    'try { fs.readFileSync("/etc/hosts", "utf8"); } catch (e) { leaked = false; }',
    'const rows = (input.inputRows && input.inputRows.length ? input.inputRows : [{ id: 9 }]).map((r) => ({ id: r.id, leaked }));',
    'console.log("node debug");',
    'console.log(JSON.stringify({ rows }));'
  ].join('\n');
  const { task, result } = await sbx.run({
    runtime: 'node',
    mode: 'dry_run',
    script,
    inputRows: [{ id: 7 }]
  });
  assert.equal(task.status, 'SUCCEEDED');
  assert.deepEqual(result.json.rows, [{ id: 7, leaked: false }]);
});

test('静态准入：os.system / import socket / 非白名单依赖 被 422 拒绝', async () => {
  const r1 = await sbx.api('POST', '/api/v1/sandbox/tasks', {
    runtime: 'python',
    script: 'import os\nprint(os.system("ls"))'
  });
  assert.equal(r1.status, 422);
  assert.equal(r1.json.code, 'STATIC_CHECK_FAILED');
  assert.ok(r1.json.findings.some((f) => f.code === 'PY-DANGER-001' && f.line === 2));

  const r2 = await sbx.api('POST', '/api/v1/sandbox/tasks', {
    runtime: 'python',
    script: 'import socket\nprint("[]")'
  });
  assert.equal(r2.status, 422);
  assert.ok(r2.json.findings.some((f) => f.code === 'PY-DANGER-007'));

  const r3 = await sbx.api('POST', '/api/v1/sandbox/tasks', {
    runtime: 'node',
    script: 'console.log(JSON.stringify([]));',
    dependencyManifest: ['evil-pkg']
  });
  assert.equal(r3.status, 422);
  assert.ok(r3.json.findings.some((f) => f.code === 'DEP-001'));

  const r4 = await sbx.api('POST', '/api/v1/sandbox/tasks', {
    runtime: 'python',
    script: 'import urllib.request\nurllib.request.urlopen("https://example.com")\nprint("[]")'
  });
  assert.equal(r4.status, 422);
  assert.ok(r4.json.findings.some((f) => f.code === 'NET-001'));
});

test('参数校验：非法 runtime / 空脚本 返回 400', async () => {
  const r = await sbx.api('POST', '/api/v1/sandbox/tasks', { runtime: 'ruby', script: '' });
  assert.equal(r.status, 400);
  assert.equal(r.json.code, 'BAD_REQUEST');
});

test('运行期防护：python 动态拼接域名访问被拦截（POLICY_VIOLATION）', async () => {
  const script = [
    'import json, urllib.request',
    "host = 'example' + '.com'",
    'try:',
    "    urllib.request.urlopen('http://' + host, timeout=2)",
    'except Exception:',
    '    pass',
    "print(json.dumps([]))"
  ].join('\n');
  const { task, result } = await sbx.run({ runtime: 'python', script });
  assert.equal(task.status, 'FAILED');
  assert.equal(result.json.errorCode, 'POLICY_VIOLATION');
});

test('运行期防护：node 动态 require 网络模块连接被拦截（POLICY_VIOLATION）', async () => {
  const script = [
    "const m = require('n' + 'et');",
    'try {',
    "  const s = m.connect(80, 'example.com');",
    "  s.on('error', () => {});",
    '} catch (e) {',
    '  // 已被防护拦截',
    '}',
    'console.log(JSON.stringify([]));'
  ].join('\n');
  const { task, result } = await sbx.run({ runtime: 'node', script });
  assert.equal(task.status, 'FAILED');
  assert.equal(result.json.errorCode, 'POLICY_VIOLATION');
});

test('运行期防护：白名单域名解析出的 IP 允许连接（python）', async () => {
  const local = await startLocalHttpServer();
  try {
    const script = [
      'import json, os, urllib.request',
      "params = json.loads(os.environ.get('SDP_PARAMS', '{}'))",
      "url = 'http' + '://' + 'local' + 'host' + ':' + str(params.get('port')) + '/'",
      'with urllib.request.urlopen(url, timeout=3) as resp:',
      "    body = resp.read().decode('utf-8')",
      "print(json.dumps({'rows': [{'body': body}]}))"
    ].join('\n');
    const { task, result } = await sbx.run({
      runtime: 'python',
      mode: 'dry_run',
      script,
      params: { port: local.port },
      networkWhitelist: ['localhost']
    });
    assert.equal(task.status, 'SUCCEEDED');
    assert.deepEqual(result.json.rows, [{ body: '{"ok":true}' }]);
  } finally {
    await local.close();
  }
});

test('运行期防护：白名单域名解析出的 IP 允许连接（node）', async () => {
  const local = await startLocalHttpServer();
  try {
    const script = [
      "const dns = require('d' + 'ns');",
      "const net = require('n' + 'et');",
      "const params = JSON.parse(process.env.SDP_PARAMS || '{}');",
      "dns.lookup('localhost', { family: 4 }, (err, address) => {",
      "  if (err) { console.log(JSON.stringify({ rows: [], warnings: ['dns:' + err.message] })); return; }",
      '  const s = net.connect(params.port, address, () => {',
      '    s.end();',
      '    console.log(JSON.stringify({ rows: [{ address }] }));',
      '  });',
      "  s.on('error', (e) => { console.log(JSON.stringify({ rows: [], warnings: ['conn:' + e.code] })); });",
      '});'
    ].join('\n');
    const { task, result } = await sbx.run({
      runtime: 'node',
      mode: 'dry_run',
      script,
      params: { port: local.port },
      networkWhitelist: ['localhost']
    });
    assert.equal(task.status, 'SUCCEEDED');
    assert.equal(result.json.rows.length, 1);
    assert.equal(result.json.rows[0].address, '127.0.0.1');
  } finally {
    await local.close();
  }
});

test('超时任务返回 TIMEOUT', async () => {
  const script = "import time\ntime.sleep(5)\nprint('[]')";
  const { task, result } = await sbx.run({ runtime: 'python', script, timeoutMs: 800 });
  assert.equal(task.status, 'TIMEOUT');
  assert.equal(result.json.errorCode, 'TIMEOUT');
});

test('运行中任务可取消，返回 CANCELLED', async () => {
  const script = "import time\ntime.sleep(15)\nprint('[]')";
  const submitted = await sbx.api('POST', '/api/v1/sandbox/tasks', {
    runtime: 'python',
    script,
    timeoutMs: 30000
  });
  assert.equal(submitted.status, 202);
  const taskId = submitted.json.taskId;
  const deadline = Date.now() + 5000;
  for (;;) {
    const s = await sbx.api('GET', `/api/v1/sandbox/tasks/${taskId}`);
    if (s.json.status === 'RUNNING') break;
    if (Date.now() > deadline) throw new Error('任务未进入 RUNNING');
    await new Promise((resolve) => setTimeout(resolve, 50));
  }
  const cancelled = await sbx.api('POST', `/api/v1/sandbox/tasks/${taskId}/cancel`);
  assert.equal(cancelled.status, 200);
  const finalTask = await sbx.waitTask(taskId, 5000);
  assert.equal(finalTask.status, 'CANCELLED');
});

test('超过内联上限时落盘 artifact（JSONL + sha256 + 预览 20 行）', async () => {
  const script = [
    'import json',
    "rows = [{'i': i, 'v': 'x' * 8} for i in range(300)]",
    "print(json.dumps({'rows': rows}))"
  ].join('\n');
  const { task, result } = await sbx.run({ runtime: 'python', script, mode: 'dry_run' });
  assert.equal(task.status, 'SUCCEEDED');
  assert.equal(result.json.rowCount, 300);
  assert.equal(result.json.rows, undefined);
  assert.equal(result.json.previewRows.length, 20);
  const artifact = result.json.artifact;
  assert.ok(artifact);
  assert.equal(artifact.rowCount, 300);
  assert.equal(artifact.type, 'jsonl');
  assert.ok(artifact.ttlHours > 0);
  const downloaded = await sbx.api('GET', artifact.downloadUrl);
  assert.equal(downloaded.status, 200);
  assert.equal(downloaded.text.trim().split('\n').length, 300);
  const digest = crypto.createHash('sha256').update(downloaded.text, 'utf8').digest('hex');
  assert.equal(digest, artifact.sha256);
});

test('脚本输出非法 JSON 返回 OUTPUT_INVALID', async () => {
  const { task, result } = await sbx.run({
    runtime: 'python',
    script: "print('not a json line')"
  });
  assert.equal(task.status, 'FAILED');
  assert.equal(result.json.errorCode, 'OUTPUT_INVALID');
});

test('不存在的任务与非法 taskId 返回 404 / 400', async () => {
  const r1 = await sbx.api('GET', '/api/v1/sandbox/tasks/sbx_notexist');
  assert.equal(r1.status, 404);
  const r2 = await sbx.api('GET', '/api/v1/sandbox/tasks/..%2Fetc');
  assert.equal(r2.status, 400);
  const list = await sbx.api('GET', '/api/v1/sandbox/tasks?limit=5');
  assert.equal(list.status, 200);
  assert.ok(Array.isArray(list.json.items));
});

test('health 报告凭据保险箱能力', async () => {
  const r = await sbx.api('GET', '/health', undefined, false);
  assert.equal(r.status, 200);
  assert.equal(r.json.credentialVault.enabled, true);
  assert.equal(r.json.credentialVault.injection, 'readonly-file');
  assert.equal(r.json.credentialVault.mask, '******');
  assert.ok(r.json.credentialVault.maxTtlMs > 0);
});

test('凭据注入：只读文件 + 元数据环境变量，结果/任务记录/工作目录均无明文', async () => {
  const credential = credentialPayload();
  const secret = credential.fields.value;
  const script = [
    'import json, os, stat',
    "cred = json.load(open(os.environ['SDP_CREDENTIAL_FILE'], 'r', encoding='utf-8'))",
    "secret = cred['fields']['value']",
    'mode = oct(stat.S_IMODE(os.stat(os.environ["SDP_CREDENTIAL_FILE"]).st_mode))',
    'env_leak = any(secret in str(v) for v in os.environ.values())',
    "print('debug leak: ' + secret)",
    "print(json.dumps({'rows': [{'mode': mode, 'envLeak': env_leak,",
    "  'authType': os.environ.get('SDP_CREDENTIAL_AUTH_TYPE'),",
    "  'ref': os.environ.get('SDP_CREDENTIAL_REF'),",
    "  'in': cred['fields']['in'], 'auth': secret}]}))"
  ].join('\n');
  const { submitted, task, result } = await sbx.run({
    runtime: 'python',
    mode: 'dry_run',
    script,
    credential
  });
  assert.equal(submitted.status, 202);
  assert.equal(submitted.json.credentialInjected, true);
  assert.equal(task.status, 'SUCCEEDED');
  const row = result.json.rows[0];
  assert.equal(row.mode, '0o400');
  assert.equal(row.envLeak, false);
  assert.equal(row.authType, 'API_KEY');
  assert.equal(row.ref, credential.credentialId);
  assert.equal(row.in, 'header');
  assert.equal(row.auth, '******');

  const taskId = submitted.json.taskId;
  const detail = await sbx.api('GET', `/api/v1/sandbox/tasks/${taskId}`);
  assert.ok(detail.json.credential);
  assert.ok(detail.json.credential.revokedAt, '任务结束应标记凭据已回收');
  assert.equal(detail.json.credential.leaseId, credential.leaseId);
  assert.deepEqual(detail.json.credential.secretKeys, ['value']);
  assert.ok(!JSON.stringify(detail.json).includes(secret));

  const taskFile = path.join(sbx.dataDir, 'tasks', `${taskId}.json`);
  assert.ok(!fs.readFileSync(taskFile, 'utf8').includes(secret), '任务记录不得落明文');
  assert.equal(fs.existsSync(path.join(sbx.dataDir, 'work', taskId)), false, '工作目录应已清理');
});

test('凭据脱敏：失败任务的 stdout / stderr / error 均无明文', async () => {
  const credential = credentialPayload();
  const secret = credential.fields.value;
  const script = [
    'import json, os, sys',
    "cred = json.load(open(os.environ['SDP_CREDENTIAL_FILE'], 'r', encoding='utf-8'))",
    "secret = cred['fields']['value']",
    "print('stdout leak: ' + secret)",
    "sys.stderr.write('stderr leak: ' + secret + '\\n')",
    'sys.exit(3)'
  ].join('\n');
  const { task, result } = await sbx.run({ runtime: 'python', mode: 'dry_run', script, credential });
  assert.equal(task.status, 'FAILED');
  assert.equal(result.json.errorCode, 'SCRIPT_ERROR');
  const dump = JSON.stringify(result.json);
  assert.ok(!dump.includes(secret));
  assert.ok(result.json.logs.stdout.includes('******'));
  assert.ok(result.json.logs.stderr.includes('******'));
  assert.ok(String(result.json.error).includes('******'));
});

test('凭据脱敏：BASIC base64 派生值、预览行与 artifact JSONL 全量脱敏', async () => {
  const credential = credentialPayload({
    authType: 'BASIC',
    fields: { username: 'sdp_user', password: 'P@ssw0rd-2026' },
    secretKeys: ['password']
  });
  const basic = Buffer.from('sdp_user:P@ssw0rd-2026', 'utf8').toString('base64');
  const script = [
    'import json, os, base64',
    "cred = json.load(open(os.environ['SDP_CREDENTIAL_FILE'], 'r', encoding='utf-8'))",
    "f = cred['fields']",
    "token = base64.b64encode((f['username'] + ':' + f['password']).encode('utf-8')).decode('ascii')",
    "rows = [{'i': i, 'user': f['username'], 'token': token, 'pwd': f['password']} for i in range(300)]",
    "print(json.dumps({'rows': rows}))"
  ].join('\n');
  const { task, result } = await sbx.run({ runtime: 'python', mode: 'dry_run', script, credential });
  assert.equal(task.status, 'SUCCEEDED');
  assert.equal(result.json.rowCount, 300);
  assert.equal(result.json.previewRows[0].user, 'sdp_user');
  assert.equal(result.json.previewRows[0].pwd, '******');
  assert.equal(result.json.previewRows[0].token, '******');
  const downloaded = await sbx.api('GET', result.json.artifact.downloadUrl);
  assert.equal(downloaded.status, 200);
  assert.ok(!downloaded.text.includes('P@ssw0rd-2026'));
  assert.ok(!downloaded.text.includes(basic));
  assert.ok(downloaded.text.includes('******'));
});

test('凭据校验：过期 / 超 TTL / 未声明字段 被 400 拒绝', async () => {
  const base = { runtime: 'python', script: "print('[]')" };
  const expired = await sbx.api('POST', '/api/v1/sandbox/tasks', {
    ...base,
    credential: credentialPayload({ expiresAt: new Date(Date.now() - 1000).toISOString() })
  });
  assert.equal(expired.status, 400);
  assert.equal(expired.json.code, 'CREDENTIAL_EXPIRED');

  const tooLong = await sbx.api('POST', '/api/v1/sandbox/tasks', {
    ...base,
    credential: credentialPayload({ expiresAt: new Date(Date.now() + 10 * 60 * 1000).toISOString() })
  });
  assert.equal(tooLong.status, 400);
  assert.equal(tooLong.json.code, 'CREDENTIAL_TTL_EXCEEDED');

  const badKeys = await sbx.api('POST', '/api/v1/sandbox/tasks', {
    ...base,
    credential: credentialPayload({ secretKeys: ['password'] })
  });
  assert.equal(badKeys.status, 400);
  assert.equal(badKeys.json.code, 'CREDENTIAL_REJECTED');
});

test('凭据租约到期即终止执行（CREDENTIAL_EXPIRED）', async () => {
  const credential = credentialPayload({ expiresAt: new Date(Date.now() + 1500).toISOString() });
  const { task, result } = await sbx.run(
    { runtime: 'python', script: "import time\ntime.sleep(10)\nprint('[]')", timeoutMs: 20000, credential },
    20000
  );
  assert.equal(task.status, 'FAILED');
  assert.equal(result.json.errorCode, 'CREDENTIAL_EXPIRED');
});
