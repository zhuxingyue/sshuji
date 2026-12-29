import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { spawn } from 'node:child_process';
import { config as defaultConfig } from './config.mjs';
import { staticScan } from './policy.mjs';
import { TaskStore } from './store.mjs';
import {
  buildRedactor,
  credentialMeta,
  shredCredentialFile,
  validateCredentialInput,
  writeCredentialFile
} from './credential.mjs';

const RUNNABLE = new Set(['python', 'node']);
const TERMINAL = new Set(['SUCCEEDED', 'FAILED', 'TIMEOUT', 'CANCELLED']);

function now() {
  return new Date().toISOString();
}

function sha256(text) {
  return crypto.createHash('sha256').update(text, 'utf8').digest('hex');
}

function newTaskId() {
  return `sbx_${Date.now().toString(36)}${crypto.randomBytes(4).toString('hex')}`;
}

function tail(text, limit) {
  if (!text) return '';
  const s = String(text);
  return s.length > limit ? s.slice(s.length - limit) : s;
}

function asStringArray(value) {
  if (!Array.isArray(value)) return [];
  return value.map((v) => String(v)).filter((v) => v.trim());
}

/**
 * 校验并归一化任务请求（与静态扫描分离：先参数校验 400，再安全准入 422）。
 */
export function validateTaskInput(body, cfg = defaultConfig) {
  const errors = [];
  const input = body && typeof body === 'object' ? body : {};
  const runtime = String(input.runtime || '').toLowerCase();
  if (!RUNNABLE.has(runtime)) {
    errors.push('runtime 仅支持 python / node');
  }
  const script = typeof input.script === 'string' ? input.script : '';
  if (!script.trim()) {
    errors.push('script 不能为空');
  }
  if (Buffer.byteLength(script, 'utf8') > cfg.maxScriptBytes) {
    errors.push(`script 超过上限 ${cfg.maxScriptBytes} 字节`);
  }
  const mode = input.mode === undefined ? 'dry_run' : String(input.mode);
  if (mode !== 'dry_run' && mode !== 'execute') {
    errors.push('mode 仅支持 dry_run / execute');
  }
  if (input.params !== undefined && input.params !== null && typeof input.params !== 'object') {
    errors.push('params 必须为 JSON 对象');
  }
  if (input.inputRows !== undefined && input.inputRows !== null && !Array.isArray(input.inputRows)) {
    errors.push('inputRows 必须为 JSON 数组');
  }
  if (Array.isArray(input.inputRows) && input.inputRows.length > cfg.maxRows) {
    errors.push(`inputRows 超过上限 ${cfg.maxRows} 行`);
  }
  const networkWhitelist = asStringArray(input.networkWhitelist).map((h) => h.toLowerCase());
  if (networkWhitelist.length > cfg.maxNetworkWhitelist) {
    errors.push(`networkWhitelist 超过上限 ${cfg.maxNetworkWhitelist} 个主机`);
  }
  const dependencyManifest = asStringArray(input.dependencyManifest);
  let timeoutMs = Number(input.timeoutMs || cfg.defaultTimeoutMs);
  if (!Number.isFinite(timeoutMs) || timeoutMs <= 0) timeoutMs = cfg.defaultTimeoutMs;
  timeoutMs = Math.max(500, Math.min(Math.round(timeoutMs), cfg.maxTimeoutMs));
  // 任务级短期凭据（sandbox-credential-vault）：仅内存保留，绝不写入任务记录
  let credential = null;
  if (input.credential !== undefined && input.credential !== null) {
    const checkedCredential = validateCredentialInput(input.credential, cfg);
    if (!checkedCredential.ok) {
      return { ok: false, code: checkedCredential.code, errors: checkedCredential.errors };
    }
    credential = checkedCredential.credential;
  }
  if (errors.length > 0) {
    return { ok: false, code: 'BAD_REQUEST', errors };
  }
  return {
    ok: true,
    spec: {
      runtime,
      script,
      scriptHash: sha256(script),
      mode,
      params: input.params && typeof input.params === 'object' ? input.params : {},
      inputRows: Array.isArray(input.inputRows) ? input.inputRows : [],
      dependencyManifest,
      networkWhitelist,
      timeoutMs,
      credential
    }
  };
}

