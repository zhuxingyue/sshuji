import { config } from '../config.mjs';

const RETRYABLE_STATUS = new Set([408, 429, 500, 502, 503, 504]);

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

export class HarnessError extends Error {
  constructor(message, code = 'MODEL_ERROR', httpStatus = 502) {
    super(message);
    this.name = 'HarnessError';
    this.code = code;
    this.httpStatus = httpStatus;
  }
}

/**
 * 从模型输出中提取 JSON 对象（容忍 ```json 代码块与前后说明文字）。
 */
export function parseJsonObject(text) {
  if (typeof text !== 'string' || !text.trim()) {
    throw new HarnessError('模型输出为空', 'MODEL_BAD_OUTPUT', 422);
  }
  let s = text.trim();
  const fenced = s.match(/```(?:json)?\s*([\s\S]*?)```/i);
  if (fenced) s = fenced[1].trim();
  const start = s.indexOf('{');
  const end = s.lastIndexOf('}');
  if (start >= 0 && end > start) s = s.slice(start, end + 1);
  let obj;
  try {
    obj = JSON.parse(s);
  } catch (err) {
    throw new HarnessError(`模型输出不是合法 JSON：${err.message}`, 'MODEL_BAD_OUTPUT', 422);
  }
  if (!obj || typeof obj !== 'object' || Array.isArray(obj)) {
    throw new HarnessError('模型输出需为 JSON 对象', 'MODEL_BAD_OUTPUT', 422);
  }
  return obj;
}

/**
 * DeepSeek Harness 接缝（P1-W2/W3）：
 * - 调用 OpenAI 兼容的 /chat/completions（DeepSeek 官方协议），模型地址/密钥/模型名均由环境变量注入；
 * - 超时、仅对 408/429/5xx 与网络抖动做指数退避重试（最多 modelMaxRetries 次）；
 * - 未配置密钥时 enabled=false，由各专职 Agent 走确定性规则/模板降级（三级降级末级）。
 * 待 DeepSeek Harness 正式 Cordis 插件包版本锁定后，仅需在此文件替换 invoke 实现，业务 Agent 不变。
 */
