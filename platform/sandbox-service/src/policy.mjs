/**
 * 沙箱安全准入策略（M4.1）：
 * 1) 依赖白名单（声明式依赖必须在白名单内，运行时镜像按同一清单预置）；
 * 2) 危险 API / 系统命令 / 动态执行 / 低级网络模块静态扫描（定位到行列）；
 * 3) 内网与云元数据地址一律拦截；外网地址必须命中任务网络白名单；
 * 4) 硬编码凭据字面量拦截（凭据只能经任务参数注入，不落脚本）。
 * 运行期另有 sitecustomize.py / node_guard.cjs 做同口径兜底。
 */

export const DEPENDENCY_WHITELIST = {
  python: new Set([
    'requests', 'urllib3', 'pandas', 'numpy', 'pyyaml', 'dateutil', 'python-dateutil',
    'beautifulsoup4', 'bs4', 'lxml', 'openpyxl', 'pytz', 'simplejson'
  ]),
  node: new Set([
    'axios', 'lodash', 'dayjs', 'cheerio', 'csv-parse', 'jsonpath', 'node-fetch', 'uuid'
  ])
};

const PRIVATE_HOST_RE = /^(localhost|127\.|10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.|169\.254\.|0\.0\.0\.0|::1|metadata\.google\.internal)/i;