/**
 * 从 stdout 解析结果：约定"最后一行输出 JSON"，兼容多行 JSON 与整段 JSON。
 */
export function parseResultOutput(stdout) {
  const text = String(stdout || '').trim();
  if (!text) return null;
  const lines = text.split('\n');
  for (let i = lines.length - 1; i >= 0; i -= 1) {
    const line = lines[i].trim();
    if (!line) continue;
    const ch = line[0];
    const last = line[line.length - 1];
    if (!((ch === '[' && last === ']') || (ch === '{' && last === '}') || ch === '[' || ch === '{')) {
      continue;
    }
    try {
      return JSON.parse(line);
    } catch {
      // 尝试把从该行起的剩余内容作为多行 JSON 解析
      const suffix = lines.slice(i).join('\n').trim();
      try {
        return JSON.parse(suffix);
      } catch {
        // 继续向上寻找
      }
    }
  }
  try {
    return JSON.parse(text);
  } catch {
    return null;
  }
}

function inferType(value) {
  if (value === null || value === undefined) return 'null';
  if (Array.isArray(value)) return 'array';
  const t = typeof value;
  if (t === 'string' || t === 'number' || t === 'boolean') return t;
  return 'object';
}

function inferSchema(rows) {
  const order = [];
  const types = new Map();
  const sample = rows.slice(0, 200);
  for (const row of sample) {
    for (const key of Object.keys(row)) {
      if (!types.has(key)) {
        order.push(key);
        types.set(key, inferType(row[key]));
      } else {
        const prev = types.get(key);
        const cur = inferType(row[key]);
        if (prev !== cur && prev !== 'null' && cur !== 'null') {
          types.set(key, 'mixed');
        } else if (prev === 'null' && cur !== 'null') {
          types.set(key, cur);
        }
      }
    }
  }
  return order.map((name) => ({ name, type: types.get(name) }));
}

/**
 * M4.1 沙箱执行器：内存队列 + 并发上限；每次任务独立工作目录、
 * 最小化环境变量、运行期防护注入、超时与取消、产物落盘。
 */
export class SandboxRunner {
  constructor(overrides = {}) {
    this.config = { ...defaultConfig, ...overrides };
    this.store = new TaskStore(this.config.dataDir);
    this.queue = [];
    this.active = new Map();
    this.recoverInterrupted();
  }

  recoverInterrupted() {
    for (const task of this.store.list(500)) {
      if (task.status === 'QUEUED' || task.status === 'RUNNING') {
        task.status = 'FAILED';
        task.errorCode = 'INTERRUPTED';
        task.error = '沙箱服务重启，任务中断';
        task.finishedAt = now();
        if (task.credential && !task.credential.revokedAt) {
          task.credential.revokedAt = task.finishedAt;
        }
        this.store.save(task);
      }
    }
  }

  stats() {
    return { active: this.active.size, queued: this.queue.length, maxConcurrent: this.config.maxConcurrent };
  }