export function createHarness(overrides = {}) {
  const cfg = { ...config, ...overrides };
  const enabled = Boolean(cfg.modelApiKey);
  const model = cfg.model;
  const lightModel = cfg.lightModel;

  async function callOnce({ modelName, messages, temperature = 0.1 }) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), cfg.modelTimeoutMs);
    let res;
    try {
      res = await fetch(`${cfg.modelBaseUrl}/chat/completions`, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          Authorization: `Bearer ${cfg.modelApiKey}`,
        },
        body: JSON.stringify({
          model: modelName || model,
          messages,
          temperature,
        }),
        signal: controller.signal,
      });
    } catch (err) {
      clearTimeout(timer);
      const timeout = err?.name === 'AbortError';
      throw new HarnessError(
        timeout ? '模型调用超时' : `模型调用网络错误：${err.message}`,
        timeout ? 'MODEL_TIMEOUT' : 'MODEL_NETWORK',
        timeout ? 504 : 503,
      );
    }
    clearTimeout(timer);
    let payload;
    try {
      payload = await res.json();
    } catch {
      throw new HarnessError(`模型响应非 JSON（HTTP ${res.status}）`, 'MODEL_HTTP_ERROR',
        res.status >= 400 ? res.status : 502);
    }
    if (!res.ok) {
      const err = new HarnessError(
        payload?.error?.message || `模型接口错误 HTTP ${res.status}`,
        `MODEL_HTTP_${res.status}`,
        res.status,
      );
      err.retryable = RETRYABLE_STATUS.has(res.status);
      throw err;
    }
    const content = payload?.choices?.[0]?.message?.content;
    if (typeof content !== 'string' || !content.trim()) {
      throw new HarnessError('模型响应缺少内容', 'MODEL_BAD_OUTPUT', 422);
    }
    const usage = payload?.usage || {};
    const tokens = Number(usage.total_tokens
      ?? ((usage.prompt_tokens ?? 0) + (usage.completion_tokens ?? 0))) || 0;
    return { text: content, tokens, model: payload?.model || modelName || model };
  }

  async function invoke({ skill, model: requestedModel, system, user, messages, temperature } = {}) {
    if (!enabled) {
      throw new HarnessError(`模型未配置（AGENT_MODEL_API_KEY），技能 ${String(skill)} 不可用`, 'MODEL_DISABLED', 503);
    }
    const resolvedModel = requestedModel || model;
    const finalMessages = messages || [
      {
        role: 'system',
        content: system || '你是数据采集平台受约束的专职 Agent，只输出严格合法的 JSON 对象，不输出解释或 Markdown。',
      },
      {
        role: 'user',
        content: typeof user === 'string' ? user : JSON.stringify(user ?? {}),
      },
    ];
    let lastErr;
    for (let attempt = 0; attempt <= cfg.modelMaxRetries; attempt += 1) {
      try {
        const result = await callOnce({ modelName: resolvedModel, messages: finalMessages, temperature });
        return { ...result, skill, attempts: attempt + 1, degraded: false };
      } catch (err) {
        lastErr = err;
        const retryable = err.code === 'MODEL_TIMEOUT' || err.code === 'MODEL_NETWORK' || err.retryable === true;
        if (!retryable || attempt >= cfg.modelMaxRetries) break;
        await sleep(300 * (2 ** attempt));
      }
    }
    throw lastErr;
  }

  /**
   * 迭代四：流式对话（OpenAI/DeepSeek 兼容流协议，支持 tools 增量聚合）。
   * 逐帧回调 onDelta(text)，结束时返回完整 content / toolCalls / tokens / model。
   */
  async function streamChat({ model: requestedModel, messages, tools, temperature = 0.3, onDelta, signal } = {}) {
    if (!enabled) {
      throw new HarnessError(`模型未配置（AGENT_MODEL_API_KEY），对话能力不可用`, 'MODEL_DISABLED', 503);
    }
    const resolvedModel = requestedModel || model;
    const controller = new AbortController();
    const timeoutMs = cfg.chatTimeoutMs || 120000;
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    const onOuterAbort = () => controller.abort();
    if (signal) {
      if (signal.aborted) controller.abort();
      else signal.addEventListener('abort', onOuterAbort, { once: true });
    }
    const cleanup = () => {
      clearTimeout(timer);
      if (signal) signal.removeEventListener('abort', onOuterAbort);
    };
    let res;
    try {
      const body = {
        model: resolvedModel,
        messages,
        temperature,
        stream: true,
        stream_options: { include_usage: true },
      };
      if (Array.isArray(tools) && tools.length) {
        body.tools = tools;
        body.tool_choice = 'auto';
      }
      res = await fetch(`${cfg.modelBaseUrl}/chat/completions`, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          Authorization: `Bearer ${cfg.modelApiKey}`,
        },
        body: JSON.stringify(body),
        signal: controller.signal,
      });
    } catch (err) {
      cleanup();
      const aborted = err?.name === 'AbortError';
      if (aborted && signal?.aborted) {
        throw new HarnessError('请求已取消', 'MODEL_ABORTED', 499);
      }
      throw new HarnessError(
        aborted ? '模型调用超时' : `模型调用网络错误：${err.message}`,
        aborted ? 'MODEL_TIMEOUT' : 'MODEL_NETWORK',
        aborted ? 504 : 503,
      );
    }
    if (!res.ok) {
      cleanup();
      let payload = null;
      try {
        payload = await res.json();
      } catch {
        payload = null;
      }
      const err = new HarnessError(
        payload?.error?.message || `模型接口错误 HTTP ${res.status}`,
        `MODEL_HTTP_${res.status}`,
        res.status,
      );
      err.retryable = RETRYABLE_STATUS.has(res.status);
      throw err;
    }

    let content = '';
    let reasoning = '';
    const toolCalls = [];
    let tokens = 0;
    let modelUsed = resolvedModel;
    let finishReason = null;
    const processLine = (line) => {
      const trimmed = line.trim();
      if (!trimmed || !trimmed.startsWith('data:')) return;
      const payload = trimmed.slice(5).trim();
      if (!payload || payload === '[DONE]') return;
      let json;
      try {
        json = JSON.parse(payload);
      } catch {
        return;
      }
      if (json.model) modelUsed = json.model;
      if (json.usage) {
        const u = json.usage;
        const total = Number(u.total_tokens ?? ((u.prompt_tokens ?? 0) + (u.completion_tokens ?? 0)));
        if (Number.isFinite(total) && total > 0) tokens = total;
      }
      const choice = json.choices?.[0];
      if (!choice) return;
      if (choice.finish_reason) finishReason = choice.finish_reason;
      const delta = choice.delta || {};
      if (typeof delta.content === 'string' && delta.content) {
        content += delta.content;
        if (typeof onDelta === 'function') {
          try {
            onDelta(delta.content);
          } catch {
            // 下游写入失败不影响流式聚合
          }
        }
      }
      if (typeof delta.reasoning_content === 'string' && delta.reasoning_content) {
        reasoning += delta.reasoning_content;
      }
      if (Array.isArray(delta.tool_calls)) {
        for (const tc of delta.tool_calls) {
          const idx = Number.isInteger(tc.index) ? tc.index : 0;
          if (!toolCalls[idx]) {
            toolCalls[idx] = { id: tc.id || `call_${idx}`, type: 'function', function: { name: '', arguments: '' } };
          }
          const slot = toolCalls[idx];
          if (tc.id) slot.id = tc.id;
          if (tc.function?.name) slot.function.name += tc.function.name;
          if (tc.function?.arguments) slot.function.arguments += tc.function.arguments;
        }
      }
    };

    const decoder = new TextDecoder();
    let buffer = '';
    const reader = res.body.getReader();
    try {
      for (;;) {
        const { done, value } = await reader.read();
        if (done) break;
        buffer += decoder.decode(value, { stream: true });
        let nl;
        while ((nl = buffer.indexOf('\n')) >= 0) {
          const line = buffer.slice(0, nl);
          buffer = buffer.slice(nl + 1);
          processLine(line);
        }
      }
      buffer += decoder.decode();
      if (buffer.trim()) {
        for (const line of buffer.split('\n')) processLine(line);
      }
    } catch (err) {
      cleanup();
      const aborted = err?.name === 'AbortError';
      if (aborted && signal?.aborted) {
        throw new HarnessError('请求已取消', 'MODEL_ABORTED', 499);
      }
      throw new HarnessError(
        aborted ? '模型流式响应超时' : `模型流式响应中断：${err.message}`,
        aborted ? 'MODEL_TIMEOUT' : 'MODEL_NETWORK',
        aborted ? 504 : 503,
      );
    } finally {
      cleanup();
    }
    const calls = toolCalls.filter(Boolean).map((c) => ({
      id: c.id,
      type: 'function',
      function: { name: c.function.name, arguments: c.function.arguments },
    }));
    return { content, reasoning, toolCalls: calls, tokens, model: modelUsed, finishReason };
  }

  return { enabled, model, lightModel, baseUrl: cfg.modelBaseUrl, invoke, streamChat };
}
