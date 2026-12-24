package com.company.sdp.module.agent.application;

import com.company.sdp.common.BizException;
import com.company.sdp.common.ErrorCode;
import com.company.sdp.common.Ids;
import com.company.sdp.module.agent.security.AgentContextService;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.security.SecurityUtils;
import com.company.sdp.security.UserPrincipal;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 迭代四：站内 AI 对话代理（JWT 用户 → agent-service 流式对话）。
 * - 按用户隔离会话，消息与工具步骤/确认记录落 agent_session / agent_message；
 * - SSE 透传 agent-service 的事件流（meta/status/delta/tool/card/confirm/done/error），边转发边聚合；
 * - 透传经签名的真实用户上下文，供 agent-service 回调工具层时按真实用户权限执行；
 * - 用户确认高危操作后经 /api/agent/tool-execute 执行（工具层再次校验 confirmedByUser 与权限）。
 */
@Slf4j
@Service
public class AgentChatService {

    private final AgentSessionService sessionService;
    private final AgentContextService contextService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final HttpClient client;
    private final boolean enabled;
    private final String baseUrl;
    private final String agentToken;
    private final long timeoutMs;
    private final long streamTimeoutMs;

    public AgentChatService(AgentSessionService sessionService, AgentContextService contextService,
                            AuditService auditService, ObjectMapper objectMapper,
                            @Value("${sdp.agent-service.enabled:true}") boolean enabled,
                            @Value("${sdp.agent-service.base-url:http://127.0.0.1:3080}") String baseUrl,
                            @Value("${sdp.agent-service.timeout-ms:120000}") long timeoutMs,
                            @Value("${sdp.agent-service.stream-timeout-ms:300000}") long streamTimeoutMs,
                            @Value("${sdp.agent-tools.token:}") String agentToken) {
        this.sessionService = sessionService;
        this.contextService = contextService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.enabled = enabled;
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim();
        this.agentToken = agentToken == null ? "" : agentToken.trim();
        this.timeoutMs = timeoutMs > 0 ? timeoutMs : 120000L;
        this.streamTimeoutMs = streamTimeoutMs > 0 ? streamTimeoutMs : 300000L;
        this.client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    public void chatStream(String sessionId, String message, String roleCode, String contextType,
                           String contextId, HttpServletResponse response) {
        UserPrincipal principal = SecurityUtils.current();
        response.setContentType("text/event-stream;charset=UTF-8");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setHeader("Cache-Control", "no-cache, no-transform");
        response.setHeader("X-Accel-Buffering", "no");
        response.setHeader("Connection", "keep-alive");
        PrintWriter writer;
        try {
            writer = response.getWriter();
        } catch (Exception e) {
            log.warn("无法获取 SSE 输出流：{}", e.getMessage());
            return;
        }

        String text = message == null ? "" : message.trim();
        if (!StringUtils.hasText(text)) {
            writeFrame(writer, "error", Map.of("code", 40001, "message", "消息内容不能为空"));
            writeFrame(writer, "done", Map.of("status", "FAILED"));
            return;
        }
        if (text.length() > 4000) {
            text = text.substring(0, 4000);
        }
        if (!enabled || !StringUtils.hasText(baseUrl)) {
            writeFrame(writer, "error", Map.of("code", 50301,
                    "message", "AI 智能体服务未启用或未配置地址，不影响人工配置流程"));
            writeFrame(writer, "done", Map.of("status", "FAILED"));
            return;
        }

        String userId = principal.getUserId();
        String resolvedSessionId;
        List<Map<String, Object>> history = new ArrayList<>();
        String titleToSet = null;
        try {
            String sid = StringUtils.hasText(sessionId) ? sessionId.trim() : null;
            if (sid != null) {
                sessionService.requireOwned(sid, userId);
                history = sessionService.history(sid, 16);
                resolvedSessionId = sid;
                sessionService.updateSession(sid, null, roleCode, contextType, contextId);
            } else {
                titleToSet = sessionService.titleFromMessage(text);
                resolvedSessionId = sessionService.createSession(userId, titleToSet, roleCode, contextType, contextId);
            }
            sessionService.appendUserMessage(resolvedSessionId, text);
        } catch (BizException e) {
            writeFrame(writer, "error", Map.of("code", e.getCode(), "message", e.getMessage()));
            writeFrame(writer, "done", Map.of("status", "FAILED"));
            return;
        } catch (Exception e) {
            log.warn("创建会话失败：{}", e.getMessage());
            writeFrame(writer, "error", Map.of("code", 50001, "message", "创建会话失败：" + e.getMessage()));
            writeFrame(writer, "done", Map.of("status", "FAILED"));
            return;
        }

        String traceId = Ids.traceId();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sessionId", resolvedSessionId);
        payload.put("message", text);
        payload.put("roleCode", StringUtils.hasText(roleCode) ? roleCode.trim() : "general");
        Map<String, Object> ctx = new LinkedHashMap<>();
        if (StringUtils.hasText(contextType)) {
            ctx.put("type", contextType.trim());
        }
        if (StringUtils.hasText(contextId)) {
            ctx.put("id", contextId.trim());
        }
        payload.put("context", ctx);
        payload.put("history", history);
        payload.put("traceId", traceId);
        payload.put("user", Map.of(
                "userId", userId,
                "name", principal.getRealName() != null ? principal.getRealName()
                        : (principal.getUsername() == null ? userId : principal.getUsername()),
                "roles", principal.getRoles() == null ? List.of() : principal.getRoles()));

        // 聚合 assistant 输出（用于会话落库）
        StringBuilder content = new StringBuilder();
        List<Map<String, Object>> tools = new ArrayList<>();
        List<Map<String, Object>> cards = new ArrayList<>();
        List<Map<String, Object>> confirms = new ArrayList<>();
        String[] finalStatus = {"DONE"};
        String[] modelUsed = {null};
        int[] tokens = {0};
        String[] errorMessage = {null};

        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + "/api/agent/chat"))
                    .timeout(Duration.ofMillis(streamTimeoutMs))
                    .header("Accept", "text/event-stream")
                    .header("Content-Type", "application/json;charset=UTF-8");
            if (StringUtils.hasText(agentToken)) {
                builder.header("X-Agent-Token", agentToken);
            }
            builder.header("X-Trace-Id", traceId);
            Map<String, String> ctxHeaders = contextService.signHeaders(principal);
            ctxHeaders.forEach(builder::header);
            builder.POST(HttpRequest.BodyPublishers.ofString(
                    objectMapper.writeValueAsString(payload), StandardCharsets.UTF_8));
            HttpResponse<InputStream> resp = client.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
            String respType = resp.headers().firstValue("Content-Type").orElse("");
            if (resp.statusCode() != 200 || !respType.toLowerCase().contains("text/event-stream")) {
                String body = new String(resp.body().readAllBytes(), StandardCharsets.UTF_8);
                String errMsg = parseErrorMessage(body, resp.statusCode());
                errorMessage[0] = errMsg;
                finalStatus[0] = "FAILED";
                writeFrame(writer, "error", Map.of("code", 50301, "message", errMsg));
                writeFrame(writer, "done", Map.of("status", "FAILED", "traceId", traceId));
            } else {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(resp.body(), StandardCharsets.UTF_8))) {
                    String event = "message";
                    StringBuilder dataBuf = new StringBuilder();
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.isEmpty()) {
                            if (dataBuf.length() > 0) {
                                handleEvent(writer, event, dataBuf.toString(), content, tools, cards, confirms,
                                        finalStatus, modelUsed, tokens, errorMessage);
                            }
                            event = "message";
                            dataBuf.setLength(0);
                            continue;
                        }
                        if (line.startsWith("event:")) {
                            event = line.substring(6).trim();
                        } else if (line.startsWith("data:")) {
                            if (dataBuf.length() > 0) {
                                dataBuf.append('\n');
                            }
                            dataBuf.append(line.substring(5).trim());
                        }
                    }
                    if (dataBuf.length() > 0) {
                        handleEvent(writer, event, dataBuf.toString(), content, tools, cards, confirms,
                                finalStatus, modelUsed, tokens, errorMessage);
                    }
                } catch (Exception e) {
                    log.warn("读取 agent-service 流式响应中断 session={}: {}", resolvedSessionId, e.getMessage());
                    if (content.length() == 0 && errorMessage[0] == null) {
                        errorMessage[0] = "AI 流式响应中断：" + e.getMessage();
                        finalStatus[0] = "FAILED";
                        writeFrame(writer, "error", Map.of("code", 50301, "message", errorMessage[0]));
                        writeFrame(writer, "done", Map.of("status", "FAILED", "traceId", traceId));
                    }
                }
            }
        } catch (Exception e) {
            String msg = e instanceof java.net.http.HttpTimeoutException
                    ? "AI 响应超时，请稍后重试或继续人工配置"
                    : "AI 智能体服务不可用：" + e.getMessage();
            log.warn("agent-service chat failed session={}: {}", resolvedSessionId, e.getMessage());
            errorMessage[0] = msg;
            finalStatus[0] = "FAILED";
            writeFrame(writer, "error", Map.of("code", 50301, "message", msg));
            writeFrame(writer, "done", Map.of("status", "FAILED", "traceId", traceId));
        }

        // 落库 assistant 消息
        try {
            String finalContent = content.toString();
            if (!StringUtils.hasText(finalContent) && StringUtils.hasText(errorMessage[0])) {
                finalContent = "（请求失败）" + errorMessage[0];
            }
            Map<String, Object> meta = new LinkedHashMap<>();
            if (!tools.isEmpty()) {
                meta.put("tools", tools);
            }
            if (!cards.isEmpty()) {
                meta.put("cards", cards);
            }
            if (!confirms.isEmpty()) {
                meta.put("confirms", confirms);
            }
            if (errorMessage[0] != null && errorMessage[0].length() > 0) {
                meta.put("error", errorMessage[0]);
            }
            sessionService.appendAssistantMessage(resolvedSessionId, finalContent, meta, traceId,
                    modelUsed[0], tokens[0], finalStatus[0]);
            if (titleToSet != null) {
                sessionService.updateSession(resolvedSessionId, null, null, null, null);
            }
            auditService.record("agent", "assistant.chat", resolvedSessionId,
                    "status=" + finalStatus[0] + " tokens=" + tokens[0] + " traceId=" + traceId
                            + " msgLen=" + text.length());
        } catch (Exception e) {
            log.warn("保存 AI 会话消息失败 session={}: {}", resolvedSessionId, e.getMessage());
        }
    }

    private void handleEvent(PrintWriter writer, String event, String rawData,
                             StringBuilder content, List<Map<String, Object>> tools,
                             List<Map<String, Object>> cards, List<Map<String, Object>> confirms,
                             String[] finalStatus, String[] modelUsed, int[] tokens, String[] errorMessage) {
        String trimmed = rawData == null ? "" : rawData.trim();
        if (trimmed.isEmpty()) {
            return;
        }
        Map<String, Object> data = parseJson(trimmed);
        // 原样转发事件帧（data 保持上游 JSON 文本，避免二次序列化改变结构）
        writer.write("event: " + event + "\n");
        writer.write("data: " + trimmed.replace("\n", " ") + "\n\n");
        writer.flush();
        switch (event) {
            case "delta" -> {
                Object t = data.get("text");
                if (t != null) {
                    content.append(t);
                }
            }
            case "tool" -> {
                Map<String, Object> step = new LinkedHashMap<>();
                step.put("name", data.get("name"));
                step.put("label", data.get("label"));
                step.put("phase", data.get("phase"));
                step.put("ok", data.get("ok"));
                step.put("summary", data.get("summary"));
                tools.add(step);
            }
            case "card" -> cards.add(data);
            case "confirm" -> confirms.add(data);
            case "done" -> {
                if (data.get("status") != null) {
                    finalStatus[0] = String.valueOf(data.get("status"));
                }
                if (data.get("model") != null) {
                    modelUsed[0] = String.valueOf(data.get("model"));
                }
                if (data.get("tokens") instanceof Number n) {
                    tokens[0] = n.intValue();
                }
            }
            case "error" -> {
                if (data.get("message") != null) {
                    errorMessage[0] = String.valueOf(data.get("message"));
                }
                finalStatus[0] = "FAILED";
            }
            default -> {
                // meta/status 等无需聚合
            }
        }
    }

    /** 用户确认高危工具后执行：转发 agent-service /api/agent/tool-execute（携带签名用户上下文）。 */
    public Map<String, Object> confirm(String sessionId, String tool, Map<String, Object> args) {
        UserPrincipal principal = SecurityUtils.current();
        if (!StringUtils.hasText(sessionId)) {
            throw BizException.badRequest("sessionId 不能为空");
        }
        if (!StringUtils.hasText(tool)) {
            throw BizException.badRequest("tool 不能为空");
        }
        if (!enabled || !StringUtils.hasText(baseUrl)) {
            throw new BizException(ErrorCode.UNAVAILABLE, "AI 智能体服务未启用或未配置地址");
        }
        String sid = sessionId.trim();
        sessionService.requireOwned(sid, principal.getUserId());
        String traceId = Ids.traceId();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tool", tool.trim());
        payload.put("args", args == null ? Map.of() : args);
        payload.put("confirmedByUser", true);
        payload.put("traceId", traceId);
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + "/api/agent/tool-execute"))
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("Accept", "application/json")
                    .header("Content-Type", "application/json;charset=UTF-8");
            if (StringUtils.hasText(agentToken)) {
                builder.header("X-Agent-Token", agentToken);
            }
            builder.header("X-Trace-Id", traceId);
            contextService.signHeaders(principal).forEach(builder::header);
            builder.POST(HttpRequest.BodyPublishers.ofString(
                    objectMapper.writeValueAsString(payload), StandardCharsets.UTF_8));
            HttpResponse<String> resp = client.send(builder.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            Map<String, Object> json = parseJson(resp.body());
            Object codeObj = json.get("code");
            if (!(codeObj instanceof Number codeNum) || codeNum.intValue() != 0) {
                String msg = json.get("message") == null ? "工具执行失败" : String.valueOf(json.get("message"));
                int code = codeObj instanceof Number n ? n.intValue() : 50001;
                throw new BizException(code, msg);
            }
            Object data = json.get("data");
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("tool", tool.trim());
            result.put("traceId", traceId);
            result.put("data", data);

            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("confirmResult", result);
            String summary = summarizeConfirmResult(tool.trim(), data);
            sessionService.appendAssistantMessage(sid, summary, meta, traceId, null, 0, "done");
            auditService.record("agent", "tool.confirm", tool.trim(),
                    "sessionId=" + sid + " confirmedByUser=true traceId=" + traceId);
            return result;
        } catch (BizException e) {
            throw e;
        } catch (java.net.http.HttpTimeoutException e) {
            throw new BizException(ErrorCode.UNAVAILABLE, "工具执行超时，请稍后重试");
        } catch (Exception e) {
            log.warn("agent tool confirm failed tool={}: {}", tool, e.getMessage());
            throw new BizException(ErrorCode.UNAVAILABLE, "工具执行服务不可用：" + e.getMessage());
        }
    }

    private String summarizeConfirmResult(String tool, Object data) {
        String label = switch (tool) {
            case "create_demand" -> "创建采集需求";
            case "create_source" -> "创建数据源";
            case "bind_demand_source" -> "关联数据源";
            case "update_technical_mappings" -> "补全技术映射";
            case "create_job" -> "创建采集任务";
            case "run_job" -> "触发任务执行";
            default -> "执行操作";
        };
        Map<String, Object> map = data instanceof Map<?, ?> m ? castMap(m) : Map.of();
        String detail = "";
        if (map.containsKey("sourceId") && map.get("sourceId") != null) {
            detail = "（sourceId=" + map.get("sourceId") + "）";
        } else if (map.containsKey("jobId") && map.get("jobId") != null) {
            detail = "（jobId=" + map.get("jobId") + "）";
        } else if (map.containsKey("demandId") && map.get("demandId") != null) {
            detail = "（demandId=" + map.get("demandId") + "）";
        }
        return "已确认并" + label + detail + "，操作已记录审计。";
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> castMap(Map<?, ?> map) {
        return (Map<String, Object>) map;
    }

    private void writeFrame(PrintWriter writer, String event, Map<String, Object> data) {
        try {
            writer.write("event: " + event + "\n");
            writer.write("data: " + objectMapper.writeValueAsString(data) + "\n\n");
            writer.flush();
        } catch (Exception ignored) {
            // 客户端可能已断开，忽略写入失败
        }
    }

    private Map<String, Object> parseJson(String text) {
        if (!StringUtils.hasText(text)) {
            return new LinkedHashMap<>();
        }
        try {
            return objectMapper.readValue(text, new TypeReference<LinkedHashMap<String, Object>>() {
            });
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    private String parseErrorMessage(String body, int status) {
        Map<String, Object> json = parseJson(body);
        if (json.get("message") != null) {
            return String.valueOf(json.get("message"));
        }
        return "AI 智能体服务暂不可用（HTTP " + status + "）";
    }
}
