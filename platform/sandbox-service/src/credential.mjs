import fs from 'node:fs';
import path from 'node:path';

/**
 * M4.1 sandbox-credential-vault：任务级短期凭据注入、全链路脱敏与即时回收。
 *
 * 约定（与平台 SandboxCredentialVault 对齐）：
 * - 平台按 credentialId 签发任务级租约（leaseId + 短 TTL），仅下发 authType 声明的字段；
 * - 沙箱**不落明文**：秘密只写工作目录只读文件 credentials.json（0400），环境变量仅放元数据；
 * - 任务结束（成功/失败/超时/取消/中断）立即零覆盖并删除凭据文件，任务记录只保留非敏感元数据；
 * - stdout / stderr / error / warnings / 结果行 / 产物 JSONL 全量脱敏（掩码 ******，含 base64 等派生值）。
 */

export const CREDENTIAL_MASK = '******';
export const CREDENTIAL_FILE_NAME = 'credentials.json';

const LEASE_ID_RE = /^[A-Za-z0-9_-]{8,64}$/;
const CREDENTIAL_ID_RE = /^[A-Za-z0-9_.-]{4,64}$/;
const AUTH_TYPE_RE = /^[A-Z0-9_]{2,32}$/;
const FIELD_KEY_RE = /^[A-Za-z0-9_.-]{1,64}$/;
const SCOPE_RE = /^[A-Za-z0-9_.-]{1,64}$/;

function isPlainObject(value) {
  return !!value && typeof value === 'object' && !Array.isArray(value);
}

function fieldValueOk(value, maxBytes, depth = 0) {
  if (depth > 4) return false;
  if (value === null) return true;
  const type = typeof value;
  if (type === 'string') return Buffer.byteLength(value, 'utf8') <= maxBytes;
  if (type === 'number' || type === 'boolean') return true;
  if (Array.isArray(value)) {
    return value.length <= 64 && value.every((item) => fieldValueOk(item, maxBytes, depth + 1));
  }
  if (isPlainObject(value)) {
    const keys = Object.keys(value);
    return (
      keys.length <= 64 &&
      keys.every((key) => FIELD_KEY_RE.test(key) && fieldValueOk(value[key], maxBytes, depth + 1))
    );
  }
  return false;
}

/**
 * 校验平台下发的凭据租约载荷（不含任何落盘副作用）。
 * @returns {{ok: boolean, code?: string, errors?: string[], credential?: object}}
 */
export function validateCredentialInput(input, cfg) {
  if (!isPlainObject(input)) {
    return { ok: false, code: 'CREDENTIAL_REJECTED', errors: ['credential 必须为 JSON 对象'] };
  }
  const errors = [];
  let code = 'CREDENTIAL_REJECTED';

  const leaseId = String(input.leaseId || '');
  if (!LEASE_ID_RE.test(leaseId)) errors.push('credential.leaseId 格式非法');

  const credentialId = String(input.credentialId || '');
  if (!CREDENTIAL_ID_RE.test(credentialId)) errors.push('credential.credentialId 格式非法');

  const authType = String(input.authType || '');
  if (!AUTH_TYPE_RE.test(authType)) errors.push('credential.authType 格式非法');

  const fields = input.fields;
  let fieldKeys = [];
  if (!isPlainObject(fields)) {
    errors.push('credential.fields 必须为 JSON 对象');
  } else {
    fieldKeys = Object.keys(fields);
    if (fieldKeys.length === 0) errors.push('credential.fields 不能为空');
    if (fieldKeys.length > cfg.maxCredentialFields) {
      errors.push(`credential.fields 超过上限 ${cfg.maxCredentialFields} 个字段`);
    }
    for (const key of fieldKeys) {
      if (!FIELD_KEY_RE.test(key)) {
        errors.push(`credential.fields 含非法字段名 ${key}`);
        continue;
      }
      if (!fieldValueOk(fields[key], cfg.maxCredentialValueBytes)) {
        errors.push(`credential.fields.${key} 取值非法或超过 ${cfg.maxCredentialValueBytes} 字节`);
      }
    }
  }

  let secretKeys = [];
  if (!Array.isArray(input.secretKeys)) {
    errors.push('credential.secretKeys 必须为数组');
  } else {
    secretKeys = input.secretKeys.map((key) => String(key));
    for (const key of secretKeys) {
      if (!fieldKeys.includes(key)) errors.push(`credential.secretKeys 含未声明字段 ${key}`);
    }
  }

  const scope = input.scope === undefined || input.scope === null ? '' : String(input.scope);
  if (scope && !SCOPE_RE.test(scope)) errors.push('credential.scope 格式非法');

  const expiresAtMs = Date.parse(String(input.expiresAt || ''));
  if (!Number.isFinite(expiresAtMs)) {
    errors.push('credential.expiresAt 必须为 ISO 时间');
  } else {
    const nowMs = Date.now();
    if (expiresAtMs <= nowMs) {
      code = 'CREDENTIAL_EXPIRED';
      errors.push('credential 租约已过期，拒绝执行');
    } else if (expiresAtMs - nowMs > cfg.maxCredentialTtlMs) {
      code = 'CREDENTIAL_TTL_EXCEEDED';
      errors.push(`credential 租约有效期超过上限 ${cfg.maxCredentialTtlMs}ms`);
    }
  }

  if (errors.length > 0) {
    return { ok: false, code, errors };
  }
  return {
    ok: true,
    credential: {
      leaseId,
      credentialId,
      authType,
      fields,
      secretKeys,
      scope: scope || null,
      expiresAt: new Date(expiresAtMs).toISOString(),
      expiresAtMs
    }
  };
}

