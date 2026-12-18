package com.company.sdp.module.openapi.controller;

import com.company.sdp.common.BizException;
import com.company.sdp.common.R;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.module.openapi.application.OpenApiCredentialService;
import com.company.sdp.module.openapi.application.OpenApiGuardService;
import com.company.sdp.module.openapi.entity.ApiCredential;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 迭代二（FR-06）开放 API 管理端：凭据维护、接口文档与在线调试（openapi:manage）。
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/openapi")
@RequiredArgsConstructor
public class OpenApiAdminController {

    private static final Set<String> DEBUG_METHODS = Set.of("GET", "POST", "PUT", "DELETE", "PATCH");

    private final OpenApiCredentialService credentialService;
    private final OpenApiGuardService guardService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    @Value("${sdp.openapi.debug-base-url:http://127.0.0.1:8080}")
    private String debugBaseUrl;

    @GetMapping("/credentials")
    @PreAuthorize("hasAuthority('openapi:manage')")
    public R<List<ApiCredential>> credentials() {
        return R.ok(credentialService.list());
    }

    @PostMapping("/credentials")
    @PreAuthorize("hasAuthority('openapi:manage')")
    public R<ApiCredential> create(@RequestBody ApiCredential input) {
        return R.ok(credentialService.create(input));
    }

    @PutMapping("/credentials/{appKey}")
    @PreAuthorize("hasAuthority('openapi:manage')")
    public R<ApiCredential> update(@PathVariable String appKey, @RequestBody ApiCredential patch) {
        return R.ok(credentialService.update(appKey, patch));
    }

    @PostMapping("/credentials/{appKey}/toggle")
    @PreAuthorize("hasAuthority('openapi:manage')")
    public R<ApiCredential> toggle(@PathVariable String appKey, @RequestParam boolean enabled) {
        return R.ok(credentialService.toggle(appKey, enabled));
    }

    @PostMapping("/credentials/{appKey}/reset-secret")
    @PreAuthorize("hasAuthority('openapi:manage')")
    public R<ApiCredential> resetSecret(@PathVariable String appKey) {
        return R.ok(credentialService.resetSecret(appKey));
    }

    @DeleteMapping("/credentials/{appKey}")
    @PreAuthorize("hasAuthority('openapi:manage')")
    public R<Void> delete(@PathVariable String appKey) {
        credentialService.delete(appKey);
        return R.ok();
    }

    /** 接口文档：签名规范、端点清单、错误码与多语言 SDK 示例。 */
    @GetMapping("/docs")
    @PreAuthorize("hasAuthority('openapi:manage')")
    public R<Map<String, Object>> docs() {
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("baseUrl", "/open-api/v1");
        vo.put("version", "v1");
        vo.put("auth", authSpec());
        vo.put("errors", errorSpec());
        vo.put("endpoints", endpointsSpec());
        vo.put("samples", samples());
        return R.ok(vo);
    }

