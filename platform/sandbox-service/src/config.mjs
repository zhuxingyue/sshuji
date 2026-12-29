import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const serviceRoot = path.resolve(__dirname, '..');

/**
 * 沙箱服务配置：端口、令牌、数据目录、资源上限与产物策略。
 * 全部可由环境变量覆盖，默认值面向本地联调；生产以容器 + 网络策略兜底。
 */
export const config = {
  port: Number(process.env.SANDBOX_PORT || 3090),
  host: process.env.SANDBOX_HOST || '0.0.0.0',
  // 服务令牌：与平台 SDP_SANDBOX_TOKEN 保持一致；留空时仅本地开发可用（启动打印告警）
  token: process.env.SDP_SANDBOX_TOKEN || '',
  dataDir: process.env.SANDBOX_DATA_DIR || path.join(serviceRoot, 'data'),
  guardDir: path.join(serviceRoot, 'src', 'guards'),
  pythonBin: process.env.SANDBOX_PYTHON_BIN || 'python3',
  nodeBin: process.env.SANDBOX_NODE_BIN || process.execPath,
  // 并发与资源上限
  maxConcurrent: Number(process.env.SANDBOX_MAX_CONCURRENT || 2),
  defaultTimeoutMs: Number(process.env.SANDBOX_DEFAULT_TIMEOUT_MS || 30000),
  maxTimeoutMs: Number(process.env.SANDBOX_MAX_TIMEOUT_MS || 120000),
  maxScriptBytes: Number(process.env.SANDBOX_MAX_SCRIPT_BYTES || 65536),
  maxOutputBytes: Number(process.env.SANDBOX_MAX_OUTPUT_BYTES || 2 * 1024 * 1024),
  maxRows: Number(process.env.SANDBOX_MAX_ROWS || 50000),
  inlineRowLimit: Number(process.env.SANDBOX_INLINE_ROW_LIMIT || 200),
  previewRowLimit: Number(process.env.SANDBOX_PREVIEW_ROWS || 20),
  maxNetworkWhitelist: Number(process.env.SANDBOX_MAX_NETWORK_WHITELIST || 50),
  // 凭据短期注入（sandbox-credential-vault）：租约有效期上限、字段数与单值字节上限
  maxCredentialTtlMs: Number(process.env.SANDBOX_MAX_CREDENTIAL_TTL_MS || 300000),
  maxCredentialFields: Number(process.env.SANDBOX_MAX_CREDENTIAL_FIELDS || 32),
  maxCredentialValueBytes: Number(process.env.SANDBOX_MAX_CREDENTIAL_VALUE_BYTES || 8192),
  // 产物与任务记录保留（小时）
  artifactTtlHours: Number(process.env.SANDBOX_ARTIFACT_TTL_HOURS || 24),
  taskTtlHours: Number(process.env.SANDBOX_TASK_TTL_HOURS || 72),
  cleanupIntervalMs: Number(process.env.SANDBOX_CLEANUP_INTERVAL_MS || 30 * 60 * 1000)
};
