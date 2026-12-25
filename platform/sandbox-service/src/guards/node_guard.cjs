'use strict';
/**
 * SDP 沙箱运行期防护（Node 运行时，M4.1）：以 `node --require` 预加载。
 * - 网络白名单：net/tls/http 连接与 dns.lookup 仅允许命中 SDP_NETWORK_WHITELIST 的主机；
 * - 子进程禁用：child_process.* 一律拒绝；
 * - 违规时向 stderr 输出 SDP_SANDBOX_VIOLATION 并抛错，由 runner 判定 POLICY_VIOLATION。
 * 文件系统由 Node 权限模型（--permission --allow-fs-read/--allow-fs-write）限定在工作目录。
 */
const net = require('net');
const dns = require('dns');
const cp = require('child_process');

let whitelist = [];
try {
  whitelist = JSON.parse(process.env.SDP_NETWORK_WHITELIST || '[]')
    .map((h) => String(h).trim().toLowerCase())
    .filter(Boolean);
} catch {
  whitelist = [];
}

// 白名单按域名声明时，dns.lookup 解析后的 IP 在 net.connect 阶段会被再次校验；
// 记录白名单主机已解析出的 IP（仅当前任务进程内），避免合法域名因解析后连接 IP 被误拦。
const resolvedAllowedIps = new Set();
const MAX_RESOLVED_IPS = 256;

function rememberAddress(addr) {
  const ip = String(addr || '').trim().toLowerCase().replace(/^\[|\]$/g, '');
  if (ip && resolvedAllowedIps.size < MAX_RESOLVED_IPS) resolvedAllowedIps.add(ip);
}

function rememberResult(result) {
  if (!result) return;
  if (Array.isArray(result)) {
    for (const item of result) rememberAddress(typeof item === 'string' ? item : item && item.address);
    return;
  }
  if (typeof result === 'string') {
    rememberAddress(result);
    return;
  }
  if (typeof result === 'object') rememberAddress(result.address);
}

function allowed(host) {
  const h = String(host || '').trim().toLowerCase().replace(/^\[|\]$/g, '');
  if (!h) return false;
  if (resolvedAllowedIps.has(h)) return true;
  return whitelist.some((item) => item === h || (item.startsWith('*.') && h.endsWith(item.slice(1))));
}

function violation(msg) {
  try {
    process.stderr.write('SDP_SANDBOX_VIOLATION: ' + msg + '\n');
  } catch {
    // ignore
  }
  const err = new Error('SDP_SANDBOX_VIOLATION: ' + msg);
  err.code = 'SDP_SANDBOX_VIOLATION';
  throw err;
}

function hostFromConnectArgs(args) {
  const first = args[0];
  // Node 24 的 net.connect 会把 normalizeArgs 结果作为数组传入
  if (Array.isArray(first)) {
    return hostFromConnectArgs(first);
  }
  if (first && typeof first === 'object') {
    if (first.path) return '';
    return String(first.host || 'localhost');
  }
  if (typeof first === 'string') {
    return '';
  }
  const second = args[1];
  if (typeof second === 'string') return second;
  if (second && typeof second === 'object' && typeof second.host === 'string') return second.host;
  return 'localhost';
}

const origConnect = net.Socket.prototype.connect;
net.Socket.prototype.connect = function guardedConnect(...args) {
  const host = hostFromConnectArgs(args);
  if (!host || !allowed(host)) {
    violation('网络访问被拒绝（不在白名单）：' + (host || 'unix-socket'));
  }
  return origConnect.apply(this, args);
};

const origLookup = dns.lookup.bind(dns);
dns.lookup = function guardedLookup(hostname, options, callback) {
  let opts = options;
  let cb = callback;
  if (typeof options === 'function') {
    cb = options;
    opts = undefined;
  }
  if (hostname && !allowed(hostname)) {
    violation('域名解析被拒绝（不在白名单）：' + String(hostname));
  }
  if (typeof cb !== 'function') {
    return opts === undefined ? origLookup(hostname, cb) : origLookup(hostname, opts, cb);
  }
  const wrapped = function guardedLookupCallback(err, address) {
    if (!err) {
      if (opts && opts.all) rememberResult(address);
      else rememberAddress(address);
    }
    return cb.apply(this, arguments);
  };
  return opts === undefined ? origLookup(hostname, wrapped) : origLookup(hostname, opts, wrapped);
};

if (dns.promises && typeof dns.promises.lookup === 'function') {
  const origPromiseLookup = dns.promises.lookup.bind(dns.promises);
  dns.promises.lookup = async function guardedPromiseLookup(hostname, options) {
    if (hostname && !allowed(hostname)) {
      violation('域名解析被拒绝（不在白名单）：' + String(hostname));
    }
    const result = await origPromiseLookup(hostname, options);
    rememberResult(result);
    return result;
  };
}

for (const fn of ['spawn', 'spawnSync', 'exec', 'execSync', 'execFile', 'execFileSync', 'fork']) {
  if (typeof cp[fn] === 'function') {
    cp[fn] = function denied() {
      violation('禁止启动子进程/执行系统命令');
    };
  }
}