const PY_DANGEROUS = [
  { re: /\bos\.(system|popen|execv\w*|execl\w*|spawn\w*|fork|kill)\s*\(/g, code: 'PY-DANGER-001', msg: '禁止调用系统命令/进程控制 API' },
  { re: /\bsubprocess\b/g, code: 'PY-DANGER-002', msg: '禁止使用 subprocess 执行子进程' },
  { re: /\b(ctypes|cffi)\b/g, code: 'PY-DANGER-003', msg: '禁止使用原生扩展/FFI' },
  { re: /\b__import__\s*\(|\bimportlib\b/g, code: 'PY-DANGER-004', msg: '禁止动态导入模块' },
  { re: /\b(pickle|marshal|shelve)\.loads?\b/g, code: 'PY-DANGER-005', msg: '禁止反序列化不可信数据' },
  { re: /\b(eval|exec|compile)\s*\(/g, code: 'PY-DANGER-006', msg: '禁止动态执行代码' },
  { re: /\bsocket\s*\.\s*(socket|create_connection)\b|\bimport\s+socket\b|\bfrom\s+socket\s+import\b/g, code: 'PY-DANGER-007', msg: '禁止直接使用 socket，联网请使用白名单 HTTP 客户端' },
  { re: /\bpty\.spawn\b/g, code: 'PY-DANGER-008', msg: '禁止伪终端操作' },
  { re: /\bshutil\.rmtree\b/g, code: 'PY-DANGER-009', msg: '禁止删除目录' },
  { re: /\bopen\s*\(\s*["']\/(etc|proc|sys|dev|root)\b/g, code: 'PY-DANGER-010', msg: '禁止访问系统敏感路径' }
];

const NODE_DANGEROUS = [
  { re: /\bchild_process\b/g, code: 'JS-DANGER-001', msg: '禁止使用 child_process 执行子进程' },
  { re: /\bprocess\.(binding|dlopen)\b/g, code: 'JS-DANGER-002', msg: '禁止调用 Node 内部绑定/原生扩展' },
  { re: /\bnew\s+Function\s*\(|\beval\s*\(/g, code: 'JS-DANGER-003', msg: '禁止动态执行代码' },
  { re: /require\s*\(\s*["'](vm|worker_threads|cluster|inspector|dgram|net|tls|http2|dns)["']\s*\)/g, code: 'JS-DANGER-004', msg: '禁止直接使用低级网络/进程模块' },
  { re: /\bfs\.(rm|rmdir|unlink|chmod|chown)\w*\s*\(/g, code: 'JS-DANGER-005', msg: '禁止删除文件/修改权限' }
];

const SECRET_LITERAL_RE = /(password|passwd|secret|token|api[_-]?key|access[_-]?key|authorization)\s*[:=]\s*['"][^'"\n]{4,}['"]/gi;
const SECRET_KEY_RE = /(AKIA[0-9A-Z]{16}|-----BEGIN [A-Z ]*PRIVATE KEY-----)/g;
const URL_RE = /https?:\/\/([^\s'"`)\]}]+)/g;
const TRAVERSAL_RE = /(^|['"\s])\.\.\//g;

function lineColOf(text, index) {
  const before = text.slice(0, index);
  const line = before.split('\n').length;
  const col = index - before.lastIndexOf('\n');
  return { line, col };
}

export function hostAllowed(host, whitelist) {
  const h = String(host || '').trim().toLowerCase().replace(/^\[|\]$/g, '');
  if (!h) return false;
  return (whitelist || []).some((raw) => {
    const item = String(raw || '').trim().toLowerCase();
    if (!item) return false;
    if (item === h) return true;
    if (item.startsWith('*.')) return h.endsWith(item.slice(1));
    return false;
  });
}

function extractHost(urlHostPort) {
  const raw = String(urlHostPort || '').trim();
  const withoutAuth = raw.includes('@') ? raw.slice(raw.lastIndexOf('@') + 1) : raw;
  const host = withoutAuth.split('/')[0];
  if (host.startsWith('[')) {
    const end = host.indexOf(']');
    return end > 0 ? host.slice(1, end) : host;
  }
  return host.split(':')[0];
}

function scanPatterns(text, patterns, findings) {
  for (const p of patterns) {
    p.re.lastIndex = 0;
    let m;
    while ((m = p.re.exec(text)) !== null) {
      const { line, col } = lineColOf(text, m.index);
      findings.push({ severity: 'error', code: p.code, message: p.msg, line, col });
      if (p.re.lastIndex === m.index) p.re.lastIndex += 1;
    }
  }
}

/**
 * 静态安全准入扫描。
 * @param {{runtime: string, script: string, dependencyManifest?: string[], networkWhitelist?: string[]}} input
 * @param {{enforceWhitelist?: boolean}} options enforceWhitelist=true 时外网地址必须命中任务白名单
 */
export function staticScan(input, options = {}) {
  const runtime = String(input.runtime || '').toLowerCase();
  const script = String(input.script || '');
  const findings = [];
  const enforceWhitelist = options.enforceWhitelist === true;
  const whitelist = (input.networkWhitelist || []).map((x) => String(x).trim().toLowerCase()).filter(Boolean);

  if (runtime !== 'python' && runtime !== 'node') {
    findings.push({ severity: 'error', code: 'RT-001', message: 'runtime 仅支持 python / node', line: 1, col: 1 });
    return { ok: false, findings };
  }
  if (!script.trim()) {
    findings.push({ severity: 'error', code: 'SCRIPT-001', message: '脚本内容不能为空', line: 1, col: 1 });
  }

  // 1) 依赖白名单
  const allowedDeps = DEPENDENCY_WHITELIST[runtime];
  for (const raw of input.dependencyManifest || []) {
    const dep = String(raw || '').trim();
    if (!dep) continue;
    const name = dep.split(/[<>=!~\[\s]/)[0].toLowerCase();
    if (!allowedDeps.has(name)) {
      findings.push({ severity: 'error', code: 'DEP-001', message: `依赖不在白名单内：${dep}`, line: 1, col: 1 });
    }
  }

  // 2) 危险 API / 敏感字面量 / 路径穿越
  scanPatterns(script, runtime === 'python' ? PY_DANGEROUS : NODE_DANGEROUS, findings);
  scanPatterns(script, [{ re: SECRET_LITERAL_RE, code: 'SEC-001', msg: '禁止在脚本中硬编码凭据（请通过任务参数注入）' }], findings);
  scanPatterns(script, [{ re: SECRET_KEY_RE, code: 'SEC-002', msg: '检测到疑似密钥/私钥字面量' }], findings);
  scanPatterns(script, [{ re: TRAVERSAL_RE, code: 'FS-001', msg: '检测到相对路径穿越（../），请仅访问任务工作目录' }], findings);

  // 3) 网络地址扫描
  URL_RE.lastIndex = 0;
  let m;
  const seenHosts = new Set();
  while ((m = URL_RE.exec(script)) !== null) {
    const host = extractHost(m[1]).toLowerCase();
    if (!host || seenHosts.has(`${host}:${m.index}`)) continue;
    seenHosts.add(`${host}:${m.index}`);
    const { line, col } = lineColOf(script, m.index);
    if (PRIVATE_HOST_RE.test(host)) {
      findings.push({ severity: 'error', code: 'NET-002', message: `禁止访问内网或云元数据地址：${host}`, line, col });
      continue;
    }
    if (whitelist.length > 0 && !hostAllowed(host, whitelist)) {
      findings.push({ severity: 'error', code: 'NET-001', message: `外网地址未在网络白名单内：${host}`, line, col });
    } else if (enforceWhitelist && whitelist.length === 0) {
      findings.push({ severity: 'error', code: 'NET-001', message: `声明了外网地址但任务未配置网络白名单：${host}`, line, col });
    } else if (!enforceWhitelist && whitelist.length === 0) {
      findings.push({ severity: 'warning', code: 'NET-003', message: `声明了外网地址，执行时需在任务网络白名单内放行：${host}`, line, col });
    }
  }

  // 4) 结果输出提示（非阻塞）
  const hasOutput = runtime === 'python' ? /\bprint\s*\(/.test(script) : /\bconsole\.log\s*\(/.test(script);
  if (!hasOutput) {
    findings.push({ severity: 'warning', code: 'OUT-001', message: '脚本未检测到结果输出（最后一行需输出 JSON 结果）', line: 1, col: 1 });
  }

  const ok = !findings.some((f) => f.severity === 'error');
  return { ok, findings };
}

export function parseDependencyName(dep) {
  return String(dep || '').trim().split(/[<>=!~\[\s]/)[0].toLowerCase();
}
