"""
SDP 沙箱运行期防护（Python3 运行时，M4.1）：由 PYTHONPATH 注入的 sitecustomize 自动加载。
- 网络白名单：socket 连接与域名解析仅允许命中 SDP_NETWORK_WHITELIST 的主机；
- 子进程禁用：os.system / os.popen / os.exec* / os.spawn* / os.fork / subprocess.* 一律拒绝；
- 违规时向 stderr 输出 SDP_SANDBOX_VIOLATION 标记并抛出 PermissionError，由 runner 判定 POLICY_VIOLATION。
说明：M4.1 为无容器本地最小闭环；容器级隔离（seccomp / 只读根文件系统 / NetworkPolicy）随 M4.2 沙箱集群化补齐。
"""
import os
import sys
import json


def _load_whitelist():
    raw = os.environ.get('SDP_NETWORK_WHITELIST', '[]')
    try:
        items = json.loads(raw)
        return [str(h).strip().lower() for h in items if str(h).strip()]
    except Exception:
        return []


_WHITELIST = _load_whitelist()
# 白名单按域名声明时，DNS 解析后的 IP 在 connect 阶段会被再次校验；
# 记录白名单主机已解析出的 IP（仅当前任务进程内），避免合法域名因解析后连接 IP 被误拦。
_RESOLVED_ALLOWED_IPS = set()
_MAX_RESOLVED_IPS = 256


def _host_allowed(host):
    h = str(host or '').strip().lower().strip('[]')
    if not h:
        return False
    for item in _WHITELIST:
        if item == h:
            return True
        if item.startswith('*.') and h.endswith(item[1:]):
            return True
    return False


def _ip_allowed(host):
    h = str(host or '').strip().lower().strip('[]')
    return bool(h) and h in _RESOLVED_ALLOWED_IPS


def _remember_resolved(results):
    try:
        for info in results:
            if not isinstance(info, tuple) or len(info) < 5:
                continue
            sockaddr = info[4]
            if not isinstance(sockaddr, tuple) or not sockaddr:
                continue
            ip = str(sockaddr[0]).strip().lower().strip('[]')
            if ip and len(_RESOLVED_ALLOWED_IPS) < _MAX_RESOLVED_IPS:
                _RESOLVED_ALLOWED_IPS.add(ip)
    except Exception:
        pass


def _violation(msg):
    try:
        sys.stderr.write('SDP_SANDBOX_VIOLATION: ' + msg + '\n')
        sys.stderr.flush()
    except Exception:
        pass
    raise PermissionError('SDP_SANDBOX_VIOLATION: ' + msg)


def _install_socket_guard():
    try:
        import socket
    except Exception:
        return

    def _host_of(address):
        if isinstance(address, tuple) and address:
            return address[0]
        return ''

    orig_connect = socket.socket.connect
    orig_connect_ex = socket.socket.connect_ex
    orig_getaddrinfo = socket.getaddrinfo

    def _connect(self, address):
        host = _host_of(address)
        if not _host_allowed(host) and not _ip_allowed(host):
            _violation('网络访问被拒绝（不在白名单）：' + str(host))
        return orig_connect(self, address)

    def _connect_ex(self, address):
        host = _host_of(address)
        if not _host_allowed(host) and not _ip_allowed(host):
            _violation('网络访问被拒绝（不在白名单）：' + str(host))
        return orig_connect_ex(self, address)

    def _getaddrinfo(host, *args, **kwargs):
        if isinstance(host, (bytes, bytearray)):
            host = host.decode('utf-8', 'ignore')
        if host and not _host_allowed(host):
            _violation('域名解析被拒绝（不在白名单）：' + str(host))
        results = orig_getaddrinfo(host, *args, **kwargs)
        if host:
            _remember_resolved(results)
        return results

    socket.socket.connect = _connect
    socket.socket.connect_ex = _connect_ex
    socket.getaddrinfo = _getaddrinfo


def _install_process_guard():
    def _deny(*args, **kwargs):
        _violation('禁止启动子进程/执行系统命令')

    try:
        import subprocess
        subprocess.Popen = _deny
        subprocess.run = _deny
        subprocess.call = _deny
        subprocess.check_call = _deny
        subprocess.check_output = _deny
    except Exception:
        pass
    try:
        os.system = _deny
        os.popen = _deny
        for name in ('execv', 'execve', 'execl', 'execle', 'execlp', 'execlpe',
                     'execvp', 'execvpe', 'spawnv', 'spawnve', 'spawnl', 'spawnle',
                     'spawnlp', 'spawnlpe', 'spawnvp', 'spawnvpe', 'fork'):
            if hasattr(os, name):
                setattr(os, name, _deny)
    except Exception:
        pass


_install_socket_guard()
_install_process_guard()
