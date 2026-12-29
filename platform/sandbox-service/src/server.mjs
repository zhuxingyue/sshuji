import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { config as defaultConfig } from './config.mjs';
import { SandboxRunner } from './runner.mjs';
import { CREDENTIAL_MASK } from './credential.mjs';

const TASK_ID_RE = /^sbx_[a-z0-9]+$/;
const MAX_BODY_BYTES = 8 * 1024 * 1024;

function sendJson(res, status, payload, extraHeaders = {}) {
  const body = JSON.stringify(payload);
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Content-Length': Buffer.byteLength(body),
    ...extraHeaders
  });
  res.end(body);
}

function readBody(req, limit) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let size = 0;
    let overflow = false;
    req.on('data', (chunk) => {
      if (overflow) return;
      size += chunk.length;
      if (size > limit) {
        overflow = true;
        reject(Object.assign(new Error('请求体超过上限'), { status: 413 }));
        req.resume();
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => {
      if (overflow) return;
      const raw = Buffer.concat(chunks).toString('utf8');
      if (!raw.trim()) {
        resolve({});
        return;
      }
      try {
        resolve(JSON.parse(raw));
      } catch {
        reject(Object.assign(new Error('请求体不是合法 JSON'), { status: 400 }));
      }
    });
    req.on('error', (err) => reject(err));
  });
}

function runtimeAvailable(bin, args) {
  try {
    const r = spawnSync(bin, args, { timeout: 3000, stdio: 'ignore' });
    return r.status === 0;
  } catch {
    return false;
  }
}

/**
 * 创建沙箱 HTTP 服务（便于测试时注入临时目录 / 端口 0）。
 */
