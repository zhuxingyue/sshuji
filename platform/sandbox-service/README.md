# sandbox-service

SDP 数据采集平台 · M4.1 脚本沙箱执行服务（独立进程，零依赖 Node.js >= 20，默认端口 3090）。

负责「脚本工作台 / AI_SCRIPT 真实执行」的运行隔离：

- **双运行时**：`python`（python3，仅标准库 + 白名单三方包预置镜像）、`node`（Node 权限模型 `--permission` + 预加载 `node_guard.cjs`）；
- **静态准入（提交即扫，失败 422）**：危险 API / 系统命令 / 动态执行 / 低级网络模块 / 硬编码凭据 / 路径穿越 / 内网与云元数据地址 / 外网白名单 / 依赖白名单；
- **运行期防护**：Python 经 `PYTHONPATH` 注入 `sitecustomize.py`（socket + 子进程拦截），Node 经 `--require node_guard.cjs`（net/dns + 子进程拦截）+ `--allow-fs-read/--allow-fs-write` 限定工作目录；
- **任务协议**：异步提交 → 轮询状态 → 取结果包（Result Envelope）；支持取消、超时（SIGKILL）、并发上限；
- **产物区**：结果行数超过内联上限（默认 200）或 `mode=execute` 时写 `data/artifacts/<taskId>.jsonl`，返回 `sha256 / bytes / rowCount / ttlHours / expiresAt`，按 TTL 清理；
- **凭据短期注入（sandbox-credential-vault）**：平台按 `credentialId` 签发任务级租约（`leaseId` + 短 TTL），沙箱仅内存解密、只把 authType 声明字段写入工作目录只读文件 `credentials.json`（`0400`），环境变量仅放元数据；stdout/stderr/error/warnings/结果行/产物 JSONL 全量脱敏（掩码 `******`，含 base64 等派生值）；任务结束（成功/失败/超时/取消/中断）或租约到期即时零覆盖删除并标记 `revokedAt`；
- **不直连业务库/结果库**：凭据与参数由平台经任务请求注入，脚本不得硬编码凭据。

> 说明：M4.1 为无容器本地最小闭环；容器级隔离（seccomp / 只读根文件系统 / NetworkPolicy / K8s 调度）随 M4.2 候选池 `sandbox-cluster`、`sandbox-scheduler` 补齐。

## 启动与配置

```bash
cd platform/sandbox-service
cp .env.example .env    # 生产必须配置 SDP_SANDBOX_TOKEN，且与 sdp-back 的 sdp.sandbox.token 一致
npm start               # node --env-file-if-exists=.env src/server.mjs
npm test                # node --test test/*.test.mjs（21 项自测，覆盖正常/拦截/越权/超时/取消/产物/域名解析 IP 放行/凭据注入与脱敏）
```

`.env.example` 包含端口、令牌、数据目录、并发/超时/输出/行数上限、凭据租约上限、产物与任务 TTL。

## HTTP 协议