  /**
   * 提交任务：静态准入扫描 → 落盘 QUEUED → 进入并发队列。
   * @returns {{ok: boolean, status?: number, code?: string, message?: string, errors?: string[], findings?: object[], task?: object}}
   */
  submit(body) {
    const checked = validateTaskInput(body, this.config);
    if (!checked.ok) {
      return {
        ok: false,
        status: 400,
        code: checked.code || 'BAD_REQUEST',
        message: checked.errors[0],
        errors: checked.errors
      };
    }
    const spec = checked.spec;
    const scan = staticScan(
      {
        runtime: spec.runtime,
        script: spec.script,
        dependencyManifest: spec.dependencyManifest,
        networkWhitelist: spec.networkWhitelist
      },
      { enforceWhitelist: true }
    );
    if (!scan.ok) {
      return {
        ok: false,
        status: 422,
        code: 'STATIC_CHECK_FAILED',
        message: '脚本未通过静态安全准入检查',
        findings: scan.findings
      };
    }
    const task = {
      taskId: newTaskId(),
      runtime: spec.runtime,
      mode: spec.mode,
      status: 'QUEUED',
      scriptHash: spec.scriptHash,
      dependencyManifest: spec.dependencyManifest,
      networkWhitelist: spec.networkWhitelist,
      timeoutMs: spec.timeoutMs,
      inputRowCount: spec.inputRows.length,
      findings: scan.findings,
      // 仅保存非敏感元数据（leaseId/credentialId/authType/scope/secretKeys/expiresAt/revokedAt）
      credential: spec.credential ? credentialMeta(spec.credential) : null,
      errorCode: null,
      error: null,
      createdAt: now(),
      startedAt: null,
      finishedAt: null,
      durationMs: null,
      rowCount: null,
      schema: [],
      previewRows: [],
      watermarkHint: null,
      warnings: [],
      logs: { stdout: '', stderr: '' },
      artifact: null
    };
    this.store.save(task);
    this.queue.push({ task, spec });
    this.schedule();
    return { ok: true, task };
  }

  get(taskId) {
    return this.store.get(taskId);
  }

  list(limit = 20) {
    return this.store.list(limit).map((t) => this.summary(t));
  }

  summary(task) {
    return {
      taskId: task.taskId,
      runtime: task.runtime,
      mode: task.mode,
      status: task.status,
      errorCode: task.errorCode || null,
      error: task.error || null,
      rowCount: task.rowCount === null ? null : task.rowCount,
      durationMs: task.durationMs,
      createdAt: task.createdAt,
      startedAt: task.startedAt,
      finishedAt: task.finishedAt
    };
  }

  result(taskId) {
    const task = this.store.get(taskId);
    if (!task) return null;
    if (task.status !== 'SUCCEEDED') {
      return {
        taskId: task.taskId,
        runtime: task.runtime,
        mode: task.mode,
        status: task.status,
        errorCode: task.errorCode || null,
        error: task.error || null,
        findings: task.findings || [],
        logs: task.logs || { stdout: '', stderr: '' },
        durationMs: task.durationMs
      };
    }
    const envelope = {
      taskId: task.taskId,
      runtime: task.runtime,
      mode: task.mode,
      status: task.status,
      rowCount: task.rowCount,
      schema: task.schema || [],
      previewRows: task.previewRows || [],
      watermarkHint: task.watermarkHint || null,
      warnings: task.warnings || [],
      durationMs: task.durationMs
    };
    if (Array.isArray(task.rows)) {
      envelope.rows = task.rows;
    }
    if (task.artifact) {
      envelope.artifact = {
        ...task.artifact,
        downloadUrl: `/api/v1/sandbox/tasks/${task.taskId}/artifact`
      };
    }
    return envelope;
  }

  cancel(taskId) {
    const task = this.store.get(taskId);
    if (!task) return { ok: false, status: 404, message: '任务不存在' };
    if (TERMINAL.has(task.status)) {
      return { ok: false, status: 409, message: `任务已结束（${task.status}），无法取消` };
    }
    if (task.status === 'QUEUED') {
      const idx = this.queue.findIndex((it) => it.task.taskId === taskId);
      if (idx >= 0) this.queue.splice(idx, 1);
      task.status = 'CANCELLED';
      task.errorCode = 'CANCELLED';
      task.error = '任务已取消';
      task.finishedAt = now();
      if (task.credential && !task.credential.revokedAt) {
        task.credential.revokedAt = task.finishedAt;
      }
      this.store.save(task);
      return { ok: true, task };
    }
    const entry = this.active.get(taskId);
    if (entry) {
      entry.cancelled = true;
      try {
        entry.child.kill('SIGKILL');
      } catch {
        // ignore
      }
    }
    return { ok: true, task: this.store.get(taskId) };
  }

  schedule() {
    while (this.active.size < this.config.maxConcurrent && this.queue.length > 0) {
      const item = this.queue.shift();
      this.runTask(item.task, item.spec);
    }
  }