    /** 在线调试：使用已保存凭据的密钥在服务端签名并实际请求本地开放 API 网关。 */
    @PostMapping("/debug")
    @PreAuthorize("hasAuthority('openapi:manage')")
    public R<Map<String, Object>> debug(@RequestBody DebugDTO dto) {
        if (dto == null || !StringUtils.hasText(dto.getAppKey())) {
            throw BizException.badRequest("appKey 不能为空");
        }
        if (!StringUtils.hasText(dto.getPath()) || !dto.getPath().startsWith("/open-api/")) {
            throw BizException.badRequest("调试路径必须以 /open-api/ 开头");
        }
        if (dto.getPath().contains("..")) {
            throw BizException.badRequest("调试路径非法");
        }
        String method = StringUtils.hasText(dto.getMethod()) ? dto.getMethod().trim().toUpperCase() : "GET";
        if (!DEBUG_METHODS.contains(method)) {
            throw BizException.badRequest("不支持的 HTTP 方法：" + method);
        }
        ApiCredential credential = credentialService.require(dto.getAppKey());
        String secret = credentialService.decryptSecret(credential);
        String timestamp = String.valueOf(System.currentTimeMillis());
        String nonce = UUID.randomUUID().toString().replace("-", "");
        byte[] bodyBytes = new byte[0];
        if (dto.getBody() != null) {
            try {
                bodyBytes = objectMapper.writeValueAsBytes(dto.getBody());
            } catch (Exception e) {
                throw BizException.badRequest("请求体序列化失败：" + e.getMessage());
            }
        }
        String path = dto.getPath();
        String signature = guardService.sign(secret, method, path, timestamp, nonce, bodyBytes);
        String queryString = buildQuery(dto.getQuery());
        String base = debugBaseUrl.endsWith("/") ? debugBaseUrl.substring(0, debugBaseUrl.length() - 1) : debugBaseUrl;
        String url = base + path + (queryString.isEmpty() ? "" : "?" + queryString);

        Map<String, Object> requestVo = new LinkedHashMap<>();
        requestVo.put("method", method);
        requestVo.put("url", url);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put(OpenApiGuardService.HEADER_APP_KEY, credential.getAppKey());
        headers.put(OpenApiGuardService.HEADER_TIMESTAMP, timestamp);
        headers.put(OpenApiGuardService.HEADER_NONCE, nonce);
        headers.put(OpenApiGuardService.HEADER_SIGNATURE, signature);
        if (StringUtils.hasText(dto.getRequestId())) {
            headers.put(OpenApiGuardService.HEADER_REQUEST_ID, dto.getRequestId().trim());
            requestVo.put("requestId", dto.getRequestId().trim());
        }
        headers.put("Content-Type", "application/json");
        requestVo.put("headers", headers);
        requestVo.put("body", dto.getBody());

        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("request", requestVo);
        long start = System.currentTimeMillis();
        try {
            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/json")
                    .header(OpenApiGuardService.HEADER_APP_KEY, credential.getAppKey())
                    .header(OpenApiGuardService.HEADER_TIMESTAMP, timestamp)
                    .header(OpenApiGuardService.HEADER_NONCE, nonce)
                    .header(OpenApiGuardService.HEADER_SIGNATURE, signature);
            if (StringUtils.hasText(dto.getRequestId())) {
                builder.header(OpenApiGuardService.HEADER_REQUEST_ID, dto.getRequestId().trim());
            }
            if ("GET".equals(method)) {
                builder.method("GET", bodyBytes.length == 0
                        ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(bodyBytes));
            } else {
                builder.method(method, bodyBytes.length == 0
                        ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(bodyBytes));
            }
            HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            vo.put("ok", true);
            vo.put("status", response.statusCode());
            vo.put("durationMs", System.currentTimeMillis() - start);
            String respBody = response.body();
            try {
                vo.put("response", objectMapper.readValue(respBody, Object.class));
            } catch (Exception ignored) {
                vo.put("response", respBody);
            }
            auditService.record("openapi", "debug", credential.getAppKey(),
                    "在线调试开放 API：" + method + " " + path + " → HTTP " + response.statusCode());
        } catch (Exception e) {
            vo.put("ok", false);
            vo.put("status", 0);
            vo.put("durationMs", System.currentTimeMillis() - start);
            vo.put("error", "调用失败：" + e.getMessage());
            auditService.record("openapi", "debug", credential.getAppKey(),
                    "在线调试开放 API 失败：" + method + " " + path + "，" + e.getMessage());
        }
        return R.ok(vo);
    }

