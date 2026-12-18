import { config } from '../config.mjs';

/**
 * 平台工具接口调用错误：code 沿用平台错误码（如 40301/40401/50301）。
 */
export class PlatformToolError extends Error {
  constructor(message, code, httpStatus = 502) {
    super(message);
    this.name = 'PlatformToolError';
    this.code = code;
    this.httpStatus = httpStatus;
  }
}

async function call(path, { method = 'GET', body, traceId, contextHeaders } = {}) {
  const url = `${config.platformBaseUrl}/api/v1/ai-tools${path}`;
  const headers = { Accept: 'application/json', 'X-Agent-Token': config.agentToken, ...(contextHeaders || {}) };
  if (body !== undefined) {
    headers['Content-Type'] = 'application/json';
  }
  if (traceId) {
    headers['X-Trace-Id'] = traceId;
  }
  let res;
  try {
    res = await fetch(url, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
      signal: AbortSignal.timeout(config.httpTimeoutMs),
    });
  } catch (err) {
    throw new PlatformToolError(`调用平台接口失败 ${method} ${path}：${err.message}`, 50301, 503);
  }
  let payload;
  try {
    payload = await res.json();
  } catch {
    throw new PlatformToolError(`平台接口响应非 JSON：${method} ${path} HTTP ${res.status}`, 50001, 502);
  }
  if (!res.ok || payload.code !== 0) {
    const code = typeof payload.code === 'number' && payload.code !== 0 ? payload.code : httpToCode(res.status);
    throw new PlatformToolError(payload.message || `平台接口错误：${method} ${path} HTTP ${res.status}`, code, httpToStatus(res.status, code));
  }
  return payload.data;
}

function httpToCode(status) {
  if (status === 401) return 40101;
  if (status === 403) return 40301;
  if (status === 404) return 40401;
  if (status === 409) return 40901;
  if (status === 429) return 42901;
  if (status === 503) return 50301;
  if (status >= 500) return 50001;
  return 40001;
}

function httpToStatus(status, code) {
  if (code === 40301) return 403;
  if (code === 40401) return 404;
  if (code === 40901) return 409;
  if (code === 42901) return 429;
  if (code === 50301) return 503;
  if (status >= 400 && status < 600) return status;
  return 502;
}

/**
 * 平台工具客户端：Agent 服务不直连业务库，全部能力经 /api/v1/ai-tools/** 受控调用。
 * 服务令牌经 X-Agent-Token 传递，trace_id 经 X-Trace-Id 透传；
 * 迭代四：站内对话请求会传入经签名的用户上下文头（X-Agent-User-Context / X-Agent-User-Sig），原样透传给工具层。
 */
export function createPlatformClient(contextHeaders = {}) {
  const api = (path, opts = {}) => call(path, { ...opts, contextHeaders });
  return {
    getDemand: (demandId, traceId) =>
      api(`/demands/${encodeURIComponent(demandId)}`, { traceId }),

    getSourceSchema: (sourceId, traceId) =>
      api(`/sources/${encodeURIComponent(sourceId)}/schema`, { traceId }),

    recordTrace: (step, traceId) =>
      api('/trace', { method: 'POST', body: step, traceId }),

    saveScriptDraft: (draft, traceId) =>
      api('/script-drafts', { method: 'POST', body: { ...draft, traceId }, traceId }),

    saveMappingDraft: (draft, traceId) =>
      api('/mapping-drafts', { method: 'POST', body: { ...draft, traceId }, traceId }),

    consumeQuota: (req, traceId) =>
      api('/quota/consume', { method: 'POST', body: req, traceId }),

    submitApproval: (req, traceId) =>
      api('/submit-approval', { method: 'POST', body: { ...req, traceId }, traceId }),

    /** 迭代四：对话式 AI 统一工具执行入口（高危需 confirmedByUser=true）。 */
    executeTool: (tool, args, traceId, { confirmedByUser = false } = {}) =>
      api('/execute', {
        method: 'POST',
        body: { tool, args: args || {}, confirmedByUser: confirmedByUser === true, traceId },
        traceId,
      }),
  };
}
