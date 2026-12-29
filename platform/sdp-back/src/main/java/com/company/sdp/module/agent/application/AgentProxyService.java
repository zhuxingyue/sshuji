package com.company.sdp.module.agent.application;

import com.company.sdp.common.BizException;
import com.company.sdp.common.ErrorCode;
import com.company.sdp.module.audit.application.AuditService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 迭代三：站内 AI 助手代理服务，供前端经 JWT + 功能权限调用 agent-service。
 * 约束：agent-service 不直接暴露给浏览器；站内用户操作统一落审计；
 * 服务未启用/不可达/超时返回 50301，且不影响人工配置主流程。
 */
@Slf4j
@Service
public class AgentProxyService {

    private static final Set<String> ALLOWED_BIZ_TYPES = Set.of("ai_script", "ai_mapping");

    private final ObjectMapper objectMapper;
    private final AuditService auditService;
    private final HttpClient client;
    private final boolean enabled;
    private final String baseUrl;
    private final long timeoutMs;
    private final String agentToken;

    public AgentProxyService(ObjectMapper objectMapper, AuditService auditService,
                             @Value("${sdp.agent-service.enabled:true}") boolean enabled,
                             @Value("${sdp.agent-service.base-url:http://127.0.0.1:3080}") String baseUrl,
                             @Value("${sdp.agent-service.timeout-ms:120000}") long timeoutMs,
                             @Value("${sdp.agent-tools.token:}") String agentToken) {
        this.objectMapper = objectMapper;
        this.auditService = auditService;
        this.enabled = enabled;
        this.baseUrl = baseUrl;
        this.timeoutMs = timeoutMs > 0 ? timeoutMs : 120000L;
        this.agentToken = agentToken;
        this.client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    /** 触发 Agent 生成草稿（解析 → 脚本草稿 → 映射草稿，等待人工确认，不自动提交）。 */
    public Map<String, Object> run(String demandId, String traceId) {
        if (!StringUtils.hasText(demandId)) {
            throw BizException.badRequest("demandId 不能为空");
        }
        ensureEnabled();
        String id = demandId.trim();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("demandId", id);
        Map<String, Object> data = call("POST", "/api/agent/run", payload, traceId);
        Object tid = data.get("traceId");
        auditService.record("agent", "assistant.run", id,
                "status=" + data.getOrDefault("status", "-") + " traceId=" + (tid == null ? traceId : tid));
        return data;
    }

    /** 人工二次确认后提交草稿审批（高危操作，服务令牌工具层仍会再次强制校验 confirmed_by_user）。 */
    public Map<String, Object> submit(String bizType, String bizId, Boolean confirmedByUser, String traceId) {
        if (!StringUtils.hasText(bizType) || !StringUtils.hasText(bizId)) {
            throw BizException.badRequest("bizType 与 bizId 不能为空");
        }
        String type = bizType.trim();
        if (!ALLOWED_BIZ_TYPES.contains(type)) {
            throw BizException.badRequest("bizType 仅支持 ai_script / ai_mapping");
        }
        if (!Boolean.TRUE.equals(confirmedByUser)) {
            throw BizException.forbidden("高危操作需人工二次确认（confirmedByUser=true）");
        }
        ensureEnabled();
        String id = bizId.trim();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("bizType", type);
        payload.put("bizId", id);
        payload.put("confirmedByUser", true);
        if (StringUtils.hasText(traceId)) {
            payload.put("traceId", traceId.trim());
        }
        Map<String, Object> data = call("POST", "/api/agent/submit", payload, traceId);
        Object tid = data.get("traceId");
        auditService.record("agent", "assistant.submit", id,
                "bizType=" + type + " confirmedByUser=true status=" + data.getOrDefault("status", "-")
                        + " deduplicated=" + data.get("deduplicated")
                        + " traceId=" + (tid == null ? traceId : tid));
        return data;
    }

    /**
     * 脚本工作台 AI 改稿：对当前脚本内容做自然语言局部改稿，仅返回建议（原文 + 建议稿 + 变更说明），
     * 不落库、不保存、不执行、不提交审批；是否采纳由人工在 diff 弹窗确认。
     */
    public Map<String, Object> rewriteScript(String scriptId, String language, String instruction, String content) {
        ensureEnabled();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("scriptId", scriptId);
        payload.put("language", language);
        payload.put("instruction", instruction);
        payload.put("content", content);
        Map<String, Object> data = call("POST", "/api/agent/script-rewrite", payload, null);
        auditService.record("agent", "assistant.rewrite_script", scriptId,
                "language=" + language + " changed=" + data.get("changed")
                        + " degraded=" + data.get("degraded") + " model=" + data.get("model")
                        + " instruction=" + truncate(instruction, 120));
        return data;
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    /** Agent 服务健康信息（供前端/运维判断模型与配额开关）。 */
    public Map<String, Object> health() {
        ensureEnabled();
        return call("GET", "/health", null, null);
    }

    private void ensureEnabled() {
        if (!enabled) {
            throw new BizException(ErrorCode.UNAVAILABLE,
                    "AI 智能体服务未启用（SDP_AGENT_SERVICE_ENABLED=false），不影响人工配置流程");
        }
        if (!StringUtils.hasText(baseUrl)) {
            throw new BizException(ErrorCode.UNAVAILABLE,
                    "未配置 AI 智能体服务地址（AGENT_SERVICE_BASE_URL），不影响人工配置流程");
        }
    }

    private Map<String, Object> call(String method, String path, Map<String, Object> payload, String traceId) {
        HttpResponse<String> resp;
        try {
            String base = baseUrl.trim();
            while (base.endsWith("/")) {
                base = base.substring(0, base.length() - 1);
            }
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path))
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("Accept", "application/json");
            if (StringUtils.hasText(agentToken)) {
                builder.header("X-Agent-Token", agentToken.trim());
            }
            if (StringUtils.hasText(traceId)) {
                builder.header("X-Trace-Id", traceId.trim());
            }
            if ("POST".equals(method)) {
                String json = objectMapper.writeValueAsString(payload == null ? Map.of() : payload);
                builder.header("Content-Type", "application/json;charset=UTF-8")
                        .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
            } else {
                builder.GET();
            }
            resp = client.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException(ErrorCode.UNAVAILABLE, "AI 智能体服务调用被中断，不影响人工配置流程");
        } catch (HttpTimeoutException e) {
            log.warn("Agent service timeout path={}: {}", path, e.getMessage());
            throw new BizException(ErrorCode.UNAVAILABLE,
                    "AI 智能体服务响应超时，请稍后重试或继续人工配置（不影响人工流程）");
        } catch (Exception e) {
            log.warn("Agent service call failed path={}: {}", path, e.getMessage());
            throw new BizException(ErrorCode.UNAVAILABLE,
                    "AI 智能体服务不可用，请稍后重试或继续人工配置（不影响人工流程）");
        }
        return parseResponse(resp, path);
    }

