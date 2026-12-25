const num = (value, fallback) => {
  const n = Number(value);
  return Number.isFinite(n) && n > 0 ? n : fallback;
};

const numOrZero = (value, fallback) => {
  if (value === undefined || value === null || value === '') return fallback;
  const n = Number(value);
  return Number.isFinite(n) && n >= 0 ? n : fallback;
};

const list = (value) => String(value || '').split(',').map((s) => s.trim()).filter(Boolean);

const bool = (value, fallback) => {
  if (value === undefined || value === null || value === '') return fallback;
  return !['false', '0', 'no', 'off'].includes(String(value).trim().toLowerCase());
};

/**
 * 迭代三 Agent 独立服务配置（全部经环境变量注入，禁止在代码中写死密钥）。
 * 模型相关变量：配置 AGENT_MODEL_API_KEY（或 DEEPSEEK_API_KEY）后 Harness 启用，
 * 未配置时编排者自动走规则/模板降级（保证服务可独立起服与联调）。
 */
export const config = {
  port: num(process.env.AGENT_PORT, 3080),
  platformBaseUrl: (process.env.SDP_PLATFORM_BASE_URL || 'http://127.0.0.1:8080').replace(/\/+$/, ''),
  agentToken: process.env.SDP_AGENT_TOKEN || '',
  model: process.env.AGENT_MODEL || 'deepseek-chat',
  lightModel: process.env.AGENT_LIGHT_MODEL || 'deepseek-chat',
  modelBaseUrl: (process.env.AGENT_MODEL_BASE_URL || 'https://api.deepseek.com').replace(/\/+$/, ''),
  modelApiKey: process.env.AGENT_MODEL_API_KEY || process.env.DEEPSEEK_API_KEY || '',
  modelTimeoutMs: num(process.env.AGENT_MODEL_TIMEOUT_MS, 15000),
  modelMaxRetries: num(process.env.AGENT_MODEL_MAX_RETRIES, 2),
  chatTimeoutMs: num(process.env.AGENT_CHAT_TIMEOUT_MS, 120000),
  chatMaxRounds: num(process.env.AGENT_CHAT_MAX_ROUNDS, 6),
  chatHeartbeatMs: numOrZero(process.env.AGENT_CHAT_HEARTBEAT_MS, 15000),
  quotaEnabled: bool(process.env.AGENT_QUOTA_ENABLED, true),
  quotaEstimateTokens: num(process.env.AGENT_QUOTA_ESTIMATE_TOKENS, 1500),
  promptVersion: process.env.AGENT_PROMPT_VERSION || 'p1-0.1.0',
  skillVersion: process.env.AGENT_SKILL_VERSION || 'p1-0.1.0',
  // 迭代三 P2 收尾：提示词/技能版本灰度（名单优先，其次按 用户+角色 稳定哈希百分比）
  promptGrayVersion: process.env.AGENT_PROMPT_GRAY_VERSION || '',
  skillGrayVersion: process.env.AGENT_SKILL_GRAY_VERSION || '',
  grayPercent: Math.min(100, numOrZero(process.env.AGENT_GRAY_PERCENT, 0)),
  grayRoles: list(process.env.AGENT_GRAY_ROLES).map((s) => s.toLowerCase()),
  grayUsers: list(process.env.AGENT_GRAY_USERS),
  // 模型/网关不支持 function calling 时是否使用 JSON 计划模式兜底
  planFallbackEnabled: bool(process.env.AGENT_PLAN_FALLBACK_ENABLED, true),
  httpTimeoutMs: num(process.env.AGENT_HTTP_TIMEOUT_MS, 15000),
};
