package com.company.sdp.module.agent.application;

import com.company.sdp.common.BizException;
import com.company.sdp.common.ErrorCode;
import com.company.sdp.common.Ids;
import com.company.sdp.module.agent.dto.AiToolRequests;
import com.company.sdp.module.agent.security.AgentContextService;
import com.company.sdp.module.audit.application.AuditService;
import com.company.sdp.security.SecurityUtils;
import com.company.sdp.security.UserPrincipal;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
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
import java.util.concurrent.ConcurrentHashMap;

/**
 * 迭代四：站内 AI 对话代理（JWT 用户 → agent-service 流式对话）。
 * - 按用户隔离会话，消息与工具步骤/确认记录落 agent_session / agent_message；
 * - SSE 透传 agent-service 的事件流（meta/status/delta/tool/card/confirm/done/error），边转发边聚合；
 * - 透传经签名的真实用户上下文，供 agent-service 回调工具层时按真实用户权限执行；
 * - 用户确认高危操作后经 /api/agent/tool-execute 执行（工具层再次校验 confirmedByUser 与权限）。
 *
 * 迭代三 P2 收尾（ai-chat-governance）：
 * - 对话配额：每轮 chat 前按用户预检、结束后按实际 tokens 消费 /api/v1/ai-tools/quota/consume（scope=chat:{userId}）；
 * - 每用户每分钟请求限流（Redis 计数，不可用降级本地计数）；
 * - 每轮对话写 agent_trace（stage=CHAT + 各工具 stage=TOOL，含 promptVersion/skillVersion/model/tokens）；
 * - 长会话摘要注入与落库后触发压缩；SSE 心跳注释帧（避免 Nginx/网关读超时断开）。
 */
@Slf4j
@Service
public class AgentChatService {

    private static final int MAX_INPUT_CHARS = 4000;
    private static final int MAX_SUMMARY_CHARS = 2000;
    private static final int MAX_REF_CHARS = 255;

    private final AgentSessionService sessionService;
    private final AgentContextService contextService;
    private final AuditService auditService;
    private final AgentToolService agentToolService;
    private final ObjectMapper objectMapper;
    private final HttpClient client;
    private final StringRedisTemplate redisTemplate;
    private final boolean redisEnabled;
    private final boolean enabled;
    private final String baseUrl;
    private final String agentToken;
    private final long timeoutMs;
    private final long streamTimeoutMs;
    private final boolean chatQuotaEnabled;
    private final int chatRateLimitPerMinute;
    private final long chatHeartbeatMs;
    /** 限流本地降级计数：userId -> [分钟窗口, 次数]。 */
    private final Map<String, long[]> localRateCounter = new ConcurrentHashMap<>();