    /** 透传 agent-service 的 {code,message,data}：成功取 data；业务失败保留原错误码与中文提示。 */
    private Map<String, Object> parseResponse(HttpResponse<String> resp, String path) {
        String body = resp.body();
        Map<String, Object> json = null;
        if (StringUtils.hasText(body)) {
            try {
                json = objectMapper.readValue(body, new TypeReference<LinkedHashMap<String, Object>>() {
                });
            } catch (Exception ignored) {
                // 非 JSON 响应按 HTTP 状态兜底
            }
        }
        if (json != null && json.get("code") instanceof Number codeNum) {
            int code = codeNum.intValue();
            if (code == ErrorCode.OK.getCode()) {
                Object data = json.get("data");
                if (data instanceof Map<?, ?> map) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> typed = (Map<String, Object>) map;
                    return typed;
                }
                Map<String, Object> wrapped = new LinkedHashMap<>();
                wrapped.put("data", data);
                return wrapped;
            }
            String message = json.get("message") == null ? "AI 智能体服务请求失败" : String.valueOf(json.get("message"));
            throw new BizException(code, message);
        }
        if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
            return json == null ? new LinkedHashMap<>() : json;
        }
        log.warn("Agent service unexpected response path={} http={}", path, resp.statusCode());
        throw new BizException(ErrorCode.UNAVAILABLE,
                "AI 智能体服务暂不可用（HTTP " + resp.statusCode() + "），不影响人工配置流程");
    }
}