  buildEnv(task, spec, workDir, inputFile, credentialFile) {
    const env = {
      PATH: process.env.PATH || '/usr/local/bin:/usr/bin:/bin',
      HOME: workDir,
      TMPDIR: workDir,
      LANG: 'C.UTF-8',
      SDP_TASK_ID: task.taskId,
      SDP_DRY_RUN: spec.mode === 'dry_run' ? '1' : '0',
      SDP_PARAMS: JSON.stringify(spec.params || {}),
      SDP_INPUT_FILE: inputFile,
      SDP_NETWORK_WHITELIST: JSON.stringify(spec.networkWhitelist || [])
    };
    if (spec.credential && credentialFile) {
      // 仅注入元数据：秘密取值只存在于工作目录只读文件 credentials.json
      env.SDP_CREDENTIAL_FILE = credentialFile;
      env.SDP_CREDENTIAL_REF = spec.credential.credentialId;
      env.SDP_CREDENTIAL_LEASE_ID = spec.credential.leaseId;
      env.SDP_CREDENTIAL_AUTH_TYPE = spec.credential.authType;
      env.SDP_CREDENTIAL_SECRET_KEYS = JSON.stringify(spec.credential.secretKeys || []);
      env.SDP_CREDENTIAL_EXPIRES_AT = spec.credential.expiresAt;
    }
    return env;
  }