    public AgentChatService(AgentSessionService sessionService, AgentContextService contextService,
                            AuditService auditService, AgentToolService agentToolService,
                            ObjectMapper objectMapper,
                            @Qualifier("stringRedisTemplate") StringRedisTemplate redisTemplate,
                            @Value("${sdp.agent-service.enabled:true}") boolean enabled,
                            @Value("${sdp.agent-service.base-url:http://127.0.0.1:3080}") String baseUrl,
                            @Value("${sdp.agent-service.timeout-ms:120000}") long timeoutMs,
                            @Value("${sdp.agent-service.stream-timeout-ms:300000}") long streamTimeoutMs,
                            @Value("${sdp.agent-service.chat-quota-enabled:true}") boolean chatQuotaEnabled,
                            @Value("${sdp.agent-service.chat-rate-limit-per-minute:20}") int chatRateLimitPerMinute,
                            @Value("${sdp.agent-service.chat-heartbeat-ms:15000}") long chatHeartbeatMs,
                            @Value("${sdp.redis.enabled:true}") boolean redisEnabled,
                            @Value("${sdp.agent-tools.token:}") String agentToken) {
        this.sessionService = sessionService;
        this.contextService = contextService;
        this.auditService = auditService;
        this.agentToolService = agentToolService;
        this.objectMapper = objectMapper;
        this.redisTemplate = redisTemplate;
        this.redisEnabled = redisEnabled;
        this.enabled = enabled;
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim();
        this.agentToken = agentToken == null ? "" : agentToken.trim();
        this.timeoutMs = timeoutMs > 0 ? timeoutMs : 120000L;
        this.streamTimeoutMs = streamTimeoutMs > 0 ? streamTimeoutMs : 300000L;
        this.chatQuotaEnabled = chatQuotaEnabled;
        this.chatRateLimitPerMinute = Math.max(0, chatRateLimitPerMinute);
        this.chatHeartbeatMs = Math.max(0L, chatHeartbeatMs);
        this.client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    /** 单轮对话聚合状态（用于 SSE 转发、落库与 trace）。 */
    private static final class ChatState {
        final StringBuilder content = new StringBuilder();
        final List<Map<String, Object>> tools = new ArrayList<>();
        final List<Map<String, Object>> cards = new ArrayList<>();
        final List<Map<String, Object>> confirms = new ArrayList<>();
        String status = "DONE";
        String model;
        int tokens = 0;
        String error;
        String promptVersion;
        String skillVersion;
        boolean quotaConsumed = false;
        String userId;
        Map<String, Object> preQuota;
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
        final Object writeLock = new Object();

        String text = message == null ? "" : message.trim();
        if (!StringUtils.hasText(text)) {
            writeFrame(writer, "error", Map.of("code", 40001, "message", "消息内容不能为空"), writeLock);
            writeFrame(writer, "done", Map.of("status", "FAILED"), writeLock);
            return;
        }
        if (text.length() > MAX_INPUT_CHARS) {
            text = text.substring(0, MAX_INPUT_CHARS);
        }
        if (!enabled || !StringUtils.hasText(baseUrl)) {
            writeFrame(writer, "error", Map.of("code", 50301,
                    "message", "AI 智能体服务未启用或未配置地址，不影响人工配置流程"), writeLock);
            writeFrame(writer, "done", Map.of("status", "FAILED"), writeLock);
            return;
        }

        String userId = principal.getUserId();
        // 1) 每用户每分钟请求限流
        if (rateLimited(userId)) {
            String msg = "对话过于频繁（每分钟最多 " + chatRateLimitPerMinute + " 次），请稍后再试";
            auditService.record("agent", "chat.rate_limited", userId, "limitPerMinute=" + chatRateLimitPerMinute);
            writeFrame(writer, "error", Map.of("code", 42901, "message", msg), writeLock);
            writeFrame(writer, "done", Map.of("status", "FAILED"), writeLock);
            return;
        }
        // 2) 对话 Token 配额预检（按用户自然日累计；超限不影响人工配置流程）
        Map<String, Object> preQuota = checkChatQuota(userId);
        if (preQuota != null && Boolean.TRUE.equals(preQuota.get("exceeded"))) {
            String msg = "今日 AI 对话 Token 配额已用尽（已用 " + preQuota.get("used")
                    + " / 上限 " + preQuota.get("limit") + "），请明日再试或改走人工配置流程";
            auditService.record("agent", "chat.quota_exceeded", userId,
                    "used=" + preQuota.get("used") + " limit=" + preQuota.get("limit"));
            writeFrame(writer, "error", Map.of("code", 42901, "message", msg, "quota", preQuota), writeLock);
            writeFrame(writer, "done", Map.of("status", "FAILED", "quota", preQuota), writeLock);
            return;
        }

        String resolvedSessionId;
        List<Map<String, Object>> history = new ArrayList<>();
        String summaryText = null;
        String titleToSet = null;
        try {
            String sid = StringUtils.hasText(sessionId) ? sessionId.trim() : null;
            if (sid != null) {
                sessionService.requireOwned(sid, userId);
                history = sessionService.history(sid, 16);
                summaryText = sessionService.summary(sid);
                resolvedSessionId = sid;
                sessionService.updateSession(sid, null, roleCode, contextType, contextId);
            } else {
                titleToSet = sessionService.titleFromMessage(text);
                resolvedSessionId = sessionService.createSession(userId, titleToSet, roleCode, contextType, contextId);
            }
            sessionService.appendUserMessage(resolvedSessionId, text);
        } catch (BizException e) {
            writeFrame(writer, "error", Map.of("code", e.getCode(), "message", e.getMessage()), writeLock);
            writeFrame(writer, "done", Map.of("status", "FAILED"), writeLock);
            return;
        } catch (Exception e) {
            log.warn("创建会话失败：{}", e.getMessage());
            writeFrame(writer, "error", Map.of("code", 50001, "message", "创建会话失败：" + e.getMessage()), writeLock);
            writeFrame(writer, "done", Map.of("status", "FAILED"), writeLock);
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
        if (StringUtils.hasText(summaryText)) {
            payload.put("summary", summaryText.length() > MAX_SUMMARY_CHARS
                    ? summaryText.substring(0, MAX_SUMMARY_CHARS) : summaryText);
        }
        payload.put("traceId", traceId);
        payload.put("user", Map.of(
                "userId", userId,
                "name", principal.getRealName() != null ? principal.getRealName()
                        : (principal.getUsername() == null ? userId : principal.getUsername()),
                "roles", principal.getRoles() == null ? List.of() : principal.getRoles()));

        ChatState state = new ChatState();
        state.userId = userId;
        state.preQuota = preQuota;

        // 3) SSE 心跳：等待模型/工具期间每 chat-heartbeat-ms 写注释帧，避免网关读超时断开
        Thread heartbeat = startHeartbeat(writer, writeLock);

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
                state.error = errMsg;
                state.status = "FAILED";
                writeFrame(writer, "error", Map.of("code", 50301, "message", errMsg), writeLock);
                writeFrame(writer, "done", Map.of("status", "FAILED", "traceId", traceId), writeLock);
            } else {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(resp.body(), StandardCharsets.UTF_8))) {
                    String event = "message";
                    StringBuilder dataBuf = new StringBuilder();
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.isEmpty()) {
                            if (dataBuf.length() > 0) {
                                handleEvent(writer, event, dataBuf.toString(), state, writeLock);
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
                        // 其余行（含上游心跳注释帧 ": ping"）直接忽略
                    }
                    if (dataBuf.length() > 0) {
                        handleEvent(writer, event, dataBuf.toString(), state, writeLock);
                    }
                } catch (Exception e) {
                    log.warn("读取 agent-service 流式响应中断 session={}: {}", resolvedSessionId, e.getMessage());
                    if (state.content.length() == 0 && state.error == null) {
                        state.error = "AI 流式响应中断：" + e.getMessage();
                        state.status = "FAILED";
                        writeFrame(writer, "error", Map.of("code", 50301, "message", state.error), writeLock);
                        writeFrame(writer, "done", Map.of("status", "FAILED", "traceId", traceId), writeLock);
                    }
                }
            }
        } catch (Exception e) {
            String msg = e instanceof java.net.http.HttpTimeoutException
                    ? "AI 响应超时，请稍后重试或继续人工配置"
                    : "AI 智能体服务不可用：" + e.getMessage();
            log.warn("agent-service chat failed session={}: {}", resolvedSessionId, e.getMessage());
            state.error = msg;
            state.status = "FAILED";
            writeFrame(writer, "error", Map.of("code", 50301, "message", msg), writeLock);
            writeFrame(writer, "done", Map.of("status", "FAILED", "traceId", traceId), writeLock);
        } finally {
            if (heartbeat != null) {
                heartbeat.interrupt();
            }
        }

        // 流异常未收到 done 时仍按已累计 tokens 消费配额（正常路径已在 done 帧处理）
        if (!state.quotaConsumed && state.tokens > 0) {
            consumeChatTokens(userId, state.tokens);
            state.quotaConsumed = true;
        }

        // 4) 写 agent_trace（CHAT + TOOL 阶段），失败不影响对话结果
        try {
            recordChatTrace(traceId, resolvedSessionId, roleCode, contextType, contextId, state);
        } catch (Exception e) {
            log.warn("记录 AI 对话 trace 失败 session={}: {}", resolvedSessionId, e.getMessage());
        }

        // 5) 落库 assistant 消息
        try {
            String finalContent = state.content.toString();
            if (!StringUtils.hasText(finalContent) && StringUtils.hasText(state.error)) {
                finalContent = "（请求失败）" + state.error;
            }
            Map<String, Object> meta = new LinkedHashMap<>();
            if (!state.tools.isEmpty()) {
                meta.put("tools", state.tools);
            }
            if (!state.cards.isEmpty()) {
                meta.put("cards", state.cards);
            }
            if (!state.confirms.isEmpty()) {
                meta.put("confirms", state.confirms);
            }
            if (StringUtils.hasText(state.error)) {
                meta.put("error", state.error);
            }
            if (StringUtils.hasText(state.promptVersion) || StringUtils.hasText(state.skillVersion)) {
                Map<String, Object> versions = new LinkedHashMap<>();
                versions.put("promptVersion", state.promptVersion);
                versions.put("skillVersion", state.skillVersion);
                meta.put("versions", versions);
            }
            sessionService.appendAssistantMessage(resolvedSessionId, finalContent, meta, traceId,
                    state.model, state.tokens, state.status);
            if (titleToSet != null) {
                sessionService.updateSession(resolvedSessionId, null, null, null, null);
            }
            try {
                sessionService.maybeSummarize(resolvedSessionId);
            } catch (Exception e) {
                log.debug("长会话摘要压缩失败 session={}: {}", resolvedSessionId, e.getMessage());
            }
            auditService.record("agent", "assistant.chat", resolvedSessionId,
                    "status=" + state.status + " tokens=" + state.tokens + " traceId=" + traceId
                            + " msgLen=" + text.length());
        } catch (Exception e) {
            log.warn("保存 AI 会话消息失败 session={}: {}", resolvedSessionId, e.getMessage());
        }
    }

    /** 当前用户对话用量（今日配额 + 最近按日 Token 消耗）。 */
    public Map<String, Object> usage(String userId, int days) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("quotaEnabled", chatQuotaEnabled);
        out.put("rateLimitPerMinute", chatRateLimitPerMinute);
        Map<String, Object> quota = null;
        if (chatQuotaEnabled) {
            try {
                quota = agentToolService.consumeQuota(new AiToolRequests.QuotaConsume("chat:" + userId, 0));
            } catch (Exception e) {
                log.warn("读取 AI 对话配额失败 userId={}: {}", userId, e.getMessage());
            }
        }
        out.put("quota", quota);
        out.put("days", sessionService.usageByDay(userId, days));
        return out;
    }

    /** 每用户每分钟对话请求限流（Redis 固定窗口计数，不可用降级本地计数）。 */
    private boolean rateLimited(String userId) {
        if (chatRateLimitPerMinute <= 0) {
            return false;
        }
        long minute = System.currentTimeMillis() / 60000L;
        long count;
        if (redisEnabled) {
            try {
                String key = "sdp:agent:chat:rate:" + userId + ":" + minute;
                Long n = redisTemplate.opsForValue().increment(key);
                count = n == null ? 0 : n;
                if (count == 1) {
                    redisTemplate.expire(key, Duration.ofSeconds(90));
                }
            } catch (Exception e) {
                count = localRateCount(userId, minute);
            }
        } else {
            count = localRateCount(userId, minute);
        }
        return count > chatRateLimitPerMinute;
    }

    private long localRateCount(String userId, long minute) {
        if (localRateCounter.size() > 2000) {
            localRateCounter.entrySet().removeIf(e -> e.getValue()[0] != minute);
        }
        long[] slot = localRateCounter.compute(userId, (k, old) ->
                old != null && old[0] == minute ? new long[]{minute, old[1] + 1} : new long[]{minute, 1});
        return slot[1];
    }

    /** 对话配额预检（tokens=0 只读用量，不累加）；异常降级为不阻断。 */
    private Map<String, Object> checkChatQuota(String userId) {
        if (!chatQuotaEnabled) {
            return null;
        }
        try {
            return agentToolService.consumeQuota(new AiToolRequests.QuotaConsume("chat:" + userId, 0));
        } catch (Exception e) {
            log.warn("AI 对话配额预检失败 userId={}: {}", userId, e.getMessage());
            return null;
        }
    }

    /** 按实际消耗 tokens 累计对话配额；异常降级为不阻断。 */
    private Map<String, Object> consumeChatTokens(String userId, int tokens) {
        if (!chatQuotaEnabled || tokens <= 0) {
            return null;
        }
        try {
            return agentToolService.consumeQuota(new AiToolRequests.QuotaConsume("chat:" + userId, tokens));
        } catch (Exception e) {
            log.warn("AI 对话配额消费失败 userId={}: {}", userId, e.getMessage());
            return null;
        }
    }

    private Thread startHeartbeat(PrintWriter writer, Object writeLock) {
        if (chatHeartbeatMs <= 0) {
            return null;
        }
        Thread t = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    Thread.sleep(chatHeartbeatMs);
                } catch (InterruptedException ie) {
                    return;
                }
                synchronized (writeLock) {
                    try {
                        writer.write(": ping\n\n");
                        writer.flush();
                    } catch (Exception e) {
                        return;
                    }
                }
            }
        }, "agent-chat-heartbeat");
        t.setDaemon(true);
        t.start();
        return t;
    }

    private void handleEvent(PrintWriter writer, String event, String rawData,
                             ChatState state, Object writeLock) {
        String trimmed = rawData == null ? "" : rawData.trim();
        if (trimmed.isEmpty()) {
            return;
        }
        Map<String, Object> data = parseJson(trimmed);
        switch (event) {
            case "meta" -> {
                if (data.get("promptVersion") != null) {
                    state.promptVersion = String.valueOf(data.get("promptVersion"));
                }
                if (data.get("skillVersion") != null) {
                    state.skillVersion = String.valueOf(data.get("skillVersion"));
                }
            }
            case "delta" -> {
                Object t = data.get("text");
                if (t != null) {
                    state.content.append(t);
                }
            }
            case "tool" -> {
                Map<String, Object> step = new LinkedHashMap<>();
                step.put("name", data.get("name"));
                step.put("label", data.get("label"));
                step.put("phase", data.get("phase"));
                step.put("ok", data.get("ok"));
                step.put("summary", data.get("summary"));
                state.tools.add(step);
            }
            case "card" -> state.cards.add(data);
            case "confirm" -> state.confirms.add(data);
            case "done" -> {
                if (data.get("status") != null) {
                    state.status = String.valueOf(data.get("status"));
                }
                if (data.get("model") != null) {
                    state.model = String.valueOf(data.get("model"));
                }
                if (data.get("tokens") instanceof Number n) {
                    state.tokens = n.intValue();
                }
                // 按实际 tokens 消费对话配额，并把配额与版本引用回填到 done 帧
                Map<String, Object> quota = null;
                if (!state.quotaConsumed && state.tokens > 0) {
                    quota = consumeChatTokens(state.userId, state.tokens);
                    state.quotaConsumed = true;
                }
                if (quota == null) {
                    quota = state.preQuota;
                }
                if (quota != null) {
                    data.put("quota", quota);
                }
                if (StringUtils.hasText(state.promptVersion)) {
                    data.put("promptVersion", state.promptVersion);
                }
                if (StringUtils.hasText(state.skillVersion)) {
                    data.put("skillVersion", state.skillVersion);
                }
                writeRawFrame(writer, event, data, writeLock);
                return;
            }
            case "error" -> {
                if (data.get("message") != null) {
                    state.error = String.valueOf(data.get("message"));
                }
                state.status = "FAILED";
            }
            default -> {
                // status 等无需聚合
            }
        }
        // 原样转发事件帧（data 保持上游 JSON 文本，避免二次序列化改变结构）
        writeTextFrame(writer, event, trimmed, writeLock);
    }

    /** 写 agent_trace：seq=1 为 CHAT 阶段，随后每个已执行工具步骤一条 TOOL 阶段。 */
    private void recordChatTrace(String traceId, String sessionId, String roleCode, String contextType,
                                 String contextId, ChatState state) {
        if (agentToolService == null) {
            return;
        }
        String demandId = "demand".equals(contextType) && StringUtils.hasText(contextId)
                ? truncate(contextId.trim(), 32) : null;
        String inputRef = truncate("role=" + (StringUtils.hasText(roleCode) ? roleCode.trim() : "general")
                + ";session=" + sessionId
                + ";ctx=" + (StringUtils.hasText(contextType) ? contextType.trim() : "-")
                + (StringUtils.hasText(contextId) ? ":" + contextId.trim() : ""), MAX_REF_CHARS);
        long executedTools = state.tools.stream()
                .filter(t -> "end".equals(String.valueOf(t.get("phase"))))
                .filter(t -> !"等待用户确认后执行".equals(String.valueOf(t.get("summary"))))
                .count();
        StringBuilder outRef = new StringBuilder("status=").append(state.status)
                .append(";tools=").append(executedTools)
                .append(";confirms=").append(state.confirms.size());
        if (StringUtils.hasText(state.error)) {
            outRef.append(";error=").append(state.error);
        }
        try {
            agentToolService.recordTrace(new AiToolRequests.Trace(traceId, 1, "CHAT", demandId, inputRef,
                    state.promptVersion, state.skillVersion, state.model, state.tokens,
                    truncate(outRef.toString(), MAX_REF_CHARS)));
        } catch (Exception e) {
            log.warn("写入 AI 对话 CHAT trace 失败 traceId={}: {}", traceId, e.getMessage());
        }

        int seq = 2;
        for (Map<String, Object> t : state.tools) {
            if (!"end".equals(String.valueOf(t.get("phase")))) {
                continue;
            }
            if ("等待用户确认后执行".equals(String.valueOf(t.get("summary")))) {
                continue;
            }
            String name = String.valueOf(t.getOrDefault("name", "tool"));
            boolean ok = !Boolean.FALSE.equals(t.get("ok"));
            String toolInput = truncate(name + (StringUtils.hasText(String.valueOf(t.get("summary")))
                    ? "：" + t.get("summary") : ""), MAX_REF_CHARS);
            try {
                agentToolService.recordTrace(new AiToolRequests.Trace(traceId, seq++, "TOOL", demandId,
                        toolInput, state.promptVersion, state.skillVersion, null, 0,
                        ok ? "ok=true" : "ok=false"));
            } catch (Exception e) {
                log.warn("写入 AI 对话 TOOL trace 失败 traceId={} tool={}: {}", traceId, name, e.getMessage());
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

    private void writeFrame(PrintWriter writer, String event, Map<String, Object> data, Object writeLock) {
        writeRawFrame(writer, event, data, writeLock);
    }

    private void writeRawFrame(PrintWriter writer, String event, Map<String, Object> data, Object writeLock) {
        try {
            String json = objectMapper.writeValueAsString(data);
            writeTextFrame(writer, event, json, writeLock);
        } catch (Exception ignored) {
            // 序列化失败（不应出现），忽略写入
        }
    }

    private void writeTextFrame(PrintWriter writer, String event, String dataText, Object writeLock) {
        synchronized (writeLock) {
            try {
                writer.write("event: " + event + "\n");
                writer.write("data: " + dataText.replace("\n", " ") + "\n\n");
                writer.flush();
            } catch (Exception ignored) {
                // 客户端可能已断开，忽略写入失败
            }
        }
    }

    private String truncate(String text, int max) {
        if (text == null) {
            return null;
        }
        return text.length() <= max ? text : text.substring(0, max);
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
