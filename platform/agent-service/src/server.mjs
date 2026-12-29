import http from 'node:http';
import { config } from './config.mjs';
import { createHarness } from './harness/plugin.mjs';
import { createOrchestrator } from './orchestrator.mjs';
import { createChatOrchestrator } from './chatOrchestrator.mjs';
import { runScriptRewrite } from './agents/scriptRewrite.mjs';
import { createPlatformClient, PlatformToolError } from './tools/platformClient.mjs';
import { TOOL_META, TOOLS } from './tools/registry.mjs';

const harness = createHarness();
const orchestrator = createOrchestrator({ harness });
const chatOrchestrator = createChatOrchestrator({ harness });

const MAX_BODY_BYTES = 256 * 1024;

function send(res, status, body) {
  const payload = JSON.stringify(body);
  res.writeHead(status, {
    'Content-Type': 'application/json;charset=UTF-8',
    'Content-Length': Buffer.byteLength(payload),
  });
  res.end(payload);
}

function ok(res, data) {
  send(res, 200, { code: 0, message: 'success', data });
}

function fail(res, status, code, message) {
  send(res, status, { code, message, data: null });
}

function readJsonBody(req) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let size = 0;
    req.on('data', (chunk) => {
      size += chunk.length;
      if (size > MAX_BODY_BYTES) {
        reject(Object.assign(new Error('请求体过大'), { code: 40001, httpStatus: 413 }));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => {
      const raw = Buffer.concat(chunks).toString('utf8').trim();
      if (!raw) {
        resolve({});
        return;
      }
      try {
        resolve(JSON.parse(raw));
      } catch {
        reject(Object.assign(new Error('请求体不是合法 JSON'), { code: 40001, httpStatus: 400 }));
      }
    });
    req.on('error', reject);
  });
}

function sendError(res, err) {
  if (err instanceof PlatformToolError) {
    fail(res, err.httpStatus || 502, err.code || 50301, err.message);
    return;
  }
  if (err && typeof err.code === 'number') {
    fail(res, err.httpStatus || 400, err.code, err.message || '请求失败');
    return;
  }
  console.error('[agent-service] unhandled error:', err);
  fail(res, 500, 50001, 'Agent 服务内部错误');
}

/** 迭代四：提取平台透传的签名用户上下文头，回调用工具层时原样带回。 */
function extractContextHeaders(req) {
  const headers = {};
  const ctx = req.headers['x-agent-user-context'];
  const sig = req.headers['x-agent-user-sig'];
  if (ctx) headers['X-Agent-User-Context'] = String(ctx);
  if (sig) headers['X-Agent-User-Sig'] = String(sig);
  return headers;
}