  runTask(task, spec) {
    const cfg = this.config;
    const workDir = this.store.createTaskDir(task.taskId);
    const inputFile = path.join(workDir, 'input.json');
    fs.writeFileSync(
      inputFile,
      JSON.stringify(
        {
          taskId: task.taskId,
          mode: spec.mode,
          params: spec.params || {},
          inputRows: spec.inputRows || []
        },
        null,
        2
      ),
      'utf8'
    );

    // 凭据租约可能在排队期间过期：开跑前再校验一次，过期则不执行
    if (spec.credential && Date.parse(spec.credential.expiresAt) <= Date.now()) {
      task.status = 'FAILED';
      task.errorCode = 'CREDENTIAL_EXPIRED';
      task.error = '凭据租约已过期，任务未执行';
      task.finishedAt = now();
      task.durationMs = 0;
      if (task.credential) task.credential.revokedAt = task.finishedAt;
      this.store.save(task);
      this.store.removeTaskDir(task.taskId);
      spec.credential = null;
      this.schedule();
      return;
    }

    const credentialFile = spec.credential ? writeCredentialFile(workDir, spec.credential) : null;
    const redact = spec.credential ? buildRedactor(spec.credential) : null;

    let cmd;
    let args;
    const env = this.buildEnv(task, spec, workDir, inputFile, credentialFile);
    if (spec.runtime === 'python') {
      fs.writeFileSync(path.join(workDir, 'script.py'), spec.script, 'utf8');
      cmd = cfg.pythonBin;
      args = ['-B', 'script.py'];
      env.PYTHONPATH = path.join(cfg.guardDir, 'python_guard');
      env.PYTHONNOUSERSITE = '1';
      env.PYTHONDONTWRITEBYTECODE = '1';
    } else {
      fs.writeFileSync(path.join(workDir, 'script.js'), spec.script, 'utf8');
      const guardFile = path.join(cfg.guardDir, 'node_guard.cjs');
      cmd = cfg.nodeBin;
      args = [
        '--permission',
        `--allow-fs-read=${workDir}`,
        `--allow-fs-read=${guardFile}`,
        `--allow-fs-write=${workDir}`,
        '--require',
        guardFile,
        'script.js'
      ];
    }

    task.status = 'RUNNING';
    task.startedAt = now();
    this.store.save(task);

    const entry = { child: null, cancelled: false, timedOut: false, credentialExpired: false, timer: null, credentialTimer: null };
    this.active.set(task.taskId, entry);

    const startedAtMs = Date.now();
    let stdout = '';
    let stderr = '';
    let stdoutOverflow = false;
    let stderrOverflow = false;

    const child = spawn(cmd, args, {
      cwd: workDir,
      env,
      stdio: ['ignore', 'pipe', 'pipe']
    });
    entry.child = child;

    const append = (chunk, which) => {
      const text = chunk.toString('utf8');
      if (which === 'stdout') {
        if (stdoutOverflow) return;
        if (stdout.length + text.length > cfg.maxOutputBytes) {
          stdout += text.slice(0, Math.max(0, cfg.maxOutputBytes - stdout.length));
          stdoutOverflow = true;
        } else {
          stdout += text;
        }
      } else if (stderrOverflow) {
        return;
      } else if (stderr.length + text.length > cfg.maxOutputBytes) {
        stderr += text.slice(0, Math.max(0, cfg.maxOutputBytes - stderr.length));
        stderrOverflow = true;
      } else {
        stderr += text;
      }
    };
    child.stdout.on('data', (c) => append(c, 'stdout'));
    child.stderr.on('data', (c) => append(c, 'stderr'));

    entry.timer = setTimeout(() => {
      if (TERMINAL.has(task.status)) return;
      entry.timedOut = true;
      try {
        child.kill('SIGKILL');
      } catch {
        // ignore
      }
    }, spec.timeoutMs);

    // 凭据租约到期即终止执行（凭据仅任务期内有效）
    if (spec.credential) {
      const remainMs = Math.max(0, Date.parse(spec.credential.expiresAt) - Date.now());
      entry.credentialTimer = setTimeout(() => {
        if (TERMINAL.has(task.status)) return;
        entry.credentialExpired = true;
        try {
          child.kill('SIGKILL');
        } catch {
          // ignore
        }
      }, remainMs);
      if (typeof entry.credentialTimer.unref === 'function') entry.credentialTimer.unref();
    }

    let settled = false;
    const onDone = (code, signal, spawnError) => {
      if (settled) return;
      settled = true;
      if (entry.timer) clearTimeout(entry.timer);
      if (entry.credentialTimer) clearTimeout(entry.credentialTimer);
      const durationMs = Date.now() - startedAtMs;
      const mask = (text) => (redact ? redact.text(text) : text);
      try {
        task.logs = { stdout: mask(tail(stdout, 8000)), stderr: mask(tail(stderr, 8000)) };
        if (stdoutOverflow || stderrOverflow) {
          task.warnings = [...(task.warnings || []), '输出超过上限，已截断'];
        }
        if (entry.cancelled) {
          task.status = 'CANCELLED';
          task.errorCode = 'CANCELLED';
          task.error = '任务已取消';
        } else if (entry.credentialExpired) {
          task.status = 'FAILED';
          task.errorCode = 'CREDENTIAL_EXPIRED';
          task.error = '凭据租约到期，任务被终止';
        } else if (entry.timedOut) {
          task.status = 'TIMEOUT';
          task.errorCode = 'TIMEOUT';
          task.error = `执行超过 ${spec.timeoutMs}ms 被终止`;
        } else if (spawnError) {
          task.status = 'FAILED';
          task.errorCode = 'SCRIPT_ERROR';
          task.error = `运行时启动失败：${spawnError.message}`;
        } else if (stderr.includes('SDP_SANDBOX_VIOLATION')) {
          task.status = 'FAILED';
          task.errorCode = 'POLICY_VIOLATION';
          const marker = stderr.split('\n').find((l) => l.includes('SDP_SANDBOX_VIOLATION')) || '';
          task.error = mask(marker.trim().slice(0, 500)) || '触发运行期安全防护';
        } else if (code !== 0) {
          task.status = 'FAILED';
          task.errorCode = 'SCRIPT_ERROR';
          task.error = (signal ? `脚本被信号 ${signal} 终止` : `脚本退出码 ${code}`) +
            (stderr.trim() ? `：${mask(tail(stderr.trim(), 500))}` : '');
        } else {
          this.collectSuccess(task, spec, stdout, redact);
        }
        task.finishedAt = now();
        task.durationMs = durationMs;
        if (task.credential) task.credential.revokedAt = task.finishedAt;
        this.store.save(task);
      } finally {
        // 即时回收：零覆盖后删除凭据文件，并释放内存中的明文
        if (credentialFile) shredCredentialFile(credentialFile);
        spec.credential = null;
        this.store.removeTaskDir(task.taskId);
        this.active.delete(task.taskId);
        this.schedule();
      }
    };

    child.on('error', (err) => onDone(null, null, err));
    child.on('close', (code, signal) => onDone(code, signal, null));
  }