/** 任务记录中允许保存的凭据元数据（绝不含字段取值）。 */
export function credentialMeta(credential) {
  return {
    leaseId: credential.leaseId,
    credentialId: credential.credentialId,
    authType: credential.authType,
    scope: credential.scope,
    secretKeys: [...credential.secretKeys],
    expiresAt: credential.expiresAt,
    revokedAt: null
  };
}

/** 收集需要脱敏的秘密取值（含 base64 / URL 编码等常见派生值）。 */
export function collectSecretValues(credential) {
  const values = new Set();
  const push = (value) => {
    if (typeof value === 'string' && value.trim()) values.add(value);
  };
  for (const key of credential.secretKeys || []) {
    const value = (credential.fields || {})[key];
    if (typeof value === 'string') {
      push(value);
    } else if (Array.isArray(value)) {
      value.forEach(push);
    } else if (isPlainObject(value)) {
      Object.values(value).forEach(push);
    }
  }
  const fields = credential.fields || {};
  if (
    credential.authType === 'BASIC' &&
    typeof fields.username === 'string' &&
    typeof fields.password === 'string'
  ) {
    push(Buffer.from(`${fields.username}:${fields.password}`, 'utf8').toString('base64'));
  }
  return [...values];
}

/**
 * 构造脱敏器：text 用于日志/错误等纯文本，deep 用于结果行等结构化数据。
 */
export function buildRedactor(credential) {
  const tokens = new Set();
  for (const value of collectSecretValues(credential)) {
    tokens.add(value);
    const escaped = JSON.stringify(value).slice(1, -1);
    if (escaped !== value) tokens.add(escaped);
    if (value.length >= 3) tokens.add(Buffer.from(value, 'utf8').toString('base64'));
    const encoded = encodeURIComponent(value);
    if (encoded !== value) tokens.add(encoded);
  }
  // 长串优先替换，避免短串先被替换后长串匹配失败
  const list = [...tokens].filter((token) => token && token.length > 0).sort((a, b) => b.length - a.length);

  const text = (input) => {
    let out = typeof input === 'string' ? input : String(input ?? '');
    for (const token of list) {
      if (out.includes(token)) out = out.split(token).join(CREDENTIAL_MASK);
    }
    return out;
  };

  const deep = (node, depth = 0) => {
    if (depth > 32) return node;
    if (typeof node === 'string') return text(node);
    if (Array.isArray(node)) return node.map((item) => deep(item, depth + 1));
    if (isPlainObject(node)) {
      const out = {};
      for (const [key, value] of Object.entries(node)) {
        out[text(key)] = deep(value, depth + 1);
      }
      return out;
    }
    return node;
  };

  return { tokens: list.length, text, deep };
}

/** 写入只读凭据文件（0400），返回文件路径。 */
export function writeCredentialFile(workDir, credential) {
  const file = path.join(workDir, CREDENTIAL_FILE_NAME);
  const payload = JSON.stringify(
    {
      leaseId: credential.leaseId,
      credentialId: credential.credentialId,
      authType: credential.authType,
      fields: credential.fields,
      secretKeys: credential.secretKeys,
      scope: credential.scope,
      expiresAt: credential.expiresAt
    },
    null,
    2
  );
  fs.writeFileSync(file, payload, { encoding: 'utf8', mode: 0o400 });
  try {
    fs.chmodSync(file, 0o400);
  } catch {
    // 部分文件系统不支持 chmod，忽略（容器内由只读挂载兜底）
  }
  return file;
}

/** 零覆盖后删除凭据文件（任务结束即时回收）。 */
export function shredCredentialFile(file) {
  if (!file) return false;
  try {
    const size = fs.statSync(file).size;
    fs.chmodSync(file, 0o600);
    fs.writeFileSync(file, Buffer.alloc(Math.min(size, 1024 * 1024)), { mode: 0o600 });
  } catch {
    // 覆盖失败不阻断回收，继续删除
  }
  try {
    fs.rmSync(file, { force: true });
    return true;
  } catch {
    return false;
  }
}