export function createSandboxServer(overrides = {}) {
  const cfg = { ...defaultConfig, ...overrides };
  const runner = new SandboxRunner(cfg);
  const guardPython = fs.existsSync(path.join(cfg.guardDir, 'python_guard', 'sitecustomize.py'));
  const guardNode = fs.existsSync(path.join(cfg.guardDir, 'node_guard.cjs'));

  const requireToken = (req) => {
    if (!cfg.token) return true;
    const got = String(req.headers['x-sandbox-token'] || '');
    return got === cfg.token;
  };

  const handler = async (req, res) => {
    const url = new URL(req.url || '/', 'http://sandbox.local');
    const pathname = url.pathname;
    const method = (req.method || 'GET').toUpperCase();

    if (pathname === '/health' && method === 'GET') {
      sendJson(res, 200, {
        status: 'ok',
        service: 'sandbox-service',
        version: '1.0.0',
        tokenRequired: Boolean(cfg.token),
        runtimes: {
          python: guardPython && runtimeAvailable(cfg.pythonBin, ['--version']),
          node: guardNode && runtimeAvailable(cfg.nodeBin, ['--version'])
        },
        credentialVault: {
          enabled: true,
          maxTtlMs: cfg.maxCredentialTtlMs,
          maxFields: cfg.maxCredentialFields,
          injection: 'readonly-file',
          mask: CREDENTIAL_MASK
        },
        tasks: runner.stats()
      });
      return;
    }

    if (!pathname.startsWith('/api/v1/')) {
      sendJson(res, 404, { code: 'NOT_FOUND', message: '接口不存在' });
      return;
    }
    if (!requireToken(req)) {
      sendJson(res, 401, { code: 'UNAUTHORIZED', message: '缺少或错误的 X-Sandbox-Token' });
      return;
    }

    try {
      // POST /api/v1/sandbox/tasks
      if (pathname === '/api/v1/sandbox/tasks' && method === 'POST') {
        const body = await readBody(req, MAX_BODY_BYTES);
        const out = runner.submit(body);
        if (!out.ok) {
          sendJson(res, out.status || 400, {
            code: out.code,
            message: out.message,
            ...(out.errors ? { errors: out.errors } : {}),
            ...(out.findings ? { findings: out.findings } : {})
          });
          return;
        }
        sendJson(
          res,
          202,
          {
            taskId: out.task.taskId,
            status: out.task.status,
            runtime: out.task.runtime,
            mode: out.task.mode,
            timeoutMs: out.task.timeoutMs,
            credentialInjected: Boolean(out.task.credential),
            createdAt: out.task.createdAt
          },
          { Location: `/api/v1/sandbox/tasks/${out.task.taskId}` }
        );
        return;
      }

      // GET /api/v1/sandbox/tasks?limit=20
      if (pathname === '/api/v1/sandbox/tasks' && method === 'GET') {
        const rawLimit = Number(url.searchParams.get('limit') || 20);
        const limit = Number.isFinite(rawLimit) ? Math.max(1, Math.min(100, Math.round(rawLimit))) : 20;
        sendJson(res, 200, { items: runner.list(limit), tasks: runner.stats() });
        return;
      }

      const match = /^\/api\/v1\/sandbox\/tasks\/([^/]+)(?:\/(result|artifact|cancel))?$/.exec(pathname);
      if (match) {
        const taskId = decodeURIComponent(match[1]);
        const sub = match[2] || '';
        if (!TASK_ID_RE.test(taskId)) {
          sendJson(res, 400, { code: 'BAD_REQUEST', message: 'taskId 格式非法' });
          return;
        }
        if (!sub && method === 'GET') {
          const task = runner.get(taskId);
          if (!task) {
            sendJson(res, 404, { code: 'TASK_NOT_FOUND', message: '任务不存在' });
            return;
          }
          sendJson(res, 200, {
            ...runner.summary(task),
            inputRowCount: task.inputRowCount,
            artifact: task.artifact,
            findings: task.findings || [],
            credential: task.credential || null
          });
          return;
        }
        if (sub === 'result' && method === 'GET') {
          const envelope = runner.result(taskId);
          if (!envelope) {
            sendJson(res, 404, { code: 'TASK_NOT_FOUND', message: '任务不存在' });
            return;
          }
          sendJson(res, 200, envelope);
          return;
        }
        if (sub === 'artifact' && method === 'GET') {
          const content = runner.readArtifact(taskId);
          if (content === null) {
            sendJson(res, 404, { code: 'ARTIFACT_NOT_FOUND', message: '产物不存在或已过期' });
            return;
          }
          res.writeHead(200, {
            'Content-Type': 'application/x-ndjson; charset=utf-8',
            'Content-Length': Buffer.byteLength(content)
          });
          res.end(content);
          return;
        }
        if (sub === 'cancel' && method === 'POST') {
          const out = runner.cancel(taskId);
          if (!out.ok) {
            sendJson(res, out.status || 400, { code: 'CANCEL_REJECTED', message: out.message });
            return;
          }
          sendJson(res, 200, runner.summary(out.task));
          return;
        }
        sendJson(res, 405, { code: 'METHOD_NOT_ALLOWED', message: `不支持 ${method} ${pathname}` });
        return;
      }

      sendJson(res, 404, { code: 'NOT_FOUND', message: '接口不存在' });
    } catch (err) {
      const status = err && err.status ? err.status : 500;
      sendJson(res, status, {
        code: status === 413 ? 'PAYLOAD_TOO_LARGE' : status === 400 ? 'BAD_REQUEST' : 'INTERNAL_ERROR',
        message: err && err.message ? err.message : '服务内部错误'
      });
    }
  };

  const server = http.createServer((req, res) => {
    handler(req, res).catch((err) => {
      if (!res.headersSent) {
        sendJson(res, 500, { code: 'INTERNAL_ERROR', message: err && err.message ? err.message : '服务内部错误' });
      } else {
        res.end();
      }
    });
  });

  return { server, runner, config: cfg };
}

function start() {
  const { server, runner, config } = createSandboxServer();
  const timer = setInterval(() => {
    try {
      runner.cleanup();
    } catch {
      // ignore
    }
  }, config.cleanupIntervalMs);
  if (typeof timer.unref === 'function') timer.unref();

  server.listen(config.port, config.host, () => {
    const tokenState = config.token ? 'configured' : 'open(dev)';
    console.log(
      `[sandbox-service] listening on :${config.port} token=${tokenState} dataDir=${config.dataDir} maxConcurrent=${config.maxConcurrent}`
    );
  });

  const shutdown = (signal) => {
    console.log(`[sandbox-service] received ${signal}, shutting down...`);
    clearInterval(timer);
    runner.shutdown();
    server.close(() => process.exit(0));
    setTimeout(() => process.exit(0), 3000).unref();
  };
  process.on('SIGTERM', () => shutdown('SIGTERM'));
  process.on('SIGINT', () => shutdown('SIGINT'));
}

const isMain = process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url);
if (isMain) {
  start();
}