    private String buildQuery(Map<String, Object> query) {
        if (query == null || query.isEmpty()) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, Object> entry : query.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                continue;
            }
            parts.add(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8) + "="
                    + URLEncoder.encode(String.valueOf(entry.getValue()), StandardCharsets.UTF_8));
        }
        return String.join("&", parts);
    }

    private Map<String, Object> authSpec() {
        Map<String, Object> auth = new LinkedHashMap<>();
        auth.put("type", "API Key + HMAC-SHA256");
        auth.put("headers", List.of(
                Map.of("name", "X-App-Key", "required", true, "desc", "开放 API 凭据 App Key（ak_ 开头）"),
                Map.of("name", "X-Timestamp", "required", true, "desc", "毫秒级时间戳，允许偏差 ±300 秒"),
                Map.of("name", "X-Nonce", "required", true, "desc", "随机串，300 秒内不可重复（防重放）"),
                Map.of("name", "X-Signature", "required", true, "desc", "HMAC-SHA256 签名（小写十六进制）"),
                Map.of("name", "X-Request-Id", "required", false, "desc", "幂等键：相同请求 24 小时内直接回放首次响应")));
        auth.put("canonicalString", "method + \"\n\" + path + \"\n\" + timestamp + \"\n\" + nonce + \"\n\" + sha256Hex(rawBody)");
        auth.put("signature", "hex(HMAC_SHA256(appSecret, canonicalString))");
        auth.put("note", "path 为不含查询串的请求路径，例如 /open-api/v1/demands；GET 请求 rawBody 为空字符串，其 SHA-256 为 e3b0c442...b855");
        return auth;
    }

    private List<Map<String, Object>> errorSpec() {
        return List.of(
                Map.of("code", 40001, "desc", "参数校验失败"),
                Map.of("code", 40101, "desc", "缺少签名头 / 凭据无效 / 时间戳超窗 / Nonce 重放 / 签名不匹配 / 凭据过期"),
                Map.of("code", 40301, "desc", "凭据已停用"),
                Map.of("code", 40401, "desc", "资源不存在"),
                Map.of("code", 42901, "desc", "超出 QPS 限制或调用配额已用尽"),
                Map.of("code", 50001, "desc", "服务内部错误"));
    }

    private List<Map<String, Object>> endpointsSpec() {
        List<Map<String, Object>> list = new ArrayList<>();
        list.add(endpoint("GET", "/open-api/v1/demands", "分页查询采集需求", List.of("page", "pageSize", "status", "keyword")));
        list.add(endpoint("GET", "/open-api/v1/demands/{demandId}", "查询需求详情（含字段映射与结果表）", List.of("demandId")));
        list.add(endpoint("GET", "/open-api/v1/results", "分页查询采集结果（keyset 游标）",
                List.of("demandId*", "tableKey", "start", "end", "lastTime", "lastId", "pageSize")));
        list.add(endpoint("GET", "/open-api/v1/quality/latest", "查询需求最近批次质量评分", List.of("demandId*")));
        list.add(endpoint("GET", "/open-api/v1/quality/rules", "查询质量规则", List.of("demandId")));
        list.add(endpoint("GET", "/open-api/v1/jobs/{jobId}", "查询采集任务详情", List.of("jobId")));
        list.add(endpoint("GET", "/open-api/v1/jobs/{jobId}/logs", "分页查询任务执行日志",
                List.of("jobId", "page", "pageSize")));
        return list;
    }

    private Map<String, Object> endpoint(String method, String path, String desc, List<String> params) {
        Map<String, Object> ep = new LinkedHashMap<>();
        ep.put("method", method);
        ep.put("path", path);
        ep.put("desc", desc);
        ep.put("params", params);
        return ep;
    }

    private Map<String, Object> samples() {
        Map<String, Object> samples = new LinkedHashMap<>();
        samples.put("curl", "#!/usr/bin/env bash\n"
                + "APP_KEY=\"ak_xxx\"\nAPP_SECRET=\"sk_xxx\"\n"
                + "TS=$(date +%s000)\nNONCE=$(uuidgen | tr -d '-')\n"
                + "PATH_=\"/open-api/v1/demands\"\n"
                + "BODY=\"\"\n"
                + "BODY_HASH=$(printf '%s' \"$BODY\" | shasum -a 256 | awk '{print $1}')\n"
                + "CANONICAL=$(printf '%s\\n%s\\n%s\\n%s\\n%s' GET \"$PATH_\" \"$TS\" \"$NONCE\" \"$BODY_HASH\")\n"
                + "SIGN=$(printf '%s' \"$CANONICAL\" | openssl dgst -sha256 -hmac \"$APP_SECRET\" | awk '{print $2}')\n"
                + "curl -s \"http://127.0.0.1:8080${PATH_}?page=1&pageSize=10\" \\\n"
                + "  -H \"X-App-Key: $APP_KEY\" -H \"X-Timestamp: $TS\" \\\n"
                + "  -H \"X-Nonce: $NONCE\" -H \"X-Signature: $SIGN\" \\\n"
                + "  -H \"X-Request-Id: req-$(date +%s)\"");
        samples.put("javascript", "const crypto = require('crypto');\n"
                + "const appKey = 'ak_xxx', appSecret = 'sk_xxx';\n"
                + "const method = 'GET', path = '/open-api/v1/demands';\n"
                + "const timestamp = String(Date.now());\n"
                + "const nonce = crypto.randomBytes(16).toString('hex');\n"
                + "const body = '';\n"
                + "const bodyHash = crypto.createHash('sha256').update(body).digest('hex');\n"
                + "const canonical = [method, path, timestamp, nonce, bodyHash].join('\\n');\n"
                + "const signature = crypto.createHmac('sha256', appSecret).update(canonical).digest('hex');\n"
                + "fetch('http://127.0.0.1:8080' + path + '?page=1&pageSize=10', {\n"
                + "  headers: { 'X-App-Key': appKey, 'X-Timestamp': timestamp, 'X-Nonce': nonce, 'X-Signature': signature }\n"
                + "}).then(r => r.json()).then(console.log);");
        samples.put("python", "import hashlib, hmac, time, uuid, requests\n"
                + "app_key, app_secret = 'ak_xxx', 'sk_xxx'\n"
                + "method, path = 'GET', '/open-api/v1/demands'\n"
                + "ts = str(int(time.time() * 1000))\n"
                + "nonce = uuid.uuid4().hex\n"
                + "body = b''\n"
                + "body_hash = hashlib.sha256(body).hexdigest()\n"
                + "canonical = '\\n'.join([method, path, ts, nonce, body_hash])\n"
                + "signature = hmac.new(app_secret.encode(), canonical.encode(), hashlib.sha256).hexdigest()\n"
                + "r = requests.get('http://127.0.0.1:8080' + path,\n"
                + "    params={'page': 1, 'pageSize': 10},\n"
                + "    headers={'X-App-Key': app_key, 'X-Timestamp': ts, 'X-Nonce': nonce,\n"
                + "             'X-Signature': signature, 'X-Request-Id': 'req-' + uuid.uuid4().hex[:12]})\n"
                + "print(r.json())");
        return samples;
    }

    @Data
    public static class DebugDTO {
        private String appKey;
        private String method;
        private String path;
        private Map<String, Object> query;
        private Object body;
        private String requestId;
    }
}