const server = http.createServer(async (req, res) => {
  const url = new URL(req.url, `http://${req.headers.host || 'localhost'}`);
  const path = url.pathname;

  try {
    if (req.method === 'GET' && path === '/health') {
      ok(res, {
        status: 'UP',
        service: 'agent-service',
        harnessEnabled: harness.enabled,
        model: harness.model,
        lightModel: harness.lightModel,
        modelBaseUrlConfigured: Boolean(config.modelBaseUrl),
        quotaEnabled: config.quotaEnabled,
        promptVersion: config.promptVersion,
        skillVersion: config.skillVersion,
        promptGrayVersion: config.promptGrayVersion,
        skillGrayVersion: config.skillGrayVersion,
        grayPercent: config.grayPercent,
        grayRoles: config.grayRoles,
        grayUsersCount: Array.isArray(config.grayUsers) ? config.grayUsers.length : 0,
        planFallbackEnabled: config.planFallbackEnabled,
        chatHeartbeatMs: config.chatHeartbeatMs,
        tokenConfigured: Boolean(config.agentToken),
        chatEnabled: harness.enabled,
        toolCount: TOOLS.length,
        time: new Date().toISOString(),
      });
      return;
    }

    if (req.method === 'POST' && path === '/api/agent/chat') {
      const body = await readJsonBody(req);
      res.writeHead(200, {
        'Content-Type': 'text/event-stream;charset=UTF-8',
        'Cache-Control': 'no-cache, no-transform',
        'Connection': 'keep-alive',
        'X-Accel-Buffering': 'no',
      });
      if (typeof res.flushHeaders === 'function') res.flushHeaders();
      const controller = new AbortController();
      let closed = false;
      const emit = (event, data) => {
        if (closed || res.writableEnded) return;
        try {
          res.write(`event: ${event}\ndata: ${JSON.stringify(data)}\n\n`);
        } catch {
          closed = true;
        }
      };
      // 迭代三 P2 收尾：SSE 心跳注释帧，避免长工具链/慢模型期间中间代理或浏览器空闲超时断开
      const heartbeatMs = Number(config.chatHeartbeatMs) || 0;
      let heartbeatTimer = null;
      const stopHeartbeat = () => {
        if (heartbeatTimer) {
          clearInterval(heartbeatTimer);
          heartbeatTimer = null;
        }
      };
      if (heartbeatMs >= 1000) {
        heartbeatTimer = setInterval(() => {
          if (closed || res.writableEnded) {
            stopHeartbeat();
            return;
          }
          try {
            res.write(': ping\n\n');
          } catch {
            closed = true;
            stopHeartbeat();
          }
        }, heartbeatMs);
        if (typeof heartbeatTimer.unref === 'function') heartbeatTimer.unref();
      }
      res.on('close', () => {
        stopHeartbeat();
        if (!res.writableEnded) {
          closed = true;
          controller.abort();
        }
      });
      const client = createPlatformClient(extractContextHeaders(req));
      try {
        await chatOrchestrator.chat({ payload: body, emit, signal: controller.signal, client });
      } catch (err) {
        if (!closed) {
          console.error('[agent-service] chat failed:', err?.message || err);
          emit('error', { code: err?.code || 50001, message: err?.message || 'AI 对话失败' });
          emit('done', { status: 'FAILED' });
        }
      } finally {
        stopHeartbeat();
      }
      if (!res.writableEnded) res.end();
      return;
    }

    if (req.method === 'POST' && path === '/api/agent/tool-execute') {
      const body = await readJsonBody(req);
      const tool = String(body.tool || '').trim();
      const meta = TOOL_META[tool];
      if (!meta) {
        fail(res, 400, 40001, `未知工具：${tool}`);
        return;
      }
      if (meta.risk === 'high' && body.confirmedByUser !== true) {
        fail(res, 403, 40301, `高危操作「${meta.label}」需用户确认（confirmedByUser=true）`);
        return;
      }
      const client = createPlatformClient(extractContextHeaders(req));
      const result = await client.executeTool(tool, body.args || {}, body.traceId, {
        confirmedByUser: body.confirmedByUser === true,
      });
      ok(res, result);
      return;
    }

    if (req.method === 'POST' && path === '/api/agent/run') {
      const body = await readJsonBody(req);
      const result = await orchestrator.run({ demandId: body.demandId });
      ok(res, result);
      return;
    }

    if (req.method === 'POST' && path === '/api/agent/script-rewrite') {
      const body = await readJsonBody(req);
      const result = await runScriptRewrite({
        instruction: body.instruction,
        content: body.content,
        language: body.language,
        scriptId: body.scriptId,
        harness,
      });
      ok(res, result);
      return;
    }

    if (req.method === 'POST' && path === '/api/agent/submit') {
      const body = await readJsonBody(req);
      const result = await orchestrator.submit({
        bizType: body.bizType,
        bizId: body.bizId,
        confirmedByUser: body.confirmedByUser === true,
        traceId: body.traceId,
      });
      ok(res, result);
      return;
    }

    fail(res, 404, 40401, `接口不存在：${req.method} ${path}`);
  } catch (err) {
    sendError(res, err);
  }
});

server.listen(config.port, '0.0.0.0', () => {
  console.log(`[agent-service] listening on :${config.port}, platform=${config.platformBaseUrl}, `
    + `harness=${harness.enabled ? 'enabled' : 'fallback'}, token=${config.agentToken ? 'configured' : 'MISSING'}`);
});

function shutdown(signal) {
  console.log(`[agent-service] received ${signal}, shutting down...`);
  server.close(() => process.exit(0));
  setTimeout(() => process.exit(1), 10000).unref();
}

process.on('SIGTERM', () => shutdown('SIGTERM'));
process.on('SIGINT', () => shutdown('SIGINT'));
