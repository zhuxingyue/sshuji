package com.company.sdp.module.m4script.infrastructure;

import com.company.sdp.common.BizException;
import com.company.sdp.common.ErrorCode;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 迭代四 M4.1：sandbox-service 客户端（X-Sandbox-Token 服务令牌，独立进程）。
 * 仅经 HTTP 任务协议调用，平台不直连沙箱内部存储；不可达/超时返回 50301 且不影响人工配置流程。
 */
@Slf4j
@Component
public class SandboxClient {

    public record TaskRequest(String runtime, String mode, String script, Map<String, Object> params,
                              List<Map<String, Object>> inputRows, List<String> dependencyManifest,
                              List<String> networkWhitelist, Integer timeoutMs,
                              Map<String, Object> credential) {
    }

    public record SandboxFinding(String severity, String code, String message, Integer line, Integer col) {
    }

    /** 静态准入被沙箱拒绝（HTTP 422）：携带 findings 供工作台定位。 */
    @Getter
    public static class SandboxRejectedException extends RuntimeException {
        private final int httpStatus;
        private final String code;
        private final List<SandboxFinding> findings;

        public SandboxRejectedException(int httpStatus, String code, String message, List<SandboxFinding> findings) {
            super(message);
            this.httpStatus = httpStatus;
            this.code = code;
            this.findings = findings == null ? List.of() : findings;
        }
    }

    private final ObjectMapper objectMapper;
    private final HttpClient client;
    private final boolean enabled;
    private final String baseUrl;
    private final String token;
    private final long requestTimeoutMs;