  collectSuccess(task, spec, stdout, redact = null) {
    const parsed = parseResultOutput(stdout);
    if (parsed === null) {
      task.status = 'FAILED';
      task.errorCode = 'OUTPUT_INVALID';
      task.error = '脚本未在最后一行输出可解析的 JSON 结果';
      return;
    }
    let rows;
    let watermarkHint = null;
    let warnings = [];
    if (Array.isArray(parsed)) {
      rows = parsed;
    } else if (parsed && typeof parsed === 'object') {
      rows = parsed.rows !== undefined ? parsed.rows : parsed.data;
      watermarkHint = parsed.watermarkHint !== undefined ? parsed.watermarkHint : null;
      warnings = asStringArray(parsed.warnings);
    } else {
      rows = null;
    }
    if (!Array.isArray(rows)) {
      task.status = 'FAILED';
      task.errorCode = 'OUTPUT_INVALID';
      task.error = '结果 JSON 必须为行数组或包含 rows 数组的对象';
      return;
    }
    for (const row of rows) {
      if (!row || typeof row !== 'object' || Array.isArray(row)) {
        task.status = 'FAILED';
        task.errorCode = 'OUTPUT_INVALID';
        task.error = '结果行的每一项必须为 JSON 对象';
        return;
      }
    }
    if (rows.length > this.config.maxRows) {
      rows = rows.slice(0, this.config.maxRows);
      warnings.push(`结果行数超过上限 ${this.config.maxRows} 行，已截断`);
    }
    // 全量脱敏：结果行（含嵌套字段与键名）、告警、水位线提示均不得携带凭据明文
    const safeRows = redact ? rows.map((row) => redact.deep(row)) : rows;
    const safeWarnings = redact ? warnings.map((w) => redact.text(w)) : warnings;
    const safeWatermark = redact && typeof watermarkHint === 'string' ? redact.text(watermarkHint) : watermarkHint;
    const rowCount = safeRows.length;
    task.schema = inferSchema(safeRows);
    task.previewRows = safeRows.slice(0, this.config.previewRowLimit);
    task.watermarkHint = safeWatermark === undefined ? null : safeWatermark;
    task.warnings = [...(task.warnings || []), ...safeWarnings];
    task.rowCount = rowCount;

    const needArtifact = spec.mode === 'execute' || rowCount > this.config.inlineRowLimit;
    if (needArtifact) {
      const file = this.store.artifactPath(task.taskId);
      const jsonl = safeRows.map((r) => JSON.stringify(r)).join('\n') + (rowCount > 0 ? '\n' : '');
      fs.writeFileSync(file, jsonl, 'utf8');
      const bytes = Buffer.byteLength(jsonl, 'utf8');
      const ttlHours = this.config.artifactTtlHours;
      task.artifact = {
        type: 'jsonl',
        file: path.basename(file),
        sha256: sha256(jsonl),
        bytes,
        rowCount,
        ttlHours,
        expiresAt: new Date(Date.now() + ttlHours * 3600 * 1000).toISOString()
      };
    } else {
      task.rows = safeRows;
    }
    task.status = 'SUCCEEDED';
    task.errorCode = null;
    task.error = null;
  }

  readArtifact(taskId) {
    const task = this.store.get(taskId);
    if (!task || !task.artifact) return null;
    try {
      return fs.readFileSync(this.store.artifactPath(taskId), 'utf8');
    } catch {
      return null;
    }
  }

  cleanup() {
    return this.store.cleanup({
      taskTtlHours: this.config.taskTtlHours,
      artifactTtlHours: this.config.artifactTtlHours
    });
  }

  shutdown() {
    for (const entry of this.active.values()) {
      entry.cancelled = true;
      try {
        entry.child.kill('SIGKILL');
      } catch {
        // ignore
      }
    }
  }
}

export { defaultConfig as sandboxConfig };