除 `/health` 外均需请求头 `X-Sandbox-Token`（服务端未配置令牌时仅本地开发可用并打印 `token=open(dev)`）。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/health` | 服务状态、令牌开关、双运行时可用性、凭据保险箱能力、并发占用 |
| POST | `/api/v1/sandbox/tasks` | 提交任务，返回 `202 {taskId,status,runtime,mode,timeoutMs,credentialInjected,createdAt}`；参数非法或凭据租约无效 `400`；静态准入失败 `422 {code:'STATIC_CHECK_FAILED',findings}` |
| GET | `/api/v1/sandbox/tasks` | 最近任务列表（`?limit=1..100`） |
| GET | `/api/v1/sandbox/tasks/:id` | 任务摘要（状态/错误码/行数/耗时/产物引用/静态检查告警/凭据元数据，不含任何字段取值） |
| GET | `/api/v1/sandbox/tasks/:id/result` | 结果包（成功为 Result Envelope，失败含 `errorCode/error/findings`） |
| GET | `/api/v1/sandbox/tasks/:id/artifact` | 下载 JSONL 产物（超过 TTL 返回 404） |
| POST | `/api/v1/sandbox/tasks/:id/cancel` | 取消排队/运行中任务 |

### 提交任务请求体

```json
{
  "runtime": "python",
  "mode": "dry_run",
  "script": "...",
  "params": { "region": "east" },
  "inputRows": [{ "id": 1 }],
  "dependencyManifest": ["requests"],
  "networkWhitelist": ["api.example.com"],
  "timeoutMs": 30000,
  "credential": {
    "leaseId": "clease_9f2a...",
    "credentialId": "CRD202601010001",
    "authType": "API_KEY",
    "fields": { "in": "header", "name": "X-Api-Key", "value": "***" },
    "secretKeys": ["value"],
    "scope": "SCRIPT_TEST",
    "expiresAt": "2026-01-01T00:05:00.000Z"
  }
}
```

- `mode`：`dry_run`（试运行，小结果内联返回 `rows`）/ `execute`（正式执行，结果一律落产物区，仅返回预览）。
- `networkWhitelist`：外网白名单，未命中或声明内网/元数据地址一律拒绝；留空则不允许任何外网访问。
- `credential`（可选）：平台签发的任务级短期凭据租约；`expiresAt` 已过期（`CREDENTIAL_EXPIRED`）、有效期超过 `SANDBOX_MAX_CREDENTIAL_TTL_MS`（`CREDENTIAL_TTL_EXCEEDED`）或 `secretKeys` 未在 `fields` 中声明（`CREDENTIAL_REJECTED`）均 `400` 拒绝；排队期间过期则不执行，运行中到期立即终止。

### 结果包（Result Envelope，对齐 Phase2.5 §13.5）

```json
{
  "taskId": "sbx_...",
  "runtime": "python",
  "mode": "dry_run",
  "status": "SUCCEEDED",
  "rowCount": 300,
  "schema": [{ "name": "id", "type": "number" }],
  "previewRows": [{ "id": 1 }],
  "watermarkHint": "2026-01-01T00:00:00Z",
  "warnings": [],
  "rows": [],
  "artifact": { "type": "jsonl", "file": "sbx_x.jsonl", "sha256": "...", "bytes": 10240, "rowCount": 300, "ttlHours": 24, "expiresAt": "...", "downloadUrl": "/api/v1/sandbox/tasks/sbx_x/artifact" },
  "durationMs": 112
}
```

### 脚本契约

- 入参：环境变量 `SDP_PARAMS`（JSON）、`SDP_INPUT_FILE`（`input.json`，含 `params/inputRows/taskId/mode`）、`SDP_TASK_ID`、`SDP_DRY_RUN`、`SDP_NETWORK_WHITELIST`；
- 凭据（平台绑定凭证时）：`SDP_CREDENTIAL_FILE`（只读 `credentials.json`，含 `fields/secretKeys/authType/expiresAt`）、`SDP_CREDENTIAL_REF`、`SDP_CREDENTIAL_LEASE_ID`、`SDP_CREDENTIAL_AUTH_TYPE`、`SDP_CREDENTIAL_SECRET_KEYS`、`SDP_CREDENTIAL_EXPIRES_AT`；环境变量中**不含任何秘密取值**，脚本不得打印/回传凭据（输出会被自动脱敏为 `******`）；
- 出参：stdout **最后一行输出 JSON**，为行数组 `[...]` 或 `{"rows":[...], "watermarkHint": ..., "warnings": [...]}`；调试日志可写在前面；
- 错误码：`POLICY_VIOLATION`（运行期防护）、`TIMEOUT`、`CANCELLED`、`SCRIPT_ERROR`（非零退出）、`OUTPUT_INVALID`（输出非 JSON 对象数组）、`CREDENTIAL_EXPIRED`（凭据租约过期）、`INTERRUPTED`（服务重启中断）。

## 目录结构

```
sandbox-service/
├── package.json
├── .env.example
├── src/
│   ├── config.mjs        # 端口/令牌/上限/TTL
│   ├── policy.mjs        # 静态准入扫描 + 依赖/主机白名单
│   ├── credential.mjs    # 凭据租约校验、只读注入、全量脱敏、零覆盖回收
│   ├── store.mjs         # 任务记录、产物与工作目录管理、TTL 清理
│   ├── runner.mjs        # 队列/并发/执行/解析/结果包/取消/超时
│   ├── server.mjs        # HTTP 路由与令牌校验
│   └── guards/
│       ├── python_guard/sitecustomize.py
│       └── node_guard.cjs
├── test/sandbox.test.mjs
└── data/                 # 运行期生成：tasks/ artifacts/ work/
```

## 清理与边界

- 任务记录保留 72h，产物保留 24h，工作目录任务结束即删（另有 24h 兜底清理）；
- 服务重启后未结束的任务标记 `FAILED / INTERRUPTED`；
- 凭据文件仅存在于任务工作目录，任务结束即零覆盖删除；任务记录只保留 `leaseId/credentialId/authType/scope/secretKeys/expiresAt/revokedAt`，**永不落字段取值**；
- M4.1 不包含：容器镜像与依赖预装、集群调度、浏览器沙箱（`sandbox-browser`）。
