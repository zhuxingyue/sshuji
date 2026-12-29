#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""主链路接口冒烟门禁（Phase2.11 §7.2）：需求 → 数据源 → 映射 → 任务 → 执行 → 结果 + 越权用例。

用法：
    python3 platform/scripts/smoke-main-link.py

环境变量（均可选）：
    SDP_SMOKE_BASE         平台接口前缀，默认 http://127.0.0.1:8080/api/v1
    SDP_SMOKE_ADMIN        管理员账号，默认 admin
    SDP_SMOKE_ADMIN_PWD    管理员口令，默认 admin123
    SDP_SMOKE_ANALYST      低权限账号，默认 analyst
    SDP_SMOKE_ANALYST_PWD  低权限口令，默认 analyst123
    SDP_SMOKE_MOCK_PORT    脚本自带 mock 数据服务端口，默认 18999
    SDP_SMOKE_KEEP         置 1 时保留本次演示数据（默认尽力清理）

退出码：0 = 全部通过；1 = 存在失败项（门禁阻断）。
约定：仅依赖 Python 标准库；每迭代必跑；覆盖主链路 6 步、越权红线与 AU-05（调试不入库）/
AU-08（exec_type 记录）两条验收红线，不覆盖业务细节（业务细节由各迭代端到端脚本覆盖）。
"""
import json
import os
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, HTTPServer

BASE = os.environ.get("SDP_SMOKE_BASE", "http://127.0.0.1:8080/api/v1").rstrip("/")
ADMIN = os.environ.get("SDP_SMOKE_ADMIN", "admin")
ADMIN_PWD = os.environ.get("SDP_SMOKE_ADMIN_PWD", "admin123")
ANALYST = os.environ.get("SDP_SMOKE_ANALYST", "analyst")
ANALYST_PWD = os.environ.get("SDP_SMOKE_ANALYST_PWD", "analyst123")
MOCK_PORT = int(os.environ.get("SDP_SMOKE_MOCK_PORT", "18999"))
KEEP = os.environ.get("SDP_SMOKE_KEEP", "").strip() not in ("", "0", "false", "False")

TS = time.strftime("%H%M%S")
RESULTS = []
CTX = {}

MOCK_ROWS = [{"k": "SMOKE-1", "n": 1}, {"k": "SMOKE-2", "n": 2}]


class MockHandler(BaseHTTPRequestHandler):
    """最小 mock 数据服务：任何 GET 均返回两行固定数据。"""

    def do_GET(self):  # noqa: N802
        body = json.dumps({"code": 0, "data": {"list": MOCK_ROWS}}, ensure_ascii=False).encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *args):
        pass


def req(method, path, token=None, body=None, timeout=90):
    url = BASE + path
    data = None if body is None else json.dumps(body, ensure_ascii=False).encode("utf-8")
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    request = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(request, timeout=timeout) as resp:
            raw = resp.read().decode("utf-8")
            return resp.status, (json.loads(raw) if raw else {})
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", "ignore")
        try:
            parsed = json.loads(raw) if raw else {}
        except Exception:
            parsed = {"raw": raw}
        return e.code, parsed
    except Exception as e:  # 连接失败等
        return 0, {"raw": str(e)}


def ok(body):
    return isinstance(body, dict) and body.get("code") == 0


def denied(st, body):
    return st == 403 or (isinstance(body, dict) and body.get("code") == 40301)


def check(name, cond, detail=""):
    RESULTS.append((name, bool(cond), detail))
    print(f"[{'PASS' if cond else 'FAIL'}] {name}" + (f" | {detail}" if detail else ""))
    return bool(cond)


def login(username, password):
    st, body = req("POST", "/auth/login", body={"username": username, "password": password})
    if not ok(body):
        print(f"[FAIL] 登录 {username} 失败：http={st} body={str(body)[:200]}")
        sys.exit(1)
    return body["data"]["token"]


def wait_job_log(job_id, token, timeout=90):
    deadline = time.time() + timeout
    last = None
    while time.time() < deadline:
        st, body = req("GET", f"/jobs/{job_id}/logs?page=1&pageSize=5", token)
        if ok(body):
            rows = (body.get("data") or {}).get("list") or []
            if rows:
                last = rows[0]
                if last.get("exec_status") in ("成功", "失败"):
                    return last
        time.sleep(1)
    return last


def wait_results(demand_id, token, expect_min, timeout=45):
    deadline = time.time() + timeout
    rows = []
    while time.time() < deadline:
        st, body = req("GET", f"/results?demandId={demand_id}&pageSize=50", token)
        if ok(body):
            rows = (body.get("data") or {}).get("list") or []
            if len(rows) >= expect_min:
                return rows
        time.sleep(1)
    return rows


def best_effort(label, method, path, token, body=None):
    if KEEP:
        print(f"[SKIP] 保留演示数据：{label}")
        return
    st, resp = req(method, path, token, body)
    if ok(resp):
        print(f"[PASS] 清理：{label}")
    else:
        print(f"[SKIP] 清理未生效（不阻断）：{label} http={st} "
              f"code={resp.get('code') if isinstance(resp, dict) else '-'}")


def main():
    server = HTTPServer(("127.0.0.1", MOCK_PORT), MockHandler)
    threading.Thread(target=server.serve_forever, daemon=True).start()

    print("---- 0. 登录 ----")
    admin_token = login(ADMIN, ADMIN_PWD)
    analyst_token = login(ANALYST, ANALYST_PWD)
    check("管理员与低权限账号登录成功", bool(admin_token) and bool(analyst_token))

    print("---- 1. 越权用例 ----")
    st, body = req("GET", "/scripts", analyst_token)
    check("低权限账号访问脚本工作台被拒(403)", denied(st, body), f"http={st} code={body.get('code')}")
    st, body = req("GET", "/credentials", analyst_token)
    check("低权限账号读取凭证中心被拒(403)", denied(st, body), f"http={st} code={body.get('code')}")
    st, body = req("POST", "/credentials", analyst_token, {
        "credentialName": f"SMOKE-越权-{TS}", "authType": "BASIC",
        "secretConfig": {"username": "u", "password": "p"},
    })
    check("低权限账号变更凭证被拒(403)", denied(st, body), f"http={st} code={body.get('code')}")

    print("---- 2. 需求 ----")
    st, body = req("POST", "/demands", admin_token, {
        "demandName": f"SMOKE-主链路需求-{TS}",
        "authBasis": "主链路冒烟门禁（内部测试数据）",
        "priority": 3,
        "descHtml": "<p>Phase2.11 §7.2 主链路冒烟</p>",
        "fieldList": [
            {"resultField": "k", "sourceField": "k", "dataType": "字符串", "bizMeaning": "键"},
            {"resultField": "n", "sourceField": "n", "dataType": "整数", "bizMeaning": "序号"},
        ],
    })
    demand_id = (body.get("data") or {}).get("demandId") if ok(body) else None
    CTX["demandId"] = demand_id
    if not check("创建需求", bool(demand_id), f"code={body.get('code')} msg={body.get('message')}"):
        return finish(server)
    st, body = req("POST", f"/demands/{demand_id}/approve", admin_token,
                   {"opinion": "主链路冒烟审核通过", "highRiskConfirm": False})
    check("需求审核通过", ok(body), f"code={body.get('code')} msg={body.get('message')}")

    print("---- 3. 数据源 ----")
    st, body = req("POST", "/sources", admin_token, {
        "sourceName": f"SMOKE-主链路源-{TS}",
        "sourceType": "API",
        "connConfig": {"baseUrl": f"http://127.0.0.1:{MOCK_PORT}"},
        "defaultConfig": {"url": "/smoke", "method": "GET", "listPath": "data.list", "maxRows": 10},
        "rateLimit": 5,
        "minInterval": 0,
        "status": "启用",
    })
    source_id = (body.get("data") or {}).get("sourceId") if ok(body) else None
    CTX["sourceId"] = source_id
    if not check("创建 API 数据源", bool(source_id), f"code={body.get('code')} msg={body.get('message')}"):
        return finish(server)
    st, body = req("POST", f"/sources/{source_id}/test", admin_token)
    check("数据源探活成功", ok(body) and (body.get("data") or {}).get("ok") is True,
          f"code={body.get('code')} data={str(body.get('data'))[:160]}")

    print("---- 4. 需求绑定数据源与技术映射 ----")
    st, body = req("POST", f"/demands/{demand_id}/source-bindings", admin_token, {
        "sourceId": source_id,
        "sourceConfig": {"url": "/smoke"},
    })
    binding = body.get("data") or {}
    binding_id = binding.get("demandSourceId")
    CTX["bindingId"] = binding_id
    if not check("需求绑定数据源（首个绑定 sourceKey=default）",
                 ok(body) and bool(binding_id) and binding.get("sourceKey") == "default",
                 f"code={body.get('code')} msg={body.get('message')}"):
        return finish(server)
    st, body = req("PUT", f"/demands/{demand_id}/technical-mappings", admin_token, [
        {"resultField": "k", "sourceField": "k", "dataType": "字符串"},
        {"resultField": "n", "sourceField": "n", "dataType": "整数"},
    ])
    check("补全技术映射", ok(body), f"code={body.get('code')} msg={body.get('message')}")

    print("---- 5. 采集任务 ----")
    st, body = req("POST", "/jobs", admin_token, {
        "demandId": demand_id,
        "demandSourceId": binding_id,
        "jobName": f"SMOKE-主链路任务-{TS}",
        "cronExpr": "0 0 3 * * ?",
        "retryTimes": 0,
        "retryInterval": 0,
        "timeout": 120,
        "concurrency": 1,
        "execTypeDefault": "manual",
        "jobStatus": "停用",
    })
    job = body.get("data") or {}
    job_id = job.get("jobId")
    CTX["jobId"] = job_id
    if not check("按绑定创建采集任务", ok(body) and bool(job_id) and job.get("sourceKey") == "default",
                 f"code={body.get('code')} msg={body.get('message')}"):
        return finish(server)
    st, body = req("GET", f"/jobs/{job_id}", admin_token)
    check("任务详情返回绑定信息",
          ok(body) and ((body.get("data") or {}).get("binding") or {}).get("demandSourceId") == binding_id,
          str((body.get("data") or {}).get("binding"))[:160])

    print("---- 6. 执行 ----")
    st, body = req("POST", f"/jobs/{job_id}/run", admin_token)
    check("触发任务执行", ok(body), f"code={body.get('code')} msg={body.get('message')}")
    log = wait_job_log(job_id, admin_token)
    check("任务执行成功且日志带来源标识",
          log is not None and log.get("exec_status") == "成功"
          and log.get("source_key") == "default" and log.get("source_id") == source_id,
          str(log)[:260])
    check("执行日志记录 exec_type（AU-08）",
          log is not None
          and log.get("exec_type") in ("manual", "api_config", "custom_script", "ai_generated"),
          f"exec_type={(log or {}).get('exec_type')}")

    print("---- 7. 结果 ----")
    rows = wait_results(demand_id, admin_token, len(MOCK_ROWS))
    datas = [r.get("data") or {} for r in rows]
    check("结果落库且行数符合预期", len(datas) >= len(MOCK_ROWS),
          f"rowCount={len(datas)} expect>={len(MOCK_ROWS)}")
    keys = {str(d.get("k")) for d in datas}
    check("结果字段与映射一致", {"SMOKE-1", "SMOKE-2"} <= keys, f"keys={sorted(keys)}")
    st, body = req("GET", f"/demands/{demand_id}", admin_token)
    tables = (body.get("data") or {}).get("resultTables") or []
    default_table = next((t for t in tables if t.get("tableKey") in ("", "default", None)), None)
    check("需求详情结果表已建成", ok(body) and (default_table is None or default_table.get("built") is True),
          f"resultTables={str(tables)[:200]}")

    print("---- 8. 调试不入库红线（AU-05） ----")
    st, body = req("POST", "/scripts", admin_token, {
        "name": f"SMOKE-调试脚本-{TS}",
        "language": "python",
        "content": (
            "import json\n"
            "import os\n"
            "\n"
            "params = json.loads(os.environ.get('SDP_PARAMS', '{}') or '{}')\n"
            "rows = [{'k': 'DRY-1', 'n': 1}, {'k': 'DRY-2', 'n': 2}]\n"
            "print(json.dumps(rows, ensure_ascii=False))\n"
        ),
        "params": {},
        "timeoutMs": 15000,
    })
    script_id = (body.get("data") or {}).get("scriptId") if ok(body) else None
    CTX["scriptId"] = script_id
    if check("创建调试脚本", bool(script_id), f"code={body.get('code')} msg={body.get('message')}"):
        st, body = req("POST", f"/scripts/{script_id}/check", admin_token, {})
        check("调试脚本静态检查通过", ok(body) and (body.get("data") or {}).get("status") in ("PASS", "WARN"),
              f"status={(body.get('data') or {}).get('status')}")
        st, body = req("POST", f"/scripts/{script_id}/dry-run", admin_token, {"params": {}})
        dry = body.get("data") or {}
        check("沙箱试运行成功并返回预览行",
              ok(body) and dry.get("status") == "SUCCEEDED" and len(dry.get("rows") or []) == 2,
              f"status={dry.get('status')} rows={len(dry.get('rows') or [])}")
        st, body = req("GET", f"/scripts/{script_id}/runs?limit=5", admin_token)
        check("试运行仅落试运行记录", ok(body) and len(body.get("data") or []) >= 1,
              f"runs={len(body.get('data') or [])}")
        st, body = req("GET", f"/results?demandId={demand_id}&pageSize=50", admin_token)
        after = (body.get("data") or {}).get("list") or []
        check("调试数据未写入结果表（行数不变）", len(after) == len(rows),
              f"before={len(rows)} after={len(after)}")

    print("---- 9. 清理（尽力而为） ----")
    if script_id:
        best_effort("调试脚本停用", "POST", f"/scripts/{script_id}/disable", admin_token)
        best_effort("调试脚本", "DELETE", f"/scripts/{script_id}", admin_token)
    best_effort("采集任务", "DELETE", f"/jobs/{job_id}", admin_token)
    best_effort("数据源", "DELETE", f"/sources/{source_id}", admin_token)

    return finish(server)


def finish(server):
    try:
        server.shutdown()
    except Exception:
        pass
    total = len(RESULTS)
    passed = sum(1 for _, cond, _ in RESULTS if cond)
    failed = [r for r in RESULTS if not r[1]]
    print("\n---- 汇总 ----")
    print(f"created={json.dumps(CTX, ensure_ascii=False)}")
    print(f"SMOKE RESULT {passed}/{total} passed")
    if failed:
        for name, _, detail in failed:
            print(f"  FAILED: {name} | {detail}")
        return 1
    print("SMOKE ALL PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main())