    public SandboxClient(ObjectMapper objectMapper,
                         @Value("${sdp.sandbox.enabled:true}") boolean enabled,
                         @Value("${sdp.sandbox.base-url:http://127.0.0.1:3090}") String baseUrl,
                         @Value("${sdp.sandbox.token:}") String token,
                         @Value("${sdp.sandbox.connect-timeout-ms:3000}") long connectTimeoutMs,
                         @Value("${sdp.sandbox.request-timeout-ms:15000}") long requestTimeoutMs) {
        this.objectMapper = objectMapper;
        this.enabled = enabled;
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim();
        this.token = token == null ? "" : token.trim();
        this.requestTimeoutMs = requestTimeoutMs > 0 ? requestTimeoutMs : 15000L;
        this.client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs > 0 ? connectTimeoutMs : 3000L))
                .build();
    }

    public boolean enabled() {
        return enabled;
    }

    public String baseUrl() {
        return baseUrl;
    }

    /** 服务健康与令牌开关；不可达抛 50301。 */
    public Map<String, Object> health() {
        RawResp resp = raw("GET", "/health", null, false);
        if (resp.status != 200) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沙箱服务健康检查失败（HTTP " + resp.status + "）");
        }
        return parseMapOrEmpty(resp.body);
    }

    /** 提交任务：202 返回 {taskId,status,...}；422 抛 SandboxRejectedException；400 参数错误。 */
    public Map<String, Object> submit(TaskRequest req) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("runtime", req.runtime());
        payload.put("mode", StringUtils.hasText(req.mode()) ? req.mode() : "dry_run");
        payload.put("script", req.script());
        if (req.params() != null) {
            payload.put("params", req.params());
        }
        if (req.inputRows() != null) {
            payload.put("inputRows", req.inputRows());
        }
        if (req.dependencyManifest() != null && !req.dependencyManifest().isEmpty()) {
            payload.put("dependencyManifest", req.dependencyManifest());
        }
        if (req.networkWhitelist() != null && !req.networkWhitelist().isEmpty()) {
            payload.put("networkWhitelist", req.networkWhitelist());
        }
        if (req.timeoutMs() != null && req.timeoutMs() > 0) {
            payload.put("timeoutMs", req.timeoutMs());
        }
        if (req.credential() != null && !req.credential().isEmpty()) {
            // 任务级短期凭据租约（sandbox-credential-vault）：仅经请求体传输，不记录日志
            payload.put("credential", req.credential());
        }
        RawResp resp = raw("POST", "/api/v1/sandbox/tasks", payload, true);
        if (resp.status == 202) {
            return parseMapOrEmpty(resp.body);
        }
        Map<String, Object> body = parseMapOrEmpty(resp.body);
        String message = body.get("message") == null ? "沙箱任务提交失败" : String.valueOf(body.get("message"));
        if (resp.status == 422) {
            String code = body.get("code") == null ? "STATIC_CHECK_FAILED" : String.valueOf(body.get("code"));
            throw new SandboxRejectedException(422, code, message, parseFindings(body.get("findings")));
        }
        if (resp.status == 400) {
            throw BizException.badRequest(message);
        }
        if (resp.status == 401) {
            throw new BizException(ErrorCode.UNAVAILABLE, "沙箱服务令牌校验失败（请检查 SDP_SANDBOX_TOKEN 配置一致）");
        }
        throw new BizException(ErrorCode.UNAVAILABLE, "沙箱任务提交失败（HTTP " + resp.status + "）：" + message);
    }

    public Map<String, Object> task(String taskId) {
        RawResp resp = raw("GET", "/api/v1/sandbox/tasks/" + encode(taskId), null, true);
        if (resp.status == 404) {
            throw BizException.notFound("沙箱任务不存在：" + taskId);
        }
        if (resp.status != 200) {
            throw new BizException(ErrorCode.UNAVAILABLE, "查询沙箱任务失败（HTTP " + resp.status + "）");
        }
        return parseMapOrEmpty(resp.body);
    }

    public Map<String, Object> result(String taskId) {
        RawResp resp = raw("GET", "/api/v1/sandbox/tasks/" + encode(taskId) + "/result", null, true);
        if (resp.status == 404) {
            throw BizException.notFound("沙箱任务不存在：" + taskId);
        }
        if (resp.status != 200) {
            throw new BizException(ErrorCode.UNAVAILABLE, "获取沙箱结果失败（HTTP " + resp.status + "）");
        }
        return parseMapOrEmpty(resp.body);
    }

    /** 下载 JSONL 产物（超过 TTL 或未生成时 404 → 冲突提示）。 */
    public String artifact(String taskId) {
        RawResp resp = raw("GET", "/api/v1/sandbox/tasks/" + encode(taskId) + "/artifact", null, true);
        if (resp.status == 404) {
            throw BizException.conflict("沙箱产物不存在或已过期：" + taskId);
        }
        if (resp.status != 200) {
            throw new BizException(ErrorCode.UNAVAILABLE, "下载沙箱产物失败（HTTP " + resp.status + "）");
        }
        return resp.body == null ? "" : resp.body;
    }

    public Map<String, Object> cancel(String taskId) {
        RawResp resp = raw("POST", "/api/v1/sandbox/tasks/" + encode(taskId) + "/cancel", Map.of(), true);
        if (resp.status == 404) {
            throw BizException.notFound("沙箱任务不存在：" + taskId);
        }
        if (resp.status == 409) {
            Map<String, Object> body = parseMapOrEmpty(resp.body);
            throw BizException.conflict(body.get("message") == null ? "任务已结束，无法取消" : String.valueOf(body.get("message")));
        }
        if (resp.status != 200) {
            throw new BizException(ErrorCode.UNAVAILABLE, "取消沙箱任务失败（HTTP " + resp.status + "）");
        }
        return parseMapOrEmpty(resp.body);
    }

    public List<Map<String, Object>> listTasks(int limit) {
        RawResp resp = raw("GET", "/api/v1/sandbox/tasks?limit=" + Math.max(1, Math.min(100, limit)), null, true);
        if (resp.status != 200) {
            throw new BizException(ErrorCode.UNAVAILABLE, "查询沙箱任务列表失败（HTTP " + resp.status + "）");
        }
        Map<String, Object> body = parseMapOrEmpty(resp.body);
        return maps(body.get("items"));
    }

    public static String encode(String taskId) {
        return URLEncoder.encode(taskId == null ? "" : taskId, StandardCharsets.UTF_8);
    }

    public static List<Map<String, Object>> maps(Object raw) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) {
                    Map<String, Object> typed = new LinkedHashMap<>();
                    m.forEach((k, v) -> typed.put(String.valueOf(k), v));
                    out.add(typed);
                }
            }
        }
        return out;
    }

    private void ensureEnabled() {
        if (!enabled) {
            throw new BizException(ErrorCode.UNAVAILABLE,
                    "脚本沙箱未启用（SDP_SANDBOX_ENABLED=false），不影响人工配置与脚本编写");
        }
        if (!StringUtils.hasText(baseUrl)) {
            throw new BizException(ErrorCode.UNAVAILABLE, "未配置沙箱服务地址（sdp.sandbox.base-url）");
        }
    }

    private List<SandboxFinding> parseFindings(Object raw) {
        List<SandboxFinding> out = new ArrayList<>();
        for (Map<String, Object> m : maps(raw)) {
            out.add(new SandboxFinding(
                    strOf(m.get("severity"), "error"),
                    strOf(m.get("code"), "POLICY"),
                    strOf(m.get("message"), "未通过安全准入检查"),
                    intOf(m.get("line")),
                    intOf(m.get("col"))));
        }
        return out;
    }

    private static String strOf(Object o, String fallback) {
        return o == null ? fallback : String.valueOf(o);
    }

    private static Integer intOf(Object o) {
        if (o instanceof Number n) {
            return n.intValue();
        }
        try {
            return o == null ? null : Integer.valueOf(String.valueOf(o));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Map<String, Object> parseMapOrEmpty(String body) {
        if (!StringUtils.hasText(body)) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, Object> map = objectMapper.readValue(body, new TypeReference<LinkedHashMap<String, Object>>() {
            });
            return map == null ? new LinkedHashMap<>() : map;
        } catch (Exception e) {
            log.warn("沙箱响应解析失败: {}", e.getMessage());
            return new LinkedHashMap<>();
        }
    }

    private record RawResp(int status, String body) {
    }

    private RawResp raw(String method, String path, Map<String, Object> payload, boolean withToken) {
        ensureEnabled();
        try {
            String base = baseUrl;
            while (base.endsWith("/")) {
                base = base.substring(0, base.length() - 1);
            }
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path))
                    .timeout(Duration.ofMillis(requestTimeoutMs))
                    .header("Accept", "application/json");
            if (withToken && StringUtils.hasText(token)) {
                builder.header("X-Sandbox-Token", token);
            }
            if ("POST".equals(method)) {
                String json = objectMapper.writeValueAsString(payload == null ? Map.of() : payload);
                builder.header("Content-Type", "application/json;charset=UTF-8")
                        .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
            } else if ("GET".equals(method)) {
                builder.GET();
            } else {
                builder.method(method, HttpRequest.BodyPublishers.noBody());
            }
            HttpResponse<String> resp = client.send(builder.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return new RawResp(resp.statusCode(), resp.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException(ErrorCode.UNAVAILABLE, "沙箱服务调用被中断");
        } catch (HttpTimeoutException e) {
            log.warn("Sandbox timeout {} {}: {}", method, path, e.getMessage());
            throw new BizException(ErrorCode.UNAVAILABLE, "沙箱服务响应超时，请稍后重试");
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Sandbox call failed {} {}: {}", method, path, e.getMessage());
            throw new BizException(ErrorCode.UNAVAILABLE,
                    "沙箱服务不可用（请确认 sandbox-service 已启动）：" + e.getMessage());
        }
    }
}
